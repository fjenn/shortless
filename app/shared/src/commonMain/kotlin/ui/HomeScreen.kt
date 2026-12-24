package tech.opena.sanscroll.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import tech.opena.sanscroll.AppSettings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import tech.opena.sanscroll.res.*
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.UsageStore
import kotlinx.coroutines.delay

/** The first screen: today's time, and every app one tap away. */
@Composable
fun HomeScreen(
    all: List<Platform>,
    settings: AppSettings,
    usage: UsageStore,
    onOpen: (Platform) -> Unit,
    onFilters: (Platform) -> Unit,
    onSettings: () -> Unit,
    onHistory: () -> Unit,
) {
    val platforms = settings.shownPlatforms(all)
    var removed by remember { mutableStateOf<Platform?>(null) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Theme.colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val wide = maxWidth >= 600.dp
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
            // Puts today's time halfway and the apps low, within reach of a thumb.
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            TopRow(onSettings)
            Today(usage, onHistory)
            if (platforms.isEmpty()) {
                TextButton(onSettings, Modifier.fillMaxWidth().heightIn(min = 84.dp)) {
                    Text(stringResource(Res.string.home_choose_apps), style = Theme.text(17.sp, medium = true), color = Theme.colors.ink)
                }
            } else {
                AppGrid(
                    platforms, wide, usage, onOpen, onFilters,
                    onMove = { platform, to -> settings.move(platform, to, all) },
                    onRemove = { settings.setShown(false, it); removed = it },
                )
            }
        }
        Undo(removed, Modifier.align(Alignment.TopCenter), onDone = { removed = null }) { settings.setShown(true, it) }
    }
}

@Composable
private fun TopRow(onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.app_name).lowercase(), style = Theme.wordmark, color = Theme.colors.ink)
        Spacer(Modifier.weight(1f))
        // The touch target is 48 dp; the offset lines the icon itself up with the margin.
        IconButton(onSettings, Modifier.offset(x = 13.dp)) {
            Icon(painterResource(Res.drawable.ic_filters), stringResource(Res.string.home_filters_settings), tint = Theme.colors.ink)
        }
    }
}

@Composable
private fun Today(usage: UsageStore, onHistory: () -> Unit) {
    Column(
        // The padding keeps the ripple clear of the words; the offset lines them up with the margin.
        Modifier
            .padding(vertical = 12.dp)
            .offset(x = (-12).dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClickLabel = stringResource(Res.string.home_today_hint), role = Role.Button, onClick = onHistory)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            UsageStore.format(usage.total()),
            style = Theme.serif(68.sp).copy(color = Theme.colors.ink),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 40.sp, maxFontSize = 68.sp),
        )
        Text(stringResource(Res.string.home_today), style = Theme.text(16.sp), color = Theme.colors.muted)
    }
}

/** "Reddit removed", with a way back, for a few seconds. */
@Composable
private fun Undo(removed: Platform?, modifier: Modifier, onDone: () -> Unit, onUndo: (Platform) -> Unit) {
    var last by remember { mutableStateOf<Platform?>(null) }
    if (removed != null) last = removed
    LaunchedEffect(removed) {
        if (removed == null) return@LaunchedEffect
        delay(6000)
        onDone()
    }
    AnimatedVisibility(removed != null, modifier.padding(top = 64.dp), enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
        val platform = last ?: return@AnimatedVisibility
        Row(
            Modifier.background(Theme.colors.ink, CircleShape).padding(start = 20.dp, end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.removed, platform.name), style = Theme.text(15.sp), color = Theme.colors.background)
            TextButton({ onDone(); onUndo(platform) }) {
                Text(stringResource(Res.string.undo), style = Theme.text(15.sp, medium = true), color = Theme.colors.background)
            }
        }
    }
}

/** Hold an app for its menu, or hold and drag it to another place. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AppGrid(
    platforms: List<Platform>,
    wide: Boolean,
    usage: UsageStore,
    onOpen: (Platform) -> Unit,
    onFilters: (Platform) -> Unit,
    onMove: (Platform, Int) -> Unit,
    onRemove: (Platform) -> Unit,
) {
    // One row on a wide screen. Otherwise full rows where possible: 2, 2x2, 3x2, 4x2, and never
    // more than two a row with large text. The page scrolls if the grid gets tall.
    val columns = when {
        wide -> platforms.size
        LocalDensity.current.fontScale > 1.3f -> minOf(platforms.size, 2)
        else -> mapOf(1 to 1, 2 to 2, 3 to 3, 4 to 2, 5 to 3, 6 to 3)[platforms.size]
            // Four a row only while "Instagram" still fits under its icon.
            ?: if (LocalDensity.current.fontScale > 1.05f) 3 else 4
    }
    val size = if (columns <= 2) 92.dp else if (columns == 3) 80.dp else 66.dp
    // The icons pop in once, when the app opens. Coming back from a site they are simply there,
    // so the back gesture never previews a half-empty screen.
    var popped by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(600)
        popped = true
    }
    val drag = remember { GridDrag() }
    val order by rememberUpdatedState(platforms)
    LookaheadScope {
        // One layout for all rows, so an app stays the same element while it moves between them.
        Layout({
            platforms.forEachIndexed { index, platform ->
                key(platform.id) {
                    val appear = remember { Animatable(if (popped) 1f else 0f) }
                    LaunchedEffect(Unit) {
                        delay(index * 30L)
                        appear.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 250f))
                    }
                    val held = drag.id == platform.id
                    Box(
                        Modifier
                            .zIndex(if (held) 1f else 0f)
                            .then(if (held) Modifier else Modifier.animateBounds(this@LookaheadScope))
                            .graphicsLayer {
                                alpha = appear.value.coerceIn(0f, 1f)
                                scaleX = (0.85f + 0.15f * appear.value) * if (held) 1.08f else 1f
                                scaleY = scaleX
                                if (held) drag.offset(order.indexOfFirst { it.id == platform.id }).let { translationX = it.x; translationY = it.y }
                            },
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        AppTile(
                            platform, size, usage.seconds(platform),
                            onOpen = { onOpen(platform) },
                            onFilters = { onFilters(platform) },
                            onRemove = { onRemove(platform) }.takeIf { platforms.size > 1 },
                            onMove = { step: Int -> onMove(platform, order.indexOf(platform) + step) }.takeIf { platforms.size > 1 },
                            onDragStart = { drag.start(platform.id, order.indexOf(platform)) },
                            onDrag = { amount ->
                                drag.by(amount)
                                val to = drag.nearest(order.size)
                                if (to != order.indexOf(platform)) onMove(platform, to)
                            },
                            onDragEnd = { drag.end() },
                        )
                    }
                }
            }
        }) { tiles, constraints ->
            val gap = (if (columns >= 4 && !wide) 4.dp else 12.dp).roundToPx()
            val rowGap = 10.dp.roundToPx()
            val width = (constraints.maxWidth - gap * (columns - 1)) / columns
            val placeables = tiles.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            val rows = placeables.chunked(columns)
            val tops = rows.runningFold(0) { y, row -> y + row.maxOf { it.height } + rowGap }
            drag.centres = placeables.mapIndexed { i, tile ->
                Offset(i % columns * (width + gap) + width / 2f, tops[i / columns] + tile.height / 2f)
            }
            layout(constraints.maxWidth, (tops.last() - rowGap).coerceAtLeast(0)) {
                placeables.forEachIndexed { i, tile -> tile.placeRelative(i % columns * (width + gap), tops[i / columns]) }
            }
        }
    }
}

/** Where a dragged app is, next to where the others have made room for it. */
private class GridDrag {
    var id by mutableStateOf<String?>(null)
        private set
    private var at by mutableStateOf(Offset.Zero)
    var centres: List<Offset> by mutableStateOf(emptyList())

    fun start(id: String, index: Int) {
        at = centres.getOrNull(index) ?: return
        this.id = id
    }

    fun by(amount: Offset) {
        at += amount
    }

    fun end() {
        id = null
    }

    fun nearest(count: Int): Int = centres.take(count).withIndex().minByOrNull { (it.value - at).getDistanceSquared() }?.index ?: 0

    fun offset(index: Int): Offset = centres.getOrNull(index)?.let { at - it } ?: Offset.Zero
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    platform: Platform,
    size: Dp,
    seconds: Double,
    onOpen: () -> Unit,
    onFilters: () -> Unit,
    onRemove: (() -> Unit)?,
    onMove: ((Int) -> Unit)?,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, spring(stiffness = 600f))
    val (remove, earlier, later) = listOf(Res.string.remove, Res.string.move_earlier, Res.string.move_later).map { stringResource(it) }
    val movable = onMove != null
    val start by rememberUpdatedState(onDragStart)
    val move by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onDragEnd)
    Box {
        Column(
            Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(24.dp))
                .combinedClickable(
                    interactionSource = touches,
                    indication = null,
                    role = Role.Button,
                    onLongClickLabel = stringResource(Res.string.filters),
                    onLongClick = { menu = true },
                    onClick = onOpen,
                )
                .semantics {
                    customActions = listOfNotNull(
                        onMove?.let { CustomAccessibilityAction(earlier) { it(-1); true } },
                        onMove?.let { CustomAccessibilityAction(later) { it(1); true } },
                        onRemove?.let { CustomAccessibilityAction(remove) { it(); true } },
                    )
                }
                .pointerInput(movable) {
                    if (!movable) return@pointerInput
                    // The menu opens on the hold; moving on from there puts it away and drags.
                    var moved = Offset.Zero
                    var dragging = false
                    val done = { if (dragging) end(); dragging = false }
                    detectDragGesturesAfterLongPress(onDragStart = { moved = Offset.Zero }, onDragEnd = done, onDragCancel = done) { change, amount ->
                        change.consume()
                        moved += amount
                        if (dragging) {
                            move(amount)
                        } else if (moved.getDistance() > viewConfiguration.touchSlop) {
                            dragging = true
                            menu = false
                            start()
                            move(moved)
                        }
                    }
                }
                .padding(horizontal = 2.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PlatformIcon(platform, size)
            Text(
                platform.name,
                Modifier.padding(top = 10.dp),
                style = Theme.text(14.sp, medium = true),
                color = Theme.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Keeps its line when empty so rows stay aligned.
            Text(
                if (seconds >= 60) UsageStore.format(seconds) else " ",
                style = Theme.text(13.sp),
                color = Theme.colors.muted,
                maxLines = 1,
            )
        }
        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(16.dp), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            MenuRow(stringResource(Res.string.open_app, platform.name), Res.drawable.ic_eye) { menu = false; onOpen() }
            MenuRow(stringResource(Res.string.filters), Res.drawable.ic_filters) { menu = false; onFilters() }
            if (onRemove != null) MenuRow(remove, Res.drawable.ic_remove) { menu = false; onRemove() }
        }
    }
}

@Composable
internal fun MenuRow(text: String, icon: DrawableResource, onClick: () -> Unit) =
    MenuRow(text, { Icon(painterResource(icon), null, tint = Theme.colors.ink) }, onClick)

@Composable
internal fun MenuRow(text: String, icon: @Composable () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, style = LocalTextStyle.current.merge(Theme.text(16.sp))) },
        leadingIcon = icon,
        onClick = onClick,
    )
}
