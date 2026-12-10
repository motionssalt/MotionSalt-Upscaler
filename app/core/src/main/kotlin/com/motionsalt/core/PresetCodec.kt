package com.motionsalt.core

import org.json.JSONObject

const val PRESET_FILE_EXTENSION = "msupreset"
const val PRESET_MIME_TYPE = "application/vnd.motionsalt.preset+json"
const val PRESET_FORMAT_ID = "motionsalt.preset"
const val PRESET_FORMAT_VERSION = 2
const val MAX_PRESET_BYTES = 65_536
const val MAX_PRESET_NAME_LEN = 40

data class PresetSettingDiff(
    val key: String,
    val label: String,
    val oldValue: String?,
    val newValue: String,
)

data class ValidatedPreset(
    val name: String,
    val settings: JSONObject,
    val formatVersion: Int,
    val appVersion: String?,
    val migratedFromVersion: Int?,
    val ignoredKeys: List<String>,
    val clampedKeys: List<String>,
    val diffs: List<PresetSettingDiff>,
)

sealed interface PresetImportResult {
    data class Valid(val preset: ValidatedPreset) : PresetImportResult
    data class Error(val message: String) : PresetImportResult
}

private data class Rule(
    val key: String,
    val type: String,
    val label: String,
    val options: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
)

object PresetCodec {
    private val CONTROL_CHARS = Regex("[\\x00-\\x1F\\x7F]")
    private val FILENAME_UNSAFE = Regex("[^A-Za-z0-9._ -]+")

    private val KNOWN_RULES: Map<String, Rule> = buildList {
        add(Rule("scale", "choice", "Scale", options = listOf("2x", "1x")))
        add(
            Rule(
                "quality_preset",
                "choice",
                "Quality preset",
                options = listOf("Custom", "V2 Anime 2 Pass", "V2 Anime 1 Pass", "V2 Live Action", "V2 Fast"),
            ),
        )
        add(Rule("speed_up", "choice", "Speed (FP16/FP32)", options = listOf("ON", "OFF")))
        val sliders = listOf(
            Triple("anti_alias_deblur", "Anti-Alias & Deblur", -100.0 to 100.0),
            Triple("reduce_noise", "Reduce Noise", 0.0 to 100.0),
            Triple("recover_details", "Recover Details", 0.0 to 100.0),
            Triple("dehalo", "Dehalo", 0.0 to 100.0),
            Triple("sharpen", "Sharpen", 0.0 to 100.0),
            Triple("revert_compression", "Revert Compression", 0.0 to 100.0),
            Triple("recover_original", "Recover Original Details", 0.0 to 100.0),
        )
        for ((k, lbl, range) in sliders) {
            add(Rule(k, "slider", lbl, min = range.first, max = range.second, step = 1.0))
        }
        add(Rule("multipass", "toggle", "Multipass (2 passes)"))
        for ((k, lbl, range) in sliders) {
            add(Rule("p2_$k", "slider", "Pass 2 - $lbl", min = range.first, max = range.second, step = 1.0))
        }
        val resOpts = listOf("1080p", "1440p", "2160p", "No Resize")
        add(Rule("input_video_resolution", "choice", "Input video resolution", options = resOpts))
        add(Rule("input_image_resolution", "choice", "Input image resolution", options = resOpts))
        add(Rule("output_video_resize", "choice", "Output video resize", options = listOf("Original AI Output", "1080p HD", "1440p 2K", "2160p 4K")))
        add(Rule("image_format", "choice", "Image format", options = listOf("PNG 8bit", "PNG 16bit", "TIFF 10bit", "TIFF 12bit", "TIFF 16bit")))
        add(Rule("encoder", "choice", "Video encoder", options = listOf("x264 8bit", "x265 8bit", "x265 10bit", "ProRes 4444 12bit", "FFV1 16bit Lossless")))
        add(Rule("save_frames", "choice", "Save every frame as 16-bit PNG", options = listOf("OFF", "ON")))
        add(Rule("quality", "slider", "Quality", min = 0.0, max = 51.0, step = 1.0))
    }.associateBy { it.key }

    fun sanitizeName(raw: String?, fallback: String = "Imported preset"): String {
        val cleaned = raw.orEmpty().replace(CONTROL_CHARS, "").trim().take(MAX_PRESET_NAME_LEN)
        return cleaned.ifEmpty { fallback }
    }

    fun safeFileName(name: String): String {
        val base = sanitizeName(name, "preset")
            .replace(FILENAME_UNSAFE, "_")
            .trim('.', ' ', '_')
            .take(40)
            .ifEmpty { "preset" }
        return "$base.$PRESET_FILE_EXTENSION"
    }

    fun exportJson(
        name: String,
        params: JSONObject,
        appVersion: String,
        controls: List<Control> = emptyList(),
    ): String {
        val rules = rulesFor(controls)
        val cleanSettings = JSONObject()
        val orderedKeys = if (controls.isNotEmpty()) controls.map { it.key } else KNOWN_RULES.keys.toList()
        for (key in orderedKeys) {
            if (!params.has(key) || params.isNull(key)) continue
            val rule = rules[key] ?: continue
            val value = params.get(key)
            val validated = validateValue(rule, value)
            if (validated != null) {
                cleanSettings.put(key, validated.first)
            }
        }
        // Include any remaining rule-matched keys even if order differs
        val keysIt = params.keys()
        while (keysIt.hasNext()) {
            val key = keysIt.next()
            if (cleanSettings.has(key) || params.isNull(key)) continue
            val rule = rules[key] ?: continue
            val validated = validateValue(rule, params.get(key))
            if (validated != null) {
                cleanSettings.put(key, validated.first)
            }
        }

        val root = JSONObject()
            .put("format", PRESET_FORMAT_ID)
            .put("format_version", PRESET_FORMAT_VERSION)
            .put("app_version", sanitizeName(appVersion, "unknown"))
            .put("name", sanitizeName(name, "MotionSalt Preset"))
            .put("settings", cleanSettings)
        return root.toString(2) + "\n"
    }

    fun parseAndValidate(
        rawBytes: ByteArray,
        controls: List<Control> = emptyList(),
        currentParams: JSONObject? = null,
    ): PresetImportResult {
        if (rawBytes.isEmpty()) {
            return PresetImportResult.Error("The preset file is empty.")
        }
        if (rawBytes.size > MAX_PRESET_BYTES) {
            return PresetImportResult.Error("This preset file is too large (maximum 64 KB).")
        }
        val text = try {
            rawBytes.toString(Charsets.UTF_8)
        } catch (_: Exception) {
            return PresetImportResult.Error("This preset file could not be read as UTF-8 text.")
        }
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return PresetImportResult.Error("This file is not valid preset JSON.")
        }

        val format = root.s("format")
        if (format != null && format != PRESET_FORMAT_ID && format != "msu.preset") {
            return PresetImportResult.Error("Unsupported preset file format.")
        }

        val rawVersion = root.opt("format_version")
        val version = when (rawVersion) {
            null, JSONObject.NULL -> 1
            is Number -> {
                val d = rawVersion.toDouble()
                if (!d.isFinite() || d != d.toInt().toDouble()) {
                    return PresetImportResult.Error("Invalid preset format version.")
                }
                d.toInt()
            }
            else -> return PresetImportResult.Error("Invalid preset format version.")
        }
        if (version < 1) {
            return PresetImportResult.Error("Invalid preset format version.")
        }
        if (version > PRESET_FORMAT_VERSION) {
            return PresetImportResult.Error("This preset was created by a newer version of MotionSalt Upscaler. Update the app to import it.")
        }

        val migratedFrom = if (version < PRESET_FORMAT_VERSION) version else null
        val rawSettings = when {
            root.optJSONObject("settings") != null -> root.getJSONObject("settings")
            version == 1 && root.optJSONObject("params") != null -> root.getJSONObject("params")
            else -> return PresetImportResult.Error("This preset file does not contain any settings.")
        }

        val migrated = if (version == 1) migrateV1Settings(rawSettings) else rawSettings
        val rules = rulesFor(controls)
        val validated = JSONObject()
        val ignored = mutableListOf<String>()
        val clamped = mutableListOf<String>()
        val diffs = mutableListOf<PresetSettingDiff>()

        val it = migrated.keys()
        while (it.hasNext()) {
            val key = it.next()
            val rule = rules[key]
            if (rule == null) {
                ignored += key
                continue
            }
            val rawVal = if (migrated.isNull(key)) null else migrated.get(key)
            val result = if (rawVal == null) null else validateValue(rule, rawVal)
            if (result == null) {
                ignored += key
                continue
            }
            val (cleanVal, wasClamped) = result
            validated.put(key, cleanVal)
            if (wasClamped) {
                clamped += "${rule.label}: $rawVal -> $cleanVal"
            }
            if (currentParams != null) {
                val cur = if (currentParams.has(key) && !currentParams.isNull(key)) currentParams.get(key) else null
                if (!valuesEqual(cur, cleanVal)) {
                    diffs += PresetSettingDiff(key, rule.label, cur?.toString(), cleanVal.toString())
                }
            } else {
                diffs += PresetSettingDiff(key, rule.label, null, cleanVal.toString())
            }
        }

        if (validated.length() == 0) {
            return PresetImportResult.Error("No valid upscaling settings were found in this preset.")
        }

        val name = sanitizeName(root.s("name"), "Imported preset")
        val appVer = root.s("app_version")?.let { sanitizeName(it, "") }?.takeIf { it.isNotEmpty() }
        return PresetImportResult.Valid(
            ValidatedPreset(
                name = name,
                settings = validated,
                formatVersion = version,
                appVersion = appVer,
                migratedFromVersion = migratedFrom,
                ignoredKeys = ignored.sorted(),
                clampedKeys = clamped,
                diffs = diffs,
            ),
        )
    }

    private fun migrateV1Settings(src: JSONObject): JSONObject {
        val out = JSONObject()
        val it = src.keys()
        while (it.hasNext()) {
            val k = it.next()
            val v = src.get(k)
            when (k) {
                "preset" -> if (!out.has("quality_preset")) out.put("quality_preset", v)
                "fp16" -> if (!out.has("speed_up")) {
                    val on = (v == true || v.toString().equals("true", true) || v.toString().equals("ON", true))
                    out.put("speed_up", if (on) "ON" else "OFF")
                }
                "two_pass" -> if (!out.has("multipass")) out.put("multipass", v)
                else -> out.put(k, v)
            }
        }
        return out
    }

    private fun rulesFor(controls: List<Control>): Map<String, Rule> {
        if (controls.isEmpty()) return KNOWN_RULES
        val out = LinkedHashMap<String, Rule>(controls.size)
        for (c in controls) {
            out[c.key] = Rule(c.key, c.type, c.label, c.options, c.min, c.max, c.step)
        }
        return out
    }

    /** Returns (cleanValue, wasClamped), or null if incompatible type / invalid choice. */
    private fun validateValue(rule: Rule, raw: Any): Pair<Any, Boolean>? = when (rule.type) {
        "toggle" -> when (raw) {
            is Boolean -> raw to false
            is String -> raw.toBooleanStrictOrNull()?.let { it to false }
            else -> null
        }
        "slider" -> {
            if (raw is Boolean) return null
            val num = when (raw) {
                is Number -> raw.toDouble()
                is String -> raw.toDoubleOrNull()
                else -> null
            } ?: return null
            if (!num.isFinite()) return null
            val min = rule.min
            val max = rule.max
            var clampedVal = num
            var wasClamped = false
            if (min != null && clampedVal < min) {
                clampedVal = min
                wasClamped = true
            }
            if (max != null && clampedVal > max) {
                clampedVal = max
                wasClamped = true
            }
            val step = rule.step ?: 1.0
            val integral = (step % 1.0 == 0.0) && ((min ?: 0.0) % 1.0 == 0.0)
            val finalVal: Any = if (integral) Math.round(clampedVal).toInt() else clampedVal
            if (integral && Math.round(num).toDouble() != num && !wasClamped) {
                wasClamped = true
            }
            finalVal to wasClamped
        }
        else -> {
            val s = raw.toString()
            if (rule.options.isNotEmpty() && s !in rule.options) null else s to false
        }
    }

    private fun valuesEqual(a: Any?, b: Any): Boolean {
        if (a == null) return false
        if (a is Number && b is Number) {
            return kotlin.math.abs(a.toDouble() - b.toDouble()) < 1e-6
        }
        return a.toString() == b.toString()
    }
}
