package io.github.amadeusssssss.hypertransit

import android.content.SharedPreferences

internal enum class AlertMode(val label: String) {
    VIBRATE("振动"), SOUND("响铃"), BOTH("振动加响铃")
}

internal data class MetroRule(
    val enabled: Boolean = false,
    val lead: Int = 1,
    val mode: AlertMode = AlertMode.BOTH,
    val repeat: Boolean = false,
) {
    fun encode() = "$enabled,$lead,$mode,$repeat"

    companion object {
        fun decode(value: String?): MetroRule {
            val parts = value?.split(',') ?: return MetroRule()
            if (parts.size != 4) return MetroRule()
            return MetroRule(parts[0].toBoolean(), if (parts[1] == "2") 2 else 1,
                AlertMode.entries.find { it.name == parts[2] } ?: AlertMode.BOTH, parts[3].toBoolean())
        }
    }
}

internal enum class MetroTarget(val key: String, val title: String) {
    TRANSFER("metro_transfer", "换乘提醒"), FINAL("metro_final", "最终下车提醒");

    fun read(prefs: SharedPreferences) = MetroRule.decode(prefs.getString(key, null))
}
