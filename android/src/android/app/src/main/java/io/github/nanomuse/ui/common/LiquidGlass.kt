package io.github.nanomuse.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.openminis.app.ui.theme.ChatColors

/**
 * nanoMuse's liquid-glass surface: a soft vertical gradient wash, a hairline
 * edge, a specular streak caught along the top rim, and a drop shadow that
 * lifts the card off the chat wash. In the dark theme the glass is a faint
 * white film over black; in the light theme a frosted white panel that reads
 * through its shadow and border. [tint] lays a low-alpha accent wash under
 * the gradient so identity colours (thinking blue, tool accent) survive;
 * [accent] tints the shadow's spot colour so a running card glows in its
 * tool's hue instead of plain black.
 *
 * Intentionally not Haze: these surfaces sit inside the scrolling message
 * list, where a real backdrop blur per card would cost more than it shows.
 * The gradient + specular + shadow recipe reads as glass at list scale and
 * stays cheap. Floating chrome (bottom bar, pill bar) keeps using Haze.
 */
@Composable
fun Modifier.nmLiquidGlass(
    shape: Shape,
    accent: Color? = null,
    tint: Color? = null,
    intensity: Float = 1f,
): Modifier {
    val dark = ChatColors.isDark
    val hairline = if (dark) Color.White.copy(alpha = 0.14f * intensity) else Color.Black.copy(alpha = 0.07f * intensity)
    val specular = listOf(
        Color.Transparent,
        Color.White.copy(alpha = if (dark) 0.40f * intensity else 0.95f),
        Color.Transparent,
    )
    val wash = Brush.verticalGradient(
        if (dark) {
            listOf(Color.White.copy(alpha = 0.09f * intensity), Color.White.copy(alpha = 0.025f * intensity))
        } else {
            listOf(Color.White.copy(alpha = 0.92f), Color(0xFFF3F5F9).copy(alpha = 0.78f))
        },
    )
    val ambient = Color.Black.copy(alpha = if (dark) 0.28f else 0.08f)
    val spot = if (accent != null) {
        accent.copy(alpha = if (dark) 0.30f else 0.16f)
    } else {
        Color.Black.copy(alpha = if (dark) 0.35f else 0.12f)
    }
    return this
        .shadow(
            elevation = 8.dp,
            shape = shape,
            clip = false,
            ambientColor = ambient,
            spotColor = spot,
        )
        .then(
            if (tint != null) {
                Modifier.background(tint.copy(alpha = if (dark) 0.055f else 0.05f), shape)
            } else {
                Modifier
            },
        )
        .background(brush = wash, shape = shape)
        .border(width = 0.75.dp, color = hairline, shape = shape)
        .drawWithCache {
            val lineTop = 0.6.dp.toPx()
            val lineH = 1.1.dp.toPx()
            // Fade the streak in from both ends so it never touches the
            // curved ends of a pill — it reads as rim light, not a rule.
            val inset = size.width * 0.18f
            val streak = Brush.horizontalGradient(specular)
            onDrawBehind {
                drawRect(
                    brush = streak,
                    topLeft = Offset(inset, lineTop),
                    size = Size(size.width - inset * 2f, lineH),
                )
            }
        }
}