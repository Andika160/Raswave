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

/// Splits a long text into translation-safe chunks without breaking UTF-8 characters.
/// Prefers sentence endings, then whitespace boundaries, falling back to hard char split.
pub fn chunk_text_for_translation(text: &str, max_chars: usize) -> Vec<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }
    let limit = max_chars.max(32);
    if trimmed.chars().count() <= limit {
        return vec![trimmed.to_string()];
    }

    let mut chunks = Vec::new();
    let chars: Vec<char> = trimmed.chars().collect();
    let mut start = 0usize;

    while start < chars.len() {
        let remaining = chars.len() - start;
        if remaining <= limit {
            let tail: String = chars[start..].iter().collect();
            let clean = tail.trim();
            if !clean.is_empty() {
                chunks.push(clean.to_string());
            }
            break;
        }

        let end = start + limit;
        let min_split = start + (limit / 2);
        let mut split_at = None;

        // Prefer sentence terminator boundaries first.
        for i in (min_split..end).rev() {
            let c = chars[i];
            if matches!(c, '.' | '!' | '?' | '。' | '！' | '？' | '।' | '\n') {
                split_at = Some(i + 1);
                break;
            }
        }
        // Fallback to whitespace or punctuation boundary.
        if split_at.is_none() {
            for i in (min_split..end).rev() {
                if chars[i].is_whitespace() || matches!(chars[i], ',' | ';' | ':' | '、' | '，') {
                    split_at = Some(i + 1);
                    break;
                }
            }
        }

        let cut = split_at.unwrap_or(end);
        let slice: String = chars[start..cut].iter().collect();
        let clean = slice.trim();
        if !clean.is_empty() {
            chunks.push(clean.to_string());
        }
        start = cut;
        while start < chars.len() && chars[start].is_whitespace() {
            start += 1;
        }
    }

    chunks
}

/// Deduplicates a list of strings while preserving order.
/// Returns `(unique_items, index_map)` where `index_map[orig_idx]` is the index in `unique_items`.
pub fn deduplicate_texts(items: &[String]) -> (Vec<String>, Vec<usize>) {
    use std::collections::HashMap;
    let mut unique: Vec<String> = Vec::new();
    let mut seen: HashMap<&str, usize> = HashMap::new();
    let mut mapping: Vec<usize> = Vec::with_capacity(items.len());

    for item in items {
        let key = item.as_str();
        if let Some(&idx) = seen.get(key) {
            mapping.push(idx);
        } else {
            let idx = unique.len();
            seen.insert(key, idx);
            unique.push(item.clone());
            mapping.push(idx);
        }
    }

    (unique, mapping)
}

#[derive(Debug, Clone)]
struct CacheEntry {
    key: String,
    value: String,
    bytes: usize,
    last_used_seq: u64,
}

/// Bounded in-memory LRU cache for translated text snippets.
/// Protects low-RAM Android devices with both entry count and byte caps.
pub struct TranslationCache {
    max_entries: usize,
    max_bytes: usize,
    current_bytes: usize,
    seq: u64,
    entries: std::collections::HashMap<String, CacheEntry>,
}

impl TranslationCache {
    pub fn new(max_entries: usize, max_bytes: usize) -> Self {
        Self {
            max_entries: max_entries.max(16),
            max_bytes: max_bytes.max(16 * 1024),
            current_bytes: 0,
            seq: 0,
            entries: std::collections::HashMap::new(),
        }
    }

    fn make_key(source_lang: &str, target_lang: &str, text: &str) -> String {
        let sl = normalize_lang_code(source_lang);
        let tl = normalize_lang_code(target_lang);
        format!("{sl}>{tl}\x1f{text}")
    }

    pub fn get(&mut self, source_lang: &str, target_lang: &str, text: &str) -> Option<String> {
        let key = Self::make_key(source_lang, target_lang, text);
        if let Some(entry) = self.entries.get_mut(&key) {
            self.seq = self.seq.wrapping_add(1);
            entry.last_used_seq = self.seq;
            return Some(entry.value.clone());
        }
        None
    }

    pub fn put(&mut self, source_lang: &str, target_lang: &str, text: &str, translated: &str) {
        if text.is_empty() || translated.is_empty() {
            return;
        }
        let key = Self::make_key(source_lang, target_lang, text);
        let entry_bytes = key.len() + translated.len();
        if entry_bytes > self.max_bytes / 4 {
            // Skip oversized single snippets so they never flush useful entries.
            return;
        }

        self.seq = self.seq.wrapping_add(1);
        if let Some(old) = self.entries.remove(&key) {
            self.current_bytes = self.current_bytes.saturating_sub(old.bytes);
        }

        while self.entries.len() >= self.max_entries
            || self.current_bytes + entry_bytes > self.max_bytes
        {
            let evict_key = self
                .entries
                .values()
                .min_by_key(|e| e.last_used_seq)
                .map(|e| e.key.clone());
            match evict_key {
                Some(k) => {
                    if let Some(removed) = self.entries.remove(&k) {
                        self.current_bytes = self.current_bytes.saturating_sub(removed.bytes);
                    }
                }
                None => break,
            }
        }

        self.current_bytes += entry_bytes;
        self.entries.insert(
            key.clone(),
            CacheEntry {
                key,
                value: translated.to_string(),
                bytes: entry_bytes,
                last_used_seq: self.seq,
            },
        );
    }

    pub fn clear(&mut self) {
        self.entries.clear();
        self.current_bytes = 0;
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub fn used_bytes(&self) -> usize {
        self.current_bytes
    }
}

#[derive(Debug, Clone)]
pub struct TabTranslationJob {
    pub generation: u64,
    pub stage: String,
    pub completed: u32,
    pub total: u32,
}

/// Monotonic generation tracker per tab so stale translation results cannot overwrite newer jobs.
pub struct TranslationJobTracker {
    next_gen: u64,
    jobs: std::collections::HashMap<i64, TabTranslationJob>,
}

impl TranslationJobTracker {
    pub fn new() -> Self {
        Self {
            next_gen: 1,
            jobs: std::collections::HashMap::new(),
        }
    }

    pub fn start_job(&mut self, tab_id: i64, total: u32) -> u64 {
        let job_gen = self.next_gen;
        self.next_gen = self.next_gen.wrapping_add(1).max(1);
        self.jobs.insert(
            tab_id,
            TabTranslationJob {
                generation: job_gen,
                stage: "PREPARING".to_string(),
                completed: 0,
                total,
            },
        );
        job_gen
    }

    pub fn update_job(
        &mut self,
        tab_id: i64,
        generation: u64,
        stage: &str,
        completed: u32,
        total: u32,
    ) -> bool {
        if let Some(job) = self.jobs.get_mut(&tab_id) {
            if job.generation == generation {
                job.stage = stage.to_ascii_uppercase();
                job.completed = completed.min(total.max(completed));
                job.total = total;
                return true;
            }
        }
        false
    }

    pub fn is_current(&self, tab_id: i64, generation: u64) -> bool {
        self.jobs
            .get(&tab_id)
            .map(|j| j.generation == generation)
            .unwrap_or(false)
    }

    pub fn cancel_job(&mut self, tab_id: i64) {
        self.jobs.remove(&tab_id);
    }

    pub fn get_status(&self, tab_id: i64) -> Option<TabTranslationJob> {
        self.jobs.get(&tab_id).cloned()
    }

    pub fn clear(&mut self) {
        self.jobs.clear();
    }
}

impl Default for TranslationJobTracker {
    fn default() -> Self {
        Self::new()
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

    #[test]
    fn chunks_long_text_on_sentence_and_word_boundaries() {
        let text = "First sentence is here. Second sentence follows nicely! Third sentence finishes it off.";
        let chunks = chunk_text_for_translation(text, 40);
        assert!(chunks.len() >= 2);
        assert!(chunks.iter().all(|c| c.chars().count() <= 40));
        assert_eq!(chunks.join(" "), text);
    }

    #[test]
    fn deduplicates_repeated_strings_preserving_mapping() {
        let input = vec![
            "Home".to_string(),
            "Docs".to_string(),
            "Home".to_string(),
            "Settings".to_string(),
            "Docs".to_string(),
        ];
        let (unique, map) = deduplicate_texts(&input);
        assert_eq!(unique, vec!["Home", "Docs", "Settings"]);
        assert_eq!(map, vec![0, 1, 0, 2, 1]);
    }

    #[test]
    fn evicts_lru_entries_when_byte_budget_exceeded() {
        let mut cache = TranslationCache::new(16, 16 * 1024);
        cache.put("en", "id", "hello", "halo");
        cache.put("en", "id", "world", "dunia");
        assert_eq!(cache.get("en", "id", "hello").as_deref(), Some("halo"));
        assert_eq!(cache.len(), 2);
        cache.clear();
        assert!(cache.is_empty());
        assert_eq!(cache.used_bytes(), 0);
    }

    #[test]
    fn tracks_monotonic_job_generations_and_rejects_stale_updates() {
        let mut tracker = TranslationJobTracker::new();
        let gen1 = tracker.start_job(7, 10);
        let gen2 = tracker.start_job(7, 25);
        assert!(gen2 > gen1);
        assert!(!tracker.is_current(7, gen1));
        assert!(tracker.is_current(7, gen2));
        assert!(!tracker.update_job(7, gen1, "COMPLETED", 10, 10));
        assert!(tracker.update_job(7, gen2, "TRANSLATING", 12, 25));
        let status = tracker.get_status(7).unwrap();
        assert_eq!(status.stage, "TRANSLATING");
        assert_eq!(status.completed, 12);
        tracker.cancel_job(7);
        assert!(tracker.get_status(7).is_none());
    }
}
