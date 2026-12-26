#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CacheEntryMeta {
    pub key: String,
    pub size_bytes: u64,
    pub last_modified_secs: u64,
}

pub fn parse_cache_entries_tsv(tsv: &str) -> Vec<CacheEntryMeta> {
    let mut entries = Vec::new();
    for line in tsv.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut parts = trimmed.split('\t');
        let key = match parts.next() {
            Some(k) if !k.trim().is_empty() => k.trim().to_string(),
            _ => continue,
        };
        let size_bytes = parts
            .next()
            .and_then(|s| s.trim().parse::<u64>().ok())
            .unwrap_or(0);
        let last_modified_secs = parts
            .next()
            .and_then(|s| s.trim().parse::<u64>().ok())
            .unwrap_or(0);
        entries.push(CacheEntryMeta {
            key,
            size_bytes,
            last_modified_secs,
        });
    }
    entries
}

/// Selects oldest or expired cache entries to delete until total size fits within `target_max_bytes`
/// and file count fits within `max_files`.
pub fn select_cache_entries_to_evict(
    entries: &[CacheEntryMeta],
    target_max_bytes: u64,
    max_files: usize,
    max_age_secs: u64,
    now_epoch_secs: u64,
) -> Vec<String> {
    if entries.is_empty() {
        return Vec::new();
    }

    let mut ordered: Vec<&CacheEntryMeta> = entries.iter().collect();
    ordered.sort_by_key(|e| e.last_modified_secs);

    let mut total_bytes: u64 = ordered.iter().map(|e| e.size_bytes).sum();
    let mut total_count = ordered.len();
    let mut to_evict = Vec::new();

    for entry in ordered {
        let expired = max_age_secs > 0
            && now_epoch_secs > entry.last_modified_secs
            && (now_epoch_secs - entry.last_modified_secs) >= max_age_secs;
        let over_size = total_bytes > target_max_bytes;
        let over_count = max_files > 0 && total_count > max_files;

        if expired || over_size || over_count {
            to_evict.push(entry.key.clone());
            total_bytes = total_bytes.saturating_sub(entry.size_bytes);
            total_count = total_count.saturating_sub(1);
        }
    }

    to_evict
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn evicts_oldest_and_expired_cache_files_to_target_budget() {
        let tsv = "a.png\t1000\t100\nb.png\t1000\t200\nc.png\t1000\t950\n";
        let entries = parse_cache_entries_tsv(tsv);
        let evict = select_cache_entries_to_evict(&entries, 1500, 10, 500, 1000);
        assert_eq!(evict, vec!["a.png".to_string(), "b.png".to_string()]);
    }

    #[test]
    fn keeps_fresh_entries_within_budget() {
        let entries = vec![
            CacheEntryMeta {
                key: "fresh.png".to_string(),
                size_bytes: 512,
                last_modified_secs: 980,
            },
        ];
        let evict = select_cache_entries_tsv_helper(&entries);
        assert!(evict.is_empty());
    }

    fn select_cache_entries_tsv_helper(entries: &[CacheEntryMeta]) -> Vec<String> {
        select_cache_entries_to_evict(entries, 4096, 20, 600, 1000)
    }
}
