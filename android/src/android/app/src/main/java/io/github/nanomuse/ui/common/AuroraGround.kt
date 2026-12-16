package io.github.nanomuse.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.openminis.app.ui.theme.ChatColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * The app's ground layer: a slow aurora wash behind every screen.
 *
 * Two or three huge, very low-opacity coloured blobs drift on long, unsynced
 * orbits underneath the content. Their only job is to give the liquid-glass
 * panes something worth refracting — a pane over a flat grey slab still reads
 * as a grey slab. With the aurora underneath, the same pane picks up colour
 * at its rim, brightens or dims as the wash moves, and the app reads "lit from
 * within" in the HarmonyOS sense rather than merely "frosted".
 *
 * Amplitudes are deliberately tiny (a few percent of the screen, 30–47 s per
 * lap) so the motion is atmospheric, not animated. Dark theme gets strong,
 * saturated blobs over near-black; light theme gets pale-tinted ones over the
 * canvas so the glass does not muddy.
 *
 * Put this *behind* the content (a Box's first child, or the page's root when
 * the Scaffold is transparent). It never receives touches.
 */
@Composable
fun Modifier.nmAuroraGround(animated: Boolean = true): Modifier {
    val dark = ChatColors.isDark
    val px by rememberAuroraPhase(animated)

    return this.drawWithCache {
        val w = size.width
        val h = size.height

        // One blob: colour, orbital radius (fraction of the short side), lap
        // length in seconds, phase, and its anchor as a fraction of the pane.
        data class Blob(
            val c: Color,
            val r: Float,
            val period: Float,
            val phase: Float,
            val cx: Float,
            val cy: Float,
        )

        val blobs = if (dark) {
            listOf(
                Blob(Color(0xFF3F63FF), 0.34f, 31f, 0.00f, 0.20f, 0.16f),
                Blob(Color(0xFF8B5CF6), 0.30f, 43f, 0.55f, 0.82f, 0.30f),
                Blob(Color(0xFF10BFA0), 0.26f, 37f, 0.25f, 0.44f, 0.86f),
            )
        } else {
            listOf(
                Blob(Color(0xFF7FA8FF), 0.36f, 33f, 0.10f, 0.18f, 0.14f),
                Blob(Color(0xFFC6A8FF), 0.30f, 41f, 0.60f, 0.84f, 0.34f),
                Blob(Color(0xFF8FE3D0), 0.26f, 47f, 0.30f, 0.42f, 0.88f),
            )
        }
        val strength = if (dark) 0.30f else 0.22f
        val baseTop = if (dark) Color(0xFF0B0C10) else Color(0xFFFFFFFF)
        val baseBottom = if (dark) Color(0xFF08090C) else Color(0xFFF6F7FB)
        val vignette = if (dark) Color.Black.copy(alpha = 0.32f) else Color(0xFFEDEFF5).copy(alpha = 0.55f)

        onDrawBehind {
            drawRect(Brush.verticalGradient(listOf(baseTop, baseBottom)))
            blobs.forEach { b ->
                val t = (px / b.period + b.phase) * TWO_PI
                val cx = w * b.cx + cos(t) * w * b.r * 0.55f
                val cy = h * b.cy + sin(t * 0.8f + b.phase) * h * b.r * 0.45f
                val rad = minOf(w, h) * b.r * (1f + 0.08f * sin(t * 1.3f))
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(b.c.copy(alpha = strength), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = rad,
                    ),
                    radius = rad,
                    center = Offset(cx, cy),
                )
            }
            // A faint bottom vignette keeps the wash from blooming out of frame.
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.78f to Color.Transparent,
                    1.0f to vignette,
                ),
            )
        }
    }
}

private const val TWO_PI = 6.2831855f

/**
 * A monotonically increasing value (seconds-ish) driving the wash. Taken over
 * ten minutes, so the drift never restarts visibly; [animated] false pins it
 * for reduced-motion users and previews.
 */
@Composable
private fun rememberAuroraPhase(animated: Boolean): androidx.compose.runtime.State<Float> {
    if (!animated) {
        val pinned = androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        return pinned
    }
    val transition = rememberInfiniteTransition(label = "nmAurora")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 600f,
        animationSpec = infiniteRepeatable(
            animation = tween(600_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "nmAuroraPhase",
    )
}

/** Convenience: fill the parent with the aurora ground. */
@Composable
fun NmAuroraBackground(modifier: Modifier = Modifier, animated: Boolean = true) {
    androidx.compose.foundation.layout.Box(
        modifier = modifier.fillMaxSize().nmAuroraGround(animated),
    )
}