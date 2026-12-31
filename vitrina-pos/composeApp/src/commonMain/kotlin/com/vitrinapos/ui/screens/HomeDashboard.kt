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
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.PointOfSale
import androidx.compose.material.icons.rounded.ReceiptLong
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
    HomeCard(
        when (mode) { HomeStats.Mode.DAY -> "Cómo va el día"; HomeStats.Mode.WEEK -> "Cómo va la semana"; HomeStats.Mode.MONTH -> "Cómo va el mes" },
        modifier.testTag("inicio-grafico"),
        extra = { LiveDot() },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val (nowName, beforeName) = when (mode) {
                HomeStats.Mode.DAY -> "Hoy" to "Ayer"
                HomeStats.Mode.WEEK -> "Esta semana" to "La pasada"
                HomeStats.Mode.MONTH -> "Este mes" to HomeStats.monthName(HomeStats.lastMonthToDate(now).first).replaceFirstChar { it.uppercase() }
            }
            // La leyenda cede espacio (se mide después): Hoy / Semana / Mes nunca se corta.
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                LegendDot(HomeColors.barNow(), nowName, Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(12.dp))
                LegendDot(HomeColors.barBefore(), beforeName, Modifier.weight(1f, fill = false))
            }
            Spacer(Modifier.width(8.dp))
            Segmented(HomeStats.Mode.entries.map { it.label }, mode.ordinal) { mode = HomeStats.Mode.entries[it] }
        }
        val c = chart
        val detail = c?.let { ch ->
            val i = picked
            if (i != null && i in ch.bars.indices) {
                val b = ch.bars[i]
                "${barName(mode, i, ch)}: ${Money.whole(b.now, sym)} · antes ${Money.whole(b.before, sym)}"
            } else ch.best?.let { "${if (mode == HomeStats.Mode.DAY) "Mejor hora" else "Mejor día"}: ${barName(mode, it, ch)} · ${Money.whole(ch.bars[it].now, sym)}" }
        }
        Text(detail ?: "Todavía no hay ventas en este periodo", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
        if (c != null) BarChart(c, mode, picked) { picked = if (picked == it) null else it }
        else Spacer(Modifier.height(190.dp))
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
private fun LiveDot() {
    Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(HomeColors.barNow()))
        Spacer(Modifier.width(5.dp))
        Text("En vivo", color = HomeColors.barNow(), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun LegendDot(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Hoy / Semana / Mes. */
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val bg = if (AppTheme.extra.isDark) Color(0xFF262B29) else Color(0xFFF1F4F3)
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(bg).padding(3.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Text(o, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = if (on) AppTheme.extra.ink else AppTheme.extra.muted,
                maxLines = 1, softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).then(if (on) Modifier.background(MaterialTheme.colorScheme.surface) else Modifier)
                    .clickable { onSelect(i) }.padding(horizontal = 11.dp, vertical = 5.dp).testTag("grafico-$o"))
        }
    }
}

@Composable
private fun BarChart(c: HomeStats.Chart, mode: HomeStats.Mode, picked: Int?, onPick: (Int) -> Unit) {
    val top = HomeStats.niceMax(c.max)
    val nowC = HomeColors.barNow(); val beforeC = HomeColors.barBefore(); val gridC = HomeColors.grid(); val cta = AppTheme.extra.cta
    val n = c.bars.size
    val side = n <= 16
    Row(Modifier.fillMaxWidth()) {
        // El eje: tres rayas parejas (3k, 2k, 1k) y el cero.
        Column(Modifier.width(34.dp).height(170.dp), verticalArrangement = Arrangement.SpaceBetween) {
            (3 downTo 0).forEach { k -> Text(if (k == 0) "0" else HomeStats.short(top * k / 3), fontSize = 10.5.sp, color = AppTheme.extra.muted, maxLines = 1) }
        }
        Column(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(170.dp).pointerInput(n) {
                detectTapGestures { o -> onPick((o.x / (size.width.toFloat() / n)).toInt().coerceIn(0, n - 1)) }
            }) {
                val h = size.height; val w = size.width
                val pad = 6.dp.toPx()
                val usable = h - pad
                (0..3).forEach { k -> val y = pad + usable * k / 3f; drawLine(gridC, Offset(0f, y), Offset(w, y), 1f) }
                val slot = w / n
                val r = CornerRadius(3.dp.toPx())
                c.bars.forEachIndexed { i, b ->
                    val x0 = slot * i
                    val hb = usable * (b.before.toFloat() / top)
                    val hn = usable * (b.now.toFloat() / top)
                    val dim = picked != null && picked != i
                    if (side) {
                        val bw = minOf(slot * 0.3f, 13.dp.toPx())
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
                if (c.nowIndex in 0 until n) drawLine(cta, Offset(xNow, 0f), Offset(xNow, h), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                c.bars.forEachIndexed { i, b ->
                    val show = when { n <= 16 -> true; else -> i == 0 || (i + 1) % 5 == 0 }
                    Text(if (show) b.label else "", fontSize = 10.5.sp, color = if (i == c.nowIndex) cta else AppTheme.extra.muted,
                        fontWeight = if (i == c.nowIndex) FontWeight.ExtraBold else FontWeight.Normal, textAlign = TextAlign.Center, maxLines = 1,
                        softWrap = false, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------------- Cómo te pagaron hoy + la caja ----------------

@Composable
internal fun PaymentsCard(modifier: Modifier, todaySales: List<Sale>, showPays: Boolean, reload: Any?) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val dayStart = Time.startOfDay()
    val methods by produceState(emptyMap<String, Pair<Long, Int>>(), todaySales, reload) {
        value = if (showPays) app.repo.methodTotals(dayStart, Long.MAX_VALUE, todaySales) else emptyMap()
    }
    val canCash = app.can(Permission.CASH)
    HomeCard(if (showPays) "Cómo te pagaron hoy" else null, modifier) {
        if (showPays) {
            val rows = methods.entries.filter { it.value.first > 0 }.sortedByDescending { it.value.first }
            val count = todaySales.count { it.status == SaleStatus.OK }
            if (rows.isEmpty()) Text("Todavía no hay ventas hoy.", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Donut(rows.map { HomeColors.method(it.key) to it.value.first }, count, Modifier.size(104.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    rows.forEachIndexed { i, (m, v) ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(HomeColors.method(m)))
                            Spacer(Modifier.width(7.dp))
                            Text("$m · ${v.second}", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(Money.whole(v.first, sym), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (canCash) {
            if (showPays) Spacer(Modifier.height(14.dp))
            CashBlock()
        }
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
            Text(count.toString(), fontWeight = FontWeight.Black, fontSize = 20.sp)
            Text(if (count == 1) "venta" else "ventas", fontSize = 11.sp, color = AppTheme.extra.muted)
        }
    }
}

/** La caja, que se note: verde y ABIERTA con "Cerrar caja", o naranja y CERRADA con "Abrir caja". */
@Composable
internal fun CashBlock() {
    val app = LocalAppState.current
    val s = app.settings
    val cash by app.repo.openCash.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val open = cash
    val blind = s.blindClose && app.needsAdminAuth
    val expected by produceState<Long?>(null, open, recent) { value = open?.let { app.repo.expectedCash(it) } }
    val lastClosed by produceState<CashSession?>(null, open) { value = if (open == null) app.repo.cashHistory().firstOrNull { it.closedAt != null } else null }
    val dark = AppTheme.extra.isDark
    val ex = AppTheme.extra
    val accent = if (open != null) ex.ok.let { if (dark) it else HomeColors.green } else ex.cta
    val bg = if (open != null) (if (dark) Color(0xFF1C3029) else Color(0xFFE3F5EE)) else (if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7))
    val onAccent = if (dark) Color(0xFF10201B) else Color.White
    if (LocalHomePhone.current) {
        CashBlockPhone(open, blind, expected, lastClosed, accent, bg)
        return
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bg).border(1.5.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable { app.open(Screen.Cash) }.padding(horizontal = 14.dp, vertical = 12.dp).testTag(if (open != null) "inicio-caja-abierta" else "inicio-caja-cerrada"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(accent), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(if (open != null) Icons.Rounded.PointOfSale else Icons.Rounded.Lock, null, tint = onAccent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Caja", fontWeight = FontWeight.Black, fontSize = 15.sp)
                Spacer(Modifier.width(8.dp))
                Row(Modifier.clip(RoundedCornerShape(99.dp)).background(accent).padding(horizontal = 9.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(onAccent))
                    Spacer(Modifier.width(5.dp))
                    Text(if (open != null) "ABIERTA" else "CERRADA", color = onAccent, fontWeight = FontWeight.Black, fontSize = 11.sp, letterSpacing = 0.4.sp)
                }
            }
            val line = if (open != null) {
                "Desde ${if (open.openedAt >= Time.startOfDay()) "" else Time.relativeDay(open.openedAt).lowercase() + " "}${Time.time(open.openedAt)}" +
                    if (!blind && expected != null) " · en caja " else ""
            } else lastClosed?.closedAt?.let { "Cerrada ${Time.relativeDay(it).lowercase()} ${Time.time(it)} · ábrela para vender" } ?: "Ábrela al empezar el día"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = ex.muted, maxLines = 3, modifier = Modifier.weight(1f, fill = false))
                if (open != null && !blind && expected != null) Text(Money.format(expected!!, s.currencySymbol), fontSize = 12.5.sp, fontWeight = FontWeight.Black, maxLines = 1)
            }
        }
        Spacer(Modifier.width(10.dp))
        val btn = if (open != null) ex.cta else (if (dark) ex.ok else HomeColors.green)
        Text(if (open != null) "Cerrar caja" else "Abrir caja", color = if (open != null) ex.onCta else onAccent, fontWeight = FontWeight.Black, fontSize = 13.sp, maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(11.dp)).background(btn).clickable { app.open(Screen.Cash) }.padding(horizontal = 14.dp, vertical = 9.dp))
    }
}

/**
 * La caja en el celular (maqueta aprobada): arriba la caja registradora, "Caja" y ABIERTA/CERRADA; en el medio dos
 * cuadros (desde cuándo y cuánto hay); abajo el botón a todo lo ancho.
 */
@Composable
private fun CashBlockPhone(open: CashSession?, blind: Boolean, expected: Long?, lastClosed: CashSession?, accent: Color, bg: Color) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val dark = ex.isDark
    val onAccent = if (dark) Color(0xFF10201B) else Color.White
    val shape = RoundedCornerShape(16.dp)
    fun whenText(at: Long) = "${Time.relativeDay(at)} ${Time.time(at)}"
    Column(
        Modifier.fillMaxWidth().clip(shape).background(bg).border(1.5.dp, accent.copy(alpha = 0.45f), shape)
            .clickable { app.open(Screen.Cash) }.padding(14.dp).testTag(if (open != null) "inicio-caja-abierta" else "inicio-caja-cerrada"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val tile = if (open != null) listOf(Color(0xFF5FD3B0), Color(0xFF2F9E7F)) else listOf(Color(0xFFFFA06B), Color(0xFFE86F35))
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(tile)), contentAlignment = Alignment.Center) {
                CashRegisterIcon(locked = open == null, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Caja", fontWeight = FontWeight.Black, fontSize = 16.sp)
                Spacer(Modifier.height(3.dp))
                Row(Modifier.clip(RoundedCornerShape(99.dp)).background(accent).padding(horizontal = 9.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(onAccent))
                    Spacer(Modifier.width(5.dp))
                    Text(if (open != null) "ABIERTA" else "CERRADA", color = onAccent, fontWeight = FontWeight.Black, fontSize = 11.sp, letterSpacing = 0.4.sp)
                }
            }
        }
        val boxes = buildList {
            if (open != null) {
                add("Abierta desde" to whenText(open.openedAt))
                if (!blind && expected != null) add("En caja" to Money.format(expected, app.settings.currencySymbol))
            } else {
                val closed = lastClosed?.closedAt
                add((if (closed != null) "Se cerró" else "Todavía") to (closed?.let(::whenText) ?: "Sin abrir"))
                add("Para vender" to "Ábrela")
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            boxes.forEach { (label, value) ->
                Column(
                    Modifier.weight(1f).fillMaxHeight().heightIn(min = 62.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (dark) Color.Black.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = ex.muted, textAlign = TextAlign.Center, maxLines = 1)
                    Text(value, fontSize = 16.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val btn = if (open != null) ex.cta else (if (dark) ex.ok else HomeColors.green)
        Box(
            Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(12.dp)).background(btn).clickable { app.open(Screen.Cash) }.testTag("inicio-caja-boton"),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (open != null) "Cerrar caja" else "Abrir caja", color = if (open != null) ex.onCta else onAccent, fontWeight = FontWeight.Black, fontSize = 14.5.sp, maxLines = 1)
        }
    }
}

/** La caja registradora (pantalla, teclas y gaveta) en blanco; cerrada lleva un candadito en la esquina. */
@Composable
internal fun CashRegisterIcon(locked: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val k = size.minDimension / 48f
        fun r(x: Float, y: Float, w: Float, h: Float, rad: Float, c: Color) =
            drawRoundRect(c, Offset(x * k, y * k), Size(w * k, h * k), CornerRadius(rad * k))
        val w = Color.White; val shade = Color.Black.copy(alpha = 0.16f)
        r(10f, 5f, 20f, 9f, 2.5f, w.copy(alpha = 0.95f)); r(13f, 8f, 14f, 3f, 1f, shade)
        r(18f, 13f, 4f, 5f, 0f, w)
        val body = Path().apply {
            moveTo(11f * k, 17f * k); lineTo(37f * k, 17f * k)
            quadraticBezierTo(40f * k, 17f * k, 40f * k, 20f * k); lineTo(42f * k, 34f * k)
            lineTo(6f * k, 34f * k); lineTo(8f * k, 20f * k); quadraticBezierTo(8f * k, 17f * k, 11f * k, 17f * k); close()
        }
        drawPath(body, w)
        for (row in 0..1) for (col in 0..2) drawCircle(shade, 1.6f * k, Offset((14f + col * 5.5f) * k, (23f + row * 5f) * k))
        r(30f, 21f, 6f, 9f, 1.5f, shade)
        r(4f, 34f, 40f, 9f, 2.5f, w); r(19f, 37.5f, 10f, 2f, 1f, shade)
        if (locked) {
            val c = Offset(38f * k, 35f * k)
            drawCircle(Color(0xFF2A1305), 10f * k, c); drawCircle(w, 10f * k, c, style = Stroke(1.6f * k))
            drawArc(w, 180f, 180f, false, Offset(34.5f * k, 28.5f * k), Size(7f * k, 7f * k), style = Stroke(2f * k))
            r(33f, 33f, 10f, 7f, 1.8f, w)
        }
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
    fun go(chip: String) { TallerNav.chip = chip; app.selectTab(Screen.Taller) }
    HomeCard("Taller", modifier.testTag("inicio-taller"), action = "Ver órdenes", onAction = { app.selectTab(Screen.Taller) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TallerTile(pending.size, "En proceso", HomeColors.blueFg(), HomeColors.blueBg(), Modifier.weight(1f).testTag("taller-en-proceso")) { go(RepairBoard.OPEN) }
            TallerTile(late.size, if (late.size == 1) "Atrasado" else "Atrasados", AppTheme.extra.danger, AppTheme.extra.dangerSoft, Modifier.weight(1f).testTag("taller-atrasados")) { go(RepairBoard.LATE) }
            TallerTile(ready.size, if (ready.size == 1) "Listo" else "Listos", AppTheme.extra.ok, AppTheme.extra.okSoft, Modifier.weight(1f).testTag("taller-listos")) { go(RepairBoard.READY) }
        }
        // Los más urgentes: primero los atrasados, luego los listos para avisar.
        val urgent = (late.map { it to true } + ready.map { it to false }).take(2)
        if (urgent.isNotEmpty()) Spacer(Modifier.height(6.dp))
        urgent.forEachIndexed { i, (r, isLate) ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.RepairDetail(r.id)) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                val fg = if (isLate) AppTheme.extra.danger else AppTheme.extra.ok
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(if (isLate) AppTheme.extra.dangerSoft else AppTheme.extra.okSoft), contentAlignment = Alignment.Center) {
                    Text(if (isLate) "!" else "✓", color = fg, fontWeight = FontWeight.Black, fontSize = 13.sp)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val device = "${r.brand} ${r.model}".trim().ifBlank { r.deviceType }
                    val problem = r.problem.lineSequence().firstOrNull()?.trim().orEmpty()
                    Text(if (problem.isBlank()) device else "$device · $problem", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val d = r.daysLate()
                    Text(r.clientName + " · " + if (isLate) (if (d == 1) "prometido ayer" else "$d días de atraso") else "listo para entregar",
                        fontSize = 11.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(6.dp))
                Pill(if (isLate) "Atrasado" else "Listo", fg, if (isLate) AppTheme.extra.dangerSoft else AppTheme.extra.okSoft)
            }
        }
    }
}

/** Un cuadro del taller: el número y el nombre; todo el cuadro es un botón (en la computadora se marca al pasar el ratón). */
@Composable
private fun TallerTile(n: Int, label: String, fg: Color, bg: Color, modifier: Modifier, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val on by hover.collectIsHoveredAsState()
    Column(
        modifier.offset(y = if (on) (-2).dp else 0.dp).clip(RoundedCornerShape(12.dp)).background(bg)
            .border(1.5.dp, if (on) fg else Color.Transparent, RoundedCornerShape(12.dp))
            .hoverable(hover).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(n.toString(), color = fg, fontWeight = FontWeight.Black, fontSize = 22.sp)
        Text(label, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 11.5.sp, maxLines = 1)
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
    HomeCard("Lo más vendido hoy", modifier.testTag("inicio-mas-vendido"), action = if (canReports) "Reportes" else null, onAction = { app.open(Screen.Reports) }) {
        if (top.isEmpty()) Text("Todavía no hay ventas hoy.", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        val mx = top.maxOfOrNull { it.third }?.coerceAtLeast(1) ?: 1
        top.forEachIndexed { i, (name, qty, amount) ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.okSoft), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = AppTheme.extra.ok, fontWeight = FontWeight.Black, fontSize = 12.sp)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val q = if (qty % 1.0 == 0.0) qty.toLong().toString() else ((Math.round(qty * 100) / 100.0)).toString()
                    Text(if (q == "1") name else "$name · $q", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)).background(HomeColors.grid())) {
                        Box(Modifier.fillMaxWidth(amount.toFloat() / mx).height(6.dp).clip(RoundedCornerShape(9.dp)).background(HomeColors.barNow()))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(Money.whole(amount, sym), fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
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
    HomeCard("Por reponer · ${low.size}", modifier.testTag("inicio-por-reponer"), action = "Ver todo", onAction = { app.catalogPreset = "low"; app.selectTab(Screen.Catalog) }) {
        low.take(4).forEachIndexed { i, p ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.ProductForm(p.id)) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                ProductImage(p.imagePath, p.name, Modifier.size(32.dp), shape = RoundedCornerShape(9.dp), maxSide = 96, textSize = 11)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val q = sold[p.id] ?: 0.0
                    val qs = if (q % 1.0 == 0.0) q.toLong().toString() else (Math.round(q * 100) / 100.0).toString()
                    Text(if (q > 0) "Se ${if (q == 1.0) "vendió 1" else "vendieron $qs"} esta semana" else p.code.ifBlank { "Sin ventas esta semana" },
                        fontSize = 11.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(6.dp))
                StockPill(p)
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
    HomeCard("Últimas ventas", modifier.testTag("inicio-ultimas-ventas"), action = "Historial", onAction = { app.open(Screen.SalesHistory) }) {
        if (recent.isEmpty()) Text("Todavía no hay ventas. Toca Vender para hacer la primera.", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        recent.take(5).forEachIndexed { i, sale ->
            if (i > 0) Divider()
            val voided = sale.status == SaleStatus.VOID
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.SaleDetail(sale.id)) }.padding(vertical = 9.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(sale.label.removePrefix("Venta "), fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(if (wide) 70.dp else 46.dp))
                Column(Modifier.weight(1f)) {
                    Text(sale.clientName, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!wide) Text("${Time.relativeDay(sale.createdAt)} ${Time.time(sale.createdAt)}", fontSize = 11.5.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
                if (wide) Text("${if (sale.createdAt >= Time.startOfDay()) "" else Time.relativeDay(sale.createdAt) + " "}${Time.time(sale.createdAt)}",
                    fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, modifier = Modifier.width(130.dp))
                val (pillText, fg, bg) = when {
                    voided -> Triple("Anulada", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                    sale.id in missing -> Triple("Transferencia no llegó", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                    sale.balance > 0 -> Triple("Debe ${Money.format(sale.balance, sym)}", AppTheme.extra.warn, AppTheme.extra.warnSoft)
                    sale.paymentMethod == PaymentMethods.TRANSFER -> Triple(sale.paymentMethod, HomeColors.blueFg(), HomeColors.blueBg())
                    sale.paymentMethod == PaymentMethods.CARD -> Triple(sale.paymentMethod, AppTheme.extra.warn, HomeColors.yellowBg())
                    else -> Triple(sale.paymentMethod, AppTheme.extra.ok, AppTheme.extra.okSoft)
                }
                Box(Modifier.width(if (wide) 170.dp else 104.dp)) {
                    Text(pillText, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(bg).padding(horizontal = 7.dp, vertical = 3.dp))
                }
                Text(Money.format(sale.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, textAlign = TextAlign.End,
                    color = if (voided) AppTheme.extra.muted else if (sale.id in missing) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.width(if (wide) 120.dp else 92.dp))
            }
        }
    }
}

// ---------------- Para hoy ----------------

internal data class TodayItem(val icon: String, val title: String, val sub: String, val tone: Int, val onClick: () -> Unit, val tag: String)

/** Lo pendiente que no sale arriba como aviso: lo que te deben, las cotizaciones sin cerrar y los pedidos por preparar. */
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
        out += TodayItem("💳", "Cuentas por cobrar", "${if (clients == 1) "1 cliente" else "$clients clientes"} · ${Money.whole(receivables.sumOf { it.balance }, sym)}", 1,
            { app.open(Screen.Receivables) }, "hoy-cobrar")
    }
    val open = quotes.filter { it.status == QuoteStatus.SENT || it.status == QuoteStatus.ACCEPTED }
    if (open.isNotEmpty() && app.allows(Screen.Quotes)) {
        val oldest = open.minOf { it.updatedAt }
        val days = ((Time.startOfDay() - Time.startOfDay(oldest)) / 86_400_000L).toInt()
        out += TodayItem("📄", if (open.size == 1) "1 cotización sin cerrar" else "${open.size} cotizaciones sin cerrar",
            when (days) { 0 -> "Enviada hoy"; 1 -> "La más vieja: de ayer"; else -> "La más vieja: hace $days días" }, 2, { app.open(Screen.Quotes) }, "hoy-cotizaciones")
    }
    return out
}

@Composable
internal fun TodayCard(items: List<TodayItem>, modifier: Modifier) {
    HomeCard("Para hoy", modifier.testTag("inicio-para-hoy")) {
        items.forEachIndexed { i, it ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = it.onClick).padding(vertical = 9.dp).testTag(it.tag), verticalAlignment = Alignment.CenterVertically) {
                val bg = when (it.tone) { 1 -> HomeColors.yellowBg(); 2 -> HomeColors.blueBg(); else -> AppTheme.extra.dangerSoft }
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(bg), contentAlignment = Alignment.Center) { Text(it.icon, fontSize = 14.sp) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(it.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(it.sub, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black, fontSize = 18.sp)
            }
        }
    }
}

// ---------------- Las tarjetas de arriba ----------------

/** Ventas de hoy, ganancia, ventas y este mes; en el celular la grande arriba y las demás de dos en dos. */
@Composable
internal fun HomeKpis(todaySales: List<Sale>, allSales: List<Sale>, wide: Boolean, mid: Boolean, reload: Any?) {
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
    val dark = AppTheme.extra.isDark
    val hero: @Composable (Modifier) -> Unit = { m ->
        HeroSales(stats.total, if (stats.total == 0L && ySoFar == 0L) null else HomeStats.pct(stats.total, ySoFar), running, sym, m,
            if (canReports) ({ app.open(Screen.Reports) }) else null)
    }
    val greenBg = if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF)
    val cards = buildList<@Composable (Modifier) -> Unit> {
        if (canReports) add { m ->
            KpiCard(Icons.Rounded.Payments, greenBg, if (wide) "Ganancia de hoy" else "Ganancia", if (wide) Money.format(stats.profit, sym) else Money.whole(stats.profit, sym), {
                val p = if (stats.total > 0) Math.round(stats.profit * 100.0 / stats.total).toInt() else null
                if (p != null) Row { Text("$p %", color = AppTheme.extra.ok, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp); Text(" de lo vendido", color = AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold) }
                else Text("Sin ventas todavía", color = AppTheme.extra.muted, fontSize = 12.5.sp)
            }, m)
        }
        add { m ->
            KpiCard(Icons.Rounded.ReceiptLong, HomeColors.blueBg(), "Ventas", stats.count.toString(), {
                if (stats.count > 0) Row { Text("Promedio ", color = AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold); Text(Money.whole(stats.total / stats.count, sym), color = AppTheme.extra.ok, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1) }
                else Text("Ninguna todavía", color = AppTheme.extra.muted, fontSize = 12.5.sp)
            }, m)
        }
        add { m ->
            val (cur, prev) = month
            val prevName = HomeStats.monthName(HomeStats.lastMonthToDate(now).first)
            KpiCard(Icons.Rounded.CalendarMonth, if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7), "Este mes", Money.whole(cur, sym), {
                DeltaLine(HomeStats.pct(cur, prev), "vs. ${prevName.take(3)}. a la fecha", if (cur > 0) "Primer mes con ventas" else "Sin ventas todavía")
            }, m, onClick = if (canReports) ({ app.open(Screen.Reports) }) else null)
        }
    }
    if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        hero(Modifier.weight(1.5f).fillMaxHeight())
        cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
    } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        hero(Modifier.fillMaxWidth().height(128.dp))
        if (mid) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
        else cards.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { pair.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
        }
    }
}

/** Los accesos rápidos del celular (y de pantallas medianas): cuadritos con su ícono de color. */
@Composable
internal fun QuickTiles(items: List<Triple<ImageVector, String, Screen>>) {
    val app = LocalAppState.current
    // Los cuatro del mismo alto, con el ícono y el nombre en el medio (aunque uno tenga una línea y otro dos).
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (icon, label, screen) ->
            Surface(onClick = { app.open(screen) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize().padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    val c = com.vitrinapos.ui.theme.IconColors.of(icon, AppTheme.extra.isDark) ?: MaterialTheme.colorScheme.primary
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(c.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        com.vitrinapos.ui.theme.AppIcon(icon, null, 19.dp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, lineHeight = 14.sp, maxLines = 2)
                }
            }
        }
        repeat(4 - items.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** Los botones de arriba en la computadora: Vender (verde) y los accesos rápidos. */
@Composable
internal fun HeaderActions(items: List<Triple<ImageVector, String, Screen>>, canSell: Boolean) {
    val app = LocalAppState.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (canSell) Surface(onClick = { app.selectTab(Screen.Pos) }, shape = RoundedCornerShape(12.dp), color = HomeColors.green, modifier = Modifier.testTag("inicio-vender")) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(Icons.Rounded.PointOfSale, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text("Vender", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
            }
        }
        items.forEach { (icon, label, screen) ->
            Surface(onClick = { app.open(screen) }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.vitrinapos.ui.theme.AppIcon(icon, null, 18.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, maxLines = 1)
                }
            }
        }
    }
}
