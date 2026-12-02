package app.stiksound.feature.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.stiksound.core.domain.Limits
import app.stiksound.core.ui.R
import app.stiksound.core.ui.theme.StikColors
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@SuppressLint("MissingPermission")
@Composable
fun CameraCaptureDialog(
    maxDurationMs: Int,
    onCapturedPhoto: (bytes: ByteArray, fileName: String) -> Unit,
    onCapturedVideo: (videoFile: File, fileName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var hasAudioPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var useFrontCamera by remember { mutableStateOf(true) }
    var micEnabled by remember { mutableStateOf(true) }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        hasCameraPerm = grants[Manifest.permission.CAMERA] ?: hasCameraPerm
        hasAudioPerm = grants[Manifest.permission.RECORD_AUDIO] ?: hasAudioPerm
    }

    LaunchedEffect(Unit) {
        val needed = buildList {
            if (!hasCameraPerm) add(Manifest.permission.CAMERA)
            if (micEnabled && !hasAudioPerm) add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) permLauncher.launch(needed.toTypedArray())
    }

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    val previewView = remember { PreviewView(context) }

    LaunchedEffect(hasCameraPerm, useFrontCamera) {
        if (!hasCameraPerm) return@LaunchedEffect
        val provider = ProcessCameraProvider.getInstance(context).get()
        val preview = Preview.Builder().build().apply {
            surfaceProvider = previewView.surfaceProvider
        }
        val imgCap = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD))
            .build()
        val vidCap = VideoCapture.withOutput(recorder)
        val selector = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

        runCatching {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, imgCap, vidCap)
            imageCapture = imgCap
            videoCapture = vidCap
        }.onFailure {
            errorMsg = context.getString(R.string.err_camera_unavailable_title)
        }
    }

    LaunchedEffect(isRecording) {
        if (!isRecording) {
            elapsedMs = 0
            return@LaunchedEffect
        }
        val started = System.currentTimeMillis()
        while (isRecording) {
            val cur = (System.currentTimeMillis() - started).toInt()
            elapsedMs = cur
            if (cur >= maxDurationMs) {
                activeRecording?.stop()
                isRecording = false
                break
            }
            delay(100)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeRecording?.stop()
        }
    }

    Dialog(
        onDismissRequest = {
            activeRecording?.stop()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(StikColors.Bg)
                .safeDrawingPadding()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.camera_modal_title),
                    color = StikColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(
                    onClick = {
                        activeRecording?.stop()
                        onDismiss()
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Surface),
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close), tint = StikColors.Text)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (hasCameraPerm) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .border(1.dp, StikColors.Border, RoundedCornerShape(18.dp)),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.err_camera_denied_title),
                        color = StikColors.Muted,
                        fontSize = 14.sp,
                    )
                }

                errorMsg?.let {
                    Text(
                        text = it,
                        color = StikColors.Danger,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(10.dp)
                            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(StikColors.Surface)
                            .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                            .clickable(enabled = !isRecording) { useFrontCamera = !useFrontCamera }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Cameraswitch, contentDescription = null, tint = StikColors.Text, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.camera_flip_btn), color = StikColors.Text, fontSize = 12.sp)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(StikColors.Surface)
                            .border(1.dp, if (micEnabled) StikColors.Accent else StikColors.Border, RoundedCornerShape(999.dp))
                            .clickable(enabled = !isRecording) { micEnabled = !micEnabled }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                if (micEnabled) Icons.Default.Mic else Icons.Default.MicOff,
                                contentDescription = null,
                                tint = if (micEnabled) StikColors.Accent else StikColors.Muted,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(if (micEnabled) R.string.camera_mic_on else R.string.camera_mic_off),
                                color = StikColors.Text,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(StikColors.Surface)
                            .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                            .clickable(enabled = hasCameraPerm && !isRecording) {
                                val cap = imageCapture ?: return@clickable
                                val tmp = File.createTempFile("cam_photo_", ".jpg", context.cacheDir)
                                val outOpts = ImageCapture.OutputFileOptions.Builder(tmp).build()
                                cap.takePicture(
                                    outOpts,
                                    ContextCompat.getMainExecutor(context),
                                    object : ImageCapture.OnImageSavedCallback {
                                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                            val png = cropSquarePhotoTo512Png(tmp, mirror = useFrontCamera)
                                            tmp.delete()
                                            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                            onCapturedPhoto(png, "cam-$stamp.png")
                                        }

                                        override fun onError(exception: ImageCaptureException) {
                                            tmp.delete()
                                            errorMsg = exception.message
                                        }
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = StikColors.Text)
                            Text(stringResource(R.string.camera_photo_btn), color = StikColors.Text, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isRecording) StikColors.Danger else StikColors.Accent)
                            .clickable(enabled = hasCameraPerm) {
                                if (isRecording) {
                                    activeRecording?.stop()
                                    isRecording = false
                                } else {
                                    val vc = videoCapture ?: return@clickable
                                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                    val name = "cam-$stamp.mp4"
                                    val outFile = File(File(context.cacheDir, "camera-takes").apply { mkdirs() }, name)
                                    val pending = vc.output.prepareRecording(context, FileOutputOptions.Builder(outFile).build())
                                    if (micEnabled && hasAudioPerm) {
                                        pending.withAudioEnabled()
                                    }
                                    isRecording = true
                                    activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                                        if (event is VideoRecordEvent.Finalize) {
                                            isRecording = false
                                            if (!event.hasError()) {
                                                onCapturedVideo(outFile, name)
                                            } else {
                                                outFile.delete()
                                                errorMsg = context.getString(R.string.err_camera_unavailable_title)
                                            }
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                if (isRecording) Icons.Default.Stop else Icons.Default.Videocam,
                                contentDescription = null,
                                tint = if (isRecording) Color.White else StikColors.OnAccent,
                            )
                            Text(
                                text = if (isRecording) {
                                    "${"%.1f".format(elapsedMs / 1000.0)}s / ${maxDurationMs / 1000}s"
                                } else {
                                    stringResource(R.string.camera_record_btn)
                                },
                                color = if (isRecording) Color.White else StikColors.OnAccent,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun cropSquarePhotoTo512Png(photoFile: File, mirror: Boolean): ByteArray {
    val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(photoFile)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        BitmapFactory.decodeFile(photoFile.absolutePath)
    }
    val side = minOf(raw.width, raw.height)
    val x = (raw.width - side) / 2
    val y = (raw.height - side) / 2
    val matrix = Matrix().apply {
        if (mirror) postScale(-1f, 1f)
        val scale = Limits.STICKER_DIMENSION_PX.toFloat() / side
        postScale(scale, scale)
    }
    val squared = Bitmap.createBitmap(raw, x, y, side, side, matrix, true)
    raw.recycle()
    val out = ByteArrayOutputStream()
    squared.compress(Bitmap.CompressFormat.PNG, 100, out)
    squared.recycle()
    return out.toByteArray()
}
