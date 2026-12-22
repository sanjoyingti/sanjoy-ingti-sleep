package com.sanjoyingti.sleep.calls

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.sanjoyingti.sleep.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Switches all SIMs off, and later on again, by pressing their switches on the phone's SIM page. */
class SimSwitcher(private val context: Context) : SimPhone {

    sealed interface Status {
        data object Idle : Status
        data object Working : Status
        data class Stuck(val trouble: Trouble) : Status
    }

    private val sims = Sims(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    /**
     * Starts over if it is already at work, because then the user has changed their mind.
     *
     * @param openPage shows the SIM page.
     */
    fun start(on: Boolean, openPage: () -> Unit) {
        job?.cancel()
        _status.value = Status.Working
        job = scope.launch {
            val trouble = work(on, openPage)
            if (trouble != null) Log.w(TAG, "${trouble.why} for slot ${trouble.slot}\n${trouble.page}")
            _status.value = trouble?.let(Status::Stuck) ?: Status.Idle
        }
    }

    fun stop() {
        job?.cancel()
        _status.value = Status.Idle
    }

    private suspend fun work(on: Boolean, openPage: () -> Unit): Trouble? {
        val service = withTimeoutOrNull(SERVICE_PATIENCE) { SimSwitchService.connected.filterNotNull().first() }
            ?: return Trouble(null, Why.NO_SERVICE, "")

        val slots = if (on) context.store.now.simsOff else rememberWhatIsOn()
        if (slots.isEmpty()) return null

        val banner = Banner(service, "Switching your SIMs ${if (on) "on" else "off"}, please wait")
        val trouble = try {
            withContext(Dispatchers.Main) {
                banner.show()
                openPage()
            }
            val presser = SimPresser(this)
            slots.firstNotNullOfOrNull { presser.press(it, on, context.store.now.lineNames) }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { banner.hide() }
        }
        SimSwitchService.connected.value?.comeBack()
        return trouble
    }

    /** Written down before the first press, so the SIMs can be switched on again whatever happens. */
    private fun rememberWhatIsOn(): List<Int> {
        val order = Steps.orderOff(sims.slotsOn().orEmpty(), sims.dataSlot())
        context.store.update {
            copy(
                simsOff = (order.reversed() + simsOff).distinct(),
                dataSlot = if (simsOff.isEmpty()) sims.dataSlot() else dataSlot,
            )
        }
        return order
    }

    override fun now(): Long = SystemClock.uptimeMillis()

    override suspend fun pause(millis: Long) = delay(millis)

    override fun isOn(slot: Int): Boolean? = sims.slotsOn()?.contains(slot)

    override fun pageSays(slot: Int, on: Boolean) = context.store.update {
        copy(offByPage = if (on) offByPage - slot else offByPage + slot)
    }

    override fun page(): SimPage? = SimSwitchService.connected.value?.page()

    override fun goBack() {
        SimSwitchService.connected.value?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    private companion object {
        const val TAG = "SimSwitcher"
        const val SERVICE_PATIENCE = 10_000L
    }
}
