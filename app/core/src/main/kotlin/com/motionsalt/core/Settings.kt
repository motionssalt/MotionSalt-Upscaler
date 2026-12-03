package com.motionsalt.core

import org.json.JSONObject

object Settings {
    fun condition(rule: JSONObject?, values: JSONObject): Boolean {
        if(rule==null) return true
        val all=rule.optJSONArray("all")
        if(all!=null) return (0 until all.length()).all{condition(all.getJSONObject(it),values)}
        return values.opt(rule.optString("key"))==rule.opt("equals")
    }
    fun defaults(schema:JSONObject):JSONObject {
        val controls=schema.getJSONArray("controls")
        return JSONObject().apply { for(i in 0 until controls.length()) {
            val c=controls.getJSONObject(i);put(c.getString("key"),c.get("default"))
        } }
    }
    fun merge(defaults:JSONObject,saved:JSONObject):JSONObject = JSONObject(defaults.toString()).also{ out ->
        defaults.keys().forEach { key -> if(saved.has(key)) out.put(key,saved.get(key)) }
    }
}
