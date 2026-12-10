package com.motionsalt.colabhost

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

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
        var wiped = false
        runCatching {
            val store = ProfileStore.getInstance()
            store.getProfile(profileName)?.let { profile ->
                profile.cookieManager.removeAllCookies(null)
                profile.cookieManager.flush()
                profile.webStorage.deleteAllData()
                wiped = true
            }
            if (store.deleteProfile(profileName)) {
                wiped = true
            }
        }
        return wiped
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
