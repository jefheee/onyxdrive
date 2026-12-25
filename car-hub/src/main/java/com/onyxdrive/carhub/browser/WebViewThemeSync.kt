package com.onyxdrive.carhub.browser

import android.graphics.Color
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * Central WebView identity, persistent cookie session, and Day/Night theme synchronizer.
 *
 * Ensures Google/YouTube Sign-In works inside Android WebView by stripping the `wv` token
 * via [CHROME_MOBILE_UA], shares a single persistent [CookieManager] between `:phone-companion`
 * and `:car-hub`, and keeps web content synchronized with the Chevrolet Onix Plus LTZ Day/Night theme.
 */
object WebViewThemeSync {

    /**
     * Authentic Chrome 133 Mobile User-Agent without the `wv` WebView token so Google OAuth
     * and streaming platforms (YouTube, Pluto TV, Globoplay) allow sign-in and playback.
     */
    const val CHROME_MOBILE_UA: String =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.6943.137 Mobile Safari/537.36"

    private const val NIGHT_BG_HEX = "#07080A"
    private const val DAY_BG_HEX = "#EEF1F5"

    private val YOUTUBE_COOKIE_URLS = listOf(
        "https://m.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
        "https://accounts.google.com"
    )

    private val YOUTUBE_CLEAR_TARGETS = listOf(
        "https://m.youtube.com" to ".youtube.com",
        "https://www.youtube.com" to ".youtube.com",
        "https://youtube.com" to ".youtube.com",
        "https://accounts.google.com" to ".google.com",
        "https://google.com" to ".google.com"
    )

    private val SESSION_COOKIE_NAMES = setOf(
        "SAPISID",
        "APISID",
        "SID",
        "HSID",
        "SSID",
        "__Secure-1PSID",
        "__Secure-3PSID",
        "__Secure-1PAPISID",
        "__Secure-3PAPISID",
        "LOGIN_INFO"
    )

    /**
     * Enables first- and third-party persistent cookies on [webView] and flushes the
     * process-shared [CookieManager] to disk so 1-time phone login persists into the car hub.
     */
    fun enablePersistentCookies(webView: WebView) {
        runCatching {
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(webView, true)
                flush()
            }
        }
    }

    /**
     * Returns `true` when persistent YouTube/Google authentication session cookies exist
     * in the shared [CookieManager].
     */
    fun hasYouTubeSessionCookies(): Boolean {
        return runCatching {
            val cm = CookieManager.getInstance()
            YOUTUBE_COOKIE_URLS.any { url ->
                hasSessionCookieTokens(cm.getCookie(url))
            }
        }.getOrDefault(false)
    }

    /**
     * Pure-Kotlin helper checking whether a raw `Cookie` header string contains active
     * YouTube/Google session tokens.
     */
    fun hasSessionCookieTokens(rawCookies: String?): Boolean {
        if (rawCookies.isNullOrBlank()) return false
        return rawCookies.split(';').any { entry ->
            val trimmed = entry.trim()
            val eq = trimmed.indexOf('=')
            if (eq <= 0) return@any false
            val name = trimmed.substring(0, eq).trim()
            val value = trimmed.substring(eq + 1).trim()
            if (name !in SESSION_COOKIE_NAMES) return@any false
            if (value.isBlank() || value.equals("deleted", ignoreCase = true) || value.equals("null", ignoreCase = true)) {
                return@any false
            }
            if (name == "LOGIN_INFO") value.length > 8 else true
        }
    }

    /**
     * Expires YouTube & Google authentication cookies while preserving cookies for other
     * streaming sites (Netflix, Globoplay, Pluto TV).
     */
    fun clearYouTubeCookies() {
        runCatching {
            val cm = CookieManager.getInstance()
            val expiry = "Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0; Path=/"
            for ((url, domain) in YOUTUBE_CLEAR_TARGETS) {
                val existing = cm.getCookie(url).orEmpty()
                val discoveredNames = existing.split(';')
                    .mapNotNull { part ->
                        val eq = part.indexOf('=')
                        if (eq > 0) part.substring(0, eq).trim().takeIf { it.isNotEmpty() } else null
                    }
                    .toSet()

                val allNames = discoveredNames + SESSION_COOKIE_NAMES + "PREF"
                for (name in allNames) {
                    cm.setCookie(url, "$name=; $expiry")
                    cm.setCookie(url, "$name=; Domain=$domain; $expiry")
                }
            }
            cm.flush()
        }
    }

    /**
     * Synchronizes [webView] background, AndroidX algorithmic darkening, CSS `color-scheme`,
     * and (for YouTube) the `PREF` cookie + `<html dark>` / `ytm-app` state with [isDark].
     */
    fun applyTheme(webView: WebView, isDark: Boolean, isYouTube: Boolean = false) {
        webView.setBackgroundColor(Color.parseColor(if (isDark) NIGHT_BG_HEX else DAY_BG_HEX))

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            runCatching {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, isDark)
            }
        }

        if (isYouTube) {
            runCatching {
                val cm = CookieManager.getInstance()
                val existingCookieHeader = cm.getCookie("https://m.youtube.com")
                    ?: cm.getCookie("https://www.youtube.com")
                val existingPref = extractCookieValue(existingCookieHeader, "PREF")
                val updatedPref = computeYouTubePrefCookie(existingPref, isDark)
                val cookieDirective = "PREF=$updatedPref; Domain=.youtube.com; Path=/; Secure; SameSite=None"
                cm.setCookie("https://m.youtube.com", cookieDirective)
                cm.setCookie("https://www.youtube.com", cookieDirective)
                cm.flush()
            }
        }

        val js = buildThemeInjectionJs(isDark = isDark, isYouTube = isYouTube)
        runCatching {
            webView.evaluateJavascript(js, null)
        }
    }

    /**
     * Computes an updated YouTube `PREF` cookie value toggling the dark theme bit (`f6=400`)
     * versus explicit light mode (`f6=8`) while preserving all other preferences (`tz`, `hl`, etc.).
     */
    fun computeYouTubePrefCookie(existingPref: String?, isDark: Boolean): String {
        val cleaned = existingPref
            ?.trim()
            ?.removePrefix("PREF=")
            ?.trim()
            .orEmpty()

        val ordered = LinkedHashMap<String, String>()
        if (cleaned.isNotEmpty()) {
            cleaned.split('&').forEach { token ->
                val part = token.trim()
                if (part.isEmpty()) return@forEach
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val key = part.substring(0, eq).trim()
                    val value = part.substring(eq + 1).trim()
                    if (key.isNotEmpty()) {
                        ordered[key] = value
                    }
                }
            }
        }

        ordered["f6"] = if (isDark) "400" else "8"

        return ordered.entries.joinToString("&") { (k, v) -> "$k=$v" }
    }

    /**
     * Generates a safe, idempotent JavaScript snippet synchronizing `document.documentElement.style.colorScheme`,
     * `<meta name="color-scheme">`, and YouTube `<html dark>` / `ytm-app` theming.
     */
    fun buildThemeInjectionJs(isDark: Boolean, isYouTube: Boolean): String {
        val scheme = if (isDark) "dark" else "light"
        val bgHex = if (isDark) NIGHT_BG_HEX else "#FFFFFF"
        val fgHex = if (isDark) "#F3F5F8" else "#0E1116"

        val youtubeBlock = if (isYouTube) {
            if (isDark) {
                """
                root.setAttribute('dark', '');
                root.setAttribute('darker-dark-theme', '');
                var ytmApp = document.querySelector('ytm-app');
                if (ytmApp) {
                    ytmApp.setAttribute('dark', '');
                    ytmApp.classList.add('dark');
                }
                if (document.body) {
                    document.body.style.backgroundColor = '$NIGHT_BG_HEX';
                }
                """.trimIndent()
            } else {
                """
                root.removeAttribute('dark');
                root.removeAttribute('darker-dark-theme');
                var ytmApp = document.querySelector('ytm-app');
                if (ytmApp) {
                    ytmApp.removeAttribute('dark');
                    ytmApp.classList.remove('dark');
                }
                if (document.body) {
                    document.body.style.backgroundColor = '#FFFFFF';
                }
                """.trimIndent()
            }
        } else {
            ""
        }

        val youtubeCssVars = if (isYouTube) {
            if (isDark) {
                "html, body, ytm-app { --yt-spec-base-background: $NIGHT_BG_HEX; --yt-spec-text-primary: $fgHex; }"
            } else {
                "html, body, ytm-app { --yt-spec-base-background: #FFFFFF; --yt-spec-text-primary: $fgHex; }"
            }
        } else {
            ""
        }

        return """
            (function() {
                try {
                    var root = document.documentElement;
                    if (!root) return;
                    root.style.colorScheme = '$scheme';
                    var meta = document.querySelector('meta[name="color-scheme"]');
                    if (!meta) {
                        meta = document.createElement('meta');
                        meta.setAttribute('name', 'color-scheme');
                        (document.head || root).appendChild(meta);
                    }
                    meta.setAttribute('content', '$scheme');

                    var style = document.getElementById('onyx-theme-sync');
                    if (!style) {
                        style = document.createElement('style');
                        style.id = 'onyx-theme-sync';
                        (document.head || root).appendChild(style);
                    }
                    style.textContent = ':root { color-scheme: $scheme !important; } $youtubeCssVars';
                    if (!${isYouTube} && document.body && !document.body.style.backgroundColor) {
                        document.body.style.backgroundColor = '$bgHex';
                    }
                    $youtubeBlock
                } catch (e) {}
            })();
        """.trimIndent()
    }

    /**
     * Generates smooth vertical scroll JavaScript for MyLink 3 touchscreen assist buttons (`▲` / `▼`).
     */
    fun buildSmoothScrollJs(deltaY: Int): String =
        "window.scrollBy({top: $deltaY, behavior: 'smooth'});"

    /**
     * Generates JavaScript that nudges YouTube's HTML5 player quality down to 480p/360p (`medium`)
     * when cellular Data Saver is active, or restores `auto` when disabled.
     */
    fun buildYouTubeQualityJs(isDataSaverActive: Boolean): String {
        val targetQuality = if (isDataSaverActive) "medium" else "auto"
        return """
            (function() {
                try {
                    window.__onyxDataSaverActive = $isDataSaverActive;
                    var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    if (player) {
                        if (typeof player.setPlaybackQualityRange === 'function') {
                            player.setPlaybackQualityRange('$targetQuality', '$targetQuality');
                        }
                        if (typeof player.setPlaybackQuality === 'function') {
                            player.setPlaybackQuality('$targetQuality');
                        }
                    }
                } catch (e) {}
            })();
        """.trimIndent()
    }

    internal fun extractCookieValue(cookieHeader: String?, key: String): String? {
        if (cookieHeader.isNullOrBlank()) return null
        return cookieHeader.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter("$key=")
    }
}
