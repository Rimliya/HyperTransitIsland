package io.github.amadeusssssss.hypertransit.transit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.widget.RemoteViews
import io.github.amadeusssssss.hypertransit.BuildConfig
import io.github.amadeusssssss.hypertransit.R
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import io.github.amadeusssssss.hypertransit.AlertDuration
import io.github.amadeusssssss.hypertransit.Tone
import io.github.amadeusssssss.hypertransit.Xp

/** Runs in the navigating Amap process, using its notification and vibration permissions. */
internal class MetroOutput(private val worker: Handler, private val snooze: () -> Unit) {
    companion object {
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val CHANNEL = "ht_metro_alert"
    }
    private val channel = CHANNEL
    private val action = "io.github.amadeusssssss.hypertransit.STOP_METRO"
    private var generation = 0
    var dismiss: PendingIntent? = null
        private set
    private var later: PendingIntent? = null
    private var current: MetroAlert? = null
    private val controls = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!posted) return
            if (intent.action == action) {
                if (intent.getIntExtra("generation", -1) != generation) return
                if (intent.getBooleanExtra("later", false)) {
                    if (later == null) return
                    snooze()
                }
            } else if (intent.action != VOLUME_CHANGED) return
            stop()
        }
    }
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var posted = false
    private val timeout = Runnable { stop() }

    private val endSound = Runnable {
        runCatching { ringtone?.stop() }
        ringtone = null
    }
    private val endVibration = Runnable {
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    fun stop() {
        if (!posted) return
        worker.removeCallbacks(timeout)
        worker.removeCallbacks(endSound)
        worker.removeCallbacks(endVibration)
        endSound.run()
        endVibration.run()
        runCatching { AmapHost.context()?.getSystemService(NotificationManager::class.java)?.cancel(channel, 1) }
        posted = false
        runCatching { AmapHost.context()?.unregisterReceiver(controls) }
        dismiss?.cancel()
        later?.cancel()
        dismiss = null
        later = null
        current = null
        AmapTransitShare.resend()
    }

    fun removeSnooze() {
        val alert = current ?: return
        if (later == null) return
        later?.cancel()
        later = null
        current = alert.copy(remaining = 1)
        AmapHost.context()?.let { postControls(it, current!!) }
    }

    private fun postControls(ctx: Context, alert: MetroAlert) {
        val stop = requireNotNull(dismiss)
        val title = alert.target.title + " · 还有 ${alert.remaining} 站"
        val station = alert.station.ifBlank { "请准备下车" }
        val builder = Notification.Builder(ctx, channel)
            .setSmallIcon(ctx.applicationInfo.icon)
            .setContentTitle(title)
            .setContentText("$station · 点击停止提醒")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setContentIntent(stop).setDeleteIntent(stop)
            .addAction(Notification.Action.Builder(null, "停止提醒", stop).build())
            .setOngoing(true)
        later?.let { builder.addAction(Notification.Action.Builder(null, "剩 1 站再提醒", it).build()) }
        val row = RemoteViews(BuildConfig.APPLICATION_ID, R.layout.metro_alert).apply {
            setTextViewText(R.id.metro_summary, "$title\n$station")
            setOnClickPendingIntent(R.id.metro_stop, stop)
        }
        builder.setCustomContentView(row).setStyle(Notification.DecoratedCustomViewStyle())
        ctx.getSystemService(NotificationManager::class.java)?.notify(channel, 1, builder.build())
    }

    fun play(alert: MetroAlert) {
        stop()
        val ctx = AmapHost.context() ?: return
        runCatching {
            val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(NotificationChannel(channel, "地铁下车提醒",
                NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            })
            if (manager.getNotificationChannel(channel).importance == NotificationManager.IMPORTANCE_NONE) return
            generation++
            fun control(defer: Boolean): PendingIntent {
                val intent = Intent(action).setPackage(ctx.packageName)
                    .putExtra("generation", generation).putExtra("later", defer)
                return PendingIntent.getBroadcast(ctx, if (defer) 1 else 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
            }
            dismiss = control(false)
            if (alert.remaining == 2) later = control(true)
            current = alert
            // Some HyperOS versions only report a system volume change, without a key callback.
            ctx.registerReceiver(controls, IntentFilter(action).apply { addAction(VOLUME_CHANGED) },
                null, worker, Context.RECEIVER_NOT_EXPORTED)
            posted = true
            postControls(ctx, alert)
            AmapTransitShare.resend()
            val rule = alert.rule
            if (rule.sound) runCatching {
                val type = when (rule.tone) {
                    Tone.ALARM -> RingtoneManager.TYPE_ALARM
                    Tone.CALL -> RingtoneManager.TYPE_RINGTONE
                    Tone.MESSAGE -> RingtoneManager.TYPE_NOTIFICATION
                }
                ringtone = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(type))
                ringtone?.apply {
                    audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                    volume = rule.volume / 100f
                    isLooping = rule.soundDuration != AlertDuration.ONCE
                    play()
                }
            }.onFailure { Xp.w("Metro ringtone: $it") }
            if (rule.vibrate) runCatching {
                val device = requireNotNull(ctx.getSystemService(Vibrator::class.java))
                val timings = rule.pulse.timings
                val repeat = if (rule.vibrationDuration == AlertDuration.ONCE) -1 else 0
                val effect = if (device.hasAmplitudeControl()) {
                    val levels = IntArray(timings.size) { if (it % 2 == 0) 0 else 255 * rule.strength / 100 }
                    VibrationEffect.createWaveform(timings, levels, repeat)
                } else {
                    VibrationEffect.createWaveform(timings, repeat)
                }
                device.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
                vibrator = device
            }.onFailure { Xp.w("Metro vibration: $it") }
            val schedule = rule.schedule()
            schedule.soundMs?.let { worker.postDelayed(endSound, it) }
            schedule.vibrationMs?.let { worker.postDelayed(endVibration, it) }
            schedule.notificationMs?.let { worker.postDelayed(timeout, it) }
        }.onFailure { stop(); Xp.w("Metro alert: $it") }
    }
}
