package com.example.nettest

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.security.cert.X509Certificate
import javax.net.ssl.SNIHostName
import javax.net.ssl.SNIServerName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.random.Random

object Net {
    class Probe(val ok: Boolean, val ms: Double, val err: String)

    fun resolve(host: String): InetAddress? = try { InetAddress.getByName(host) } catch (e: Exception) { null }

    // ---------- TCP ----------
    fun tcpRtt(addr: InetAddress, port: Int, timeout: Int = 2500): Double? {
        val t0 = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress(addr, port), timeout) }
            (System.nanoTime() - t0) / 1e6
        } catch (e: Exception) { null }
    }

    // ---------- UDP ----------
    fun dnsQuery(name: String, type: Int = 1): ByteArray {
        val o = ByteArrayOutputStream()
        val id = Random.nextInt(0x10000)
        o.write(id shr 8); o.write(id and 0xff)
        o.write(byteArrayOf(0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        name.split(".").forEach { o.write(it.length); o.write(it.toByteArray()) }
        o.write(0); o.write(0); o.write(type); o.write(0); o.write(1)
        return o.toByteArray()
    }

    private fun payload(k: Kind): ByteArray = when (k) {
        Kind.UDP_DNS -> dnsQuery("example.com")
        Kind.UDP_NTP -> ByteArray(48).also { it[0] = 0x1B }
        Kind.UDP_STUN -> ByteArray(20).also {
            it[1] = 1; it[4] = 0x21; it[5] = 0x12; it[6] = 0xA4.toByte(); it[7] = 0x42
            Random.nextBytes(12).copyInto(it, 8)
        }
        else -> Random.nextBytes(32)
    }

    fun udpRtt(addr: InetAddress, port: Int, kind: Kind, timeout: Int): Double? = try {
        DatagramSocket().use { s ->
            s.soTimeout = timeout
            val d = payload(kind)
            val t0 = System.nanoTime()
            s.send(DatagramPacket(d, d.size, addr, port))
            val buf = ByteArray(1500)
            s.receive(DatagramPacket(buf, buf.size))
            (System.nanoTime() - t0) / 1e6
        }
    } catch (e: Exception) { null }

    private fun skipName(b: ByteArray, start: Int, n: Int): Int {
        var i = start
        while (i < n) {
            val l = b[i].toInt() and 255
            if (l == 0) return i + 1
            if ((l and 0xC0) == 0xC0) return i + 2
            i += l + 1
        }
        return n
    }

    fun parseA(b: ByteArray, n: Int): List<String> {
        if (n < 12) return emptyList()
        val an = ((b[6].toInt() and 255) shl 8) or (b[7].toInt() and 255)
        var i = skipName(b, 12, n) + 4
        val out = mutableListOf<String>()
        for (k in 0 until an) {
            if (i >= n) break
            i = skipName(b, i, n)
            if (i + 10 > n) break
            val type = ((b[i].toInt() and 255) shl 8) or (b[i + 1].toInt() and 255)
            val rd = ((b[i + 8].toInt() and 255) shl 8) or (b[i + 9].toInt() and 255)
            i += 10
            if (type == 1 && rd == 4 && i + 4 <= n)
                out.add("${b[i].toInt() and 255}.${b[i + 1].toInt() and 255}.${b[i + 2].toInt() and 255}.${b[i + 3].toInt() and 255}")
            i += rd
        }
        return out
    }

    fun udpDnsResolve(addr: InetAddress, port: Int, name: String, timeout: Int = 2000): List<String>? = try {
        DatagramSocket().use { s ->
            s.soTimeout = timeout
            val q = dnsQuery(name)
            s.send(DatagramPacket(q, q.size, addr, port))
            val buf = ByteArray(1500)
            val p = DatagramPacket(buf, buf.size)
            s.receive(p)
            parseA(buf, p.length)
        }
    } catch (e: Exception) { null }

    fun doh(name: String): List<String>? = try {
        val c = URL("https://1.1.1.1/dns-query?name=$name&type=A").openConnection() as HttpURLConnection
        c.setRequestProperty("accept", "application/dns-json")
        c.connectTimeout = 4000; c.readTimeout = 4000
        val txt = c.inputStream.bufferedReader().readText()
        c.disconnect()
        val ans = JSONObject(txt).optJSONArray("Answer")
        val out = mutableListOf<String>()
        if (ans != null) for (i in 0 until ans.length()) {
            val o = ans.getJSONObject(i)
            if (o.getInt("type") == 1) out.add(o.getString("data"))
        }
        out
    } catch (e: Exception) { null }

    fun bogon(ip: String): Boolean {
        val p = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || p[0] == 127 || p[0] == 0 ||
            (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
    }

    /** QUIC version-negotiation probe: reserved version, any reply => UDP/443 path works. */
    fun quicProbe(addr: InetAddress, port: Int = 443, timeout: Int = 2000): Double? = try {
        DatagramSocket().use { s ->
            s.soTimeout = timeout
            val p = ByteArray(1200)
            p[0] = 0xC0.toByte()
            p[1] = 0x0a; p[2] = 0x0a; p[3] = 0x0a; p[4] = 0x0a
            p[5] = 8; Random.nextBytes(8).copyInto(p, 6)
            p[14] = 8; Random.nextBytes(8).copyInto(p, 15)
            val t0 = System.nanoTime()
            s.send(DatagramPacket(p, p.size, addr, port))
            val buf = ByteArray(1500)
            s.receive(DatagramPacket(buf, buf.size))
            (System.nanoTime() - t0) / 1e6
        }
    } catch (e: Exception) { null }

    // ---------- TLS / HTTP probes for DPI ----------
    // Diagnostic only: certificates are not validated because we only observe whether the handshake completes.
    private object TrustAll : X509TrustManager {
        override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) {}
        override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }

    fun classify(e: Exception): String {
        val m = (e.message ?: "").lowercase()
        return when {
            e is SocketTimeoutException || m.contains("timed out") -> "TIMEOUT"
            m.contains("reset") -> "RESET"
            m.contains("alert") || m.contains("handshake_failure") -> "TLS_ALERT"
            m.contains("closed") || m.contains("eof") || m.contains("abort") -> "CLOSED"
            e is ConnectException -> "CONNECT_FAIL"
            else -> e.javaClass.simpleName
        }
    }

    fun tlsProbe(ip: String, port: Int, sni: String, timeout: Int = 4000): Probe {
        val t0 = System.nanoTime()
        val raw = Socket()
        return try {
            raw.connect(InetSocketAddress(ip, port), timeout)
            raw.soTimeout = timeout
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf<TrustManager>(TrustAll), null)
            val ssl = ctx.socketFactory.createSocket(raw, sni, port, true) as SSLSocket
            val pr = ssl.sslParameters
            pr.serverNames = listOf<SNIServerName>(SNIHostName(sni))
            ssl.sslParameters = pr
            ssl.startHandshake()
            Probe(true, (System.nanoTime() - t0) / 1e6, "")
        } catch (e: Exception) {
            Probe(false, (System.nanoTime() - t0) / 1e6, classify(e))
        } finally {
            try { raw.close() } catch (_: Exception) {}
        }
    }

    fun httpHost(ip: String, host: String, timeout: Int = 4000): String = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, 80), timeout)
            s.soTimeout = timeout
            s.getOutputStream().write(
                "GET / HTTP/1.1\r\nHost: $host\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n".toByteArray())
            val buf = ByteArray(2048)
            val n = s.getInputStream().read(buf)
            if (n <= 0) "CLOSED" else {
                val txt = String(buf, 0, n)
                val first = txt.lineSequence().first().take(60)
                if (txt.contains("10.10.34.") || txt.contains("iframe", true)) "BLOCKPAGE ($first)" else first
            }
        }
    } catch (e: Exception) { classify(e) }

    // ---------- Transfers ----------
    fun download(url: String, secs: Int): Pair<List<Double>, Int> {
        val samples = mutableListOf<Double>()
        var errors = 0
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 4000
            val buf = ByteArray(65536)
            val start = System.nanoTime()
            var last = start
            var bytes = 0L
            c.inputStream.use { ins ->
                while (System.nanoTime() - start < secs * 1_000_000_000L) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    bytes += n
                    val now = System.nanoTime()
                    if (now - last >= 500_000_000L) {
                        samples.add(bytes * 8.0 / ((now - last) / 1e9) / 1e6)
                        bytes = 0; last = now
                    }
                }
            }
            c.disconnect()
        } catch (e: Exception) { errors++ }
        return Pair(samples, errors)
    }

    fun upload(url: String, secs: Int): Pair<List<Double>, Int> {
        val samples = mutableListOf<Double>()
        var errors = 0
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true
            c.setChunkedStreamingMode(65536)
            c.connectTimeout = 5000; c.readTimeout = 4000
            c.setRequestProperty("Content-Type", "application/octet-stream")
            val buf = ByteArray(65536).also { Random.nextBytes(it) }
            val start = System.nanoTime()
            var last = start
            var bytes = 0L
            c.outputStream.use { out ->
                while (System.nanoTime() - start < secs * 1_000_000_000L) {
                    out.write(buf)
                    bytes += buf.size
                    val now = System.nanoTime()
                    if (now - last >= 500_000_000L) {
                        samples.add(bytes * 8.0 / ((now - last) / 1e9) / 1e6)
                        bytes = 0; last = now
                    }
                }
            }
            try { c.responseCode } catch (_: Exception) {}
            c.disconnect()
        } catch (e: Exception) { errors++ }
        return Pair(samples, errors)
    }
}
