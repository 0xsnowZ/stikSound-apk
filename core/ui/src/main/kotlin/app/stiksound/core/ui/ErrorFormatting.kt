package app.stiksound.core.ui

import android.content.Context
import androidx.annotation.StringRes
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException

data class LocalizedErrorCopy(
    val title: String,
    val action: String,
)

private data class ErrorStringPair(
    @param:StringRes val titleRes: Int,
    @param:StringRes val actionRes: Int,
)

private fun stringPairFor(code: StikSoundErrorCode): ErrorStringPair = when (code) {
    StikSoundErrorCode.UNSUPPORTED_IMAGE -> ErrorStringPair(R.string.err_unsupported_image_title, R.string.err_unsupported_image_action)
    StikSoundErrorCode.ANIMATED_WEBP_UNSUPPORTED -> ErrorStringPair(R.string.err_animated_webp_unsupported_title, R.string.err_animated_webp_unsupported_action)
    StikSoundErrorCode.UNSUPPORTED_VIDEO -> ErrorStringPair(R.string.err_unsupported_video_title, R.string.err_unsupported_video_action)
    StikSoundErrorCode.UNSUPPORTED_AUDIO -> ErrorStringPair(R.string.err_unsupported_audio_title, R.string.err_unsupported_audio_action)
    StikSoundErrorCode.UNSUPPORTED_CODEC -> ErrorStringPair(R.string.err_unsupported_codec_title, R.string.err_unsupported_codec_action)
    StikSoundErrorCode.ENCODE_FAILED -> ErrorStringPair(R.string.err_encode_failed_title, R.string.err_encode_failed_action)
    StikSoundErrorCode.FILE_TOO_LARGE -> ErrorStringPair(R.string.err_file_too_large_title, R.string.err_file_too_large_action)
    StikSoundErrorCode.URL_REJECTED -> ErrorStringPair(R.string.err_url_rejected_title, R.string.err_url_rejected_action)
    StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE -> ErrorStringPair(R.string.err_unsupported_social_resource_title, R.string.err_unsupported_social_resource_action)
    StikSoundErrorCode.SOCIAL_AUTH_REQUIRED -> ErrorStringPair(R.string.err_social_auth_required_title, R.string.err_social_auth_required_action)
    StikSoundErrorCode.IMPORT_CANCELLED -> ErrorStringPair(R.string.err_import_cancelled_title, R.string.err_import_cancelled_action)
    StikSoundErrorCode.EXTRACTOR_UNAVAILABLE -> ErrorStringPair(R.string.err_extractor_unavailable_title, R.string.err_extractor_unavailable_action)
    StikSoundErrorCode.FFMPEG_UNAVAILABLE -> ErrorStringPair(R.string.err_ffmpeg_unavailable_title, R.string.err_ffmpeg_unavailable_action)
    StikSoundErrorCode.REMOTE_UNAVAILABLE -> ErrorStringPair(R.string.err_remote_unavailable_title, R.string.err_remote_unavailable_action)
    StikSoundErrorCode.TRIM_OUT_OF_RANGE -> ErrorStringPair(R.string.err_trim_out_of_range_title, R.string.err_trim_out_of_range_action)
    StikSoundErrorCode.STICKER_TOO_LARGE -> ErrorStringPair(R.string.err_sticker_too_large_title, R.string.err_sticker_too_large_action)
    StikSoundErrorCode.PACKAGE_INVALID -> ErrorStringPair(R.string.err_package_invalid_title, R.string.err_package_invalid_action)
    StikSoundErrorCode.EXPORT_UNSUPPORTED -> ErrorStringPair(R.string.err_export_unsupported_title, R.string.err_export_unsupported_action)
    StikSoundErrorCode.MICROPHONE_DENIED -> ErrorStringPair(R.string.err_microphone_denied_title, R.string.err_microphone_denied_action)
    StikSoundErrorCode.MICROPHONE_UNAVAILABLE -> ErrorStringPair(R.string.err_microphone_unavailable_title, R.string.err_microphone_unavailable_action)
    StikSoundErrorCode.CAMERA_DENIED -> ErrorStringPair(R.string.err_camera_denied_title, R.string.err_camera_denied_action)
    StikSoundErrorCode.CAMERA_UNAVAILABLE -> ErrorStringPair(R.string.err_camera_unavailable_title, R.string.err_camera_unavailable_action)
}

fun formatStikError(context: Context, error: Throwable): LocalizedErrorCopy {
    val stik = when (error) {
        is StikSoundException -> error
        else -> StikSoundException.fromPrefixedMessage(error.message)
    }
    val pair = stringPairFor(stik.code)
    return LocalizedErrorCopy(
        title = context.getString(pair.titleRes),
        action = context.getString(pair.actionRes),
    )
}
