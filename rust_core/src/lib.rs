pub mod adblock;
pub mod ai;
pub mod battery;
pub mod cache_index;
pub mod data_saver;
pub mod diagnostics;
pub mod dns;
pub mod dns_policy;
pub mod download;
pub mod error;
pub mod extension;
pub mod favicon;
pub mod idle_scheduler;
pub mod jni_bridge;
pub mod memory;
pub mod memory_budget;
pub mod memory_pressure;
pub mod network_engine;
pub mod onboarding;
pub mod performance;
pub mod permission_analyzer;
pub mod redirect_analyzer;
pub mod security;
pub mod security_audit;
pub mod startup_metrics;
pub mod storage_policy;
pub mod task_scheduler;
pub mod tracker;
pub mod translator;
pub mod updater;
pub mod wallpaper;

pub use adblock::{FilterCategory, FilterDecision, FilterEngine, FilterFlags};
pub use ai::{
    dedupe_and_validate_sources, evaluate_request_policy, format_untrusted_page_block,
    is_allowed_model_id, normalize_grounding_status, parse_followup_suggestions,
    sanitize_page_context, strip_markdown_for_speech, truncate_utf8_chars,
    validate_image_attachment, validate_source_url, AiModeKind, AiPolicyDecision, AiPolicyInput,
    GroundingStatus, NormalizedAiSource, RateLimiter, SanitizedPageContext,
};
pub use battery::{evaluate_battery_policy, BatteryPolicy, BatteryProfile, BatteryTelemetry};
pub use cache_index::{parse_cache_entries_tsv, select_cache_entries_to_evict, CacheEntryMeta};
pub use data_saver::{estimate_data_saver_blocked_bytes, should_open_cross_site_in_new_tab};
pub use diagnostics::{CrashClass, DiagnosticCategory, DiagnosticsMonitor};
pub use dns::{is_sinkhole_ip, parse_doh_json_response, DnsCache, DohAnswer};
pub use dns_policy::{
    build_doh_failover_chain, unified_dns_cache_key, validate_doh_endpoint, DohEndpointValidity,
};
pub use download::{
    aggregate_segment_progress, build_mime_candidates, compute_retry_backoff_ms,
    estimate_eta_seconds, format_bytes, format_eta_seconds, guess_file_name, is_apk_file,
    plan_segments, recommend_download_policy, resolve_mime_for_file_name, sha256_hex,
    should_adapt_segment_count, update_ema_speed_bps, validate_content_range,
    validate_segments_complete, DownloadPolicyDecision, NetworkTier, SegmentRange,
};
pub use error::{EngineError, EngineResult, ErrorTelemetry};
pub use extension::{
    match_single_pattern, matches_any_pattern, parse_user_script, ParsedUserScript, RunAt,
};
pub use favicon::{extract_icon_candidates, parse_search_suggestions};
pub use idle_scheduler::{plan_idle_maintenance, IdleMaintenancePlan};
pub use memory::{
    compute_unified_memory_plan, evaluate_deep_freeze_policy, parse_tab_snapshots_tsv,
    select_tabs_to_suspend, DeepFreezeDecision, DeepFreezeState, MemoryMode, MemoryPlan,
    MemoryPolicy, TabSnapshot,
};
pub use memory_budget::{compute_memory_budget, DeviceRamTier, MemoryBudget};
pub use memory_pressure::{
    MemoryPressureEngine, MemoryTelemetryInput, PressureAssessment, PressureLevel,
};
pub use network_engine::{classify_network_error, NetworkAssessment, NetworkEngine, NetworkErrorClass};
pub use onboarding::{
    evaluate_onboarding_transition, normalize_search_engine_code, normalize_theme_mode_code,
    should_show_onboarding, validate_onboarding_summary, OnboardingAction, OnboardingDecision,
    OnboardingStep,
};
pub use performance::{PerformanceEngine, PerformanceTuning};
pub use permission_analyzer::{
    analyze_download_risk, evaluate_site_permission, DownloadRiskReport, PermissionDecision,
    RiskLevel,
};
pub use redirect_analyzer::{analyze_redirect, RedirectAnalysis, RedirectVerdict};
pub use security::{build_privacy_headers, classify_url_risk, UrlRisk};
pub use security_audit::{SecurityAuditLog, SecurityAuditRecord, SecurityEventKind};
pub use startup_metrics::{classify_cold_start, StartupGrade, StartupMetricsTracker, StartupReport};
pub use storage_policy::{evaluate_storage_policy, StorageHealth, StoragePolicyDecision};
pub use task_scheduler::{
    evaluate_task_schedule, ScheduleAction, ScheduleDecision, TaskPriority, TaskScheduleInput,
};
pub use tracker::{
    extract_host, is_private_or_local_host, is_same_site, normalize_host, percent_decode,
    percent_encode_query, registrable_domain, ProtectionLevel, UrlSanitizer,
};
pub use updater::{
    compare_semver, parse_github_latest_release, parse_tag_to_version_code, GithubReleaseInfo,
};
pub use wallpaper::{
    calculate_sample_size, is_known_builtin_wallpaper, normalize_wallpaper_config,
    recommend_decode_max_dim, NormalizedWallpaperConfig, WallpaperPosition, WallpaperScaleMode,
    WallpaperSourceKind,
};
