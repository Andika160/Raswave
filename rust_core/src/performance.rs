use crate::memory_pressure::PressureLevel;
use crate::startup_metrics::{StartupGrade, StartupMetricsTracker, StartupReport};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PerformanceTuning {
    pub stats_flush_interval_ms: u64,
    pub pause_inactive_webviews: bool,
    pub defer_background_jobs: bool,
    pub startup_grade: StartupGrade,
    pub cold_start_ms: u64,
    pub avg_warm_resume_ms: u64,
}

#[derive(Debug, Default)]
pub struct PerformanceEngine {
    pub startup: StartupMetricsTracker,
}

impl PerformanceEngine {
    pub fn new() -> Self {
        Self {
            startup: StartupMetricsTracker::new(16),
        }
    }

    pub fn record_startup(
        &mut self,
        elapsed_ms: u64,
        rules_load_ms: u64,
        is_cold: bool,
    ) -> StartupReport {
        self.startup.record(elapsed_ms, rules_load_ms, is_cold)
    }

    pub fn evaluate_tuning(
        &self,
        is_foreground: bool,
        active_loading_tabs: u32,
        pressure: PressureLevel,
    ) -> PerformanceTuning {
        let report = self.startup.report();
        // Coalesce frequent AdBlock/DataSaver counter emissions to protect Compose frame pacing.
        let stats_flush_interval_ms = if !is_foreground {
            1500
        } else if active_loading_tabs > 0 || pressure >= PressureLevel::Elevated {
            450
        } else {
            300
        };

        let pause_inactive_webviews = !is_foreground || pressure >= PressureLevel::Moderate;
        let defer_background_jobs =
            active_loading_tabs > 0 || pressure >= PressureLevel::Elevated || !is_foreground;

        PerformanceTuning {
            stats_flush_interval_ms,
            pause_inactive_webviews,
            defer_background_jobs,
            startup_grade: report.grade,
            cold_start_ms: report.last_cold_start_ms,
            avg_warm_resume_ms: report.avg_warm_resume_ms,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn increases_stats_coalescing_during_active_load() {
        let mut engine = PerformanceEngine::new();
        engine.record_startup(410, 50, true);
        let loading = engine.evaluate_tuning(true, 1, PressureLevel::Normal);
        let idle = engine.evaluate_tuning(true, 0, PressureLevel::Normal);
        assert!(loading.stats_flush_interval_ms > idle.stats_flush_interval_ms);
        assert!(loading.defer_background_jobs);
        assert!(!idle.defer_background_jobs);
    }

    #[test]
    fn pauses_webviews_when_backgrounded() {
        let engine = PerformanceEngine::new();
        let bg = engine.evaluate_tuning(false, 0, PressureLevel::Normal);
        assert!(bg.pause_inactive_webviews);
        assert_eq!(bg.stats_flush_interval_ms, 1500);
    }
}
