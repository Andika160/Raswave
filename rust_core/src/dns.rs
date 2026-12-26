use std::collections::HashMap;
use std::time::{Duration, Instant};

#[derive(Debug, Clone)]
pub struct CachedDnsEntry {
    pub blocked: bool,
    pub ip: Box<str>,
    pub expires_at: Instant,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DohAnswer {
    pub ip: String,
    pub ttl_secs: u64,
    pub blocked: bool,
}

/// Bounded TTL cache for DoH resolutions (RAM-safe, zero unbounded growth).
pub struct DnsCache {
    max_entries: usize,
    entries: HashMap<Box<str>, CachedDnsEntry>,
    pub cache_hits: u64,
    pub cache_misses: u64,
}

impl DnsCache {
    pub fn new(max_entries: usize) -> Self {
        Self {
            max_entries: max_entries.max(32),
            entries: HashMap::new(),
            cache_hits: 0,
            cache_misses: 0,
        }
    }

    pub fn get(&mut self, host: &str) -> Option<&CachedDnsEntry> {
        let trimmed = host.trim();
        let mut buf = [0u8; 256];
        let owned: String;
        let key: &str = if trimmed.is_ascii() && trimmed.len() <= buf.len() {
            for (i, b) in trimmed.bytes().enumerate() {
                buf[i] = b.to_ascii_lowercase();
            }
            std::str::from_utf8(&buf[..trimmed.len()]).unwrap_or(trimmed)
        } else {
            owned = trimmed.to_ascii_lowercase();
            owned.as_str()
        };

        let expired = self
            .entries
            .get(key)
            .map(|e| Instant::now() >= e.expires_at)
            .unwrap_or(false);
        if expired {
            self.entries.remove(key);
        }
        if self.entries.contains_key(key) {
            self.cache_hits += 1;
            self.entries.get(key)
        } else {
            self.cache_misses += 1;
            None
        }
    }

    pub fn put(&mut self, host: &str, ip: String, blocked: bool, ttl_secs: u64) {
        if self.entries.len() >= self.max_entries {
            let now = Instant::now();
            self.entries.retain(|_, v| v.expires_at > now);
            if self.entries.len() >= self.max_entries {
                if let Some(first_key) = self
                    .entries
                    .iter()
                    .min_by_key(|(_, v)| v.expires_at)
                    .map(|(k, _)| k.clone())
                {
                    self.entries.remove(first_key.as_ref());
                }
            }
        }
        let key = host.trim().to_ascii_lowercase().into_boxed_str();
        self.entries.insert(
            key,
            CachedDnsEntry {
                blocked,
                ip: ip.into_boxed_str(),
                expires_at: Instant::now() + Duration::from_secs(ttl_secs.clamp(30, 3600)),
            },
        );
    }

    pub fn prune_expired(&mut self) -> usize {
        let before = self.entries.len();
        let now = Instant::now();
        self.entries.retain(|_, v| v.expires_at > now);
        self.entries.shrink_to_fit();
        before - self.entries.len()
    }

    pub fn clear(&mut self) {
        self.entries.clear();
        self.entries.shrink_to_fit();
        self.cache_hits = 0;
        self.cache_misses = 0;
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }
}

pub fn is_sinkhole_ip(ip: &str) -> bool {
    matches!(ip.trim(), "0.0.0.0" | "::" | "127.0.0.1" | "::1")
}

/// Parses RFC 8484 DoH JSON response (Cloudflare/Google/Quad9/AdGuard format).
pub fn parse_doh_json_response(json: &str) -> Option<DohAnswer> {
    let answer_idx = json.find("\"Answer\"")?;
    let arr_start = json[answer_idx..].find('[').map(|i| answer_idx + i)?;
    let slice = &json[arr_start..];
    let mut pos = 0;
    while let Some(rel_obj) = slice[pos..].find('{') {
        let start = pos + rel_obj;
        let end = slice[start..].find('}').map(|i| start + i)?;
        let obj = &slice[start..=end];
        let rec_type = extract_json_u64(obj, "type").unwrap_or(0);
        if rec_type == 1 || rec_type == 28 {
            let ip = extract_json_str(obj, "data").unwrap_or_default();
            if !ip.is_empty() {
                let ttl = extract_json_u64(obj, "TTL").unwrap_or(300).clamp(30, 3600);
                let blocked = is_sinkhole_ip(&ip);
                return Some(DohAnswer {
                    ip,
                    ttl_secs: ttl,
                    blocked,
                });
            }
        }
        pos = end + 1;
    }
    None
}

fn extract_json_str(obj: &str, key: &str) -> Option<String> {
    let needle = format!("\"{}\"", key);
    let idx = obj.find(&needle)?;
    let after_key = &obj[idx + needle.len()..];
    let colon = after_key.find(':')?;
    let val = after_key[colon + 1..].trim_start();
    let rest = val.strip_prefix('"')?;
    let end = rest.find('"')?;
    Some(rest[..end].to_string())
}

fn extract_json_u64(obj: &str, key: &str) -> Option<u64> {
    let needle = format!("\"{}\"", key);
    let idx = obj.find(&needle)?;
    let after_key = &obj[idx + needle.len()..];
    let colon = after_key.find(':')?;
    let val = after_key[colon + 1..].trim_start();
    let digits: String = val.chars().take_while(|c| c.is_ascii_digit()).collect();
    digits.parse::<u64>().ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_doh_json_and_detects_sinkhole() {
        let ok = r#"{"Status":0,"Answer":[{"name":"example.com","type":1,"TTL":120,"data":"93.184.216.34"}]}"#;
        let parsed = parse_doh_json_response(ok).unwrap();
        assert_eq!(parsed.ip, "93.184.216.34");
        assert_eq!(parsed.ttl_secs, 120);
        assert!(!parsed.blocked);

        let blocked = r#"{"Status":0,"Answer":[{"name":"ads.test","type":1,"TTL":60,"data":"0.0.0.0"}]}"#;
        let b_parsed = parse_doh_json_response(blocked).unwrap();
        assert!(b_parsed.blocked);
    }

    #[test]
    fn caches_and_evicts_oldest_entry() {
        let mut cache = DnsCache::new(32);
        for i in 0..33 {
            cache.put(&format!("host{}.test", i), "1.1.1.1".to_string(), false, 300);
        }
        assert_eq!(cache.len(), 32);
        assert!(cache.get("host32.test").is_some());
    }
}
