package com.onyxdrive.carhub.browser

import java.net.URI
import java.net.URLEncoder

/**
 * Adapted from DriveLaunch BookmarkManager for OnyxDrive car browser & Compose UI.
 * Provides smart URL normalization, domain title resolution, badge initials, and brand accents.
 */
class BookmarkManager(
    private val repository: BookmarkRepository
) {
    val bookmarksFlow = repository.bookmarksFlow

    suspend fun addBookmarkFromUrl(rawUrl: String, customTitle: String? = null): Boolean {
        val navigable = formatNavigableUrl(rawUrl)
        if (!isActiveWebsiteUrl(navigable)) return false
        val title = customTitle?.trim()?.takeIf { it.isNotBlank() } ?: displayTitleForUrl(navigable)
        repository.addBookmark(title = title, url = navigable)
        return true
    }

    suspend fun removeBookmark(id: String) {
        repository.removeBookmark(id)
    }

    suspend fun resetDefaults() {
        repository.resetDefaults()
    }

    companion object {
        private val DOUBLE_TLD_SECOND_LEVEL = setOf("co", "com", "ne", "net", "ac", "org", "go", "gov", "or")

        fun formatNavigableUrl(rawInput: String): String {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return ""

            if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return trimmed
            }

            val looksLikeHost = !trimmed.contains(' ') &&
                trimmed.contains('.') &&
                !trimmed.startsWith(".") &&
                !trimmed.endsWith(".")

            return if (looksLikeHost) {
                "https://$trimmed"
            } else {
                val encoded = runCatching { URLEncoder.encode(trimmed, "UTF-8") }.getOrDefault(trimmed)
                "https://www.google.com/search?q=$encoded"
            }
        }

        fun isActiveWebsiteUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val scheme = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
            return scheme == "http" || scheme == "https"
        }

        fun displayHostForUrl(url: String): String {
            return runCatching { URI(url).host?.removePrefix("www.") ?: url }.getOrDefault(url)
        }

        fun displayTitleForUrl(url: String): String {
            val host = runCatching { URI(url).host?.lowercase() }.getOrNull().orEmpty()
            if (host.isBlank()) return url

            val cleanedHost = host
                .removePrefix("www.")
                .removePrefix("m.")
                .removePrefix("mobile.")

            when (cleanedHost) {
                "maps.google.com" -> return "Maps"
                "globoplay.globo.com" -> return "Globoplay"
                "music.youtube.com" -> return "YT Music"
            }

            val parts = cleanedHost.split('.')
            val size = parts.size

            val isDoubleTld = size >= 3 &&
                parts[size - 2] in DOUBLE_TLD_SECOND_LEVEL &&
                parts[size - 1].length == 2

            val mainDomain = when {
                size >= 3 && isDoubleTld -> parts[size - 3]
                size >= 3 -> parts[size - 2]
                size == 2 -> parts[0]
                else -> cleanedHost
            }

            val normalizedRoot = when {
                size >= 3 && isDoubleTld -> "${parts[size - 3]}.${parts[size - 2]}.${parts[size - 1]}"
                size >= 3 -> "${parts[size - 2]}.${parts[size - 1]}"
                else -> cleanedHost
            }

            val mapped = when (normalizedRoot) {
                "youtube.com", "youtu.be" -> "YouTube"
                "netflix.com" -> "Netflix"
                "globoplay.globo.com", "globo.com" -> "Globoplay"
                "primevideo.com" -> "Prime Video"
                "twitch.tv" -> "Twitch"
                "disneyplus.com" -> "Disney+"
                "max.com", "hbomax.com" -> "Max"
                "spotify.com" -> "Spotify"
                "google.com", "google.com.br" -> "Google"
                "duckduckgo.com" -> "DuckDuckGo"
                "pluto.tv" -> "Pluto TV"
                else -> null
            }
            if (mapped != null) return mapped

            val segment = mainDomain.split('-', '_').firstOrNull().orEmpty()
            if (segment.isBlank()) return cleanedHost
            return segment.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase() else ch.toString()
            }
        }

        fun iconLabelForTitle(title: String): String {
            val words = title.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            return when {
                words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase()
                words.size == 1 -> words[0].take(2).uppercase()
                else -> "WB"
            }
        }

        fun accentColorForUrl(url: String): Long {
            val lower = url.lowercase()
            return when {
                "youtube.com" in lower || "youtu.be" in lower -> 0xFFFF0033L
                "netflix.com" in lower -> 0xFFE50914L
                "globoplay" in lower || "globo.com" in lower -> 0xFFFF3B2FL
                "primevideo.com" in lower -> 0xFF00A8E1L
                "twitch.tv" in lower -> 0xFF9146FFL
                "disneyplus.com" in lower -> 0xFF113CCFL
                "max.com" in lower -> 0xFF002BE7L
                "spotify.com" in lower -> 0xFF1DB954L
                "pluto.tv" in lower -> 0xFFFFF200L
                else -> 0xFF3B82F6L
            }
        }
    }
}
