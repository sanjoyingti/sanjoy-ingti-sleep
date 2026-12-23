package com.sanjoyingti.sleep.calls

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.sanjoyingti.sleep.store

/** What Android tells about the SIMs. A SIM that is switched off is not listed at all. */
class Sims(private val context: Context) {

    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)

    val hasAccess: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The SIMs on Android's own list, or null when the app may not look. */
    @SuppressLint("MissingPermission")
    fun listed(): List<SubscriptionInfo>? {
        if (!hasAccess) return null
        return runCatching { subscriptions?.activeSubscriptionInfoList }.getOrNull().orEmpty()
            .filter { telephony?.getSimState(it.simSlotIndex) == TelephonyManager.SIM_STATE_READY }
    }

    /** The SIMs that are on, or null when the app may not look. */
    fun active(): List<SubscriptionInfo>? = listed()?.filterNot { it.simSlotIndex in context.store.now.offByPage }

    fun slotsOn(): Set<Int>? = active()?.map { it.simSlotIndex }?.toSet()

    /** The slot of the SIM that is used for mobile data. */
    fun dataSlot(): Int? =
        SubscriptionManager.getSlotIndex(SubscriptionManager.getDefaultDataSubscriptionId()).takeIf { it >= 0 }

    /** Slot to name of the SIMs that are on. */
    fun names(active: List<SubscriptionInfo>): Map<Int, String> {
        val plain = active.associate { sim ->
            val fromSim = telephony?.createForSubscriptionId(sim.subscriptionId)?.simOperatorName
            sim.simSlotIndex to Carriers.name(
                listOf(fromSim, sim.carrierName?.toString(), sim.displayName?.toString()),
                sim.mccString,
                sim.mncString,
                sim.simSlotIndex,
            )
        }
        return plain.mapValues { (slot, name) ->
            if (plain.values.count { it == name } > 1) "$name (SIM ${slot + 1})" else name
        }
    }

    /** The Jio SIM, or null when none is on or the app may not look. The one for mobile data comes first. */
    fun jio(): SubscriptionInfo? {
        val active = active() ?: return null
        val names = names(active)
        return active.filter { Carriers.isJio(names.getValue(it.simSlotIndex)) }
            .sortedByDescending { it.simSlotIndex == dataSlot() }
            .firstOrNull()
    }

    /** Slot to everything a SIM may be called on the phone's own pages. */
    fun labels(): Map<Int, Set<String>> {
        val active = active().orEmpty()
        val names = names(active)
        return active.associate { sim ->
            sim.simSlotIndex to setOfNotNull(
                names[sim.simSlotIndex],
                sim.displayName?.toString(),
                sim.carrierName?.toString(),
            )
        }
    }

    /** The slot of the SIM that gives mobile internet. Null when none does, or mobile data is off. */
    @SuppressLint("MissingPermission")
    fun internetSlot(): Int? {
        val slot = dataSlot()?.takeIf { it in slotsOn().orEmpty() } ?: return null
        val phone = telephony?.createForSubscriptionId(SubscriptionManager.getDefaultDataSubscriptionId())
        return slot.takeUnless { runCatching { phone?.isDataEnabled }.getOrNull() == false }
    }

    companion object {
        const val PERMISSION = Manifest.permission.READ_PHONE_STATE
    }
}
