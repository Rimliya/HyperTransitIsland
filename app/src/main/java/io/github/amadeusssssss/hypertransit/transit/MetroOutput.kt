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
import io.github.amadeusssssss.hypertransit.AlertMode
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

    fun stop() {
        if (!posted) return
        worker.removeCallbacks(timeout)
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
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
            if (!alert.rule.repeat) worker.postDelayed(timeout, 10_000)
            if (alert.rule.mode != AlertMode.VIBRATE) runCatching {
                ringtone = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                ringtone?.apply {
                    audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                    isLooping = alert.rule.repeat
                    play()
                }
            }.onFailure { Xp.w("Metro ringtone: $it") }
            if (alert.rule.mode != AlertMode.SOUND) {
                vibrator = ctx.getSystemService(Vibrator::class.java)
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400, 600, 1200),
                    if (alert.rule.repeat) 0 else -1), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            }
        }.onFailure { Xp.w("Metro alert: $it") }
    }
}
