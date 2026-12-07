package app.vox.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.vox.R

/** Colours of the cogitator terminal: green phosphor on near-black, red and amber only for warnings. */
object Phos {
    val Void = Color(0xFF020604)
    val Iron = Color(0xFF06100A)
    val Iron2 = Color(0xFF0A1A10)
    val Green = Color(0xFF7DFF9A)
    val GreenLight = Color(0xFF9DFFB8)
    val GreenMid = Color(0xFF3FD06E)
    val GreenDim = Color(0xFF2F8A4C)
    val GreenDeep = Color(0xFF1C6234)
    val Bone = Color(0xFFC9FFD8)
    val Soft = Color(0xFF7FDC9A)
    val Muted = Color(0xFF4FA26A)
    val Blood = Color(0xFF8A1212)
    val BloodLight = Color(0xFFFF4A3D)
    val Amber = Color(0xFFFF9D2E)
    val Metal = Color(0xFF2A2D27)
    val MetalLight = Color(0xFF4A4E45)
}

object CogFonts {
    val Mono = FontFamily(Font(R.font.vt323))
    val Label = FontFamily(Font(R.font.share_tech_mono))
    val Gothic = FontFamily(Font(R.font.unifraktur))
}

/**
 * CRT look drawn over the whole app: scanlines, vignette, a slow flicker and a faint band rolling down the screen.
 * It does not take touches.
 */
@Composable
fun CrtOverlay(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "crt")
    val roll by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(7500, easing = LinearEasing)), label = "roll",
    )
    val flicker by transition.animateFloat(
        initialValue = 1f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 6000
                1f at 0
                1f at 5500
                0.78f at 5600
                1f at 5700
                0.88f at 5900
                1f at 6000
            },
            RepeatMode.Restart,
        ),
        label = "flicker",
    )
    Canvas(modifier.fillMaxSize()) {
        // moving band
        val bandH = 46.dp.toPx()
        val y = -bandH + (size.height + bandH) * roll
        drawRect(
            Brush.verticalGradient(
                listOf(Color.Transparent, Phos.Green.copy(alpha = 0.10f), Color.Transparent),
                startY = y, endY = y + bandH,
            ),
            topLeft = Offset(0f, y), size = Size(size.width, bandH),
        )
    }
    Canvas(
        modifier
            .fillMaxSize()
            .alpha(flicker)
            .drawWithCache {
                val step = 3.dp.toPx()
                val lines = Path()
                var y = 0f
                while (y < size.height) {
                    lines.moveTo(0f, y)
                    lines.lineTo(size.width, y)
                    y += step
                }
                val vignette = Brush.radialGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                    center = Offset(size.width / 2, size.height / 2),
                    radius = maxOf(size.width, size.height) * 0.75f,
                )
                onDrawBehind {
                    drawPath(lines, Color.Black.copy(alpha = 0.26f), style = Stroke(width = 1.dp.toPx()))
                    drawRect(vignette)
                }
            },
    ) {}
}
