package tech.opena.sanscroll.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tech.opena.sanscroll.res.*
import tech.opena.sanscroll.Platform

/** The service's own app icon for each built-in site. */
private val logos = mapOf(
    "instagram" to Res.drawable.logo_instagram,
    "youtube" to Res.drawable.logo_youtube,
    "facebook" to Res.drawable.logo_facebook,
    "x" to Res.drawable.logo_x,
    "snapchat" to Res.drawable.logo_snapchat,
    "reddit" to Res.drawable.logo_reddit,
    "linkedin" to Res.drawable.logo_linkedin,
    "tiktok" to Res.drawable.logo_tiktok,
)

/**
 * A home-screen style icon: the service's own app icon, or for
 * sites without one their first letter on their accent colours.
 */
@Composable
fun PlatformIcon(platform: Platform, size: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * 0.225f)
    val edge = Theme.colors.ink.copy(alpha = if (Theme.colors.isDark) 0.2f else 0.08f)
    Box(
        modifier
            .size(size)
            .shadow(size / 24, shape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))
            .clip(shape)
            .border(maxOf(0.5.dp, size / 150), edge, shape),
        contentAlignment = Alignment.Center,
    ) {
        val logo = logos[platform.id]
        if (logo != null) {
            Image(painterResource(logo), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val colors = platform.accent.map { Color(0xFF000000 or it.removePrefix("#").toLong(16)) }
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(if (colors.size > 1) colors else colors + colors)))
            val letter = with(LocalDensity.current) { (size * 0.5f).toSp() }
            Text(platform.name.take(1), style = Theme.text(letter, medium = true), color = Color.White)
        }
    }
}
