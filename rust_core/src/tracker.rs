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
];

pub struct UrlSanitizer;

impl UrlSanitizer {
    /// Removes known tracking query parameters and returns (cleaned_url, removed_count).
    pub fn strip_tracking_params(raw_url: &str) -> (String, usize) {
        let Ok(mut parsed) = Url::parse(raw_url) else {
            return (raw_url.to_string(), 0);
        };
        if parsed.query().is_none() {
            return (raw_url.to_string(), 0);
        }

        let mut kept: Vec<(String, String)> = Vec::new();
        let mut removed = 0usize;

        for (k, v) in parsed.query_pairs() {
            let kl = k.to_ascii_lowercase();
            if TRACKING_PARAMS.contains(&kl.as_str()) {
                removed += 1;
            } else {
                kept.push((k.into_owned(), v.into_owned()));
            }
        }

        if removed == 0 {
            return (raw_url.to_string(), 0);
        }

        if kept.is_empty() {
            parsed.set_query(None);
        } else {
            let mut ser = parsed.query_pairs_mut();
            ser.clear();
            for (k, v) in kept {
                ser.append_pair(&k, &v);
            }
        }
        (parsed.to_string(), removed)
    }

    pub fn upgrade_to_https(raw_url: &str) -> String {
        if let Some(rest) = raw_url.strip_prefix("http://") {
            let lower = rest.to_ascii_lowercase();
            if !lower.starts_with("localhost") && !lower.starts_with("127.0.0.1") {
                return format!("https://{}", rest);
            }
        }
        raw_url.to_string()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips_utm_and_fbclid() {
        let (clean, count) = UrlSanitizer::strip_tracking_params(
            "https://example.org/article?id=42&utm_source=feed&fbclid=abc123",
        );
        assert_eq!(count, 2);
        assert_eq!(clean, "https://example.org/article?id=42");
    }
}
