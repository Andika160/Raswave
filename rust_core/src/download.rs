use crate::tracker::percent_decode;

/// Guess a safe, readable filename from a URL, optional Content-Disposition header,
/// and optional MIME type. Handles RFC 5987 `filename*` and preserves version dots
/// in APK/XAPK/ZIP filenames.
pub fn guess_file_name(
    url: &str,
    content_disposition: Option<&str>,
    mime_type: Option<&str>,
) -> String {
    let mut name = content_disposition
        .and_then(extract_content_disposition_filename)
        .filter(|s| !s.trim().is_empty());

    if name.is_none() {
        let stripped = url
            .split('#')
            .next()
            .unwrap_or(url)
            .split('?')
            .next()
            .unwrap_or(url);
        if let Some(last) = stripped.rsplit('/').next() {
            let decoded = percent_decode(last).trim().to_string();
            if !decoded.is_empty() && decoded != "." && decoded != ".." {
                name = Some(decoded);
            }
        }
    }

    let raw = name.unwrap_or_else(|| "download".to_string());
    let sanitized = sanitize_file_name(&raw);

    let ext_hint = mime_type.and_then(extension_for_mime);
    let current_ext = file_extension(&sanitized);

    let final_name = match (current_ext, ext_hint) {
        (Some(cur), Some(hint)) if cur.eq_ignore_ascii_case("bin") && hint != "bin" => {
            let stem = &sanitized[..sanitized.len() - cur.len() - 1];
            format!("{stem}.{hint}")
        }
        (None, Some(hint)) if !hint.is_empty() => format!("{sanitized}.{hint}"),
        (Some(_), _) => sanitized,
        (None, _) => {
            if sanitized.is_empty() {
                "download.bin".to_string()
            } else {
                sanitized
            }
        }
    };

    if final_name.trim().is_empty() {
        "download.bin".to_string()
    } else {
        final_name
    }
}

fn extract_content_disposition_filename(header: &str) -> Option<String> {
    let lower = header.to_ascii_lowercase();

    // RFC 5987 filename*=UTF-8''...
    if let Some(idx) = lower.find("filename*=") {
        let after = &header[idx + "filename*=".len()..];
        let token = after.split(';').next().unwrap_or(after).trim();
        let trimmed = token.trim_matches('"');
        let value = if let Some(pos) = trimmed.find("''") {
            &trimmed[pos + 2..]
        } else {
            trimmed
        };
        let decoded = percent_decode(value).trim().to_string();
        if !decoded.is_empty() {
            return Some(decoded);
        }
    }

    // Standard filename="..." or filename=...
    if let Some(idx) = lower.find("filename=") {
        let after = &header[idx + "filename=".len()..];
        let trimmed = after.trim_start();
        let value = if let Some(rest) = trimmed.strip_prefix('"') {
            rest.split('"').next().unwrap_or(rest)
        } else {
            trimmed.split(';').next().unwrap_or(trimmed).trim()
        };
        let decoded = percent_decode(value).trim().to_string();
        if !decoded.is_empty() {
            return Some(decoded);
        }
    }

    None
}

/// Remove path separators and illegal filesystem characters without stripping dots
/// used in version numbers (e.g., `app.1.2.3.apk`).
pub fn sanitize_file_name(input: &str) -> String {
    let base = input.rsplit(['/', '\\']).next().unwrap_or(input);
    let mut out = String::with_capacity(base.len());
    for ch in base.chars() {
        let invalid = matches!(ch, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*')
            || (ch as u32) < 0x20;
        if invalid {
            out.push('_');
        } else {
            out.push(ch);
        }
    }
    let trimmed = out.trim().trim_matches(|c| c == '.' && out.len() <= 2);
    if trimmed.is_empty() {
        "download".to_string()
    } else if trimmed.len() > 180 {
        // Preserve extension when truncating long names.
        if let Some(ext) = file_extension(trimmed) {
            let max_stem = 180usize.saturating_sub(ext.len() + 1);
            let stem: String = trimmed.chars().take(max_stem).collect();
            format!("{stem}.{ext}")
        } else {
            trimmed.chars().take(180).collect()
        }
    } else {
        trimmed.to_string()
    }
}

pub fn file_extension(name: &str) -> Option<&str> {
    let dot = name.rfind('.')?;
    if dot == 0 || dot + 1 >= name.len() {
        return None;
    }
    let ext = &name[dot + 1..];
    if ext.len() > 12 || !ext.chars().all(|c| c.is_ascii_alphanumeric()) {
        return None;
    }
    Some(ext)
}

pub fn is_apk_file(file_name: &str, mime_type: &str) -> bool {
    let lower_name = file_name.trim().to_ascii_lowercase();
    let lower_mime = mime_type.trim().to_ascii_lowercase();
    lower_name.ends_with(".apk")
        || lower_name.ends_with(".xapk")
        || lower_name.ends_with(".apks")
        || lower_name.ends_with(".apkm")
        || lower_mime == "application/vnd.android.package-archive"
        || lower_mime == "application/vnd.android.xapk"
        || lower_mime == "application/x-apks"
}

pub fn resolve_mime_for_file_name(file_name: &str, fallback_mime: Option<&str>) -> String {
    let ext = file_extension(file_name)
        .map(|e| e.to_ascii_lowercase())
        .unwrap_or_default();

    let resolved = match ext.as_str() {
        "apk" => Some("application/vnd.android.package-archive"),
        "xapk" | "apks" | "apkm" | "zip" => Some("application/zip"),
        "pdf" => Some("application/pdf"),
        "jpg" | "jpeg" => Some("image/jpeg"),
        "png" => Some("image/png"),
        "webp" => Some("image/webp"),
        "gif" => Some("image/gif"),
        "svg" => Some("image/svg+xml"),
        "mp4" => Some("video/mp4"),
        "webm" => Some("video/webm"),
        "mkv" => Some("video/x-matroska"),
        "mp3" => Some("audio/mpeg"),
        "m4a" => Some("audio/mp4"),
        "ogg" => Some("audio/ogg"),
        "wav" => Some("audio/wav"),
        "flac" => Some("audio/flac"),
        "txt" | "log" | "md" => Some("text/plain"),
        "html" | "htm" => Some("text/html"),
        "css" => Some("text/css"),
        "js" | "mjs" => Some("application/javascript"),
        "json" => Some("application/json"),
        "xml" => Some("application/xml"),
        "csv" => Some("text/csv"),
        "doc" => Some("application/msword"),
        "docx" => Some("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        "xls" => Some("application/vnd.ms-excel"),
        "xlsx" => Some("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        "ppt" => Some("application/vnd.ms-powerpoint"),
        "pptx" => Some("application/vnd.openxmlformats-officedocument.presentationml.presentation"),
        "tar" => Some("application/x-tar"),
        "gz" => Some("application/gzip"),
        "7z" => Some("application/x-7z-compressed"),
        "rar" => Some("application/vnd.rar"),
        _ => None,
    };

    if let Some(mime) = resolved {
        return mime.to_string();
    }

    if let Some(fb) = fallback_mime {
        let clean = fb.split(';').next().unwrap_or(fb).trim().to_ascii_lowercase();
        if !clean.is_empty() && clean != "application/octet-stream" {
            return clean;
        }
    }

    "application/octet-stream".to_string()
}

pub fn build_mime_candidates(file_name: &str, declared_mime: Option<&str>) -> Vec<String> {
    let mut out: Vec<String> = Vec::with_capacity(5);
    let mut push_unique = |m: &str| {
        let clean = m.split(';').next().unwrap_or(m).trim().to_ascii_lowercase();
        if !clean.is_empty() && !out.iter().any(|x| x == &clean) {
            out.push(clean);
        }
    };

    let lower_name = file_name.trim().to_ascii_lowercase();
    if lower_name.ends_with(".apk") {
        push_unique("application/vnd.android.package-archive");
    } else if lower_name.ends_with(".xapk")
        || lower_name.ends_with(".apks")
        || lower_name.ends_with(".apkm")
    {
        push_unique("application/vnd.android.package-archive");
        push_unique("application/zip");
        push_unique("application/octet-stream");
    }

    let resolved = resolve_mime_for_file_name(file_name, declared_mime);
    push_unique(&resolved);

    if let Some(decl) = declared_mime {
        push_unique(decl);
    }

    push_unique("application/octet-stream");
    push_unique("*/*");
    out
}

fn extension_for_mime(mime: &str) -> Option<&'static str> {
    let clean = mime.split(';').next().unwrap_or(mime).trim().to_ascii_lowercase();
    match clean.as_str() {
        "application/vnd.android.package-archive" => Some("apk"),
        "application/pdf" => Some("pdf"),
        "application/zip" => Some("zip"),
        "application/json" => Some("json"),
        "application/javascript" | "text/javascript" => Some("js"),
        "image/jpeg" => Some("jpg"),
        "image/png" => Some("png"),
        "image/webp" => Some("webp"),
        "image/gif" => Some("gif"),
        "image/svg+xml" => Some("svg"),
        "video/mp4" => Some("mp4"),
        "video/webm" => Some("webm"),
        "audio/mpeg" => Some("mp3"),
        "audio/mp4" => Some("m4a"),
        "audio/ogg" => Some("ogg"),
        "text/plain" => Some("txt"),
        "text/html" => Some("html"),
        "text/csv" => Some("csv"),
        _ => None,
    }
}

pub fn format_bytes(bytes: u64) -> String {
    const KB: f64 = 1024.0;
    const MB: f64 = 1024.0 * 1024.0;
    const GB: f64 = 1024.0 * 1024.0 * 1024.0;
    let b = bytes as f64;
    if b >= GB {
        format!("{:.2} GB", b / GB)
    } else if b >= MB {
        format!("{:.1} MB", b / MB)
    } else if b >= KB {
        format!("{:.1} KB", b / KB)
    } else {
        format!("{bytes} B")
    }
}

/// Computes smoothed download throughput (bytes/sec) using an EMA (alpha = 0.35).
pub fn update_ema_speed_bps(prev_bps: u64, delta_bytes: u64, elapsed_ms: u64) -> u64 {
    if elapsed_ms == 0 {
        return prev_bps;
    }
    let instant_bps = delta_bytes.saturating_mul(1000) / elapsed_ms;
    if prev_bps == 0 {
        instant_bps
    } else {
        (instant_bps.saturating_mul(35).saturating_add(prev_bps.saturating_mul(65))) / 100
    }
}

/// Estimates remaining seconds for a download; returns None if total or speed is unknown.
pub fn estimate_eta_seconds(
    downloaded_bytes: u64,
    total_bytes: u64,
    speed_bps: u64,
) -> Option<u64> {
    if total_bytes == 0 || speed_bps == 0 {
        return None;
    }
    if downloaded_bytes >= total_bytes {
        return Some(0);
    }
    let remaining = total_bytes - downloaded_bytes;
    Some(remaining.div_ceil(speed_bps))
}

/// Formats ETA seconds into compact human-readable form (e.g. "45s", "2m 10s", "1h 5m").
pub fn format_eta_seconds(eta_secs: u64, indonesian: bool) -> String {
    if eta_secs < 60 {
        return if indonesian {
            format!("{eta_secs}d")
        } else {
            format!("{eta_secs}s")
        };
    }
    if eta_secs < 3600 {
        let mins = eta_secs / 60;
        let secs = eta_secs % 60;
        return if secs > 0 {
            if indonesian {
                format!("{mins}m {secs}d")
            } else {
                format!("{mins}m {secs}s")
            }
        } else {
            format!("{mins}m")
        };
    }
    let hours = eta_secs / 3600;
    let mins = (eta_secs % 3600) / 60;
    if mins > 0 {
        if indonesian {
            format!("{hours}j {mins}m")
        } else {
            format!("{hours}h {mins}m")
        }
    } else if indonesian {
        format!("{hours}j")
    } else {
        format!("{hours}h")
    }
}

/// Pure-Rust FIPS 180-4 SHA-256 implementation (zero external crate bloat).
pub fn sha256_hex(data: &[u8]) -> String {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4,
        0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe,
        0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f,
        0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
        0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc,
        0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
        0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116,
        0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
        0xc67178f2,
    ];

    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
        0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ];

    let bit_len = (data.len() as u64).wrapping_mul(8);
    let mut padded = Vec::with_capacity(data.len() + 72);
    padded.extend_from_slice(data);
    padded.push(0x80);
    while (padded.len() % 64) != 56 {
        padded.push(0x00);
    }
    padded.extend_from_slice(&bit_len.to_be_bytes());

    let mut w = [0u32; 64];
    for chunk in padded.chunks_exact(64) {
        for (i, word) in w.iter_mut().take(16).enumerate() {
            let off = i * 4;
            *word = u32::from_be_bytes([chunk[off], chunk[off + 1], chunk[off + 2], chunk[off + 3]]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16].wrapping_add(s0).wrapping_add(w[i - 7]).wrapping_add(s1);
        }

        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let temp1 = hh.wrapping_add(s1).wrapping_add(ch).wrapping_add(K[i]).wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let temp2 = s0.wrapping_add(maj);

            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(temp1);
            d = c;
            c = b;
            b = a;
            a = temp1.wrapping_add(temp2);
        }

        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
        h[5] = h[5].wrapping_add(f);
        h[6] = h[6].wrapping_add(g);
        h[7] = h[7].wrapping_add(hh);
    }

    let mut hex = String::with_capacity(64);
    for word in h {
        use std::fmt::Write;
        let _ = write!(&mut hex, "{word:08x}");
    }
    hex
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn guesses_rfc5987_and_preserves_version_dots() {
        let name = guess_file_name(
            "https://example.com/dl?id=1",
            Some("attachment; filename*=UTF-8''Raswave.1.4.3.apk"),
            Some("application/octet-stream"),
        );
        assert_eq!(name, "Raswave.1.4.3.apk");
    }

    #[test]
    fn resolves_apk_and_xapk_mime_chains() {
        assert!(is_apk_file("Grok_1.2.67.xapk", "application/octet-stream"));
        let apk_chain = build_mime_candidates("app.apk", Some("application/octet-stream"));
        assert_eq!(apk_chain[0], "application/vnd.android.package-archive");
        let xapk_chain = build_mime_candidates("bundle.xapk", Some("application/octet-stream"));
        assert!(xapk_chain.contains(&"application/zip".to_string()));
    }

    #[test]
    fn sha256_matches_standard_vectors() {
        assert_eq!(
            sha256_hex(b""),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn formats_bytes_cleanly() {
        assert_eq!(format_bytes(512), "512 B");
        assert_eq!(format_bytes(2048), "2.0 KB");
        assert_eq!(format_bytes(19 * 1024 * 1024), "19.0 MB");
    }

    #[test]
    fn computes_ema_speed_and_eta() {
        assert_eq!(update_ema_speed_bps(0, 500_000, 1000), 500_000);
        // 35% of 1_000_000 + 65% of 500_000 = 350_000 + 325_000 = 675_000
        assert_eq!(update_ema_speed_bps(500_000, 1_000_000, 1000), 675_000);
        assert_eq!(update_ema_speed_bps(500_000, 100, 0), 500_000);

        assert_eq!(estimate_eta_seconds(0, 0, 1000), None);
        assert_eq!(estimate_eta_seconds(500, 1000, 0), None);
        assert_eq!(estimate_eta_seconds(1000, 1000, 500), Some(0));
        assert_eq!(estimate_eta_seconds(250, 1000, 500), Some(2)); // ceil(750/500)

        assert_eq!(format_eta_seconds(45, false), "45s");
        assert_eq!(format_eta_seconds(45, true), "45d");
        assert_eq!(format_eta_seconds(130, false), "2m 10s");
        assert_eq!(format_eta_seconds(130, true), "2m 10d");
        assert_eq!(format_eta_seconds(3660, false), "1h 1m");
        assert_eq!(format_eta_seconds(3660, true), "1j 1m");
    }
}
