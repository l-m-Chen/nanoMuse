package io.github.nanomuse.ui.common

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

// ══════════════════════════════════════════════════════════════════════════
// nanoMuse · motion
//
// Every spring in the app comes from here, so two panes never move with two
// different feels. Springs only: a tween has a duration, and a duration makes an
// animation feel mechanical the moment it is interrupted (which is every time a
// finger touches the screen mid-flight). Springs are physics — they inherit
// velocity and can be re-targeted without a restart.
//
// Reading values: animate into `graphicsLayer {}` / `drawBehind {}` lambdas
// wherever possible. A value read during composition recomposes the whole tree
// at 120 Hz.
// ══════════════════════════════════════════════════════════════════════════

object NmSpring {
    /** Press-down. Quick, just under-damped, so the release reads as a bounce. */
    val press = spring<Float>(dampingRatio = 0.55f, stiffness = 700f)

    /** Release, carrying the press velocity into the bounce. */
    val release = spring<Float>(dampingRatio = 0.86f, stiffness = 420f)

    /** Dock indicator travel: the leading edge of the capsule (spec 0.72 / 380). */
    val indicator = spring<Float>(dampingRatio = 0.72f, stiffness = 380f)

    /** The trailing edge: softer, so the capsule stretches and catches up. */
    val indicatorTrail = spring<Float>(dampingRatio = 0.86f, stiffness = 300f)

    /** Arrivals that should be felt, not watched: bubbles, rows, captions. */
    val gentle = spring<Float>(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow)

    /** Panels and sheets: 240–320 ms of travel, interruptible at any frame. */
    val panel = spring<Float>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)

    /** Dialogs: 320–450 ms, a little softer at the end. */
    val dialog = spring<Float>(dampingRatio = 0.82f, stiffness = 320f)

    /** Hops and pops: the avatar's mood change, a heart. */
    val hop = spring<Float>(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium)

    /** Slow, barely visible breathing. */
    val breath = spring<Float>(dampingRatio = 1f, stiffness = 40f)
}

/** Timings that genuinely need a duration (staggered delays, fade-outs). */
object NmTime {
    /** Micro-interactions: 120–200 ms. */
    const val MICRO_MS = 160

    /** Panels: 240–320 ms. */
    const val PANEL_MS = 280

    /** Dialogs: 320–450 ms. */
    const val DIALOG_MS = 380
}

/** Animation scale the system asks for: 0 means "no motion, show the end state". */
private fun reducedMotionAt(context: Context): Boolean {
    val resolver = context.contentResolver
    val animator = Settings.Global.getFloat(
        resolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
    val transition = Settings.Global.getFloat(
        resolver,
        Settings.Global.TRANSITION_ANIMATION_SCALE,
        1f,
    )
    return animator == 0f || transition == 0f
}

/**
 * True when the user turned animations off (Developer options → Animator
 * duration scale = off, or an accessibility service that does the same).
 *
 * Callers must still animate *something*: swap their spec for `snap()` so the
 * element lands on its end state in one frame. Anything that would otherwise
 * travel, tilt or scale must simply stay still.
 */
@Composable
fun rememberNmReducedMotion(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var reduced by remember { mutableStateOf(reducedMotionAt(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                reduced = reducedMotionAt(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return reduced
}