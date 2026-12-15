package io.github.amadeusssssss.hypertransit

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.*
import android.location.LocationManager
import android.os.*
import android.telephony.*
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class Recording(
    val id: String, val stations: List<String>, val next: Int = 0, val revision: Int = 0,
    val radio: String = "等待基站", val motion: String = "等待加速度计",
    val amap: String = "等待高德导航", val minutes: Int = 0,
)

internal fun Context.sampleDir() = File(noBackupFilesDir, "metro-samples")

class SamplingService : Service(), SensorEventListener {
    companion object {
        private const val CHANNEL = "metro_sampling"
        private const val ID = 310
        private const val LIMIT = 90 * 60_000L
        internal val session = mutableStateOf<Recording?>(null)
        internal val message = mutableStateOf("")
        internal const val START = "start"
        internal const val STOP = "stop"
        internal const val MARK = "mark"
        internal const val UNDO = "undo"

        internal fun command(ctx: Context, action: String, state: Recording, index: Int = -1) =
            Intent(ctx, SamplingService::class.java).setAction(action).putExtra("id", state.id)
                .putExtra("revision", state.revision).putExtra("index", index)

        internal fun ready(ctx: Context): Boolean =
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled == true &&
                ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true &&
                ctx.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL)?.importance !=
                NotificationManager.IMPORTANCE_NONE
    }

    private val main = Handler(Looper.getMainLooper())
    private val disk = HandlerThread("metro-journal").apply { start() }
    private val io = Handler(disk.looper)
    private lateinit var trip: SamplingTrip
    private lateinit var journal: SampleJournal
    private var lock: PowerManager.WakeLock? = null
    private var acceleration = JSONArray()
    private var frames = 0
    private var active = false
    private var lastRequest = -1L
    private var lastHint = -1L
    private var lastResponse = -1L
    private val now get() = SystemClock.elapsedRealtime()

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        val state = session.value
        if (intent.action == START && state == null) {
            runCatching { begin(intent.getBooleanExtra("reverse", false)) }.onFailure {
                finish("无法开始，请检查精确位置、系统定位和通知权限")
            }
        } else if (state == null) {
            stopSelf()
        } else if (active && state.id == intent.getStringExtra("id")) {
            val revision = intent.getIntExtra("revision", -1)
            when (intent.action) {
                STOP -> finish("已停止采集")
                MARK -> trip.mark(intent.getIntExtra("index", -1), revision)?.let { label(it) }
                UNDO -> if (revision == trip.revision) trip.undo()?.let { label(it) }
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun begin(reverse: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "通勤采集与手动标站", NotificationManager.IMPORTANCE_LOW))
        check(ready(this))
        trip = SamplingTrip(reverse, now)
        val state = Recording(UUID.randomUUID().toString(), trip.stations)
        startForeground(ID, notification(state), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        val file = File(sampleDir(), "${System.currentTimeMillis()}-${state.id}.jsonl")
        journal = SampleJournal(trip.start) { line ->
            io.post {
                runCatching {
                    file.parentFile!!.mkdirs()
                    file.appendText(line + "\n")
                }.onFailure { main.post { if (active) finish("写入失败，请检查可用存储空间") } }
            }
        }
        session.value = state
        active = true
        message.value = ""
        journal.record(trip.start, JSONObject().put("type", "start").put("schema", 1)
            .put("wallMs", System.currentTimeMillis()).put("elapsedMs", trip.start)
            .put("stations", JSONArray(trip.stations)))
        lock = getSystemService(PowerManager::class.java)!!.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
            "HyperTransitIsland:Sampling").apply { acquire(LIMIT + 10_000) }
        registerReceiver(hints, IntentFilter(TransitContract.SAMPLE_HINT), RECEIVER_EXPORTED)
        val sensors = getSystemService(SensorManager::class.java)!!
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(this, it, 100_000, main)
        }
        main.post(tick)
    }

    private fun label(event: JSONObject) {
        journal.record(now, event)
        session.value = session.value?.copy(next = trip.next, revision = trip.revision)
        notifyProgress()
        requestCells()
    }

    private fun listen(on: Boolean) {
        val intent = Intent(TransitContract.SAMPLE_REQUEST).setPackage(TransitContract.PKG_AMAP)
            .putExtra("on", on)
        sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
    }

    private val hints = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!active || sentFromPackage != TransitContract.PKG_AMAP) return
            val hint = MapHint(intent.getStringExtra("state") ?: return, intent.getStringExtra("station").orEmpty(),
                intent.getStringExtra("target").orEmpty(), intent.getIntExtra("remaining", -1))
            lastHint = now
            journal.observe(lastHint, hint)
            session.value = session.value?.copy(amap = hint.description())
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val row = JSONArray().put(event.timestamp / 1_000_000 - trip.start)
        for (i in 0..2) row.put(event.values[i].toDouble())
        acceleration.put(row)
        frames++
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun flushMotion() {
        if (acceleration.length() == 0) return
        journal.sample(now, "accel", acceleration)
        acceleration = JSONArray()
    }

    private val tick = object : Runnable {
        private var seconds = 0
        override fun run() {
            if (!active) return
            val elapsed = now - trip.start
            if (elapsed >= LIMIT || !ready(this@SamplingService)) {
                finish(if (elapsed >= LIMIT) "已达 90 分钟上限" else "定位或通知不可用，已停止")
                return
            }
            flushMotion()
            if (seconds % 20 == 0) runCatching { listen(true) }
            if (seconds % 5 == 0) requestCells()
            val state = session.value ?: return
            session.value = state.copy(minutes = (elapsed / 60_000).toInt(),
                motion = if (frames == 0) "暂无加速度数据" else "加速度 $frames 帧",
                amap = if (lastHint >= 0 && now - lastHint > 30_000) "高德超过 30 秒未更新" else state.amap)
            seconds++
            main.postDelayed(this, 1000)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestCells() {
        if (lastRequest >= 0 && now - lastRequest < 3000) return
        lastRequest = now
        val manager = getSystemService(TelephonyManager::class.java)
        val requestAt = lastRequest
        main.postDelayed({
            if (active && requestAt == lastRequest && lastResponse != requestAt) {
                radio("基站更新超时，等待下次请求")
            }
        }, 4500)
        runCatching {
            requireNotNull(manager).requestCellInfoUpdate(mainExecutor, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(cells: List<CellInfo>) {
                    if (!active || requestAt < lastResponse) return
                    lastResponse = requestAt
                    var latestCell = -1L
                    val rows = JSONArray()
                    for (cell in cells) {
                        val id = cell.cellIdentity
                        val row = when (id) {
                            is CellIdentityLte -> cellRow("LTE", id.ci.toLong(), id.tac, id.pci, id.earfcn).put("mcc", id.mccString).put("mnc", id.mncString)
                            is CellIdentityNr -> cellRow("NR", id.nci, id.tac, id.pci, id.nrarfcn).put("mcc", id.mccString).put("mnc", id.mncString)
                            else -> continue
                        }
                        val time = cell.timestampMillis
                        rows.put(row.put("ms", time - trip.start).put("registered", cell.isRegistered)
                            .put("dbm", cell.cellSignalStrength.dbm))
                        latestCell = maxOf(latestCell, time)
                    }
                    journal.sample(now, "cells", rows)
                    radio(if (rows.length() == 0) "暂无 LTE/NR" else
                        "LTE/NR ${rows.length()} 条 · 样本距请求 ${(now - latestCell).coerceAtLeast(0) / 1000} 秒")
                }
                override fun onError(errorCode: Int, detail: Throwable?) {
                    if (active && requestAt == lastRequest) {
                        lastResponse = requestAt
                        radio("基站请求失败 ($errorCode)")
                    }
                }
            })
        }.onFailure {
            lastResponse = requestAt
            radio("基站不可用，请检查定位权限")
        }
    }

    private fun cellRow(network: String, id: Long, tac: Int, pci: Int, channel: Int) =
        JSONObject().put("network", network).put("id", id).put("tac", tac).put("pci", pci).put("channel", channel)

    private fun radio(text: String) {
        session.value = session.value?.copy(radio = text)
    }

    private fun notification(state: Recording): Notification {
        fun button(action: String, label: String): Notification.Action {
            val intent = command(this, action, state, state.next).setIdentifier(state.id)
            val pending = PendingIntent.getService(this, state.revision, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Action.Builder(null, label, pending).build()
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val next = state.stations.getOrNull(state.next)
        val stop = button(STOP, "停止采集")
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("地铁采集中 · 往 ${state.stations.last()}")
            .setContentText("上次标记：${trip.last ?: "无"} · 点击打开模块选站")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setDeleteIntent(stop.actionIntent)
            .apply {
                if (next != null) addAction(button(MARK, "到达$next"))
                if (state.next > 0) addAction(button(UNDO, "撤销"))
                addAction(stop)
            }.build()
    }

    private fun notifyProgress() {
        val state = session.value ?: return
        if (ready(this)) getSystemService(NotificationManager::class.java)?.notify(ID, notification(state))
    }

    private fun finish(reason: String) {
        if (active) {
            active = false
            main.removeCallbacks(tick)
            getSystemService(SensorManager::class.java)?.unregisterListener(this)
            runCatching { unregisterReceiver(hints) }
            runCatching { listen(false) }
            flushMotion()
            journal.record(now, JSONObject().put("type", "end").put("reason", reason))
            lock?.let { if (it.isHeld) it.release() }
            // Queue the final marker before enabling history in the UI.
            val ending = session.value?.id
            io.post { main.post { if (session.value?.id == ending) session.value = null } }
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        message.value = reason
        stopSelf()
    }

    override fun onDestroy() {
        if (active) finish("服务已结束")
        disk.quitSafely()
        super.onDestroy()
    }
}
