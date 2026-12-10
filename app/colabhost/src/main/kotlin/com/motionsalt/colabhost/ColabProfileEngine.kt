package com.motionsalt.colabhost

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.Executors

/**
 * Manages isolated browser profiles using AndroidX WebKit ProfileStore (MULTI_PROFILE).
 * Never reads, copies, logs, or exports cookies or credentials.
 */
interface ProfileBackend {
    fun isMultiProfileSupported(): Boolean
    fun ensureProfile(profileName: String): Boolean
    fun applyProfile(webView: WebView, profileName: String): Boolean
    fun deleteProfile(profileName: String): Boolean
    fun clearFallbackStorage()
}

class WebKitProfileBackend(private val context: Context) : ProfileBackend {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gcExecutor = Executors.newSingleThreadExecutor()

    override fun isMultiProfileSupported(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    override fun ensureProfile(profileName: String): Boolean {
        if (!isMultiProfileSupported()) return false
        return runCatching {
            ProfileStore.getInstance().getOrCreateProfile(profileName)
            true
        }.getOrDefault(false)
    }

    override fun applyProfile(webView: WebView, profileName: String): Boolean {
        if (!isMultiProfileSupported()) {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(webView, true)
            return false
        }
        return runCatching {
            val store = ProfileStore.getInstance()
            store.getOrCreateProfile(profileName)
            WebViewCompat.setProfile(webView, profileName)
            val profile = WebViewCompat.getProfile(webView)
            profile.cookieManager.setAcceptCookie(true)
            profile.cookieManager.setAcceptThirdPartyCookies(webView, true)
            true
        }.getOrDefault(false)
    }

    override fun deleteProfile(profileName: String): Boolean {
        if (!isMultiProfileSupported()) {
            clearFallbackStorage()
            return true
        }
        val store = runCatching { ProfileStore.getInstance() }.getOrNull() ?: return false
        val dataWiped = wipeProfileData(store, profileName)
        val deletedNow = tryDeleteProfile(store, profileName)
        if (!deletedNow && store.getProfile(profileName) != null) {
            // A just-destroyed WebView can hold a native AwBrowserContext reference until
            // Chromium CleanupReference runs after GC and the main looper drains.
            for (delayMs in longArrayOf(50L, 150L, 350L, 700L, 1200L, 2000L, 3000L)) {
                mainHandler.postDelayed({
                    if (store.getProfile(profileName) == null) return@postDelayed
                    if (delayMs in longArrayOf(150L, 700L, 1500L, 2000L)) {
                        gcExecutor.execute {
                            runCatching {
                                Runtime.getRuntime().gc()
                                Runtime.getRuntime().runFinalization()
                            }
                            mainHandler.post { tryDeleteProfile(store, profileName) }
                        }
                    } else {
                        tryDeleteProfile(store, profileName)
                    }
                }, delayMs)
            }
        }
        return deletedNow || dataWiped
    }

    private fun wipeProfileData(store: ProfileStore, profileName: String): Boolean {
        return runCatching {
            val profile = store.getProfile(profileName) ?: return false
            profile.cookieManager.removeAllCookies(null)
            profile.cookieManager.flush()
            profile.webStorage.deleteAllData()
            true
        }.getOrDefault(false)
    }

    private fun tryDeleteProfile(store: ProfileStore, profileName: String): Boolean {
        return try {
            val ok = store.deleteProfile(profileName)
            Log.i(TAG, "deleteProfile($profileName) -> $ok (remaining=${store.getAllProfileNames()})")
            ok
        } catch (t: Throwable) {
            Log.w(TAG, "Deferred deleteProfile($profileName) threw ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    override fun clearFallbackStorage() {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching { WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword() }
    }

    companion object {
        private const val TAG = "ColabProfileEngine"
    }
}

class ColabProfileEngine(
    private val backend: ProfileBackend,
) {
    constructor(context: Context) : this(WebKitProfileBackend(context.applicationContext))

    fun isMultiProfileSupported(): Boolean = backend.isMultiProfileSupported()
    fun ensureProfile(profileName: String): Boolean = backend.ensureProfile(profileName)
    fun applyProfile(webView: WebView, profileName: String): Boolean = backend.applyProfile(webView, profileName)
    fun deleteProfile(profileName: String): Boolean = backend.deleteProfile(profileName)
    fun deleteAllProfiles(profileNames: List<String>) {
        profileNames.forEach { backend.deleteProfile(it) }
        backend.clearFallbackStorage()
    }
    fun clearFallbackStorage() = backend.clearFallbackStorage()
}
