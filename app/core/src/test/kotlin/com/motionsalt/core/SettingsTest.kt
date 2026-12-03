package com.motionsalt.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SettingsTest {
    @Test fun settingsVisibilityAndPresetOverlay(){
        val schema=JSONObject("""{"controls":[{"key":"quality_preset","type":"choice","default":"Custom"},{"key":"multipass","type":"toggle","default":false},{"key":"sharpen","type":"slider","default":20}]}""")
        val base=Settings.defaults(schema)
        val rule=JSONObject("""{"all":[{"key":"quality_preset","equals":"Custom"},{"key":"multipass","equals":true}]}""")
        assertFalse(Settings.condition(rule,base))
        val chosen=Settings.merge(base,JSONObject("""{"multipass":true,"sharpen":40,"obsolete":"no"}"""))
        assertTrue(Settings.condition(rule,chosen));assertFalse(chosen.has("obsolete"));assertEquals(40,chosen.getInt("sharpen"))
        chosen.put("quality_preset","V2 Anime 2 Pass");assertFalse(Settings.condition(rule,chosen))
    }
}
