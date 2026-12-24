package tech.opena.sanscroll.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.AppSettings
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.res.*

/**
 * The way out of a site: a small button you can drag to either edge. Tap: all your apps. Hold:
 * jump to another app, its filters, or reload. On a sign-in page it waits in the bottom corner,
 * off the form, and leaves while you type.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppsButton(
    siteVisible: Boolean,
    signIn: Boolean,
    others: List<Platform>,
    settings: AppSettings,
    onHome: () -> Unit,
    onSwitch: (Platform) -> Unit,
    onFilters: () -> Unit,
    onReload: () -> Unit,
) {
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(siteVisible) {
        if (!siteVisible || !settings.takeHint()) return@LaunchedEffect
        delay(600)
        hint = true
        delay(4000)
        hint = false
    }
    if (signIn && WindowInsets.ime.getBottom(LocalDensity.current) > 0) return
    BoxWithConstraints(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val density = LocalDensity.current
        val size = with(density) { 48.dp.toPx() }
        val margin = with(density) { 12.dp.toPx() }
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        var drag by remember { mutableStateOf<Offset?>(null) }
        var menu by remember { mutableStateOf(false) }
        val rest = Offset(
            if (settings.eyeOnRight) width - margin - size else margin,
            (height - size) * if (signIn) 1f else settings.eyeHeight,
        )
        val at by animateIntOffsetAsState(
            (rest + (drag ?: Offset.Zero)).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) },
            if (drag == null) spring(dampingRatio = 0.8f, stiffness = 400f) else snap(),
        )
        val latestRest by rememberUpdatedState(rest)
        val alpha by animateFloatAsState(if (drag == null && !hint && !menu) 0.7f else 1f)
        val label = stringResource(Res.string.all_apps)
        val more = stringResource(Res.string.eye_menu)

        Box(
            Modifier
                .offset { at }
                .size(48.dp)
                .pointerInput(width, height) {
                    detectDragGestures(
                        onDragStart = { drag = Offset.Zero },
                        onDragEnd = {
                            val end = latestRest + (drag ?: Offset.Zero)
                            settings.placeEye(end.x + size / 2 > width / 2, (end.y / (height - size)).coerceIn(0f, 1f))
                            drag = null
                        },
                        onDragCancel = { drag = null },
                    ) { change, amount ->
                        change.consume()
                        drag = (drag ?: Offset.Zero) + amount
                    }
                }
                .clip(CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = more,
                    onLongClick = { settings.knowsEye(); hint = false; menu = true },
                    onClick = { settings.knowsEye(); onHome() },
                )
                .semantics { contentDescription = label }
                .testTag("eyeButton")
                .graphicsLayer { this.alpha = alpha },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(Theme.colors.background.copy(alpha = 0.9f), CircleShape)
                    .border(0.5.dp, Theme.colors.ink.copy(alpha = 0.25f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(Res.drawable.ic_apps), null, Modifier.size(19.dp), tint = Theme.colors.ink)
            }
            DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(16.dp), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                others.forEach { platform ->
                    MenuRow(platform.name, { PlatformIcon(platform, 26.dp) }) { menu = false; onSwitch(platform) }
                }
                if (others.isNotEmpty()) HorizontalDivider(color = Theme.colors.hairline)
                MenuRow(stringResource(Res.string.all_apps), Res.drawable.ic_apps) { menu = false; onHome() }
                MenuRow(stringResource(Res.string.filters), Res.drawable.ic_filters) { menu = false; onFilters() }
                MenuRow(stringResource(Res.string.reload), Res.drawable.ic_reload) { menu = false; onReload() }
            }
        }

        val onRight = settings.eyeOnRight
        Box(Modifier.fillMaxSize(), contentAlignment = if (onRight) Alignment.TopEnd else Alignment.TopStart) {
            AnimatedVisibility(
                hint,
                Modifier.offset { IntOffset(if (onRight) -(size + margin * 1.5f).toInt() else (size + margin * 1.5f).toInt(), at.y) },
                enter = fadeIn() + scaleIn(initialScale = 0.9f),
                exit = fadeOut() + scaleOut(targetScale = 0.9f),
            ) {
                Column(
                    Modifier
                        .widthIn(max = 240.dp)
                        .bubble(RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                ) {
                    Text(stringResource(Res.string.hint_title), style = Theme.text(13.sp, medium = true), color = BubbleText)
                    Text(stringResource(Res.string.hint_detail), style = Theme.text(12.sp), color = BubbleText.copy(alpha = 0.7f))
                }
            }
        }
    }
}
