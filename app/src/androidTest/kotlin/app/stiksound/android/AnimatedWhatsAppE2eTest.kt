package app.stiksound.android

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import app.stiksound.core.data.ProjectArchiveRepository
import app.stiksound.core.domain.ExportProfileId
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StickerFormat
import app.stiksound.core.rustbridge.RustMediaBridge
import app.stiksound.feature.editor.EditorViewModel
import app.stiksound.feature.whatsapp.StickerContentProvider
import app.stiksound.feature.whatsapp.WhatsAppPackRepository
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AnimatedWhatsAppE2eTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun fromZeroToAnimatedStickerWithAudioAndWhatsAppExports() {
        val context = composeRule.activity
        val viewModel = ViewModelProvider(context)[EditorViewModel::class.java]
        val whatsAppDao = EntryPointAccessors.fromApplication(
            context.applicationContext,
            StickerContentProvider.ProviderEntryPoint::class.java,
        ).whatsAppPackDao()
        val archiveRepo = ProjectArchiveRepository()
        val packRepo = WhatsAppPackRepository(context.applicationContext, whatsAppDao)

        // 1. Start from zero: blank workspace renders empty drop zone & disabled export
        composeRule.onNodeWithText("Paste your sticker here").assertIsDisplayed()
        composeRule.onNodeWithText("5s").assertIsDisplayed()
        composeRule.onNodeWithText("10s").assertIsDisplayed()
        val exportDesc = "Preview and copy. Pasting it in the chat sends it as a video (Ctrl+V)"
        composeRule.onNodeWithContentDescription(exportDesc).assertIsNotEnabled()

        // 2. Create real transparent animated GIF (160x80, 3 frames x 150ms = 450ms) and 6.0s 48kHz WAV audio
        val gifFile = File(context.cacheDir, "e2e_anim.gif").apply {
            writeBytes(buildAnimatedTransparentGif(width = 160, height = 80))
        }
        val wavFile = File(context.cacheDir, "e2e_sound.wav").apply {
            writeBytes(buildPcmWav(durationMs = 6_000))
        }
        val gifUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", gifFile)
        val wavUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", wavFile)

        try {
            // 3. Import animated GIF & audio via FileProvider content URIs
            viewModel.handleVisualUri(gifUri)
            composeRule.waitUntil(timeoutMillis = 10_000) {
                viewModel.uiState.value.manifest.stickers.isNotEmpty() && !viewModel.uiState.value.isBusy
            }
            val loadedSticker = viewModel.uiState.value.manifest.stickers.first()
            assertEquals(StickerFormat.GIF, loadedSticker.format)
            assertTrue(loadedSticker.animated)
            assertEquals(160, loadedSticker.width)
            assertEquals(80, loadedSticker.height)

            viewModel.handleAudioUri(wavUri)
            composeRule.waitUntil(timeoutMillis = 10_000) {
                viewModel.uiState.value.manifest.audios.isNotEmpty() && !viewModel.uiState.value.isBusy
            }

            // 4. Verify interactive Compose controls: pan/zoom, transparent -> matte transition, and 5s preset
            composeRule.onNodeWithText("Transparent").assertIsDisplayed()
            composeRule.onNodeWithText("Transparent").performClick()
            assertEquals(ExportProfileId.ANIMATED_WEBP, viewModel.uiState.value.manifest.export.profile)

            composeRule.onNodeWithText("White").performClick()
            assertEquals(ExportProfileId.VIDEO_MP4, viewModel.uiState.value.manifest.export.profile)

            viewModel.updateClassicCrop(0.75f, 0.25f, 1.4f)
            composeRule.onNodeWithText("5s").performClick()
            assertEquals(5_000, viewModel.uiState.value.maxDurationMs)

            val assoc = viewModel.uiState.value.manifest.associations.first()
            assertEquals(5_000, assoc.end_ms - assoc.start_ms)

            // 5. Export default VIDEO_MP4 (512x512 H.264 + AAC 5s animated sticker for WhatsApp Share / Gallery)
            composeRule.onNodeWithContentDescription(exportDesc).performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 90_000) {
                viewModel.uiState.value.readyArtifact != null && !viewModel.uiState.value.isBusy
            }
            val mp4Artifact = checkNotNull(viewModel.uiState.value.readyArtifact)
            assertEquals(ExportProfileId.VIDEO_MP4, mp4Artifact.profile)
            assertEquals("video/mp4", mp4Artifact.mimeType)
            assertTrue(mp4Artifact.bytes.size > 1_000)

            // Verify ReadyPreviewCard renders Share & Save to Gallery
            composeRule.onAllNodesWithText("Share")[0].performScrollTo().assertIsDisplayed()
            composeRule.onAllNodesWithText("Save to Gallery")[0].performScrollTo().assertIsDisplayed()

            // Verify real encoded MP4 tracks & duration (~5000ms) with MediaExtractor + MediaMetadataRetriever
            val mp4CheckFile = File(context.cacheDir, "e2e_exported.mp4").apply { writeBytes(mp4Artifact.bytes) }
            try {
                verifyMp4TracksAndDuration(mp4CheckFile, expectedWidth = 512, expectedHeight = 512, expectedMs = 5_000)
            } finally {
                mp4CheckFile.delete()
            }

            // Verify outgoing Share intent (ACTION_SEND -> WhatsApp / System Share Sheet) reads real URI bytes
            val shareIntent = runBlocking { viewModel.buildShareIntent(mp4Artifact) }
            assertEquals(Intent.ACTION_SEND, shareIntent.action)
            assertEquals("video/mp4", shareIntent.type)
            assertTrue((shareIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
            val sharedUri = IntentCompat.getParcelableExtra(shareIntent, Intent.EXTRA_STREAM, Uri::class.java)
            assertNotNull(sharedUri)
            context.contentResolver.openInputStream(sharedUri!!)?.use { stream ->
                assertEquals(mp4Artifact.bytes.size, stream.readBytes().size)
            }

            // Save to MediaStore.Video
            composeRule.onAllNodesWithText("Save to Gallery")[0].performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                viewModel.uiState.value.toastMessage != null
            }
            viewModel.clearToast()

            // 6. Export Sound Bundle (.stiksound.zip: Animated WebP + Ogg/Opus)
            composeRule.onNodeWithText("Back").performScrollTo().performClick()
            viewModel.setExportProfile(ExportProfileId.SOUND_BUNDLE)
            composeRule.onNodeWithContentDescription(exportDesc).performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 45_000) {
                viewModel.uiState.value.readyArtifact?.profile == ExportProfileId.SOUND_BUNDLE && !viewModel.uiState.value.isBusy
            }
            val bundleArtifact = checkNotNull(viewModel.uiState.value.readyArtifact)
            val openedBundle = runBlocking { archiveRepo.openProjectZip(bundleArtifact.bytes) }
            val bundleWebp = checkNotNull(openedBundle.assets["sticker.webp"])
            val bundleOgg = checkNotNull(openedBundle.assets["sound.ogg"])
            val bundleWebpInfo = RustMediaBridge.validateWhatsappWebp(bundleWebp, requireAnimated = true)
            assertTrue(bundleWebpInfo.animated)
            assertEquals(512, bundleWebpInfo.width.toInt())
            assertTrue(bundleWebpInfo.byteLen.toInt() <= Limits.MAX_ANIMATED_WEBP_BYTES)
            assertEquals("OggS", String(bundleOgg, 0, 4, Charsets.US_ASCII))
            assertTrue(bundleOgg.decodeToString().contains("OpusHead"))

            // 7. Export Animated WebP + populate 3-sticker Animated WhatsApp Pack + verify UI & install Intent
            composeRule.onNodeWithText("Back").performScrollTo().performClick()
            viewModel.setExportProfile(ExportProfileId.ANIMATED_WEBP)
            composeRule.onNodeWithContentDescription(exportDesc).performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 45_000) {
                viewModel.uiState.value.readyArtifact?.profile == ExportProfileId.ANIMATED_WEBP && !viewModel.uiState.value.isBusy
            }
            val animWebpArtifact = checkNotNull(viewModel.uiState.value.readyArtifact)
            val validWebp = RustMediaBridge.validateWhatsappWebp(animWebpArtifact.bytes, requireAnimated = true)
            assertTrue(validWebp.animated)
            assertTrue(validWebp.byteLen.toInt() <= Limits.MAX_ANIMATED_WEBP_BYTES)
            composeRule.onNodeWithText("Send as WhatsApp Sticker").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Add to WhatsApp Pack").performScrollTo().assertIsDisplayed()

            val pack = runBlocking { packRepo.createPack("E2E Animated Pack", "StikSound", animated = true) }
            try {
                runBlocking {
                    repeat(3) {
                        packRepo.addStickerToPack(pack.packId, animWebpArtifact.bytes)
                    }
                }
                val savedPack = runBlocking { packRepo.packsFlow.first().first { it.pack.packId == pack.packId } }
                assertEquals(3, savedPack.stickers.size)
                assertTrue(savedPack.pack.animated)
                val trayFile = File(packRepo.getPackDir(pack.packId), savedPack.pack.trayIconFile)
                assertTrue(trayFile.exists())
                assertTrue(trayFile.length() in 1..Limits.MAX_WHATSAPP_TRAY_ICON_BYTES.toLong())
                savedPack.stickers.forEach { stk ->
                    val stkFile = File(packRepo.getPackDir(pack.packId), stk.fileName)
                    assertTrue(stkFile.exists())
                    val info = RustMediaBridge.validateWhatsappWebp(stkFile.readBytes(), requireAnimated = true)
                    assertTrue(info.animated)
                }

                // Verify WhatsApp StickerContentProvider cursor & binary asset streams
                val authority = "${context.packageName}.stickercontentprovider"
                val metaUri = Uri.parse("content://$authority/metadata/${pack.packId}")
                context.contentResolver.query(metaUri, null, null, null, null)?.use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(pack.packId, c.getString(c.getColumnIndexOrThrow("sticker_pack_identifier")))
                    assertEquals(1, c.getInt(c.getColumnIndexOrThrow("animated_sticker_pack")))
                    assertEquals("tray.png", c.getString(c.getColumnIndexOrThrow("sticker_pack_icon")))
                } ?: throw AssertionError("StickerContentProvider /metadata returned null cursor")

                val stickersUri = Uri.parse("content://$authority/stickers/${pack.packId}")
                val servedNames = ArrayList<String>()
                context.contentResolver.query(stickersUri, null, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        servedNames.add(c.getString(c.getColumnIndexOrThrow("sticker_file_name")))
                    }
                } ?: throw AssertionError("StickerContentProvider /stickers returned null cursor")
                assertEquals(3, servedNames.size)

                val servedStickerUri = Uri.parse("content://$authority/stickers_asset/${pack.packId}/${servedNames.first()}")
                context.contentResolver.openAssetFileDescriptor(servedStickerUri, "r")?.use { afd ->
                    val bytes = afd.createInputStream().use { it.readBytes() }
                    assertArrayEquals(animWebpArtifact.bytes, bytes)
                } ?: throw AssertionError("StickerContentProvider could not open sticker asset")

                val servedTrayUri = Uri.parse("content://$authority/stickers_asset/${pack.packId}/tray.png")
                context.contentResolver.openAssetFileDescriptor(servedTrayUri, "r")?.use { afd ->
                    val bytes = afd.createInputStream().use { it.readBytes() }
                    assertTrue(bytes.size in 1..Limits.MAX_WHATSAPP_TRAY_ICON_BYTES)
                } ?: throw AssertionError("StickerContentProvider could not open tray icon")
            } finally {
                runBlocking { packRepo.deletePack(pack.packId) }
            }

            // 8. Re-import the exported 5s MP4 into Video 2.0 Studio & verify Media3 Transformer export with original audio
            val mp4InputFile = File(context.cacheDir, "e2e_video2_in.mp4").apply { writeBytes(mp4Artifact.bytes) }
            try {
                val mp4InputUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", mp4InputFile)
                composeRule.onNodeWithText("Back").performScrollTo().performClick()
                viewModel.handleVisualUri(mp4InputUri)
                composeRule.waitUntil(timeoutMillis = 15_000) {
                    viewModel.uiState.value.activeVideoJob != null && !viewModel.uiState.value.isBusy
                }
                composeRule.onNodeWithText("Original").assertIsDisplayed()
                composeRule.onNodeWithText("Mute").assertIsDisplayed()

                viewModel.setExportProfile(ExportProfileId.VIDEO_MP4)
                composeRule.onNodeWithContentDescription(exportDesc).performClick()
                waitForConditionOrError(viewModel, timeoutMillis = 90_000) {
                    viewModel.uiState.value.readyArtifact != null && !viewModel.uiState.value.isBusy
                }
                val v2Mp4 = checkNotNull(viewModel.uiState.value.readyArtifact)
                assertEquals("video/mp4", v2Mp4.mimeType)
                val v2CheckFile = File(context.cacheDir, "e2e_v2_out.mp4").apply { writeBytes(v2Mp4.bytes) }
                try {
                    verifyMp4TracksAndDuration(v2CheckFile, expectedWidth = 512, expectedHeight = 512, expectedMs = 5_000)
                } finally {
                    v2CheckFile.delete()
                }
            } finally {
                mp4InputFile.delete()
            }
        } finally {
            gifFile.delete()
            wavFile.delete()
            viewModel.resetWorkspace()
        }
    }

    @Test
    fun opaqueImageRemoveAndChangeBackgroundWorksForWebpAndMp4() {
        val context = composeRule.activity
        val viewModel = ViewModelProvider(context)[EditorViewModel::class.java]
        val exportDesc = "Preview and copy. Pasting it in the chat sends it as a video (Ctrl+V)"

        // Build an opaque 400x400 JPEG with light wall backdrop and centered foreground silhouette
        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.rgb(232, 236, 242))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(30, 35, 45) }
        canvas.drawCircle(200f, 130f, 65f, paint)
        canvas.drawRect(105f, 180f, 295f, 395f, paint)
        val jpgBytes = ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            out.toByteArray()
        }
        bmp.recycle()

        val jpgFile = File(context.cacheDir, "e2e_opaque_portrait.jpg").apply { writeBytes(jpgBytes) }
        val wavFile = File(context.cacheDir, "e2e_bg_sound.wav").apply { writeBytes(buildPcmWav(durationMs = 3_000)) }
        val jpgUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", jpgFile)
        val wavUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", wavFile)

        try {
            viewModel.handleVisualUri(jpgUri)
            waitForConditionOrError(viewModel, timeoutMillis = 15_000) {
                viewModel.uiState.value.manifest.stickers.isNotEmpty() && !viewModel.uiState.value.isBusy
            }
            assertFalse(viewModel.uiState.value.sourceHasTransparentPixels)
            assertFalse(viewModel.uiState.value.hasBackgroundCutout)

            // Verify all background controls render cleanly without clipping ("Remove BG", "Transparent", "White", "Black", "Color")
            composeRule.onNodeWithText("Remove BG").assertIsDisplayed()
            composeRule.onNodeWithText("Transparent").assertIsDisplayed()
            composeRule.onNodeWithText("White").assertIsDisplayed()
            composeRule.onNodeWithText("Black").assertIsDisplayed()
            composeRule.onNodeWithText("Color").assertIsDisplayed()

            // 1. Remove background via "Remove BG" chip -> transparent PNG cutout
            composeRule.onNodeWithText("Remove BG").performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 30_000) {
                viewModel.uiState.value.hasBackgroundCutout && !viewModel.uiState.value.isBusy
            }
            assertTrue(viewModel.uiState.value.transparentBg)
            composeRule.onNodeWithText("Restore BG").assertIsDisplayed()

            val cutoutSticker = viewModel.uiState.value.manifest.stickers.first()
            val cutoutBytes = checkNotNull(viewModel.uiState.value.assets[cutoutSticker.file])
            val decodedCutout = BitmapFactory.decodeByteArray(cutoutBytes, 0, cutoutBytes.size)
            try {
                assertEquals(0, android.graphics.Color.alpha(decodedCutout.getPixel(5, 5)))
                assertEquals(255, android.graphics.Color.alpha(decodedCutout.getPixel(decodedCutout.width / 2, decodedCutout.height / 2)))
            } finally {
                decodedCutout.recycle()
            }

            // 2. Change background to Black WITHOUT audio -> Static WebP export remains enabled and bakes #000000 backdrop
            composeRule.onNodeWithText("Black").performClick()
            assertFalse(viewModel.uiState.value.transparentBg)
            assertEquals("#000000", viewModel.uiState.value.manifest.stickers.first().edit.matte_color)
            assertEquals(ExportProfileId.STANDARD_WEBP, viewModel.uiState.value.manifest.export.profile)
            composeRule.onNodeWithContentDescription(exportDesc).assertIsEnabled()

            composeRule.onNodeWithContentDescription(exportDesc).performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 30_000) {
                viewModel.uiState.value.readyArtifact?.profile == ExportProfileId.STANDARD_WEBP && !viewModel.uiState.value.isBusy
            }
            val blackWebp = checkNotNull(viewModel.uiState.value.readyArtifact).bytes
            val decodedBlackWebp = BitmapFactory.decodeByteArray(blackWebp, 0, blackWebp.size)
            try {
                val corner = decodedBlackWebp.getPixel(4, 4)
                assertEquals(255, android.graphics.Color.alpha(corner))
                assertTrue(android.graphics.Color.red(corner) <= 10)
                assertTrue(android.graphics.Color.green(corner) <= 10)
                assertTrue(android.graphics.Color.blue(corner) <= 10)
            } finally {
                decodedBlackWebp.recycle()
            }

            // 3. Switch back to Transparent & export -> Transparent Static WebP + 1-tap WhatsApp Quick Sticker Pack
            composeRule.onNodeWithText("Back").performScrollTo().performClick()
            composeRule.onNodeWithText("Transparent").performClick()
            composeRule.onNodeWithContentDescription(exportDesc).performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 30_000) {
                viewModel.uiState.value.readyArtifact?.profile == ExportProfileId.STANDARD_WEBP && !viewModel.uiState.value.isBusy
            }
            val transparentWebp = checkNotNull(viewModel.uiState.value.readyArtifact).bytes
            val validTransparent = RustMediaBridge.validateWhatsappWebp(transparentWebp, requireAnimated = false)
            assertEquals(512, validTransparent.width.toInt())
            composeRule.onNodeWithText("Send as WhatsApp Sticker").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Add to WhatsApp Pack").performScrollTo().assertIsDisplayed()

            val whatsAppDao = EntryPointAccessors.fromApplication(
                context.applicationContext,
                StickerContentProvider.ProviderEntryPoint::class.java,
            ).whatsAppPackDao()
            val packRepo = WhatsAppPackRepository(context.applicationContext, whatsAppDao)
            val quickPack = runBlocking { packRepo.quickInstallPackForSticker(transparentWebp, isAnimated = false) }
            try {
                assertEquals(Limits.MIN_WHATSAPP_PACK_STICKERS, quickPack.stickers.size)
                assertFalse(quickPack.pack.animated)
                val authority = "${context.packageName}.stickercontentprovider"
                val metaUri = Uri.parse("content://$authority/metadata/${quickPack.pack.packId}")
                context.contentResolver.query(metaUri, null, null, null, null)?.use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(quickPack.pack.packId, c.getString(c.getColumnIndexOrThrow("sticker_pack_identifier")))
                    assertEquals(0, c.getInt(c.getColumnIndexOrThrow("animated_sticker_pack")))
                    assertTrue(c.getString(c.getColumnIndexOrThrow("image_data_version")).isNotBlank())
                } ?: throw AssertionError("StickerContentProvider quick pack /metadata returned null cursor")
            } finally {
                runBlocking { packRepo.deletePack(quickPack.pack.packId) }
            }

            // 4. Add audio while Transparent -> auto-switches to VIDEO_MP4 (never silently drops sound),
            //    and explicit Transparent tap shows Keep Audio (MP4) switch banner; then export White MP4.
            composeRule.onNodeWithText("Back").performScrollTo().performClick()
            viewModel.handleAudioUri(wavUri)
            waitForConditionOrError(viewModel, timeoutMillis = 15_000) {
                viewModel.uiState.value.manifest.audios.isNotEmpty() && !viewModel.uiState.value.isBusy
            }
            assertEquals(ExportProfileId.VIDEO_MP4, viewModel.uiState.value.manifest.export.profile)
            assertFalse(viewModel.uiState.value.transparentBg)

            composeRule.onNodeWithText("Transparent").performClick()
            assertEquals(ExportProfileId.STANDARD_WEBP, viewModel.uiState.value.manifest.export.profile)
            composeRule.onNodeWithText("Transparent WebP stickers are silent in WhatsApp.").assertIsDisplayed()
            composeRule.onNodeWithText("Keep Audio (MP4)").performClick()
            assertEquals(ExportProfileId.VIDEO_MP4, viewModel.uiState.value.manifest.export.profile)

            composeRule.onNodeWithText("White").performClick()
            assertEquals(ExportProfileId.VIDEO_MP4, viewModel.uiState.value.manifest.export.profile)
            composeRule.onNodeWithContentDescription(exportDesc).performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 90_000) {
                viewModel.uiState.value.readyArtifact?.profile == ExportProfileId.VIDEO_MP4 && !viewModel.uiState.value.isBusy
            }
            val mp4File = File(context.cacheDir, "e2e_cutout_white.mp4").apply {
                writeBytes(checkNotNull(viewModel.uiState.value.readyArtifact).bytes)
            }
            try {
                verifyMp4TracksAndDuration(mp4File, expectedWidth = 400, expectedHeight = 400, expectedMs = 3_000)
            } finally {
                mp4File.delete()
            }

            // 5. Restore original background & verify direct "Black" tap on opaque image auto-removes + changes BG
            composeRule.onNodeWithText("Back").performScrollTo().performClick()
            composeRule.onNodeWithText("Restore BG").performClick()
            assertFalse(viewModel.uiState.value.hasBackgroundCutout)
            composeRule.onNodeWithText("Black").performClick()
            waitForConditionOrError(viewModel, timeoutMillis = 30_000) {
                viewModel.uiState.value.hasBackgroundCutout && !viewModel.uiState.value.isBusy
            }
            assertFalse(viewModel.uiState.value.transparentBg)
            assertEquals("#000000", viewModel.uiState.value.manifest.stickers.first().edit.matte_color)
        } finally {
            jpgFile.delete()
            wavFile.delete()
            viewModel.resetWorkspace()
        }
    }

    private fun waitForConditionOrError(
        viewModel: EditorViewModel,
        timeoutMillis: Long = 60_000,
        condition: () -> Boolean,
    ) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            viewModel.uiState.value.activeError?.let { err ->
                throw AssertionError("UI state entered activeError: ${err.message}", err)
            }
            condition()
        }
    }

    private fun verifyMp4TracksAndDuration(mp4File: File, expectedWidth: Int, expectedHeight: Int, expectedMs: Int) {
        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        try {
            retriever.setDataSource(mp4File.absolutePath)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            assertEquals(expectedWidth, w)
            assertEquals(expectedHeight, h)
            assertTrue("Expected MP4 duration near ${expectedMs}ms, got ${durMs}ms", durMs in (expectedMs - 250)..(expectedMs + 250))

            extractor.setDataSource(mp4File.absolutePath)
            var videoTrack = -1
            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) videoTrack = i
                if (mime.startsWith("audio/")) audioTrack = i
            }
            assertTrue("Missing video track in exported MP4", videoTrack >= 0)
            assertTrue("Missing audio track in exported MP4", audioTrack >= 0)

            extractor.selectTrack(videoTrack)
            var frameCount = 0
            var lastVideoPtsUs = 0L
            while (extractor.sampleTrackIndex >= 0) {
                lastVideoPtsUs = maxOf(lastVideoPtsUs, extractor.sampleTime)
                frameCount++
                extractor.advance()
            }
            val minFrames = ((expectedMs * 24) / 1000 * 0.5).toInt().coerceAtLeast(10)
            val minPtsUs = (expectedMs.toLong() * 1000L - 500_000L).coerceAtLeast(500_000L)
            assertTrue("Expected >= $minFrames video frames for ${expectedMs}ms @ 24fps, got $frameCount", frameCount >= minFrames)
            assertTrue("Expected last video PTS >= ${minPtsUs}us, got $lastVideoPtsUs", lastVideoPtsUs >= minPtsUs)
        } finally {
            runCatching { retriever.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Synthesizes a valid 3-frame transparent 160x80 GIF89a animation with 150ms per frame.
     */
    private fun buildAnimatedTransparentGif(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeShortLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShortLE(width)
        writeShortLE(height)
        // Global Color Table Flag=1, Color Res=1, Sort=0, Size=1 (4 colors)
        out.write(0x91)
        out.write(0) // bg color index
        out.write(0) // pixel aspect
        // 4 RGB palette entries: 0=transparent, 1=green, 2=blue, 3=yellow
        out.write(byteArrayOf(0, 0, 0, 37, 211.toByte(), 102, 40, 120, 240.toByte(), 250.toByte(), 200.toByte(), 40))

        // Netscape 2.0 infinite loop extension
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(3, 1, 0, 0, 0))

        for (frameIdx in 0 until 3) {
            // GCE: disposal=2 (restore bg), transparent flag=1, delay=15 (150ms), transparent idx=0
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x09, 15, 0, 0, 0))
            out.write(0x2C) // Image descriptor
            writeShortLE(0)
            writeShortLE(0)
            writeShortLE(width)
            writeShortLE(height)
            out.write(0) // no local color table

            // Uncompressed-safe 3-bit LZW stream (minCodeSize=2 => Clear=4, EOI=5)
            out.write(2)
            val lzwBytes = encodeFixed3BitLzw(width, height, frameIdx)
            var pos = 0
            while (pos < lzwBytes.size) {
                val block = minOf(255, lzwBytes.size - pos)
                out.write(block)
                out.write(lzwBytes, pos, block)
                pos += block
            }
            out.write(0) // block terminator
        }
        out.write(0x3B) // Trailer
        return out.toByteArray()
    }

    private fun encodeFixed3BitLzw(width: Int, height: Int, frameIdx: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var bitBuf = 0
        var bitCount = 0
        fun emit(code: Int) {
            bitBuf = bitBuf or ((code and 0x7) shl bitCount)
            bitCount += 3
            while (bitCount >= 8) {
                out.write(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }
        emit(4) // initial Clear
        var sinceClear = 0
        val fgColor = (frameIdx % 3) + 1
        for (y in 0 until height) {
            for (x in 0 until width) {
                val px = if (x in (20 + frameIdx * 35) until (60 + frameIdx * 35) && y in 15 until 65) fgColor else 0
                emit(px)
                sinceClear++
                if (sinceClear >= 2) {
                    emit(4) // Clear before LZW dictionary grows to 4-bit width
                    sinceClear = 0
                }
            }
        }
        emit(5) // EOI
        if (bitCount > 0) {
            out.write(bitBuf and 0xFF)
        }
        return out.toByteArray()
    }

    private fun buildPcmWav(durationMs: Int): ByteArray {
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
            buf.putShort((if ((i / 60) % 2 == 0) 7000 else -7000).toShort())
        }
        return buf.array()
    }
}
