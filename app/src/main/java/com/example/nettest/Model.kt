package com.example.nettest

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Server(
    val name: String,
    val host: String,
    val port: Int,
    val tag: String,
    val downloadUrl: String = "",
    val selected: Boolean = true
)

object ServerStore {
    private fun prefs(c: Context) = c.getSharedPreferences("nettest", Context.MODE_PRIVATE)

    fun defaults() = listOf(
        Server("Cloudflare", "1.1.1.1", 443, "Global", "https://speed.cloudflare.com/__down?bytes=25000000"),
        Server("Google DNS", "8.8.8.8", 443, "Global"),
        Server("IP-Projects (DE)", "speedtest.ip-projects.de", 80, "Europe"),
    )

    fun load(c: Context): List<Server> {
        val raw = prefs(c).getString("servers", null) ?: return defaults()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Server(o.getString("name"), o.getString("host"), o.getInt("port"),
                    o.optString("tag"), o.optString("url"), o.optBoolean("sel", true))
            }
        } catch (e: Exception) { defaults() }
    }

    fun save(c: Context, l: List<Server>) {
        val a = JSONArray()
        l.forEach {
            a.put(JSONObject().put("name", it.name).put("host", it.host).put("port", it.port)
                .put("tag", it.tag).put("url", it.downloadUrl).put("sel", it.selected))
        }
        prefs(c).edit().putString("servers", a.toString()).apply()
    }
}
