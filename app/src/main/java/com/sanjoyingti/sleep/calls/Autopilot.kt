package com.sanjoyingti.sleep.calls

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.sanjoyingti.sleep.QuietPoint
import com.sanjoyingti.sleep.store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Opens the phone's settings pages. Android only lets an app do that while it is on the screen itself. */
interface Pages {
    fun openSimPage()

    /** @param subscription Android's number for the SIM in this slot. */
    fun openAccessPoints(slot: Int, subscription: Int)
}

/**
 * Gets the phone to where the user wants it by pressing its own settings pages: the switches of the SIMs
 * and the access points of the Jio SIM. [Plan] says what comes next.
 *
 * It needs the accessibility permission for that, and keeps it no longer than necessary: payment apps such
 * as Google Pay refuse to work while an app from outside the Play Store has it. So it goes back as soon as
 * everything is done, and the user allows it anew the next time.
 */
class Autopilot(private val context: Context) : SimPhone, AccessPointPhone {

    sealed interface Status {
        data object Idle : Status
        data class Working(val errand: Errand?) : Status
        data class Stuck(val trouble: Trouble) : Status
    }

    private val sims = Sims(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    /** The app's own screen while it is in front, or null. */
    val pages = MutableStateFlow<Pages?>(null)

    val isNeeded: Boolean get() = Plan.next(context.store.now, sims.slotsOn().orEmpty()) != null

    init {
        scope.launch { giveBackWhenIdle() }
    }

    /** Allowed, but with nothing to press: that is so after an update, or when the user has allowed it too early. */
    private suspend fun giveBackWhenIdle() =
        combine(SimSwitchService.connected, status) { service, status -> service.takeUnless { status is Status.Working } }
            .collectLatest { idle ->
                if (idle == null) return@collectLatest
                delay(IDLE_FOR)
                idle.disableSelf()
            }

    private suspend fun giveBack() {
        // This app has just been told to come to the front, and only while it is allowed to press may it do that.
        withTimeoutOrNull(SCREEN_PATIENCE) { pages.filterNotNull().first() }
        SimSwitchService.connected.value?.disableSelf()
    }

    /** Starts over if it is already at work, because then the user has changed their mind. */
    fun start() {
        job?.cancel()
        _status.value = Status.Working(null)
        job = scope.launch {
            val trouble = try {
                work()
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (mistake: Exception) {
                // The user would rather know than have the app close in the middle of it.
                Trouble(null, Why.MISTAKE, mistake.stackTraceToString().take(3_000))
            }
            if (trouble == null) giveBack()
            else Log.w(TAG, "${trouble.why} ${trouble.at} for slot ${trouble.slot}\n${trouble.page}")
            _status.value = trouble?.let(Status::Stuck) ?: Status.Idle
        }
    }

    fun stop() {
        job?.cancel()
        _status.value = Status.Idle
    }

    private suspend fun work(): Trouble? {
        var banner: Banner? = null
        var last: Errand? = null
        try {
            while (true) {
                val errand = Plan.next(context.store.now, sims.slotsOn().orEmpty()) ?: return null
                // Done, and still to be done: that would go on for ever.
                if (errand == last) return Trouble(null, Why.NO_CHANGE, "")
                last = errand
                _status.value = Status.Working(errand)

                val service = withTimeoutOrNull(SERVICE_PATIENCE) { SimSwitchService.connected.filterNotNull().first() }
                    ?: return Trouble(null, Why.NO_SERVICE, "")
                if (banner == null) banner = Banner(service)
                withContext(Dispatchers.Main) { banner.say(errand.inWords()) }

                val trouble = run(errand)
                SimSwitchService.connected.value?.comeBack()
                // The next page must not be mistaken for this one while it is on its way out.
                untilGone()
                if (trouble != null) return trouble
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { banner?.hide() }
        }
    }

    private suspend fun run(errand: Errand): Trouble? = when (errand) {
        Errand.SIMS_OFF -> switchOff()
        Errand.SIMS_ON -> switchOn()
        Errand.SET_ACCESS_POINT -> onAccessPoints { use(AccessPoint.QUIET) }.also { trouble ->
            // Selected is not enough: until the SIM connects anew, calls go on coming in the old way.
            if (trouble == null) context.store.update { copy(quietPoint = QuietPoint.SELECTED, reconnect = true, jioCallAt = 0) }
        }
        Errand.RESTORE_ACCESS_POINT -> onAccessPoints { drop(AccessPoint.QUIET, context.store.now.oldPoint) }.also { trouble ->
            if (trouble == null) context.store.update {
                copy(quietPoint = QuietPoint.GONE, oldPoint = "", reconnect = reconnect || quietPoint == QuietPoint.SELECTED)
            }
        }
    }

    private suspend fun untilGone() = withTimeoutOrNull(CLOSES_WITHIN) {
        while (SimSwitchService.connected.value?.pieces()?.isNotEmpty() == true) delay(100)
    }

    private suspend fun open(page: Pages.() -> Unit): Boolean {
        val screen = withTimeoutOrNull(SCREEN_PATIENCE) { pages.filterNotNull().first() } ?: return false
        withContext(Dispatchers.Main) { screen.page() }
        return true
    }

    // The SIM page

    private suspend fun switchOff(): Trouble? {
        val order = toSwitchOff()
        // Written down before the first press, so the SIMs can be switched on again whatever happens.
        context.store.update {
            copy(
                simsOff = (order.reversed() + simsOff).distinct(),
                dataSlot = if (simsOff.isEmpty()) sims.dataSlot() else dataSlot,
            )
        }
        if (order.isNotEmpty() && !open(Pages::openSimPage)) return Trouble(null, Why.NO_PAGE, "")
        val presser = SimPresser(this)
        for (slot in order) presser.press(slot, on = false, context.store.now.lineNames)?.let { return it }
        context.store.update { copy(reconnect = false) }
        return null
    }

    private fun toSwitchOff(): List<Int> {
        val all = Steps.orderOff(sims.slotsOn().orEmpty(), sims.dataSlot())
        if (context.store.now.wantsSimsOff) return all
        // Only Jio has to connect anew, and if it is off it will do so anyway.
        val jio = sims.jio()?.simSlotIndex ?: return emptyList()
        // But if the SIM for mobile data goes off while the other one is on, Android gives that job to the
        // other one and does not give it back. So then both go off for a moment.
        return if (jio == sims.dataSlot()) all else listOf(jio)
    }

    private suspend fun switchOn(): Trouble? {
        if (!open(Pages::openSimPage)) return Trouble(null, Why.NO_PAGE, "")
        val presser = SimPresser(this)
        for (slot in context.store.now.simsOff) {
            presser.press(slot, on = true, context.store.now.lineNames)?.let { return it }
            context.store.update { copy(simsOff = simsOff - slot) }
        }
        return null
    }

    override fun isOn(slot: Int): Boolean? = sims.slotsOn()?.contains(slot)

    override fun pageSays(slot: Int, on: Boolean) = context.store.update {
        copy(offByPage = if (on) offByPage - slot else offByPage + slot)
    }

    override fun simPage(): SimPage? = SimSwitchService.connected.value?.let { service ->
        service.pieces().takeIf { it.isNotEmpty() }?.let { SimPage(it, service.pixels(SWITCH_REACH)) }
    }

    // The pages for access points

    private suspend fun onAccessPoints(what: suspend AccessPointPresser.() -> Trouble?): Trouble? {
        val jio = sims.jio() ?: return Trouble(null, Why.NO_JIO, "")
        val slot = jio.simSlotIndex
        if (!open { openAccessPoints(slot, jio.subscriptionId) }) return Trouble(slot, Why.NO_LIST, "")
        val network = listOf(AccessPoint.MCC to jio.mccString, AccessPoint.MNC to jio.mncString)
            .mapNotNull { (field, number) -> number?.let { field to it } }.toMap()
        val trouble = AccessPointPresser(this, slot, sims.labels(), network).what()
        if (trouble == null) {
            // Otherwise the list would be the first thing to see when the phone's settings are opened again.
            goBack()
            untilGone()
        }
        return trouble
    }

    override fun accessPointPage(): AccessPointPage? = SimSwitchService.connected.value?.let { service ->
        service.pieces().takeIf { it.isNotEmpty() }?.let { AccessPointPage(it, service.pixels(LINE_REACH)) }
    }

    override fun touching(selected: String) = context.store.update {
        copy(
            quietPoint = if (quietPoint == QuietPoint.GONE) QuietPoint.TOUCHED else quietPoint,
            oldPoint = selected.takeUnless { it.isEmpty() || it == AccessPoint.QUIET.name } ?: oldPoint,
        )
    }

    override fun selecting() = context.store.update { copy(reconnect = true) }

    // Both

    override fun now(): Long = SystemClock.uptimeMillis()

    override suspend fun pause(millis: Long) = delay(millis)

    override fun whatElse(): String = SimSwitchService.connected.value?.whatElse() ?: "The service is gone"

    override fun goBack() {
        SimSwitchService.connected.value?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    private fun Errand.inWords(): String {
        val state = context.store.now
        return when (this) {
            Errand.SET_ACCESS_POINT -> "Setting up the access point…"
            Errand.RESTORE_ACCESS_POINT -> "Bringing your old access point back…"
            Errand.SIMS_OFF -> if (state.wantsSimsOff) "Switching your SIMs off…" else "Reconnecting Jio…"
            Errand.SIMS_ON -> if (state.wantsQuiet) "Reconnecting Jio…" else "Switching your SIMs on…"
        }
    }

    private companion object {
        const val TAG = "Autopilot"
        const val SERVICE_PATIENCE = 10_000L
        const val SCREEN_PATIENCE = 10_000L
        const val CLOSES_WITHIN = 3_000L

        /** Long enough to open the app and start, or to try again. */
        const val IDLE_FOR = 120_000L

        /** How far a switch may be above or below the name of its SIM, in dp. */
        const val SWITCH_REACH = 44

        /** The same for things in one line of the list of access points, whose rows are lower. */
        const val LINE_REACH = 28
    }
}
