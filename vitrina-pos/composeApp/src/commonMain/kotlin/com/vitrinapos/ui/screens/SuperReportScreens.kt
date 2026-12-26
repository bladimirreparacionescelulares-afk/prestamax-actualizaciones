package com.vitrinapos.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.SuperReports
import com.vitrinapos.data.Time
import com.vitrinapos.data.cashierReport
import com.vitrinapos.data.categoryReport
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.stockForStale
import com.vitrinapos.platform.FileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.FitText
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.TouchLazyRow
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Reportes de súper (77) =================
// Las pestañas de Reportes: Resumen (lo de siempre con los números de arriba, por hora, por cajero y por categoría),
// Por hora, Por cajero, Por categoría y No se mueven. Las cuentas están en data/SuperReports.kt.

/** Las pestañas de Reportes. */
object ReportTab {
    const val SUMMARY = 0
    const val HOURS = 1
    const val CASHIERS = 2
    const val CATEGORIES = 3
    const val STALE = 4
    val names = listOf("Resumen", "Por hora", "Por cajero", "Por categoría", "No se mueven")
}

/** Para las capturas y las pruebas: la pestaña con que abre Reportes y los días de "No se mueven". */
object ReportsPreview { var tab = ReportTab.SUMMARY; var staleDays = SuperReports.STALE_DEFAULT }

/** Monto redondeado al peso, sin centavos: "RD$142,300". */
internal fun pesos(c: Long, sym: String): String = Money.whole(Math.round(c / 100.0) * 100, sym)

/** "a. m." y "p. m." sin partirse al final de la línea. */
internal fun keep(t: String): String = t.replace("a. m.", "a.\u00A0m.").replace("p. m.", "p.\u00A0m.")

/** Un número con comas: 1,843. */
internal fun count(n: Int): String = String.format(java.util.Locale.US, "%,d", n)

/** El periodo en palabras para los títulos: "hoy", "últimos 7 días", "este mes". */
internal fun periodWords(range: Int): String = when (range) { 0 -> "hoy"; 1 -> "últimos 7 días"; 2 -> "últimos 30 días"; else -> "este mes" }

/** La palabra corta para "Vendido (…)": hoy, 7 días, 30 días, mes. */
private fun periodShort(range: Int): String = when (range) { 0 -> "hoy"; 1 -> "7 días"; 2 -> "30 días"; else -> "mes" }

/** El subtítulo de Reportes: "Súper La Esquina · últimos 7 días" (en el celular solo el periodo) o "Productos que no se mueven". */
internal fun reportSubtitle(tab: Int, range: Int, wide: Boolean, business: String): String = when {
    tab == ReportTab.STALE -> if (wide) "Productos que no se mueven" else "No se mueven"
    wide -> listOf(business.trim(), periodWords(range)).filter { it.isNotBlank() }.joinToString(" · ")
    else -> periodWords(range).replaceFirstChar { it.uppercase() }
}

/** Lo que leen las pestañas nuevas (se vuelve a leer al cambiar el periodo, la sucursal, el área o al vender). */
class SuperData(
    val cashiers: List<SuperReports.CashierRow>?,
    val categories: List<SuperReports.CategoryRow>?,
    val stock: List<SuperReports.StockItem>?,
) {
    fun stale(days: Int, now: Long = Time.now()): List<SuperReports.Stale> = SuperReports.stale(stock.orEmpty(), days, now)
}

@Composable
fun rememberSuperData(from: Long, to: Long, branch: Long?, area: Long?, refresh: Any?): SuperData {
    val app = LocalAppState.current
    val cashiers by produceState<List<SuperReports.CashierRow>?>(null, from, to, branch, refresh) { value = runCatching { app.repo.cashierReport(from, to, branch) }.getOrDefault(emptyList()) }
    val categories by produceState<List<SuperReports.CategoryRow>?>(null, from, to, branch, area, refresh) {
        value = runCatching { app.repo.categoryReport(from, to, branch, area) }.getOrDefault(emptyList())
    }
    val products by app.repo.products.collectAsState()
    val stock by produceState<List<SuperReports.StockItem>?>(null, branch, area, refresh, products) { value = runCatching { app.repo.stockForStale(branch, area) }.getOrDefault(emptyList()) }
    return SuperData(cashiers, categories, stock)
}

/** Las pestañas: píldoras con la elegida en verde. */
@Composable
fun ReportTabs(tab: Int, onTab: (Int) -> Unit, modifier: Modifier = Modifier) {
    TouchLazyRow(modifier, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ReportTab.names.size) { i ->
            val on = i == tab
            Box(
                Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(99.dp))
                    .clickable { onTab(i) }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("reporte-pestana-$i"),
            ) { Text(ReportTab.names[i], fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
        }
    }
}

/** El botón "⬇ Excel" de arriba (guarda la pestaña que se ve). */
@Composable
fun ExcelButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("reporte-excel")) { Text("⬇ Excel", fontWeight = FontWeight.Bold) }
}

// ---------------- Resumen ----------------

@Composable
private fun KpiCard(label: String, value: String, modifier: Modifier, color: Color? = null, note: String? = null, noteColor: Color = AppTheme.extra.muted, group: List<String> = emptyList()) {
    AppCard(modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Text(label, fontSize = 12.5.sp, lineHeight = 15.sp, color = AppTheme.extra.muted, maxLines = 3)
        FitText(value, 24.sp, Modifier.fillMaxWidth(), FontWeight.ExtraBold, color ?: MaterialTheme.colorScheme.onSurface, minSize = 14.sp, group = group)
        if (note != null) Text(note, fontSize = 11.sp, color = noteColor, maxLines = 2, lineHeight = 14.sp, overflow = TextOverflow.Ellipsis)
    }
}

/** Los cuatro números de arriba: Vendido, Clientes, Ticket promedio y Dinero parado (en el celular, de dos en dos). */
@Composable
fun SuperKpis(k: SuperReports.Kpis, range: Int, compare: Int?, wide: Boolean) {
    val sym = LocalAppState.current.settings.currencySymbol
    val ex = AppTheme.extra
    val values = listOf(pesos(k.sold, sym), count(k.clients), pesos(k.avgTicket, sym), pesos(k.tied, sym))
    val cards: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> KpiCard("Vendido (${periodShort(range)})", values[0], m, note = compare?.let { (if (it >= 0) "▲ " else "▼ ") + "${kotlin.math.abs(it)} % vs periodo anterior" },
            noteColor = if ((compare ?: 0) < 0) ex.danger else MaterialTheme.colorScheme.primary, group = values) },
        { m -> KpiCard("Clientes", values[1], m, group = values) },
        { m -> KpiCard("Ticket promedio", values[2], m, group = values) },
        { m -> KpiCard("Dinero parado en productos que no se mueven", values[3], m, color = ex.warn, group = values) },
    )
    if (wide) Row(Modifier.fillMaxWidth().heightIn(min = 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { cards.forEach { it(Modifier.weight(1f)) } }
    else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.chunked(2).forEach { pair -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { pair.forEach { it(Modifier.weight(1f)) } } }
    }
}

/** Los números de arriba y las tarjetas por hora, por cajero y por categoría (como en la computadora: dos columnas). */
@Composable
fun SuperSummaryTop(k: SuperReports.Kpis, range: Int, compare: Int?, hours: SuperReports.Hours, data: SuperData, wide: Boolean, onTab: (Int) -> Unit) {
    SuperKpis(k, range, compare, wide)
    val p = periodWords(range)
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1.12f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HourCard(hours, "Ventas por hora · $p")
            CashierCard(data.cashiers, "Por cajero · $p", wide = true, onMore = { onTab(ReportTab.CASHIERS) })
        }
        Column(Modifier.weight(1f)) { CategoryCard(data.categories, "Por categoría · $p", wide = true, full = false) }
    } else {
        HourCard(hours, "Ventas por hora · $p")
        CashierCard(data.cashiers, "Por cajero · $p", wide = false, onMore = { onTab(ReportTab.CASHIERS) })
        CategoryCard(data.categories, "Por categoría · $p", wide = false, full = false)
    }
}

@Composable
private fun CardTitle(title: String, right: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 21.sp)
        if (right != null) Text(right, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 8.dp, top = 2.dp).widthIn(max = 120.dp))
    }
}

/** Una fila de tabla: celdas con su peso. */
@Composable
private fun TableRow(head: Boolean = false, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (head) 8.dp else 10.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
private fun RowScope.HeadCell(text: String, weight: Float, end: Boolean = false) =
    Text(text, Modifier.weight(weight), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (end) TextAlign.End else TextAlign.Start, maxLines = 2, lineHeight = 14.sp)

@Composable
private fun RowScope.Cell(text: String, weight: Float, bold: Boolean = false, color: Color? = null, end: Boolean = false, size: Float = 14.5f, lines: Int = 2) =
    Text(text, Modifier.weight(weight).padding(end = 4.dp), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else null, color = color ?: MaterialTheme.colorScheme.onSurface,
        textAlign = if (end) TextAlign.End else TextAlign.Start, maxLines = lines, lineHeight = (size + 3).sp, overflow = TextOverflow.Ellipsis)

private fun noteColors(dark: Boolean, cta: Color): Pair<Color, Color> = cta.copy(alpha = 0.18f) to (if (dark) cta else Color(0xFF8A3A14))

/** Ventas por hora: el promedio por día de cada hora, la hora pico en naranja y el consejo en palabras. */
@Composable
fun HourCard(h: SuperReports.Hours, title: String, big: Boolean = false) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    AppCard(Modifier.fillMaxWidth().testTag("reporte-por-hora"), padding = PaddingValues(16.dp)) {
        CardTitle(title, "Promedio por día")
        Spacer(Modifier.height(12.dp))
        if (h.rows.isEmpty()) { Text("Sin ventas en este periodo.", color = ex.muted); return@AppCard }
        val bar = if (ex.isDark) MaterialTheme.colorScheme.primary else Color(0xFF358E80)
        val peakC = ex.cta.copy(alpha = if (ex.isDark) 1f else 0.85f)
        val muted = ex.muted
        val measurer = rememberTextMeasurer()
        val max = (h.rows.maxOf { it.avgAmount }).coerceAtLeast(1)
        Canvas(Modifier.fillMaxWidth().height(if (big) 260.dp else 220.dp)) {
            val n = h.rows.size
            val labelH = 18.dp.toPx()
            val base = size.height - labelH
            val slot = size.width / n
            val gap = (slot * 0.14f).coerceAtLeast(2f)
            val bw = (slot - gap).coerceAtMost(64.dp.toPx())
            val small = TextStyle(fontSize = 11.sp, color = muted)
            h.rows.forEachIndexed { i, r ->
                val x = slot * i + (slot - bw) / 2
                val hh = (base - 4.dp.toPx()) * r.avgAmount / max
                if (hh > 0) drawRoundRect(if (r.hour == h.peak?.hour) peakC else bar, Offset(x, base - hh), Size(bw, hh), CornerRadius(6.dp.toPx()))
                val t = measurer.measure(SuperReports.hourLabel(r.hour), small)
                drawText(t, topLeft = Offset(slot * i + slot / 2 - t.size.width / 2f, size.height - t.size.height))
            }
            drawLine(muted.copy(alpha = 0.35f), Offset(0f, base), Offset(size.width, base), 1f)
        }
        SuperReports.tip(h) { pesos(it, sym) }?.let { (head, rest) ->
            Spacer(Modifier.height(12.dp))
            val (bg, fg) = noteColors(ex.isDark, ex.cta)
            Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(keep(head)) }; append(keep(rest)) }, color = fg, fontSize = 14.sp, lineHeight = 19.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bg).padding(horizontal = 16.dp, vertical = 10.dp).testTag("reporte-hora-pico"))
        }
    }
}

private fun diffColor(r: SuperReports.CashierRow, ok: Color, danger: Color, muted: Color): Color = when {
    r.closings == 0 -> muted
    r.diffTimes == 0 -> ok
    r.diff < 0 -> danger
    r.diff > 0 -> ok
    else -> muted
}

/** Por cajero (en el Resumen): lo vendido, los clientes y lo que faltó o sobró en la caja. */
@Composable
fun CashierCard(rows: List<SuperReports.CashierRow>?, title: String, wide: Boolean, onMore: (() -> Unit)? = null) {
    val sym = LocalAppState.current.settings.currencySymbol
    val ex = AppTheme.extra
    val ok = MaterialTheme.colorScheme.primary
    AppCard(Modifier.fillMaxWidth().testTag("reporte-por-cajero"), padding = PaddingValues(16.dp)) {
        CardTitle(title)
        Spacer(Modifier.height(8.dp))
        val list = rows.orEmpty().filter { it.sales > 0 || it.closings > 0 }
        if (rows != null && list.isEmpty()) { Text("Sin ventas en este periodo.", color = ex.muted); return@AppCard }
        TableRow(head = true) {
            HeadCell("Cajero", 1.4f); HeadCell("Ventas", 1f); HeadCell("Clientes", 0.7f)
            if (wide) HeadCell("Faltó / sobró en caja", 1.3f)
        }
        list.forEach { r ->
            Divider()
            TableRow {
                Cell(r.name, 1.4f, bold = true); Cell(pesos(r.sold, sym), 1f); Cell(count(r.sales), 0.7f)
                if (wide) Cell(SuperReports.diffText(r) { pesos(it, sym) }, 1.3f, color = diffColor(r, ok, ex.danger, ex.muted))
            }
        }
        Divider()
        Text(if (wide) "También: anulaciones y devoluciones por cajero y ticket promedio." else "También: lo que faltó o sobró en caja, anulaciones, devoluciones y ticket promedio.",
            fontSize = 13.sp, color = ex.muted, lineHeight = 17.sp,
            modifier = Modifier.padding(top = 10.dp).let { m -> if (onMore != null) m.clip(RoundedCornerShape(8.dp)).clickable(onClick = onMore) else m })
        if (onMore != null) Text("Ver por cajero ›", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ok,
            modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onMore).padding(vertical = 2.dp))
    }
}

/** El nombre de una categoría (null = sin categoría). */
@Composable
private fun categoryNames(): (Long?) -> String {
    val cats by LocalAppState.current.repo.categories.collectAsState()
    val map = cats.associate { it.id to it.name }
    return { id -> id?.let { map[it] } ?: "Sin categoría" }
}

/** Por categoría: lo vendido con su barra, qué parte es ganancia y cuál deja poco o la que más deja. [full]: también la ganancia en pesos. */
@Composable
fun CategoryCard(rows: List<SuperReports.CategoryRow>?, title: String, wide: Boolean, full: Boolean) {
    val sym = LocalAppState.current.settings.currencySymbol
    val ex = AppTheme.extra
    val name = categoryNames()
    AppCard(Modifier.fillMaxWidth().testTag("reporte-por-categoria"), padding = PaddingValues(16.dp)) {
        CardTitle(title)
        Spacer(Modifier.height(8.dp))
        val list = rows.orEmpty()
        if (rows != null && list.isEmpty()) { Text("Sin ventas en este periodo.", color = ex.muted); return@AppCard }
        val max = (list.maxOfOrNull { it.sold } ?: 0).coerceAtLeast(1)
        TableRow(head = true) {
            HeadCell("Categoría", if (wide) 2.4f else 1.6f); HeadCell("Vendido", 1.1f)
            if (full) HeadCell("Ganancia", 1.1f)
            HeadCell(if (full) "%" else "Ganancia", 0.8f)
            if (wide) HeadCell("", 1.1f)
        }
        list.forEach { r ->
            Divider()
            TableRow {
                Column(Modifier.weight(if (wide) 2.4f else 1.6f).padding(end = 12.dp)) {
                    Text(name(r.categoryId), fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)) {
                        Box(Modifier.fillMaxWidth(r.sold.toFloat() / max).height(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                    }
                    if (!wide && SuperReports.categoryNote(r).isNotEmpty()) Text(SuperReports.categoryNote(r), fontSize = 12.sp, color = if (r.low) ex.danger else ex.muted)
                }
                Cell(pesos(r.sold, sym), 1.1f)
                if (full) Cell(pesos(r.profit, sym), 1.1f)
                Cell("${r.pct} %", 0.8f, color = if (r.low) ex.danger else null)
                if (wide) Cell(SuperReports.categoryNote(r), 1.1f, color = ex.muted, size = 13.5f)
            }
        }
        Divider()
    }
}

// ---------------- Las otras pestañas ----------------

/** El cuerpo de una pestaña: se desliza, con el mismo ancho que el Resumen. */
@Composable
fun ColumnScope.SuperTabBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 1200.dp).align(Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
    )
}

/** Por hora: la gráfica grande y la tabla de cada hora. */
@Composable
fun HoursTab(h: SuperReports.Hours, range: Int, wide: Boolean) {
    val sym = LocalAppState.current.settings.currencySymbol
    HourCard(h, "Ventas por hora · ${periodWords(range)}", big = true)
    if (h.rows.isEmpty()) return
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        CardTitle("Cada hora", if (h.days == 1) "1 día con ventas" else "${h.days} días con ventas")
        Spacer(Modifier.height(6.dp))
        TableRow(head = true) {
            HeadCell("Hora", 1.4f); HeadCell("Promedio por día", 1.1f); HeadCell("Clientes por día", 1f)
            if (wide) { HeadCell("Vendido en el periodo", 1.1f); HeadCell("Clientes en el periodo", 1f) }
        }
        h.rows.forEach { r ->
            Divider()
            val peak = r.hour == h.peak?.hour
            TableRow {
                Cell(keep(SuperReports.hourRange(r.hour, r.hour + 1)), 1.4f, bold = peak, color = if (peak) AppTheme.extra.cta else null)
                Cell(if (r.clients > 0) pesos(r.avgAmount, sym) else "—", 1.1f, bold = peak)
                Cell(if (r.clients > 0) r.avgClients.fmtQty1() else "—", 1f)
                if (wide) { Cell(pesos(r.amount, sym), 1.1f); Cell(count(r.clients), 1f) }
            }
        }
    }
}

private fun Double.fmtQty1(): String = if (this >= 10) Math.round(this).toString() else String.format(java.util.Locale.US, "%.1f", this).removeSuffix(".0")

/** Por cajero: lo vendido, los clientes, el ticket promedio, las anuladas, las devoluciones y lo que faltó o sobró en la caja. */
@Composable
fun CashiersTab(rows: List<SuperReports.CashierRow>?, range: Int, wide: Boolean) {
    val sym = LocalAppState.current.settings.currencySymbol
    val ex = AppTheme.extra
    val ok = MaterialTheme.colorScheme.primary
    val list = rows.orEmpty()
    AppCard(Modifier.fillMaxWidth().testTag("reporte-cajeros"), padding = PaddingValues(16.dp)) {
        CardTitle("Por cajero · ${periodWords(range)}")
        Spacer(Modifier.height(8.dp))
        if (rows != null && list.isEmpty()) { Text("Sin ventas en este periodo.", color = ex.muted); return@AppCard }
        if (wide) {
            TableRow(head = true) {
                HeadCell("Cajero", 1.3f); HeadCell("Vendido", 1.1f); HeadCell("Clientes", 0.8f); HeadCell("Ticket promedio", 1f)
                HeadCell("Anuladas", 0.8f); HeadCell("Devoluciones", 1.1f); HeadCell("Faltó / sobró en caja", 1.4f)
            }
            list.forEach { r ->
                Divider()
                TableRow {
                    Cell(r.name, 1.3f, bold = true); Cell(pesos(r.sold, sym), 1.1f); Cell(count(r.sales), 0.8f); Cell(pesos(r.avgTicket, sym), 1f)
                    Cell(if (r.voids > 0) "${r.voids}" else "—", 0.8f, color = if (r.voids > 0) ex.danger else ex.muted)
                    Cell(if (r.returns > 0) "${r.returns} · ${pesos(r.returned, sym)}" else "—", 1.1f, color = if (r.returns > 0) ex.danger else ex.muted)
                    Cell(SuperReports.diffText(r) { pesos(it, sym) }, 1.4f, color = diffColor(r, ok, ex.danger, ex.muted))
                }
            }
        } else list.forEach { r ->
            Divider()
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row { Text(r.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp); Text(pesos(r.sold, sym), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                Text("${r.sales} ${if (r.sales == 1) "cliente" else "clientes"} · ticket promedio ${pesos(r.avgTicket, sym)}", fontSize = 13.sp, color = ex.muted)
                Text("Caja: " + SuperReports.diffText(r) { pesos(it, sym) }, fontSize = 13.sp, color = diffColor(r, ok, ex.danger, ex.muted))
                if (r.voids > 0 || r.returns > 0) Text(listOfNotNull(r.voids.takeIf { it > 0 }?.let { "$it ${if (it == 1) "anulada" else "anuladas"}" },
                    r.returns.takeIf { it > 0 }?.let { "$it ${if (it == 1) "devolución" else "devoluciones"} (${pesos(r.returned, sym)})" }).joinToString(" · "), fontSize = 13.sp, color = ex.danger)
            }
        }
        Divider()
        Text("\"Faltó / sobró\" sale de las cajas que cerró cada quien en el periodo. Las anuladas no cuentan en lo vendido.", fontSize = 12.5.sp, color = ex.muted,
            lineHeight = 16.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

/** Por categoría: la tabla completa (con la ganancia en pesos). */
@Composable
fun CategoriesTab(rows: List<SuperReports.CategoryRow>?, range: Int, wide: Boolean) {
    CategoryCard(rows, "Por categoría · ${periodWords(range)}", wide, full = true)
    Text("La ganancia es lo vendido menos el ${LocalAppState.current.settings.taxName} y el costo. \"Deja poco\": menos del ${SuperReports.LOW_PCT} % de lo vendido.",
        fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
}

/**
 * No se mueven: los productos con existencia que no se han vendido en 30, 60 o 90 días, con el dinero parado a costo.
 * Se eligen con la casilla para "Poner descuento a los seleccionados" o "No volver a pedir" (se quitan del pedido sugerido).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StaleTab(data: SuperData, wide: Boolean, onChanged: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    var days by remember { mutableIntStateOf(ReportsPreview.staleDays) }
    val list = remember(data.stock, days) { data.stale(days) }
    val selected = remember(days) { mutableStateListOf<Long>() }
    var discount by remember { mutableStateOf(false) }
    val products by app.repo.products.collectAsState()
    fun need(): Boolean = if (selected.isEmpty()) { app.toast("Primero elige los productos: toca la casilla de cada uno"); false } else true
    AppCard(Modifier.fillMaxWidth().testTag("reporte-no-se-mueven"), padding = PaddingValues(16.dp)) {
        val chips: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SuperReports.STALE_DAYS.forEach { d ->
                    val on = d == days
                    Box(
                        Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .clickable { days = d }.padding(horizontal = 16.dp, vertical = 7.dp).testTag("dias-$d"),
                    ) { Text("$d días", fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                }
            }
        }
        if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Productos que no se mueven", Modifier.weight(1f).padding(end = 8.dp), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 21.sp)
            chips()
        } else {
            Text("Productos que no se mueven", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(8.dp))
            chips()
        }
        Spacer(Modifier.height(8.dp))
        if (data.stock == null) return@AppCard
        if (list.isEmpty()) {
            Text("Todos los productos con existencia se han vendido en los últimos $days días. 👍", color = ex.muted, modifier = Modifier.padding(vertical = 12.dp))
            return@AppCard
        }
        val allOn = list.all { it.item.productId in selected }
        TableRow(head = true) {
            Checkbox(allOn, { on -> selected.clear(); if (on) selected.addAll(list.map { it.item.productId }) }, Modifier.testTag("elegir-todos"))
            HeadCell("Producto", if (wide) 2.6f else 1.6f); HeadCell("Hay", 0.6f); HeadCell("Última venta", if (wide) 1.1f else 0.9f)
            if (wide) HeadCell("Dinero parado (a costo)", 1.1f)
        }
        val shown = list.take(300)
        shown.forEach { st ->
            val id = st.item.productId
            val on = id in selected
            Divider()
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent)
                    .clickable { if (on) selected.remove(id) else selected.add(id) }.padding(vertical = 4.dp).testTag("parado-$id"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(on, { if (it) selected.add(id) else selected.remove(id) })
                Column(Modifier.weight(if (wide) 2.6f else 1.6f).padding(end = 6.dp)) {
                    Text(st.item.name, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 2, lineHeight = 18.sp, overflow = TextOverflow.Ellipsis)
                    if (!wide) Text(pesos(st.tied, sym) + " parados", fontSize = 12.5.sp, color = ex.warn, fontWeight = FontWeight.Bold)
                    if (st.item.noReorder) Pill("No se vuelve a pedir", ex.muted, MaterialTheme.colorScheme.surfaceContainer, Modifier.padding(top = 3.dp))
                }
                Cell(st.item.stock.fmtQty(), 0.6f)
                Cell(SuperReports.lastSaleText(st), if (wide) 1.1f else 0.9f, color = ex.muted, size = 13.5f, lines = 4)
                if (wide) Cell(pesos(st.tied, sym), 1.1f, bold = true)
            }
        }
        Divider()
        if (list.size > shown.size) Text("y ${list.size - shown.size} más (salen todos en el Excel)", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        val tied = list.sumOf { it.tied }
        Text(buildAnnotatedString {
            append("💡 " + SuperReports.staleCount(list, days))
            withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(pesos(tied, sym)) }
            append(" parados. Ponles un descuento para sacarlos, o no los vuelvas a pedir (se quitan del pedido sugerido).")
        }, color = if (ex.isDark) ex.warn else Color(0xFF6B4500), fontSize = 14.sp, lineHeight = 19.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.warnSoft).padding(horizontal = 16.dp, vertical = 10.dp).testTag("parado-aviso"))
        Spacer(Modifier.height(12.dp))
        val chosen = list.filter { it.item.productId in selected }
        val undo = chosen.isNotEmpty() && chosen.all { it.item.noReorder }
        val canEdit = app.can(Permission.CATALOG_EDIT)
        val canOrder = app.can(Permission.PURCHASES) || canEdit
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (canOrder) OutlinedButton(onClick = {
                if (need()) scope.launch {
                    val ids = chosen.map { it.item.productId }
                    runCatching { app.repo.setProductsNoReorder(ids, !undo) }
                        .onSuccess { n ->
                            val p = if (n == 1) "1 producto" else "$n productos"
                            app.toast(if (undo) "$p se vuelven a pedir" else "$p no se vuelven a pedir: ya no salen en el pedido sugerido")
                            selected.clear(); onChanged()
                        }
                        .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            }, shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 48.dp).testTag("no-volver-a-pedir")) {
                Text(if (undo) "Volver a pedir" else "No volver a pedir", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            if (canEdit) Button(onClick = { if (need()) discount = true }, shape = RoundedCornerShape(12.dp),
                modifier = Modifier.heightIn(min = 48.dp).let { if (wide) it else it.fillMaxWidth() }.testTag("descuento-seleccionados")) {
                Text("🏷️ Poner descuento a los seleccionados", fontWeight = FontWeight.Bold, fontSize = if (wide) 15.sp else 14.sp, textAlign = TextAlign.Center)
            }
        }
        if (discount) {
            val picked = products.filter { it.id in selected.toSet() }
            BulkDiscountDialog(picked, null, onDismiss = { discount = false }, subtitle = "productos que no se mueven ($days días)") { pct, until ->
                discount = false
                scope.launch {
                    runCatching { app.repo.setProductsDiscount(picked.map { it.id }, pct, until) }
                        .onSuccess { r ->
                            val n = if (r.done == 1) "1 producto" else "${r.done} productos"
                            app.toast((if (pct > 0) "Descuento de $pct % puesto a $n" else "Descuento quitado a $n") +
                                (if (r.skipped.isNotEmpty()) ". No se le puso a ${r.skipped.joinToString(", ")} (debajo del costo)" else ""))
                            selected.clear(); onChanged()
                        }
                        .onFailure { app.toast(it.message ?: "No se pudo poner el descuento") }
                }
            }
        }
    }
}

// ---------------- Excel ----------------

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** "⬇ Excel": guarda la pestaña que se ve (en el Resumen, todas juntas en hojas). */
fun AppState.exportSuperReport(
    files: FileExchange, tab: Int, range: Int, k: SuperReports.Kpis, more: List<Pair<String, Long>>, hours: SuperReports.Hours, data: SuperData,
    categoryName: (Long?) -> String, staleDays: Int = ReportsPreview.staleDays,
) {
    val sym = settingsNow.currencySymbol
    val money: (Long) -> String = { pesos(it, sym) }
    val p = periodWords(range)
    val sheets = when (tab) {
        ReportTab.HOURS -> listOf(SuperReports.hourSheet(hours))
        ReportTab.CASHIERS -> listOf(SuperReports.cashierSheet(data.cashiers.orEmpty(), money))
        ReportTab.CATEGORIES -> listOf(SuperReports.categorySheet(data.categories.orEmpty(), categoryName))
        ReportTab.STALE -> listOf(SuperReports.staleSheet(data.stale(staleDays), staleDays))
        else -> listOf(SuperReports.summarySheet(k, p, more), SuperReports.hourSheet(hours), SuperReports.cashierSheet(data.cashiers.orEmpty(), money),
            SuperReports.categorySheet(data.categories.orEmpty(), categoryName))
    }
    val name = (if (tab == ReportTab.STALE) "No se mueven $staleDays días" else "Reportes ${ReportTab.names[tab].lowercase()} · $p") +
        " ${Time.date(Time.now()).replace("/", "-")}.xlsx"
    runCatching {
        val bytes = Sheets.writeXlsx(sheets, numeric = SuperReports.NUMERIC, widths = listOf(34, 16, 14, 16, 14, 14, 14, 18, 12, 22))
        files.saveAs(name, XLSX_MIME, { it.write(bytes) }) { ok -> if (ok) toast("Excel guardado") }
    }.onFailure { toast(it.message ?: "No se pudo guardar el Excel") }
}

/** Para el Excel desde Reportes: el nombre de cada categoría. */
@Composable
fun rememberCategoryNames(): (Long?) -> String = categoryNames()

/**
 * En el pedido sugerido: "3 productos con “No volver a pedir” no salen aquí · Ver", y en la ventana, "Volver a pedir" a cada
 * uno (se marcan en Reportes → No se mueven).
 */
@Composable
fun NoReorderNote(onChanged: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val list = products.filter { it.noReorder == 1L }
    var open by remember { mutableStateOf(false) }
    if (list.isEmpty()) return
    val n = list.size
    Text(buildAnnotatedString {
        append("$n ${if (n == 1) "producto" else "productos"} con “No volver a pedir” no ${if (n == 1) "sale" else "salen"} aquí · ")
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) { append("Ver") }
    }, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = true }.padding(vertical = 4.dp).testTag("no-pedir-nota"))
    if (open) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { open = false },
        title = { Text("No se vuelven a pedir", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Se siguen vendiendo, pero no salen en el pedido sugerido. Se marcan en Reportes → No se mueven.", fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
                list.forEach { p ->
                    Divider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name + if (p.variantName.isNotBlank()) " · ${p.variantName}" else "", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        androidx.compose.material3.TextButton(onClick = {
                            scope.launch {
                                runCatching { app.repo.setProductsNoReorder(listOf(p.id), false) }
                                    .onSuccess { app.toast("${p.name} vuelve al pedido sugerido"); onChanged() }
                                    .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                            }
                        }) { Text("Volver a pedir", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterButton(onClick = { open = false }, shape = RoundedCornerShape(12.dp)) { Text("Listo", fontWeight = FontWeight.Bold) } },
    )
}
