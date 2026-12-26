/// Lightweight, zero-dependency translation helpers and Google Translate GTX JSON parser.

/// Normalizes BCP-47 / legacy language tags into canonical translator codes.
pub fn normalize_lang_code(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return "auto".to_string();
    }
    let lower = trimmed.replace('_', "-").to_ascii_lowercase();
    match lower.as_str() {
        "auto" => "auto".to_string(),
        "in" | "in-id" | "id-id" | "id" => "id".to_string(),
        "iw" | "iw-il" | "he" | "he-il" => "he".to_string(),
        "jw" | "jv" => "jv".to_string(),
        "zh" | "zh-cn" | "zh-sg" | "zh-hans" | "zh-hans-cn" => "zh-CN".to_string(),
        "zh-tw" | "zh-hk" | "zh-mo" | "zh-hant" | "zh-hant-tw" => "zh-TW".to_string(),
        _ => {
            if let Some((primary, _)) = lower.split_once('-') {
                if !primary.is_empty() {
                    return primary.to_string();
                }
            }
            lower
        }
    }
}

/// Returns human-readable English display name for a language code.
pub fn lang_display_name(code: &str) -> &'static str {
    match normalize_lang_code(code).as_str() {
        "auto" => "Auto",
        "id" => "Indonesian",
        "en" => "English",
        "ja" => "Japanese",
        "ko" => "Korean",
        "zh-CN" => "Chinese (Simplified)",
        "zh-TW" => "Chinese (Traditional)",
        "ar" => "Arabic",
        "ms" => "Malay",
        "es" => "Spanish",
        "fr" => "French",
        "de" => "German",
        "pt" => "Portuguese",
        "ru" => "Russian",
        "hi" => "Hindi",
        "th" => "Thai",
        "vi" => "Vietnamese",
        "it" => "Italian",
        "nl" => "Dutch",
        "tr" => "Turkish",
        "pl" => "Polish",
        "uk" => "Ukrainian",
        "tl" | "fil" => "Filipino",
        "jv" => "Javanese",
        "su" => "Sundanese",
        _ => "Unknown",
    }
}

#[inline]
fn skip_ws(bytes: &[u8], pos: &mut usize) {
    while *pos < bytes.len() && matches!(bytes[*pos], b' ' | b'\t' | b'\r' | b'\n') {
        *pos += 1;
    }
}

#[inline]
fn parse_hex4(bytes: &[u8], pos: usize) -> Option<u16> {
    if pos + 4 > bytes.len() {
        return None;
    }
    let mut val: u16 = 0;
    for &b in &bytes[pos..pos + 4] {
        let digit = match b {
            b'0'..=b'9' => (b - b'0') as u16,
            b'a'..=b'f' => (b - b'a' + 10) as u16,
            b'A'..=b'F' => (b - b'A' + 10) as u16,
            _ => return None,
        };
        val = (val << 4) | digit;
    }
    Some(val)
}

fn parse_json_string(src: &str, pos: &mut usize) -> Option<String> {
    let bytes = src.as_bytes();
    skip_ws(bytes, pos);
    if *pos >= bytes.len() || bytes[*pos] != b'"' {
        return None;
    }
    *pos += 1;
    let mut out = String::new();
    let mut chunk_start = *pos;

    while *pos < bytes.len() {
        match bytes[*pos] {
            b'"' => {
                out.push_str(&src[chunk_start..*pos]);
                *pos += 1;
                return Some(out);
            }
            b'\\' => {
                out.push_str(&src[chunk_start..*pos]);
                *pos += 1;
                if *pos >= bytes.len() {
                    return None;
                }
                match bytes[*pos] {
                    b'"' => {
                        out.push('"');
                        *pos += 1;
                    }
                    b'\\' => {
                        out.push('\\');
                        *pos += 1;
                    }
                    b'/' => {
                        out.push('/');
                        *pos += 1;
                    }
                    b'b' => {
                        out.push('\u{0008}');
                        *pos += 1;
                    }
                    b'f' => {
                        out.push('\u{000C}');
                        *pos += 1;
                    }
                    b'n' => {
                        out.push('\n');
                        *pos += 1;
                    }
                    b'r' => {
                        out.push('\r');
                        *pos += 1;
                    }
                    b't' => {
                        out.push('\t');
                        *pos += 1;
                    }
                    b'u' => {
                        let code = parse_hex4(bytes, *pos + 1)?;
                        *pos += 5;
                        if (0xD800..=0xDBFF).contains(&code)
                            && *pos + 6 <= bytes.len()
                            && bytes[*pos] == b'\\'
                            && bytes[*pos + 1] == b'u'
                        {
                            if let Some(low) = parse_hex4(bytes, *pos + 2) {
                                if (0xDC00..=0xDFFF).contains(&low) {
                                    *pos += 6;
                                    let cp = 0x10000
                                        + (((code as u32 - 0xD800) << 10) | (low as u32 - 0xDC00));
                                    if let Some(ch) = char::from_u32(cp) {
                                        out.push(ch);
                                    }
                                } else if let Some(ch) = char::from_u32(code as u32) {
                                    out.push(ch);
                                }
                            }
                        } else if let Some(ch) = char::from_u32(code as u32) {
                            out.push(ch);
                        }
                    }
                    other => {
                        out.push(other as char);
                        *pos += 1;
                    }
                }
                chunk_start = *pos;
            }
            _ => {
                *pos += 1;
            }
        }
    }
    None
}

fn skip_json_value(src: &str, pos: &mut usize) -> bool {
    let bytes = src.as_bytes();
    skip_ws(bytes, pos);
    if *pos >= bytes.len() {
        return false;
    }
    match bytes[*pos] {
        b'"' => {
            *pos += 1;
            while *pos < bytes.len() {
                match bytes[*pos] {
                    b'\\' => {
                        *pos += 2;
                    }
                    b'"' => {
                        *pos += 1;
                        return true;
                    }
                    _ => {
                        *pos += 1;
                    }
                }
            }
            false
        }
        b'[' | b'{' => {
            let mut depth = 0usize;
            while *pos < bytes.len() {
                match bytes[*pos] {
                    b'"' => {
                        if !skip_json_value(src, pos) {
                            return false;
                        }
                        continue;
                    }
                    b'[' | b'{' => depth += 1,
                    b']' | b'}' => {
                        depth = depth.saturating_sub(1);
                        *pos += 1;
                        if depth == 0 {
                            return true;
                        }
                        continue;
                    }
                    _ => {}
                }
                *pos += 1;
            }
            false
        }
        _ => {
            let start = *pos;
            while *pos < bytes.len() && !matches!(bytes[*pos], b',' | b']' | b'}' | b' ' | b'\t' | b'\r' | b'\n') {
                *pos += 1;
            }
            *pos > start
        }
    }
}

/// Parses Google Translate `client=gtx` JSON (`[[["translated","source",...],...],null,"en",...]`)
/// returning `(detected_source_lang, translated_text)`.
pub fn parse_google_translate_gtx_json(json: &str) -> Option<(String, String)> {
    let bytes = json.as_bytes();
    let mut pos = 0usize;
    skip_ws(bytes, &mut pos);
    if pos >= bytes.len() || bytes[pos] != b'[' {
        return None;
    }
    pos += 1;

    let mut translated = String::new();
    let mut detected_lang = String::new();
    let mut root_idx = 0usize;

    loop {
        skip_ws(bytes, &mut pos);
        if pos >= bytes.len() {
            break;
        }
        if bytes[pos] == b']' {
            break;
        }

        if root_idx == 0 {
            if bytes[pos] == b'[' {
                pos += 1;
                loop {
                    skip_ws(bytes, &mut pos);
                    if pos >= bytes.len() {
                        break;
                    }
                    if bytes[pos] == b']' {
                        pos += 1;
                        break;
                    }
                    if bytes[pos] == b'[' {
                        pos += 1;
                        skip_ws(bytes, &mut pos);
                        if pos < bytes.len() && bytes[pos] == b'"' {
                            if let Some(seg) = parse_json_string(json, &mut pos) {
                                translated.push_str(&seg);
                            }
                        }
                        // Skip remaining elements in this segment array until closing ']'
                        loop {
                            skip_ws(bytes, &mut pos);
                            if pos >= bytes.len() {
                                break;
                            }
                            if bytes[pos] == b']' {
                                pos += 1;
                                break;
                            }
                            if bytes[pos] == b',' {
                                pos += 1;
                                continue;
                            }
                            if !skip_json_value(json, &mut pos) {
                                break;
                            }
                        }
                    } else if !skip_json_value(json, &mut pos) {
                        break;
                    }

                    skip_ws(bytes, &mut pos);
                    if pos < bytes.len() && bytes[pos] == b',' {
                        pos += 1;
                    }
                }
            } else if !skip_json_value(json, &mut pos) {
                return None;
            }
        } else if root_idx == 2 {
            if bytes[pos] == b'"' {
                if let Some(lang) = parse_json_string(json, &mut pos) {
                    detected_lang = normalize_lang_code(&lang);
                }
            } else if !skip_json_value(json, &mut pos) {
                return None;
            }
        } else if !skip_json_value(json, &mut pos) {
            return None;
        }

        skip_ws(bytes, &mut pos);
        if pos < bytes.len() && bytes[pos] == b',' {
            pos += 1;
            root_idx += 1;
        }
    }

    if translated.is_empty() {
        None
    } else {
        if detected_lang.is_empty() {
            detected_lang = "auto".to_string();
        }
        Some((detected_lang, translated))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_multi_segment_gtx_json_with_escapes_and_surrogates() {
        let json = r#"[[["Halo \"dunia\"!\n","Hello \"world\"!\n",null,null,10],["Apa kabar \ud83d\ude00?","How are you \ud83d\ude00?",null,null,10]],null,"en",null,null,null,1.0]"#;
        let parsed = parse_google_translate_gtx_json(json).expect("should parse gtx json");
        assert_eq!(parsed.0, "en");
        assert_eq!(parsed.1, "Halo \"dunia\"!\nApa kabar 😀?");
    }

    #[test]
    fn normalizes_legacy_and_regional_language_codes() {
        assert_eq!(normalize_lang_code("in_ID"), "id");
        assert_eq!(normalize_lang_code("en-US"), "en");
        assert_eq!(normalize_lang_code("zh-Hant-TW"), "zh-TW");
        assert_eq!(lang_display_name("in"), "Indonesian");
    }
}
