package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PointOfSale
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.HomeStats
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.RepairBoard
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.daysLate
import com.vitrinapos.data.label
import com.vitrinapos.db.CashSession
import com.vitrinapos.db.Product
import com.vitrinapos.db.Sale
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.StockPill
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay

/**
 * El Inicio rediseñado (maqueta maq-inicio, aprobada): tarjetas de arriba, "Cómo va el día" en vivo, cómo te pagaron con
 * la caja, taller / lo más vendido / por reponer, últimas ventas y "Para hoy". Lo que no aplica al negocio o al usuario
 * no sale.
 */

/** Taller: el filtro con que se abre el tablero desde Inicio (En proceso, Atrasados, Listos). */
object TallerNav {
    var chip by mutableStateOf<String?>(null)
}

/** El Inicio en el celular (o pantalla angosta): caja en tres partes, contenido centrado y barras de "antes" más claras en oscuro. */
internal val LocalHomePhone = androidx.compose.runtime.compositionLocalOf { false }

// ---------------- Colores ----------------

internal object HomeColors {
    val green = Color(0xFF14866D)
    val blue = Color(0xFF3D6FE0)
    val yellow = Color(0xFFF2B33D)
    val purple = Color(0xFF8E6BD8)
    val grey = Color(0xFF9AA6A1)

    @Composable fun blueFg() = if (AppTheme.extra.isDark) Color(0xFF9DB6F5) else blue
    @Composable fun blueBg() = if (AppTheme.extra.isDark) Color(0xFF1E2A44) else Color(0xFFEAF0FD)
    @Composable fun yellowBg() = if (AppTheme.extra.isDark) Color(0xFF332A17) else Color(0xFFFFF6E0)
    @Composable fun barNow() = if (AppTheme.extra.isDark) Color(0xFF4FC3A1) else green
    @Composable fun barBefore() = if (AppTheme.extra.isDark) (if (LocalHomePhone.current) Color(0xFF7D8F89) else Color(0xFF3A4240)) else Color(0xFFDDE4E1)
    @Composable fun grid() = if (AppTheme.extra.isDark) Color(0xFF2E3432) else Color(0xFFEDF1EF)

    fun method(m: String): Color = when (m) {
        PaymentMethods.CASH, PaymentMethods.IN_DRAWER -> green
        PaymentMethods.TRANSFER -> blue
        PaymentMethods.CARD -> yellow
        PaymentMethods.CREDIT -> Color(0xFFE4572E)
        else -> purple
    }
}

// ---------------- Piezas ----------------

/** Una tarjeta del Inicio: blanca, borde fino, esquinas de 18 y su título con la acción a la derecha. */
@Composable
internal fun HomeCard(
    title: String?, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null,
    extra: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            if (title != null) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    extra()
                }
                if (action != null && onAction != null) Text(action, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 6.dp, vertical = 3.dp))
            }
            content()
        }
    }
}

@Composable
private fun IconTile(icon: ImageVector, bg: Color, size: Dp = 26.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(bg), contentAlignment = Alignment.Center) {
        com.vitrinapos.ui.theme.AppIcon(icon, null, size * 0.6f)
    }
}

/** Una tarjeta pequeña de arriba: ícono, nombre, el número grande y una línea. */
@Composable
internal fun KpiCard(icon: ImageVector, iconBg: Color, label: String, value: String, sub: @Composable () -> Unit, modifier: Modifier, onClick: (() -> Unit)? = null) {
    Surface(modifier.then(if (onClick != null) Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        val phone = LocalHomePhone.current
        Column(Modifier.then(if (phone) Modifier.fillMaxHeight() else Modifier).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = if (phone) Arrangement.Center else Arrangement.Top) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(icon, iconBg)
                Spacer(Modifier.width(8.dp))
                Text(label, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Text(value, fontWeight = FontWeight.Black, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            sub()
        }
    }
}

/** "▲ 12 %" en verde o "▼ 5 %" en rojo, y el resto en gris. */
@Composable
internal fun DeltaLine(pct: Int?, rest: String, fallback: String) {
    if (pct == null) { Text(fallback, color = AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2); return }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${if (pct >= 0) "▲" else "▼"} ${kotlin.math.abs(pct)} %", color = if (pct >= 0) AppTheme.extra.ok else AppTheme.extra.danger, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp)
        Text(" $rest", color = AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** La tarjeta verde de Ventas de hoy, con la curva del día y la comparación con ayer a esta hora. */
@Composable
internal fun HeroSales(
    total: Long, pct: Int?, running: List<Long>, sym: String, modifier: Modifier, onClick: (() -> Unit)?,
    label: String = "Ventas de hoy", tag: String = "inicio-ventas-hoy",
    deltaText: (Int) -> String = { "${if (it >= 0) "▲" else "▼"} ${kotlin.math.abs(it)} % ${if (it >= 0) "más" else "menos"} que ayer a esta hora" },
    /** La curva solo en la parte de abajo a la derecha (para que no tape el número cuando la tarjeta es angosta). */
    compactChart: Boolean = false,
) {
    val dark = AppTheme.extra.isDark
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier.clip(shape).then(
            if (dark) Modifier.background(Brush.verticalGradient(listOf(Color(0xFF2A2F2D), Color(0xFF202423)))).border(1.dp, Color(0xFF3A403E), shape)
            else Modifier.background(Brush.linearGradient(listOf(Color(0xFF14866D), Color(0xFF0A4F41)))),
        ).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).testTag(tag),
    ) {
        if (running.size >= 2 && running.max() > 0) Canvas(Modifier.matchParentSize().padding(start = 120.dp, top = 30.dp)) {
            val mx = running.max().coerceAtLeast(1)
            val from = if (compactChart) size.width * 0.4f else 0f
            val tall = if (compactChart) 0.5f else 0.9f
            val pts = running.mapIndexed { i, v -> Offset(from + (size.width - from) * i / (running.size - 1), size.height - size.height * tall * v.coerceAtLeast(0) / mx) }
            val line = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
            val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(from, size.height); close() }
            val c = if (dark) Color(0xFF4FC3A1) else Color.White
            drawPath(fill, Brush.verticalGradient(listOf(c.copy(alpha = 0.32f), c.copy(alpha = 0f))))
            drawPath(line, c, style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round))
        }
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(label, color = if (dark) AppTheme.extra.muted else Color(0xFFCDEEE5), fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
            Text(Money.format(total, sym), color = if (dark) AppTheme.extra.ink else Color.White, fontSize = 32.sp, fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp, maxLines = 1, modifier = Modifier.padding(vertical = 4.dp))
            if (pct != null) Text(
                deltaText(pct),
                color = if (dark) Color(0xFF7FE0C4) else Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(if (dark) Color(0xFF1F3A32) else Color.White.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 3.dp),
            )
        }
    }
}

// ---------------- El Inicio con las 5 reglas (maqueta maq-inicio-reglas, aprobada) ----------------
// 1) Espacios de 8, 16 o 24. 2) Tarjetas con esquinas de 24 y 16 por dentro: lo de adentro lleva 24 − 16 = 8.
// 3) Íconos de línea (Outlined), de un mismo grosor, sin emojis. 4) Un solo protagonista: Ventas de hoy con la caja.
// 5) Un solo acento (el verde de la marca); rojo, amarillo y verde de estado, solo para estados.

internal object Inicio {
    val CardRadius = 24.dp
    val Pad = 16.dp
    val Inner = CardRadius - Pad
    val Gap = 16.dp
    val Small = 8.dp
}

/** La acción del momento: con la caja cerrada es "Abrir caja", y Vender (abajo o arriba) queda en gris para no competir. */
object HomeFocus {
    var cashFirst by mutableStateOf(false)
}

@Composable
internal fun LineIcon(icon: ImageVector, size: Dp = 20.dp, tint: Color = AppTheme.extra.ink) =
    androidx.compose.material3.Icon(icon, null, tint = tint, modifier = Modifier.size(size))

/** Una tarjeta del Inicio: esquinas de 24, 16 por dentro, 16 entre bloques, y su título con la acción a la derecha. */
@Composable
internal fun InicioCard(
    title: String?, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null,
    extra: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier, shape = RoundedCornerShape(Inicio.CardRadius), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(Inicio.Pad), verticalArrangement = Arrangement.spacedBy(Inicio.Gap)) {
            if (title != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Inicio.Small)) {
                    Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    extra()
                }
                if (action != null && onAction != null) Text(action, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, lineHeight = 24.sp,
                    maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(Inicio.Inner)).clickable(onClick = onAction))
            }
            content()
        }
    }
}

/** Etiqueta de 24 de alto. Gris si no es un estado; roja, amarilla o verde solo para estados. */
@Composable
internal fun InicioChip(text: String, fg: Color = AppTheme.extra.muted, bg: Color = MaterialTheme.colorScheme.surfaceVariant, dot: Color? = null, modifier: Modifier = Modifier) {
    Row(modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (dot != null) Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(text, color = fg, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** El círculo de 40 de una fila (ícono, iniciales o número). */
@Composable
private fun InicioBadge(bg: Color = MaterialTheme.colorScheme.surfaceVariant, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) =
    Box(Modifier.size(40.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center, content = content)

/** Una fila de lista: 56 de alto mínimo, 8 arriba y abajo, 16 entre sus partes. */
@Composable
private fun InicioRow(onClick: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(Inicio.Inner))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), content = content,
    )
}

@Composable
private fun RowTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)

@Composable
private fun RowSub(text: String, maxLines: Int = 1) =
    Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = AppTheme.extra.muted, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** Botón de 48 de alto, esquinas de 8 (va dentro de una tarjeta). Relleno solo el protagonista; los demás, con borde. */
@Composable
internal fun InicioButton(text: String, main: Boolean, modifier: Modifier = Modifier, height: Dp = 48.dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Inicio.Inner)
    Box(
        modifier.height(height).clip(shape)
            .then(if (main) Modifier.background(MaterialTheme.colorScheme.primary) else Modifier.border(1.dp, AppTheme.extra.line, shape))
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (main) MaterialTheme.colorScheme.onPrimary else AppTheme.extra.ink, fontWeight = FontWeight.ExtraBold,
            fontSize = if (height >= 48.dp) 16.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Hoy / Semana / Mes: esquinas de 8 por fuera y por dentro (sin espacio entre los dos: 8 − 0 = 8). */
@Composable
private fun InicioSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val r = RoundedCornerShape(Inicio.Inner)
    val on = if (AppTheme.extra.isDark) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surface
    Row(Modifier.clip(r).background(MaterialTheme.colorScheme.surfaceVariant)) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Text(o, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, color = if (sel) AppTheme.extra.ink else AppTheme.extra.muted,
                maxLines = 1, softWrap = false,
                modifier = Modifier.clip(r).then(if (sel) Modifier.background(on) else Modifier)
                    .clickable { onSelect(i) }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("grafico-$o"))
        }
    }
}

// ---------------- Cómo va el día ----------------

@Composable
internal fun SalesChartCard(modifier: Modifier, reload: Any?) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    var mode by rememberSaveable { mutableStateOf(HomeStats.Mode.DAY) }
    var picked by remember(mode) { mutableStateOf<Int?>(null) }
    // "En vivo": cada venta lo recarga y la raya de "Ahora" camina sola.
    val now by produceState(Time.now()) { while (true) { delay(60_000); value = Time.now() } }
    val dayStart = Time.startOfDay(now)
    // La gráfica guarda de qué periodo es: al cambiar de Mes a Semana, mientras llega la nueva, la del mes (31 barras)
    // no se usa con los nombres de la semana (7): eso cerraba la app.
    val loaded by produceState<Pair<HomeStats.Mode, HomeStats.Chart>?>(null, mode, reload, dayStart, now / 600_000) {
        val m = mode
        val sales = app.repo.salesBetween(HomeStats.from(m, dayStart), Long.MAX_VALUE)
        value = m to HomeStats.chart(m, sales, dayStart, Time.now())
    }
    val chart = loaded?.takeIf { it.first == mode }?.second
    InicioCard(
        when (mode) { HomeStats.Mode.DAY -> "Cómo va el día"; HomeStats.Mode.WEEK -> "Cómo va la semana"; HomeStats.Mode.MONTH -> "Cómo va el mes" },
        modifier.testTag("inicio-grafico"),
        extra = { InicioChip("En vivo", dot = AppTheme.extra.ok) },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val (nowName, beforeName) = when (mode) {
                HomeStats.Mode.DAY -> "Hoy" to "Ayer"
                HomeStats.Mode.WEEK -> "Esta semana" to "La pasada"
                HomeStats.Mode.MONTH -> "Este mes" to HomeStats.monthName(HomeStats.lastMonthToDate(now).first).replaceFirstChar { it.uppercase() }
            }
            // La leyenda cede espacio (se mide después): Hoy / Semana / Mes nunca se corta.
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendDot(HomeColors.barNow(), nowName, Modifier.weight(1f, fill = false))
                LegendDot(HomeColors.barBefore(), beforeName, Modifier.weight(1f, fill = false))
            }
            Spacer(Modifier.width(8.dp))
            InicioSegmented(HomeStats.Mode.entries.map { it.label }, mode.ordinal) { mode = HomeStats.Mode.entries[it] }
        }
        val c = chart
        val detail = c?.let { ch ->
            val i = picked
            if (i != null && i in ch.bars.indices) {
                val b = ch.bars[i]
                "${barName(mode, i, ch)}: ${Money.whole(b.now, sym)} · antes ${Money.whole(b.before, sym)}"
            } else ch.best?.let { "${if (mode == HomeStats.Mode.DAY) "Mejor hora" else "Mejor día"}: ${barName(mode, it, ch)} · ${Money.whole(ch.bars[it].now, sym)}" }
        }
        Text(detail ?: "Todavía no hay ventas en este periodo", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (c != null) BarChart(c, mode, picked) { picked = if (picked == it) null else it }
        else Spacer(Modifier.height(184.dp))
    }
}

private fun barName(mode: HomeStats.Mode, i: Int, c: HomeStats.Chart): String = when (mode) {
    HomeStats.Mode.DAY -> {
        val l = c.bars.getOrNull(i)?.label.orEmpty()
        val h = (l.dropLast(1).toIntOrNull() ?: 0).let { if (l.endsWith("p")) (if (it == 12) 12 else it + 12) else (if (it == 12) 0 else it) }
        HomeStats.hourName(h)
    }
    HomeStats.Mode.WEEK -> listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo").getOrElse(i) { c.bars.getOrNull(i)?.label.orEmpty() }
    HomeStats.Mode.MONTH -> "Día ${i + 1}"
}

@Composable
private fun LegendDot(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BarChart(c: HomeStats.Chart, mode: HomeStats.Mode, picked: Int?, onPick: (Int) -> Unit) {
    val top = HomeStats.niceMax(c.max)
    val nowC = HomeColors.barNow(); val beforeC = HomeColors.barBefore(); val gridC = HomeColors.grid()
    // "Ahora" en gris: el único color de acento es el de las barras de hoy.
    val nowLine = AppTheme.extra.muted
    val n = c.bars.size
    val side = n <= 16
    Row(Modifier.fillMaxWidth()) {
        // El eje: tres rayas parejas (3k, 2k, 1k) y el cero.
        Column(Modifier.width(32.dp).height(160.dp), verticalArrangement = Arrangement.SpaceBetween) {
            (3 downTo 0).forEach { k -> Text(if (k == 0) "0" else HomeStats.short(top * k / 3), fontSize = 10.sp, color = AppTheme.extra.muted, maxLines = 1) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.fillMaxWidth().height(160.dp).pointerInput(n) {
                detectTapGestures { o -> onPick((o.x / (size.width.toFloat() / n)).toInt().coerceIn(0, n - 1)) }
            }) {
                val h = size.height; val w = size.width
                val pad = 8.dp.toPx()
                val usable = h - pad
                (0..3).forEach { k -> val y = pad + usable * k / 3f; drawLine(gridC, Offset(0f, y), Offset(w, y), 1f) }
                val slot = w / n
                val r = CornerRadius(2.dp.toPx())
                c.bars.forEachIndexed { i, b ->
                    val x0 = slot * i
                    val hb = usable * (b.before.toFloat() / top)
                    val hn = usable * (b.now.toFloat() / top)
                    val dim = picked != null && picked != i
                    if (side) {
                        val bw = minOf(slot * 0.3f, 12.dp.toPx())
                        val cx = x0 + slot / 2
                        drawRoundRect(beforeC, Offset(cx + 1.dp.toPx(), h - hb), Size(bw, hb), r)
                        drawRoundRect(nowC.copy(alpha = if (dim) 0.45f else 1f), Offset(cx - bw - 1.dp.toPx(), h - hn), Size(bw, hn), r)
                    } else {
                        val bwB = slot * 0.72f; val bwN = slot * 0.44f
                        drawRoundRect(beforeC, Offset(x0 + (slot - bwB) / 2, h - hb), Size(bwB, hb), r)
                        drawRoundRect(nowC.copy(alpha = if (dim) 0.45f else 1f), Offset(x0 + (slot - bwN) / 2, h - hn), Size(bwN, hn), r)
                    }
                }
                // "Ahora": dónde va el día (o la semana, o el mes).
                val xNow = slot * (c.nowIndex + c.nowFraction)
                if (c.nowIndex in 0 until n) drawLine(nowLine, Offset(xNow, 0f), Offset(xNow, h), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            }
            Row(Modifier.fillMaxWidth()) {
                c.bars.forEachIndexed { i, b ->
                    val show = when { n <= 16 -> true; else -> i == 0 || (i + 1) % 5 == 0 }
                    Text(if (show) b.label else "", fontSize = 10.sp, color = if (i == c.nowIndex) AppTheme.extra.ink else AppTheme.extra.muted,
                        fontWeight = if (i == c.nowIndex) FontWeight.ExtraBold else FontWeight.Normal, textAlign = TextAlign.Center, maxLines = 1,
                        softWrap = false, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------------- Cómo te pagaron hoy (y la caja, en la computadora) ----------------

/** Los tonos del acento, del que más entró al que menos (el verde de la marca y sus claros; lo último en gris). */
@Composable
private fun rankTone(i: Int): Color {
    val a = HomeColors.barNow()
    return when (i) { 0 -> a; 1 -> a.copy(alpha = 0.7f); 2 -> a.copy(alpha = 0.45f); 3 -> a.copy(alpha = 0.25f); else -> HomeColors.barBefore() }
}

@Composable
internal fun PaymentsCard(modifier: Modifier, todaySales: List<Sale>, showPays: Boolean, reload: Any?, cash: Boolean = LocalAppState.current.can(Permission.CASH)) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val dayStart = Time.startOfDay()
    val methods by produceState(emptyMap<String, Pair<Long, Int>>(), todaySales, reload) {
        value = if (showPays) app.repo.methodTotals(dayStart, Long.MAX_VALUE, todaySales) else emptyMap()
    }
    InicioCard(if (showPays) "Cómo te pagaron hoy" else null, modifier) {
        if (showPays) {
            val rows = methods.entries.filter { it.value.first > 0 }.sortedByDescending { it.value.first }
            val count = todaySales.count { it.status == SaleStatus.OK }
            if (rows.isEmpty()) Text("Todavía no hay ventas hoy.", color = AppTheme.extra.muted, fontSize = 14.sp, lineHeight = 24.sp)
            else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Donut(rows.indices.map { rankTone(it) }.zip(rows.map { it.value.first }), count, Modifier.size(96.dp))
                Column(Modifier.weight(1f).testTag("inicio-pagos")) {
                    rows.forEachIndexed { i, (m, v) ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(rankTone(i)))
                            // El nombre arriba y el monto debajo, cada uno con todo el ancho: así los montos grandes no cortan el nombre.
                            Column(Modifier.weight(1f)) {
                                Text("$m · ${v.second}", color = AppTheme.extra.muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Money.whole(v.first, sym), fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 24.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (cash) CashBlock()
    }
}

@Composable
private fun Donut(parts: List<Pair<Color, Long>>, count: Int, modifier: Modifier) {
    val track = HomeColors.grid()
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.15f
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            val total = parts.sumOf { it.second }.coerceAtLeast(1).toFloat()
            var start = -90f
            parts.forEach { (c, v) ->
                val sweep = 360f * v / total
                drawArc(c, start, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(count.toString(), fontWeight = FontWeight.Black, fontSize = 20.sp, lineHeight = 24.sp)
            Text(if (count == 1) "venta" else "ventas", fontSize = 12.sp, lineHeight = 16.sp, color = AppTheme.extra.muted)
        }
    }
}

/**
 * La caja. En el celular va dentro de "Ventas de hoy" (el protagonista): "Caja" con su estado, dos cuadros y el botón a
 * todo lo ancho. En la computadora, una fila dentro de "Cómo te pagaron hoy". Cerrada, "Abrir caja" es el único botón
 * relleno de la pantalla; abierta, "Cerrar caja" va con borde y Vender vuelve a ser lo principal.
 */
@Composable
internal fun CashBlock(phone: Boolean = LocalHomePhone.current) {
    val app = LocalAppState.current
    val s = app.settings
    val cash by app.repo.openCash.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val open = cash
    val blind = s.blindClose && app.needsAdminAuth
    val expected by produceState<Long?>(null, open, recent) { value = open?.let { app.repo.expectedCash(it) } }
    val lastClosed by produceState<CashSession?>(null, open) { value = if (open == null) app.repo.cashHistory().firstOrNull { it.closedAt != null } else null }
    val ex = AppTheme.extra
    androidx.compose.runtime.DisposableEffect(open == null) {
        HomeFocus.cashFirst = open == null
        onDispose { HomeFocus.cashFirst = false }
    }
    val state: @Composable () -> Unit = {
        if (open != null) InicioChip("Abierta", ex.ok, ex.okSoft, dot = ex.ok) else InicioChip("Cerrada", ex.warn, ex.warnSoft, dot = ex.warn)
    }
    val tag = if (open != null) "inicio-caja-abierta" else "inicio-caja-cerrada"
    val btnText = if (open != null) "Cerrar caja" else "Abrir caja"
    fun whenText(at: Long) = "${Time.relativeDay(at)} ${Time.time(at)}"
    if (phone) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Inicio.Inner)).clickable { app.open(Screen.Cash) }.testTag(tag),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LineIcon(Icons.Outlined.PointOfSale)
                Text("Caja", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.weight(1f))
                state()
            }
            val boxes = buildList {
                if (open != null) {
                    add("Abierta desde" to whenText(open.openedAt))
                    if (!blind && expected != null) add("En caja" to Money.format(expected!!, s.currencySymbol))
                } else {
                    val closed = lastClosed?.closedAt
                    add((if (closed != null) "Se cerró" else "Todavía") to (closed?.let(::whenText) ?: "Sin abrir"))
                    add("Para vender" to "Ábrela")
                }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                boxes.forEach { (label, value) ->
                    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(Inicio.Inner)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(value, fontSize = 14.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            InicioButton(btnText, main = open == null, modifier = Modifier.fillMaxWidth().testTag("inicio-caja-boton")) { app.open(Screen.Cash) }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Inicio.Inner)).clickable { app.open(Screen.Cash) }.testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        InicioBadge { LineIcon(Icons.Outlined.PointOfSale) }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Caja", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 24.sp)
                state()
            }
            val line = if (open != null) {
                "Desde ${if (open.openedAt >= Time.startOfDay()) "" else Time.relativeDay(open.openedAt).lowercase() + " "}${Time.time(open.openedAt)}" +
                    if (!blind && expected != null) " · en caja ${Money.format(expected!!, s.currencySymbol)}" else ""
            } else lastClosed?.closedAt?.let { "Cerrada ${Time.relativeDay(it).lowercase()} ${Time.time(it)} · ábrela para vender" } ?: "Ábrela al empezar el día"
            RowSub(line, maxLines = 3)
        }
        InicioButton(btnText, main = open == null, height = 40.dp, modifier = Modifier.testTag("inicio-caja-boton")) { app.open(Screen.Cash) }
    }
}

// ---------------- Taller ----------------

@Composable
internal fun TallerHomeCard(modifier: Modifier) {
    val app = LocalAppState.current
    val repairs by app.repo.repairs.collectAsState()
    val pending = repairs.filter { RepairStatus.isPending(it.status) }
    val late = pending.filter { it.daysLate() > 0 }.sortedByDescending { it.daysLate() }
    val ready = repairs.filter { RepairStatus.isReady(it.status) }
    val ex = AppTheme.extra
    fun go(chip: String) { TallerNav.chip = chip; app.selectTab(Screen.Taller) }
    InicioCard("Taller", modifier.testTag("inicio-taller"), action = "Ver órdenes", onAction = { app.selectTab(Screen.Taller) }) {
        // Solo "Atrasados" lleva color: es el único que avisa de un problema.
        val plain = MaterialTheme.colorScheme.surfaceVariant
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TallerTile(pending.size, "En proceso", ex.ink, plain, Modifier.weight(1f).testTag("taller-en-proceso")) { go(RepairBoard.OPEN) }
            TallerTile(late.size, if (late.size == 1) "Atrasado" else "Atrasados", if (late.isEmpty()) ex.ink else ex.danger, if (late.isEmpty()) plain else ex.dangerSoft,
                Modifier.weight(1f).testTag("taller-atrasados")) { go(RepairBoard.LATE) }
            TallerTile(ready.size, if (ready.size == 1) "Listo" else "Listos", ex.ink, plain, Modifier.weight(1f).testTag("taller-listos")) { go(RepairBoard.READY) }
        }
        // Los más urgentes: primero los atrasados, luego los listos para avisar.
        val urgent = (late.map { it to true } + ready.map { it to false }).take(2)
        if (urgent.isNotEmpty()) Column {
            urgent.forEachIndexed { i, (r, isLate) ->
                if (i > 0) Divider()
                InicioRow({ app.open(Screen.RepairDetail(r.id)) }) {
                    val fg = if (isLate) ex.danger else ex.ok
                    val bg = if (isLate) ex.dangerSoft else ex.okSoft
                    InicioBadge(bg) { LineIcon(if (isLate) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle, tint = fg) }
                    Column(Modifier.weight(1f)) {
                        val device = "${r.brand} ${r.model}".trim().ifBlank { r.deviceType }
                        val problem = r.problem.lineSequence().firstOrNull()?.trim().orEmpty()
                        RowTitle(if (problem.isBlank()) device else "$device · $problem")
                        val d = r.daysLate()
                        RowSub(r.clientName + " · " + if (isLate) (if (d == 1) "prometido ayer" else "$d días de atraso") else "listo para entregar", maxLines = 2)
                    }
                    InicioChip(if (isLate) "Atrasado" else "Listo", fg, bg)
                }
            }
        }
    }
}

/** Un cuadro del taller: el número y el nombre; todo el cuadro es un botón (en la computadora se marca al pasar el ratón). */
@Composable
private fun TallerTile(n: Int, label: String, fg: Color, bg: Color, modifier: Modifier, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val on by hover.collectIsHoveredAsState()
    val shape = RoundedCornerShape(Inicio.Inner)
    Column(
        modifier.clip(shape).background(bg).border(1.dp, if (on) AppTheme.extra.muted else Color.Transparent, shape)
            .hoverable(hover).clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(n.toString(), color = fg, fontWeight = FontWeight.Black, fontSize = 20.sp, lineHeight = 24.sp)
        Text(label, color = fg, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
    }
}

// ---------------- Lo más vendido hoy ----------------

@Composable
internal fun TopSoldCard(modifier: Modifier, reload: Any?) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val dayStart = Time.startOfDay()
    val top by produceState(emptyList<Triple<String, Double, Long>>(), reload, dayStart) { value = app.repo.topProducts(dayStart, Long.MAX_VALUE, null, 4) }
    val canReports = app.can(Permission.REPORTS)
    InicioCard("Lo más vendido hoy", modifier.testTag("inicio-mas-vendido"), action = if (canReports) "Reportes" else null, onAction = { app.open(Screen.Reports) }) {
        if (top.isEmpty()) Text("Todavía no hay ventas hoy.", color = AppTheme.extra.muted, fontSize = 14.sp, lineHeight = 24.sp)
        else Column {
            val mx = top.maxOf { it.third }.coerceAtLeast(1)
            top.forEachIndexed { i, (name, qty, amount) ->
                if (i > 0) Divider()
                InicioRow(null) {
                    InicioBadge { Text("${i + 1}", color = AppTheme.extra.muted, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val q = if (qty % 1.0 == 0.0) qty.toLong().toString() else ((Math.round(qty * 100) / 100.0)).toString()
                        RowTitle(if (q == "1") name else "$name · $q")
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(HomeColors.grid())) {
                            Box(Modifier.fillMaxWidth(amount.toFloat() / mx).height(8.dp).clip(CircleShape).background(HomeColors.barNow()))
                        }
                    }
                    Text(Money.whole(amount, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
    }
}

// ---------------- Por reponer ----------------

@Composable
internal fun RestockCard(low: List<Product>, modifier: Modifier, reload: Any?) {
    val app = LocalAppState.current
    val dayStart = Time.startOfDay()
    val ids = low.take(4).map { it.id }
    // Lo que se vendió esta semana de cada uno (para saber cuál urge más).
    val sold by produceState(emptyMap<Long, Double>(), ids, reload) {
        value = if (ids.isEmpty()) emptyMap() else app.repo.itemsBetween(Time.addDays(dayStart, -6), Long.MAX_VALUE)
            .filter { it.productId in ids }.groupBy { it.productId!! }.mapValues { (_, l) -> l.sumOf { it.qty } }
    }
    InicioCard("Por reponer · ${low.size}", modifier.testTag("inicio-por-reponer"), action = "Ver todo", onAction = { app.catalogPreset = "low"; app.selectTab(Screen.Catalog) }) {
        Column {
            low.take(4).forEachIndexed { i, p ->
                if (i > 0) Divider()
                InicioRow({ app.open(Screen.ProductForm(p.id)) }) {
                    ProductImage(p.imagePath, p.name, Modifier.size(40.dp), shape = CircleShape, maxSide = 96, textSize = 12)
                    Column(Modifier.weight(1f)) {
                        RowTitle(p.name)
                        val q = sold[p.id] ?: 0.0
                        val qs = if (q % 1.0 == 0.0) q.toLong().toString() else (Math.round(q * 100) / 100.0).toString()
                        RowSub(if (q > 0) "Se ${if (q == 1.0) "vendió 1" else "vendieron $qs"} esta semana" else p.code.ifBlank { "Sin ventas esta semana" })
                    }
                    StockPill(p)
                }
            }
        }
    }
}

// ---------------- Últimas ventas ----------------

@Composable
internal fun RecentSalesCard(recent: List<Sale>, wide: Boolean, modifier: Modifier) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val missing by app.repo.missingTransferSales.collectAsState()
    val ex = AppTheme.extra
    InicioCard("Últimas ventas", modifier.testTag("inicio-ultimas-ventas"), action = "Historial", onAction = { app.open(Screen.SalesHistory) }) {
        if (recent.isEmpty()) Text("Todavía no hay ventas. Toca Vender para hacer la primera.", color = ex.muted, fontSize = 14.sp, lineHeight = 24.sp)
        else Column {
            recent.take(5).forEachIndexed { i, sale ->
                if (i > 0) Divider()
                val voided = sale.status == SaleStatus.VOID
                // La forma de pago en gris; con color solo lo que avisa (anulada, transferencia que no llegó, lo que debe).
                val (pillText, fg, bg) = when {
                    voided -> Triple("Anulada", ex.danger, ex.dangerSoft)
                    sale.id in missing -> Triple("Transferencia no llegó", ex.danger, ex.dangerSoft)
                    sale.balance > 0 -> Triple("Debe ${Money.format(sale.balance, sym)}", ex.warn, ex.warnSoft)
                    else -> Triple(sale.paymentMethod, ex.muted, MaterialTheme.colorScheme.surfaceVariant)
                }
                val amount: @Composable () -> Unit = {
                    Text(Money.format(sale.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1, textAlign = TextAlign.End,
                        color = if (voided) ex.muted else if (sale.id in missing) ex.danger else MaterialTheme.colorScheme.onSurface,
                        modifier = if (wide) Modifier.width(120.dp) else Modifier)
                }
                InicioRow({ app.open(Screen.SaleDetail(sale.id)) }) {
                    Text(sale.label.removePrefix("Venta "), fontSize = 14.sp, color = ex.muted, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.width(if (wide) 72.dp else 40.dp))
                    if (wide) {
                        RowTitle(sale.clientName, Modifier.weight(1f))
                        Text("${if (sale.createdAt >= Time.startOfDay()) "" else Time.relativeDay(sale.createdAt) + " "}${Time.time(sale.createdAt)}",
                            fontSize = 14.sp, color = ex.muted, maxLines = 1, modifier = Modifier.width(128.dp))
                        Box(Modifier.width(168.dp)) { InicioChip(pillText, fg, bg) }
                        amount()
                    } else {
                        Column(Modifier.weight(1f)) {
                            RowTitle(sale.clientName)
                            RowSub("${Time.relativeDay(sale.createdAt)} ${Time.time(sale.createdAt)}")
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            amount()
                            InicioChip(pillText, fg, bg)
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Para hoy ----------------

internal data class TodayItem(val icon: ImageVector, val title: String, val sub: String, val onClick: () -> Unit, val tag: String)

/** Lo pendiente que no sale arriba como aviso: lo que te deben y las cotizaciones sin cerrar. */
@Composable
internal fun rememberTodayItems(): List<TodayItem> {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val payments by app.repo.recentCreditPayments.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val canCollect = app.can(Permission.COLLECT)
    val receivables by produceState(emptyList<Sale>(), payments, recent, canCollect) { value = if (canCollect) app.repo.receivables() else emptyList() }
    val quotes by app.repo.quotes.collectAsState()
    val out = ArrayList<TodayItem>()
    if (canCollect && receivables.isNotEmpty() && app.allows(Screen.Receivables)) {
        val clients = receivables.map { it.clientId to it.clientName }.distinct().size
        out += TodayItem(Icons.Outlined.AccountBalanceWallet, "Cuentas por cobrar", "${if (clients == 1) "1 cliente" else "$clients clientes"} · ${Money.whole(receivables.sumOf { it.balance }, sym)}",
            { app.open(Screen.Receivables) }, "hoy-cobrar")
    }
    val open = quotes.filter { it.status == QuoteStatus.SENT || it.status == QuoteStatus.ACCEPTED }
    if (open.isNotEmpty() && app.allows(Screen.Quotes)) {
        val oldest = open.minOf { it.updatedAt }
        val days = ((Time.startOfDay() - Time.startOfDay(oldest)) / 86_400_000L).toInt()
        out += TodayItem(Icons.Outlined.Description, if (open.size == 1) "1 cotización sin cerrar" else "${open.size} cotizaciones sin cerrar",
            when (days) { 0 -> "Enviada hoy"; 1 -> "La más vieja: de ayer"; else -> "La más vieja: hace $days días" }, { app.open(Screen.Quotes) }, "hoy-cotizaciones")
    }
    return out
}

@Composable
internal fun TodayCard(items: List<TodayItem>, modifier: Modifier) {
    InicioCard("Para hoy", modifier.testTag("inicio-para-hoy")) {
        Column {
            items.forEachIndexed { i, it ->
                if (i > 0) Divider()
                InicioRow(it.onClick, Modifier.testTag(it.tag)) {
                    InicioBadge { LineIcon(it.icon) }
                    Column(Modifier.weight(1f)) {
                        RowTitle(it.title)
                        RowSub(it.sub)
                    }
                    LineIcon(Icons.Outlined.ChevronRight, tint = AppTheme.extra.muted)
                }
            }
        }
    }
}

// ---------------- Ventas de hoy (el protagonista) y las cifras del día ----------------

/** Una cifra del día. La línea de abajo va aparte, como etiqueta: gris, o verde/roja si dice que subió o bajó. */
private class Kpi(val icon: ImageVector, val label: String, val value: String, val onClick: (() -> Unit)?, val sub: String, val up: Boolean? = null)

@Composable
private fun KpiTag(k: Kpi) {
    val ex = AppTheme.extra
    when (k.up) {
        null -> InicioChip(k.sub)
        true -> InicioChip(k.sub, ex.ok, ex.okSoft)
        false -> InicioChip(k.sub, ex.danger, ex.dangerSoft)
    }
}

/** El texto (de una línea) no entra entero: lleva "…" o mide más que el espacio que tiene. */
private fun androidx.compose.ui.text.TextLayoutResult.noCabe(): Boolean =
    (0 until lineCount).any { isLineEllipsized(it) } || multiParagraph.intrinsics.maxIntrinsicWidth > size.width + 1f

/** El número achica la letra si no cabe (sin cortarlo); solo si aun así no cabe, termina en "…". */
@Composable
private fun FitNumber(text: String, max: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    var size by remember(text, max) { mutableStateOf(max) }
    Text(text, fontWeight = FontWeight.Black, fontSize = size, lineHeight = 24.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        textAlign = textAlign, modifier = modifier,
        onTextLayout = { if (it.noCabe() && size.value > 14f) size = (size.value - 2f).sp })
}

/** Ventas de hoy, ganancia, ventas y este mes. En el celular: Ventas de hoy con la caja, y las otras tres en una lista. */
@Composable
internal fun HomeKpis(todaySales: List<Sale>, allSales: List<Sale>, wide: Boolean, mid: Boolean, reload: Any?, cashInHero: Boolean = false) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val now by produceState(Time.now()) { while (true) { delay(60_000); value = Time.now() } }
    val dayStart = Time.startOfDay(now)
    val stats = statsOf(todaySales)
    val ySoFar = HomeStats.yesterdaySoFar(allSales, dayStart, Time.now())
    val running = HomeStats.runningToday(allSales, dayStart, Time.now())
    val month by produceState(0L to 0L, reload, dayStart) {
        val (pf, pt) = HomeStats.lastMonthToDate(Time.now())
        value = app.repo.salesSummary(Time.startOfMonth(), Long.MAX_VALUE).second to app.repo.salesSummary(pf, pt).second
    }
    val canReports = app.can(Permission.REPORTS)
    val ex = AppTheme.extra
    val pct = if (stats.total == 0L && ySoFar == 0L) null else HomeStats.pct(stats.total, ySoFar)
    val toReports = if (canReports) ({ app.open(Screen.Reports) }) else null
    val kpis = buildList {
        if (canReports) {
            val p = if (stats.total > 0) Math.round(stats.profit * 100.0 / stats.total).toInt() else null
            add(Kpi(Icons.AutoMirrored.Outlined.TrendingUp, if (wide) "Ganancia de hoy" else "Ganancia", if (wide) Money.format(stats.profit, sym) else Money.whole(stats.profit, sym), null,
                if (p != null) "$p % de lo vendido" else "Sin ventas todavía"))
        }
        add(Kpi(Icons.Outlined.ShoppingBag, "Ventas", stats.count.toString(), null,
            if (stats.count > 0) "Promedio ${Money.whole(stats.total / stats.count, sym)}" else "Ninguna todavía"))
        val (cur, prev) = month
        val prevName = HomeStats.monthName(HomeStats.lastMonthToDate(now).first)
        val d = HomeStats.pct(cur, prev)
        // Subir o bajar sí es un estado: verde o rojo.
        add(Kpi(Icons.Outlined.CalendarMonth, "Este mes", Money.whole(cur, sym), toReports,
            if (d == null) (if (cur > 0) "Primer mes con ventas" else "Sin ventas todavía") else "${if (d >= 0) "▲" else "▼"} ${kotlin.math.abs(d)} % vs. ${prevName.take(3)}. a la fecha",
            up = d?.let { it >= 0 }))
    }
    if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SalesHero(stats.total, pct, running, sym, Modifier.weight(1.5f).fillMaxHeight(), toReports, cash = false)
        kpis.forEach { k -> InicioCard(null, Modifier.weight(1f).fillMaxHeight()) { KpiColumn(k, Modifier.fillMaxWidth()) } }
    } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SalesHero(stats.total, pct, running, sym, Modifier.fillMaxWidth(), toReports, cash = cashInHero)
        // Una fila por cifra (a todo lo ancho): el número tiene espacio de sobra aunque crezca a millones.
        Surface(Modifier.fillMaxWidth().testTag("inicio-cifras"), shape = RoundedCornerShape(Inicio.CardRadius), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                kpis.forEachIndexed { i, k ->
                    if (i > 0) Divider()
                    KpiRow(k)
                }
            }
        }
    }
}

/**
 * Celular: arriba el ícono y el nombre (que nunca se corta) y el número a la derecha con el resto del ancho (se achica
 * si no cabe); debajo, la etiqueta aparte con todo el ancho de la fila, para que montos largos ("Promedio RD$…") quepan.
 */
@Composable
private fun KpiRow(k: Kpi) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(Inicio.Inner))
            .then(if (k.onClick != null) Modifier.clickable(onClick = k.onClick) else Modifier).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LineIcon(k.icon, 20.dp, AppTheme.extra.muted)
                Text(k.label, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 24.sp, maxLines = 1, softWrap = false)
            }
            FitNumber(k.value, 20.sp, Modifier.weight(1f), textAlign = TextAlign.End)
        }
        KpiTag(k)
    }
}

/** Computadora ancha: una tarjeta por cifra (nombre, número y etiqueta). */
@Composable
private fun KpiColumn(k: Kpi, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(Inicio.Inner)).then(if (k.onClick != null) Modifier.clickable(onClick = k.onClick) else Modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LineIcon(k.icon, 16.dp, AppTheme.extra.muted)
            Text(k.label, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FitNumber(k.value, 20.sp)
        KpiTag(k)
    }
}

/** Ventas de hoy: el número más grande de la pantalla, la curva del día en el color de acento y, en el celular, la caja. */
@Composable
private fun SalesHero(total: Long, pct: Int?, running: List<Long>, sym: String, modifier: Modifier, onClick: (() -> Unit)?, cash: Boolean) {
    val ex = AppTheme.extra
    Surface(modifier, shape = RoundedCornerShape(Inicio.CardRadius), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Inicio.Inner)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).testTag("inicio-ventas-hoy"),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column {
                    Text("Ventas de hoy", color = ex.muted, fontSize = 14.sp, lineHeight = 24.sp)
                    val txt = Money.format(total, sym)
                    var big by remember(txt) { mutableStateOf(40.sp) }
                    Text(txt, color = ex.ink, fontSize = big, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (it.noCabe() && big.value > 24f) big = (big.value - 4f).sp })
                }
                val curve = running.size >= 2 && running.max() > 0
                if (pct != null || curve) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (pct != null) InicioChip(
                            "${if (pct >= 0) "▲" else "▼"} ${kotlin.math.abs(pct)} % ${if (pct >= 0) "más" else "menos"} que ayer a esta hora",
                            if (pct >= 0) ex.ok else ex.danger, if (pct >= 0) ex.okSoft else ex.dangerSoft,
                        )
                    }
                    if (curve) {
                        val c = HomeColors.barNow()
                        Canvas(Modifier.size(96.dp, 32.dp)) {
                            val mx = running.max().coerceAtLeast(1)
                            val pts = running.mapIndexed { i, v -> Offset(size.width * i / (running.size - 1), size.height - size.height * 0.9f * v.coerceAtLeast(0) / mx) }
                            val line = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                            val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                            drawPath(fill, Brush.verticalGradient(listOf(c.copy(alpha = 0.24f), c.copy(alpha = 0f))))
                            drawPath(line, c, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                        }
                    }
                }
            }
            if (cash) CashBlock(phone = true)
        }
    }
}

/** Los accesos rápidos del celular (y de pantallas medianas): cuadros de 16 de esquina, ícono de línea y su nombre. */
@Composable
internal fun QuickTiles(items: List<Triple<ImageVector, String, Screen>>) {
    val app = LocalAppState.current
    // Los cuatro del mismo alto, con el ícono y el nombre en el medio (aunque uno tenga una línea y otro dos).
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (icon, label, screen) ->
            Surface(onClick = { app.open(screen) }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 96.dp)) {
                Column(Modifier.fillMaxSize().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                    LineIcon(icon, 24.dp)
                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 16.sp, maxLines = 2)
                }
            }
        }
        repeat(4 - items.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** Los botones de arriba en la computadora: Vender y los accesos. Vender va relleno salvo cuando lo primero es abrir la caja. */
@Composable
internal fun HeaderActions(items: List<Triple<ImageVector, String, Screen>>, canSell: Boolean) {
    val app = LocalAppState.current
    val shape = RoundedCornerShape(8.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (canSell) {
            val main = !HomeFocus.cashFirst
            Surface(onClick = { app.selectTab(Screen.Pos) }, shape = shape, color = if (main) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                border = if (main) null else BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.testTag("inicio-vender")) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val fg = if (main) MaterialTheme.colorScheme.onPrimary else AppTheme.extra.ink
                    LineIcon(Icons.Outlined.ShoppingCart, 20.dp, fg)
                    Text("Vender", color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
            }
        }
        items.forEach { (icon, label, screen) ->
            Surface(onClick = { app.open(screen) }, shape = shape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LineIcon(icon, 20.dp)
                    Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
    }
}
