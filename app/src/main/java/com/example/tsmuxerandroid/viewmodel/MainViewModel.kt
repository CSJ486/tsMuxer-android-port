package com.example.tsmuxerandroid.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.tsmuxerandroid.TsMuxerApp
import com.example.tsmuxerandroid.engine.EngineProgress
import com.example.tsmuxerandroid.engine.InspectionResult
import com.example.tsmuxerandroid.engine.TsMuxerEngine
import com.example.tsmuxerandroid.engine.TsMuxerNative
import com.example.tsmuxerandroid.model.EngineLogEntry
import com.example.tsmuxerandroid.model.InputMediaFile
import com.example.tsmuxerandroid.model.JobStatus
import com.example.tsmuxerandroid.model.MediaTrack
import com.example.tsmuxerandroid.model.MetaGenerator
import com.example.tsmuxerandroid.model.MuxJob
import com.example.tsmuxerandroid.model.MuxOptions
import com.example.tsmuxerandroid.model.MuxPreset
import com.example.tsmuxerandroid.model.OutputFormat
import com.example.tsmuxerandroid.model.TrackType
import com.example.tsmuxerandroid.storage.SafStorageBridge
import com.example.tsmuxerandroid.worker.MuxingForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class ProcessingState {
    object Idle : ProcessingState()
    object Inspecting : ProcessingState()
    data class Muxing(
        val jobId: String,
        val percent: Double, // -1.0 = indeterminate
        val processedBytes: Long,
        val totalBytes: Long,
        val message: String
    ) : ProcessingState()
    object Cancelling : ProcessingState()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TsMuxerApp
    val prefs = app.prefs
    val jobRepository = app.jobRepository

    private val _inputs = MutableStateFlow<List<InputMediaFile>>(emptyList())
    val inputs: StateFlow<List<InputMediaFile>> = _inputs

    private val _tracks = MutableStateFlow<List<MediaTrack>>(emptyList())
    val tracks: StateFlow<List<MediaTrack>> = _tracks

    private val _options = MutableStateFlow(MuxOptions(format = prefs.defaultFormat))
    val options: StateFlow<MuxOptions> = _options

    private val _outputUri = MutableStateFlow<Uri?>(null)
    val outputUri: StateFlow<Uri?> = _outputUri

    private val _outputDisplayName = MutableStateFlow<String?>(null)
    val outputDisplayName: StateFlow<String?> = _outputDisplayName

    private val _customMeta = MutableStateFlow<String?>(null)
    val customMeta: StateFlow<String?> = _customMeta

    private val _processingState = MutableStateFlow<ProcessingState>(ProcessingState.Idle)
    val processingState: StateFlow<ProcessingState> = _processingState

    private val _lastStatusMessage = MutableStateFlow("Idle — Ready")
    val lastStatusMessage: StateFlow<String> = _lastStatusMessage

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events

    val logs: StateFlow<List<EngineLogEntry>> = TsMuxerEngine.logs
    val jobs: StateFlow<List<MuxJob>> = jobRepository.jobs

    private var activeMuxJob: Job? = null
    private var activeJobId: String? = null

    init {
        val defaultDir = prefs.defaultOutputDirUri
        if (!defaultDir.isNullOrBlank() && _options.value.format.isFolderOutput) {
            _outputUri.value = Uri.parse(defaultDir)
            _outputDisplayName.value = defaultDir.substringAfterLast('/')
        }
        // Clean up orphaned job_* staging directories from terminated sessions when keepTempFiles is disabled.
        if (!prefs.keepTempFiles) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val tempRoot = SafStorageBridge.getTempRootDir(app)
                    tempRoot.listFiles()?.forEach { child ->
                        if (child.isDirectory && child.name.startsWith("job_")) {
                            child.deleteRecursively()
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    fun addInputUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val added = mutableListOf<InputMediaFile>()
            val current = _inputs.value.toMutableList()
            for (uri in uris) {
                SafStorageBridge.takePersistablePermission(app, uri, writable = false)
                val file = SafStorageBridge.queryInputMediaFile(app, uri)
                if (current.none { it.uriString == file.uriString }) {
                    current += file
                    added += file
                    TsMuxerEngine.appendLog(
                        TsMuxerNative.LT_INFO,
                        "Added input: ${file.displayName} (${SafStorageBridge.formatBytes(file.sizeBytes)})"
                    )
                }
            }
            _inputs.value = current
            if (added.isNotEmpty() && prefs.autoDetectTracks && _processingState.value is ProcessingState.Idle) {
                detectTracksForAll(replaceExisting = false, onlyFiles = added)
            }
        }
    }

    fun removeInput(fileId: String) {
        _inputs.value = _inputs.value.filterNot { it.id == fileId }
        _tracks.value = _tracks.value.filterNot { it.sourceFileId == fileId }
    }

    fun clearInputs() {
        _inputs.value = emptyList()
        _tracks.value = emptyList()
        _customMeta.value = null
        _lastStatusMessage.value = "Input list cleared."
    }

    fun moveInput(index: Int, delta: Int) {
        val list = _inputs.value.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return
        val item = list.removeAt(index)
        list.add(target, item)
        _inputs.value = list
    }

    fun moveTrack(index: Int, delta: Int) {
        val list = _tracks.value.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return
        val item = list.removeAt(index)
        list.add(target, item)
        _tracks.value = list
    }

    fun setTrackEnabled(trackId: String, enabled: Boolean) {
        _tracks.value = _tracks.value.map { if (it.id == trackId) it.copy(enabled = enabled) else it }
    }

    fun setAllTracksEnabled(enabled: Boolean) {
        _tracks.value = _tracks.value.map { track ->
            if (track.detected) track.copy(enabled = enabled) else track
        }
    }

    fun selectTracksByType(type: TrackType) {
        _tracks.value = _tracks.value.map { track ->
            if (track.detected) track.copy(enabled = track.type == type) else track
        }
    }

    fun updateTrack(updated: MediaTrack) {
        _tracks.value = _tracks.value.map { if (it.id == updated.id) updated else it }
    }

    fun applyPreset(preset: MuxPreset) {
        if (preset == MuxPreset.CUSTOM) return
        updateOptions { preset.applyTo(it) }
        _lastStatusMessage.value = "Applied preset: ${preset.displayLabel}"
    }

    fun updateOptions(updater: (MuxOptions) -> MuxOptions) {
        val prevFormat = _options.value.format
        val next = updater(_options.value)
        _options.value = next
        if (prevFormat != next.format) {
            // Reset output URI when switching between single-file and folder output modes
            if (prevFormat.isFolderOutput != next.format.isFolderOutput) {
                val defaultDir = prefs.defaultOutputDirUri
                if (next.format.isFolderOutput && !defaultDir.isNullOrBlank()) {
                    _outputUri.value = Uri.parse(defaultDir)
                    _outputDisplayName.value = defaultDir.substringAfterLast('/')
                } else {
                    _outputUri.value = null
                    _outputDisplayName.value = null
                }
            }
        }
    }

    fun setOutputDestination(uri: Uri, displayName: String) {
        SafStorageBridge.takePersistablePermission(app, uri, writable = true)
        _outputUri.value = uri
        _outputDisplayName.value = displayName
    }

    fun setCustomMeta(content: String?) {
        _customMeta.value = content?.takeIf { it.isNotBlank() }
    }

    fun buildPreviewMeta(): String {
        val custom = _customMeta.value
        if (!custom.isNullOrBlank()) return custom
        return MetaGenerator.generate(
            tracks = _tracks.value,
            options = _options.value,
            pathResolver = { it.sourceDisplayName },
            autoFps = prefs.autoFpsDetection
        )
    }

    fun suggestOutputFileName(): String {
        val ext = _options.value.format.extension ?: "ts"
        val base = _inputs.value.firstOrNull()?.displayName?.substringBeforeLast('.') ?: "muxed_output"
        return "${base}_muxed.$ext"
    }

    fun detectAllTracks() {
        val list = _inputs.value
        if (list.isEmpty()) {
            _events.tryEmit("Add at least one input media file first.")
            return
        }
        if (_processingState.value !is ProcessingState.Idle) {
            _events.tryEmit("Engine is busy.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            detectTracksForAll(replaceExisting = true, onlyFiles = list)
        }
    }

    private suspend fun detectTracksForAll(replaceExisting: Boolean, onlyFiles: List<InputMediaFile>) {
        _processingState.value = ProcessingState.Inspecting
        _lastStatusMessage.value = "Detecting tracks…"
        val collected = if (replaceExisting) mutableListOf() else _tracks.value.toMutableList()
        val defaultLang = prefs.defaultLanguage

        var anyError: String? = null
        for (input in onlyFiles) {
            try {
                SafStorageBridge.openReadLease(app, input.uri, input.displayName).use { lease ->
                    when (
                        val result = TsMuxerEngine.inspectMedia(
                            nativePath = lease.nativePath,
                            sourceFileId = input.id,
                            sourceDisplayName = input.displayName,
                            sourceUriString = input.uriString
                        )
                    ) {
                        is InspectionResult.Success -> {
                            val tracksWithDefaultLang = result.tracks.map { track ->
                                if (track.detectedLang.isBlank() || track.detectedLang == "und") {
                                    track.copy(lang = defaultLang)
                                } else {
                                    track
                                }
                            }
                            collected += tracksWithDefaultLang
                        }
                        is InspectionResult.Error -> {
                            anyError = result.message
                        }
                    }
                }
            } catch (t: Throwable) {
                val msg = "Failed to open ${input.displayName}: ${t.message}"
                TsMuxerEngine.appendLog(TsMuxerNative.LT_ERROR, msg)
                anyError = msg
            }
        }
        _tracks.value = collected
        _processingState.value = ProcessingState.Idle
        _lastStatusMessage.value = when {
            anyError != null && collected.isEmpty() -> "Track detection failed: $anyError"
            anyError != null -> "Detected ${collected.size} track(s) (with errors: $anyError)"
            else -> "Detected ${collected.size} track(s) across ${_inputs.value.size} file(s)."
        }
        _events.tryEmit(_lastStatusMessage.value)
    }

    fun startMuxing() {
        if (_processingState.value !is ProcessingState.Idle) {
            _events.tryEmit("Another operation is already running.")
            return
        }
        if (!TsMuxerEngine.ensureInitialized()) {
            _events.tryEmit("Native tsMuxer engine failed to initialize.")
            return
        }

        val currentOptions = _options.value
        val currentTracks = _tracks.value
        val currentInputs = _inputs.value
        val outUri = _outputUri.value
        val outName = _outputDisplayName.value ?: suggestOutputFileName()
        val customMetaText = _customMeta.value

        if (currentInputs.isEmpty()) {
            _events.tryEmit("Add input media files before muxing.")
            return
        }
        if (outUri == null) {
            _events.tryEmit("Choose an output destination first.")
            return
        }

        if (customMetaText.isNullOrBlank()) {
            val validation = MetaGenerator.validate(
                tracks = currentTracks,
                options = currentOptions,
                supportsSrtRendering = TsMuxerEngine.supportsSrtRendering()
            )
            validation.warnings.forEach { TsMuxerEngine.appendLog(TsMuxerNative.LT_WARN, it) }
            if (!validation.valid) {
                val err = validation.errors.joinToString("\n")
                TsMuxerEngine.appendLog(TsMuxerNative.LT_ERROR, "META validation failed:\n$err")
                _lastStatusMessage.value = validation.errors.first()
                _events.tryEmit(validation.errors.first())
                return
            }
        } else {
            val validation = MetaGenerator.validateRawMeta(
                metaText = customMetaText,
                supportsSrtRendering = TsMuxerEngine.supportsSrtRendering()
            )
            validation.warnings.forEach { TsMuxerEngine.appendLog(TsMuxerNative.LT_WARN, it) }
            if (!validation.valid) {
                val err = validation.errors.joinToString("\n")
                TsMuxerEngine.appendLog(TsMuxerNative.LT_ERROR, "Custom META validation failed:\n$err")
                _lastStatusMessage.value = validation.errors.first()
                _events.tryEmit(validation.errors.first())
                return
            }
        }

        val jobId = UUID.randomUUID().toString()
        activeJobId = jobId
        val jobRecord = MuxJob(
            id = jobId,
            jobName = outName,
            inputNames = currentInputs.map { it.displayName },
            outputName = outName,
            outputUriString = outUri.toString(),
            format = currentOptions.format,
            status = JobStatus.RUNNING,
            progressPercent = -1.0,
            startedAtMs = System.currentTimeMillis()
        )
        jobRepository.upsertJob(jobRecord)

        _processingState.value = ProcessingState.Muxing(jobId, -1.0, 0L, 0L, "Preparing native engine…")
        _lastStatusMessage.value = "Muxing in progress…"
        MuxingForegroundService.start(app, "tsMuxer Android", "Muxing $outName…")

        activeMuxJob = viewModelScope.launch(Dispatchers.IO) {
            val tempRoot = SafStorageBridge.getTempRootDir(app)
            val jobTempDir = File(tempRoot, "job_${jobId.take(8)}").apply { mkdirs() }
            val metaFile = File(jobTempDir, "mux_config.meta")
            val readLeases = mutableListOf<SafStorageBridge.FdLease>()
            var writeLease: SafStorageBridge.FdLease? = null
            var resultCode = TsMuxerNative.RESULT_ERR_UNKNOWN
            var failureMessage: String? = null
            var lastNotifTimeMs = 0L

            try {
                // Check free space if folder staging is required
                if (currentOptions.format.isFolderOutput) {
                    val neededBytes = currentInputs.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                    val freeBytes = SafStorageBridge.getAvailableBytes(jobTempDir)
                    if (freeBytes > 0L && neededBytes > 0L && freeBytes < neededBytes) {
                        throw IllegalStateException(
                            "Insufficient temporary storage for ${currentOptions.format.displayLabel} staging. " +
                                "Available: ${SafStorageBridge.formatBytes(freeBytes)}, " +
                                "estimated input size: ${SafStorageBridge.formatBytes(neededBytes)}."
                        )
                    }
                }

                // Open zero-copy read descriptors for all referenced inputs
                val uriToLease = linkedMapOf<String, SafStorageBridge.FdLease>()
                val nameToLease = linkedMapOf<String, SafStorageBridge.FdLease>()
                for (input in currentInputs) {
                    val lease = SafStorageBridge.openReadLease(app, input.uri, input.displayName)
                    readLeases += lease
                    uriToLease[input.uriString] = lease
                    nameToLease[input.displayName] = lease
                }

                // Generate real UTF-8 .meta file
                val metaContent = if (customMetaText != null && customMetaText.isNotBlank()) {
                    var rewritten: String = customMetaText
                    // Replace display names inside quotes if the user edited the preview META directly
                    for ((displayName, lease) in nameToLease) {
                        rewritten = rewritten.replace("\"$displayName\"", "\"${lease.nativePath}\"")
                    }
                    rewritten
                } else {
                    MetaGenerator.generate(
                        tracks = currentTracks,
                        options = currentOptions,
                        pathResolver = { track ->
                            uriToLease[track.sourceUriString]?.nativePath
                                ?: throw IllegalStateException("Missing open descriptor for ${track.sourceDisplayName}")
                        },
                        autoFps = prefs.autoFpsDetection
                    )
                }
                metaFile.writeText(metaContent, Charsets.UTF_8)
                TsMuxerEngine.appendLog(TsMuxerNative.LT_INFO, "Generated UTF-8 META configuration:\n$metaContent")

                // Determine real output path (direct SAF fd for TS/M2TS, staged dir for Blu-ray/AVCHD/Demux)
                val nativeOutputPath: String
                val stagedFolder: File?
                if (currentOptions.format.isFolderOutput) {
                    val folder = File(jobTempDir, "output").apply { mkdirs() }
                    stagedFolder = folder
                    nativeOutputPath = folder.absolutePath
                } else {
                    stagedFolder = null
                    writeLease = SafStorageBridge.openWriteLease(app, outUri, outName)
                    nativeOutputPath = writeLease.nativePath
                }

                // Execute REAL upstream tsMuxer C++ engine via JNI
                resultCode = TsMuxerEngine.runMux(
                    metaPath = metaFile.absolutePath,
                    outputPath = nativeOutputPath,
                    tempDir = jobTempDir.absolutePath
                ) { p: EngineProgress ->
                    val statusMsg = if (p.percent >= 0.0) {
                        String.format("%.1f%% (%s / %s)", p.percent, SafStorageBridge.formatBytes(p.processedBytes), SafStorageBridge.formatBytes(p.totalBytes))
                    } else {
                        "Processing (${SafStorageBridge.formatBytes(p.processedBytes)})"
                    }
                    _processingState.value = ProcessingState.Muxing(
                        jobId = jobId,
                        percent = p.percent,
                        processedBytes = p.processedBytes,
                        totalBytes = p.totalBytes,
                        message = statusMsg
                    )
                    _lastStatusMessage.value = statusMsg

                    val now = System.currentTimeMillis()
                    if (now - lastNotifTimeMs >= 500L) {
                        lastNotifTimeMs = now
                        val intPct = if (p.percent >= 0.0) p.percent.toInt().coerceIn(0, 100) else -1
                        MuxingForegroundService.update(app, "Muxing $outName", statusMsg, intPct)
                    }
                }

                // Close write lease before finalizing
                writeLease?.close()
                writeLease = null

                if (resultCode == TsMuxerNative.RESULT_OK && stagedFolder != null) {
                    _lastStatusMessage.value = "Exporting ${currentOptions.format.displayLabel} files to destination…"
                    TsMuxerEngine.appendLog(TsMuxerNative.LT_INFO, "Copying generated folder structure to SAF tree…")
                    val subFolderName = outName.substringBeforeLast('.')
                        .replace(Regex("[/\\\\\\x00-\\x1F]"), "_")
                        .ifBlank { "tsmuxer_output" }
                    SafStorageBridge.copyDirectoryToSafTree(
                        context = app,
                        sourceDir = stagedFolder,
                        targetTreeUri = outUri,
                        subFolderName = subFolderName
                    ) { copiedName ->
                        TsMuxerEngine.appendLog(TsMuxerNative.LT_INFO, "Exported: $copiedName")
                    }
                }
                if (resultCode != TsMuxerNative.RESULT_OK) {
                    failureMessage = TsMuxerNative.describeResultCode(resultCode)
                }
            } catch (t: Throwable) {
                failureMessage = t.message ?: t::class.java.simpleName
                resultCode = TsMuxerNative.RESULT_ERR_RUNTIME
                TsMuxerEngine.appendLog(TsMuxerNative.LT_ERROR, "Muxing job failed: $failureMessage")
            } finally {
                writeLease?.close()
                readLeases.forEach { it.close() }
                if (!prefs.keepTempFiles) {
                    jobTempDir.deleteRecursively()
                }
                MuxingForegroundService.stop(app)

                val finalStatus = when (resultCode) {
                    TsMuxerNative.RESULT_OK -> JobStatus.COMPLETED
                    TsMuxerNative.RESULT_ERR_CANCELLED -> JobStatus.CANCELLED
                    else -> JobStatus.FAILED
                }
                val updatedJob = jobRecord.copy(
                    status = finalStatus,
                    progressPercent = if (finalStatus == JobStatus.COMPLETED) 100.0 else jobRecord.progressPercent,
                    finishedAtMs = System.currentTimeMillis(),
                    errorMessage = if (finalStatus == JobStatus.FAILED) failureMessage else null,
                    logExcerpt = TsMuxerEngine.exportLogsAsText().takeLast(6000)
                )
                jobRepository.upsertJob(updatedJob)
                activeJobId = null
                _processingState.value = ProcessingState.Idle
                val summary = when (finalStatus) {
                    JobStatus.COMPLETED -> "Completed: $outName (${updatedJob.elapsedSeconds}s)"
                    JobStatus.CANCELLED -> "Cancelled by user."
                    else -> "Failed: ${failureMessage ?: "Native error"}"
                }
                _lastStatusMessage.value = summary
                withContext(Dispatchers.Main) {
                    _events.tryEmit(summary)
                }
            }
        }
    }

    fun cancelActiveMux() {
        val state = _processingState.value
        if (state is ProcessingState.Muxing) {
            _processingState.value = ProcessingState.Cancelling
            _lastStatusMessage.value = "Cancelling safely…"
            TsMuxerEngine.cancelMux()
        }
    }

    fun clearLogs() = TsMuxerEngine.clearLogs()

    fun exportLogsText(): String = TsMuxerEngine.exportLogsAsText()

    fun clearJobHistory() = jobRepository.clearHistory()

    fun deleteJob(jobId: String): Boolean = jobRepository.deleteJob(jobId)

    fun clearTempFiles(): Long = SafStorageBridge.clearTempDir(app)

    override fun onCleared() {
        super.onCleared()
        if (_processingState.value is ProcessingState.Muxing) {
            TsMuxerEngine.cancelMux()
        }
    }
}
