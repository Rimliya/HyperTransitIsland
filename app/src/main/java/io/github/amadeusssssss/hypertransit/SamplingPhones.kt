package io.github.amadeusssssss.hypertransit

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.*

internal fun Context.canReadSims() =
    checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

internal class SamplingPhone(val stream: RadioStream, val manager: TelephonyManager?)

@SuppressLint("MissingPermission")
internal fun Context.samplingPhones(): List<SamplingPhone> {
    val telephony = getSystemService(TelephonyManager::class.java) ?: return emptyList()
    val dataId = runCatching { SubscriptionManager.getDefaultDataSubscriptionId() }.getOrDefault(-1)
    fun bound(id: Int) = runCatching { telephony.createForSubscriptionId(id) }.getOrNull()
    fun sim(id: Int, slot: Int, subscriptionPlmn: String = ""): RadioSim {
        val code = subscriptionPlmn.ifBlank { runCatching { bound(id)?.simOperator }.getOrNull().orEmpty() }
        return RadioSim(id, slot, code)
    }
    val active = if (canReadSims()) runCatching {
        getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
            .filter { it.simSlotIndex >= 0 && SubscriptionManager.isValidSubscriptionId(it.subscriptionId) }
            .map {
                val mcc = it.mccString.orEmpty()
                val mnc = it.mncString.orEmpty()
                val code = if (mcc.isEmpty() || mnc.isEmpty()) "" else mcc + mnc.padStart(2, '0')
                sim(it.subscriptionId, it.simSlotIndex + 1, code)
            }
    }.getOrDefault(emptyList()) else emptyList()
    val sims = active.ifEmpty {
        if (!SubscriptionManager.isValidSubscriptionId(dataId)) return emptyList()
        val slot = runCatching { SubscriptionManager.getSlotIndex(dataId) }.getOrDefault(-1)
        listOf(sim(dataId, slot + 1))
    }
    return radioSources(sims, dataId).map { source ->
        SamplingPhone(RadioStream(source), bound(source.sim.subId))
    }
}
