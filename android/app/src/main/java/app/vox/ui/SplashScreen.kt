package app.vox.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vox.ui.components.Emblem
import app.vox.ui.components.GothicTitle
import app.vox.ui.components.Label
import app.vox.ui.components.PText
import app.vox.ui.theme.Phos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BOOT_LINES = listOf(
    "++ VOX-CASTER AWAKENING ++",
    "LITANY OF IGNITION ........ COMPLETE",
    "BINDING NOOSPHERIC CHANNELS . COMPLETE",
    "CALIBRATING AUGUR-ARRAY ..... COMPLETE",
    "COGITATOR LINK ........... STABLE",
    "AUSPEX ONLINE. THE EMPEROR PROTECTS.",
)

/**
 * Opening sequence: the tube warms up as a bright line that opens into the picture, the eagle spins in with a green
 * glow, then the boot log types out. Tap anywhere to skip.
 */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val finish by rememberUpdatedState(onDone)
    val tube = remember { Animatable(0f) }
    val spin = remember { Animatable(0f) }
    val appear = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val bootLines = remember { mutableStateListOf<String>() }

    LaunchedEffect(Unit) { tube.animateTo(1f, tween(900)) }
    LaunchedEffect(Unit) {
        delay(700)
        launch { appear.animateTo(1f, tween(450)) }
        launch {
            delay(2300)
            titleAlpha.animateTo(1f, tween(1200))
        }
        spin.animateTo(900f, tween(3400, easing = CubicBezierEasing(0.22f, 0.8f, 0.25f, 1f)))
    }
    LaunchedEffect(Unit) {
        delay(1500)
        for (line in BOOT_LINES) {
            bootLines.add("")
            val idx = bootLines.lastIndex
            for (i in 1..line.length) {
                bootLines[idx] = line.substring(0, i)
                delay(18)
            }
            delay(260)
        }
        delay(900)
        finish()
    }

    val idle = rememberInfiniteTransition(label = "idle")
    val sway by idle.animateFloat(0f, 16f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Reverse), label = "sway")
    val pulse by idle.animateFloat(0.55f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF08170D), Color(0xFF010302)), radius = 1400f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finish() },
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f))
            Box(
                Modifier
                    .size(270.dp)
                    .drawBehind {
                        drawCircle(
                            Brush.radialGradient(listOf(Phos.Green.copy(alpha = 0.28f * pulse * appear.value), Color.Transparent)),
                            radius = size.minDimension * 0.62f,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val progress = (spin.value / 300f).coerceIn(0f, 1f)
                val scale = 0.45f + 0.55f * progress
                Emblem(
                    Modifier
                        .size(250.dp)
                        .graphicsLayer {
                            rotationY = spin.value + if (spin.value >= 900f) sway else 0f
                            cameraDistance = 14f * density
                            scaleX = scale
                            scaleY = scale
                            alpha = appear.value
                        },
                )
            }
            GothicTitle("Vox", Modifier.alpha(titleAlpha.value).padding(top = 6.dp), size = 62.sp)
            Label("IMPERIAL VOX-CASTER", Modifier.alpha(titleAlpha.value), size = 11.sp)
            Box(Modifier.weight(0.6f))
            Column(Modifier.fillMaxWidth().height(120.dp).padding(horizontal = 24.dp)) {
                bootLines.takeLast(6).forEach { PText(it, size = 18.sp, color = Phos.Green, maxLines = 1) }
            }
            Label("TOUCH TO PROCEED", Modifier.padding(bottom = 28.dp, top = 8.dp), color = Phos.GreenDim, size = 10.sp)
        }

        // tube warm-up: a bright line opens into the picture
        Canvas(Modifier.fillMaxSize()) {
            val p = tube.value
            if (p < 1f) {
                val opening = p < 0.45f
                val w = size.width * (if (opening) (p / 0.45f).coerceAtLeast(0.02f) else 1f)
                val h = if (opening) 2.dp.toPx() else 2.dp.toPx() + (size.height - 2.dp.toPx()) * ((p - 0.45f) / 0.55f)
                val a = if (opening) 1f else 1f - (p - 0.45f) / 0.55f
                drawRect(
                    Color(0xFFD6FFE0).copy(alpha = a),
                    topLeft = Offset((size.width - w) / 2, (size.height - h) / 2),
                    size = Size(w, h),
                )
            }
        }
    }
}
