package tech.opena.sanscroll

import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Tells opena.tech once a day that the app was used, so we know how many people use it. Nothing about who,
 * which sites or how long: [message] is all there is. Off when the person switches it off in Settings.
 */
class UseCount(private val os: Os, private val settings: AppSettings, private val now: () -> Instant = Clock.System::now) {
    private var sending = false

    /** Call whenever the app comes to the front; it does nothing if today is already counted. */
    suspend fun count() {
        // Debug builds only count when a test says where.
        val url = os.debugOption("countTo") ?: if (os.debug) return else URL
        val today = now().toLocalDateTime(TimeZone.UTC).date.toString()
        if (sending || !settings.welcomed || !settings.countUse || os.prefs.getString(DAY) == today) return
        sending = true
        try {
            if (os.post(url, message())) os.prefs.putString(DAY, today)
        } finally {
            sending = false
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    fun message(): String {
        val id = os.prefs.getString(ID) ?: Uuid.random().toString().also { os.prefs.putString(ID, it) }
        return buildJsonObject {
            put("app", "shortless")
            put("edition", EDITION)
            put("os", os.name)
            put("version", os.version)
            put("id", id)
        }.toString()
    }

    companion object {
        const val URL = "https://opena.tech/api/usage"
        private const val ID = "count.id"
        private const val DAY = "count.day"
    }
}
