package app.stiksound.core.network

import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.SocialPlatform
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import java.net.URI
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

data class ImportedSocialPhoto(
    val canonicalUrl: String,
    val postId: String?,
    val imageBytes: ByteArray,
    val fileName: String,
)

@Singleton
class InstagramPublicPhotoFetcher @Inject constructor(
    private val http: GuardedHttpClient,
) {
    private val ogImageRegex = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ogImageRevRegex = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:image["']""", RegexOption.IGNORE_CASE)

    fun isAllowedInstagramImageUrl(rawUrl: String): URI {
        val uri = URI(rawUrl.trim())
        if (!uri.scheme.equals("https", true) || !uri.userInfo.isNullOrEmpty() || (uri.port != -1 && uri.port != 443)) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Invalid Instagram CDN image URL.")
        }
        val host = uri.host?.lowercase()
            ?: throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Missing CDN host.")
        val allowed = host == "instagram.com" || host.endsWith(".instagram.com") ||
            host.endsWith(".cdninstagram.com") || host.endsWith(".fbcdn.net")
        if (!allowed) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Host '$host' is not an Instagram CDN host.")
        }
        return uri
    }

    suspend fun fetchPublicPhoto(rawUrl: String): ImportedSocialPhoto {
        val classified = SocialUrlPolicy.classify(rawUrl)
        if (classified.platform != SocialPlatform.INSTAGRAM) {
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE, "Not an Instagram link.")
        }

        val (finalPageUrl, htmlBytes) = http.fetchLimitedBytes(
            rawUrl = classified.canonicalUrl,
            maxBytes = Limits.MAX_HTML_FETCH_BYTES,
            maxRedirects = Limits.MAX_SOCIAL_REDIRECTS,
            userAgent = "curl/8.7.1",
            validateUrl = { url -> SocialUrlPolicy.classify(url); URI(url) },
        )
        val html = htmlBytes.toString(StandardCharsets.UTF_8)
        if (html.contains("/accounts/login") && !html.contains("og:image")) {
            throw StikSoundException(StikSoundErrorCode.SOCIAL_AUTH_REQUIRED, "Instagram post requires login.")
        }
        val rawImgUrl = ogImageRegex.find(html)?.groupValues?.getOrNull(1)
            ?: ogImageRevRegex.find(html)?.groupValues?.getOrNull(1)
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE, "No public image metadata found.")

        val decodedImgUrl = rawImgUrl.replace("&amp;", "&")
        val (_, imgBytes) = http.fetchLimitedBytes(
            rawUrl = decodedImgUrl,
            maxBytes = Limits.MAX_SOCIAL_PHOTO_BYTES,
            maxRedirects = Limits.MAX_REDIRECTS,
            userAgent = "curl/8.7.1",
            validateUrl = ::isAllowedInstagramImageUrl,
        )
        val id = classified.videoId ?: "post"
        return ImportedSocialPhoto(
            canonicalUrl = finalPageUrl,
            postId = classified.videoId,
            imageBytes = imgBytes,
            fileName = "ig_$id.jpg",
        )
    }
}
