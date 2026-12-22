package com.sanjoyingti.sleep.calls

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import com.sanjoyingti.sleep.store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Watches the SIMs while the app is on screen: which are on, and whether they pass calls on. */
class LineMonitor(private val context: Context) {

    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val telecom = context.getSystemService(TelecomManager::class.java)

    private val _lines = MutableStateFlow<List<Line>>(emptyList())
    val lines: StateFlow<List<Line>> = _lines

    private val divertWatchers = mutableMapOf<Int, TelephonyCallback>()
    private val diverted = mutableMapOf<Int, Boolean>()

    private val simChanges = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        override fun onSubscriptionsChanged() = refresh()
    }
    private var listening = false

    val hasAccess: Boolean
        get() = PERMISSIONS.all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    fun start() {
        if (hasAccess && !listening) {
            subscriptions?.addOnSubscriptionsChangedListener(context.mainExecutor, simChanges)
            listening = true
        }
        refresh()
    }

    fun stop() {
        if (listening) subscriptions?.removeOnSubscriptionsChangedListener(simChanges)
        listening = false
        divertWatchers.forEach { (subId, watcher) ->
            telephony?.createForSubscriptionId(subId)?.unregisterTelephonyCallback(watcher)
        }
        divertWatchers.clear()
        diverted.clear()
    }

    /** Call on the main thread. */
    @SuppressLint("MissingPermission")
    fun refresh() {
        if (!hasAccess || telephony == null || subscriptions == null) return

        val active = runCatching { subscriptions.activeSubscriptionInfoList }
            .getOrNull().orEmpty()
            .filter { telephony.getSimState(it.simSlotIndex) == TelephonyManager.SIM_STATE_READY }

        watchDiverts(active.map { it.subscriptionId })

        val names = distinctNames(active)
        val remembered = context.store.now.lineNames + names
        context.store.update { copy(lineNames = remembered) }

        val on = active.map { sim ->
            val name = names.getValue(sim.simSlotIndex)
            Line(
                slot = sim.simSlotIndex,
                subId = sim.subscriptionId,
                name = name,
                jio = Carriers.isJio(name),
                on = true,
                diverted = diverted[sim.subscriptionId],
            )
        }
        val off = remembered.filterKeys { slot -> on.none { it.slot == slot } }.map { (slot, name) ->
            Line(slot, NO_SIM, name, Carriers.isJio(name), on = false, diverted = null)
        }
        _lines.value = (on + off).sortedBy { it.slot }
    }

    private fun distinctNames(active: List<SubscriptionInfo>): Map<Int, String> {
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

    private fun watchDiverts(subIds: List<Int>) {
        for (subId in subIds) {
            if (subId in divertWatchers) continue
            val watcher = object : TelephonyCallback(), TelephonyCallback.CallForwardingIndicatorListener {
                override fun onCallForwardingIndicatorChanged(on: Boolean) {
                    diverted[subId] = on
                    refresh()
                }
            }
            runCatching {
                telephony?.createForSubscriptionId(subId)
                    ?.registerTelephonyCallback(context.mainExecutor, watcher)
                divertWatchers[subId] = watcher
            }.onFailure { Log.w(TAG, "Cannot watch SIM $subId", it) }
        }
    }

    /** The SIM's own number if the phone knows it, to save typing. */
    @SuppressLint("MissingPermission")
    fun numberOf(line: Line): String? {
        if (!line.on || !hasAccess || android.os.Build.VERSION.SDK_INT < 33) return null
        return runCatching { subscriptions?.getPhoneNumber(line.subId) }.getOrNull()
            ?.let { PhoneNumbers.clean(it, isIndian) }
    }

    val isIndian: Boolean
        get() = telephony?.simCountryIso.equals("in", ignoreCase = true)

    /**
     * Dials a network code on one particular SIM.
     *
     * @return false when that SIM cannot be picked. The code is then not dialled at all, because on
     * the wrong SIM it would divert the wrong number.
     */
    @SuppressLint("MissingPermission")
    fun dial(line: Line, code: String): Boolean {
        if (!hasAccess || telephony == null || telecom == null) return false
        val account = runCatching {
            telecom.callCapablePhoneAccounts.firstOrNull {
                telephony.getSubscriptionId(it) == line.subId
            }
        }.getOrNull() ?: return false

        val extras = Bundle().apply {
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account)
        }
        return runCatching { telecom.placeCall(Uri.fromParts("tel", code, null), extras) }
            .onFailure { Log.w(TAG, "Cannot dial", it) }
            .isSuccess
    }

    companion object {
        private const val TAG = "LineMonitor"
        private const val NO_SIM = -1

        val PERMISSIONS = arrayOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_PHONE_NUMBERS,
            Manifest.permission.CALL_PHONE,
        )
    }
}
