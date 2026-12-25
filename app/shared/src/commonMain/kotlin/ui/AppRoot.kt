package tech.opena.sanscroll.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.AppModel
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.res.*

@Serializable private data object Home
@Serializable private data class Site(val id: String)
@Serializable private data object Settings
@Serializable private data class Filters(val id: String)
@Serializable private data class CustomRules(val id: String)
@Serializable private data object Licenses
@Serializable private data object Privacy
@Serializable private data object History

/** The whole app, on both systems. */
@Composable
fun App(model: AppModel) = SanscrollTheme {
    val nav = rememberNavController()
    val settings = model.settings
    val platforms = model.book.platforms
    val shown = settings.shownPlatforms(platforms)
    val back: () -> Unit = { nav.navigateUp() }
    val open: (Platform) -> Unit = {
        model.opened(it)
        nav.navigate(Site(it.id)) {
            popUpTo<Home>()
            launchSingleTop = true
        }
    }

    // Load the sites in the background while the home screen is up, so tapping one opens it
    // straight away. Again after filters change, since that rebuilds the session.
    // Not while you are still flipping switches: every one would load the site anew.
    val here by nav.currentBackStackEntryAsState()
    val choosing = here?.destination?.run { hasRoute<Filters>() || hasRoute<CustomRules>() } == true
    LaunchedEffect(settings.welcomed, settings.revision, settings.appsRevision, model.generation, choosing) {
        if (!settings.welcomed || choosing) return@LaunchedEffect
        delay(600)
        model.prewarm()
    }
    BarIcons(model, nav)
    LaunchedEffect(shown, settings.welcomed) { model.os.setIconMenu(if (settings.welcomed) shown.take(4) else emptyList()) }
    LaunchedEffect(model.asked, settings.welcomed) {
        val platform = model.book.platform(model.asked) ?: return@LaunchedEffect
        if (!settings.welcomed) return@LaunchedEffect
        model.asked = null
        open(platform)
    }
    LifecycleResumeEffect(settings.welcomed) {
        model.inFront()
        onPauseOrDispose {}
    }

    NavHost(
        nav,
        startDestination = Home,
        modifier = Modifier.fillMaxSize().background(Theme.colors.background),
        // Settings pages slide a little way in from the side; home stays put underneath.
        enterTransition = { slideInHorizontally(tween(300)) { it / 5 } + fadeIn(tween(200)) },
        exitTransition = { ExitTransition.KeepUntilTransitionsFinished },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { slideOutHorizontally(tween(250)) { it / 5 } + fadeOut(tween(200)) },
    ) {
        composable<Home> {
            HomeScreen(platforms, settings, model.usage, open, { nav.navigate(Filters(it.id)) }, { nav.navigate(Settings) }, { nav.navigate(History) })
        }
        composable<Site>(
            // Zooms up like an app launching from the home screen.
            enterTransition = { scaleIn(spring(0.9f, Spring.StiffnessMediumLow), 0.6f) + fadeIn(tween(180)) },
            popExitTransition = { scaleOut(tween(250), 0.85f) + fadeOut(tween(220)) },
        ) { entry ->
            val platform = model.book.platform(entry.toRoute<Site>().id) ?: return@composable
            val update = model.os.updateWebEngine
            if (update != null) {
                // Opening the site without the filters would show everything.
                LoadingPage(platform, stringResource(Res.string.webview_old), stringResource(Res.string.webview_update), update)
            } else {
                val session = remember(model.generation) { model.session(platform) }
                Departing(nav, entry) {
                    BrowserScreen(model.os, session, shown - platform, settings, model.usage, onHome = { nav.popBackStack(Home, false) }, onSwitch = open, onFilters = { nav.navigate(Filters(platform.id)) }, player = model.miniPlayer(platform))
                }
            }
        }
        composable<History> { entry -> Departing(nav, entry) { HistoryScreen(platforms, model.usage, back) } }
        composable<Settings> { entry ->
            Departing(nav, entry) {
                SettingsScreen(
                    platforms,
                    settings,
                    onBack = back,
                    onFilters = { nav.navigate(Filters(it.id)) },
                    version = model.os.version,
                    onLicenses = { nav.navigate(Licenses) },
                    onPrivacy = { nav.navigate(Privacy) },
                    onWebsite = model.os::openWebsite,
                    onSignOut = model::signOutEverywhere,
                )
            }
        }
        composable<Filters> { entry ->
            val platform = model.book.platform(entry.toRoute<Filters>().id) ?: return@composable
            Departing(nav, entry) { FiltersScreen(platform, platforms, settings, back) { nav.navigate(CustomRules(platform.id)) } }
        }
        composable<CustomRules> { entry ->
            val platform = model.book.platform(entry.toRoute<CustomRules>().id) ?: return@composable
            CustomRulesScreen(platform, settings, back)
        }
        composable<Licenses> { TextScreen(stringResource(Res.string.licenses), "files/licenses.txt", back) }
        composable<Privacy> { TextScreen(stringResource(Res.string.privacy), "files/privacy.txt", back) }
    }

    AnimatedVisibility(!settings.welcomed, enter = EnterTransition.None, exit = fadeOut(tween(400))) {
        WelcomeScreen(platforms, settings)
    }

    // Debug builds can be started straight in a site or its filters.
    LaunchedEffect(Unit) {
        model.book.platform(model.os.debugOption("open"))?.let(open)
        model.book.platform(model.os.debugOption("filters"))?.let { nav.navigate(Filters(it.id)) }
    }
}

/**
 * A screen on its way out is still drawn while it animates, and would swallow a quick tap meant
 * for the screen below. Once it has been left, it is laid out far away, where no finger lands,
 * and drawn back where it was.
 */
@Composable
private fun Departing(nav: NavHostController, entry: NavBackStackEntry, content: @Composable () -> Unit) {
    val current by nav.currentBackStackEntryAsState()
    val away = if (current == null || current?.id == entry.id) 0 else 100_000
    Box(
        Modifier
            .drawWithContent { translate(left = -away.toFloat()) { this@drawWithContent.drawContent() } }
            .layout { measurable, constraints ->
                val screen = measurable.measure(constraints)
                layout(screen.width, screen.height) { screen.place(away, 0) }
            },
    ) { content() }
}

/** Dark icons on light bars and the other way round, following an open site's own colours. */
@Composable
private fun BarIcons(model: AppModel, nav: NavHostController) {
    val entry by nav.currentBackStackEntryAsState()
    val site = entry?.takeIf { it.destination.hasRoute<Site>() }?.toRoute<Site>()?.id?.let(model::pageInFront)?.takeIf { it.hasLoaded }
    val light = !Theme.colors.isDark
    model.os.BarIcons(
        darkOnTop = site?.topColor?.let { it.luminance() > 0.4f } ?: light,
        darkOnBottom = site?.bottomColor?.let { it.luminance() > 0.4f } ?: light,
    )
}
