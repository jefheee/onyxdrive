//! OnyxDrive native Android Auto wireless MITM proxy core (`libonyx_proxy.so`).
//!
//! Exports the exact JNI interface expected by `com.onyxdrive.proxy.NativeProxyBridge`:
//! - `nativeStartProxy(listenPort, targetHost, targetPort, passengerMode, prefWidth, prefHeight, prefFps, dpiOverride) -> Long`
//! - `nativeStartProxyWithTls(listenPort, targetHost, targetPort, certsDir, passengerMode, prefWidth, prefHeight, prefFps, dpiOverride, solarNightMode, lat, lon) -> Long`
//! - `nativeRunSessionFd(carFd, phoneFd, certsDir, passengerMode, prefWidth, prefHeight, prefFps, dpiOverride, solarNightMode, lat, lon) -> Int`
//! - `nativeStopProxy(handle)`
//! - `nativeUpdateConfig(handle, passengerMode, dpiOverride)`
//! - `nativeVersion() -> String`
//! - Invokes static `NativeProxyBridge.onGeometryChanged(IIIII)V` on geometry negotiation.

pub mod frame;
pub mod h264;
pub mod night_mode;
pub mod overlay;
pub mod patch;
pub mod proxy;
pub mod tls;

use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jdouble, jint, jlong, JNI_TRUE};
use jni::{JNIEnv, JavaVM};
use log::{error, info, warn};
use patch::{solar_coords_from_lat_lon, NegotiatedGeometry, PatchOpts};
use proxy::{GeometryCallback, ProxyHandle};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::{Arc, Once};

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;

pub const VERSION: &str = "0.2.0-onyxdrive-tls";

#[cfg(target_os = "android")]
mod android_log {
    use log::{Level, LevelFilter, Log, Metadata, Record};
    use std::ffi::{c_char, c_int, CStr, CString};

    #[link(name = "log")]
    extern "C" {
        fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }

    struct Logcat;

    impl Log for Logcat {
        fn enabled(&self, metadata: &Metadata) -> bool {
            metadata.level() <= log::max_level()
        }

        fn log(&self, record: &Record) {
            let prio = match record.level() {
                Level::Trace => 2,
                Level::Debug => 3,
                Level::Info => 4,
                Level::Warn => 5,
                Level::Error => 6,
            };
            let text =
                CString::new(record.args().to_string().replace('\0', " ")).unwrap_or_default();
            const TAG: &CStr = c"OnyxProxyCore";
            // SAFETY: Both pointers are valid NUL-terminated C strings for the call duration.
            unsafe {
                __android_log_write(prio, TAG.as_ptr(), text.as_ptr());
            }
        }

        fn flush(&self) {}
    }

    pub fn init() {
        static LOGGER: Logcat = Logcat;
        if log::set_logger(&LOGGER).is_ok() {
            log::set_max_level(if cfg!(debug_assertions) {
                LevelFilter::Debug
            } else {
                LevelFilter::Info
            });
        }
    }
}

fn init_logging() {
    static INIT: Once = Once::new();
    INIT.call_once(|| {
        #[cfg(target_os = "android")]
        android_log::init();
    });
}

fn parse_optional_certs_dir<'local>(
    env: &mut JNIEnv<'local>,
    certs_dir: &JString<'local>,
) -> std::result::Result<Option<PathBuf>, String> {
    if certs_dir.is_null() {
        return Ok(None);
    }
    let raw: String = match env.get_string(certs_dir) {
        Ok(s) => s.into(),
        Err(e) => {
            let _ = env.exception_clear();
            return Err(format!("invalid certs_dir string: {e}"));
        }
    };
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        Ok(None)
    } else {
        Ok(Some(PathBuf::from(trimmed)))
    }
}

fn build_patch_opts(
    passenger_mode: jboolean,
    pref_width: jint,
    pref_height: jint,
    pref_fps: jint,
    dpi_override: jint,
    solar_night_mode: jboolean,
    lat: jdouble,
    lon: jdouble,
) -> PatchOpts {
    PatchOpts {
        passenger_mode: passenger_mode == JNI_TRUE,
        pref_width: if pref_width > 0 { pref_width } else { 1280 },
        pref_height: if pref_height > 0 { pref_height } else { 720 },
        pref_fps: if pref_fps > 0 { pref_fps } else { 60 },
        dpi_override,
        solar_night_mode: solar_night_mode == JNI_TRUE,
        solar_coords: solar_coords_from_lat_lon(lat, lon),
    }
}

fn make_geometry_callback(env: &mut JNIEnv) -> Option<GeometryCallback> {
    let vm: JavaVM = env.get_java_vm().ok()?;
    let bridge_class = match env.find_class("com/onyxdrive/proxy/NativeProxyBridge") {
        Ok(cls) => cls,
        Err(e) => {
            let _ = env.exception_clear();
            warn!("jni: could not resolve NativeProxyBridge class: {e}");
            return None;
        }
    };
    let global_class: GlobalRef = match env.new_global_ref(bridge_class) {
        Ok(g) => g,
        Err(e) => {
            let _ = env.exception_clear();
            warn!("jni: could not create GlobalRef for NativeProxyBridge: {e}");
            return None;
        }
    };

    Some(Arc::new(move |geom: NegotiatedGeometry| {
        let Ok(mut env) = vm.attach_current_thread() else {
            warn!("jni: failed to attach thread for onGeometryChanged");
            return;
        };
        let cls: &JClass = global_class.as_obj().into();
        let args = [
            JValue::Int(geom.width),
            JValue::Int(geom.height),
            JValue::Int(geom.view_width),
            JValue::Int(geom.view_height),
            JValue::Int(geom.dpi),
        ];
        if let Err(e) = env.call_static_method(cls, "onGeometryChanged", "(IIIII)V", &args) {
            warn!("jni: onGeometryChanged upcall failed: {e}");
            if env.exception_check().unwrap_or(false) {
                let _ = env.exception_clear();
            }
        }
    }))
}

#[no_mangle]
pub extern "system" fn Java_com_onyxdrive_proxy_NativeProxyBridge_nativeStartProxy<'local>(
    mut env: JNIEnv<'local>,
    _class_or_obj: JObject<'local>,
    listen_port: jint,
    target_host: JString<'local>,
    target_port: jint,
    passenger_mode: jboolean,
    pref_width: jint,
    pref_height: jint,
    pref_fps: jint,
    dpi_override: jint,
) -> jlong {
    init_logging();
    catch_unwind(AssertUnwindSafe(|| {
        let host: String = match env.get_string(&target_host) {
            Ok(s) => s.into(),
            Err(e) => {
                let _ = env.exception_clear();
                error!("jni: invalid target_host string: {e}");
                return 0;
            }
        };
        let Ok(listen_u16) = u16::try_from(listen_port) else {
            error!("jni: invalid listen_port={listen_port}");
            return 0;
        };
        let Ok(target_u16) = u16::try_from(target_port) else {
            error!("jni: invalid target_port={target_port}");
            return 0;
        };

        let opts = build_patch_opts(
            passenger_mode,
            pref_width,
            pref_height,
            pref_fps,
            dpi_override,
            0,
            f64::NAN,
            f64::NAN,
        );

        let on_geometry = make_geometry_callback(&mut env);

        match proxy::start_proxy(listen_u16, host, target_u16, opts, on_geometry) {
            Ok(handle) => {
                let ptr = Box::into_raw(Box::new(handle));
                info!("jni: started cleartext proxy handle={ptr:?}");
                ptr as jlong
            }
            Err(e) => {
                error!("jni: failed to start proxy: {e}");
                0
            }
        }
    }))
    .unwrap_or(0)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_onyxdrive_proxy_NativeProxyBridge_nativeStartProxyWithTls<'local>(
    mut env: JNIEnv<'local>,
    _class_or_obj: JObject<'local>,
    listen_port: jint,
    target_host: JString<'local>,
    target_port: jint,
    certs_dir: JString<'local>,
    passenger_mode: jboolean,
    pref_width: jint,
    pref_height: jint,
    pref_fps: jint,
    dpi_override: jint,
    solar_night_mode: jboolean,
    lat: jdouble,
    lon: jdouble,
) -> jlong {
    init_logging();
    catch_unwind(AssertUnwindSafe(|| {
        let host: String = match env.get_string(&target_host) {
            Ok(s) => s.into(),
            Err(e) => {
                let _ = env.exception_clear();
                error!("jni: invalid target_host string: {e}");
                return 0;
            }
        };
        let Ok(listen_u16) = u16::try_from(listen_port) else {
            error!("jni: invalid listen_port={listen_port}");
            return 0;
        };
        let Ok(target_u16) = u16::try_from(target_port) else {
            error!("jni: invalid target_port={target_port}");
            return 0;
        };
        let certs = match parse_optional_certs_dir(&mut env, &certs_dir) {
            Ok(c) => c,
            Err(e) => {
                error!("jni: {e}");
                return 0;
            }
        };

        let opts = build_patch_opts(
            passenger_mode,
            pref_width,
            pref_height,
            pref_fps,
            dpi_override,
            solar_night_mode,
            lat,
            lon,
        );

        let on_geometry = make_geometry_callback(&mut env);

        match proxy::start_proxy_with_tls(listen_u16, host, target_u16, certs, opts, on_geometry) {
            Ok(handle) => {
                let ptr = Box::into_raw(Box::new(handle));
                info!("jni: started TLS MITM proxy handle={ptr:?}");
                ptr as jlong
            }
            Err(e) => {
                error!("jni: failed to start TLS MITM proxy: {e}");
                0
            }
        }
    }))
    .unwrap_or(0)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_onyxdrive_proxy_NativeProxyBridge_nativeRunSessionFd<'local>(
    mut env: JNIEnv<'local>,
    _class_or_obj: JObject<'local>,
    car_fd: jint,
    phone_fd: jint,
    certs_dir: JString<'local>,
    passenger_mode: jboolean,
    pref_width: jint,
    pref_height: jint,
    pref_fps: jint,
    dpi_override: jint,
    solar_night_mode: jboolean,
    lat: jdouble,
    lon: jdouble,
) -> jint {
    init_logging();
    #[cfg(not(unix))]
    {
        let _ = (
            &mut env,
            car_fd,
            phone_fd,
            certs_dir,
            passenger_mode,
            pref_width,
            pref_height,
            pref_fps,
            dpi_override,
            solar_night_mode,
            lat,
            lon,
        );
        warn!("jni: nativeRunSessionFd is only supported on Unix/Android targets");
        return -1;
    }

    #[cfg(unix)]
    {
        use std::os::unix::io::FromRawFd;

        catch_unwind(AssertUnwindSafe(|| {
            if car_fd < 0 || phone_fd < 0 {
                error!("jni: invalid socket fd car_fd={car_fd} phone_fd={phone_fd}");
                return -1;
            }
            // SAFETY: Caller transfers ownership of two open TCP socket file descriptors.
            // Wrap immediately so both FDs are always closed even if later checks fail.
            let (car, phone) = unsafe {
                (
                    std::net::TcpStream::from_raw_fd(car_fd),
                    std::net::TcpStream::from_raw_fd(phone_fd),
                )
            };

            let certs = match parse_optional_certs_dir(&mut env, &certs_dir) {
                Ok(c) => c,
                Err(e) => {
                    error!("jni: {e}");
                    return -1;
                }
            };

            let opts = build_patch_opts(
                passenger_mode,
                pref_width,
                pref_height,
                pref_fps,
                dpi_override,
                solar_night_mode,
                lat,
                lon,
            );
            let on_geometry = make_geometry_callback(&mut env);

            match proxy::run_session_std(phone, car, certs.as_deref(), opts, on_geometry) {
                Ok(()) => 0,
                Err(e) => {
                    error!("jni: nativeRunSessionFd session failed: {e}");
                    -1
                }
            }
        }))
        .unwrap_or(-1)
    }
}

#[no_mangle]
pub extern "system" fn Java_com_onyxdrive_proxy_NativeProxyBridge_nativeStopProxy<'local>(
    _env: JNIEnv<'local>,
    _class_or_obj: JObject<'local>,
    handle: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if handle == 0 {
            return;
        }
        // SAFETY: `handle` was created by `Box::into_raw(Box::new(ProxyHandle))` in
        // `nativeStartProxy` / `nativeStartProxyWithTls` and is consumed once here.
        let boxed = unsafe { Box::from_raw(handle as *mut ProxyHandle) };
        boxed.stop();
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_onyxdrive_proxy_NativeProxyBridge_nativeUpdateConfig<'local>(
    _env: JNIEnv<'local>,
    _class_or_obj: JObject<'local>,
    handle: jlong,
    passenger_mode: jboolean,
    dpi_override: jint,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if handle == 0 {
            return;
        }
        // SAFETY: `handle` is a live `ProxyHandle` pointer until `nativeStopProxy` is called.
        let proxy = unsafe { &*(handle as *const ProxyHandle) };
        proxy.update_config(passenger_mode == JNI_TRUE, dpi_override);
    }));
}

#[no_mangle]
pub extern "system" fn Java_com_onyxdrive_proxy_NativeProxyBridge_nativeVersion<'local>(
    env: JNIEnv<'local>,
    _class_or_obj: JObject<'local>,
) -> JString<'local> {
    init_logging();
    catch_unwind(AssertUnwindSafe(|| {
        env.new_string(VERSION).unwrap_or_default()
    }))
    .unwrap_or_default()
}
