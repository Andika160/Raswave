use std::collections::HashMap;
use std::time::{Duration, Instant};

#[derive(Debug, Clone)]
pub struct CachedDnsEntry {
    pub host: String,
    pub blocked: bool,
    pub ip: String,
    pub expires_at: Instant,
}

/// Bounded TTL cache for DoH resolutions (RAM-safe, zero unbounded growth).
pub struct DnsCache {
    max_entries: usize,
    entries: HashMap<String, CachedDnsEntry>,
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
        let key = host.to_ascii_lowercase();
        let expired = self
            .entries
            .get(&key)
            .map(|e| Instant::now() >= e.expires_at)
            .unwrap_or(false);
        if expired {
            self.entries.remove(&key);
        }
        if self.entries.contains_key(&key) {
            self.cache_hits += 1;
            self.entries.get(&key)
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
                if let Some(first_key) = self.entries.keys().next().cloned() {
                    self.entries.remove(&first_key);
                }
            }
        }
        let key = host.to_ascii_lowercase();
        self.entries.insert(
            key.clone(),
            CachedDnsEntry {
                host: key,
                blocked,
                ip,
                expires_at: Instant::now() + Duration::from_secs(ttl_secs.clamp(30, 3600)),
            },
        );
    }

    pub fn clear(&mut self) {
        self.entries.clear();
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }
}
