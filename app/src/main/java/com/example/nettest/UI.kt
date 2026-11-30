package com.example.nettest

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun Root(st: AppState) {
    var tab by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text("NetTest · تست شبکه اپراتور", fontSize = 18.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
            if (st.running != null) {
                Text(st.status, fontSize = 12.sp)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        TabRow(selectedTabIndex = tab) {
            listOf("سرورها", "تست‌ها", "گزارش").forEachIndexed { i, t ->
                Tab(tab == i, { tab = i }, text = { Text(t) })
            }
        }
        when (tab) {
            0 -> ServersScreen(st)
            1 -> TestsScreen(st, scope)
            else -> ReportScreen(st)
        }
    }
}

// ---------------- Tests ----------------
@Composable
fun TestsScreen(st: AppState, scope: CoroutineScope) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ st.job = scope.launch { Tests.all(st) } }, enabled = st.running == null) { Text("اجرای همه تست‌ها") }
                OutlinedButton({ st.job?.cancel() }, enabled = st.running != null) { Text("توقف") }
            }
        }
        item {
            TestCard(st, "udp", "اختلال UDP (داخلی و بین‌الملل)",
                "۵۰ بسته UDP (DNS/NTP/STUN/Echo) به هر سرور UDP انتخاب‌شده؛ loss و jitter و مقایسه داخلی با بین‌الملل", scope) { Tests.udp(st) }
        }
        item {
            TestCard(st, "loss", "packet loss در دانلود و آپلود",
                "۱۰ ثانیه دانلود و آپلود؛ همزمان بسته‌های UDP برای اندازه‌گیری loss و تأخیر زیر بار + تشخیص stall و reset", scope) { Tests.loss(st) }
        }
        item {
            TestCard(st, "jitter", "نوسان پینگ بین‌الملل",
                "۴۰ پینگ (هر ۰٫۵ ثانیه) به هر سرور بین‌المللی؛ نمودار، jitter، p95 و spike", scope) { Tests.jitter(st) }
        }
        item {
            TestCard(st, "dpi", "اختلال ناشی از DPI و فیلترینگ",
                "مقایسه رفتار SNI، HTTP Host و DNS برای دامنه‌های تست نسبت به دامنه خنثی + بررسی پورت‌ها و UDP/443", scope,
                extra = {
                    OutlinedTextField(st.dpiTarget, { st.dpiTarget = it; st.saveDpi() },
                        label = { Text("IP هدف DPI (پیش‌فرض 1.1.1.1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(st.domains, { st.domains = it; st.saveDpi() },
                        label = { Text("دامنه‌های تست (با ویرگول جدا کنید)") }, modifier = Modifier.fillMaxWidth())
                }) { Tests.dpi(st) }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
fun TestCard(
    st: AppState, key: String, title: String, desc: String, scope: CoroutineScope,
    extra: @Composable () -> Unit = {}, run: suspend () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(desc, fontSize = 12.sp, color = Color(0xFFB0BEC5))
            extra()
            Button({ st.job = scope.launch { run() } }, enabled = st.running == null) { Text("اجرا") }
            if (key == "jitter") {
                for ((name, v) in st.series) {
                    Text(name, fontSize = 12.sp)
                    LineChart(v)
                }
            }
            st.cards[key]?.forEach { ResView(it) }
        }
    }
}

@Composable
fun ResView(r: Res) {
    val c = when (r.level) { 0 -> Color(0xFF69F0AE); 1 -> Color(0xFFFFD740); 2 -> Color(0xFFFF5252); else -> Color(0xFF90CAF9) }
    val mark = when (r.level) { 0 -> "✔"; 1 -> "▲"; 2 -> "✖"; else -> "ℹ" }
    Row(Modifier.padding(vertical = 3.dp)) {
        Text(mark, color = c, modifier = Modifier.width(22.dp))
        Column {
            Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            if (r.detail.isNotBlank()) Text(r.detail, fontSize = 12.sp, color = Color(0xFFB0BEC5))
        }
    }
}

@Composable
fun LineChart(values: List<Float>) {
    val line = Color(0xFF00E5FF)
    val bad = Color(0xFFFF5252)
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        if (values.isEmpty()) return@Canvas
        val mx = (values.filter { !it.isNaN() }.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val dx = size.width / (values.size.coerceAtLeast(2) - 1)
        var prev: Offset? = null
        values.forEachIndexed { i, v ->
            val x = i * dx
            if (v.isNaN()) {
                drawLine(bad, Offset(x, 0f), Offset(x, size.height), 2f)
                prev = null
            } else {
                val p = Offset(x, size.height - v / mx * size.height * 0.9f - 4f)
                val pp = prev
                if (pp != null) drawLine(line, pp, p, 3f)
                drawCircle(line, 3f, p)
                prev = p
            }
        }
    }
}

// ---------------- Servers ----------------
@Composable
fun ServersScreen(st: AppState) {
    var editIdx by remember { mutableIntStateOf(-2) } // -2 none, -1 new
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ editIdx = -1 }) { Text("افزودن سرور") }
            OutlinedButton({ st.setServers(ServerStore.defaults()) }) { Text("بازگشت به پیش‌فرض") }
        }
        LazyColumn {
            itemsIndexed(st.servers) { i, s ->
                Row(Modifier.fillMaxWidth().clickable { editIdx = i }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(s.selected, { c -> st.setServers(st.servers.toMutableList().also { it[i] = s.copy(selected = c) }) })
                    Column(Modifier.weight(1f)) {
                        Text(s.name, fontSize = 14.sp)
                        Text("${s.host}:${s.port} · ${s.scope.fa} · ${s.kind.fa}" + if (s.downUrl.isNotBlank()) " · سرعت" else "",
                            fontSize = 11.sp, color = Color(0xFFB0BEC5))
                    }
                    TextButton({ st.setServers(st.servers.toMutableList().also { it.removeAt(i) }) }) { Text("حذف") }
                }
            }
        }
    }
    if (editIdx != -2) {
        ServerDialog(st.servers.getOrNull(editIdx), { editIdx = -2 }) { n ->
            val l = st.servers.toMutableList()
            if (editIdx < 0) l.add(n) else l[editIdx] = n
            st.setServers(l)
            editIdx = -2
        }
    }
}

@Composable
fun Radio(text: String, sel: Boolean, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onPick() }, verticalAlignment = Alignment.CenterVertically) {
        RadioButton(sel, onPick)
        Text(text, fontSize = 13.sp)
    }
}

@Composable
fun ServerDialog(init: Server?, onDismiss: () -> Unit, onSave: (Server) -> Unit) {
    var name by remember { mutableStateOf(init?.name ?: "") }
    var host by remember { mutableStateOf(init?.host ?: "") }
    var port by remember { mutableStateOf((init?.port ?: 443).toString()) }
    var sc by remember { mutableStateOf(init?.scope ?: Scope.INTL) }
    var kind by remember { mutableStateOf(init?.kind ?: Kind.TCP) }
    var down by remember { mutableStateOf(init?.downUrl ?: "") }
    var up by remember { mutableStateOf(init?.upUrl ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton({
                if (host.isNotBlank()) onSave(Server(name.ifBlank { host }, host.trim(), port.toIntOrNull() ?: 443,
                    sc, kind, down.trim(), up.trim(), init?.selected ?: true))
            }) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onDismiss) { Text("لغو") } },
        title = { Text(if (init == null) "سرور جدید" else "ویرایش سرور") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("نام") }, singleLine = true)
                OutlinedTextField(host, { host = it }, label = { Text("آدرس / IP") }, singleLine = true)
                OutlinedTextField(port, { port = it }, label = { Text("پورت") }, singleLine = true)
                Text("مسیر", fontSize = 12.sp)
                Scope.values().forEach { s -> Radio(s.fa, sc == s) { sc = s } }
                Text("نوع", fontSize = 12.sp)
                Kind.values().forEach { k -> Radio(k.fa, kind == k) { kind = k } }
                OutlinedTextField(down, { down = it }, label = { Text("لینک دانلود تست (اختیاری)") })
                OutlinedTextField(up, { up = it }, label = { Text("لینک آپلود تست (اختیاری، POST)") })
            }
        }
    )
}

// ---------------- Report ----------------
fun netType(ctx: Context): String {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "بدون اتصال"
    return when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> "Other"
    }
}

@Composable
fun ReportScreen(st: AppState) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                val head = "NetTest report | ${Build.MODEL} | ${netType(ctx)}\n\n"
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, head + st.report.joinToString("\n"))
                }
                ctx.startActivity(Intent.createChooser(i, "اشتراک گزارش"))
            }, enabled = st.report.isNotEmpty()) { Text("اشتراک‌گذاری گزارش") }
            OutlinedButton({ st.report.clear() }) { Text("پاک کردن") }
        }
        Text(
            if (st.report.isEmpty()) "هنوز تستی اجرا نشده است." else st.report.joinToString("\n"),
            fontFamily = FontFamily.Monospace, fontSize = 11.sp,
            modifier = Modifier.fillMaxSize().padding(top = 8.dp).verticalScroll(rememberScrollState())
        )
    }
}
