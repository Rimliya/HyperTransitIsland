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
    val radios: List<Pair<String, String>> = emptyList(), val motion: String = "等待加速度计",
    val amap: String = "等待高德导航", val minutes: Int = 0,
    val local: String = "等待匹配站点", val library: String = "正在读取历史行程",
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
    private var phones = emptyList<SamplingPhone>()
    private var lastHint = -1L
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
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "通勤采集与手动标站", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        })
        check(ready(this))
        trip = SamplingTrip(reverse, now)
        val state = Recording(UUID.randomUUID().toString(), trip.stations)
        startForeground(ID, samplingNotification(CHANNEL, state), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        val file = File(sampleDir(), "${System.currentTimeMillis()}-${state.id}.jsonl")
        // File writes and inference use the same FIFO worker. The UI only receives state changes.
        val recorder = ShadowRecorder(file, state.stations)
        journal = SampleJournal(trip.start) { event ->
            io.post {
                runCatching { recorder.append(event) }.onSuccess { result ->
                    if (result != null) main.post {
                        val current = session.value
                        if (active && current?.id == state.id) {
                            session.value = when (result.optString("type")) {
                                "localStart" -> current.copy(library = libraryDescription(result))
                                "localError" -> current.copy(local = "对照暂停，采集继续", library = "")
                                else -> current.copy(local = localDescription(result))
                            }
                        }
                    }
                }.onFailure { main.post { if (active) finish("写入失败，请检查可用存储空间") } }
            }
        }
        session.value = state
        active = true
        message.value = ""
        phones = samplingPhones()
        updateRadioStatus()
        journal.record(trip.start, JSONObject().put("type", "start").put("schema", 3)
            .put("sources", JSONArray(phones.map { it.stream.source.metadata() }))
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
            // Live labels never trigger a poll or advance the local engine.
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
        val at = now - trip.start
        for (phone in phones) {
            val stream = phone.stream
            if (!stream.begin(at)) continue
            fun complete(rows: JSONArray = JSONArray(), error: String? = null) {
                if (!active) return
                val received = now
                val event = stream.complete(at, received - trip.start, rows, error) ?: return
                journal.record(received, event)
                updateRadioStatus()
            }
            val manager = phone.manager
            if (manager == null) {
                complete(error = "无法绑定该卡")
                continue
            }
            main.postDelayed({ complete(error = "基站更新超时") }, 4500)
            runCatching {
                manager.requestCellInfoUpdate(mainExecutor, object : TelephonyManager.CellInfoCallback() {
                    override fun onCellInfo(cells: List<CellInfo>) {
                        if (!active) return
                        val rows = JSONArray()
                        for (cell in cells) {
                            val id = cell.cellIdentity
                            val row = when (id) {
                                is CellIdentityLte -> cellRow("LTE", id.ci.toLong(), id.tac, id.pci, id.earfcn)
                                    .put("mcc", id.mccString).put("mnc", id.mncString)
                                is CellIdentityNr -> cellRow("NR", id.nci, id.tac, id.pci, id.nrarfcn)
                                    .put("mcc", id.mccString).put("mnc", id.mncString)
                                else -> continue
                            }
                            rows.put(row.put("ms", cell.timestampMillis - trip.start).put("registered", cell.isRegistered)
                                .put("dbm", cell.cellSignalStrength.dbm))
                        }
                        complete(rows)
                    }
                    override fun onError(errorCode: Int, detail: Throwable?) {
                        complete(error = "基站请求失败 ($errorCode)")
                    }
                })
            }.onFailure { complete(error = "基站不可用，请检查权限") }
        }
    }

    private fun cellRow(network: String, id: Long, tac: Int, pci: Int, channel: Int) =
        JSONObject().put("network", network).put("id", id).put("tac", tac).put("pci", pci).put("channel", channel)

    private fun updateRadioStatus() {
        val lines = phones.map { it.stream.source.label to it.stream.status }.toMutableList()
        if (phones.size < 2) lines.add("双卡采集未就绪" to when {
            !canReadSims() -> "电话权限未开启，无法读取双卡。请授权后重新开始。"
            phones.isEmpty() -> "未找到可用 SIM 卡，继续记录加速度与标站"
            else -> "仅识别到一张卡，请检查双卡是否启用"
        })
        session.value = session.value?.copy(radios = lines)
    }

    private fun notifyProgress() {
        val state = session.value ?: return
        if (ready(this)) getSystemService(NotificationManager::class.java)?.notify(ID, samplingNotification(CHANNEL, state))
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
