package com.example.nettest

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlin.math.abs

object Tests {
    /** TCP connect RTT, loss and jitter (limited rate: 10 probes). */
    suspend fun ping(s: Server, count: Int = 10): String = withContext(Dispatchers.IO) {
        val rtts = mutableListOf<Double>()
        repeat(count) {
            val t0 = System.nanoTime()
            try {
                Socket().use { it.connect(InetSocketAddress(s.host, s.port), 3000) }
                rtts += (System.nanoTime() - t0) / 1e6
            } catch (_: Exception) { }
            delay(200)
        }
        if (rtts.isEmpty()) "100% loss"
        else {
            val jit = rtts.zipWithNext { a, b -> abs(a - b) }.let { if (it.isEmpty()) 0.0 else it.average() }
            "avg %.0f ms | min %.0f | jitter %.1f | loss %d%%".format(
                rtts.average(), rtts.min(), jit, (count - rtts.size) * 100 / count)
        }
    }

    /** Time-limited HTTP download throughput. */
    suspend fun download(s: Server, seconds: Int = 8): String = withContext(Dispatchers.IO) {
        if (s.downloadUrl.isBlank()) return@withContext "no download URL set"
        try {
            val c = URL(s.downloadUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 5000
            val buf = ByteArray(65536)
            var total = 0L
            val start = System.nanoTime()
            c.inputStream.use { ins ->
                while (System.nanoTime() - start < seconds * 1_000_000_000L) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total += n
                }
            }
            c.disconnect()
            val sec = (System.nanoTime() - start) / 1e9
            "%.1f Mbps (%.1f MB in %.1fs)".format(total * 8 / sec / 1e6, total / 1e6, sec)
        } catch (e: Exception) { "error: ${e.javaClass.simpleName}" }
    }
}
