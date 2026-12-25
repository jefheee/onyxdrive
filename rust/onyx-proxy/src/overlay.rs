//! Video channel monitor, geometry tracker, and MyLink 3 focus/keyframe recovery handler.
//!
//! **MyLink 3 Safety Invariant:**
//! Unlike `FLAG_KEEP_SCREEN` hacks that hide `VIDEO_FOCUS_NATIVE` from the phone, OnyxDrive
//! NEVER blocks, alters, or drops `VIDEO_FOCUS_NATIVE` or `VIDEO_FOCUS_PROJECTED` notifications.
//! Instead, it passes them through verbatim so Chevrolet MyLink 3 reverse camera and native menus
//! switch cleanly, and when `VIDEO_FOCUS_PROJECTED` is regained, ensures the next phone->car H.264
//! IDR keyframe carries valid SPS+PPS parameters so the hardware decoder resumes instantaneously.

use crate::h264;
use crate::patch::{
    parse_media_start, parse_video_focus_notification, NegotiatedGeometry, MEDIA_MESSAGE_CODEC_CONFIG,
    MEDIA_MESSAGE_DATA, MEDIA_MESSAGE_START, MEDIA_MESSAGE_STOP,
    MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION, VIDEO_FOCUS_NATIVE, VIDEO_FOCUS_NATIVE_TRANSIENT,
    VIDEO_FOCUS_PROJECTED, VIDEO_FOCUS_PROJECTED_NO_INPUT_FOCUS,
};
use log::info;

/// Header size of AAP `MEDIA_MESSAGE_DATA`: `[msg_id u16 BE][timestamp_us u64 BE]`.
pub const MEDIA_DATA_HDR: usize = 10;

/// Action produced by [`VideoFocusGuard`] on car->phone or phone->car video messages.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FocusEvent {
    None,
    /// Car took native screen (reverse camera / factory MyLink 3 menu).
    EnteredNative,
    /// Car returned projected screen; proxy awaits & guarantees a clean SPS+PPS+IDR keyframe.
    RegainedProjectedNeedKeyframe,
    /// Clean IDR keyframe passed through / patched with SPS+PPS after focus regain.
    KeyframeRecovered,
}

#[derive(Debug, Default)]
pub struct VideoFocusGuard {
    video_channel: Option<u8>,
    last_focus: Option<u64>,
    awaiting_keyframe_recovery: bool,
    cached_sps_pps: Vec<u8>,
    sps_dimensions: Option<(i32, i32)>,
    active_session_id: Option<i32>,
    active_config_index: usize,
}

impl VideoFocusGuard {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_video_channel(&mut self, ch: Option<u8>) {
        self.video_channel = ch;
    }

    pub fn video_channel(&self) -> Option<u8> {
        self.video_channel
    }

    pub fn last_focus(&self) -> Option<u64> {
        self.last_focus
    }

    pub fn is_awaiting_keyframe_recovery(&self) -> bool {
        self.awaiting_keyframe_recovery
    }

    pub fn cached_sps_pps(&self) -> &[u8] {
        &self.cached_sps_pps
    }

    pub fn sps_dimensions(&self) -> Option<(i32, i32)> {
        self.sps_dimensions
    }

    pub fn active_config_index(&self) -> usize {
        self.active_config_index
    }

    /// Observes a car->phone message on `channel`.
    ///
    /// **Always passes through untouched** (never drops or alters focus messages).
    pub fn observe_car_message(&mut self, channel: u8, msg: &[u8]) -> FocusEvent {
        if self.video_channel != Some(channel) || msg.len() < 2 {
            return FocusEvent::None;
        }
        let msg_id = u16::from_be_bytes([msg[0], msg[1]]);
        if msg_id != MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION {
            return FocusEvent::None;
        }
        let Some(mode) = parse_video_focus_notification(msg) else {
            return FocusEvent::None;
        };
        let prev = self.last_focus.replace(mode);

        match mode {
            VIDEO_FOCUS_NATIVE | VIDEO_FOCUS_NATIVE_TRANSIENT => {
                info!("video_focus: car entered NATIVE ({mode}) — passing through untouched");
                FocusEvent::EnteredNative
            }
            VIDEO_FOCUS_PROJECTED | VIDEO_FOCUS_PROJECTED_NO_INPUT_FOCUS => {
                let returning_from_native = matches!(
                    prev,
                    Some(VIDEO_FOCUS_NATIVE | VIDEO_FOCUS_NATIVE_TRANSIENT)
                );
                if returning_from_native {
                    self.awaiting_keyframe_recovery = true;
                    info!("video_focus: car regained PROJECTED ({mode}) — arming immediate IDR+SPS/PPS recovery");
                    FocusEvent::RegainedProjectedNeedKeyframe
                } else {
                    FocusEvent::None
                }
            }
            _ => FocusEvent::None,
        }
    }

    /// Processes a phone->car video message (`[msg_id u16 BE][body]`).
    ///
    /// - On `MEDIA_MESSAGE_CODEC_CONFIG`: caches Annex-B SPS+PPS and extracts SPS dimensions.
    /// - On `MEDIA_MESSAGE_START`: records session ID & selected configuration index.
    /// - On `MEDIA_MESSAGE_DATA`: if recovering from `VIDEO_FOCUS_NATIVE -> VIDEO_FOCUS_PROJECTED`
    ///   and this frame is an IDR without inline SPS, prepends cached SPS+PPS in place so
    ///   MyLink 3's hardware decoder displays the frame immediately without freezing.
    ///
    /// Returns `(FocusEvent, Option<usize>)` where the second item is `Some(config_index)` on `START`.
    pub fn on_phone_message(
        &mut self,
        channel: u8,
        msg: &mut Vec<u8>,
    ) -> (FocusEvent, Option<usize>) {
        if self.video_channel != Some(channel) || msg.len() < 2 {
            return (FocusEvent::None, None);
        }
        let msg_id = u16::from_be_bytes([msg[0], msg[1]]);
        match msg_id {
            MEDIA_MESSAGE_CODEC_CONFIG => {
                self.cache_codec_params(&msg[2..]);
                (FocusEvent::None, None)
            }
            MEDIA_MESSAGE_START => {
                if let Some((session_id, cfg_idx)) = parse_media_start(msg) {
                    self.active_session_id = Some(session_id);
                    self.active_config_index = cfg_idx;
                    return (FocusEvent::None, Some(cfg_idx));
                }
                (FocusEvent::None, None)
            }
            MEDIA_MESSAGE_STOP => {
                self.active_session_id = None;
                (FocusEvent::None, None)
            }
            MEDIA_MESSAGE_DATA if msg.len() > MEDIA_DATA_HDR => {
                let au = &msg[MEDIA_DATA_HDR..];
                if h264::has_sps(au) {
                    self.cache_codec_params(au);
                }
                if self.awaiting_keyframe_recovery && h264::has_idr(au) {
                    let recovered_au = h264::ensure_idr_params(au, &self.cached_sps_pps);
                    if recovered_au.len() != au.len() {
                        msg.truncate(MEDIA_DATA_HDR);
                        msg.extend_from_slice(&recovered_au);
                    }
                    self.awaiting_keyframe_recovery = false;
                    info!("video_focus: clean IDR keyframe delivered on PROJECTED regain");
                    return (FocusEvent::KeyframeRecovered, None);
                }
                (FocusEvent::None, None)
            }
            _ => (FocusEvent::None, None),
        }
    }

    fn cache_codec_params(&mut self, annex_b: &[u8]) {
        let p = h264::params(annex_b);
        if p.is_empty() {
            return;
        }
        if let Some(sps) = h264::nals(&p).find(|n| h264::nal_type(n) == h264::NAL_SPS) {
            if let Some((w, h)) = h264::sps_size(sps) {
                self.sps_dimensions = Some((w as i32, h as i32));
            }
        }
        self.cached_sps_pps = p;
    }

    /// Merges SPS-decoded dimensions (if available) with SDR-negotiated geometry.
    pub fn refine_geometry(&self, base: NegotiatedGeometry) -> NegotiatedGeometry {
        if let Some((w, h)) = self.sps_dimensions {
            if w > 0 && h > 0 && (w != base.width || h != base.height) {
                let wm = (base.width - base.view_width).max(0);
                let hm = (base.height - base.view_height).max(0);
                return NegotiatedGeometry {
                    width: w,
                    height: h,
                    view_width: (w - wm).max(1),
                    view_height: (h - hm).max(1),
                    dpi: base.dpi,
                    fps: base.fps,
                };
            }
        }
        base
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::patch::wire;

    fn focus_msg(mode: u64) -> Vec<u8> {
        let mut out = MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION.to_be_bytes().to_vec();
        out.extend_from_slice(&wire::encode_fields(&[
            wire::WireField::varint(1, mode),
            wire::WireField::varint(2, 1),
        ]));
        out
    }

    #[test]
    fn focus_native_to_projected_triggers_clean_idr_keyframe_recovery() {
        let mut guard = VideoFocusGuard::new();
        guard.set_video_channel(Some(3));

        // 1. Phone sends CODEC_CONFIG with SPS+PPS
        let sps_pps = vec![0, 0, 0, 1, 0x67, 0x42, 0xc0, 0x1f, 0, 0, 0, 1, 0x68, 0xce, 0x38, 0x80];
        let mut cfg_msg = MEDIA_MESSAGE_CODEC_CONFIG.to_be_bytes().to_vec();
        cfg_msg.extend_from_slice(&sps_pps);
        guard.on_phone_message(3, &mut cfg_msg);
        assert_eq!(guard.cached_sps_pps(), sps_pps.as_slice());

        // 2. Car switches to reverse camera (VIDEO_FOCUS_NATIVE) -> untouched pass-through
        let native = focus_msg(VIDEO_FOCUS_NATIVE);
        assert_eq!(guard.observe_car_message(3, &native), FocusEvent::EnteredNative);
        assert_eq!(guard.last_focus(), Some(VIDEO_FOCUS_NATIVE));

        // 3. Car returns from reverse camera (VIDEO_FOCUS_PROJECTED) -> arm IDR recovery
        let projected = focus_msg(VIDEO_FOCUS_PROJECTED);
        assert_eq!(
            guard.observe_car_message(3, &projected),
            FocusEvent::RegainedProjectedNeedKeyframe
        );
        assert!(guard.is_awaiting_keyframe_recovery());

        // 4. Phone emits an IDR without inline SPS -> guard prepends cached SPS+PPS cleanly
        let mut data_msg = Vec::new();
        data_msg.extend_from_slice(&MEDIA_MESSAGE_DATA.to_be_bytes());
        data_msg.extend_from_slice(&123_456u64.to_be_bytes()); // AA timestamp
        data_msg.extend_from_slice(&[0, 0, 0, 1, 0x65, 0x88, 0x84, 0x21]); // IDR slice only

        let (ev, _) = guard.on_phone_message(3, &mut data_msg);
        assert_eq!(ev, FocusEvent::KeyframeRecovered);
        assert!(!guard.is_awaiting_keyframe_recovery());
        assert!(h264::has_sps(&data_msg[MEDIA_DATA_HDR..]));
        assert!(h264::has_idr(&data_msg[MEDIA_DATA_HDR..]));
    }

    #[test]
    fn p_frame_keeps_recovery_armed_and_inline_sps_idr_is_not_duplicated() {
        let mut guard = VideoFocusGuard::new();
        guard.set_video_channel(Some(3));

        let sps_pps = vec![0, 0, 0, 1, 0x67, 0x42, 0xc0, 0x1f, 0, 0, 0, 1, 0x68, 0xce];
        let mut cfg = MEDIA_MESSAGE_CODEC_CONFIG.to_be_bytes().to_vec();
        cfg.extend_from_slice(&sps_pps);
        guard.on_phone_message(3, &mut cfg);

        assert_eq!(
            guard.observe_car_message(3, &focus_msg(VIDEO_FOCUS_NATIVE)),
            FocusEvent::EnteredNative
        );
        assert_eq!(
            guard.observe_car_message(3, &focus_msg(VIDEO_FOCUS_PROJECTED)),
            FocusEvent::RegainedProjectedNeedKeyframe
        );

        // Non-IDR P-frame arrives first -> recovery stays armed
        let mut p_msg = Vec::new();
        p_msg.extend_from_slice(&MEDIA_MESSAGE_DATA.to_be_bytes());
        p_msg.extend_from_slice(&1u64.to_be_bytes());
        p_msg.extend_from_slice(&[0, 0, 0, 1, 0x41, 0x9a, 0x01]);
        let (ev_p, _) = guard.on_phone_message(3, &mut p_msg);
        assert_eq!(ev_p, FocusEvent::None);
        assert!(guard.is_awaiting_keyframe_recovery());

        // IDR that already carries inline SPS+PPS -> passes through without duplicating headers
        let mut idr_with_sps = Vec::new();
        idr_with_sps.extend_from_slice(&MEDIA_MESSAGE_DATA.to_be_bytes());
        idr_with_sps.extend_from_slice(&2u64.to_be_bytes());
        idr_with_sps.extend_from_slice(&sps_pps);
        idr_with_sps.extend_from_slice(&[0, 0, 0, 1, 0x65, 0x88]);
        let orig_len = idr_with_sps.len();

        let (ev_idr, _) = guard.on_phone_message(3, &mut idr_with_sps);
        assert_eq!(ev_idr, FocusEvent::KeyframeRecovered);
        assert!(!guard.is_awaiting_keyframe_recovery());
        assert_eq!(idr_with_sps.len(), orig_len);
    }
}
