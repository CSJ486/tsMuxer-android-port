package com.example.tsmuxerandroid.engine

import com.example.tsmuxerandroid.model.EngineLogEntry
import com.example.tsmuxerandroid.model.MediaTrack
import com.example.tsmuxerandroid.model.TrackType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

sealed class InspectionResult {
    data class Success(
        val sourcePath: String,
        val durationFormatted: String,
        val durationNano: Long,
        val tracks: List<MediaTrack>,
        val chapters: List<String>
    ) : InspectionResult()

    data class Error(
        val message: String,
        val errorCode: Int
    ) : InspectionResult()
}

data class EngineProgress(
    val percent: Double, // -1.0 means indeterminate (total bytes unknown)
    val processedBytes: Long,
    val totalBytes: Long
)

/**
 * High-level thread-safe Kotlin facade over TsMuxerNative.
 * Manages native initialization, live log buffering, real progress StateFlow,
 * and strict single-operation execution.
 */
object TsMuxerEngine {

    private const val MAX_LOG_LINES = 2000

    private val _logs = MutableStateFlow<List<EngineLogEntry>>(emptyList())
    val logs: StateFlow<List<EngineLogEntry>> = _logs

    private val _progress = MutableStateFlow(EngineProgress(0.0, 0L, 0L))
    val progress: StateFlow<EngineProgress> = _progress

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    private var cachedVersion: String = "Unavailable"

    @Volatile
    private var cachedSrtSupport: Boolean = false

    fun ensureInitialized(): Boolean {
        if (initialized) return true
        if (!TsMuxerNative.isLibraryLoaded) {
            val err = TsMuxerNative.libraryLoadError?.message ?: "Unknown UnsatisfiedLinkError"
            appendLog(TsMuxerNative.LT_FATAL_ERROR, "Failed to load native library libtsmuxer_jni.so: $err")
            return false
        }
        return try {
            val ok = TsMuxerNative.nativeInit()
            cachedVersion = TsMuxerNative.nativeGetVersion()
            cachedSrtSupport = TsMuxerNative.nativeSupportsSrtRendering()
            initialized = ok
            if (!cachedSrtSupport) {
                appendLog(
                    TsMuxerNative.LT_WARN,
                    "FreeType2 is not linked in this build: SRT text-to-PGS rendering is unavailable. PGS subtitles are supported."
                )
            }
            ok
        } catch (t: Throwable) {
            appendLog(TsMuxerNative.LT_FATAL_ERROR, "Native initialization failed: ${t.message}")
            false
        }
    }

    fun getVersion(): String {
        ensureInitialized()
        return cachedVersion
    }

    fun supportsSrtRendering(): Boolean {
        ensureInitialized()
        return cachedSrtSupport
    }

    fun appendLog(level: Int, message: String) {
        val current = _logs.value
        val entry = EngineLogEntry(level = level, message = message)
        val updated = if (current.size >= MAX_LOG_LINES) {
            current.subList(current.size - MAX_LOG_LINES + 1, current.size) + entry
        } else {
            current + entry
        }
        _logs.value = updated
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun exportLogsAsText(): String {
        return _logs.value.joinToString("\n") { entry ->
            val tag = when {
                entry.level <= TsMuxerNative.LT_FATAL_ERROR -> "FATAL"
                entry.level == TsMuxerNative.LT_ERROR -> "ERROR"
                entry.level == TsMuxerNative.LT_WARN -> "WARN"
                entry.level == TsMuxerNative.LT_INFO -> "INFO"
                else -> "DEBUG"
            }
            "[$tag] ${entry.message}"
        }
    }

    suspend fun inspectMedia(
        nativePath: String,
        sourceFileId: String,
        sourceDisplayName: String,
        sourceUriString: String
    ): InspectionResult = withContext(Dispatchers.IO) {
        if (!ensureInitialized()) {
            return@withContext InspectionResult.Error(
                "Native tsMuxer engine failed to initialize.",
                TsMuxerNative.RESULT_ERR_UNKNOWN
            )
        }
        appendLog(TsMuxerNative.LT_INFO, "Inspecting media: $sourceDisplayName")
        val rawJson = TsMuxerNative.nativeInspectMedia(nativePath)
        try {
            val json = JSONObject(rawJson)
            if (!json.optBoolean("ok", false)) {
                val err = json.optString("error", "Unknown inspection failure.")
                val code = json.optInt("errorCode", TsMuxerNative.RESULT_ERR_RUNTIME)
                appendLog(TsMuxerNative.LT_ERROR, "Inspection failed for $sourceDisplayName: $err")
                return@withContext InspectionResult.Error(err, code)
            }

            val durationFormatted = json.optString("durationFormatted", "")
            val durationNano = json.optLong("durationNano", 0L)
            val tracksArray = json.optJSONArray("tracks")
            val parsedTracks = mutableListOf<MediaTrack>()
            if (tracksArray != null) {
                for (i in 0 until tracksArray.length()) {
                    val obj = tracksArray.getJSONObject(i)
                    val detected = obj.optBoolean("detected", false)
                    val codecId = obj.optString("codecId", "")
                    val displayName = obj.optString("displayName", if (detected) codecId else "Unsupported/Unknown")
                    val description = obj.optString("description", "")
                    val lang = obj.optString("lang", "und").ifBlank { "und" }
                    val delay = obj.optInt("delay", 0)
                    val secondary = obj.optBoolean("secondary", false)
                    val unused = obj.optBoolean("unused", false)
                    val subTrack = obj.optInt("subTrack", 0)
                    val trackId = obj.optInt("trackId", 0)
                    val type = if (detected) TrackType.fromCodecProgramName(codecId) else TrackType.UNKNOWN
                    parsedTracks += MediaTrack(
                        sourceFileId = sourceFileId,
                        sourceDisplayName = sourceDisplayName,
                        sourceUriString = sourceUriString,
                        trackId = trackId,
                        detected = detected,
                        codecId = codecId,
                        displayName = displayName,
                        description = description,
                        type = type,
                        detectedLang = lang,
                        detectedDelayMs = delay,
                        secondary = secondary,
                        unused = unused,
                        subTrack = subTrack,
                        durationFormatted = durationFormatted
                    )
                }
            }

            val chaptersArray = json.optJSONArray("chapters")
            val chapters = mutableListOf<String>()
            if (chaptersArray != null) {
                for (i in 0 until chaptersArray.length()) {
                    chapters += chaptersArray.getString(i)
                }
            }

            appendLog(
                TsMuxerNative.LT_INFO,
                "Detected ${parsedTracks.size} track(s) in $sourceDisplayName" +
                    if (durationFormatted.isNotEmpty()) " (Duration: $durationFormatted)" else ""
            )
            InspectionResult.Success(
                sourcePath = json.optString("source", nativePath),
                durationFormatted = durationFormatted,
                durationNano = durationNano,
                tracks = parsedTracks,
                chapters = chapters
            )
        } catch (t: Throwable) {
            appendLog(TsMuxerNative.LT_ERROR, "Malformed inspection JSON: ${t.message}")
            InspectionResult.Error("Failed to parse engine inspection output: ${t.message}", TsMuxerNative.RESULT_ERR_RUNTIME)
        }
    }

    suspend fun runMux(
        metaPath: String,
        outputPath: String,
        tempDir: String,
        onProgressUpdate: (EngineProgress) -> Unit = {}
    ): Int = withContext(Dispatchers.IO) {
        if (!ensureInitialized()) {
            return@withContext TsMuxerNative.RESULT_ERR_UNKNOWN
        }
        _progress.value = EngineProgress(-1.0, 0L, 0L)
        val callback = object : TsMuxerNative.NativeCallback {
            override fun onLog(level: Int, message: String) {
                appendLog(level, message)
            }

            override fun onProgress(percent: Double, processedBytes: Long, totalBytes: Long) {
                val p = EngineProgress(percent, processedBytes, totalBytes)
                _progress.value = p
                onProgressUpdate(p)
            }
        }
        TsMuxerNative.nativeStartMux(metaPath, outputPath, tempDir, callback)
    }

    fun cancelMux() {
        if (TsMuxerNative.isLibraryLoaded) {
            TsMuxerNative.nativeCancelMux()
        }
    }
}
