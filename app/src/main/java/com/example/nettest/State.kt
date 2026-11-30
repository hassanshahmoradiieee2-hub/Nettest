package com.example.nettest

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** level: 0 ok, 1 warning, 2 problem, 3 info */
data class Res(val title: String, val detail: String, val level: Int)

class AppState(val ctx: Context) {
    private var serverList by mutableStateOf(ServerStore.load(ctx))
    val servers: List<Server> get() = serverList

    var domains by mutableStateOf(ServerStore.loadDomains(ctx))
    var dpiTarget by mutableStateOf(ServerStore.loadTarget(ctx))
    var running by mutableStateOf<String?>(null)
    var status by mutableStateOf("")
    var job: Job? = null

    val cards = mutableStateMapOf<String, List<Res>>()
    val series = mutableStateMapOf<String, List<Float>>()
    val report = mutableStateListOf<String>()

    fun setServers(l: List<Server>) {
        serverList = l
        ServerStore.save(ctx, l)
    }

    fun saveDpi() = ServerStore.saveDpi(ctx, domains, dpiTarget)

    fun appendReport(title: String, rows: List<Res>) {
        val t = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        report.add("=== $title  [$t] ===")
        rows.forEach {
            val m = when (it.level) { 0 -> "OK  "; 1 -> "WARN"; 2 -> "FAIL"; else -> "INFO" }
            report.add("[$m] ${it.title}: ${it.detail}")
        }
        report.add("")
    }
}
