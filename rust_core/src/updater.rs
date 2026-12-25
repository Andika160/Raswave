#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GithubReleaseInfo {
    pub tag_name: String,
    pub name: String,
    pub body: String,
    pub version_code: i32,
    pub apk_download_url: String,
}

pub fn parse_tag_to_version_code(tag_name: &str) -> i32 {
    let clean = tag_name
        .trim()
        .trim_start_matches('v')
        .trim_start_matches('V');
    let parts: Vec<i32> = clean
        .split('.')
        .map(|seg| {
            let digits: String = seg.chars().take_while(|c| c.is_ascii_digit()).collect();
            digits.parse::<i32>().unwrap_or(0)
        })
        .collect();
    let major = parts.first().copied().unwrap_or(0);
    let minor = parts.get(1).copied().unwrap_or(0);
    let patch = parts.get(2).copied().unwrap_or(0);
    major
        .saturating_mul(1_000_000)
        .saturating_add(minor.saturating_mul(1_000))
        .saturating_add(patch)
}

pub fn compare_semver(a: &str, b: &str) -> i32 {
    let parse_parts = |s: &str| -> Vec<i32> {
        s.trim()
            .trim_start_matches('v')
            .trim_start_matches('V')
            .split('.')
            .map(|seg| {
                let digits: String = seg.chars().take_while(|c| c.is_ascii_digit()).collect();
                digits.parse::<i32>().unwrap_or(0)
            })
            .collect()
    };
    let pa = parse_parts(a);
    let pb = parse_parts(b);
    let len = pa.len().max(pb.len()).max(3);
    for i in 0..len {
        let va = pa.get(i).copied().unwrap_or(0);
        let vb = pb.get(i).copied().unwrap_or(0);
        if va != vb {
            return if va > vb { 1 } else { -1 };
        }
    }
    0
}

pub fn parse_github_latest_release(json_text: &str) -> Option<GithubReleaseInfo> {
    let trimmed = json_text.trim();
    if !trimmed.starts_with('{') {
        return None;
    }

    let tag_name = extract_top_level_json_string(trimmed, "tag_name")?
        .trim()
        .to_string();
    if tag_name.is_empty() {
        return None;
    }
    let version_code = parse_tag_to_version_code(&tag_name);
    if version_code <= 0 {
        return None;
    }

    let name = extract_top_level_json_string(trimmed, "name")
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| tag_name.clone());
    let body = extract_top_level_json_string(trimmed, "body")
        .map(|s| s.trim().to_string())
        .unwrap_or_default();
    let apk_download_url = extract_apk_download_url_from_assets(trimmed).unwrap_or_default();

    Some(GithubReleaseInfo {
        tag_name,
        name,
        body,
        version_code,
        apk_download_url,
    })
}

fn find_top_level_key_value_start(json: &str, target_key: &str) -> Option<usize> {
    let start = json.find('{')?;
    let bytes = json.as_bytes();
    let mut i = start + 1;
    let mut depth = 1i32;

    while i < bytes.len() && depth > 0 {
        let c = bytes[i] as char;
        if c.is_ascii_whitespace() || c == ',' || c == ':' {
            i += 1;
        } else if c == '{' || c == '[' {
            depth += 1;
            i += 1;
        } else if c == '}' || c == ']' {
            depth -= 1;
            i += 1;
        } else if c == '"' {
            let (lit, next_idx) = read_json_string_literal(json, i)?;
            if depth == 1 {
                let mut j = next_idx;
                while j < bytes.len() && (bytes[j] as char).is_ascii_whitespace() {
                    j += 1;
                }
                if j < bytes.len() && bytes[j] == b':' {
                    j += 1;
                    while j < bytes.len() && (bytes[j] as char).is_ascii_whitespace() {
                        j += 1;
                    }
                    if lit == target_key {
                        return Some(j);
                    }
                    i = j;
                    continue;
                }
            }
            i = next_idx;
        } else {
            i += 1;
        }
    }
    None
}

fn extract_apk_download_url_from_assets(json: &str) -> Option<String> {
    let val_start = find_top_level_key_value_start(json, "assets")?;
    if json.as_bytes().get(val_start) != Some(&b'[') {
        return None;
    }
    let arr_start = val_start;
    let bytes = json.as_bytes();
    let mut i = arr_start + 1;
    let mut first_valid: Option<String> = None;

    while i < bytes.len() {
        let ch = bytes[i] as char;
        if ch == ']' {
            break;
        }
        if ch == '{' {
            let end = find_matching_brace(json, i)?;
            let obj = &json[i..=end];
            let dl_url = extract_object_json_string(obj, "browser_download_url")
                .unwrap_or_default()
                .trim()
                .to_string();
            let asset_name = extract_object_json_string(obj, "name")
                .unwrap_or_default()
                .trim()
                .to_string();
            let content_type = extract_object_json_string(obj, "content_type")
                .unwrap_or_default()
                .trim()
                .to_string();
            let is_http = dl_url.starts_with("https://") || dl_url.starts_with("http://");
            if is_http {
                if first_valid.is_none() {
                    first_valid = Some(dl_url.clone());
                }
                let url_no_query = dl_url.split('?').next().unwrap_or(&dl_url);
                let is_apk = asset_name.to_ascii_lowercase().ends_with(".apk")
                    || url_no_query.to_ascii_lowercase().ends_with(".apk")
                    || content_type.eq_ignore_ascii_case("application/vnd.android.package-archive");
                if is_apk {
                    return Some(dl_url);
                }
            }
            i = end + 1;
        } else {
            i += 1;
        }
    }
    first_valid
}

fn find_matching_brace(json: &str, start: usize) -> Option<usize> {
    let mut depth = 0i32;
    let mut in_string = false;
    let mut escaped = false;

    for (offset, c) in json[start..].char_indices() {
        if in_string {
            if escaped {
                escaped = false;
            } else if c == '\\' {
                escaped = true;
            } else if c == '"' {
                in_string = false;
            }
        } else {
            match c {
                '"' => in_string = true,
                '{' => depth += 1,
                '}' => {
                    depth -= 1;
                    if depth == 0 {
                        return Some(start + offset);
                    }
                }
                _ => {}
            }
        }
    }
    None
}

fn extract_top_level_json_string(json: &str, target_key: &str) -> Option<String> {
    let start = json.find('{')?;
    let bytes = json.as_bytes();
    let mut i = start + 1;
    let mut depth = 1i32;

    while i < bytes.len() && depth > 0 {
        let c = bytes[i] as char;
        if c.is_ascii_whitespace() || c == ',' || c == ':' {
            i += 1;
        } else if c == '{' || c == '[' {
            depth += 1;
            i += 1;
        } else if c == '}' || c == ']' {
            depth -= 1;
            i += 1;
        } else if c == '"' {
            let (lit, next_idx) = read_json_string_literal(json, i)?;
            if depth == 1 {
                let mut j = next_idx;
                while j < bytes.len() && (bytes[j] as char).is_ascii_whitespace() {
                    j += 1;
                }
                if j < bytes.len() && bytes[j] == b':' {
                    j += 1;
                    while j < bytes.len() && (bytes[j] as char).is_ascii_whitespace() {
                        j += 1;
                    }
                    if lit == target_key {
                        if j < bytes.len() && bytes[j] == b'"' {
                            return read_json_string_literal(json, j).map(|(v, _)| v);
                        }
                        return None;
                    }
                    i = j;
                    continue;
                }
            }
            i = next_idx;
        } else {
            i += 1;
        }
    }
    None
}

fn extract_object_json_string(obj: &str, target_key: &str) -> Option<String> {
    extract_top_level_json_string(obj, target_key)
}

pub fn read_json_string_literal(json: &str, start_quote: usize) -> Option<(String, usize)> {
    let bytes = json.as_bytes();
    if start_quote >= bytes.len() || bytes[start_quote] != b'"' {
        return None;
    }
    let mut i = start_quote + 1;
    let mut escaped = false;
    while i < bytes.len() {
        let b = bytes[i];
        if escaped {
            escaped = false;
        } else if b == b'\\' {
            escaped = true;
        } else if b == b'"' {
            let raw = &json[start_quote + 1..i];
            return Some((unescape_json_string(raw), i + 1));
        }
        i += 1;
    }
    None
}

pub fn unescape_json_string(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let chars: Vec<char> = raw.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        if c == '\\' && i + 1 < chars.len() {
            let next = chars[i + 1];
            match next {
                '"' => { out.push('"'); i += 2; }
                '\\' => { out.push('\\'); i += 2; }
                '/' => { out.push('/'); i += 2; }
                'b' => { out.push('\x08'); i += 2; }
                'f' => { out.push('\x0C'); i += 2; }
                'n' => { out.push('\n'); i += 2; }
                'r' => { out.push('\r'); i += 2; }
                't' => { out.push('\t'); i += 2; }
                'u' if i + 5 < chars.len() => {
                    let hex: String = chars[i + 2..i + 6].iter().collect();
                    if let Ok(code) = u32::from_str_radix(&hex, 16) {
                        if let Some(ch) = char::from_u32(code) {
                            out.push(ch);
                            i += 6;
                            continue;
                        }
                    }
                    out.push(next);
                    i += 2;
                }
                _ => { out.push(next); i += 2; }
            }
        } else {
            out.push(c);
            i += 1;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_github_release_and_picks_apk_even_when_assets_precede_name() {
        assert_eq!(parse_tag_to_version_code("v1.3.2"), 1_003_002);
        assert_eq!(parse_tag_to_version_code("v2.0.0"), 2_000_000);
        assert_eq!(compare_semver("1.4.3", "1.3.2"), 1);
        assert_eq!(compare_semver("v1.3.2", "1.3.2"), 0);

        let json = r#"{
  "tag_name": "v1.4.3",
  "assets": [
    {"name": "checksums.txt", "content_type": "text/plain", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.4.3/checksums.txt"},
    {"name": "Raswave-1.4.3.apk", "content_type": "application/vnd.android.package-archive", "browser_download_url": "https://github.com/Andika160/Raswave/releases/download/v1.4.3/Raswave-1.4.3.apk"}
  ],
  "name": "Raswave v1.4.3",
  "body": "Perluasan Rust core\r\n- Lebih ringan"
}"#;
        let rel = parse_github_latest_release(json).unwrap();
        assert_eq!(rel.tag_name, "v1.4.3");
        assert_eq!(rel.name, "Raswave v1.4.3");
        assert_eq!(rel.version_code, 1_004_003);
        assert_eq!(rel.body, "Perluasan Rust core\r\n- Lebih ringan");
        assert_eq!(
            rel.apk_download_url,
            "https://github.com/Andika160/Raswave/releases/download/v1.4.3/Raswave-1.4.3.apk"
        );
    }
}
