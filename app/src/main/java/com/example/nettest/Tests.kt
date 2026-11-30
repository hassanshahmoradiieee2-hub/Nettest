package com.example.nettest

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

fun f(fmt: String, vararg a: Any): String = String.format(Locale.US, fmt, *a)
fun ms(x: Double): String = f("%.0f ms", x)

class Stat(
    val sent: Int, val ok: Int, val min: Double, val avg: Double, val max: Double,
    val p95: Double, val jitter: Double, val std: Double
) {
    val lossPct: Double get() = if (sent == 0) 0.0 else (sent - ok) * 100.0 / sent
}

fun stat(sent: Int, r: List<Double>): Stat {
    if (r.isEmpty()) return Stat(sent, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    val s = r.sorted()
    val avg = r.average()
    val jit = if (r.size > 1) r.zipWithNext { a, b -> abs(a - b) }.average() else 0.0
    val std = sqrt(r.map { (it - avg) * (it - avg) }.average())
    return Stat(sent, r.size, s.first(), avg, s.last(), s[((s.size - 1) * 0.95).toInt()], jit, std)
}

class Xfer(
    val mean: Double, val min: Double, val cv: Double, val stalls: Int, val errors: Int,
    val loadedLoss: Double, val loadedRtt: Double, val idleRtt: Double, val n: Int
)

object Tests {
    private suspend fun <T> io(body: () -> T): T = withContext(Dispatchers.IO) { body() }

    private suspend fun runTest(
        st: AppState, key: String, title: String,
        body: suspend (add: (Res) -> Unit) -> Unit
    ) {
        if (st.running != null) return
        st.running = key
        st.cards[key] = emptyList()
        val rows = mutableListOf<Res>()
        try {
            body { r ->
                rows.add(r)
                st.cards[key] = rows.toList()
            }
        } catch (e: CancellationException) {
            rows.add(Res("متوقف شد", "", 3))
        } catch (e: Exception) {
            rows.add(Res("خطا", e.message ?: e.javaClass.simpleName, 2))
        } finally {
            st.cards[key] = rows.toList()
            st.appendReport(title, rows)
            st.running = null
            st.status = ""
        }
    }

    suspend fun all(st: AppState) { udp(st); loss(st); jitter(st); dpi(st) }

    // ======================= 1) UDP =======================
    suspend fun udp(st: AppState) = runTest(st, "udp", "اختلال UDP داخلی و بین‌الملل") { add ->
        val list = st.servers.filter { it.selected && it.kind != Kind.TCP }
        if (list.isEmpty()) {
            add(Res("سرور UDP انتخاب نشده", "در تب سرورها حداقل یک سرور UDP تیک بزنید", 3))
            return@runTest
        }
        val lossBy = mutableMapOf<Scope, MutableList<Double>>()
        for (s in list) {
            st.status = "UDP ← ${s.name}"
            val addr = io { Net.resolve(s.host) }
            if (addr == null) { add(Res("${s.name} · ${s.scope.fa}", "resolve نام ناموفق", 2)); continue }
            val rtts = mutableListOf<Double>()
            repeat(50) {
                val r = io { Net.udpRtt(addr, s.port, s.kind, 1200) }
                if (r != null) rtts.add(r)
                delay(100)
            }
            val t = stat(50, rtts)
            lossBy.getOrPut(s.scope) { mutableListOf() }.add(t.lossPct)
            val lvl = if (t.lossPct >= 10 || t.ok == 0) 2 else if (t.lossPct >= 2 || t.jitter > 40) 1 else 0
            val txt = if (t.ok == 0) "بدون هیچ پاسخی (loss 100%)"
            else f("loss %.1f%% | avg %.0f ms | jitter %.1f | min/max %.0f/%.0f", t.lossPct, t.avg, t.jitter, t.min, t.max)
            add(Res("${s.name} · ${s.scope.fa} · ${s.kind.fa}", txt, lvl))
        }
        val il = lossBy[Scope.INTERNAL]?.average()
        val nl = lossBy[Scope.INTL]?.average()
        if (il != null && nl != null) {
            val d = nl - il
            add(Res("مقایسه داخلی و بین‌الملل", f("loss داخلی %.1f%% | بین‌الملل %.1f%%", il, nl),
                if (d >= 10) 2 else if (d >= 3) 1 else 0))
            if (d >= 3) add(Res("نتیجه", "اختلال UDP در مسیر بین‌الملل نسبت به داخلی دیده می‌شود", 2))
            else add(Res("نتیجه", "اختلاف معناداری بین UDP داخلی و بین‌الملل دیده نشد", 0))
        } else {
            add(Res("نکته", "برای مقایسه، حداقل یک سرور UDP داخلی و یک سرور UDP بین‌المللی تیک بزنید", 3))
        }
    }

    // ======================= 2) Packet loss under download/upload =======================
    private fun probeFor(st: AppState, sc: Scope): Server =
        st.servers.firstOrNull { it.scope == sc && it.kind == Kind.UDP_DNS && it.selected }
            ?: if (sc == Scope.INTL) Server("1.1.1.1", "1.1.1.1", 53, Scope.INTL, Kind.UDP_DNS)
            else Server("5.200.200.200", "5.200.200.200", 53, Scope.INTERNAL, Kind.UDP_DNS)

    private suspend fun transfer(st: AppState, sc: Scope, url: String, down: Boolean, secs: Int): Xfer = coroutineScope {
        val probe = probeFor(st, sc)
        val addr = io { Net.resolve(probe.host) }
        val idle = mutableListOf<Double>()
        if (addr != null) repeat(5) {
            val r = io { Net.udpRtt(addr, probe.port, Kind.UDP_DNS, 800) }
            if (r != null) idle.add(r)
            delay(100)
        }
        var sent = 0
        var okc = 0
        val rtts = mutableListOf<Double>()
        val prober = launch {
            if (addr == null) return@launch
            while (isActive) {
                sent++
                val r = io { Net.udpRtt(addr, probe.port, Kind.UDP_DNS, 800) }
                if (r != null) { okc++; rtts.add(r) }
                delay(200)
            }
        }
        val res = io { if (down) Net.download(url, secs) else Net.upload(url, secs) }
        prober.cancelAndJoin()
        val samples = res.first
        val mean = if (samples.isEmpty()) 0.0 else samples.average()
        val std = if (samples.size > 1) sqrt(samples.map { (it - mean) * (it - mean) }.average()) else 0.0
        val stalls = if (samples.size >= 4) samples.count { it < mean * 0.15 } else 0
        val lossPct = if (sent == 0) 0.0 else (sent - okc) * 100.0 / sent
        Xfer(
            mean, samples.minOrNull() ?: 0.0, if (mean > 0) std / mean else 0.0, stalls, res.second,
            lossPct, if (rtts.isEmpty()) 0.0 else rtts.average(),
            if (idle.isEmpty()) 0.0 else idle.average(), samples.size
        )
    }

    suspend fun loss(st: AppState) = runTest(st, "loss", "packet loss دانلود و آپلود") { add ->
        val list = st.servers.filter { it.selected && it.downUrl.isNotBlank() }
        if (list.none { it.scope == Scope.INTERNAL })
            add(Res("سرور داخلی", "برای تست داخلی، یک سرور داخلی با لینک دانلود/آپلود در تب سرورها اضافه کنید", 3))
        if (list.isEmpty()) return@runTest
        for (s in list) {
            for (down in listOf(true, false)) {
                val url = if (down) s.downUrl else s.upUrl
                if (url.isBlank()) continue
                val dir = if (down) "دانلود" else "آپلود"
                st.status = "$dir ← ${s.name}"
                val x = transfer(st, s.scope, url, down, 10)
                val title = "${s.name} · ${s.scope.fa} · $dir"
                if (x.n == 0) { add(Res(title, "هیچ داده‌ای منتقل نشد (خطای اتصال: ${x.errors})", 2)); continue }
                val bloat = x.idleRtt > 0 && x.loadedRtt > x.idleRtt * 4
                val lvl = if (x.errors > 0 || x.stalls >= 2 || x.loadedLoss >= 5) 2
                else if (x.loadedLoss >= 1 || x.cv > 0.5 || bloat) 1 else 0
                val txt = f("%.1f Mbps | min %.1f | ناپایداری %.0f%% | stall %d | خطای اتصال %d | loss زیر بار %.1f%% | RTT %.0f→%.0f ms",
                    x.mean, x.min, x.cv * 100, x.stalls, x.errors, x.loadedLoss, x.idleRtt, x.loadedRtt)
                add(Res(title, txt, lvl))
                if (lvl >= 1) add(Res("  تحلیل", when {
                    x.loadedLoss >= 5 -> "loss بالا هنگام انتقال: احتمال congestion یا drop در مسیر"
                    x.errors > 0 || x.stalls >= 2 -> "قطع و توقف حین انتقال: احتمال reset/throttle یا ناپایداری لینک"
                    bloat -> "افزایش شدید تأخیر زیر بار (bufferbloat/ازدحام)"
                    else -> "نوسان سرعت زیاد"
                }, lvl))
            }
        }
    }

    // ======================= 3) International ping jitter =======================
    suspend fun jitter(st: AppState) = runTest(st, "jitter", "نوسان پینگ بین‌الملل") { add ->
        val list = st.servers.filter { it.selected && it.scope == Scope.INTL }
        if (list.isEmpty()) { add(Res("سرور بین‌المللی", "حداقل یک سرور بین‌المللی تیک بزنید", 3)); return@runTest }
        st.series.clear()
        val n = 40
        var worst = 0.0
        for (s in list) {
            val addr = io { Net.resolve(s.host) }
            if (addr == null) { add(Res(s.name, "resolve نام ناموفق", 2)); continue }
            val values = mutableListOf<Float>()
            val rtts = mutableListOf<Double>()
            for (i in 1..n) {
                st.status = "پینگ ${s.name} ($i/$n)"
                val r = io { if (s.kind == Kind.TCP) Net.tcpRtt(addr, s.port) else Net.udpRtt(addr, s.port, s.kind, 1500) }
                if (r != null) { rtts.add(r); values.add(r.toFloat()) } else values.add(Float.NaN)
                st.series[s.name] = values.toList()
                delay(500)
            }
            val t = stat(n, rtts)
            if (t.jitter > worst) worst = t.jitter
            if (t.ok == 0) { add(Res("${s.name} · ${s.kind.fa}", "بدون پاسخ (loss 100%)", 2)); continue }
            val spikes = rtts.count { it > t.avg * 2 && it > t.avg + 20 }
            val lvl = if (t.lossPct >= 5 || t.jitter >= 50) 2 else if (t.lossPct >= 1 || t.jitter >= 20 || t.p95 > t.avg * 2.5) 1 else 0
            add(Res("${s.name} · ${s.kind.fa}",
                f("loss %.1f%% | min/avg/max %.0f/%.0f/%.0f | p95 %.0f | jitter %.1f | σ %.1f | spike %d",
                    t.lossPct, t.min, t.avg, t.max, t.p95, t.jitter, t.std, spikes), lvl))
        }
        add(Res("جمع‌بندی", f("بیشترین jitter: %.1f ms", worst),
            if (worst >= 50) 2 else if (worst >= 20) 1 else 0))
    }

    // ======================= 4) DPI / filtering =======================
    suspend fun dpi(st: AppState) = runTest(st, "dpi", "اختلال DPI و فیلترینگ") { add ->
        val domains = st.domains.split(",", "،", " ", "\n").map { it.trim() }.filter { it.contains(".") }.distinct()
        val target = st.dpiTarget.trim().ifBlank { "1.1.1.1" }
        val ip = io { Net.resolve(target) }
        if (ip == null) { add(Res("هدف DPI", "resolve ناموفق: $target", 2)); return@runTest }
        val ipStr = ip.hostAddress ?: target
        var flags = 0

        // 1) ports
        st.status = "بررسی پورت‌ها"
        val ports = listOf(80, 443, 853, 8443)
        val pr = ports.map { p -> Pair(p, io { Net.tcpRtt(ip, p, 2500) }) }
        add(Res("پورت‌های TCP روی $ipStr",
            pr.joinToString(" | ") { x -> "${x.first}:" + (if (x.second != null) f("%.0fms", x.second!!) else "بسته") },
            if (pr.first { it.first == 443 }.second == null) 2 else 3))

        // 2) TLS / SNI
        st.status = "TLS با SNI خنثی"
        val base = io { Net.tlsProbe(ipStr, 443, "example.com") }
        add(Res("TLS پایه (SNI=example.com)", if (base.ok) "OK ${ms(base.ms)}" else "${base.err} ${ms(base.ms)}", if (base.ok) 0 else 1))
        if (!base.ok) add(Res("توجه", "با SNI خنثی هم handshake کامل نشد؛ IP هدف DPI را عوض کنید تا نتیجه معتبر باشد", 1))
        for (d in domains) {
            st.status = "SNI: $d"
            val r = io { Net.tlsProbe(ipStr, 443, d) }
            val bad = base.ok && !r.ok && r.err != "TLS_ALERT"
            if (bad) flags++
            add(Res("SNI: $d", if (r.ok) "OK ${ms(r.ms)}" else "${r.err} بعد از ${ms(r.ms)}", if (bad) 2 else if (r.ok) 0 else 1))
        }

        // 3) HTTP Host
        val badSet = setOf("RESET", "CLOSED", "TIMEOUT")
        if (pr.first { it.first == 80 }.second != null) {
            val baseH = io { Net.httpHost(ipStr, "example.com") }
            add(Res("HTTP پایه (Host=example.com)", baseH, 3))
            val baseOk = baseH !in badSet
            for (d in domains) {
                st.status = "HTTP Host: $d"
                val r = io { Net.httpHost(ipStr, d) }
                val blocked = baseOk && (r.startsWith("BLOCKPAGE") || r in badSet)
                if (blocked) flags++
                add(Res("Host: $d", r, if (blocked) 2 else 0))
            }
        } else add(Res("HTTP Host", "پورت 80 هدف بسته است؛ رد شد", 3))

        // 4) DNS tampering
        val g = io { Net.resolve("8.8.8.8") }
        for (d in domains) {
            st.status = "DNS: $d"
            val sys = io {
                try { InetAddress.getAllByName(d).filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" } }
                catch (e: Exception) { null }
            }
            val udp = if (g != null) io { Net.udpDnsResolve(g, 53, d) } else null
            val doh = io { Net.doh(d) }
            val dohOk = doh != null && doh.isNotEmpty()
            val sysBogon = sys != null && sys.any { Net.bogon(it) }
            val sysEmpty = sys == null || sys.isEmpty()
            val udpBogon = udp != null && udp.any { Net.bogon(it) }
            val bad = (dohOk && (sysBogon || sysEmpty)) || udpBogon
            if (bad) flags++
            val detail = "سیستم: " + (sys?.take(2)?.joinToString(",")?.ifBlank { "خالی" } ?: "خطا/NXDOMAIN") +
                " | UDP 8.8.8.8: " + (udp?.take(2)?.joinToString(",")?.ifBlank { "خالی" } ?: "بی‌پاسخ") +
                " | DoH: " + (doh?.take(2)?.joinToString(",")?.ifBlank { "خالی" } ?: "در دسترس نیست")
            add(Res("DNS: $d", detail, if (bad) 2 else 0))
        }

        // 5) QUIC / UDP 443
        st.status = "QUIC / UDP 443"
        val q = io { Net.quicProbe(ip, 443, 2000) }
        add(Res("UDP/QUIC روی 443",
            if (q != null) "پاسخ دریافت شد ${ms(q)}" else "بدون پاسخ (بلاک UDP/443 یا عدم پشتیبانی هدف)",
            if (q != null) 0 else 1))

        add(Res("جمع‌بندی",
            if (flags == 0) "اختلال DPI مشخصی دیده نشد"
            else "$flags مورد: رفتار متفاوت دامنه‌های تست نسبت به دامنه خنثی، نشانه DPI/فیلتر است",
            if (flags == 0) 0 else 2))
    }
}
