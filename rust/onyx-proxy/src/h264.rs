//! H.264 Annex-B NAL unit scanner, SPS parser, zero-latency VUI rewriter, and keyframe recovery helpers.

pub const NAL_IDR: u8 = 5;
pub const NAL_SPS: u8 = 7;
pub const NAL_PPS: u8 = 8;

const START_CODE: [u8; 4] = [0, 0, 0, 1];

/// Iterates NAL units in an Annex-B stream with start codes stripped.
pub fn nals(buf: &[u8]) -> impl Iterator<Item = &[u8]> {
    let find_sc = |b: &[u8]| b.windows(3).position(|w| w == [0, 0, 1]);
    let mut rest = find_sc(buf).map(|i| &buf[i + 3..]);
    std::iter::from_fn(move || {
        let b = rest?;
        let (nal, next) = match find_sc(b) {
            Some(i) => (&b[..i], Some(&b[i + 3..])),
            None => (b, None),
        };
        rest = next;
        Some(
            nal.iter()
                .rposition(|&x| x != 0)
                .map_or(&nal[..0], |i| &nal[..=i]),
        )
    })
}

/// Returns `nal_unit_type` (`first_byte & 0x1f`), or 0 for an empty slice.
pub fn nal_type(nal: &[u8]) -> u8 {
    nal.first().map_or(0, |b| b & 0x1f)
}

/// Returns true if `buf` contains an IDR slice NAL (`nal_unit_type == 5`) as its first slice.
pub fn has_idr(mut buf: &[u8]) -> bool {
    while let Some(i) = buf.windows(3).position(|w| w == [0, 0, 1]) {
        buf = &buf[i + 3..];
        if let Some(t @ 1..=5) = buf.first().map(|b| b & 0x1f) {
            return t == NAL_IDR;
        }
    }
    false
}

/// Returns true if `buf` contains an SPS NAL unit.
pub fn has_sps(buf: &[u8]) -> bool {
    nals(buf).any(|n| nal_type(n) == NAL_SPS)
}

/// Extracts all SPS and PPS NALs from `buf`, re-emitted with 4-byte Annex-B start codes.
pub fn params(buf: &[u8]) -> Vec<u8> {
    nals(buf)
        .filter(|n| matches!(nal_type(n), NAL_SPS | NAL_PPS))
        .flat_map(|n| START_CODE.iter().chain(n))
        .copied()
        .collect()
}

/// Ensures an IDR access unit carries SPS+PPS parameters in front of it.
/// Used when regaining `VIDEO_FOCUS_PROJECTED` on MyLink 3 after reverse camera / native menus.
pub fn ensure_idr_params(au: &[u8], cached_params: &[u8]) -> Vec<u8> {
    if cached_params.is_empty() || has_sps(au) || !has_idr(au) {
        return au.to_vec();
    }
    let mut out = Vec::with_capacity(cached_params.len() + au.len());
    out.extend_from_slice(cached_params);
    out.extend_from_slice(au);
    out
}

/// Parses cropped display dimensions `(width, height)` from a single SPS NAL (start code stripped).
pub fn sps_size(sps: &[u8]) -> Option<(u32, u32)> {
    parse(&unescape(sps)).map(|s| s.size)
}

/// Appends `buf` to `out` with every SPS rewritten for zero-latency output (`max_num_reorder_frames = 0`)
/// and `level_idc` clamped to at most `max_level`.
pub fn zero_latency(buf: &[u8], out: &mut Vec<u8>, max_level: u8) {
    if !nals(buf).any(|n| nal_type(n) == NAL_SPS) {
        out.extend_from_slice(buf);
        return;
    }
    for n in nals(buf) {
        out.extend_from_slice(&START_CODE);
        let at = out.len();
        if nal_type(n) != NAL_SPS {
            out.extend_from_slice(n);
            continue;
        }
        out.extend_from_slice(&patch_sps(n).unwrap_or_else(|| n.to_vec()));
        if let Some(level) = out.get_mut(at + 3) {
            *level = (*level).min(max_level);
        }
    }
}

fn patch_sps(nal: &[u8]) -> Option<Vec<u8>> {
    let raw = unescape(nal);
    let s = parse(&raw)?;
    let mut w = BitWriter::default();
    w.copy(&raw, 0, s.vui);
    if raw.get(1) == Some(&66) && w.d.len() > 2 {
        w.d[2] |= 0xc0;
    }
    w.put(1, 1);
    match s.br_at {
        Some(at) => w.copy(&raw, s.vui + 1, at),
        None => w.put(0, 8),
    }
    let [mv, bytes, bits, h, v] =
        s.br.map_or([1, 2, 1, 15, 15], |b| [b[0], b[1], b[2], b[3], b[4]]);
    w.put(1, 1);
    w.put(mv.into(), 1);
    [bytes, bits, h, v, 0, s.refs.max(1)]
        .into_iter()
        .for_each(|x| w.ue(x));
    w.put(1, 1);
    while w.n % 8 != 0 {
        w.put(0, 1);
    }
    let mut out = Vec::with_capacity(w.d.len() + 4);
    let mut zeros = 0;
    for b in w.d {
        if zeros >= 2 && b <= 3 {
            out.push(3);
            zeros = 0;
        }
        out.push(b);
        zeros = if b == 0 { zeros + 1 } else { 0 };
    }
    Some(out)
}

fn unescape(nal: &[u8]) -> Vec<u8> {
    let mut zeros = 0;
    nal.iter()
        .copied()
        .filter(|&b| {
            let keep = zeros < 2 || b != 3;
            zeros = if b == 0 && keep { zeros + 1 } else { 0 };
            keep
        })
        .collect()
}

struct Sps {
    size: (u32, u32),
    refs: u32,
    vui: usize,
    br_at: Option<usize>,
    br: Option<[u32; 7]>,
}

fn parse(raw: &[u8]) -> Option<Sps> {
    let mut r = BitReader { d: raw, p: 8 };
    let profile = r.bits(8)?;
    r.bits(16)?;
    r.ue()?;
    let mut chroma = 1;
    if matches!(
        profile,
        100 | 110 | 122 | 244 | 44 | 83 | 86 | 118 | 128 | 138 | 139 | 134 | 135
    ) {
        let idc = r.ue()?;
        chroma = idc;
        if idc == 3 && r.bit()? == 1 {
            chroma = 0;
        }
        r.ue()?;
        r.ue()?;
        r.bit()?;
        if r.bit()? == 1 {
            for i in 0..if idc == 3 { 12 } else { 8 } {
                if r.bit()? == 1 {
                    let (mut last, mut next) = (8, 8);
                    for _ in 0..if i < 6 { 16 } else { 64 } {
                        if next != 0 {
                            next = (last + r.se()?).rem_euclid(256);
                        }
                        if next != 0 {
                            last = next;
                        }
                    }
                }
            }
        }
    }
    r.ue()?;
    match r.ue()? {
        0 => {
            r.ue()?;
        }
        1 => {
            r.bit()?;
            r.se()?;
            r.se()?;
            for _ in 0..r.ue()? {
                r.se()?;
            }
        }
        2 => {}
        _ => return None,
    }
    let refs = r.ue()?;
    r.bit()?;
    let w = u64::from(r.ue()?) + 1;
    let h = u64::from(r.ue()?) + 1;
    let frame = u64::from(r.bit()?);
    if frame == 0 {
        r.bit()?;
    }
    r.bit()?;
    let mut crop = [0u64; 4];
    if r.bit()? == 1 {
        for c in &mut crop {
            *c = u64::from(r.ue()?);
        }
    }
    let (cx, cy) = match chroma {
        1 => (2, 2),
        2 => (2, 1),
        _ => (1, 1),
    };
    let cy = cy * (2 - frame);
    let size = (
        u32::try_from((w * 16).checked_sub(cx * (crop[0] + crop[1]))?).ok()?,
        u32::try_from((h * 16 * (2 - frame)).checked_sub(cy * (crop[2] + crop[3]))?).ok()?,
    );
    let vui = r.p;
    let (mut br_at, mut br) = (None, None);
    if r.bit()? == 1 {
        if r.bit()? == 1 && r.bits(8)? == 255 {
            r.bits(32)?;
        }
        if r.bit()? == 1 {
            r.bit()?;
        }
        if r.bit()? == 1 {
            r.bits(4)?;
            if r.bit()? == 1 {
                r.bits(24)?;
            }
        }
        if r.bit()? == 1 {
            r.ue()?;
            r.ue()?;
        }
        if r.bit()? == 1 {
            r.bits(32)?;
            r.bits(32)?;
            r.bit()?;
        }
        let mut hrd = false;
        for _ in 0..2 {
            if r.bit()? == 1 {
                hrd = true;
                let n = r.ue()?;
                r.bits(8)?;
                for _ in 0..=n {
                    r.ue()?;
                    r.ue()?;
                    r.bit()?;
                }
                r.bits(20)?;
            }
        }
        if hrd {
            r.bit()?;
        }
        r.bit()?;
        br_at = Some(r.p);
        if r.bit()? == 1 {
            br = Some([
                r.bit()?,
                r.ue()?,
                r.ue()?,
                r.ue()?,
                r.ue()?,
                r.ue()?,
                r.ue()?,
            ]);
        }
    }
    Some(Sps {
        size,
        refs,
        vui,
        br_at,
        br,
    })
}

struct BitReader<'a> {
    d: &'a [u8],
    p: usize,
}

impl BitReader<'_> {
    fn bit(&mut self) -> Option<u32> {
        let b = self.d.get(self.p / 8)? >> (7 - self.p % 8) & 1;
        self.p += 1;
        Some(b.into())
    }

    fn bits(&mut self, n: u32) -> Option<u32> {
        (0..n).try_fold(0, |v, _| Some(v << 1 | self.bit()?))
    }

    fn ue(&mut self) -> Option<u32> {
        let mut z = 0;
        while self.bit()? == 0 {
            z += 1;
            if z > 31 {
                return None;
            }
        }
        Some((1u32 << z) - 1 + self.bits(z)?)
    }

    fn se(&mut self) -> Option<i32> {
        let k = self.ue()?;
        Some(if k & 1 == 1 {
            k.div_ceil(2) as i32
        } else {
            -((k / 2) as i32)
        })
    }
}

#[derive(Default)]
struct BitWriter {
    d: Vec<u8>,
    n: usize,
}

impl BitWriter {
    fn put(&mut self, v: u64, n: u32) {
        for i in (0..n).rev() {
            if self.n % 8 == 0 {
                self.d.push(0);
            }
            if v >> i & 1 == 1 {
                *self.d.last_mut().unwrap() |= 0x80 >> (self.n % 8);
            }
            self.n += 1;
        }
    }

    fn ue(&mut self, v: u32) {
        let x = u64::from(v) + 1;
        let len = 64 - x.leading_zeros();
        self.put(0, len - 1);
        self.put(x, len);
    }

    fn copy(&mut self, src: &[u8], from: usize, to: usize) {
        for p in from..to {
            self.put((src[p / 8] >> (7 - p % 8) & 1).into(), 1);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const HIGH_1080P: &[u8] = &[
        0x67, 0x64, 0x00, 0x28, 0xac, 0xd9, 0x40, 0x78, 0x02, 0x27, 0xe5, 0xc0, 0x44, 0x00, 0x00,
        0x03, 0x00, 0x04, 0x00, 0x00, 0x03, 0x00, 0xf0, 0x3c, 0x60, 0xc6, 0x58,
    ];

    #[test]
    fn detects_idr_and_prepends_cached_params() {
        let cfg = [0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1f, 0, 0, 0, 1, 0x68, 0xce];
        let idr_only = [0, 0, 0, 1, 0x65, 0x88, 0x84];
        let p_frame = [0, 0, 0, 1, 0x41, 0x9a, 0x01];

        let extracted = params(&cfg);
        assert_eq!(extracted, cfg);
        assert!(has_idr(&idr_only));
        assert!(!has_idr(&p_frame));

        let recovered = ensure_idr_params(&idr_only, &extracted);
        assert!(has_sps(&recovered));
        assert!(has_idr(&recovered));
        assert_eq!(&recovered[..cfg.len()], &cfg);
        assert_eq!(&recovered[cfg.len()..], &idr_only);

        // Non-IDR P-frame is left untouched
        assert_eq!(ensure_idr_params(&p_frame, &extracted), p_frame);
    }

    #[test]
    fn parses_sps_size_and_rewrites_zero_latency() {
        assert_eq!(sps_size(HIGH_1080P), Some((1920, 1080)));
        let mut out = Vec::new();
        zero_latency(&[&[0, 0, 0, 1][..], HIGH_1080P].concat(), &mut out, 0x28);
        assert_eq!(sps_size(&out[4..]), Some((1920, 1080)));
        let parsed = parse(&unescape(&out[4..])).unwrap();
        assert_eq!(parsed.br.unwrap()[5], 0);
    }
}
