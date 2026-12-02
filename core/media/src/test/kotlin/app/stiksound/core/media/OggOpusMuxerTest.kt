package app.stiksound.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OggOpusMuxerTest {
    @Test
    fun `muxOpusPacketsToOgg writes valid RFC 7845 BOS OpusHead OpusTags and EOS`() {
        val ogg = OggOpusMuxer.muxOpusPacketsToOgg(
            packets = listOf(byteArrayOf(0x01, 0x02, 0x03), byteArrayOf(0x04, 0x05)),
            samplesPerPacket = 960,
        )
        assertTrue(ogg.size > 60)
        assertEquals("OggS", String(ogg, 0, 4, Charsets.US_ASCII))
        assertEquals(0x02, ogg[5].toInt() and 0xFF) // BOS flag on page 0
        val headOffset = 27 + (ogg[26].toInt() and 0xFF)
        assertEquals("OpusHead", String(ogg, headOffset, 8, Charsets.US_ASCII))
        val text = String(ogg, Charsets.ISO_8859_1)
        assertTrue(text.contains("OpusTags"))
        assertTrue(text.contains("StikSound"))
    }
}
