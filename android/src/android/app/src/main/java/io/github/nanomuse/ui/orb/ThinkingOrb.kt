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
 * Coloured by state ([OrbPalette]): each animation state carries its own
 * hue, and the engine's per-dot light value shades it between a deep and a
 * bright variant of that hue, so the dots read as little lit spheres rather
 * than flat stamps. A soft radial halo sits behind the cluster. The mode
 * still follows the app's [MaterialTheme] colour scheme — dark surfaces get
 * bright ink, light surfaces deep ink — and a grey [accent] reproduces the
 * original monochrome look. Plain circle fills only, one shared clock, and
 * a static representative frame when the system asks for reduced motion
 * (animator duration scale = 0).
 *
 * Two tuned sizes ship: 20.dp for inline-text scale, 64.dp for
 * chat-avatar scale. Each carries its own dot count, dot size and speed
 * tuning — they are separate designs, not a scale factor.
 */

/** The static frame reduced-motion users see — same instant as the web port. */
private const val REDUCED_MOTION_T = 0.6

/**
 * The nanoMuse state palette: every orb state gets its own hue, so a glance
 * at the chat says what the agent is doing — blue-violet while it thinks,
 * teal while a shell runs, emerald while it browses, rose while it listens
 * (or waits for you), violet on the wire, orange weaving the screen, amber
 * writing files, fuchsia shaping media, sky solving. The hues are mid-light
 * so they read on both the black and the white chat wash.
 */
object OrbPalette {
    fun accentFor(state: OrbState): Color = when (state) {
        OrbState.BREATHING -> Color(0xFF6C8CFF) // thinking — periwinkle
        OrbState.WORKING -> Color(0xFF2DD4BF) // shell / execution — teal
        OrbState.SEARCHING -> Color(0xFF34D399) // browsing / scanning — emerald
        OrbState.LISTENING -> Color(0xFFFB7185) // voice / waiting for you — rose
        OrbState.CONNECTING -> Color(0xFFA78BFA) // network / MCP — violet
        OrbState.WEAVING -> Color(0xFFFB923C) // screen control / hands — orange
        OrbState.COMPOSING -> Color(0xFFFBBF24) // writing files / prose — amber
        OrbState.SHAPING -> Color(0xFFE879F9) // image / media — fuchsia
        OrbState.SOLVING -> Color(0xFF60A5FA) // tests / solving — sky
    }
}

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
    /**
     * Ink hue. Null (the default) takes the state's colour from [OrbPalette];
     * pass a [Color] to override, or [Color.Gray] for the classic monochrome.
     */
    accent: Color? = null,
    /** Soft radial halo behind the dots — the "lit from within" look. */
    glow: Boolean = true,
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

    val ink = accent ?: OrbPalette.accentFor(state)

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

    // Coloured ink endpoints, resolved once per composition: the engine's
    // per-dot light value (0..1, already polarity-mirrored for the surface)
    // slides between them, which is what gives the dots their shaded,
    // three-dimensional read. Grey endpoints reproduce the classic
    // monochrome look when a grey accent is passed.
    val deepInk = orbMix(ink, Color.Black, if (dark) 0.30f else 0.45f)
    val brightInk = orbMix(ink, Color.White, if (dark) 0.62f else 0.45f)
    val glowBrush = if (glow) {
        remember(ink, dark, sizePx) {
            androidx.compose.ui.graphics.Brush.radialGradient(
                colors = listOf(
                    ink.copy(alpha = if (dark) 0.26f else 0.12f),
                    ink.copy(alpha = 0f),
                ),
                center = androidx.compose.ui.geometry.Offset(sizePx / 2f, sizePx / 2f),
                radius = sizePx * 0.5f,
            )
        }
    } else {
        null
    }

    Canvas(
        modifier = modifier
            .size(size)
            .semantics {
                this.contentDescription = contentDescription ?: state.label
            },
    ) {
        // the halo first, so dots and lines sit on top of their own glow
        if (glowBrush != null) {
            drawCircle(brush = glowBrush, radius = sizePx * 0.5f, center = center)
        }
        // lines first, so nodes sit on top of their edges
        for (l in frame.lines) {
            drawLine(
                color = orbInk(l.white, dark, l.a, deepInk, brightInk),
                start = androidx.compose.ui.geometry.Offset((l.x1 * k).toFloat(), (l.y1 * k).toFloat()),
                end = androidx.compose.ui.geometry.Offset((l.x2 * k).toFloat(), (l.y2 * k).toFloat()),
                strokeWidth = (l.w * k).toFloat(),
            )
        }
        // dots are already z-sorted into draw order by the engine
        for (d in frame.dots) {
            drawCircle(
                color = orbInk(d.white, dark, d.a, deepInk, brightInk),
                radius = (d.r * k).toFloat(),
                center = androidx.compose.ui.geometry.Offset((d.x * k).toFloat(), (d.y * k).toFloat()),
            )
        }
    }
}

/**
 * Ink mapping. The engine's light value `white` (0..1) is mirrored for the
 * surface polarity and quantised to 8-bit exactly like the canvas painter
 * does, so all platforms land on the same shade; the grey result then slides
 * between [deepInk] and [brightInk] instead of grey-on-grey, which keeps the
 * shading but tints it. A grey accent reproduces the classic monochrome orb.
 */
private fun orbInk(
    white: Double,
    dark: Boolean,
    alpha: Double,
    deepInk: Color,
    brightInk: Color,
): Color {
    val w = min(1.0, max(0.0, white))
    val g = Math.floor((if (dark) 1 - w else w) * 255 + 0.5) / 255.0
    val gf = g.toFloat()
    // dark surface: high g = bright ink; light surface: high g = deep ink.
    val c = if (dark) {
        orbMix(deepInk, brightInk, gf)
    } else {
        orbMix(brightInk, deepInk, gf)
    }
    return c.copy(alpha = alpha.toFloat())
}

/** Straight-line mix of two colours in straight-alpha RGB (f=0 → a, f=1 → b). */
private fun orbMix(a: Color, b: Color, f: Float): Color {
    val t = f.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
        alpha = 1f,
    )
}

/**
 * Map a running tool to the state whose animation matches what it does.
 * Used by the chat's tool pills and floating status bar, which know the
 * tool's name while it runs. Covers every tool family the agent dispatches:
 * shell and anything unclassified orbit ([OrbState.WORKING]), browsing and
 * file scanning spin the globe, file writes and prose compose ribbons, the
 * wire connects, the screen weaves, media shapes, tests solve, and voices
 * (and waiting-for-you) listen.
 */
fun orbStateForTool(toolName: String): OrbState {
    val t = toolName.lowercase()
    return when {
        // Memory — recalling and storing: a calm breathing ring. Checked
        // before the writing rules below so memory_write does not read as
        // "write".
        t.contains("memory") -> OrbState.BREATHING
        // The web: browsing, crawling, searching, fetching pages.
        t.contains("browser") || t.contains("search") || t.contains("crawl") ||
            t.contains("scrape") || t.contains("fetch") -> OrbState.SEARCHING
        // Sound in or out: speech recognition, TTS, transcription, audio.
        t.contains("speech") || t.contains("mic") || t.contains("voice") ||
            t.contains("audio") || t.contains("speak") || t.contains("transcri") -> OrbState.LISTENING
        // Plumbing: MCP servers, connections, sync, relays, networks.
        t.contains("mcp") || t.contains("connect") || t.contains("sync") ||
            t.contains("relay") || t.contains("network") -> OrbState.CONNECTING
        // Making things visible: image, video, avatar, media, rendering.
        t.contains("image") || t.contains("media") || t.contains("avatar") ||
            t.contains("video") || t.contains("photo") || t.contains("render") -> OrbState.SHAPING
        // Writing and planning: editors, composers, calendar, alarms, timers,
        // reminders — anything that puts a plan or a document into the world.
        t.contains("file_write") || t.contains("file_edit") || t.contains("compose") ||
            t.contains("write") || t.contains("edit") || t.contains("alarm") ||
            t.contains("calendar") || t.contains("schedule") || t.contains("timer") ||
            t.contains("remind") -> OrbState.COMPOSING
        // Driving the screen: hands, accessibility, UI automation.
        t.contains("hands") || t.contains("a11y") || t.contains("screen") ||
            t.contains("accessibility") -> OrbState.WEAVING
        // Reasoning and verification: solvers, tests, checks.
        t.contains("solve") || t.contains("test") || t.contains("verify") -> OrbState.SOLVING
        // The shell and the sandbox — the orbits, the general "the machine
        // is working" state.
        t.contains("shell") || t.contains("exec") || t.contains("terminal") ||
            t.contains("command") || t.contains("sandbox") -> OrbState.WORKING
        // Reading, and everything not yet named: the default orbits.
        else -> OrbState.WORKING
    }
}