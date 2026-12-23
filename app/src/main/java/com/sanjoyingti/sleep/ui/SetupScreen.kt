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
 * What Android wants the user to allow before the app can go on: phone access once, and accessibility each
 * time, because the app gives that back when it is done. It closes by itself when everything is there.
 */
@Composable
fun SetupScreen(
    /** What callers are to hear, or null when calls are to come in again. */
    mode: CallMode?,
    seesPhone: Boolean,
    canPress: Boolean,
    /** Holding both volume buttons switches accessibility on for this app. */
    hasShortcut: Boolean,
    /** The user has been to the accessibility page and came back without switching it on. */
    cameBackWithout: Boolean,
    /** What to press on the phone's SIM page to do without the permission, or null when that is not enough. */
    byHand: String?,
    onAllowPhone: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onByHand: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalPalette.current
    // It stays on the page with a tick for those who have just allowed it. Later on it is not mentioned any more.
    val asksForPhone = remember { !seesPhone }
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

                StepRow(2, LET_IT_PRESS, detail = null, done = canPress) {
                    // One thing at a time: the first step comes first.
                    if (seesPhone) Column { Accessibility(hasShortcut, onOpenAccessibility) }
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
                Accessibility(hasShortcut, onOpenAccessibility)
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
private fun Accessibility(hasShortcut: Boolean, onOpen: () -> Unit) {
    Quiet(
        "The app does the rest by itself in less than a minute. It needs the accessibility permission for that, and " +
            "gives it back when it's done, because Google Pay and other payment apps don't work while it's on. " +
            "That's why it asks every time.",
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
        return
    }
    MainButton("Open accessibility", "open_accessibility", Modifier.padding(top = 16.dp), onClick = onOpen)
    Quiet(
        "Tap Installed apps, then Sanjoy ingti sleep, and switch it on. The app then comes back and carries on.",
        Modifier.padding(top = 8.dp),
    )
    Heading("Quicker next time")
    Quiet(
        "In the phone's settings, go to Accessibility, Accessibility shortcuts, Volume up and down buttons and choose " +
            "Sanjoy ingti sleep. After that, you only hold both volume buttons here.",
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
