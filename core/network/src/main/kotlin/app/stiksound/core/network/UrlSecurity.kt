package app.stiksound.core.network

import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

object IpAddressGuard {
    fun isDisallowedIp(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        return when (addr) {
            is Inet4Address -> isDisallowedIpv4(addr.address)
            is Inet6Address -> isDisallowedIpv6(addr)
            else -> true
        }
    }

    private fun isDisallowedIpv4(b: ByteArray): Boolean {
        val o0 = b[0].toInt() and 0xFF
        val o1 = b[1].toInt() and 0xFF
        val o2 = b[2].toInt() and 0xFF
        return when {
            o0 == 0 -> true // 0.0.0.0/8
            o0 == 10 -> true // RFC1918
            o0 == 127 -> true // loopback
            o0 == 169 && o1 == 254 -> true // link-local
            o0 == 172 && o1 in 16..31 -> true // RFC1918
            o0 == 192 && o1 == 168 -> true // RFC1918
            o0 == 100 && o1 in 64..127 -> true // CGNAT 100.64/10
            o0 == 192 && o1 == 0 && o2 == 0 -> true // 192.0.0/24
            o0 == 192 && o1 == 0 && o2 == 2 -> true // TEST-NET-1
            o0 == 198 && o1 in 18..19 -> true // benchmarking
            o0 == 198 && o1 == 51 && o2 == 100 -> true // TEST-NET-2
            o0 == 203 && o1 == 0 && o2 == 113 -> true // TEST-NET-3
            o0 >= 224 -> true // multicast & reserved
            else -> false
        }
    }

    private fun isDisallowedIpv6(addr: Inet6Address): Boolean {
        val b = addr.address
        // Check IPv4-mapped ::ffff:a.b.c.d
        val isV4Mapped = (0 until 10).all { b[it] == 0.toByte() } &&
            b[10] == 0xFF.toByte() && b[11] == 0xFF.toByte()
        if (isV4Mapped) {
            return isDisallowedIpv4(b.copyOfRange(12, 16))
        }
        val first = b[0].toInt() and 0xFF
        val second = b[1].toInt() and 0xFF
        if ((first and 0xFE) == 0xFC) return true // fc00::/7 ULA
        if (first == 0xFE && (second and 0xC0) == 0x80) return true // fe80::/10 link-local
        if (first == 0xFE && (second and 0xC0) == 0xC0) return true // fec0::/10 site-local
        if (first == 0x20 && second == 0x01 && (b[2].toInt() and 0xFF) == 0x0D && (b[3].toInt() and 0xFF) == 0xB8) {
            return true // 2001:db8::/32 documentation
        }
        return false
    }
}

object PublicIpDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val resolved = Dns.SYSTEM.lookup(hostname)
        if (resolved.isEmpty()) {
            throw UnknownHostException("url-rejected: DNS lookup returned no addresses for $hostname")
        }
        for (ip in resolved) {
            if (IpAddressGuard.isDisallowedIp(ip)) {
                throw UnknownHostException("url-rejected: Disallowed non-public IP resolved for $hostname")
            }
        }
        // Prefer IPv4 first to avoid broken IPv6 NAT64 stalls while keeping IPv6 fallback
        val v4 = resolved.filterIsInstance<Inet4Address>()
        val v6 = resolved.filterIsInstance<Inet6Address>()
        return v4 + v6
    }
}

@Singleton
class GuardedHttpClient @Inject constructor() {
    val client: OkHttpClient = OkHttpClient.Builder()
        .dns(PublicIpDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(Limits.FETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(Limits.FETCH_TIMEOUT_MS + 5_000L, TimeUnit.MILLISECONDS)
        .build()

    suspend fun fetchLimitedBytes(
        rawUrl: String,
        maxBytes: Long,
        maxRedirects: Int,
        userAgent: String = "StikSound-Android/2.0",
        acceptHeader: String? = null,
        validateUrl: (String) -> URI,
    ): Pair<String, ByteArray> = withContext(Dispatchers.IO) {
        var currentUrl = validateUrl(rawUrl).toASCIIString()

        for (hop in 0..maxRedirects) {
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", userAgent)
                .get()
            if (acceptHeader != null) {
                reqBuilder.header("Accept", acceptHeader)
            }

            try {
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code in 300..399) {
                        val location = resp.header("Location")
                            ?: throw StikSoundException(StikSoundErrorCode.REMOTE_UNAVAILABLE, "Redirect missing Location header.")
                        if (hop >= maxRedirects) {
                            throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Too many HTTP redirects.")
                        }
                        val nextUri = URI(currentUrl).resolve(location)
                        currentUrl = validateUrl(nextUri.toASCIIString()).toASCIIString()
                        return@use
                    }

                    if (!resp.isSuccessful) {
                        throw StikSoundException(
                            StikSoundErrorCode.REMOTE_UNAVAILABLE,
                            "Remote server returned HTTP ${resp.code}.",
                        )
                    }

                    val body = resp.body
                    val contentLen = body.contentLength()
                    if (contentLen > maxBytes) {
                        throw StikSoundException(
                            StikSoundErrorCode.FILE_TOO_LARGE,
                            "Remote payload ($contentLen bytes) exceeds $maxBytes byte limit.",
                        )
                    }

                    val out = ByteArrayOutputStream(
                        if (contentLen in 1..Int.MAX_VALUE) contentLen.toInt().coerceAtMost(256 * 1024) else 32 * 1024,
                    )
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    body.byteStream().use { stream ->
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) {
                                throw StikSoundException(
                                    StikSoundErrorCode.FILE_TOO_LARGE,
                                    "Remote payload exceeded $maxBytes byte limit.",
                                )
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    return@withContext currentUrl to out.toByteArray()
                }
            } catch (e: StikSoundException) {
                throw e
            } catch (e: UnknownHostException) {
                val msg = e.message.orEmpty()
                if (msg.contains("url-rejected")) {
                    throw StikSoundException(StikSoundErrorCode.URL_REJECTED, msg, cause = e)
                }
                throw StikSoundException(StikSoundErrorCode.REMOTE_UNAVAILABLE, "Network error: $msg", cause = e)
            } catch (e: Exception) {
                throw StikSoundException(StikSoundErrorCode.REMOTE_UNAVAILABLE, "Network error: ${e.message}", cause = e)
            }
        }

        throw StikSoundException(StikSoundErrorCode.URL_REJECTED, "Too many redirects.")
    }
}
