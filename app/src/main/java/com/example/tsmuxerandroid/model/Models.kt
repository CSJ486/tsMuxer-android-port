package com.example.tsmuxerandroid.model

import android.net.Uri
import java.util.UUID

enum class OutputFormat(
    val key: String,
    val displayLabel: String,
    val extension: String?,
    val isFolderOutput: Boolean,
    val isBlurayFamily: Boolean,
    val description: String
) {
    TS(
        key = "TS",
        displayLabel = "TS Mux (.ts)",
        extension = "ts",
        isFolderOutput = false,
        isBlurayFamily = false,
        description = "Standard MPEG Transport Stream (.ts) written directly via SAF."
    ),
    M2TS(
        key = "M2TS",
        displayLabel = "M2TS Mux (.m2ts)",
        extension = "m2ts",
        isFolderOutput = false,
        isBlurayFamily = false,
        description = "Blu-ray compatible transport stream file (.m2ts) with 192-byte packets."
    ),
    BLURAY(
        key = "BLURAY",
        displayLabel = "Blu-ray Folder (BDMV)",
        extension = null,
        isFolderOutput = true,
        isBlurayFamily = true,
        description = "Creates full BDMV directory tree (PLAYLIST, CLIPINF, STREAM, MovieObject.bdmv, index.bdmv). Staged locally then copied to chosen SAF folder."
    ),
    AVCHD(
        key = "AVCHD",
        displayLabel = "AVCHD Folder",
        extension = null,
        isFolderOutput = true,
        isBlurayFamily = true,
        description = "Creates AVCHD-compliant folder structure. Staged locally then copied to chosen SAF folder."
    ),
    DEMUX(
        key = "DEMUX",
        displayLabel = "Demux Tracks (Folder)",
        extension = null,
        isFolderOutput = true,
        isBlurayFamily = false,
        description = "Demultiplexes selected tracks into separate elementary files inside the chosen folder."
    );

    companion object {
        fun fromKey(key: String?): OutputFormat {
            return values().firstOrNull { it.key.equals(key, ignoreCase = true) } ?: TS
        }
    }
}

enum class TrackType {
    VIDEO,
    AUDIO,
    SUBTITLE,
    UNKNOWN;

    companion object {
        fun fromCodecProgramName(codecId: String): TrackType {
            return when {
                codecId.startsWith("V_") -> VIDEO
                codecId.startsWith("A_") -> AUDIO
                codecId.startsWith("S_") -> SUBTITLE
                else -> UNKNOWN
            }
        }
    }
}

data class InputMediaFile(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String? = null
) {
    val uri: Uri get() = Uri.parse(uriString)
    val extension: String
        get() = displayName.substringAfterLast('.', "").lowercase()
}

data class MediaTrack(
    val id: String = UUID.randomUUID().toString(),
    val sourceFileId: String,
    val sourceDisplayName: String,
    val sourceUriString: String,
    val trackId: Int,
    val detected: Boolean,
    val codecId: String,
    val displayName: String,
    val description: String,
    val type: TrackType,
    val detectedLang: String,
    val detectedDelayMs: Int,
    val secondary: Boolean = false,
    val unused: Boolean = false,
    val subTrack: Int = 0,
    val durationFormatted: String = "",
    // Editable user configuration mapped directly to real tsMuxer META parameters
    val enabled: Boolean = detected && !unused,
    val lang: String = detectedLang.ifBlank { "und" },
    val timeshiftMs: Int = detectedDelayMs,
    val fpsOverride: String = "",
    val aspectRatioOverride: String = "",
    val h264LevelOverride: String = "",
    val insertSei: Boolean = codecId == "V_MPEG4/ISO/AVC",
    val forceSei: Boolean = false,
    val contSps: Boolean = codecId == "V_MPEG4/ISO/AVC",
    val delPulldown: Boolean = false,
    val downToDts: Boolean = false,
    val downToAc3: Boolean = false,
    val markSecondary: Boolean = secondary,
    val markDefault: Boolean = false,
    val subVideoWidth: String = "",
    val subVideoHeight: String = ""
) {
    val isAvc: Boolean get() = codecId == "V_MPEG4/ISO/AVC"
    val isDts: Boolean get() = codecId == "A_DTS"
    val isAc3OrTrueHd: Boolean get() = codecId == "A_AC3"
    val isSrt: Boolean get() = codecId == "S_TEXT/UTF8"

    fun optionsSummary(): String {
        val parts = mutableListOf<String>()
        if (lang.isNotBlank() && lang != "und") parts += "lang=$lang"
        if (timeshiftMs != 0) parts += "timeshift=${timeshiftMs}ms"
        if (type == TrackType.VIDEO) {
            if (fpsOverride.isNotBlank()) parts += "fps=$fpsOverride"
            if (aspectRatioOverride.isNotBlank()) parts += "ar=$aspectRatioOverride"
            if (isAvc && h264LevelOverride.isNotBlank()) parts += "level=$h264LevelOverride"
            if (isAvc && insertSei) parts += "insertSEI"
            if (isAvc && forceSei) parts += "forceSEI"
            if (isAvc && contSps) parts += "contSPS"
            if (delPulldown) parts += "delPulldown"
        }
        if (type == TrackType.AUDIO) {
            if (downToDts) parts += "down-to-dts"
            if (downToAc3) parts += "down-to-ac3"
        }
        if (markSecondary) parts += "secondary"
        if (markDefault) parts += "default"
        return parts.joinToString(", ")
    }
}

enum class MuxPreset(
    val displayLabel: String,
    val description: String
) {
    CUSTOM("Custom / Manual", "Keep your current custom muxing options."),
    STANDARD_TS("Standard TS Remux", "VBR transport stream (.ts) with new audio PES and 500ms VBV."),
    M2TS_COMPAT("M2TS Streaming", "192-byte .m2ts stream with separate PCR PID and new audio PES."),
    BLURAY_1080P("Blu-ray 1080p (BDMV)", "BDMV folder structure with 5-minute auto chapters and new audio PES."),
    BLURAY_V3_UHD("Blu-ray V3 (UHD/HEVC)", "BDMV V3 folder structure for HEVC/4K streams with 5-minute auto chapters."),
    AVCHD_DISC("AVCHD Folder", "AVCHD-compatible folder structure with 5-minute auto chapters."),
    DEMUX_ELEMENTARY("Demux Elementary", "Extract all selected tracks into separate elementary files.");

    fun applyTo(current: MuxOptions): MuxOptions = when (this) {
        CUSTOM -> current
        STANDARD_TS -> current.copy(
            format = OutputFormat.TS,
            vbr = true,
            cbr = false,
            vbvLenMs = "500",
            noPcrOnVideoPid = false,
            newAudioPes = true,
            noHdmvDescriptors = false,
            blurayV3 = false,
            insertBlankPl = false
        )
        M2TS_COMPAT -> current.copy(
            format = OutputFormat.M2TS,
            vbr = true,
            cbr = false,
            vbvLenMs = "500",
            noPcrOnVideoPid = true,
            newAudioPes = true,
            noHdmvDescriptors = false,
            blurayV3 = false,
            insertBlankPl = false
        )
        BLURAY_1080P -> current.copy(
            format = OutputFormat.BLURAY,
            vbr = true,
            cbr = false,
            vbvLenMs = "500",
            noPcrOnVideoPid = true,
            newAudioPes = true,
            noHdmvDescriptors = false,
            blurayV3 = false,
            autoChaptersMin = current.autoChaptersMin.ifBlank { "5" }
        )
        BLURAY_V3_UHD -> current.copy(
            format = OutputFormat.BLURAY,
            vbr = true,
            cbr = false,
            vbvLenMs = "500",
            noPcrOnVideoPid = true,
            newAudioPes = true,
            noHdmvDescriptors = false,
            blurayV3 = true,
            autoChaptersMin = current.autoChaptersMin.ifBlank { "5" }
        )
        AVCHD_DISC -> current.copy(
            format = OutputFormat.AVCHD,
            vbr = true,
            cbr = false,
            vbvLenMs = "500",
            noPcrOnVideoPid = true,
            newAudioPes = true,
            noHdmvDescriptors = false,
            blurayV3 = false,
            autoChaptersMin = current.autoChaptersMin.ifBlank { "5" }
        )
        DEMUX_ELEMENTARY -> current.copy(
            format = OutputFormat.DEMUX,
            blurayV3 = false,
            insertBlankPl = false
        )
    }
}

data class MuxOptions(
    val format: OutputFormat = OutputFormat.TS,
    val vbr: Boolean = true,
    val cbr: Boolean = false,
    val bitrateKbps: String = "",
    val vbvLenMs: String = "500",
    val cutStart: String = "",
    val cutEnd: String = "",
    val splitDurationSec: String = "",
    val splitSize: String = "",
    val startTime: String = "",
    val noPcrOnVideoPid: Boolean = false,
    val newAudioPes: Boolean = true,
    val noHdmvDescriptors: Boolean = false,
    val blurayV3: Boolean = false,
    val insertBlankPl: Boolean = false,
    val autoChaptersMin: String = "",
    val customChapters: String = "",
    val mplsOffset: String = "",
    val m2tsOffset: String = "",
    val blankOffset: String = "",
    val isoDiskLabel: String = ""
)

enum class JobStatus {
    QUEUED,
    RUNNING,
    CANCELLING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class MuxJob(
    val id: String = UUID.randomUUID().toString(),
    val jobName: String,
    val inputNames: List<String>,
    val outputName: String,
    val outputUriString: String,
    val format: OutputFormat,
    val status: JobStatus,
    val progressPercent: Double = -1.0,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null,
    val errorMessage: String? = null,
    val logExcerpt: String = ""
) {
    val elapsedSeconds: Long
        get() {
            val end = finishedAtMs ?: System.currentTimeMillis()
            return ((end - startedAtMs).coerceAtLeast(0L)) / 1000L
        }
}

data class EngineLogEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val level: Int,
    val message: String
)
