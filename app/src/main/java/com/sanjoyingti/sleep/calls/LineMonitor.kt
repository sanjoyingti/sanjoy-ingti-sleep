package com.sanjoyingti.sleep.calls

import android.content.Context
import android.os.SystemClock
import android.telephony.SubscriptionManager
import com.sanjoyingti.sleep.store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Watches which SIMs are on while the app is on the screen. */
class LineMonitor(private val context: Context) {

    val sims = Sims(context)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)

    private val _lines = MutableStateFlow<List<Line>>(emptyList())
    val lines: StateFlow<List<Line>> = _lines

    private val _internet = MutableStateFlow<Int?>(null)

    /** Slot of the SIM that gives mobile internet, or null when none does. */
    val internet: StateFlow<Int?> = _internet

    private val _lacksInternet = MutableStateFlow(false)

    /** No SIM gives mobile internet, and that is not just because it is moving from one to the other. */
    val lacksInternet: StateFlow<Boolean> = _lacksInternet

    private var hadInternetAt = 0L

    private val changes = object : SubscriptionManager.OnSubscriptionsChangedListener() {
        override fun onSubscriptionsChanged() = refresh()
    }
    private var listening = false

    fun start() {
        if (sims.hasAccess && !listening) {
            subscriptions?.addOnSubscriptionsChangedListener(context.mainExecutor, changes)
            listening = true
        }
        // While the app was away, a SIM may have gone off, and moving the internet takes a moment.
        hadInternetAt = 0L
        refresh()
    }

    fun stop() {
        if (listening) subscriptions?.removeOnSubscriptionsChangedListener(changes)
        listening = false
    }

    /** Call on the main thread. */
    fun refresh() {
        val listed = sims.listed()?.map { it.simSlotIndex } ?: return
        // Once Android's list has caught up, what the SIM page said is not needed any more.
        context.store.update { copy(offByPage = offByPage.intersect(listed.toSet())) }

        val active = sims.active() ?: return
        val names = sims.names(active)
        // Remembered, so a SIM that is off can still be named.
        val known = context.store.now.lineNames + names
        context.store.update { copy(lineNames = known) }
        _lines.value = known.toSortedMap().map { (slot, name) -> Line(slot, name, on = slot in names) }

        val now = SystemClock.elapsedRealtime()
        val internet = sims.internetSlot()
        if (internet != null || hadInternetAt == 0L) hadInternetAt = now
        _internet.value = internet
        _lacksInternet.value = now - hadInternetAt > MOVES_WITHIN
    }

    private companion object {
        const val MOVES_WITHIN = 10_000L
    }
}
