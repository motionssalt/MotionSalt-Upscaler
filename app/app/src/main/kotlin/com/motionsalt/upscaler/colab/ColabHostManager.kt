package com.motionsalt.upscaler.colab

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import com.motionsalt.colabhost.ColabAccount
import com.motionsalt.colabhost.ColabAccountStore
import com.motionsalt.colabhost.ColabHostController
import com.motionsalt.colabhost.ColabHostWebView
import com.motionsalt.colabhost.ColabProfileEngine
import com.motionsalt.colabhost.PendingNavChoice
import com.motionsalt.core.COLAB_NOTEBOOK
import com.motionsalt.core.ColabAllowMode
import com.motionsalt.core.ColabCardAndStatusDetector
import com.motionsalt.core.ColabPageSignal
import com.motionsalt.core.Protocol
import com.motionsalt.upscaler.SessionService
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ColabHostMode { Idle, SignIn, Colab }

data class ColabHostState(
    val accounts: List<ColabAccount> = emptyList(),
    val activeAccount: ColabAccount? = null,
    val selectedAccountId: String? = null,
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
    val pendingSignInDraft: Boolean = false,
    val signInSavedNickname: String? = null,
    val gpuUnavailableReason: String? = null,
    val runtimeDisconnectedReason: String? = null,
    val blockedHostNotice: String? = null,
    val pendingNavChoice: PendingNavChoice? = null,
    val externalOpenFailed: Boolean = false,
    val autoPairedSessionId: String? = null,
    val lastDetectedCode: String? = null,
)

/**
 * Application-scoped coordinator for the embedded Colab Host browser, saved isolated accounts,
 * Google Sign-In flow completion, auto-pairing, GPU-limit helper, disconnect alerts, and keep-alive.
 */
object ColabHostManager {
    private lateinit var app: Application
    private lateinit var profileEngine: ColabProfileEngine
    private lateinit var store: ColabAccountStore
    private lateinit var controller: ColabHostController
    private var extraTestOrigins: Set<String> = emptySet()
    private var defaultNotebookUrl: String = COLAB_NOTEBOOK
    private var initialized = false
    private var pendingDraftAccount: ColabAccount? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var snapshotJob: Job? = null

    private val _state = MutableStateFlow(ColabHostState())
    val state: StateFlow<ColabHostState> = _state.asStateFlow()

    var filePickerLauncher: ((Intent, (Array<Uri>?) -> Unit) -> Boolean)? = null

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
        val initialAccounts = store.listAccounts()
        _state.update {
            it.copy(
                accounts = initialAccounts,
                selectedAccountId = initialAccounts.firstOrNull()?.id,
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
        pendingDraftAccount = null
        extraTestOrigins = extraAllowedOrigins
        defaultNotebookUrl = notebookUrl
        controller = buildController()
        observeController()
        val accounts = store.listAccounts()
        _state.update {
            ColabHostState(
                accounts = accounts,
                selectedAccountId = accounts.firstOrNull()?.id,
                multiProfileSupported = profileEngine.isMultiProfileSupported(),
                privacyNoticeAccepted = SessionRepository.prefs.colabPrivacyAccepted,
            )
        }
    }

    fun resetTestOverrides() {
        extraTestOrigins = emptySet()
        defaultNotebookUrl = COLAB_NOTEBOOK
        pendingDraftAccount = null
        if (initialized) {
            controller.stopSession()
            controller = buildController()
            observeController()
            val accounts = store.listAccounts()
            _state.update {
                ColabHostState(
                    accounts = accounts,
                    selectedAccountId = accounts.firstOrNull()?.id,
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
                onExternalLink = { _, _ -> },
                onBlockedNavigation = { ev ->
                    if (!ev.uri.startsWith("https://", ignoreCase = true) || ev.host == "unknown") {
                        _state.update { it.copy(blockedHostNotice = ev.host) }
                    }
                },
                onExternalChoiceRequested = { choice ->
                    _state.update {
                        it.copy(
                            pendingNavChoice = choice,
                            blockedHostNotice = null,
                            externalOpenFailed = false,
                        )
                    }
                },
                onSignInCompleted = { _ -> completeSignIn() },
                onKeepAliveChanged = { active ->
                    _state.update { it.copy(isSessionActive = active) }
                },
            ),
        ).apply {
            launchFilePicker = { intent, complete ->
                _state.value.isBrowserVisible && (filePickerLauncher?.invoke(intent, complete) == true)
            }
        }
    }

    val webView: ColabHostWebView?
        get() = if (initialized) controller.webView else null

    val popupWebView: WebView?
        get() = if (initialized) controller.activePopupWebView else null

    val isWakeLockHeld: Boolean
        get() = initialized && controller.isWakeLockHeld

    val isWifiLockHeld: Boolean
        get() = initialized && controller.isWifiLockHeld

    /** Shows the active Colab browser, or starts Colab with the chosen account / prompts for one. */
    fun openColabOrShowBrowser() {
        if (!initialized) return
        if (_state.value.isSessionActive) {
            showBrowser()
        } else {
            openColabSelectedOrPrompt()
        }
    }

    /** Opens Colab directly with the chosen account, or opens the account picker if none is saved. */
    fun openColabSelectedOrPrompt() {
        if (!initialized) return
        val s = _state.value
        val accounts = s.accounts.ifEmpty { store.listAccounts() }
        if (accounts.isEmpty()) {
            openAccountsSheet()
            return
        }
        val chosen = accounts.firstOrNull { it.id == s.selectedAccountId } ?: accounts.first()
        openColab(chosen)
    }

    fun openAccountsSheet() {
        if (!initialized) return
        val accounts = store.listAccounts()
        _state.update {
            it.copy(
                accounts = accounts,
                selectedAccountId = it.selectedAccountId?.takeIf { sid -> accounts.any { a -> a.id == sid } }
                    ?: accounts.firstOrNull()?.id,
                showAccountsSheet = true,
                multiProfileSupported = profileEngine.isMultiProfileSupported(),
            )
        }
    }

    fun closeAccountsSheet() {
        _state.update { it.copy(showAccountsSheet = false) }
    }

    fun selectAccount(accountId: String) {
        _state.update { s ->
            if (s.accounts.any { it.id == accountId }) s.copy(selectedAccountId = accountId) else s
        }
    }

    fun addAccount(nickname: String, openSignInImmediately: Boolean = true): ColabAccount {
        if (!openSignInImmediately) {
            val created = store.addAccount(nickname)
            _state.update {
                it.copy(
                    accounts = store.listAccounts(),
                    selectedAccountId = created.id,
                    signInSavedNickname = null,
                )
            }
            return created
        }
        val draft = store.createDraft(nickname)
        pendingDraftAccount = draft
        openSignInInternal(draft, isDraft = true)
        return draft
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
        pendingDraftAccount = null
        store.markUsed(account.id)
        openSignInInternal(store.getAccount(account.id) ?: account, isDraft = false)
    }

    private fun openSignInInternal(account: ColabAccount, isDraft: Boolean) {
        if (!initialized) return
        controller.openSignIn(account)
        syncSnapshot(
            account = account,
            mode = ColabHostMode.SignIn,
            browserVisible = true,
            sessionActive = false,
            closeSheet = true,
            clearAlerts = true,
        )
        _state.update {
            it.copy(
                pendingSignInDraft = isDraft,
                pendingNavChoice = null,
                blockedHostNotice = null,
                signInSavedNickname = null,
            )
        }
    }

    /**
     * Completes the sign-in flow (either automatically upon landing on Google Account/Colab
     * or via the manual "Done" fallback), persists the account, and closes the sign-in view.
     */
    fun completeSignIn() {
        if (!initialized) return
        val draft = pendingDraftAccount
        val active = _state.value.activeAccount
        val saved = when {
            draft != null -> {
                pendingDraftAccount = null
                store.commitDraft(draft)
            }
            active != null -> {
                store.markUsed(active.id) ?: active
            }
            else -> null
        }
        controller.stopSession()
        val accounts = store.listAccounts()
        _state.update {
            it.copy(
                accounts = accounts,
                activeAccount = null,
                selectedAccountId = saved?.id ?: it.selectedAccountId ?: accounts.firstOrNull()?.id,
                mode = ColabHostMode.Idle,
                isBrowserVisible = false,
                isSessionActive = false,
                hasWebView = false,
                currentUrl = "",
                pageTitle = "",
                progress = 0,
                isLoading = false,
                hasPopup = false,
                pendingSignInDraft = false,
                pendingNavChoice = null,
                blockedHostNotice = null,
                signInSavedNickname = saved?.nickname,
            )
        }
    }

    fun clearSignInSavedNotice() {
        _state.update { it.copy(signInSavedNickname = null) }
    }

    fun openColab(account: ColabAccount, notebookUrl: String = defaultNotebookUrl) {
        if (!initialized) return
        pendingDraftAccount?.let { store.discardDraft(it) }
        pendingDraftAccount = null
        store.markUsed(account.id)
        val fresh = store.getAccount(account.id) ?: account
        controller.openColab(fresh, notebookUrl)
        syncSnapshot(
            account = fresh,
            mode = ColabHostMode.Colab,
            browserVisible = true,
            sessionActive = true,
            closeSheet = true,
            clearAlerts = true,
        )
        _state.update {
            it.copy(
                selectedAccountId = fresh.id,
                pendingSignInDraft = false,
                pendingNavChoice = null,
                blockedHostNotice = null,
                signInSavedNickname = null,
                lastDetectedCode = null,
            )
        }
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
        _state.update {
            it.copy(
                runtimeDisconnectedReason = null,
                gpuUnavailableReason = null,
                pendingNavChoice = null,
                blockedHostNotice = null,
            )
        }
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
        if (s.mode == ColabHostMode.SignIn && s.pendingSignInDraft) {
            stopColabSession()
        } else {
            minimizeBrowser()
        }
        return true
    }

    fun closePopup() {
        if (!initialized) return
        controller.closePopup()
        syncFromController()
    }

    fun allowPendingHostOnce() {
        if (!initialized) return
        val choice = _state.value.pendingNavChoice ?: return
        _state.update { it.copy(pendingNavChoice = null, blockedHostNotice = null, externalOpenFailed = false) }
        controller.allowHostOnceAndLoad(choice.host, choice.uri)
    }

    fun openPendingHostInBrowser() {
        if (!initialized) return
        val choice = _state.value.pendingNavChoice ?: return
        _state.update { it.copy(pendingNavChoice = null, blockedHostNotice = null) }
        openExternalInSystemBrowser(choice.uri)
    }

    fun dismissBlockedNotice() {
        _state.update { it.copy(blockedHostNotice = null, pendingNavChoice = null, externalOpenFailed = false) }
    }

    fun stopColabSession() {
        if (!initialized) return
        val draft = pendingDraftAccount
        pendingDraftAccount = null
        controller.stopSession()
        if (draft != null) {
            store.discardDraft(draft)
        }
        _state.update {
            it.copy(
                accounts = store.listAccounts(),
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
                pendingSignInDraft = false,
                pendingNavChoice = null,
                blockedHostNotice = null,
                gpuUnavailableReason = null,
                runtimeDisconnectedReason = null,
                autoPairedSessionId = null,
                lastDetectedCode = null,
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
        val remaining = store.listAccounts()
        _state.update {
            it.copy(
                accounts = remaining,
                selectedAccountId = it.selectedAccountId?.takeIf { sid -> remaining.any { a -> a.id == sid } }
                    ?: remaining.firstOrNull()?.id,
            )
        }
    }

    fun removeAllAccounts() {
        if (!initialized) return
        val current = store.listAccounts()
        stopColabSession()
        controller.clearAllProfiles(current)
        store.removeAllAccounts()
        _state.update { it.copy(accounts = emptyList(), activeAccount = null, selectedAccountId = null) }
    }

    fun acceptPrivacyNotice() {
        if (!initialized) return
        SessionRepository.prefs.colabPrivacyAccepted = true
        _state.update { it.copy(privacyNoticeAccepted = true) }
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
    internal fun evaluateNavigationForTest(
        url: String,
        isMainFrame: Boolean,
        hasUserGesture: Boolean,
        mode: ColabAllowMode? = null,
    ): Boolean {
        return if (mode != null) {
            controller.evaluateNavigationForTest(url, isMainFrame, hasUserGesture, mode)
        } else {
            controller.evaluateNavigationForTest(url, isMainFrame, hasUserGesture)
        }
    }

    /** Exposed for tests to simulate multi-step sign-in URL hops and completion detection. */
    internal fun processUrlChangeForTest(url: String) {
        controller.processUrlChangeForTest(url)
    }

    private fun handlePairingDetected(rawCodeOrUri: String) {
        val pairing = ColabCardAndStatusDetector.extractPairingCode(rawCodeOrUri) ?: return
        val encoded = Protocol.encode(pairing)
        val current = _state.value
        if (current.autoPairedSessionId == pairing.id) {
            if (current.lastDetectedCode != encoded) {
                _state.update { it.copy(lastDetectedCode = encoded) }
            }
            return
        }
        _state.update {
            it.copy(
                autoPairedSessionId = pairing.id,
                lastDetectedCode = encoded,
                isBrowserVisible = false,
                runtimeDisconnectedReason = null,
            )
        }
        SessionRepository.connect(encoded, deepLink = false)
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
