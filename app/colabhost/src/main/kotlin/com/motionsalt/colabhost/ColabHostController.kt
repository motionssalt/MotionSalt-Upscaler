package com.motionsalt.colabhost

import android.content.Context
import android.graphics.Bitmap
import android.os.Message
import android.util.Log
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.motionsalt.core.COLAB_NOTEBOOK
import com.motionsalt.core.ColabHostAllowList
import com.motionsalt.core.ColabPageSignal
import com.motionsalt.core.NavDecision
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BlockedNavEvent(
    val host: String,
    val reason: String,
    val timestampMs: Long,
)

data class ColabHostUiSnapshot(
    val activeAccount: ColabAccount? = null,
    val currentUrl: String = "",
    val pageTitle: String = "",
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val keepAliveActive: Boolean = false,
    val multiProfileSupported: Boolean = true,
    val hasPopup: Boolean = false,
    val blockedEvents: List<BlockedNavEvent> = emptyList(),
)

/**
 * Clean facade for the :colabhost module:
 * - Create/restore/clear isolated per-account WebView profiles
 * - Load Colab / Google Sign-In URLs under a strict navigation allow-list
 * - Observe connection card and Colab GPU/disconnect status (never scraping auth pages)
 * - Control background keep-alive (wake lock, Wi-Fi lock, WebView visibility guard)
 */
class ColabHostController(
    context: Context,
    private val profileEngine: ColabProfileEngine = ColabProfileEngine(context.applicationContext),
    private val locks: ColabKeepAliveLocks = ColabKeepAliveLocks(context.applicationContext),
    extraAllowedOrigins: Set<String> = emptySet(),
    private val callbacks: Callbacks = Callbacks(),
) {
    data class Callbacks(
        val onPairingDetected: (rawCodeOrUri: String) -> Unit = {},
        val onSignals: (List<ColabPageSignal>) -> Unit = {},
        val onExternalLink: (uri: String, host: String) -> Unit = { _, _ -> },
        val onBlockedNavigation: (BlockedNavEvent) -> Unit = {},
        val onKeepAliveChanged: (active: Boolean) -> Unit = {},
    )

    private val appContext = context.applicationContext
    private val allowList = ColabHostAllowList(extraAllowedOrigins)
    private val extraOrigins = extraAllowedOrigins

    private var mainWebView: ColabHostWebView? = null
    private var popupWebView: ColabHostWebView? = null

    private val _snapshot = MutableStateFlow(
        ColabHostUiSnapshot(multiProfileSupported = profileEngine.isMultiProfileSupported()),
    )
    val snapshot: StateFlow<ColabHostUiSnapshot> = _snapshot.asStateFlow()

    val webView: ColabHostWebView?
        get() = mainWebView

    val activePopupWebView: WebView?
        get() = popupWebView

    val isWakeLockHeld: Boolean
        get() = locks.isWakeLockHeld

    val isWifiLockHeld: Boolean
        get() = locks.isWifiLockHeld

    fun createOrRestoreProfile(account: ColabAccount): Boolean {
        return profileEngine.ensureProfile(account.profileName)
    }

    fun openSignIn(account: ColabAccount) {
        openUrlForAccount(account, GOOGLE_SIGNIN_URL, keepAlive = false)
    }

    fun openColab(account: ColabAccount, notebookUrl: String = COLAB_NOTEBOOK) {
        openUrlForAccount(account, notebookUrl, keepAlive = true)
    }

    fun openUrlForAccount(account: ColabAccount, url: String, keepAlive: Boolean) {
        val currentAcc = _snapshot.value.activeAccount
        if (mainWebView == null || currentAcc?.profileName != account.profileName) {
            rebuildWebViewFor(account)
        }
        setKeepAlive(keepAlive)
        loadUrl(url)
    }

    fun loadUrl(url: String) {
        val wv = mainWebView ?: return
        when (val decision = allowList.evaluate(url, isMainFrame = true, hasUserGesture = true)) {
            NavDecision.Allow -> {
                _snapshot.update { it.copy(currentUrl = url, isLoading = true, progress = 10) }
                wv.loadUrl(url)
            }
            is NavDecision.InterceptPairing -> {
                callbacks.onPairingDetected(decision.rawUri)
            }
            is NavDecision.OpenExternal -> {
                callbacks.onExternalLink(decision.uri, decision.host)
            }
            is NavDecision.Block -> {
                recordBlocked(decision.host, decision.reason)
            }
        }
    }

    fun reload() {
        mainWebView?.let { wv ->
            _snapshot.update { it.copy(isLoading = true, progress = 15) }
            wv.reload()
        }
    }

    fun goBack(): Boolean {
        val popup = popupWebView
        if (popup != null) {
            if (popup.canGoBack()) {
                popup.goBack()
            } else {
                closePopup()
            }
            return true
        }
        val wv = mainWebView ?: return false
        if (wv.canGoBack()) {
            wv.goBack()
            return true
        }
        return false
    }

    fun closePopup() {
        popupWebView?.let { p ->
            runCatching {
                p.stopLoading()
                p.loadUrl("about:blank")
                p.destroy()
            }
        }
        popupWebView = null
        _snapshot.update { it.copy(hasPopup = false) }
    }

    fun setKeepAlive(enabled: Boolean) {
        mainWebView?.keepAliveActive = enabled
        if (enabled) {
            locks.acquire()
            mainWebView?.let {
                runCatching {
                    it.onResume()
                    it.resumeTimers()
                }
            }
        } else {
            locks.release()
        }
        _snapshot.update { it.copy(keepAliveActive = enabled) }
        callbacks.onKeepAliveChanged(enabled)
    }

    fun clearProfile(account: ColabAccount): Boolean {
        if (_snapshot.value.activeAccount?.id == account.id) {
            stopSession()
        }
        return profileEngine.deleteProfile(account.profileName)
    }

    fun clearAllProfiles(accounts: List<ColabAccount>) {
        stopSession()
        profileEngine.deleteAllProfiles(accounts.map { it.profileName })
    }

    fun stopSession() {
        closePopup()
        setKeepAlive(false)
        mainWebView?.let { wv ->
            runCatching {
                wv.keepAliveActive = false
                wv.stopLoading()
                wv.loadUrl("about:blank")
                (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                wv.destroy()
            }
        }
        mainWebView = null
        _snapshot.update {
            ColabHostUiSnapshot(multiProfileSupported = profileEngine.isMultiProfileSupported())
        }
    }

    private fun rebuildWebViewFor(account: ColabAccount) {
        closePopup()
        mainWebView?.let { old ->
            runCatching {
                old.keepAliveActive = false
                old.stopLoading()
                old.loadUrl("about:blank")
                (old.parent as? android.view.ViewGroup)?.removeView(old)
                old.destroy()
            }
        }

        val wv = ColabHostWebView(appContext)
        if (!profileEngine.isMultiProfileSupported() &&
            _snapshot.value.activeAccount != null &&
            _snapshot.value.activeAccount?.id != account.id
        ) {
            profileEngine.clearFallbackStorage()
        }
        profileEngine.applyProfile(wv, account.profileName)
        wireMainWebView(wv, account)
        mainWebView = wv
        _snapshot.update {
            it.copy(
                activeAccount = account,
                currentUrl = "",
                pageTitle = "",
                progress = 0,
                isLoading = false,
                multiProfileSupported = profileEngine.isMultiProfileSupported(),
            )
        }
    }

    private fun wireMainWebView(wv: ColabHostWebView, account: ColabAccount) {
        ColabPageObserver.install(wv, extraOrigins) { signals ->
            dispatchSignals(signals)
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url?.toString().orEmpty()
                return handleNavigationDecision(
                    allowList.evaluate(
                        rawUrl = url,
                        isMainFrame = request.isForMainFrame,
                        hasUserGesture = request.hasGesture(),
                    ),
                )
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                _snapshot.update { it.copy(currentUrl = url, isLoading = true, progress = 15) }
            }

            override fun onPageFinished(view: WebView, url: String) {
                _snapshot.update {
                    it.copy(
                        currentUrl = url,
                        pageTitle = view.title.orEmpty(),
                        isLoading = false,
                        progress = 100,
                    )
                }
                ColabPageObserver.runFallbackScanIfAllowed(view, url, allowList) { signals ->
                    dispatchSignals(signals)
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                _snapshot.update { it.copy(progress = newProgress, isLoading = newProgress < 100) }
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (!title.isNullOrBlank()) {
                    _snapshot.update { it.copy(pageTitle = title) }
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                // Deny invasive media/camera/mic permissions; Colab notebook does not need them.
                request?.deny()
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                if (resultMsg == null || !isUserGesture) {
                    recordBlocked("popup", "unsolicited_popup_blocked")
                    return false
                }
                closePopup()
                val popup = ColabHostWebView(appContext)
                profileEngine.applyProfile(popup, account.profileName)
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url?.toString().orEmpty()
                        return when (val d = allowList.evaluate(url, isMainFrame = true, hasUserGesture = request.hasGesture())) {
                            NavDecision.Allow -> false
                            is NavDecision.InterceptPairing -> {
                                callbacks.onPairingDetected(d.rawUri)
                                closePopup()
                                true
                            }
                            is NavDecision.OpenExternal -> {
                                callbacks.onExternalLink(d.uri, d.host)
                                closePopup()
                                true
                            }
                            is NavDecision.Block -> {
                                recordBlocked(d.host, d.reason)
                                closePopup()
                                true
                            }
                        }
                    }
                }
                popup.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView?) {
                        closePopup()
                    }
                }
                popupWebView = popup
                _snapshot.update { it.copy(hasPopup = true) }
                val transport = resultMsg.obj as? WebView.WebViewTransport
                transport?.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView?) {
                closePopup()
            }
        }
    }

    internal fun evaluateNavigationForTest(url: String, isMainFrame: Boolean, hasUserGesture: Boolean): Boolean {
        return handleNavigationDecision(allowList.evaluate(url, isMainFrame, hasUserGesture))
    }

    private fun handleNavigationDecision(decision: NavDecision): Boolean {
        return when (decision) {
            NavDecision.Allow -> false
            is NavDecision.InterceptPairing -> {
                callbacks.onPairingDetected(decision.rawUri)
                true
            }
            is NavDecision.OpenExternal -> {
                callbacks.onExternalLink(decision.uri, decision.host)
                true
            }
            is NavDecision.Block -> {
                recordBlocked(decision.host, decision.reason)
                true
            }
        }
    }

    private fun dispatchSignals(signals: List<ColabPageSignal>) {
        signals.filterIsInstance<ColabPageSignal.PairingDetected>().forEach { p ->
            callbacks.onPairingDetected(p.code)
        }
        callbacks.onSignals(signals)
    }

    private fun recordBlocked(host: String, reason: String) {
        val ev = BlockedNavEvent(host = host.ifBlank { "unknown" }, reason = reason, timestampMs = System.currentTimeMillis())
        Log.i(TAG, "Blocked navigation host=${ev.host} reason=${ev.reason}")
        _snapshot.update { state ->
            state.copy(blockedEvents = (state.blockedEvents + ev).takeLast(20))
        }
        callbacks.onBlockedNavigation(ev)
    }

    companion object {
        private const val TAG = "ColabHost"
        const val GOOGLE_SIGNIN_URL = "https://accounts.google.com/"
    }
}
