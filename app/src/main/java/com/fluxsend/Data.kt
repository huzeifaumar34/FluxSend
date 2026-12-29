package com.fluxsend

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

class Progress(
    val fraction: Float, val speed: Float, val done: Long, val total: Long,
    val index: Int, val count: Int, val name: String,
)

class Outcome(val ok: Boolean, val title: String, val detail: String, val apps: List<AppPackage> = emptyList())

class Entry(
    val time: Long, val sent: Boolean, val peer: String, val count: Int,
    val bytes: Long, val seconds: Float, val ok: Boolean, val names: String,
)

object History {
    private fun prefs(c: Context) = c.getSharedPreferences("history", 0)

    fun list(c: Context): List<Entry> = runCatching {
        val a = JSONArray(prefs(c).getString("list", "[]"))
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            Entry(o.getLong("t"), o.getBoolean("s"), o.getString("p"), o.getInt("c"),
                o.getLong("b"), o.getDouble("d").toFloat(), o.getBoolean("k"), o.getString("n"))
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun add(c: Context, e: Entry) {
        val a = JSONArray()
        (listOf(e) + list(c)).take(50).forEach {
            a.put(JSONObject().put("t", it.time).put("s", it.sent).put("p", it.peer).put("c", it.count)
                .put("b", it.bytes).put("d", it.seconds.toDouble()).put("k", it.ok).put("n", it.names))
        }
        prefs(c).edit().putString("list", a.toString()).apply()
    }

    fun clear(c: Context) = prefs(c).edit().clear().apply()
}

// A seleção é gravada em disco: o Android pode matar o app enquanto a câmera lê o QR
object Selection {
    private fun prefs(c: Context) = c.getSharedPreferences("selection", 0)

    fun save(c: Context, items: List<Item>) {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("u", it.uri.toString()).put("n", it.name).put("s", it.size).put("m", it.stamp).put("a", JSONArray(it.parts)))
        }
        prefs(c).edit().putString("items", a.toString()).apply()
    }

    fun load(c: Context): List<Item> = runCatching {
        val a = JSONArray(prefs(c).getString("items", "[]"))
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val parts = o.getJSONArray("a")
            Item(Uri.parse(o.getString("u")), o.getString("n"), o.getLong("s"), stamp = o.getLong("m"),
                parts = List(parts.length()) { parts.getString(it) })
        }
    }.getOrDefault(emptyList())
}
