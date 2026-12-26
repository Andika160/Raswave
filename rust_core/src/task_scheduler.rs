use crate::memory_pressure::PressureLevel;

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum TaskPriority {
    CriticalInteractive = 0,
    UserVisible = 1,
    BackgroundSync = 2,
    IdleMaintenance = 3,
}

impl TaskPriority {
    pub fn from_i32(code: i32) -> Self {
        match code {
            0 => TaskPriority::CriticalInteractive,
            1 => TaskPriority::UserVisible,
            2 => TaskPriority::BackgroundSync,
            _ => TaskPriority::IdleMaintenance,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ScheduleAction {
    RunNow,
    Defer,
    Skip,
}

impl ScheduleAction {
    pub fn code(self) -> &'static str {
        match self {
            ScheduleAction::RunNow => "RUN",
            ScheduleAction::Defer => "DEFER",
            ScheduleAction::Skip => "SKIP",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ScheduleDecision {
    pub action: ScheduleAction,
    pub defer_ms: u64,
    pub reason: &'static str,
}

#[derive(Debug, Clone)]
pub struct TaskScheduleInput<'a> {
    pub task_id: &'a str,
    pub priority: TaskPriority,
    pub is_foreground: bool,
    pub is_page_loading: bool,
    pub pressure: PressureLevel,
    pub now_epoch_secs: u64,
    pub last_run_epoch_secs: u64,
    pub min_interval_secs: u64,
}

pub fn evaluate_task_schedule(input: &TaskScheduleInput<'_>) -> ScheduleDecision {
    // Interactive tasks always execute immediately.
    if input.priority == TaskPriority::CriticalInteractive {
        return ScheduleDecision {
            action: ScheduleAction::RunNow,
            defer_ms: 0,
            reason: "interactive_priority",
        };
    }

    // Enforce cooldown if previously executed recently.
    if input.last_run_epoch_secs > 0
        && input.min_interval_secs > 0
        && input.now_epoch_secs >= input.last_run_epoch_secs
        && input.now_epoch_secs - input.last_run_epoch_secs < input.min_interval_secs
    {
        return ScheduleDecision {
            action: ScheduleAction::Skip,
            defer_ms: 0,
            reason: "cooldown_active",
        };
    }

    // Under critical RAM pressure, skip non-essential maintenance/sync tasks.
    if input.pressure == PressureLevel::Critical
        && matches!(
            input.priority,
            TaskPriority::BackgroundSync | TaskPriority::IdleMaintenance
        )
    {
        return ScheduleDecision {
            action: ScheduleAction::Skip,
            defer_ms: 0,
            reason: "critical_ram_pressure",
        };
    }

    // Never compete with active page loading or cold-start render for non-interactive work.
    if input.is_page_loading
        && matches!(
            input.priority,
            TaskPriority::BackgroundSync | TaskPriority::IdleMaintenance
        )
    {
        return ScheduleDecision {
            action: ScheduleAction::Defer,
            defer_ms: 2500,
            reason: "active_page_loading",
        };
    }

    // When app is backgrounded, skip UI-visible refreshes and defer heavy syncs cleanly.
    if !input.is_foreground && input.priority == TaskPriority::UserVisible {
        return ScheduleDecision {
            action: ScheduleAction::Skip,
            defer_ms: 0,
            reason: "app_in_background",
        };
    }

    if input.pressure == PressureLevel::Elevated
        && input.priority == TaskPriority::IdleMaintenance
    {
        return ScheduleDecision {
            action: ScheduleAction::Defer,
            defer_ms: 5000,
            reason: "elevated_ram_pressure",
        };
    }

    let _ = input.task_id;
    ScheduleDecision {
        action: ScheduleAction::RunNow,
        defer_ms: 0,
        reason: "ready",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defers_background_sync_while_page_loading() {
        let decision = evaluate_task_schedule(&TaskScheduleInput {
            task_id: "github_update",
            priority: TaskPriority::BackgroundSync,
            is_foreground: true,
            is_page_loading: true,
            pressure: PressureLevel::Normal,
            now_epoch_secs: 1000,
            last_run_epoch_secs: 0,
            min_interval_secs: 3600,
        });
        assert_eq!(decision.action, ScheduleAction::Defer);
        assert_eq!(decision.defer_ms, 2500);
    }

    #[test]
    fn skips_maintenance_under_critical_pressure() {
        let decision = evaluate_task_schedule(&TaskScheduleInput {
            task_id: "cache_compact",
            priority: TaskPriority::IdleMaintenance,
            is_foreground: true,
            is_page_loading: false,
            pressure: PressureLevel::Critical,
            now_epoch_secs: 1000,
            last_run_epoch_secs: 0,
            min_interval_secs: 600,
        });
        assert_eq!(decision.action, ScheduleAction::Skip);
    }

    #[test]
    fn enforces_cooldown_window() {
        let decision = evaluate_task_schedule(&TaskScheduleInput {
            task_id: "filter_refresh",
            priority: TaskPriority::BackgroundSync,
            is_foreground: true,
            is_page_loading: false,
            pressure: PressureLevel::Normal,
            now_epoch_secs: 1100,
            last_run_epoch_secs: 1000,
            min_interval_secs: 600,
        });
        assert_eq!(decision.action, ScheduleAction::Skip);
        assert_eq!(decision.reason, "cooldown_active");
    }
}
