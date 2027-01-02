package com.vitrinapos.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Money
import com.vitrinapos.ui.theme.AppTheme

// ================= Fiados de equipos: el diseño del módulo (maqueta aprobada) =================
// Las piezas que se repiten en todas sus pantallas (y en las que vengan después): la tarjeta grande de arriba con el degradado,
// las cajitas de números, las etiquetas de estado, los anillos de avance, la tarjeta de cada fiado, la línea de las cuotas, las
// opciones grandes para elegir y la tarjeta del bloqueo (Fase 2).

/** Los colores del módulo (los de la maqueta). En modo oscuro los fondos suaves se vuelven translúcidos. */
object FiadoColors {
    val green = Color(0xFF0F7A69)
    val greenDark = Color(0xFF0B5C4F)
    val greenSoft = Color(0xFFE3F3EE)
    val amber = Color(0xFFB26B00)
    val amberSoft = Color(0xFFFFF3DC)
    val red = Color(0xFFC23A24)
    val redSoft = Color(0xFFFDE6E1)
    val blue = Color(0xFF2D5FBF)
    val blueSoft = Color(0xFFE7EEFC)
    val gray = Color(0xFF6C7773)
    val graySoft = Color(0xFFEEF0EF)
    val ink = Color(0xFF13201C)
    val lockInk = Color(0xFF4A3A99)
    val barAmber = Color(0xFFE3A33A)
    val barRed = Color(0xFFD9563F)
    val mint = Color(0xFF3DDC97)
}

@Composable
private fun soft(c: Color, light: Color): Color = if (AppTheme.extra.isDark) c.copy(alpha = 0.22f) else light

@Composable
private fun inkOn(c: Color): Color = if (AppTheme.extra.isDark) androidx.compose.ui.graphics.lerp(c, Color.White, 0.45f) else c

/** El color de cada estado: texto y fondo. */
@Composable
fun chipColors(chip: Fiados.Chip): Pair<Color, Color> = when (chip) {
    Fiados.Chip.OK, Fiados.Chip.PAID -> inkOn(FiadoColors.green) to soft(FiadoColors.green, FiadoColors.greenSoft)
    Fiados.Chip.TODAY, Fiados.Chip.FEES -> inkOn(FiadoColors.amber) to soft(FiadoColors.amber, FiadoColors.amberSoft)
    Fiados.Chip.LATE -> inkOn(FiadoColors.red) to soft(FiadoColors.red, FiadoColors.redSoft)
    Fiados.Chip.CANCELLED -> FiadoColors.gray to soft(FiadoColors.gray, FiadoColors.graySoft)
    Fiados.Chip.RECOVERED -> inkOn(FiadoColors.lockInk) to soft(FiadoColors.lockInk, Color(0xFFEDE9FB))
}

/** El color de cada cuota en la línea (y en la página del cliente). */
@Composable
fun cuotaColors(s: Debts.Status): Pair<Color, Color> = when (s) {
    Debts.Status.PAID -> inkOn(FiadoColors.green) to soft(FiadoColors.green, FiadoColors.greenSoft)
    Debts.Status.NEXT -> inkOn(FiadoColors.blue) to soft(FiadoColors.blue, FiadoColors.blueSoft)
    Debts.Status.LATE -> inkOn(FiadoColors.red) to soft(FiadoColors.red, FiadoColors.redSoft)
    Debts.Status.PENDING -> FiadoColors.gray to soft(FiadoColors.gray, FiadoColors.graySoft)
}

fun cuotaLabel(s: Debts.Status) = when (s) { Debts.Status.PAID -> "Pagada"; Debts.Status.NEXT -> "Próxima"; Debts.Status.LATE -> "Atrasada"; Debts.Status.PENDING -> "Pendiente" }

/** Una etiqueta redonda con su puntito ("● Al día"). */
@Composable
fun DotChip(text: String, fg: Color, bg: Color, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(fg))
        Spacer(Modifier.width(6.dp))
        Text(text, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

@Composable
fun StatusChip(chip: Fiados.Chip, modifier: Modifier = Modifier) {
    val (fg, bg) = chipColors(chip)
    DotChip(chip.label, fg, bg, modifier.testTag("estado-fiado"))
}

/** Un número dentro de la tarjeta grande: "Cobrado en diciembre RD$41,900" (con su puntito de color, si lo lleva). */
data class HeroStat(val label: String, val value: String, val dot: Color? = null, val tag: String = "")

/** La tarjeta grande de arriba: degradado verde, el título, el botón, la cifra grande y sus cajitas. */
@Composable
fun FiadoHero(
    title: String, subtitle: String, bigLabel: String, big: String, stats: List<HeroStat>, phone: Boolean, modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).drawBehind {
            drawRect(Brush.radialGradient(0f to Color(0xFF1FA088), 0.35f to FiadoColors.green, 1f to Color(0xFF0A3F36),
                center = Offset(size.width, 0f), radius = size.width * 1.25f))
            drawCircle(Color.White.copy(alpha = 0.06f), radius = 130.dp.toPx(), center = Offset(size.width - 70.dp.toPx(), size.height + 40.dp.toPx()))
        }.padding(horizontal = if (phone) 18.dp else 24.dp, vertical = if (phone) 18.dp else 22.dp).testTag("fiado-hero"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 23.sp else 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
            }
            action?.invoke()
        }
        Text(bigLabel, color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp))
        FitText(big, if (phone) 32.sp else 38.sp, fontWeight = FontWeight.Black, color = Color.White, minSize = 22.sp)
        Spacer(Modifier.height(12.dp))
        if (phone && stats.size == 3) {
            HeroStatTile(stats[0], Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { HeroStatTile(stats[1], Modifier.weight(1f)); HeroStatTile(stats[2], Modifier.weight(1f)) }
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { stats.forEach { HeroStatTile(it, Modifier.weight(1f)) } }
    }
}

@Composable
fun HeroStatTile(s: HeroStat, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.1f)).border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(16.dp))
        .padding(horizontal = 12.dp, vertical = 10.dp).let { m -> if (s.tag.isNotBlank()) m.testTag(s.tag) else m }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            s.dot?.let { Box(Modifier.size(8.dp).clip(CircleShape).background(it)); Spacer(Modifier.width(6.dp)) }
            Text(s.label, color = Color.White.copy(alpha = 0.8f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FitText(s.value, 17.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, minSize = 12.sp)
    }
}

/** Una cajita blanca con un número (reportes): "Por cobrar RD$148,300 · 12 activos". */
@Composable
fun StatTile(label: String, value: String, note: String, modifier: Modifier = Modifier, valueColor: Color = Color.Unspecified) {
    FiadoPanel(modifier) {
        Text(label, fontSize = 13.sp, color = AppTheme.extra.muted)
        FitText(value, 26.sp, fontWeight = FontWeight.Black, minSize = 16.sp, color = valueColor)
        Text(note, fontSize = 12.5.sp, color = AppTheme.extra.muted)
    }
}

/** El fondo de cada bloque del módulo: blanco, esquinas de 20 y una raya fina. */
@Composable
fun FiadoPanel(modifier: Modifier = Modifier, padding: Dp = 16.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    if (onClick != null) Surface(onClick = onClick, modifier = modifier, shape = shape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(padding), content = content)
    } else Surface(modifier = modifier, shape = shape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(horizontal = padding + 2.dp, vertical = padding), content = content)
    }
}

/** El anillo de avance con el % (o lo que se ponga) en el centro. */
@Composable
fun ProgressRing(pct: Int, color: Color, size: Dp = 54.dp, stroke: Dp = 6.dp, modifier: Modifier = Modifier, center: @Composable BoxScope.() -> Unit = {
    Text("$pct%", fontWeight = FontWeight.Black, fontSize = 12.sp)
}) {
    val track = if (AppTheme.extra.isDark) Color.White.copy(alpha = 0.12f) else Color(0xFFE9EEEC)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = stroke.toPx()
            val d = this.size.minDimension - w
            val tl = Offset(w / 2, w / 2)
            drawArc(track, 0f, 360f, false, tl, Size(d, d), style = Stroke(w))
            if (pct > 0) drawArc(color, -90f, 360f * pct.coerceIn(0, 100) / 100f, false, tl, Size(d, d), style = Stroke(w, cap = StrokeCap.Butt))
        }
        center()
    }
}

/** El anillo grande de la ficha: "6/16 cuotas". */
@Composable
fun CuotasRing(paid: Int, total: Int, size: Dp = 120.dp, modifier: Modifier = Modifier) {
    val pct = if (total <= 0) 100 else paid * 100 / total
    ProgressRing(pct, FiadoColors.green, size, size / 9, modifier.testTag("anillo-cuotas")) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$paid/$total", fontWeight = FontWeight.Black, fontSize = (size.value / 5).sp)
            Text("cuotas", fontSize = 11.sp, color = AppTheme.extra.muted)
        }
    }
}

/** El dibujito del equipo con su marca debajo (SAMSUNG, iPHONE). */
@Composable
fun DeviceThumb(brand: String, modifier: Modifier = Modifier, width: Dp = 52.dp, height: Dp = 64.dp) {
    Box(modifier.size(width, height + 6.dp)) {
        Box(Modifier.size(width, height).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(
            if (AppTheme.extra.isDark) listOf(Color(0xFF2B3640), Color(0xFF3A4654)) else listOf(Color(0xFFEEF2F7), Color(0xFFD7DFEB)))),
            contentAlignment = Alignment.Center) { Text("📱", fontSize = (width.value / 2).sp) }
        Text(Fiados.brandLabel(brand), Modifier.align(Alignment.BottomCenter).wrapContentWidth(unbounded = true).shadow(2.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp))
            .background(Color.White).padding(horizontal = 4.dp), fontSize = 8.5.sp, fontWeight = FontWeight.Black, color = Color(0xFF1C2A44), maxLines = 1, softWrap = false)
    }
}

/** Las pestañas de los filtros: la elegida en negro ("Todos 12 · Hoy 1 · Atrasados 2…"). */
@Composable
fun FiadoSegment(options: List<Triple<String, String, Int?>>, selected: String, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
        .padding(4.dp).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (key, label, n) ->
            val on = key == selected
            Row(Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                .clickable { onSelect(key) }.padding(horizontal = 12.dp, vertical = 7.dp).testTag("filtro-$key"), verticalAlignment = Alignment.CenterVertically) {
                Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.surface else AppTheme.extra.muted, maxLines = 1)
                if (n != null) Text(" $n", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    color = (if (on) MaterialTheme.colorScheme.surface else AppTheme.extra.muted).copy(alpha = 0.6f))
            }
        }
    }
}

/** Un botón cuadrado pequeño (💬, 💵) de la tarjeta de un fiado. */
@Composable
fun SmallAction(icon: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.size(38.dp).testTag(tag)) {
        Box(contentAlignment = Alignment.Center) { Text(icon, fontSize = 16.sp) }
    }
}

/**
 * La tarjeta de un fiado en el tablero: el equipo con su marca, el cliente y cómo va, su etiqueta, el anillo con el %, lo que
 * falta y los botones de recordar y cobrar. En el celular, sin anillo ni botones (se toca la tarjeta).
 */
@Composable
fun ContractCard(r: Fiados.Row, sym: String, phone: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit, onRemind: () -> Unit, onCollect: (() -> Unit)?) {
    val (ringColor, _) = chipColors(r.chip)
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth().testTag("fiado-${r.code}"), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, AppTheme.extra.line), shadowElevation = 1.dp) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            DeviceThumb(r.f.brand)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(r.f.device, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = if (phone) 2 else 1, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                Text("${r.f.clientName} · ${Fiados.cardLine(r, sym)}", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                Spacer(Modifier.height(6.dp))
                StatusChip(r.chip)
            }
            if (!phone) { Spacer(Modifier.width(10.dp)); ProgressRing(r.pct, ringColor) }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = if (phone) 84.dp else 120.dp)) {
                Text(Money.whole(if (r.active) r.owed else r.f.price, sym), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, maxLines = 1)
                Text(if (r.active) "por cobrar" else if (r.f.status == Fiados.PAID) "saldado" else "anulado", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (!phone) {
                Spacer(Modifier.width(12.dp))
                SmallAction("💬", "recordar-${r.code}", r.active, onRemind)
                Spacer(Modifier.width(8.dp))
                SmallAction("💵", "cobrar-${r.code}", r.active && onCollect != null) { onCollect?.invoke() }
            }
        }
    }
}

/** La línea de las cuotas: un puntito por cuota (lleno pagada, azul la próxima, rojo atrasada) con su fecha, monto y etiqueta. */
@Composable
fun CuotaTimeline(states: List<Debts.CuotaState>, sym: String, modifier: Modifier = Modifier, compact: Boolean = false, fee: (Debts.CuotaState) -> Long = { 0L }) {
    val line = if (AppTheme.extra.isDark) Color.White.copy(alpha = 0.14f) else Color(0xFFE3E8E6)
    Column(modifier.drawBehind {
        if (states.size > 1) drawLine(line, Offset(9.dp.toPx(), 18.dp.toPx()), Offset(9.dp.toPx(), size.height - 18.dp.toPx()), 2.dp.toPx())
    }) {
        states.forEach { s ->
            val (fg, bg) = cuotaColors(s.status)
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp).testTag("cuota-${s.c.n}"), verticalAlignment = Alignment.CenterVertically) {
                val dot = when (s.status) { Debts.Status.PAID -> FiadoColors.green; Debts.Status.NEXT -> FiadoColors.blue; Debts.Status.LATE -> FiadoColors.red; else -> Color(0xFFC7D0CC) }
                Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    if (s.status == Debts.Status.NEXT) Box(Modifier.size(18.dp).clip(CircleShape).background(FiadoColors.blue.copy(alpha = 0.14f)))
                    Box(Modifier.size(13.dp).clip(CircleShape).background(if (s.status == Debts.Status.PAID) dot else MaterialTheme.colorScheme.surface)
                        .border(2.5.dp, dot, CircleShape))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Cuota ${s.c.n} · ${if (compact) DatePick.dayMonth(s.c.due) else DatePick.dayShort(s.c.due)}", fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val f = fee(s)
                    if (f > 0) Text("+${Money.whole(f, sym)} de recargo", fontSize = 11.5.sp, color = FiadoColors.red, fontWeight = FontWeight.Bold)
                    else if (s.status != Debts.Status.PAID && s.paid > 0) Text("abonó ${Money.whole(s.paid, sym)}", fontSize = 11.5.sp, color = AppTheme.extra.muted)
                }
                Text(Money.whole(if (s.status == Debts.Status.PAID) s.c.amount else s.left, sym), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                DotChip(cuotaLabel(s.status), fg, bg, Modifier.widthIn(min = if (compact) 0.dp else 92.dp))
            }
        }
    }
}

/** La tarjeta morada del bloqueo automático (Fase 2: Samsung Knox Guard). */
@Composable
fun LockCard(title: String, subtitle: String, modifier: Modifier = Modifier) {
    val dark = AppTheme.extra.isDark
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(Brush.linearGradient(if (dark) listOf(Color(0xFF2D2754), Color(0xFF332C66)) else listOf(Color(0xFFF4F1FF), Color(0xFFECE8FF))))
        .padding(horizontal = 14.dp, vertical = 12.dp).testTag("bloqueo-fase2"), verticalAlignment = Alignment.CenterVertically) {
        Text("🔒", fontSize = 16.sp)
        Spacer(Modifier.width(10.dp))
        Column {
            val c = if (dark) Color(0xFFCFC6FF) else FiadoColors.lockInk
            Text(title, color = c, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
            Text(subtitle, color = c, fontSize = 13.sp, lineHeight = 17.sp)
        }
    }
}

/** Una opción grande para elegir (frecuencia, cuántas cuotas, cómo pagó): borde verde y fondo suave la elegida. */
@Composable
fun OptionCard(title: String, subtitle: String?, selected: Boolean, modifier: Modifier = Modifier, icon: String? = null, tag: String? = null, onClick: () -> Unit) {
    val g = FiadoColors.green
    Surface(onClick = onClick, modifier = modifier.let { m -> tag?.let { m.testTag(it) } ?: m }, shape = RoundedCornerShape(14.dp),
        color = if (selected) soft(g, Color(0xFFF1FAF7)) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 1.5.dp else 1.5.dp, if (selected) g else AppTheme.extra.line)) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            icon?.let { Text(it, fontSize = 20.sp) }
            FitText(title, 13.5.sp, fontWeight = FontWeight.ExtraBold, minSize = 10.sp)
            subtitle?.let { Text(it, fontSize = 11.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1) }
        }
    }
}

/** Una acción grande de la ficha (💵 Cobrar, 💬 Recordar, 📄 Contrato, 🔗 Enlace). La principal, en verde. */
@Composable
fun BigAction(icon: String, label: String, primary: Boolean, modifier: Modifier = Modifier, tag: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, modifier = modifier.let { m -> tag?.let { m.testTag(it) } ?: m }, shape = RoundedCornerShape(16.dp),
        color = if (primary) FiadoColors.green else MaterialTheme.colorScheme.surface, border = if (primary) null else BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(vertical = 12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(icon, fontSize = 20.sp)
            Spacer(Modifier.height(4.dp))
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = if (primary) Color.White else MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.4f))
        }
    }
}

/** Las iniciales en un círculo (Para cobrar hoy, el cliente). */
@Composable
fun InitialsBubble(name: String, size: Dp = 32.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(if (AppTheme.extra.isDark) Color(0xFF2A3346) else Color(0xFFE8ECF3)), contentAlignment = Alignment.Center) {
        Text(initials(name), fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.37f).sp, color = if (AppTheme.extra.isDark) Color(0xFFC9D3EA) else Color(0xFF3B4A6B))
    }
}

/** Una barra de la cartera: la etiqueta, el monto y la barra de lo que pesa del total. */
@Composable
fun CarteraBar(label: String, chip: Fiados.Chip, amount: String, part: Float, bar: Color) {
    val (fg, bg) = chipColors(chip)
    Column(Modifier.padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DotChip(label, fg, bg)
            Spacer(Modifier.weight(1f))
            Text(amount, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        }
        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(if (AppTheme.extra.isDark) Color.White.copy(alpha = 0.1f) else Color(0xFFEEF1F0))) {
            if (part > 0f) Box(Modifier.fillMaxWidth(part.coerceIn(0.02f, 1f)).height(7.dp).clip(RoundedCornerShape(4.dp)).background(bar))
        }
    }
}

/** La raya del avance de los pasos en el celular. */
@Composable
fun StepBar(step: Int, steps: Int, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(if (AppTheme.extra.isDark) Color.White.copy(alpha = 0.1f) else Color(0xFFE3E8E6))) {
        Box(Modifier.fillMaxWidth(step.toFloat() / steps).height(6.dp).clip(RoundedCornerShape(3.dp)).background(FiadoColors.green))
    }
}

/** Los pasos en la computadora: ✓ Cliente — ✓ Equipo — 3 Cuotas — 4 Contrato. */
@Composable
fun Stepper(labels: List<String>, current: Int, modifier: Modifier = Modifier, onPick: ((Int) -> Unit)? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        labels.forEachIndexed { i, l ->
            if (i > 0) Box(Modifier.width(36.dp).height(2.dp).background(if (AppTheme.extra.isDark) Color.White.copy(alpha = 0.15f) else Color(0xFFDFE5E2)))
            val done = i < current; val on = i == current
            Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = onPick != null && done) { onPick?.invoke(i) }.padding(2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(when { done -> FiadoColors.green; on -> MaterialTheme.colorScheme.onSurface; else -> AppTheme.extra.line }),
                    contentAlignment = Alignment.Center) {
                    Text(if (done) "✓" else "${i + 1}", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
                        color = if (done || on) (if (on) MaterialTheme.colorScheme.surface else Color.White) else AppTheme.extra.muted)
                }
                Spacer(Modifier.width(8.dp))
                Text(l, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
            }
        }
    }
}

/** Un dato chiquito encima de su valor (los campos de la maqueta: "Precio del equipo RD$22,500"). */
@Composable
fun FactBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
        .padding(horizontal = 13.dp, vertical = 9.dp)) {
        Text(label, fontSize = 11.5.sp, color = AppTheme.extra.muted)
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** El texto de la cuota con su estado en una línea (para el resumen oscuro). */
@Composable
fun SummaryLine(label: String, value: String, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth().drawBehind { drawLine(Color.White.copy(alpha = 0.11f), Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }.padding(vertical = 7.dp)) {
        Text(label, color = Color.White.copy(alpha = if (strong) 1f else 0.75f), fontSize = if (strong) 15.sp else 13.5.sp, modifier = Modifier.weight(1f))
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (strong) 15.sp else 13.5.sp)
    }
}

/** El fondo oscuro del resumen (nuevo fiado). */
fun Modifier.darkSummary(): Modifier = this.clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(Color(0xFF13201C), Color(0xFF21332E)))).padding(18.dp)

/** El cuadrito de una cuota en el calendario del resumen (la primera en verde). */
@Composable
fun CalendarCell(n: Int, first: Boolean) {
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(if (first) FiadoColors.mint else Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
        Text("$n", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = if (first) Color(0xFF06281F) else Color.White)
    }
}

/** Para mover un poquito (el botón "+" del celular sobre la tarjeta). */
fun Modifier.nudge(x: Dp = 0.dp, y: Dp = 0.dp) = this.offset(x, y)

/** Un selector chiquito en forma de píldora verde ("9:00 a. m. ▾") que abre la lista de opciones. */
@Composable
fun <T> PillSelect(shown: String, options: List<T>, label: (T) -> String, tag: String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val g = FiadoColors.green
    Box {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = soft(g, Color(0xFFF1FAF7)), border = BorderStroke(1.5.dp, g),
            modifier = Modifier.testTag(tag)) {
            Text("$shown ▾", Modifier.padding(horizontal = 12.dp, vertical = 7.dp), fontWeight = FontWeight.Black, fontSize = 13.5.sp, color = inkOn(FiadoColors.greenDark), maxLines = 1)
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            options.forEach { o ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(label(o), fontWeight = if (label(o) == shown) FontWeight.ExtraBold else FontWeight.Normal) },
                    onClick = { open = false; onPick(o) }, modifier = Modifier.testTag("$tag-${label(o)}"))
            }
        }
    }
}

// ================= Revisar al cliente (90) =================

/** El color de la etiqueta del historial: verde, ámbar, rojo o gris (cliente nuevo). */
@Composable
fun riskColors(r: Fiados.Risk): Pair<Color, Color> = when (r) {
    Fiados.Risk.GOOD -> inkOn(FiadoColors.green) to soft(FiadoColors.green, FiadoColors.greenSoft)
    Fiados.Risk.CAREFUL -> inkOn(FiadoColors.amber) to soft(FiadoColors.amber, FiadoColors.amberSoft)
    Fiados.Risk.NO -> inkOn(FiadoColors.red) to soft(FiadoColors.red, FiadoColors.redSoft)
    Fiados.Risk.NEW -> FiadoColors.gray to soft(FiadoColors.gray, FiadoColors.graySoft)
}

/** La etiqueta: "👍 Buen pagador", "⚠ Cuidado", "⛔ No fiar", "🆕 Cliente nuevo". */
@Composable
fun RiskBadge(r: Fiados.Risk, modifier: Modifier = Modifier) {
    val (fg, bg) = riskColors(r)
    Text("${r.icon} ${r.label}", modifier.clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 10.dp, vertical = 5.dp).testTag("etiqueta-cliente"),
        color = fg, fontWeight = FontWeight.Black, fontSize = 13.5.sp, maxLines = 1)
}

/**
 * "Historial con nosotros" (paso 1 del fiado nuevo y la ficha): fiados de antes, cuotas a tiempo, peor atraso, el fiado activo
 * y la etiqueta. Con "No fiar", el borde y el fondo en rojo y la explicación.
 */
@Composable
fun RiskCard(h: Fiados.History, modifier: Modifier = Modifier, showReason: Boolean = true) {
    val no = h.risk == Fiados.Risk.NO
    val red = FiadoColors.red
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(if (no) soft(red, Color(0xFFFFF6F4)) else MaterialTheme.colorScheme.surface)
        .border(1.5.dp, if (no) red.copy(alpha = 0.55f) else AppTheme.extra.line, RoundedCornerShape(16.dp)).padding(14.dp).testTag("historial-cliente")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Historial con nosotros", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            RiskBadge(h.risk)
        }
        Spacer(Modifier.height(6.dp))
        @Composable fun line(label: String, value: String, color: Color = Color.Unspecified) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                Text(value, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, color = color, textAlign = TextAlign.End)
            }
        }
        if (h.risk == Fiados.Risk.NEW) {
            Text("No tiene fiados con nosotros todavía.", fontSize = 13.sp, color = AppTheme.extra.muted)
            return@Column
        }
        if (h.activeLate > 0 && h.activeCode != null) line("Fiado activo", "${h.activeCode} · ${h.activeLate} ${if (h.activeLate == 1) "día" else "días"} atrasado", red)
        line("Fiados anteriores", Fiados.pastText(h))
        line("Cuotas a tiempo", if (h.paidCuotas == 0) "—" else "${h.onTime} de ${h.paidCuotas} (${h.onTimePct} %)")
        line("Peor atraso", if (h.worstDelay <= 0) "Ninguno" else "${h.worstDelay} ${if (h.worstDelay == 1) "día" else "días"}")
        if (h.recovered > 0) line("Equipos recuperados", "${h.recovered}", red)
        if (h.activeLate == 0) line("Fiado activo", h.activeCode ?: "Ninguno")
        if (showReason && h.risk != Fiados.Risk.GOOD) Text(if (no) h.reason else h.reason, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            color = if (no) red else inkOn(FiadoColors.amber), modifier = Modifier.padding(top = 6.dp))
    }
}
