use url::Url;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProtectionLevel {
    Standard,
    Strict,
    Custom,
}

const TRACKING_PARAMS: &[&str] = &[
    "utm_source",
    "utm_medium",
    "utm_campaign",
    "utm_term",
    "utm_content",
    "utm_id",
    "fbclid",
    "gclid",
    "gbraid",
    "wbraid",
    "dclid",
    "msclkid",
    "yclid",
    "mc_cid",
    "mc_eid",
    "igshid",
    "si",
    "_hsenc",
    "_hsmi",
    "mkt_tok",
    "spm",
    "ref_src",
    "ref_url",
    "oly_anon_id",
    "oly_enc_id",
];

const MULTIPART_SUFFIXES: &[&str] = &[
    "co.id", "or.id", "ac.id", "go.id", "net.id", "web.id", "sch.id", "my.id",
    "co.uk", "org.uk", "gov.uk", "ac.uk", "me.uk",
    "com.au", "net.au", "org.au", "edu.au", "gov.au",
    "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
    "com.br", "org.br", "net.br", "gov.br",
    "co.nz", "co.kr", "com.sg", "com.my", "co.in", "com.mx", "com.tw", "com.hk",
];

pub fn normalize_host(host: &str) -> String {
    let trimmed = host.trim().to_ascii_lowercase();
    let no_www = trimmed.strip_prefix("www.").unwrap_or(&trimmed);
    no_www.trim_end_matches('.').to_string()
}

const OPAQUE_NON_HOST_SCHEMES: &[&str] = &[
    "about:",
    "data:",
    "blob:",
    "javascript:",
    "vbscript:",
    "file:",
    "content:",
    "mailto:",
    "tel:",
];

pub fn extract_host(raw_url: &str) -> String {
    let trimmed = raw_url.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let lower = trimmed.to_ascii_lowercase();
    if OPAQUE_NON_HOST_SCHEMES.iter().any(|s| lower.starts_with(s)) {
        return String::new();
    }
    let normalized = if trimmed.contains("://") {
        trimmed.to_string()
    } else {
        format!("https://{}", trimmed)
    };
    if let Ok(parsed) = Url::parse(&normalized) {
        if let Some(host) = parsed.host_str() {
            return normalize_host(host);
        }
    }
    // Fallback for URLs with unescaped query characters
    let after_scheme = normalized
        .split_once("://")
        .map(|(_, rest)| rest)
        .unwrap_or(&normalized);
    let authority = after_scheme
        .split(['/', '?', '#'])
        .next()
        .unwrap_or("");
    let host_port = authority
        .rsplit_once('@')
        .map(|(_, h)| h)
        .unwrap_or(authority);
    let host_only = host_port
        .split_once(':')
        .map(|(h, _)| h)
        .unwrap_or(host_port);
    normalize_host(host_only)
}

pub fn registrable_domain(host: &str) -> String {
    let trimmed = host.trim();
    let clean = if trimmed.contains("://") || trimmed.contains('/') {
        extract_host(trimmed)
    } else {
        normalize_host(trimmed)
    };
    let parts: Vec<&str> = clean.split('.').filter(|p| !p.is_empty()).collect();
    if parts.len() <= 2 {
        return clean;
    }
    let last_two = format!("{}.{}", parts[parts.len() - 2], parts[parts.len() - 1]);
    if MULTIPART_SUFFIXES.contains(&last_two.as_str()) && parts.len() >= 3 {
        format!("{}.{}", parts[parts.len() - 3], last_two)
    } else {
        last_two
    }
}

pub fn is_same_site(host_a: &str, host_b: &str) -> bool {
    if host_a.trim().is_empty() || host_b.trim().is_empty() {
        return true;
    }
    registrable_domain(host_a) == registrable_domain(host_b)
}

pub fn is_private_or_local_host(host: &str) -> bool {
    let clean = normalize_host(host);
    if clean.is_empty() {
        return false;
    }
    if matches!(clean.as_str(), "localhost" | "127.0.0.1" | "[::1]" | "::1") {
        return true;
    }
    let octets: Vec<Option<u16>> = clean.split('.').map(|o| o.parse::<u16>().ok()).collect();
    if octets.len() == 4 && octets.iter().all(|o| matches!(o, Some(0..=255))) {
        let a = octets[0].unwrap_or(0);
        let b = octets[1].unwrap_or(0);
        if a == 10 {
            return true;
        }
        if a == 192 && b == 168 {
            return true;
        }
        if a == 172 && (16..=31).contains(&b) {
            return true;
        }
    }
    false
}

fn looks_like_ipv4_host(input: &str) -> bool {
    let authority = input.split('/').next().unwrap_or(input);
    let host_part = authority.split_once(':').map(|(h, _)| h).unwrap_or(authority);
    let parts: Vec<&str> = host_part.split('.').collect();
    parts.len() == 4 && parts.iter().all(|p| p.parse::<u8>().is_ok())
}

fn looks_like_domain(input: &str) -> bool {
    if input.contains(' ') || !input.contains('.') {
        return false;
    }
    let authority = input.split('/').next().unwrap_or(input);
    let (host_part, port_part) = match authority.split_once(':') {
        Some((h, p)) => (h, Some(p)),
        None => (authority, None),
    };
    if let Some(p) = port_part {
        if p.is_empty() || p.len() > 5 || !p.chars().all(|c| c.is_ascii_digit()) {
            return false;
        }
    }
    if !host_part
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '.')
    {
        return false;
    }
    let tld = host_part.rsplit_once('.').map(|(_, t)| t).unwrap_or("");
    tld.len() >= 2 && !host_part.starts_with('.') && !host_part.ends_with('.')
}

pub fn percent_encode_query(input: &str) -> String {
    let mut out = String::with_capacity(input.len() + 8);
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            b' ' => out.push('+'),
            _ => {
                out.push('%');
                out.push_str(&format!("{:02X}", b));
            }
        }
    }
    out
}

pub fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out: Vec<u8> = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        } else if bytes[i] == b'+' {
            out.push(b' ');
            i += 1;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

pub struct UrlSanitizer;

impl UrlSanitizer {
    /// Removes known tracking query parameters while preserving original ordering and fragments.
    pub fn strip_tracking_params(raw_url: &str) -> (String, usize) {
        if raw_url.is_empty() || !raw_url.contains('?') {
            return (raw_url.to_string(), 0);
        }
        let (without_fragment, fragment) = match raw_url.find('#') {
            Some(idx) => (&raw_url[..idx], &raw_url[idx..]),
            None => (raw_url, ""),
        };
        let (base, query) = match without_fragment.find('?') {
            Some(idx) => (&without_fragment[..idx], &without_fragment[idx + 1..]),
            None => return (raw_url.to_string(), 0),
        };
        if query.is_empty() {
            return (raw_url.to_string(), 0);
        }

        let mut kept: Vec<&str> = Vec::new();
        let mut removed = 0usize;

        for pair in query.split('&') {
            if pair.is_empty() {
                continue;
            }
            let key = pair
                .split_once('=')
                .map(|(k, _)| k)
                .unwrap_or(pair)
                .to_ascii_lowercase();
            if TRACKING_PARAMS.contains(&key.as_str()) {
                removed += 1;
            } else {
                kept.push(pair);
            }
        }

        if removed == 0 {
            return (raw_url.to_string(), 0);
        }
        if kept.is_empty() {
            (format!("{}{}", base, fragment), removed)
        } else {
            (format!("{}?{}{}", base, kept.join("&"), fragment), removed)
        }
    }

    pub fn is_safe_external_scheme(raw_url: &str) -> bool {
        let lower = raw_url.trim().to_ascii_lowercase();
        lower.starts_with("http://") || lower.starts_with("https://") || lower.starts_with("about:blank")
    }

    pub fn upgrade_to_https(raw_url: &str) -> String {
        let Some(prefix) = raw_url.get(..7) else {
            return raw_url.to_string();
        };
        if !prefix.eq_ignore_ascii_case("http://") {
            return raw_url.to_string();
        }
        let host = extract_host(raw_url);
        if is_private_or_local_host(&host) {
            return raw_url.to_string();
        }
        format!("https://{}", &raw_url[7..])
    }

    pub fn resolve_user_input(input: &str, search_template: &str, https_first: bool) -> String {
        let trimmed = input.trim();
        if trimmed.is_empty() {
            return String::new();
        }
        let lower = trimmed.to_ascii_lowercase();
        if lower.starts_with("http://") || lower.starts_with("https://") {
            return if https_first && lower.starts_with("http://") {
                Self::upgrade_to_https(trimmed)
            } else {
                trimmed.to_string()
            };
        }

        if !trimmed.contains(' ') && (lower.starts_with("localhost") || looks_like_ipv4_host(trimmed)) {
            return format!("http://{}", trimmed);
        }
        if looks_like_domain(trimmed) {
            let candidate = if https_first {
                format!("https://{}", trimmed)
            } else {
                format!("http://{}", trimmed)
            };
            return if https_first {
                Self::upgrade_to_https(&candidate)
            } else {
                candidate
            };
        }

        let encoded = percent_encode_query(trimmed);
        search_template.replace("%s", &encoded)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips_utm_and_preserves_fragment() {
        let (clean, count) = UrlSanitizer::strip_tracking_params(
            "https://example.org/post?id=9&utm_source=social&fbclid=xyz&gclid=123#top",
        );
        assert_eq!(count, 3);
        assert_eq!(clean, "https://example.org/post?id=9#top");
    }

    #[test]
    fn upgrades_public_http_and_keeps_local_lan_http() {
        assert_eq!(
            UrlSanitizer::upgrade_to_https("http://example.org/login"),
            "https://example.org/login"
        );
        assert_eq!(
            UrlSanitizer::upgrade_to_https("http://localhost:8080/dev"),
            "http://localhost:8080/dev"
        );
        assert_eq!(
            UrlSanitizer::upgrade_to_https("http://192.168.1.1/status"),
            "http://192.168.1.1/status"
        );
        assert_eq!(
            UrlSanitizer::upgrade_to_https("http://172.32.0.2/public"),
            "https://172.32.0.2/public"
        );
    }

    #[test]
    fn resolves_search_domains_and_multipart_suffixes() {
        assert_eq!(
            UrlSanitizer::resolve_user_input(
                "rust browser",
                "https://duckduckgo.com/?q=%s",
                true
            ),
            "https://duckduckgo.com/?q=rust+browser"
        );
        assert_eq!(
            UrlSanitizer::resolve_user_input("rust-lang.org", "https://duckduckgo.com/?q=%s", true),
            "https://rust-lang.org"
        );
        assert_eq!(
            UrlSanitizer::resolve_user_input("127.0.0.1:8080/api", "https://duckduckgo.com/?q=%s", true),
            "http://127.0.0.1:8080/api"
        );
        assert!(!is_same_site("m.bank.co.id", "ads.tracker.co.id"));
        assert!(is_same_site("cdn.bbc.co.uk", "www.bbc.co.uk"));
    }
}
