package io.github.amadeusssssss.hypertransit

import android.content.SharedPreferences

internal enum class AlertDuration(val label: String, val timeoutMs: Long?) {
    ONCE("单次", 10_000), SHORT("5 秒", 5_000), TEN("10 秒", 10_000),
    LONG("30 秒", 30_000), CONTINUOUS("持续至手动停止或离开乘车段", null)
}

internal enum class Pulse(val label: String, val timings: LongArray) {
    DOUBLE("双振", longArrayOf(0, 600, 400, 600, 1200)),
    QUICK("短促三振", longArrayOf(0, 200, 150, 200, 150, 200, 900)),
    LONG("长振", longArrayOf(0, 1500, 700))
}

internal enum class Tone(val label: String) {
    ALARM("系统闹钟"), CALL("系统来电"), MESSAGE("系统通知")
}

internal data class AlertSchedule(val soundMs: Long?, val vibrationMs: Long?, val notificationMs: Long?)

internal data class MetroRule(
    val enabled: Boolean = false,
    val lead: Int = 1,
    val vibrate: Boolean = true,
    val sound: Boolean = true,
    val vibrationDuration: AlertDuration = AlertDuration.ONCE,
    val soundDuration: AlertDuration = AlertDuration.ONCE,
    val pulse: Pulse = Pulse.DOUBLE,
    val strength: Int = 100,
    val tone: Tone = Tone.ALARM,
    val volume: Int = 100,
) {
    fun schedule(): AlertSchedule {
        val ring = if (sound) soundDuration.timeoutMs else null
        val buzz = if (vibrate) vibrationDuration.timeoutMs else null
        val expires = when {
            !sound && !vibrate -> 10_000L
            (sound && ring == null) || (vibrate && buzz == null) -> null
            else -> maxOf(ring ?: 0, buzz ?: 0)
        }
        return AlertSchedule(ring, buzz, expires)
    }

    fun encode() = listOf("v2", enabled, lead, vibrate, sound, vibrationDuration, soundDuration,
        pulse, strength, tone, volume).joinToString(",")

    companion object {
        fun decode(value: String?): MetroRule {
            val parts = value?.split(',') ?: return MetroRule()
            if (parts.size == 4) {
                // M1 stored one shared repeat flag for both outputs.
                val duration = if (parts[3].toBoolean()) AlertDuration.CONTINUOUS else AlertDuration.ONCE
                return MetroRule(parts[0].toBoolean(), if (parts[1] == "2") 2 else 1,
                    parts[2] != "SOUND", parts[2] != "VIBRATE", duration, duration)
            }
            if (parts.size != 11 || parts[0] != "v2") return MetroRule()
            return runCatching {
                MetroRule(parts[1].toBooleanStrict(), parts[2].toInt().coerceIn(1, 2),
                    parts[3].toBooleanStrict(), parts[4].toBooleanStrict(),
                    AlertDuration.valueOf(parts[5]), AlertDuration.valueOf(parts[6]),
                    Pulse.valueOf(parts[7]), parts[8].toInt().coerceIn(1, 100),
                    Tone.valueOf(parts[9]), parts[10].toInt().coerceIn(1, 100))
            }.getOrDefault(MetroRule())
        }
    }
}

internal enum class MetroTarget(val key: String, val title: String) {
    TRANSFER("metro_transfer", "换乘提醒"), FINAL("metro_final", "最终下车提醒");

    fun read(prefs: SharedPreferences) = MetroRule.decode(prefs.getString(key, null))
}
