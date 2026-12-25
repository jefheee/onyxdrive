package com.onyxdrive.carhub.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

enum class UserAgentMode(
    val displayName: String,
    val shortLabel: String,
    val userAgentString: String,
    val useWideViewport: Boolean
) {
    MOBILE(
        displayName = "Mobile",
        shortLabel = "MOB",
        userAgentString = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36",
        useWideViewport = false
    ),
    DESKTOP(
        displayName = "Desktop",
        shortLabel = "PC",
        userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
        useWideViewport = true
    ),
    ANDROID_TV(
        displayName = "Android TV",
        shortLabel = "TV",
        userAgentString = "Mozilla/5.0 (Linux; Android 14; SHIELD Android TV Build/SR1A.211012.001) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
        useWideViewport = true
    );

    fun next(): UserAgentMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

data class BrowserCallbacks(
    val onUrlChange: (String) -> Unit = {},
    val onTitleChange: (String?) -> Unit = {},
    val onProgressChange: (Int) -> Unit = {},
    val onLoadingChange: (Boolean) -> Unit = {},
    val onNavigationStateChange: (canGoBack: Boolean, canGoForward: Boolean) -> Unit = { _, _ -> },
    val onEnterFullscreen: (View, WebChromeClient.CustomViewCallback) -> Unit = { _, _ -> },
    val onExitFullscreen: () -> Unit = {},
    val onAudioPermissionRequest: (PermissionRequest) -> Unit = { it.deny() },
    val onError: (Int, String?) -> Unit = { _, _ -> },
    val shouldInterceptRequest: ((WebView, WebResourceRequest) -> WebResourceResponse?)? = null,
    val onPageFinishedHook: ((WebView, String?) -> Unit)? = null
)

@SuppressLint("SetJavaScriptEnabled")
fun configureWebView(
    webView: WebView,
    callbacks: BrowserCallbacks = BrowserCallbacks(),
    userAgentMode: UserAgentMode = UserAgentMode.MOBILE,
    isNightMode: Boolean = true,
    speechBridge: SpeechRecognitionBridge? = null,
    textZoomPercent: Int = 100
) {
    with(webView) {
        setBackgroundColor(if (isNightMode) Color.parseColor("#0E1117") else Color.WHITE)
        isHorizontalScrollBarEnabled = false
        isVerticalScrollBarEnabled = true
        overScrollMode = View.OVER_SCROLL_NEVER

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            allowContentAccess = true
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            textZoom = textZoomPercent.coerceIn(70, 160)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            offscreenPreRaster = true
        }

        applyUserAgentMode(userAgentMode, reloadPage = false)
        applyDarkMode(isNightMode)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(this@with, true)
        }

        if (speechBridge != null && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            runCatching {
                WebViewCompat.removeWebMessageListener(this, SpeechRecognitionBridge.BRIDGE_OBJECT_NAME)
            }
            WebViewCompat.addWebMessageListener(
                this,
                SpeechRecognitionBridge.BRIDGE_OBJECT_NAME,
                setOf("*")
            ) { instance, message, sourceOrigin, isMainFrame, _ ->
                speechBridge.handleWebMessage(message, sourceOrigin, isMainFrame, instance.url)
            }
        }

        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return callbacks.shouldInterceptRequest?.invoke(view, request)
                    ?: super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val uri: Uri = request.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                // Allow standard web schemes in WebView, block external app-intent hijacking in car display
                return scheme !in ALLOWED_WEB_SCHEMES
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                callbacks.onLoadingChange(true)
                url?.let(callbacks.onUrlChange)
                callbacks.onNavigationStateChange(view.canGoBack(), view.canGoForward())
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                callbacks.onLoadingChange(false)
                view.evaluateJavascript(SpeechRecognitionBridge.POLYFILL_JS, null)
                callbacks.onPageFinishedHook?.invoke(view, url)
                url?.let(callbacks.onUrlChange)
                callbacks.onNavigationStateChange(view.canGoBack(), view.canGoForward())
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) {
                    callbacks.onLoadingChange(false)
                    callbacks.onError(error.errorCode, error.description?.toString())
                }
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                callbacks.onProgressChange(newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                callbacks.onTitleChange(title)
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view != null && callback != null) {
                    callbacks.onEnterFullscreen(view, callback)
                } else {
                    super.onShowCustomView(view, callback)
                }
            }

            override fun onHideCustomView() {
                callbacks.onExitFullscreen()
                super.onHideCustomView()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return

                val resources = request.resources ?: emptyArray()
                val hasProtectedMedia = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in resources
                val hasAudioCapture = PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources

                when {
                    // Automatically grant Widevine/EME protected media for Netflix, Globoplay, Prime Video
                    hasProtectedMedia && !hasAudioCapture -> {
                        this@with.post {
                            request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
                        }
                    }

                    hasAudioCapture -> {
                        callbacks.onAudioPermissionRequest(request)
                    }

                    else -> {
                        request.deny()
                    }
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean = false
        }
    }
}

fun WebView.applyUserAgentMode(mode: UserAgentMode, reloadPage: Boolean = true) {
    settings.userAgentString = mode.userAgentString
    settings.useWideViewPort = mode.useWideViewport
    settings.loadWithOverviewMode = mode.useWideViewport

    if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
        val isDesktop = mode == UserAgentMode.DESKTOP
        val platform = when (mode) {
            UserAgentMode.DESKTOP -> "Windows"
            UserAgentMode.MOBILE, UserAgentMode.ANDROID_TV -> "Android"
        }
        val model = when (mode) {
            UserAgentMode.ANDROID_TV -> "SHIELD Android TV"
            else -> ""
        }
        val metadata = UserAgentMetadata.Builder()
            .setBrandVersionList(
                listOf(
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Chromium")
                        .setMajorVersion("133")
                        .setFullVersion("133.0.0.0")
                        .build(),
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Google Chrome")
                        .setMajorVersion("133")
                        .setFullVersion("133.0.0.0")
                        .build()
                )
            )
            .setFullVersion("133.0.0.0")
            .setPlatform(platform)
            .setPlatformVersion(if (isDesktop) "10.0.0" else "15.0.0")
            .setArchitecture(if (isDesktop) "x86" else "")
            .setModel(model)
            .setMobile(mode == UserAgentMode.MOBILE)
            .setBitness(if (isDesktop) 64 else UserAgentMetadata.BITNESS_DEFAULT)
            .setWow64(false)
            .build()
        runCatching { WebSettingsCompat.setUserAgentMetadata(settings, metadata) }
    }

    if (reloadPage && !url.isNullOrBlank()) {
        reload()
    }
}

fun WebView.applyDarkMode(isNightMode: Boolean) {
    setBackgroundColor(if (isNightMode) Color.parseColor("#0E1117") else Color.WHITE)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, isNightMode) }
    }
}

fun WebView.releaseCompletely() {
    stopLoading()
    (parent as? ViewGroup)?.removeView(this)
    removeAllViews()
    webChromeClient = null
    webViewClient = WebViewClient()
    destroy()
}

private val ALLOWED_WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript")
