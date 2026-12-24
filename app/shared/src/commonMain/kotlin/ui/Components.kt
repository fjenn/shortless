package tech.opena.sanscroll.ui

import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.res.*

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onBack) { Icon(painterResource(Res.drawable.ic_back), stringResource(Res.string.nav_back), tint = Theme.colors.ink) }
        Spacer(Modifier.width(4.dp))
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Theme.colors.ink)
        actions()
    }
}

/** The app's switch: green when on. The row around it takes the taps and speaks for it. */
@Composable
fun Toggle(on: Boolean) {
    val track by animateColorAsState(if (on) Theme.Green else Theme.colors.ink.copy(alpha = 0.16f))
    val at by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.85f, stiffness = 700f))
    Box(Modifier.size(50.dp, 30.dp).background(track, CircleShape), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.offset(x = 2.dp + 20.dp * at).size(26.dp).shadow(1.5.dp, CircleShape).background(Color.White, CircleShape))
    }
}

/** At the end of rows that open another page. */
@Composable
fun Chevron() {
    val color = Theme.colors.muted
    Canvas(Modifier.size(16.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.35f, size.height * 0.2f)
            lineTo(size.width * 0.65f, size.height * 0.5f)
            lineTo(size.width * 0.35f, size.height * 0.8f)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** What the app says over a site: dark in both themes, since the page behind it can be any colour, with a light edge for dark pages. */
internal fun Modifier.bubble(shape: Shape): Modifier =
    clip(shape).background(Color(0xFF1C1B18)).border(0.5.dp, BubbleText.copy(alpha = 0.25f), shape)

internal val BubbleText = Color(0xFFF7F4EC)
