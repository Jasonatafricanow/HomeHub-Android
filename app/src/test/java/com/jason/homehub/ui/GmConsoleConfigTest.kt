package com.jason.homehub.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmConsoleConfigTest {
    @Test
    fun resolveUrl_returnsExpectedPrimaryAndFallbackSources() {
        assertEquals(
            "https://admin.example.com/admin/?embed=1",
            GmConsoleConfig.resolveUrl(GmSource.HTTPS),
        )
        assertEquals(
            "http://192.0.2.20/admin/?embed=1",
            GmConsoleConfig.resolveUrl(GmSource.DIRECT_IP),
        )
        assertEquals(
            "http://192.0.2.20:8080/admin/?embed=1",
            GmConsoleConfig.resolveUrl(GmSource.DIRECT_IP, "http://192.0.2.20:8080/admin/"),
        )
    }

    @Test
    fun normalizeDirectUrl_fallsBackWhenInvalid_andEnsuresEmbed() {
        assertEquals(GmConsoleConfig.DEFAULT_DIRECT_URL, GmConsoleConfig.normalizeDirectUrl(""))
        assertEquals(GmConsoleConfig.DEFAULT_DIRECT_URL, GmConsoleConfig.normalizeDirectUrl("not-a-url"))
        assertEquals(GmConsoleConfig.DEFAULT_DIRECT_URL, GmConsoleConfig.normalizeDirectUrl("javascript:alert(1)"))
        assertEquals(
            "http://192.0.2.20/admin/?embed=1",
            GmConsoleConfig.normalizeDirectUrl("http://192.0.2.20/admin"),
        )
    }

    @Test
    fun ensureEmbedQueryIfAdmin_appendsEmbedOnlyWhenMissingOnAdminEntry() {
        assertEquals(
            "https://admin.example.com/admin/?embed=1",
            GmConsoleConfig.ensureEmbedQueryIfAdmin("https://admin.example.com/admin/"),
        )
        assertEquals(
            "https://admin.example.com/admin/?embed=1",
            GmConsoleConfig.ensureEmbedQueryIfAdmin("https://admin.example.com/admin"),
        )
        assertEquals(
            "http://192.0.2.20/admin/?tab=story&embed=1#top",
            GmConsoleConfig.ensureEmbedQueryIfAdmin("http://192.0.2.20/admin/?tab=story#top"),
        )
        assertNull(GmConsoleConfig.ensureEmbedQueryIfAdmin("https://admin.example.com/admin/?embed=1"))
        assertNull(GmConsoleConfig.ensureEmbedQueryIfAdmin("https://admin.example.com/api/admin/overview"))
    }

    @Test
    fun extractOrigin_andAllowedHosts_workCorrectly() {
        assertEquals("https://admin.example.com", GmConsoleConfig.extractOrigin("https://admin.example.com/admin/?embed=1"))
        assertEquals("http://192.0.2.20", GmConsoleConfig.extractOrigin("http://192.0.2.20/admin/?embed=1"))
        assertEquals("http://192.0.2.20:8080", GmConsoleConfig.extractOrigin("http://192.0.2.20:8080/admin/"))
        assertNull(GmConsoleConfig.extractOrigin("ftp://example.com/file"))

        assertTrue(GmConsoleConfig.isAllowedInAppHost("https://admin.example.com/admin/?embed=1"))
        assertTrue(GmConsoleConfig.isAllowedInAppHost("https://sub.admin.example.com/api/health"))
        assertTrue(GmConsoleConfig.isAllowedInAppHost("http://192.0.2.20/admin/?embed=1"))
        assertFalse(GmConsoleConfig.isAllowedInAppHost("https://phish.example.org/phish"))
    }

    @Test
    fun maybeUpgradePrimaryHttps_upgradesOnlyPrimaryDomain() {
        assertEquals(
            "https://admin.example.com/admin/?embed=1",
            GmConsoleConfig.maybeUpgradePrimaryHttps("http://admin.example.com/admin/?embed=1"),
        )
        assertNull(GmConsoleConfig.maybeUpgradePrimaryHttps("https://admin.example.com/admin/?embed=1"))
        assertNull(GmConsoleConfig.maybeUpgradePrimaryHttps("http://192.0.2.20/admin/?embed=1"))
    }

    @Test
    fun cookieCleanup_parsesNamesAndGeneratesScopedDirectives() {
        val names = GmConsoleConfig.parseCookieNames("gm_session=abc123; theme=dark; gm_session=dup")
        assertEquals(listOf("gm_session", "theme"), names)

        val httpsDirectives = GmConsoleConfig.buildCookieClearDirectives("gm_session", "https://admin.example.com")
        assertTrue(httpsDirectives.any { it.contains("Path=/admin") && it.contains("Secure") })
        assertTrue(httpsDirectives.any { it.contains("Domain=.admin.example.com") && it.contains("Max-Age=0") })

        val ipDirectives = GmConsoleConfig.buildCookieClearDirectives("gm_session", "http://192.0.2.20")
        assertTrue(ipDirectives.any { it.contains("Path=/admin") && it.contains("Max-Age=0") })
        assertFalse(ipDirectives.any { it.contains("Domain=.") })
        assertFalse(ipDirectives.any { it.contains("Secure") })

        val origins = GmConsoleConfig.cookieCleanupOrigins()
        assertEquals(listOf("https://admin.example.com", "http://192.0.2.20"), origins)
    }
}
