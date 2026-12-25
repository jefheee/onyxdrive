package com.onyxdrive.carhub.browser

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

data class BrowserTab(
    val id: Long,
    val title: String = "Nova Aba",
    val url: String = "",
    val userAgentMode: UserAgentMode = UserAgentMode.MOBILE,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false
)

/**
 * Multi-tab lifecycle & WebView pool manager adapted from DriveLaunch TabManager for Compose.
 * Automatically pauses inactive WebViews and resumes the active tab to preserve car memory & CPU.
 */
class TabManager(
    private val context: Context,
    private val maxTabs: Int = DEFAULT_MAX_TABS
) {
    private val nextId = AtomicLong(1L)
    private val webViews = LinkedHashMap<Long, WebView>()
    private val speechBridges = LinkedHashMap<Long, SpeechRecognitionBridge>()

    private val _tabsFlow = MutableStateFlow<List<BrowserTab>>(emptyList())
    val tabsFlow: StateFlow<List<BrowserTab>> = _tabsFlow.asStateFlow()

    private val _activeTabIdFlow = MutableStateFlow<Long?>(null)
    val activeTabIdFlow: StateFlow<Long?> = _activeTabIdFlow.asStateFlow()

    val activeTab: BrowserTab?
        get() {
            val activeId = _activeTabIdFlow.value ?: return null
            return _tabsFlow.value.firstOrNull { it.id == activeId }
        }

    fun ensureInitialTab(initialUrl: String? = null): BrowserTab {
        val existing = activeTab
        if (existing != null) {
            if (!initialUrl.isNullOrBlank() && existing.url != initialUrl) {
                loadUrlInTab(existing.id, initialUrl)
            }
            return existing
        }
        return createTab(initialUrl = initialUrl, activate = true)
            ?: _tabsFlow.value.first()
    }

    fun createTab(
        initialUrl: String? = null,
        userAgentMode: UserAgentMode = UserAgentMode.MOBILE,
        activate: Boolean = true
    ): BrowserTab? {
        if (_tabsFlow.value.size >= maxTabs) return null

        val normalizedUrl = initialUrl?.takeIf { it.isNotBlank() }?.let {
            BookmarkManager.formatNavigableUrl(it)
        }.orEmpty()
        val initialTitle = if (normalizedUrl.isNotBlank()) {
            BookmarkManager.displayTitleForUrl(normalizedUrl)
        } else {
            "Início"
        }

        val tab = BrowserTab(
            id = nextId.getAndIncrement(),
            title = initialTitle,
            url = normalizedUrl,
            userAgentMode = userAgentMode
        )

        _tabsFlow.update { it + tab }
        if (activate || _activeTabIdFlow.value == null) {
            switchToTab(tab.id)
        }
        return tab
    }

    fun switchToTab(tabId: Long) {
        if (_tabsFlow.value.none { it.id == tabId }) return

        val previousId = _activeTabIdFlow.value
        if (previousId != null && previousId != tabId) {
            webViews[previousId]?.apply {
                onPause()
                visibility = View.GONE
            }
        }

        _activeTabIdFlow.value = tabId
        webViews[tabId]?.apply {
            visibility = View.VISIBLE
            onResume()
        }
    }

    fun closeTab(tabId: Long) {
        val currentList = _tabsFlow.value
        val index = currentList.indexOfFirst { it.id == tabId }
        if (index < 0) return

        speechBridges.remove(tabId)?.destroy()
        webViews.remove(tabId)?.releaseCompletely()

        val updated = currentList.filterNot { it.id == tabId }
        _tabsFlow.value = updated

        if (updated.isEmpty()) {
            _activeTabIdFlow.value = null
            createTab(initialUrl = null, activate = true)
            return
        }

        if (_activeTabIdFlow.value == tabId) {
            val nextIndex = index.coerceAtMost(updated.lastIndex)
            switchToTab(updated[nextIndex].id)
        }
    }

    fun getOrCreateWebView(
        tabId: Long,
        isNightMode: Boolean,
        callbacksBuilder: (Long) -> BrowserCallbacks,
        onRequestSpeechPermission: (Long, String?) -> Unit
    ): WebView {
        webViews[tabId]?.let { existing ->
            existing.applyDarkMode(isNightMode)
            return existing
        }

        val tab = _tabsFlow.value.firstOrNull { it.id == tabId }
        val webView = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val bridge = SpeechRecognitionBridge(webView) { origin ->
            onRequestSpeechPermission(tabId, origin)
        }
        speechBridges[tabId] = bridge
        webViews[tabId] = webView

        configureWebView(
            webView = webView,
            callbacks = callbacksBuilder(tabId),
            userAgentMode = tab?.userAgentMode ?: UserAgentMode.MOBILE,
            isNightMode = isNightMode,
            speechBridge = bridge
        )

        if (tab != null && tab.url.isNotBlank()) {
            webView.loadUrl(tab.url)
        }

        if (_activeTabIdFlow.value == tabId) {
            webView.visibility = View.VISIBLE
            webView.onResume()
        } else {
            webView.visibility = View.GONE
            webView.onPause()
        }

        return webView
    }

    fun getActiveWebView(): WebView? = _activeTabIdFlow.value?.let { webViews[it] }

    fun getSpeechBridge(tabId: Long): SpeechRecognitionBridge? = speechBridges[tabId]

    fun loadUrlInTab(tabId: Long, rawInput: String) {
        val navigable = BookmarkManager.formatNavigableUrl(rawInput)
        if (navigable.isBlank()) return
        updateTab(tabId) { tab ->
            tab.copy(
                url = navigable,
                title = BookmarkManager.displayTitleForUrl(navigable)
            )
        }
        webViews[tabId]?.loadUrl(navigable)
    }

    fun loadUrlInActiveTab(rawInput: String) {
        val tabId = _activeTabIdFlow.value ?: createTab(initialUrl = rawInput, activate = true)?.id ?: return
        loadUrlInTab(tabId, rawInput)
    }

    fun showStartPageInActiveTab() {
        val tabId = _activeTabIdFlow.value ?: return
        webViews[tabId]?.stopLoading()
        updateTab(tabId) { it.copy(url = "", title = "Início", isLoading = false, progress = 0) }
    }

    fun cycleUserAgentInActiveTab(): UserAgentMode? {
        val tab = activeTab ?: return null
        val nextMode = tab.userAgentMode.next()
        setUserAgentMode(tab.id, nextMode)
        return nextMode
    }

    fun setUserAgentMode(tabId: Long, mode: UserAgentMode) {
        updateTab(tabId) { it.copy(userAgentMode = mode) }
        webViews[tabId]?.applyUserAgentMode(mode, reloadPage = true)
    }

    fun updateTab(tabId: Long, transform: (BrowserTab) -> BrowserTab) {
        _tabsFlow.update { tabs ->
            tabs.map { tab -> if (tab.id == tabId) transform(tab) else tab }
        }
    }

    fun goBack() {
        val webView = getActiveWebView() ?: return
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            showStartPageInActiveTab()
        }
    }

    fun goForward() {
        getActiveWebView()?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reloadOrStop() {
        val tab = activeTab ?: return
        val webView = getActiveWebView() ?: return
        if (tab.isLoading) {
            webView.stopLoading()
        } else if (tab.url.isNotBlank()) {
            webView.reload()
        }
    }

    fun applyThemeToAll(isDark: Boolean) {
        webViews.values.forEach { wv ->
            val isYt = wv.url?.contains("youtube.com", ignoreCase = true) == true
            WebViewThemeSync.applyTheme(wv, isDark = isDark, isYouTube = isYt)
        }
    }

    fun pauseAll() {
        webViews.values.forEach { wv ->
            wv.onPause()
        }
    }

    fun resumeActive() {
        val activeId = _activeTabIdFlow.value ?: return
        webViews[activeId]?.apply {
            visibility = View.VISIBLE
            onResume()
        }
    }

    fun scrollActiveBy(deltaY: Int) {
        getActiveWebView()?.evaluateJavascript(WebViewThemeSync.buildSmoothScrollJs(deltaY), null)
    }

    fun releaseAll() {
        speechBridges.values.forEach { it.destroy() }
        speechBridges.clear()
        webViews.values.forEach { it.releaseCompletely() }
        webViews.clear()
        _tabsFlow.value = emptyList()
        _activeTabIdFlow.value = null
    }

    companion object {
        const val DEFAULT_MAX_TABS = 6
    }
}
