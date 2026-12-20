package io.github.nanomuse.ui.common

import android.annotation.SuppressLint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp

// ══════════════════════════════════════════════════════════════════════════
// nanoMuse · refraction
//
// The part of glass that tint cannot fake. Pixels near the rim are pulled
// inward, so the pane behaves like a thick lens: the backdrop compresses at the
// edge and stays true in the middle. Three channels are displaced by slightly
// different amounts, which leaves a faint colour fringe; a Fresnel term lifts
// the rim, biased toward the top where the light comes from.
//
// AGSL runs on Android 13 (API 33) and up. Below that the modifier is a no-op
// and the pane is finished by tint + rim + sheen alone — the API 26–30 path.
// The shader object is created once per pane and only its uniforms move; it is
// never rebuilt per frame.
//
// Technique: signed-distance lens bending, standard in glass shader work.
// Formulation written for this app; the reference implementation that informed
// it is Kizaki Works' compose-liquid-glass (MIT).
// ══════════════════════════════════════════════════════════════════════════

private const val NM_REFRACTION_SHADER = """
    uniform shader content;
    uniform float2 uSize;
    uniform float uRadius;
    uniform float uBand;
    uniform float uDisp;
    uniform float uFresnel;

    float nmSd(float2 p, float2 halfSize, float r) {
        float2 q = abs(p) - halfSize + r;
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    }

    half4 main(float2 fragCoord) {
        float2 halfSize = uSize * 0.5;
        float2 p = fragCoord - halfSize;
        float d = nmSd(p, halfSize, uRadius);
        if (d > 0.0) {
            return half4(0.0);
        }
        // One pixel of coverage at the boundary; without it the rim staircases.
        float edge = 1.0 - smoothstep(-1.2, 0.0, d);

        // Bend grows toward the rim and plateaus: quadratic keeps the middle of
        // the pane optically flat, so text behind glass stays readable.
        float t = clamp(-d / uBand, 0.0, 1.0);
        float bend = (1.0 - t) * (1.0 - t);

        // Outward normal of the rounded rect (corner arc or flat edge).
        float2 q = abs(p) - halfSize + uRadius;
        float2 n;
        if (q.x > 0.0 && q.y > 0.0) {
            n = normalize(sign(p) * q);
        } else if (q.x > q.y) {
            n = float2(sign(p.x), 0.0);
        } else {
            n = float2(0.0, sign(p.y));
        }

        // Pull inward: sampling outside the layer would return transparent and
        // premultiply into a dark fringe.
        float2 disp = -n * bend * uDisp;
        half3 col;
        col.r = content.eval(fragCoord + disp * 1.06).r;
        col.g = content.eval(fragCoord + disp).g;
        col.b = content.eval(fragCoord + disp * 0.94).b;

        // Light bias: the top rim catches more than the bottom.
        float topBias = 0.62 + 0.38 * clamp(-p.y / halfSize.y, -1.0, 1.0);
        float rim = bend * uFresnel * topBias;
        float hairline = 1.0 - smoothstep(0.8, 2.5, -d);
        col += half3(rim + hairline * uFresnel * 0.45 * topBias);

        return half4(col * edge, edge);
    }
"""

/**
 * Bends the backdrop under a pane. Apply **outside** the haze effect in the
 * modifier chain (this graphics layer then wraps the blurred output), or it
 * refracts nothing.
 */
@SuppressLint("NewApi") // guarded below: shader is null below API 33
@Composable
fun Modifier.nmGlassRefraction(
    shape: Shape,
    tokens: NmGlassTokens,
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    // GraphicsLayerScope has no layoutDirection; capture it in composition.
    val layoutDirection = LocalLayoutDirection.current
    val bandPx = with(density) { (tokens.refractionDp * tokens.bandRatio).dp.toPx() }
    val dispPx = with(density) { (tokens.refractionDp * 0.42f).dp.toPx() }
    val fresnel = tokens.fresnel

    // The shader is created once. Lint cannot see that a non-null shader implies
    // API 33, so the version check is repeated at the use site.
    val shader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember { RuntimeShader(NM_REFRACTION_SHADER) }
    } else {
        null
    }

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || shader == null) return this

    return this.graphicsLayer {
        val outline = shape.createOutline(size, layoutDirection, this)
        val radius = if (outline is Outline.Rounded) {
            outline.roundRect.topLeftCornerRadius.x.coerceIn(0f, size.minDimension * 0.5f)
        } else {
            size.minDimension * 0.5f
        }
        shader.setFloatUniform("uSize", size.width, size.height)
        shader.setFloatUniform("uRadius", radius)
        shader.setFloatUniform("uBand", bandPx.coerceAtMost(size.height * 0.5f))
        shader.setFloatUniform("uDisp", dispPx)
        shader.setFloatUniform("uFresnel", fresnel)
        renderEffect = RenderEffect
            .createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
    }
}