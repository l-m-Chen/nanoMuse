package io.github.nanomuse.ui.common

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.openminis.app.ui.theme.ChatColors

// ══════════════════════════════════════════════════════════════════════════
// nanoMuse · Liquid Glass design tokens
//
// One place for every number the glass uses. Screens read `NmGlass.tokens`
// instead of hand-typing alpha values, so a change to the recipe changes the
// whole app at once. Two recipes: [NmGlassTokens.Light] and [.Dark], picked by
// the *chat palette* (the app has its own theme override), never by
// isSystemInDarkTheme().
//
// The material is five parts, and a pane is only glass when all five are there:
//   1. a translucent tint over the backdrop      (tint / fallback)
//   2. a real backdrop blur                       (blurRadius, via Haze)
//   3. a top highlight                            (topSheen)
//   4. a hairline rim that catches light          (rimTop → rimBottom)
//   5. layered depth: a shaded bottom edge, no grey slab shadow
//
// Numbers follow Apple's Liquid Glass reading, not a frosted panel: the blur
// stays small (5–12 dp). A big radius turns the pane into a milky board and the
// transparency has to be faked with tint instead of earned through refraction.
// ══════════════════════════════════════════════════════════════════════════

@Immutable
data class NmGlassTokens(
    /** Backdrop blur for floating chrome. Kept small on purpose (5–12 dp). */
    val blurRadius: Dp,
    /** The pane's own wash over the blurred backdrop. Dark: #000 24%, light: #fff 34%. */
    val tint: Color,
    /** What Haze paints where blur cannot run (API < 31): an opaque pane, never a hole. */
    val fallback: Color,
    /** Rim hairline, top → bottom. The top edge is what catches the light. */
    val rimTop: Color,
    val rimBottom: Color,
    /** Inner sheen along the top edge. */
    val topSheen: Color,
    /** Shaded bottom edge that gives the pane thickness without a grey shadow. */
    val bottomShade: Color,
    /** Refraction pull at the rim for the outer pane, in dp (the 24 dp lens). */
    val refractionDp: Float,
    /** Thickness of the bending band, in multiples of the refraction pull. */
    val bandRatio: Float,
    /** Edge colour fringing, 0..1. */
    val dispersion: Float,
    /** Fresnel rim light. Light theme keeps this low: a strong rim only reaches
     *  ~20 dp in from the edge and reads as a full-width dark band in the middle. */
    val fresnel: Float,
    /** Indicator glass: 13% of the theme accent, a white rim, no shadow. */
    val indicatorFill: Color,
    val indicatorRimTop: Color,
    val indicatorRimBottom: Color,
    /** Indicator refraction pull, in dp (12–16 dp). */
    val indicatorRefractionDp: Float,
    /** Theme accent used by glows and focus rings. */
    val accent: Color,
    /** Haze grain. A trace keeps a blurred flat area from banding. */
    val noise: Float,
) {
    companion object {
        /** Light: a pane of clear glass over a bright page. */
        val Light = NmGlassTokens(
            blurRadius = 10.dp,
            tint = Color(0x57FFFFFF),
            fallback = Color(0xF2F7F7FA),
            rimTop = Color(0xD9FFFFFF),
            rimBottom = Color(0x2EFFFFFF),
            topSheen = Color(0x33FFFFFF),
            bottomShade = Color(0x12000000),
            refractionDp = 24f,
            bandRatio = 1.15f,
            dispersion = 0.42f,
            fresnel = 0.10f,
            indicatorFill = Color(0x22015CFB),
            indicatorRimTop = Color(0xD9FFFFFF),
            indicatorRimBottom = Color(0x40FFFFFF),
            indicatorRefractionDp = 14f,
            accent = Color(0xFF3E6BE0),
            noise = 0.02f,
        )

        /** Dark: smoke, lit from the upper left. */
        val Dark = NmGlassTokens(
            blurRadius = 10.dp,
            tint = Color(0x3D000000),
            fallback = Color(0xF21C1C1E),
            rimTop = Color(0x52FFFFFF),
            rimBottom = Color(0x14FFFFFF),
            topSheen = Color(0x1FFFFFFF),
            bottomShade = Color(0x33000000),
            refractionDp = 24f,
            bandRatio = 1.15f,
            dispersion = 0.55f,
            fresnel = 0.22f,
            indicatorFill = Color(0x226C8CFF),
            indicatorRimTop = Color(0x8AFFFFFF),
            indicatorRimBottom = Color(0x1FFFFFFF),
            indicatorRefractionDp = 14f,
            accent = Color(0xFF6C8CFF),
            noise = 0.08f,
        )
    }
}

/**
 * Set by any screen that wants a bespoke recipe (a tinted sheet, a darker rail).
 * Left null, tokens follow the chat palette.
 */
val LocalNmGlassTokens = staticCompositionLocalOf<NmGlassTokens?> { null }

object NmGlass {
    val tokens: NmGlassTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalNmGlassTokens.current
            ?: if (ChatColors.isDark) NmGlassTokens.Dark else NmGlassTokens.Light

    val dark: Boolean
        @Composable
        @ReadOnlyComposable
        get() = ChatColors.isDark
}

/**
 * Compact chrome: a short window (a phone in landscape, a split-screen half).
 * Read from the adaptive window size, not `LocalConfiguration.orientation` —
 * a foldable in a split window is "portrait" while being short.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun nmCompactChrome(): Boolean {
    val density = LocalDensity.current
    val height = with(density) { currentWindowSize().height.toDp() }
    return height < 480.dp
}

/**
 * The pane's finish: a top sheen, a lit rim and a shaded bottom edge. Painted
 * *over* the blurred backdrop and *under* the content, so it never sits between
 * the blur and the pixels it samples.
 */
fun Modifier.nmGlassPane(
    shape: Shape,
    tokens: NmGlassTokens,
    sheen: Float = 1f,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, LayoutDirection.Ltr, this@drawWithCache)
    val clip = Path().apply {
        when (outline) {
            is androidx.compose.ui.graphics.Outline.Rounded -> addRoundRect(outline.roundRect)
            is androidx.compose.ui.graphics.Outline.Rectangle -> addRect(outline.rect)
            is androidx.compose.ui.graphics.Outline.Generic -> addPath(outline.path)
        }
    }
    val corner = if (outline is androidx.compose.ui.graphics.Outline.Rounded) {
        outline.roundRect.topLeftCornerRadius
    } else {
        CornerRadius(0f, 0f)
    }
    val sheenBrush = Brush.verticalGradient(
        0f to tokens.topSheen.copy(alpha = tokens.topSheen.alpha * sheen),
        0.55f to Color.Transparent,
        0.86f to Color.Transparent,
        1f to tokens.bottomShade,
    )
    val rimBrush = Brush.verticalGradient(
        colors = listOf(tokens.rimTop, tokens.rimBottom),
    )
    // Drawn behind the content: the pane's finish must never sit on the glyphs.
    onDrawBehind {
        clipPath(clip) {
            drawRect(sheenBrush)
        }
        val inset = 0.5.dp.toPx()
        drawRoundRect(
            brush = rimBrush,
            topLeft = Offset(inset, inset),
            size = Size(
                (size.width - inset * 2f).coerceAtLeast(0f),
                (size.height - inset * 2f).coerceAtLeast(0f),
            ),
            cornerRadius = corner,
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}