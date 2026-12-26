use crate::battery::{evaluate_battery_policy, BatteryProfile, BatteryTelemetry};
use crate::memory_pressure::PressureLevel;
use crate::storage_policy::{evaluate_storage_policy, StorageHealth};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct IdleMaintenancePlan {
    pub battery_profile: BatteryProfile,
    pub storage_health: StorageHealth,
    pub run_cache_eviction: bool,
    pub run_temp_cleanup: bool,
    pub run_filter_sync: bool,
    pub throttle_background_timers: bool,
    pub favicon_target_bytes: u64,
    pub tab_state_max_age_secs: u64,
}

pub fn plan_idle_maintenance(
    battery: &BatteryTelemetry,
    pressure: PressureLevel,
    cache_used_bytes: u64,
    favicon_dir_bytes: u64,
    budget_mb: u64,
    free_storage_mb: u64,
    is_foreground: bool,
) -> IdleMaintenancePlan {
    let bat_policy = evaluate_battery_policy(battery);
    let storage_policy = evaluate_storage_policy(
        cache_used_bytes,
        favicon_dir_bytes,
        budget_mb,
        free_storage_mb,
    );

    let can_do_disk_cleanup = !matches!(bat_policy.profile, BatteryProfile::CriticalThermal)
        && (!is_foreground || storage_policy.should_evict_favicons);

    IdleMaintenancePlan {
        battery_profile: bat_policy.profile,
        storage_health: storage_policy.health,
        run_cache_eviction: can_do_disk_cleanup && storage_policy.should_evict_favicons,
        run_temp_cleanup: storage_policy.should_prune_temp_files,
        run_filter_sync: bat_policy.allow_background_sync && pressure <= PressureLevel::Moderate,
        throttle_background_timers: bat_policy.throttle_webview_timers || !is_foreground,
        favicon_target_bytes: storage_policy.max_favicon_disk_bytes,
        tab_state_max_age_secs: storage_policy.max_tab_state_age_secs,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn suppresses_heavy_disk_work_during_critical_thermal() {
        let plan = plan_idle_maintenance(
            &BatteryTelemetry {
                level_pct: 60,
                is_charging: false,
                power_save_mode: false,
                thermal_status: 4,
                temp_tenths_c: 460,
            },
            PressureLevel::Normal,
            50 * 1024 * 1024,
            20 * 1024 * 1024,
            64,
            2000,
            false,
        );
        assert_eq!(plan.battery_profile, BatteryProfile::CriticalThermal);
        assert!(!plan.run_cache_eviction);
        assert!(!plan.run_filter_sync);
        assert!(plan.throttle_background_timers);
    }

    #[test]
    fn triggers_cache_eviction_when_favicon_dir_exceeds_limit() {
        let plan = plan_idle_maintenance(
            &BatteryTelemetry {
                level_pct: 75,
                is_charging: true,
                power_save_mode: false,
                thermal_status: 0,
                temp_tenths_c: 320,
            },
            PressureLevel::Normal,
            10 * 1024 * 1024,
            18 * 1024 * 1024,
            64,
            4096,
            false,
        );
        assert!(plan.run_cache_eviction);
        assert!(plan.run_filter_sync);
    }
}
