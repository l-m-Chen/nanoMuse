package io.github.nanomuse.ui.orb

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Kotlin port of the `thinking-orbs` geometry engine
 * (https://github.com/Jakubantalik/thinking-orbs, MIT © Jakub Antalik).
 *
 * Same contract as the upstream `thinking-orbs/engine` entry point: pure
 * geometry, zero UI. Resolve a (state, size) pair once with [resolve], then
 * call [frame] per instant — the result is a finished, z-sorted list of
 * circles (and line segments for `connecting`); draw them in order and you
 * get the same picture the web component paints.
 *
 * Ported 1:1 from the TypeScript sources (the src/engine modules and
 * src/presets.ts),
 * including the JS rounding semantics (`Math.round` ties toward +∞, see
 * [jsRound]) so frames land on identical numbers to the golden specs.
 */

// ─── Frame types ──────────────────────────────────────────────────────────────

/** One dot: position in engine units (CSS px at the preset size), depth, radius, ink. */
class OrbDot(
    val x: Double,
    val y: Double,
    val z: Double,
    var r: Double,
    /** Ink value: 0 = darkest ink on paper. Mirrored on dark themes. */
    val white: Double,
    val a: Double = 1.0,
)

/** A stroked edge between two projected points (the `connecting` web). */
class OrbLine(
    val x1: Double,
    val y1: Double,
    val x2: Double,
    val y2: Double,
    val white: Double,
    val a: Double = 1.0,
    val w: Double,
)

/** One rendered instant: complete, final draw instructions. Lines draw first. */
class OrbFrame(val dots: List<OrbDot>, val lines: List<OrbLine>)

/** The nine shipped states, each a distinct animation. */
enum class OrbState(val mode: String, val label: String) {
    WORKING("orbits", "Working…"),
    SEARCHING("globe", "Searching…"),
    SOLVING("rubik", "Solving…"),
    LISTENING("wave", "Listening…"),
    CONNECTING("web", "Connecting…"),
    WEAVING("braid", "Weaving…"),
    COMPOSING("ribbon", "Composing…"),
    BREATHING("ring", "Thinking…"),
    SHAPING("morph", "Shaping…"),
}

// ─── JS-faithful number helpers ───────────────────────────────────────────────

/** JS `Math.round`: ties round toward +∞ (differs from Kotlin's roundToInt). */
private fun jsRound(x: Double): Double = floor(x + 0.5)

private fun frac(x: Double): Double = x - floor(x)

private fun lerp(a: Double, b: Double, f: Double): Double = a + (b - a) * f

/** Deterministic hash in [0, 1). */
private fun hashD(a: Double, b: Double): Double {
    val h = sin(a * 12.9898 + b * 78.233) * 43758.5453
    return h - floor(h)
}

/** Value noise on a 2D lattice — smooth, deterministic, cheap. */
private fun vnoise(x: Double, y: Double): Double {
    val xi = floor(x)
    val yi = floor(y)
    var fx = x - xi
    var fy = y - yi
    fx = fx * fx * (3 - 2 * fx)
    fy = fy * fy * (3 - 2 * fy)
    val a = hashD(xi, yi)
    val b = hashD(xi + 1, yi)
    val c = hashD(xi, yi + 1)
    val d = hashD(xi + 1, yi + 1)
    return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy
}

/** Stable directions on a unit sphere (Fibonacci lattice). */
private fun fibDir(i: Int, n: Int): DoubleArray {
    val golden = PI * (3 - sqrt(5.0))
    val y = 1 - (2 * (i + 0.5)) / n
    val rad = sqrt(1 - y * y)
    val a = i * golden
    return doubleArrayOf(rad * cos(a), y, rad * sin(a))
}

/** Shortest signed angular distance, wrapped to (-π, π]. */
private fun angleDelta(a: Double, b: Double): Double =
    kotlin.math.atan2(sin(a - b), cos(a - b))

/**
 * Shared spin + tilt + orthographic projection. The returned [Proj] reuses
 * one output buffer — read the three components before the next [Proj.apply]
 * call, exactly like the TS destructuring does.
 */
private class Proj(
    yaw: Double,
    tilt: Double,
    val cx: Double,
    val cy: Double,
    val scale: Double,
) {
    private val st = sin(tilt)
    private val ct = cos(tilt)
    private val sy = sin(yaw)
    private val cyw = cos(yaw)
    private val out = DoubleArray(3)

    fun apply(x: Double, y: Double, z: Double): DoubleArray {
        val x1 = x * cyw + z * sy
        val z1 = -x * sy + z * cyw
        val y1 = y * ct - z1 * st
        val z2 = y * st + z1 * ct
        out[0] = cx + x1 * scale
        out[1] = cy - y1 * scale
        out[2] = z2
        return out
    }
}

private fun makeProj(yaw: Double, tilt: Double, cx: Double, cy: Double, scale: Double) =
    Proj(yaw, tilt, cx, cy, scale)

/**
 * Dot radii were tuned for a 300pt frame; sub-linear scaling keeps small
 * spinners legible. Lower pow = radii shrink less with size.
 */
private fun radiusScale(size: Double, pow: Double): Double =
    Math.pow(size / 300.0, pow)

/**
 * Turn raw mode output into a finished frame: drop invisible marks, clamp
 * radii to the mode's floor, and z-sort far→near into draw order.
 */
private fun finalizeFrame(dots: MutableList<OrbDot>, lines: List<OrbLine>, rMin: Double): OrbFrame {
    val visible = ArrayList<OrbDot>(dots.size)
    for (d in dots) {
        if (d.a < 0.02) continue
        d.r = max(rMin, d.r)
        visible.add(d)
    }
    visible.sortBy { it.z }
    return OrbFrame(visible, lines.filter { it.a >= 0.02 })
}

// ─── Draw options (density profiles + multipliers) ────────────────────────────

/** Mirrors the TS `ModeOpts` bag: string-keyed doubles, resolved once per mount. */
class ModeOpts(private val m: HashMap<String, Double>) {
    fun d(key: String, default: Double): Double = m[key] ?: default
    fun has(key: String): Boolean = m.containsKey(key)
    fun raw(key: String): Double? = m[key]
    fun set(key: String, value: Double) {
        m[key] = value
    }

    /** Truthy check for the 0/1 flag keys (`faceOn`). */
    fun flag(key: String): Boolean = (m[key] ?: 0.0) != 0.0

    /** Copy of the whole bag, for the scaling helpers. */
    fun snapshot(): HashMap<String, Double> = HashMap(m)
}

// 2-D lattices (rings × dots-per-ring) come in pairs — each side takes
// √scale so the TOTAL dot count scales by `scale`; flat lists scale
// linearly. `iconD` sets the morph outline's sampling density.
private val COUNT_PAIRS = listOf(
    listOf("latRings", "lonDensity"),
    listOf("rings", "lonDensity"),
    listOf("lanes", "segs"),
)
private val COUNT_KEYS = listOf("orbitN", "ghostN", "nodeN", "strandN", "signals")
private val ICON_DENSITY_KEYS = listOf("iconD")

private val RADIUS_KEYS = listOf(
    "rBase", "rDepth", "rActive", "rDot", "ghostR", "partR", "partRDepth", "nodeR", "nodeRDepth",
)

private fun scaleCounts(opts: ModeOpts, scale: Double): ModeOpts {
    val out = ModeOpts(hashMapOf<String, Double>().apply { putAll(opts.snapshot()) })
    val done = HashSet<String>()
    val rt = sqrt(scale)
    for (pair in COUNT_PAIRS) {
        val a = pair[0]
        val b = pair[1]
        val va = out.raw(a)
        val vb = out.raw(b)
        if (va != null && vb != null && !done.contains(a) && !done.contains(b)) {
            out.set(a, max(2.0, jsRound(va * rt)))
            out.set(b, max(2.0, jsRound(vb * rt)))
            done.add(a)
            done.add(b)
        }
    }
    for (k in COUNT_KEYS) {
        val v = out.raw(k)
        // 0 means the mode opted out of that layer entirely (ring has no
        // ghost sphere) — scaling must not resurrect it as a stray dot
        if (v != null && v != 0.0 && !done.contains(k)) out.set(k, max(1.0, jsRound(v * scale)))
    }
    for (k in ICON_DENSITY_KEYS) {
        val v = out.raw(k)
        if (v != null) out.set(k, max(0.02, v * scale))
    }
    return out
}

private fun scaleRadii(opts: ModeOpts, scale: Double): ModeOpts {
    val out = ModeOpts(hashMapOf<String, Double>().apply { putAll(opts.snapshot()) })
    for (k in RADIUS_KEYS) {
        val v = out.raw(k)
        if (v != null) out.set(k, v * scale)
    }
    // remember the multiplier itself — spacing-derived radii (the morph
    // outline) use it, since they aren't based on any single radius key
    out.set("rSizeMul", (out.raw("rSizeMul") ?: 1.0) * scale)
    return out
}

/** Base (fine) profiles per mode, before preset multipliers. */
private val BASE_PROFILES: Map<String, Map<String, Double>> = mapOf(
    "globe" to mapOf(
        "latRings" to 17.0, "lonDensity" to 44.0, "rBase" to 0.6, "rDepth" to 1.7,
        "rBoost" to 1.0, "inkFar" to 0.62, "inkSpan" to 0.54, "rsPow" to 0.6, "rMin" to 0.3,
    ),
    "orbits" to mapOf(
        "orbitN" to 12.0, "ghostN" to 40.0, "ghostR" to 0.9, "ghostA" to 0.5,
        "particles" to 3.0, "partR" to 1.2, "partRDepth" to 1.6, "rsPow" to 0.6, "rMin" to 0.3,
    ),
    "rubik" to mapOf(
        "latRings" to 15.0, "lonDensity" to 40.0, "moveCount" to 14.0, "rBase" to 0.6,
        "rDepth" to 1.7, "rActive" to 0.3, "inkFar" to 0.62, "inkSpan" to 0.54,
        "rsPow" to 0.6, "rMin" to 0.3,
    ),
    "wave" to mapOf(
        "rings" to 15.0, "lonDensity" to 40.0, "rBase" to 0.6, "rDepth" to 1.7,
        "rsPow" to 0.6, "rMin" to 0.3,
    ),
    "web" to mapOf(
        "nodeN" to 30.0, "thr" to 0.72, "signals" to 5.0, "nodeR" to 1.4,
        "nodeRDepth" to 1.8, "lineW" to 0.8, "rsPow" to 0.6, "rMin" to 0.3,
    ),
    "braid" to mapOf(
        "strandN" to 52.0, "turns" to 3.0, "ghostN" to 150.0, "rBase" to 1.2,
        "rDepth" to 1.8, "rsPow" to 0.6, "rMin" to 0.3,
    ),
    "ribbon" to mapOf(
        "lanes" to 5.0, "segs" to 88.0, "ghostN" to 150.0, "rBase" to 1.1,
        "rDepth" to 1.7, "rsPow" to 0.6, "rMin" to 0.3,
    ),
    // ring shares ribbon's painter; faceOn cancels the camera tilt and moves
    // the undulation onto the radius, and there is no ghost sphere behind it
    "ring" to mapOf(
        "lanes" to 5.0, "segs" to 88.0, "ghostN" to 0.0, "faceOn" to 1.0, "rBase" to 1.1,
        "rDepth" to 1.7, "rsPow" to 0.6, "rMin" to 0.3,
    ),
    "morph" to mapOf(
        "rDot" to 0.021, "iconD" to 1.0, "rMin" to 0.25,
    ),
)

// ─── The shipped tunings ──────────────────────────────────────────────────────

private class Preset(
    val speed: Double,
    val count: Double,
    val size: Double,
    val extra: Map<String, Double> = emptyMap(),
)

/** Nine states × two sizes, baked from the inkform tuning session. */
private val PRESETS: Map<String, Map<Int, Preset>> = mapOf(
    "orbits" to mapOf(
        64 to Preset(1.885, 1.0, 1.0),
        20 to Preset(3.9, 0.238, 2.4),
    ),
    "globe" to mapOf(
        64 to Preset(2.015, 0.42, 1.15, mapOf("scanMul" to 4.08, "dimBase" to 0.45)),
        20 to Preset(2.665, 0.105, 1.75, mapOf("scanMul" to 4.335, "dimBase" to 0.45)),
    ),
    "rubik" to mapOf(
        64 to Preset(1.82, 0.35, 1.05),
        20 to Preset(1.95, 0.088, 1.9),
    ),
    "wave" to mapOf(
        64 to Preset(4.388, 0.341, 1.0),
        20 to Preset(3.998, 0.105, 1.6),
    ),
    "web" to mapOf(
        64 to Preset(3.315, 1.35, 0.95),
        20 to Preset(6.63, 0.25, 1.52),
    ),
    "braid" to mapOf(
        64 to Preset(1.625, 0.5, 1.0),
        20 to Preset(2.75, 0.1125, 1.36),
    ),
    "ribbon" to mapOf(
        64 to Preset(2.34, 0.25, 0.85, mapOf("spin" to 0.0, "bandMul" to 3.9, "wobMul" to 1.0)),
        20 to Preset(3.12, 0.051, 1.073, mapOf("spin" to 0.0, "bandMul" to 4.94, "wobMul" to 1.0)),
    ),
    "ring" to mapOf(
        64 to Preset(3.24, 0.25, 0.956, mapOf("spin" to 0.0, "bandMul" to 3.627, "wobMul" to 0.368)),
        20 to Preset(3.78, 0.028, 1.622, mapOf("spin" to 0.0, "bandMul" to 3.968, "wobMul" to 0.565)),
    ),
    "morph" to mapOf(
        64 to Preset(2.405, 0.702, 0.395, mapOf("spread" to 1.45)),
        20 to Preset(2.08, 0.53, 1.011, mapOf("spread" to 1.45)),
    ),
)

/** A resolved (state, size) pair: which mode to run, at what speed, with what options. */
class Resolved internal constructor(val mode: String, val speed: Double, val opts: ModeOpts)

private val presetCache = ConcurrentHashMap<String, Resolved>()

// ─── Mode geometries ──────────────────────────────────────────────────────────

/**
 * Orbits: particles on tilted orbits — the "working" state. No nucleus:
 * just ghost paths and the particles doing the work.
 */
private fun frameOrbits(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val cx = size / 2
    val cy = size / 2
    val R = (size / 2) * 0.82
    val pt = makeProj(t * 0.12, 0.3, cx, cy, 1.0)
    val rs = radiusScale(size, o.d("rsPow", 0.6))

    val dots = ArrayList<OrbDot>()
    val orbitN = o.d("orbitN", 12.0).toInt()
    val ghostN = o.d("ghostN", 40.0).toInt()
    val particles = o.d("particles", 3.0).toInt()

    for (orb in 0 until orbitN) {
        val h1 = hashD(orb.toDouble(), 1.7)
        val h2 = hashD(orb.toDouble(), 5.2)
        val h3 = hashD(orb.toDouble(), 8.9)
        val ro = R * (0.45 + 0.52 * h1)
        val th = h1 * 2 * PI
        val phi = acos(2 * h2 - 1)
        // orbit plane basis (u, v ⟂ normal n)
        val nx = sin(phi) * cos(th)
        val ny = cos(phi)
        val nz = sin(phi) * sin(th)
        var ux = -ny
        var uy = nx
        val uz = 0.0
        val ul = max(1e-6, sqrt(ux * ux + uy * uy))
        ux /= ul
        uy /= ul
        val vx = ny * uz - nz * uy
        val vy = nz * ux - nx * uz
        val vz = nx * uy - ny * ux
        val speed = (0.25 + 0.55 * h3) * (if (h3 > 0.5) 1 else -1)

        // ghost path
        for (k in 0 until ghostN) {
            val a = (k.toDouble() / ghostN) * 2 * PI
            val p = pt.apply(
                (ux * cos(a) + vx * sin(a)) * ro,
                (uy * cos(a) + vy * sin(a)) * ro,
                (uz * cos(a) + vz * sin(a)) * ro,
            )
            val px = p[0]; val py = p[1]; val z = p[2]
            val depth = (z / ro + 1) / 2
            dots.add(OrbDot(px, py, z, o.d("ghostR", 0.9) * rs, 0.72, o.d("ghostA", 0.5) * (0.4 + 0.6 * depth)))
        }
        // the particles doing the work
        for (m in 0 until particles) {
            val a = t * speed + (m.toDouble() / particles) * 2 * PI + h2 * 6
            val p = pt.apply(
                (ux * cos(a) + vx * sin(a)) * ro,
                (uy * cos(a) + vy * sin(a)) * ro,
                (uz * cos(a) + vz * sin(a)) * ro,
            )
            val px = p[0]; val py = p[1]; val z = p[2]
            val depth = (z / ro + 1) / 2
            dots.add(OrbDot(px, py, z, (o.d("partR", 1.2) + o.d("partRDepth", 1.6) * depth) * rs, 0.3 - 0.22 * depth))
        }
    }
    return finalizeFrame(dots, emptyList(), o.d("rMin", 0.3))
}

/**
 * Braid: three strands plait around the sphere — the "weaving" state.
 */
private fun frameBraid(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val cx = size / 2
    val cy = size / 2
    val R = (size / 2) * 0.76
    val pt = makeProj(t * 0.4, 0.3, cx, cy, 1.0)
    val rs = radiusScale(size, o.d("rsPow", 0.6))

    val dots = ArrayList<OrbDot>()
    val ghostN = o.d("ghostN", 150.0).toInt()
    for (i in 0 until ghostN) {
        val d = fibDir(i, ghostN)
        val p = pt.apply(d[0] * R, d[1] * R, d[2] * R)
        val px = p[0]; val py = p[1]; val z = p[2]
        val depth = (z / R + 1) / 2
        dots.add(OrbDot(px, py, z, 0.8 * rs, 0.78, 0.1 + 0.22 * depth))
    }

    val strandN = o.d("strandN", 52.0).toInt()
    val turns = o.d("turns", 3.0)
    for (s in 0..2) {
        val phase = (s / 3.0) * 2 * PI
        for (i in 0 until strandN) {
            // u walks pole to pole; the frac() drift slides the whole strand along
            val u = (frac(i.toDouble() / strandN + t * 0.045) * 2 - 1) * 0.96
            val surf = sqrt(max(0.0, 1 - u * u))
            val endFade = min(1.0, (1 - Math.abs(u)) / 0.1)
            val a = u * PI * turns + phase
            // radial breathing: strands trade places — the over/under of a plait
            val weave = 1 + 0.075 * sin(u * PI * turns * 2 + phase * 2 + t * 0.8)
            val rr = surf * R * weave
            val p = pt.apply(cos(a) * rr, u * R * weave, sin(a) * rr)
            val px = p[0]; val py = p[1]; val zr = p[2]
            val depth = (zr / R + 1) / 2
            dots.add(
                OrbDot(
                    px, py, zr,
                    (o.d("rBase", 1.2) + o.d("rDepth", 1.8) * depth) * rs,
                    0.55 - 0.45 * depth,
                    endFade * (0.45 + 0.55 * depth),
                ),
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o.d("rMin", 0.3))
}

/**
 * Web: a constellation wires itself — the "connecting" state.
 */
private fun frameWeb(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val cx = size / 2
    val cy = size / 2
    val R = (size / 2) * 0.8 * o.d("spread", 1.0)
    // note the projector carries the radius as its scale, so node vectors stay
    // unit-length and distances below are in unit-sphere space
    val pt = makeProj(t * 0.12, 0.32, cx, cy, R)
    val rs = radiusScale(size, o.d("rsPow", 0.6))

    val nodeN = o.d("nodeN", 30.0).toInt()
    val thr = o.d("thr", 0.72)
    val nodeR = o.d("nodeR", 1.4)
    val nodeRDepth = o.d("nodeRDepth", 1.8)

    // nodes: fib lattice + slow noise wander, renormalised to the surface
    val nodes = ArrayList<DoubleArray>(nodeN)
    for (i in 0 until nodeN) {
        val d = fibDir(i, nodeN)
        val x = d[0] + 0.3 * (vnoise(i * 0.31 + 9, t * 0.24) - 0.5) * 2
        val y = d[1] + 0.3 * (vnoise(i * 0.53 + 27, t * 0.21) - 0.5) * 2
        val z = d[2] + 0.3 * (vnoise(i * 0.77 + 55, t * 0.27) - 0.5) * 2
        val l = sqrt(x * x + y * y + z * z)
        nodes.add(doubleArrayOf(x / l, y / l, z / l))
    }

    val lines = ArrayList<OrbLine>()
    val dots = ArrayList<OrbDot>()

    val ni = DoubleArray(3)
    val nj = DoubleArray(3)

    // edges between close neighbours, alpha by proximity + depth
    for (i in 0 until nodeN) {
        for (j in i + 1 until nodeN) {
            val a = nodes[i]
            val b = nodes[j]
            val dx = a[0] - b[0]
            val dy = a[1] - b[1]
            val dz = a[2] - b[2]
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist >= thr) continue
            val p = pt.apply(a[0], a[1], a[2])
            ni[0] = p[0]; ni[1] = p[1]; ni[2] = p[2]
            val q = pt.apply(b[0], b[1], b[2])
            nj[0] = q[0]; nj[1] = q[1]; nj[2] = q[2]
            val depth = ((ni[2] + nj[2]) / 2 + 1) / 2
            lines.add(
                OrbLine(
                    ni[0], ni[1], nj[0], nj[1],
                    white = 0.42,
                    a = (1 - dist / thr) * (0.3 + 0.55 * depth),
                    w = max(0.6, o.d("lineW", 0.8) * rs),
                ),
            )
        }
    }

    for (i in 0 until nodeN) {
        val n = nodes[i]
        val p = pt.apply(n[0], n[1], n[2])
        val px = p[0]; val py = p[1]; val z = p[2]
        val depth = (z + 1) / 2
        val pulse = 1 + 0.25 * sin(t * 1.4 + i * 2.7)
        dots.add(OrbDot(px, py, z, (nodeR + nodeRDepth * depth) * pulse * rs, 0.55 - 0.45 * depth))
    }

    // signals: bright packets running between paired nodes
    val signals = o.d("signals", 5.0).toInt()
    for (s in 0 until signals) {
        val seg = floor(t * 0.55 + s * 7.31)
        val a = floor(hashD(seg, s * 3.1 + 1.7) * nodeN).toInt()
        val b = floor(hashD(seg, s * 5.7 + 4.2) * nodeN).toInt()
        if (a == b) continue
        val f = frac(t * 0.55 + s * 7.31)
        val na = nodes[a]
        val nb = nodes[b]
        val x = lerp(na[0], nb[0], f)
        val y = lerp(na[1], nb[1], f)
        val z = lerp(na[2], nb[2], f)
        val l = max(1e-6, sqrt(x * x + y * y + z * z))
        val p = pt.apply(x / l, y / l, z / l)
        val px = p[0]; val py = p[1]; val zr = p[2]
        val depth = (zr + 1) / 2
        dots.add(OrbDot(px, py, zr, (nodeR * 1.5 + nodeRDepth * depth) * rs, 0.05, 0.5 + 0.5 * depth))
    }

    return finalizeFrame(dots, lines, o.d("rMin", 0.3))
}

// --- the shared solver heartbeat (rubik) ------------------------------

private class Move(val axis: Int, val lo: Double, val hi: Double, val ang: Double)

private class SolveCycle(val amount: DoubleArray, val active: Int)

private fun solveCycle(time: Double, count: Int, slotDur: Double, rest: Double): SolveCycle {
    val cyc = 2 * count * slotDur + rest
    val tc = time % cyc
    val amount = DoubleArray(count)
    var active = -1
    if (tc < 2 * count * slotDur) {
        val slot = floor(tc / slotDur).toInt()
        val p = (tc - slot * slotDur) / slotDur
        val cl = min(1.0, p / 0.7)
        val ep = 1 - Math.pow(1 - cl, 3.0) // machine ease-out
        if (slot < count) {
            for (i in 0 until slot) amount[i] = 1.0
            amount[slot] = ep
            active = slot
        } else {
            val u = 2 * count - 1 - slot
            for (i in 0 until u) amount[i] = 1.0
            amount[u] = 1 - ep
            active = u
        }
    }
    return SolveCycle(amount, active)
}

private fun applyMoves(
    p: DoubleArray,
    moves: List<Move>,
    sc: SolveCycle,
    out: DoubleArray,
): Boolean {
    var x = p[0]
    var y = p[1]
    var z = p[2]
    var inActive = false
    for (i in moves.indices) {
        if (sc.amount[i] <= 0) continue
        val mv = moves[i]
        val coord = if (mv.axis == 0) x else if (mv.axis == 1) y else z
        if (coord < mv.lo || coord >= mv.hi) continue
        if (i == sc.active) inActive = true
        val a = mv.ang * sc.amount[i]
        val ca = cos(a)
        val sa = sin(a)
        if (mv.axis == 0) {
            val y2 = y * ca - z * sa
            z = y * sa + z * ca
            y = y2
        } else if (mv.axis == 1) {
            val x2 = x * ca + z * sa
            z = -x * sa + z * ca
            x = x2
        } else {
            val x2 = x * ca - y * sa
            y = x * sa + y * ca
            x = x2
        }
    }
    out[0] = x
    out[1] = y
    out[2] = z
    return inActive
}

private fun makeMoves(count: Int): List<Move> {
    val moves = ArrayList<Move>(count)
    for (i in 0 until count) {
        val axis = min(2, floor(hashD(i.toDouble(), 2.3) * 3).toInt())
        val lo = -1.0 + 0.5 * min(3.0, floor(hashD(i.toDouble(), 5.9) * 4))
        val dir = if (hashD(i.toDouble(), 7.7) < 0.5) 1 else -1
        moves.add(Move(axis, lo, lo + 0.5, dir * PI / 2))
    }
    return moves
}

/**
 * Globe: lat/long field, a scan meridian sweeps — searching.
 */
private fun frameGlobe(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val spin = 0.5
    val cx = size / 2
    val cy = size / 2
    val radius = (size / 2) * 0.82
    val tilt = 0.4 + 0.06 * sin(t * 0.35)
    val pt = makeProj(t * spin, tilt, cx, cy, radius)
    // scan sweeps relative to the spin; scanMul scales that relative rate
    val scan = t * (spin + (1.7 - spin) * o.d("scanMul", 1.0))
    val rs = radiusScale(size, o.d("rsPow", 0.6))
    val dimBase = o.d("dimBase", 1.0)

    val dots = ArrayList<OrbDot>()
    val latRings = o.d("latRings", 17.0).toInt()
    val lonDensity = o.d("lonDensity", 44.0).toInt()
    for (li in 0..latRings) {
        val lat = -PI / 2 + (li.toDouble() / latRings) * PI
        val cosLat = cos(lat)
        val sinLat = sin(lat)
        val lonCount = max(1, jsRound(Math.abs(cosLat) * lonDensity).toInt())
        for (lj in 0 until lonCount) {
            val lon = (lj.toDouble() / lonCount) * 2 * PI
            val p = pt.apply(cosLat * cos(lon), sinLat, cosLat * sin(lon))
            val px = p[0]; val py = p[1]; val z = p[2]
            val depth = (z + 1) / 2
            // the scan: a moving meridian read as a size ripple, not a shine
            val d = angleDelta(lon + t * spin, scan)
            val boost = exp(-(d * d) / 0.18) * max(0.0, z)
            dots.add(
                OrbDot(
                    px, py, z,
                    (o.d("rBase", 0.6) + o.d("rDepth", 1.7) * depth + o.d("rBoost", 1.0) * boost) * rs,
                    o.d("inkFar", 0.62) - o.d("inkSpan", 0.54) * depth,
                    // dimBase < 1 fades un-scanned dots so the meridian reads clearly
                    dimBase + (1 - dimBase) * min(1.0, boost),
                ),
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o.d("rMin", 0.3))
}

/**
 * Rubik: bands twist in quarter turns, scramble → solve — solving.
 */
private fun frameRubik(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val cx = size / 2
    val cy = size / 2
    val R = (size / 2) * 0.82
    val pt = makeProj(t * 0.55, 0.35 + 0.1 * sin(t * 0.9), cx, cy, R)
    val rs = radiusScale(size, o.d("rsPow", 0.6))
    val moveCount = o.d("moveCount", 14.0).toInt()
    val moves = makeMoves(moveCount)
    val sc = solveCycle(t, moveCount, 0.42, 1.2)

    val dots = ArrayList<OrbDot>()
    val latRings = o.d("latRings", 15.0).toInt()
    val lonDensity = o.d("lonDensity", 40.0).toInt()
    val p3 = DoubleArray(3)
    for (li in 0..latRings) {
        val lat = -PI / 2 + (li.toDouble() / latRings) * PI
        val cosLat = cos(lat)
        val sinLat = sin(lat)
        val lonCount = max(1, jsRound(Math.abs(cosLat) * lonDensity).toInt())
        for (lj in 0 until lonCount) {
            val lon = (lj.toDouble() / lonCount) * 2 * PI
            p3[0] = cosLat * cos(lon)
            p3[1] = sinLat
            p3[2] = cosLat * sin(lon)
            val inActive = applyMoves(p3, moves, sc, p3)
            val q = pt.apply(p3[0], p3[1], p3[2])
            val px = q[0]; val py = q[1]; val zr = q[2]
            val depth = (zr + 1) / 2
            // the band being turned inks a touch darker — the "hand"
            dots.add(
                OrbDot(
                    px, py, zr,
                    (o.d("rBase", 0.6) + o.d("rDepth", 1.7) * depth + (if (inActive) o.d("rActive", 0.3) else 0.0)) * rs,
                    o.d("inkFar", 0.62) - o.d("inkSpan", 0.54) * depth - (if (inActive) 0.14 else 0.0),
                ),
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o.d("rMin", 0.3))
}

/**
 * Wave: a waveform rolls through the rings — listening.
 */
private fun frameWave(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val cx = size / 2
    val cy = size / 2
    // 0.76 base × 1.15 — the undulation pulls the sphere inward, so wave read
    // ~15% smaller than the other lattice modes; scaled up to match them
    val R = (size / 2) * 0.874
    val pt = makeProj(t * 0.18, 0.38, cx, cy, 1.0)
    val rs = radiusScale(size, o.d("rsPow", 0.6))

    val dots = ArrayList<OrbDot>()
    val rings = o.d("rings", 15.0).toInt()
    val lonDensity = o.d("lonDensity", 40.0).toInt()
    for (ri in 0..rings) {
        val lat = -PI / 2 + (ri.toDouble() / rings) * PI
        val cosLat = cos(lat)
        val sinLat = sin(lat)
        // two waves, different tempi — organic, never quite repeating
        val w = 0.62 * sin(t * 2.1 - ri * 0.52) + 0.38 * sin(t * 1.27 + ri * 0.83)
        val rr = R * (0.88 + 0.105 * w)
        val lonCount = max(1, jsRound(Math.abs(cosLat) * lonDensity).toInt())
        for (lj in 0 until lonCount) {
            val lon = (lj.toDouble() / lonCount) * 2 * PI
            val p = pt.apply(cosLat * cos(lon) * rr, sinLat * rr, cosLat * sin(lon) * rr)
            val px = p[0]; val py = p[1]; val z = p[2]
            val depth = (z / R + 1) / 2
            val crest = max(0.0, w)
            dots.add(
                OrbDot(
                    px, py, z,
                    (o.d("rBase", 0.6) + o.d("rDepth", 1.7) * depth) * (1 + 0.4 * crest) * rs,
                    0.66 - 0.56 * depth - 0.1 * crest,
                ),
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o.d("rMin", 0.3))
}

/**
 * Ribbon: an undulating sash of parallel strands rides a great circle —
 * the "composing" state. The same painter drives "breathing" (ring) via
 * the `faceOn` flag.
 */
private fun frameRibbon(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val cx = size / 2
    val cy = size / 2
    val R = (size / 2) * 0.78
    // spin scales the 3D tumble; spin=0 freezes the band's orientation
    val spin = o.d("spin", 1.0)
    val camTilt = 0.3
    val pt = makeProj(t * 0.1 * spin, camTilt, cx, cy, 1.0)
    val rs = radiusScale(size, o.d("rsPow", 0.6))

    val dots = ArrayList<OrbDot>()
    val ghostN = o.d("ghostN", 150.0).toInt()
    for (i in 0 until ghostN) {
        val d = fibDir(i, ghostN)
        val p = pt.apply(d[0] * R, d[1] * R, d[2] * R)
        val px = p[0]; val py = p[1]; val z = p[2]
        val depth = (z / R + 1) / 2
        dots.add(OrbDot(px, py, z, 0.8 * rs, 0.78, 0.1 + 0.22 * depth))
    }

    // The band plane, precessing (frozen when spin=0). Face-on sets
    // ta = -camTilt so the band reads as a true circle.
    val faceOn = o.flag("faceOn")
    val ya = t * 0.24 * spin
    val ta = if (faceOn) -camTilt else 0.55 + 0.3 * sin(t * 0.18) * spin
    val ux = cos(ya)
    val uy = 0.0
    val uz = sin(ya)
    val vx = -uz * sin(ta)
    val vy = cos(ta)
    val vz = ux * sin(ta)
    // plane normal n = u × v
    val nx = uy * vz - uz * vy
    val ny = uz * vx - ux * vz
    val nz = ux * vy - uy * vx

    // Radial lobes swell past R, so pull the base radius in by (most of) the
    // wobble amplitude for face-on; ribbon keeps the out-of-plane sash wobble.
    val wobAmp = 0.23 * o.d("wobMul", 1.0)
    val baseR = if (faceOn) R / (1 + 0.85 * wobAmp) else R

    val baseLanes = o.d("lanes", 5.0)
    val segs = o.d("segs", 88.0).toInt()
    val lanes = max(1, jsRound(baseLanes * o.d("bandMul", 1.0)).toInt())
    for (w in 0 until lanes) {
        val laneOff = (w - (lanes - 1) / 2.0) * 0.075
        val edge = Math.abs(w - (lanes - 1) / 2.0) / max(1.0, (lanes - 1) / 2.0)
        for (k in 0 until segs) {
            val a = (k.toDouble() / segs) * 2 * PI
            // the undulation: two traveling waves along the band
            val wob = (0.16 * sin(a * 3 - t * 1.7 + w * 0.22) + 0.07 * sin(a * 5 + t * 1.1)) * o.d("wobMul", 1.0)
            val radial = if (faceOn) 1 + wob else 1.0
            val off = if (faceOn) laneOff else laneOff + wob
            val x = ux * cos(a) + vx * sin(a) + nx * off
            val y = uy * cos(a) + vy * sin(a) + ny * off
            val z = uz * cos(a) + vz * sin(a) + nz * off
            val l = sqrt(x * x + y * y + z * z)
            val rr = baseR * radial
            val p = pt.apply((x / l) * rr, (y / l) * rr, (z / l) * rr)
            val px = p[0]; val py = p[1]; val zr = p[2]
            val depth = (zr / R + 1) / 2
            dots.add(
                OrbDot(
                    px, py, zr,
                    (o.d("rBase", 1.1) + o.d("rDepth", 1.7) * depth) * (1 - 0.25 * edge) * rs,
                    0.52 - 0.44 * depth + 0.18 * edge,
                    0.4 + 0.6 * depth,
                ),
            )
        }
    }
    return finalizeFrame(dots, emptyList(), o.d("rMin", 0.3))
}

// --- Morph: a dotted outline cycling circle → triangle → square --------

private typealias Path = (Double) -> DoubleArray

private fun smoothE(x: Double): Double = x * x * (3 - 2 * x)

private fun polyPath(verts: List<DoubleArray>): Path {
    val v = verts.size
    val lens = DoubleArray(v)
    var total = 0.0
    for (i in 0 until v) {
        val a = verts[i]
        val b = verts[(i + 1) % v]
        val l = hypot(b[0] - a[0], b[1] - a[1])
        lens[i] = l
        total += l
    }
    return { f ->
        var target = f * total
        var i = 0
        while (target > lens[i] && i < v - 1) {
            target -= lens[i]
            i++
        }
        val a = verts[i]
        val b = verts[(i + 1) % v]
        val ff = if (lens[i] != 0.0) min(1.0, target / lens[i]) else 0.0
        doubleArrayOf(a[0] + (b[0] - a[0]) * ff, a[1] + (b[1] - a[1]) * ff)
    }
}

private val CIRCLE: Path = { f ->
    val a = -PI / 2 + f * 2 * PI
    doubleArrayOf(cos(a) * 0.24, sin(a) * 0.24)
}

private val TRIANGLE: Path = polyPath(
    listOf(
        doubleArrayOf(0.0, -0.26),
        doubleArrayOf(0.24, 0.16),
        doubleArrayOf(-0.24, 0.16),
    ),
)

// 5-vertex walk so the path STARTS at top-centre like the other shapes
private val SQUARE: Path = polyPath(
    listOf(
        doubleArrayOf(0.0, -0.2),
        doubleArrayOf(0.2, -0.2),
        doubleArrayOf(0.2, 0.2),
        doubleArrayOf(-0.2, 0.2),
        doubleArrayOf(-0.2, -0.2),
    ),
)

private val CYCLE: List<Path> = listOf(CIRCLE, TRIANGLE, SQUARE)

private const val HOLD = 1.4
private const val MORPH = 0.9
private const val SEG = HOLD + MORPH

/** Low floor keeps sparse outlines possible while never degenerating. */
private fun morphN(d: Double): Int = max(6, jsRound(34 * d).toInt())

private fun frameMorph(size: Double, t: Double, o: ModeOpts): OrbFrame {
    val k = CYCLE.size
    val tc = t % (SEG * k)
    val shape = floor(tc / SEG).toInt()
    val local = tc - shape * SEG
    val m = if (local > HOLD) smoothE((local - HOLD) / MORPH) else 0.0
    val sprd = o.d("spread", 1.0)

    // blend the two shape PATHS at m, then measure the blended outline
    val pA = CYCLE[shape]
    val pB = CYCLE[(shape + 1) % k]
    val n = 160
    val pts = ArrayList<DoubleArray>(n)
    for (i in 0 until n) {
        val f = i.toDouble() / n
        val a = pA(f)
        val b = pB(f)
        pts.add(doubleArrayOf((a[0] + (b[0] - a[0]) * m) * sprd, (a[1] + (b[1] - a[1]) * m) * sprd))
    }
    val lens = DoubleArray(n)
    var total = 0.0
    for (i in 0 until n) {
        val a = pts[i]
        val b = pts[(i + 1) % n]
        val l = hypot(b[0] - a[0], b[1] - a[1])
        lens[i] = l
        total += l
    }

    // dot radius depends ONLY on rDot (the size knob); the count sets the
    // gaps. Formed shapes breathe a little (uniform pulse).
    val count = morphN(o.d("iconD", 1.0))
    val re = o.d("rDot", 0.021) * 1.35 * sprd
    val pulse = 1 + 0.02 * sin(local * 3.1)

    val dots = ArrayList<OrbDot>(count)
    val c2 = size / 2
    var seg = 0
    var acc = 0.0
    for (k2 in 0 until count) {
        val target = (k2.toDouble() / count) * total
        while (acc + lens[seg] < target && seg < n - 1) {
            acc += lens[seg]
            seg++
        }
        val a = pts[seg]
        val b = pts[(seg + 1) % n]
        val f = if (lens[seg] != 0.0) min(1.0, (target - acc) / lens[seg]) else 0.0
        val x = (a[0] + (b[0] - a[0]) * f) * pulse
        val y = (a[1] + (b[1] - a[1]) * f) * pulse
        dots.add(OrbDot(c2 + x * size, c2 + y * size, 0.0, max(0.35, re * size), 0.1))
    }
    return finalizeFrame(dots, emptyList(), o.d("rMin", 0.3))
}

// ─── Public entry point ───────────────────────────────────────────────────────

/**
 * Resolve a (state, size) pair to its mode + fully-scaled draw options.
 * Exactly two tuned presets ship (64 and 20); any other size picks the
 * nearest preset. Cached per pair — call freely.
 */
fun resolveOrbPreset(state: OrbState, size: Double): Resolved {
    val key = "${state.name}-$size"
    presetCache[key]?.let { return it }
    val presets = PRESETS.getValue(state.mode)
    val preset = if (Math.abs(size - 64) <= Math.abs(size - 20)) presets.getValue(64) else presets.getValue(20)
    var opts = ModeOpts(hashMapOf<String, Double>().apply { putAll(BASE_PROFILES.getValue(state.mode)) })
    if (preset.count != 1.0) opts = scaleCounts(opts, preset.count)
    if (preset.size != 1.0) opts = scaleRadii(opts, preset.size)
    for ((k, v) in preset.extra) opts.set(k, v)
    val resolved = Resolved(state.mode, preset.speed, opts)
    presetCache[key] = resolved
    return resolved
}

/** Build one frame: [engineTime] is elapsed seconds already multiplied by the preset speed. */
fun orbFrame(resolved: Resolved, size: Double, engineTime: Double): OrbFrame {
    val t = engineTime
    val o = resolved.opts
    return when (resolved.mode) {
        "orbits" -> frameOrbits(size, t, o)
        "globe" -> frameGlobe(size, t, o)
        "rubik" -> frameRubik(size, t, o)
        "wave" -> frameWave(size, t, o)
        "web" -> frameWeb(size, t, o)
        "braid" -> frameBraid(size, t, o)
        "ribbon" -> frameRibbon(size, t, o)
        "ring" -> frameRibbon(size, t, o)
        "morph" -> frameMorph(size, t, o)
        else -> frameOrbits(size, t, o)
    }
}
