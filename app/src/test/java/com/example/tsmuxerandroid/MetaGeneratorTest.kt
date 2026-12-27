package com.example.tsmuxerandroid

import com.example.tsmuxerandroid.model.MediaTrack
import com.example.tsmuxerandroid.model.MetaGenerator
import com.example.tsmuxerandroid.model.MuxOptions
import com.example.tsmuxerandroid.model.MuxPreset
import com.example.tsmuxerandroid.model.OutputFormat
import com.example.tsmuxerandroid.model.TrackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetaGeneratorTest {

    private fun sampleVideoTrack(
        fpsOverride: String = "",
        level: String = "",
        insertSei: Boolean = true,
        contSps: Boolean = true
    ) = MediaTrack(
        sourceFileId = "f1",
        sourceDisplayName = "My Movie (日本語).mkv",
        sourceUriString = "content://provider/1",
        trackId = 1,
        detected = true,
        codecId = "V_MPEG4/ISO/AVC",
        displayName = "H.264",
        description = "Profile: High@4.1 Resolution: 1920:1080p",
        type = TrackType.VIDEO,
        detectedLang = "und",
        detectedDelayMs = 0,
        fpsOverride = fpsOverride,
        h264LevelOverride = level,
        insertSei = insertSei,
        contSps = contSps
    )

    private fun sampleAudioTrack(
        codecId: String = "A_DTS",
        lang: String = "eng",
        timeshiftMs: Int = -150,
        downToDts: Boolean = false,
        downToAc3: Boolean = false
    ) = MediaTrack(
        sourceFileId = "f1",
        sourceDisplayName = "My Movie (日本語).mkv",
        sourceUriString = "content://provider/1",
        trackId = 2,
        detected = true,
        codecId = codecId,
        displayName = if (codecId == "A_DTS") "DTS-HD" else "AC3/TrueHD",
        description = "48KHz 5.1",
        type = TrackType.AUDIO,
        detectedLang = lang,
        detectedDelayMs = 0,
        lang = lang,
        timeshiftMs = timeshiftMs,
        downToDts = downToDts,
        downToAc3 = downToAc3
    )

    @Test
    fun generatesValidTsMetaWithUnicodeQuotedPathsAndOptions() {
        val meta = MetaGenerator.generate(
            tracks = listOf(
                sampleVideoTrack(fpsOverride = "23.976", level = "4.1"),
                sampleAudioTrack(downToDts = true)
            ),
            options = MuxOptions(
                format = OutputFormat.TS,
                vbr = true,
                cbr = false,
                cutStart = "10s",
                splitSize = "4GiB"
            ),
            pathResolver = { "androidfd://42/${it.sourceDisplayName}" }
        )

        val lines = meta.trimEnd().lines()
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("MUXOPT"))
        assertTrue(lines[0].contains("--vbr"))
        assertTrue(lines[0].contains("--cut-start=10s"))
        assertTrue(lines[0].contains("--split-size=4GiB"))
        assertTrue(lines[1].contains("V_MPEG4/ISO/AVC, \"androidfd://42/My Movie (日本語).mkv\""))
        assertTrue(lines[1].contains("fps=23.976"))
        assertTrue(lines[1].contains("level=4.1"))
        assertTrue(lines[1].contains("insertSEI"))
        assertTrue(lines[1].contains("contSPS"))
        assertTrue(lines[2].contains("A_DTS, \"androidfd://42/My Movie (日本語).mkv\""))
        assertTrue(lines[2].contains("lang=eng"))
        assertTrue(lines[2].contains("timeshift=-150ms"))
        assertTrue(lines[2].contains("down-to-dts"))
    }

    @Test
    fun generatesBlurayMetaWithChaptersAndOffsets() {
        val opt = MetaGenerator.buildMuxOptLine(
            MuxOptions(
                format = OutputFormat.BLURAY,
                blurayV3 = true,
                autoChaptersMin = "5",
                mplsOffset = "10",
                m2tsOffset = "20",
                insertBlankPl = true
            )
        )
        assertTrue(opt.contains("--blu-ray-v3"))
        assertTrue(opt.contains("--auto-chapters=5"))
        assertTrue(opt.contains("--mplsOffset=10"))
        assertTrue(opt.contains("--m2tsOffset=20"))
        assertTrue(opt.contains("--insertBlankPL"))
    }

    @Test
    fun rejectsSrtWhenFreeTypeUnavailable() {
        val srt = MediaTrack(
            sourceFileId = "f2",
            sourceDisplayName = "subs.srt",
            sourceUriString = "content://provider/2",
            trackId = 0,
            detected = true,
            codecId = "S_TEXT/UTF8",
            displayName = "SRT",
            description = "Text subtitles",
            type = TrackType.SUBTITLE,
            detectedLang = "eng",
            detectedDelayMs = 0,
            lang = "eng"
        )
        val result = MetaGenerator.validate(listOf(srt), MuxOptions(), supportsSrtRendering = false)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("FreeType2") })
    }

    @Test
    fun validatesInvalidCutAndLangAndVbrCbrConflict() {
        val badAudio = sampleAudioTrack(lang = "english")
        val res = MetaGenerator.validate(
            tracks = listOf(badAudio),
            options = MuxOptions(vbr = true, cbr = true, cutStart = "10xyz", splitSize = "999TB"),
            supportsSrtRendering = false
        )
        assertFalse(res.valid)
        assertEquals(4, res.errors.size)
    }

    @Test
    fun warnsOnAacInBlurayOutput() {
        val aac = sampleAudioTrack(codecId = "A_AAC", lang = "eng")
        val res = MetaGenerator.validate(
            tracks = listOf(sampleVideoTrack(), aac),
            options = MuxOptions(format = OutputFormat.BLURAY),
            supportsSrtRendering = false
        )
        assertTrue(res.valid)
        assertTrue(res.warnings.any { it.contains("AAC") })
    }

    @Test
    fun emitsCustomChaptersBlankOffsetAndQuotedDiskLabel() {
        val opt = MetaGenerator.buildMuxOptLine(
            MuxOptions(
                format = OutputFormat.BLURAY,
                customChapters = "00:00:00;00:05:30.500",
                blankOffset = "15",
                isoDiskLabel = "My Movie Disc"
            )
        )
        assertTrue(opt.contains("--custom-chapters=00:00:00;00:05:30.500"))
        assertTrue(opt.contains("--blankOffset=15"))
        assertTrue(opt.contains("--label=\"My Movie Disc\""))
    }

    @Test
    fun validatesOffsetBitrateVbvAndChapterBounds() {
        val res = MetaGenerator.validate(
            tracks = listOf(sampleVideoTrack()),
            options = MuxOptions(
                format = OutputFormat.BLURAY,
                bitrateKbps = "0",
                vbvLenMs = "-10",
                splitDurationSec = "abc",
                autoChaptersMin = "0",
                customChapters = "not-a-time",
                mplsOffset = "2500",
                m2tsOffset = "100000",
                blankOffset = "-1"
            ),
            supportsSrtRendering = false
        )
        assertFalse(res.valid)
        assertEquals(8, res.errors.size)
    }

    @Test
    fun presetProfilesConfigureExpectedFlags() {
        val uhd = MuxPreset.BLURAY_V3_UHD.applyTo(MuxOptions())
        assertEquals(OutputFormat.BLURAY, uhd.format)
        assertTrue(uhd.blurayV3)
        assertTrue(uhd.noPcrOnVideoPid)
        assertEquals("5", uhd.autoChaptersMin)

        val demux = MuxPreset.DEMUX_ELEMENTARY.applyTo(uhd)
        assertEquals(OutputFormat.DEMUX, demux.format)
        assertFalse(demux.blurayV3)
    }

    @Test
    fun validatesRawMetaHeaderTracksAndSrtRestriction() {
        val badHeader = MetaGenerator.validateRawMeta("V_MPEG4/ISO/AVC, \"test.264\"", supportsSrtRendering = false)
        assertFalse(badHeader.valid)

        val srtMeta = """
            MUXOPT --vbr
            S_TEXT/UTF8, "subs.srt", lang=eng
        """.trimIndent()
        val srtCheck = MetaGenerator.validateRawMeta(srtMeta, supportsSrtRendering = false)
        assertFalse(srtCheck.valid)
        assertTrue(srtCheck.errors.any { it.contains("FreeType2") })

        val validMeta = """
            MUXOPT --no-pcr-on-video-pid --vbr
            V_MPEG4/ISO/AVC, "movie.mkv", track=1, insertSEI, contSPS
            A_AC3, "movie.mkv", track=2, lang=eng
        """.trimIndent()
        val okCheck = MetaGenerator.validateRawMeta(validMeta, supportsSrtRendering = false)
        assertTrue(okCheck.valid)
        assertTrue(okCheck.errors.isEmpty())
    }
}
