#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MemoryMode {
    Balanced,
    Performance,
    UltraSaver,
}

impl MemoryMode {
    pub fn from_code(code: &str) -> Self {
        match code.trim().to_ascii_uppercase().as_str() {
            "PERFORMANCE" => MemoryMode::Performance,
            "ULTRA_SAVER" => MemoryMode::UltraSaver,
            _ => MemoryMode::Balanced,
        }
    }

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
pub struct MemoryPolicy {
    pub max_active_tabs: usize,
    pub suspend_after_secs: u64,
    pub auto_clear_cache_mb: u64,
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

/// Parses compact TSV rows (`id\tactive\tpinned\tsuspended\tunsaved\tlastActiveSecs`) from JNI.
pub fn parse_tab_snapshots_tsv(raw: &str) -> Vec<TabSnapshot> {
    let mut out = Vec::new();
    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let cols: Vec<&str> = trimmed.split('\t').collect();
        if cols.len() < 6 {
            continue;
        }
        let Ok(id) = cols[0].parse::<u64>() else {
            continue;
        };
        let last_active_epoch_secs = cols[5].parse::<u64>().unwrap_or(0);
        out.push(TabSnapshot {
            id,
            is_active: cols[1] == "1",
            is_pinned: cols[2] == "1",
            is_suspended: cols[3] == "1",
            has_unsaved_form: cols[4] == "1",
            last_active_epoch_secs,
        });
    }
    out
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn suspends_oldest_idle_tabs_while_protecting_active_pinned_dirty() {
        let now = 1_000u64;
        let tabs = vec![
            TabSnapshot { id: 1, is_active: true, is_pinned: false, is_suspended: false, has_unsaved_form: false, last_active_epoch_secs: now },
            TabSnapshot { id: 2, is_active: false, is_pinned: true, is_suspended: false, has_unsaved_form: false, last_active_epoch_secs: 500 },
            TabSnapshot { id: 3, is_active: false, is_pinned: false, is_suspended: false, has_unsaved_form: true, last_active_epoch_secs: 500 },
            TabSnapshot { id: 4, is_active: false, is_pinned: false, is_suspended: false, has_unsaved_form: false, last_active_epoch_secs: 600 },
            TabSnapshot { id: 5, is_active: false, is_pinned: false, is_suspended: false, has_unsaved_form: false, last_active_epoch_secs: 400 },
        ];
        let policy = MemoryMode::UltraSaver.policy();
        assert_eq!(select_tabs_to_suspend(&tabs, &policy, now, true), vec![5, 4]);
    }
}
