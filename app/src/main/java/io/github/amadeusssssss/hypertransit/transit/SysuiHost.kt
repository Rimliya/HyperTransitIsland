package io.github.amadeusssssss.hypertransit.transit

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Process
import io.github.amadeusssssss.hypertransit.BuildConfig
import io.github.amadeusssssss.hypertransit.TransitContract
import io.github.amadeusssssss.hypertransit.Xp
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ADB-accessible probe host inside `com.android.systemui`.
 *
 * Allows direct inspection of SystemUI hook state and in-memory logs via:
 * `adb shell am broadcast -a io.github.amadeusssssss.hypertransit.SYSUI_PROBE -p com.android.systemui --es op status`
 */
internal object SysuiHost {

    private const val TAG = "HTSysui: "
    private val registered = AtomicBoolean(false)

    // The Amap worker cancels this capability on every stop. No global key interception.
    @Volatile var metroStop: android.app.PendingIntent? = null

    fun install(cl: ClassLoader) {
        runCatching {
            val vc = Xp.findClass("com.android.systemui.volume.VolumeDialogControllerImpl\$VC", cl)
            Xp.hookAll("ht.sysui.metro.volume", vc, "volumeChanged") { chain ->
                val flags = chain.args.getOrNull(1) as? Int ?: 0
                val stop = metroStop
                val result = chain.proceed()
                // AudioManager.FLAG_FROM_KEY also covers presses at the volume limit.
                if (stop != null && flags and 0x1000 != 0) {
                    if (metroStop === stop) metroStop = null
                    runCatching { stop.send() }
                }
                result
            }
        }.onFailure { Xp.log(TAG + "volume key callback unavailable: $it") }

        val current = runCatching {
            Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication")
                .invoke(null) as? Application
        }.getOrNull()
        if (current != null && Application.getProcessName() == TransitContract.PKG_SYSUI) {
            register(current)
            return
        }
        try {
            val instr = Xp.findClass("android.app.Instrumentation", cl)
            Xp.hookAll("ht.sysui.app_create", instr, "callApplicationOnCreate") { chain ->
                val out = chain.proceed()
                try {
                    val app = chain.args[0] as Application
                    if (Application.getProcessName() == TransitContract.PKG_SYSUI) {
                        register(app)
                    }
                } catch (t: Throwable) {
                    Xp.w(TAG + "app hook callback failed: $t")
                }
                out
            }
        } catch (t: Throwable) {
            Xp.w(TAG + "app hook failed: $t")
        }
    }

    private fun register(app: Application) {
        if (!registered.compareAndSet(false, true)) return
        val filter = IntentFilter(TransitContract.ACTION_SYSUI_PROBE)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val out = when (intent.getStringExtra("op") ?: "status") {
                    "ping" -> "ok|${BuildConfig.VERSION_NAME}|pid=${Process.myPid()}"
                    "log" -> {
                        val grep = intent.getStringExtra("grep") ?: ""
                        val max = intent.getIntExtra("max", 40)
                        Xp.tail(grep, max)
                    }
                    else -> buildString {
                        append("version=").append(BuildConfig.VERSION_NAME)
                        append(" pid=").append(Process.myPid())
                        append('\n').append(AmapFocus.describe())
                        append('\n').append(RideCodeExit.describe())
                    }
                }
                if (isOrderedBroadcast) setResultData(out)
            }
        }
        app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        Xp.log(TAG + "probe receiver registered in ${TransitContract.PKG_SYSUI}")
    }
}
