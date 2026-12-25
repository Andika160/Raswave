use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use once_cell::sync::Lazy;
use std::sync::Mutex;

use crate::adblock::{FilterEngine, FilterFlags};
use crate::data_saver::{estimate_data_saver_blocked_bytes, should_open_cross_site_in_new_tab};
use crate::dns::{parse_doh_json_response, DnsCache};
use crate::download::{
    build_mime_candidates, format_bytes, guess_file_name, is_apk_file, resolve_mime_for_file_name,
    sha256_hex,
};
use crate::extension::{matches_any_pattern, parse_user_script};
use crate::favicon::{extract_icon_candidates, parse_search_suggestions};
use crate::memory::{parse_tab_snapshots_tsv, select_tabs_to_suspend, MemoryMode};
use crate::security::{build_privacy_headers, classify_url_risk};
use crate::tracker::{extract_host, is_same_site, UrlSanitizer};
use crate::updater::{compare_semver, parse_github_latest_release, parse_tag_to_version_code};

static ENGINE: Lazy<Mutex<FilterEngine>> = Lazy::new(|| Mutex::new(FilterEngine::new()));
static DNS_CACHE: Lazy<Mutex<DnsCache>> = Lazy::new(|| Mutex::new(DnsCache::new(512)));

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
    string_to_jstring(&env, "rustlight_core 1.4.3 (Rust JNI)")
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeLoadRules(
    mut env: JNIEnv,
    _class: JClass,
    rules: JString,
) -> jint {
    let rules_str = jstring_to_string(&mut env, &rules);
    let mut guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
    guard.load_rules(&rules_str) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeReplaceCustomRules(
    mut env: JNIEnv,
    _class: JClass,
    custom_rules: JString,
) -> jint {
    let rules_str = jstring_to_string(&mut env, &custom_rules);
    let mut guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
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
    let mut guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
    guard.set_site_whitelisted(&host_str, whitelisted != JNI_FALSE);
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeIsKnownThreatDomain(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) -> jboolean {
    let host_str = jstring_to_string(&mut env, &host);
    let guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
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
        let guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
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
        let guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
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
