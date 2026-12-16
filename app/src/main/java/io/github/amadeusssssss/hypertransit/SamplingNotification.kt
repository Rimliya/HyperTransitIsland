package io.github.amadeusssssss.hypertransit

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import io.github.amadeusssssss.hypertransit.SamplingCard.Button
import org.json.JSONObject

internal const val OPEN_SAMPLING = "io.github.amadeusssssss.hypertransit.OPEN_SAMPLING"

internal fun Context.samplingNotification(channel: String, state: Recording): Notification {
    val card = SamplingCard(state)
    val icon = Icon.createWithResource(this, R.drawable.ic_sampling)
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
        .setAction(OPEN_SAMPLING).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    fun action(command: String, label: String): Notification.Action {
        // Distinct intents per trip and revision keep a delayed click bound to its original station.
        val intent = SamplingService.command(this, command, state, state.next).setIdentifier(state.id)
        val pending = PendingIntent.getService(this, state.revision, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(icon, label, pending).setAuthenticationRequired(false).build()
    }
    val actions = card.buttons.associateWith { action(it.command, it.label) }
    val stop = action(SamplingService.STOP, "停止采集")

    fun view(night: Boolean) = RemoteViews(packageName, R.layout.sampling_card).apply {
        setOnClickPendingIntent(R.id.sample_info, open)
        setTextViewText(R.id.sample_status, if (card.pending == null) "已标终点 · 请停止采集" else card.status)
        setTextViewText(R.id.sample_station, card.station)
        setTextColor(R.id.sample_station, if (night) 0xffffffff.toInt() else 0xff16181d.toInt())
        val secondary = if (night) 0xffbdd8ff.toInt() else 0xff175ba9.toInt()
        setTextColor(R.id.sample_status, secondary)
        setTextColor(R.id.sample_undo, secondary)
        fun bind(id: Int, button: Button) {
            val press = actions[button]?.actionIntent
            setViewVisibility(id, if (press != null) View.VISIBLE else View.INVISIBLE)
            setTextViewText(id, button.label)
            setOnClickPendingIntent(id, press)
        }
        bind(R.id.sample_mark, Button.MARK)
        bind(R.id.sample_undo, Button.UNDO)
    }
    val day = view(false)
    val night = view(true)
    val param = card.template()
    val focus = Bundle().apply {
        putString("miui.focus.param", JSONObject().put("param_v2", param).toString())
        putString("miui.focus.param.custom", param.toString())
        putBundle("miui.focus.pics", Bundle().apply { putParcelable(SamplingCard.PIC, icon) })
        putBundle("miui.focus.actions", Bundle().apply {
            actions.forEach { (button, action) -> putParcelable(button.key, action) }
        })
        putParcelable("miui.focus.rv", day)
        putParcelable("miui.focus.rvNight", night)
        putParcelable("miui.focus.rv.fullAod", night)
        putParcelable("miui.focus.rv.island.expand", night)
    }
    return Notification.Builder(this, channel).setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle(card.title).setContentText(card.detail).setContentIntent(open)
        .setVisibility(Notification.VISIBILITY_PUBLIC).setCategory(Notification.CATEGORY_NAVIGATION)
        .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
        .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        .setCustomContentView(if (resources.configuration.isNightModeActive) night else day)
        .setStyle(Notification.BigTextStyle().bigText(card.detail))
        .setDeleteIntent(stop.actionIntent)
        .apply { actions.values.forEach { addAction(it) } }
        .addAction(stop).addExtras(focus).build()
}
