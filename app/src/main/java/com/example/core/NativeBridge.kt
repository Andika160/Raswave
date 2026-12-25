package com.example.core

/**
 * JNI bridge to rust_core (librustlight_core.so).
 * Gracefully detects whether the ARM64 native .so binary is bundled in jniLibs;
 * never fakes native Rust execution when running on the JVM fallback engine.
 */
object NativeBridge {

    val isRustNativeLoaded: Boolean = try {
        System.loadLibrary("rustlight_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    val engineStatusLabel: String
        get() = if (isRustNativeLoaded) {
            try {
                nativeEngineVersion()
            } catch (_: Throwable) {
                "rustlight_core (JNI loaded)"
            }
        } else {
            "Kotlin Core Engine (rust_core JNI ready)"
        }

    fun loadRules(rawRules: String): Int =
        if (isRustNativeLoaded) {
            try {
                nativeLoadRules(rawRules)
            } catch (_: Throwable) {
                0
            }
        } else 0

    fun evaluateRequest(url: String, pageHost: String, strictThirdParty: Boolean): FilterDecision? {
        if (!isRustNativeLoaded) return null
        return try {
            val raw = nativeEvaluateRequest(url, pageHost, strictThirdParty)
            val parts = raw.split('|', limit = 4)
            if (parts.size < 4) return null
            FilterDecision(
                blocked = parts[0] == "1",
                category = FilterCategory.fromCode(parts[1]),
                estimatedBytesSaved = parts[2].toLongOrNull() ?: 0L,
                matchedRule = parts[3]
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun stripTrackingParams(url: String): String? {
        if (!isRustNativeLoaded) return null
        return try {
            nativeStripTrackingParams(url)
        } catch (_: Throwable) {
            null
        }
    }

    private external fun nativeLoadRules(rules: String): Int
    private external fun nativeEvaluateRequest(url: String, pageHost: String, strictThirdParty: Boolean): String
    private external fun nativeStripTrackingParams(url: String): String
    private external fun nativeEngineVersion(): String
}
