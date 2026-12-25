use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use once_cell::sync::Lazy;
use std::sync::Mutex;

use crate::adblock::FilterEngine;
use crate::tracker::UrlSanitizer;

static ENGINE: Lazy<Mutex<FilterEngine>> = Lazy::new(|| Mutex::new(FilterEngine::new()));

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeLoadRules(
    mut env: JNIEnv,
    _class: JClass,
    rules: JString,
) -> jint {
    let Ok(rules_str) = env.get_string(&rules) else {
        return 0;
    };
    let mut guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
    guard.load_rules(rules_str.to_str().unwrap_or("")) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEvaluateRequest(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    page_host: JString,
    strict_third_party: bool,
) -> jstring {
    let req_url = env.get_string(&url).map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
    let host = env.get_string(&page_host).map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();

    let decision = {
        let guard = ENGINE.lock().unwrap_or_else(|e| e.into_inner());
        guard.evaluate(&req_url, &host, strict_third_party)
    };

    let payload = format!(
        "{}|{}|{}|{}",
        if decision.blocked { 1 } else { 0 },
        decision.category.code(),
        decision.estimated_bytes_saved,
        decision.matched_rule
    );
    env.new_string(payload)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeStripTrackingParams(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
) -> jstring {
    let req_url = env.get_string(&url).map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
    let (cleaned, _) = UrlSanitizer::strip_tracking_params(&req_url);
    env.new_string(cleaned)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_NativeBridge_nativeEngineVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    env.new_string("rustlight_core 1.0.0 (ARM64 JNI)")
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
