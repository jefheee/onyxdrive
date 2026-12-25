package com.onyxdrive.carhub.browser

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.bookmarkDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "onyxdrive_bookmarks"
)

data class BookmarkItem(
    val id: String,
    val title: String,
    val url: String,
    val iconLabel: String,
    val accentColorHex: Long
)

class BookmarkRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dataStore = appContext.bookmarkDataStore

    val bookmarksFlow: Flow<List<BookmarkItem>> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_BOOKMARKS_JSON]
        if (raw.isNullOrBlank()) {
            DEFAULT_BOOKMARKS
        } else {
            decodeBookmarks(raw).ifEmpty { DEFAULT_BOOKMARKS }
        }
    }

    suspend fun addBookmark(title: String, url: String) {
        val normalizedUrl = BookmarkManager.formatNavigableUrl(url)
        if (!BookmarkManager.isActiveWebsiteUrl(normalizedUrl)) return

        val resolvedTitle = title.trim().ifBlank { BookmarkManager.displayTitleForUrl(normalizedUrl) }
        val newItem = BookmarkItem(
            id = UUID.randomUUID().toString(),
            title = resolvedTitle,
            url = normalizedUrl,
            iconLabel = BookmarkManager.iconLabelForTitle(resolvedTitle),
            accentColorHex = BookmarkManager.accentColorForUrl(normalizedUrl)
        )

        dataStore.edit { prefs ->
            val current = prefs[KEY_BOOKMARKS_JSON]
                ?.takeIf { it.isNotBlank() }
                ?.let { decodeBookmarks(it) }
                ?: DEFAULT_BOOKMARKS

            val withoutDuplicate = current.filterNot { it.url.equals(normalizedUrl, ignoreCase = true) }
            val updated = withoutDuplicate + newItem
            prefs[KEY_BOOKMARKS_JSON] = encodeBookmarks(updated)
        }
    }

    suspend fun removeBookmark(id: String) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_BOOKMARKS_JSON]
                ?.takeIf { it.isNotBlank() }
                ?.let { decodeBookmarks(it) }
                ?: DEFAULT_BOOKMARKS

            val updated = current.filterNot { it.id == id }
            prefs[KEY_BOOKMARKS_JSON] = encodeBookmarks(updated)
        }
    }

    suspend fun resetDefaults() {
        dataStore.edit { prefs ->
            prefs[KEY_BOOKMARKS_JSON] = encodeBookmarks(DEFAULT_BOOKMARKS)
        }
    }

    companion object {
        private val KEY_BOOKMARKS_JSON = stringPreferencesKey("bookmarks_json")

        val DEFAULT_BOOKMARKS: List<BookmarkItem> = listOf(
            BookmarkItem(
                id = "default_youtube",
                title = "YouTube",
                url = "https://m.youtube.com",
                iconLabel = "YT",
                accentColorHex = 0xFFFF0033L
            ),
            BookmarkItem(
                id = "default_netflix",
                title = "Netflix",
                url = "https://www.netflix.com",
                iconLabel = "NF",
                accentColorHex = 0xFFE50914L
            ),
            BookmarkItem(
                id = "default_globoplay",
                title = "Globoplay",
                url = "https://globoplay.globo.com",
                iconLabel = "GP",
                accentColorHex = 0xFFFF3B2FL
            ),
            BookmarkItem(
                id = "default_primevideo",
                title = "Prime Video",
                url = "https://www.primevideo.com",
                iconLabel = "PV",
                accentColorHex = 0xFF00A8E1L
            ),
            BookmarkItem(
                id = "default_twitch",
                title = "Twitch",
                url = "https://m.twitch.tv",
                iconLabel = "TW",
                accentColorHex = 0xFF9146FFL
            )
        )

        internal fun encodeBookmarks(items: List<BookmarkItem>): String {
            val array = JSONArray()
            items.forEach { item ->
                array.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("title", item.title)
                        put("url", item.url)
                        put("iconLabel", item.iconLabel)
                        put("accentColorHex", item.accentColorHex)
                    }
                )
            }
            return array.toString()
        }

        internal fun decodeBookmarks(raw: String): List<BookmarkItem> {
            return runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val url = obj.optString("url").trim()
                        if (url.isBlank()) continue
                        val title = obj.optString("title").trim()
                            .ifBlank { BookmarkManager.displayTitleForUrl(url) }
                        add(
                            BookmarkItem(
                                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                                title = title,
                                url = url,
                                iconLabel = obj.optString("iconLabel")
                                    .ifBlank { BookmarkManager.iconLabelForTitle(title) },
                                accentColorHex = obj.optLong(
                                    "accentColorHex",
                                    BookmarkManager.accentColorForUrl(url)
                                )
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
