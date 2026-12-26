package com.vitrinapos.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.SeasonInfo
import com.vitrinapos.data.Seasons
import com.vitrinapos.data.Totals
import com.vitrinapos.data.percentText
import com.vitrinapos.ui.theme.AppTheme

// ================= Temporadas: el carrito de Vender vestido para la fecha (opción B aprobada) =================
// Marco fino del color de la temporada, fondo apenas teñido, los productos en un "papel de ticket" crema con el corte de
// serrucho abajo y puntitos entre el nombre y el monto, y el total en un talón con el degradado (serrucho arriba).
// Nada tapa letras, precios ni botones: los adornos van en una esquina reservada. Fuera de las fechas, todo como siempre.

/** Los colores de la temporada para esta pantalla (claro u oscuro: en oscuro el papel es oscuro y la letra se lee). */
class SeasonLook(val info: SeasonInfo, val dark: Boolean, surface: Color, onSurface: Color) {
    private fun c(hex: String) = Color(Seasons.argb(hex))
    val frame = c(info.frame)
    val talon1 = c(info.talon1)
    val talon2 = c(info.talon2)
    val button1 = c(info.button1)
    val button2 = c(info.button2)
    val buttonInk = c(info.buttonInk)
    val particle = c(info.particleColor)
    /** El fondo del carrito: 7 % del color de la temporada (10 % en oscuro). */
    val background = lerp(surface, frame, if (dark) 0.10f else 0.07f)
    /** El papel del ticket: crema en claro; en oscuro, un oscuro tibio. */
    val paper = if (dark) lerp(surface, Color(0xFFFFE9C7), 0.07f) else Color(0xFFFFFDF6)
    val dots = if (dark) onSurface.copy(alpha = 0.28f) else Color(0xFFE3D6CF)
    val title = if (dark) lerp(frame, Color.White, 0.45f) else lerp(frame, Color.Black, 0.22f)
    val talonBrush get() = Brush.linearGradient(listOf(talon1, talon2))
    val buttonBrush get() = Brush.horizontalGradient(listOf(button1, button2))
}

@Composable
fun rememberSeasonLook(info: SeasonInfo): SeasonLook {
    val dark = AppTheme.extra.isDark
    val surface = MaterialTheme.colorScheme.surface
    val on = MaterialTheme.colorScheme.onSurface
    return remember(info, dark, surface, on) { SeasonLook(info, dark, surface, on) }
}

/**
 * Forma con el corte de serrucho: abajo ([bottom]) como el papel que se rompe en la impresora, o arriba (el talón).
 * Las otras esquinas, redondeadas.
 */
class ZigzagShape(private val bottom: Boolean, private val tooth: Dp = 14.dp, private val depth: Dp = 8.dp, private val corner: Dp = 14.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val t = with(density) { tooth.toPx() }
        val d = with(density) { depth.toPx() }
        val r = with(density) { corner.toPx() }.coerceAtMost(size.height / 2)
        val w = size.width; val h = size.height
        val n = maxOf(1, (w / t).toInt())
        val step = w / n
        val p = Path()
        if (bottom) {
            p.moveTo(0f, r)
            p.quadraticBezierTo(0f, 0f, r, 0f)
            p.lineTo(w - r, 0f)
            p.quadraticBezierTo(w, 0f, w, r)
            p.lineTo(w, h - d)
            for (i in n - 1 downTo 0) { p.lineTo(i * step + step / 2, h); p.lineTo(i * step, h - d) }
            p.close()
        } else {
            p.moveTo(0f, d)
            for (i in 0 until n) { p.lineTo(i * step + step / 2, 0f); p.lineTo((i + 1) * step, d) }
            p.lineTo(w, h - r)
            p.quadraticBezierTo(w, h, w - r, h)
            p.lineTo(r, h)
            p.quadraticBezierTo(0f, h, 0f, h - r)
            p.close()
        }
        return Outline.Generic(p)
    }
}

/** El papel del ticket (los productos), con el corte de serrucho abajo. */
@Composable
fun SeasonPaper(look: SeasonLook, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = remember { ZigzagShape(bottom = true, corner = 12.dp) }
    Box(modifier.shadow(5.dp, shape, ambientColor = look.frame.copy(alpha = 0.25f), spotColor = look.frame.copy(alpha = 0.25f)).clip(shape).background(look.paper)
        .padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 10.dp).testTag("temporada-ticket")) { content() }
}

/** Puntitos entre el nombre y el monto, como en un ticket. */
@Composable
fun DottedLeader(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.height(2.dp)) {
        val r = 1.dp.toPx()
        var x = r
        while (x < size.width - r) { drawCircle(color, r * 0.85f, Offset(x, size.height / 2)); x += 4.dp.toPx() }
    }
}

/** El talón del total: degradado de la temporada con el serrucho arriba y unas partículas suaves. */
@Composable
fun SeasonTalon(look: SeasonLook, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = remember { ZigzagShape(bottom = false, corner = 16.dp) }
    Box(modifier.shadow(6.dp, shape, ambientColor = look.talon2.copy(alpha = 0.35f), spotColor = look.talon2.copy(alpha = 0.35f)).clip(shape).background(look.talonBrush).testTag("temporada-talon")) {
        SeasonParticles(look, Modifier.matchParentSize())
        Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 10.dp)) { content() }
    }
}

/** Subtotal, ITBIS y el Total grande en blanco (los mismos renglones que el carrito de siempre). */
@Composable
fun SeasonTotals(t: Totals, symbol: String, taxName: String, envNet: Long = 0) {
    val soft = Color.White.copy(alpha = 0.88f)
    @Composable fun row(label: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = soft, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
        Text(value, color = soft, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
    }
    Column {
        if (t.mixed) {
            if (t.discount > 0) row("Descuento", "-" + Money.format(t.discount, symbol))
            row("Subtotal (sin $taxName)", Money.format(t.beforeTax, symbol))
            if (t.exempt > 0) Text("De eso, exento ${Money.format(t.exempt, symbol)}", fontSize = 12.sp, color = soft)
            t.byRate.entries.sortedByDescending { it.key }.forEach { (rate, tax) -> row("$taxName ${percentText(rate)}", Money.format(tax, symbol)) }
        } else {
            row("Subtotal", Money.format(t.gross, symbol))
            if (t.discount > 0) row("Descuento", "-" + Money.format(t.discount, symbol))
            if (t.tax > 0) row(if (t.taxIncluded) "$taxName incluido" else taxName, Money.format(t.tax, symbol))
        }
        Canvas(Modifier.fillMaxWidth().padding(vertical = 7.dp).height(1.dp)) {
            drawLine(Color.White.copy(alpha = 0.45f), Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text("Total", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(bottom = 3.dp))
            Text(Money.format(t.total, symbol), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
        }
        if (envNet != 0L) Text(
            (if (envNet > 0) "+ Depósito de envases " else "− Envases que trajo ") + Money.format(kotlin.math.abs(envNet), symbol) + " (no es venta)",
            color = soft, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp),
        )
    }
}

// ---------- Adornos ----------

/** Partículas quietas (nieve, destellos o corazones), suaves y pequeñas: van detrás de las letras. */
@Composable
fun SeasonParticles(look: SeasonLook, modifier: Modifier = Modifier, count: Int = 10) {
    val kind = look.info.particle
    if (kind.isBlank()) return
    Canvas(modifier) {
        for (i in 0 until count) {
            fun r(k: Int): Float { val v = kotlin.math.sin(i * 12.9898 + k * 78.233 + count) * 43758.5453; return (v - kotlin.math.floor(v)).toFloat() }
            val c = Offset(r(1) * size.width, (0.12f + r(2) * 0.84f) * size.height)
            val s = (3.5f + r(3) * 3f).dp.toPx()
            when (kind) {
                Seasons.Particles.SNOW -> snowflake(c, s, look.particle.copy(alpha = 0.24f))
                Seasons.Particles.HEARTS -> heart(c, s, look.particle.copy(alpha = 0.22f))
                else -> spark(c, s, look.particle.copy(alpha = 0.38f))
            }
        }
    }
}

private fun DrawScope.snowflake(c: Offset, s: Float, color: Color) {
    for (k in 0 until 3) {
        val a = Math.PI * k / 3
        val dx = (kotlin.math.cos(a) * s).toFloat(); val dy = (kotlin.math.sin(a) * s).toFloat()
        drawLine(color, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), s * 0.28f, StrokeCap.Round)
    }
}

private fun DrawScope.spark(c: Offset, s: Float, color: Color) {
    val p = Path().apply {
        moveTo(c.x, c.y - s); quadraticBezierTo(c.x, c.y, c.x + s, c.y); quadraticBezierTo(c.x, c.y, c.x, c.y + s)
        quadraticBezierTo(c.x, c.y, c.x - s, c.y); quadraticBezierTo(c.x, c.y, c.x, c.y - s); close()
    }
    drawPath(p, color)
}

private fun DrawScope.heart(c: Offset, s: Float, color: Color) {
    val p = Path().apply {
        moveTo(c.x, c.y + s * 0.9f)
        cubicTo(c.x - s * 1.4f, c.y, c.x - s * 0.7f, c.y - s * 1.1f, c.x, c.y - s * 0.35f)
        cubicTo(c.x + s * 0.7f, c.y - s * 1.1f, c.x + s * 1.4f, c.y, c.x, c.y + s * 0.9f)
        close()
    }
    drawPath(p, color)
}

/** La rama de pino con bolitas (Navidad), dibujada a mano (como en la maqueta: viewBox 150 × 93). */
@Composable
fun ChristmasBranch(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val k = size.width / 150f
        scale(k, k, pivot = Offset.Zero) {
            val stem = Path().apply { moveTo(150f, 6f); cubicTo(110f, 10f, 80f, 4f, 40f, 16f) }
            drawPath(stem, Color(0xFF2E6B3A), style = Stroke(4f))
            for (i in 0 until 11) {
                val x = 148f - i * 10.5f; val y = 6f + i * 0.9f
                val needle = Color(0xFF3E8A4B)
                drawLine(needle, Offset(x, y), Offset(x - 7f, y - 6f), 2.2f, StrokeCap.Round)
                drawLine(needle, Offset(x, y), Offset(x - 6f, y + 7f), 2.2f, StrokeCap.Round)
                drawLine(needle, Offset(x, y), Offset(x - 9f, y + 1f), 2.2f, StrokeCap.Round)
            }
            val gold = Color(0xFFE9C46A); val red = Color(0xFFC1272D)
            fun bauble(x: Float, top: Float, len: Float, r: Float, color: Color) {
                drawLine(gold, Offset(x, top), Offset(x, top + len), 1f)
                drawCircle(color, r, Offset(x, top + len + r - 1f))
                drawCircle(Color.White.copy(alpha = 0.6f), r * 0.28f, Offset(x - r * 0.3f, top + len + r * 0.7f - 1f))
            }
            bauble(118f, 8f, 32f, 7f, red)
            bauble(88f, 9f, 19f, 5.5f, gold)
            bauble(62f, 12f, 40f, 6f, red)
        }
    }
}

/** El lacito dorado sobre el botón Cobrar (Navidad). */
@Composable
fun SeasonBow(modifier: Modifier = Modifier) {
    Canvas(modifier.size(30.dp, 23.dp)) {
        val k = size.width / 34f
        scale(k, k, pivot = Offset.Zero) {
            val gold = Color(0xFFE9C46A)
            drawPath(Path().apply { moveTo(17f, 13f); cubicTo(8f, 2f, 1f, 6f, 3f, 12f); cubicTo(5f, 18f, 12f, 16f, 17f, 13f); close() }, gold)
            drawPath(Path().apply { moveTo(17f, 13f); cubicTo(26f, 2f, 33f, 6f, 31f, 12f); cubicTo(29f, 18f, 22f, 16f, 17f, 13f); close() }, gold)
            val tail = Color(0xFFD4A63E)
            drawPath(Path().apply { moveTo(15f, 13f); lineTo(10f, 25f); lineTo(14f, 23f); lineTo(17f, 26f); close() }, tail)
            drawPath(Path().apply { moveTo(19f, 13f); lineTo(24f, 25f); lineTo(20f, 23f); lineTo(17f, 26f); close() }, tail)
            drawCircle(Color(0xFFC99A2E), 3.2f, Offset(17f, 13f))
        }
    }
}

/** Lo que se le deja libre a la derecha del encabezado "Venta actual" para que el adorno no tape nada. */
fun seasonCornerSpace(info: SeasonInfo): Dp = when (info.corner) {
    Seasons.Corners.BRANCH -> 58.dp
    Seasons.Corners.FLAG -> 0.dp
    Seasons.Corners.BADGE -> 0.dp
    else -> 42.dp
}

/** El adorno de la esquina de arriba a la derecha del carrito (va en el espacio reservado: no tapa nada). */
@Composable
fun BoxScope.SeasonCorner(app: AppState, look: SeasonLook, modifier: Modifier = Modifier) {
    val i = look.info
    when (i.corner) {
        Seasons.Corners.BRANCH -> ChristmasBranch(modifier.align(Alignment.TopEnd).size(100.dp, 62.dp).testTag("temporada-adorno"))
        Seasons.Corners.FLAG -> Canvas(modifier.align(Alignment.TopCenter).fillMaxWidth().height(5.dp).testTag("temporada-adorno")) {
            val w = size.width / 3
            drawRect(Color(0xFF002D62), Offset.Zero, Size(w, size.height))
            drawRect(Color.White, Offset(w, 0f), Size(w, size.height))
            drawRect(Color(0xFFCE1126), Offset(2 * w, 0f), Size(w, size.height))
        }
        Seasons.Corners.BADGE -> Text("OFERTAS", color = Color(0xFF111111), fontWeight = FontWeight.Black, fontSize = 10.sp, letterSpacing = 1.sp,
            modifier = modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 10.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFE2B54E))
                .padding(horizontal = 7.dp, vertical = 2.dp).testTag("temporada-adorno"))
        Seasons.Corners.IMAGE -> {
            val file = com.vitrinapos.data.LocalSeasons.imageFile(app.seasonImagesDir, i)
            val bmp = remember(file?.path, file?.exists()) { file?.takeIf { it.exists() }?.let { app.platform.decodeImage(it, 128) } }
            if (bmp != null) Image(bmp, null, modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(40.dp).testTag("temporada-adorno"))
            else if (i.emoji.isNotBlank()) EmojiCorner(i.emoji, modifier)
        }
        else -> if (i.emoji.isNotBlank()) EmojiCorner(i.emoji, modifier)
    }
}

@Composable
private fun BoxScope.EmojiCorner(emoji: String, modifier: Modifier) {
    Text(emoji, fontSize = 26.sp, modifier = modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp).testTag("temporada-adorno"))
}

/** El adorno pequeño de la barra del carrito del celular (un emoji o una ramita con dos bolitas). */
@Composable
fun SeasonMiniOrnament(look: SeasonLook, modifier: Modifier = Modifier) {
    val i = look.info
    when (i.corner) {
        Seasons.Corners.BRANCH -> Canvas(modifier.size(24.dp, 17.dp).testTag("temporada-adorno")) {
            val k = size.height / 30f
            scale(k, k, pivot = Offset.Zero) {
                drawPath(Path().apply { moveTo(34f, 4f); cubicTo(24f, 6f, 14f, 3f, 2f, 8f) }, Color(0xFF3E8A4B), style = Stroke(2.4f))
                for (n in 0 until 5) { val x = 32f - n * 6.5f; drawLine(Color(0xFF5FA86A), Offset(x, 4.5f), Offset(x - 4f, 1f), 1.6f, StrokeCap.Round); drawLine(Color(0xFF5FA86A), Offset(x, 4.5f), Offset(x - 3.5f, 8.5f), 1.6f, StrokeCap.Round) }
                drawLine(Color(0xFFE9C46A), Offset(24f, 6f), Offset(24f, 16f), 0.8f); drawCircle(Color(0xFFE9C46A), 4f, Offset(24f, 20f))
                drawLine(Color(0xFFE9C46A), Offset(12f, 6f), Offset(12f, 20f), 0.8f); drawCircle(Color(0xFFFFFFFF), 4.4f, Offset(12f, 24.5f)); drawCircle(Color(0xFFC1272D), 3.6f, Offset(12f, 24.5f))
            }
        }
        Seasons.Corners.BADGE -> Text("OFERTAS", color = Color(0xFF111111), fontWeight = FontWeight.Black, fontSize = 9.sp,
            modifier = modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xFFE2B54E)).padding(horizontal = 5.dp, vertical = 1.dp).testTag("temporada-adorno"))
        else -> if (i.emoji.isNotBlank()) Text(i.emoji, fontSize = 13.sp, lineHeight = 15.sp, modifier = modifier.testTag("temporada-adorno"))
    }
}

/** El botón Cobrar del color de la temporada (con el lacito en Navidad). Mismo tamaño que el de siempre. */
@Composable
fun SeasonButtonBackground(look: SeasonLook, enabled: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier) {
        content()
        if (look.info.bow && enabled) SeasonBow(Modifier.align(Alignment.TopCenter).offset(y = (-12).dp))
    }
}

/**
 * Un renglón de ticket: a la izquierda [left] (se corta con "…" si no cabe), los puntitos y a la derecha [right], que
 * siempre se ve completo (el monto).
 */
@Composable
fun TicketLine(left: @Composable () -> Unit, right: @Composable () -> Unit, dots: Color, modifier: Modifier = Modifier) {
    androidx.compose.ui.layout.Layout(
        content = { left(); DottedLeader(dots); right() },
        modifier = modifier,
    ) { m, c ->
        val gap = 5.dp.roundToPx()
        val free = c.copy(minWidth = 0, minHeight = 0)
        val r = m[2].measure(free)
        val l = m[0].measure(free.copy(maxWidth = (c.maxWidth - r.width - gap * 2 - 8.dp.roundToPx()).coerceAtLeast(0)))
        val dotsW = (c.maxWidth - l.width - r.width - gap * 2).coerceAtLeast(0)
        val d = m[1].measure(androidx.compose.ui.unit.Constraints.fixed(dotsW, 2.dp.roundToPx()))
        val h = maxOf(l.height, r.height)
        layout(c.maxWidth, h) {
            l.place(0, (h - l.height) / 2)
            d.place(l.width + gap, (h * 0.62f).toInt())
            r.place(c.maxWidth - r.width, (h - r.height) / 2)
        }
    }
}
