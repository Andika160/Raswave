#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum BatteryProfile {
    Unrestricted,
    Balanced,
    PowerSaver,
    CriticalThermal,
}

impl BatteryProfile {
    pub fn code(self) -> &'static str {
        match self {
            BatteryProfile::Unrestricted => "UNRESTRICTED",
            BatteryProfile::Balanced => "BALANCED",
            BatteryProfile::PowerSaver => "POWER_SAVER",
            BatteryProfile::CriticalThermal => "CRITICAL_THERMAL",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BatteryTelemetry {
    pub level_pct: u8,
    pub is_charging: bool,
    pub power_save_mode: bool,
    pub thermal_status: i32, // Android PowerManager thermal status (0=NONE..4=CRITICAL)
    pub temp_tenths_c: i32,  // Battery temp * 10 (e.g. 385 = 38.5 C)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BatteryPolicy {
    pub profile: BatteryProfile,
    pub allow_background_sync: bool,
    pub allow_prefetch: bool,
    pub throttle_webview_timers: bool,
    pub max_background_tabs_cap: usize,
    pub reason: &'static str,
}

pub fn evaluate_battery_policy(input: &BatteryTelemetry) -> BatteryPolicy {
    let overheated = input.thermal_status >= 3 || input.temp_tenths_c >= 430;
    if overheated {
        return BatteryPolicy {
            profile: BatteryProfile::CriticalThermal,
            allow_background_sync: false,
            allow_prefetch: false,
            throttle_webview_timers: true,
            max_background_tabs_cap: 1,
            reason: "thermal_throttling_active",
        };
    }

    if input.power_save_mode || (!input.is_charging && input.level_pct <= 18) {
        return BatteryPolicy {
            profile: BatteryProfile::PowerSaver,
            allow_background_sync: false,
            allow_prefetch: false,
            throttle_webview_timers: true,
            max_background_tabs_cap: 1,
            reason: if input.power_save_mode {
                "os_power_saver"
            } else {
                "low_battery_unplugged"
            },
        };
    }

    if input.is_charging && input.level_pct >= 50 {
        return BatteryPolicy {
            profile: BatteryProfile::Unrestricted,
            allow_background_sync: true,
            allow_prefetch: true,
            throttle_webview_timers: false,
            max_background_tabs_cap: 6,
            reason: "charging_adequate_level",
        };
    }

    BatteryPolicy {
        profile: BatteryProfile::Balanced,
        allow_background_sync: input.level_pct >= 25,
        allow_prefetch: input.level_pct >= 35,
        throttle_webview_timers: false,
        max_background_tabs_cap: 4,
        reason: "balanced_battery",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn enters_power_saver_and_thermal_protection() {
        let hot = evaluate_battery_policy(&BatteryTelemetry {
            level_pct: 80,
            is_charging: true,
            power_save_mode: false,
            thermal_status: 3,
            temp_tenths_c: 440,
        });
        assert_eq!(hot.profile, BatteryProfile::CriticalThermal);
        assert!(hot.throttle_webview_timers);
        assert!(!hot.allow_background_sync);

        let saver = evaluate_battery_policy(&BatteryTelemetry {
            level_pct: 15,
            is_charging: false,
            power_save_mode: false,
            thermal_status: 0,
            temp_tenths_c: 310,
        });
        assert_eq!(saver.profile, BatteryProfile::PowerSaver);
        assert_eq!(saver.max_background_tabs_cap, 1);
    }
}
