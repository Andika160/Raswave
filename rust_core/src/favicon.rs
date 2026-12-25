use url::Url;

/// Extracts prioritized icon URLs from HTML `<head>` markup.
/// Prefers `apple-touch-icon` -> larger PNG/WebP `icon` -> `shortcut icon`,
/// skipping `.svg` files that Android BitmapFactory cannot decode directly.
pub fn extract_icon_candidates(html: &str, page_url: &str) -> Vec<String> {
    let head = slice_head(html);
    let mut scored: Vec<(i32, String)> = Vec::new();
    let lower_head = head.to_ascii_lowercase();
    let mut cursor = 0usize;

    while let Some(rel_start) = lower_head[cursor..].find("<link") {
        let start = cursor + rel_start;
        let after = &head[start..];
        let Some(end_rel) = after.find('>') else {
            break;
        };
        let tag = &after[..=end_rel];
        cursor = start + end_rel + 1;

        let Some(rel_val) = extract_attr(tag, "rel") else {
            continue;
        };
        let rel_lower = rel_val.to_ascii_lowercase();
        let is_apple_touch = rel_lower.contains("apple-touch-icon");
        let is_icon = rel_lower.split_whitespace().any(|t| t == "icon");
        if !is_apple_touch && !is_icon {
            continue;
        }

        let Some(href_raw) = extract_attr(tag, "href") else {
            continue;
        };
        let href = href_raw.trim();
        if href.is_empty() || href.to_ascii_lowercase().starts_with("data:") {
            continue;
        }

        let Some(resolved) = resolve_url(page_url, href) else {
            continue;
        };
        let res_lower = resolved.to_ascii_lowercase();
        let path_part = res_lower.split('?').next().unwrap_or(&res_lower);
        if path_part.ends_with(".svg") {
            continue;
        }

        let size_score = extract_attr(tag, "sizes")
            .and_then(|s| parse_largest_icon_size(&s))
            .unwrap_or(0);

        let mut score = if is_apple_touch {
            1000
        } else if rel_lower.contains("shortcut") {
            400
        } else {
            600
        };

        // Prefer crisp raster icons near 96-256px for launcher/shortcut cards.
        if (96..=256).contains(&size_score) {
            score += 300;
        } else if (48..96).contains(&size_score) {
            score += 180;
        } else if size_score > 256 {
            score += 120;
        } else if size_score > 0 {
            score += 40;
        }

        if path_part.ends_with(".png") || path_part.ends_with(".webp") {
            score += 60;
        } else if path_part.ends_with(".ico") {
            score += 10;
        }

        if !scored.iter().any(|(_, u)| u == &resolved) {
            scored.push((score, resolved));
        }
    }

    scored.sort_by(|a, b| b.0.cmp(&a.0));
    let mut results: Vec<String> = scored.into_iter().map(|(_, u)| u).collect();

    if let Ok(base) = Url::parse(page_url) {
        if let Ok(default_ico) = base.join("/favicon.ico") {
            let ico_str = default_ico.to_string();
            if !results.iter().any(|u| u == &ico_str) {
                results.push(ico_str);
            }
        }
    }

    results
}

fn slice_head(html: &str) -> &str {
    let lower = html.to_ascii_lowercase();
    if let Some(end) = lower.find("</head>") {
        let safe_end = end.min(html.len());
        if html.is_char_boundary(safe_end) {
            return &html[..safe_end];
        }
    }
    let limit = 65_536.min(html.len());
    let mut end = limit;
    while end > 0 && !html.is_char_boundary(end) {
        end -= 1;
    }
    &html[..end]
}

fn extract_attr(tag: &str, attr_name: &str) -> Option<String> {
    let lower = tag.to_ascii_lowercase();
    let bytes = lower.as_bytes();
    let name_bytes = attr_name.as_bytes();
    let mut i = 0usize;

    while i + name_bytes.len() < bytes.len() {
        let prev_ok = i == 0 || bytes[i - 1].is_ascii_whitespace() || bytes[i - 1] == b'/';
        if prev_ok && &bytes[i..i + name_bytes.len()] == name_bytes {
            let mut j = i + name_bytes.len();
            while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                j += 1;
            }
            if j < bytes.len() && bytes[j] == b'=' {
                j += 1;
                while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                    j += 1;
                }
                if j >= bytes.len() {
                    return None;
                }
                let raw = &tag[j..];
                if let Some(rest) = raw.strip_prefix('"') {
                    let end = rest.find('"').unwrap_or(rest.len());
                    return Some(html_unescape(&rest[..end]));
                } else if let Some(rest) = raw.strip_prefix('\'') {
                    let end = rest.find('\'').unwrap_or(rest.len());
                    return Some(html_unescape(&rest[..end]));
                } else {
                    let end = raw
                        .find(|c: char| c.is_ascii_whitespace() || c == '>' || c == '/')
                        .unwrap_or(raw.len());
                    return Some(html_unescape(&raw[..end]));
                }
            }
        }
        i += 1;
    }
    None
}

fn html_unescape(s: &str) -> String {
    s.replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}

fn parse_largest_icon_size(sizes: &str) -> Option<i32> {
    let mut best = 0i32;
    for token in sizes.split_whitespace() {
        let lower = token.to_ascii_lowercase();
        if lower == "any" {
            continue;
        }
        if let Some((w, _h)) = lower.split_once('x') {
            if let Ok(n) = w.parse::<i32>() {
                if n > best {
                    best = n;
                }
            }
        }
    }
    if best > 0 { Some(best) } else { None }
}

fn resolve_url(base_url: &str, candidate: &str) -> Option<String> {
    let base = Url::parse(base_url).ok()?;
    let joined = base.join(candidate).ok()?;
    match joined.scheme() {
        "http" | "https" => Some(joined.to_string()),
        _ => None,
    }
}

/// Parses OpenSearch (`["query", ["s1", "s2"]]`) or DuckDuckGo (`[{"phrase":"..."}]`)
/// JSON suggestion responses without pulling in serde_json.
pub fn parse_search_suggestions(json: &str, max_items: usize) -> Vec<String> {
    let trimmed = json.trim();
    if trimmed.is_empty() || max_items == 0 {
        return Vec::new();
    }

    let mut out = Vec::new();

    if trimmed.contains("\"phrase\"") {
        let mut rest = trimmed;
        let marker = "\"phrase\"";
        while let Some(idx) = rest.find(marker) {
            rest = &rest[idx + marker.len()..];
            let Some(colon) = rest.find(':') else {
                break;
            };
            rest = rest[colon + 1..].trim_start();
            if let Some((val, after)) = parse_json_string(rest) {
                let clean = val.trim().to_string();
                if !clean.is_empty() && !out.iter().any(|x: &String| x.eq_ignore_ascii_case(&clean)) {
                    out.push(clean);
                    if out.len() >= max_items {
                        break;
                    }
                }
                rest = after;
            } else {
                break;
            }
        }
        return out;
    }

    // OpenSearch format: [ "query", [ "a", "b", ... ], ... ]
    let bytes = trimmed.as_bytes();
    let mut i = 0usize;
    let mut depth = 0i32;
    let mut in_str = false;
    let mut esc = false;
    let mut target_start: Option<usize> = None;

    while i < bytes.len() {
        let b = bytes[i];
        if in_str {
            if esc {
                esc = false;
            } else if b == b'\\' {
                esc = true;
            } else if b == b'"' {
                in_str = false;
            }
        } else if b == b'"' {
            in_str = true;
        } else if b == b'[' {
            depth += 1;
            if depth == 2 && target_start.is_none() {
                target_start = Some(i + 1);
            }
        } else if b == b']' {
            if depth == 2 {
                if let Some(start) = target_start {
                    let slice = &trimmed[start..i];
                    let mut rest = slice.trim_start();
                    while !rest.is_empty() && out.len() < max_items {
                        if let Some((val, after)) = parse_json_string(rest) {
                            let clean = val.trim().to_string();
                            if !clean.is_empty()
                                && !out.iter().any(|x: &String| x.eq_ignore_ascii_case(&clean))
                            {
                                out.push(clean);
                            }
                            rest = after.trim_start().strip_prefix(',').unwrap_or(after).trim_start();
                        } else {
                            break;
                        }
                    }
                }
                break;
            }
            depth -= 1;
        }
        i += 1;
    }

    out
}

fn parse_json_string(input: &str) -> Option<(String, &str)> {
    let rest = input.strip_prefix('"')?;
    let mut out = String::new();
    let mut chars = rest.char_indices();
    while let Some((idx, ch)) = chars.next() {
        match ch {
            '\\' => {
                if let Some((_, esc)) = chars.next() {
                    match esc {
                        '"' => out.push('"'),
                        '\\' => out.push('\\'),
                        '/' => out.push('/'),
                        'b' => out.push('\x08'),
                        'f' => out.push('\x0c'),
                        'n' => out.push('\n'),
                        'r' => out.push('\r'),
                        't' => out.push('\t'),
                        'u' => {
                            let mut hex = String::with_capacity(4);
                            for _ in 0..4 {
                                if let Some((_, h)) = chars.next() {
                                    hex.push(h);
                                }
                            }
                            if let Ok(code) = u32::from_str_radix(&hex, 16) {
                                if let Some(c) = char::from_u32(code) {
                                    out.push(c);
                                }
                            }
                        }
                        other => out.push(other),
                    }
                }
            }
            '"' => return Some((out, &rest[idx + 1..])),
            other => out.push(other),
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prioritizes_apple_touch_and_skips_svg() {
        let html = r#"
            <html><head>
              <link rel="icon" href="/logo.svg" type="image/svg+xml">
              <link rel="shortcut icon" href="/favicon.ico">
              <link rel="icon" sizes="192x192" href="/icon-192.png">
              <link rel="apple-touch-icon" sizes="180x180" href="https://cdn.example.com/apple.png">
            </head><body></body></html>
        "#;
        let icons = extract_icon_candidates(html, "https://example.com/app");
        assert_eq!(icons[0], "https://cdn.example.com/apple.png");
        assert_eq!(icons[1], "https://example.com/icon-192.png");
        assert!(!icons.iter().any(|u| u.ends_with(".svg")));
    }

    #[test]
    fn parses_opensearch_and_ddg_suggestions() {
        let open = r#"["rust",["rust lang","rust android","rust \"jni\""]]"#;
        assert_eq!(
            parse_search_suggestions(open, 5),
            vec!["rust lang", "rust android", "rust \"jni\""]
        );
        let ddg = r#"[{"phrase":"kotlin"},{"phrase":"rust"}]"#;
        assert_eq!(parse_search_suggestions(ddg, 5), vec!["kotlin", "rust"]);
    }
}
