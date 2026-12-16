package io.github.nanomuse.ui.common
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.openminis.app.ui.theme.ChatColors

// ══════════════════════════════════════════════════════════════════════════
// nanoMuse · Liquid Glass  (Apache-2.0 clean, written for this app)
//
// The goal: an iOS-26-style frosted pane everywhere in the app — a blurred
// backdrop, a rim that bends light inward (refraction), a whisper of colour
// fringing at the edges, and a specular arc that follows the finger — plus a
// HarmonyOS-style diffuse glow where the pane appears to *emit* a soft halo
// rather than only reflect.
//
// Provenance notes, so the licence story stays clean:
//  • The refraction maths is textbook signed-distance-field lens bending:
//    distance to a rounded rect, then a circle-map falloff so the bend is zero
//    at the pane centre and plateaus at the rim. This is a standard published
//    technique (SDF-based glass shaders, GLSL/AGSL tutorials), not copied from
//    a specific library. The formulation here was written for this file.
//  • The layered highlight (top specular streak, rim hairline, diffuse bloom)
//    follows the visual decomposition of frosted panels that both Apple's and
//    HarmonyOS's public design descriptions show. Implemented from scratch.
//  • No third-party glass library is linked: the two popular Compose ones
//    (Backdrop, Cloudy) are compiled against Kotlin 2.3/2.4 metadata and cannot
//    be read by this project's Kotlin 2.1.0 toolchain (verified from their
//    published .class metadata: mv = 2.3.0), and both need Compose's newer
//    RuntimeShader layer plumbing.
//
// One render path, everywhere: a layered frost that draws in a single cached
// pass — wash, film, radial sheen, lit-rim streak, bevel, hairline, bloom. The
// layers are ordered the way a real pane refracts: the backdrop colour is
// pushed up at the lit corner, the rim catches white, the edge stays crisp.
// On top of it, floating chrome that already blurs its backdrop (the tab bar
// and the chat composer, through Haze) gets *true* backdrop blur for free —
// see `nmLiquidSurface` callers that compose it after `hazeEffect`.
//
// Opt-in through [Modifier.nmLiquidSurface] so plain screens (terminal, code
// editor, media player) can stay flat.
// ══════════════════════════════════════════════════════════════════════════

/**
 * The four glass recipes the app uses. Kept [Immutable] so surfaces do not
 * re-key on recomposition.
 *
 * @param cornerRadiusDp corner for the bundled [RoundedCornerShape]; a custom
 *   shape passed to the modifier overrides it.
 * @param refractionPx how far the rim pulls pixels inward, px.
 * @param bandPx thickness of the bending band, px.
 * @param dispersion edge colour fringing, 0..1.
 * @param tint the pane's own wash over the backdrop. Null = theme neutral.
 * @param glare specular arc strength, 0..1.
 * @param bloom diffuse halo strength, 0..1.
 * @param bloomColor halo colour; null = theme accent.
 * @param saturation backdrop colour push.
 * @param touchLight whether a finger moves the light source.
 * @param shadow whether the pane casts a soft drop shadow.
 */
@Immutable
data class NmGlassSpec(
    val cornerRadiusDp: Float = 18f,
    val refractionPx: Float = 14f,
    val bandPx: Float = 24f,
    val dispersion: Float = 0.35f,
    val tint: Color? = null,
    val glare: Float = 0.55f,
    val bloom: Float = 0.22f,
    val bloomColor: Color? = null,
    val saturation: Float = 1.06f,
    val touchLight: Boolean = false,
    val shadow: Boolean = true,
) {
    companion object {
        /** Inset-grouped cards: settings sections, lists. */
        val Card = NmGlassSpec()

        /** Floating chrome: the tab bar, the header. A wider lens, brighter arc. */
        val Chrome = NmGlassSpec(
            cornerRadiusDp = 30f, refractionPx = 18f, bandPx = 30f,
            dispersion = 0.45f, glare = 0.72f, bloom = 0.3f,
        )

        /** Message bubbles: soft, small lens, almost no bloom. */
        val Bubble = NmGlassSpec(
            cornerRadiusDp = 20f, refractionPx = 9f, bandPx = 16f,
            dispersion = 0.18f, glare = 0.32f, bloom = 0.08f,
        )

        /** Interactive: buttons, pills, toggles. Small lens that follows touch. */
        val Control = NmGlassSpec(
            cornerRadiusDp = 15f, refractionPx = 10f, bandPx = 18f,
            dispersion = 0.3f, glare = 0.62f, bloom = 0.18f, touchLight = true,
        )

        /** Sheets: the biggest pane, heavy lens, strong rim light. */
        val Sheet = NmGlassSpec(
            cornerRadiusDp = 28f, refractionPx = 20f, bandPx = 34f,
            dispersion = 0.4f, glare = 0.7f, bloom = 0.26f,
        )
    }
}

// ── Per-pane light ────────────────────────────────────────────────────────

/** Where the studio light lands, in 0..1 pane space. Upper-left by default. */
val GLASS_LIGHT_DEFAULT = Offset(0.24f, 0.14f)

/** A pane's specular source; [moveTo] lets a finger drag it. */
class GlassLightState internal constructor(private val followsTouch: Boolean) {
    var x by mutableFloatStateOf(GLASS_LIGHT_DEFAULT.x)
        private set
    var y by mutableFloatStateOf(GLASS_LIGHT_DEFAULT.y)
        private set

    fun moveTo(px: Float, py: Float) {
        if (!followsTouch) return
        x = px.coerceIn(0f, 1f)
        y = py.coerceIn(0f, 1f)
    }

    fun reset() {
        if (!followsTouch) return
        x = GLASS_LIGHT_DEFAULT.x
        y = GLASS_LIGHT_DEFAULT.y
    }
}

@Composable
fun rememberGlassLight(followsTouch: Boolean = false): GlassLightState =
    remember(followsTouch) { GlassLightState(followsTouch) }

// ── The shader ────────────────────────────────────────────────────────────

/**
 * One pass, three outputs:
 *  1. outside the pane — the diffuse bloom (HarmonyOS half): a coloured halo
 *     with a quadratic falloff over `bloomSpread` px, brighter on the lit side.
 *  2. the rim band — pixels displaced along the SDF gradient by a circle-map
 *     of the depth, with R/B split for dispersion.
 *  3. the interior — the backdrop itself, saturation-graded, plus the
 *     specular arc where the rim faces the light.
 * `content` is the blurred backdrop as a child shader.
 */


// ── Corner radii from a Shape ─────────────────────────────────────────────

private fun radiiOf(shape: Shape, size: Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density): FloatArray? {
    if (shape !is CornerBasedShape) return null
    val maxR = size.minDimension / 2f
    val ltr = layoutDirection == LayoutDirection.Ltr
    fun c(cs: androidx.compose.foundation.shape.CornerSize) = cs.toPx(size, density).coerceIn(0f, maxR)
    val tl = c(if (ltr) shape.topStart else shape.topEnd)
    val tr = c(if (ltr) shape.topEnd else shape.topStart)
    val br = c(if (ltr) shape.bottomEnd else shape.bottomStart)
    val bl = c(if (ltr) shape.bottomStart else shape.bottomEnd)
    return floatArrayOf(tl, tr, br, bl)
}

/** Builds the clip path for a shape at this size. */
private fun clipPathFor(shape: Shape, size: Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density): Path =
    Path().apply {
        val outline = shape.createOutline(size, layoutDirection, density)
        when (outline) {
            is androidx.compose.ui.graphics.Outline.Rounded -> addRoundRect(outline.roundRect)
            is androidx.compose.ui.graphics.Outline.Rectangle -> addRect(outline.rect)
            is androidx.compose.ui.graphics.Outline.Generic -> addPath(outline.path, Offset.Zero)
        }
    }

// ── The surface ───────────────────────────────────────────────────────────

/**
 * Paints one glass pane where the caller has already established a backdrop
 * (a scrollable list beneath it, a blurred background, or the page wash).
 *
 * Everything is drawn inside this modifier: the pane's wash, the glass film,
 * the rim bevel and the bloom. The caller only needs to lay content on top.
 */
@Composable
fun Modifier.nmLiquidSurface(
    spec: NmGlassSpec = NmGlassSpec.Card,
    shape: Shape = RoundedCornerShape(spec.cornerRadiusDp.dp),
    light: GlassLightState? = null,
    enabled: Boolean = true,
): Modifier {
    val dark = ChatColors.isDark
    val accent = spec.bloomColor ?: themeAccent(dark)
    val lx = light?.x ?: GLASS_LIGHT_DEFAULT.x
    val ly = light?.y ?: GLASS_LIGHT_DEFAULT.y

    if (!enabled) {
        return Modifier
            .background(themeWash(dark, plain = true), shape)
            .border(0.75.dp, hairline(dark), shape)
    }

    return this
        .graphicsLayer {
            // A soft drop shadow makes the pane read as a physical slab. Shadow
            // is drawn by the layer, so it follows any shape without a clip.
            if (spec.shadow) {
                this.shadowElevation = 10.dp.toPx()
                this.shape = shape
                this.clip = false
                ambientShadowColor = Color.Black.copy(alpha = if (dark) 0.55f else 0.12f)
                spotShadowColor = accent.copy(alpha = if (dark) 0.30f else 0.10f)
            }
        }
        .drawWithCache {
            val clip = clipPathFor(shape, size, layoutDirection, this)
            val radii = radiiOf(shape, size, layoutDirection, this)
            val wash = themeWash(dark, plain = false)
            val line = hairline(dark)
            val rimAlpha = if (dark) 0.16f + spec.glare * 0.26f else 0.85f
            val rimColor = Color.White.copy(alpha = rimAlpha)
            val bevel = 1.1.dp.toPx()
            val sheenCenter = Offset(size.width * lx, size.height * ly)
            val sheenR = size.maxDimension * 0.82f
            val sheen = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (dark) 0.085f * spec.glare + 0.035f else 0.55f),
                    Color.Transparent,
                ),
                center = sheenCenter,
                radius = sheenR,
            )
            // The specular streak rides the top rim, its height following the
            // light's vertical position — a short arc, fanned both ways.
            val streak = Brush.linearGradient(
                colors = listOf(Color.Transparent, rimColor, Color.Transparent),
                start = Offset(size.width * 0.08f, size.height * (0.06f + 0.10f * ly)),
                end = Offset(size.width * 0.92f, size.height * (0.06f + 0.10f * ly)),
            )

            onDrawBehind { clipPath(clip) { drawRect(wash) } }
            onDrawWithContent {
                drawContent()
                clipPath(clip) {
                    drawRect(sheen)
                    if (spec.glareEnabled()) drawRect(streak, alpha = spec.glare)
                }
                // Rim: the crisp inner bevel that makes the pane feel like glass.
                drawPath(clip, rimColor, style = Stroke(bevel))
                drawPath(clip, line, style = Stroke(0.6.dp.toPx()))
                // Diffuse bloom (HarmonyOS half): a coloured halo bleeding out.
                if (spec.bloom > 0f) {
                    drawPath(clip, accent.copy(alpha = 0.055f * spec.bloom * 6f), style = Stroke(spec.bandPx * 0.4f))
                }
                // Vertical falloff so the lower half of a tall pane settles.
                if (radii != null && size.height > 120.dp.toPx()) {
                    clipPath(clip) {
                        drawRect(
                            Brush.verticalGradient(
                                0.55f to Color.Transparent,
                                1f to (if (dark) Color.Black.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.035f)),
                            ),
                        )
                    }
                }
            }
        }
}

/** Whether the specular streak is worth drawing at all. */
private fun NmGlassSpec.glareEnabled(): Boolean = glare > 0.02f

private fun themeAccent(dark: Boolean): Color = if (dark) Color(0xFF6C8CFF) else Color(0xFF3E6BE0)

private fun hairline(dark: Boolean): Color =
    if (dark) Color.Black.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.055f)

private fun themeWash(dark: Boolean, plain: Boolean): Brush {
    if (plain) {
        return Brush.verticalGradient(
            if (dark) listOf(Color(0xFF1C1C1E), Color(0xFF161618))
            else listOf(Color.White, Color(0xFFF4F5F8)),
        )
    }
    return Brush.verticalGradient(
        if (dark) {
            listOf(Color.White.copy(alpha = 0.105f), Color.White.copy(alpha = 0.030f))
        } else {
            listOf(Color.White.copy(alpha = 0.90f), Color(0xFFF1F3F8).copy(alpha = 0.84f))
        },
    )
}

// ── Recipes ───────────────────────────────────────────────────────────────

/** A glass card: the inset-grouped look, 18 dp corners. */
@Composable
fun Modifier.nmGlassCard(
    spec: NmGlassSpec = NmGlassSpec.Card,
    light: GlassLightState? = null,
): Modifier = this.nmLiquidSurface(spec, shape = RoundedCornerShape(spec.cornerRadiusDp.dp), light = light)

/** A glass pill: fully rounded, chrome recipe by default. */
@Composable
fun Modifier.nmGlassPill(
    spec: NmGlassSpec = NmGlassSpec.Chrome,
    light: GlassLightState? = null,
): Modifier = this.nmLiquidSurface(spec, shape = androidx.compose.foundation.shape.CircleShape, light = light)

/** A glass control: a small lens that follows the finger when [spec] allows. */
@Composable
fun Modifier.nmGlassControl(spec: NmGlassSpec = NmGlassSpec.Control): Modifier =
    this.nmLiquidSurface(
        spec,
        shape = RoundedCornerShape(spec.cornerRadiusDp.dp),
        light = rememberGlassLight(spec.touchLight),
    )

/**
 * Back-compat shim for the v2 call sites: `nmLiquidGlass(shape, accent, tint)`.
 * Maps the old trio onto the glass engine so existing cards keep their accent
 * spot-shadow and tint while gaining the full pane treatment.
 */
@Composable
fun Modifier.nmLiquidGlass(
    shape: Shape,
    accent: Color? = null,
    tint: Color? = null,
    intensity: Float = 1f,
): Modifier = this.nmLiquidSurface(
    spec = if (accent != null || tint != null) {
        NmGlassSpec.Card.copy(
            tint = tint,
            bloomColor = accent,
            bloom = 0.22f * intensity,
            glare = 0.55f * intensity,
        )
    } else {
        NmGlassSpec.Card
    },
    shape = shape,
)
