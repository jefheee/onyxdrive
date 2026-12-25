package com.onyxdrive.carhub

import com.onyxdrive.carhub.iptv.IptvChannel
import com.onyxdrive.carhub.iptv.M3uParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uParserTest {

    @Test
    fun `parses standard EXTM3U with tvg-logo group-title HLS and DASH streams`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="nasa.us" tvg-name="NASA TV" tvg-logo="https://cdn.example.org/nasa.png" group-title="Ciência",NASA TV Public
            https://ntv1.akamaized.net/hls/live/2014075/NASA-NTV1-HLS/master.m3u8
            #EXTINF:-1 tvg-id="sintel.dash" tvg-logo="https://cdn.example.org/sintel.png" group-title="Testes",Sintel Open Movie
            https://storage.googleapis.com/shaka-demo-assets/sintel/dash.mpd
        """.trimIndent()

        val channels = M3uParser.parse(m3u)

        assertEquals(2, channels.size)
        assertEquals("nasa.us", channels[0].id)
        assertEquals("NASA TV Public", channels[0].name)
        assertEquals("https://ntv1.akamaized.net/hls/live/2014075/NASA-NTV1-HLS/master.m3u8", channels[0].url)
        assertEquals("Ciência", channels[0].group)
        assertEquals("https://cdn.example.org/nasa.png", channels[0].logoUrl)

        assertEquals("sintel.dash", channels[1].id)
        assertEquals("Sintel Open Movie", channels[1].name)
        assertEquals("https://storage.googleapis.com/shaka-demo-assets/sintel/dash.mpd", channels[1].url)
        assertEquals("Testes", channels[1].group)
    }

    @Test
    fun `handles UTF-8 BOM CRLF EXTGRP logo-url base and commas inside quoted attributes`() {
        val m3u = "\uFEFF#EXTM3U logo-url=\"https://logos.example.org/icons\"\r\n" +
            "#EXTINF:-1 tvg-logo=\"dw.png\" group-title=\"News, World\",DW News HD\r\n" +
            "#EXTVLCOPT:http-user-agent=OnyxDrive\r\n" +
            "https://dwamdstream102.akamaized.net/hls/live/2015525/dwstream102/index.m3u8\r\n" +
            "#EXTINF:-1,Canal Regional\r\n" +
            "#EXTGRP:Abertos BR\r\n" +
            "http://stream.example.org/live/regional.m3u8\r\n"

        val channels = M3uParser.parse(m3u)

        assertEquals(2, channels.size)
        assertEquals("DW News HD", channels[0].name)
        assertEquals("News, World", channels[0].group)
        assertEquals("https://logos.example.org/icons/dw.png", channels[0].logoUrl)

        assertEquals("Canal Regional", channels[1].name)
        assertEquals("Abertos BR", channels[1].group)
        assertNull(channels[1].logoUrl)
    }

    @Test
    fun `defaults missing group to TV Aberta and disambiguates duplicate ids`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="dup",Canal 1
            https://example.org/stream1.m3u8
            #EXTINF:-1 tvg-id="dup",Canal 2
            https://example.org/stream2.m3u8
        """.trimIndent()

        val channels = M3uParser.parse(m3u)

        assertEquals(2, channels.size)
        assertEquals(IptvChannel.DEFAULT_GROUP, channels[0].group)
        assertEquals("dup", channels[0].id)
        assertEquals("dup_2", channels[1].id)
    }

    @Test
    fun `ignores invalid lines and empty playlists`() {
        assertTrue(M3uParser.parse("").isEmpty())
        assertTrue(M3uParser.parse("#EXTM3U\n# just a comment\nnot-a-valid-url").isEmpty())
    }

    @Test
    fun `supports defaulted channelNumber fallbackWebUrl and preferWebPlayer fields on IptvChannel`() {
        val defaultChannel = IptvChannel(
            id = "sc_ndtv",
            name = "NDTV",
            url = "https://example.org/ndtv.m3u8"
        )
        assertEquals(IptvChannel.DEFAULT_GROUP, defaultChannel.group)
        assertNull(defaultChannel.logoUrl)
        assertEquals("", defaultChannel.channelNumber)
        assertNull(defaultChannel.fallbackWebUrl)
        assertEquals(false, defaultChannel.preferWebPlayer)

        val hybridChannel = IptvChannel(
            id = "sc_nsc",
            name = "NSC TV (Globo SC 12.1)",
            url = "https://globoplay.globo.com/tv-globo/ao-vivo/6120663/",
            group = "SC / Regionais",
            logoUrl = null,
            channelNumber = "12.1",
            fallbackWebUrl = "https://globoplay.globo.com/tv-globo/ao-vivo/6120663/",
            preferWebPlayer = true
        )
        assertEquals("12.1", hybridChannel.channelNumber)
        assertTrue(hybridChannel.preferWebPlayer)
        assertTrue(hybridChannel.fallbackWebUrl!!.contains("globoplay.globo.com"))
    }
}
