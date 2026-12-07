package app.vox.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.vox.ui.theme.EaglePaths
import app.vox.ui.theme.Phos

/**
 * ============================  YOUR LOGO GOES HERE  ============================
 * To use your own emblem instead of the drawn eagle, put a square PNG (transparent background,
 * ideally 512x512 or larger) at:
 *
 *     android/app/src/main/assets/emblem.png
 *
 * The splash screen, headers and call screen will then show (and spin) your image.
 * Delete the file to go back to the drawn eagle. See docs/branding.md.
 * ================================================================================
 */
const val CUSTOM_EMBLEM_ASSET = "emblem.png"

/** The user's logo, cropped to its artwork. [tint] is true for a dark logo, which would vanish on the black screen. */
private class CustomEmblem(val image: ImageBitmap, val tint: Boolean)

private fun loadCustomEmblem(context: Context): CustomEmblem? {
    return try {
        val src = context.assets.open(CUSTOM_EMBLEM_ASSET).use { BitmapFactory.decodeStream(it) } ?: return null
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        var lum = 0.0
        var n = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = px[y * w + x]
                if ((c ushr 24) > 24) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    lum += (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
                    n++
                }
            }
        }
        if (maxX < 0) return CustomEmblem(src.asImageBitmap(), false)
        val pad = (maxOf(maxX - minX, maxY - minY) * 0.04f).toInt()
        val x0 = maxOf(0, minX - pad)
        val y0 = maxOf(0, minY - pad)
        val x1 = minOf(w, maxX + pad + 1)
        val y1 = minOf(h, maxY + pad + 1)
        val cropped: Bitmap = Bitmap.createBitmap(src, x0, y0, x1 - x0, y1 - y0)
        CustomEmblem(cropped.asImageBitmap(), tint = n > 0 && lum / n < 0.30)
    } catch (e: Exception) {
        null
    }
}

/** The drawn eagle, parsed once from [EaglePaths]. */
private object Eagle {
    private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()

    val half: Path = Path().apply {
        addPath(parse(EaglePaths.HALF_WING))
        addPath(parse(EaglePaths.HALF_WING2))
        addPath(parse(EaglePaths.HALF_WINGTOP))
        addPath(parse(EaglePaths.HALF_NECK))
        addPath(parse(EaglePaths.HALF_HEAD))
        addPath(parse(EaglePaths.HALF_BEAK))
        addPath(parse(EaglePaths.HALF_CREST))
        addPath(parse(EaglePaths.HALF_LEG))
    }
    val ribs: Path = parse(EaglePaths.HALF_RIBS)
    val center: Path = Path().apply {
        addPath(parse(EaglePaths.TAIL))
        addPath(parse(EaglePaths.BODY))
        addPath(parse(EaglePaths.CROWN))
        addPath(parse(EaglePaths.COG))
    }
    val skull: Path = parse(EaglePaths.SKULL)
}

@Composable
fun Emblem(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val custom = remember { loadCustomEmblem(context) }
    if (custom != null) {
        Image(
            custom.image, contentDescription = "Vox emblem", modifier = modifier, contentScale = ContentScale.Fit,
            colorFilter = if (custom.tint) ColorFilter.tint(Phos.Green) else null,
        )
        return
    }

    val transition = rememberInfiniteTransition(label = "sheen")
    val sheen by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3400, easing = LinearEasing)), label = "sheenPos",
    )
    val body = Brush.verticalGradient(
        0f to Color(0xFFD9FFE4), 0.35f to Color(0xFF6BEB92), 0.7f to Color(0xFF27A055), 1f to Color(0xFF0F5A2C),
        startY = 0f, endY = 200f,
    )
    val outline = Color(0xFF03170A)

    Canvas(modifier.aspectRatio(1f)) {
        scale(size.width / 200f, size.width / 200f, pivot = Offset.Zero) {
            // halo ring
            drawCircle(Color(0xFF2F8A4C), radius = 88f, center = Offset(100f, 100f), style = Stroke(width = 1.2f))

            fun drawBody(brush: Brush, stroke: Boolean) {
                drawPath(Eagle.half, brush)
                withTransform({
                    translate(200f, 0f)
                    scale(-1f, 1f, pivot = Offset.Zero)
                }) { drawPath(Eagle.half, brush) }
                drawPath(Eagle.center, brush)
                if (stroke) {
                    drawPath(Eagle.half, outline, style = Stroke(width = 0.8f))
                    withTransform({
                        translate(200f, 0f)
                        scale(-1f, 1f, pivot = Offset.Zero)
                    }) { drawPath(Eagle.half, outline, style = Stroke(width = 0.8f)) }
                    drawPath(Eagle.center, outline, style = Stroke(width = 0.8f))
                }
            }

            drawBody(body, stroke = true)

            // feather ribs
            drawPath(Eagle.ribs, outline, style = Stroke(width = 0.9f))
            withTransform({
                translate(200f, 0f)
                scale(-1f, 1f, pivot = Offset.Zero)
            }) { drawPath(Eagle.ribs, outline, style = Stroke(width = 0.9f)) }

            // skull and glowing eyes
            drawPath(Eagle.skull, Color(0xFF010603))
            drawCircle(Phos.Green, radius = 2.6f, center = Offset(95.5f, 88f))
            drawCircle(Phos.Green, radius = 2.6f, center = Offset(104.5f, 88f))
            drawCircle(Color(0xFF010603), radius = 2f, center = Offset(63f, 40f))
            drawCircle(Color(0xFF010603), radius = 2f, center = Offset(137f, 40f))

            // moving sheen across the metal
            val x0 = -140f + 440f * sheen
            drawBody(
                Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color(0x61C8FFD9), Color.Transparent),
                    start = Offset(x0, 0f), end = Offset(x0 + 80f, 70f),
                ),
                stroke = false,
            )
        }
    }
}
