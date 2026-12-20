package io.github.nanomuse.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// ══════════════════════════════════════════════════════════════════════════
// nanoMuse · arrivals
//
// One arrival recipe for every bubble, card and caption: a gentle spring lifts
// the element 8 dp into place while it fades in. Springs, not tweens — when a
// fast scroll drags an exiting row under an entering one, the spring is simply
// re-targeted; a tween has to be cancelled and restarted, and that restart is
// exactly the jank a fast finger notices.
//
// Reduced motion: the element lands at its end state in the first frame.
// Nothing travels, nothing fades.
// ══════════════════════════════════════════════════════════════════════════

/**
 * Fades and lifts [content] in during its first composition, then stays out of
 * the way. Deliberately *no* exit animation: under a fast scroll rows should
 * leave instantly — an animated exit fights the scroll position.
 */
@Composable
fun NmArrival(
    modifier: Modifier = Modifier,
    distanceDp: Float = 8f,
    content: @Composable () -> Unit,
) {
    val reduced = rememberNmReducedMotion()
    val alpha = remember { Animatable(if (reduced) 1f else 0f) }
    val offset = remember { Animatable(if (reduced) 0f else 1f) }
    LaunchedEffect(reduced) {
        if (reduced) {
            alpha.snapTo(1f)
            offset.snapTo(0f)
            return@LaunchedEffect
        }
        if (alpha.value > 0.99f && offset.value == 0f) return@LaunchedEffect
        coroutineScope {
            launch { alpha.animateTo(1f, NmSpring.gentle) }
            launch { offset.animateTo(0f, NmSpring.gentle) }
        }
    }
    val distancePx = with(LocalDensity.current) { distanceDp.dp.toPx() }
    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha.value
            translationY = offset.value * distancePx
        },
        content = content,
    )
}

/**
 * Press feedback for an element that already has its own click handling
 * (bubbles, cards): scale to [scale] while held, spring back on release.
 * Reads only in the draw pass. Pair with an `indication = null` clickable.
 */
@Composable
fun Modifier.nmPressScale(
    pressed: Boolean,
    scale: Float = 0.97f,
): Modifier {
    val reduced = rememberNmReducedMotion()
    val s = remember { Animatable(1f) }
    LaunchedEffect(pressed, reduced) {
        s.animateTo(
            if (pressed && !reduced) scale else 1f,
            if (pressed) NmSpring.press else NmSpring.release,
        )
    }
    return this.graphicsLayer {
        scaleX = s.value
        scaleY = s.value
    }
}