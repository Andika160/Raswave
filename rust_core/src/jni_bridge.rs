use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jfloat, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use once_cell::sync::Lazy;
use std::sync::{Mutex, RwLock};

use crate::adblock::{FilterEngine, FilterFlags};
use crate::battery::BatteryTelemetry;
use crate::cache_index::{parse_cache_entries_tsv, select_cache_entries_to_evict};
use crate::data_saver::{estimate_data_saver_blocked_bytes, should_open_cross_site_in_new_tab};
use crate::diagnostics::DiagnosticsMonitor;
use crate::dns::{parse_doh_json_response, DnsCache};
use crate::download::{
    build_mime_candidates, compute_retry_backoff_ms, estimate_eta_seconds, format_bytes,
    format_eta_seconds, guess_file_name, is_apk_file, plan_segments, recommend_download_policy,
    resolve_mime_for_file_name, sha256_hex, should_adapt_segment_count, update_ema_speed_bps,
    validate_content_range, NetworkTier,
};
use crate::extension::{matches_any_pattern, parse_user_script};
use crate::favicon::{extract_icon_candidates, parse_search_suggestions};
use crate::idle_scheduler::plan_idle_maintenance;
use crate::memory::{
    compute_unified_memory_plan, evaluate_deep_freeze_policy, parse_tab_snapshots_tsv,
    select_tabs_to_suspend, MemoryMode,
};
use crate::memory_pressure::{MemoryPressureEngine, MemoryTelemetryInput, PressureLevel};
use crate::network_engine::NetworkEngine;
use crate::onboarding::{
    evaluate_onboarding_transition, should_show_onboarding, validate_onboarding_summary,
};
use crate::performance::PerformanceEngine;
use crate::permission_analyzer::{
    analyze_download_risk, canonicalize_origin, diagnose_microphone_access,
    evaluate_site_permission, evaluate_site_permission_policy,
};
use crate::redirect_analyzer::analyze_redirect;
use crate::security::{build_privacy_headers, classify_url_risk};
use crate::security_audit::SecurityAuditLog;
use crate::task_scheduler::{evaluate_task_schedule, TaskPriority, TaskScheduleInput};
use crate::tracker::{extract_host, is_same_site, UrlSanitizer};
use crate::translator::{
    chunk_text_for_translation, deduplicate_texts, normalize_lang_code,
    parse_google_translate_gtx_json, TranslationCache, TranslationJobTracker,
};
use crate::updater::{compare_semver, parse_github_latest_release, parse_tag_to_version_code};
use crate::wallpaper::{
    calculate_sample_size, normalize_wallpaper_config, recommend_decode_max_dim,
};

static ENGINE: Lazy<RwLock<FilterEngine>> = Lazy::new(|| RwLock::new(FilterEngine::new()));
static DNS_CACHE: Lazy<Mutex<DnsCache>> = Lazy::new(|| Mutex::new(DnsCache::new(512)));
static MEMORY_ENGINE: Lazy<Mutex<MemoryPressureEngine>> =
    Lazy::new(|| Mutex::new(MemoryPressureEngine::new(24)));
static DIAGNOSTICS: Lazy<Mutex<DiagnosticsMonitor>> =
    Lazy::new(|| Mutex::new(DiagnosticsMonitor::new(128)));
static PERFORMANCE: Lazy<Mutex<PerformanceEngine>> =
    Lazy::new(|| Mutex::new(PerformanceEngine::new()));
static NETWORK_ENGINE: Lazy<Mutex<NetworkEngine>> =
    Lazy::new(|| Mutex::new(NetworkEngine::new(32)));
static SECURITY_AUDIT: Lazy<Mutex<SecurityAuditLog>> =
    Lazy::new(|| Mutex::new(SecurityAuditLog::new(96)));
static TRANSLATION_CACHE: Lazy<Mutex<TranslationCache>> =
    Lazy::new(|| Mutex::new(TranslationCache::new(1024, 256 * 1024)));
static TRANSLATION_JOBS: Lazy<Mutex<TranslationJobTracker>> =
    Lazy::new(|| Mutex::new(TranslationJobTracker::new()));

#[inline]
fn jstring_to_string(env: &mut JNIEnv, input: &JString) -> String {
    env.get_string(input)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default()
}

#[inline]
fn string_to_jstring(env: &JNIEnv, value: impl AsRef<str>) -> jstring {
    env.new_string(value.as_ref())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[inline]
fn opt_str<'a>(s: &'a str) -> Option<&'a str> {
    let trimmed = s.trim();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed)
    }
}

#[inline]
fn to_jbool(value: bool) -> jboolean {
    if value { JNI_TRUE } else { JNI_FALSE }
}

// ---------- Core / AdBlock ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEngineVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    string_to_jstring(&env, "rustlight_core 1.23.0-core (Rust JNI)")
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeLoadRules(
    mut env: JNIEnv,
    _class: JClass,
    rules: JString,
) -> jint {
    let rules_str = jstring_to_string(&mut env, &rules);
    let mut guard = ENGINE.write().unwrap_or_else(|e| e.into_inner());
    guard.load_rules(&rules_str) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeReplaceCustomRules(
    mut env: JNIEnv,
    _class: JClass,
    custom_rules: JString,
) -> jint {
    let rules_str = jstring_to_string(&mut env, &custom_rules);
    let mut guard = ENGINE.write().unwrap_or_else(|e| e.into_inner());
    guard.replace_custom_rules(&rules_str) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeSetSiteWhitelisted(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    whitelisted: jboolean,
) {
    let host_str = jstring_to_string(&mut env, &host);
    let mut guard = ENGINE.write().unwrap_or_else(|e| e.into_inner());
    guard.set_site_whitelisted(&host_str, whitelisted != JNI_FALSE);
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeIsKnownThreatDomain(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) -> jboolean {
    let host_str = jstring_to_string(&mut env, &host);
    let guard = ENGINE.read().unwrap_or_else(|e| e.into_inner());
    to_jbool(guard.is_known_threat_domain(&host_str))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateRequest(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    page_host: JString,
    strict_third_party: jboolean,
) -> jstring {
    let req_url = jstring_to_string(&mut env, &url);
    let host = jstring_to_string(&mut env, &page_host);

    let decision = {
        let guard = ENGINE.read().unwrap_or_else(|e| e.into_inner());
        guard.evaluate(&req_url, &host, strict_third_party != JNI_FALSE)
    };

    let payload = format!(
        "{}|{}|{}|{}",
        if decision.blocked { 1 } else { 0 },
        decision.category.code(),
        decision.estimated_bytes_saved,
        decision.matched_rule
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateRequestWithFlags(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    page_host: JString,
    flags_mask: jint,
) -> jstring {
    let req_url = jstring_to_string(&mut env, &url);
    let host = jstring_to_string(&mut env, &page_host);
    let flags = FilterFlags::from_mask(flags_mask as u32);

    let decision = {
        let guard = ENGINE.read().unwrap_or_else(|e| e.into_inner());
        guard.evaluate_with_flags(&req_url, &host, flags)
    };

    let payload = format!(
        "{}|{}|{}|{}",
        if decision.blocked { 1 } else { 0 },
        decision.category.code(),
        decision.estimated_bytes_saved,
        decision.matched_rule
    );
    string_to_jstring(&env, payload)
}

// ---------- URL Sanitizer & Tracker ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeStripTrackingParams(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
) -> jstring {
    let req_url = jstring_to_string(&mut env, &url);
    let (cleaned, _) = UrlSanitizer::strip_tracking_params(&req_url);
    string_to_jstring(&env, cleaned)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeExtractHost(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
) -> jstring {
    let req_url = jstring_to_string(&mut env, &url);
    string_to_jstring(&env, extract_host(&req_url))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeIsSameSite(
    mut env: JNIEnv,
    _class: JClass,
    host_a: JString,
    host_b: JString,
) -> jboolean {
    let a = jstring_to_string(&mut env, &host_a);
    let b = jstring_to_string(&mut env, &host_b);
    to_jbool(is_same_site(&a, &b))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeUpgradeToHttps(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &url);
    string_to_jstring(&env, UrlSanitizer::upgrade_to_https(&raw))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeResolveUserInput(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
    search_template: JString,
    https_first: jboolean,
) -> jstring {
    let raw_input = jstring_to_string(&mut env, &input);
    let template = jstring_to_string(&mut env, &search_template);
    let resolved = UrlSanitizer::resolve_user_input(&raw_input, &template, https_first != JNI_FALSE);
    string_to_jstring(&env, resolved)
}

// ---------- DNS / DoH Cache ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeParseDohJson(
    mut env: JNIEnv,
    _class: JClass,
    json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &json);
    match parse_doh_json_response(&raw) {
        Some(ans) => {
            let out = format!(
                "{}|{}|{}",
                ans.ip,
                ans.ttl_secs,
                if ans.blocked { 1 } else { 0 }
            );
            string_to_jstring(&env, out)
        }
        None => string_to_jstring(&env, ""),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeDnsCacheGet(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) -> jstring {
    let host_str = jstring_to_string(&mut env, &host);
    let mut guard = DNS_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    match guard.get(&host_str) {
        Some(entry) => {
            let out = format!("{}|{}", entry.ip, if entry.blocked { 1 } else { 0 });
            string_to_jstring(&env, out)
        }
        None => string_to_jstring(&env, ""),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeDnsCachePut(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    ip: JString,
    blocked: jboolean,
    ttl_secs: jlong,
) {
    let host_str = jstring_to_string(&mut env, &host);
    let ip_str = jstring_to_string(&mut env, &ip);
    let mut guard = DNS_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    guard.put(&host_str, ip_str, blocked != JNI_FALSE, ttl_secs.max(30) as u64);
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeDnsCacheClear(
    _env: JNIEnv,
    _class: JClass,
) {
    let mut guard = DNS_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    guard.clear();
}

// ---------- Memory Saver ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeSelectTabsToSuspend(
    mut env: JNIEnv,
    _class: JClass,
    tabs_tsv: JString,
    mode_code: JString,
    now_epoch_secs: jlong,
    low_ram_pressure: jboolean,
) -> jstring {
    let tsv = jstring_to_string(&mut env, &tabs_tsv);
    let mode_str = jstring_to_string(&mut env, &mode_code);
    let tabs = parse_tab_snapshots_tsv(&tsv);
    let policy = MemoryMode::from_code(&mode_str).policy();
    let ids = select_tabs_to_suspend(
        &tabs,
        &policy,
        now_epoch_secs.max(0) as u64,
        low_ram_pressure != JNI_FALSE,
    );
    let joined: Vec<String> = ids.into_iter().map(|id| id.to_string()).collect();
    string_to_jstring(&env, joined.join(","))
}

// ---------- Userscript Extension Engine ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeParseUserScript(
    mut env: JNIEnv,
    _class: JClass,
    script: JString,
    fallback_name: JString,
) -> jstring {
    let script_str = jstring_to_string(&mut env, &script);
    let fallback = jstring_to_string(&mut env, &fallback_name);
    let parsed = parse_user_script(&script_str, &fallback);
    // Encode as newline-delimited header (fields sanitized of newlines) + patterns joined by \t
    let clean = |s: &str| s.replace(['\r', '\n'], " ");
    let out = format!(
        "{}\n{}\n{}\n{}\n{}",
        clean(&parsed.name),
        clean(&parsed.version),
        clean(&parsed.description),
        parsed.run_at.code(),
        parsed
            .match_patterns
            .iter()
            .map(|p| p.replace(['\t', '\r', '\n'], ""))
            .collect::<Vec<_>>()
            .join("\t")
    );
    string_to_jstring(&env, out)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeMatchesUrlPatterns(
    mut env: JNIEnv,
    _class: JClass,
    patterns_joined: JString,
    url: JString,
) -> jboolean {
    let raw_patterns = jstring_to_string(&mut env, &patterns_joined);
    let target_url = jstring_to_string(&mut env, &url);
    let patterns: Vec<String> = raw_patterns
        .split('\n')
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();
    to_jbool(matches_any_pattern(&patterns, &target_url))
}

// ---------- GitHub Release Updater ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeParseTagToVersionCode(
    mut env: JNIEnv,
    _class: JClass,
    tag_name: JString,
) -> jint {
    let tag = jstring_to_string(&mut env, &tag_name);
    parse_tag_to_version_code(&tag) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeCompareSemver(
    mut env: JNIEnv,
    _class: JClass,
    ver_a: JString,
    ver_b: JString,
) -> jint {
    let a = jstring_to_string(&mut env, &ver_a);
    let b = jstring_to_string(&mut env, &ver_b);
    compare_semver(&a, &b) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeParseGithubLatestRelease(
    mut env: JNIEnv,
    _class: JClass,
    json_text: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &json_text);
    match parse_github_latest_release(&raw) {
        Some(rel) => {
            // Use ASCII unit separator \x1f so changelogs with newlines/pipes stay lossless.
            let out = format!(
                "{}\x1f{}\x1f{}\x1f{}\x1f{}",
                rel.tag_name, rel.name, rel.version_code, rel.apk_download_url, rel.body
            );
            string_to_jstring(&env, out)
        }
        None => string_to_jstring(&env, ""),
    }
}

// ---------- Download & File Utilities ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeGuessFileName(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    content_disposition: JString,
    mime_type: JString,
) -> jstring {
    let url_s = jstring_to_string(&mut env, &url);
    let cd_s = jstring_to_string(&mut env, &content_disposition);
    let mime_s = jstring_to_string(&mut env, &mime_type);
    let result = guess_file_name(&url_s, opt_str(&cd_s), opt_str(&mime_s));
    string_to_jstring(&env, result)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeIsApkFile(
    mut env: JNIEnv,
    _class: JClass,
    file_name: JString,
    mime_type: JString,
) -> jboolean {
    let name_s = jstring_to_string(&mut env, &file_name);
    let mime_s = jstring_to_string(&mut env, &mime_type);
    to_jbool(is_apk_file(&name_s, &mime_s))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeResolveMimeForFileName(
    mut env: JNIEnv,
    _class: JClass,
    file_name: JString,
    fallback_mime: JString,
) -> jstring {
    let name_s = jstring_to_string(&mut env, &file_name);
    let fb_s = jstring_to_string(&mut env, &fallback_mime);
    string_to_jstring(&env, resolve_mime_for_file_name(&name_s, opt_str(&fb_s)))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeBuildMimeCandidates(
    mut env: JNIEnv,
    _class: JClass,
    file_name: JString,
    declared_mime: JString,
) -> jstring {
    let name_s = jstring_to_string(&mut env, &file_name);
    let decl_s = jstring_to_string(&mut env, &declared_mime);
    let candidates = build_mime_candidates(&name_s, opt_str(&decl_s));
    string_to_jstring(&env, candidates.join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeFormatBytes(
    env: JNIEnv,
    _class: JClass,
    bytes: jlong,
) -> jstring {
    string_to_jstring(&env, format_bytes(bytes.max(0) as u64))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeSha256Hex(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
) -> jstring {
    let text = jstring_to_string(&mut env, &input);
    string_to_jstring(&env, sha256_hex(text.as_bytes()))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeComputeDownloadMetrics(
    env: JNIEnv,
    _class: JClass,
    prev_speed_bps: jlong,
    delta_bytes: jlong,
    elapsed_ms: jlong,
    downloaded_bytes: jlong,
    total_bytes: jlong,
) -> jstring {
    let speed = update_ema_speed_bps(
        prev_speed_bps.max(0) as u64,
        delta_bytes.max(0) as u64,
        elapsed_ms.max(0) as u64,
    );
    let eta_secs = match estimate_eta_seconds(
        downloaded_bytes.max(0) as u64,
        total_bytes.max(0) as u64,
        speed,
    ) {
        Some(v) => v.min(i64::MAX as u64) as i64,
        None => -1,
    };
    string_to_jstring(&env, format!("{speed}|{eta_secs}"))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeFormatEtaSeconds(
    env: JNIEnv,
    _class: JClass,
    eta_secs: jlong,
    indonesian: jboolean,
) -> jstring {
    if eta_secs < 0 {
        return string_to_jstring(&env, "");
    }
    let formatted = format_eta_seconds(eta_secs as u64, indonesian != JNI_FALSE);
    string_to_jstring(&env, formatted)
}

// ---------- Favicon & Search Suggestions ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeExtractIconCandidates(
    mut env: JNIEnv,
    _class: JClass,
    html: JString,
    page_url: JString,
) -> jstring {
    let html_s = jstring_to_string(&mut env, &html);
    let url_s = jstring_to_string(&mut env, &page_url);
    string_to_jstring(&env, extract_icon_candidates(&html_s, &url_s).join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeParseSearchSuggestions(
    mut env: JNIEnv,
    _class: JClass,
    json: JString,
    max_items: jint,
) -> jstring {
    let json_s = jstring_to_string(&mut env, &json);
    let limit = max_items.max(0) as usize;
    string_to_jstring(&env, parse_search_suggestions(&json_s, limit).join("\n"))
}

// ---------- Data Saver & Cross-Site Navigation ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeShouldOpenCrossSiteInNewTab(
    mut env: JNIEnv,
    _class: JClass,
    current_url: JString,
    target_url: JString,
    is_user_gesture: jboolean,
    open_external_in_new_tab: jboolean,
) -> jboolean {
    let cur = jstring_to_string(&mut env, &current_url);
    let tgt = jstring_to_string(&mut env, &target_url);
    to_jbool(should_open_cross_site_in_new_tab(
        &cur,
        &tgt,
        is_user_gesture != JNI_FALSE,
        open_external_in_new_tab != JNI_FALSE,
    ))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEstimateDataSaverBlockedBytes(
    mut env: JNIEnv,
    _class: JClass,
    request_url: JString,
    is_main_frame: jboolean,
    data_saver_enabled: jboolean,
    block_images: jboolean,
) -> jlong {
    let req = jstring_to_string(&mut env, &request_url);
    estimate_data_saver_blocked_bytes(
        &req,
        is_main_frame != JNI_FALSE,
        data_saver_enabled != JNI_FALSE,
        block_images != JNI_FALSE,
    ) as jlong
}

// ---------- Security Headers & URL Risk ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeBuildPrivacyHeaders(
    mut env: JNIEnv,
    _class: JClass,
    dnt: jboolean,
    gpc: jboolean,
    save_data: jboolean,
    accept_language: JString,
) -> jstring {
    let lang = jstring_to_string(&mut env, &accept_language);
    let headers = build_privacy_headers(
        dnt != JNI_FALSE,
        gpc != JNI_FALSE,
        save_data != JNI_FALSE,
        &lang,
    );
    let lines: Vec<String> = headers.into_iter().map(|(k, v)| format!("{k}\t{v}")).collect();
    string_to_jstring(&env, lines.join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeClassifyUrlRisk(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &url);
    string_to_jstring(&env, classify_url_risk(&raw).as_str())
}

// ---------- Batched Core Foundation Entrypoints (1.5.0) ----------

/// Evaluates AdBlock/Anti-Tracker + DataSaver in ONE single JNI crossing for subresources.
/// Returns null pointer when request is allowed, avoiding jstring allocation on fast-path allow.
#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateSubresourceBatch(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    page_host: JString,
    shields_enabled: jboolean,
    flags_mask: jint,
    data_saver_enabled: jboolean,
    block_images: jboolean,
) -> jstring {
    let req_url = jstring_to_string(&mut env, &url);
    let host = jstring_to_string(&mut env, &page_host);

    if shields_enabled != JNI_FALSE {
        let flags = FilterFlags::from_mask(flags_mask as u32);
        let guard = match ENGINE.read() {
            Ok(g) => g,
            Err(poisoned) => {
                if let Ok(mut diag) = DIAGNOSTICS.lock() {
                    diag.error_telemetry.record_mutex_recovery("filter_engine");
                }
                poisoned.into_inner()
            }
        };
        let decision = guard.evaluate_with_flags(&req_url, &host, flags);
        drop(guard);
        if decision.blocked {
            let payload = format!(
                "AD|{}|{}|{}",
                decision.category.code(),
                decision.estimated_bytes_saved,
                decision.matched_rule
            );
            return string_to_jstring(&env, payload);
        }
    }

    if data_saver_enabled != JNI_FALSE {
        let saved = estimate_data_saver_blocked_bytes(
            &req_url,
            false,
            true,
            block_images != JNI_FALSE,
        );
        if saved > 0 {
            return string_to_jstring(&env, format!("DS|DATA_SAVER|{saved}|data_saver"));
        }
    }

    std::ptr::null_mut()
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeTrimMemory(
    _env: JNIEnv,
    _class: JClass,
    level: jint,
) {
    let mut engine = ENGINE.write().unwrap_or_else(|e| e.into_inner());
    engine.trim_memory();
    drop(engine);

    let mut dns = DNS_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    if level >= 60 || level == 15 {
        dns.clear();
    } else {
        dns.prune_expired();
    }
}

/// Computes RAM pressure, dynamic memory budget, and exact tab IDs to suspend in ONE JNI call.
#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeComputeMemoryPlan(
    mut env: JNIEnv,
    _class: JClass,
    tabs_tsv: JString,
    mode_code: JString,
    now_epoch_secs: jlong,
    total_ram_mb: jlong,
    avail_ram_mb: jlong,
    android_low_mem: jboolean,
    heap_used_mb: jlong,
    heap_max_mb: jlong,
    trim_level: jint,
    force_low_ram: jboolean,
) -> jstring {
    let tsv = jstring_to_string(&mut env, &tabs_tsv);
    let mode_str = jstring_to_string(&mut env, &mode_code);
    let tabs = parse_tab_snapshots_tsv(&tsv);
    let live_count = tabs.iter().filter(|t| !t.is_suspended).count();
    let input = MemoryTelemetryInput {
        total_ram_mb: total_ram_mb.max(0) as u64,
        available_ram_mb: avail_ram_mb.max(0) as u64,
        android_low_memory: android_low_mem != JNI_FALSE,
        heap_used_mb: heap_used_mb.max(0) as u64,
        heap_max_mb: heap_max_mb.max(0) as u64,
        trim_level,
        live_tab_count: live_count,
        force_low_ram: force_low_ram != JNI_FALSE,
    };

    let mut guard = match MEMORY_ENGINE.lock() {
        Ok(g) => g,
        Err(poisoned) => {
            if let Ok(mut diag) = DIAGNOSTICS.lock() {
                diag.error_telemetry.record_mutex_recovery("memory_engine");
            }
            poisoned.into_inner()
        }
    };
    let plan = compute_unified_memory_plan(
        &mut guard,
        &tabs,
        MemoryMode::from_code(&mode_str),
        &input,
        now_epoch_secs.max(0) as u64,
    );
    drop(guard);

    let ids_csv: String = plan
        .suspend_tab_ids
        .iter()
        .map(|id| id.to_string())
        .collect::<Vec<_>>()
        .join(",");

    let out = format!(
        "{}|{}|{}|{}|{}|{}|{}|{}|{}|{}|{}",
        plan.assessment.level.code(),
        plan.budget.device_tier.code(),
        plan.budget.max_live_tabs,
        plan.budget.max_thumbnail_count,
        plan.budget.max_favicon_count,
        plan.budget.max_webview_cache_mb,
        if plan.assessment.should_trim_caches { 1 } else { 0 },
        if plan.assessment.should_pause_background_timers { 1 } else { 0 },
        plan.assessment.heap_ratio_pct,
        ids_csv,
        plan.assessment.reason
    );
    string_to_jstring(&env, out)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeRecordDiagnosticEvent(
    mut env: JNIEnv,
    _class: JClass,
    timestamp_secs: jlong,
    category: JString,
    message: JString,
) -> jstring {
    let cat = jstring_to_string(&mut env, &category);
    let msg = jstring_to_string(&mut env, &message);
    let mut guard = DIAGNOSTICS.lock().unwrap_or_else(|e| e.into_inner());
    let crash_class = guard.record(timestamp_secs.max(0) as u64, &cat, &msg);
    string_to_jstring(&env, crash_class.code())
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeGetNativeHealthSummary(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let guard = DIAGNOSTICS.lock().unwrap_or_else(|e| e.into_inner());
    string_to_jstring(&env, guard.summary_line())
}

// ---------- Phase 3 Performance & Task Scheduling ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeRecordStartupMetric(
    env: JNIEnv,
    _class: JClass,
    elapsed_ms: jlong,
    rules_load_ms: jlong,
    is_cold: jboolean,
) -> jstring {
    let mut guard = match PERFORMANCE.lock() {
        Ok(g) => g,
        Err(poisoned) => {
            if let Ok(mut diag) = DIAGNOSTICS.lock() {
                diag.error_telemetry.record_mutex_recovery("performance_engine");
            }
            poisoned.into_inner()
        }
    };
    let report = guard.record_startup(
        elapsed_ms.max(0) as u64,
        rules_load_ms.max(0) as u64,
        is_cold != JNI_FALSE,
    );
    let payload = format!(
        "{}|{}|{}|{}|{}",
        report.grade.code(),
        report.last_cold_start_ms,
        report.last_rules_load_ms,
        report.avg_warm_resume_ms,
        report.warm_sample_count
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateTaskSchedule(
    mut env: JNIEnv,
    _class: JClass,
    task_id: JString,
    priority: jint,
    is_foreground: jboolean,
    is_page_loading: jboolean,
    pressure_level_code: JString,
    now_epoch_secs: jlong,
    last_run_epoch_secs: jlong,
    min_interval_secs: jlong,
) -> jstring {
    let task = jstring_to_string(&mut env, &task_id);
    let pressure_str = jstring_to_string(&mut env, &pressure_level_code);
    let decision = evaluate_task_schedule(&TaskScheduleInput {
        task_id: &task,
        priority: TaskPriority::from_i32(priority),
        is_foreground: is_foreground != JNI_FALSE,
        is_page_loading: is_page_loading != JNI_FALSE,
        pressure: PressureLevel::from_code(&pressure_str),
        now_epoch_secs: now_epoch_secs.max(0) as u64,
        last_run_epoch_secs: last_run_epoch_secs.max(0) as u64,
        min_interval_secs: min_interval_secs.max(0) as u64,
    });
    let payload = format!(
        "{}|{}|{}",
        decision.action.code(),
        decision.defer_ms,
        decision.reason
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeGetPerformanceSnapshot(
    mut env: JNIEnv,
    _class: JClass,
    is_foreground: jboolean,
    active_loading_tabs: jint,
    pressure_level_code: JString,
) -> jstring {
    let pressure_str = jstring_to_string(&mut env, &pressure_level_code);
    let guard = PERFORMANCE.lock().unwrap_or_else(|e| e.into_inner());
    let tuning = guard.evaluate_tuning(
        is_foreground != JNI_FALSE,
        active_loading_tabs.max(0) as u32,
        PressureLevel::from_code(&pressure_str),
    );
    let payload = format!(
        "{}|{}|{}|{}|{}|{}",
        tuning.startup_grade.code(),
        tuning.cold_start_ms,
        tuning.avg_warm_resume_ms,
        tuning.stats_flush_interval_ms,
        if tuning.pause_inactive_webviews { 1 } else { 0 },
        if tuning.defer_background_jobs { 1 } else { 0 }
    );
    string_to_jstring(&env, payload)
}

// ---------- Phase 4 Network Telemetry, Redirects, Permissions & Security Audit ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeRecordNetworkSample(
    mut env: JNIEnv,
    _class: JClass,
    latency_ms: jlong,
    success: jboolean,
    status_code: jint,
    error_desc: JString,
) -> jstring {
    let err = jstring_to_string(&mut env, &error_desc);
    let mut guard = match NETWORK_ENGINE.lock() {
        Ok(g) => g,
        Err(poisoned) => {
            if let Ok(mut diag) = DIAGNOSTICS.lock() {
                diag.error_telemetry.record_mutex_recovery("network_engine");
            }
            poisoned.into_inner()
        }
    };
    let assessment = guard.record_sample(
        latency_ms.max(0) as u64,
        success != JNI_FALSE,
        status_code,
        &err,
    );
    let payload = format!(
        "{}|{}|{}|{}",
        assessment.error_class.code(),
        assessment.avg_latency_ms,
        assessment.failure_rate_pct,
        if assessment.suggest_doh_tunnel { 1 } else { 0 }
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeAnalyzeRedirect(
    mut env: JNIEnv,
    _class: JClass,
    from_url: JString,
    to_url: JString,
    hop_count: jint,
) -> jstring {
    let from = jstring_to_string(&mut env, &from_url);
    let to = jstring_to_string(&mut env, &to_url);
    let res = analyze_redirect(&from, &to, hop_count.max(0) as u32);
    let payload = format!(
        "{}|{}|{}",
        res.verdict.code(),
        res.target_risk.as_str(),
        res.reason
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeAnalyzeDownloadRisk(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    file_name: JString,
    mime_type: JString,
) -> jstring {
    let u = jstring_to_string(&mut env, &url);
    let f = jstring_to_string(&mut env, &file_name);
    let m = jstring_to_string(&mut env, &mime_type);
    let report = analyze_download_risk(&u, &f, &m);
    let payload = format!(
        "{}|{}|{}",
        report.risk.code(),
        if report.is_apk { 1 } else { 0 },
        report.reason
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateSitePermission(
    mut env: JNIEnv,
    _class: JClass,
    origin_url: JString,
    permission_code: JString,
    is_private: jboolean,
) -> jstring {
    let origin = jstring_to_string(&mut env, &origin_url);
    let perm = jstring_to_string(&mut env, &permission_code);
    let decision = evaluate_site_permission(&origin, &perm, is_private != JNI_FALSE);
    let payload = format!(
        "{}|{}",
        if decision.allowed { "ALLOW" } else { "DENY" },
        decision.reason
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeCanonicalizeOrigin(
    mut env: JNIEnv,
    _class: JClass,
    raw_url: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &raw_url);
    match canonicalize_origin(&raw) {
        Some(c) => {
            let port_num = c.port.map(|p| p as i32).unwrap_or(-1);
            let payload = format!(
                "{}|{}|{}|{}|{}|{}|{}",
                c.origin,
                c.scheme,
                c.host,
                port_num,
                if c.is_https { 1 } else { 0 },
                if c.is_secure_context { 1 } else { 0 },
                if c.is_suspicious_punycode { 1 } else { 0 }
            );
            string_to_jstring(&env, payload)
        }
        None => string_to_jstring(&env, ""),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateSitePermissionPolicy(
    mut env: JNIEnv,
    _class: JClass,
    origin_url: JString,
    permission_code: JString,
    site_state_code: JString,
    default_state_code: JString,
    is_private: jboolean,
    android_runtime_granted: jboolean,
) -> jstring {
    let origin = jstring_to_string(&mut env, &origin_url);
    let perm = jstring_to_string(&mut env, &permission_code);
    let site_state = jstring_to_string(&mut env, &site_state_code);
    let default_state = jstring_to_string(&mut env, &default_state_code);
    let result = evaluate_site_permission_policy(
        &origin,
        &perm,
        &site_state,
        &default_state,
        is_private != JNI_FALSE,
        android_runtime_granted != JNI_FALSE,
    );
    let payload = format!(
        "{}|{}|{}",
        result.action.code(),
        result.canonical_origin,
        result.reason
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeDiagnoseMicrophoneAccess(
    mut env: JNIEnv,
    _class: JClass,
    origin_url: JString,
    site_state_code: JString,
    default_state_code: JString,
    is_private: jboolean,
    has_mic_hardware: jboolean,
    android_perm_granted: jboolean,
    android_perm_permanently_denied: jboolean,
    android_privacy_blocked: jboolean,
    mic_in_use_by_other_app: jboolean,
) -> jstring {
    let origin = jstring_to_string(&mut env, &origin_url);
    let site_state = jstring_to_string(&mut env, &site_state_code);
    let default_state = jstring_to_string(&mut env, &default_state_code);
    let diag = diagnose_microphone_access(
        &origin,
        &site_state,
        &default_state,
        is_private != JNI_FALSE,
        has_mic_hardware != JNI_FALSE,
        android_perm_granted != JNI_FALSE,
        android_perm_permanently_denied != JNI_FALSE,
        android_privacy_blocked != JNI_FALSE,
        mic_in_use_by_other_app != JNI_FALSE,
    );
    let payload = format!(
        "{}|{}|{}|{}",
        diag.status.code(),
        if diag.can_grant_webview { 1 } else { 0 },
        if diag.should_open_app_settings { 1 } else { 0 },
        diag.canonical_origin
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeRecordSecurityEvent(
    mut env: JNIEnv,
    _class: JClass,
    timestamp_secs: jlong,
    kind_code: JString,
    detail: JString,
) {
    let kind = jstring_to_string(&mut env, &kind_code);
    let msg = jstring_to_string(&mut env, &detail);
    let mut guard = SECURITY_AUDIT.lock().unwrap_or_else(|e| e.into_inner());
    guard.record(timestamp_secs.max(0) as u64, &kind, &msg);
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeGetSecurityAuditSummary(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let guard = SECURITY_AUDIT.lock().unwrap_or_else(|e| e.into_inner());
    string_to_jstring(&env, guard.summary_line())
}

// ---------- Phase 5 Storage Eviction & Battery Idle Maintenance ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativePlanIdleMaintenance(
    mut env: JNIEnv,
    _class: JClass,
    level_pct: jint,
    is_charging: jboolean,
    power_save: jboolean,
    thermal_status: jint,
    temp_tenths_c: jint,
    pressure_code: JString,
    cache_used_bytes: jlong,
    favicon_dir_bytes: jlong,
    budget_mb: jlong,
    free_storage_mb: jlong,
    is_foreground: jboolean,
) -> jstring {
    let pressure_str = jstring_to_string(&mut env, &pressure_code);
    let plan = plan_idle_maintenance(
        &BatteryTelemetry {
            level_pct: level_pct.clamp(0, 100) as u8,
            is_charging: is_charging != JNI_FALSE,
            power_save_mode: power_save != JNI_FALSE,
            thermal_status,
            temp_tenths_c,
        },
        PressureLevel::from_code(&pressure_str),
        cache_used_bytes.max(0) as u64,
        favicon_dir_bytes.max(0) as u64,
        budget_mb.max(16) as u64,
        free_storage_mb.max(0) as u64,
        is_foreground != JNI_FALSE,
    );
    let payload = format!(
        "{}|{}|{}|{}|{}|{}|{}|{}",
        plan.battery_profile.code(),
        plan.storage_health.code(),
        if plan.run_cache_eviction { 1 } else { 0 },
        if plan.run_temp_cleanup { 1 } else { 0 },
        if plan.run_filter_sync { 1 } else { 0 },
        if plan.throttle_background_timers { 1 } else { 0 },
        plan.favicon_target_bytes,
        plan.tab_state_max_age_secs
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeSelectCacheEvictions(
    mut env: JNIEnv,
    _class: JClass,
    entries_tsv: JString,
    target_max_bytes: jlong,
    max_files: jint,
    max_age_secs: jlong,
    now_epoch_secs: jlong,
) -> jstring {
    let raw = jstring_to_string(&mut env, &entries_tsv);
    let parsed = parse_cache_entries_tsv(&raw);
    let evict = select_cache_entries_to_evict(
        &parsed,
        target_max_bytes.max(0) as u64,
        max_files.max(0) as usize,
        max_age_secs.max(0) as u64,
        now_epoch_secs.max(0) as u64,
    );
    string_to_jstring(&env, evict.join("\n"))
}

// ---------- In-Page Translation Parser ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeParseTranslateResponse(
    mut env: JNIEnv,
    _class: JClass,
    json: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &json);
    match parse_google_translate_gtx_json(&raw) {
        Some((detected_lang, translated_text)) => {
            let out = format!("{detected_lang}\x1f{translated_text}");
            string_to_jstring(&env, out)
        }
        None => string_to_jstring(&env, ""),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeNormalizeTranslateLang(
    mut env: JNIEnv,
    _class: JClass,
    lang_code: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &lang_code);
    string_to_jstring(&env, normalize_lang_code(&raw))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeChunkTextForTranslation(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
    max_chars: jint,
) -> jstring {
    let raw = jstring_to_string(&mut env, &text);
    let chunks = chunk_text_for_translation(&raw, max_chars.max(32) as usize);
    string_to_jstring(&env, chunks.join("\x1f"))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeDeduplicateTranslateTexts(
    mut env: JNIEnv,
    _class: JClass,
    packed_texts: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, &packed_texts);
    if raw.is_empty() {
        return string_to_jstring(&env, "");
    }
    let items: Vec<String> = raw.split('\x1f').map(|s| s.to_string()).collect();
    let (unique, mapping) = deduplicate_texts(&items);
    let idx_csv = mapping
        .iter()
        .map(|i| i.to_string())
        .collect::<Vec<_>>()
        .join(",");
    let payload = format!("{idx_csv}\x1e{}", unique.join("\x1f"));
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeTranslationCacheGet(
    mut env: JNIEnv,
    _class: JClass,
    source_lang: JString,
    target_lang: JString,
    text: JString,
) -> jstring {
    let sl = jstring_to_string(&mut env, &source_lang);
    let tl = jstring_to_string(&mut env, &target_lang);
    let key_text = jstring_to_string(&mut env, &text);
    let mut guard = TRANSLATION_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    let val = guard.get(&sl, &tl, &key_text).unwrap_or_default();
    string_to_jstring(&env, val)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeTranslationCachePut(
    mut env: JNIEnv,
    _class: JClass,
    source_lang: JString,
    target_lang: JString,
    text: JString,
    translated: JString,
) {
    let sl = jstring_to_string(&mut env, &source_lang);
    let tl = jstring_to_string(&mut env, &target_lang);
    let src_text = jstring_to_string(&mut env, &text);
    let tr_text = jstring_to_string(&mut env, &translated);
    let mut guard = TRANSLATION_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    guard.put(&sl, &tl, &src_text, &tr_text);
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeTranslationCacheClear(
    _env: JNIEnv,
    _class: JClass,
) {
    let mut guard = TRANSLATION_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    guard.clear();
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeTranslationCacheSize(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    let guard = TRANSLATION_CACHE.lock().unwrap_or_else(|e| e.into_inner());
    guard.len() as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeStartTranslationJob(
    _env: JNIEnv,
    _class: JClass,
    tab_id: jlong,
    total_items: jint,
) -> jlong {
    let mut guard = TRANSLATION_JOBS.lock().unwrap_or_else(|e| e.into_inner());
    guard.start_job(tab_id, total_items.max(0) as u32) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeUpdateTranslationJob(
    mut env: JNIEnv,
    _class: JClass,
    tab_id: jlong,
    generation: jlong,
    stage: JString,
    completed: jint,
    total: jint,
) -> jboolean {
    let stage_code = jstring_to_string(&mut env, &stage);
    let mut guard = TRANSLATION_JOBS.lock().unwrap_or_else(|e| e.into_inner());
    to_jbool(guard.update_job(
        tab_id,
        generation.max(0) as u64,
        &stage_code,
        completed.max(0) as u32,
        total.max(0) as u32,
    ))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeIsTranslationJobCurrent(
    _env: JNIEnv,
    _class: JClass,
    tab_id: jlong,
    generation: jlong,
) -> jboolean {
    let guard = TRANSLATION_JOBS.lock().unwrap_or_else(|e| e.into_inner());
    to_jbool(guard.is_current(tab_id, generation.max(0) as u64))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeCancelTranslationJob(
    _env: JNIEnv,
    _class: JClass,
    tab_id: jlong,
) {
    let mut guard = TRANSLATION_JOBS.lock().unwrap_or_else(|e| e.into_inner());
    guard.cancel_job(tab_id);
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateDeepFreeze(
    mut env: JNIEnv,
    _class: JClass,
    tabs_tsv: JString,
    is_foreground: jboolean,
    pressure_level_code: JString,
    active_webview_count: jint,
    idle_secs: jlong,
    force_deep_freeze: jboolean,
    protect_pinned_and_dirty: jboolean,
) -> jstring {
    let raw_tabs = jstring_to_string(&mut env, &tabs_tsv);
    let tabs = parse_tab_snapshots_tsv(&raw_tabs);
    let pressure_code = jstring_to_string(&mut env, &pressure_level_code);
    let decision = evaluate_deep_freeze_policy(
        &tabs,
        is_foreground != JNI_FALSE,
        PressureLevel::from_code(&pressure_code),
        active_webview_count.max(0) as usize,
        idle_secs.max(0) as u64,
        force_deep_freeze != JNI_FALSE,
        protect_pinned_and_dirty != JNI_FALSE,
    );
    let freeze_csv = decision
        .freeze_tab_ids
        .iter()
        .map(|id| id.to_string())
        .collect::<Vec<_>>()
        .join(",");
    let payload = format!(
        "{}|{}|{}|{}|{}|{}",
        decision.state.code(),
        if decision.should_destroy_all_webviews { 1 } else { 0 },
        if decision.should_trim_bitmaps { 1 } else { 0 },
        if decision.should_pause_idle_jobs { 1 } else { 0 },
        freeze_csv,
        decision.reason
    );
    string_to_jstring(&env, payload)
}

// ---------- First Launch Onboarding Core ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeShouldShowOnboarding(
    _env: JNIEnv,
    _class: JClass,
    completed: jboolean,
    has_existing_user_data: jboolean,
    force_restart: jboolean,
) -> jboolean {
    to_jbool(should_show_onboarding(
        completed != JNI_FALSE,
        has_existing_user_data != JNI_FALSE,
        force_restart != JNI_FALSE,
    ))
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateOnboardingTransition(
    mut env: JNIEnv,
    _class: JClass,
    current_step: jint,
    action_code: JString,
) -> jstring {
    let action = jstring_to_string(&mut env, &action_code);
    let decision = evaluate_onboarding_transition(current_step.clamp(0, 3) as u8, &action);
    let payload = format!(
        "{}|{}|{}|{}|{}|{}|{}",
        decision.next_step.index(),
        decision.next_step.code(),
        if decision.should_exit { 1 } else { 0 },
        if decision.mark_completed { 1 } else { 0 },
        decision.progress_pct,
        if decision.can_go_back { 1 } else { 0 },
        if decision.can_skip { 1 } else { 0 }
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeNormalizeOnboardingChoices(
    mut env: JNIEnv,
    _class: JClass,
    search_engine_code: JString,
    theme_mode_code: JString,
) -> jstring {
    let engine = jstring_to_string(&mut env, &search_engine_code);
    let theme = jstring_to_string(&mut env, &theme_mode_code);
    let (norm_engine, norm_theme) = validate_onboarding_summary(&engine, &theme);
    let payload = format!("{norm_engine}|{norm_theme}");
    string_to_jstring(&env, payload)
}

// ---------- Wallpaper Metadata & Decode Policy ----------

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeNormalizeWallpaperConfig(
    mut env: JNIEnv,
    _class: JClass,
    source_code: JString,
    builtin_id: JString,
    blur_dp: jfloat,
    brightness: jfloat,
    overlay_darkness: jfloat,
    opacity: jfloat,
    scale_code: JString,
    position_code: JString,
) -> jstring {
    let source = jstring_to_string(&mut env, &source_code);
    let id = jstring_to_string(&mut env, &builtin_id);
    let scale = jstring_to_string(&mut env, &scale_code);
    let pos = jstring_to_string(&mut env, &position_code);
    let norm = normalize_wallpaper_config(
        &source,
        &id,
        blur_dp,
        brightness,
        overlay_darkness,
        opacity,
        &scale,
        &pos,
    );
    let payload = format!(
        "{}|{}|{:.2}|{:.2}|{:.2}|{:.2}|{}|{}",
        norm.source_kind.code(),
        norm.builtin_id,
        norm.blur_dp,
        norm.brightness,
        norm.overlay_darkness,
        norm.opacity,
        norm.scale_mode.code(),
        norm.position.code()
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeRecommendWallpaperMaxDim(
    _env: JNIEnv,
    _class: JClass,
    screen_longest_px: jint,
    is_thumbnail: jboolean,
    low_ram_mode: jboolean,
) -> jint {
    recommend_decode_max_dim(
        screen_longest_px.max(0) as u32,
        is_thumbnail != JNI_FALSE,
        low_ram_mode != JNI_FALSE,
    ) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeCalcWallpaperSampleSize(
    _env: JNIEnv,
    _class: JClass,
    raw_width: jint,
    raw_height: jint,
    max_dimension: jint,
) -> jint {
    calculate_sample_size(
        raw_width.max(0) as u32,
        raw_height.max(0) as u32,
        max_dimension.max(1) as u32,
    ) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeRecommendDownloadPolicy(
    mut env: JNIEnv,
    _class: JClass,
    file_size_bytes: jlong,
    accepts_range: jboolean,
    has_validator: jboolean,
    network_tier: JString,
    low_ram_mode: jboolean,
) -> jstring {
    let tier_str = jstring_to_string(&mut env, &network_tier);
    let decision = recommend_download_policy(
        file_size_bytes.max(0) as u64,
        accepts_range != JNI_FALSE,
        has_validator != JNI_FALSE,
        NetworkTier::from_code(&tier_str),
        low_ram_mode != JNI_FALSE,
    );
    let payload = format!(
        "{}|{}|{}|{}|{}",
        decision.max_parallel_downloads,
        decision.segments_per_file,
        decision.io_buffer_bytes,
        if decision.use_multi_connection { 1 } else { 0 },
        decision.max_retries
    );
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativePlanDownloadSegments(
    env: JNIEnv,
    _class: JClass,
    total_bytes: jlong,
    requested_count: jint,
    min_segment_bytes: jlong,
) -> jstring {
    let segs = plan_segments(
        total_bytes.max(0) as u64,
        requested_count.max(0) as u32,
        min_segment_bytes.max(1) as u64,
    );
    let payload = segs
        .iter()
        .map(|s| format!("{}:{}:{}", s.index, s.start, s.end))
        .collect::<Vec<_>>()
        .join(",");
    string_to_jstring(&env, payload)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeValidateContentRange(
    mut env: JNIEnv,
    _class: JClass,
    header: JString,
    expected_start: jlong,
    expected_end: jlong,
    expected_total: jlong,
) -> jboolean {
    let hdr = jstring_to_string(&mut env, &header);
    let exp_total = if expected_total > 0 {
        Some(expected_total as u64)
    } else {
        None
    };
    if validate_content_range(
        &hdr,
        expected_start.max(0) as u64,
        expected_end.max(0) as u64,
        exp_total,
    ) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeComputeRetryBackoffMs(
    _env: JNIEnv,
    _class: JClass,
    attempt: jint,
    base_ms: jlong,
    max_ms: jlong,
) -> jlong {
    compute_retry_backoff_ms(
        attempt.max(0) as u32,
        base_ms.max(0) as u64,
        max_ms.max(0) as u64,
    ) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeAdaptDownloadConnections(
    _env: JNIEnv,
    _class: JClass,
    current_conns: jint,
    baseline_bps: jlong,
    current_bps: jlong,
    max_conns: jint,
) -> jint {
    should_adapt_segment_count(
        current_conns.max(1) as u32,
        baseline_bps.max(0) as u64,
        current_bps.max(0) as u64,
        max_conns.max(1) as u32,
    ) as jint
}


