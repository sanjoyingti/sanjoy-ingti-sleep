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
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.content.ContextCompat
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

private enum class Screen { HOME, APPS, SETUP }

/** Shown before Android asks something, so the question makes sense when it comes. */
private enum class Explain { VPN, BUSY }

private class Installed(val apps: List<InstalledApp>, val defaultAllowed: Set<String>)

class MainActivity : ComponentActivity(), HomeActions, Pages {

    private val lineMonitor by lazy { LineMonitor(this) }
    private val catalog by lazy { AppCatalog(this) }

    private var isCallerIdApp by mutableStateOf(false)
    private var seesContacts by mutableStateOf(false)
    private var seesPhone by mutableStateOf(false)

    /** Accessibility is switched on for this app, so it can press things now. It switches that off when it is done. */
    private var canPress by mutableStateOf(false)
    private var hasShortcut by mutableStateOf(false)
    private var beenToAccessibility by mutableStateOf(false)
    private var hasSecondProfile by mutableStateOf(false)
    private var problem by mutableStateOf<String?>(null)

    private var screen by mutableStateOf(Screen.HOME)
    private var explain by mutableStateOf<Explain?>(null)

    /** The page that asks for permissions was opened by the switch, so calls are stopped like this after it. */
    private var afterSetup by mutableStateOf<CallMode?>(null)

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
            startsBusy -> stopCalls(CallMode.BUSY)
        }
    }

    private val askContacts = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        readAccess()
        if (!seesContacts && refusedByItself()) openAppSettings()
        if (startsBusy) stopCalls(CallMode.BUSY)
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
            startsBusy = it.getBoolean("startsBusy")
            beenToAccessibility = it.getBoolean("beenToAccessibility")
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

        setContent { Content() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("screen", screen.ordinal)
        outState.putInt("afterSetup", afterSetup?.ordinal ?: -1)
        outState.putBoolean("startsBusy", startsBusy)
        outState.putBoolean("beenToAccessibility", beenToAccessibility)
    }

    override fun onStart() {
        super.onStart()
        lineMonitor.start()
        CutoffService.resume(this)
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

        val ui = describe(state, wallUp, lines, work, summary).copy(
            internetOver = lines.firstOrNull { it.slot == internet }?.name,
            lacksInternet = lacksInternet,
        )
        val atWork = work is Autopilot.Status.Working
        LaunchedEffect(atWork, lines, state.simsOff) { if (!atWork) settle(lines) }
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
                        mode = afterSetup ?: state.callMode.takeIf { state.callsStopped },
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
                }
                Explanation()
            }
            BackHandler(enabled = screen != Screen.HOME) {
                if (screen == Screen.SETUP) leaveSetup() else screen = Screen.HOME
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
    ): HomeUi {
        val comingBack = Plan.isComingBack(state)
        val others = lines.filter { it.on && !Carriers.isJio(it.name) }.map { it.name }
        val steps = Steps.of(state, lines, underWay = work is Autopilot.Status.Working)
        val done = steps.isNotEmpty() && steps.all { it.done }
        val callsNow = when {
            state.wantsSimsOff && done -> CallsNow.STOPPED
            // Until the app is through, and whatever still gets in then, is declined if the app is able to.
            state.callsStopped && isCallerIdApp && seesContacts -> CallsNow.STOPPED
            state.wantsJioOff && done -> if (others.isEmpty()) CallsNow.STOPPED else CallsNow.OTHERS_RING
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
            oldPoint = state.oldPoint,
            oldDiverts = state.oldDiverts.map { state.lineNames[it] ?: "SIM ${it + 1}" },
            problem = problem,
        )
    }

    /** Forgets the SIMs the app had switched off when the user has switched them on by hand. */
    private fun settle(lines: List<Line>) {
        val back = Plan.wantedOn(store.now)
        if (lines.isEmpty() || back.isEmpty() || lines.any { it.slot in back && !it.on }) return
        store.update { copy(simsOff = simsOff - back.toSet()) }
        Status.refreshCalls(this)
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
        if (ui.callsOn && ui.callsNow in setOf(CallsNow.STOPPED, CallsNow.OTHERS_RING)) offerReminders()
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
            Status.refreshCalls(this)
            goThere()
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
        readAccess()
        when {
            // Missing contacts access is only pointed out on the screen; refusing it is a valid choice.
            mode == CallMode.BUSY -> if (isCallerIdApp) stopCalls(mode) else explain = Explain.BUSY
            seesPhone && (canPress || lacksJio(mode)) -> stopCalls(mode)
            else -> {
                afterSetup = mode
                screen = Screen.SETUP
            }
        }
    }

    private fun lacksJio(mode: CallMode): Boolean {
        lineMonitor.refresh()
        return mode == CallMode.NOT_REACHABLE && store.now.lineNames.values.none(Carriers::isJio)
    }

    private fun stopCalls(mode: CallMode) {
        startsBusy = false
        if (lacksJio(mode)) {
            problem = "The app does not see a Jio SIM, so there is nothing to switch off."
            return
        }
        store.update { copy(callsStopped = true, callMode = mode) }
        Status.refreshCalls(this)
        goThere()
    }

    /** Has the app press whatever is needed to get the phone to where the user wants it now. */
    private fun goThere() {
        readAccess()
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
        screen = Screen.HOME
    }

    /** Does what the user wanted in the first place as soon as Android allows it. */
    private fun continueAfterSetup() {
        if (screen != Screen.SETUP || !seesPhone) return
        val mode = afterSetup
        if (!canPress && (mode != null || autopilot.isNeeded)) return
        leaveSetup()
        if (mode != null) stopCalls(mode) else goThere()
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
        val wish = afterSetup?.let { state.copy(callsStopped = true, callMode = it) } ?: state
        val off = Plan.wantedOff(wish, lines.filter { it.on }.map { it.slot })
        val names = lines.filter { it.slot in off.ifEmpty { Plan.wantedOn(wish) } }.map { it.name }.inWords()
        return if (names.isEmpty()) null else "switch $names ${if (off.isEmpty()) "on" else "off"}"
    }

    /** Without the permission. The app only keeps an eye on the SIMs then. */
    private fun doByHand() {
        val mode = afterSetup
        leaveSetup()
        if (mode != null) store.update { copy(callsStopped = true, callMode = mode) }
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
        val text = "Sanjoy ingti sleep ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), " +
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}\n" +
            "${state.callMode}, stopped ${state.callsStopped}, point ${state.quietPoint}, reconnect ${state.reconnect}, " +
            "SIMs ${state.lineNames}, off ${state.simsOff}, data ${lineMonitor.sims.dataSlot()}\n" +
            "${trouble.why} ${trouble.at}, slot ${trouble.slot}\n${trouble.page}"
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Details", text))
    }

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
                        if (asked == Explain.VPN) {
                            requestVpn()
                        } else {
                            startsBusy = true
                            askForRole()
                        }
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

    companion object {
        /** Opens the app and lets calls in again. */
        const val LET_CALLS_IN = "com.sanjoyingti.sleep.LET_CALLS_IN"

        /** The app that holds the SIM page on Galaxy phones, and maybe the one for access points. */
        private const val SAMSUNG_SIM_PAGE = "com.samsung.android.app.telephonyui"
    }
}
