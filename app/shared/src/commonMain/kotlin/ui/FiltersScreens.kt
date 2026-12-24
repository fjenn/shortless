package tech.opena.sanscroll.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.ActiveRules
import tech.opena.sanscroll.AppSettings
import tech.opena.sanscroll.CustomKind
import tech.opena.sanscroll.Feature
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.res.*

/** All filters for one platform, grouped into sections. */
@Composable
fun FiltersScreen(platform: Platform, all: List<Platform>, settings: AppSettings, onBack: () -> Unit, onCustomRules: () -> Unit) {
    Page(platform.name, onBack) {
        // What people come for first. Modes that start switched off go last.
        val (common, rest) = platform.sections.partition { section -> section.features.any { it.enabledByDefault } }
        (common + rest).forEachIndexed { index, section ->
            Eyebrow(section.title, top = if (index == 0) 8.dp else 28.dp)
            Group {
                section.features.forEachIndexed { row, feature ->
                    if (row > 0) RowDivider(start = if (feature.parent == null) 16.dp else 40.dp)
                    FeatureRow(feature, platform, settings)
                }
            }
        }
        Footer(stringResource(Res.string.filters_apply_note, platform.name))

        Eyebrow(stringResource(Res.string.settings_home_screen))
        val shown = settings.isShown(platform)
        Group {
            SwitchRow(
                stringResource(Res.string.settings_on_home), null, shown,
                enabled = !shown || settings.shownPlatforms(all).size > 1, // one always stays
            ) { if (it) settings.add(platform, all) else settings.setShown(false, platform) }
        }

        Eyebrow(stringResource(Res.string.settings_advanced))
        val count = settings.customRuleCount(platform)
        Group {
            LinkRow(
                stringResource(Res.string.custom_rules),
                onCustomRules,
                value = if (count == 0) stringResource(Res.string.none) else count.toString(),
            )
        }
    }
}

@Composable
private fun FeatureRow(feature: Feature, platform: Platform, settings: AppSettings) = SwitchRow(
    feature.title,
    feature.detail,
    settings.isEnabled(feature, platform),
    enabled = settings.isParentActive(feature, platform),
    inset = feature.parent != null,
) { settings.setEnabled(it, feature, platform) }

@Composable
private fun SwitchRow(title: String, detail: String?, on: Boolean, enabled: Boolean = true, inset: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(start = if (inset) 40.dp else 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(title, style = Theme.text(17.sp), color = Theme.colors.ink)
            if (detail != null) Text(detail, Modifier.padding(top = 3.dp), style = Theme.text(14.sp).copy(lineHeight = 18.sp), color = Theme.colors.muted)
        }
        Toggle(on)
    }
}

/** Free-form rules for when the built-in filters miss something. */
@Composable
fun CustomRulesScreen(platform: Platform, settings: AppSettings, onBack: () -> Unit) {
    var hide by rememberSaveable { mutableStateOf(settings.customText(CustomKind.HIDE, platform)) }
    var block by rememberSaveable { mutableStateOf(settings.customText(CustomKind.BLOCK, platform)) }
    DisposableEffect(platform.id) {
        onDispose {
            settings.setCustomText(hide, CustomKind.HIDE, platform)
            settings.setCustomText(block, CustomKind.BLOCK, platform)
        }
    }
    Page(stringResource(Res.string.custom_rules), onBack) {
        Eyebrow(stringResource(Res.string.custom_hide), top = 8.dp)
        Editor(hide, { hide = it }, examples(platform) { it.hideSelectors }, stringResource(Res.string.custom_hide))
        Footer(stringResource(Res.string.custom_hide_note, "html[data-sanscroll-path='/']"))

        Eyebrow(stringResource(Res.string.custom_block))
        Editor(block, { block = it }, examples(platform) { it.blockPaths }, stringResource(Res.string.custom_block))
        AppSettings.ruleLines(block).filter { ActiveRules.regex(it) == null }.forEach { line ->
            Text(
                stringResource(Res.string.custom_invalid, line),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                style = Theme.text(13.sp),
                color = Theme.colors.warning,
            )
        }
        Footer(stringResource(Res.string.custom_block_note, "/explore/"))
    }
}

/** Two short ones of the app's own rules, to show what a rule looks like. */
private fun examples(platform: Platform, rules: (Feature) -> List<String>): String =
    platform.features.flatMap(rules).sortedBy { it.length }.take(2).joinToString("\n")

@Composable
private fun Editor(value: String, onChange: (String) -> Unit, example: String, label: String) {
    val style = Theme.text(13.sp).copy(fontFamily = FontFamily.Monospace, color = Theme.colors.ink, lineHeight = 19.sp)
    BasicTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().semantics { contentDescription = label },
        textStyle = style,
        cursorBrush = SolidColor(Theme.colors.ink),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false),
        decorationBox = { field ->
            Box(Modifier.clip(GroupShape).background(Theme.colors.surface).fillMaxWidth().heightIn(min = 128.dp).padding(16.dp)) {
                if (value.isEmpty()) Text(example, style = style, color = Theme.colors.ink.copy(alpha = 0.35f))
                field()
            }
        },
    )
}
