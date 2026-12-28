//! Source URL validation, citation deduplication, grounding status normalization,
//! and structured follow-up parsing for Raswave AI Mode.

use crate::tracker::{extract_host, is_private_or_local_host};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum GroundingStatus {
    GroundedVerified,
    UnverifiedModelOnly,
    Unavailable,
}

impl GroundingStatus {
    pub fn code(self) -> &'static str {
        match self {
            Self::GroundedVerified => "GROUNDED_VERIFIED",
            Self::UnverifiedModelOnly => "UNVERIFIED_MODEL_ONLY",
            Self::Unavailable => "GROUNDING_UNAVAILABLE",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NormalizedAiSource {
    pub title: String,
    pub url: String,
    pub host: String,
    pub snippet: String,
}

/// Validates that a source URL is strictly public http(s), non-local, and free of control chars/creds.
pub fn validate_source_url(raw_url: &str) -> Option<(String, String)> {
    let trimmed = raw_url.trim();
    if trimmed.is_empty() || trimmed.len() > 2_048 {
        return None;
    }
    if trimmed.chars().any(|c| c.is_control()) {
        return None;
    }
    let parsed = url::Url::parse(trimmed).ok()?;
    let scheme = parsed.scheme();
    if scheme != "https" && scheme != "http" {
        return None;
    }
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return None;
    }
    let host = extract_host(parsed.as_str());
    if host.is_empty() || is_private_or_local_host(&host) {
        return None;
    }
    if host.eq_ignore_ascii_case("localhost") || host.ends_with(".local") || host.ends_with(".internal") {
        return None;
    }
    let mut clean = parsed;
    clean.set_fragment(None);
    Some((clean.to_string(), host))
}

fn clean_text_field(raw: &str, max_chars: usize) -> String {
    let filtered: String = raw
        .chars()
        .map(|c| if c == '\n' || c == '\r' || c == '\t' { ' ' } else { c })
        .filter(|c| !c.is_control())
        .collect();
    let compact = filtered.split_whitespace().collect::<Vec<_>>().join(" ");
    let mut out = String::new();
    for (i, ch) in compact.chars().enumerate() {
        if i >= max_chars {
            break;
        }
        out.push(ch);
    }
    out.trim().to_string()
}

/// Parses TSV rows (`title\turl\tsnippet` per line), validates URLs, deduplicates, and caps size.
pub fn dedupe_and_validate_sources(raw_tsv: &str, max_sources: usize) -> Vec<NormalizedAiSource> {
    let cap = max_sources.clamp(1, 20);
    let mut seen_urls = std::collections::HashSet::new();
    let mut out = Vec::new();

    for line in raw_tsv.lines() {
        if out.len() >= cap {
            break;
        }
        let mut parts = line.splitn(3, '\t');
        let raw_title = parts.next().unwrap_or("");
        let raw_url = match parts.next() {
            Some(u) => u,
            None => continue,
        };
        let raw_snippet = parts.next().unwrap_or("");

        let (valid_url, host) = match validate_source_url(raw_url) {
            Some(pair) => pair,
            None => continue,
        };
        let key = valid_url.to_ascii_lowercase();
        if !seen_urls.insert(key) {
            continue;
        }
        let title = {
            let cleaned = clean_text_field(raw_title, 140);
            if cleaned.is_empty() {
                host.clone()
            } else {
                cleaned
            }
        };
        let snippet = clean_text_field(raw_snippet, 260);
        out.push(NormalizedAiSource {
            title,
            url: valid_url,
            host,
            snippet,
        });
    }
    out
}

pub fn normalize_grounding_status(
    grounding_requested: bool,
    valid_source_count: usize,
) -> GroundingStatus {
    if valid_source_count > 0 {
        GroundingStatus::GroundedVerified
    } else if grounding_requested {
        GroundingStatus::UnverifiedModelOnly
    } else {
        GroundingStatus::Unavailable
    }
}

/// Extracts up to `max_items` concise follow-up questions from a response block or bullet lines.
pub fn parse_followup_suggestions(raw_lines: &str, max_items: usize) -> Vec<String> {
    let cap = max_items.clamp(1, 6);
    let mut seen = std::collections::HashSet::new();
    let mut out = Vec::new();
    for line in raw_lines.lines() {
        if out.len() >= cap {
            break;
        }
        let trimmed = line
            .trim()
            .trim_start_matches(['-', '*', '•', '–'])
            .trim_start_matches(|c: char| c.is_ascii_digit() || c == '.' || c == ')')
            .trim();
        let cleaned = clean_text_field(trimmed, 120);
        if cleaned.chars().count() < 8 {
            continue;
        }
        let key = cleaned.to_ascii_lowercase();
        if seen.insert(key) {
            out.push(cleaned);
        }
    }
    out
}

/// Strips markdown formatting and trailing follow-up markers so Android TextToSpeech reads naturally.
pub fn strip_markdown_for_speech(raw: &str) -> String {
    let body = match raw.split_once("<<<FOLLOWUPS>>>") {
        Some((before, _)) => before,
        None => raw,
    };
    let mut lines_out: Vec<String> = Vec::new();
    for line in body.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        // Skip code fence delimiters
        if trimmed.starts_with("```") {
            continue;
        }
        let no_heading = trimmed.trim_start_matches('#').trim_start();
        let no_bullet = no_heading
            .strip_prefix("- ")
            .or_else(|| no_heading.strip_prefix("* "))
            .or_else(|| no_heading.strip_prefix("• "))
            .unwrap_or(no_heading);
        let unlinked = strip_markdown_links(no_bullet);
        let cleaned: String = unlinked
            .chars()
            .filter(|c| !matches!(c, '*' | '_' | '`' | '~') && !c.is_control())
            .collect();
        let compact = cleaned.split_whitespace().collect::<Vec<_>>().join(" ");
        if !compact.is_empty() {
            lines_out.push(compact);
        }
    }
    lines_out.join(". ")
}

fn strip_markdown_links(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(open_bracket) = rest.find('[') {
        out.push_str(&rest[..open_bracket]);
        let after_bracket = &rest[open_bracket + 1..];
        if let Some(mid) = after_bracket.find("](") {
            let label = &after_bracket[..mid];
            let after_mid = &after_bracket[mid + 2..];
            if let Some(close_paren) = after_mid.find(')') {
                out.push_str(label);
                rest = &after_mid[close_paren + 1..];
                continue;
            }
        }
        out.push('[');
        rest = after_bracket;
    }
    out.push_str(rest);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_public_https_and_rejects_unsafe_urls() {
        assert!(validate_source_url("https://developer.android.com/jetpack").is_some());
        assert!(validate_source_url("http://127.0.0.1:8080/admin").is_none());
        assert!(validate_source_url("http://localhost/secret").is_none());
        assert!(validate_source_url("http://192.168.1.1/").is_none());
        assert!(validate_source_url("javascript:alert(1)").is_none());
        assert!(validate_source_url("data:text/html,<script>x</script>").is_none());
        assert!(validate_source_url("file:///etc/passwd").is_none());
        assert!(validate_source_url("https://user:pass@example.com/a").is_none());
    }

    #[test]
    fn deduplicates_sources_and_drops_invalid() {
        let tsv = "\
Android Docs\thttps://developer.android.com/docs\tOfficial Android guide
Duplicate\thttps://developer.android.com/docs#top\tIgnored duplicate
Bad Local\thttp://127.0.0.1/internal\tBlocked
\thttps://rust-lang.org\tSystems language
";
        let sources = dedupe_and_validate_sources(tsv, 5);
        assert_eq!(sources.len(), 2);
        assert_eq!(sources[0].title, "Android Docs");
        assert_eq!(sources[0].host, "developer.android.com");
        assert_eq!(sources[1].title, "rust-lang.org");
    }

    #[test]
    fn grounding_status_reflects_verified_sources() {
        assert_eq!(
            normalize_grounding_status(true, 2),
            GroundingStatus::GroundedVerified
        );
        assert_eq!(
            normalize_grounding_status(true, 0),
            GroundingStatus::UnverifiedModelOnly
        );
        assert_eq!(
            normalize_grounding_status(false, 0),
            GroundingStatus::Unavailable
        );
    }

    #[test]
    fn parses_followup_suggestions_cleanly() {
        let raw = "- Explain memory safety simply\n2) Compare Rust vs Kotlin?\nShort\n- Explain memory safety simply\n• Show an example";
        let out = parse_followup_suggestions(raw, 4);
        assert_eq!(out.len(), 3);
        assert_eq!(out[0], "Explain memory safety simply");
        assert_eq!(out[1], "Compare Rust vs Kotlin?");
        assert_eq!(out[2], "Show an example");
    }

    #[test]
    fn strips_markdown_for_natural_speech() {
        let raw = "## **Ringkasan**\n- Baca [Raswave Docs](https://example.com)\n- Gunakan `cargo test`\n<<<FOLLOWUPS>>>\n- Pertanyaan?";
        let spoken = strip_markdown_for_speech(raw);
        assert_eq!(spoken, "Ringkasan. Baca Raswave Docs. Gunakan cargo test");
    }
}
