package tech.opena.sanscroll.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.AppSettings
import tech.opena.sanscroll.MiniPlayer
import tech.opena.sanscroll.Os
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.Popup
import tech.opena.sanscroll.UsageStore
import tech.opena.sanscroll.WebSession
import tech.opena.sanscroll.res.*

/**
 * A full-screen site with no browser chrome: the page, a hairline loading bar, a "blocked" note,
 * and a small button for getting out. Back goes back inside the site first, then to the home screen.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun BrowserScreen(
    os: Os,
    session: WebSession,
    others: List<Platform>,
    settings: AppSettings,
    usage: UsageStore,
    onHome: () -> Unit,
    onSwitch: (Platform) -> Unit,
    onFilters: () -> Unit,
    player: MiniPlayer? = null,
) {
    LifecycleStartEffect(session) {
        session.shown()
        onStopOrDispose { session.hidden() }
    }
    DisposableEffect(session) { onDispose(session::left) }
    // Time counts only while a site is open and the app is in front.
    LifecycleResumeEffect(session) {
        usage.start(session.platform)
        onPauseOrDispose { usage.stop() }
    }
    val closesPanels = os.hasBackButton && session.platform.closeOnBack.isNotEmpty()
    BackHandler(enabled = session.canGoBack || closesPanels) { if (closesPanels) session.backOrClose(onHome) else session.goBack() }
    LaunchedEffect(session, session.hasLoaded) { if (session.hasLoaded) session.followEdges() }

    // The mini player: the video's page shrinks to the bottom, a second page for browsing above it.
    val browser = player?.browser
    val small = player?.small == true && browser != null
    DisposableEffect(session, player) {
        session.onMinimize = player?.let { { it.minimize(session) } }
        onDispose { session.onMinimize = null }
    }
    if (browser != null) {
        LifecycleStartEffect(browser) {
            browser.shown()
            onStopOrDispose { browser.hidden() }
        }
        LaunchedEffect(browser, browser.hasLoaded) { if (browser.hasLoaded) browser.followEdges() }
    }
    // Back on a full-size video shrinks it, as in YouTube's app; with it small, back is for the page above.
    BackHandler(enabled = !small && browser != null && session.isWatching) { player?.minimize(session) }
    BackHandler(enabled = small) { if (browser?.canGoBack == true) browser.goBack() else onHome() }
    LaunchedEffect(session.isWatching, small) { if (!session.isWatching && !small) player?.drop() }
    LaunchedEffect(small) {
        while (small) {
            player?.refresh(session)
            delay(1000)
        }
    }

    Box(Modifier.fillMaxSize()) {
        BarColors(if (small && browser != null) browser else session)
        Box(Modifier.fillMaxSize().windowInsetsPadding(os.pageInsets())) {
            if (browser != null) {
                Box(Modifier.fillMaxSize().padding(bottom = MiniHeight)) {
                    key(browser) { os.PageView(browser.page, Modifier.fillMaxSize()) }
                    ProgressBar(browser)
                    NoteView(browser, onFilters)
                    AnimatedVisibility(!browser.hasLoaded, enter = fadeIn(snap()), exit = fadeOut(tween(300))) { LoadingView(browser, onFilters) }
                }
            }
            if (small && player != null) MiniBar(player, session, Modifier.align(Alignment.BottomStart))
            Box(if (small) Modifier.align(Alignment.BottomStart).size(MiniWidth, MiniHeight) else Modifier.fillMaxSize()) {
                key(session) { os.PageView(session.page, Modifier.fillMaxSize()) }
                if (!small) {
                    ProgressBar(session)
                    NoteView(session, onFilters)
                }
            }
            if (small && player != null) {
                val open = stringResource(Res.string.mini_open)
                Box(
                    Modifier.align(Alignment.BottomStart).size(MiniWidth, MiniHeight)
                        .semantics { contentDescription = open }
                        .clickable(role = Role.Button) { player.expand(session) },
                )
            }
        }
        AnimatedVisibility(!session.hasLoaded, enter = fadeIn(snap()), exit = fadeOut(tween(300))) { LoadingView(session, onFilters) }
        AppsButton(session.hasLoaded, session.isSignIn, others, settings, onHome, onSwitch, onFilters, onReload = (if (small && browser != null) browser else session).page::reload)
        PopupSheet(os, session.popup)
        os.FullscreenVideo(session.page)
        if (session.cameraOpen) {
            val camera = remember(session) { os.newCamera() }
            if (camera != null) {
                BackHandler { session.closeCamera() }
                CameraScreen(
                    os, camera, session.cameraBusy,
                    session.cameraProblem?.let { stringResource(Res.string.camera_not_handed) },
                    onShot = session::handShot,
                    onClose = session::closeCamera,
                )
            }
        }
    }
}

/** A sign-in window the page opened, sliding up over it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PopupSheet(os: Os, popup: Popup?) {
    // Keeps the last window while it slides away.
    var last by remember { mutableStateOf<Popup?>(null) }
    if (popup != null) last = popup
    BackHandler(popup != null) { popup?.close() }
    AnimatedVisibility(
        popup != null,
        enter = slideInVertically(tween(320)) { it },
        exit = slideOutVertically(tween(260)) { it },
    ) {
        val window = last ?: return@AnimatedVisibility
        Column(
            Modifier.fillMaxSize().background(Theme.colors.background).pointerInput(Unit) {}
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Box(Modifier.fillMaxWidth().heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
                TextButton(window::close, Modifier.align(Alignment.CenterStart)) {
                    Text(stringResource(Res.string.action_cancel), style = Theme.text(16.sp), color = Theme.colors.ink)
                }
                Text(
                    window.host.ifEmpty { "about:blank" },
                    Modifier.padding(horizontal = 92.dp),
                    style = Theme.text(15.sp, medium = true),
                    color = Theme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis, // the end of a host says whose it is
                )
            }
            key(window) { os.PopupView(window, Modifier.fillMaxSize()) }
        }
    }
}

/** Paints the status bar and navigation bar areas in the page's own colours at those edges. */
@Composable
private fun BarColors(session: WebSession) {
    val paper = Theme.colors.background
    val top by animateColorAsState(session.topColor?: paper, tween(200))
    val bottom by animateColorAsState(session.bottomColor?: paper, tween(200))
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().background(top))
        Box(Modifier.weight(1f).fillMaxWidth().background(bottom))
    }
}
