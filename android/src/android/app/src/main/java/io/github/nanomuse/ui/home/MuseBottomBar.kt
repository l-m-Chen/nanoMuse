package io.github.nanomuse.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import io.github.nanomuse.ui.chat.NM_CHAT_COMPOSER_BOTTOM_GAP
import io.github.nanomuse.ui.common.NmGlass
import io.github.nanomuse.ui.common.NmSpring
import io.github.nanomuse.ui.common.nmCompactChrome
import io.github.nanomuse.ui.common.nmGlassPane
import io.github.nanomuse.ui.common.nmGlassRefraction
import io.github.nanomuse.ui.common.rememberNmReducedMotion
import kotlinx.coroutines.launch

/**
 * nanoMuse's bottom bar: one floating pane of glass, five glyphs, no labels.
 *
 * What changed in the Liquid Glass pass, and why:
 *
 *  • The blur is 10 dp, not 26. A wide radius turns the pane into a milky board;
 *    transparency has to come from the tint and the lens, not from smearing the
 *    backdrop into a flat wash.
 *  • The selected tab is no longer a disc that fades in per slot. One capsule
 *    *travels* between slots: its leading edge uses the spec'd dock spring
 *    (0.72 / 380), its trailing edge a softer one, so the glass stretches on the
 *    way and catches up on landing. Both edges are animated with `Animatable`,
 *    and the values are read only inside `graphicsLayer` — at 120 Hz the bar is
 *    not recomposed, only redrawn.
 *  • On Android 13+ the pane refracts: an AGSL lens bends the blurred backdrop
 *    inward at the rim and splits the channels by a hair (colour fringe), plus a
 *    Fresnel lift weighted to the top edge. API 31–32 keeps blur + rim + sheen.
 *    API 26–30 keeps the opaque fallback pane, so there is never a hole.
 *  • Press is a spring, not a colour swap: the glyph shrinks to 0.96 and the
 *    whole pane leans ≤ 5° toward the finger (`cameraDistance = 12 × density`),
 *    returning to rest on release.
 *  • When the system turns animations off, every spec collapses to `snap()` and
 *    the lean is disabled: end state, no travel.
 */
@Composable
fun MuseBottomBar(
    selected: HomeTab,
    onSelect: (HomeTab) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val glass = NmGlass.tokens
    val dark = NmGlass.dark
    val reduced = rememberNmReducedMotion()
    val haptics = LocalHapticFeedback.current
    val compact = nmCompactChrome()

    // nanoMuse: when the keyboard is up the pill gets out of the way — it
    // fades, because the composer above it has already moved up against the
    // IME and a full-height bar would cover the message being typed toward.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val pillAlpha by animateFloatAsState(
        targetValue = if (imeVisible && !reduced) 0f else 1f,
        animationSpec = if (reduced) snap<Float>() else NmSpring.panel,
        label = "nmPillIme",
    )

    // Follows the chat background, not the system setting: the app has its own
    // theme override and a custom canvas must stay exactly what the user picked.
    val chatBackground by io.github.nanomuse.ui.chat.rememberChatBackground()
    val chatCanvas = chatBackground.color(com.openminis.app.ui.theme.ChatColors)
    val window = LocalConfiguration.current
    val surroundExtent = maxOf(window.screenWidthDp, window.screenHeightDp).dp

    // Both radii come from the same two numbers: the pane's capsule is
    // height / 2, the indicator's is (height − 2 × inset) / 2. Deriving them
    // here means the two can never drift apart when one is retuned.
    val pillHeight = if (compact) COMPACT_PILL_HEIGHT else PILL_HEIGHT
    val inset = if (compact) COMPACT_PILL_INSET else PILL_INSET_V
    val tabHeight = pillHeight - inset * 2f
    val iconSize = if (compact) COMPACT_ICON_SIZE else ICON_SIZE
    val pillShape = RoundedCornerShape(percent = 50)

    // 3-D lean. Two springs, both tiny: horizontal tilt follows the finger,
    // vertical lean appears only while held.
    var tiltTarget by remember { mutableFloatStateOf(0f) }
    var touching by remember { mutableStateOf(false) }
    val tiltY by animateFloatAsState(
        targetValue = if (reduced) 0f else tiltTarget,
        animationSpec = if (reduced) snap<Float>() else NmSpring.indicator,
        label = "nmPillTiltY",
    )
    val leanX by animateFloatAsState(
        targetValue = if (reduced || !touching) 0f else TILT_X_DEG,
        animationSpec = if (reduced) snap<Float>() else NmSpring.press,
        label = "nmPillLeanX",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = if (compact) 6.dp else 12.dp)
            // The pill is as wide as the composer above it: the same 16 dp
            // margins ChatScreen gives the home composer, so the two capsules
            // stack with one edge. A wide screen caps it and centres it.
            .padding(horizontal = PILL_INSET),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer { alpha = pillAlpha }
                // widthIn before fillMaxWidth: the other way round the fill pins
                // the constraints and the cap has nothing to shrink.
                .widthIn(max = PILL_MAX_WIDTH)
                .fillMaxWidth()
                .height(pillHeight)
                // The chat surround stays outside the lean layer: it paints the
                // canvas around the pill, and rotating a screen-sized rect would
                // swing the visible corner of the page.
                .then(
                    if (selected == HomeTab.CHAT &&
                        (dark || chatBackground != io.github.nanomuse.ui.chat.ChatBackground.DEFAULT)
                    ) {
                        Modifier.chatNavPillSurround(
                            color = chatCanvas,
                            extent = surroundExtent,
                            topGap = NM_CHAT_COMPOSER_BOTTOM_GAP,
                        )
                    } else {
                        Modifier
                    },
                )
                .graphicsLayer {
                    rotationY = tiltY
                    rotationX = leanX
                    // 12 × density: a long lens, so the lean reads as depth
                    // rather than as the pane being skewed.
                    cameraDistance = 12f * density
                }
                // Clip first: it must wrap the haze drawing, otherwise the
                // blurred rect paints unclipped and the pill's ends look square.
                .clip(pillShape)
                // Refraction wraps the haze output: this layer's render effect
                // consumes exactly the blurred pixels drawn beneath it.
                .nmGlassRefraction(shape = pillShape, tokens = glass)
                .hazeEffect(state = hazeState) {
                    style = HazeStyle(
                        backgroundColor = glass.tint,
                        blurRadius = glass.blurRadius,
                        noiseFactor = glass.noise,
                        // Named explicitly: HazeStyle's twin constructor also
                        // takes a single `tint: HazeTint?`.
                        tints = emptyList(),
                        // Where blur cannot run (< API 31) Haze paints this
                        // instead: an opaque pane, never a transparent hole.
                        fallbackTint = HazeTint(glass.fallback),
                    )
                }
                // The pane's own finish — top sheen, lit rim, shaded bottom edge —
                // drawn under the glyphs and over the blur.
                .nmGlassPane(shape = pillShape, tokens = glass)
                // Tilt tracking runs on the initial pass and never consumes, so
                // the tabs underneath still receive their clicks.
                .pointerInput(reduced) {
                    if (reduced) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            if (change.pressed) {
                                touching = true
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val n = (change.position.x / w) * 2f - 1f
                                tiltTarget = n.coerceIn(-1f, 1f) * TILT_Y_DEG
                            } else {
                                touching = false
                                tiltTarget = 0f
                            }
                        }
                    }
                },
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = HORIZONTAL_EDGE, vertical = inset),
            ) {
                val slots = HomeTab.entries.size
                val density = LocalDensity.current
                val slotPx = with(density) { maxWidth.toPx() / slots }
                val selectedIndex = HomeTab.entries.indexOf(selected).coerceAtLeast(0)

                // Two edges, two springs. Travelling right, the *right* edge leads
                // with the spec'd dock spring and the left edge lags on a softer
                // one: the capsule stretches and then settles as it lands.
                val leftEdge = remember { Animatable(0f) }
                val rightEdge = remember { Animatable(0f) }
                var positioned by remember { mutableStateOf(false) }
                var lastSlotPx by remember { mutableFloatStateOf(0f) }

                LaunchedEffect(selectedIndex, slotPx, reduced) {
                    if (slotPx <= 0f) return@LaunchedEffect
                    val targetLeft = slotPx * selectedIndex
                    val targetRight = targetLeft + slotPx
                    val geometryChanged = slotPx != lastSlotPx
                    if (!positioned || reduced || geometryChanged) {
                        // First frame, a rotation, or motion switched off: land
                        // on the slot in one frame instead of sliding in.
                        leftEdge.snapTo(targetLeft)
                        rightEdge.snapTo(targetRight)
                        positioned = true
                        lastSlotPx = slotPx
                        return@LaunchedEffect
                    }
                    val movingRight = targetLeft > leftEdge.value
                    launch {
                        leftEdge.animateTo(
                            targetLeft,
                            if (movingRight) NmSpring.indicatorTrail else NmSpring.indicator,
                        )
                    }
                    launch {
                        rightEdge.animateTo(
                            targetRight,
                            if (movingRight) NmSpring.indicator else NmSpring.indicatorTrail,
                        )
                    }
                }

                // One tick as the pill crosses a slot. Small on purpose. A
                // remembered index keeps it quiet on first draw and on rotation,
                // where the pill snaps rather than travels.
                var settledIndex by remember { mutableIntStateOf(-1) }
                LaunchedEffect(selectedIndex) {
                    if (settledIndex >= 0 && settledIndex != selectedIndex) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    settledIndex = selectedIndex
                }

                val indicatorShape = RoundedCornerShape(percent = 50)
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(with(density) { slotPx.toDp() })
                        .height(tabHeight)
                        .graphicsLayer {
                            val l = leftEdge.value
                            val r = rightEdge.value
                            val base = slotPx.coerceAtLeast(1f)
                            // Centre stays the midpoint of the edges; the stretch
                            // is the edge span over one slot.
                            translationX = (l + r) * 0.5f - base * 0.5f
                            scaleX = ((r - l) / base).coerceIn(0.65f, 1.55f)
                        }
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    glass.indicatorFill,
                                    glass.indicatorFill.copy(alpha = glass.indicatorFill.alpha * 0.72f),
                                ),
                            ),
                            indicatorShape,
                        )
                        // 1 dp rim, white at the top: the indicator is glass too,
                        // it just has no backdrop of its own to refract.
                        .border(
                            1.dp,
                            Brush.verticalGradient(
                                listOf(glass.indicatorRimTop, glass.indicatorRimBottom),
                            ),
                            indicatorShape,
                        ),
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HomeTab.entries.forEach { tab ->
                        val isSelected = tab == selected
                        val interaction = remember { MutableInteractionSource() }
                        val pressed by interaction.collectIsPressedAsState()
                        val pressScale by animateFloatAsState(
                            targetValue = if (pressed && !reduced) PRESS_SCALE else 1f,
                            animationSpec = if (reduced) snap<Float>() else NmSpring.press,
                            label = "nmTabPress",
                        )
                        val tint by animateColorAsState(
                            targetValue = if (isSelected) glass.accent
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = if (reduced) snap<androidx.compose.ui.graphics.Color>()
                            else spring<androidx.compose.ui.graphics.Color>(
                                dampingRatio = 0.8f,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            label = "nmTabTint",
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                // A tab for TalkBack, with its state: the glyph alone
                                // would read as a plain button and the current one as
                                // any other.
                                .semantics { role = Role.Tab; this.selected = isSelected }
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    onClick = { onSelect(tab) },
                                )
                                .graphicsLayer {
                                    scaleX = pressScale
                                    scaleY = pressScale
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isSelected) tab.selectedIcon else tab.icon,
                                contentDescription = stringResource(tab.label),
                                tint = tint,
                                modifier = Modifier.size(iconSize),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The composer's horizontal margin in the home shell (ChatScreen, `nmPill`). */
private val PILL_INSET = 16.dp

/** Wider screens get a centred pill of this width, not a bar across the window. */
private val PILL_MAX_WIDTH = 420.dp

/** Pane height in portrait; the bar's capsule radius is half of it (29 dp). */
private val PILL_HEIGHT = 58.dp

/** Vertical inset inside the pane: 58 − 2 × 6 = 46 dp of content. */
private val PILL_INSET_V = 6.dp

/** A short window (a phone held sideways): the pane gets out of the way. */
private val COMPACT_PILL_HEIGHT = 46.dp
private val COMPACT_PILL_INSET = 5.dp

/** Edge of the tab strip inside the pane. */
private val HORIZONTAL_EDGE = 6.dp

private val ICON_SIZE = 26.dp
private val COMPACT_ICON_SIZE = 22.dp

/** Press travel for a glyph: deep enough to feel, shallow enough not to wobble. */
private const val PRESS_SCALE = 0.96f

/** Lean toward the finger, and back while held. Both are capped well under 6°. */
private const val TILT_Y_DEG = 5f
private const val TILT_X_DEG = -2.5f