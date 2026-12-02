package app.stiksound.core.network

import app.stiksound.core.domain.SocialPlatform
import app.stiksound.core.domain.StikSoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class NetworkSecurityTest {
    @Test
    fun `IpAddressGuard rejects private loopback CGNAT ULA and accepts public IPs`() {
        listOf(
            "127.0.0.1",
            "10.0.0.1",
            "172.16.5.4",
            "192.168.1.10",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "224.0.0.1",
            "::1",
            "fe80::1",
            "fc00::1",
            "fd12:3456::1",
            "2001:db8::1",
            "::ffff:127.0.0.1",
            "::ffff:10.0.0.2",
        ).forEach { ip ->
            assertTrue("Expected $ip to be disallowed", IpAddressGuard.isDisallowedIp(InetAddress.getByName(ip)))
        }

        assertFalse(IpAddressGuard.isDisallowedIp(InetAddress.getByName("104.18.2.3")))
        assertFalse(IpAddressGuard.isDisallowedIp(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test
    fun `SocialUrlPolicy aligns instagr_am hint and classifier and rejects stories`() {
        assertEquals(SocialPlatform.INSTAGRAM, SocialUrlPolicy.detectPlatformHint("https://instagr.am/p/AbCd123/"))
        val igShort = SocialUrlPolicy.classify("https://instagr.am/p/AbCd123/")
        assertEquals(SocialPlatform.INSTAGRAM, igShort.platform)
        assertTrue(igShort.isShortLink)

        val igReel = SocialUrlPolicy.classify("https://www.instagram.com/reels/XYZ987/")
        assertEquals("https://www.instagram.com/reel/XYZ987/", igReel.canonicalUrl)

        val ttVideo = SocialUrlPolicy.classify("https://www.tiktok.com/@user1/video/7170520270497680683")
        assertEquals(SocialPlatform.TIKTOK, ttVideo.platform)
        assertEquals("7170520270497680683", ttVideo.videoId)

        assertThrows(StikSoundException::class.java) {
            SocialUrlPolicy.classify("https://www.instagram.com/stories/user/12345/")
        }
        assertThrows(StikSoundException::class.java) {
            SocialUrlPolicy.classify("http://www.tiktok.com/@a/video/123456")
        }
        assertNull(SocialUrlPolicy.detectPlatformHint("https://example.com/reel/abc"))
    }

    @Test
    fun `MyInstantsRepository validates host allowlist and decodes entities safely`() {
        val repo = MyInstantsRepository(GuardedHttpClient())
        assertTrue(repo.canResolve("https://www.myinstants.com/en/instant/vine-boom-sound-70972/"))
        assertFalse(repo.canResolve("https://evil.com/media/sounds/boom.mp3"))
        assertEquals("Test & &#99999999; Boom", repo.decodeEntities("Test &amp; &#99999999; Boom"))
    }

    @Test
    fun `UpdateChecker sanitizes release URL strictly by host and path`() {
        val checker = UpdateChecker(GuardedHttpClient())
        assertEquals(
            "https://github.com/SilverFeit/StikSound/releases/tag/v2.1.0",
            checker.sanitizeReleaseUrl("https://github.com/SilverFeit/StikSound/releases/tag/v2.1.0"),
        )
        assertEquals(
            "https://github.com/SilverFeit/StikSound/releases/latest",
            checker.sanitizeReleaseUrl("https://github.com.evil.com/SilverFeit/StikSound/releases/tag/v2.1.0"),
        )
        assertTrue(checker.compareSemver("2.1.0", "2.0.0") > 0)
        assertEquals(0, checker.compareSemver("2.0.0", "2.0.0"))
    }
}
