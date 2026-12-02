package app.stiksound.core.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

data class RecordedAudioResult(
    val file: File,
    val bytes: ByteArray,
    val name: String,
    val durationMs: Int,
)

@Singleton
class MicRecorder @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0)
    val elapsedMs: StateFlow<Int> = _elapsedMs.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private var recordJob: Job? = null
    private var activeRecord: AudioRecord? = null
    private var activeFile: File? = null
    private var activeName: String? = null
    private var totalPcmBytes: Long = 0L

    @SuppressLint("MissingPermission")
    fun start(
        onAutoStopped: (RecordedAudioResult) -> Unit,
        onError: (StikSoundException) -> Unit,
    ) {
        if (_isRecording.value) return

        val sampleRate = Limits.OPUS_SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            onError(StikSoundException(StikSoundErrorCode.MICROPHONE_UNAVAILABLE, "AudioRecord unsupported."))
            return
        }

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minBuf * 2).coerceAtLeast(8192),
            )
        } catch (se: SecurityException) {
            onError(StikSoundException(StikSoundErrorCode.MICROPHONE_DENIED, "Microphone permission denied.", cause = se))
            return
        } catch (e: Exception) {
            onError(StikSoundException(StikSoundErrorCode.MICROPHONE_UNAVAILABLE, "Could not open microphone.", cause = e))
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            onError(StikSoundException(StikSoundErrorCode.MICROPHONE_UNAVAILABLE, "Microphone initialization failed."))
            return
        }

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "mic-$stamp.wav"
        val outDir = File(context.cacheDir, "mic-recordings").apply { mkdirs() }
        val outFile = File(outDir, name)

        activeRecord = recorder
        activeFile = outFile
        activeName = name
        totalPcmBytes = 0L
        _elapsedMs.value = 0
        _rmsLevel.value = 0f
        _isRecording.value = true

        recordJob = scope.launch {
            val maxPcmBytes = (Limits.MAX_RECORDING_MS.toLong() * sampleRate * 2L) / 1000L
            try {
                RandomAccessFile(outFile, "rw").use { raf ->
                    raf.setLength(0L)
                    raf.write(ByteArray(44)) // placeholder WAV header

                    recorder.startRecording()
                    val shortBuf = ShortArray(2048)
                    val byteBuf = ByteBuffer.allocate(shortBuf.size * 2).order(ByteOrder.LITTLE_ENDIAN)

                    while (isActive && _isRecording.value && totalPcmBytes < maxPcmBytes) {
                        val read = recorder.read(shortBuf, 0, shortBuf.size)
                        if (read > 0) {
                            val remainingSamples = ((maxPcmBytes - totalPcmBytes) / 2L).toInt().coerceAtLeast(0)
                            val count = minOf(read, remainingSamples)
                            if (count <= 0) break

                            byteBuf.clear()
                            var sumSq = 0.0
                            for (i in 0 until count) {
                                val s = shortBuf[i]
                                byteBuf.putShort(s)
                                val norm = s / 32768.0
                                sumSq += norm * norm
                            }
                            raf.write(byteBuf.array(), 0, count * 2)
                            totalPcmBytes += count * 2L

                            _rmsLevel.value = sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
                            _elapsedMs.value = ((totalPcmBytes * 1000L) / (sampleRate * 2L)).toInt()
                        } else if (read < 0) {
                            break
                        }
                    }

                    patchWavHeader(raf, sampleRate, 1, totalPcmBytes)
                }

                if (totalPcmBytes >= maxPcmBytes && _isRecording.value) {
                    val result = finalizeAndClearState(outFile, name, sampleRate)
                    withContext(Dispatchers.Main) { onAutoStopped(result) }
                }
            } catch (e: Exception) {
                cancel()
                withContext(Dispatchers.Main) {
                    onError(StikSoundException(StikSoundErrorCode.MICROPHONE_UNAVAILABLE, "Recording failed: ${e.message}", cause = e))
                }
            }
        }
    }

    suspend fun stop(): RecordedAudioResult = withContext(Dispatchers.IO) {
        _isRecording.value = false
        runCatching { activeRecord?.stop() }
        recordJob?.join()
        val file = activeFile ?: throw StikSoundException(StikSoundErrorCode.MICROPHONE_UNAVAILABLE, "No active recording.")
        val name = activeName ?: "mic.wav"
        finalizeAndClearState(file, name, Limits.OPUS_SAMPLE_RATE)
    }

    fun cancel() {
        _isRecording.value = false
        recordJob?.cancel()
        recordJob = null
        runCatching { activeRecord?.stop() }
        runCatching { activeRecord?.release() }
        activeRecord = null
        activeFile?.delete()
        activeFile = null
        activeName = null
        _elapsedMs.value = 0
        _rmsLevel.value = 0f
    }

    private fun finalizeAndClearState(file: File, name: String, sampleRate: Int): RecordedAudioResult {
        _isRecording.value = false
        runCatching { activeRecord?.stop() }
        runCatching { activeRecord?.release() }
        activeRecord = null
        recordJob = null
        activeFile = null
        activeName = null
        _rmsLevel.value = 0f

        val bytes = file.readBytes()
        val pcmLen = (bytes.size - 44).coerceAtLeast(0)
        val durationMs = ((pcmLen.toLong() * 1000L) / (sampleRate * 2L)).toInt()
        if (durationMs < Limits.MIN_AUDIO_DURATION_MS) {
            file.delete()
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "Recording shorter than 100 ms.")
        }
        return RecordedAudioResult(file = file, bytes = bytes, name = name, durationMs = durationMs)
    }

    private fun patchWavHeader(raf: RandomAccessFile, sampleRate: Int, channels: Int, dataBytes: Long) {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((36L + dataBytes).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * 2)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes.toInt())
        raf.seek(0L)
        raf.write(header.array())
    }
}
