package com.example.tsmuxerandroid.model

/**
 * Generates and validates real UTF-8 tsMuxer .meta files using only documented
 * upstream parameters from tsMuxer/main.cpp showHelp().
 */
object MetaGenerator {

    private val VALID_LANG_REGEX = Regex("^[a-zA-Z]{3}$")
    private val VALID_TIME_UNIT_REGEX = Regex("^\\d+(\\.\\d+)?(ms|s|min)$", RegexOption.IGNORE_CASE)
    private val VALID_SPLIT_SIZE_REGEX = Regex("^\\d+(\\.\\d+)?(KB|KiB|MB|MiB|GB|GiB)$")
    private val VALID_CHAPTER_TIME_REGEX = Regex("^\\d{1,2}:\\d{2}:\\d{2}(\\.\\d{1,3})?$")

    data class ValidationResult(
        val valid: Boolean,
        val errors: List<String> = emptyList(),
        val warnings: List<String> = emptyList()
    )

    fun buildMuxOptLine(options: MuxOptions): String {
        val tokens = mutableListOf("MUXOPT")
        if (options.noPcrOnVideoPid) tokens += "--no-pcr-on-video-pid"
        if (options.newAudioPes || options.format.isBlurayFamily) tokens += "--new-audio-pes"
        if (options.noHdmvDescriptors && !options.format.isBlurayFamily) tokens += "--no-hdmv-descriptors"

        when {
            options.cbr -> {
                tokens += "--cbr"
                val br = options.bitrateKbps.trim()
                if (br.isNotEmpty()) tokens += "--bitrate=$br"
            }
            options.vbr -> {
                tokens += "--vbr"
                val maxBr = options.bitrateKbps.trim()
                if (maxBr.isNotEmpty()) tokens += "--maxbitrate=$maxBr"
            }
        }

        val vbv = options.vbvLenMs.trim()
        if (vbv.isNotEmpty()) tokens += "--vbv-len=$vbv"

        when (options.format) {
            OutputFormat.BLURAY -> {
                tokens += if (options.blurayV3) "--blu-ray-v3" else "--blu-ray"
            }
            OutputFormat.AVCHD -> tokens += "--avchd"
            OutputFormat.DEMUX -> tokens += "--demux"
            OutputFormat.TS, OutputFormat.M2TS -> Unit
        }

        val cutStart = options.cutStart.trim()
        if (cutStart.isNotEmpty()) tokens += "--cut-start=$cutStart"

        val cutEnd = options.cutEnd.trim()
        if (cutEnd.isNotEmpty()) tokens += "--cut-end=$cutEnd"

        val splitDur = options.splitDurationSec.trim()
        if (splitDur.isNotEmpty()) tokens += "--split-duration=$splitDur"

        val splitSize = options.splitSize.trim()
        if (splitSize.isNotEmpty()) tokens += "--split-size=$splitSize"

        val startTime = options.startTime.trim()
        if (startTime.isNotEmpty()) tokens += "--start-time=$startTime"

        if (options.format.isBlurayFamily) {
            val autoChap = options.autoChaptersMin.trim()
            if (autoChap.isNotEmpty()) tokens += "--auto-chapters=$autoChap"

            val customChap = options.customChapters.trim()
            if (customChap.isNotEmpty()) tokens += "--custom-chapters=$customChap"

            val mplsOffset = options.mplsOffset.trim()
            if (mplsOffset.isNotEmpty()) tokens += "--mplsOffset=$mplsOffset"

            val m2tsOffset = options.m2tsOffset.trim()
            if (m2tsOffset.isNotEmpty()) tokens += "--m2tsOffset=$m2tsOffset"

            val blankOffset = options.blankOffset.trim()
            if (blankOffset.isNotEmpty()) tokens += "--blankOffset=$blankOffset"

            if (options.insertBlankPl) tokens += "--insertBlankPL"

            val label = options.isoDiskLabel.trim().replace("\"", "").replace("=", "_")
            if (label.isNotEmpty()) {
                tokens += if (label.contains(' ')) "--label=\"$label\"" else "--label=$label"
            }
        }

        return tokens.joinToString(" ")
    }

    /**
     * Generates a real UTF-8 .meta script.
     *
     * @param pathResolver Maps a MediaTrack's sourceUriString to the real native path
     *                     (e.g., `androidfd://<fd>/<filename>` during execution, or
     *                     human-readable display filename for previewing).
     */
    fun generate(
        tracks: List<MediaTrack>,
        options: MuxOptions,
        pathResolver: (MediaTrack) -> String,
        autoFps: Boolean = true
    ): String {
        val sb = StringBuilder()
        sb.appendLine(buildMuxOptLine(options))

        val enabledTracks = tracks.filter { it.enabled && it.detected && it.codecId.isNotBlank() }
        for (track in enabledTracks) {
            val quotedPath = quoteIfNeeded(pathResolver(track))
            val parts = mutableListOf(track.codecId, quotedPath)

            if (track.trackId > 0) {
                parts += "track=${track.trackId}"
            }
            if (track.subTrack > 0 && track.isAvc) {
                parts += "subTrack=${track.subTrack}"
            }

            val lang = track.lang.trim().lowercase()
            if (lang.isNotEmpty() && lang != "und" && VALID_LANG_REGEX.matches(lang)) {
                parts += "lang=$lang"
            }

            if (track.timeshiftMs != 0 && (track.type == TrackType.AUDIO || track.type == TrackType.SUBTITLE)) {
                parts += "timeshift=${track.timeshiftMs}ms"
            }

            when (track.type) {
                TrackType.VIDEO -> {
                    val fps = track.fpsOverride.trim()
                    if (fps.isNotEmpty() && !(autoFps && fps.equals("auto", ignoreCase = true))) {
                        parts += "fps=$fps"
                    }
                    if (track.delPulldown) parts += "delPulldown"
                    val ar = track.aspectRatioOverride.trim()
                    if (ar.isNotEmpty()) parts += "ar=$ar"

                    if (track.isAvc) {
                        val level = track.h264LevelOverride.trim()
                        if (level.isNotEmpty()) parts += "level=$level"
                        if (track.forceSei) {
                            parts += "forceSEI"
                        } else if (track.insertSei) {
                            parts += "insertSEI"
                        }
                        if (track.contSps) parts += "contSPS"
                    }
                    if (track.markSecondary) parts += "secondary"
                }
                TrackType.AUDIO -> {
                    if (track.isDts && track.downToDts) parts += "down-to-dts"
                    if (track.isAc3OrTrueHd && track.downToAc3) parts += "down-to-ac3"
                    if (track.markSecondary) parts += "secondary"
                    if (track.markDefault && options.format.isBlurayFamily) parts += "default"
                }
                TrackType.SUBTITLE -> {
                    val vw = track.subVideoWidth.trim()
                    val vh = track.subVideoHeight.trim()
                    if (vw.isNotEmpty()) parts += "video-width=$vw"
                    if (vh.isNotEmpty()) parts += "video-height=$vh"
                    if (track.markDefault && options.format.isBlurayFamily) parts += "default=all"
                }
                TrackType.UNKNOWN -> Unit
            }

            sb.appendLine(parts.joinToString(", "))
        }
        return sb.toString().trimEnd() + "\n"
    }

    fun validate(
        tracks: List<MediaTrack>,
        options: MuxOptions,
        supportsSrtRendering: Boolean
    ): ValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val enabled = tracks.filter { it.enabled && it.detected }
        if (enabled.isEmpty()) {
            errors += "No detected tracks are selected for muxing."
        }

        if (options.vbr && options.cbr) {
            errors += "--vbr and --cbr cannot be used together."
        }

        val bitrate = options.bitrateKbps.trim()
        if (bitrate.isNotEmpty()) {
            val parsed = bitrate.toIntOrNull()
            if (parsed == null || parsed <= 0) {
                errors += "Bitrate '$bitrate' must be a positive integer (kbps)."
            }
        }

        val vbvLen = options.vbvLenMs.trim()
        if (vbvLen.isNotEmpty()) {
            val parsed = vbvLen.toIntOrNull()
            if (parsed == null || parsed <= 0) {
                errors += "VBV buffer length '$vbvLen' must be a positive integer (ms)."
            }
        }

        val splitDur = options.splitDurationSec.trim()
        if (splitDur.isNotEmpty()) {
            val parsed = splitDur.toIntOrNull()
            if (parsed == null || parsed <= 0) {
                errors += "Split duration '$splitDur' must be a positive integer (seconds)."
            }
        }

        if (options.format.isBlurayFamily) {
            val autoChap = options.autoChaptersMin.trim()
            if (autoChap.isNotEmpty()) {
                val parsed = autoChap.toIntOrNull()
                if (parsed == null || parsed <= 0) {
                    errors += "Auto chapters interval '$autoChap' must be a positive integer (minutes)."
                }
            }

            val customChap = options.customChapters.trim()
            if (customChap.isNotEmpty()) {
                val items = customChap.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                if (items.isEmpty() || items.any { !VALID_CHAPTER_TIME_REGEX.matches(it) }) {
                    errors += "Invalid custom chapters '$customChap'. Use hh:mm:ss or hh:mm:ss.zzz separated by ';'."
                }
            }

            val mplsOffset = options.mplsOffset.trim()
            if (mplsOffset.isNotEmpty()) {
                val parsed = mplsOffset.toIntOrNull()
                if (parsed == null || parsed !in 0..1999) {
                    errors += "MPLS offset '$mplsOffset' must be an integer between 0 and 1999."
                }
            }

            val m2tsOffset = options.m2tsOffset.trim()
            if (m2tsOffset.isNotEmpty()) {
                val parsed = m2tsOffset.toIntOrNull()
                if (parsed == null || parsed !in 0..99999) {
                    errors += "M2TS offset '$m2tsOffset' must be an integer between 0 and 99999."
                }
            }

            val blankOffset = options.blankOffset.trim()
            if (blankOffset.isNotEmpty()) {
                val parsed = blankOffset.toIntOrNull()
                if (parsed == null || parsed !in 0..1999) {
                    errors += "Blank playlist offset '$blankOffset' must be an integer between 0 and 1999."
                }
            }
        }

        val cutStart = options.cutStart.trim()
        if (cutStart.isNotEmpty() && !VALID_TIME_UNIT_REGEX.matches(cutStart)) {
            errors += "Invalid cut-start value '$cutStart'. Use a number followed by ms, s, or min (e.g. 10s)."
        }

        val cutEnd = options.cutEnd.trim()
        if (cutEnd.isNotEmpty() && !VALID_TIME_UNIT_REGEX.matches(cutEnd)) {
            errors += "Invalid cut-end value '$cutEnd'. Use a number followed by ms, s, or min (e.g. 2min)."
        }

        val splitSize = options.splitSize.trim()
        if (splitSize.isNotEmpty() && !VALID_SPLIT_SIZE_REGEX.matches(splitSize)) {
            errors += "Invalid split-size '$splitSize'. Accepted units: KB, KiB, MB, MiB, GB, GiB."
        }

        val hasMvc = enabled.any { it.codecId == "V_MPEG4/ISO/MVC" }
        val hasAvc = enabled.any { it.codecId == "V_MPEG4/ISO/AVC" }
        if (hasMvc && !hasAvc) {
            errors += "MVC dependent view track requires an AVC base view track."
        }

        val defaultCountsByType = enabled
            .filter { it.markDefault && options.format.isBlurayFamily }
            .groupingBy { it.type }
            .eachCount()
        defaultCountsByType.forEach { (type, count) ->
            if (count > 1) {
                warnings += "Multiple $type tracks are marked as default; players may pick the first one."
            }
        }

        for (track in enabled) {
            val lang = track.lang.trim()
            if (lang.isNotEmpty() && !VALID_LANG_REGEX.matches(lang)) {
                errors += "Track ${track.trackId}: language code '$lang' must be exactly 3 letters (e.g. eng)."
            }
            if (track.isSrt && !supportsSrtRendering) {
                errors += "Track ${track.trackId} (SRT): text-to-PGS rendering requires FreeType2, which is not linked in this Android build."
            }
            if (options.format.isBlurayFamily && track.codecId == "A_AAC") {
                warnings += "AAC audio is not standard for Blu-ray Discs; standalone BD players may refuse playback."
            }
            if (options.format.isBlurayFamily && track.codecId == "A_MLP") {
                warnings += "MLP audio without AC3 core is not standard for Blu-ray Discs."
            }
        }

        return ValidationResult(
            valid = errors.isEmpty(),
            errors = errors,
            warnings = warnings
        )
    }

    /**
     * Performs structural validation on user-edited raw .meta text before applying or running.
     */
    fun validateRawMeta(metaText: String, supportsSrtRendering: Boolean): ValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val lines = metaText.lines().map { it.trim() }.filter { it.isNotEmpty() }

        if (lines.isEmpty()) {
            return ValidationResult(valid = false, errors = listOf("META content is empty."))
        }
        val header = lines.first()
        if (!header.startsWith("MUXOPT")) {
            errors += "First non-empty line must begin with MUXOPT."
        } else if (header.contains("--vbr") && header.contains("--cbr")) {
            errors += "--vbr and --cbr cannot be used together in MUXOPT."
        }

        val trackLines = lines.drop(1)
        if (trackLines.isEmpty()) {
            errors += "At least one track line must follow MUXOPT."
        }
        trackLines.forEachIndexed { idx, line ->
            val lineNum = idx + 2
            val commaIdx = line.indexOf(',')
            if (commaIdx <= 0) {
                errors += "Line $lineNum: expected '<CODEC_ID>, \"<path>\", ...'."
            } else {
                val codec = line.substring(0, commaIdx).trim()
                if (!codec.startsWith("V_") && !codec.startsWith("A_") && !codec.startsWith("S_")) {
                    warnings += "Line $lineNum: unrecognized codec prefix '$codec'."
                }
                if (codec == "S_TEXT/UTF8" && !supportsSrtRendering) {
                    errors += "Line $lineNum: SRT text-to-PGS rendering requires FreeType2 (not linked in this build)."
                }
            }
        }

        return ValidationResult(
            valid = errors.isEmpty(),
            errors = errors,
            warnings = warnings
        )
    }

    fun quoteIfNeeded(path: String): String {
        val escaped = path.replace("\"", "")
        return "\"$escaped\""
    }
}
