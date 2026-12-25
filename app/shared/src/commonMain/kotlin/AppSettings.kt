package tech.opena.sanscroll

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class CustomKind(val key: String) { HIDE("hide"), BLOCK("block") }

/**
 * Which in-app filters are on, plus your own extra rules, stored per platform. Reads register with Compose through [revision].
 */
class AppSettings(private val store: Prefs) {
    /** Bumped on every filter change. */
    var revision by mutableIntStateOf(0)
        private set

    /** Bumped when apps are shown or hidden, kept apart so that doesn't reload open sites. */
    var appsRevision by mutableIntStateOf(0)
        private set

    /** False until the two first-run pages are done. */
    var welcomed by mutableStateOf(store.getBoolean("welcomed", false))
        private set

    fun finishWelcome() {
        welcomed = true
        store.putBoolean("welcomed", true)
    }

    /** Whether [UseCount] may say the app was used. */
    var countUse by mutableStateOf(store.getBoolean("count.on", true))
        private set

    fun allowCount(allowed: Boolean) {
        countUse = allowed
        store.putBoolean("count.on", allowed)
    }

    // Apps on the home screen

    fun isShown(platform: Platform): Boolean {
        appsRevision
        return store.getBoolean("app.${platform.id}.shown", platform.shownByDefault ?: true)
    }

    fun setShown(shown: Boolean, platform: Platform) {
        store.putBoolean("app.${platform.id}.shown", shown)
        appsRevision++
    }

    /** Puts an app that was taken off the home screen back, as the last one. */
    fun add(platform: Platform, all: List<Platform>) {
        saveOrder(shownPlatforms(all) - platform + platform)
        setShown(true, platform)
    }

    /** The apps on the home screen, in your order. */
    fun shownPlatforms(all: List<Platform>): List<Platform> {
        appsRevision
        val order = store.getString("apps.order")?.split(',').orEmpty()
        return all.filter(::isShown).sortedBy { order.indexOf(it.id).takeIf { at -> at >= 0 } ?: order.size }
    }

    fun move(platform: Platform, to: Int, all: List<Platform>) {
        val others = shownPlatforms(all) - platform
        val at = to.coerceIn(0, others.size)
        saveOrder(others.take(at) + platform + others.drop(at))
        appsRevision++
    }

    /** Apps that were taken off keep their place, for "Undo". */
    private fun saveOrder(shown: List<Platform>) {
        val ids = shown.map { it.id }
        val off = store.getString("apps.order")?.split(',').orEmpty().withIndex().filter { it.value !in ids }
        val order = ids.toMutableList()
        off.forEach { order.add(it.index.coerceAtMost(order.size), it.value) }
        store.putString("apps.order", order.joinToString(","))
    }

    // Built-in features

    fun isEnabled(feature: Feature, platform: Platform): Boolean {
        revision
        return store.getBoolean("feature.${platform.id}.${feature.id}", feature.enabledByDefault)
    }

    fun setEnabled(enabled: Boolean, feature: Feature, platform: Platform) {
        store.putBoolean("feature.${platform.id}.${feature.id}", enabled)
        revision++
    }

    /** On, and its parent (if any) is on too. */
    fun isActive(feature: Feature, platform: Platform): Boolean =
        isEnabled(feature, platform) && isParentActive(feature, platform)

    fun isParentActive(feature: Feature, platform: Platform): Boolean {
        val parentId = feature.parent ?: return true
        val parent = platform.features.firstOrNull { it.id == parentId } ?: return false
        return isActive(parent, platform)
    }

    // Custom rules

    fun customText(kind: CustomKind, platform: Platform): String {
        revision
        return store.getString("custom.${platform.id}.${kind.key}").orEmpty()
    }

    fun setCustomText(text: String, kind: CustomKind, platform: Platform) {
        if (text == customText(kind, platform)) return
        store.putString("custom.${platform.id}.${kind.key}", text)
        revision++
    }

    /** Non-empty, non-comment lines. */
    fun customLines(kind: CustomKind, platform: Platform): List<String> = ruleLines(customText(kind, platform))

    fun customRuleCount(platform: Platform): Int = CustomKind.entries.sumOf { customLines(it, platform).size }

    // The eye button on open sites

    // Left of centre at first: full-screen viewers stack their like and share buttons on the right.
    var eyeOnRight by mutableStateOf(store.getBoolean("eye.right", false))
        private set

    /** 0 is the top of the screen, 1 the bottom. */
    var eyeHeight by mutableFloatStateOf(store.getInt("eye.height", 600) / 1000f)
        private set

    fun placeEye(right: Boolean, height: Float) {
        eyeOnRight = right
        eyeHeight = height
        store.putBoolean("eye.right", right)
        store.putInt("eye.height", (height * 1000).toInt())
    }

    /** You found the eye button; it needs no more explaining. */
    fun knowsEye() {
        if (store.getInt("eye.hintsShown", 0) < 3) store.putInt("eye.hintsShown", 3)
    }

    /** True the first three times a site opens, when the eye button explains itself, until you use it. */
    fun takeHint(): Boolean {
        val shown = store.getInt("eye.hintsShown", 0)
        if (shown >= 3) return false
        store.putInt("eye.hintsShown", shown + 1)
        return true
    }

    companion object {
        fun ruleLines(text: String): List<String> =
            text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") }
    }
}
