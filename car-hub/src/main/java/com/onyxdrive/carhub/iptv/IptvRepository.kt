package com.onyxdrive.carhub.iptv

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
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
    context: Context,
    private val httpClient: OkHttpClient
) {
    constructor(context: Context) : this(context, defaultHttpClient())

    private val appContext = context.applicationContext
    private val dataStore = appContext.iptvDataStore

    val channelsFlow: Flow<List<IptvChannel>> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_CHANNELS_JSON]
        if (raw.isNullOrBlank()) {
            DEFAULT_FREE_CHANNELS
        } else {
            decodeChannels(raw).ifEmpty { DEFAULT_FREE_CHANNELS }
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
                .header("User-Agent", "OnyxDrive-IPTV/1.0")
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

    suspend fun loadDefaultFreeChannels() {
        saveChannels(DEFAULT_FREE_CHANNELS)
    }

    private suspend fun saveChannels(channels: List<IptvChannel>) {
        dataStore.edit { prefs ->
            prefs[KEY_CHANNELS_JSON] = encodeChannels(channels)
        }
    }

    companion object {
        private val KEY_CHANNELS_JSON = stringPreferencesKey("iptv_channels_json")

        /**
         * Legal, free, open public broadcast & open-source reference HLS/DASH streams only.
         * Zero pirated or DRM-circumventing streams.
         */
        val DEFAULT_FREE_CHANNELS: List<IptvChannel> = listOf(
            IptvChannel(
                id = "free_nasa_public",
                name = "NASA TV Public",
                url = "https://ntv1.akamaized.net/hls/live/2014075/NASA-NTV1-HLS/master.m3u8",
                group = "Ciência & Espaço",
                logoUrl = null
            ),
            IptvChannel(
                id = "free_dw_news",
                name = "DW News English",
                url = "https://dwamdstream102.akamaized.net/hls/live/2015525/dwstream102/index.m3u8",
                group = "Notícias Abertas",
                logoUrl = null
            ),
            IptvChannel(
                id = "free_nhk_world",
                name = "NHK World Japan",
                url = "https://nhkwlive-ojp.akamaized.net/hls/live/2003459/nhkwlive-ojp-en/index.m3u8",
                group = "Notícias Abertas",
                logoUrl = null
            ),
            IptvChannel(
                id = "free_mux_bbb_hls",
                name = "Big Buck Bunny (HLS Demo)",
                url = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
                group = "Testes Abertos",
                logoUrl = null
            ),
            IptvChannel(
                id = "free_dash_sintel",
                name = "Sintel Open Movie (DASH)",
                url = "https://storage.googleapis.com/shaka-demo-assets/sintel/dash.mpd",
                group = "Testes Abertos",
                logoUrl = null
            )
        )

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
                                logoUrl = obj.optString("logoUrl").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
