package tech.opena.sanscroll.ui

import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tech.opena.sanscroll.res.*
import tech.opena.sanscroll.AppSettings
import tech.opena.sanscroll.Platform

/** First run, two short pages: what this is, then which apps you use. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WelcomeScreen(platforms: List<Platform>, settings: AppSettings) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    BackHandler(choosing) { choosing = false }
    AnimatedContent(
        choosing,
        Modifier.fillMaxSize().background(Theme.colors.background),
        transitionSpec = {
            val side = if (targetState) 1 else -1
            (slideInHorizontally { side * it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -side * it / 3 } + fadeOut())
        },
    ) { chooser ->
        if (chooser) {
            WelcomePage(
                stringResource(Res.string.welcome_choose_title),
                stringResource(Res.string.welcome_choose_button),
                enabled = settings.shownPlatforms(platforms).isNotEmpty(),
                onClick = settings::finishWelcome,
            ) { Chooser(platforms, settings) }
        } else {
            WelcomePage(stringResource(Res.string.welcome_intro_title), stringResource(Res.string.home_choose_apps), onClick = { choosing = true }) {
                Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    Line(Res.drawable.ic_no_play, stringResource(Res.string.welcome_line_gone))
                    Line(Res.drawable.ic_chat, stringResource(Res.string.welcome_line_stays))
                    Line(Res.drawable.ic_lock, stringResource(Res.string.welcome_line_private))
                }
            }
        }
    }
}

@Composable
private fun WelcomePage(title: String, button: String, enabled: Boolean = true, onClick: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).widthIn(max = 576.dp).fillMaxWidth()
                .padding(start = 28.dp, end = 28.dp, top = 72.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            Text(title, Modifier.semantics { heading() }, style = Theme.serif(34.sp).copy(lineHeight = Theme.display(42.sp)), color = Theme.colors.ink)
            content()
        }
        Button(
            onClick,
            Modifier.padding(start = 28.dp, end = 28.dp, bottom = 12.dp).widthIn(max = 464.dp).fillMaxWidth().heightIn(min = 54.dp),
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = Theme.colors.ink,
                contentColor = Theme.colors.background,
                disabledContainerColor = Theme.colors.ink.copy(alpha = 0.3f),
                disabledContentColor = Theme.colors.background,
            ),
        ) { Text(button, style = Theme.text(17.sp, medium = true)) }
    }
}

@Composable
private fun Line(icon: DrawableResource, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Theme.colors.ink)
        Text(text, style = Theme.text(17.sp).copy(lineHeight = 24.sp), color = Theme.colors.ink)
    }
}

@Composable
private fun Chooser(platforms: List<Platform>, settings: AppSettings) {
    // Two a row once the text is large, so names never get cut off.
    val columns = if (LocalDensity.current.fontScale > 1.3f) 2 else 3
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        platforms.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { Choice(it, settings.isShown(it), Modifier.weight(1f)) { on -> settings.setShown(on, it) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Choice(platform: Platform, on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val strength by animateFloatAsState(if (on) 1f else 0f)
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .toggleable(on, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box {
            PlatformIcon(
                platform,
                76.dp,
                Modifier.graphicsLayer {
                    alpha = 0.35f + 0.65f * strength
                    if (strength < 1f) colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(strength) })
                },
            )
            androidx.compose.animation.AnimatedVisibility(on, Modifier.align(Alignment.BottomEnd).offset(7.dp, 7.dp), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                Box(
                    Modifier.size(28.dp).background(Theme.colors.ink, CircleShape).border(2.dp, Theme.colors.background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(painterResource(Res.drawable.ic_check), null, Modifier.size(16.dp), tint = Theme.colors.background) }
            }
        }
        val ink by animateColorAsState(Theme.colors.ink.copy(alpha = if (on) 1f else 0.5f))
        Text(platform.name, style = Theme.text(14.sp, medium = true), color = ink, maxLines = 1, textAlign = TextAlign.Center)
    }
}
