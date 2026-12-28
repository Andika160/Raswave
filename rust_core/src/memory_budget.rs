use crate::memory::MemoryMode;
use crate::memory_pressure::PressureLevel;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeviceRamTier {
    UltraLow2Gb,
    Low3Gb,
    Mid4Gb,
    Mid6Gb,
    High8GbPlus,
}

impl DeviceRamTier {
    pub fn classify(total_ram_mb: u64) -> Self {
        if total_ram_mb == 0 {
            DeviceRamTier::Low3Gb
        } else if total_ram_mb <= 2300 {
            DeviceRamTier::UltraLow2Gb
        } else if total_ram_mb <= 3400 {
            DeviceRamTier::Low3Gb
        } else if total_ram_mb <= 5200 {
            DeviceRamTier::Mid4Gb
        } else if total_ram_mb <= 6800 {
            DeviceRamTier::Mid6Gb
        } else {
            DeviceRamTier::High8GbPlus
        }
    }

    pub fn code(&self) -> &'static str {
        match self {
            DeviceRamTier::UltraLow2Gb => "2GB_TIER",
            DeviceRamTier::Low3Gb => "3GB_TIER",
            DeviceRamTier::Mid4Gb => "4GB_TIER",
            DeviceRamTier::Mid6Gb => "6GB_TIER",
            DeviceRamTier::High8GbPlus => "8GB_PLUS_TIER",
        }
    }
}

/// Dynamic memory ceilings allocated across WebViews, thumbnails, favicons, disk caches, and DNS cache.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MemoryBudget {
    pub device_tier: DeviceRamTier,
    pub max_live_tabs: usize,
    pub suspend_after_secs: u64,
    pub max_thumbnail_count: usize,
    pub max_favicon_count: usize,
    pub max_webview_cache_mb: u64,
    pub max_dns_cache_entries: usize,
}

pub fn compute_memory_budget(
    total_ram_mb: u64,
    mode: MemoryMode,
    pressure: PressureLevel,
    force_low_ram: bool,
) -> MemoryBudget {
    let tier = DeviceRamTier::classify(total_ram_mb);
    let base_policy = mode.policy();

    let (tier_max_tabs, tier_thumbs, tier_favicons, tier_cache_mb, tier_dns) = match tier {
        DeviceRamTier::UltraLow2Gb => (1usize, 4usize, 24usize, 32u64, 128usize),
        DeviceRamTier::Low3Gb => (2usize, 6usize, 36usize, 64u64, 256usize),
        DeviceRamTier::Mid4Gb => (3usize, 10usize, 48usize, 96u64, 384usize),
        DeviceRamTier::Mid6Gb => (4usize, 12usize, 56usize, 128u64, 448usize),
        DeviceRamTier::High8GbPlus => (6usize, 14usize, 64usize, 160u64, 512usize),
    };

    let mut max_live = base_policy.max_active_tabs.min(tier_max_tabs).max(1);
    let mut suspend_secs = base_policy.suspend_after_secs;
    let mut max_thumbs = tier_thumbs;
    let mut max_favicons = tier_favicons;
    let mut cache_mb = base_policy.auto_clear_cache_mb.min(tier_cache_mb);

    if force_low_ram {
        max_live = 1;
        suspend_secs = suspend_secs.min(30);
        max_thumbs = max_thumbs.min(4);
        cache_mb = cache_mb.min(32);
    }

    match pressure {
        PressureLevel::Critical => {
            max_live = 1;
            suspend_secs = suspend_secs.min(15);
            max_thumbs = 2;
            max_favicons = 16;
            cache_mb = cache_mb.min(24);
        }
        PressureLevel::Elevated => {
            max_live = (max_live.saturating_sub(1)).max(1);
            suspend_secs = suspend_secs.min(45);
            max_thumbs = max_thumbs.min(4);
            max_favicons = max_favicons.min(24);
            cache_mb = cache_mb.min(48);
        }
        PressureLevel::Moderate => {
            suspend_secs = suspend_secs.min(120);
            max_thumbs = max_thumbs.min(8);
        }
        PressureLevel::Normal => {}
    }

    MemoryBudget {
        device_tier: tier,
        max_live_tabs: max_live,
        suspend_after_secs: suspend_secs,
        max_thumbnail_count: max_thumbs,
        max_favicon_count: max_favicons,
        max_webview_cache_mb: cache_mb,
        max_dns_cache_entries: tier_dns,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scales_budget_across_2gb_and_8gb_devices() {
        let low = compute_memory_budget(2000, MemoryMode::Performance, PressureLevel::Normal, false);
        assert_eq!(low.device_tier, DeviceRamTier::UltraLow2Gb);
        assert_eq!(low.max_live_tabs, 1);
        assert_eq!(low.max_thumbnail_count, 4);

        let high = compute_memory_budget(8192, MemoryMode::Performance, PressureLevel::Normal, false);
        assert_eq!(high.device_tier, DeviceRamTier::High8GbPlus);
        assert_eq!(high.max_live_tabs, 6);
        assert_eq!(high.max_thumbnail_count, 14);

        let crit = compute_memory_budget(8192, MemoryMode::Performance, PressureLevel::Critical, false);
        assert_eq!(crit.max_live_tabs, 1);
        assert_eq!(crit.max_thumbnail_count, 2);
    }
}
