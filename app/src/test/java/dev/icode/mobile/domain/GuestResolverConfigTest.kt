package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestResolverConfigTest {

    @Test
    fun `isManaged recognises missing, blank, legacy pre-header, v0_4_0, and current headers`() {
        assertTrue(GuestResolverConfig.isManaged(null))
        assertTrue(GuestResolverConfig.isManaged(""))
        assertTrue(GuestResolverConfig.isManaged("   \n"))
        assertTrue(GuestResolverConfig.isManaged("nameserver 8.8.8.8\nnameserver 8.8.4.4\n"))
        assertTrue(
            GuestResolverConfig.isManaged(
                "# Managed by iCode: Android gives the runtime no resolver of its own. Written at install and Repair.\n" +
                    "nameserver 8.8.8.8\n" +
                    "nameserver 8.8.4.4\n",
            ),
        )
        assertTrue(
            GuestResolverConfig.isManaged(
                "\uFEFF# Managed by iCode: tracks Android's active DNS.\nnameserver 127.0.0.53\n",
            ),
        )
    }

    @Test
    fun `isManaged respects user-edited resolv conf without managed header`() {
        assertFalse(GuestResolverConfig.isManaged("nameserver 10.0.0.2\n"))
        assertFalse(GuestResolverConfig.isManaged("# Custom corporate DNS\nnameserver 172.16.0.53\n"))
    }

    @Test
    fun `render in proxy mode emits loopback stub and sanitized search domains`() {
        val text = GuestResolverConfig.render(
            proxyActive = true,
            hostDnsServers = listOf("fe80::1%wlan0", "110.44.112.245"),
            rawSearchDomains = "corp.local, home.arpa.  bad host\n",
        )
        val lines = text.trimEnd().lines()
        assertTrue(lines.first().startsWith(GuestResolverConfig.MANAGED_PREFIX))
        assertEquals("search corp.local home.arpa bad host", lines[1])
        assertEquals("nameserver 127.0.0.53", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun `sanitizeFallbackServers strips scoped link-local ipv6 from Infinix Android 14 dumpsys`() {
        val sanitized = GuestResolverConfig.sanitizeFallbackServers(
            listOf(
                "fe80::1%wlan0",
                "fe80::abcd:1234",
                "110.44.112.245",
                "110.44.113.245",
                "110.44.112.245",
            ),
        )
        assertEquals(listOf("110.44.112.245", "110.44.113.245"), sanitized)
    }

    @Test
    fun `sanitizeFallbackServers drops unusable addresses and unwraps ipv4-mapped ipv6`() {
        val sanitized = GuestResolverConfig.sanitizeFallbackServers(
            listOf(
                "0.0.0.0",
                "127.0.0.1",
                "127.0.0.53",
                "224.0.0.251",
                "::",
                "::1",
                "ff02::1",
                "1.2.3.4:5353",
                "not-an-ip",
                "::ffff:192.168.1.1",
                "2001:4860:4860::8888",
            ),
        )
        assertEquals(listOf("192.168.1.1", "2001:4860:4860::8888"), sanitized)
    }

    @Test
    fun `sanitizeFallbackServers caps at 3 and preserves an ipv4 entry when ipv6 fills top slots`() {
        val sanitized = GuestResolverConfig.sanitizeFallbackServers(
            listOf(
                "2001:db8::1",
                "2001:db8::2",
                "2001:db8::3",
                "10.0.0.1",
            ),
        )
        assertEquals(listOf("2001:db8::1", "2001:db8::2", "10.0.0.1"), sanitized)
    }

    @Test
    fun `render in fallback mode uses public dns only when host provides zero usable servers`() {
        val text = GuestResolverConfig.render(
            proxyActive = false,
            hostDnsServers = listOf("fe80::1%wlan0"),
            rawSearchDomains = null,
        )
        val lines = text.trimEnd().lines()
        assertEquals("nameserver 1.1.1.1", lines[1])
        assertEquals("nameserver 8.8.8.8", lines[2])
    }

    @Test
    fun `sanitizeSearchDomains rejects invalid labels and deduplicates case-insensitively`() {
        val domains = GuestResolverConfig.sanitizeSearchDomains(
            "Example.COM, example.com, -bad.local, good_sub.corp.net, a..b, ok1, ok2, ok3, ok4, ok5, ok6",
        )
        assertEquals(listOf("Example.COM", "good_sub.corp.net", "ok1", "ok2", "ok3", "ok4"), domains)
    }
}
