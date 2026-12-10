package com.motionsalt.upscaler

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.PRESET_FILE_EXTENSION
import com.motionsalt.core.PRESET_MIME_TYPE
import com.motionsalt.core.PresetCodec
import com.motionsalt.core.PresetImportResult
import com.motionsalt.upscaler.data.PresetStorage
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.Workspace
import com.motionsalt.upscaler.ui.PresetImportDialog
import com.motionsalt.upscaler.ui.theme.MsTheme
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
class PresetExportImportF6Test {
    @get:Rule val compose = createComposeRule()

    private fun app() = ApplicationProvider.getApplicationContext<MsuApp>()

    @After
    fun tearDown() {
        Workspace.reset()
        SessionRepository.disconnect()
        SessionRepository.toConnect()
        SessionRepository.prefs.sp.edit().clear().commit()
    }

    @Test
    fun shareIntentUsesCustomExtensionMimeAndFileProvider() {
        val ctx = app()
        val json = PresetCodec.exportJson("Anime Sharp", JSONObject("""{"sharpen":45,"multipass":true}"""), "1.3.0")
        val chooser = PresetStorage.buildShareIntent(ctx, "Anime Sharp", json)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val inner = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(inner)
        assertEquals(Intent.ACTION_SEND, inner!!.action)
        assertEquals(PRESET_MIME_TYPE, inner.type)
        assertTrue((inner.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        val streamUri = IntentCompat.getParcelableExtra(inner, Intent.EXTRA_STREAM, Uri::class.java)
        assertNotNull(streamUri)
        assertTrue(streamUri.toString().endsWith(".$PRESET_FILE_EXTENSION"))
        val cached = File(ctx.cacheDir, "presets/Anime Sharp.$PRESET_FILE_EXTENSION")
        assertTrue(cached.isFile)
        assertTrue(cached.readText().contains("\"sharpen\": 45"))
    }

    @Test
    fun invalidPresetShowsHelpfulErrorDialogAndDoesNotModifyState() {
        val ctx = app()
        SessionRepository.init(ctx)
        Workspace.setParam("sharpen", 25)
        Workspace.stageImportBytes("not valid json".toByteArray())
        val err = Workspace.state.value.pendingPresetImport
        assertTrue(err is PresetImportResult.Error)

        var dismissed = false
        compose.setContent {
            MsTheme {
                PresetImportDialog(
                    result = err!!,
                    connected = false,
                    onDismiss = {
                        Workspace.dismissPresetImport()
                        dismissed = true
                    },
                    onConfirm = { _, _ -> },
                )
            }
        }
        compose.onNodeWithText(ctx.getString(R.string.preset_import_error_title)).assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.colab_got_it)).performClick()
        assertTrue(dismissed)
        assertEquals(25, Workspace.state.value.params.getInt("sharpen"))
    }

    @Test
    fun importPreviewRequiresConfirmationBeforeApplyingAndExportRoundTripWorks() {
        val ctx = app()
        SessionRepository.init(ctx)
        Workspace.setParam("sharpen", 20)
        Workspace.setParam("multipass", false)

        val exported = Workspace.exportPresetJson("Before Change")
        assertTrue(exported.contains("\"sharpen\": 20"))
        assertFalse(exported.contains("token"))

        val incomingJson = """{
            "format_version": 1,
            "name": "Crispy 2x",
            "params": {"sharpen": 70, "two_pass": true, "dehalo": 999, "bad_field": 1}
        }""".toByteArray()
        Workspace.stageImportBytes(incomingJson)
        val res = Workspace.state.value.pendingPresetImport
        assertTrue(res is PresetImportResult.Valid)

        var applied = false
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                MsTheme {
                    PresetImportDialog(
                        result = res!!,
                        connected = true,
                        onDismiss = { Workspace.dismissPresetImport() },
                        onConfirm = { name, apply ->
                            Workspace.confirmImportPreset(name, apply)
                            applied = true
                        },
                    )
                }
            }
            compose.mainClock.advanceTimeBy(200)
            shadowOf(ctx.mainLooper).idle()

            // Preview shows changes & clamping before apply
            compose.onNodeWithText(ctx.getString(R.string.preset_import_title)).assertIsDisplayed()
            compose.onNodeWithText("Sharpen: 20 -> 70").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Multipass (2 passes): false -> true").performScrollTo().assertIsDisplayed()
            // Not applied yet!
            assertFalse(applied)
            assertEquals(20, Workspace.state.value.params.getInt("sharpen"))

            compose.onNodeWithTag("confirm_import_preset_btn").performClick()
            compose.mainClock.advanceTimeBy(200)
            shadowOf(ctx.mainLooper).idle()
            assertTrue(applied)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        assertEquals(70, Workspace.state.value.params.getInt("sharpen"))
        assertEquals(100, Workspace.state.value.params.getInt("dehalo"))
        assertTrue("Crispy 2x" in Workspace.state.value.userPresets)
        assertNull(Workspace.state.value.pendingPresetImport)
    }

    @Test
    fun savedPresetsCanBeNamedListedRenamedAndDeleted() {
        val ctx = app()
        SessionRepository.init(ctx)
        Workspace.setParam("sharpen", 42)
        Workspace.savePreset("Anime Crisp")
        Workspace.setParam("sharpen", 15)
        Workspace.savePreset("Soft Film")
        assertEquals(listOf("Anime Crisp", "Soft Film"), Workspace.state.value.userPresets)

        Workspace.renamePreset("Soft Film", "Cinema Soft")
        assertEquals(listOf("Anime Crisp", "Cinema Soft"), Workspace.state.value.userPresets)

        Workspace.deletePreset("Anime Crisp")
        assertEquals(listOf("Cinema Soft"), Workspace.state.value.userPresets)
    }
}
