package app.stiksound.core.network

import app.stiksound.core.domain.SocialPlatform
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import java.net.URI

data class ClassifiedSocialUrl(
    val platform: SocialPlatform,
    val canonicalUrl: String,
    val videoId: String?,
    val isShortLink: Boolean,
)

object SocialUrlPolicy {
    private val igHosts = setOf("instagram.com", "www.instagram.com", "m.instagram.com", "instagr.am", "www.instagr.am")
    private val ttHosts = setOf("tiktok.com", "www.tiktok.com", "m.tiktok.com", "vm.tiktok.com", "vt.tiktok.com")
    private val blockedSuffixes = listOf(".localhost", ".local", ".internal", ".lan", ".home", ".arpa", ".onion")

    private val igShareRegex = Regex("^/share/(?:(?:reel|reels|p|r|v)/)?([A-Za-z0-9_-]{4,64})/?$", RegexOption.IGNORE_CASE)
    private val igContentRegex = Regex("^/(?:[A-Za-z0-9._-]+/)?(p|tv|reel|reels)/([A-Za-z0-9_-]{4,64})(?:/.*)?$", RegexOption.IGNORE_CASE)
    private val ttShortRegex = Regex("^/(?:t/)?([A-Za-z0-9_-]{4,32})/?$")
    private val ttVideoRegex = Regex("^/(?:@[A-Za-z0-9._-]+|share)/video/(\\d{6,30})/?$")
    private val ttEmbedRegex = Regex("^/embed(?:/v2)?/(\\d{6,30})/?$")

    fun detectPlatformHint(rawUrl: String): SocialPlatform? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.lowercase() ?: return null
        return when {
            host in igHosts -> SocialPlatform.INSTAGRAM
            host in ttHosts -> SocialPlatform.TIKTOK
            else -> null
        }
    }

    fun classify(rawUrl: String): ClassifiedSocialUrl {
        val uri = try {
            URI(rawUrl.trim())
        } catch (e: Exception) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Invalid social URL.", cause = e)
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Only HTTPS social URLs are allowed.")
        }
        if (!uri.userInfo.isNullOrEmpty() || (uri.port != -1 && uri.port != 443)) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Credentials and non-443 ports are forbidden.")
        }
        val host = uri.host?.lowercase()
            ?: throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Missing host.")
        if (host == "localhost" || blockedSuffixes.any { host.endsWith(it) } || '.' !in host) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Disallowed host: $host")
        }

        val path = uri.rawPath.orEmpty()
        if (host in igHosts) {
            val lower = path.lowercase()
            if (lower.startsWith("/stories/") || lower.startsWith("/explore/") ||
                lower.startsWith("/accounts/") || lower.startsWith("/reels/audio/") || lower.startsWith("/direct/")
            ) {
                throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE, "Unsupported Instagram path.")
            }
            if (host == "instagr.am" || host == "www.instagr.am") {
                val m = igContentRegex.find(path) ?: igShareRegex.find(path)
                val id = m?.groupValues?.lastOrNull()
                return ClassifiedSocialUrl(SocialPlatform.INSTAGRAM, "https://$host$path", id, true)
            }
            igShareRegex.find(path)?.let { m ->
                return ClassifiedSocialUrl(SocialPlatform.INSTAGRAM, "https://$host$path", m.groupValues[1], true)
            }
            igContentRegex.find(path)?.let { m ->
                val kind = if (m.groupValues[1].equals("reels", true)) "reel" else m.groupValues[1].lowercase()
                val id = m.groupValues[2]
                return ClassifiedSocialUrl(
                    SocialPlatform.INSTAGRAM,
                    "https://www.instagram.com/$kind/$id/",
                    id,
                    false,
                )
            }
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE, "Unsupported Instagram link.")
        }

        if (host in ttHosts) {
            val lower = path.lowercase()
            if (lower.startsWith("/photo/") || lower.startsWith("/live") || lower.startsWith("/music/") ||
                lower.startsWith("/tag/") || lower.startsWith("/discover") || lower.startsWith("/login")
            ) {
                throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE, "Unsupported TikTok path.")
            }
            if (host == "vm.tiktok.com" || host == "vt.tiktok.com" || lower.startsWith("/t/")) {
                val m = ttShortRegex.find(path)
                    ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE, "Invalid TikTok short link.")
                return ClassifiedSocialUrl(SocialPlatform.TIKTOK, "https://$host$path", m.groupValues[1], true)
            }
            ttVideoRegex.find(path)?.let { m ->
                return ClassifiedSocialUrl(SocialPlatform.TIKTOK, "https://$host$path", m.groupValues[1], false)
            }
            ttEmbedRegex.find(path)?.let { m ->
                return ClassifiedSocialUrl(SocialPlatform.TIKTOK, "https://www.tiktok.com/embed/v2/${m.groupValues[1]}", m.groupValues[1], false)
            }
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_SOCIAL_RESOURCE, "Unsupported TikTok link.")
        }

        throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Host '$host' is not Instagram or TikTok.")
    }
}
