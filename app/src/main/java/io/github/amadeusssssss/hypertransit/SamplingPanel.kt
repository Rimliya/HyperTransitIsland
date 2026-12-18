package io.github.amadeusssssss.hypertransit

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun SamplingPanel() {
    val ctx = LocalContext.current
    val state by SamplingService.session
    var message by SamplingService.message
    var reverse by rememberSaveable { mutableStateOf(false) }
    var choose by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var importNote by remember { mutableStateOf("") }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val uris = (data.clipData?.let { clips ->
                List(clips.itemCount) { clips.getItemAt(it).uri }.filterNotNull()
            } ?: listOfNotNull(data.data)).distinct()
            importing = true
            history = false
            scope.launch {
                importNote = withContext(Dispatchers.IO) {
                    var added = 0
                    var duplicate = 0
                    for (uri in uris) {
                        val saved = runCatching {
                            require(uri.scheme == "content")
                            requireNotNull(ctx.contentResolver.openInputStream(uri)).use {
                                importHistory(ctx.sampleDir(), it)
                            }
                        }.getOrNull()
                        if (saved == true) added++ else if (saved == false) duplicate++
                    }
                    val failed = uris.size - added - duplicate
                    "导入 $added 趟 · 重复 $duplicate 趟 · 无效或无可用标记 $failed 趟"
                }
                importing = false
            }
        }
    }
    fun start() {
        if (!SamplingService.ready(ctx)) {
            message = "需要精确位置、系统定位和通知权限。点击此处打开应用设置。"
            return
        }
        runCatching {
            ctx.startForegroundService(Intent(ctx, SamplingService::class.java)
                .setAction(SamplingService.START).putExtra("reverse", reverse))
        }.onFailure { message = "暂时无法启动，请在前台重试" }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { start() }
    SmallTitle(text = "广州地铁 3 号线 · M3.1 本地对照")
    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            val running = state
            if (running == null) {
                SwitchPreference(title = if (reverse) "体育西路 → 龙归" else "龙归 → 体育西路",
                    summary = "切换方向", checked = reverse, onCheckedChange = { reverse = it })
                BasicComponent(title = "本地识别与高德对照", summary = "开始采集后自动对照，不接管提醒。使用本机已完成行程的手动标记，首次可导入旧记录。")
                BasicComponent(title = "开始本地采集", summary = "联通为主、移动为辅。允许电话权限以识别双卡，不更改上网卡。需精确位置和通知权限。本机记录基站、加速度、高德报站及标记，最长 90 分钟。锁屏可见站名，会增加耗电。",
                    onClick = {
                        if (importing) return@BasicComponent
                        choose = false
                        history = false
                        if (SamplingService.ready(ctx) && ctx.canReadSims()) start()
                        else permissions.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
                            Manifest.permission.READ_PHONE_STATE))
                    })
                if (message.isNotBlank()) BasicComponent(title = message, onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:${ctx.packageName}")))
                })
                BasicComponent(title = if (importing) "正在导入…" else "导入旧行程 · JSONL",
                    summary = importNote.ifBlank { "可多选。仅复制到本机，重复行程自动跳过。" },
                    onClick = {
                        if (!importing) restore.launch(Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).putExtra(Intent.EXTRA_LOCAL_ONLY, true))
                    })
                BasicComponent(title = if (history) "收起本地记录" else "查看本地记录", onClick = { history = !history })
                if (history) SamplingHistory()
            } else {
                fun send(action: String, index: Int = -1) {
                    ctx.startService(SamplingService.command(ctx, action, running, index))
                    choose = false
                }
                BasicComponent(title = "往 ${running.stations.last()} · 已采集 ${running.minutes} 分钟",
                    summary = "${running.motion} · ${running.library}")
                BasicComponent(title = "本地 · ${running.local}", summary = "高德参考 · ${running.amap}\n仅作对照，请按实际报站标记。")
                running.radios.forEach { (label, status) ->
                    BasicComponent(title = label, summary = status)
                }
                val next = running.stations.getOrNull(running.next)
                if (next != null) {
                    BasicComponent(title = "确认到达 $next", summary = "实际到站时长按超级岛或在锁屏通知点「确认到站」。待标记站名按线路顺序显示。",
                        onClick = { send(SamplingService.MARK, running.next) })
                    BasicComponent(title = if (choose) "收起站点" else "中途上车或漏标？选择实际站点",
                        onClick = { choose = !choose })
                    if (choose) for (i in running.next..running.stations.lastIndex) {
                        BasicComponent(title = "到达 ${running.stations[i]}", onClick = { send(SamplingService.MARK, i) })
                    }
                }
                if (running.next > 0) BasicComponent(title = "撤销上次标注 · ${running.stations[running.next - 1]}",
                    onClick = { send(SamplingService.UNDO) })
                BasicComponent(title = "停止并保存", summary = if (next == null) "建议终点标记后再采集 20～30 秒，然后手动停止。"
                    else "高德结束导航后仍会采集，到站请手动停止。",
                    onClick = { send(SamplingService.STOP) })
            }
        }
    }
}

@Composable
private fun SamplingHistory() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf(emptyList<File>()) }
    var selected by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    LaunchedEffect(selected) {
        confirm = false
        note = ""
        summary = ""
        records = withContext(Dispatchers.IO) {
            ctx.sampleDir().listFiles()?.filter { it.extension == "jsonl" }?.sortedByDescending { it.name }.orEmpty()
        }
        val file = records.find { it.name == selected } ?: return@LaunchedEffect
        summary = withContext(Dispatchers.IO) { runCatching { file.useLines { journalSummary(it) } }.getOrDefault("无法读取") }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        val file = records.find { it.name == selected }
        if (result.resultCode == Activity.RESULT_OK && uri != null && file != null) scope.launch {
            note = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(ctx.contentResolver.openOutputStream(uri)).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    }
                    "已导出"
                }.getOrDefault("导出失败")
            }
        }
    }
    if (records.isEmpty()) BasicComponent(title = "暂无记录")
    records.forEach { file ->
        BasicComponent(title = DateFormat.getDateTimeInstance().format(Date(file.lastModified())),
            summary = if (selected == file.name) summary else "查看标注与识别对照",
            onClick = { selected = if (selected == file.name) "" else file.name })
        if (selected == file.name) {
            BasicComponent(title = "导出此行程 · JSONL", summary = note.ifBlank { "含敏感出行数据，请仅保存到本机。" },
                onClick = {
                    export.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                        .putExtra(Intent.EXTRA_TITLE, file.name))
                })
            BasicComponent(title = if (confirm) "再次点击永久删除此记录" else "删除此记录", onClick = {
                if (!confirm) confirm = true
                else scope.launch {
                    if (withContext(Dispatchers.IO) { file.delete() }) selected = "" else note = "删除失败"
                }
            })
        }
    }
}
