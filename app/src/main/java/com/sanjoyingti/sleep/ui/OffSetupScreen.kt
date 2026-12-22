package com.sanjoyingti.sleep.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sanjoyingti.sleep.OffPlan
import com.sanjoyingti.sleep.calls.Line
import com.sanjoyingti.sleep.calls.PhoneNumbers

/** Stands for "leave both SIMs on and pass calls to some other number". */
private const val NO_SLOT = -1

@Composable
fun OffSetupScreen(
    hasAccess: Boolean,
    lines: List<Line>,
    plan: OffPlan?,
    indian: Boolean,
    numberOf: (Line) -> String?,
    onAllowPhone: () -> Unit,
    onBack: () -> Unit,
    onSave: (OffPlan) -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        Modifier
            .fillMaxSize()
            .background(palette.ground)
            .statusBarsPadding()
            .imePadding(),
    ) {
        ScreenTitle("Set up \"Switched off\"", onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            when {
                !hasAccess -> {
                    Quiet(
                        "The app has to see which SIMs are in the phone and dial the network's call " +
                            "forwarding code for you. Android calls this phone access.",
                        Modifier.padding(top = 8.dp),
                    )
                    MainButton(
                        "Allow phone access",
                        "allow_phone",
                        Modifier.padding(top = 10.dp),
                        onClick = onAllowPhone,
                    )
                }

                lines.isEmpty() -> Quiet(
                    "No SIM is on right now. Turn on your SIMs, then open this page again.",
                    Modifier.padding(top = 8.dp),
                )

                else -> Choices(lines, plan, indian, numberOf, onSave)
            }
            Spacer(
                Modifier
                    .navigationBarsPadding()
                    .height(28.dp),
            )
        }
    }
}

@Composable
private fun Choices(
    lines: List<Line>,
    plan: OffPlan?,
    indian: Boolean,
    numberOf: (Line) -> String?,
    onSave: (OffPlan) -> Unit,
) {
    val palette = LocalPalette.current
    val two = lines.size >= 2

    // Airtel's divert codes are the standard ones, so by default Jio is the SIM that goes off.
    val suggested = when {
        !two -> NO_SLOT
        else -> (lines.firstOrNull { it.jio } ?: lines.last()).slot
    }
    var offSlot by rememberSaveable {
        mutableIntStateOf(if (plan == null) suggested else plan.offSlot?.takeIf { two } ?: NO_SLOT)
    }
    val offLine = lines.firstOrNull { it.slot == offSlot }

    // One field per choice, so switching between them never mixes up the numbers.
    var typed by rememberSaveable { mutableStateOf(emptyMap<Int, String>()) }
    val start = remember(offSlot) {
        plan?.target?.takeIf { (plan.offSlot ?: NO_SLOT) == offSlot }
            ?: offLine?.let(numberOf)
            ?: ""
    }
    val number = typed[offSlot] ?: start
    val clean = PhoneNumbers.clean(number, indian)

    if (two) {
        Text(
            "Which SIM should be turned off?",
            Modifier
                .padding(top = 8.dp, bottom = 4.dp)
                .semantics { heading() },
            style = Type.strong,
            color = palette.text,
        )
        Column(Modifier.selectableGroup()) {
            for (line in lines) {
                val other = lines.first { it.slot != line.slot }
                Option(
                    title = line.name,
                    detail = "${other.name} stays on for SMS and passes its calls to ${line.name}. " +
                        "Callers to both hear that the phone is switched off.",
                    selected = offSlot == line.slot,
                    tag = "off_${line.slot}",
                ) { offSlot = line.slot }
            }
            Option(
                title = "Neither",
                detail = "Both pass their calls to another number that is always switched off, such " +
                    "as an old SIM of yours.",
                selected = offSlot == NO_SLOT,
                tag = "off_neither",
            ) { offSlot = NO_SLOT }
        }
    } else {
        Quiet(
            "Calls are passed on to another number that is always switched off, so callers hear " +
                "that message. Use a number that belongs to you, such as an old SIM.",
            Modifier.padding(top = 8.dp),
        )
    }

    Text(
        if (offLine != null) "Your ${offLine.name} number" else "The number that is switched off",
        Modifier.padding(top = 20.dp, bottom = 6.dp),
        style = Type.strong,
        color = palette.text,
    )
    OutlinedTextField(
        value = number,
        onValueChange = { typed = typed + (offSlot to it) },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("number"),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        supportingText = {
            Text(
                when {
                    clean != null -> "Calls will go to ${PhoneNumbers.pretty(clean)}. Check every digit."
                    number.isBlank() || !indian -> "Calls go to this number, so check every digit."
                    else -> "This has to be a 10-digit mobile number."
                },
                style = Type.small,
            )
        },
    )
    MainButton("Save", "save_plan", Modifier.padding(top = 10.dp), enabled = clean != null) {
        if (clean != null) onSave(OffPlan(offSlot.takeIf { it != NO_SLOT }, clean))
    }
}

@Composable
private fun Option(
    title: String,
    detail: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong, color = palette.text)
            Quiet(detail)
        }
    }
}
