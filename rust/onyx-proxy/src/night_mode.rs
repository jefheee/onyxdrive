//! Solar-elevation day/night calculation and synthetic `SENSOR_NIGHT_MODE` batch builder.
//!
//! Ported from `aa-proxy-rs/src/night_mode.rs` using zero-protoc wire encoding.

use crate::patch::{wire, SENSOR_MESSAGE_BATCH};
use std::time::{SystemTime, UNIX_EPOCH};

/// Sun elevation below which it is considered night (refraction + solar radius).
pub const SUNSET_ELEVATION_DEG: f64 = -0.833;
/// Minimum plausible Unix timestamp (2026-01-01 00:00 UTC) so unset clocks don't misclassify.
pub const MIN_VALID_UNIX_SECS: f64 = 1_767_225_600.0;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum NightMode {
    Off,
    Day,
    Night,
    Auto,
}

/// Parses `"lat,lon"` in decimal degrees.
pub fn parse_location(s: &str) -> Option<(f64, f64)> {
    let (lat, lon) = s.split_once(',')?;
    let lat: f64 = lat.trim().parse().ok()?;
    let lon: f64 = lon.trim().parse().ok()?;
    if (-90.0..=90.0).contains(&lat) && (-180.0..=180.0).contains(&lon) {
        Some((lat, lon))
    } else {
        None
    }
}

/// Computes approximate solar elevation above the horizon in degrees at `unix_secs` (UTC).
pub fn sun_elevation_deg(unix_secs: f64, lat_deg: f64, lon_deg: f64) -> f64 {
    let d = (unix_secs - 946_728_000.0) / 86_400.0;
    let mean_lon = (280.460 + 0.985_647_4 * d).rem_euclid(360.0);
    let mean_anomaly = (357.528 + 0.985_600_3 * d).rem_euclid(360.0).to_radians();
    let ecl_lon =
        (mean_lon + 1.915 * mean_anomaly.sin() + 0.020 * (2.0 * mean_anomaly).sin()).to_radians();
    let obliquity = (23.439 - 0.000_000_4 * d).to_radians();

    let right_ascension = (obliquity.cos() * ecl_lon.sin()).atan2(ecl_lon.cos());
    let declination = (obliquity.sin() * ecl_lon.sin()).asin();

    let gmst_deg = (280.460_618_37 + 360.985_647_366_29 * d).rem_euclid(360.0);
    let hour_angle = (gmst_deg + lon_deg - right_ascension.to_degrees()).to_radians();

    let lat = lat_deg.to_radians();
    (lat.sin() * declination.sin() + lat.cos() * declination.cos() * hour_angle.cos())
        .asin()
        .to_degrees()
}

/// Returns true if the sun is below the horizon at the given UTC timestamp and coordinates.
pub fn is_night_at(unix_secs: f64, lat_deg: f64, lon_deg: f64) -> bool {
    sun_elevation_deg(unix_secs, lat_deg, lon_deg) < SUNSET_ELEVATION_DEG
}

/// Resolves current night mode state given mode and optional `(lat, lon)` coordinates.
pub fn current_is_night(mode: NightMode, coords: Option<(f64, f64)>) -> Option<bool> {
    match mode {
        NightMode::Off => None,
        NightMode::Day => Some(false),
        NightMode::Night => Some(true),
        NightMode::Auto => {
            let (lat, lon) = coords?;
            let now = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .ok()?
                .as_secs_f64();
            if now < MIN_VALID_UNIX_SECS {
                return None;
            }
            Some(is_night_at(now, lat, lon))
        }
    }
}

/// Builds a plaintext AAP `SENSOR_MESSAGE_BATCH` payload (`[msg_id u16 BE][SensorBatch protobuf]`)
/// carrying a single `NightModeData { night_mode = is_night }` entry (SensorBatch field 10).
pub fn build_night_mode_batch(is_night: bool) -> Vec<u8> {
    // NightModeData { optional bool night_mode = 1; }
    let nm_fields = vec![wire::WireField::varint(1, u64::from(is_night))];
    let nm_bytes = wire::encode_fields(&nm_fields);
    // SensorBatch { repeated NightModeData night_mode_data = 10; }
    let batch_fields = vec![wire::WireField::len(10, nm_bytes)];
    let batch_bytes = wire::encode_fields(&batch_fields);

    let mut payload = Vec::with_capacity(2 + batch_bytes.len());
    payload.extend_from_slice(&SENSOR_MESSAGE_BATCH.to_be_bytes());
    payload.extend_from_slice(&batch_bytes);
    payload
}

#[cfg(test)]
mod tests {
    use super::*;

    const DEC21_0000_UTC: f64 = 1_797_811_200.0;

    #[test]
    fn solar_elevation_matches_day_and_night() {
        // Florianopolis / Imbituba SC, Brazil (-28.24, -48.67), Dec 21 southern summer
        let (lat, lon) = (-28.24, -48.67);
        let midday_utc = DEC21_0000_UTC + 15.0 * 3600.0; // ~12:00 BRT
        let midnight_utc = DEC21_0000_UTC + 3.0 * 3600.0; // ~00:00 BRT
        assert!(!is_night_at(midday_utc, lat, lon));
        assert!(is_night_at(midnight_utc, lat, lon));
    }

    #[test]
    fn night_mode_batch_encodes_valid_sensor_batch() {
        let msg = build_night_mode_batch(true);
        assert_eq!(u16::from_be_bytes([msg[0], msg[1]]), SENSOR_MESSAGE_BATCH);
        let fields = wire::decode_fields(&msg[2..]).unwrap();
        assert_eq!(fields.len(), 1);
        assert_eq!(fields[0].field_number, 10);
        let nm = wire::decode_fields(fields[0].as_bytes().unwrap()).unwrap();
        assert_eq!(nm[0].field_number, 1);
        assert_eq!(nm[0].as_varint(), Some(1));
    }
}
