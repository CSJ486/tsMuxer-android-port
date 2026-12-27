# tsMuxer Android

Native Android port of the open-source [tsMuxer](https://github.com/justdan96/tsMuxer) C++ multimedia muxing engine, compiled with the Android NDK and CMake and exposed to Kotlin through JNI (`libtsmuxer_jni.so`).

- **Application ID:** `com.csj486.tsmuxer_androidport`
- **Version:** `1.0.0` (engine version string: `2.6.16-android`)
- **UI Design:** Classic Material Design 1 (`Theme.AppCompat.DayNight.NoActionBar`, XML Views, Toolbar, DrawerLayout, CardView, RecyclerView, AlertDialog, ProgressBar, Snackbar)
- **Offline:** No `INTERNET` permission, no cloud services, no analytics, no ads
- **License:** Apache License 2.0 (see [`LICENSE`](LICENSE) and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md))

## SDK & ABI Configuration

| Setting | Value |
| --- | --- |
| `minSdk` | `23` (Android 6.0) |
| `targetSdk` | `26` (Android 8.0) |
| `compileSdk` | `29` (Android 10) |
| NDK | `25.2.9519653` |
| CMake | `3.22.1` |
| ABIs | `arm64-v8a`, `armeabi-v7a`, `x86_64` |
| STL | `c++_shared` |

## Architecture

- **`app/src/main/cpp/tsmuxer/`** — Real upstream `libmediation` and `tsMuxer` C++ source files (excluding the desktop CLI `main.cpp` and Qt GUI).
- **`app/src/main/cpp/jni/`** — C++ JNI bridge (`android_engine_bridge.h`, `native-lib.cpp`) wrapping `METADemuxer`, `MPLSParser`, `MuxerManager`, `TSMuxerFactory`, `SingleFileMuxerFactory`, and `BlurayHelper`.
- **`app/src/main/java/com/example/tsmuxerandroid/`** — Kotlin application using AndroidX ViewModel/LiveData, Coroutines, foreground service (`MuxingForegroundService`), Storage Access Framework bridge (`SafStorageBridge`), `MetaGenerator`, repositories, and Classic Material 1 Fragments/Adapters.

### Zero-Copy SAF Bridge (`androidfd://`)

To avoid copying multi-gigabyte media files into app storage and to stay within Android Storage Access Framework permissions (no broad storage permissions), file descriptors opened via `ContentResolver` are passed to the native engine using virtual `androidfd://<fd>/<display_filename>` paths. This preserves original filenames and extensions for upstream demuxer checks while reading/writing directly with 64-bit POSIX APIs (`lseek64`, `fstat64`, `ftruncate64`, `O_LARGEFILE`).

### Memory & Cancellation Adaptations

- `DETECT_STREAM_BUFFER_SIZE` capped to `16 MB` and `WRITE_QUEUE_MAX_SIZE` capped to `32 MB` under `TSMUXER_ANDROID` for mobile RAM limits.
- Real byte-based progress reporting (`currentProcessedSize / m_totalSize`) forwarded from `metaDemuxer.cpp` to Kotlin via JNI.
- Atomic cancellation polled inside `muxerManager.cpp` with clean muxer shutdown and async write error propagation.
- See [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for the complete list of targeted Android patches to upstream source files.

## Known Limitations

- **SRT Text-to-PGS Rendering (FreeType2):** FreeType2 is not provided by the Android NDK sysroot and is not linked in this build (`TSMUXER_WITH_FREETYPE=OFF`). `nativeSupportsSrtRendering()` returns `false`, and both the UI validator and native engine reject SRT rendering with an explicit error message. Native PGS subtitles are supported without FreeType2.
- **MPLS Playlist Inspection:** Parsing Blu-ray `.mpls` playlists requires a real local filesystem directory structure rather than an isolated SAF file descriptor.

## Navigation Sections

- **Muxer:** Add/remove/clear input files via SAF, quick preset profiles (TS, M2TS, Blu-ray 1080p, Blu-ray V3 UHD, AVCHD, Demux), detect tracks, configure output format/destination and advanced Blu-ray options (auto/custom chapters, MPLS/M2TS/blank playlist offsets, disc label), start/stop muxing, monitor progress.
- **Tracks:** Inspect detected tracks with Video/Audio/Subtitle breakdown, batch selection (All / None / Video / Audio), and per-track options.
- **META Editor:** View, validate, copy, import/export, edit, and apply custom UTF-8 tsMuxer `.meta` files.
- **Job History:** Track completed, failed, and cancelled muxing jobs, inspect/copy scrollable monospace job logs, open outputs, or delete individual jobs.
- **Log:** View live native engine log output with severity filtering (All / Info+ / Warnings+ / Errors), copy, share, and export.
- **Settings & About:** Theme and app preferences, runtime Application ID/version/ABI info, engine/license/limitation details.

## Building

Requires JDK 21, Android SDK platform `android-29`, `build-tools;29.0.3`, `cmake;3.22.1`, and `ndk;25.2.9519653`.

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

The GitHub Actions workflow in [`.github/workflows/build.yml`](.github/workflows/build.yml) runs unit tests, builds both Debug and Release APKs, computes `SHA256SUMS.txt`, uploads build artifacts, and publishes a downloadable **GitHub Release** on `v*` tag pushes or manual `workflow_dispatch`. Release builds are signed automatically when `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` repository secrets are configured; otherwise an unsigned Release APK is generated alongside the installable Debug APK.

## Verification Status

### Verified in Build Environment
- Debug & Release builds and unit tests verified via Gradle (see latest build output).

### Not Runtime-Tested (No Emulator/ADB in Build Container)
- On-device media file inspection and real TS/M2TS/Blu-ray/AVCHD muxing.
- Files larger than 4 GB and Unicode filenames via real Android SAF providers.
- Foreground service cancellation and theme switching on physical devices or emulators.

## Attribution

Based on **tsMuxer** by Roman Vasilenko (`physic`) and contributors at [justdan96/tsMuxer](https://github.com/justdan96/tsMuxer), licensed under the Apache License, Version 2.0.
