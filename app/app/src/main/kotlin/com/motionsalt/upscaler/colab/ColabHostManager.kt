package com.motionsalt.upscaler.colab

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import com.motionsalt.colabhost.ColabAccount
import com.motionsalt.colabhost.ColabAccountStore
import com.motionsalt.colabhost.ColabHostController
import com.motionsalt.colabhost.ColabHostWebView
import com.motionsalt.colabhost.ColabProfileEngine
import com.motionsalt.core.COLAB_NOTEBOOK
import com.motionsalt.core.ColabCardAndStatusDetector
import com.motionsalt.core.ColabPageSignal
import com.motionsalt.core.Protocol
import com.motionsalt.upscaler.SessionService
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ColabHostMode { Idle, SignIn, Colab }

data class ColabHostState(
    val accounts: List<ColabAccount> = emptyList(),
    val activeAccount: ColabAccount? = null,
    val mode: ColabHostMode = ColabHostMode.Idle,
    val isBrowserVisible: Boolean = false,
    val isSessionActive: Boolean = false,
    val hasWebView: Boolean = false,
    val currentUrl: String = "",
    val pageTitle: String = "",
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val hasPopup: Boolean = false,
    val multiProfileSupported: Boolean = true,
    val privacyNoticeAccepted: Boolean = false,
    val showAccountsSheet: Boolean = false,
    val gpuUnavailableReason: String? = null,
    val runtimeDisconnectedReason: String? = null,
    val blockedHostNotice: String? = null,
    val externalOpenFailed: Boolean = false,
    val autoPairedSessionId: String? = null,
)

/**
 * Application-scoped coordinator for the embedded Colab Host browser, saved isolated accounts,
 * auto-pairing, GPU-limit helper, disconnect alerts, and foreground keep-alive service lifecycle.
 */
object ColabHostManager {
    private lateinit var app: Application
    private lateinit var profileEngine: ColabProfileEngine
    private lateinit var store: ColabAccountStore
    private lateinit var controller: ColabHostController
    private var extraTestOrigins: Set<String> = emptySet()
    private var defaultNotebookUrl: String = COLAB_NOTEBOOK
    private var initialized = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var snapshotJob: Job? = null

    private val _state = MutableStateFlow(ColabHostState())
    val state: StateFlow<ColabHostState> = _state.asStateFlow()

    var onColabDisconnectAlert: ((reason: String, accountNickname: String?) -> Unit)? = null

    fun init(application: Application) {
        if (initialized) return
        app = application
        SessionRepository.init(application)
        profileEngine = ColabProfileEngine(application)
        store = ColabAccountStore(application, profileEngine)
        profileEngine.purgeUnownedProfiles(store.listAccounts().map { it.profileName }.toSet())
        controller = buildController()
        observeController()
        initialized = true
        _state.update {
            it.copy(
                accounts = store.listAccounts(),
                multiProfileSupported = profileEngine.isMultiProfileSupported(),
                privacyNoticeAccepted = SessionRepository.prefs.colabPrivacyAccepted,
            )
        }
    }

    /** Test-only hook to allow a local loopback fake-Colab origin in instrumented tests. */
    fun configureForTest(
        application: Application,
        extraAllowedOrigins: Set<String>,
        notebookUrl: String = COLAB_NOTEBOOK,
    ) {
        if (!initialized) init(application)
        controller.stopSession()
        extraTestOrigins = extraAllowedOrigins
        defaultNotebookUrl = notebookUrl
        controller = buildController()
        observeController()
        _state.update {
            ColabHostState(
                accounts = store.listAccounts(),
                multiProfileSupported = profileEngine.isMultiProfileSupported(),
                privacyNoticeAccepted = SessionRepository.prefs.colabPrivacyAccepted,
            )
        }
    }

    fun resetTestOverrides() {
        extraTestOrigins = emptySet()
        defaultNotebookUrl = COLAB_NOTEBOOK
        if (initialized) {
            controller.stopSession()
            controller = buildController()
        observeController()
            _state.update {
                ColabHostState(
                    accounts = store.listAccounts(),
                    multiProfileSupported = profileEngine.isMultiProfileSupported(),
                    privacyNoticeAccepted = SessionRepository.prefs.colabPrivacyAccepted,
                )
            }
        }
    }

    private fun observeController() {
        snapshotJob?.cancel()
        snapshotJob = scope.launch {
            controller.snapshot.collect { snap ->
                _state.update { s ->
                    s.copy(
                        hasWebView = controller.webView != null,
                        currentUrl = snap.currentUrl,
                        pageTitle = snap.pageTitle,
                        progress = snap.progress,
                        isLoading = snap.isLoading,
                        hasPopup = snap.hasPopup,
                        isSessionActive = snap.keepAliveActive,
                        multiProfileSupported = snap.multiProfileSupported,
                    )
                }
            }
        }
    }

    private fun buildController(): ColabHostController {
        return ColabHostController(
            context = app,
            profileEngine = profileEngine,
            extraAllowedOrigins = extraTestOrigins,
            callbacks = ColabHostController.Callbacks(
                onPairingDetected = { raw -> handlePairingDetected(raw) },
                onSignals = { signals -> handleSignals(signals) },
                onExternalLink = { uri, _ -> openExternalInSystemBrowser(uri) },
                onBlockedNavigation = { ev ->
                    _state.update { it.copy(blockedHostNotice = ev.host) }
                },
                onKeepAliveChanged = { active ->
                    _state.update { it.copy(isSessionActive = active) }
                },
            ),
        )
    }

    val webView: ColabHostWebView?
        get() = if (initialized) controller.webView else null

    val popupWebView: WebView?
        get() = if (initialized) controller.activePopupWebView else null

    val isWakeLockHeld: Boolean
        get() = initialized && controller.isWakeLockHeld

    val isWifiLockHeld: Boolean
        get() = initialized && controller.isWifiLockHeld

    fun openAccountsSheet() {
        if (!initialized) return
        _state.update {
            it.copy(
                accounts = store.listAccounts(),
                showAccountsSheet = true,
                multiProfileSupported = profileEngine.isMultiProfileSupported(),
            )
        }
    }

    fun closeAccountsSheet() {
        _state.update { it.copy(showAccountsSheet = false) }
    }

    fun addAccount(nickname: String, openSignInImmediately: Boolean = true): ColabAccount {
        val created = store.addAccount(nickname)
        _state.update { it.copy(accounts = store.listAccounts()) }
        if (openSignInImmediately) {
            openSignIn(created)
        }
        return created
    }

    fun renameAccount(accountId: String, newNickname: String) {
        val updated = store.renameAccount(accountId, newNickname) ?: return
        _state.update { s ->
            s.copy(
                accounts = store.listAccounts(),
                activeAccount = if (s.activeAccount?.id == accountId) updated else s.activeAccount,
            )
        }
    }

    fun openSignIn(account: ColabAccount) {
        if (!initialized) return
        store.markUsed(account.id)
        controller.openSignIn(account)
        syncSnapshot(
            account = store.getAccount(account.id) ?: account,
            mode = ColabHostMode.SignIn,
            browserVisible = true,
            sessionActive = false,
            closeSheet = true,
        )
    }

    fun openColab(account: ColabAccount, notebookUrl: String = defaultNotebookUrl) {
        if (!initialized) return
        store.markUsed(account.id)
        controller.openColab(account, notebookUrl)
        syncSnapshot(
            account = store.getAccount(account.id) ?: account,
            mode = ColabHostMode.Colab,
            browserVisible = true,
            sessionActive = true,
            closeSheet = true,
            clearAlerts = true,
        )
        SessionService.start(app)
    }

    fun showBrowser() {
        if (!initialized || controller.webView == null) {
            openAccountsSheet()
            return
        }
        _state.update { it.copy(isBrowserVisible = true, showAccountsSheet = false) }
    }

    fun minimizeBrowser() {
        _state.update { it.copy(isBrowserVisible = false, showAccountsSheet = false) }
    }

    fun reload() {
        if (!initialized) return
        _state.update { it.copy(runtimeDisconnectedReason = null, gpuUnavailableReason = null) }
        controller.reload()
        syncFromController()
    }

    fun navigateBackOrMinimize(): Boolean {
        if (!initialized) return false
        val s = _state.value
        if (!s.isBrowserVisible) return false
        if (controller.goBack()) {
            syncFromController()
            return true
        }
        minimizeBrowser()
        return true
    }

    fun closePopup() {
        if (!initialized) return
        controller.closePopup()
        syncFromController()
    }

    fun stopColabSession() {
        if (!initialized) return
        controller.stopSession()
        _state.update {
            it.copy(
                activeAccount = null,
                mode = ColabHostMode.Idle,
                isBrowserVisible = false,
                isSessionActive = false,
                hasWebView = false,
                currentUrl = "",
                pageTitle = "",
                progress = 0,
                isLoading = false,
                hasPopup = false,
                gpuUnavailableReason = null,
                runtimeDisconnectedReason = null,
                autoPairedSessionId = null,
            )
        }
        val repoPhase = SessionRepository.state.value.phase
        if (!SessionRepository.prefs.sessionActive && (repoPhase == Phase.None || repoPhase == Phase.Disconnected || repoPhase == Phase.Ended)) {
            SessionService.stop(app)
        }
    }

    fun removeAccount(accountId: String) {
        if (!initialized) return
        val active = _state.value.activeAccount
        if (active?.id == accountId) {
            stopColabSession()
        }
        store.removeAccount(accountId)
        _state.update { it.copy(accounts = store.listAccounts()) }
    }

    fun removeAllAccounts() {
        if (!initialized) return
        val current = store.listAccounts()
        stopColabSession()
        controller.clearAllProfiles(current)
        store.removeAllAccounts()
        _state.update { it.copy(accounts = emptyList(), activeAccount = null) }
    }

    fun acceptPrivacyNotice() {
        if (!initialized) return
        SessionRepository.prefs.colabPrivacyAccepted = true
        _state.update { it.copy(privacyNoticeAccepted = true) }
    }

    fun dismissBlockedNotice() {
        _state.update { it.copy(blockedHostNotice = null, externalOpenFailed = false) }
    }

    fun dismissGpuBanner() {
        _state.update { it.copy(gpuUnavailableReason = null) }
    }

    fun dismissDisconnectBanner() {
        _state.update { it.copy(runtimeDisconnectedReason = null) }
    }

    /** Exposed for tests to feed page signals without waiting for live WebView DOM. */
    internal fun handleSignalsForTest(signals: List<ColabPageSignal>) = handleSignals(signals)

    /** Exposed for tests to verify navigation allow-list behavior on live controller. */
    internal fun evaluateNavigationForTest(url: String, isMainFrame: Boolean, hasUserGesture: Boolean): Boolean {
        return controller.evaluateNavigationForTest(url, isMainFrame, hasUserGesture)
    }

    private fun handlePairingDetected(rawCodeOrUri: String) {
        val pairing = ColabCardAndStatusDetector.extractPairingCode(rawCodeOrUri) ?: return
        val current = _state.value
        if (current.autoPairedSessionId == pairing.id) return

        _state.update {
            it.copy(
                autoPairedSessionId = pairing.id,
                isBrowserVisible = false,
                runtimeDisconnectedReason = null,
            )
        }
        SessionRepository.connect(Protocol.encode(pairing), deepLink = false)
    }

    private fun handleSignals(signals: List<ColabPageSignal>) {
        for (signal in signals) {
            when (signal) {
                is ColabPageSignal.PairingDetected -> handlePairingDetected(signal.code)
                is ColabPageSignal.GpuUnavailable -> {
                    _state.update { it.copy(gpuUnavailableReason = signal.snippet) }
                }
                is ColabPageSignal.RuntimeDisconnected -> {
                    val already = _state.value.runtimeDisconnectedReason != null
                    _state.update { it.copy(runtimeDisconnectedReason = signal.snippet) }
                    if (!already) {
                        val nick = _state.value.activeAccount?.nickname
                        SessionService.postColabDisconnectAlert(app, signal.snippet, nick)
                        onColabDisconnectAlert?.invoke(signal.snippet, nick)
                    }
                }
                ColabPageSignal.CardStopped -> {
                    val reason = "The Colab notebook cell stopped."
                    val already = _state.value.runtimeDisconnectedReason != null
                    _state.update { it.copy(runtimeDisconnectedReason = reason) }
                    if (!already) {
                        val nick = _state.value.activeAccount?.nickname
                        SessionService.postColabDisconnectAlert(app, reason, nick)
                        onColabDisconnectAlert?.invoke(reason, nick)
                    }
                }
            }
        }
    }

    private fun openExternalInSystemBrowser(uri: String) {
        val ok = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        }.isSuccess
        if (!ok) {
            _state.update { it.copy(externalOpenFailed = true) }
        }
    }

    private fun syncSnapshot(
        account: ColabAccount,
        mode: ColabHostMode,
        browserVisible: Boolean,
        sessionActive: Boolean,
        closeSheet: Boolean,
        clearAlerts: Boolean = false,
    ) {
        val snap = controller.snapshot.value
        _state.update { s ->
            s.copy(
                accounts = store.listAccounts(),
                activeAccount = account,
                mode = mode,
                isBrowserVisible = browserVisible,
                isSessionActive = sessionActive,
                hasWebView = controller.webView != null,
                currentUrl = snap.currentUrl,
                pageTitle = snap.pageTitle,
                progress = snap.progress,
                isLoading = snap.isLoading,
                hasPopup = snap.hasPopup,
                multiProfileSupported = snap.multiProfileSupported,
                showAccountsSheet = if (closeSheet) false else s.showAccountsSheet,
                gpuUnavailableReason = if (clearAlerts) null else s.gpuUnavailableReason,
                runtimeDisconnectedReason = if (clearAlerts) null else s.runtimeDisconnectedReason,
                autoPairedSessionId = if (clearAlerts) null else s.autoPairedSessionId,
            )
        }
    }

    private fun syncFromController() {
        val snap = controller.snapshot.value
        _state.update { s ->
            s.copy(
                hasWebView = controller.webView != null,
                currentUrl = snap.currentUrl,
                pageTitle = snap.pageTitle,
                progress = snap.progress,
                isLoading = snap.isLoading,
                hasPopup = snap.hasPopup,
                isSessionActive = snap.keepAliveActive,
            )
        }
    }
}
