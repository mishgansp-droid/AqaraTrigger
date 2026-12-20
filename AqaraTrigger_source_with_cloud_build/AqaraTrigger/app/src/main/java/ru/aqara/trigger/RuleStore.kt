package ru.aqara.trigger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object RuleStore {
    private const val PREFS = "rules"
    private const val KEY = "items"
    fun get(context: Context): MutableList<Rule> {
        val raw = context.getSharedPreferences(PREFS, 0).getString(KEY, "[]") ?: "[]"
        val arr = JSONArray(raw)
        return MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Rule(o.optString("phrase"), o.optString("uri"), o.optBoolean("repeat"))
        }
    }
    fun save(context: Context, rules: List<Rule>) {
        val arr = JSONArray()
        rules.forEach { r -> arr.put(JSONObject().put("phrase", r.phrase).put("uri", r.audioUri).put("repeat", r.repeat)) }
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY, arr.toString()).apply()
    }
}
