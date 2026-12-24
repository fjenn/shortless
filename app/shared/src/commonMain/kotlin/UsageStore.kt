package tech.opena.sanscroll

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.floor
import kotlin.time.Clock
import kotlin.time.DurationUnit
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json

/** Time spent in each site, per day. Stays on this device; nothing else about what you look at is recorded. */
class UsageStore(
    private val store: Prefs,
    private val zone: () -> TimeZone = TimeZone::currentSystemDefault,
    private val now: () -> Instant = Clock.System::now,
) {
    /** "2026-12-17" -> platform id -> seconds */
    var days: Map<String, Map<String, Double>> by mutableStateOf(
        store.getString(KEY)?.let { runCatching { Json.decodeFromString<Map<String, Map<String, Double>>>(it) }.getOrNull() }
            .orEmpty(),
    )
        private set

    private var running: Pair<String, Instant>? = null

    /** Changes when the app comes back to the front, so a screen left open overnight shows the new day. */
    private var looked by mutableIntStateOf(0)
    fun refresh() { looked++ }

    val today: LocalDate get() {
        looked
        return now().toLocalDateTime(zone()).date
    }

    fun start(platform: Platform) {
        if (running?.first == platform.id) return
        stop()
        running = platform.id to now()
    }

    fun stop() {
        val (platform, since) = running ?: return
        running = null
        add(since, now(), platform)
    }

    fun seconds(platform: Platform, day: LocalDate = today): Double = days[day.toString()]?.get(platform.id) ?: 0.0

    /** Whole minutes per site, so it is exactly the sum of the times listed under it. */
    fun total(day: LocalDate = today): Double = days[day.toString()]?.values?.sumOf { floor(it / 60) * 60 } ?: 0.0

    /** Splits at midnight so a late session counts towards both days. */
    private fun add(start: Instant, end: Instant, platform: String) {
        if (end <= start) return
        val zone = zone()
        val next = days.toMutableMap()
        var from = start
        while (from < end) {
            val date = from.toLocalDateTime(zone).date
            val to = minOf(end, date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone))
            val day = next[date.toString()].orEmpty()
            next[date.toString()] = day + (platform to (day[platform] ?: 0.0) + (to - from).toDouble(DurationUnit.SECONDS))
            from = to
        }
        days = next.entries.sortedBy { it.key }.takeLast(DAYS_KEPT).associate { it.toPair() }
        store.putString(KEY, Json.encodeToString(days))
    }

    companion object {
        private const val KEY = "usage.days"
        private const val DAYS_KEPT = 60

        fun format(seconds: Double): String {
            val minutes = (seconds / 60).toInt()
            return if (minutes < 60) "${minutes}m" else "${minutes / 60}h ${minutes % 60}m"
        }
    }
}
