package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.ui.theme.AppTheme

/** Un filtro redondo con su número ("Con nota 2"): verde lleno el elegido. */
@Composable
internal fun BoardChip(label: String, count: Int?, on: Boolean, tag: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(99.dp), color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line), modifier = Modifier.height(40.dp).testTag(tag)) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, maxLines = 1, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            if (count != null) {
                Spacer(Modifier.width(6.dp))
                Text(count.toString(), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, color = if (on) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f) else AppTheme.extra.muted)
            }
        }
    }
}

/** El título de una columna de tabla (en mayúsculas, gris). */
@Composable
internal fun RowScope.BoardHead(text: String, weight: Float, end: Boolean = false) {
    Text(text.uppercase(), Modifier.weight(weight), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, letterSpacing = 0.6.sp,
        textAlign = if (end) TextAlign.End else TextAlign.Start, maxLines = 1)
}

/** Una barra horizontal con su parte llena (0..1). */
@Composable
internal fun MeterBar(fraction: Float, modifier: Modifier = Modifier, color: Color = AppTheme.extra.ok) {
    Box(modifier.height(7.dp).clip(RoundedCornerShape(9.dp)).background(if (AppTheme.extra.isDark) Color(0xFF2E3432) else Color(0xFFEDF1EF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(color))
    }
}

/** Un letrero pequeño redondeado ("REP-0012", "Al día", "Debe RD$22,000"). */
@Composable
internal fun SoftTag(text: String, fg: Color, bg: Color, modifier: Modifier = Modifier) {
    Text(text, modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp), color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1)
}

/** Botón grande de la ficha (ícono arriba y texto abajo); el principal va verde lleno. */
@Composable
internal fun BoardAction(icon: ImageVector, label: String, main: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp), color = if (main) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = if (main) null else BorderStroke(1.dp, AppTheme.extra.line), modifier = modifier.height(64.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val fg = if (main) MaterialTheme.colorScheme.onPrimary else if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted
            Icon(icon, null, Modifier.size(20.dp), tint = if (main) fg else if (enabled) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
            Spacer(Modifier.height(3.dp))
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = fg)
        }
    }
}

@Composable
internal fun BoardNum(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(if (AppTheme.extra.isDark) Color(0xFF262B29) else Color(0xFFF3F5F4)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
        com.vitrinapos.ui.components.FitText(value, 18.sp, fontWeight = FontWeight.Black, minSize = 13.sp)
    }
}

@Composable
internal fun BoardInfo(icon: ImageVector, text: String?) {
    if (text == null) return
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = AppTheme.extra.muted); Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 13.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
    }
}

/** Los colores de los letreros: verde, azul, morado, naranja, rojo, amarillo y gris. */
internal enum class BoardTone { GREEN, BLUE, PURPLE, ORANGE, RED, YELLOW, GRAY }

/** Un letrero con su color ("Efectivo" verde, "Tarjeta" azul, "Vencida" rojo…). */
@Composable
internal fun ToneTag(text: String, tone: BoardTone, modifier: Modifier = Modifier) {
    val dark = AppTheme.extra.isDark
    val (fg, bg) = when (tone) {
        BoardTone.GREEN -> AppTheme.extra.ok to AppTheme.extra.okSoft
        BoardTone.BLUE -> (if (dark) Color(0xFF8FB0FF) else Color(0xFF3D6FE0)) to (if (dark) Color(0xFF1E2A44) else Color(0xFFEAF0FD))
        BoardTone.PURPLE -> (if (dark) Color(0xFFC3AEF0) else Color(0xFF7B52C9)) to (if (dark) Color(0xFF2E2544) else Color(0xFFF1ECFB))
        BoardTone.ORANGE -> (if (dark) Color(0xFFFF9B7A) else Color(0xFFD04A22)) to (if (dark) Color(0xFF3A2418) else Color(0xFFFDECE6))
        BoardTone.RED -> AppTheme.extra.danger to AppTheme.extra.dangerSoft
        BoardTone.YELLOW -> (if (dark) Color(0xFFF2C46B) else Color(0xFF9A6A00)) to HomeColors.yellowBg()
        BoardTone.GRAY -> AppTheme.extra.muted to (if (dark) Color(0xFF262B29) else Color(0xFFF0F2F1))
    }
    SoftTag(text, fg, bg, modifier)
}

/** El número de un documento en una pastilla azul ("#16", "COT-0019", "B0100000012"). */
@Composable
internal fun BoardCode(text: String, modifier: Modifier = Modifier) = ToneTag(text, BoardTone.BLUE, modifier)

/** Botón de la barra de arriba (computadora): blanco con borde, o naranja el de crear. */
@Composable
internal fun BoardTopButton(icon: ImageVector, label: String, tag: String, cta: Boolean = false, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = if (cta) AppTheme.extra.cta else MaterialTheme.colorScheme.surface,
        border = if (cta) null else BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.height(46.dp).testTag(tag)) {
        Row(Modifier.padding(horizontal = if (cta) 18.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(if (cta) 20.dp else 18.dp), tint = if (cta) AppTheme.extra.onCta else AppTheme.extra.ok); Spacer(Modifier.width(if (cta) 4.dp else 6.dp))
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = if (cta) 15.sp else 14.sp, color = if (cta) AppTheme.extra.onCta else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
    }
}

/** El botón naranja flotante del celular ("＋ Cotización"). */
@Composable
internal fun BoxScope.BoardFab(label: String, tag: String, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick, containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta, shape = RoundedCornerShape(18.dp),
        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag(tag),
        icon = { Icon(Icons.Rounded.Add, null) }, text = { Text(label, fontWeight = FontWeight.Bold) },
    )
}

/** Una tarjeta blanca con borde (la tabla, la ficha, las tarjetas del celular). */
@Composable
internal fun BoardSurface(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, radius: Int = 18, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(radius.dp)
    if (onClick != null) Surface(onClick = onClick, modifier = modifier, shape = shape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) { content() }
    else Surface(modifier, shape = shape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) { content() }
}

/** Los cuadritos de arriba: en la computadora en una fila (el primero más ancho si es el verde); en el celular de dos en dos. */
@Composable
internal fun BoardKpis(wide: Boolean, cards: List<@Composable (Modifier) -> Unit>, heroFirst: Boolean = false) {
    if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.forEachIndexed { i, c -> c(Modifier.weight(if (heroFirst && i == 0) 1.4f else 1f).fillMaxHeight()) }
    } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val rest = if (heroFirst) { cards.first()(Modifier.fillMaxWidth()); cards.drop(1) } else cards
        rest.chunked(2).forEach { two ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                two.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                if (two.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Un cuadrito de arriba con el número de color (rojo lo vencido, naranja lo que se debe…). */
@Composable
internal fun ColorKpi(icon: ImageVector, iconBg: Color, label: String, value: String, valueColor: Color?, sub: String, modifier: Modifier, subColor: Color? = null, tag: String = "", onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(18.dp)
    Surface(modifier.clip(shape).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier),
        shape = shape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(iconBg), contentAlignment = Alignment.Center) { com.vitrinapos.ui.theme.AppIcon(icon, null, 16.dp) }
                Spacer(Modifier.width(8.dp))
                Text(label, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            com.vitrinapos.ui.components.FitText(value, 22.sp, Modifier.fillMaxWidth().height(30.dp), fontWeight = FontWeight.Black, minSize = 15.sp, color = valueColor ?: MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(2.dp))
            Text(sub, color = subColor ?: AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** El recuadro naranja de la ficha ("Debe RD$2,200 · vence vie 15 ene  [Abono]"). */
@Composable
internal fun BoardAlertBox(title: String, sub: String, button: String?, tag: String, buttonColor: Color = Color(0xFFE4572E), late: Boolean = false, onClick: () -> Unit = {}) {
    val dark = AppTheme.extra.isDark
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (dark) Color(0xFF3A2418) else Color(0xFFFDECE6))
        .border(1.5.dp, if (dark) Color(0xFF6A3A28) else Color(0xFFF3C3B3), RoundedCornerShape(14.dp)).padding(12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Text(sub, fontSize = 12.5.sp, color = if (late) AppTheme.extra.danger else if (dark) Color(0xFFE0A38C) else Color(0xFF8A4A33), fontWeight = FontWeight.SemiBold)
        }
        if (button != null) Surface(onClick = onClick, shape = RoundedCornerShape(10.dp), color = buttonColor, modifier = Modifier.testTag("$tag-boton")) {
            Text(button, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
        }
    }
}

/** Una línea de producto de la ficha: nombre y "2 × RD$600" a la izquierda, el monto a la derecha. */
@Composable
internal fun BoardItemLine(name: String, sub: String, amount: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        Spacer(Modifier.width(10.dp))
        Text(amount, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
    }
}

/** Subtotal, ITBIS y el total grande de la ficha. */
@Composable
internal fun BoardTotals(lines: List<Pair<String, String>>, total: String) {
    lines.forEach { (k, v) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(k, Modifier.weight(1f), fontSize = 13.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold); Text(v, fontSize = 13.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
        }
    }
    Spacer(Modifier.height(6.dp)); com.vitrinapos.ui.components.Divider(); Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Total", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Black); Text(total, fontSize = 18.sp, fontWeight = FontWeight.Black)
    }
}

/** El título de una parte de la ficha con su enlace a la derecha ("Últimas compras  Ver todas"). */
@Composable
internal fun BoardSection(title: String, link: String? = null, linkTag: String = "", onLink: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (link != null) Text(link, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onLink).padding(4.dp).then(if (linkTag.isNotEmpty()) Modifier.testTag(linkTag) else Modifier))
    }
}

/** La cabeza de la ficha: el cuadrito con letras, el nombre grande, la línea gris y un letrero a la derecha. */
@Composable
internal fun BoardPanelHead(badge: @Composable () -> Unit, title: String, sub: String, tag: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        badge(); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Black, fontSize = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (tag != null) { Spacer(Modifier.width(8.dp)); tag() }
    }
}

/** El cuadrito azul con el número ("#16") para la cabeza de la ficha. */
@Composable
internal fun NumberBadge(text: String, size: androidx.compose.ui.unit.Dp = 54.dp) {
    val dark = AppTheme.extra.isDark
    Box(Modifier.size(size).clip(RoundedCornerShape(16.dp)).background(if (dark) Color(0xFF1E2A44) else Color(0xFFEAF0FD)), contentAlignment = Alignment.Center) {
        Text(text, color = if (dark) Color(0xFF8FB0FF) else Color(0xFF3D6FE0), fontWeight = FontWeight.Black, fontSize = if (text.length > 4) 13.sp else 17.sp, maxLines = 1)
    }
}

/** La cabeza de una tabla con su raya de abajo. */
@Composable
internal fun BoardTableHead(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), content = content)
    com.vitrinapos.ui.components.Divider()
}

/** Una fila de la tabla: verde clarito y con la raya verde a la izquierda la elegida. */
@Composable
internal fun BoardTableRow(selected: Boolean, tag: String, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().background(if (selected) AppTheme.extra.okSoft.copy(alpha = 0.55f) else Color.Transparent).clickable(onClick = onClick)
            .height(IntrinsicSize.Min).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(if (selected) AppTheme.extra.ok else Color.Transparent))
            Row(Modifier.weight(1f).padding(start = 15.dp, end = 18.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically, content = content)
        }
        com.vitrinapos.ui.components.Divider()
    }
}
