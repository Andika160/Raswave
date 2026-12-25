#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MemoryMode {
    Balanced,
    Performance,
    UltraSaver,
}

#[derive(Debug, Clone)]
pub struct MemoryPolicy {
    pub max_active_tabs: usize,
    pub suspend_after_secs: u64,
    pub auto_clear_cache_mb: u64,
}

impl MemoryMode {
    pub fn policy(&self) -> MemoryPolicy {
        match self {
            MemoryMode::Performance => MemoryPolicy {
                max_active_tabs: 6,
                suspend_after_secs: 600,
                auto_clear_cache_mb: 160,
            },
            MemoryMode::Balanced => MemoryPolicy {
                max_active_tabs: 3,
                suspend_after_secs: 180,
                auto_clear_cache_mb: 96,
            },
            MemoryMode::UltraSaver => MemoryPolicy {
                max_active_tabs: 1,
                suspend_after_secs: 45,
                auto_clear_cache_mb: 48,
            },
        }
    }
}

#[derive(Debug, Clone)]
pub struct TabSnapshot {
    pub id: u64,
    pub is_active: bool,
    pub is_pinned: bool,
    pub is_suspended: bool,
    pub has_unsaved_form: bool,
    pub last_active_epoch_secs: u64,
}

/// Returns tab IDs eligible for safe WebView suspension without discarding active/pinned/dirty tabs.
pub fn select_tabs_to_suspend(
    tabs: &[TabSnapshot],
    policy: &MemoryPolicy,
    now_epoch_secs: u64,
    low_ram_pressure: bool,
) -> Vec<u64> {
    let mut candidates: Vec<&TabSnapshot> = tabs
        .iter()
        .filter(|t| !t.is_active && !t.is_suspended && !t.is_pinned && !t.has_unsaved_form)
        .collect();

    candidates.sort_by_key(|t| t.last_active_epoch_secs);

    let active_live = tabs.iter().filter(|t| !t.is_suspended).count();
    let max_live = if low_ram_pressure {
        1
    } else {
        policy.max_active_tabs.max(1)
    };

    let mut result = Vec::new();
    let mut remaining_live = active_live;

    for tab in candidates {
        let idle = now_epoch_secs.saturating_sub(tab.last_active_epoch_secs);
        if remaining_live > max_live || idle >= policy.suspend_after_secs || low_ram_pressure {
            result.push(tab.id);
            remaining_live = remaining_live.saturating_sub(1);
        }
    }
    result
}
