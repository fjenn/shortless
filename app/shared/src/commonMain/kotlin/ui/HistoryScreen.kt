package tech.opena.sanscroll.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tech.opena.sanscroll.res.*
import tech.opena.sanscroll.Platform
import tech.opena.sanscroll.UsageStore

/** The last seven days, one bar each. Tap a day to see its apps. */
@Composable
fun HistoryScreen(platforms: List<Platform>, usage: UsageStore, onBack: () -> Unit) {
    val today = usage.today
    val days = remember(today) { (6 downTo 0).map { today.minus(it, DateTimeUnit.DAY) } }
    var selected by remember(today) { mutableStateOf(today) }
    val apps = platforms.map { it to usage.seconds(it, selected) }.filter { it.second >= 60 }.sortedByDescending { it.second }

    Page(stringResource(Res.string.history_title), onBack) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(36.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(UsageStore.format(usage.total(selected)), style = Theme.serif(52.sp), color = Theme.colors.ink)
                Text(name(selected, today), style = Theme.text(16.sp), color = Theme.colors.muted)
            }

            // A quiet week shouldn't look like a heavy one: the scale never drops below half an hour.
            val top = maxOf(days.maxOf(usage::total), 1800.0)
            Row(Modifier.fillMaxWidth()) {
                days.forEach { day ->
                    Bar(day, name(day, today), usage.total(day), top, day == selected, Modifier.weight(1f)) { selected = day }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                apps.forEach { (platform, seconds) ->
                    Row(
                        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlatformIcon(platform, 34.dp)
                        Text(platform.name, Modifier.weight(1f), style = Theme.text(17.sp), color = Theme.colors.ink)
                        Text(UsageStore.format(seconds), style = Theme.text(17.sp), color = Theme.colors.ink)
                    }
                }
                if (apps.isEmpty()) Text(stringResource(Res.string.history_empty), style = Theme.text(17.sp), color = Theme.colors.muted)
            }

            Text(stringResource(Res.string.history_note), style = Theme.text(14.sp).copy(lineHeight = 20.sp), color = Theme.colors.muted)
        }
    }
}

@Composable
private fun Bar(day: LocalDate, name: String, seconds: Double, top: Double, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val fill by animateColorAsState(Theme.colors.ink.copy(alpha = if (on) 1f else 0.28f))
    val time = UsageStore.format(seconds)
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .selectable(on, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = "$name, $time" }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.height(150.dp), contentAlignment = Alignment.BottomCenter) {
            Box(
                Modifier.width(22.dp).height((150 * seconds / top).coerceAtLeast(2.0).dp)
                    .background(fill, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
            )
        }
        Text(
            day.dayOfWeek.name.take(1),
            Modifier.clearAndSetSemantics {},
            style = Theme.text(13.sp, medium = on),
            color = if (on) Theme.colors.ink else Theme.colors.muted,
        )
    }
}

@Composable
private fun name(day: LocalDate, today: LocalDate): String = when (day) {
    today -> stringResource(Res.string.history_today)
    today.minus(1, DateTimeUnit.DAY) -> stringResource(Res.string.history_yesterday)
    else -> day.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }
}
