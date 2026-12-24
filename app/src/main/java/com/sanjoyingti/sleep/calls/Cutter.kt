package com.sanjoyingti.sleep.calls

import android.content.Context
import android.provider.Settings
import android.telephony.TelephonyManager
import android.util.Log
import com.sanjoyingti.sleep.Closed
import com.sanjoyingti.sleep.QuietPoint
import com.sanjoyingti.sleep.State
import com.sanjoyingti.sleep.Unbound
import com.sanjoyingti.sleep.store
import com.sanjoyingti.sleep.Status as Reminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Cuts only the calls to Jio and brings them back, with the app's [Helper]. It opens no pages and presses
 * nothing, so it goes to work by itself whenever the phone is not as the user wants it.
 */
class Cutter(private val context: Context, val helper: Helper, val line: CallLine) {

    sealed interface Status {
        data object Idle : Status
        data class Working(val cutting: Boolean) : Status
        data class Stuck(val trouble: Trouble) : Status
    }

    private val sims = Sims(context)
    private val cut = CallCut(helper)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    /** What the user wanted when the app got stuck. It does not try the same again by itself. */
    @Volatile
    private var gaveUpOn: Pair<Boolean, Boolean>? = null
    private val tries = MutableStateFlow(0)

    /** The user has just asked for something, so the helper may switch the developer options on again for it. */
    @Volatile
    private var isAsked = false

    private val _isSlow = MutableStateFlow(false)

    /** Calls are allowed again, but the phone has not got its connection for them back yet. */
    val isSlow: StateFlow<Boolean> = _isSlow

    /** From here on it goes to work by itself. */
    fun start() {
        scope.launch {
            var wasCut = isCutNow()
            // What changes while it is at work is looked at afterwards, all at once.
            combine(context.store.state, helper.state, helper.wifi.watch(), line.open, tries) { _, _, _, _, _ -> }.conflate().collect {
                val isDue = isDue(context.store.now)
                if (!isDue) isAsked = false
                if (isDue && canWork()) work() else noticeReset()
                if (isLineOpen()) _isSlow.value = false
                // The phone may also bring its connection for calls back by itself.
                if (isCutNow() != wasCut) {
                    wasCut = !wasCut
                    Reminders.refreshCalls(context)
                }
            }
        }
    }

    /** The user has reset the access points by hand. It shows in the connection for calls being there again. */
    private fun noticeReset() {
        val state = context.store.now
        if (state.closed?.isComplete != true || state.wantsCallsCut || !isLineOpen()) return
        context.store.update { copy(closed = null) }
        Reminders.refreshCalls(context)
    }

    /** The user says so. If the app could see the connection before that, it has to show again. */
    fun takeAsReset() {
        _isSlow.value = context.store.now.closed?.sawLine == true && !isLineOpen()
        context.store.update { copy(closed = null) }
        Reminders.refreshCalls(context)
    }

    private fun isLineOpen(): Boolean = sims.jio()?.let { line.isOpen(it.subscriptionId) } == true

    /** What the app has changed on the phone does what it should, as far as the app can tell. */
    fun isCut(state: State): Boolean = when {
        state.stronger -> state.unbound != null
        state.closed?.isComplete != true -> false
        // The connection is there again: someone has reset the access points, or the phone got an update.
        else -> !isLineOpen()
    }

    private fun isCutNow(): Boolean = context.store.now.let { it.wantsCallsCut && isCut(it) }

    fun isNeeded(state: State): Boolean = if (state.wantsCallsCut) !isCut(state) else state.hasCut

    private fun wish(state: State) = state.wantsCallsCut to state.stronger

    /** The user has changed their mind meanwhile. */
    private fun isOutdated(wanted: Pair<Boolean, Boolean>) = wish(context.store.now) != wanted

    private fun isDue(state: State) = isNeeded(state) && !state.settingUp && gaveUpOn != wish(state) &&
        // The SIM itself has to come on first.
        !(state.wantsCallsCut && Plan.next(state, sims.slotsOn().orEmpty()) != null)

    private fun canWork(): Boolean = when (helper.state.value) {
        HelperState.READY -> true
        HelperState.STOPPED -> helper.wifi.isOn && (isAsked || helper.hasDeveloperOptions)
        else -> false
    }

    fun tryAgain() {
        gaveUpOn = null
        isAsked = true
        // When it is at work, it looks right after that at what is wanted by then.
        _status.update { if (it is Status.Stuck) Status.Idle else it }
        tries.update { it + 1 }
    }

    private suspend fun work() {
        val wanted = wish(context.store.now)
        _isSlow.value = false
        _status.value = Status.Working(wanted.first)
        Reminders.refreshCalls(context)
        var trouble = attempt(wanted)
        // The helper may have gone meanwhile, for example because USB debugging was switched off.
        if (trouble?.why == Why.NOT_CUT && !isOutdated(wanted) && !helper.isThere()) trouble = attempt(wanted)
        if (trouble != null) Log.w(TAG, "${trouble.why} ${trouble.at} for slot ${trouble.slot}")
        // Without Wi-Fi there is nothing to try. It goes on by itself when that is back.
        val waits = trouble?.why == Why.NO_WIFI
        if (!waits) isAsked = false
        val isOver = trouble == null || isOutdated(wanted) || waits
        gaveUpOn = if (isOver) null else wanted
        _status.value = if (isOver) Status.Idle else Status.Stuck(trouble!!)
        Reminders.refreshCalls(context)
        // It may have to go on with what the user wants by now.
        tries.update { it + 1 }
    }

    private suspend fun attempt(wanted: Pair<Boolean, Boolean>): Trouble? = try {
        helper.start() ?: bringTo(wanted)
    } catch (refused: Refused) {
        Trouble(sims.jio()?.simSlotIndex, Why.NOT_CUT, "", refused.message.orEmpty())
    } catch (mistake: RuntimeException) {
        Trouble(null, Why.MISTAKE, mistake.stackTraceToString().take(3_000))
    }

    private suspend fun bringTo(wanted: Pair<Boolean, Boolean>): Trouble? {
        val (cutting, stronger) = wanted
        val state = context.store.now
        if (state.closed != null && (!cutting || stronger)) openPoints(state.closed, wanted)
        if (state.unbound != null && (!cutting || !stronger)) {
            cut.bind(state.unbound.slot)
            helper.keepForLast(emptyList())
            context.store.update { copy(unbound = null) }
        }
        if (!cutting) return null

        if (state.quietPoint != QuietPoint.GONE || state.reconnect) {
            cut.dropQuiet()
            context.store.update { copy(quietPoint = QuietPoint.GONE, oldPoint = "", reconnect = false) }
        }
        val jio = withTimeoutOrNull(SIM_PATIENCE) {
            var sim = sims.jio()
            while (sim == null) {
                delay(500)
                sim = sims.jio()
            }
            sim
        } ?: return Trouble(null, Why.NO_JIO, "")
        return if (stronger) unbind(jio.simSlotIndex) else closePoints(jio.simSlotIndex, jio.subscriptionId, wanted)
    }

    private suspend fun closePoints(slot: Int, subscription: Int, wanted: Pair<Boolean, Boolean>): Trouble? {
        val sawLine = line.isOpen(subscription)
        val before = context.store.now.closed?.before.orEmpty()
        cut.close(subscription, network(subscription), before) { noted ->
            context.store.update { copy(closed = Closed(noted, isComplete = false, sawLine)) }
        }
        // Only for the worst case, so it is no reason to give up when that does not work.
        context.store.now.closed?.let { runCatching { helper.keepForLast(cut.openLater(it.before)) } }
        // A call that is under way keeps the connection up until it ends.
        val isGone = !sawLine || waitFor(GOES_WITHIN) { !line.isOpen(subscription) || isOutdated(wanted) }
        // It stays marked as incomplete then, and what was closed is opened again.
        if (isOutdated(wanted)) return null
        val closed = context.store.now.closed ?: return null
        if (isGone) {
            context.store.update { copy(closed = closed.copy(isComplete = true)) }
            return null
        }
        openPoints(closed, wanted)
        return Trouble(slot, Why.STILL_OPEN, "")
    }

    private suspend fun openPoints(closed: Closed, wanted: Pair<Boolean, Boolean>) {
        val subscription = sims.jio()?.subscriptionId
        cut.open(closed.before)
        helper.keepForLast(emptyList())
        context.store.update { copy(closed = null) }
        if (closed.sawLine && subscription != null) {
            _isSlow.value = !waitFor(BACK_WITHIN) { line.isOpen(subscription) || isOutdated(wanted) }
        }
    }

    private suspend fun unbind(slot: Int): Trouble? {
        // Written down first, because the phone may restart from it.
        val starts = startsOf(context)
        context.store.update { copy(unbound = Unbound(slot, starts, System.currentTimeMillis())) }
        context.store.flush()
        try {
            helper.keepForLast(cut.bindLater(slot))
            cut.unbind(slot)
        } catch (refused: Refused) {
            helper.keepForLast(emptyList())
            context.store.update { copy(unbound = null) }
            throw refused
        }
        return null
    }

    private suspend fun waitFor(millis: Long, what: () -> Boolean): Boolean = withTimeoutOrNull(millis) {
        while (!what()) delay(300)
        true
    } ?: false

    /** The number of the operator, such as 405857. */
    private fun network(subscription: Int): String =
        context.getSystemService(TelephonyManager::class.java).createForSubscriptionId(subscription).simOperator.orEmpty()

    suspend fun report(): String {
        val jio = sims.jio()
        val state = context.store.now
        return "${helper.report()}\nconnections for calls ${line.open.value}, Jio ${jio?.subscriptionId} " +
            "in slot ${jio?.simSlotIndex}\nclosed ${state.closed}, unbound ${state.unbound}, " +
            "stronger ${state.stronger}, works ${state.cutWorks}\n" +
            cut.report(jio?.subscriptionId, jio?.simSlotIndex, jio?.subscriptionId?.let(::network).orEmpty())
    }

    companion object {
        /**
         * The stronger way ends when the phone restarts, so calls come in again.
         *
         * @return what to tell the user about it, or null when nothing like that has happened.
         */
        fun noticeRestart(context: Context): String? {
            val unbound = context.store.now.unbound ?: return null
            if (startsOf(context) == unbound.starts) return null
            val byItself = System.currentTimeMillis() - unbound.at < SUSPICIOUS_WITHIN
            context.store.update {
                copy(
                    unbound = null,
                    callsStopped = callsStopped && !wantsCallsCut,
                    stronger = stronger && !byItself,
                    strongerFailed = strongerFailed || byItself,
                    // Back to the gentle way, which was not enough before.
                    cutWorks = if (byItself) false else cutWorks,
                )
            }
            return if (byItself) {
                "It restarted soon after calls were cut in the stronger way, so the app won't use that way again."
            } else {
                "People can call Jio again. Open the app to stop that."
            }
        }

        private const val SUSPICIOUS_WITHIN = 5 * 60_000L

        private const val TAG = "Cutter"
        private const val SIM_PATIENCE = 30_000L
        private const val GOES_WITHIN = 40_000L
        private const val BACK_WITHIN = 20_000L

        /** How often the phone has been started. */
        fun startsOf(context: Context): Int =
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    }
}
