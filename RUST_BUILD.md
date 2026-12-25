# Building Raswave Native Core (`librustlight_core.so`) for Android

This project includes a zero-bloat, size-optimized Rust core engine in `rust_core/` covering non-UI browser logic:

- `adblock.rs` — EasyList/EasyPrivacy domain suffix & path matcher, bitmask flags, custom rules, whitelist/exceptions, threat domain check
- `tracker.rs` — URL sanitization, multipart public suffixes (`.co.id`, `.co.uk`, etc.), HTTPS-First upgrade, LAN/private host guard, percent-encoding, omnibox resolver
- `dns.rs` — Bounded TTL DNS-over-HTTPS cache with earliest-expiry eviction & RFC 8484 JSON parser
- `memory.rs` — Adaptive tab-suspension planner (Performance / Balanced / Ultra Saver)
- `extension.rs` — Userscript `.user.js` metadata header parser & iterative wildcard `@match` engine
- `updater.rs` — Semver comparator & top-level depth-1 GitHub Release JSON parser
- `download.rs` — RFC 5987 filename guessing, APK/XAPK MIME fallback chains, byte formatting, pure-Rust FIPS 180-4 SHA-256
- `favicon.rs` — HTML `<head>` icon extractor/prioritizer & OpenSearch/DuckDuckGo suggestion JSON parser
- `data_saver.rs` — Cross-site new-tab policy (preserving OAuth/SSO) & Data Saver byte estimator
- `security.rs` — Privacy header builder (`DNT`, `Sec-GPC`, `Save-Data`) & URL risk classifier
- `jni_bridge.rs` — Panic-safe JNI bindings using `jboolean` ABI matching `NativeBridge.kt`

## Automated Build (GitHub Actions)

`.github/workflows/release.yml` automatically:
1. Runs `cargo test --manifest-path rust_core/Cargo.toml`
2. Cross-compiles `arm64-v8a` and `armeabi-v7a` using `cargo-ndk` into `app/src/main/jniLibs/`
3. Packages `librustlight_core.so` inside the signed release APK

When `librustlight_core.so` is absent (such as preview/debug builds in environments without `rustc`/NDK), `NativeBridge.kt` transparently falls back to the API-identical Kotlin runtime.

## Local Build

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo install cargo-ndk --locked
cd rust_core
cargo test
cargo ndk -t arm64-v8a -t armeabi-v7a -o ../app/src/main/jniLibs build --release
```

## Dependencies & Licenses
- `rustlight_core` — MIT OR Apache-2.0
- `jni`, `url`, `once_cell` — MIT OR Apache-2.0
