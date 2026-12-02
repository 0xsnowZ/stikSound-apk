package app.stiksound.core.media

import android.media.MediaCodec
import android.media.MediaFormat
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Encodes 48 kHz mono 16-bit PCM into an RFC 7845 Ogg Opus stream (64 kbps)
 * matching `@stiksound/media-web`'s `ogg-opus-muxer.ts`.
 */
object OggOpusMuxer {
    private val crcTable: IntArray = IntArray(256).apply {
        val poly = 0x04C11DB7
        for (i in 0 until 256) {
            var r = i shl 24
            repeat(8) {
                r = if ((r and Int.MIN_VALUE) != 0) (r shl 1) xor poly else (r shl 1)
            }
            this[i] = r
        }
    }

    internal fun oggCrc32(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            val idx = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor crcTable[idx]
        }
        return crc
    }

    private fun writeOggPage(
        out: ByteArrayOutputStream,
        headerType: Int,
        granulePos: Long,
        serialNo: Int,
        seqNo: Int,
        segments: List<ByteArray>,
    ) {
        val lacing = ByteArrayOutputStream()
        var totalPayload = 0
        for (seg in segments) {
            var remaining = seg.size
            while (remaining >= 255) {
                lacing.write(255)
                remaining -= 255
            }
            lacing.write(remaining)
            totalPayload += seg.size
        }
        val lacingBytes = lacing.toByteArray()
        val page = ByteArray(27 + lacingBytes.size + totalPayload)
        val buf = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OggS".toByteArray(Charsets.US_ASCII))
        buf.put(0) // version
        buf.put(headerType.toByte())
        buf.putLong(granulePos)
        buf.putInt(serialNo)
        buf.putInt(seqNo)
        buf.putInt(0) // CRC placeholder
        buf.put(lacingBytes.size.toByte())
        buf.put(lacingBytes)
        for (seg in segments) {
            buf.put(seg)
        }
        val crc = oggCrc32(page)
        ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN).putInt(22, crc)
        out.write(page)
    }

    internal fun opusHead(channels: Int = 1, sampleRate: Int = 48_000, preSkip: Int = 312): ByteArray {
        val out = ByteArray(19)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OpusHead".toByteArray(Charsets.US_ASCII))
        buf.put(1) // version
        buf.put(channels.toByte())
        buf.putShort(preSkip.toShort())
        buf.putInt(sampleRate)
        buf.putShort(0) // output gain
        buf.put(0) // channel mapping family
        return out
    }

    internal fun opusTags(vendor: String = "StikSound"): ByteArray {
        val vBytes = vendor.toByteArray(Charsets.UTF_8)
        val out = ByteArray(8 + 4 + vBytes.size + 4)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OpusTags".toByteArray(Charsets.US_ASCII))
        buf.putInt(vBytes.size)
        buf.put(vBytes)
        buf.putInt(0)
        return out
    }

    fun muxOpusPacketsToOgg(packets: List<ByteArray>, samplesPerPacket: Int = 960): ByteArray {
        val out = ByteArrayOutputStream()
        val serial = 0x53746B53 // "StkS"
        var seq = 0

        writeOggPage(out, headerType = 0x02, granulePos = 0L, serialNo = serial, seqNo = seq++, segments = listOf(opusHead()))
        if (packets.isEmpty()) {
            writeOggPage(out, headerType = 0x04, granulePos = 0L, serialNo = serial, seqNo = seq, segments = listOf(opusTags()))
            return out.toByteArray()
        }
        writeOggPage(out, headerType = 0x00, granulePos = 0L, serialNo = serial, seqNo = seq++, segments = listOf(opusTags()))

        var granule = 0L
        var batch = ArrayList<ByteArray>()
        var batchLacing = 0

        for (i in packets.indices) {
            val pkt = packets[i]
            val pktLacing = (pkt.size / 255) + 1
            if (batch.isNotEmpty() && batchLacing + pktLacing > 255) {
                writeOggPage(out, headerType = 0x00, granulePos = granule, serialNo = serial, seqNo = seq++, segments = batch)
                batch = ArrayList()
                batchLacing = 0
            }
            granule += samplesPerPacket
            batch.add(pkt)
            batchLacing += pktLacing

            if (i == packets.lastIndex) {
                writeOggPage(out, headerType = 0x04, granulePos = granule, serialNo = serial, seqNo = seq++, segments = batch)
            }
        }
        return out.toByteArray()
    }

    fun encodePcmS16LeToOggOpus(pcmS16Le: ByteArray): ByteArray {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, Limits.OPUS_SAMPLE_RATE, Limits.OPUS_CHANNELS).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, Limits.OPUS_BITRATE_BPS)
        }
        val codec = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        } catch (e: Exception) {
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_CODEC, "Opus encoder unavailable on this device.", cause = e)
        }

        val packets = ArrayList<ByteArray>()
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val frameBytes = 960 * 2 // 20 ms @ 48kHz mono s16le
            var offset = 0
            var inputDone = false
            var outputDone = false
            var ptsUs = 0L
            val info = MediaCodec.BufferInfo()

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (offset >= pcmS16Le.size) {
                            codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val chunk = minOf(frameBytes, pcmS16Le.size - offset)
                            inBuf.put(pcmS16Le, offset, chunk)
                            if (chunk < frameBytes) {
                                inBuf.put(ByteArray(frameBytes - chunk))
                            }
                            codec.queueInputBuffer(inIdx, 0, frameBytes, ptsUs, 0)
                            offset += chunk
                            ptsUs += 20_000L
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)!!
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!isConfig && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val raw = ByteArray(info.size)
                        outBuf.get(raw)
                        packets.add(raw)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
        return muxOpusPacketsToOgg(packets, samplesPerPacket = 960)
    }
}
