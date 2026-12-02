package app.stiksound.core.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stiksound.core.domain.AudioMode
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.PeakBuckets
import app.stiksound.core.ui.R
import app.stiksound.core.ui.theme.StikColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private fun formatSec(ms: Int): String = "${"%.1f".format(ms / 1000.0)}s"

@Composable
fun DurationPresetSwitch(
    maxWindowMs: Int,
    enabled: Boolean,
    onChangeMaxWindowMs: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(StikColors.Bg)
            .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Limits.AUDIO_DURATION_PRESETS.forEach { presetMs ->
            val active = maxWindowMs == presetMs
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 40.dp, minHeight = 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) StikColors.Accent else Color.Transparent)
                    .clickable(enabled = enabled) { onChangeMaxWindowMs(presetMs) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${presetMs / 1000}s",
                    color = if (active) StikColors.OnAccent else StikColors.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun WaveformCanvasTrack(
    peaks: PeakBuckets?,
    durationMs: Int,
    startMs: Int,
    endMs: Int,
    onSeekCenterMs: (Int) -> Unit,
    modifier: Modifier = Modifier,
    barCount: Int = 48,
) {
    var widthPx by remember { mutableStateOf(1f) }
    val bars = remember(peaks, barCount) {
        if (peaks == null || peaks.buckets == 0) {
            FloatArray(barCount) { 0.35f }
        } else {
            FloatArray(barCount) { i ->
                val idx = min(peaks.buckets - 1, (i * peaks.buckets) / barCount)
                val amp = max(abs(peaks.mins[idx]), abs(peaks.maxs[idx]))
                amp.coerceIn(0.12f, 1.0f)
            }
        }
    }

    val safeDur = durationMs.coerceAtLeast(1)
    val leftFrac = (startMs.toFloat() / safeDur).coerceIn(0f, 1f)
    val widthFrac = ((endMs - startMs).toFloat() / safeDur).coerceIn(0.04f, 1f - leftFrac)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(StikColors.Bg)
            .border(1.dp, StikColors.Border, RoundedCornerShape(10.dp))
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    if (durationMs > 0) {
                        val ratio = (offset.x / widthPx).coerceIn(0f, 1f)
                        onSeekCenterMs((ratio * durationMs).roundToInt())
                    }
                }
            }
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        val stepX = size.width / bars.size
        val barW = (stepX * 0.55f).coerceAtLeast(2f)
        bars.forEachIndexed { idx, amp ->
            val h = (size.height * amp).coerceAtLeast(4f)
            val x = idx * stepX + (stepX - barW) / 2f
            val frac = idx.toFloat() / bars.size
            val inWindow = frac >= leftFrac && frac <= (leftFrac + widthFrac)
            drawRoundRect(
                color = if (inWindow) StikColors.Accent else StikColors.Muted.copy(alpha = 0.45f),
                topLeft = Offset(x, (size.height - h) / 2f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(2f, 2f),
            )
        }
        val winX = leftFrac * size.width
        val winW = (widthFrac * size.width).coerceAtLeast(8f)
        drawRoundRect(
            color = StikColors.Accent.copy(alpha = 0.18f),
            topLeft = Offset(winX, 0f),
            size = Size(winW, size.height),
            cornerRadius = CornerRadius(6f, 6f),
        )
    }
}

@Composable
fun ClassicAudioTimelineBar(
    hasAudio: Boolean,
    durationMs: Int,
    startMs: Int,
    endMs: Int,
    maxWindowMs: Int,
    peaks: PeakBuckets?,
    isPlaying: Boolean,
    isBusy: Boolean,
    isRecording: Boolean,
    recordingElapsedMs: Int,
    urlInput: String,
    onUrlInputChange: (String) -> Unit,
    onSubmitUrl: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onPickAudioFile: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onTogglePlay: () -> Unit,
    onChangeRange: (Int, Int) -> Unit,
    onChangeMaxWindowMs: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(StikColors.Surface)
            .border(1.dp, StikColors.Border, RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!hasAudio) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = onUrlInputChange,
                    enabled = !isBusy && !isRecording,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.audio_input_placeholder), fontSize = 13.sp, maxLines = 1) },
                    trailingIcon = {
                        if (urlInput.isNotBlank()) {
                            IconButton(
                                enabled = !isBusy && !isRecording,
                                onClick = { onSubmitUrl(urlInput.trim()) },
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = StikColors.Accent)
                            }
                        } else {
                            IconButton(
                                enabled = !isBusy && !isRecording,
                                onClick = onOpenSearch,
                            ) {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = stringResource(R.string.audio_search_btn),
                                    tint = StikColors.Accent,
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = StikColors.Accent,
                        unfocusedBorderColor = StikColors.Border,
                        focusedTextColor = StikColors.Text,
                        unfocusedTextColor = StikColors.Text,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(StikColors.Bg)
                        .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                        .clickable(enabled = !isBusy && !isRecording, onClick = onPickAudioFile)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, tint = StikColors.Text, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.audio_pick_btn), color = StikColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (isRecording) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(StikColors.Danger)
                            .clickable(onClick = onStopRecording)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.stop_record_btn), tint = Color.White, modifier = Modifier.size(16.dp))
                            Text(
                                text = "${formatSec(recordingElapsedMs)} / ${formatSec(Limits.MAX_RECORDING_MS)}",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(StikColors.Bg)
                            .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                            .clickable(enabled = !isBusy, onClick = onStartRecording)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.Mic, contentDescription = null, tint = StikColors.Danger, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.record_btn), color = StikColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                DurationPresetSwitch(
                    maxWindowMs = maxWindowMs,
                    enabled = !isBusy,
                    onChangeMaxWindowMs = onChangeMaxWindowMs,
                )
            }
        } else {
            val selectedMs = (endMs - startMs).coerceAtLeast(0)
            val fullWindowMs = min(maxWindowMs, durationMs)
            val activeWindowMs = if (selectedMs in Limits.MIN_TRIM_DURATION_MS until fullWindowMs) selectedMs else fullWindowMs
            val maxStart = (durationMs - activeWindowMs).coerceAtLeast(0)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Accent),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.stop_preview else R.string.play_preview),
                        tint = StikColors.OnAccent,
                    )
                }

                WaveformCanvasTrack(
                    peaks = peaks,
                    durationMs = durationMs,
                    startMs = startMs,
                    endMs = endMs,
                    onSeekCenterMs = { clickedMs ->
                        if (activeWindowMs > 0) {
                            val nextStart = (clickedMs - activeWindowMs / 2).coerceIn(0, maxStart)
                            onChangeRange(nextStart, nextStart + activeWindowMs)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )

                Text(
                    text = "${formatSec(selectedMs)}/${maxWindowMs / 1000}s",
                    color = StikColors.Muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                DurationPresetSwitch(
                    maxWindowMs = maxWindowMs,
                    enabled = !isBusy,
                    onChangeMaxWindowMs = onChangeMaxWindowMs,
                )
            }

            if (activeWindowMs > 0 && durationMs > activeWindowMs) {
                Slider(
                    value = startMs.coerceIn(0, maxStart).toFloat(),
                    onValueChange = { next ->
                        val s = next.roundToInt().coerceIn(0, maxStart)
                        onChangeRange(s, s + activeWindowMs)
                    },
                    valueRange = 0f..maxStart.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = StikColors.Accent,
                        activeTrackColor = StikColors.Accent,
                        inactiveTrackColor = StikColors.Border,
                    ),
                )
            }
        }
    }
}

@Composable
fun AudioModeSelectorBar(
    mode: AudioMode,
    hasOriginalAudio: Boolean,
    audioOffsetMs: Int,
    maxOffsetMs: Int,
    enabled: Boolean,
    onChangeMode: (AudioMode) -> Unit,
    onChangeOffsetMs: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(StikColors.Surface)
                    .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                    .padding(3.dp),
            ) {
                val modes = listOf(
                    AudioMode.ORIGINAL to stringResource(R.string.audio_mode_original),
                    AudioMode.REPLACED to stringResource(R.string.audio_mode_replace),
                    AudioMode.NONE to stringResource(R.string.audio_mode_none),
                )
                modes.forEach { (m, label) ->
                    val canClick = enabled && (m != AudioMode.ORIGINAL || hasOriginalAudio)
                    val active = mode == m
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 36.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) StikColors.Accent else Color.Transparent)
                            .clickable(enabled = canClick) { onChangeMode(m) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = when {
                                active -> StikColors.OnAccent
                                !canClick -> StikColors.Muted.copy(alpha = 0.45f)
                                else -> StikColors.Text
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (!hasOriginalAudio) {
            Text(
                text = stringResource(R.string.social_no_audio_badge),
                color = StikColors.Muted,
                fontSize = 11.sp,
            )
        }

        if (mode == AudioMode.REPLACED && maxOffsetMs > 0) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.audio_offset_label), color = StikColors.Muted, fontSize = 11.sp)
                Slider(
                    value = audioOffsetMs.coerceIn(0, maxOffsetMs).toFloat(),
                    onValueChange = { onChangeOffsetMs((it / 50f).roundToInt() * 50) },
                    valueRange = 0f..maxOffsetMs.toFloat(),
                    enabled = enabled,
                    colors = SliderDefaults.colors(
                        thumbColor = StikColors.Accent,
                        activeTrackColor = StikColors.Accent,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text("+${"%.2f".format(audioOffsetMs / 1000.0)}s", color = StikColors.Text, fontSize = 11.sp)
            }
        }
    }
}

@Composable
fun VideoTrimTimelineBar(
    durationMs: Int,
    startMs: Int,
    endMs: Int,
    maxWindowMs: Int,
    effectiveFps: Float,
    isPlaying: Boolean,
    isBusy: Boolean,
    peaks: PeakBuckets?,
    onChangeRange: (Int, Int) -> Unit,
    onChangeMaxWindowMs: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onStepFrame: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDur = durationMs.coerceAtLeast(Limits.MIN_TRIM_DURATION_MS)
    val selectedMs = (endMs - startMs).coerceAtLeast(Limits.MIN_TRIM_DURATION_MS)
    val frameMs = (1000f / effectiveFps.coerceAtLeast(1f)).roundToInt().coerceAtLeast(16)

    fun emitClamped(rawStart: Int, rawEnd: Int) {
        var s = rawStart.coerceIn(0, (safeDur - Limits.MIN_TRIM_DURATION_MS).coerceAtLeast(0))
        var e = rawEnd.coerceIn(s + Limits.MIN_TRIM_DURATION_MS, safeDur)
        if (e - s > maxWindowMs) {
            if (rawStart != startMs) {
                e = min(safeDur, s + maxWindowMs)
            } else {
                s = max(0, e - maxWindowMs)
            }
        }
        onChangeRange(s, e)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(StikColors.Surface)
            .border(1.dp, StikColors.Border, RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(StikColors.Accent),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = stringResource(if (isPlaying) R.string.stop_preview else R.string.play_preview),
                    tint = StikColors.OnAccent,
                )
            }

            StepChip(label = "◀1f", enabled = !isBusy) { onStepFrame(-frameMs) }
            StepChip(label = "1f▶", enabled = !isBusy) { onStepFrame(frameMs) }

            WaveformCanvasTrack(
                peaks = peaks,
                durationMs = safeDur,
                startMs = startMs,
                endMs = endMs,
                onSeekCenterMs = { center ->
                    val half = selectedMs / 2
                    val maxStart = (safeDur - selectedMs).coerceAtLeast(0)
                    val nextS = (center - half).coerceIn(0, maxStart)
                    emitClamped(nextS, nextS + selectedMs)
                },
                barCount = 40,
                modifier = Modifier.weight(1f),
            )

            Text(
                text = "${formatSec(selectedMs)}/${maxWindowMs / 1000}s",
                color = StikColors.Muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )

            DurationPresetSwitch(
                maxWindowMs = maxWindowMs,
                enabled = !isBusy,
                onChangeMaxWindowMs = onChangeMaxWindowMs,
            )
        }

        if (safeDur > Limits.MIN_TRIM_DURATION_MS) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${stringResource(R.string.video_start_label)} ${formatSec(startMs)}", color = StikColors.Muted, fontSize = 11.sp)
                Slider(
                    value = startMs.toFloat(),
                    onValueChange = { emitClamped((it / 50f).roundToInt() * 50, endMs) },
                    valueRange = 0f..(safeDur - Limits.MIN_TRIM_DURATION_MS).coerceAtLeast(1).toFloat(),
                    enabled = !isBusy,
                    colors = SliderDefaults.colors(thumbColor = StikColors.Accent, activeTrackColor = StikColors.Accent),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${stringResource(R.string.video_end_label)} ${formatSec(endMs)}", color = StikColors.Muted, fontSize = 11.sp)
                Slider(
                    value = endMs.toFloat(),
                    onValueChange = { emitClamped(startMs, (it / 50f).roundToInt() * 50) },
                    valueRange = Limits.MIN_TRIM_DURATION_MS.toFloat()..safeDur.toFloat(),
                    enabled = !isBusy,
                    colors = SliderDefaults.colors(thumbColor = StikColors.Accent, activeTrackColor = StikColors.Accent),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StepChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(StikColors.Bg)
            .border(1.dp, StikColors.Border, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = StikColors.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}
