package ru.aqara.trigger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object RuleStore {
    private const val PREFS = "rules"
    private const val KEY = "items"
    private const val LOG = "events"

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
        rules.forEach { r ->
            arr.put(JSONObject().put("phrase", r.phrase).put("uri", r.audioUri).put("repeat", r.repeat))
        }
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY, arr.toString()).apply()
    }

    fun addLog(context: Context, line: String) {
        val prefs = context.getSharedPreferences(PREFS, 0)
        val old = JSONArray(prefs.getString(LOG, "[]") ?: "[]")
        val arr = JSONArray().put(
            "${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())}  $line"
        )
        for (i in maxOf(0, old.length() - 29) until old.length()) arr.put(old.getString(i))
        prefs.edit().putString(LOG, arr.toString()).apply()
    }

    fun getLog(context: Context): List<String> {
        val arr = JSONArray(context.getSharedPreferences(PREFS, 0).getString(LOG, "[]") ?: "[]")
        return List(arr.length()) { arr.getString(it) }.reversed()
    }
}
