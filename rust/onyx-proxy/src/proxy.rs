//! Production async Tokio Android Auto MITM proxy with dual TLS 1.2 handshake,
//! live config updates, solar night-mode fallback, and MyLink 3 focus/keyframe protection.
//!
//! Architecture aligned with `refs/aa-proxy-wireless/core/src/proxy.rs`:
//! - `Stage::{Wait, Request, Response, Handshake, Ready}` state machine
//! - `VERSION_REQUEST` (car -> phone) / `VERSION_RESPONSE` (phone -> car) exchange
//! - Dual TLS 1.2 handshakes encapsulated in channel-0 `MESSAGE_ENCAPSULATED_SSL` (`0x0003`):
//!   - Car-facing side: TLS Server (`md_cert.pem` / `md_key.pem`) via `tls::server_from_dir`
//!   - Phone-facing side: TLS Client (`hu_cert.pem` / `hu_key.pem`, SNI `"android.auto"`) via `tls::client_from_dir`
//! - `open()` / `put()` decrypting & re-encrypting `ENCRYPTED` frames with `16_120`/`16_124` framing
//! - Supports BOTH full TLS MITM mode (`certs_dir = Some(...)`) and cleartext mode (`certs_dir = None`)
//!   for fast unit tests and backward-compatible `nativeStartProxy`.

use crate::frame::{self, Header, CONTROL, ENCRYPTED, FIRST, LAST, MASK};
use crate::overlay::VideoFocusGuard;
use crate::patch::{
    wire, NegotiatedGeometry, PatchOpts, Patcher, MESSAGE_AUTH_COMPLETE, MESSAGE_ENCAPSULATED_SSL,
};
use crate::{tls, Result};
use log::{debug, info, warn};
use rustls::Connection;
use std::collections::hash_map::{Entry, HashMap};
use std::io::ErrorKind::WouldBlock;
use std::net::SocketAddr;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicI32, Ordering};
use std::sync::Arc;
use std::thread::JoinHandle;
use std::time::{Duration, Instant};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::Notify;

/// Soft cap on buffered bytes per direction; reading pauses above it (backpressure).
const CAP: usize = 1 << 20;
const READ_CHUNK: usize = 64 * 1024;
/// Hard cap on a reassembled AAP message (4 MiB for large H.264 IDR keyframes).
const MAX_REASSEMBLED_MSG: usize = 4 * 1024 * 1024;
/// Best-effort drain timeout when one peer closes cleanly.
const LINGER: Duration = Duration::from_secs(1);
/// Channel-0 `MESSAGE_ENCAPSULATED_SSL` (`0x0003`) wire prefix.
const SSL: [u8; 2] = MESSAGE_ENCAPSULATED_SSL.to_be_bytes();

/// Callback invoked whenever video display geometry is negotiated or updated.
pub type GeometryCallback = Arc<dyn Fn(NegotiatedGeometry) + Send + Sync>;

/// Per-side protocol stage for the Android Auto MITM state machine.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Stage {
    /// Waiting for the other side to advance the handshake.
    Wait,
    /// Next frame is the car's `VERSION_REQUEST`.
    Request,
    /// Next frame is the phone's `VERSION_RESPONSE`.
    Response,
    /// Dual TLS 1.2 handshake via channel-0 `MESSAGE_ENCAPSULATED_SSL` (`0x0003`).
    Handshake,
    /// Session established; bidirectional MITM relay active.
    Ready,
}

/// Live, lock-free shared configuration updatable mid-session via JNI `nativeUpdateConfig`.
#[derive(Debug)]
pub struct LiveConfig {
    passenger_mode: AtomicBool,
    dpi_override: AtomicI32,
    pref_width: i32,
    pref_height: i32,
    pref_fps: i32,
    solar_night_mode: AtomicBool,
    solar_coords: Option<(f64, f64)>,
}

impl LiveConfig {
    pub fn new(opts: PatchOpts) -> Self {
        Self {
            passenger_mode: AtomicBool::new(opts.passenger_mode),
            dpi_override: AtomicI32::new(opts.dpi_override),
            pref_width: opts.pref_width,
            pref_height: opts.pref_height,
            pref_fps: opts.pref_fps,
            solar_night_mode: AtomicBool::new(opts.solar_night_mode),
            solar_coords: opts.solar_coords,
        }
    }

    pub fn update(&self, passenger_mode: bool, dpi_override: i32) {
        self.passenger_mode.store(passenger_mode, Ordering::Relaxed);
        self.dpi_override.store(dpi_override, Ordering::Relaxed);
    }

    pub fn snapshot(&self) -> PatchOpts {
        PatchOpts {
            passenger_mode: self.passenger_mode.load(Ordering::Relaxed),
            pref_width: self.pref_width,
            pref_height: self.pref_height,
            pref_fps: self.pref_fps,
            dpi_override: self.dpi_override.load(Ordering::Relaxed),
            solar_night_mode: self.solar_night_mode.load(Ordering::Relaxed),
            solar_coords: self.solar_coords,
        }
    }
}

/// Handle returned by [`start_proxy`] / [`start_proxy_with_tls`] and held as an opaque `jlong`.
pub struct ProxyHandle {
    shutdown: Arc<AtomicBool>,
    shutdown_notify: Arc<Notify>,
    live_config: Arc<LiveConfig>,
    bound_addr: SocketAddr,
    worker: Option<JoinHandle<()>>,
}

impl ProxyHandle {
    pub fn bound_addr(&self) -> SocketAddr {
        self.bound_addr
    }

    pub fn update_config(&self, passenger_mode: bool, dpi_override: i32) {
        self.live_config.update(passenger_mode, dpi_override);
        info!(
            "proxy: live config updated passenger_mode={} dpi_override={}",
            passenger_mode, dpi_override
        );
    }

    /// Signals clean shutdown and waits for the worker thread to exit.
    pub fn stop(mut self) {
        self.shutdown.store(true, Ordering::SeqCst);
        self.shutdown_notify.notify_waiters();
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
        info!("proxy: stopped cleanly (was on {})", self.bound_addr);
    }
}

impl Drop for ProxyHandle {
    fn drop(&mut self) {
        self.shutdown.store(true, Ordering::SeqCst);
        self.shutdown_notify.notify_waiters();
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
    }
}

/// Starts the async AAP wireless / DHU TCP relay in cleartext mode (backward-compatible).
pub fn start_proxy(
    listen_port: u16,
    target_host: String,
    target_port: u16,
    opts: PatchOpts,
    on_geometry: Option<GeometryCallback>,
) -> Result<ProxyHandle> {
    start_proxy_with_tls(listen_port, target_host, target_port, None, opts, on_geometry)
}

/// Starts the async AAP wireless / DHU TCP relay on a dedicated background Tokio runtime thread.
///
/// - When `certs_dir` is `Some(dir)`, every accepted session runs the full dual TLS 1.2 MITM
///   handshake (`md_cert.pem`/`md_key.pem` car-facing server + `hu_cert.pem`/`hu_key.pem`
///   phone-facing client). Certificates are validated synchronously before binding so missing
///   or corrupt PEM files fail fast.
/// - When `certs_dir` is `None`, sessions run in cleartext mode (for fast unit tests).
pub fn start_proxy_with_tls(
    listen_port: u16,
    target_host: String,
    target_port: u16,
    certs_dir: Option<PathBuf>,
    opts: PatchOpts,
    on_geometry: Option<GeometryCallback>,
) -> Result<ProxyHandle> {
    if let Some(dir) = certs_dir.as_deref() {
        // Validate both TLS identities upfront so JNI callers get immediate feedback.
        let _ = tls::server_from_dir(dir)?;
        let _ = tls::client_from_dir(dir)?;
    }

    let std_listener = std::net::TcpListener::bind(("127.0.0.1", listen_port))
        .map_err(|e| format!("failed to bind 127.0.0.1:{listen_port}: {e}"))?;
    std_listener.set_nonblocking(true)?;
    let bound_addr = std_listener.local_addr()?;

    let shutdown = Arc::new(AtomicBool::new(false));
    let shutdown_notify = Arc::new(Notify::new());
    let live_config = Arc::new(LiveConfig::new(opts));

    let s_flag = shutdown.clone();
    let s_notify = shutdown_notify.clone();
    let cfg = live_config.clone();

    let worker = std::thread::Builder::new()
        .name("onyx-proxy-rt".to_string())
        .spawn(move || {
            let rt = match tokio::runtime::Builder::new_current_thread()
                .enable_io()
                .enable_time()
                .build()
            {
                Ok(rt) => rt,
                Err(e) => {
                    warn!("proxy: failed to create tokio runtime: {e}");
                    return;
                }
            };
            rt.block_on(async move {
                let listener = match TcpListener::from_std(std_listener) {
                    Ok(l) => l,
                    Err(e) => {
                        warn!("proxy: failed to convert TcpListener: {e}");
                        return;
                    }
                };
                info!(
                    "proxy: listening on {} -> {}:{} (tls={}, passenger_mode={}, pref={}x{}@{}fps, dpi={}, solar_night={})",
                    bound_addr,
                    target_host,
                    target_port,
                    certs_dir.is_some(),
                    opts.passenger_mode,
                    opts.pref_width,
                    opts.pref_height,
                    opts.pref_fps,
                    opts.dpi_override,
                    opts.solar_night_mode
                );
                accept_loop(
                    listener,
                    target_host,
                    target_port,
                    certs_dir,
                    cfg,
                    s_flag,
                    s_notify,
                    on_geometry,
                )
                .await;
            });
        })?;

    Ok(ProxyHandle {
        shutdown,
        shutdown_notify,
        live_config,
        bound_addr,
        worker: Some(worker),
    })
}

/// Runs a single blocking AAP MITM session over pre-connected standard TCP sockets
/// (used by `nativeRunSessionFd` and direct FD-pair tests).
pub fn run_session_std(
    phone: std::net::TcpStream,
    car: std::net::TcpStream,
    certs_dir: Option<&Path>,
    opts: PatchOpts,
    on_geometry: Option<GeometryCallback>,
) -> Result<()> {
    phone.set_nodelay(true)?;
    car.set_nodelay(true)?;
    phone.set_nonblocking(true)?;
    car.set_nonblocking(true)?;

    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_io()
        .enable_time()
        .build()?;
    let live_config = Arc::new(LiveConfig::new(opts));
    let shutdown = Arc::new(AtomicBool::new(false));
    let shutdown_notify = Arc::new(Notify::new());

    rt.block_on(async move {
        let phone = TcpStream::from_std(phone)?;
        let car = TcpStream::from_std(car)?;
        relay_aap_session_with_tls(
            phone,
            car,
            certs_dir,
            live_config,
            shutdown,
            shutdown_notify,
            on_geometry,
        )
        .await
    })
}

#[allow(clippy::too_many_arguments)]
async fn accept_loop(
    listener: TcpListener,
    target_host: String,
    target_port: u16,
    certs_dir: Option<PathBuf>,
    live_config: Arc<LiveConfig>,
    shutdown: Arc<AtomicBool>,
    shutdown_notify: Arc<Notify>,
    on_geometry: Option<GeometryCallback>,
) {
    while !shutdown.load(Ordering::SeqCst) {
        tokio::select! {
            _ = shutdown_notify.notified() => break,
            accept_res = listener.accept() => {
                match accept_res {
                    Ok((inbound, peer)) => {
                        info!("proxy: accepted connection from {peer}");
                        let _ = inbound.set_nodelay(true);
                        let target = format!("{target_host}:{target_port}");
                        let certs = certs_dir.clone();
                        let cfg = live_config.clone();
                        let s_flag = shutdown.clone();
                        let s_notify = shutdown_notify.clone();
                        let geom_cb = on_geometry.clone();
                        tokio::spawn(async move {
                            match tokio::time::timeout(
                                Duration::from_secs(10),
                                TcpStream::connect(&target),
                            ).await {
                                Ok(Ok(outbound)) => {
                                    let _ = outbound.set_nodelay(true);
                                    if let Err(e) = relay_aap_session_with_tls(
                                        inbound,
                                        outbound,
                                        certs.as_deref(),
                                        cfg,
                                        s_flag,
                                        s_notify,
                                        geom_cb,
                                    ).await {
                                        debug!("proxy: session ended: {e}");
                                    }
                                }
                                Ok(Err(e)) => warn!("proxy: connect to {target} failed: {e}"),
                                Err(_) => warn!("proxy: connect to {target} timed out"),
                            }
                        });
                    }
                    Err(e) => {
                        warn!("proxy: accept error: {e}");
                        tokio::time::sleep(Duration::from_millis(50)).await;
                    }
                }
            }
        }
    }
}

struct Side {
    name: &'static str,
    sock: TcpStream,
    tls: Option<Connection>,
    stage: Stage,
    inb: Vec<u8>,
    out: Vec<u8>,
    sent: usize,
    rx_at: Instant,
    closed: bool,
}

impl Side {
    fn new(name: &'static str, sock: TcpStream, tls: Option<Connection>, stage: Stage) -> Self {
        let _ = sock.set_nodelay(true);
        Self {
            name,
            sock,
            tls,
            stage,
            inb: Vec::with_capacity(2 * READ_CHUNK),
            out: Vec::with_capacity(2 * READ_CHUNK),
            sent: 0,
            rx_at: Instant::now(),
            closed: false,
        }
    }

    fn pending(&self) -> usize {
        self.out.len() - self.sent
    }

    /// Backpressure: pause reading while our input or the peer's output exceeds `CAP`.
    fn can_read(&self, other: &Side) -> bool {
        self.inb.len() < CAP && other.pending() < CAP
    }

    /// Non-blocking read into `self.inb`; returns `Ok(false)` on EOF.
    fn read(&mut self) -> Result<bool> {
        self.inb.reserve(READ_CHUNK);
        match self.sock.try_read_buf(&mut self.inb) {
            Ok(0) => {
                self.closed = true;
                Ok(false)
            }
            Ok(_) => {
                self.rx_at = Instant::now();
                Ok(true)
            }
            Err(e) if e.kind() == WouldBlock => Ok(true),
            Err(e) => {
                self.closed = true;
                Err(format!("{}: read: {e}", self.name).into())
            }
        }
    }

    /// Non-blocking write of queued output.
    fn flush(&mut self) -> Result<()> {
        while self.pending() > 0 {
            match self.sock.try_write(&self.out[self.sent..]) {
                Ok(n) => self.sent += n,
                Err(e) if e.kind() == WouldBlock => break,
                Err(e) => {
                    self.closed = true;
                    return Err(format!("{}: write: {e}", self.name).into());
                }
            }
        }
        if self.sent == self.out.len() {
            self.out.clear();
            self.sent = 0;
        } else if self.sent >= CAP {
            self.out.drain(..self.sent);
            self.sent = 0;
        }
        Ok(())
    }

    /// Writes all queued output asynchronously (used for best-effort linger on peer EOF).
    async fn drain(&mut self) -> Result<()> {
        loop {
            self.flush()?;
            if self.pending() == 0 {
                return Ok(());
            }
            self.sock.writable().await?;
        }
    }

    fn eof(&self, other: &Side) -> Result<()> {
        if self.stage == Stage::Ready && other.stage == Stage::Ready {
            info!("{}: disconnected cleanly", self.name);
            Ok(())
        } else if other.stage == Stage::Response {
            Err(format!(
                "{} disconnected: {} sent no VERSION_RESPONSE",
                self.name, other.name
            )
            .into())
        } else {
            Err(format!("{} disconnected during handshake ({:?})", self.name, self.stage).into())
        }
    }
}

/// Appends the plaintext of a frame payload to `out`, decrypting via `tls::read` when
/// `flags & ENCRYPTED != 0` and a TLS session is active.
pub(crate) fn open(
    tls: Option<&mut Connection>,
    flags: u8,
    payload: &[u8],
    out: &mut Vec<u8>,
) -> Result<()> {
    if flags & ENCRYPTED != 0 {
        if let Some(conn) = tls {
            return tls::read(conn, payload, out);
        }
    }
    out.extend_from_slice(payload);
    Ok(())
}

/// Appends one AAP frame carrying `data` to `out`, encrypting via `tls::encrypt` when
/// `flags & ENCRYPTED != 0` and a TLS session is active.
pub(crate) fn put(
    tls: Option<&mut Connection>,
    out: &mut Vec<u8>,
    ch: u8,
    flags: u8,
    total: u32,
    data: &[u8],
) -> Result<()> {
    let at = frame::begin(out, ch, flags, total);
    if flags & ENCRYPTED != 0 {
        if let Some(conn) = tls {
            tls::encrypt(conn, data, out)?;
            return frame::end(out, at);
        }
    }
    out.extend_from_slice(data);
    frame::end(out, at)
}

/// Appends pending TLS handshake records as a channel-0 `MESSAGE_ENCAPSULATED_SSL` (`0x0003`) frame.
fn ssl_out(tls: &mut Connection, out: &mut Vec<u8>) -> Result<()> {
    if !tls.wants_write() {
        return Ok(());
    }
    let at = frame::begin(out, 0, FIRST | LAST, 0);
    out.extend_from_slice(&SSL);
    tls::flush(tls, out)?;
    frame::end(out, at)
}

/// Re-fragments a complete plaintext message into `16_120`/`16_124` AAP frames and emits them
/// via [`put`] (encrypting if `orig_flags & ENCRYPTED != 0` and `dst_tls` is active).
fn emit_reframed(
    mut dst_tls: Option<&mut Connection>,
    out: &mut Vec<u8>,
    ch: u8,
    orig_flags: u8,
    payload: &[u8],
) -> Result<()> {
    let base = orig_flags & !MASK;
    for (frag_flags, range) in frame::fragments(payload.len()) {
        put(
            dst_tls.as_deref_mut(),
            out,
            ch,
            base | frag_flags,
            payload.len() as u32,
            &payload[range],
        )?;
    }
    Ok(())
}

/// Reassembles decrypted multi-frame AAP messages per channel.
#[derive(Default)]
struct FrameAssembler {
    partial: HashMap<u8, (u8, usize, Vec<u8>)>,
}

impl FrameAssembler {
    fn has_partial(&self, ch: u8) -> bool {
        self.partial.contains_key(&ch)
    }

    /// Feeds one complete wire frame, decrypting its payload into the channel's plaintext buffer.
    /// Returns `Some((first_flags, full_plaintext))` once the message completes.
    fn push_frame(
        &mut self,
        h: Header,
        payload: &[u8],
        src_tls: Option<&mut Connection>,
    ) -> Result<Option<(u8, Vec<u8>)>> {
        if h.is_single() {
            if self.partial.contains_key(&h.ch) {
                return Err(format!(
                    "channel {}: new message started before previous message ended",
                    h.ch
                )
                .into());
            }
            let mut msg = Vec::with_capacity(payload.len());
            open(src_tls, h.flags, payload, &mut msg)?;
            return Ok(Some((h.flags, msg)));
        }

        if h.is_first() {
            match self.partial.entry(h.ch) {
                Entry::Occupied(_) => {
                    return Err(format!(
                        "channel {}: new message started before previous message ended",
                        h.ch
                    )
                    .into());
                }
                Entry::Vacant(e) => {
                    let max = match h.total as usize {
                        0 => MAX_REASSEMBLED_MSG,
                        total => total.min(MAX_REASSEMBLED_MSG),
                    };
                    let mut msg = Vec::with_capacity(max.min(64 * 1024));
                    open(src_tls, h.flags, payload, &mut msg)?;
                    if msg.len() > max {
                        return Err(format!(
                            "channel {}: AAP message exceeded max size ({max} bytes)",
                            h.ch
                        )
                        .into());
                    }
                    e.insert((h.flags, max, msg));
                    return Ok(None);
                }
            }
        }

        let Some((_, max, buf)) = self.partial.get_mut(&h.ch) else {
            return Ok(None);
        };
        open(src_tls, h.flags, payload, buf)?;
        if buf.len() > *max {
            let limit = *max;
            self.partial.remove(&h.ch);
            return Err(format!(
                "channel {}: AAP message exceeded max size ({limit} bytes)",
                h.ch
            )
            .into());
        }
        if h.is_last() {
            let (flags, _, full) = self.partial.remove(&h.ch).unwrap();
            Ok(Some((flags, full)))
        } else {
            Ok(None)
        }
    }
}

/// Checks channel-0 `AUTH_COMPLETE` (`AuthResponse.status`, field 1) so cert rejections surface loudly.
fn check_car_auth(msg: &[u8]) -> Result<()> {
    if msg.len() < 2 {
        return Ok(());
    }
    let msg_id = u16::from_be_bytes([msg[0], msg[1]]);
    if msg_id != MESSAGE_AUTH_COMPLETE {
        return Ok(());
    }
    let status = wire::decode_fields(&msg[2..])
        .ok()
        .and_then(|f| wire::get_varint(&f, 1))
        .unwrap_or(0) as i32;
    info!("car: AUTH_COMPLETE AuthResponse.status={status}");
    if status != 0 {
        return Err(format!(
            "car rejected auth (AuthResponse.status={status}); verify md_cert.pem/md_key.pem"
        )
        .into());
    }
    Ok(())
}

/// Backward-compatible cleartext AAP relay entry point.
pub async fn relay_aap_session(
    phone: TcpStream,
    car: TcpStream,
    live_config: Arc<LiveConfig>,
    shutdown: Arc<AtomicBool>,
    shutdown_notify: Arc<Notify>,
    on_geometry: Option<GeometryCallback>,
) -> Result<()> {
    relay_aap_session_with_tls(
        phone,
        car,
        None,
        live_config,
        shutdown,
        shutdown_notify,
        on_geometry,
    )
    .await
}

/// Bidirectional AAP MITM relay between `phone` and `car`.
///
/// - When `certs_dir` is `Some(dir)`: runs full `Stage::{Wait, Request, Response, Handshake, Ready}`
///   with dual TLS 1.2 termination (`md_cert.pem`/`md_key.pem` towards car, `hu_cert.pem`/`hu_key.pem`
///   towards phone) and decrypt/patch/re-encrypt on all `ENCRYPTED` frames.
/// - When `certs_dir` is `None`: starts both sides in `Stage::Ready` in cleartext mode.
pub async fn relay_aap_session_with_tls(
    phone_sock: TcpStream,
    car_sock: TcpStream,
    certs_dir: Option<&Path>,
    live_config: Arc<LiveConfig>,
    shutdown: Arc<AtomicBool>,
    shutdown_notify: Arc<Notify>,
    on_geometry: Option<GeometryCallback>,
) -> Result<()> {
    let (mut car, mut phone) = match certs_dir {
        Some(dir) => (
            Side::new("car", car_sock, Some(tls::server_from_dir(dir)?), Stage::Request),
            Side::new("phone", phone_sock, Some(tls::client_from_dir(dir)?), Stage::Wait),
        ),
        None => (
            Side::new("car", car_sock, None, Stage::Ready),
            Side::new("phone", phone_sock, None, Stage::Ready),
        ),
    };

    let mut patcher = Patcher::new(live_config.snapshot());
    let mut focus_guard = VideoFocusGuard::new();
    let mut car_asm = FrameAssembler::default();
    let mut phone_asm = FrameAssembler::default();
    let mut plain = Vec::with_capacity(READ_CHUNK);

    while !shutdown.load(Ordering::SeqCst) {
        let dyn_cfg = live_config.snapshot();
        patcher.update_dynamic_config(dyn_cfg.passenger_mode, dyn_cfg.dpi_override);

        let rd_car = car.can_read(&phone);
        let rd_phone = phone.can_read(&car);

        tokio::select! {
            _ = shutdown_notify.notified() => break,
            r = car.sock.readable(), if rd_car => { r?; }
            r = phone.sock.readable(), if rd_phone => { r?; }
            r = car.sock.writable(), if car.pending() > 0 => { r?; }
            r = phone.sock.writable(), if phone.pending() > 0 => { r?; }
        }

        let car_eof = rd_car && !car.read()?;
        let phone_eof = rd_phone && !phone.read()?;

        // Pump both directions until neither side advances: a stage transition on one side
        // (e.g. completing TLS handshake) can immediately unblock buffered frames on the other.
        loop {
            let c = pump_car(
                &mut car,
                &mut phone,
                &mut patcher,
                &mut focus_guard,
                &mut car_asm,
                &mut plain,
                on_geometry.as_ref(),
            )?;
            let p = pump_phone(
                &mut phone,
                &mut car,
                &patcher,
                &mut focus_guard,
                &mut phone_asm,
                &mut plain,
                on_geometry.as_ref(),
            )?;
            if !(c || p) {
                break;
            }
        }

        car.flush()?;
        phone.flush()?;

        if car_eof || phone_eof {
            let (closed, other) = if car_eof {
                (&car, &mut phone)
            } else {
                (&phone, &mut car)
            };
            if let Ok(Err(e)) = tokio::time::timeout(LINGER, other.drain()).await {
                debug!("{}: final flush: {e}", other.name);
            }
            return closed.eof(other);
        }
    }

    Ok(())
}

fn pump_car(
    src: &mut Side,
    dst: &mut Side,
    patcher: &mut Patcher,
    focus_guard: &mut VideoFocusGuard,
    asm: &mut FrameAssembler,
    plain: &mut Vec<u8>,
    on_geometry: Option<&GeometryCallback>,
) -> Result<bool> {
    let mut pos = 0;
    while let Some(h) = frame::parse(&src.inb[pos..]) {
        let raw_frame = &src.inb[pos..pos + h.total_frame_len()];
        let payload = &raw_frame[h.hlen..];

        match src.stage {
            Stage::Wait => break,
            Stage::Request => {
                debug!("car: VERSION_REQUEST ({}B)", payload.len());
                dst.out.extend_from_slice(raw_frame);
                src.stage = Stage::Wait;
                dst.stage = Stage::Response;
            }
            Stage::Response => {
                // Only phone expects VERSION_RESPONSE.
                break;
            }
            Stage::Handshake => {
                if let Some(records) = payload.strip_prefix(&SSL) {
                    if let Some(tls_conn) = src.tls.as_mut() {
                        plain.clear();
                        tls::read(tls_conn, records, plain)?;
                        ssl_out(tls_conn, &mut src.out)?;
                        if !tls_conn.is_handshaking() {
                            src.stage = Stage::Ready;
                            let suite = tls_conn.negotiated_cipher_suite().map(|s| s.suite());
                            info!("car: TLS 1.2 ready, cipher={suite:?}");
                        }
                    }
                }
            }
            Stage::Ready if dst.stage != Stage::Ready => break,
            Stage::Ready => {
                let inspect = h.ch == 0
                    || ((h.flags & CONTROL == 0)
                        && (patcher.wants_car_channel(h.ch) || asm.has_partial(h.ch)));

                if !inspect {
                    plain.clear();
                    open(src.tls.as_mut(), h.flags, payload, plain)?;
                    put(dst.tls.as_mut(), &mut dst.out, h.ch, h.flags, h.total, plain)?;
                } else if let Some((first_flags, mut full_msg)) =
                    asm.push_frame(h, payload, src.tls.as_mut())?
                {
                    if h.ch == 0 {
                        check_car_auth(&full_msg)?;
                    }
                    let (_modified, negotiated_geom) =
                        patcher.patch_car_to_phone(h.ch, &mut full_msg);
                    focus_guard.set_video_channel(patcher.video_channel());
                    // MyLink 3 safety invariant: observe_car_message is strictly read-only;
                    // VIDEO_FOCUS_NATIVE <-> VIDEO_FOCUS_PROJECTED are NEVER altered or dropped.
                    let _ = focus_guard.observe_car_message(h.ch, &full_msg);

                    if let Some(geom) = negotiated_geom {
                        let refined = focus_guard.refine_geometry(geom);
                        if let Some(cb) = on_geometry {
                            cb(refined);
                        }
                    }

                    emit_reframed(dst.tls.as_mut(), &mut dst.out, h.ch, first_flags, &full_msg)?;
                }
            }
        }

        pos += h.total_frame_len();
    }
    if pos > 0 {
        src.inb.drain(..pos);
    }
    Ok(pos > 0)
}

fn pump_phone(
    src: &mut Side,
    dst: &mut Side,
    patcher: &Patcher,
    focus_guard: &mut VideoFocusGuard,
    asm: &mut FrameAssembler,
    plain: &mut Vec<u8>,
    on_geometry: Option<&GeometryCallback>,
) -> Result<bool> {
    let mut pos = 0;
    while let Some(h) = frame::parse(&src.inb[pos..]) {
        let raw_frame = &src.inb[pos..pos + h.total_frame_len()];
        let payload = &raw_frame[h.hlen..];

        match src.stage {
            Stage::Wait => break,
            Stage::Request => {
                // Only car sends VERSION_REQUEST.
                break;
            }
            Stage::Response => {
                debug!("phone: VERSION_RESPONSE ({}B)", payload.len());
                if dst.stage != Stage::Ready {
                    dst.out.extend_from_slice(raw_frame);
                    dst.stage = Stage::Handshake;
                }
                src.stage = Stage::Handshake;
                if let Some(tls_conn) = src.tls.as_mut() {
                    // Phone-facing side is the TLS client: initiate ClientHello inside ch0 0x0003.
                    ssl_out(tls_conn, &mut src.out)?;
                }
            }
            Stage::Handshake => {
                if let Some(records) = payload.strip_prefix(&SSL) {
                    if let Some(tls_conn) = src.tls.as_mut() {
                        plain.clear();
                        tls::read(tls_conn, records, plain)?;
                        ssl_out(tls_conn, &mut src.out)?;
                        if !tls_conn.is_handshaking() {
                            src.stage = Stage::Ready;
                            let suite = tls_conn.negotiated_cipher_suite().map(|s| s.suite());
                            info!("phone: TLS 1.2 ready, cipher={suite:?}");
                        }
                    }
                }
            }
            Stage::Ready if dst.stage != Stage::Ready => break,
            Stage::Ready => {
                let inspect = (h.flags & CONTROL == 0)
                    && (focus_guard.video_channel() == Some(h.ch) || asm.has_partial(h.ch));

                if !inspect {
                    plain.clear();
                    open(src.tls.as_mut(), h.flags, payload, plain)?;
                    put(dst.tls.as_mut(), &mut dst.out, h.ch, h.flags, h.total, plain)?;
                } else if let Some((first_flags, mut full_msg)) =
                    asm.push_frame(h, payload, src.tls.as_mut())?
                {
                    let (_ev, selected_cfg) = focus_guard.on_phone_message(h.ch, &mut full_msg);
                    if let Some(idx) = selected_cfg {
                        if let Some(geom) = patcher.geometry_for_index(idx) {
                            let refined = focus_guard.refine_geometry(geom);
                            if let Some(cb) = on_geometry {
                                cb(refined);
                            }
                        }
                    }

                    emit_reframed(dst.tls.as_mut(), &mut dst.out, h.ch, first_flags, &full_msg)?;
                }
            }
        }

        pos += h.total_frame_len();
    }
    if pos > 0 {
        src.inb.drain(..pos);
    }
    Ok(pos > 0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::h264;
    use crate::overlay::MEDIA_DATA_HDR;
    use crate::patch::{
        DISPLAY_TYPE_MAIN, DRIVE_STATUS_UNRESTRICTED, GEAR_DRIVE, GEAR_PARK,
        MEDIA_MESSAGE_CODEC_CONFIG, MEDIA_MESSAGE_DATA, MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION,
        MESSAGE_SERVICE_DISCOVERY_RESPONSE, SENSOR_DRIVING_STATUS_DATA, SENSOR_GEAR,
        SENSOR_LOCATION, SENSOR_MESSAGE_BATCH, SENSOR_NIGHT_MODE, SENSOR_SPEED, VIDEO_1280X720,
        VIDEO_800X480, VIDEO_FOCUS_NATIVE, VIDEO_FOCUS_PROJECTED, VIDEO_FPS_30,
    };
    use std::io::{Read, Write};
    use std::net::{Shutdown, TcpListener as StdListener, TcpStream as StdStream};
    use std::sync::Mutex;

    const VERSION_REQ: &[u8] = &[0, 1, 0, 1, 0, 7];
    const VERSION_RESP: &[u8] = &[0, 2, 0, 1, 0, 7, 0, 0];
    const AUTH_OK: &[u8] = &[0, 4, 8, 0];
    const ONE_ENC: u8 = ENCRYPTED | FIRST | LAST;

    fn testdata_certs_dir() -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("..")
            .join("..")
            .join("refs")
            .join("aa-proxy-wireless")
            .join("core")
            .join("testdata")
    }

    fn tcp_pair() -> (StdStream, StdStream) {
        let l = StdListener::bind("127.0.0.1:0").unwrap();
        let a = StdStream::connect(l.local_addr().unwrap()).unwrap();
        let (b, _) = l.accept().unwrap();
        a.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        b.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        (a, b)
    }

    /// Blocking simulated AAP endpoint (car = TLS client, phone = TLS server).
    struct TlsPeer {
        sock: StdStream,
        tls: Connection,
        inb: Vec<u8>,
    }

    impl TlsPeer {
        fn new(sock: StdStream, tls: Connection) -> Self {
            Self {
                sock,
                tls,
                inb: Vec::new(),
            }
        }

        fn car(sock: StdStream, certs: &Path) -> Self {
            let mut c = Self::new(sock, tls::client_from_dir(certs).unwrap());
            c.send(0, FIRST | LAST, 0, VERSION_REQ);
            assert_eq!(c.recv().1, VERSION_RESP);
            c.handshake();
            c.send(0, FIRST | LAST, 0, AUTH_OK);
            c
        }

        fn phone(sock: StdStream, certs: &Path) -> Self {
            let mut p = Self::new(sock, tls::server_from_dir(certs).unwrap());
            assert_eq!(p.recv().1, VERSION_REQ);
            p.send(0, FIRST | LAST, 0, VERSION_RESP);
            p.handshake();
            assert_eq!(p.recv().1, AUTH_OK);
            p
        }

        fn send(&mut self, ch: u8, flags: u8, total: u32, data: &[u8]) {
            let mut out = Vec::new();
            put(Some(&mut self.tls), &mut out, ch, flags, total, data).unwrap();
            self.sock.write_all(&out).unwrap();
            self.sock.flush().unwrap();
        }

        fn send_msg(&mut self, ch: u8, base_flags: u8, msg: &[u8]) {
            for (kind, range) in frame::fragments(msg.len()) {
                self.send(ch, (base_flags & !MASK) | kind, msg.len() as u32, &msg[range]);
            }
        }

        fn recv(&mut self) -> (Header, Vec<u8>) {
            loop {
                if let Some(h) = frame::parse(&self.inb) {
                    let mut plain = Vec::new();
                    open(
                        Some(&mut self.tls),
                        h.flags,
                        &self.inb[h.hlen..h.total_frame_len()],
                        &mut plain,
                    )
                    .unwrap();
                    self.inb.drain(..h.total_frame_len());
                    return (h, plain);
                }
                let mut buf = [0u8; 65_536];
                let n = self.sock.read(&mut buf).unwrap();
                assert!(n > 0, "unexpected EOF while waiting for AAP frame");
                self.inb.extend_from_slice(&buf[..n]);
            }
        }

        fn recv_msg(&mut self) -> (u8, u8, Vec<u8>) {
            let mut msg = Vec::new();
            let mut ch = 0;
            let mut first_flags = 0;
            loop {
                let (h, chunk) = self.recv();
                if h.is_first() {
                    ch = h.ch;
                    first_flags = h.flags;
                }
                msg.extend_from_slice(&chunk);
                if h.is_last() {
                    return (ch, first_flags, msg);
                }
            }
        }

        fn handshake(&mut self) {
            loop {
                let mut out = Vec::new();
                ssl_out(&mut self.tls, &mut out).unwrap();
                if !out.is_empty() {
                    self.sock.write_all(&out).unwrap();
                    self.sock.flush().unwrap();
                }
                if !self.tls.is_handshaking() {
                    return;
                }
                let (_, payload) = self.recv();
                let records = payload.strip_prefix(&SSL).expect("expected 0x0003 SSL frame");
                tls::read(&mut self.tls, records, &mut Vec::new()).unwrap();
            }
        }
    }

    fn build_test_sdr() -> Vec<u8> {
        let vc_480 = wire::encode_fields(&[
            wire::WireField::varint(1, VIDEO_800X480),
            wire::WireField::varint(2, VIDEO_FPS_30),
            wire::WireField::varint(5, 120),
        ]);
        let vc_720 = wire::encode_fields(&[
            wire::WireField::varint(1, VIDEO_1280X720),
            wire::WireField::varint(2, VIDEO_FPS_30),
            wire::WireField::varint(5, 120),
        ]);
        let sink = wire::encode_fields(&[
            wire::WireField::varint(7, DISPLAY_TYPE_MAIN),
            wire::WireField::len(4, vc_480),
            wire::WireField::len(4, vc_720),
        ]);
        let video_svc = wire::encode_fields(&[
            wire::WireField::varint(1, 3),
            wire::WireField::len(3, sink),
        ]);
        let sensor_src = wire::encode_fields(&[
            wire::WireField::len(1, wire::encode_fields(&[wire::WireField::varint(1, SENSOR_LOCATION)])),
            wire::WireField::len(1, wire::encode_fields(&[wire::WireField::varint(1, SENSOR_SPEED)])),
            wire::WireField::len(
                1,
                wire::encode_fields(&[wire::WireField::varint(1, SENSOR_DRIVING_STATUS_DATA)]),
            ),
            wire::WireField::len(1, wire::encode_fields(&[wire::WireField::varint(1, SENSOR_GEAR)])),
        ]);
        let sensor_svc = wire::encode_fields(&[
            wire::WireField::varint(1, 2),
            wire::WireField::len(2, sensor_src),
        ]);
        let mut sdr = MESSAGE_SERVICE_DISCOVERY_RESPONSE.to_be_bytes().to_vec();
        sdr.extend_from_slice(&wire::encode_fields(&[
            wire::WireField::len(1, video_svc),
            wire::WireField::len(1, sensor_svc),
        ]));
        sdr
    }

    fn build_location_bytes(lat_e7: i32, lon_e7: i32) -> Vec<u8> {
        wire::encode_fields(&[
            wire::WireField::varint(1, 1_798_000_000_000),
            wire::WireField::varint(2, lat_e7 as i64 as u64),
            wire::WireField::varint(3, lon_e7 as i64 as u64),
            wire::WireField::varint(4, 3_500),
            wire::WireField::varint(5, 1_200),
            wire::WireField::varint(6, 24_000),
            wire::WireField::varint(7, 90_000_000),
        ])
    }

    fn build_focus_msg(mode: u64) -> Vec<u8> {
        let mut out = MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION.to_be_bytes().to_vec();
        out.extend_from_slice(&wire::encode_fields(&[
            wire::WireField::varint(1, mode),
            wire::WireField::varint(2, 1),
        ]));
        out
    }

    #[test]
    fn tcp_relay_patches_sdr_emits_geometry_and_shuts_down_cleanly() {
        let upstream = StdListener::bind("127.0.0.1:0").unwrap();
        let upstream_port = upstream.local_addr().unwrap().port();

        let observed_geom: Arc<Mutex<Option<NegotiatedGeometry>>> = Arc::new(Mutex::new(None));
        let observed_clone = observed_geom.clone();
        let cb: GeometryCallback = Arc::new(move |g| {
            *observed_clone.lock().unwrap() = Some(g);
        });

        let handle = start_proxy(
            0,
            "127.0.0.1".to_string(),
            upstream_port,
            PatchOpts {
                passenger_mode: true,
                pref_width: 1280,
                pref_height: 720,
                pref_fps: 60,
                dpi_override: 145,
                solar_night_mode: false,
                solar_coords: None,
            },
            Some(cb),
        )
        .unwrap();

        let proxy_addr = handle.bound_addr();

        let car_thread = std::thread::spawn(move || {
            let (mut sock, _) = upstream.accept().unwrap();
            let sdr_payload = build_test_sdr();
            let mut framed = Vec::new();
            frame::encode_frame(&mut framed, 0, FIRST | LAST, 0, &sdr_payload).unwrap();

            let mut batch_payload = SENSOR_MESSAGE_BATCH.to_be_bytes().to_vec();
            batch_payload.extend_from_slice(&wire::encode_fields(&[wire::WireField::len(
                13,
                wire::encode_fields(&[wire::WireField::varint(1, 31)]),
            )]));
            frame::encode_frame(&mut framed, 2, FIRST | LAST, 0, &batch_payload).unwrap();

            sock.write_all(&framed).unwrap();
            sock.flush().unwrap();
            std::thread::sleep(Duration::from_millis(150));
        });

        let mut client = StdStream::connect(proxy_addr).unwrap();
        client
            .set_read_timeout(Some(Duration::from_secs(3)))
            .unwrap();
        let mut rx = Vec::new();
        let mut buf = [0u8; 4096];
        let mut parsed_frames = Vec::new();
        while parsed_frames.len() < 2 {
            let n = client.read(&mut buf).unwrap();
            assert!(n > 0);
            rx.extend_from_slice(&buf[..n]);
            while let Some(h) = frame::parse(&rx) {
                let payload = rx[h.hlen..h.total_frame_len()].to_vec();
                parsed_frames.push((h.ch, payload));
                rx.drain(..h.total_frame_len());
            }
        }

        let geom = observed_geom.lock().unwrap().expect("geometry callback fired");
        assert_eq!(
            geom,
            NegotiatedGeometry {
                width: 1280,
                height: 720,
                view_width: 1280,
                view_height: 720,
                dpi: 145,
                fps: 60,
            }
        );

        assert_eq!(parsed_frames[1].0, 2);
        let batch_fields = wire::decode_fields(&parsed_frames[1].1[2..]).unwrap();
        let ds_bytes = batch_fields[0].as_bytes().unwrap();
        assert_eq!(
            wire::get_varint(&wire::decode_fields(ds_bytes).unwrap(), 1),
            Some(DRIVE_STATUS_UNRESTRICTED)
        );

        drop(client);
        car_thread.join().unwrap();
        handle.update_config(false, 130);
        handle.stop();
    }

    #[test]
    fn dual_tls12_mitm_patches_encrypted_sdr_sensor_batch_and_solar_night_mode() {
        let certs = testdata_certs_dir();
        assert!(
            certs.join("md_cert.pem").exists() && certs.join("hu_cert.pem").exists(),
            "testdata PEM certs missing at {}",
            certs.display()
        );

        let (car_peer, car_sock) = tcp_pair();
        let (phone_peer, phone_sock) = tcp_pair();

        let observed_geom: Arc<Mutex<Option<NegotiatedGeometry>>> = Arc::new(Mutex::new(None));
        let geom_clone = observed_geom.clone();
        let cb: GeometryCallback = Arc::new(move |g| {
            *geom_clone.lock().unwrap() = Some(g);
        });

        let certs_proxy = certs.clone();
        let proxy_thread = std::thread::spawn(move || {
            run_session_std(
                phone_sock,
                car_sock,
                Some(&certs_proxy),
                PatchOpts {
                    passenger_mode: true,
                    pref_width: 1280,
                    pref_height: 720,
                    pref_fps: 60,
                    dpi_override: 145,
                    solar_night_mode: true,
                    // Leave solar_coords None so Patcher resolves coordinates from LocationData GPS!
                    solar_coords: None,
                },
                Some(cb),
            )
        });

        let expected_loc = build_location_bytes(-282_400_000, -486_700_000);
        let expected_loc_phone = expected_loc.clone();
        let certs_phone = certs.clone();

        let phone_thread = std::thread::spawn(move || {
            let mut p = TlsPeer::phone(phone_peer, &certs_phone);

            // 1. Receive encrypted ServiceDiscoveryResponse patched to 720p60 + DPI 145 + SENSOR_NIGHT_MODE
            let (ch, flags, sdr) = p.recv_msg();
            assert_eq!(ch, 0);
            assert_ne!(flags & ENCRYPTED, 0);
            assert_eq!(
                u16::from_be_bytes([sdr[0], sdr[1]]),
                MESSAGE_SERVICE_DISCOVERY_RESPONSE
            );
            let sdr_fields = wire::decode_fields(&sdr[2..]).unwrap();
            let video_svc = wire::decode_fields(sdr_fields[0].as_bytes().unwrap()).unwrap();
            let sink = wire::decode_fields(
                video_svc
                    .iter()
                    .find(|f| f.field_number == 3)
                    .unwrap()
                    .as_bytes()
                    .unwrap(),
            )
            .unwrap();
            let first_vc = sink
                .iter()
                .find(|f| f.field_number == 4)
                .unwrap()
                .as_bytes()
                .unwrap();
            let vc_geom = crate::patch::geometry_from_video_config(first_vc).unwrap();
            assert_eq!((vc_geom.width, vc_geom.height, vc_geom.fps, vc_geom.dpi), (1280, 720, 60, 145));

            let sensor_svc = wire::decode_fields(sdr_fields[1].as_bytes().unwrap()).unwrap();
            let src = wire::decode_fields(
                sensor_svc
                    .iter()
                    .find(|f| f.field_number == 2)
                    .unwrap()
                    .as_bytes()
                    .unwrap(),
            )
            .unwrap();
            let sensor_types: Vec<u64> = src
                .iter()
                .filter(|f| f.field_number == 1)
                .map(|f| wire::get_varint(&wire::decode_fields(f.as_bytes().unwrap()).unwrap(), 1).unwrap())
                .collect();
            assert!(sensor_types.contains(&SENSOR_LOCATION));
            assert!(sensor_types.contains(&SENSOR_NIGHT_MODE));
            assert!(!sensor_types.contains(&SENSOR_SPEED));

            // 2. Receive encrypted SensorBatch: DrivingStatus -> UNRESTRICTED, Gear -> PARK,
            //    LocationData byte-for-byte identical, and solar NightModeData fallback appended!
            let (ch, flags, batch) = p.recv_msg();
            assert_eq!(ch, 2);
            assert_ne!(flags & ENCRYPTED, 0);
            assert_eq!(u16::from_be_bytes([batch[0], batch[1]]), SENSOR_MESSAGE_BATCH);

            let bf = wire::decode_fields(&batch[2..]).unwrap();
            let got_loc = bf.iter().find(|f| f.field_number == 1).unwrap().as_bytes().unwrap();
            assert_eq!(got_loc, expected_loc_phone.as_slice(), "LocationData must be preserved byte-for-byte");

            let got_ds = wire::get_varint(
                &wire::decode_fields(bf.iter().find(|f| f.field_number == 13).unwrap().as_bytes().unwrap()).unwrap(),
                1,
            );
            assert_eq!(got_ds, Some(DRIVE_STATUS_UNRESTRICTED));

            let got_gear = wire::get_varint(
                &wire::decode_fields(bf.iter().find(|f| f.field_number == 8).unwrap().as_bytes().unwrap()).unwrap(),
                1,
            );
            assert_eq!(got_gear, Some(GEAR_PARK));

            let got_nm = wire::get_varint(
                &wire::decode_fields(bf.iter().find(|f| f.field_number == 10).unwrap().as_bytes().unwrap()).unwrap(),
                1,
            );
            let expected_night = crate::night_mode::current_is_night(
                crate::night_mode::NightMode::Auto,
                Some((-28.24, -48.67)),
            )
            .expect("system clock >= 2026-01-01");
            assert_eq!(got_nm, Some(u64::from(expected_night)));

            // 3. Verify arbitrary encrypted multi-frame payload on non-patched channel (40 KB -> 16_120/16_124)
            let (ch, flags, big_rx) = p.recv_msg();
            assert_eq!(ch, 5);
            assert_ne!(flags & ENCRYPTED, 0);
            assert_eq!(big_rx.len(), 40_000);
            assert!(big_rx.iter().enumerate().all(|(i, &b)| b == (i as u8)));

            // Reply encrypted pong to car
            p.send(5, ONE_ENC, 0, b"\x00\x0bpong");
        });

        let mut c = TlsPeer::car(car_peer, &certs);
        c.send_msg(0, ENCRYPTED, &build_test_sdr());

        let mut batch = SENSOR_MESSAGE_BATCH.to_be_bytes().to_vec();
        batch.extend_from_slice(&wire::encode_fields(&[
            wire::WireField::len(1, expected_loc),
            wire::WireField::len(8, wire::encode_fields(&[wire::WireField::varint(1, GEAR_DRIVE)])),
            wire::WireField::len(13, wire::encode_fields(&[wire::WireField::varint(1, 31)])),
        ]));
        c.send_msg(2, ENCRYPTED, &batch);

        let big: Vec<u8> = (0..40_000u32).map(|i| i as u8).collect();
        c.send_msg(5, ENCRYPTED, &big);

        let (h, pong) = c.recv();
        assert_eq!((h.ch, h.flags, pong.as_slice()), (5, ONE_ENC, &b"\x00\x0bpong"[..]));

        let _ = c.sock.shutdown(Shutdown::Write);
        drop(c);
        phone_thread.join().unwrap();
        proxy_thread.join().unwrap().unwrap();

        let geom = observed_geom.lock().unwrap().expect("geometry callback fired over TLS");
        assert_eq!((geom.width, geom.height, geom.fps, geom.dpi), (1280, 720, 60, 145));
    }

    #[test]
    fn dual_tls12_video_focus_native_projected_and_idr_recovery_over_encrypted_channel() {
        let certs = testdata_certs_dir();
        let (car_peer, car_sock) = tcp_pair();
        let (phone_peer, phone_sock) = tcp_pair();

        let certs_proxy = certs.clone();
        let proxy_thread = std::thread::spawn(move || {
            run_session_std(
                phone_sock,
                car_sock,
                Some(&certs_proxy),
                PatchOpts::default(),
                None,
            )
        });

        let sps_pps = vec![
            0, 0, 0, 1, 0x67, 0x42, 0xc0, 0x1f, 0, 0, 0, 1, 0x68, 0xce, 0x38, 0x80,
        ];
        let sps_pps_phone = sps_pps.clone();
        let idr_slice_only = vec![0, 0, 0, 1, 0x65, 0x88, 0x84, 0x21, 0x99, 0xaa];
        let idr_phone = idr_slice_only.clone();

        let focus_native = build_focus_msg(VIDEO_FOCUS_NATIVE);
        let focus_projected = build_focus_msg(VIDEO_FOCUS_PROJECTED);
        let focus_native_phone = focus_native.clone();
        let focus_projected_phone = focus_projected.clone();

        let certs_phone = certs.clone();
        let phone_thread = std::thread::spawn(move || {
            let mut p = TlsPeer::phone(phone_peer, &certs_phone);

            // 1. Receive SDR (discovers video channel = 3)
            let (ch, _, _) = p.recv_msg();
            assert_eq!(ch, 0);

            // 2. Send encrypted MEDIA_MESSAGE_CODEC_CONFIG with SPS+PPS on video channel 3
            let mut cfg = MEDIA_MESSAGE_CODEC_CONFIG.to_be_bytes().to_vec();
            cfg.extend_from_slice(&sps_pps_phone);
            p.send_msg(3, ENCRYPTED, &cfg);

            // 3. Receive VIDEO_FOCUS_NATIVE verbatim (MyLink 3 safety invariant!)
            let (ch, flags, got_native) = p.recv_msg();
            assert_eq!(ch, 3);
            assert_ne!(flags & ENCRYPTED, 0);
            assert_eq!(got_native, focus_native_phone, "VIDEO_FOCUS_NATIVE must pass through byte-for-byte");

            // 4. Receive VIDEO_FOCUS_PROJECTED verbatim (arms keyframe recovery!)
            let (ch, flags, got_proj) = p.recv_msg();
            assert_eq!(ch, 3);
            assert_ne!(flags & ENCRYPTED, 0);
            assert_eq!(got_proj, focus_projected_phone, "VIDEO_FOCUS_PROJECTED must pass through byte-for-byte");

            // 5. Send encrypted multi-frame (> 16_120B) IDR video frame WITHOUT inline SPS
            let mut data_msg = Vec::new();
            data_msg.extend_from_slice(&MEDIA_MESSAGE_DATA.to_be_bytes());
            data_msg.extend_from_slice(&987_654u64.to_be_bytes());
            data_msg.extend_from_slice(&idr_phone);
            data_msg.extend(std::iter::repeat(0x55u8).take(20_000));
            p.send_msg(3, ENCRYPTED, &data_msg);
        });

        let mut c = TlsPeer::car(car_peer, &certs);

        // 1. Car sends encrypted SDR (main video channel = 3)
        c.send_msg(0, ENCRYPTED, &build_test_sdr());

        // 2. Car receives phone's encrypted CODEC_CONFIG
        let (ch, flags, rx_cfg) = c.recv_msg();
        assert_eq!(ch, 3);
        assert_ne!(flags & ENCRYPTED, 0);
        assert_eq!(&rx_cfg[2..], sps_pps.as_slice());

        // 3. Car switches to reverse camera (VIDEO_FOCUS_NATIVE) then back (VIDEO_FOCUS_PROJECTED)
        c.send_msg(3, ENCRYPTED, &focus_native);
        c.send_msg(3, ENCRYPTED, &focus_projected);

        // 4. Car receives recovered encrypted IDR frame -> MUST have cached SPS+PPS prepended!
        let (ch, flags, rx_video) = c.recv_msg();
        assert_eq!(ch, 3);
        assert_ne!(flags & ENCRYPTED, 0);
        assert_eq!(u16::from_be_bytes([rx_video[0], rx_video[1]]), MEDIA_MESSAGE_DATA);
        assert_eq!(u64::from_be_bytes(rx_video[2..10].try_into().unwrap()), 987_654);

        let au = &rx_video[MEDIA_DATA_HDR..];
        assert!(h264::has_sps(au), "recovered IDR MUST carry prepended SPS");
        assert!(h264::has_idr(au), "recovered IDR MUST retain IDR slice");
        assert_eq!(&au[..sps_pps.len()], sps_pps.as_slice());
        assert_eq!(
            &au[sps_pps.len()..sps_pps.len() + idr_slice_only.len()],
            idr_slice_only.as_slice()
        );

        let _ = c.sock.shutdown(Shutdown::Write);
        drop(c);
        phone_thread.join().unwrap();
        proxy_thread.join().unwrap().unwrap();
    }

    #[test]
    fn start_proxy_with_tls_end_to_end_and_rejects_missing_certs() {
        // Nonexistent certs_dir must fail fast before binding
        let bad = start_proxy_with_tls(
            0,
            "127.0.0.1".to_string(),
            5288,
            Some(PathBuf::from("nonexistent-certs-dir-12345")),
            PatchOpts::default(),
            None,
        );
        assert!(bad.is_err());

        let certs = testdata_certs_dir();
        let upstream = StdListener::bind("127.0.0.1:0").unwrap();
        let upstream_port = upstream.local_addr().unwrap().port();

        let handle = start_proxy_with_tls(
            0,
            "127.0.0.1".to_string(),
            upstream_port,
            Some(certs.clone()),
            PatchOpts {
                passenger_mode: true,
                pref_width: 1280,
                pref_height: 720,
                pref_fps: 60,
                dpi_override: 145,
                solar_night_mode: false,
                solar_coords: None,
            },
            None,
        )
        .unwrap();
        let proxy_addr = handle.bound_addr();

        let certs_car = certs.clone();
        let car_thread = std::thread::spawn(move || {
            let (sock, _) = upstream.accept().unwrap();
            sock.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
            let mut c = TlsPeer::car(sock, &certs_car);
            c.send_msg(0, ENCRYPTED, &build_test_sdr());
            let (h, pong) = c.recv();
            assert_eq!((h.ch, h.flags, pong.as_slice()), (4, ONE_ENC, &b"ok"[..]));
            let _ = c.sock.shutdown(Shutdown::Write);
        });

        let phone_sock = StdStream::connect(proxy_addr).unwrap();
        phone_sock
            .set_read_timeout(Some(Duration::from_secs(5)))
            .unwrap();
        let mut p = TlsPeer::phone(phone_sock, &certs);
        let (ch, flags, sdr) = p.recv_msg();
        assert_eq!(ch, 0);
        assert_ne!(flags & ENCRYPTED, 0);
        assert_eq!(
            u16::from_be_bytes([sdr[0], sdr[1]]),
            MESSAGE_SERVICE_DISCOVERY_RESPONSE
        );
        p.send(4, ONE_ENC, 0, b"ok");
        drop(p);

        car_thread.join().unwrap();
        handle.stop();
    }

    #[test]
    fn auth_complete_rejection_surfaces_error() {
        // AUTH_COMPLETE (msg_id=4) with AuthResponse { status = -3 }
        const AUTH_FAIL: &[u8] = &[
            0, 4, 0x08, 0xfd, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0x01,
        ];

        let certs = testdata_certs_dir();
        let (car_peer, car_sock) = tcp_pair();
        let (phone_peer, phone_sock) = tcp_pair();

        let certs_proxy = certs.clone();
        let proxy_thread = std::thread::spawn(move || {
            run_session_std(phone_sock, car_sock, Some(&certs_proxy), PatchOpts::default(), None)
        });

        let certs_phone = certs.clone();
        let phone_thread = std::thread::spawn(move || {
            let mut p = TlsPeer::new(phone_peer, tls::server_from_dir(&certs_phone).unwrap());
            assert_eq!(p.recv().1, VERSION_REQ);
            p.send(0, FIRST | LAST, 0, VERSION_RESP);
            p.handshake();
            // Proxy closes on car auth failure; ignore subsequent EOF
            let _ = p.sock.read(&mut [0u8; 64]);
        });

        let mut c = TlsPeer::new(car_peer, tls::client_from_dir(&certs).unwrap());
        c.send(0, FIRST | LAST, 0, VERSION_REQ);
        assert_eq!(c.recv().1, VERSION_RESP);
        c.handshake();
        c.send(0, FIRST | LAST, 0, AUTH_FAIL);

        let err = proxy_thread
            .join()
            .unwrap()
            .expect_err("expected auth rejection error");
        assert!(
            err.to_string().contains("AuthResponse.status=-3"),
            "unexpected error: {err}"
        );
        drop(c);
        phone_thread.join().unwrap();
    }
}
