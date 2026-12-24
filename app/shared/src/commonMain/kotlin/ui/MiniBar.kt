package tech.opena.sanscroll.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.MiniPlayer
import tech.opena.sanscroll.WebSession
import tech.opena.sanscroll.res.*

internal val MiniHeight = 64.dp
internal val MiniWidth = 114.dp // 16:9

/** The bar of the small player: the video sits at its start, then its name, play or pause, and close. Swipe up to open it, down to close. */
@Composable
internal fun MiniBar(player: MiniPlayer, video: WebSession, modifier: Modifier) {
    var dragged by remember { mutableStateOf(0f) }
    Column(
        modifier.fillMaxWidth().height(MiniHeight).background(Theme.colors.background)
            .pointerInput(player) {
                detectVerticalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = {
                        if (dragged < -24f) player.expand(video) else if (dragged > 24f) player.close(video)
                        dragged = 0f
                    },
                ) { change, amount ->
                    change.consume()
                    dragged += amount
                }
            },
    ) {
        HorizontalDivider(color = Theme.colors.hairline, thickness = 0.5.dp)
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(MiniWidth))
            Text(
                player.title,
                Modifier.weight(1f).padding(horizontal = 12.dp).clickable(role = Role.Button) { player.expand(video) },
                style = Theme.text(14.sp, medium = true),
                color = Theme.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton({ player.playOrPause(video) }) {
                Icon(
                    painterResource(if (player.playing) Res.drawable.ic_pause else Res.drawable.ic_play),
                    stringResource(if (player.playing) Res.string.mini_pause else Res.string.mini_play),
                    Modifier.size(24.dp),
                    tint = Theme.colors.ink,
                )
            }
            IconButton({ player.close(video) }) {
                Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.mini_close), Modifier.size(22.dp), tint = Theme.colors.ink)
            }
        }
    }
}
