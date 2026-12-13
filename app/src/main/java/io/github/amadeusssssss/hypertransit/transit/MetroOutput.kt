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
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import io.github.amadeusssssss.hypertransit.AlertDuration
import io.github.amadeusssssss.hypertransit.Tone
import io.github.amadeusssssss.hypertransit.Xp

/** Runs in the navigating Amap process, using its notification and vibration permissions. */
internal class MetroOutput(private val worker: Handler) {
    private val channel = "ht_metro_alert"
    private val action = "io.github.amadeusssssss.hypertransit.STOP_METRO"
    private var registered = false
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
            if (!registered) {
                ctx.registerReceiver(object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) = stop()
                }, IntentFilter(action), null, worker, Context.RECEIVER_NOT_EXPORTED)
                registered = true
            }
            val dismiss = PendingIntent.getBroadcast(ctx, 0, Intent(action).setPackage(ctx.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = Notification.Builder(ctx, channel)
                .setSmallIcon(ctx.applicationInfo.icon)
                .setContentTitle(alert.target.title + " · 还有 ${alert.remaining} 站")
                .setContentText(alert.station.ifBlank { "请准备下车" } + " · 点击停止提醒")
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(dismiss).setDeleteIntent(dismiss)
                .addAction(Notification.Action.Builder(null, "停止提醒", dismiss).build())
                .setOngoing(true).build()
            manager.notify(channel, 1, notification)
            posted = true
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
        }.onFailure { Xp.w("Metro alert: $it") }
    }
}
