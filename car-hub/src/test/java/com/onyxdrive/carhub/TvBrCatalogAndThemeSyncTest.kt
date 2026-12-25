package com.onyxdrive.carhub

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.onyxdrive.carhub.browser.WebViewThemeSync
import com.onyxdrive.carhub.iptv.IptvChannel
import com.onyxdrive.carhub.iptv.IptvRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TvBrCatalogAndThemeSyncTest {

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    @Test
    fun `CHROME_MOBILE_UA matches authentic Chrome 133 Mobile without wv WebView token`() {
        val ua = WebViewThemeSync.CHROME_MOBILE_UA
        assertEquals(
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.6943.137 Mobile Safari/537.36",
            ua
        )
        assertFalse("UA must NOT contain '; wv)' token", ua.contains("; wv"))
        assertFalse("UA must NOT contain standalone wv token", Regex("\\bwv\\b").containsMatchIn(ua))
    }

    @Test
    fun `computeYouTubePrefCookie toggles f6=400 dark vs light while preserving existing params`() {
        assertEquals("f6=400", WebViewThemeSync.computeYouTubePrefCookie(null, isDark = true))
        assertEquals("f6=8", WebViewThemeSync.computeYouTubePrefCookie(null, isDark = false))

        val darkFromExisting = WebViewThemeSync.computeYouTubePrefCookie(
            existingPref = "tz=America.Sao_Paulo&hl=pt&f6=8",
            isDark = true
        )
        assertEquals("tz=America.Sao_Paulo&hl=pt&f6=400", darkFromExisting)

        val lightFromDark = WebViewThemeSync.computeYouTubePrefCookie(
            existingPref = "PREF=tz=America.Sao_Paulo&f6=400&gl=BR",
            isDark = false
        )
        assertTrue(lightFromDark.contains("tz=America.Sao_Paulo"))
        assertTrue(lightFromDark.contains("gl=BR"))
        assertTrue(lightFromDark.contains("f6=8"))
        assertFalse(lightFromDark.contains("f6=400"))
    }

    @Test
    fun `buildThemeInjectionJs updates colorScheme and YouTube html dark ytm-app state`() {
        val ytDark = WebViewThemeSync.buildThemeInjectionJs(isDark = true, isYouTube = true)
        assertTrue(ytDark.contains("colorScheme = 'dark'"))
        assertTrue(ytDark.contains("setAttribute('dark', '')"))
        assertTrue(ytDark.contains("ytm-app"))

        val ytLight = WebViewThemeSync.buildThemeInjectionJs(isDark = false, isYouTube = true)
        assertTrue(ytLight.contains("colorScheme = 'light'"))
        assertTrue(ytLight.contains("removeAttribute('dark')"))
        assertTrue(ytLight.contains("ytm-app"))

        val webDark = WebViewThemeSync.buildThemeInjectionJs(isDark = true, isYouTube = false)
        assertTrue(webDark.contains("colorScheme = 'dark'"))
        assertFalse(webDark.contains("ytm-app"))
    }

    @Test
    fun `hasSessionCookieTokens detects active Google YouTube login cookies accurately`() {
        assertTrue(WebViewThemeSync.hasSessionCookieTokens("VISITOR_INFO1_LIVE=abc; SAPISID=12345/abcdef"))
        assertTrue(WebViewThemeSync.hasSessionCookieTokens("__Secure-3PSID=g.a000xyz123"))
        assertTrue(WebViewThemeSync.hasSessionCookieTokens("LOGIN_INFO=AFmmF2swRQIhALongToken12345"))

        assertFalse(WebViewThemeSync.hasSessionCookieTokens(null))
        assertFalse(WebViewThemeSync.hasSessionCookieTokens("PREF=f6=400; VISITOR_INFO1_LIVE=abc"))
        assertFalse(WebViewThemeSync.hasSessionCookieTokens("SAPISID=deleted; LOGIN_INFO=short"))
    }

    @Test
    fun `smooth scroll and YouTube Data Saver JS builders emit valid scripts`() {
        assertEquals(
            "window.scrollBy({top: -360, behavior: 'smooth'});",
            WebViewThemeSync.buildSmoothScrollJs(-360)
        )
        assertEquals(
            "window.scrollBy({top: 360, behavior: 'smooth'});",
            WebViewThemeSync.buildSmoothScrollJs(360)
        )
        assertTrue(WebViewThemeSync.buildYouTubeQualityJs(true).contains("'medium'"))
        assertTrue(WebViewThemeSync.buildYouTubeQualityJs(false).contains("'auto'"))
    }

    @Test
    fun `DEFAULT_FREE_CHANNELS removes legacy foreign demos and curates real BR SC catalog`() {
        val catalog = IptvRepository.DEFAULT_FREE_CHANNELS
        val names = catalog.map { it.name }

        // Legacy demo/foreign channels must be completely removed
        val forbidden = listOf("NASA", "DW News", "NHK", "Big Buck Bunny", "Sintel")
        forbidden.forEach { banned ->
            assertFalse(
                "Legacy channel '$banned' must be removed from DEFAULT_FREE_CHANNELS",
                names.any { it.contains(banned, ignoreCase = true) }
            )
        }

        // All 12 required curated BR & SC channels must exist
        val required = listOf(
            "NSC TV (Globo SC 12.1)",
            "NDTV (Record SC 4.1)",
            "SCC SBT (SBT SC 45.1)",
            "TVBV (Band SC 9.1)",
            "Record News SC (6.1)",
            "TV UFSC / TV Brasil (63.1)",
            "TVC Panorama / TV Cultura (14.1)",
            "RedeTV! Sul (18.1)",
            "CNN Brasil",
            "Jovem Pan News",
            "SBT News",
            "CazéTV"
        )
        required.forEach { expected ->
            assertTrue("Missing required BR/SC channel: $expected", expected in names)
        }

        // All 4 target groups must be populated
        val groups = catalog.map { it.group }.toSet()
        assertTrue(IptvRepository.GROUP_SC_REGIONAIS in groups)
        assertTrue(IptvRepository.GROUP_NACIONAIS in groups)
        assertTrue(IptvRepository.GROUP_NOTICIAS in groups)
        assertTrue(IptvRepository.GROUP_PLUTO_GRATUITOS in groups)

        // NSC TV must be configured for hybrid Globoplay web player + channel 12.1
        val nsc = catalog.first { it.name.contains("NSC TV") }
        assertEquals("12.1", nsc.channelNumber)
        assertTrue(nsc.preferWebPlayer)
        assertTrue(nsc.fallbackWebUrl.orEmpty().contains("globoplay.globo.com"))
    }

    @Test
    fun `encodeChannels and decodeChannels preserve extended hybrid channel fields`() {
        val encoded = IptvRepository.encodeChannels(IptvRepository.DEFAULT_FREE_CHANNELS)
        val decoded = IptvRepository.decodeChannels(encoded)

        assertEquals(IptvRepository.DEFAULT_FREE_CHANNELS.size, decoded.size)
        val nsc = decoded.first { it.id == "br_sc_nsc_globo" }
        assertEquals("12.1", nsc.channelNumber)
        assertTrue(nsc.preferWebPlayer)
        assertEquals("https://globoplay.globo.com/tv-globo/ao-vivo/6120663/", nsc.fallbackWebUrl)
    }

    @Test
    fun `checkStreamHealth and syncPublicBrCatalog filter dead streams and persist healthy BR streams`() = runTest {
        val mockM3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="br.healthy.1" group-title="News",Canal BR Online
            https://mock.tv/healthy.m3u8
            #EXTINF:-1 tvg-id="br.ranged.2" group-title="Regional",Canal SC Ranged
            https://mock.tv/ranged.m3u8
            #EXTINF:-1 tvg-id="br.dead.3" group-title="News",Canal Offline 404
            https://mock.tv/offline.m3u8
            #EXTINF:-1 tvg-id="br.html.4" group-title="News",Canal HTML Erro
            https://mock.tv/html-error.m3u8
        """.trimIndent()

        val mockInterceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url == "https://mock.iptv/br.m3u" -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(mockM3u.toResponseBody("application/x-mpegURL".toMediaType()))
                    .build()

                url == "https://mock.tv/healthy.m3u8" -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/vnd.apple.mpegurl")
                    .body("#EXTM3U".toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                    .build()

                url == "https://mock.tv/ranged.m3u8" && req.method == "HEAD" -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(405)
                    .message("Method Not Allowed")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()

                url == "https://mock.tv/ranged.m3u8" && req.method == "GET" -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Type", "application/vnd.apple.mpegurl")
                    .body("#EXTM3U".toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                    .build()

                url == "https://mock.tv/html-error.m3u8" -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "text/html; charset=utf-8")
                    .body("<html>Blocked</html>".toResponseBody("text/html".toMediaType()))
                    .build()

                else -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("Not Found".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }

        val client = OkHttpClient.Builder().addInterceptor(mockInterceptor).build()
        val dataStore = InMemoryPreferencesDataStore()
        val repo = IptvRepository(
            dataStore = dataStore,
            httpClient = client,
            publicBrCatalogUrl = "https://mock.iptv/br.m3u"
        )

        // Direct checkStreamHealth verification
        assertTrue(repo.checkStreamHealth("https://mock.tv/healthy.m3u8"))
        assertTrue(repo.checkStreamHealth("https://mock.tv/ranged.m3u8"))
        assertFalse(repo.checkStreamHealth("https://mock.tv/offline.m3u8"))
        assertFalse(repo.checkStreamHealth("https://mock.tv/html-error.m3u8"))
        assertFalse(repo.checkStreamHealth("rtsp://unsupported.stream/live"))

        // syncPublicBrCatalog verification
        val syncResult = repo.syncPublicBrCatalog()
        assertTrue("Expected syncPublicBrCatalog to succeed", syncResult.isSuccess)
        assertEquals(2, syncResult.getOrNull())

        val stored = repo.channelsFlow.first()
        assertTrue(stored.any { it.url == "https://mock.tv/healthy.m3u8" })
        assertTrue(stored.any { it.url == "https://mock.tv/ranged.m3u8" })
        assertFalse(stored.any { it.url == "https://mock.tv/offline.m3u8" })
        assertFalse(stored.any { it.url == "https://mock.tv/html-error.m3u8" })
        // Curated SC regionals remain preserved
        assertTrue(stored.any { it.name.contains("NSC TV") })
    }

    @Test
    fun `detects legacy demo catalog for automatic BR SC migration`() {
        val legacy = listOf(
            IptvChannel("free_nasa_public", "NASA TV", "https://example.org/nasa.m3u8"),
            IptvChannel("free_dw_news", "DW News", "https://example.org/dw.m3u8")
        )
        assertTrue(IptvRepository.isLegacyDemoCatalog(legacy))
        assertFalse(IptvRepository.isLegacyDemoCatalog(IptvRepository.DEFAULT_FREE_CHANNELS))
    }
}
