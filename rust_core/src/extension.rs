#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RunAt {
    DocumentStart,
    DocumentEnd,
}

impl RunAt {
    pub fn code(&self) -> &'static str {
        match self {
            RunAt::DocumentStart => "DOCUMENT_START",
            RunAt::DocumentEnd => "DOCUMENT_END",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedUserScript {
    pub name: String,
    pub version: String,
    pub description: String,
    pub run_at: RunAt,
    pub match_patterns: Vec<String>,
}

/// Parses standard Greasemonkey / Tampermonkey `.user.js` metadata headers.
pub fn parse_user_script(raw_script: &str, fallback_name: &str) -> ParsedUserScript {
    let mut name = fallback_name.trim().to_string();
    let mut version = "1.0".to_string();
    let mut description = String::new();
    let mut run_at = RunAt::DocumentEnd;
    let mut matches: Vec<String> = Vec::new();
    let mut in_header = false;

    for raw in raw_script.lines() {
        let line = raw.trim();
        if line.starts_with("// ==UserScript==") {
            in_header = true;
            continue;
        }
        if line.starts_with("// ==/UserScript==") {
            break;
        }
        if !in_header {
            continue;
        }
        let Some(body) = line.strip_prefix("//") else {
            continue;
        };
        let body = body.trim();
        if !body.starts_with('@') {
            continue;
        }
        let mut parts = body.splitn(2, char::is_whitespace);
        let key = parts.next().unwrap_or("").trim();
        let val = parts.next().unwrap_or("").trim();
        if val.is_empty() {
            continue;
        }
        match key {
            "@name" => name = val.to_string(),
            "@version" => version = val.to_string(),
            "@description" => description = val.to_string(),
            "@match" | "@include" => {
                if !matches.iter().any(|m| m == val) {
                    matches.push(val.to_string());
                }
            }
            "@run-at" => {
                if val.eq_ignore_ascii_case("document-start") {
                    run_at = RunAt::DocumentStart;
                } else {
                    run_at = RunAt::DocumentEnd;
                }
            }
            _ => {}
        }
    }

    if name.is_empty() {
        name = "Custom Userscript".to_string();
    }
    if matches.is_empty() {
        matches.push("*://*/*".to_string());
    }

    ParsedUserScript {
        name,
        version,
        description,
        run_at,
        match_patterns: matches,
    }
}

/// Checks whether any `@match` pattern covers `url`.
pub fn matches_any_pattern(patterns: &[String], raw_url: &str) -> bool {
    let url = raw_url.trim();
    if url.is_empty() {
        return false;
    }
    for pat in patterns {
        if match_single_pattern(pat.trim(), url) {
            return true;
        }
    }
    false
}

pub fn match_single_pattern(pattern: &str, raw_url: &str) -> bool {
    if pattern.is_empty() {
        return false;
    }
    if pattern == "<all_urls>" || pattern == "*://*/*" || pattern == "*" {
        return raw_url.starts_with("http://") || raw_url.starts_with("https://");
    }

    let (pat_scheme, pat_rest) = match pattern.split_once("://") {
        Some((s, r)) => (s, r),
        None => return wildcard_match(pattern, raw_url),
    };
    let (url_scheme, url_rest) = match raw_url.split_once("://") {
        Some((s, r)) => (s, r),
        None => return false,
    };

    if pat_scheme != "*" && !pat_scheme.eq_ignore_ascii_case(url_scheme) {
        return false;
    }

    let (pat_host, pat_path) = match pat_rest.find('/') {
        Some(idx) => (&pat_rest[..idx], &pat_rest[idx..]),
        None => (pat_rest, "/*"),
    };
    let (url_host_port, url_path) = match url_rest.find('/') {
        Some(idx) => (&url_rest[..idx], &url_rest[idx..]),
        None => (url_rest, "/"),
    };
    let url_host = url_host_port
        .split_once(':')
        .map(|(h, _)| h)
        .unwrap_or(url_host_port)
        .to_ascii_lowercase();
    let pat_host_lower = pat_host.to_ascii_lowercase();

    let host_ok = if pat_host_lower == "*" {
        true
    } else if let Some(suffix) = pat_host_lower.strip_prefix("*.") {
        url_host == suffix || url_host.ends_with(&format!(".{}", suffix))
    } else {
        url_host == pat_host_lower
    };

    host_ok && wildcard_match(pat_path, url_path)
}

/// Iterative glob matcher supporting `*` without regex compilation or backtracking bombs.
pub fn wildcard_match(pattern: &str, text: &str) -> bool {
    let p: Vec<char> = pattern.chars().collect();
    let t: Vec<char> = text.chars().collect();
    let (mut pi, mut ti) = (0usize, 0usize);
    let mut star_idx: Option<usize> = None;
    let mut match_idx = 0usize;

    while ti < t.len() {
        if pi < p.len() && (p[pi] == t[ti] || p[pi].to_ascii_lowercase() == t[ti].to_ascii_lowercase()) {
            pi += 1;
            ti += 1;
        } else if pi < p.len() && p[pi] == '*' {
            star_idx = Some(pi);
            match_idx = ti;
            pi += 1;
        } else if let Some(si) = star_idx {
            pi = si + 1;
            match_idx += 1;
            ti = match_idx;
        } else {
            return false;
        }
    }
    while pi < p.len() && p[pi] == '*' {
        pi += 1;
    }
    pi == p.len()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_userscript_metadata_and_matches_urls() {
        let script = r#"
// ==UserScript==
// @name         MediaFire Auto Helper
// @version      2.1
// @description  Highlights primary download button
// @match        *://*.mediafire.com/*
// @match        https://example.org/files/*
// @run-at       document-start
// ==/UserScript==
console.log('ready');
"#;
        let parsed = parse_user_script(script, "Fallback");
        assert_eq!(parsed.name, "MediaFire Auto Helper");
        assert_eq!(parsed.version, "2.1");
        assert_eq!(parsed.description, "Highlights primary download button");
        assert_eq!(parsed.run_at, RunAt::DocumentStart);
        assert!(matches_any_pattern(&parsed.match_patterns, "https://www.mediafire.com/file/123/test.zip"));
        assert!(matches_any_pattern(&parsed.match_patterns, "https://mediafire.com/folder/abc"));
        assert!(matches_any_pattern(&parsed.match_patterns, "https://example.org/files/app.apk"));
        assert!(!matches_any_pattern(&parsed.match_patterns, "https://other-site.com/file"));
    }
}
