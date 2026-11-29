package com.example.nettest

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App(this) } }
    }
}

@Composable
fun App(ctx: Context) {
    var servers by remember { mutableStateOf(ServerStore.load(ctx)) }
    var tab by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()

    fun update(l: List<Server>) { servers = l; ServerStore.save(ctx, l) }

    fun run(f: suspend (Server) -> String) {
        if (running) return
        running = true; results.clear()
        scope.launch {
            for (s in servers.filter { it.selected }) {
                results.add("${s.name} [${s.tag}] ...")
                val i = results.lastIndex
                results[i] = "${s.name} [${s.tag}] → ${f(s)}"
            }
            running = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("سرورها") })
            Tab(tab == 1, { tab = 1 }, text = { Text("تست") })
        }
        if (tab == 0) {
            Column(Modifier.padding(8.dp)) {
                Button(onClick = { showAdd = true }) { Text("افزودن سرور") }
                LazyColumn {
                    items(servers) { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(s.selected, { c ->
                                update(servers.map { if (it === s) it.copy(selected = c) else it })
                            })
                            Column(Modifier.weight(1f)) {
                                Text(s.name)
                                Text("${s.host}:${s.port} • ${s.tag}", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton({ update(servers - s) }) { Text("حذف") }
                        }
                    }
                }
            }
        } else {
            Column(Modifier.padding(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ run { Tests.ping(it) } }, enabled = !running) { Text("Ping / Loss") }
                    Button({ run { Tests.download(it) } }, enabled = !running) { Text("Download") }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(results) { Text(it) }
                }
            }
        }
    }

    if (showAdd) AddDialog({ showAdd = false }) { update(servers + it); showAdd = false }
}

@Composable
fun AddDialog(onDismiss: () -> Unit, onAdd: (Server) -> Unit) {
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("443") }
    var tag by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton({
                if (host.isNotBlank())
                    onAdd(Server(name.ifBlank { host }, host.trim(), port.toIntOrNull() ?: 443, tag, url.trim()))
            }) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onDismiss) { Text("لغو") } },
        title = { Text("سرور جدید") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("نام") }, singleLine = true)
                OutlinedTextField(host, { host = it }, label = { Text("آدرس / IP") }, singleLine = true)
                OutlinedTextField(port, { port = it }, label = { Text("پورت") }, singleLine = true)
                OutlinedTextField(tag, { tag = it }, label = { Text("برچسب (مثلاً اروپا)") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("لینک دانلود تست (اختیاری)") }, singleLine = true)
            }
        }
    )
}
