package com.sanjoyingti.sleep.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sanjoyingti.sleep.CallMode

/**
 * What the app needs before it can go on: phone access once, Wi-Fi when it has to set itself up, and
 * accessibility each time it presses something, because it gives that back when it is done. The page closes by
 * itself when everything is there.
 */
@Composable
fun SetupScreen(
    /** What callers are to hear, or null when calls are to come in again. */
    mode: CallMode?,
    seesPhone: Boolean,
    /** The app has to set itself up in the phone's developer options, which takes Wi-Fi. */
    setsUpHelper: Boolean,
    hasWifi: Boolean,
    canPress: Boolean,
    /** Holding both volume buttons switches accessibility on for this app. */
    hasShortcut: Boolean,
    /** The user has been to the accessibility page and came back without switching it on. */
    cameBackWithout: Boolean,
    /** What to press on the phone's SIM page to do without the permission, or null when that is not enough. */
    byHand: String?,
    onAllowPhone: () -> Unit,
    onOpenWifi: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onByHand: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalPalette.current
    // These stay on the page with a tick for those who have just seen to them. Later on they are not mentioned any more.
    val asksForPhone = remember { !seesPhone }
    val asksForWifi = remember { setsUpHelper && !hasWifi } || setsUpHelper && !hasWifi
    val steps = 1 + listOf(asksForPhone, asksForWifi).count { it }
    Column(
        Modifier
            .fillMaxSize()
            .background(palette.ground)
            .statusBarsPadding(),
    ) {
        ScreenTitle(mode?.inWords() ?: "Let calls in again", onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            if (asksForPhone) {
                StepRow(
                    1,
                    title = "Phone access",
                    detail = if (seesPhone) null else "So the app sees which SIMs are on. Android asks for this once.",
                    done = seesPhone,
                ) { MainButton("Allow phone access", "allow_phone", onClick = onAllowPhone) }
            }
            // One thing at a time: what comes first has to be done first.
            if (asksForWifi) {
                StepRow(
                    steps - 1,
                    title = "Wi-Fi",
                    detail = if (hasWifi) null else "The app only needs it to set itself up. Later it works without.",
                    done = hasWifi,
                ) { if (seesPhone) MainButton("Open Wi-Fi settings", "open_wifi", onClick = onOpenWifi) }
            }
            if (steps > 1) {
                StepRow(steps, LET_IT_PRESS, detail = null, done = canPress) {
                    if (seesPhone && (hasWifi || !asksForWifi)) {
                        Column { Accessibility(setsUpHelper, hasShortcut, onOpenAccessibility) }
                    }
                }
            } else {
                Text(
                    LET_IT_PRESS,
                    Modifier
                        .padding(top = 12.dp)
                        .semantics { heading() },
                    style = Type.title,
                    color = palette.text,
                )
                Accessibility(setsUpHelper, hasShortcut, onOpenAccessibility)
            }

            if (cameBackWithout && !canPress) {
                Warning(
                    "Did Android say \"Restricted setting\"? It does that once with apps from outside the Play " +
                        "Store. Open App info, tap the three dots at the top right and then Allow restricted " +
                        "settings. After that, open accessibility again.",
                    "Open App info",
                    "open_app_info",
                    onOpenAppInfo,
                )
            }
            if (setsUpHelper) WhatStays()
            if (byHand != null) {
                Heading("Or do it yourself")
                Quiet("No permission is needed for that. On the phone's SIM page, $byHand, then come back here.")
                LinkButton("Open SIM page", "by_hand", onByHand)
            }
            Spacer(
                Modifier
                    .navigationBarsPadding()
                    .height(28.dp),
            )
        }
    }
}

private const val LET_IT_PRESS = "Let the app press for you"

@Composable
private fun Accessibility(setsUpHelper: Boolean, hasShortcut: Boolean, onOpen: () -> Unit) {
    Quiet(
        if (setsUpHelper) {
            "The app then sets itself up in the phone's developer options and cuts the calls. This takes about a " +
                "minute, and only the first time. If the phone asks for your PIN, enter it."
        } else {
            "The app does the rest by itself in less than a minute."
        },
        Modifier.padding(top = 6.dp),
    )
    if (hasShortcut) {
        Text(
            "Hold both volume buttons for 3 seconds.",
            Modifier.padding(top = 20.dp),
            style = Type.title,
            color = LocalPalette.current.text,
        )
        LinkButton("Or open accessibility", "open_accessibility", onOpen)
        GivesBack(asksAgain = !setsUpHelper)
        return
    }
    MainButton("Open accessibility", "open_accessibility", Modifier.padding(top = 16.dp), onClick = onOpen)
    Quiet(
        "Tap Installed apps, then Sanjoy ingti sleep, and switch it on. The app then comes back and carries on.",
        Modifier.padding(top = 8.dp),
    )
    GivesBack(asksAgain = !setsUpHelper)
    // With the helper, this was the only time.
    if (setsUpHelper) return
    Heading("Quicker next time")
    Quiet(
        "In the phone's settings, go to Accessibility, Accessibility shortcuts, Volume up and down buttons and choose " +
            "Sanjoy ingti sleep. After that, you only hold both volume buttons here.",
    )
}

@Composable
private fun GivesBack(asksAgain: Boolean) = Quiet(
    "The app gives the accessibility permission back when it's done, because Google Pay and other payment apps don't " +
        "work while it's on." + if (asksAgain) " That's why it asks every time." else "",
    Modifier.padding(top = 10.dp),
)

/** What the setup changes on the phone for good. */
@Composable
private fun WhatStays() {
    Heading("What this changes on your phone")
    Quiet(
        "Developer options and USB debugging are switched on and stay on, and a small helper of the app keeps running. " +
            "The phone remembers this app and your Wi-Fi for wireless debugging. A computer still can't get in unless " +
            "you allow it on the phone.",
    )
    Quiet(
        "While developer options are on, UPI in Samsung Wallet and some bank apps don't work. You can switch them off " +
            "when you need such an app. Calls stay cut then, and the app switches them on again when it needs them.",
        Modifier.padding(top = 10.dp),
    )
}

@Composable
private fun Heading(text: String) = Text(
    text,
    Modifier
        .padding(top = 24.dp, bottom = 2.dp)
        .semantics { heading() },
    style = Type.strong,
    color = LocalPalette.current.text,
)
