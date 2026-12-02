package app.stiksound.core.network

import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

data class MyInstantsSearchResult(
    val title: String,
    val pageUrl: String,
    val mediaUrl: String?,
)

data class ResolvedMyInstantsSound(
    val pageUrl: String?,
    val mediaUrl: String,
    val title: String?,
    val bytes: ByteArray,
)

@Singleton
class MyInstantsRepository @Inject constructor(
    private val http: GuardedHttpClient,
) {
    private val directMediaPathRegex = Regex("^/media/sounds/[A-Za-z0-9._/%-]+\\.(?:mp3|wav|ogg|m4a)$", RegexOption.IGNORE_CASE)
    private val instantPagePathRegex = Regex("^(?:/[a-z]{2}(?:-[a-z]{2})?)?/instant/[A-Za-z0-9._-]+/?$", RegexOption.IGNORE_CASE)
    private val primaryBtnRegex = Regex("""play\(\s*['"]([^'"]+/media/sounds/[^'"]+\.(?:mp3|wav|ogg|m4a))['"]""", RegexOption.IGNORE_CASE)
    private val downloadLinkRegex = Regex("""href\s*=\s*['"]([^'"]*/media/sounds/[^'"]+\.(?:mp3|wav|ogg|m4a))['"]""", RegexOption.IGNORE_CASE)
    private val ogTitleRegex = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val titleTagRegex = Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
    private val instantCardSplitRegex = Regex("""<div\s+class=["']instant["'][^>]*>""")
    private val instantLinkRegex = Regex("""href=["']([^"']*/instant/[^"']+)["'][^>]*class=["'][^"']*instant-link[^"']*["'][^>]*>([^<]*)<|class=["'][^"']*instant-link[^"']*["'][^>]*href=["']([^"']*/instant/[^"']+)["'][^>]*>([^<]*)<""", RegexOption.IGNORE_CASE)
    private val localeRegex = Regex("^[a-z]{2}(?:-[a-z]{2})?$", RegexOption.IGNORE_CASE)

    fun validateMyInstantsUrl(rawUrl: String): URI {
        val uri = try {
            URI(rawUrl.trim())
        } catch (e: Exception) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Invalid URL syntax.", cause = e)
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Only HTTPS MyInstants URLs are allowed.")
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "URL credentials are forbidden.")
        }
        if (uri.port != -1 && uri.port != 443) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Non-443 port forbidden.")
        }
        val host = uri.host?.lowercase()
            ?: throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Missing URL host.")
        if (host !in Limits.ALLOWED_MYINSTANTS_HOSTS) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Host '$host' is not on the MyInstants allowlist.")
        }
        return uri
    }

    fun canResolve(rawUrl: String): Boolean {
        val uri = runCatching { validateMyInstantsUrl(rawUrl) }.getOrNull() ?: return false
        val path = uri.rawPath ?: return false
        return directMediaPathRegex.matches(path) || instantPagePathRegex.matches(path)
    }

    suspend fun search(query: String, locale: String = "en", limit: Int = 8): List<MyInstantsSearchResult> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty() || cleanQuery.length > 120) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Search query must be 1..120 characters.")
        }
        val cleanLocale = if (localeRegex.matches(locale)) locale.lowercase() else "en"
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())
        val searchUrl = "https://www.myinstants.com/$cleanLocale/search/?name=$encoded"

        val (_, htmlBytes) = http.fetchLimitedBytes(
            rawUrl = searchUrl,
            maxBytes = Limits.MAX_HTML_FETCH_BYTES,
            maxRedirects = Limits.MAX_REDIRECTS,
            validateUrl = ::validateMyInstantsUrl,
        )
        val html = htmlBytes.toString(StandardCharsets.UTF_8)
        return extractSearchResults(html, limit.coerceIn(1, 20))
    }

    suspend fun resolve(rawUrl: String): ResolvedMyInstantsSound {
        val uri = validateMyInstantsUrl(rawUrl)
        val path = uri.rawPath.orEmpty()
        if (directMediaPathRegex.matches(path)) {
            val (finalMediaUrl, audioBytes) = http.fetchLimitedBytes(
                rawUrl = uri.toASCIIString(),
                maxBytes = Limits.MAX_AUDIO_BYTES.toLong(),
                maxRedirects = Limits.MAX_REDIRECTS,
                validateUrl = ::validateMyInstantsUrl,
            )
            return ResolvedMyInstantsSound(null, finalMediaUrl, null, audioBytes)
        }

        if (!instantPagePathRegex.matches(path)) {
            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Unsupported MyInstants path.")
        }

        val canonicalPage = "https://${uri.host!!.lowercase()}$path"
        val (_, htmlBytes) = http.fetchLimitedBytes(
            rawUrl = canonicalPage,
            maxBytes = Limits.MAX_HTML_FETCH_BYTES,
            maxRedirects = Limits.MAX_REDIRECTS,
            validateUrl = ::validateMyInstantsUrl,
        )
        val html = htmlBytes.toString(StandardCharsets.UTF_8)
        val rawMedia = primaryBtnRegex.find(html)?.groupValues?.getOrNull(1)
            ?: downloadLinkRegex.find(html)?.groupValues?.getOrNull(1)
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "No audio media URL found on MyInstants page.")

        val resolvedMediaUri = URI(canonicalPage).resolve(rawMedia)
        validateMyInstantsUrl(resolvedMediaUri.toASCIIString())

        val rawTitle = ogTitleRegex.find(html)?.groupValues?.getOrNull(1)
            ?: titleTagRegex.find(html)?.groupValues?.getOrNull(1)
        val cleanTitle = rawTitle?.let { cleanTitleText(decodeEntities(it)) }?.takeIf { it.isNotEmpty() }

        val (finalMediaUrl, audioBytes) = http.fetchLimitedBytes(
            rawUrl = resolvedMediaUri.toASCIIString(),
            maxBytes = Limits.MAX_AUDIO_BYTES.toLong(),
            maxRedirects = Limits.MAX_REDIRECTS,
            validateUrl = ::validateMyInstantsUrl,
        )
        return ResolvedMyInstantsSound(canonicalPage, finalMediaUrl, cleanTitle, audioBytes)
    }

    internal fun extractSearchResults(html: String, limit: Int): List<MyInstantsSearchResult> {
        val cards = html.split(instantCardSplitRegex).drop(1)
        val out = ArrayList<MyInstantsSearchResult>(limit)
        val seen = HashSet<String>()

        for (card in cards) {
            if (out.size >= limit) break
            val m = instantLinkRegex.find(card) ?: continue
            val href = m.groupValues[1].ifEmpty { m.groupValues[3] }
            val titleRaw = m.groupValues[2].ifEmpty { m.groupValues[4] }
            val fullPage = runCatching {
                val u = validateMyInstantsUrl(URI("https://www.myinstants.com").resolve(href).toASCIIString())
                "https://www.myinstants.com${u.rawPath}"
            }.getOrNull() ?: continue
            if (!instantPagePathRegex.matches(URI(fullPage).rawPath.orEmpty()) || !seen.add(fullPage)) continue

            val rawMedia = primaryBtnRegex.find(card)?.groupValues?.getOrNull(1)
                ?: downloadLinkRegex.find(card)?.groupValues?.getOrNull(1)
            val fullMedia = rawMedia?.let { rel ->
                runCatching {
                    validateMyInstantsUrl(URI("https://www.myinstants.com").resolve(rel).toASCIIString()).toASCIIString()
                }.getOrNull()
            }
            val title = decodeEntities(titleRaw).trim().ifEmpty { "MyInstants Sound" }.take(120)
            out.add(MyInstantsSearchResult(title, fullPage, fullMedia))
        }
        return out
    }

    internal fun decodeEntities(text: String): String {
        var s = text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        s = Regex("&#(\\d+);").replace(s) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 1..0x10FFFF && !Character.isSurrogate(cp.toChar())) {
                String(Character.toChars(cp))
            } else {
                m.value
            }
        }
        s = Regex("&#x([0-9a-fA-F]+);").replace(s) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 1..0x10FFFF && !Character.isSurrogate(cp.toChar())) {
                String(Character.toChars(cp))
            } else {
                m.value
            }
        }
        return s
    }

    private fun cleanTitleText(raw: String): String =
        raw.replace(Regex("\\s*-\\s*Sound Button.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\|\\s*MyInstants.*$", RegexOption.IGNORE_CASE), "")
            .trim()
            .take(120)
}
