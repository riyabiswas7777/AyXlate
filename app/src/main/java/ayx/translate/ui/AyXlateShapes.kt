package ayx.translate.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ayx.translate.AppPrefs
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class BadgeShape {
    CLOVER_4, COOKIE_4, COOKIE_6, COOKIE_9, COOKIE_12, FLOWER, PENTAGON, SUNNY, SOFT_BURST,
}

private fun polarOutline(size: Size, lobes: Int, amp: Double, power: Double = 1.0, base: Double = 0.86, rotDeg: Double = -90.0): Path {
    val samples = 64
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val radius = size.minDimension * 0.5f
    val p = Path()
    for (i in 0 until samples) {
        val raw = 2.0 * PI * i / samples
        val a = raw - Math.toRadians(rotDeg)
        val w = 0.5 + 0.5 * cos(lobes * a)
        val s = if (power == 1.0) w else w.pow(power)
        val r = (base + amp * (s * 2.0 - 1.0)).toFloat() * radius
        val x = cx + (cos(raw) * r).toFloat()
        val y = cy + (sin(raw) * r).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

private fun polygonOutline(size: Size, sides: Int, roundness: Double = 0.24): Path {
    val samples = 60
    val sector = 2.0 * PI / sides
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val radius = size.minDimension * 0.5f
    val p = Path()
    for (i in 0 until samples) {
        val raw = 2.0 * PI * i / samples
        val a = ((raw + Math.toRadians(90.0)) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI)
        val local = (a % sector) - sector * 0.5
        val polyR = cos(sector * 0.5) / cos(local).coerceAtLeast(0.2)
        val r = (polyR * (1.0 - roundness) + 0.90 * roundness).toFloat().coerceIn(0.45f, 1f) * radius
        val x = cx + (cos(raw) * r).toFloat()
        val y = cy + (sin(raw) * r).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

fun ayxBadgeShape(kind: BadgeShape): Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = when (kind) {
            BadgeShape.CLOVER_4 -> polarOutline(size, 4, 0.17, 0.78, 0.80, -45.0)
            BadgeShape.COOKIE_4 -> polarOutline(size, 4, 0.12, 0.72, 0.84, -45.0)
            BadgeShape.COOKIE_6 -> polarOutline(size, 6, 0.10, 0.85, 0.86)
            BadgeShape.COOKIE_9 -> polarOutline(size, 9, 0.09, 0.95, 0.86)
            BadgeShape.COOKIE_12 -> polarOutline(size, 12, 0.08, 1.0, 0.87)
            BadgeShape.FLOWER -> polarOutline(size, 8, 0.16, 0.68, 0.82)
            BadgeShape.PENTAGON -> polygonOutline(size, 5, 0.28)
            BadgeShape.SUNNY -> polarOutline(size, 8, 0.13, 1.25, 0.85)
            BadgeShape.SOFT_BURST -> polarOutline(size, 10, 0.15, 1.45, 0.82)
        }
        return Outline.Generic(path)
    }
}

/** 8 Material 3 Expressive spring-morphing loading shape sets. */
object AyXlateLoadingShapes {
    private const val MORPH_INTERVAL_MS = 650L
    private const val GLOBAL_ROTATION_MS = 4666L
    private const val SAMPLES = 72
    private const val MORPH_STIFFNESS = 200f
    private const val MORPH_DAMPING = 0.6f

    val names = listOf("Material", "Flowers", "Cookies", "Hearts", "Stars", "Geometry", "Ghosts", "Surprise")

    private fun sample(fn: (Double) -> Float): FloatArray = FloatArray(SAMPLES) { i -> fn(2.0 * PI * i / SAMPLES) }
    private fun superellipse(n: Double, rotDeg: Double = 0.0, sx: Double = 1.0, sy: Double = 1.0): FloatArray = sample { raw ->
        val a = raw - Math.toRadians(rotDeg)
        val d = (abs(cos(a) / sx).pow(n) + abs(sin(a) / sy).pow(n)).pow(1.0 / n)
        (1.0 / d.coerceAtLeast(1e-4)).toFloat().coerceIn(0.45f, 1.05f)
    }
    private fun polarWave(lobes: Int, amp: Double, power: Double = 1.0, base: Double = 0.86, rotDeg: Double = -90.0): FloatArray = sample { raw ->
        val w = 0.5 + 0.5 * cos(lobes * (raw - Math.toRadians(rotDeg)))
        (base + amp * ((if (power == 1.0) w else w.pow(power)) * 2.0 - 1.0)).toFloat()
    }
    private fun regPoly(sides: Int, roundness: Double = 0.14): FloatArray {
        val sector = 2.0 * PI / sides
        return sample { raw ->
            val a = ((raw + Math.toRadians(90.0)) % (2.0 * PI) + 2.0 * PI) % (2.0 * PI)
            val local = (a % sector) - sector * 0.5
            val polyR = cos(sector * 0.5) / cos(local).coerceAtLeast(0.2)
            (polyR * (1.0 - roundness) + 0.90 * roundness).toFloat().coerceIn(0.45f, 1f)
        }
    }

    private val circle = FloatArray(SAMPLES) { 0.88f }
    private val oval = superellipse(2.0, -45.0, 1.0, 0.62)
    private val pill = superellipse(3.6, 20.0, 1.02, 0.64)
    private val square = superellipse(5.5, 0.0, 0.88, 0.88)
    private val pentagon = regPoly(5, 0.28)
    private val diamond = regPoly(4, 0.24)
    private val triangle = regPoly(3, 0.30)
    private val gem = regPoly(6, 0.20)
    private val clover4 = polarWave(4, 0.18, 0.78, 0.78, -45.0)
    private val clover8 = polarWave(8, 0.12, 0.82, 0.82)
    private val flower = polarWave(8, 0.17, 0.68, 0.80)
    private val cookie4 = polarWave(4, 0.13, 0.70, 0.82, -45.0)
    private val cookie6 = polarWave(6, 0.10, 0.85, 0.84)
    private val cookie9 = polarWave(9, 0.10, 0.95, 0.84)
    private val cookie12 = polarWave(12, 0.085, 1.0, 0.85)
    private val sunny = polarWave(8, 0.13, 1.25, 0.83)
    private val softBurst = polarWave(10, 0.16, 1.45, 0.80)
    private val burst = polarWave(12, 0.19, 1.75, 0.78)
    private val puffy = polarWave(6, 0.13, 0.55, 0.82)
    private val heart = polarWave(4, 0.22, 1.15, 0.72, 0.0)
    private val puffyDiamond = polarWave(4, 0.21, 0.95, 0.76)
    private val arch = sample { raw -> if (sin(raw) > 0.15) (0.76 - 0.10 * sin(3.0 * raw)).toFloat() else 0.88f }
    private val ghostish = sample { raw -> if (sin(raw) > 0.1) (0.80 + 0.11 * cos(6.0 * raw)).toFloat() else (0.90 - 0.06 * abs(cos(raw))).toFloat() }
    private val bun = superellipse(2.6, 0.0, 0.94, 0.76)

    private val sets = listOf(
        listOf(softBurst, cookie9, pentagon, pill, sunny, cookie4, oval),
        listOf(flower, clover4, sunny, clover8, puffy),
        listOf(cookie4, cookie6, cookie9, cookie12),
        listOf(heart, puffyDiamond, clover4, puffyDiamond),
        listOf(softBurst, burst, sunny, cookie12),
        listOf(circle, square, pentagon, diamond, triangle, gem),
        listOf(ghostish, circle, bun, arch),
        listOf(oval, burst, flower, gem, cookie12, ghostish, heart, pill),
    )

    private val settleSec: Float by lazy {
        val w = sqrt(MORPH_STIFFNESS.toDouble())
        val r = -MORPH_DAMPING * w
        val wd = w * sqrt(1.0 - MORPH_DAMPING * MORPH_DAMPING)
        val c2 = -r / wd
        (ln(0.1 / sqrt(1.0 + c2 * c2)) / r).toFloat()
    }

    private fun springProgress(tSec: Float): Float {
        if (tSec <= 0f) return 0f
        if (tSec >= settleSec) return 1f
        val w = sqrt(MORPH_STIFFNESS.toDouble())
        val r = -MORPH_DAMPING * w
        val wd = w * sqrt(1.0 - MORPH_DAMPING * MORPH_DAMPING)
        val c2 = -r / wd
        return (1.0 - exp(r * tSec) * (cos(wd * tSec) + c2 * sin(wd * tSec))).toFloat().coerceIn(0f, 1.25f)
    }

    fun writePath(out: Path, cx: Float, cy: Float, radius: Float, elapsedMs: Long, setIndex: Int) {
        val set = sets[setIndex.coerceIn(0, sets.lastIndex)]
        val t = elapsedMs.coerceAtLeast(0L)
        val cycle = (t / MORPH_INTERVAL_MS).toInt()
        val progress = springProgress((t % MORPH_INTERVAL_MS) / 1000f)
        val from = set[cycle % set.size]
        val to = set[(cycle + 1) % set.size]
        val rotRad = Math.toRadians((90f * progress + ((90L * cycle) % 360L) + 360f * ((t % GLOBAL_ROTATION_MS).toFloat() / GLOBAL_ROTATION_MS)).toDouble())
        out.reset()
        for (i in 0 until SAMPLES) {
            val r = (from[i] + (to[i] - from[i]) * progress) * radius
            val a = (2.0 * PI * i / SAMPLES) + rotRad
            val x = cx + (cos(a) * r).toFloat()
            val y = cy + (sin(a) * r).toFloat()
            if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
        }
        out.close()
    }
}

@Composable
fun AyXlateLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 28.dp,
    setOverride: Int? = null,
) {
    if (setOverride == null && !AppPrefs.loadingShapesOn.value) {
        CircularProgressIndicator(modifier = modifier.size(size), color = color, strokeWidth = (size.value * 0.09f).coerceIn(1.8f, 3.2f).dp)
        return
    }
    val active = setOverride ?: AppPrefs.loadingShapeSet.intValue
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(active) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { elapsedMs = it - start }
    }
    val path = remember { Path() }
    Canvas(modifier.size(size)) {
        AyXlateLoadingShapes.writePath(path, this.size.width * 0.5f, this.size.height * 0.5f, this.size.minDimension * 0.44f, elapsedMs, active)
        drawPath(path, color = color)
    }
}

@Composable
fun AyXlateHeroMorphEmblem(
    badgeSizeDp: Int,
    color: Color = Color.White,
    fast: Boolean = false,
    content: @Composable () -> Unit,
) {
    val setIdx = if (AppPrefs.loadingShapesOn.value) AppPrefs.loadingShapeSet.intValue else 2
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(setIdx, fast) {
        val start = withFrameMillis { it }
        val speed = if (fast) 1.55f else 0.72f
        while (true) withFrameMillis { elapsedMs = ((it - start) * speed).toLong() }
    }
    val path = remember { Path() }
    Box(Modifier.size(badgeSizeDp.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            AyXlateLoadingShapes.writePath(path, size.width * 0.5f, size.height * 0.5f, size.minDimension * 0.5f, elapsedMs, setIdx)
            drawPath(path, color = color)
        }
        content()
    }
}
