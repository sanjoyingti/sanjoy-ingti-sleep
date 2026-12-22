package com.sanjoyingti.sleep.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sanjoyingti.sleep.R

/** A title with a switch. The whole row can be tapped. */
@Composable
fun SwitchRow(title: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 24.dp)
            .heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier
                .weight(1f)
                .semantics { heading() },
            style = Type.title,
            color = palette.text,
        )
        Spacer(Modifier.width(16.dp))
        SleepSwitch(on)
    }
}

/** Only the picture of a switch; the row around it handles the tap. */
@Composable
fun SleepSwitch(on: Boolean) {
    val palette = LocalPalette.current
    Switch(
        checked = on,
        onCheckedChange = null,
        colors = SwitchDefaults.colors(
            checkedThumbColor = palette.onAccent,
            checkedTrackColor = palette.accent,
            uncheckedThumbColor = palette.quiet,
            uncheckedTrackColor = palette.raised,
            uncheckedBorderColor = palette.quiet,
        ),
    )
}

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = Type.body, color = LocalPalette.current.quiet)
}

/** Something is not working as the user expects, with the button that fixes it. */
@Composable
fun Warning(text: String, action: String? = null, tag: String = "", onAction: () -> Unit = {}) {
    val palette = LocalPalette.current
    Column(Modifier.padding(top = 10.dp)) {
        Text(text, style = Type.body, color = palette.warn)
        if (action != null) LinkButton(action, tag, onAction)
    }
}

@Composable
fun LinkButton(text: String, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.testTag(tag),
        // Lines the label up with the text above it instead of the button's own edge.
        contentPadding = PaddingValues(vertical = 10.dp),
    ) {
        Text(text, style = Type.strong, color = LocalPalette.current.accent)
    }
}

@Composable
fun Divide() {
    HorizontalDivider(
        Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
        color = LocalPalette.current.line,
    )
}

/** A numbered line. The number turns into a tick when the phone reports it done. */
@Composable
fun StepRow(
    number: Int,
    title: String,
    detail: String?,
    done: Boolean,
    underWay: Boolean = false,
    actions: (@Composable () -> Unit)? = null,
) {
    val palette = LocalPalette.current
    Row(Modifier.padding(top = 14.dp)) {
        Box(
            Modifier
                .size(28.dp)
                .then(
                    when {
                        done -> Modifier.background(palette.accent, CircleShape)
                        underWay -> Modifier
                        else -> Modifier.border(1.5.dp, palette.quiet, CircleShape)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (done) {
                Icon(
                    painterResource(R.drawable.ic_check),
                    contentDescription = "Done",
                    tint = palette.onAccent,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                if (underWay) CircularProgressIndicator(Modifier.size(28.dp), palette.accent, 2.5.dp, palette.line)
                Text("$number", style = Type.small, color = palette.text)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(top = 2.dp),
        ) {
            Text(title, style = Type.strong, color = palette.text)
            if (detail != null) Quiet(detail, Modifier.padding(top = 2.dp))
            if (!done && actions != null) Actions(actions)
        }
    }
}

/** Buttons next to each other, or below each other when the text is large. */
@Composable
fun Actions(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun MainButton(
    text: String,
    tag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.testTag(tag)) {
        Text(text, style = Type.strong)
    }
}
