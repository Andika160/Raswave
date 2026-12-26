use crate::memory_budget::{compute_memory_budget, MemoryBudget};
use crate::memory_pressure::{
    MemoryPressureEngine, MemoryTelemetryInput, PressureAssessment,
};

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

#[derive(Debug, Clone)]
pub struct MemoryPlan {
    pub assessment: PressureAssessment,
    pub budget: MemoryBudget,
    pub suspend_tab_ids: Vec<u64>,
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

/// Unified single-call memory intelligence planner combining pressure assessment,
/// device RAM tier budget, and safe background tab suspension ordering.
pub fn compute_unified_memory_plan(
    engine: &mut MemoryPressureEngine,
    tabs: &[TabSnapshot],
    mode: MemoryMode,
    input: &MemoryTelemetryInput,
    now_epoch_secs: u64,
) -> MemoryPlan {
    let assessment = engine.assess(input, now_epoch_secs);
    let budget = compute_memory_budget(
        input.total_ram_mb,
        mode,
        assessment.level,
        input.force_low_ram,
    );
    let dynamic_policy = MemoryPolicy {
        max_active_tabs: budget.max_live_tabs,
        suspend_after_secs: budget.suspend_after_secs,
        auto_clear_cache_mb: budget.max_webview_cache_mb,
    };
    let suspend_tab_ids = select_tabs_to_suspend(
        tabs,
        &dynamic_policy,
        now_epoch_secs,
        assessment.should_suspend_background_tabs && budget.max_live_tabs <= 1,
    );
    MemoryPlan {
        assessment,
        budget,
        suspend_tab_ids,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::memory_pressure::PressureLevel;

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

    #[test]
    fn unified_memory_plan_respects_budget_and_pressure() {
        let now = 2_000u64;
        let tabs = vec![
            TabSnapshot { id: 10, is_active: true, is_pinned: false, is_suspended: false, has_unsaved_form: false, last_active_epoch_secs: now },
            TabSnapshot { id: 11, is_active: false, is_pinned: false, is_suspended: false, has_unsaved_form: false, last_active_epoch_secs: 1_900 },
            TabSnapshot { id: 12, is_active: false, is_pinned: false, is_suspended: false, has_unsaved_form: false, last_active_epoch_secs: 1_800 },
        ];
        let mut engine = MemoryPressureEngine::default();
        let plan = compute_unified_memory_plan(
            &mut engine,
            &tabs,
            MemoryMode::Balanced,
            &MemoryTelemetryInput {
                total_ram_mb: 2048,
                available_ram_mb: 170,
                android_low_memory: true,
                heap_used_mb: 90,
                heap_max_mb: 128,
                trim_level: 15,
                live_tab_count: 3,
                force_low_ram: false,
            },
            now,
        );
        assert_eq!(plan.assessment.level, PressureLevel::Critical);
        assert!(plan.assessment.should_trim_caches);
        assert_eq!(plan.budget.max_live_tabs, 1);
        assert_eq!(plan.suspend_tab_ids, vec![12, 11]);
    }
}
