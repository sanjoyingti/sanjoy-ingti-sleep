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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sanjoyingti.sleep.CallMode

/** What Android asks for once, so the app can do by itself what callers are to hear. */
@Composable
fun SetupScreen(
    mode: CallMode,
    seesPhone: Boolean,
    canPress: Boolean,
    /** The user has been to the accessibility page and came back without switching it on. */
    cameBackWithout: Boolean,
    onAllowPhone: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        Modifier
            .fillMaxSize()
            .background(palette.ground)
            .statusBarsPadding(),
    ) {
        ScreenTitle(if (mode == CallMode.BUSY) "Set up" else "Set up \"${mode.inWords()}\"", onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            Quiet("Android asks for this once. After that, one tap on the switch is enough.", Modifier.padding(top = 8.dp))

            StepRow(
                1,
                title = "Phone access",
                detail = if (seesPhone) null else "So the app sees which SIMs are on.",
                done = seesPhone,
            ) { MainButton("Allow phone access", "allow_phone", onClick = onAllowPhone) }

            StepRow(
                2,
                title = "Accessibility",
                detail = if (canPress) null
                else "The app needs this to press things on the phone's settings pages for you. Tap Installed " +
                    "apps, then Sanjoy ingti sleep, and switch it on. The app uses it for nothing else, and it " +
                    "has no internet access.",
                done = canPress,
            ) {
                // One thing at a time: the first step comes first.
                MainButton("Open accessibility", "open_accessibility", enabled = seesPhone, onClick = onOpenAccessibility)
            }

            if (cameBackWithout && !canPress) {
                Warning(
                    "Did Android say \"Restricted setting\"? It does that once with apps from outside the Play " +
                        "Store. Open App info, tap the three dots at the top right and then Allow restricted " +
                        "settings. After that, do step 2 again.",
                    "Open App info",
                    "open_app_info",
                    onOpenAppInfo,
                )
            }

            if (seesPhone && canPress) {
                Quiet("Everything is ready.", Modifier.padding(top = 20.dp))
                MainButton("Done", "setup_done", Modifier.padding(top = 10.dp), onClick = onBack)
            }
            Spacer(
                Modifier
                    .navigationBarsPadding()
                    .height(28.dp),
            )
        }
    }
}
