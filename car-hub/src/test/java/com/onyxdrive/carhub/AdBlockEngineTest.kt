package com.onyxdrive.carhub

import com.onyxdrive.carhub.browser.BookmarkManager
import com.onyxdrive.carhub.youtube.AdBlockEngine
import com.onyxdrive.carhub.youtube.SponsorBlockClient
import com.onyxdrive.carhub.youtube.buildYouTubeSearchUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockEngineTest {

    @Test
    fun `blocks known ad domains and YouTube ad API endpoints`() {
        val blockedUrls = listOf(
            "https://googleads.g.doubleclick.net/pagead/id",
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            "https://www.googleadservices.com/pagead/conversion/12345/",
            "https://adservice.google.com.br/adsid/integrator.js",
            "https://ads.youtube.com/api/stats/ads?cpn=abc",
            "https://m.youtube.com/pagead/adview?ai=123",
            "https://www.youtube.com/api/stats/ads?docid=xyz",
            "https://www.youtube.com/get_midroll_info?v=abc",
            "https://www.youtube.com/ptracking?video_id=abc",
            "https://imasdk.googleapis.com/js/sdkloader/ima3.js",
            "https://rr2---sn-abc.googlevideo.com/videoplayback?expire=123&oad=1"
        )

        blockedUrls.forEach { url ->
            assertTrue("Expected blocked: $url", AdBlockEngine.shouldBlockUrl(url))
        }
    }

    @Test
    fun `preserves core YouTube playback pages scripts thumbnails and video streams`() {
        val allowedUrls = listOf(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/s/player/abc123/base.js",
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            "https://yt3.ggpht.com/ytc/avatar=s88-c-k-c0x00ffffff-no-rj",
            "https://rr2---sn-abc.googlevideo.com/videoplayback?expire=999999&itag=18&mime=video%2Fmp4",
            "https://www.netflix.com/browse",
            "https://globoplay.globo.com/"
        )

        allowedUrls.forEach { url ->
            assertFalse("Expected allowed: $url", AdBlockEngine.shouldBlockUrl(url))
        }
    }

    @Test
    fun `extracts YouTube video IDs from watch shorts embed live and youtu_be URLs`() {
        assertEquals("dQw4w9WgXcQ", AdBlockEngine.extractVideoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=12s"))
        assertEquals("dQw4w9WgXcQ", AdBlockEngine.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=test"))
        assertEquals("abcDEF_1234", AdBlockEngine.extractVideoId("https://www.youtube.com/shorts/abcDEF_1234"))
        assertEquals("xyz987-6543", AdBlockEngine.extractVideoId("https://www.youtube.com/embed/xyz987-6543?autoplay=1"))
        assertEquals("live1234567", AdBlockEngine.extractVideoId("https://www.youtube.com/live/live1234567"))
        assertNull(AdBlockEngine.extractVideoId("https://m.youtube.com/feed/subscriptions"))
        assertNull(AdBlockEngine.extractVideoId("https://www.netflix.com/watch/12345678"))
    }

    @Test
    fun `parses SponsorBlock JSON segments and builds skip JS`() {
        val json = """
            [
              {"UUID":"seg-1","category":"sponsor","segment":[12.5, 48.0]},
              {"UUID":"seg-2","category":"intro","segment":[0.0, 5.2]},
              {"UUID":"bad","category":"sponsor","segment":[30.0, 10.0]}
            ]
        """.trimIndent()

        val segments = SponsorBlockClient.parseSegmentsJson(json)
        assertEquals(2, segments.size)
        assertEquals("seg-1", segments[0].uuid)
        assertEquals(12.5, segments[0].startSec, 0.001)
        assertEquals(48.0, segments[0].endSec, 0.001)

        val js = SponsorBlockClient.buildAutoSkipJs(segments)
        assertTrue(js.contains("__onyxSponsorSegments"))
        assertTrue(js.contains("12.5"))
    }

    @Test
    fun `formats navigable URLs and resolves brand bookmark titles`() {
        assertEquals("https://globoplay.globo.com", BookmarkManager.formatNavigableUrl("globoplay.globo.com"))
        assertTrue(BookmarkManager.formatNavigableUrl("musica sertaneja").startsWith("https://www.google.com/search?q="))
        assertEquals("YouTube", BookmarkManager.displayTitleForUrl("https://m.youtube.com"))
        assertEquals("Netflix", BookmarkManager.displayTitleForUrl("https://www.netflix.com/br/"))
        assertEquals("Globoplay", BookmarkManager.displayTitleForUrl("https://globoplay.globo.com"))
        assertEquals("Prime Video", BookmarkManager.displayTitleForUrl("https://www.primevideo.com"))
        assertEquals("Twitch", BookmarkManager.displayTitleForUrl("https://m.twitch.tv"))
        assertEquals("Pluto TV", BookmarkManager.displayTitleForUrl("https://pluto.tv/br/live-tv"))
    }

    @Test
    fun `builds encoded YouTube mobile search URLs for PT-BR voice queries`() {
        assertEquals("https://m.youtube.com", buildYouTubeSearchUrl("   "))
        val url = buildYouTubeSearchUrl("música sertaneja ao vivo")
        assertTrue(url.startsWith("https://m.youtube.com/results?search_query="))
        assertTrue(url.contains("sertaneja"))
        assertFalse(url.contains(" "))
    }
}
