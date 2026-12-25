//! Android Auto Protocol (AAP) transport framing.
//!
//! Wire layout: `[ch: u8][flags: u8][len: u16 BE]` followed by optional `[total: u32 BE]`
//! when `(flags & MASK) == FIRST` (multi-frame message start), then `len` bytes of payload.

use std::ops::Range;

pub const FIRST: u8 = 1 << 0;
pub const LAST: u8 = 1 << 1;
pub const MASK: u8 = FIRST | LAST;
/// Control message (e.g. CHANNEL_OPEN) on a service channel.
pub const CONTROL: u8 = 1 << 2;
/// Payload is encrypted via the session TLS record layer.
pub const ENCRYPTED: u8 = 1 << 3;

/// Plaintext payload size per FIRST fragment in native AA streams.
pub const FIRST_CHUNK: usize = 16_120;
/// Continuation headers are 4 bytes shorter, so their payload is 4 bytes larger.
pub const CONT_CHUNK: usize = FIRST_CHUNK + 4;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Header {
    pub ch: u8,
    pub flags: u8,
    /// Total plaintext message length; meaningful only when `extended(flags)` is true.
    pub total: u32,
    /// Frame header length in bytes (4 or 8).
    pub hlen: usize,
    /// Frame payload length in bytes.
    pub len: usize,
}

impl Header {
    pub fn total_frame_len(&self) -> usize {
        self.hlen + self.len
    }

    pub fn is_first(&self) -> bool {
        self.flags & FIRST != 0
    }

    pub fn is_last(&self) -> bool {
        self.flags & LAST != 0
    }

    pub fn is_single(&self) -> bool {
        (self.flags & MASK) == (FIRST | LAST)
    }

    pub fn is_encrypted(&self) -> bool {
        self.flags & ENCRYPTED != 0
    }
}

/// Returns true for FIRST-without-LAST frames, which carry a 4-byte total length field.
pub fn extended(flags: u8) -> bool {
    (flags & MASK) == FIRST
}

pub fn header_len(flags: u8) -> usize {
    if extended(flags) {
        8
    } else {
        4
    }
}

/// Parses the header of the first complete frame in `buf`, or `None` if more bytes are needed.
pub fn parse(buf: &[u8]) -> Option<Header> {
    let flags = *buf.get(1)?;
    let hlen = header_len(flags);
    let hdr = buf.get(..hlen)?;
    let len = u16::from_be_bytes([hdr[2], hdr[3]]) as usize;
    let total = if hlen == 8 {
        u32::from_be_bytes([hdr[4], hdr[5], hdr[6], hdr[7]])
    } else {
        0
    };
    (buf.len() >= hlen + len).then_some(Header {
        ch: hdr[0],
        flags,
        total,
        hlen,
        len,
    })
}

/// Appends a frame header with a placeholder payload length; returns its byte offset for [`end`].
pub fn begin(out: &mut Vec<u8>, ch: u8, flags: u8, total: u32) -> usize {
    let at = out.len();
    out.extend_from_slice(&[ch, flags, 0, 0]);
    if extended(flags) {
        out.extend_from_slice(&total.to_be_bytes());
    }
    at
}

/// Patches the length field of the frame started at `at` to match all bytes appended after its header.
pub fn end(out: &mut [u8], at: usize) -> crate::Result<()> {
    let hlen = header_len(out[at + 1]);
    let len = out.len().saturating_sub(at + hlen);
    let len = u16::try_from(len).map_err(|_| format!("AAP frame payload too large: {len}"))?;
    out[at + 2..at + 4].copy_from_slice(&len.to_be_bytes());
    Ok(())
}

/// Encodes a single AAP frame directly into `out`.
pub fn encode_frame(
    out: &mut Vec<u8>,
    ch: u8,
    flags: u8,
    total: u32,
    payload: &[u8],
) -> crate::Result<()> {
    let at = begin(out, ch, flags, total);
    out.extend_from_slice(payload);
    end(out, at)
}

/// Splits a plaintext message of `len` bytes into `(frag_flags, range)` chunks.
pub fn fragments(len: usize) -> impl Iterator<Item = (u8, Range<usize>)> {
    let mut pos = 0;
    let mut done = false;
    std::iter::from_fn(move || {
        if done {
            return None;
        }
        let first = pos == 0;
        let end_pos = len.min(pos + if first { FIRST_CHUNK } else { CONT_CHUNK });
        done = end_pos == len;
        let kind = if first { FIRST } else { 0 } | if done { LAST } else { 0 };
        let range = pos..end_pos;
        pos = end_pos;
        Some((kind, range))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_short_header() {
        let mut buf = Vec::new();
        encode_frame(&mut buf, 3, ENCRYPTED | FIRST | LAST, 99, &[1, 2, 3]).unwrap();
        assert_eq!(buf, [3, 0x0b, 0, 3, 1, 2, 3]);
        let h = parse(&buf).unwrap();
        assert_eq!(
            h,
            Header {
                ch: 3,
                flags: 0x0b,
                total: 0,
                hlen: 4,
                len: 3,
            }
        );
        assert!(h.is_single());
        assert!(h.is_encrypted());
    }

    #[test]
    fn roundtrip_extended_header() {
        let mut buf = Vec::new();
        encode_frame(&mut buf, 1, FIRST, 0x0102_0304, &[9; 5]).unwrap();
        assert_eq!(buf[..8], [1, FIRST, 0, 5, 1, 2, 3, 4]);
        let h = parse(&buf).unwrap();
        assert_eq!(h.hlen, 8);
        assert_eq!(h.total, 0x0102_0304);
        assert_eq!(h.len, 5);
    }

    #[test]
    fn fragments_split_large_messages() {
        let f: Vec<_> = fragments(55_251).collect();
        assert_eq!(
            f,
            [
                (FIRST, 0..16_120),
                (0, 16_120..32_244),
                (0, 32_244..48_368),
                (LAST, 48_368..55_251),
            ]
        );
    }
}
