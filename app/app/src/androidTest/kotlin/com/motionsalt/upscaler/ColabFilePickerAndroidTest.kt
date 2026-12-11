package com.motionsalt.upscaler

import android.Manifest
import android.content.ContentValues
import android.net.Uri
import android.os.Debug
import android.provider.MediaStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.SessionRepository
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class ColabFilePickerAndroidTest {
    @get:Rule val notifications = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext.applicationContext as MsuApp
    private val device = UiDevice.getInstance(inst)

    @Test fun realSystemPickerDeliversMultipleAndLargeVideoAndRecoversFromCancel() {
        val server = FakeColabTestServer().also { it.start() }
        val documents = mutableListOf<Uri>()
        val size = 1L shl 30
        try {
            val resolver = app.contentResolver
            for ((name, bytes) in listOf("round6-large.mp4" to size, "round6-small.mp4" to 32L)) {
                val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }))
                documents += uri
                resolver.openFileDescriptor(uri, "w")!!.use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).use { out ->
                        out.channel.position(bytes - 1)
                        out.write(1)
                    }
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
            SessionRepository.prefs.onboarded = true
            SessionRepository.prefs.colabPrivacyAccepted = true
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    ColabHostManager.configureForTest(app, setOf(server.baseOrigin), "${server.baseOrigin}/pick")
                    val account = ColabHostManager.addAccount("Picker test", openSignInImmediately = false)
                    ColabHostManager.openColab(account)
                }
                click("Select video")
                assertTrue(device.wait(Until.hasObject(By.res("android:id/action_bar")), 8_000) ||
                    device.currentPackageName != app.packageName)
                device.pressBack()
                awaitJs("window.videoSize || 0", "0")
                scenario.onActivity { ColabHostManager.minimizeBrowser() }
                device.pressHome()
                // A real Home press leaves the activity STOPPED; ActivityScenario cannot resume it, so
                // return the way a user does (launcher intent, reorder to front) and poll the lifecycle.
                val front = requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                app.startActivity(front)
                val deadline = System.nanoTime() + 15_000_000_000L
                while (scenario.state != androidx.lifecycle.Lifecycle.State.RESUMED && System.nanoTime() < deadline) Thread.sleep(100)
                assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
                scenario.onActivity { ColabHostManager.showBrowser() }
                val beforeKb = Debug.getPss()
                click("Select video")
                showDownloadsIfNeeded()
                click("round6-large.mp4")
                awaitJs("window.videoSize || 0", size.toString())
                assertTrue("App-process PSS grew by >= 128 MiB", Debug.getPss() - beforeKb < 128 * 1024)
                click("Select several")
                showDownloadsIfNeeded()
                requireNotNull(device.wait(Until.findObject(By.text("round6-large.mp4")), 8_000)).longClick()
                click("round6-small.mp4")
                val open = confirmSelection()
                if (open == null) dumpHierarchy()
                assertNotNull("DocumentsUI multi-select confirmation", open)
                open!!.click()
                awaitJs("window.filesPicked || ''", "\"round6-large.mp4|round6-small.mp4\"")
            }
        } finally {
            inst.runOnMainSync {
                ColabHostManager.stopColabSession()
                ColabHostManager.removeAllAccounts()
                ColabHostManager.resetTestOverrides()
            }
            documents.forEach { app.contentResolver.delete(it, null, null) }
            server.stop()
        }
    }

    // DocumentsUI labels the multi-select confirmation differently per release ("Open", "Select", "Done").
    private fun confirmSelection(): androidx.test.uiautomator.UiObject2? {
        val end = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < end) {
            for (label in listOf("Open", "OPEN", "Select", "SELECT", "Done", "DONE")) {
                device.findObject(By.text(label).clickable(true))?.let { return it }
                device.findObject(By.text(label))?.let { return it }
            }
            device.findObject(By.res(java.util.regex.Pattern.compile(".*(action_menu_select|action_menu_open|button_select|menu_open).*")))
                ?.let { return it }
            Thread.sleep(300)
        }
        return null
    }

    private fun dumpHierarchy() {
        val out = java.io.ByteArrayOutputStream()
        runCatching { device.dumpWindowHierarchy(out) }
        out.toString().chunked(3000).forEachIndexed { i, c -> android.util.Log.e("PICKER_DUMP", "$i: $c") }
    }

    private fun showDownloadsIfNeeded() {
        if (device.wait(Until.hasObject(By.text("round6-large.mp4")), 2_000)) return
        val drawer = device.wait(Until.findObject(By.desc("Show roots")), 5_000)
            ?: device.findObject(By.desc("Open navigation drawer"))
        drawer?.click()
        click("Downloads")
    }

    private fun click(text: String) {
        val objectOnScreen = device.wait(Until.findObject(By.text(text)), 10_000)
        assertNotNull("Expected $text on screen", objectOnScreen)
        objectOnScreen!!.click()
    }

    private fun awaitJs(expression: String, value: String) {
        val results = LinkedBlockingQueue<String>()
        repeat(60) {
            inst.runOnMainSync { ColabHostManager.webView!!.evaluateJavascript(expression) { results.offer(it) } }
            if (results.poll(2, TimeUnit.SECONDS) == value) return
            Thread.sleep(100)
        }
        fail("Page did not report $value for $expression")
    }
}
