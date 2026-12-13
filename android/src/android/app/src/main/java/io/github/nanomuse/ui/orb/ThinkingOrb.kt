package io.github.nanomuse.ui.orb

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import kotlin.math.max
import kotlin.math.min

/**
 * The nanoMuse ThinkingOrb — a dotted thought-orb loading indicator ported
 * from https://github.com/Jakubantalik/thinking-orbs (MIT © Jakub Antalik).
 *
 * Strictly monochrome: light ink on dark backgrounds, dark ink on light —
 * the mode follows the app's current [MaterialTheme] color scheme, so it
 * inverts automatically with the app theme. Plain circle fills only, one
 * shared clock, and a static representative frame when the system asks for
 * reduced motion (animator duration scale = 0).
 *
 * Two tuned sizes ship: 20.dp for inline-text scale, 64.dp for
 * chat-avatar scale. Each carries its own dot count, dot size and speed
 * tuning — they are separate designs, not a scale factor.
 */

/** The static frame reduced-motion users see — same instant as the web port. */
private const val REDUCED_MOTION_T = 0.6

@Composable
fun ThinkingOrb(
    state: OrbState = OrbState.BREATHING,
    /** Exactly the two tuned presets: 20.dp (inline) or 64.dp (avatar scale). */
    size: Dp = 64.dp,
    modifier: Modifier = Modifier,
    /** Freeze on the current frame. */
    paused: Boolean = false,
    /** Multiplier on the preset's baked speed. */
    speed: Double = 1.0,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val sizePx = with(density) { size.toPx() }

    // Ink polarity follows the surface actually painted on: dark app theme
    // → light dots. Derived from the live color scheme, so in-app theme
    // overrides are picked up, not just the system setting.
    val bg = MaterialTheme.colorScheme.background
    val dark = (bg.red * 0.2126f + bg.green * 0.7152f + bg.blue * 0.0722f) < 0.5f

    val reduced = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }

    val sizeDp = size.value.toDouble()
    val resolved = remember(state, sizeDp) { resolveOrbPreset(state, sizeDp) }

    // One clock, advanced only while animating; every instance shares this
    // pattern, and recomposition of the Canvas below is driven by `clock`.
    var clock by remember(state, reduced) {
        mutableFloatStateOf(if (reduced) REDUCED_MOTION_T.toFloat() else 0f)
    }
    LaunchedEffect(paused, reduced, speed) {
        if (reduced || paused) return@LaunchedEffect
        var last = 0L
        withFrameNanos { last = it }
        while (true) {
            withFrameNanos { now ->
                clock += (((now - last) / 1_000_000_000.0) * speed).toFloat()
                last = now
            }
        }
    }

    val frame = remember(clock, resolved, sizeDp) {
        orbFrame(resolved, sizeDp, clock.toDouble() * resolved.speed)
    }
    // engine units are dp; scale to px when drawing
    val k = if (sizeDp > 0) sizePx / sizeDp.toFloat() else 1f

    Canvas(
        modifier = modifier
            .size(size)
            .semantics {
                this.contentDescription = contentDescription ?: state.label
            },
    ) {
        // lines first, so nodes sit on top of their edges
        for (l in frame.lines) {
            drawLine(
                color = orbInk(l.white, dark, l.a),
                start = androidx.compose.ui.geometry.Offset((l.x1 * k).toFloat(), (l.y1 * k).toFloat()),
                end = androidx.compose.ui.geometry.Offset((l.x2 * k).toFloat(), (l.y2 * k).toFloat()),
                strokeWidth = (l.w * k).toFloat(),
            )
        }
        // dots are already z-sorted into draw order by the engine
        for (d in frame.dots) {
            drawCircle(
                color = orbInk(d.white, dark, d.a),
                radius = (d.r * k).toFloat(),
                center = androidx.compose.ui.geometry.Offset((d.x * k).toFloat(), (d.y * k).toFloat()),
            )
        }
    }
}

/**
 * Ink mapping, identical to the RN/Skia port: mirror the value on dark
 * substrates and quantise to 8-bit exactly like the canvas painter does,
 * so all platforms land on identical greys.
 */
private fun orbInk(white: Double, dark: Boolean, alpha: Double): Color {
    val w = min(1.0, max(0.0, white))
    val g = Math.floor((if (dark) 1 - w else w) * 255 + 0.5) / 255.0
    val gf = g.toFloat()
    return Color(gf, gf, gf, alpha.toFloat())
}

/**
 * Map a running tool to the state whose animation matches what it does.
 * Used by the chat's tool pills and floating status bar, which know the
 * tool's name while it runs.
 */
fun orbStateForTool(toolName: String): OrbState = when {
    toolName.contains("browser") -> OrbState.SEARCHING
    toolName.contains("speech") || toolName.contains("mic") || toolName.contains("voice") -> OrbState.LISTENING
    toolName.contains("mcp") -> OrbState.CONNECTING
    toolName.contains("image") || toolName.contains("media") || toolName.contains("avatar") -> OrbState.SHAPING
    toolName == "file_write" || toolName == "file_edit" || toolName.contains("compose") -> OrbState.COMPOSING
    toolName.contains("hands") || toolName.contains("a11y") -> OrbState.WEAVING
    toolName.contains("solve") || toolName.contains("test") -> OrbState.SOLVING
    else -> OrbState.WORKING
}