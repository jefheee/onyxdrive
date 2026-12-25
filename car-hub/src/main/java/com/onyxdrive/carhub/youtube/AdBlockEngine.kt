package com.onyxdrive.carhub.youtube

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.net.URI

/**
 * Pure, thread-safe AdBlock engine for YouTube WebView:
 * - Network-level request blocking for shouldInterceptRequest()
 * - Cosmetic CSS + MutationObserver ad-skip JS injection
 * - Video ID extraction for SponsorBlock integration
 */
object AdBlockEngine {

    private val BLOCKED_HOST_SUFFIXES: Set<String> = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adservice.google.com.br",
        "ads.youtube.com",
        "imasdk.googleapis.com",
        "2mdn.net",
        "moatads.com",
        "adsrvr.org",
        "adnxs.com",
        "taboola.com",
        "outbrain.com",
        "scorecardresearch.com",
        "google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com"
    )

    private val BLOCKED_YOUTUBE_PATHS: List<String> = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/api/stats/atr",
        "/get_midroll_info",
        "/ptracking",
        "/ad_data_204",
        "/pcs/activeview",
        "/generate_204?ad"
    )

    private val YOUTUBE_HOSTS: Set<String> = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "youtube-nocookie.com",
        "www.youtube-nocookie.com"
    )

    private val NEVER_BLOCK_HOST_SUFFIXES: Set<String> = setOf(
        "i.ytimg.com",
        "yt3.ggpht.com",
        "fonts.gstatic.com",
        "fonts.googleapis.com"
    )

    fun shouldBlockUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false

        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false

        val host = uri.host?.lowercase() ?: return false
        val pathAndQuery = buildString {
            append(uri.rawPath.orEmpty())
            val q = uri.rawQuery
            if (!q.isNullOrBlank()) {
                append('?')
                append(q)
            }
        }.lowercase()

        if (NEVER_BLOCK_HOST_SUFFIXES.any { suffix -> host == suffix || host.endsWith(".$suffix") }) {
            return false
        }

        // Preserve core googlevideo playback segments unless explicitly tagged as adformat/oad
        if (host == "googlevideo.com" || host.endsWith(".googlevideo.com")) {
            return pathAndQuery.contains("&oad=") ||
                pathAndQuery.contains("?oad=") ||
                pathAndQuery.contains("&adformat=") ||
                pathAndQuery.contains("?adformat=")
        }

        // Block known ad/tracking hostnames & subdomains
        if (BLOCKED_HOST_SUFFIXES.any { suffix -> host == suffix || host.endsWith(".$suffix") }) {
            return true
        }

        // Block adservice.google.<ccTLD>
        if (host.startsWith("adservice.google.")) {
            return true
        }

        // Block YouTube-specific ad API endpoints while keeping watch/player/feed working
        if (host in YOUTUBE_HOSTS || host.endsWith(".youtube.com")) {
            if (BLOCKED_YOUTUBE_PATHS.any { blockedPath -> pathAndQuery.contains(blockedPath) }) {
                return true
            }
            if (pathAndQuery.contains("/youtubei/v1/log_event")) {
                return true
            }
        }

        return false
    }

    fun interceptRequest(url: String?): WebResourceResponse? {
        return if (shouldBlockUrl(url)) createEmptyResponse() else null
    }

    fun createEmptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            ByteArrayInputStream(ByteArray(0))
        )
    }

    fun extractVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val path = uri.rawPath.orEmpty()

        if (host == "youtu.be") {
            return path.trimStart('/').substringBefore('/').takeIf { isValidVideoId(it) }
        }

        if (host != "youtube.com" && host != "music.youtube.com" && host != "youtube-nocookie.com") {
            return null
        }

        if (path.startsWith("/watch")) {
            val query = uri.rawQuery.orEmpty()
            val vParam = query.split('&')
                .mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx > 0 && pair.substring(0, idx) == "v") {
                        pair.substring(idx + 1)
                    } else {
                        null
                    }
                }
                .firstOrNull()
            return vParam?.takeIf { isValidVideoId(it) }
        }

        val prefixes = listOf("/shorts/", "/embed/", "/live/")
        for (prefix in prefixes) {
            if (path.startsWith(prefix)) {
                val candidate = path.removePrefix(prefix).substringBefore('/')
                if (isValidVideoId(candidate)) return candidate
            }
        }

        return null
    }

    private fun isValidVideoId(candidate: String): Boolean {
        return candidate.length in 8..16 && candidate.all {
            it.isLetterOrDigit() || it == '_' || it == '-'
        }
    }

    /**
     * Lightweight CSS cosmetic filter + MutationObserver / timer ad-skipper + background visibility keeper.
     * Safe to inject repeatedly on SPA navigation (guarded by window.__onyxAdBlockInstalled).
     */
    val COSMETIC_AND_SKIP_JS: String = """
        (function() {
            if (window.__onyxAdBlockInstalled) return;
            window.__onyxAdBlockInstalled = true;

            // 1. Keep page visibility active for continuous audio playback
            try {
                Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
            } catch (e) {}

            // 2. Inject cosmetic CSS rules hiding YouTube mobile & desktop ad slots
            var style = document.createElement('style');
            style.id = 'onyx-adblock-style';
            style.textContent = [
                'ytm-promoted-sparkles-web-renderer',
                'ytm-promoted-video-renderer',
                'ytm-companion-slot',
                'ytm-mealbar-promo-renderer',
                'ytd-ad-slot-renderer',
                'ytd-banner-promo-renderer',
                'ytd-in-feed-ad-layout-renderer',
                'ytd-display-ad-renderer',
                'ytd-promoted-sparkles-web-renderer',
                'ytd-player-legacy-desktop-watch-ads-renderer',
                '.ytp-ad-overlay-container',
                '.ytp-ad-message-container',
                '.ad-container',
                '.ad-interrupting .ytp-ad-player-overlay',
                '#masthead-ad',
                '#player-ads',
                'ad-slot-renderer'
            ].join(', ') + ' { display: none !important; visibility: hidden !important; height: 0 !important; }';
            (document.head || document.documentElement).appendChild(style);

            // 3. Auto-skip / fast-forward video ads and dismiss idle popups
            function sweepAds() {
                try {
                    var skipSelectors = [
                        '.ytp-ad-skip-button',
                        '.ytp-ad-skip-button-modern',
                        '.ytp-skip-ad-button',
                        '.ytp-ad-overlay-close-button',
                        'button.ytp-ad-skip-button-modern'
                    ];
                    for (var i = 0; i < skipSelectors.length; i++) {
                        var btn = document.querySelector(skipSelectors[i]);
                        if (btn && btn.offsetParent !== null) {
                            btn.click();
                        }
                    }

                    var player = document.querySelector('.html5-video-player');
                    var video = document.querySelector('video');
                    if (player && video && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'))) {
                        video.muted = true;
                        if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.1) {
                            video.currentTime = video.duration;
                        }
                        if (video.paused) {
                            video.play().catch(function(){});
                        }
                    }

                    // Auto-confirm "Video paused. Continue watching?" dialogs in car mode
                    var confirmBtn = document.querySelector('yt-confirm-dialog-renderer #confirm-button button, .ytm-confirm-dialog-renderer button');
                    if (confirmBtn && confirmBtn.offsetParent !== null) {
                        var text = (confirmBtn.innerText || '').toLowerCase();
                        if (text.indexOf('yes') !== -1 || text.indexOf('sim') !== -1 || text.indexOf('continuar') !== -1) {
                            confirmBtn.click();
                        }
                    }
                } catch (e) {}
            }

            sweepAds();
            setInterval(sweepAds, 500);

            try {
                var observer = new MutationObserver(sweepAds);
                observer.observe(document.documentElement, { childList: true, subtree: true });
            } catch (e) {}
        })();
    """.trimIndent()
}
