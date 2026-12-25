package com.onyxdrive.carhub.iptv

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.onyxdrive.carhub.browser.WebViewThemeSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private val Context.iptvDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "onyxdrive_iptv_channels"
)

class IptvRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val httpClient: OkHttpClient,
    private val publicBrCatalogUrl: String = PUBLIC_BR_M3U_URL
) {
    internal constructor(context: Context, httpClient: OkHttpClient) : this(
        dataStore = context.applicationContext.iptvDataStore,
        httpClient = httpClient
    )

    constructor(context: Context) : this(
        dataStore = context.applicationContext.iptvDataStore,
        httpClient = defaultHttpClient()
    )

    val channelsFlow: Flow<List<IptvChannel>> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_CHANNELS_JSON]
        if (raw.isNullOrBlank()) {
            DEFAULT_FREE_CHANNELS
        } else {
            val decoded = decodeChannels(raw)
            if (decoded.isEmpty() || isLegacyDemoCatalog(decoded)) {
                DEFAULT_FREE_CHANNELS
            } else {
                decoded
            }
        }
    }

    suspend fun importFromM3uText(content: String): Int {
        val parsed = M3uParser.parse(content)
        if (parsed.isEmpty()) return 0
        saveChannels(parsed)
        return parsed.size
    }

    suspend fun importFromUrl(url: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = url.trim()
            require(trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                "URL inválida. Use http:// ou https://"
            }

            val request = Request.Builder()
                .url(trimmed)
                .header("User-Agent", WebViewThemeSync.CHROME_MOBILE_UA)
                .get()
                .build()

            val body = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}: ${response.message}")
                }
                response.body?.string().orEmpty()
            }

            val parsed = M3uParser.parse(body)
            if (parsed.isEmpty()) {
                throw IllegalArgumentException("Nenhum canal válido encontrado na playlist M3U.")
            }
            saveChannels(parsed)
            parsed.size
        }
    }

    /**
     * Fetches the public legal Brazilian M3U catalog from `iptv-org`
     * (`https://iptv-org.github.io/iptv/countries/br.m3u`), validates stream availability
     * through [checkStreamHealth], and merges healthy streams with the curated SC/BR channels.
     */
    suspend fun syncPublicBrCatalog(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(publicBrCatalogUrl)
                .header("User-Agent", WebViewThemeSync.CHROME_MOBILE_UA)
                .get()
                .build()

            val body = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}: ${response.message}")
                }
                response.body?.string().orEmpty()
            }

            val parsed = M3uParser.parse(body)
            if (parsed.isEmpty()) {
                throw IllegalArgumentException("Lista pública BR vazia ou indisponível.")
            }

            val candidates = parsed.take(MAX_SYNC_HEALTH_CANDIDATES)
            val semaphore = Semaphore(MAX_CONCURRENT_HEALTH_CHECKS)
            val healthyRemote = coroutineScope {
                candidates.map { channel ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            if (checkStreamHealth(channel.url)) channel else null
                        }
                    }
                }.awaitAll().filterNotNull()
            }

            if (healthyRemote.isEmpty()) {
                throw IOException("Nenhum stream público BR respondeu ao teste de disponibilidade.")
            }

            val merged = mergeWithCuratedBrCatalog(healthyRemote)
            saveChannels(merged)
            healthyRemote.size
        }
    }

    /**
     * Verifies whether [url] responds with a healthy HTTP 2xx status (`HEAD` with `Range` `GET` fallback).
     */
    fun checkStreamHealth(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }

        val healthClient = httpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()

        val headRequest = Request.Builder()
            .url(trimmed)
            .header("User-Agent", WebViewThemeSync.CHROME_MOBILE_UA)
            .head()
            .build()

        val headResult = runCatching {
            healthClient.newCall(headRequest).execute().use { response ->
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                when {
                    response.isSuccessful && !isHtmlErrorPage(trimmed, contentType) -> true
                    response.code in setOf(403, 405, 501) -> null // Fallback to ranged GET
                    else -> false
                }
            }
        }.getOrNull()

        if (headResult != null) return headResult

        val getRequest = Request.Builder()
            .url(trimmed)
            .header("User-Agent", WebViewThemeSync.CHROME_MOBILE_UA)
            .header("Range", "bytes=0-1023")
            .get()
            .build()

        return runCatching {
            healthClient.newCall(getRequest).execute().use { response ->
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                response.isSuccessful && !isHtmlErrorPage(trimmed, contentType)
            }
        }.getOrDefault(false)
    }

    suspend fun loadDefaultFreeChannels() {
        saveChannels(DEFAULT_FREE_CHANNELS)
    }

    private suspend fun saveChannels(channels: List<IptvChannel>) {
        dataStore.edit { prefs ->
            prefs[KEY_CHANNELS_JSON] = encodeChannels(channels)
        }
    }

    private fun isHtmlErrorPage(url: String, contentType: String): Boolean {
        val expectsPlaylist = url.contains(".m3u8", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)
        return expectsPlaylist && contentType.contains("text/html")
    }

    companion object {
        private val KEY_CHANNELS_JSON = stringPreferencesKey("iptv_channels_json")
        const val PUBLIC_BR_M3U_URL = "https://iptv-org.github.io/iptv/countries/br.m3u"

        const val GROUP_SC_REGIONAIS = "SC / Regionais"
        const val GROUP_NACIONAIS = "Nacionais"
        const val GROUP_NOTICIAS = "Notícias"
        const val GROUP_PLUTO_GRATUITOS = "Pluto & Gratuitos"

        private const val MAX_SYNC_HEALTH_CANDIDATES = 48
        private const val MAX_CONCURRENT_HEALTH_CHECKS = 8

        private val LEGACY_DEMO_IDS = setOf(
            "free_nasa_public",
            "free_dw_news",
            "free_nhk_world",
            "free_mux_bbb_hls",
            "free_dash_sintel"
        )

        /**
         * Curated legal Brazilian & Santa Catarina open-TV and free live broadcast catalog.
         * Hybrid entries carry official web live players (`fallbackWebUrl`) so streams never
         * dead-end when an HLS CDN changes tokens.
         */
        val DEFAULT_FREE_CHANNELS: List<IptvChannel> = listOf(
            IptvChannel(
                id = "br_sc_nsc_globo",
                name = "NSC TV (Globo SC 12.1)",
                url = "https://globoplay.globo.com/tv-globo/ao-vivo/6120663/",
                group = GROUP_SC_REGIONAIS,
                logoUrl = null,
                channelNumber = "12.1",
                fallbackWebUrl = "https://globoplay.globo.com/tv-globo/ao-vivo/6120663/",
                preferWebPlayer = true
            ),
            IptvChannel(
                id = "br_sc_ndtv_record",
                name = "NDTV (Record SC 4.1)",
                url = "https://streaming.ndmais.com.br/ndtv/floripa/playlist.m3u8",
                group = GROUP_SC_REGIONAIS,
                logoUrl = null,
                channelNumber = "4.1",
                fallbackWebUrl = "https://www.playplus.com/ao-vivo",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_sc_scc_sbt",
                name = "SCC SBT (SBT SC 45.1)",
                url = "https://cdn.jmvstream.com/w/LVW-10801/LVW10801_XSl4L72e3a/playlist.m3u8",
                group = GROUP_SC_REGIONAIS,
                logoUrl = null,
                channelNumber = "45.1",
                fallbackWebUrl = "https://scc10.com.br/ao-vivo/",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_sc_tvbv_band",
                name = "TVBV (Band SC 9.1)",
                url = "https://evpp.mm.uol.com.br:1935/geob_band/app/playlist.m3u8",
                group = GROUP_SC_REGIONAIS,
                logoUrl = null,
                channelNumber = "9.1",
                fallbackWebUrl = "https://www.band.uol.com.br/ao-vivo",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_sc_record_news",
                name = "Record News SC (6.1)",
                url = "https://stream.ads.ottera.tv/playlist.m3u8?network_id=2116",
                group = GROUP_SC_REGIONAIS,
                logoUrl = null,
                channelNumber = "6.1",
                fallbackWebUrl = "https://noticias.r7.com/record-news",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_sc_tv_ufsc_brasil",
                name = "TV UFSC / TV Brasil (63.1)",
                url = "https://tvbrasil-stream.ebc.com.br/index.m3u8",
                group = GROUP_SC_REGIONAIS,
                logoUrl = null,
                channelNumber = "63.1",
                fallbackWebUrl = "https://tvbrasil.ebc.com.br/ao-vivo",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_nac_tvc_cultura",
                name = "TVC Panorama / TV Cultura (14.1)",
                url = "https://player-tvcultura.stream.uol.com.br/live/tvcultura.m3u8",
                group = GROUP_NACIONAIS,
                logoUrl = null,
                channelNumber = "14.1",
                fallbackWebUrl = "https://cultura.uol.com.br/aovivo/",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_nac_redetv_sul",
                name = "RedeTV! Sul (18.1)",
                url = "https://evpp.mm.uol.com.br:1935/redetv1/redetv1/playlist.m3u8",
                group = GROUP_NACIONAIS,
                logoUrl = null,
                channelNumber = "18.1",
                fallbackWebUrl = "https://www.redetv.uol.com.br/aovivo/",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_news_cnn_brasil",
                name = "CNN Brasil",
                url = "https://streaming.cnnbrasil.com.br/cnnbrasil/index.m3u8",
                group = GROUP_NOTICIAS,
                logoUrl = null,
                channelNumber = "577",
                fallbackWebUrl = "https://www.cnnbrasil.com.br/ao-vivo/",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_news_jovem_pan",
                name = "Jovem Pan News",
                url = "https://d6yfbj4xxtrod.cloudfront.net/out/v1/7836eb391ec24452b149f3dc6df15bbd/index.m3u8",
                group = GROUP_NOTICIAS,
                logoUrl = null,
                channelNumber = "576",
                fallbackWebUrl = "https://jovempan.com.br/ao-vivo",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_news_sbt_news",
                name = "SBT News",
                url = "https://cdn.jmvstream.com/w/LVW-10841/LVW10841_mT77z9o2cP/playlist.m3u8",
                group = GROUP_NOTICIAS,
                logoUrl = null,
                channelNumber = "578",
                fallbackWebUrl = "https://www.youtube.com/@SBTNews/live",
                preferWebPlayer = false
            ),
            IptvChannel(
                id = "br_free_cazetv",
                name = "CazéTV",
                url = "https://www.youtube.com/@CazeTV/live",
                group = GROUP_PLUTO_GRATUITOS,
                logoUrl = null,
                channelNumber = "100",
                fallbackWebUrl = "https://www.youtube.com/@CazeTV/live",
                preferWebPlayer = true
            )
        )

        internal fun isLegacyDemoCatalog(channels: List<IptvChannel>): Boolean {
            return channels.isNotEmpty() && channels.all { it.id in LEGACY_DEMO_IDS }
        }

        internal fun mergeWithCuratedBrCatalog(healthyRemote: List<IptvChannel>): List<IptvChannel> {
            val result = LinkedHashMap<String, IptvChannel>()
            DEFAULT_FREE_CHANNELS.forEach { ch ->
                result[ch.url.lowercase()] = ch
            }
            healthyRemote.forEach { remote ->
                val key = remote.url.lowercase()
                if (key !in result) {
                    result[key] = remote.copy(
                        group = normalizeBrGroup(remote.group)
                    )
                }
            }
            return result.values.toList()
        }

        private fun normalizeBrGroup(rawGroup: String): String {
            val lower = rawGroup.lowercase()
            return when {
                "news" in lower || "notíc" in lower || "notic" in lower -> GROUP_NOTICIAS
                "sc" in lower || "catarina" in lower || "regional" in lower -> GROUP_SC_REGIONAIS
                "pluto" in lower || "free" in lower || "sport" in lower -> GROUP_PLUTO_GRATUITOS
                rawGroup.isBlank() || rawGroup == IptvChannel.DEFAULT_GROUP -> GROUP_NACIONAIS
                else -> rawGroup
            }
        }

        private fun defaultHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        internal fun encodeChannels(channels: List<IptvChannel>): String {
            val array = JSONArray()
            channels.forEach { ch ->
                array.put(
                    JSONObject().apply {
                        put("id", ch.id)
                        put("name", ch.name)
                        put("url", ch.url)
                        put("group", ch.group)
                        if (!ch.logoUrl.isNullOrBlank()) {
                            put("logoUrl", ch.logoUrl)
                        }
                        if (ch.channelNumber.isNotBlank()) {
                            put("channelNumber", ch.channelNumber)
                        }
                        if (!ch.fallbackWebUrl.isNullOrBlank()) {
                            put("fallbackWebUrl", ch.fallbackWebUrl)
                        }
                        put("preferWebPlayer", ch.preferWebPlayer)
                    }
                )
            }
            return array.toString()
        }

        internal fun decodeChannels(raw: String): List<IptvChannel> {
            return runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val url = obj.optString("url").trim()
                        val name = obj.optString("name").trim()
                        if (url.isBlank() || name.isBlank()) continue
                        add(
                            IptvChannel(
                                id = obj.optString("id").ifBlank { "ch_$i" },
                                name = name,
                                url = url,
                                group = obj.optString("group").ifBlank { IptvChannel.DEFAULT_GROUP },
                                logoUrl = obj.optString("logoUrl").takeIf { it.isNotBlank() },
                                channelNumber = obj.optString("channelNumber").trim(),
                                fallbackWebUrl = obj.optString("fallbackWebUrl").takeIf { it.isNotBlank() },
                                preferWebPlayer = obj.optBoolean("preferWebPlayer", false)
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
