package tech.opena.sanscroll.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.LoadError
import tech.opena.sanscroll.Note
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.WebSession
import tech.opena.sanscroll.res.*

@Composable
internal fun ProgressBar(session: WebSession) {
    val progress by animateFloatAsState(session.progress, tween(250))
    AnimatedVisibility(session.isLoading && session.hasLoaded, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.fillMaxWidth().height(1.5.dp)
                .graphicsLayer { scaleX = progress.coerceAtLeast(0.06f); transformOrigin = TransformOrigin(0f, 0f) }
                .background(Theme.colors.ink.copy(alpha = 0.8f)),
        )
    }
}

@Composable
internal fun NoteView(session: WebSession, onFilters: () -> Unit) {
    // Keeps the words while the note slides away.
    var last by remember { mutableStateOf<Note?>(null) }
    session.note?.let { last = it }
    val words = when (val note = last) {
        null -> ""
        is Note.Blocked -> note.filter?.let { stringResource(Res.string.blocked_by, it) } ?: stringResource(Res.string.blocked_by_custom)
        is Note.Failed -> errorText(note.error, session.platform)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            session.note != null,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
        ) {
            val blocked = last is Note.Blocked
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).bubble(CircleShape)
                    .clickable(enabled = blocked, role = Role.Button, onClick = onFilters)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 18.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(words, Modifier.weight(1f, fill = false), style = Theme.text(14.sp, medium = true), color = BubbleText)
                if (blocked) {
                    Text(
                        stringResource(Res.string.blocked_change),
                        style = Theme.text(14.sp, medium = true),
                        color = BubbleText.copy(alpha = 0.7f),
                    )
                }
            }
        }
    }
}

/** Covers the web view until the site has drawn something. */
@Composable
internal fun LoadingView(session: WebSession, onFilters: () -> Unit) {
    LoadingPage(
        session.platform,
        message = session.loadError?.let { errorText(it, session.platform) },
        action = stringResource(Res.string.site_retry),
        onAction = session::retry,
        second = stringResource(Res.string.filters).takeIf { session.loadError == LoadError.BLOCKED },
        onSecond = onFilters,
    )
}

@Composable
private fun errorText(error: LoadError, platform: Platform): String = when (error) {
    LoadError.OFFLINE -> stringResource(Res.string.site_offline)
    LoadError.FAILED -> stringResource(Res.string.site_failed, platform.name)
    LoadError.BLOCKED -> stringResource(Res.string.site_blocked_start, platform.blockedMessage)
}

@Composable
internal fun LoadingPage(platform: Platform, message: String?, action: String, onAction: () -> Unit, second: String? = null, onSecond: () -> Unit = {}) {
    val pulse by rememberInfiniteTransition()
        .animateFloat(0.97f, 1.03f, infiniteRepeatable(tween(900), RepeatMode.Reverse))
    Column(
        Modifier.fillMaxSize().background(Theme.colors.background).pointerInput(Unit) {},
        verticalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PlatformIcon(platform, 76.dp, Modifier.graphicsLayer { if (message == null) { scaleX = pulse; scaleY = pulse } })
        if (message != null) {
            Text(
                message,
                Modifier.padding(horizontal = 48.dp),
                style = Theme.text(17.sp),
                color = Theme.colors.ink,
                textAlign = TextAlign.Center,
            )
            Button(
                onAction,
                Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(Theme.colors.ink, Theme.colors.background),
                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 8.dp),
            ) { Text(action, style = Theme.text(16.sp, medium = true)) }
            if (second != null) {
                TextButton(onSecond, Modifier.heightIn(min = 48.dp)) { Text(second, style = Theme.text(16.sp, medium = true), color = Theme.colors.ink) }
            }
        }
    }
}
