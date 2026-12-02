package app.stiksound.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.rustbridge.TimedRgbaFrame
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Hardware-backed MediaCodec + MediaMuxer encoder turning a static 1:1 RGBA sticker
 * or decoded GIF loop plus synced 48 kHz mono WAV audio into a fast-start H.264/AAC MP4.
 */
object StillOrGifToMp4Encoder {
    fun encodeFramesWithWavToMp4(
        frames: List<TimedRgbaFrame>,
        width: Int,
        height: Int,
        wavBytes: ByteArray?,
        targetDurationMs: Int,
        outputFile: File,
    ) {
        if (frames.isEmpty()) {
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_IMAGE, "No frames to encode.")
        }
        val evenW = (width - (width % 2)).coerceIn(2, Limits.STICKER_DIMENSION_PX)
        val evenH = (height - (height % 2)).coerceIn(2, Limits.STICKER_DIMENSION_PX)

        val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, evenW, evenH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 24)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val audioEncoder = if (wavBytes != null) {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        } else {
            null
        }
        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        var inputSurface: android.view.Surface? = null
        try {
            videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = videoEncoder.createInputSurface()
            videoEncoder.start()

            if (audioEncoder != null) {
                val audioFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    Limits.OPUS_SAMPLE_RATE,
                    Limits.OPUS_CHANNELS,
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                }
                audioEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                audioEncoder.start()
            }

            var videoTrackIndex = -1
            var audioTrackIndex = -1
            var muxerStarted = false

            fun maybeStartMuxer() {
                if (!muxerStarted && videoTrackIndex >= 0 && (audioEncoder == null || audioTrackIndex >= 0)) {
                    muxer.start()
                    muxerStarted = true
                }
            }

            // First encode audio to memory buffers or interleave with video once both formats arrive.
            // To avoid MediaMuxer track-start deadlock, step video & audio concurrently.
            val pcmData = wavBytes?.let { extractWavPcm(it) } ?: ByteArray(0)
            var audioOffset = 0
            var audioPtsUs = 0L
            var audioInDone = audioEncoder == null
            var audioOutDone = audioEncoder == null

            // Prepare frame schedule at 24 fps across targetDurationMs
            val stepUs = 41_667L
            val totalUs = targetDurationMs.toLong() * 1000L
            var currentFrameIdx = 0
            var frameSwitchAtUs = frames[0].durationMs.toLong() * 1000L
            var currentBitmap = rgbaToBitmap(frames[0].rgba, width, height)
            var videoPtsUs = 0L
            var videoInDone = false
            var videoOutDone = false

            val vInfo = MediaCodec.BufferInfo()
            val aInfo = MediaCodec.BufferInfo()
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val pendingVideoSamples = ArrayList<Pair<ByteArray, MediaCodec.BufferInfo>>()
            val pendingAudioSamples = ArrayList<Pair<ByteArray, MediaCodec.BufferInfo>>()

            while (!videoOutDone || !audioOutDone) {
                if (!videoInDone) {
                    if (videoPtsUs >= totalUs) {
                        videoEncoder.signalEndOfInputStream()
                        videoInDone = true
                    } else {
                        while (frames.size > 1 && videoPtsUs >= frameSwitchAtUs) {
                            currentFrameIdx = (currentFrameIdx + 1) % frames.size
                            frameSwitchAtUs += frames[currentFrameIdx].durationMs.toLong().coerceAtLeast(8L) * 1000L
                            currentBitmap.recycle()
                            currentBitmap = rgbaToBitmap(frames[currentFrameIdx].rgba, width, height)
                        }
                        val canvas: Canvas = inputSurface.lockCanvas(null)
                        try {
                            canvas.drawBitmap(currentBitmap, 0f, 0f, paint)
                        } finally {
                            inputSurface.unlockCanvasAndPost(canvas)
                        }
                        videoPtsUs += stepUs
                    }
                }

                // Drain video encoder
                while (true) {
                    val vIdx = videoEncoder.dequeueOutputBuffer(vInfo, if (videoInDone) 5_000L else 0L)
                    if (vIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        videoTrackIndex = muxer.addTrack(videoEncoder.outputFormat)
                        maybeStartMuxer()
                    } else if (vIdx >= 0) {
                        val buf = videoEncoder.getOutputBuffer(vIdx)!!
                        val isCfg = (vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (!isCfg && vInfo.size > 0) {
                            buf.position(vInfo.offset)
                            buf.limit(vInfo.offset + vInfo.size)
                            val copyInfo = MediaCodec.BufferInfo().apply {
                                set(0, vInfo.size, videoPtsUs.coerceAtMost(vInfo.presentationTimeUs), vInfo.flags)
                            }
                            if (muxerStarted) {
                                muxer.writeSampleData(videoTrackIndex, buf, vInfo)
                            } else {
                                val bytes = ByteArray(vInfo.size)
                                buf.get(bytes)
                                pendingVideoSamples.add(bytes to copyInfo)
                            }
                        }
                        videoEncoder.releaseOutputBuffer(vIdx, false)
                        if ((vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            videoOutDone = true
                            break
                        }
                    } else {
                        break
                    }
                }

                // Feed and drain audio encoder
                if (audioEncoder != null && !audioOutDone) {
                    if (!audioInDone) {
                        val inIdx = audioEncoder.dequeueInputBuffer(0L)
                        if (inIdx >= 0) {
                            val inBuf = audioEncoder.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            if (audioOffset >= pcmData.size) {
                                audioEncoder.queueInputBuffer(inIdx, 0, 0, audioPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                audioInDone = true
                            } else {
                                val chunk = minOf(inBuf.remaining(), pcmData.size - audioOffset, 4096)
                                inBuf.put(pcmData, audioOffset, chunk)
                                audioEncoder.queueInputBuffer(inIdx, 0, chunk, audioPtsUs, 0)
                                audioOffset += chunk
                                audioPtsUs += (chunk.toLong() / 2L * 1_000_000L) / Limits.OPUS_SAMPLE_RATE
                            }
                        }
                    }
                    while (true) {
                        val aIdx = audioEncoder.dequeueOutputBuffer(aInfo, 0L)
                        if (aIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            audioTrackIndex = muxer.addTrack(audioEncoder.outputFormat)
                            maybeStartMuxer()
                            if (muxerStarted) {
                                for ((b, inf) in pendingVideoSamples) {
                                    muxer.writeSampleData(videoTrackIndex, ByteBuffer.wrap(b), inf)
                                }
                                pendingVideoSamples.clear()
                                for ((b, inf) in pendingAudioSamples) {
                                    muxer.writeSampleData(audioTrackIndex, ByteBuffer.wrap(b), inf)
                                }
                                pendingAudioSamples.clear()
                            }
                        } else if (aIdx >= 0) {
                            val buf = audioEncoder.getOutputBuffer(aIdx)!!
                            val isCfg = (aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (!isCfg && aInfo.size > 0) {
                                buf.position(aInfo.offset)
                                buf.limit(aInfo.offset + aInfo.size)
                                if (muxerStarted) {
                                    muxer.writeSampleData(audioTrackIndex, buf, aInfo)
                                } else {
                                    val bytes = ByteArray(aInfo.size)
                                    buf.get(bytes)
                                    val copyInfo = MediaCodec.BufferInfo().apply {
                                        set(0, aInfo.size, aInfo.presentationTimeUs, aInfo.flags)
                                    }
                                    pendingAudioSamples.add(bytes to copyInfo)
                                }
                            }
                            audioEncoder.releaseOutputBuffer(aIdx, false)
                            if ((aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                audioOutDone = true
                                break
                            }
                        } else {
                            break
                        }
                    }
                } else if (muxerStarted && pendingVideoSamples.isNotEmpty()) {
                    for ((b, inf) in pendingVideoSamples) {
                        muxer.writeSampleData(videoTrackIndex, ByteBuffer.wrap(b), inf)
                    }
                    pendingVideoSamples.clear()
                }
            }

            currentBitmap.recycle()
            if (muxerStarted) {
                muxer.stop()
            }
        } catch (e: Exception) {
            if (e is StikSoundException) throw e
            throw StikSoundException(StikSoundErrorCode.ENCODE_FAILED, "MP4 encode failed: ${e.message}", cause = e)
        } finally {
            runCatching { inputSurface?.release() }
            runCatching { videoEncoder.stop() }
            runCatching { videoEncoder.release() }
            runCatching { audioEncoder?.stop() }
            runCatching { audioEncoder?.release() }
            runCatching { muxer.release() }
        }
    }

    private fun rgbaToBitmap(rgba: ByteArray, width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        return bmp
    }

    private fun extractWavPcm(wavBytes: ByteArray): ByteArray {
        if (wavBytes.size <= 44) return ByteArray(0)
        // Locate "data" chunk cleanly or skip standard 44-byte header
        var pos = 12
        val buf = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)
        while (pos + 8 <= wavBytes.size) {
            val tag = String(wavBytes, pos, 4, Charsets.US_ASCII)
            val size = buf.getInt(pos + 4).coerceAtLeast(0)
            if (tag == "data") {
                val start = pos + 8
                val end = (start + size).coerceAtMost(wavBytes.size)
                return wavBytes.copyOfRange(start, end)
            }
            pos += 8 + size + (size and 1)
        }
        return wavBytes.copyOfRange(44, wavBytes.size)
    }
}
