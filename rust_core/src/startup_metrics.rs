use std::collections::VecDeque;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StartupGrade {
    Fast,
    Moderate,
    Slow,
}

impl StartupGrade {
    pub fn code(self) -> &'static str {
        match self {
            StartupGrade::Fast => "FAST",
            StartupGrade::Moderate => "MODERATE",
            StartupGrade::Slow => "SLOW",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StartupReport {
    pub last_cold_start_ms: u64,
    pub last_rules_load_ms: u64,
    pub grade: StartupGrade,
    pub avg_warm_resume_ms: u64,
    pub warm_sample_count: usize,
    pub cold_recorded: bool,
}

#[derive(Debug, Clone)]
pub struct StartupMetricsTracker {
    max_warm_samples: usize,
    cold_start_ms: u64,
    rules_load_ms: u64,
    cold_recorded: bool,
    warm_resumes_ms: VecDeque<u64>,
}

impl Default for StartupMetricsTracker {
    fn default() -> Self {
        Self::new(16)
    }
}

impl StartupMetricsTracker {
    pub fn new(max_warm_samples: usize) -> Self {
        Self {
            max_warm_samples: max_warm_samples.max(4),
            cold_start_ms: 0,
            rules_load_ms: 0,
            cold_recorded: false,
            warm_resumes_ms: VecDeque::with_capacity(max_warm_samples.max(4)),
        }
    }

    pub fn record(&mut self, elapsed_ms: u64, rules_load_ms: u64, is_cold: bool) -> StartupReport {
        if is_cold || !self.cold_recorded {
            self.cold_start_ms = elapsed_ms;
            self.rules_load_ms = rules_load_ms;
            self.cold_recorded = true;
        } else {
            if self.warm_resumes_ms.len() >= self.max_warm_samples {
                self.warm_resumes_ms.pop_front();
            }
            self.warm_resumes_ms.push_back(elapsed_ms);
        }
        self.report()
    }

    pub fn report(&self) -> StartupReport {
        let grade = classify_cold_start(self.cold_start_ms);
        let warm_sample_count = self.warm_resumes_ms.len();
        let avg_warm_resume_ms = if warm_sample_count == 0 {
            0
        } else {
            self.warm_resumes_ms.iter().sum::<u64>() / warm_sample_count as u64
        };
        StartupReport {
            last_cold_start_ms: self.cold_start_ms,
            last_rules_load_ms: self.rules_load_ms,
            grade,
            avg_warm_resume_ms,
            warm_sample_count,
            cold_recorded: self.cold_recorded,
        }
    }
}

pub fn classify_cold_start(cold_ms: u64) -> StartupGrade {
    if cold_ms == 0 || cold_ms <= 550 {
        StartupGrade::Fast
    } else if cold_ms <= 1300 {
        StartupGrade::Moderate
    } else {
        StartupGrade::Slow
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tracks_cold_and_bounded_warm_samples() {
        let mut tracker = StartupMetricsTracker::new(4);
        let cold = tracker.record(420, 65, true);
        assert_eq!(cold.grade, StartupGrade::Fast);
        assert_eq!(cold.last_cold_start_ms, 420);
        assert_eq!(cold.last_rules_load_ms, 65);
        assert!(cold.cold_recorded);

        for sample in [40, 50, 60, 70, 80] {
            tracker.record(sample, 0, false);
        }
        let report = tracker.report();
        assert_eq!(report.warm_sample_count, 4);
        assert_eq!(report.avg_warm_resume_ms, (50 + 60 + 70 + 80) / 4);
    }

    #[test]
    fn classifies_slow_startup() {
        assert_eq!(classify_cold_start(1500), StartupGrade::Slow);
        assert_eq!(classify_cold_start(900), StartupGrade::Moderate);
        assert_eq!(classify_cold_start(320), StartupGrade::Fast);
    }
}
