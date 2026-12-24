package com.sanjoyingti.sleep.calls

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.sanjoyingti.sleep.QuietPoint
import com.sanjoyingti.sleep.cutter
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
    fun openAboutPhone()
    fun openDeveloperOptions()
}

/**
 * Gets the phone to where the user wants it by pressing its own settings pages: the switches of the SIMs,
 * the access points of the Jio SIM, and wireless debugging. [Plan] says what comes next.
 *
 * It needs the accessibility permission for that, and keeps it no longer than necessary: payment apps such
 * as Google Pay refuse to work while an app from outside the Play Store has it. So it goes back as soon as
 * the work is done or stuck, and the user allows it anew the next time.
 */
class Autopilot(private val context: Context) : SimPhone, AccessPointPhone, DebugPhone {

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
                idle.switchOff()
            }

    private suspend fun giveBack() {
        // This app has just been told to come to the front, which it may only do while it has the permission.
        withTimeoutOrNull(SCREEN_PATIENCE) { pages.filterNotNull().first() }
        SimSwitchService.connected.value?.switchOff()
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
            if (trouble != null) Log.w(TAG, "${trouble.why} ${trouble.at} for slot ${trouble.slot}\n${trouble.page}")
            giveBack()
            _status.value = trouble?.let(Status::Stuck) ?: Status.Idle
        }
    }

    fun stop() {
        job?.cancel()
        _status.value = Status.Idle
    }

    /** The user presses the switches. What goes off is written down here, so it is known what has to come back. */
    fun leaveToUser() {
        stop()
        val state = context.store.now
        val on = sims.slotsOn().orEmpty()
        if (Plan.wantedOff(state, on).isNotEmpty()) noteDown(Plan.toSwitchOff(state, on, sims.dataSlot()))
    }

    private var banner: Banner? = null

    private suspend fun work(): Trouble? {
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
                show(errand.inWords())

                val trouble = run(errand)
                SimSwitchService.connected.value?.comeBack()
                // The next page must not be mistaken for this one while it is on its way out.
                untilGone()
                if (trouble != null) return trouble
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                banner?.hide()
                banner = null
            }
        }
    }

    private suspend fun show(text: String) {
        withContext(Dispatchers.Main) { banner?.say(text) }
    }

    private suspend fun run(errand: Errand): Trouble? = when (errand) {
        Errand.SET_UP -> setUp()
        Errand.SIMS_OFF -> switchOff()
        Errand.SIMS_ON -> switchOn()
        Errand.RESTORE_ACCESS_POINT -> onAccessPoints { drop(context.store.now.oldPoint) }.also { trouble ->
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
        val order = Plan.toSwitchOff(context.store.now, sims.slotsOn().orEmpty(), sims.dataSlot())
        // Written down before the first press, so the SIMs can be switched on again whatever happens.
        noteDown(order)
        if (order.isNotEmpty() && !open(Pages::openSimPage)) return Trouble(null, Why.NO_PAGE, "")
        val presser = SimPresser(this)
        for (slot in order) presser.press(slot, on = false, context.store.now.lineNames)?.let { return it }
        context.store.update { copy(reconnect = false) }
        return null
    }

    private fun noteDown(goingOff: List<Int>) = context.store.update { Plan.noteDown(this, goingOff, sims.dataSlot()) }

    private suspend fun switchOn(): Trouble? {
        if (!open(Pages::openSimPage)) return Trouble(null, Why.NO_PAGE, "")
        val presser = SimPresser(this)
        for (slot in Plan.wantedOn(context.store.now)) {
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
        val trouble = AccessPointPresser(this, slot, sims.labels()).what()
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

    override fun selecting() = context.store.update { copy(reconnect = true) }

    // The pages for debugging

    private suspend fun setUp(): Trouble? {
        val helper = context.cutter.helper
        val presser = DebugPresser(this)
        val trouble = presser.work() ?: helper.start(presser.port)
        // It is tried once. After that the user decides.
        context.store.update { copy(settingUp = false) }
        return trouble
    }

    private val words by lazy { debugWords(context) }

    override val hasDeveloperOptions: Boolean get() = context.cutter.helper.hasDeveloperOptions

    override fun debugPage(): DebugPage? = SimSwitchService.connected.value?.let { service ->
        service.pieces(withQuestions = true).takeIf { it.isNotEmpty() }?.let { DebugPage(it, words, service.isCovered()) }
    }

    override suspend fun openAboutPhone(): Boolean = openFromAnywhere(Pages::openAboutPhone)

    override suspend fun openDeveloperOptions(): Boolean = openFromAnywhere(Pages::openDeveloperOptions)

    /** The user may be on one of the phone's pages by now, and only this app's own screen may open the next one. */
    private suspend fun openFromAnywhere(page: Pages.() -> Unit): Boolean {
        if (pages.value == null) SimSwitchService.connected.value?.comeBack()
        return open(page)
    }

    override suspend fun pair(port: Int, code: String): Boolean = context.cutter.helper.pair(port, code)

    override suspend fun say(what: Hint) = show(
        when (what) {
            Hint.WORKING -> "Setting up. Please don't touch the screen…"
            Hint.PIN -> "Please enter your PIN. The app then goes on."
            Hint.BUILD_NUMBER -> "Please tap Software information, then Build number 7 times."
            Hint.CODE -> "Please open Wireless debugging, switch it on and tap Pair device with pairing code."
        },
    )

    // All of them

    override fun now(): Long = SystemClock.uptimeMillis()

    override suspend fun pause(millis: Long) = delay(millis)

    override fun whatElse(): String = SimSwitchService.connected.value?.whatElse() ?: "The service is gone"

    override fun goBack() {
        SimSwitchService.connected.value?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    private fun Errand.inWords(): String {
        val state = context.store.now
        return when (this) {
            Errand.SET_UP -> "Setting up. Please don't touch the screen…"
            Errand.RESTORE_ACCESS_POINT -> "Bringing your old access point back…"
            Errand.SIMS_OFF -> when {
                state.wantsJioOff -> "Switching Jio off…"
                state.wantsSimsOff -> "Switching your SIMs off…"
                else -> "Letting calls in again…"
            }
            Errand.SIMS_ON -> "Switching your SIMs on…"
        }
    }

    private companion object {
        const val TAG = "Autopilot"
        const val SERVICE_PATIENCE = 10_000L
        const val SCREEN_PATIENCE = 10_000L
        const val CLOSES_WITHIN = 3_000L

        /** Long enough to open the app and tap the switch. */
        const val IDLE_FOR = 120_000L

        /** How far a switch may be above or below the name of its SIM, in dp. */
        const val SWITCH_REACH = 44

        /** The same for things in one line of the list of access points, whose rows are lower. */
        const val LINE_REACH = 28
    }
}
