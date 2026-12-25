# Building RustLight Native Core (`librustlight_core.so`) for Android ARM64

This project includes a complete, size-optimized Rust crate in `rust_core/` (`adblock`, `tracker`, `dns`, `memory`, `jni_bridge`).

Because this cloud Android build environment does not pre-install `rustc`/`cargo` or the Android NDK, the Android app ships with a clean, API-identical Kotlin runtime engine inside `NativeBridge.kt` and transparently reports the runtime core status in **About** and **Privacy Dashboard**.

## Compiling ARM64 Native Libraries Locally

1. Install Rust & Android ARM64 target:
   ```bash
   rustup target add aarch64-linux-android armv7-linux-androideabi
   cargo install cargo-ndk
   ```

2. Set `ANDROID_NDK_HOME` to your local NDK (r26+ recommended).

3. Compile size-optimized `.so` directly into `app/src/main/jniLibs/`:
   ```bash
   cd rust_core
   cargo ndk -t arm64-v8a -t armeabi-v7a -o ../app/src/main/jniLibs build --release
   ```

4. Run Rust unit tests:
   ```bash
   cargo test
   ```

5. Build Release APK (ARM64 optimized):
   ```bash
   cd ..
   ./gradlew :app:assembleRelease
   ```

Once `app/src/main/jniLibs/arm64-v8a/librustlight_core.so` is present, `NativeBridge.kt` automatically loads it at startup (`System.loadLibrary("rustlight_core")`) and routes filtering and URL sanitization directly into Rust.

## Open-Source Dependencies & Licenses
- `rustlight_core` — MIT OR Apache-2.0
- `jni` — MIT OR Apache-2.0
- `url` — MIT OR Apache-2.0
- `once_cell` — MIT OR Apache-2.0
- Jetpack Compose, Material 3, AndroidX Room — Apache-2.0
- OkHttp — Apache-2.0
- EasyList/EasyPrivacy rule syntax — GPLv3 / CC BY-SA 3.0 compatible subset
