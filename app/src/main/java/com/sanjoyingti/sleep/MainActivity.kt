package com.sanjoyingti.sleep

import android.Manifest
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.sanjoyingti.sleep.apps.AppCatalog
import com.sanjoyingti.sleep.apps.CutRules
import com.sanjoyingti.sleep.apps.CutoffService
import com.sanjoyingti.sleep.apps.InstalledApp
import com.sanjoyingti.sleep.calls.Autopilot
import com.sanjoyingti.sleep.calls.Carriers
import com.sanjoyingti.sleep.calls.CutStep
import com.sanjoyingti.sleep.calls.Cutter
import com.sanjoyingti.sleep.calls.Helper
import com.sanjoyingti.sleep.calls.HelperState
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.LineMonitor
import com.sanjoyingti.sleep.calls.Pages
import com.sanjoyingti.sleep.calls.Plan
import com.sanjoyingti.sleep.calls.SimSwitchService
import com.sanjoyingti.sleep.calls.Sims
import com.sanjoyingti.sleep.calls.Steps
import com.sanjoyingti.sleep.ui.AppSummary
import com.sanjoyingti.sleep.ui.AppsScreen
import com.sanjoyingti.sleep.ui.CallsNow
import com.sanjoyingti.sleep.ui.CutUi
import com.sanjoyingti.sleep.ui.HelperActions
import com.sanjoyingti.sleep.ui.HelperScreen
import com.sanjoyingti.sleep.ui.HelperUi
import com.sanjoyingti.sleep.ui.HomeActions
import com.sanjoyingti.sleep.ui.HomeScreen
import com.sanjoyingti.sleep.ui.HomeUi
import com.sanjoyingti.sleep.ui.LocalPalette
import com.sanjoyingti.sleep.ui.SetupScreen
import com.sanjoyingti.sleep.ui.SleepTheme
import com.sanjoyingti.sleep.ui.Type
import com.sanjoyingti.sleep.ui.inWords
import com.sanjoyingti.sleep.ui.quietness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Screen { HOME, APPS, SETUP, HELPER }

/** Shown before Android asks something, or before something is cut that the user may need. */
private enum class Explain { VPN, BUSY, CUT, STRONGER }

/** How the user wants calls to be stopped. */
private data class Goal(val mode: CallMode, val keepsInternet: Boolean) {
    val cutsCalls: Boolean get() = mode == CallMode.NOT_REACHABLE && keepsInternet
}

private class Installed(val apps: List<InstalledApp>, val defaultAllowed: Set<String>)

class MainActivity : ComponentActivity(), HomeActions, HelperActions, Pages {

    private val lineMonitor by lazy { LineMonitor(this) }
    private val catalog by lazy { AppCatalog(this) }

    private var isCallerIdApp by mutableStateOf(false)
    private var seesContacts by mutableStateOf(false)
    private var seesPhone by mutableStateOf(false)

    /** Accessibility is switched on for this app, so it can press things now. It switches that off when it is done. */
    private var canPress by mutableStateOf(false)
    private var hasShortcut by mutableStateOf(false)
    private var beenToAccessibility by mutableStateOf(false)
    private var beenToHelper by mutableStateOf(false)
    private var hasSecondProfile by mutableStateOf(false)
    private var hasDeveloperOptions by mutableStateOf(false)
    private var hasUsbDebugging by mutableStateOf(false)
    private var problem by mutableStateOf<String?>(null)

    private var screen by mutableStateOf(Screen.HOME)
    private var explain by mutableStateOf<Explain?>(null)

    /** The page that asks for permissions was opened by the switch, so calls are stopped like this after it. */
    private var afterSetup by mutableStateOf<Goal?>(null)

    /** Android is asked for what "Busy" needs in order to start it. */
    private var startsBusy = false

    /** When a permission was last requested. */
    private var askedAt = 0L

    /** Goes up each time the app comes to the front, to read the installed apps again. */
    private var visits by mutableIntStateOf(0)

    /** Another app was installed or removed while this one is open. */
    private val appChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            visits++
        }
    }

    private val askVpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) cutApps()
    }

    private val askRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        readAccess()
        when {
            !isCallerIdApp -> {
                startsBusy = false
                problem = "Calls can only be declined while this app is the caller ID and spam app."
            }
            !seesContacts -> askForContacts()
            startsBusy -> stopCalls(Goal(CallMode.BUSY, store.now.keepsInternet))
        }
    }

    private val askContacts = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        readAccess()
        if (!seesContacts && refusedByItself()) openAppSettings()
        if (startsBusy) stopCalls(Goal(CallMode.BUSY, store.now.keepsInternet))
    }

    private val askPhone = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        readAccess()
        lineMonitor.start()
        if (!seesPhone && refusedByItself()) openAppSettings()
        continueAfterSetup()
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
            afterSetup = CallMode.entries.getOrNull(it.getInt("afterSetup", -1))
                ?.let { mode -> Goal(mode, it.getBoolean("afterSetupKeepsInternet")) }
            startsBusy = it.getBoolean("startsBusy")
            beenToAccessibility = it.getBoolean("beenToAccessibility")
            beenToHelper = it.getBoolean("beenToHelper")
            // What the app was once opened for has been done long ago.
            intent = Intent(this, MainActivity::class.java)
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

        lifecycleScope.launch { SimSwitchService.connected.collect(::goOnWith) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { cutter.helper.state.collect { continueAfterSetup() } }
        }

        setContent { Content() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("screen", screen.ordinal)
        outState.putInt("afterSetup", afterSetup?.mode?.ordinal ?: -1)
        outState.putBoolean("afterSetupKeepsInternet", afterSetup?.keepsInternet == true)
        outState.putBoolean("startsBusy", startsBusy)
        outState.putBoolean("beenToAccessibility", beenToAccessibility)
        outState.putBoolean("beenToHelper", beenToHelper)
    }

    override fun onStart() {
        super.onStart()
        lineMonitor.start()
        CutoffService.resume(this)
        Cutter.noticeRestart(this)?.let { problem = "The phone has restarted. $it" }
        Status.refreshCalls(this)
        visits++
        ContextCompat.registerReceiver(this, appChanges, AppCatalog.CHANGES, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onResume() {
        super.onResume()
        autopilot.pages.value = this
        readAccess()
        obey(intent)
        continueAfterSetup()
    }

    override fun onPause() {
        autopilot.pages.compareAndSet(this, null)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    /** The button on the reminder that calls cannot come in. */
    private fun obey(intent: Intent) {
        if (intent.action != LET_CALLS_IN) return
        setIntent(Intent(this, MainActivity::class.java))
        if (store.now.callsStopped) setCalls(false)
    }

    override fun onStop() {
        unregisterReceiver(appChanges)
        lineMonitor.stop()
        super.onStop()
    }

    private fun readAccess() {
        isCallerIdApp = getSystemService(RoleManager::class.java)
            .isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        seesContacts = checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        seesPhone = lineMonitor.sims.hasAccess
        canPress = SimSwitchService.isAllowed(this)
        hasShortcut = SimSwitchService.hasShortcut(this)
        hasSecondProfile = getSystemService(UserManager::class.java).userProfiles.size > 1
        cutter.helper.look()
        hasDeveloperOptions = Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        hasUsbDebugging = Settings.Global.getInt(contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Content() {
        val state by store.state.collectAsStateWithLifecycle()
        val wallUp by CutoffService.isUp.collectAsStateWithLifecycle()
        val lines by lineMonitor.lines.collectAsStateWithLifecycle()
        val internet by lineMonitor.internet.collectAsStateWithLifecycle()
        val lacksInternet by lineMonitor.lacksInternet.collectAsStateWithLifecycle()
        val work by autopilot.status.collectAsStateWithLifecycle()
        val cutting by cutter.status.collectAsStateWithLifecycle()
        val helper by cutter.helper.state.collectAsStateWithLifecycle()
        val isSlow by cutter.isSlow.collectAsStateWithLifecycle()
        val callLine by cutter.line.open.collectAsStateWithLifecycle()

        // Read together, so the list can never be changed before the browsers in it are known.
        val installed by produceState<Installed?>(null, visits) {
            value = withContext(Dispatchers.IO) { Installed(catalog.launchable(), catalog.defaultAllowed()) }
        }
        val apps = installed?.apps
        val allowed = state.allowed ?: installed?.defaultAllowed.orEmpty()
        val summary by produceState<AppSummary?>(null, apps, allowed) {
            val known = apps ?: return@produceState
            value = withContext(Dispatchers.IO) { summarise(known, allowed) }
        }

        // The connection for calls may come and go while nothing else changes.
        val isCut = remember(state, callLine, lines, cutting) { cutter.isCut(state) }
        val ui = describe(state, wallUp, lines, work, summary, cutting, isCut).copy(
            internetOver = lines.firstOrNull { it.slot == internet }?.name,
            lacksInternet = lacksInternet,
            cut = CutUi(
                helper = helper,
                works = state.cutWorks,
                stronger = state.stronger,
                strongerFailed = state.strongerFailed,
                trouble = (cutting as? Cutter.Status.Stuck)?.trouble,
                isSlow = isSlow,
            ),
        )
        val atWork = work is Autopilot.Status.Working || cutting is Cutter.Status.Working
        LaunchedEffect(atWork, lines, state) { if (!atWork) settle() }
        LaunchedEffect(atWork, state.simsOff, state.dataSlot) { if (!atWork) tellIfDataMoved() }
        LaunchedEffect(atWork, ui.callsNow) { if (!atWork) afterWork(ui) }

        SleepTheme(ui.quietness()) {
            Box(Modifier.semantics { testTagsAsResourceId = true }) {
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
                    Screen.SETUP -> SetupScreen(
                        mode = afterSetup?.mode ?: state.callMode.takeIf { state.callsStopped },
                        seesPhone = seesPhone,
                        canPress = canPress,
                        hasShortcut = hasShortcut,
                        cameBackWithout = beenToAccessibility,
                        byHand = byHand(state, lines),
                        onAllowPhone = { request(askPhone, Sims.PERMISSION) },
                        onOpenAccessibility = ::openAccessibility,
                        onOpenAppInfo = ::openAppSettings,
                        onByHand = ::doByHand,
                        onBack = ::leaveSetup,
                    )
                    Screen.HELPER -> HelperScreen(
                        HelperUi(
                            state = helper,
                            knownHere = state.hadHelper,
                            seesPhone = seesPhone,
                            hasDeveloperOptions = hasDeveloperOptions,
                            hasUsbDebugging = hasUsbDebugging,
                            isRefused = cutter.helper.isRefused,
                            cameBackWithout = beenToHelper,
                        ),
                        this@MainActivity,
                        ::leaveSetup,
                    )
                }
                Explanation()
            }
            BackHandler(enabled = screen != Screen.HOME) {
                if (screen == Screen.APPS) screen = Screen.HOME else leaveSetup()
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

    private fun describe(
        state: State,
        wallUp: Boolean,
        lines: List<Line>,
        work: Autopilot.Status,
        apps: AppSummary?,
        cutting: Cutter.Status,
        isCut: Boolean,
    ): HomeUi {
        val comingBack = Plan.isComingBack(state) || state.hasCut && !state.wantsCallsCut
        val others = lines.filter { it.on && !Carriers.isJio(it.name) }.map { it.name }
        val cutStep = CutStep(
            cutting = state.wantsCallsCut,
            done = state.wantsCallsCut && isCut && cutting !is Cutter.Status.Working,
            underWay = cutting is Cutter.Status.Working,
        ).takeIf { lines.isNotEmpty() && (state.wantsCallsCut || state.hasCut) }
        val steps = Steps.of(state, lines, underWay = work is Autopilot.Status.Working) + listOfNotNull(cutStep)
        val done = steps.isNotEmpty() && steps.all { it.done }
        val callsNow = when {
            state.wantsSimsOff && done -> CallsNow.STOPPED
            // Until the app is through, and whatever still gets in then, is declined if the app is able to.
            state.callsStopped && isCallerIdApp && seesContacts -> CallsNow.STOPPED
            state.wantsCallsCut && done && state.cutWorks == null -> CallsNow.UNCHECKED
            (state.wantsJioOff || state.wantsCallsCut && state.cutWorks == true) && done ->
                if (others.isEmpty()) CallsNow.STOPPED else CallsNow.OTHERS_RING
            state.callsStopped && isCallerIdApp -> CallsNow.CONTACTS_RING
            state.callsStopped -> CallsNow.RINGING
            comingBack && !done -> CallsNow.NOT_BACK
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
            others = others,
            callsNow = callsNow,
            seesContacts = seesContacts,
            isCallerIdApp = isCallerIdApp,
            steps = steps,
            comingBack = comingBack,
            trouble = (work as? Autopilot.Status.Stuck)?.trouble,
            keepsInternet = state.keepsInternet,
            oldPoint = state.oldPoint,
            oldDiverts = state.oldDiverts.map { state.lineNames[it] ?: "SIM ${it + 1}" },
            problem = problem,
        )
    }

    private fun settle() {
        val on = lineMonitor.lines.value.filter { it.on }.map { it.slot }.toSet()
        val before = store.now.simsOff
        store.update { Plan.settle(this, on) }
        if (store.now.simsOff != before) Status.refreshCalls(this)
    }

    /** Android picks a mobile data SIM by itself while SIMs come and go, and it may pick the other one. */
    private suspend fun tellIfDataMoved() {
        val state = store.now
        val before = state.dataSlot
        if (before == null || state.simsOff.isNotEmpty() || state.wantsSimsOff || state.wantsJioOff) return
        delay(6_000)
        val now = lineMonitor.sims.dataSlot()
        if (now != null && now != before) {
            val names = state.lineNames
            problem = "Mobile data is on ${names[now]} now. It was on ${names[before]} before. You can change that " +
                "on the phone's SIM page."
        }
        store.update { copy(dataSlot = null) }
    }

    private fun afterWork(ui: HomeUi) {
        Status.refreshCalls(this)
        // Not earlier, because the question would have covered the page the app works on.
        if (ui.callsOn && ui.callsNow in setOf(CallsNow.STOPPED, CallsNow.OTHERS_RING, CallsNow.UNCHECKED)) offerReminders()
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
            startStoppingCalls(Goal(store.now.callMode, store.now.keepsInternet))
        } else {
            store.update { copy(callsStopped = false) }
            Status.refreshCalls(this)
            goThere()
        }
    }

    override fun setMode(mode: CallMode) {
        if (mode != store.now.callMode) change(Goal(mode, store.now.keepsInternet))
    }

    override fun setWay(keepsInternet: Boolean) {
        if (keepsInternet != store.now.keepsInternet) change(Goal(store.now.callMode, keepsInternet))
    }

    private fun change(goal: Goal) {
        problem = null
        if (store.now.callsStopped) {
            // The old way stays in force until the new one is ready, so the phone never rings in between.
            startStoppingCalls(goal)
        } else {
            take(goal)
        }
    }

    private fun take(goal: Goal) = store.update {
        // Whoever comes back to cutting calls after it did not work gets to try it afresh.
        val afresh = goal.keepsInternet && !keepsInternet && cutWorks == false
        copy(
            callMode = goal.mode,
            keepsInternet = goal.keepsInternet,
            cutWorks = if (afresh) null else cutWorks,
            stronger = stronger && !afresh,
        )
    }

    /** Asks for whatever is still missing first; [stopCalls] follows once it is there. */
    private fun startStoppingCalls(goal: Goal) {
        readAccess()
        when {
            // Missing contacts access is only pointed out on the screen; refusing it is a valid choice.
            goal.mode == CallMode.BUSY -> if (isCallerIdApp) stopCalls(goal) else explain = Explain.BUSY
            seesPhone && lacksJio(goal.mode) -> stopCalls(goal)
            goal.cutsCalls -> when {
                !seesPhone || cutter.helper.state.value != HelperState.READY -> {
                    afterSetup = goal
                    screen = Screen.HELPER
                }
                !store.now.knowsCut -> {
                    afterSetup = goal
                    explain = Explain.CUT
                }
                else -> stopCalls(goal)
            }
            seesPhone && canPress -> stopCalls(goal)
            else -> {
                afterSetup = goal
                screen = Screen.SETUP
            }
        }
    }

    private fun lacksJio(mode: CallMode): Boolean {
        lineMonitor.refresh()
        return mode == CallMode.NOT_REACHABLE && store.now.lineNames.values.none(Carriers::isJio)
    }

    private fun stopCalls(goal: Goal) {
        startsBusy = false
        if (lacksJio(goal.mode)) {
            problem = "The app does not see a Jio SIM, so there is nothing to stop."
            return
        }
        take(goal)
        store.update { copy(callsStopped = true) }
        Status.refreshCalls(this)
        goThere()
    }

    /** Has the app press whatever is needed to get the phone to where the user wants it now. */
    private fun goThere() {
        readAccess()
        lineMonitor.refresh()
        settle()
        cutter.tryAgain()
        when {
            !autopilot.isNeeded -> autopilot.stop()
            seesPhone && canPress -> autopilot.start()
            else -> {
                autopilot.stop()
                setUp()
            }
        }
    }

    override fun allowContacts() {
        startsBusy = false
        askForContacts()
    }

    private fun askForContacts() = request(askContacts, Manifest.permission.READ_CONTACTS)

    override fun becomeCallerIdApp() {
        startsBusy = false
        askForRole()
    }

    private fun askForRole() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            problem = "This phone does not let apps decline calls."
            return
        }
        askRole.launch(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
    }

    // Not reachable and switched off

    override fun setUp() {
        afterSetup = null
        screen = Screen.SETUP
    }

    private fun leaveSetup() {
        afterSetup = null
        beenToAccessibility = false
        beenToHelper = false
        screen = Screen.HOME
    }

    /** Does what the user wanted in the first place as soon as Android allows it. */
    private fun continueAfterSetup() {
        if (!seesPhone) return
        val goal = afterSetup
        when (screen) {
            Screen.SETUP -> if (!canPress && (goal != null || autopilot.isNeeded)) return
            Screen.HELPER -> if (cutter.helper.state.value != HelperState.READY) return
            else -> return
        }
        val wasHelper = screen == Screen.HELPER
        leaveSetup()
        when {
            goal == null -> goThere()
            wasHelper -> startStoppingCalls(goal)
            else -> stopCalls(goal)
        }
    }

    // Shizuku

    override fun setUpHelper() {
        afterSetup = null
        screen = Screen.HELPER
    }

    override fun allowPhone() = request(askPhone, Sims.PERMISSION)

    override fun getHelper() {
        open(Intent(Intent.ACTION_VIEW, Helper.DOWNLOAD.toUri()))
    }

    override fun openAboutPhone() {
        open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) || open(Intent(Settings.ACTION_SETTINGS))
    }

    override fun openDeveloperOptions() {
        open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) || open(Intent(Settings.ACTION_SETTINGS))
    }

    override fun openHelper() {
        beenToHelper = true
        packageManager.getLaunchIntentForPackage(Helper.PACKAGE)?.let(::open)
    }

    override fun askHelper() = cutter.helper.ask()

    // Only the calls to Jio

    override fun cutChecked(works: Boolean) = store.update { copy(cutWorks = works) }

    override fun tryStronger() {
        explain = Explain.STRONGER
    }

    override fun tryCutAgain() {
        problem = null
        cutter.tryAgain()
    }

    override fun pointsReset() {
        store.update { copy(closed = null) }
        Status.refreshCalls(this)
    }

    override fun copyReport() {
        lifecycleScope.launch { copy("${aboutPhone()}\n${withContext(Dispatchers.Default) { cutter.report() }}") }
    }

    /** The user has just allowed the app to press things, or that has come to an end. */
    private fun goOnWith(service: SimSwitchService?) {
        readAccess()
        when {
            service == null || screen != Screen.SETUP -> Unit
            autopilot.pages.value === this -> continueAfterSetup()
            // Still on Android's accessibility page. There is nothing more to do there.
            else -> service.comeBack()
        }
    }

    private fun openAccessibility() {
        beenToAccessibility = true
        // Settings pages that understand this mark the app in the list.
        val own = ComponentName(this, SimSwitchService::class.java).flattenToString()
        val page = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", own)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", own) })
        if (!open(page)) open(Intent(Settings.ACTION_SETTINGS))
    }

    /** What the user would have to press on the SIM page, or null when it takes more than that. */
    private fun byHand(state: State, lines: List<Line>): String? {
        if (state.quietPoint != QuietPoint.GONE || state.reconnect) return null
        val wish = afterSetup?.let { state.copy(callsStopped = true, callMode = it.mode, keepsInternet = it.keepsInternet) }
            ?: state
        val off = Plan.wantedOff(wish, lines.filter { it.on }.map { it.slot })
        val names = lines.filter { it.slot in off.ifEmpty { Plan.wantedOn(wish) } }.map { it.name }.inWords()
        return if (names.isEmpty()) null else "switch $names ${if (off.isEmpty()) "on" else "off"}"
    }

    /** Without the permission. The app only keeps an eye on the SIMs then. */
    private fun doByHand() {
        val goal = afterSetup
        leaveSetup()
        if (goal != null) {
            take(goal)
            store.update { copy(callsStopped = true) }
        }
        autopilot.leaveToUser()
        Status.refreshCalls(this)
        openSimPage()
    }

    override fun tryAgain() {
        problem = null
        goThere()
    }

    override fun openSimPage() {
        val page = Intent(Settings.ACTION_MANAGE_ALL_SIM_PROFILES_SETTINGS)
        open(Intent(page).setPackage(SAMSUNG_SIM_PAGE)) || open(page) ||
            open(Intent(Settings.ACTION_WIRELESS_SETTINGS)) || open(Intent(Settings.ACTION_SETTINGS))
    }

    override fun openAccessPoints() {
        val jio = lineMonitor.sims.jio()
        openAccessPoints(jio?.simSlotIndex ?: 0, jio?.subscriptionId ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID)
    }

    override fun openAccessPoints(slot: Int, subscription: Int) {
        // Android's own page goes by the first of these. Samsung does not say what its page goes by.
        val page = Intent(Settings.ACTION_APN_SETTINGS)
            .putExtra("sub_id", subscription)
            .putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, subscription)
            .putExtra("subscription", subscription)
            .putExtra("simSlot", slot)
        open(Intent(page).setPackage(SAMSUNG_SIM_PAGE)) || open(page) ||
            open(Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)) || open(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }

    private fun open(page: Intent): Boolean = try {
        startActivity(page)
        true
    } catch (_: ActivityNotFoundException) {
        false // Not on this phone.
    } catch (_: SecurityException) {
        false // There, but closed to other apps.
    }

    /** What the page looked like that the app got stuck on, for whoever repairs the app. */
    override fun copyDetails() {
        val trouble = (autopilot.status.value as? Autopilot.Status.Stuck)?.trouble ?: return
        val state = store.now
        copy(
            "${aboutPhone()}\n${state.callMode}, stopped ${state.callsStopped}, point ${state.quietPoint}, reconnect ${state.reconnect}, " +
            "SIMs ${state.lineNames}, off ${state.simsOff}, data ${lineMonitor.sims.dataSlot()}\n" +
            "${trouble.why} ${trouble.at}, slot ${trouble.slot}\n${trouble.page}",
        )
    }

    private fun aboutPhone() = "Sanjoy ingti sleep ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), " +
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}"

    private fun copy(text: String) =
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Details", text))

    /** Android leaves pressing call to the user, as a protection against call forwarding scams. */
    override fun dialEndOfDivert(name: String) {
        val code = if (Carriers.isJio(name)) "*402" else "##21#"
        open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", code, null)))
    }

    override fun forgetOldDiverts() = store.update { copy(oldDiverts = emptySet()) }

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
        askedAt = SystemClock.elapsedRealtime()
        launcher.launch(arrayOf(*permissions))
    }

    /**
     * After two refusals Android stops showing the question and answers no by itself, faster than
     * anyone could tap. The only way left is the app's settings page.
     */
    private fun refusedByItself(): Boolean = SystemClock.elapsedRealtime() - askedAt < 500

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

            Explain.CUT -> "Before the calls are cut" to
                "While this is on, you can't make calls with Jio. Emergency calls like 112 may fail too, and SMS and " +
                "one-time passwords may come late.\n\nWhen you let calls in again, all of that works as before."

            Explain.STRONGER -> "The stronger way" to
                "The app takes the phone's service for calls away from Android until you let calls in again or " +
                "restart the phone. Emergency calls won't work meanwhile.\n\nOn one Galaxy this worked. Another one " +
                "restarted by itself. If yours does that too, everything is as before afterwards, and the app won't " +
                "try it again."

            null -> return
        }
        AlertDialog(
            onDismissRequest = ::forgetExplanation,
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            title = { Text(title, style = Type.title) },
            text = { Text(text, style = Type.body) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val asked = explain
                        explain = null
                        goOnAfter(asked)
                    },
                    modifier = Modifier.testTag("explain_continue"),
                ) { Text("Continue", style = Type.strong) }
            },
            dismissButton = {
                TextButton(onClick = ::forgetExplanation) { Text("Not now", style = Type.strong) }
            },
            containerColor = LocalPalette.current.raised,
            titleContentColor = LocalPalette.current.text,
            textContentColor = LocalPalette.current.quiet,
        )
    }

    private fun forgetExplanation() {
        explain = null
        afterSetup = null
    }

    private fun goOnAfter(explained: Explain?) {
        when (explained) {
            Explain.VPN -> requestVpn()
            Explain.BUSY -> {
                startsBusy = true
                askForRole()
            }
            Explain.CUT -> {
                val goal = afterSetup ?: return
                afterSetup = null
                store.update { copy(knowsCut = true) }
                startStoppingCalls(goal)
            }
            Explain.STRONGER -> {
                store.update { copy(stronger = true, cutWorks = null) }
                cutter.tryAgain()
            }
            null -> Unit
        }
    }

    private fun requestVpn() {
        val question = VpnService.prepare(this)
        if (question == null) cutApps() else askVpn.launch(question)
    }

    companion object {
        /** Opens the app and lets calls in again. */
        const val LET_CALLS_IN = "com.sanjoyingti.sleep.LET_CALLS_IN"

        /** The app that holds the SIM page on Galaxy phones, and maybe the one for access points. */
        private const val SAMSUNG_SIM_PAGE = "com.samsung.android.app.telephonyui"
    }
}
