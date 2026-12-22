package com.sanjoyingti.sleep.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.sanjoyingti.sleep.R
import com.sanjoyingti.sleep.apps.CutRules
import com.sanjoyingti.sleep.apps.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * @param apps every app with an icon, or null while they are being read
 * @param allowed packages that keep internet
 */
@Composable
fun AppsScreen(
    apps: List<InstalledApp>?,
    allowed: Set<String>,
    onBack: () -> Unit,
    onToggle: (pkg: String, keep: Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    var search by rememberSaveable { mutableStateOf("") }

    // Apps that keep internet come first. The order is fixed when the screen opens, so a row does
    // not jump away from under the finger that just switched it.
    val order = remember(apps) { apps?.sortedBy { it.pkg !in allowed }.orEmpty() }
    val shown = order.filter { it.label.contains(search.trim(), ignoreCase = true) }

    Column(
        Modifier
            .fillMaxSize()
            .background(palette.ground)
            .statusBarsPadding()
            .imePadding(),
    ) {
        ScreenTitle("Apps that keep internet", onBack)
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .testTag("search"),
            placeholder = { Text("Search apps") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            trailingIcon = {
                if (search.isNotEmpty()) {
                    IconButton(onClick = { search = "" }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        LazyColumn(
            Modifier.testTag("app_list"),
            contentPadding = PaddingValues(
                bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
        ) {
            if (search.isBlank()) {
                item {
                    Quiet(
                        "Apps that are switched on here keep internet. All others go offline while " +
                            "Cut off apps is on.",
                        Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 8.dp),
                    )
                }
            }
            items(shown, key = { it.pkg }) { app ->
                AppRow(app.pkg, app.label, null, app.pkg in allowed) { onToggle(app.pkg, it) }
            }
            if (shown.isEmpty() && apps != null) {
                item {
                    Quiet(
                        "No app on this phone matches \"${search.trim()}\".",
                        Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
            if (search.isBlank() && apps != null) {
                item {
                    Divide()
                    AppRow(
                        CutRules.PLAY_SERVICES,
                        "Google Play services",
                        "YouTube, Gmail, Maps and the Play Store may need this one too. It also " +
                            "delivers alerts for other apps.",
                        CutRules.PLAY_SERVICES in allowed,
                    ) { onToggle(CutRules.PLAY_SERVICES, it) }
                }
            }
        }
    }
}

@Composable
fun ScreenTitle(title: String, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 24.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("back")) {
            Icon(painterResource(R.drawable.ic_back), contentDescription = "Back", tint = palette.text)
        }
        Spacer(Modifier.width(4.dp))
        Text(title, style = Type.title, color = palette.text)
    }
}

@Composable
private fun AppRow(
    pkg: String,
    label: String,
    note: String?,
    keep: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("app_$pkg")
            .toggleable(value = keep, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.strong, color = palette.text)
            if (note != null) Text(note, style = Type.small, color = palette.quiet)
        }
        Spacer(Modifier.width(16.dp))
        SleepSwitch(keep)
    }
}

@Composable
private fun AppIcon(pkg: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(pkg).toBitmap(112, 112).asImageBitmap()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
    Box(Modifier.size(40.dp)) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}
