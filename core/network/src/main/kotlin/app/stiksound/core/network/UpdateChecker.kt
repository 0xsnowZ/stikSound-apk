package app.stiksound.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

data class AvailableRelease(
    val version: String,
    val releaseUrl: String,
)

@Serializable
private data class GitHubLatestReleaseDto(
    val tag_name: String = "",
    val html_url: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

@Singleton
class UpdateChecker @Inject constructor(
    private val http: GuardedHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val releasesFallback = "https://github.com/SilverFeit/StikSound/releases/latest"

    fun sanitizeReleaseUrl(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return releasesFallback
        val host = uri.host?.lowercase()
        val path = uri.rawPath.orEmpty()
        return if (uri.scheme.equals("https", true) &&
            host == "github.com" &&
            path.startsWith("/SilverFeit/StikSound/releases/")
        ) {
            uri.toASCIIString()
        } else {
            releasesFallback
        }
    }

    suspend fun checkLatestRelease(currentVersion: String): AvailableRelease? {
        val (_, bytes) = runCatching {
            http.fetchLimitedBytes(
                rawUrl = "https://api.github.com/repos/SilverFeit/StikSound/releases/latest",
                maxBytes = 256 * 1024L,
                maxRedirects = 0,
                acceptHeader = "application/vnd.github+json",
                validateUrl = { url ->
                    val uri = URI(url)
                    require(uri.scheme.equals("https", true) && uri.host.equals("api.github.com", true))
                    uri
                },
            )
        }.getOrNull() ?: return null

        val dto = runCatching {
            json.decodeFromString<GitHubLatestReleaseDto>(bytes.toString(StandardCharsets.UTF_8))
        }.getOrNull() ?: return null
        if (dto.draft || dto.prerelease) return null

        val remote = dto.tag_name.trim().removePrefix("v")
        if (compareSemver(remote, currentVersion.trim().removePrefix("v")) <= 0) return null
        return AvailableRelease(version = remote, releaseUrl = sanitizeReleaseUrl(dto.html_url))
    }

    fun compareSemver(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
