package tech.opena.sanscroll.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.AppSettings
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.res.*

private const val PROJECT = "https://github.com/fjenn/shortless"

/** Your apps, sign out and licences. */
@Composable
fun SettingsScreen(
    all: List<Platform>,
    settings: AppSettings,
    onBack: () -> Unit,
    onFilters: (Platform) -> Unit,
    version: String,
    onLicenses: () -> Unit,
    onPrivacy: () -> Unit,
    onWebsite: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    val shown = settings.shownPlatforms(all)
    Page(stringResource(Res.string.settings), onBack) {
        Eyebrow(stringResource(Res.string.settings_your_apps), top = 8.dp)
        Group {
            (shown + (all - shown.toSet())).forEach { platform ->
                key(platform.id) {
                    AnimatedVisibility(
                        platform in shown,
                        exit = slideOutHorizontally { -it } + shrinkVertically(),
                    ) {
                        AppRow(
                            platform,
                            divider = platform != shown.lastOrNull(),
                            // Keep at least one app on the home screen.
                            removable = shown.size > 1,
                            onOpen = { onFilters(platform) },
                            onRemove = { settings.setShown(false, platform) },
                        )
                    }
                }
            }
        }
        Footer(stringResource(Res.string.settings_your_apps_note))

        val more = all - shown.toSet()
        if (more.isNotEmpty()) {
            Eyebrow(stringResource(Res.string.settings_more_apps))
            Group {
                more.forEachIndexed { index, platform ->
                    if (index > 0) RowDivider(start = 64.dp)
                    AddRow(platform) { settings.add(platform, all) }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Group {
            Text(
                stringResource(Res.string.sign_out_all),
                Modifier.clickable(role = Role.Button) { confirmSignOut = true }.fillMaxWidth().heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                style = Theme.text(16.sp),
                color = Theme.colors.danger,
            )
        }
        Footer(stringResource(Res.string.sign_out_note))

        Eyebrow(stringResource(Res.string.settings_about))
        Group {
            LinkRow(stringResource(Res.string.report_problem), { onWebsite("$PROJECT/issues") })
            RowDivider(start = 16.dp)
            LinkRow(stringResource(Res.string.privacy), onPrivacy)
            RowDivider(start = 16.dp)
            LinkRow(stringResource(Res.string.licenses), onLicenses)
        }
        Spacer(Modifier.height(24.dp))
        Group {
            Row(
                Modifier.toggleable(settings.countUse, role = Role.Switch, onValueChange = settings::allowCount)
                    .fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(Res.string.count_use), Modifier.weight(1f).padding(end = 12.dp), style = Theme.text(16.sp), color = Theme.colors.ink)
                Toggle(settings.countUse)
            }
        }
        Footer(stringResource(Res.string.count_use_note))
        Footer(stringResource(Res.string.version, version))
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = Theme.colors.surface,
            title = { Text(stringResource(Res.string.sign_out_confirm), style = MaterialTheme.typography.titleLarge) },
            text = { Text(stringResource(Res.string.sign_out_note), color = Theme.colors.muted) },
            confirmButton = {
                TextButton({ confirmSignOut = false; onSignOut() }) {
                    Text(stringResource(Res.string.sign_out), color = Theme.colors.danger)
                }
            },
            dismissButton = {
                TextButton({ confirmSignOut = false }) { Text(stringResource(Res.string.action_cancel), color = Theme.colors.ink) }
            },
        )
    }
}

/** An app that isn't on the home screen; the whole row adds it. */
@Composable
private fun AddRow(platform: Platform, onAdd: () -> Unit) {
    val add = stringResource(Res.string.add_app, platform.name)
    Row(
        Modifier.clickable(role = Role.Button, onClick = onAdd).semantics(mergeDescendants = true) { contentDescription = add }
            .fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlatformIcon(platform, 34.dp)
        Text(platform.name, Modifier.weight(1f).padding(start = 14.dp).clearAndSetSemantics {}, style = Theme.text(16.sp), color = Theme.colors.ink)
        Icon(painterResource(Res.drawable.ic_add), null, tint = Theme.colors.ink)
    }
}

@Composable
private fun AppRow(platform: Platform, divider: Boolean, removable: Boolean, onOpen: () -> Unit, onRemove: () -> Unit) {
    val swipe = rememberSwipeToDismissBoxState()
    val remove = stringResource(Res.string.remove)
    SwipeToDismissBox(
        state = swipe,
        enableDismissFromStartToEnd = false,
        gesturesEnabled = removable,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onRemove() },
        backgroundContent = {
            if (swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                Box(Modifier.fillMaxSize().background(Theme.colors.danger).padding(horizontal = 20.dp), Alignment.CenterEnd) {
                    Text(remove, style = Theme.text(15.sp, medium = true), color = Theme.colors.background)
                }
            }
        },
    ) {
        Column(Modifier.background(Theme.colors.surface)) {
            Row(
                Modifier
                    .clickable(role = Role.Button, onClick = onOpen)
                    .semantics {
                        if (removable) customActions = listOf(CustomAccessibilityAction(remove) { onRemove(); true })
                    }
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlatformIcon(platform, 34.dp)
                Text(platform.name, Modifier.weight(1f).padding(start = 14.dp), style = Theme.text(16.sp), color = Theme.colors.ink)
                Chevron()
            }
            if (divider) RowDivider(start = 64.dp)
        }
    }
}

/** A page of plain text that ships with the app. */
@Composable
fun TextScreen(title: String, file: String, onBack: () -> Unit) {
    val text by produceState("", file) { value = Res.readBytes(file).decodeToString() }
    Page(title, onBack) {
        SelectionContainer {
            Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = Theme.text(15.sp).copy(lineHeight = 22.sp), color = Theme.colors.ink)
        }
    }
}
