package com.motionsalt.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetCodecTest {
    @Test
    fun exportAndImportRoundTripStripsSensitiveAndUnknownKeys() {
        val dirty = JSONObject(
            """{
                "scale": "2x",
                "quality_preset": "Custom",
                "sharpen": 35,
                "multipass": true,
                "p2_dehalo": 25,
                "url": "https://secret.example/video.mp4",
                "token": "tok_secret_123",
                "filename": "private_anime.mkv",
                "email": "user@example.com",
                "rv": "https://rv.example"
            }""",
        )
        val exported = PresetCodec.exportJson("Clean Anime 4K", dirty, appVersion = "1.3.0")
        assertFalse(exported.contains("secret.example"))
        assertFalse(exported.contains("tok_secret_123"))
        assertFalse(exported.contains("private_anime.mkv"))
        assertFalse(exported.contains("user@example.com"))
        assertFalse(exported.contains("rv.example"))

        val parsed = JSONObject(exported)
        assertEquals(PRESET_FORMAT_ID, parsed.getString("format"))
        assertEquals(PRESET_FORMAT_VERSION, parsed.getInt("format_version"))
        assertEquals("1.3.0", parsed.getString("app_version"))
        assertEquals("Clean Anime 4K", parsed.getString("name"))

        val current = JSONObject("""{"scale":"2x","quality_preset":"Custom","sharpen":20,"multipass":false,"p2_dehalo":10}""")
        val res = PresetCodec.parseAndValidate(exported.toByteArray(), currentParams = current)
        assertTrue(res is PresetImportResult.Valid)
        val valid = (res as PresetImportResult.Valid).preset
        assertEquals("Clean Anime 4K", valid.name)
        assertEquals(35, valid.settings.getInt("sharpen"))
        assertTrue(valid.settings.getBoolean("multipass"))
        assertEquals(25, valid.settings.getInt("p2_dehalo"))
        assertEquals(3, valid.diffs.size)
        assertTrue(valid.ignoredKeys.isEmpty())
        assertTrue(valid.clampedKeys.isEmpty())
    }

    @Test
    fun rejectsMalformedOversizedAndFutureVersions() {
        assertTrue(PresetCodec.parseAndValidate(ByteArray(0)) is PresetImportResult.Error)
        assertTrue(PresetCodec.parseAndValidate(ByteArray(MAX_PRESET_BYTES + 1) { 'a'.code.toByte() }) is PresetImportResult.Error)
        assertTrue(PresetCodec.parseAndValidate("not json {{{".toByteArray()) is PresetImportResult.Error)
        assertTrue(PresetCodec.parseAndValidate("""{"format":"other.app","format_version":2,"settings":{"sharpen":10}}""".toByteArray()) is PresetImportResult.Error)
        val future = PresetCodec.parseAndValidate("""{"format":"$PRESET_FORMAT_ID","format_version":99,"settings":{"sharpen":10}}""".toByteArray())
        assertTrue(future is PresetImportResult.Error)
        assertTrue((future as PresetImportResult.Error).message.contains("newer version"))
    }

    @Test
    fun migratesV1ClampsRangesAndIgnoresUnknownFields() {
        val v1Json = """{
            "format_version": 1,
            "name": "Old Preset\u0000",
            "unknown_top": "ignored",
            "params": {
                "preset": "Custom",
                "fp16": false,
                "two_pass": true,
                "sharpen": 999,
                "anti_alias_deblur": -250,
                "encoder": "nonexistent_codec",
                "__proto__": "evil",
                "url": "https://evil.invalid"
            }
        }"""
        val res = PresetCodec.parseAndValidate(v1Json.toByteArray())
        assertTrue(res is PresetImportResult.Valid)
        val valid = (res as PresetImportResult.Valid).preset
        assertEquals(1, valid.migratedFromVersion)
        assertEquals("Old Preset", valid.name)
        assertEquals("Custom", valid.settings.getString("quality_preset"))
        assertEquals("OFF", valid.settings.getString("speed_up"))
        assertTrue(valid.settings.getBoolean("multipass"))
        assertEquals(100, valid.settings.getInt("sharpen"))
        assertEquals(-100, valid.settings.getInt("anti_alias_deblur"))
        assertFalse(valid.settings.has("encoder"))
        assertFalse(valid.settings.has("url"))
        assertTrue("encoder" in valid.ignoredKeys)
        assertTrue("url" in valid.ignoredKeys)
        assertEquals(2, valid.clampedKeys.size)
        assertNotNull(PresetCodec.safeFileName("My/Bad:Preset*Name"))
        assertTrue(PresetCodec.safeFileName("My/Bad:Preset*Name").endsWith(".$PRESET_FILE_EXTENSION"))
    }
}
