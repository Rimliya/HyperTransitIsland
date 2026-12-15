package io.github.amadeusssssss.hypertransit.transit

import android.app.BroadcastOptions
import android.content.Intent
import android.os.SystemClock
import io.github.amadeusssssss.hypertransit.BuildConfig
import io.github.amadeusssssss.hypertransit.MapHint
import io.github.amadeusssssss.hypertransit.TransitContract

/** Short-lived opt-in from the recorder. Never forward raw navigation payloads. */
internal object SamplingBridge {
    @Volatile private var until = 0L

    fun listen(on: Boolean) {
        until = if (on) SystemClock.elapsedRealtime() + 45_000 else 0
    }

    fun send(hint: MapHint) {
        if (SystemClock.elapsedRealtime() >= until) return
        runCatching {
            val intent = Intent(TransitContract.SAMPLE_HINT).setPackage(BuildConfig.APPLICATION_ID)
                .putExtra("state", hint.state).putExtra("station", hint.station)
                .putExtra("target", hint.target).putExtra("remaining", hint.remaining)
            AmapHost.context()?.sendBroadcast(intent, null,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        }
    }
}
