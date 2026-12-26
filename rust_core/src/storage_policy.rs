#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StorageHealth {
    Healthy,
    TrimRecommended,
    LowDiskSpace,
}

impl StorageHealth {
    pub fn code(self) -> &'static str {
        match self {
            StorageHealth::Healthy => "HEALTHY",
            StorageHealth::TrimRecommended => "TRIM_RECOMMENDED",
            StorageHealth::LowDiskSpace => "LOW_DISK",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StoragePolicyDecision {
    pub health: StorageHealth,
    pub max_favicon_disk_bytes: u64,
    pub max_tab_state_age_secs: u64,
    pub should_evict_favicons: bool,
    pub should_prune_temp_files: bool,
    pub should_compact_cache: bool,
}

pub fn evaluate_storage_policy(
    cache_used_bytes: u64,
    favicon_dir_bytes: u64,
    budget_mb: u64,
    free_storage_mb: u64,
) -> StoragePolicyDecision {
    let budget_bytes = budget_mb.clamp(16, 512) * 1024 * 1024;
    let max_favicon_disk_bytes = if free_storage_mb > 0 && free_storage_mb < 512 {
        4 * 1024 * 1024 // 4 MB under tight device storage
    } else {
        12 * 1024 * 1024 // 12 MB normal ceiling
    };

    let low_disk = free_storage_mb > 0 && free_storage_mb < 400;
    let over_budget = cache_used_bytes > budget_bytes || favicon_dir_bytes > max_favicon_disk_bytes;

    let health = if low_disk {
        StorageHealth::LowDiskSpace
    } else if over_budget {
        StorageHealth::TrimRecommended
    } else {
        StorageHealth::Healthy
    };

    let max_tab_state_age_secs = if low_disk {
        3 * 24 * 3600 // 3 days on low disk
    } else {
        14 * 24 * 3600 // 14 days normal
    };

    StoragePolicyDecision {
        health,
        max_favicon_disk_bytes,
        max_tab_state_age_secs,
        should_evict_favicons: favicon_dir_bytes > max_favicon_disk_bytes || low_disk,
        should_prune_temp_files: true,
        should_compact_cache: low_disk || over_budget,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flags_low_disk_and_favicon_over_budget() {
        let low = evaluate_storage_policy(20 * 1024 * 1024, 5 * 1024 * 1024, 64, 250);
        assert_eq!(low.health, StorageHealth::LowDiskSpace);
        assert!(low.should_evict_favicons);
        assert!(low.should_compact_cache);

        let ok = evaluate_storage_policy(8 * 1024 * 1024, 2 * 1024 * 1024, 64, 8192);
        assert_eq!(ok.health, StorageHealth::Healthy);
        assert!(!ok.should_evict_favicons);
    }
}
