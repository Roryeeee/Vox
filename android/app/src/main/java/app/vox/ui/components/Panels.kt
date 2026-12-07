package app.vox.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vox.ui.theme.CogFonts
import app.vox.ui.theme.Phos

// ---------------------------------------------------------------------- text

/** Phosphor text: terminal font with a soft glow. */
@Composable
fun PText(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 20.sp,
    color: Color = Phos.Bone,
    font: FontFamily = CogFonts.Mono,
    glow: Boolean = true,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign? = null,
) {
    androidx.compose.material3.Text(
        text = text,
        modifier = modifier,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        style = TextStyle(
            fontFamily = font,
            fontSize = size,
            color = color,
            letterSpacing = letterSpacing,
            lineHeight = size * 1.05f,
            shadow = if (glow) Shadow(color.copy(alpha = 0.7f), Offset.Zero, 8f) else null,
        ),
    )
}

/** Small spaced-out caps label in the angular label font. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = Phos.Soft, size: TextUnit = 12.sp) {
    PText(text.uppercase(), modifier, size = size, color = color, font = CogFonts.Label, glow = false, letterSpacing = 2.5.sp)
}

/** Blackletter title with a green glow. */
@Composable
fun GothicTitle(text: String, modifier: Modifier = Modifier, size: TextUnit = 30.sp, color: Color = Phos.GreenLight) {
    PText(text, modifier, size = size, color = color, font = CogFonts.Gothic, textAlign = TextAlign.Center)
}

// ---------------------------------------------------------------------- panels

private val FrameBrush = Brush.linearGradient(listOf(Color(0xFF6A6E63), Color(0xFF23261F), Color(0xFF4F5348)))

/** Riveted gunmetal frame with notched corners and a phosphor glow inside. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    notch: Dp = 10.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val outer = CutCornerShape(notch)
    val inner = CutCornerShape(notch - 1.dp)
    var m = modifier.clip(outer).background(FrameBrush).padding(2.dp).clip(inner)
        .background(Brush.verticalGradient(listOf(Phos.Iron2, Phos.Iron)))
        .border(1.dp, Phos.Green.copy(alpha = 0.22f), inner)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Box(m, content = content)
}

/** A thin brass-free divider: green line with a glowing diamond in the middle. */
@Composable
fun Rule(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(14.dp).padding(horizontal = 16.dp)) {
        val y = size.height / 2
        drawLine(
            Brush.horizontalGradient(listOf(Color.Transparent, Phos.GreenMid, Color.Transparent)),
            Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(),
        )
        val c = Offset(size.width / 2, y)
        val r = 4.5.dp.toPx()
        val d = Path().apply {
            moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close()
        }
        drawCircle(Phos.Green.copy(alpha = 0.25f), radius = r * 2.2f, center = c)
        drawPath(d, Phos.Green)
    }
}

// ---------------------------------------------------------------------- buttons

enum class BtnStyle { Primary, Dark, Danger }

@Composable
fun VoxButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: BtnStyle = BtnStyle.Primary,
    small: Boolean = false,
    enabled: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    val shape = CutCornerShape(7.dp)
    val (brush, fg) = when (style) {
        BtnStyle.Primary -> Brush.verticalGradient(listOf(Color(0xFF8BFFAC), Color(0xFF3FD06E), Color(0xFF1F8A45))) to Color(0xFF02140A)
        BtnStyle.Dark -> Brush.verticalGradient(listOf(Color(0xFF14221A), Color(0xFF08110B))) to Phos.Green
        BtnStyle.Danger -> Brush.verticalGradient(listOf(Color(0xFFD6372D), Color(0xFF7A1010))) to Color(0xFFFFE9E4)
    }
    var m = modifier.clip(shape).background(brush)
    if (style == BtnStyle.Dark) m = m.border(1.dp, Phos.GreenDim, shape)
    m = m.clickable(enabled = enabled) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    Box(
        m.padding(horizontal = if (small) 10.dp else 16.dp, vertical = if (small) 6.dp else 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        PText(
            text.uppercase(), size = if (small) 12.sp else 14.sp, color = if (enabled) fg else fg.copy(alpha = 0.4f),
            font = CogFonts.Label, glow = false, letterSpacing = 2.sp, maxLines = 1,
        )
    }
}

/** The push-to-talk button's look; the caller attaches the press gesture to [modifier]. */
@Composable
fun HoldButton(text: String, pressed: Boolean, modifier: Modifier = Modifier) {
    val shape = CutCornerShape(7.dp)
    val brush = if (pressed) {
        Brush.verticalGradient(listOf(Color(0xFFD6372D), Color(0xFF7A1010)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF8BFFAC), Color(0xFF3FD06E), Color(0xFF1F8A45)))
    }
    Box(modifier.clip(shape).background(brush).padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        PText(text.uppercase(), size = 12.sp, color = if (pressed) Color(0xFFFFE9E4) else Color(0xFF02140A), font = CogFonts.Label, glow = false, letterSpacing = 1.5.sp, maxLines = 1)
    }
}

// ---------------------------------------------------------------------- inputs

@Composable
fun TerminalField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    secret: Boolean = false,
    size: TextUnit = 20.sp,
    singleLine: Boolean = true,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .background(Color(0xFF010402))
            .border(1.dp, Phos.GreenDim)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        singleLine = singleLine,
        textStyle = TextStyle(
            fontFamily = CogFonts.Mono, fontSize = size, color = Phos.Green,
            shadow = Shadow(Phos.Green.copy(alpha = 0.6f), Offset.Zero, 6f),
        ),
        cursorBrush = SolidColor(Phos.Green),
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else VisualTransformation.None,
        decorationBox = { inner ->
            Box {
                if (value.isEmpty() && placeholder != null) PText(placeholder, size = size, color = Phos.GreenDim, glow = false)
                inner()
            }
        },
    )
}

/** Toggle shaped like a cogitator lever. */
@Composable
fun LeverSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val x by animateDpAsState(if (checked) 32.dp else 3.dp, label = "lever")
    val border = if (checked) Phos.Green else Phos.GreenDim
    Box(
        modifier
            .size(width = 58.dp, height = 26.dp)
            .clip(CircleShape)
            .background(Color(0xFF010402))
            .border(2.dp, border, CircleShape)
            .clickable(interactionSource = MutableInteractionSource(), indication = null) { onChange(!checked) },
    ) {
        Box(
            Modifier.offset(x = x, y = 2.dp).size(18.dp).clip(CircleShape)
                .background(if (checked) Brush.radialGradient(listOf(Color(0xFFEAFFF0), Color(0xFF2FB85D))) else Brush.radialGradient(listOf(Color(0xFF8A8E82), Color(0xFF2A2D27)))),
        )
    }
}

/** Square tick box in the terminal style. */
@Composable
fun TickBox(checked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.size(20.dp).border(1.5.dp, Phos.Green).padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Box(Modifier.fillMaxWidth().height(14.dp).background(Phos.Green))
    }
}

// ---------------------------------------------------------------------- message blocks

/** Incoming message: outlined terminal block with a `>` prompt and a bright left edge. */
@Composable
fun IncomingBlock(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = CutCornerShape(topStart = 0.dp, topEnd = 9.dp, bottomEnd = 0.dp, bottomStart = 9.dp)
    Box(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Phos.Green.copy(alpha = 0.10f), Phos.Green.copy(alpha = 0.04f))))
            .border(1.dp, Phos.GreenDim, shape)
            .drawBehind { drawRect(Phos.Green, size = Size(3.dp.toPx(), size.height)) },
    ) {
        Row(Modifier.padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 9.dp)) {
            PText(">", size = 20.sp, color = Phos.Green)
            Column(Modifier.padding(start = 6.dp), content = content)
        }
    }
}

/** Outgoing message: inverted phosphor block (black text on bright green). */
@Composable
fun OutgoingBlock(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = CutCornerShape(topStart = 9.dp, topEnd = 0.dp, bottomEnd = 9.dp, bottomStart = 0.dp)
    Column(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF8BFFAC), Color(0xFF4FE07C), Color(0xFF2FB85D))))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        content = content,
    )
}

/** Ring with a tick: the "received" mark that replaces a wax seal. */
@Composable
fun CheckRing(modifier: Modifier = Modifier) {
    Canvas(modifier.size(13.dp)) {
        drawCircle(Phos.Green, radius = size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        val p = Path().apply {
            fillType = PathFillType.NonZero
            moveTo(size.width * 0.28f, size.height * 0.52f)
            lineTo(size.width * 0.44f, size.height * 0.68f)
            lineTo(size.width * 0.74f, size.height * 0.32f)
        }
        drawPath(p, Phos.Green, style = Stroke(1.6.dp.toPx()))
    }
}

/** Dim a photo and tint it green, like a pict-capture on a cogitator. */
fun greenPictFilter(): androidx.compose.ui.graphics.ColorFilter =
    androidx.compose.ui.graphics.ColorFilter.colorMatrix(
        androidx.compose.ui.graphics.ColorMatrix(
            floatArrayOf(
                0.10f, 0.20f, 0.04f, 0f, 0f,
                0.30f, 0.59f, 0.11f, 0f, 0f,
                0.12f, 0.24f, 0.05f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )

@Composable
fun SpacerV(h: Dp) {
    androidx.compose.foundation.layout.Spacer(Modifier.height(h))
}

@Composable
fun RowSpaced(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, content = content)
}
