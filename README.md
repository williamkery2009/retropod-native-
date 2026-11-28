# RetroPod — Hybrid Rust + Kotlin (Jetpack Compose) iPod Touch Music Player

RetroPod pairs a cross-compiled **Rust core (`music_core`)** with a **Kotlin / Jetpack Compose** Android frontend recreating the classic **Apple iPod touch (iOS 6 skeuomorphic)** music experience.

## Architecture

- **Rust Core (`rust/music_core`):**
  - `providers/music.rs`: Modular `MusicProvider` trait with direct YouTube Music **InnerTube (`WEB_REMIX` / `ANDROID_MUSIC`)** client plus automatic failover to **Piped** and **Invidious** instances.
  - `providers/lyrics.rs`: Concurrent `LyricsProvider` querying **YouTube SRV3** timed-text, **NetEase/KuGou** word-level endpoints, and **LRCLIB** fallback, with parsers for **Enhanced LRC (`<mm:ss.xx>`)**, **SRV3 XML**, and **TTML**.
  - `cache/manager.rs`: Offline SQLite (`sqlx`) database + async file I/O for audio streams, album art, synced lyrics, and playlists. Playback automatically prioritizes local cached audio before HTTP streaming.
  - `audio/http_source.rs` & `audio/engine.rs`: Symphonia demuxing/decoding (WebM/Matroska, Ogg/Opus, MP4/AAC, MP3) fed through a lock-free `ringbuf` into `cpal` (AAudio on Android API 26+), with HTTP Range streaming, gapless next-track pre-buffering, and a 60Hz position broadcaster.
  - `lib.rs`: `Mozilla UniFFI` (0.28 proc-macros + Tokio async runtime) exporting idiomatic Kotlin `suspend` functions and `PlaybackObserver` callbacks.
- **Android Layer (`app/`):**
  - `service/MusicPlaybackService.kt`: Modern AndroidX Media3 `MediaSessionService` + `SimpleBasePlayer` wrapping the Rust engine for lock screen, notification, and Bluetooth AVRCP controls.
  - `ui/`: Authentic iOS 6 skeuomorphic Jetpack Compose UI with glossy metallic headers, 3D Y-axis album art flip with floor reflection, 60Hz word-by-word karaoke lyrics with tap-to-seek, haptic-enabled chrome scrubber, metallic volume slider, 3D Cover Flow carousel, and 5-tab bottom navigation (`Playlists`, `Artists`, `Songs`, `Downloads`, `Search`).

## Prerequisites

1. **Android Studio** (Ladybug / 2024.2+) with **JDK 17**, **Android SDK 35**, and **Android NDK 26+**.
2. **Rust toolchain** + Android targets + `cargo-ndk`:
   ```bash
   rustup target add aarch64-linux-android x86_64-linux-android
   cargo install cargo-ndk
   ```
3. Set `ANDROID_NDK_HOME` in your environment (or let Android Studio's Gradle sync locate it automatically).

## Build & Run

Open the `RetroPod/` folder in Android Studio and click **Run**, or build from the command line:

```bash
./gradlew :app:assembleDebug
```

Gradle automatically executes:
1. `buildRustAndroid`: Runs `cargo ndk` to compile `libmusic_core.so` into `app/src/main/jniLibs/{arm64-v8a,x86_64}/`.
2. `generateUniFFIBindings`: Runs `uniffi-bindgen` to generate Kotlin bindings in `app/build/generated/source/uniffi/main/java/`.
