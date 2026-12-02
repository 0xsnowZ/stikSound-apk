package app.stiksound.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainTest {
    @Test
    fun `computeSquareCrop matches StikSound 1-1 framing and zoom math`() {
        val rect = computeSquareCrop(1080, 1920, cropX = 0.5f, cropY = 0.5f, cropZoom = 1.0f, forceExact512 = true)
        assertEquals(0, rect.srcX)
        assertEquals(420, rect.srcY)
        assertEquals(1080, rect.cropSide)
        assertEquals(512, rect.outputSize)

        val zoomed = computeSquareCrop(1080, 1920, cropX = 0.25f, cropY = 0.75f, cropZoom = 2.0f, forceExact512 = false)
        assertEquals(540, zoomed.cropSide)
        assertEquals(512, zoomed.outputSize)
        assertEquals(135, zoomed.srcX)
        assertEquals(1035, zoomed.srcY)

        val small = computeSquareCrop(251, 300, cropX = 0.5f, cropY = 0.5f, cropZoom = 1.0f, forceExact512 = false)
        assertEquals(250, small.outputSize) // even alignment
    }

    @Test
    fun `audio trim validates bounds and clamps NaN volume`() {
        val def = defaultTrimForDuration(30_000)
        assertEquals(0, def.startMs)
        assertEquals(10_000, def.endMs)

        val slid = slideTrimWindow(28_000, 5_000, 30_000, 5_000)
        assertEquals(25_000 to 30_000, slid)

        validateAudioTrim(AudioTrimRange(0, 5_000, 1f), totalDurationMs = 15_000, maxAudioMs = 5_000)

        assertThrows(StikSoundException::class.java) {
            validateAudioTrim(AudioTrimRange(0, 6_000, 1f), totalDurationMs = 15_000, maxAudioMs = 5_000)
        }

        assertEquals(1f, clampVolume(Float.NaN))
        assertEquals(0f, clampVolume(-0.4f))
        assertEquals(1f, clampVolume(1.5f))
    }

    @Test
    fun `schema validator enforces zip safety and v2 video bounds`() {
        SchemaValidator.assertSafeZipEntryPath("manifest.json")
        SchemaValidator.assertSafeZipEntryPath("sticker.webp")
        SchemaValidator.assertSafeZipEntryPath("sound.ogg")
        SchemaValidator.assertSafeZipEntryPath("assets/stk_001.png")

        listOf("../secret", "assets/.", "assets/..", "C:\\foo", "other/file.txt").forEach { bad ->
            assertThrows(StikSoundException::class.java) {
                SchemaValidator.assertSafeZipEntryPath(bad)
            }
        }

        val validManifest = ProjectManifest(
            schema_version = "2.0",
            project = ProjectInfo("prj_1234", "Test Sticker", "2026-12-02T00:00:00Z", "2026-12-02T00:00:00Z"),
            stickers = listOf(
                StickerAsset(
                    id = "stk_1234",
                    file = "assets/stk_1234.mp4",
                    source_name = "clip.mp4",
                    format = StickerFormat.MP4,
                    width = 1080,
                    height = 1920,
                    has_alpha = false,
                    animated = true,
                    duration_ms = 180_000,
                    audio_mode = AudioMode.NONE,
                    has_original_audio = false,
                    edit = StickerEdit(crop_zoom = 1.5f, video_start_ms = 170_000, video_end_ms = 180_000),
                ),
            ),
            export = ExportTargetConfig(profile = ExportProfileId.ANIMATED_WEBP),
        )
        val parsed = SchemaValidator.validateManifest(validManifest)
        assertTrue(parsed.stickers.size == 1)

        val badClipSpan = validManifest.copy(
            stickers = listOf(
                validManifest.stickers.first().copy(
                    edit = StickerEdit(video_start_ms = 0, video_end_ms = 15_000),
                ),
            ),
        )
        assertThrows(StikSoundException::class.java) {
            SchemaValidator.validateManifest(badClipSpan)
        }
    }

    @Test
    fun `sanitizeExportName normalizes filenames safely`() {
        assertEquals("mi-sticker-2", sanitizeExportName("  Mi Sticker 2!! "))
        assertEquals("stiksound", sanitizeExportName("...///"))
    }
}
