# Third-Party Notices & Android Modifications

## tsMuxer (Apache License 2.0)

This application embeds and compiles the genuine upstream **tsMuxer** C++ multimedia muxing engine (`libmediation` and `tsMuxer`) under the Apache License, Version 2.0 (see `LICENSE`).

- **Original Author:** Roman Vasilenko (physic)
- **Upstream Repository:** https://github.com/justdan96/tsMuxer
- **Contributors:** Daniel Bryant (justdan96), Daniel Kozar (xavery), Jean Christophe De Ryck (jcdr428), Stephen Hutchinson (qyot27), Koka Abakum (abakum), Alexey Shidlovsky (alexls74), Lonely Crane (lonecrane), Markus Feist (markusfeist)

## Android NDK System Libraries

- **zlib (`libz.so` / `zlib.h`)** — Provided by the Android NDK sysroot (zlib License).
- **Android NDK C++ shared runtime (`libc++_shared.so`)** — LLVM/Apache 2.0 with LLVM exceptions.

## AndroidX & Material Components

- `androidx.core:core-ktx:1.3.2` (Apache 2.0)
- `androidx.appcompat:appcompat:1.2.0` (Apache 2.0)
- `com.google.android.material:material:1.2.1` (Apache 2.0)
- `androidx.constraintlayout:constraintlayout:2.0.4` (Apache 2.0)
- `androidx.recyclerview:recyclerview:1.1.0` (Apache 2.0)
- `androidx.cardview:cardview:1.0.0` (Apache 2.0)
- `androidx.documentfile:documentfile:1.0.1` (Apache 2.0)
- `androidx.drawerlayout:drawerlayout:1.1.1` (Apache 2.0)
- `androidx.coordinatorlayout:coordinatorlayout:1.1.0` (Apache 2.0)
- `androidx.preference:preference-ktx:1.1.1` (Apache 2.0)
- `androidx.lifecycle:lifecycle-*:2.2.0` (Apache 2.0)
- `androidx.fragment:fragment-ktx:1.2.5` (Apache 2.0)
- `androidx.activity:activity-ktx:1.1.0` (Apache 2.0)
- `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.4.3` (Apache 2.0)

## Summary of Android-Specific Modifications to Upstream Source

Copies of the upstream sources reside in `app/src/main/cpp/tsmuxer/` with the following targeted changes:

1. **`libmediation/fs/osdep/android_fd_util.h`** (added) — Parses virtual `androidfd://<fd>/<filename>` paths so Storage Access Framework descriptors preserve filenames/extensions without duplicating large files.
2. **`libmediation/fs/osdep/file_unix.cpp`** — Uses `dup(fd)` for `androidfd://` descriptors, skips `createDir` for virtual paths, uses 64-bit POSIX APIs (`lseek64`, `fstat64`, `ftruncate64`, `O_LARGEFILE`) for >4 GB files on API 23+, loops `::write` on partial writes, and tracks actual bytes read/written in `m_pos`.
3. **`libmediation/fs/osdep/directory_unix.cpp`** — Handles `androidfd://` in `fileExists()` / `getFileSize()` and uses `stat64` / `fstat64` for >4 GB file sizes.
4. **`tsMuxer/vod_common.h`** — Routes `LTRACE` macro output to `tsmuxer_android_log()` under `TSMUXER_ANDROID` and caps `DETECT_STREAM_BUFFER_SIZE` to 16 MB for mobile RAM constraints.
5. **`tsMuxer/bufferedFileWriter.h`** — Caps `WRITE_QUEUE_MAX_SIZE` to 32 MB on Android and exposes `getLastErrorCode()` / `getLastErrorStr()`.
6. **`tsMuxer/metaDemuxer.cpp`** — Reports real byte-based progress (`currentProcessedSize / m_totalSize`) via `tsmuxer_android_report_progress()`.
7. **`tsMuxer/muxerManager.cpp`** — Polls `tsmuxer_android_is_cancelled()` safely inside the mux loop, closes muxers cleanly, and throws if `BufferedFileWriter` recorded an async write error.
8. **`tsMuxer/textSubtitles.cpp`** — Guards `TextSubtitlesRenderFT` behind `TSMUXER_WITH_FREETYPE` (default `OFF` when FreeType2 is not linked) and throws an honest error if SRT rendering is attempted without FreeType2.
