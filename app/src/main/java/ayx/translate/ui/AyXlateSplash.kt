package ayx.translate.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * WhatsAyX-inspired kinetic splash screen for AyXlate:
 * - Atmospheric radial emerald aurora bloom
 * - Smooth cubic letter reveal centered at all times (zero jump)
 * - Expanding emerald halo ring + 4-point diamond starburst glints
 * - Silky GPU scale/fade depth dissolve directly into the Round-40 Home UI
 */
@Composable
fun AyXlateSplash(onFinished: () -> Unit) {
    val reveal = remember { Animatable(0f) }
    val halo = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        val ease = CubicBezierEasing(0.18f, 0.90f, 0.25f, 1f)
        launch { reveal.animateTo(1f, tween(760, easing = ease)) }
        delay(240L)
        launch { halo.animateTo(1f, tween(680, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))) }
        delay(680L)
        exit.animateTo(1f, tween(340, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
        onFinished()
    }

    val word = "Screen\nTranslate"
    val stars = remember {
        listOf(
            Triple(-112f, -38f, 11f),
            Triple(-58f, -54f, 14f),
            Triple(68f, -50f, 13f),
            Triple(118f, -26f, 10f),
            Triple(-86f, 46f, 10f),
            Triple(82f, 42f, 12f),
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val e = exit.value
                alpha = (1f - e).coerceIn(0f, 1f)
                val sc = 1f + 0.08f * e
                scaleX = sc
                scaleY = sc
            }
            .background(Color(0xFF07090C)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val r = reveal.value
            val h = halo.value

            // Atmospheric emerald aurora bloom
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF25D366).copy(alpha = 0.20f * r), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = size.minDimension * 0.56f,
                ),
                radius = size.minDimension * 0.56f,
                center = Offset(cx, cy),
            )

            // Expanding halo shockwave ring
            if (h > 0.01f && h < 0.99f) {
                val ringR = size.minDimension * (0.14f + 0.38f * h)
                drawCircle(
                    color = Color(0xFF25D366).copy(alpha = (1f - h) * 0.45f),
                    radius = ringR,
                    center = Offset(cx, cy),
                    style = Stroke(width = (3.5f * (1f - h) + 0.8f) * density),
                )
            }

            // 4-point diamond starburst sparkles
            val p = Path()
            stars.forEachIndexed { idx, (ox, oy, sz) ->
                val local = ((r - 0.35f - idx * 0.07f) / 0.42f).coerceIn(0f, 1f)
                if (local > 0.02f) {
                    val pulse = sin(local * Math.PI).toFloat()
                    val sx = cx + ox * density
                    val sy = cy + oy * density
                    val rad = sz * density * pulse
                    p.reset()
                    p.moveTo(sx, sy - rad)
                    p.quadraticTo(sx, sy, sx + rad, sy)
                    p.quadraticTo(sx, sy, sx, sy + rad)
                    p.quadraticTo(sx, sy, sx - rad, sy)
                    p.quadraticTo(sx, sy, sx, sy - rad)
                    p.close()
                    drawPath(p, Color.White.copy(alpha = pulse * 0.92f))
                }
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.graphicsLayer {
                val r = reveal.value
                val sc = 0.86f + 0.14f * r
                scaleX = sc
                scaleY = sc
                alpha = r.coerceIn(0f, 1f)
            }) {
                Text(
                    word,
                    color = Color.White,
                    fontSize = 42.sp,
                    lineHeight = 46.sp,
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-1.2).sp,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "INSTANT TRANSLATE · BY iMAYX",
                color = Color(0xFF25D366).copy(alpha = ((reveal.value - 0.35f) / 0.65f).coerceIn(0f, 0.88f)),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.6.sp,
            )
        }
    }
}
