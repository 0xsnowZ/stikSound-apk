package app.stiksound.core.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundRemovalEngineTest {

    @Test
    fun borderCutoutRemovesSolidBackdropAndPreservesInterior() {
        val w = 32
        val h = 32
        val bg = 0xFFE8EEF5.toInt()
        val suit = 0xFF1F242D.toInt()
        val shirt = 0xFFECEFF4.toInt()
        val pixels = IntArray(w * h) { bg }

        // Draw foreground person-like rectangle with light shirt inside dark suit
        for (y in 8 until 30) {
            for (x in 10 until 22) {
                pixels[y * w + x] = if (x in 14..17 && y in 12..22) shirt else suit
            }
        }

        val mask = BackgroundRemovalEngine.extractBorderConnectedMask(pixels, w, h)
        assertNotNull("Expected valid border flood-fill mask", mask)
        mask!!

        // Corner background must be 0f transparent
        assertTrue(mask[0] == 0f)
        // Dark outer suit AND light interior shirt (isolated from outer edge) must remain foreground (1f)
        assertTrue(mask[16 * w + 11] == 1f)
        assertTrue(mask[16 * w + 15] == 1f)
    }

    @Test
    fun meaningfulCoverageRejectsEmptyAndFullMasks() {
        assertFalse(BackgroundRemovalEngine.hasMeaningfulCoverage(FloatArray(100) { 0f }, 0.03f, 0.95f))
        assertFalse(BackgroundRemovalEngine.hasMeaningfulCoverage(FloatArray(100) { 1f }, 0.03f, 0.95f))
        val valid = FloatArray(100) { i -> if (i < 40) 1f else 0f }
        assertTrue(BackgroundRemovalEngine.hasMeaningfulCoverage(valid, 0.03f, 0.95f))
        assertNull(BackgroundRemovalEngine.extractBorderConnectedMask(IntArray(4), 2, 2))
    }
}
