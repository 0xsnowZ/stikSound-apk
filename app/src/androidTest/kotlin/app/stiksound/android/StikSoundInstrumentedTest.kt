package app.stiksound.android

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stiksound.core.domain.AudioFormat
import app.stiksound.core.domain.StickerFormat
import app.stiksound.core.rustbridge.RustMediaBridge
import app.stiksound.core.rustbridge.ZipEntryData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class StikSoundInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun editorLaunchRendersCoreControlsAndDurationToggle() {
        composeRule.onNodeWithText("5s").assertIsDisplayed()
        composeRule.onNodeWithText("10s").assertIsDisplayed()
        composeRule.onNodeWithText("Audio").assertIsDisplayed()

        composeRule.onNodeWithText("5s").performClick()
        composeRule.onNodeWithText("10s").performClick()
    }

    @Test
    fun rustNativeJniBridgeProcessesImageAudioAndProjectZipOnDevice() {
        // 1. Image probe, 1:1 crop & composite, static WebP <100KB encode & validation
        val bmp = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.argb(180, 0, 200, 120))
        }
        val pngOut = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
        bmp.recycle()
        val pngBytes = pngOut.toByteArray()

        val probe = RustMediaBridge.probeImage(pngBytes)
        assertEquals(StickerFormat.PNG, probe.format)
        assertEquals(128, probe.width)
        assertEquals(64, probe.height)
        assertTrue(probe.hasAlpha)

        val rgba = RustMediaBridge.renderCroppedStickerRgba(
            bytes = pngBytes,
            cropX = 0.5f,
            cropY = 0.5f,
            cropZoom = 1.0f,
            forceExact512 = true,
            matteHex = "#FFFFFF",
        )
        assertEquals(512, rgba.width)
        assertEquals(512, rgba.height)

        val webp = RustMediaBridge.encodeStaticWebpUnder100Kb(rgba)
        val validated = RustMediaBridge.validateWhatsappWebp(webp, requireAnimated = false)
        assertEquals(512, validated.width.toInt())
        assertEquals(512, validated.height.toInt())
        assertTrue(validated.byteLen.toInt() in 1..102_400)

        // 2. Audio probe & synced WAV render
        val wav = buildTestPcmWav(durationMs = 400)
        assertEquals(AudioFormat.WAV, RustMediaBridge.sniffAudioFormat(wav))
        val audioProbe = RustMediaBridge.probeAudio(wav)
        assertEquals(AudioFormat.WAV, audioProbe.probe.format)
        assertTrue(audioProbe.probe.durationMs in 390..410)
        assertEquals(1024, audioProbe.peaks.buckets)
        val renderedWav = RustMediaBridge.renderSyncedWav(
            bytes = wav,
            startMs = 0,
            endMs = 400,
            volume = 1.0f,
            audioOffsetMs = 0,
            targetDurationMs = 500,
        )
        assertTrue(renderedWav.size > 44)

        // 3. Project ZIP write + read roundtrip
        val zipBytes = RustMediaBridge.writeZipEntries(
            listOf(
                ZipEntryData("manifest.json", """{"schema_version":"2.0"}""".toByteArray()),
                ZipEntryData("assets/stk_1.webp", webp),
            ),
        )
        val entries = RustMediaBridge.readZipEntries(zipBytes).associate { it.path to it.bytes }
        assertArrayEquals(webp, entries["assets/stk_1.webp"])
    }

    private fun buildTestPcmWav(durationMs: Int): ByteArray {
        val sampleRate = 48_000
        val samples = (sampleRate * durationMs) / 1000
        val dataSize = samples * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(1)
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataSize)
        for (i in 0 until samples) {
            buf.putShort((if ((i / 50) % 2 == 0) 6000 else -6000).toShort())
        }
        return buf.array()
    }
}
