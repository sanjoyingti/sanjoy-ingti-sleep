package com.sanjoyingti.sleep

import android.Manifest
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.sanjoyingti.sleep.apps.AppCatalog
import com.sanjoyingti.sleep.apps.CutRules
import com.sanjoyingti.sleep.apps.CutoffService
import com.sanjoyingti.sleep.apps.InstalledApp
import com.sanjoyingti.sleep.calls.DivertCodes
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.LineMonitor
import com.sanjoyingti.sleep.calls.Step
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.ui.AppSummary
import com.sanjoyingti.sleep.ui.AppsScreen
import com.sanjoyingti.sleep.ui.CallsNow
import com.sanjoyingti.sleep.ui.HomeActions
import com.sanjoyingti.sleep.ui.HomeScreen
import com.sanjoyingti.sleep.ui.HomeUi
import com.sanjoyingti.sleep.ui.LocalPalette
import com.sanjoyingti.sleep.ui.OffSetupScreen
import com.sanjoyingti.sleep.ui.SleepTheme
import com.sanjoyingti.sleep.ui.Type
import com.sanjoyingti.sleep.ui.quietness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Screen { HOME, APPS, OFF_SETUP }

/** Shown before Android asks something, so the question makes sense when it comes. */
private enum class Explain { VPN, BUSY }

class MainActivity : ComponentActivity(), HomeActions {

    private val lineMonitor by lazy { LineMonitor(this) }
    private val catalog by lazy { AppCatalog(this) }

    private var isCallerIdApp by mutableStateOf(false)
    private var seesContacts by mutableStateOf(false)
    private var seesPhone by mutableStateOf(false)
    private var hasSecondProfile by mutableStateOf(false)
    private var problem by mutableStateOf<String?>(null)

    private var screen by mutableStateOf(Screen.HOME)
    private var explain by mutableStateOf<Explain?>(null)

    /** The setup page was opened by the switch, so saving it also switches calls off. */
    private var startAfterSetup = false

    /** Whether Android wanted an explanation the last time a permission was requested. */
    private var refusedBefore = false

    /** Goes up each time the app comes to the front, to read the installed apps again. */
    private var visits by mutableIntStateOf(0)

    private val askVpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) cutApps()
    }

    private val askRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        readAccess()
        when {
            !isCallerIdApp -> problem =
                "Calls can only be declined while this app is the caller ID and spam app."
            seesContacts -> stopCalls(CallMode.BUSY)
            else -> request(askContacts, Manifest.permission.READ_CONTACTS)
        }
    }

    private val askContacts = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        readAccess()
        if (!seesContacts && wasNotAsked(Manifest.permission.READ_CONTACTS)) openAppSettings()
        stopCalls(CallMode.BUSY)
    }

    private val askPhone = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        readAccess()
        lineMonitor.start()
        if (!seesPhone && wasNotAsked(Manifest.permission.READ_PHONE_STATE)) openAppSettings()
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        Status.refreshApps(this)
        Status.refreshCalls(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        savedInstanceState?.let {
            screen = Screen.entries[it.getInt("screen")]
            startAfterSetup = it.getBoolean("startAfterSetup")
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // The SIM page is outside this app and Samsung does not announce every change on
                // it, so look at the SIMs regularly while the user is watching.
                while (true) {
                    lineMonitor.refresh()
                    delay(1_500)
                }
            }
        }

        setContent { Content() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("screen", screen.ordinal)
        outState.putBoolean("startAfterSetup", startAfterSetup)
    }

    override fun onStart() {
        super.onStart()
        readAccess()
        lineMonitor.start()
        CutoffService.resume(this)
        Status.refreshCalls(this)
        visits++
    }

    override fun onStop() {
        lineMonitor.stop()
        super.onStop()
    }

    private fun readAccess() {
        isCallerIdApp = getSystemService(RoleManager::class.java)
            .isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        seesContacts = checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        seesPhone = lineMonitor.hasAccess
        hasSecondProfile = getSystemService(UserManager::class.java).userProfiles.size > 1
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Content() {
        val state by store.state.collectAsStateWithLifecycle()
        val wallUp by CutoffService.isUp.collectAsStateWithLifecycle()
        val lines by lineMonitor.lines.collectAsStateWithLifecycle()

        val apps by produceState<List<InstalledApp>?>(null, visits) {
            value = withContext(Dispatchers.IO) { catalog.launchable() }
        }
        val defaults by produceState<Set<String>>(emptySet(), visits) {
            value = withContext(Dispatchers.IO) { catalog.defaultAllowed() }
        }
        val allowed = state.allowed ?: defaults
        val summary by produceState<AppSummary?>(null, apps, allowed) {
            val known = apps ?: return@produceState
            value = withContext(Dispatchers.IO) { summarise(known, allowed) }
        }

        val ui = describe(state, wallUp, lines, summary)
        LaunchedEffect(ui.comingBack, ui.steps) { settle(ui) }

        SleepTheme(ui.quietness()) {
            androidx.compose.foundation.layout.Box(Modifier.semantics { testTagsAsResourceId = true }) {
                when (screen) {
                    Screen.HOME -> HomeScreen(ui, this@MainActivity)
                    Screen.APPS -> AppsScreen(
                        apps = apps,
                        allowed = allowed,
                        onBack = { screen = Screen.HOME },
                        onToggle = { pkg, keep ->
                            store.update { copy(allowed = if (keep) allowed + pkg else allowed - pkg) }
                        },
                    )
                    Screen.OFF_SETUP -> OffSetupScreen(
                        hasAccess = seesPhone,
                        lines = lines,
                        plan = state.plan,
                        indian = lineMonitor.isIndian,
                        numberOf = lineMonitor::numberOf,
                        onAllowPhone = ::allowPhone,
                        onBack = ::leaveSetup,
                        onSave = ::savePlan,
                    )
                }
                Explanation()
            }
            BackHandler(enabled = screen != Screen.HOME) {
                if (screen == Screen.OFF_SETUP) leaveSetup() else screen = Screen.HOME
            }
        }
    }

    private fun summarise(apps: List<InstalledApp>, allowed: Set<String>): AppSummary {
        val cut = catalog.toCut(allowed).toSet()
        val labels = apps.associate { it.pkg to it.label }
        return AppSummary(
            keep = apps.filter { it.pkg in allowed }.map { it.label },
            callApps = CutRules.CALL_APPS.filter { it in cut }.mapNotNull(labels::get),
            cutCount = apps.count { it.pkg in cut },
        )
    }

    private fun describe(state: State, wallUp: Boolean, lines: List<Line>, apps: AppSummary?): HomeUi {
        val wantsOff = state.callsStopped && state.callMode == CallMode.SWITCHED_OFF
        val comingBack = state.engaged && !wantsOff
        val steps = when {
            state.plan == null -> emptyList()
            wantsOff -> Steps.goingOff(state.plan, lines, state)
            comingBack -> Steps.comingBack(state.plan, lines, state)
            else -> emptyList()
        }
        val callsNow = when {
            wantsOff && steps.isNotEmpty() && steps.all { it.done } -> CallsNow.STOPPED
            // While "switched off" is not finished yet, calls are declined if the app is able to.
            state.callsStopped && isCallerIdApp && seesContacts -> CallsNow.STOPPED
            state.callsStopped && isCallerIdApp -> CallsNow.CONTACTS_RING
            state.callsStopped -> CallsNow.RINGING
            comingBack -> CallsNow.NOT_BACK
            else -> CallsNow.RINGING
        }
        return HomeUi(
            appsOn = state.appsCut,
            appsSettled = wallUp,
            apps = apps,
            secondProfile = hasSecondProfile,
            callsOn = state.callsStopped,
            mode = state.callMode,
            lineNames = state.lineNames,
            callsNow = callsNow,
            plan = state.plan,
            steps = steps,
            comingBack = comingBack,
            needsPhoneAccess = (wantsOff || comingBack) && !seesPhone,
            seesContacts = seesContacts,
            isCallerIdApp = isCallerIdApp,
            problem = problem,
        )
    }

    /** Forgets about the diverts once every line is back to normal. */
    private suspend fun settle(ui: HomeUi) {
        if (!ui.comingBack || ui.steps.isEmpty() || !ui.steps.all { it.done }) return
        delay(1_800) // Long enough to see the last tick.
        store.update {
            copy(engaged = false, diverts = emptySet(), confirmed = emptySet(), removing = emptySet())
        }
        Status.refreshCalls(this)
    }

    // Apps

    override fun setApps(on: Boolean) {
        when {
            !on -> CutoffService.stop(this)
            VpnService.prepare(this) == null -> cutApps()
            else -> explain = Explain.VPN
        }
    }

    override fun chooseApps() {
        screen = Screen.APPS
    }

    private fun cutApps() {
        CutoffService.start(this)
        offerReminders()
    }

    // Calls

    override fun setCalls(on: Boolean) {
        problem = null
        if (on) {
            startStoppingCalls(store.now.callMode)
        } else {
            store.update { copy(callsStopped = false) }
            sendNextCode()
            Status.refreshCalls(this)
        }
    }

    override fun setMode(mode: CallMode) {
        if (mode == store.now.callMode) return
        problem = null
        if (store.now.callsStopped) {
            // The old way stays in force until the new one is ready, so the phone never rings in between.
            startStoppingCalls(mode)
        } else {
            store.update { copy(callMode = mode) }
        }
    }

    /** Asks for whatever is still missing first; [stopCalls] follows once it is there. */
    private fun startStoppingCalls(mode: CallMode) {
        when {
            mode == CallMode.SWITCHED_OFF && (store.now.plan == null || !seesPhone) -> {
                startAfterSetup = true
                screen = Screen.OFF_SETUP
            }
            mode == CallMode.BUSY && !(isCallerIdApp && seesContacts) -> explain = Explain.BUSY
            else -> stopCalls(mode)
        }
    }

    private fun stopCalls(mode: CallMode) {
        store.update {
            copy(
                callsStopped = true,
                callMode = mode,
                engaged = engaged || mode == CallMode.SWITCHED_OFF,
            )
        }
        sendNextCode()
        Status.refreshCalls(this)
        offerReminders()
    }

    override fun allowContacts() = request(askContacts, Manifest.permission.READ_CONTACTS)

    override fun allowPhone() = request(askPhone, *LineMonitor.PERMISSIONS)

    override fun becomeCallerIdApp() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            problem = "This phone does not let apps decline calls."
            return
        }
        askRole.launch(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
    }

    // Switched off

    override fun setUpSwitchedOff() {
        startAfterSetup = false
        screen = Screen.OFF_SETUP
    }

    private fun leaveSetup() {
        startAfterSetup = false
        screen = Screen.HOME
    }

    private fun savePlan(plan: OffPlan) {
        store.update { copy(plan = plan) }
        val start = startAfterSetup
        leaveSetup()
        if (start) stopCalls(CallMode.SWITCHED_OFF)
    }

    /**
     * The switch does everything the app can do by itself, so the first code goes out right away.
     * The phone handles one code at a time; a second one has its own button.
     */
    private fun sendNextCode() {
        val state = store.now
        val plan = state.plan ?: return
        if (!state.engaged || !seesPhone) return
        lineMonitor.refresh()
        val lines = lineMonitor.lines.value
        val wantsOff = state.callsStopped && state.callMode == CallMode.SWITCHED_OFF
        val next = if (wantsOff) {
            Steps.goingOff(plan, lines, state).firstOrNull { it is Step.Divert && !it.sent }
        } else {
            Steps.comingBack(plan, lines, state).firstOrNull { it is Step.RemoveDivert && !it.sent }
        }
        if (next != null) sendCode(next)
    }

    override fun sendCode(step: Step) {
        problem = null
        val line = lineMonitor.lines.value.firstOrNull { it.slot == step.slot }
        val code = when (step) {
            is Step.Divert -> DivertCodes.on(line?.jio == true, step.target)
            is Step.RemoveDivert -> DivertCodes.off(line?.jio == true)
            else -> return
        }
        if (line == null || !line.on || !lineMonitor.dial(line, code)) {
            problem = "The code was not sent, because the ${step.name} SIM is not ready. " +
                "Check that it is on, then try again."
            return
        }
        store.update {
            if (step is Step.Divert) {
                copy(
                    diverts = diverts + step.slot,
                    confirmed = confirmed - step.slot,
                    removing = removing - step.slot,
                )
            } else {
                copy(removing = removing + step.slot, confirmed = confirmed - step.slot)
            }
        }
    }

    override fun codeWorked(step: Step) = store.update { copy(confirmed = confirmed + step.slot) }

    override fun openSimSettings() {
        val pages = listOf(
            Settings.ACTION_MANAGE_ALL_SIM_PROFILES_SETTINGS,
            Settings.ACTION_WIRELESS_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        for (page in pages) {
            try {
                startActivity(Intent(page))
                return
            } catch (_: ActivityNotFoundException) {
                // Not on this phone; the next one is more general.
            } catch (_: SecurityException) {
                // There, but closed to other apps.
            }
        }
    }

    // Shared

    /** Asked once, after the user has switched something on for the first time. */
    private fun offerReminders() {
        if (Build.VERSION.SDK_INT < 33 || store.now.askedNotifications) return
        store.update { copy(askedNotifications = true) }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun request(launcher: ActivityResultLauncher<Array<String>>, vararg permissions: String) {
        refusedBefore = shouldShowRequestPermissionRationale(permissions.first())
        launcher.launch(arrayOf(*permissions))
    }

    /**
     * After two refusals Android stops showing the question and refuses by itself. The only way
     * left is the app's settings page.
     */
    private fun wasNotAsked(permission: String): Boolean =
        !refusedBefore && !shouldShowRequestPermissionRationale(permission)

    private fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Explanation() {
        val (title, text) = when (explain) {
            Explain.VPN -> "Android will ask about a VPN" to
                "Tap OK on the next screen. A VPN is the only switch Android gives an app for " +
                "cutting off others. Nothing leaves your phone: this app has no internet access itself."

            Explain.BUSY -> "Android will ask two things" to
                "First pick Sanjoy ingti sleep as the caller ID and spam app, so it can decline " +
                "calls. Then allow contacts, because Android lets calls from saved contacts " +
                "through without it.\n\nIf you use Truecaller, it stops naming callers until you " +
                "pick it again."

            null -> return
        }
        AlertDialog(
            onDismissRequest = { explain = null },
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            title = { Text(title, style = Type.title) },
            text = { Text(text, style = Type.body) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val asked = explain
                        explain = null
                        if (asked == Explain.VPN) requestVpn() else requestBusy()
                    },
                    modifier = Modifier.testTag("explain_continue"),
                ) { Text("Continue", style = Type.strong) }
            },
            dismissButton = {
                TextButton(onClick = { explain = null }) { Text("Not now", style = Type.strong) }
            },
            containerColor = LocalPalette.current.raised,
            titleContentColor = LocalPalette.current.text,
            textContentColor = LocalPalette.current.quiet,
        )
    }

    private fun requestVpn() {
        val question = VpnService.prepare(this)
        if (question == null) cutApps() else askVpn.launch(question)
    }

    private fun requestBusy() {
        when {
            !isCallerIdApp -> becomeCallerIdApp()
            !seesContacts -> request(askContacts, Manifest.permission.READ_CONTACTS)
            else -> stopCalls(CallMode.BUSY)
        }
    }
}
