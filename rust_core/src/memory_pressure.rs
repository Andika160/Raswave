use std::collections::VecDeque;

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum PressureLevel {
    Normal = 0,
    Moderate = 1,
    Elevated = 2,
    Critical = 3,
}

impl PressureLevel {
    pub fn code(&self) -> &'static str {
        match self {
            PressureLevel::Normal => "NORMAL",
            PressureLevel::Moderate => "MODERATE",
            PressureLevel::Elevated => "ELEVATED",
            PressureLevel::Critical => "CRITICAL",
        }
    }

    pub fn from_code(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "CRITICAL" => PressureLevel::Critical,
            "ELEVATED" => PressureLevel::Elevated,
            "MODERATE" => PressureLevel::Moderate,
            _ => PressureLevel::Normal,
        }
    }
}

/// Snapshot of current Android device & JVM memory state passed over JNI in a single call.
#[derive(Debug, Clone, Copy)]
pub struct MemoryTelemetryInput {
    pub total_ram_mb: u64,
    pub available_ram_mb: u64,
    pub android_low_memory: bool,
    pub heap_used_mb: u64,
    pub heap_max_mb: u64,
    pub trim_level: i32,
    pub live_tab_count: usize,
    pub force_low_ram: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PressureSample {
    pub timestamp_secs: u64,
    pub level: PressureLevel,
    pub available_ram_mb: u64,
    pub heap_ratio_pct: u8,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PressureAssessment {
    pub level: PressureLevel,
    pub should_trim_caches: bool,
    pub should_suspend_background_tabs: bool,
    pub should_pause_background_timers: bool,
    pub heap_ratio_pct: u8,
    pub reason: &'static str,
}

/// Tracks adaptive RAM pressure across 2 GB - 8+ GB devices with bounded sample history.
pub struct MemoryPressureEngine {
    history: VecDeque<PressureSample>,
    max_history: usize,
}

impl Default for MemoryPressureEngine {
    fn default() -> Self {
        Self::new(16)
    }
}

impl MemoryPressureEngine {
    pub fn new(max_history: usize) -> Self {
        let cap = max_history.clamp(4, 64);
        Self {
            history: VecDeque::with_capacity(cap),
            max_history: cap,
        }
    }

    pub fn assess(&mut self, input: &MemoryTelemetryInput, now_secs: u64) -> PressureAssessment {
        let heap_ratio_pct: u8 = if input.heap_max_mb > 0 {
            ((input.heap_used_mb.saturating_mul(100)) / input.heap_max_mb).min(100) as u8
        } else {
            0
        };

        let avail_pct: u64 = if input.total_ram_mb > 0 {
            (input.available_ram_mb.saturating_mul(100)) / input.total_ram_mb
        } else {
            50
        };

        // Android ComponentCallbacks2 trim levels:
        // TRIM_MEMORY_RUNNING_CRITICAL = 15, TRIM_MEMORY_COMPLETE = 80, TRIM_MEMORY_MODERATE = 60,
        // TRIM_MEMORY_BACKGROUND = 40, TRIM_MEMORY_UI_HIDDEN = 20, TRIM_MEMORY_RUNNING_LOW = 10.
        let (level, reason) = if input.android_low_memory
            || input.trim_level >= 60
            || input.trim_level == 15
            || heap_ratio_pct >= 90
            || (input.total_ram_mb > 0 && input.available_ram_mb <= 180)
        {
            (PressureLevel::Critical, "critical_ram_or_heap_threshold")
        } else if input.force_low_ram
            || input.trim_level == 10
            || input.trim_level == 40
            || heap_ratio_pct >= 78
            || avail_pct <= 14
        {
            (PressureLevel::Elevated, "elevated_ram_pressure_or_low_ram_mode")
        } else if input.trim_level == 20
            || input.trim_level == 5
            || heap_ratio_pct >= 62
            || avail_pct <= 24
            || ((1..=3200).contains(&input.total_ram_mb) && input.live_tab_count >= 3)
        {
            (PressureLevel::Moderate, "moderate_pressure_or_background_ui_hidden")
        } else {
            (PressureLevel::Normal, "healthy_headroom")
        };

        if self.history.len() >= self.max_history {
            self.history.pop_front();
        }
        self.history.push_back(PressureSample {
            timestamp_secs: now_secs,
            level,
            available_ram_mb: input.available_ram_mb,
            heap_ratio_pct,
        });

        PressureAssessment {
            level,
            should_trim_caches: level >= PressureLevel::Elevated,
            should_suspend_background_tabs: level >= PressureLevel::Moderate,
            should_pause_background_timers: level >= PressureLevel::Moderate || input.trim_level == 20,
            heap_ratio_pct,
            reason,
        }
    }

    pub fn recent_samples(&self) -> usize {
        self.history.len()
    }

    pub fn peak_recent_level(&self) -> PressureLevel {
        self.history
            .iter()
            .map(|s| s.level)
            .max()
            .unwrap_or(PressureLevel::Normal)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_critical_pressure_on_low_memory_device() {
        let mut engine = MemoryPressureEngine::default();
        let res = engine.assess(
            &MemoryTelemetryInput {
                total_ram_mb: 2048,
                available_ram_mb: 160,
                android_low_memory: true,
                heap_used_mb: 110,
                heap_max_mb: 128,
                trim_level: 15,
                live_tab_count: 3,
                force_low_ram: false,
            },
            1000,
        );
        assert_eq!(res.level, PressureLevel::Critical);
        assert!(res.should_trim_caches);
        assert!(res.should_suspend_background_tabs);
        assert!(res.should_pause_background_timers);
    }

    #[test]
    fn keeps_normal_pressure_on_healthy_8gb_device() {
        let mut engine = MemoryPressureEngine::default();
        let res = engine.assess(
            &MemoryTelemetryInput {
                total_ram_mb: 8192,
                available_ram_mb: 4200,
                android_low_memory: false,
                heap_used_mb: 64,
                heap_max_mb: 512,
                trim_level: 0,
                live_tab_count: 2,
                force_low_ram: false,
            },
            1000,
        );
        assert_eq!(res.level, PressureLevel::Normal);
        assert!(!res.should_trim_caches);
        assert!(!res.should_suspend_background_tabs);
    }
}
