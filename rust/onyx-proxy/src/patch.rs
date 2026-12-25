//! Zero-protoc, unknown-field-preserving AAP Protobuf wire interceptor & patcher.
//!
//! Responsibilities:
//! 1. **DrivingStatus / Passenger Mode:** When enabled, rewrites `SensorBatch` driving status
//!    to `DRIVE_STATUS_UNRESTRICTED (0)`, gear to `GEAR_PARK`, parking brake to `true`, and
//!    speed sensor to `0`, while **strictly preserving GPS `LocationData` and `GpsSatelliteData`**
//!    so Waze and Google Maps remain 100% accurate.
//! 2. **8" Display, 60fps & DPI Override:** Patches `ServiceDiscoveryResponse` main
//!    `MediaSinkService` `VideoConfiguration` entries to prioritize `1280x720@60fps` (or
//!    configured preference) with a safe `800x480` fallback, applies DPI override (`130`, `145`,
//!    `160`, or `0` = passthrough) with `AaUiDensity` guardrails, and extracts negotiated geometry.
//! 3. **MyLink 3 Safety Invariant:** NEVER modifies, blocks, or drops `VideoFocusNotification`
//!    or `VideoFocusRequestNotification` (`VIDEO_FOCUS_NATIVE` / `VIDEO_FOCUS_PROJECTED`).

use log::{info, warn};

// ControlMessageType (channel 0)
pub const MESSAGE_VERSION_REQUEST: u16 = 1;
pub const MESSAGE_VERSION_RESPONSE: u16 = 2;
pub const MESSAGE_ENCAPSULATED_SSL: u16 = 3;
pub const MESSAGE_AUTH_COMPLETE: u16 = 4;
pub const MESSAGE_SERVICE_DISCOVERY_REQUEST: u16 = 5;
pub const MESSAGE_SERVICE_DISCOVERY_RESPONSE: u16 = 6;
pub const MESSAGE_BYEBYE_REQUEST: u16 = 15;
pub const MESSAGE_BYEBYE_RESPONSE: u16 = 16;

// SensorMessageId
pub const SENSOR_MESSAGE_REQUEST: u16 = 32769;
pub const SENSOR_MESSAGE_RESPONSE: u16 = 32770;
pub const SENSOR_MESSAGE_BATCH: u16 = 32771;
pub const SENSOR_MESSAGE_ERROR: u16 = 32772;

// MediaMessageId
pub const MEDIA_MESSAGE_DATA: u16 = 0;
pub const MEDIA_MESSAGE_CODEC_CONFIG: u16 = 1;
pub const MEDIA_MESSAGE_SETUP: u16 = 32768;
pub const MEDIA_MESSAGE_START: u16 = 32769;
pub const MEDIA_MESSAGE_STOP: u16 = 32770;
pub const MEDIA_MESSAGE_CONFIG: u16 = 32771;
pub const MEDIA_MESSAGE_ACK: u16 = 32772;
pub const MEDIA_MESSAGE_VIDEO_FOCUS_REQUEST: u16 = 32775;
pub const MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION: u16 = 32776;

// SensorType
pub const SENSOR_LOCATION: u64 = 1;
pub const SENSOR_COMPASS: u64 = 2;
pub const SENSOR_SPEED: u64 = 3;
pub const SENSOR_RPM: u64 = 4;
pub const SENSOR_PARKING_BRAKE: u64 = 7;
pub const SENSOR_GEAR: u64 = 8;
pub const SENSOR_NIGHT_MODE: u64 = 10;
pub const SENSOR_DRIVING_STATUS_DATA: u64 = 13;
pub const SENSOR_DEAD_RECKONING_DATA: u64 = 14;
pub const SENSOR_ACCELEROMETER_DATA: u64 = 19;
pub const SENSOR_GYROSCOPE_DATA: u64 = 20;
pub const SENSOR_GPS_SATELLITE_DATA: u64 = 21;

// LocationCharacterization
pub const RAW_GPS_ONLY: u64 = 256;

// DrivingStatus
pub const DRIVE_STATUS_UNRESTRICTED: u64 = 0;
pub const DRIVE_STATUS_NO_VIDEO: u64 = 1;
pub const DRIVE_STATUS_NO_KEYBOARD_INPUT: u64 = 2;
pub const DRIVE_STATUS_NO_VOICE_INPUT: u64 = 4;
pub const DRIVE_STATUS_NO_CONFIG: u64 = 8;
pub const DRIVE_STATUS_LIMIT_MESSAGE_LEN: u64 = 16;

// Gear
pub const GEAR_DRIVE: u64 = 100;
pub const GEAR_PARK: u64 = 101;
pub const GEAR_REVERSE: u64 = 102;

// DisplayType
pub const DISPLAY_TYPE_MAIN: u64 = 0;
pub const DISPLAY_TYPE_CLUSTER: u64 = 1;
pub const DISPLAY_TYPE_AUXILIARY: u64 = 2;

// VideoCodecResolutionType
pub const VIDEO_800X480: u64 = 1;
pub const VIDEO_1280X720: u64 = 2;
pub const VIDEO_1920X1080: u64 = 3;
pub const VIDEO_2560X1440: u64 = 4;
pub const VIDEO_3840X2160: u64 = 5;
pub const VIDEO_720X1280: u64 = 6;
pub const VIDEO_1080X1920: u64 = 7;
pub const VIDEO_1440X2560: u64 = 8;
pub const VIDEO_2160X3840: u64 = 9;

// VideoFrameRateType
pub const VIDEO_FPS_60: u64 = 1;
pub const VIDEO_FPS_30: u64 = 2;

// VideoFocusMode
pub const VIDEO_FOCUS_PROJECTED: u64 = 1;
pub const VIDEO_FOCUS_NATIVE: u64 = 2;
pub const VIDEO_FOCUS_NATIVE_TRANSIENT: u64 = 3;
pub const VIDEO_FOCUS_PROJECTED_NO_INPUT_FOCUS: u64 = 4;

// AaUiDensity guardrails (matching Kotlin AaUiDensity in proxy-core)
const MIN_DPI: i32 = 120;
const MAX_DPI: i32 = 480;
const MIN_WIDTH_DP: i64 = 748;
const MIN_HEIGHT_DP: i64 = 450;

/// Minimal, unknown-field-preserving Protobuf binary wire codec.
pub mod wire {
    #[derive(Clone, Debug, PartialEq, Eq)]
    pub enum WireValue {
        Varint(u64),
        Fixed64([u8; 8]),
        Len(Vec<u8>),
        Fixed32([u8; 4]),
    }

    #[derive(Clone, Debug, PartialEq, Eq)]
    pub struct WireField {
        pub field_number: u32,
        pub value: WireValue,
    }

    impl WireField {
        pub fn varint(field_number: u32, v: u64) -> Self {
            Self {
                field_number,
                value: WireValue::Varint(v),
            }
        }

        pub fn len(field_number: u32, bytes: Vec<u8>) -> Self {
            Self {
                field_number,
                value: WireValue::Len(bytes),
            }
        }

        pub fn as_varint(&self) -> Option<u64> {
            match self.value {
                WireValue::Varint(v) => Some(v),
                _ => None,
            }
        }

        pub fn as_bytes(&self) -> Option<&[u8]> {
            match &self.value {
                WireValue::Len(b) => Some(b.as_slice()),
                _ => None,
            }
        }
    }

    pub fn read_varint(buf: &[u8], pos: &mut usize) -> Result<u64, &'static str> {
        let mut result: u64 = 0;
        let mut shift = 0u32;
        loop {
            let b = *buf.get(*pos).ok_or("truncated varint")?;
            *pos += 1;
            if shift >= 64 {
                return Err("varint overflow");
            }
            result |= u64::from(b & 0x7f) << shift;
            if b & 0x80 == 0 {
                return Ok(result);
            }
            shift += 7;
        }
    }

    pub fn write_varint(mut v: u64, out: &mut Vec<u8>) {
        while v >= 0x80 {
            out.push(((v as u8) & 0x7f) | 0x80);
            v >>= 7;
        }
        out.push(v as u8);
    }

    pub fn decode_fields(buf: &[u8]) -> Result<Vec<WireField>, &'static str> {
        let mut pos = 0;
        let mut fields = Vec::new();
        while pos < buf.len() {
            let tag = read_varint(buf, &mut pos)?;
            let wire_type = (tag & 0x07) as u8;
            let field_number = u32::try_from(tag >> 3).map_err(|_| "field number overflow")?;
            if field_number == 0 {
                return Err("invalid field number 0");
            }
            let value = match wire_type {
                0 => WireValue::Varint(read_varint(buf, &mut pos)?),
                1 => {
                    let end = pos.checked_add(8).ok_or("overflow")?;
                    let slice = buf.get(pos..end).ok_or("truncated fixed64")?;
                    let mut arr = [0u8; 8];
                    arr.copy_from_slice(slice);
                    pos = end;
                    WireValue::Fixed64(arr)
                }
                2 => {
                    let len = usize::try_from(read_varint(buf, &mut pos)?)
                        .map_err(|_| "length overflow")?;
                    let end = pos.checked_add(len).ok_or("overflow")?;
                    let slice = buf.get(pos..end).ok_or("truncated len-delimited field")?;
                    pos = end;
                    WireValue::Len(slice.to_vec())
                }
                5 => {
                    let end = pos.checked_add(4).ok_or("overflow")?;
                    let slice = buf.get(pos..end).ok_or("truncated fixed32")?;
                    let mut arr = [0u8; 4];
                    arr.copy_from_slice(slice);
                    pos = end;
                    WireValue::Fixed32(arr)
                }
                _ => return Err("unsupported protobuf wire type"),
            };
            fields.push(WireField {
                field_number,
                value,
            });
        }
        Ok(fields)
    }

    pub fn encode_fields(fields: &[WireField]) -> Vec<u8> {
        let mut out = Vec::new();
        for f in fields {
            let wire_type: u64 = match &f.value {
                WireValue::Varint(_) => 0,
                WireValue::Fixed64(_) => 1,
                WireValue::Len(_) => 2,
                WireValue::Fixed32(_) => 5,
            };
            write_varint((u64::from(f.field_number) << 3) | wire_type, &mut out);
            match &f.value {
                WireValue::Varint(v) => write_varint(*v, &mut out),
                WireValue::Fixed64(b) => out.extend_from_slice(b),
                WireValue::Len(b) => {
                    write_varint(b.len() as u64, &mut out);
                    out.extend_from_slice(b);
                }
                WireValue::Fixed32(b) => out.extend_from_slice(b),
            }
        }
        out
    }

    /// Reads the last varint value for `field_number` (Protobuf last-one-wins semantics).
    pub fn get_varint(fields: &[WireField], field_number: u32) -> Option<u64> {
        fields
            .iter()
            .rev()
            .find(|f| f.field_number == field_number)
            .and_then(WireField::as_varint)
    }

    /// Replaces the first matching varint field (and removes duplicates) or appends a new one.
    /// Returns true if the encoded value actually changed.
    pub fn set_varint(fields: &mut Vec<WireField>, field_number: u32, value: u64) -> bool {
        let mut found = false;
        let mut changed = false;
        let mut i = 0;
        while i < fields.len() {
            if fields[i].field_number == field_number {
                if !found {
                    found = true;
                    if fields[i].value != WireValue::Varint(value) {
                        fields[i].value = WireValue::Varint(value);
                        changed = true;
                    }
                    i += 1;
                } else {
                    fields.remove(i);
                    changed = true;
                }
            } else {
                i += 1;
            }
        }
        if !found {
            fields.push(WireField::varint(field_number, value));
            changed = true;
        }
        changed
    }
}

/// Runtime-configurable options for the AAP protobuf patcher.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct PatchOpts {
    pub passenger_mode: bool,
    pub pref_width: i32,
    pub pref_height: i32,
    pub pref_fps: i32,
    pub dpi_override: i32,
    /// Optional solar J2000 night-mode fallback (default `false`: car auto light sensor stays default).
    pub solar_night_mode: bool,
    /// Optional explicit `(lat_deg, lon_deg)` coordinates for solar night-mode calculation.
    /// When `None`, falls back to the last GPS coordinates seen in `LocationData`.
    pub solar_coords: Option<(f64, f64)>,
}

impl Default for PatchOpts {
    fn default() -> Self {
        Self {
            passenger_mode: true,
            pref_width: 1280,
            pref_height: 720,
            pref_fps: 60,
            dpi_override: 145,
            solar_night_mode: false,
            solar_coords: None,
        }
    }
}

/// Converts raw `(lat, lon)` degrees (e.g. from JNI `jdouble`) into validated coordinates.
/// Non-finite, out-of-range, or `(0.0, 0.0)` values are treated as unset (`None`) so `Patcher`
/// falls back to the car's live GPS `LocationData`.
pub fn solar_coords_from_lat_lon(lat: f64, lon: f64) -> Option<(f64, f64)> {
    if !lat.is_finite() || !lon.is_finite() {
        return None;
    }
    if !(-90.0..=90.0).contains(&lat) || !(-180.0..=180.0).contains(&lon) {
        return None;
    }
    if lat == 0.0 && lon == 0.0 {
        return None;
    }
    Some((lat, lon))
}

/// Negotiated display geometry reported back to `NativeProxyBridge.onGeometryChanged`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct NegotiatedGeometry {
    pub width: i32,
    pub height: i32,
    pub view_width: i32,
    pub view_height: i32,
    pub dpi: i32,
    pub fps: i32,
}

/// Maps AAP `VideoCodecResolutionType` enum values to pixel `(width, height)`.
pub fn resolution_enum_to_px(code: u64) -> (i32, i32) {
    match code {
        VIDEO_800X480 => (800, 480),
        VIDEO_1280X720 => (1280, 720),
        VIDEO_1920X1080 => (1920, 1080),
        VIDEO_2560X1440 => (2560, 1440),
        VIDEO_3840X2160 => (3840, 2160),
        VIDEO_720X1280 => (720, 1280),
        VIDEO_1080X1920 => (1080, 1920),
        VIDEO_1440X2560 => (1440, 2560),
        VIDEO_2160X3840 => (2160, 3840),
        _ => (800, 480),
    }
}

/// Maps requested pixel dimensions to AAP `VideoCodecResolutionType`.
pub fn px_to_resolution_enum(width: i32, height: i32) -> u64 {
    match (width, height) {
        (1280, 720) => VIDEO_1280X720,
        (1920, 1080) => VIDEO_1920X1080,
        (2560, 1440) => VIDEO_2560X1440,
        (3840, 2160) => VIDEO_3840X2160,
        (720, 1280) => VIDEO_720X1280,
        (1080, 1920) => VIDEO_1080X1920,
        (800, 480) => VIDEO_800X480,
        _ if width >= 1280 && height >= 720 => VIDEO_1280X720,
        _ => VIDEO_800X480,
    }
}

/// Computes a safe effective DPI respecting Android Auto's minimum logical canvas (`748x450dp`).
/// Returns `0` when `requested_dpi <= 0` (passthrough car default).
pub fn effective_dpi(requested_dpi: i32, width_px: i32, height_px: i32) -> i32 {
    if requested_dpi <= 0 {
        return 0;
    }
    let clamped = requested_dpi.clamp(MIN_DPI, MAX_DPI);
    if width_px <= 0 || height_px <= 0 {
        return clamped;
    }
    let width_limit = (i64::from(width_px) * 160) / MIN_WIDTH_DP;
    let height_limit = (i64::from(height_px) * 160) / MIN_HEIGHT_DP;
    let safe_limit = width_limit.min(height_limit).max(i64::from(MIN_DPI)) as i32;
    clamped.min(safe_limit)
}

/// Extracts `NegotiatedGeometry` from a single wire-encoded `VideoConfiguration`.
pub fn geometry_from_video_config(vc_bytes: &[u8]) -> Option<NegotiatedGeometry> {
    let fields = wire::decode_fields(vc_bytes).ok()?;
    let res_enum = wire::get_varint(&fields, 1).unwrap_or(VIDEO_800X480);
    let (width, height) = resolution_enum_to_px(res_enum);
    let fps = match wire::get_varint(&fields, 2).unwrap_or(VIDEO_FPS_60) {
        VIDEO_FPS_30 => 30,
        _ => 60,
    };
    let width_margin = wire::get_varint(&fields, 3).unwrap_or(0) as i32;
    let height_margin = wire::get_varint(&fields, 4).unwrap_or(0) as i32;
    let dpi = wire::get_varint(&fields, 5)
        .or_else(|| wire::get_varint(&fields, 9))
        .unwrap_or(160) as i32;
    let view_width = (width - width_margin).max(1);
    let view_height = (height - height_margin).max(1);
    Some(NegotiatedGeometry {
        width,
        height,
        view_width,
        view_height,
        dpi,
        fps,
    })
}

/// Stateful per-session AAP protobuf patcher.
#[derive(Debug)]
pub struct Patcher {
    opts: PatchOpts,
    sensor_channel: Option<u8>,
    video_channel: Option<u8>,
    video_geometries: Vec<NegotiatedGeometry>,
    last_geometry: Option<NegotiatedGeometry>,
    last_gps_coords: Option<(f64, f64)>,
    car_sent_night_mode: bool,
    solar_clock_override: Option<f64>,
}

impl Patcher {
    pub fn new(opts: PatchOpts) -> Self {
        Self {
            opts,
            sensor_channel: None,
            video_channel: None,
            video_geometries: Vec::new(),
            last_geometry: None,
            last_gps_coords: None,
            car_sent_night_mode: false,
            solar_clock_override: None,
        }
    }

    pub fn opts(&self) -> PatchOpts {
        self.opts
    }

    /// Updates dynamic configuration live (e.g., from `NativeProxyBridge.nativeUpdateConfig`).
    pub fn update_dynamic_config(&mut self, passenger_mode: bool, dpi_override: i32) {
        self.opts.passenger_mode = passenger_mode;
        self.opts.dpi_override = dpi_override;
    }

    pub fn sensor_channel(&self) -> Option<u8> {
        self.sensor_channel
    }

    pub fn video_channel(&self) -> Option<u8> {
        self.video_channel
    }

    pub fn last_geometry(&self) -> Option<NegotiatedGeometry> {
        self.last_geometry
    }

    pub fn video_geometries(&self) -> &[NegotiatedGeometry] {
        &self.video_geometries
    }

    /// Last valid GPS `(lat_deg, lon_deg)` observed from `LocationData` (read-only).
    pub fn last_gps_coords(&self) -> Option<(f64, f64)> {
        self.last_gps_coords
    }

    /// Optional deterministic UTC timestamp override (seconds since Unix epoch) for testing
    /// solar J2000 night-mode fallback.
    pub fn set_solar_clock_override(&mut self, unix_secs: Option<f64>) {
        self.solar_clock_override = unix_secs;
    }

    /// Evaluates whether solar J2000 fallback currently classifies the time as night.
    /// Returns `None` if `solar_night_mode` is disabled, no coordinates are available,
    /// or the system clock is unset.
    pub fn resolve_solar_is_night(&self) -> Option<bool> {
        if !self.opts.solar_night_mode {
            return None;
        }
        let coords = self.opts.solar_coords.or(self.last_gps_coords)?;
        if let Some(unix_secs) = self.solar_clock_override {
            return Some(crate::night_mode::is_night_at(unix_secs, coords.0, coords.1));
        }
        crate::night_mode::current_is_night(crate::night_mode::NightMode::Auto, Some(coords))
    }

    /// Returns geometry for a specific `configuration_index` selected by phone `MEDIA_MESSAGE_START`.
    pub fn geometry_for_index(&self, index: usize) -> Option<NegotiatedGeometry> {
        self.video_geometries
            .get(index)
            .copied()
            .or_else(|| self.video_geometries.first().copied())
    }

    /// True if car->phone messages on `channel` should be reassembled and inspected.
    pub fn wants_car_channel(&self, channel: u8) -> bool {
        channel == 0
            || self.sensor_channel == Some(channel)
            || self.video_channel == Some(channel)
    }

    /// Inspects and optionally patches a complete decrypted car->phone message (`[msg_id u16 BE][protobuf]`).
    ///
    /// Returns `(modified, newly_negotiated_geometry)`.
    ///
    /// **MyLink 3 Safety Invariant:** `MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION` is NEVER modified
    /// or dropped; this function always returns `(false, None)` for focus notifications.
    pub fn patch_car_to_phone(
        &mut self,
        channel: u8,
        msg: &mut Vec<u8>,
    ) -> (bool, Option<NegotiatedGeometry>) {
        if msg.len() < 2 {
            return (false, None);
        }
        let msg_id = u16::from_be_bytes([msg[0], msg[1]]);

        // MyLink 3 Safety Invariant: NEVER modify VideoFocusNotification or VideoFocusRequest.
        if msg_id == MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION
            || msg_id == MEDIA_MESSAGE_VIDEO_FOCUS_REQUEST
        {
            return (false, None);
        }

        if channel == 0 && msg_id == MESSAGE_SERVICE_DISCOVERY_RESPONSE {
            match self.patch_sdr(&msg[2..]) {
                Ok((patched_body, geom)) => {
                    let modified = if let Some(body) = patched_body {
                        msg.truncate(2);
                        msg.extend_from_slice(&body);
                        true
                    } else {
                        false
                    };
                    if geom.is_some() {
                        self.last_geometry = geom;
                    }
                    return (modified, geom);
                }
                Err(e) => {
                    warn!("patch: SDR parse failed, forwarding unchanged: {e}");
                    return (false, None);
                }
            }
        }

        if self.sensor_channel == Some(channel) && msg_id == SENSOR_MESSAGE_BATCH {
            if !self.opts.passenger_mode && !self.opts.solar_night_mode {
                return (false, None);
            }
            match self.process_sensor_batch(&msg[2..]) {
                Ok(Some(body)) => {
                    msg.truncate(2);
                    msg.extend_from_slice(&body);
                    return (true, None);
                }
                Ok(None) => return (false, None),
                Err(e) => {
                    warn!("patch: SensorBatch parse failed, forwarding unchanged: {e}");
                    return (false, None);
                }
            }
        }

        (false, None)
    }

    fn process_sensor_batch(&mut self, body: &[u8]) -> Result<Option<Vec<u8>>, &'static str> {
        let mut fields = wire::decode_fields(body)?;
        let mut batch_has_night_mode = false;

        // Read-only pass: extract GPS coordinates (never mutating LocationData) and detect car's own NightModeData.
        for field in &fields {
            if let Some(sub) = field.as_bytes() {
                match field.field_number {
                    1 => {
                        if let Some(coords) = extract_location_coords(sub) {
                            self.last_gps_coords = Some(coords);
                        }
                    }
                    10 => {
                        batch_has_night_mode = true;
                        self.car_sent_night_mode = true;
                    }
                    _ => {}
                }
            }
        }

        let mut changed = false;
        if self.opts.passenger_mode {
            changed |= apply_passenger_mode_to_batch(&mut fields);
        }

        // Optional solar J2000 fallback: only inject NightModeData when enabled AND the car
        // did not supply its own auto light sensor value.
        if self.opts.solar_night_mode && !batch_has_night_mode && !self.car_sent_night_mode {
            if let Some(is_night) = self.resolve_solar_is_night() {
                let nm_bytes = wire::encode_fields(&[wire::WireField::varint(1, u64::from(is_night))]);
                fields.push(wire::WireField::len(10, nm_bytes));
                changed = true;
            }
        }

        Ok(changed.then(|| wire::encode_fields(&fields)))
    }

    fn patch_sdr(
        &mut self,
        body: &[u8],
    ) -> Result<(Option<Vec<u8>>, Option<NegotiatedGeometry>), &'static str> {
        let mut sdr_fields = wire::decode_fields(body)?;
        let mut changed = false;
        let mut negotiated_geometry: Option<NegotiatedGeometry> = None;

        for field in &mut sdr_fields {
            // ServiceDiscoveryResponse.services = field 1 (repeated Service)
            if field.field_number != 1 {
                continue;
            }
            let wire::WireValue::Len(svc_bytes) = &mut field.value else {
                continue;
            };
            let mut svc_fields = wire::decode_fields(svc_bytes)?;
            let svc_id = wire::get_varint(&svc_fields, 1).and_then(|v| u8::try_from(v).ok());
            let mut svc_changed = false;

            for sf in &mut svc_fields {
                match sf.field_number {
                    // Service.sensor_source_service = field 2
                    2 => {
                        if let wire::WireValue::Len(src_bytes) = &mut sf.value {
                            if let Ok((new_src, has_sensors)) = patch_sensor_source_service(
                                src_bytes,
                                self.opts.passenger_mode,
                                self.opts.solar_night_mode,
                            ) {
                                if has_sensors {
                                    self.sensor_channel = svc_id;
                                    info!(
                                        "patch: discovered sensor channel {:?} (passenger_mode={}, solar_night_mode={})",
                                        svc_id, self.opts.passenger_mode, self.opts.solar_night_mode
                                    );
                                }
                                if let Some(encoded) = new_src {
                                    *src_bytes = encoded;
                                    svc_changed = true;
                                }
                            }
                        }
                    }
                    // Service.media_sink_service = field 3
                    3 => {
                        if let wire::WireValue::Len(sink_bytes) = &mut sf.value {
                            if let Ok((new_sink, is_main_video, geoms)) =
                                patch_media_sink_service(sink_bytes, self.opts)
                            {
                                if is_main_video {
                                    self.video_channel = svc_id;
                                    self.video_geometries = geoms;
                                    negotiated_geometry = self.video_geometries.first().copied();
                                    info!(
                                        "patch: discovered main video channel {:?}, primary geometry={:?}",
                                        svc_id, negotiated_geometry
                                    );
                                }
                                if let Some(encoded) = new_sink {
                                    *sink_bytes = encoded;
                                    svc_changed = true;
                                }
                            }
                        }
                    }
                    _ => {}
                }
            }

            if svc_changed {
                *svc_bytes = wire::encode_fields(&svc_fields);
                changed = true;
            }
        }

        let new_body = changed.then(|| wire::encode_fields(&sdr_fields));
        Ok((new_body, negotiated_geometry))
    }
}

/// Patches `SensorSourceService`:
/// - Always detects whether sensors are present.
/// - When `passenger_mode == true`, strips motion-lockout sensors (`SPEED`, `ACCELEROMETER`,
///   `GYROSCOPE`, `DEAD_RECKONING`) and sets `location_characterization = RAW_GPS_ONLY (256)`
///   while strictly preserving `SENSOR_LOCATION` (1) and `SENSOR_GPS_SATELLITE_DATA` (21).
/// - When `solar_night_mode == true`, declares `SENSOR_NIGHT_MODE` (10) if the car did not
///   already advertise it, so Android Auto accepts solar fallback `NightModeData` batches.
fn patch_sensor_source_service(
    bytes: &[u8],
    passenger_mode: bool,
    solar_night_mode: bool,
) -> Result<(Option<Vec<u8>>, bool), &'static str> {
    let mut fields = wire::decode_fields(bytes)?;
    let has_sensors = fields.iter().any(|f| f.field_number == 1);
    if !has_sensors || (!passenger_mode && !solar_night_mode) {
        return Ok((None, has_sensors));
    }

    let mut changed = false;

    if passenger_mode {
        let motion_lockout = [
            SENSOR_SPEED,
            SENSOR_ACCELEROMETER_DATA,
            SENSOR_GYROSCOPE_DATA,
            SENSOR_DEAD_RECKONING_DATA,
        ];

        let orig_len = fields.len();
        fields.retain(|f| {
            if f.field_number != 1 {
                return true;
            }
            let Some(sub) = f.as_bytes() else {
                return true;
            };
            let Ok(sensor_fields) = wire::decode_fields(sub) else {
                return true;
            };
            let Some(st) = wire::get_varint(&sensor_fields, 1) else {
                return true;
            };
            // Strictly keep GPS/Location, DrivingStatus, Gear, NightMode, etc.; strip only motion lockout sensors.
            !motion_lockout.contains(&st)
        });
        if fields.len() != orig_len {
            changed = true;
        }

        // SensorSourceService.location_characterization = field 2 -> RAW_GPS_ONLY (256)
        changed |= wire::set_varint(&mut fields, 2, RAW_GPS_ONLY);
    }

    if solar_night_mode {
        let has_night_mode = fields.iter().any(|f| {
            f.field_number == 1
                && f.as_bytes()
                    .and_then(|sub| wire::decode_fields(sub).ok())
                    .and_then(|sf| wire::get_varint(&sf, 1))
                    == Some(SENSOR_NIGHT_MODE)
        });
        if !has_night_mode {
            let nm_sensor = wire::encode_fields(&[wire::WireField::varint(1, SENSOR_NIGHT_MODE)]);
            fields.push(wire::WireField::len(1, nm_sensor));
            changed = true;
        }
    }

    Ok((changed.then(|| wire::encode_fields(&fields)), true))
}

/// Extracts `(lat_deg, lon_deg)` from a `LocationData` protobuf submessage (read-only).
fn extract_location_coords(loc_bytes: &[u8]) -> Option<(f64, f64)> {
    let loc_fields = wire::decode_fields(loc_bytes).ok()?;
    let lat_e7 = wire::get_varint(&loc_fields, 2)? as i32;
    let lon_e7 = wire::get_varint(&loc_fields, 3)? as i32;
    let lat = f64::from(lat_e7) / 1e7;
    let lon = f64::from(lon_e7) / 1e7;
    solar_coords_from_lat_lon(lat, lon)
}

/// Patches `MediaSinkService` for `DISPLAY_TYPE_MAIN`:
/// - Prioritizes preferred resolution (`1280x720@60fps` by default) at index 0.
/// - Preserves (or appends) a safe `800x480` fallback entry.
/// - Applies DPI override (`130`, `145`, `160`, or `0` = passthrough) with `AaUiDensity` clamping.
/// - Returns `(Option<patched_bytes>, is_main_video, extracted_geometries)`.
fn patch_media_sink_service(
    bytes: &[u8],
    opts: PatchOpts,
) -> Result<(Option<Vec<u8>>, bool, Vec<NegotiatedGeometry>), &'static str> {
    let mut fields = wire::decode_fields(bytes)?;
    let display_type = wire::get_varint(&fields, 7).unwrap_or(DISPLAY_TYPE_MAIN);
    let has_video_configs = fields.iter().any(|f| f.field_number == 4);
    if display_type != DISPLAY_TYPE_MAIN || !has_video_configs {
        return Ok((None, false, Vec::new()));
    }

    let pref_res = px_to_resolution_enum(opts.pref_width, opts.pref_height);
    let pref_fps_enum = if opts.pref_fps > 0 && opts.pref_fps <= 30 {
        VIDEO_FPS_30
    } else {
        VIDEO_FPS_60
    };

    // Extract all video_configs (field 4) while remembering their insertion point & preserving all other fields.
    let mut video_configs: Vec<Vec<u8>> = Vec::new();
    let mut non_vc_fields: Vec<wire::WireField> = Vec::with_capacity(fields.len());
    let mut first_vc_pos: Option<usize> = None;

    for f in fields.drain(..) {
        if f.field_number == 4 {
            if first_vc_pos.is_none() {
                first_vc_pos = Some(non_vc_fields.len());
            }
            if let wire::WireValue::Len(b) = f.value {
                video_configs.push(b);
            }
        } else {
            non_vc_fields.push(f);
        }
    }

    let orig_configs = video_configs.clone();
    let mut changed = false;

    // 1. Ensure preferred resolution exists & is promoted to index 0 with requested FPS.
    let pref_idx = video_configs.iter().position(|vc| {
        wire::decode_fields(vc)
            .ok()
            .and_then(|fs| wire::get_varint(&fs, 1))
            == Some(pref_res)
    });

    match pref_idx {
        Some(idx) => {
            if idx != 0 {
                let preferred = video_configs.remove(idx);
                video_configs.insert(0, preferred);
                changed = true;
            }
            if let Ok(mut vc_fields) = wire::decode_fields(&video_configs[0]) {
                if wire::set_varint(&mut vc_fields, 2, pref_fps_enum) {
                    video_configs[0] = wire::encode_fields(&vc_fields);
                    changed = true;
                }
            }
        }
        None => {
            // Synthesize preferred config from the first existing config so codec/margins/extras are preserved.
            let mut base = wire::decode_fields(&video_configs[0])?;
            wire::set_varint(&mut base, 1, pref_res);
            wire::set_varint(&mut base, 2, pref_fps_enum);
            video_configs.insert(0, wire::encode_fields(&base));
            changed = true;
        }
    }

    // 2. Ensure a safe 800x480 fallback exists when preferred resolution is not already 800x480.
    let has_480p = video_configs.iter().any(|vc| {
        wire::decode_fields(vc)
            .ok()
            .and_then(|fs| wire::get_varint(&fs, 1))
            .unwrap_or(VIDEO_800X480)
            == VIDEO_800X480
    });
    if !has_480p && pref_res != VIDEO_800X480 {
        let mut fallback = wire::decode_fields(&video_configs[0])?;
        wire::set_varint(&mut fallback, 1, VIDEO_800X480);
        wire::set_varint(&mut fallback, 2, VIDEO_FPS_60);
        video_configs.push(wire::encode_fields(&fallback));
        changed = true;
    }

    // 3. Apply DPI override (density=field 5, real_density=field 9) when dpi_override > 0.
    if opts.dpi_override > 0 {
        for vc in &mut video_configs {
            if let Ok(mut vc_fields) = wire::decode_fields(vc) {
                let res_enum = wire::get_varint(&vc_fields, 1).unwrap_or(VIDEO_800X480);
                let (w, h) = resolution_enum_to_px(res_enum);
                let eff = effective_dpi(opts.dpi_override, w, h);
                if eff > 0 {
                    let eff_u64 = eff as u64;
                    let c1 = wire::set_varint(&mut vc_fields, 5, eff_u64);
                    let c2 = wire::set_varint(&mut vc_fields, 9, eff_u64);
                    if c1 || c2 {
                        *vc = wire::encode_fields(&vc_fields);
                        changed = true;
                    }
                }
            }
        }
    }

    if video_configs != orig_configs {
        changed = true;
    }

    let geometries: Vec<NegotiatedGeometry> = video_configs
        .iter()
        .filter_map(|vc| geometry_from_video_config(vc))
        .collect();

    if !changed {
        return Ok((None, true, geometries));
    }

    let insert_at = first_vc_pos.unwrap_or(non_vc_fields.len());
    let mut rebuilt = Vec::with_capacity(non_vc_fields.len() + video_configs.len());
    rebuilt.extend_from_slice(&non_vc_fields[..insert_at]);
    for vc in video_configs {
        rebuilt.push(wire::WireField::len(4, vc));
    }
    rebuilt.extend_from_slice(&non_vc_fields[insert_at..]);

    Ok((Some(wire::encode_fields(&rebuilt)), true, geometries))
}

/// Patches `SensorBatch` for Passenger Mode (Video/Apps in Motion):
/// - `driving_status_data` (field 13) -> `status` (field 1) = `DRIVE_STATUS_UNRESTRICTED (0)`
/// - `gear_data` (field 8) -> `gear` (field 1) = `GEAR_PARK (101)`
/// - `parking_brake_data` (field 7) -> `parking_brake` (field 1) = `true (1)`
/// - `speed_data` (field 3) -> `speed_e3` (field 1) = `0`, `cruise_engaged` (field 2) = `false (0)`
/// - `accelerometer_data` (field 19) -> gravity only `(0, 0, 9810)`
/// - `gyroscope_data` (field 20) -> `(0, 0, 0)`
/// - `dead_reckoning_data` (field 14) -> `steering_angle_e1 = 0`, wheel speeds zeroed
/// - **STRICTLY PRESERVES `location_data` (field 1) and `gps_satellite_data` (field 21) UNCHANGED!**
pub fn patch_sensor_batch(body: &[u8]) -> Result<Option<Vec<u8>>, &'static str> {
    let mut fields = wire::decode_fields(body)?;
    let changed = apply_passenger_mode_to_batch(&mut fields);
    Ok(changed.then(|| wire::encode_fields(&fields)))
}

fn apply_passenger_mode_to_batch(fields: &mut [wire::WireField]) -> bool {
    let mut changed = false;

    for field in fields {
        let wire::WireValue::Len(sub) = &mut field.value else {
            continue;
        };
        match field.field_number {
            // LocationData (1) & GpsSatelliteData (21): STRICTLY PRESERVED for Waze/Google Maps!
            1 | 21 => {}

            // DrivingStatusData (13): required int32 status = 1 -> DRIVE_STATUS_UNRESTRICTED (0)
            13 => {
                if let Ok(mut sub_f) = wire::decode_fields(sub) {
                    if wire::set_varint(&mut sub_f, 1, DRIVE_STATUS_UNRESTRICTED) {
                        *sub = wire::encode_fields(&sub_f);
                        changed = true;
                    }
                }
            }
            // GearData (8): required Gear gear = 1 -> GEAR_PARK (101)
            8 => {
                if let Ok(mut sub_f) = wire::decode_fields(sub) {
                    if wire::set_varint(&mut sub_f, 1, GEAR_PARK) {
                        *sub = wire::encode_fields(&sub_f);
                        changed = true;
                    }
                }
            }
            // ParkingBrakeData (7): required bool parking_brake = 1 -> true (1)
            7 => {
                if let Ok(mut sub_f) = wire::decode_fields(sub) {
                    if wire::set_varint(&mut sub_f, 1, 1) {
                        *sub = wire::encode_fields(&sub_f);
                        changed = true;
                    }
                }
            }
            // SpeedData (3): speed_e3 (1) = 0, cruise_engaged (2) = false (0)
            3 => {
                if let Ok(mut sub_f) = wire::decode_fields(sub) {
                    let mut sc = wire::set_varint(&mut sub_f, 1, 0);
                    if wire::get_varint(&sub_f, 2).is_some() {
                        sc |= wire::set_varint(&mut sub_f, 2, 0);
                    }
                    if sc {
                        *sub = wire::encode_fields(&sub_f);
                        changed = true;
                    }
                }
            }
            // AccelerometerData (19): x=0 (1), y=0 (2), z=9810 (3)
            19 => {
                if let Ok(mut sub_f) = wire::decode_fields(sub) {
                    let sc = wire::set_varint(&mut sub_f, 1, 0)
                        | wire::set_varint(&mut sub_f, 2, 0)
                        | wire::set_varint(&mut sub_f, 3, 9810);
                    if sc {
                        *sub = wire::encode_fields(&sub_f);
                        changed = true;
                    }
                }
            }
            // GyroscopeData (20): x=0 (1), y=0 (2), z=0 (3)
            20 => {
                if let Ok(mut sub_f) = wire::decode_fields(sub) {
                    let sc = wire::set_varint(&mut sub_f, 1, 0)
                        | wire::set_varint(&mut sub_f, 2, 0)
                        | wire::set_varint(&mut sub_f, 3, 0);
                    if sc {
                        *sub = wire::encode_fields(&sub_f);
                        changed = true;
                    }
                }
            }
            // DeadReckoningData (14): steering_angle_e1 (1) = 0, wheel_speed_e3 (2) = 0
            14 => {
                if let Ok(mut sub_f) = wire::decode_fields(sub) {
                    let mut sc = false;
                    for f in &mut sub_f {
                        if f.field_number == 1 || f.field_number == 2 {
                            if f.value != wire::WireValue::Varint(0) {
                                f.value = wire::WireValue::Varint(0);
                                sc = true;
                            }
                        }
                    }
                    if sc {
                        *sub = wire::encode_fields(&sub_f);
                        changed = true;
                    }
                }
            }
            _ => {}
        }
    }

    changed
}

/// Parses `VideoFocusMode` from a `VideoFocusNotification` (`[msg_id u16 BE][protobuf]`).
pub fn parse_video_focus_notification(msg: &[u8]) -> Option<u64> {
    if msg.len() < 2 {
        return None;
    }
    let id = u16::from_be_bytes([msg[0], msg[1]]);
    if id != MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION {
        return None;
    }
    let fields = wire::decode_fields(&msg[2..]).ok()?;
    wire::get_varint(&fields, 1)
}

/// Parses `(session_id, configuration_index)` from a phone `Start` message (`[msg_id u16 BE][protobuf]`).
pub fn parse_media_start(msg: &[u8]) -> Option<(i32, usize)> {
    if msg.len() < 2 {
        return None;
    }
    let id = u16::from_be_bytes([msg[0], msg[1]]);
    if id != MEDIA_MESSAGE_START {
        return None;
    }
    let fields = wire::decode_fields(&msg[2..]).ok()?;
    let session_id = wire::get_varint(&fields, 1)? as i32;
    let config_idx = wire::get_varint(&fields, 2).unwrap_or(0) as usize;
    Some((session_id, config_idx))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn encode_msg(msg_id: u16, fields: &[wire::WireField]) -> Vec<u8> {
        let mut out = msg_id.to_be_bytes().to_vec();
        out.extend_from_slice(&wire::encode_fields(fields));
        out
    }

    fn build_video_config(res: u64, fps: u64, wm: u64, hm: u64, dpi: u64) -> Vec<u8> {
        wire::encode_fields(&[
            wire::WireField::varint(1, res),
            wire::WireField::varint(2, fps),
            wire::WireField::varint(3, wm),
            wire::WireField::varint(4, hm),
            wire::WireField::varint(5, dpi),
            wire::WireField::varint(9, dpi),
            // Unknown vendor extension field 99 to prove zero-loss preservation
            wire::WireField::varint(99, 0xCAFE),
        ])
    }

    fn build_sdr(video_configs: Vec<Vec<u8>>, sensors: &[u64]) -> Vec<u8> {
        let mut sink_fields = vec![
            wire::WireField::varint(1, 3), // MEDIA_CODEC_VIDEO_H264_BP
            wire::WireField::varint(7, DISPLAY_TYPE_MAIN),
        ];
        for vc in video_configs {
            sink_fields.push(wire::WireField::len(4, vc));
        }
        let video_service = wire::encode_fields(&[
            wire::WireField::varint(1, 3), // video channel = 3
            wire::WireField::len(3, wire::encode_fields(&sink_fields)),
        ]);

        let mut sensor_src_fields: Vec<wire::WireField> = sensors
            .iter()
            .map(|&st| {
                let s = wire::encode_fields(&[wire::WireField::varint(1, st)]);
                wire::WireField::len(1, s)
            })
            .collect();
        sensor_src_fields.push(wire::WireField::varint(2, 128)); // DEAD_RECKONED initially
        let sensor_service = wire::encode_fields(&[
            wire::WireField::varint(1, 2), // sensor channel = 2
            wire::WireField::len(2, wire::encode_fields(&sensor_src_fields)),
        ]);

        encode_msg(
            MESSAGE_SERVICE_DISCOVERY_RESPONSE,
            &[
                wire::WireField::len(1, video_service),
                wire::WireField::len(1, sensor_service),
                // Unknown OEM field 42 preserved verbatim
                wire::WireField::len(42, b"MyLink3-OEM".to_vec()),
            ],
        )
    }

    fn build_sensor_batch_with_gps(driving_status: u64, lat_e7: i32, lon_e7: i32, speed_e3: u64) -> Vec<u8> {
        let location = wire::encode_fields(&[
            wire::WireField::varint(1, 1_700_000_000_000),
            wire::WireField::varint(2, lat_e7 as i64 as u64),
            wire::WireField::varint(3, lon_e7 as i64 as u64),
            wire::WireField::varint(4, 3_500),
            wire::WireField::varint(5, 1_200),
            wire::WireField::varint(6, 22_000), // 22 m/s GPS speed
            wire::WireField::varint(7, 180_000_000), // 180 deg GPS bearing
        ]);
        let gps_sat = wire::encode_fields(&[
            wire::WireField::varint(1, 12),
            wire::WireField::varint(2, 16),
        ]);
        let driving = wire::encode_fields(&[wire::WireField::varint(1, driving_status)]);
        let gear = wire::encode_fields(&[wire::WireField::varint(1, GEAR_DRIVE)]);
        let brake = wire::encode_fields(&[wire::WireField::varint(1, 0)]);
        let speed = wire::encode_fields(&[
            wire::WireField::varint(1, speed_e3),
            wire::WireField::varint(2, 1),
        ]);

        encode_msg(
            SENSOR_MESSAGE_BATCH,
            &[
                wire::WireField::len(1, location),
                wire::WireField::len(3, speed),
                wire::WireField::len(7, brake),
                wire::WireField::len(8, gear),
                wire::WireField::len(13, driving),
                wire::WireField::len(21, gps_sat),
            ],
        )
    }

    #[test]
    fn driving_status_patch_on_vs_off() {
        // Passenger Mode ON -> DrivingStatus rewritten to UNRESTRICTED (0)
        let mut patcher_on = Patcher::new(PatchOpts {
            passenger_mode: true,
            ..Default::default()
        });
        let mut sdr = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 0, 0, 145)],
            &[SENSOR_LOCATION, SENSOR_SPEED, SENSOR_DRIVING_STATUS_DATA, SENSOR_GEAR],
        );
        let _ = patcher_on.patch_car_to_phone(0, &mut sdr);
        assert_eq!(patcher_on.sensor_channel(), Some(2));

        let mut batch = build_sensor_batch_with_gps(31, -282_400_000, -486_700_000, 25_000);
        let (changed, _) = patcher_on.patch_car_to_phone(2, &mut batch);
        assert!(changed);

        let fields = wire::decode_fields(&batch[2..]).unwrap();
        let ds_bytes = fields.iter().find(|f| f.field_number == 13).unwrap().as_bytes().unwrap();
        let ds_fields = wire::decode_fields(ds_bytes).unwrap();
        assert_eq!(wire::get_varint(&ds_fields, 1), Some(DRIVE_STATUS_UNRESTRICTED));

        let gear_bytes = fields.iter().find(|f| f.field_number == 8).unwrap().as_bytes().unwrap();
        assert_eq!(wire::get_varint(&wire::decode_fields(gear_bytes).unwrap(), 1), Some(GEAR_PARK));

        let brake_bytes = fields.iter().find(|f| f.field_number == 7).unwrap().as_bytes().unwrap();
        assert_eq!(wire::get_varint(&wire::decode_fields(brake_bytes).unwrap(), 1), Some(1));

        // Passenger Mode OFF -> SensorBatch is untouched
        let mut patcher_off = Patcher::new(PatchOpts {
            passenger_mode: false,
            ..Default::default()
        });
        let mut sdr_off = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 0, 0, 145)],
            &[SENSOR_LOCATION, SENSOR_SPEED, SENSOR_DRIVING_STATUS_DATA],
        );
        let _ = patcher_off.patch_car_to_phone(0, &mut sdr_off);

        let orig_batch = build_sensor_batch_with_gps(31, -282_400_000, -486_700_000, 25_000);
        let mut batch_off = orig_batch.clone();
        let (changed_off, _) = patcher_off.patch_car_to_phone(2, &mut batch_off);
        assert!(!changed_off);
        assert_eq!(batch_off, orig_batch);
    }

    #[test]
    fn gps_location_and_satellite_data_strictly_preserved() {
        let mut patcher = Patcher::new(PatchOpts {
            passenger_mode: true,
            ..Default::default()
        });
        let mut sdr = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 0, 0, 145)],
            &[
                SENSOR_LOCATION,
                SENSOR_GPS_SATELLITE_DATA,
                SENSOR_SPEED,
                SENSOR_ACCELEROMETER_DATA,
                SENSOR_GYROSCOPE_DATA,
                SENSOR_DEAD_RECKONING_DATA,
                SENSOR_DRIVING_STATUS_DATA,
            ],
        );
        let (sdr_changed, _) = patcher.patch_car_to_phone(0, &mut sdr);
        assert!(sdr_changed);

        // Verify SDR kept SENSOR_LOCATION (1) and SENSOR_GPS_SATELLITE_DATA (21), and set RAW_GPS_ONLY (256)
        let sdr_fields = wire::decode_fields(&sdr[2..]).unwrap();
        let sensor_svc = sdr_fields
            .iter()
            .filter(|f| f.field_number == 1)
            .nth(1)
            .unwrap()
            .as_bytes()
            .unwrap();
        let sensor_svc_fields = wire::decode_fields(sensor_svc).unwrap();
        let src_bytes = sensor_svc_fields
            .iter()
            .find(|f| f.field_number == 2)
            .unwrap()
            .as_bytes()
            .unwrap();
        let src_fields = wire::decode_fields(src_bytes).unwrap();
        assert_eq!(wire::get_varint(&src_fields, 2), Some(RAW_GPS_ONLY));
        let remaining_sensors: Vec<u64> = src_fields
            .iter()
            .filter(|f| f.field_number == 1)
            .map(|f| wire::get_varint(&wire::decode_fields(f.as_bytes().unwrap()).unwrap(), 1).unwrap())
            .collect();
        assert!(remaining_sensors.contains(&SENSOR_LOCATION));
        assert!(remaining_sensors.contains(&SENSOR_GPS_SATELLITE_DATA));
        assert!(remaining_sensors.contains(&SENSOR_DRIVING_STATUS_DATA));
        assert!(!remaining_sensors.contains(&SENSOR_SPEED));
        assert!(!remaining_sensors.contains(&SENSOR_ACCELEROMETER_DATA));

        // Verify SensorBatch preserves LocationData (field 1) and GpsSatelliteData (field 21) byte-for-byte!
        let orig_batch = build_sensor_batch_with_gps(31, -282_400_000, -486_700_000, 28_000);
        let orig_fields = wire::decode_fields(&orig_batch[2..]).unwrap();
        let orig_loc = orig_fields.iter().find(|f| f.field_number == 1).unwrap().as_bytes().unwrap().to_vec();
        let orig_sat = orig_fields.iter().find(|f| f.field_number == 21).unwrap().as_bytes().unwrap().to_vec();

        let mut patched_batch = orig_batch.clone();
        let (changed, _) = patcher.patch_car_to_phone(2, &mut patched_batch);
        assert!(changed);

        let new_fields = wire::decode_fields(&patched_batch[2..]).unwrap();
        let new_loc = new_fields.iter().find(|f| f.field_number == 1).unwrap().as_bytes().unwrap();
        let new_sat = new_fields.iter().find(|f| f.field_number == 21).unwrap().as_bytes().unwrap();
        assert_eq!(new_loc, orig_loc.as_slice(), "LocationData MUST be preserved byte-for-byte");
        assert_eq!(new_sat, orig_sat.as_slice(), "GpsSatelliteData MUST be preserved byte-for-byte");
    }

    #[test]
    fn resolution_720p60_priority_480p_fallback_and_dpi_overrides() {
        for dpi in [130, 145, 160] {
            let mut patcher = Patcher::new(PatchOpts {
                passenger_mode: true,
                pref_width: 1280,
                pref_height: 720,
                pref_fps: 60,
                dpi_override: dpi,
                ..Default::default()
            });
            // Head unit advertises 800x480@30 first, then 1280x720@30 at 120 dpi
            let mut sdr = build_sdr(
                vec![
                    build_video_config(VIDEO_800X480, VIDEO_FPS_30, 0, 0, 120),
                    build_video_config(VIDEO_1280X720, VIDEO_FPS_30, 0, 0, 120),
                ],
                &[SENSOR_LOCATION],
            );
            let (changed, geom) = patcher.patch_car_to_phone(0, &mut sdr);
            assert!(changed);

            let g = geom.expect("geometry must be extracted");
            assert_eq!(g.width, 1280);
            assert_eq!(g.height, 720);
            assert_eq!(g.view_width, 1280);
            assert_eq!(g.view_height, 720);
            assert_eq!(g.fps, 60);
            assert_eq!(g.dpi, dpi);

            // Fallback 800x480 must still be present at index 1 with the DPI override applied
            let geoms = patcher.video_geometries();
            assert_eq!(geoms.len(), 2);
            assert_eq!((geoms[0].width, geoms[0].height, geoms[0].fps, geoms[0].dpi), (1280, 720, 60, dpi));
            assert_eq!((geoms[1].width, geoms[1].height, geoms[1].dpi), (800, 480, dpi));
        }

        // Verify DPI=0 acts as passthrough and unknown OEM fields remain intact
        let mut passthrough = Patcher::new(PatchOpts {
            passenger_mode: false,
            pref_width: 1280,
            pref_height: 720,
            pref_fps: 60,
            dpi_override: 0,
            ..Default::default()
        });
        let mut sdr = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 40, 20, 152)],
            &[SENSOR_LOCATION],
        );
        let (_, geom) = passthrough.patch_car_to_phone(0, &mut sdr);
        let g = geom.unwrap();
        assert_eq!(g, NegotiatedGeometry {
            width: 1280,
            height: 720,
            view_width: 1240,
            view_height: 700,
            dpi: 152,
            fps: 60,
        });
        // Check unknown OEM field 42 survived
        let sdr_fields = wire::decode_fields(&sdr[2..]).unwrap();
        assert_eq!(
            sdr_fields.iter().find(|f| f.field_number == 42).unwrap().as_bytes(),
            Some(b"MyLink3-OEM".as_slice())
        );
    }

    #[test]
    fn video_focus_native_and_projected_never_modified() {
        let mut patcher = Patcher::new(PatchOpts::default());
        let mut sdr = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 0, 0, 145)],
            &[SENSOR_LOCATION],
        );
        let _ = patcher.patch_car_to_phone(0, &mut sdr);
        assert_eq!(patcher.video_channel(), Some(3));

        for focus_mode in [
            VIDEO_FOCUS_NATIVE,
            VIDEO_FOCUS_PROJECTED,
            VIDEO_FOCUS_NATIVE_TRANSIENT,
            VIDEO_FOCUS_PROJECTED_NO_INPUT_FOCUS,
        ] {
            let orig = encode_msg(
                MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION,
                &[
                    wire::WireField::varint(1, focus_mode),
                    wire::WireField::varint(2, 1),
                ],
            );
            let mut msg = orig.clone();
            let (changed, geom) = patcher.patch_car_to_phone(3, &mut msg);
            assert!(!changed, "VideoFocusNotification MUST never be altered");
            assert!(geom.is_none());
            assert_eq!(msg, orig);
            assert_eq!(parse_video_focus_notification(&msg), Some(focus_mode));
        }

        // VideoFocusRequestNotification must also pass through untouched
        let req_orig = encode_msg(
            MEDIA_MESSAGE_VIDEO_FOCUS_REQUEST,
            &[wire::WireField::varint(2, VIDEO_FOCUS_NATIVE)],
        );
        let mut req = req_orig.clone();
        let (changed, _) = patcher.patch_car_to_phone(3, &mut req);
        assert!(!changed);
        assert_eq!(req, req_orig);
    }

    #[test]
    fn synthesizes_720p60_when_hu_only_offers_480p_and_keeps_fallback() {
        let mut patcher = Patcher::new(PatchOpts {
            passenger_mode: true,
            pref_width: 1280,
            pref_height: 720,
            pref_fps: 60,
            dpi_override: 145,
            ..Default::default()
        });
        let mut sdr = build_sdr(
            vec![build_video_config(VIDEO_800X480, VIDEO_FPS_30, 0, 0, 120)],
            &[SENSOR_LOCATION],
        );
        let (changed, geom) = patcher.patch_car_to_phone(0, &mut sdr);
        assert!(changed);
        let g = geom.unwrap();
        assert_eq!((g.width, g.height, g.fps, g.dpi), (1280, 720, 60, 145));
        let geoms = patcher.video_geometries();
        assert_eq!(geoms.len(), 2);
        assert_eq!((geoms[1].width, geoms[1].height, geoms[1].dpi), (800, 480, 145));
    }

    #[test]
    fn dpi_guardrail_clamps_unsafe_high_dpi_on_480p_and_preserves_malformed_frames() {
        // On 800x480, max safe DPI is floor(480 * 160 / 450) = 170
        assert_eq!(effective_dpi(240, 800, 480), 170);
        assert_eq!(effective_dpi(130, 800, 480), 130);
        assert_eq!(effective_dpi(145, 1280, 720), 145);
        assert_eq!(effective_dpi(160, 1280, 720), 160);
        assert_eq!(effective_dpi(0, 1280, 720), 0);

        // Malformed protobuf messages must never panic and must forward byte-for-byte
        let mut patcher = Patcher::new(PatchOpts::default());
        for bad in [
            vec![],
            vec![0],
            vec![0, 6, 0xff, 0xff, 0xff, 0xff],
            vec![0, 6, 0x0a, 0x7f, 1, 2],
        ] {
            let mut v = bad.clone();
            let (changed, geom) = patcher.patch_car_to_phone(0, &mut v);
            assert!(!changed);
            assert!(geom.is_none());
            assert_eq!(v, bad);
        }
    }

    #[test]
    fn dynamic_passenger_mode_toggle_updates_mid_session() {
        let mut patcher = Patcher::new(PatchOpts {
            passenger_mode: true,
            ..Default::default()
        });
        let mut sdr = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 0, 0, 145)],
            &[SENSOR_LOCATION, SENSOR_DRIVING_STATUS_DATA],
        );
        let _ = patcher.patch_car_to_phone(0, &mut sdr);

        // ON: DrivingStatus=31 -> 0
        let mut b1 = build_sensor_batch_with_gps(31, -282_400_000, -486_700_000, 15_000);
        assert!(patcher.patch_car_to_phone(2, &mut b1).0);

        // Toggle OFF mid-session: DrivingStatus=31 stays untouched
        patcher.update_dynamic_config(false, 130);
        let orig = build_sensor_batch_with_gps(31, -282_400_000, -486_700_000, 15_000);
        let mut b2 = orig.clone();
        assert!(!patcher.patch_car_to_phone(2, &mut b2).0);
        assert_eq!(b2, orig);
    }

    #[test]
    fn solar_night_mode_fallback_off_by_default_and_respects_car_sensor() {
        const DEC21_0000_UTC: f64 = 1_797_811_200.0;
        let midnight_brt = DEC21_0000_UTC + 3.0 * 3600.0; // ~00:00 BRT -> night
        let midday_brt = DEC21_0000_UTC + 15.0 * 3600.0; // ~12:00 BRT -> day

        // 1. Default solar_night_mode == false: never injects NightModeData
        let mut default_p = Patcher::new(PatchOpts::default());
        assert!(!default_p.opts().solar_night_mode);
        let mut sdr_def = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 0, 0, 145)],
            &[SENSOR_LOCATION, SENSOR_DRIVING_STATUS_DATA],
        );
        let _ = default_p.patch_car_to_phone(0, &mut sdr_def);
        let mut b_def = build_sensor_batch_with_gps(31, -282_400_000, -486_700_000, 10_000);
        let _ = default_p.patch_car_to_phone(2, &mut b_def);
        let fields_def = wire::decode_fields(&b_def[2..]).unwrap();
        assert!(fields_def.iter().all(|f| f.field_number != 10));

        // 2. solar_night_mode == true using GPS LocationData coordinates (no explicit solar_coords)
        let mut solar_p = Patcher::new(PatchOpts {
            passenger_mode: true,
            solar_night_mode: true,
            solar_coords: None,
            ..Default::default()
        });
        let mut sdr = build_sdr(
            vec![build_video_config(VIDEO_1280X720, VIDEO_FPS_60, 0, 0, 145)],
            &[SENSOR_LOCATION, SENSOR_DRIVING_STATUS_DATA],
        );
        let (sdr_changed, _) = solar_p.patch_car_to_phone(0, &mut sdr);
        assert!(sdr_changed);

        // Verify SENSOR_NIGHT_MODE (10) was declared in SDR
        let sdr_fields = wire::decode_fields(&sdr[2..]).unwrap();
        let sensor_svc = sdr_fields
            .iter()
            .filter(|f| f.field_number == 1)
            .nth(1)
            .unwrap()
            .as_bytes()
            .unwrap();
        let src_bytes = wire::decode_fields(sensor_svc)
            .unwrap()
            .into_iter()
            .find(|f| f.field_number == 2)
            .unwrap()
            .as_bytes()
            .unwrap()
            .to_vec();
        let sensors: Vec<u64> = wire::decode_fields(&src_bytes)
            .unwrap()
            .iter()
            .filter(|f| f.field_number == 1)
            .map(|f| wire::get_varint(&wire::decode_fields(f.as_bytes().unwrap()).unwrap(), 1).unwrap())
            .collect();
        assert!(sensors.contains(&SENSOR_NIGHT_MODE));

        // Midnight BRT -> injects night_mode = true while preserving LocationData byte-for-byte
        solar_p.set_solar_clock_override(Some(midnight_brt));
        let orig_batch = build_sensor_batch_with_gps(31, -282_400_000, -486_700_000, 10_000);
        let orig_loc = wire::decode_fields(&orig_batch[2..])
            .unwrap()
            .into_iter()
            .find(|f| f.field_number == 1)
            .unwrap()
            .as_bytes()
            .unwrap()
            .to_vec();
        let mut b_night = orig_batch.clone();
        let (changed, _) = solar_p.patch_car_to_phone(2, &mut b_night);
        assert!(changed);
        assert_eq!(solar_p.last_gps_coords(), Some((-28.24, -48.67)));
        let f_night = wire::decode_fields(&b_night[2..]).unwrap();
        let nm_night = f_night.iter().find(|f| f.field_number == 10).unwrap().as_bytes().unwrap();
        assert_eq!(wire::get_varint(&wire::decode_fields(nm_night).unwrap(), 1), Some(1));
        assert_eq!(
            f_night.iter().find(|f| f.field_number == 1).unwrap().as_bytes().unwrap(),
            orig_loc.as_slice()
        );

        // Midday BRT -> injects night_mode = false
        solar_p.set_solar_clock_override(Some(midday_brt));
        let mut b_day = orig_batch.clone();
        let (changed_day, _) = solar_p.patch_car_to_phone(2, &mut b_day);
        assert!(changed_day);
        let f_day = wire::decode_fields(&b_day[2..]).unwrap();
        let nm_day = f_day.iter().find(|f| f.field_number == 10).unwrap().as_bytes().unwrap();
        assert_eq!(wire::get_varint(&wire::decode_fields(nm_day).unwrap(), 1), Some(0));

        // 3. Car sends its own NightModeData (e.g., tunnel -> night=true during midday): car sensor wins!
        let car_nm = wire::encode_fields(&[wire::WireField::varint(1, 1)]);
        let mut b_car_sensor = encode_msg(
            SENSOR_MESSAGE_BATCH,
            &[
                wire::WireField::len(10, car_nm),
                wire::WireField::len(13, wire::encode_fields(&[wire::WireField::varint(1, 0)])),
            ],
        );
        let orig_car = b_car_sensor.clone();
        let (changed_car, _) = solar_p.patch_car_to_phone(2, &mut b_car_sensor);
        assert!(!changed_car);
        assert_eq!(b_car_sensor, orig_car);
    }
}
