package com.onyxdrive.carhub.youtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class SponsorSegment(
    val uuid: String,
    val category: String,
    val startSec: Double,
    val endSec: Double
)

/**
 * Optional public SponsorBlock API client (https://sponsor.ajay.app/api/skipSegments).
 * Gracefully degrades to empty list offline or on non-200 responses, with per-video in-memory caching.
 */
class SponsorBlockClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val cache = ConcurrentHashMap<String, List<SponsorSegment>>()

    suspend fun fetchSkipSegments(
        videoId: String,
        categories: List<String> = DEFAULT_CATEGORIES
    ): List<SponsorSegment> {
        if (videoId.isBlank()) return emptyList()
        cache[videoId]?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val categoriesJson = categories.joinToString(
                    prefix = "[",
                    postfix = "]",
                    separator = ","
                ) { "\"${it.replace("\"", "")}\"" }
                val encodedCategories = URLEncoder.encode(categoriesJson, "UTF-8")
                val url = "$API_BASE_URL?videoID=${URLEncoder.encode(videoId, "UTF-8")}&categories=$encodedCategories"

                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "OnyxDrive-CarHub/1.0")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        if (response.code == 404) {
                            cache[videoId] = emptyList()
                        }
                        return@use emptyList()
                    }
                    val body = response.body?.string().orEmpty()
                    val parsed = parseSegmentsJson(body)
                    if (cache.size > MAX_CACHE_ENTRIES) {
                        cache.clear()
                    }
                    cache[videoId] = parsed
                    parsed
                }
            }.getOrDefault(emptyList())
        }
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        private const val API_BASE_URL = "https://sponsor.ajay.app/api/skipSegments"
        private const val MAX_CACHE_ENTRIES = 64

        private val OBJECT_REGEX = Regex("\\{[^{}]*\\}")
        private val SEGMENT_REGEX = Regex("\"segment\"\\s*:\\s*\\[\\s*(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)\\s*\\]")
        private val CATEGORY_REGEX = Regex("\"category\"\\s*:\\s*\"([^\"]+)\"")
        private val UUID_REGEX = Regex("\"UUID\"\\s*:\\s*\"([^\"]+)\"")

        val DEFAULT_CATEGORIES: List<String> = listOf(
            "sponsor",
            "selfpromo",
            "interaction",
            "intro",
            "outro"
        )

        fun defaultHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
        }

        fun parseSegmentsJson(json: String): List<SponsorSegment> {
            if (json.isBlank()) return emptyList()
            val results = mutableListOf<SponsorSegment>()
            OBJECT_REGEX.findAll(json).forEachIndexed { index, objMatch ->
                val obj = objMatch.value
                val segMatch = SEGMENT_REGEX.find(obj) ?: return@forEachIndexed
                val start = segMatch.groupValues[1].toDoubleOrNull() ?: return@forEachIndexed
                val end = segMatch.groupValues[2].toDoubleOrNull() ?: return@forEachIndexed
                if (end <= start) return@forEachIndexed

                val uuid = UUID_REGEX.find(obj)?.groupValues?.get(1) ?: "$index-$start"
                val category = CATEGORY_REGEX.find(obj)?.groupValues?.get(1) ?: "sponsor"
                results.add(
                    SponsorSegment(
                        uuid = uuid,
                        category = category,
                        startSec = start,
                        endSec = end
                    )
                )
            }
            return results
        }

        fun buildAutoSkipJs(segments: List<SponsorSegment>): String {
            if (segments.isEmpty()) return ""
            val segmentsArray = segments.joinToString(
                prefix = "[",
                postfix = "]",
                separator = ","
            ) { seg ->
                String.format(Locale.US, "[%.3f,%.3f]", seg.startSec, seg.endSec)
            }
            return """
                (function() {
                    window.__onyxSponsorSegments = $segmentsArray;
                    if (window.__onyxSponsorHooked) return;
                    window.__onyxSponsorHooked = true;
                    setInterval(function() {
                        var video = document.querySelector('video');
                        var segs = window.__onyxSponsorSegments || [];
                        if (!video || video.paused || !segs.length) return;
                        var t = video.currentTime;
                        for (var i = 0; i < segs.length; i++) {
                            if (t >= segs[i][0] && t < segs[i][1] - 0.25) {
                                video.currentTime = segs[i][1];
                                break;
                            }
                        }
                    }, 500);
                })();
            """.trimIndent()
        }
    }
}
