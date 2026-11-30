package com.example.nettest

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class Scope(val fa: String) { INTERNAL("داخلی"), INTL("بین‌الملل") }
enum class Kind(val fa: String) {
    TCP("TCP"), UDP_DNS("UDP-DNS"), UDP_NTP("UDP-NTP"), UDP_STUN("UDP-STUN"), UDP_ECHO("UDP-Echo")
}

data class Server(
    val name: String,
    val host: String,
    val port: Int,
    val scope: Scope,
    val kind: Kind,
    val downUrl: String = "",
    val upUrl: String = "",
    val selected: Boolean = true
)

object ServerStore {
    private fun p(c: Context) = c.getSharedPreferences("nettest2", Context.MODE_PRIVATE)

    fun defaults(): List<Server> = listOf(
        Server("Cloudflare (سرعت)", "speed.cloudflare.com", 443, Scope.INTL, Kind.TCP,
            "https://speed.cloudflare.com/__down?bytes=50000000", "https://speed.cloudflare.com/__up"),
        Server("Hetzner آلمان", "speed.hetzner.de", 443, Scope.INTL, Kind.TCP, "https://speed.hetzner.de/100MB.bin"),
        Server("IP-Projects آلمان", "speedtest.ip-projects.de", 80, Scope.INTL, Kind.TCP),
        Server("Cloudflare DNS", "1.1.1.1", 53, Scope.INTL, Kind.UDP_DNS),
        Server("Google DNS", "8.8.8.8", 53, Scope.INTL, Kind.UDP_DNS),
        Server("Google STUN", "stun.l.google.com", 19302, Scope.INTL, Kind.UDP_STUN),
        Server("Cloudflare NTP", "time.cloudflare.com", 123, Scope.INTL, Kind.UDP_NTP),
        Server("DNS داخلی 5.200.200.200", "5.200.200.200", 53, Scope.INTERNAL, Kind.UDP_DNS),
        Server("DNS داخلی 217.218.127.127", "217.218.127.127", 53, Scope.INTERNAL, Kind.UDP_DNS),
    )

    fun load(c: Context): List<Server> {
        val raw = p(c).getString("servers", null) ?: return defaults()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Server(
                    o.getString("name"), o.getString("host"), o.getInt("port"),
                    Scope.valueOf(o.getString("scope")), Kind.valueOf(o.getString("kind")),
                    o.optString("down"), o.optString("up"), o.optBoolean("sel", true)
                )
            }
        } catch (e: Exception) { defaults() }
    }

    fun save(c: Context, l: List<Server>) {
        val a = JSONArray()
        l.forEach {
            a.put(JSONObject().put("name", it.name).put("host", it.host).put("port", it.port)
                .put("scope", it.scope.name).put("kind", it.kind.name)
                .put("down", it.downUrl).put("up", it.upUrl).put("sel", it.selected))
        }
        p(c).edit().putString("servers", a.toString()).apply()
    }

    const val DEF_DOMAINS = "twitter.com, youtube.com, instagram.com, telegram.org, facebook.com, whatsapp.com"
    fun loadDomains(c: Context): String = p(c).getString("domains", DEF_DOMAINS) ?: DEF_DOMAINS
    fun loadTarget(c: Context): String = p(c).getString("target", "1.1.1.1") ?: "1.1.1.1"
    fun saveDpi(c: Context, domains: String, target: String) {
        p(c).edit().putString("domains", domains).putString("target", target).apply()
    }
}
