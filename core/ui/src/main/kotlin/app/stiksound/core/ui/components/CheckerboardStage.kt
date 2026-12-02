package app.stiksound.core.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.computeSquareCrop
import app.stiksound.core.ui.theme.StikColors
import kotlin.math.ceil

@Composable
fun CheckerboardBackground(
    modifier: Modifier = Modifier,
    matteColor: Color? = null,
) {
    if (matteColor != null) {
        Box(modifier = modifier.background(matteColor))
        return
    }
    val cellPx = with(LocalDensity.current) { 10.dp.toPx() }
    Canvas(modifier = modifier) {
        drawRect(StikColors.CheckerA)
        val cols = ceil(size.width / cellPx).toInt()
        val rows = ceil(size.height / cellPx).toInt()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if ((r + c) % 2 == 1) {
                    drawRect(
                        color = StikColors.CheckerB,
                        topLeft = Offset(c * cellPx, r * cellPx),
                        size = Size(cellPx, cellPx),
                    )
                }
            }
        }
    }
}

/**
 * Interactive 1:1 crop & zoom viewport matching StikSound's `SquareCropStage.tsx` geometry.
 */
@Composable
fun SquareCropStage(
    sourceWidth: Int,
    sourceHeight: Int,
    cropX: Float,
    cropY: Float,
    cropZoom: Float,
    forceExact512: Boolean,
    matteColor: Color?,
    hasAudio: Boolean,
    isMuted: Boolean,
    allowZoom: Boolean,
    onChangeCrop: (cropX: Float, cropY: Float, cropZoom: Float) -> Unit,
    onTapStage: () -> Unit,
    modifier: Modifier = Modifier,
    mediaContent: @Composable BoxScope.(Modifier) -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var isAdjusting by remember { mutableStateOf(false) }

    val latestCropX by rememberUpdatedState(cropX)
    val latestCropY by rememberUpdatedState(cropY)
    val latestZoom by rememberUpdatedState(cropZoom)
    val latestCallback by rememberUpdatedState(onChangeCrop)

    val safeW = sourceWidth.coerceAtLeast(1)
    val safeH = sourceHeight.coerceAtLeast(1)
    val crop = remember(safeW, safeH, cropX, cropY, cropZoom, forceExact512) {
        computeSquareCrop(safeW, safeH, cropX, cropY, cropZoom, forceExact512)
    }

    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .border(1.dp, StikColors.Border, shape)
            .onSizeChanged { boxSize = it }
            .pointerInput(onTapStage) {
                detectTapGestures(onTap = { onTapStage() })
            }
            .pointerInput(safeW, safeH, allowZoom, forceExact512) {
                detectTransformGestures { _, pan, zoomChange, _ ->
                    val nextZoom = if (allowZoom) {
                        (latestZoom * zoomChange).coerceIn(Limits.MIN_CROP_ZOOM, Limits.MAX_CROP_ZOOM)
                    } else {
                        latestZoom
                    }
                    val curCrop = computeSquareCrop(safeW, safeH, latestCropX, latestCropY, nextZoom, forceExact512)
                    val wPx = boxSize.width.toFloat().coerceAtLeast(1f)
                    val hPx = boxSize.height.toFloat().coerceAtLeast(1f)
                    val overflowX = ((safeW - curCrop.cropSide).toFloat() / curCrop.cropSide) * wPx
                    val overflowY = ((safeH - curCrop.cropSide).toFloat() / curCrop.cropSide) * hPx

                    val nextX = if (overflowX > 0.5f) {
                        (latestCropX - pan.x / overflowX).coerceIn(0f, 1f)
                    } else {
                        0.5f
                    }
                    val nextY = if (overflowY > 0.5f) {
                        (latestCropY - pan.y / overflowY).coerceIn(0f, 1f)
                    } else {
                        0.5f
                    }
                    isAdjusting = true
                    latestCallback(nextX, nextY, nextZoom)
                }
            },
    ) {
        CheckerboardBackground(
            modifier = Modifier.fillMaxSize(),
            matteColor = matteColor,
        )

        val scaleX = safeW.toFloat() / crop.cropSide
        val scaleY = safeH.toFloat() / crop.cropSide
        val offsetXPx = -(crop.srcX.toFloat() / crop.cropSide) * boxSize.width
        val offsetYPx = -(crop.srcY.toFloat() / crop.cropSide) * boxSize.height

        mediaContent(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    this.scaleX = scaleX
                    this.scaleY = scaleY
                    translationX = offsetXPx
                    translationY = offsetYPx
                },
        )

        if (isAdjusting && (safeW > crop.cropSide || safeH > crop.cropSide)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val gridColor = Color.White.copy(alpha = 0.35f)
                drawLine(gridColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), 1.5f)
                drawLine(gridColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), 1.5f)
                drawLine(gridColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), 1.5f)
                drawLine(gridColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), 1.5f)
            }
        }

        val badgeText = if (allowZoom && cropZoom > 1.01f) {
            "1:1 · ${crop.outputSize}×${crop.outputSize} · ${"%.1f".format(cropZoom)}×"
        } else {
            "1:1 · ${crop.outputSize}×${crop.outputSize}"
        }
        Text(
            text = badgeText,
            color = Color(0xFFE5E7EB),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(999.dp))
                .padding(horizontal = 9.dp, vertical = 3.dp),
        )

        if (hasAudio) {
            Text(
                text = if (isMuted) "🔇" else "🔊",
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
