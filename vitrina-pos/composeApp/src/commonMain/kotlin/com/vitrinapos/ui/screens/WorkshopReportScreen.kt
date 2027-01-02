package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.HomeStats
import com.vitrinapos.data.Money
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkshopReport
import com.vitrinapos.data.fmtQty
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Reporte del taller =================

/**
 * Reporte del taller (maqueta aprobada maq-taller-clientes): arriba la ganancia del mes (con la comparación con el mes
 * anterior y su línea), los equipos entregados, lo cobrado y las piezas usadas; la tabla de los equipos con buscador y
 * filtros; a la derecha de dónde sale la ganancia, los equipos por marca y las piezas. La ganancia y los costos solo los ve
 * quien tiene permiso de ver costos.
 */
@Composable
fun WorkshopReportScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val seeCost = canSeeCosts()
    var month by remember { mutableLongStateOf(WorkshopReport.month(Time.now()).first) }
    val lines by app.repo.repairLines.collectAsState()
    val repairs by app.repo.repairs.collectAsState()
    val report by produceState<Pair<WorkshopReport, WorkshopReport>?>(null, month, lines, repairs) {
        value = app.repo.workshopReport(month) to app.repo.workshopReport(WorkshopReport.shift(month, -1))
    }
    var filter by remember { mutableStateOf(if (WorkshopPreview.onlyNotes) WorkshopReport.Filter.NOTE else WorkshopReport.Filter.ALL) }
    var query by remember { mutableStateOf("") }
    var showAll by remember(month) { mutableStateOf(false) }
    val files = rememberFileExchange()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val monthName = WorkshopReport.monthName(month)
    val prevName = WorkshopReport.monthName(WorkshopReport.shift(month, -1)).substringBefore(' ').lowercase()
    val isCurrent = month >= WorkshopReport.month(Time.now()).first

    fun excel(rep: WorkshopReport) {
        val head = buildList { add("Orden"); add("Equipo"); add("Cliente"); add("Entregado"); add("Cobrado"); add("Abono antes"); if (seeCost) { add("Piezas"); add("Ganancia") }; add("Nota") }
        val data = rep.orders.map { o ->
            buildList { add(o.code); add(o.device); add(o.client); add(Time.date(o.deliveredAt)); add(Money.plain(o.charged)); add(Money.plain(o.deposit))
                if (seeCost) { add(Money.plain(o.partsCost)); add(Money.plain(o.profit)) }; add(o.note) }
        }
        val parts = listOf(listOf("Pieza", "Cantidad") + if (seeCost) listOf("Costo") else emptyList()) +
            rep.parts.map { p -> listOf(p.name, p.qty.fmtQty()) + if (seeCost) listOf(Money.plain(p.cost)) else emptyList() }
        files.saveAs("Reporte del taller $monthName.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Equipos entregados" to listOf(head) + data, "Piezas usadas" to parts))) }) { ok -> if (ok) app.toast("Reporte exportado") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val pair = report
        val rep = pair?.first
        val monthBox: @Composable (Modifier) -> Unit = { m ->
            Surface(m.height(46.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { month = WorkshopReport.shift(month, -1) }, modifier = Modifier.testTag("mes-anterior")) { Icon(Icons.Rounded.ChevronLeft, "Mes anterior") }
                    Text(monthName, Modifier.weight(1f, fill = !wide).padding(horizontal = if (wide) 10.dp else 0.dp), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textAlign = TextAlign.Center, maxLines = 1)
                    IconButton(onClick = { month = WorkshopReport.shift(month, 1) }, enabled = !isCurrent, modifier = Modifier.testTag("mes-siguiente")) { Icon(Icons.Rounded.ChevronRight, "Mes siguiente") }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Reporte del taller", subtitle = "Equipos entregados, piezas usadas y ganancia", onBack = { app.back() }) {
                if (wide) { monthBox(Modifier); Spacer(Modifier.width(8.dp)) }
                if (rep != null) {
                    if (wide) {
                        HeaderPill(Icons.Rounded.GridOn, "Excel", "reporte-excel") { excel(rep) }
                        Spacer(Modifier.width(8.dp))
                        HeaderPill(Icons.Rounded.Print, "Imprimir", "reporte-imprimir") {
                            scope.launch { runCatching { app.openPdf(app.workshopReportPdf(rep, monthName, seeCost), "Reporte del taller $monthName") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                        }
                    } else {
                        SquareIconButton(Icons.Rounded.GridOn, "Exportar a Excel") { excel(rep) }
                        SquareIconButton(Icons.Rounded.Print, "Imprimir") {
                            scope.launch { runCatching { app.openPdf(app.workshopReportPdf(rep, monthName, seeCost), "Reporte del taller $monthName") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                        }
                    }
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 1600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!wide) monthBox(Modifier.fillMaxWidth())
                    if (rep == null) return@Column
                    val prev = pair.second
                    ReportKpis(rep, prev, month, prevName, seeCost, sym, wide)
                    val table: @Composable () -> Unit = {
                        DeliveredCard(rep, filter, { filter = it }, query, { query = it }, showAll, { showAll = true }, seeCost, sym, wide)
                    }
                    val side: @Composable () -> Unit = {
                        if (seeCost) WhereProfitCard(rep, sym, app.settings.taxName)
                        BrandCard(rep)
                        PartsCard(rep, seeCost, sym)
                    }
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(2f)) { table() }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { side() }
                    } else { table(); side() }
                    if (!seeCost) Text("La ganancia solo la ve quien tiene permiso de ver costos.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    Text("Las piezas cuentan el mes en que salieron del inventario para una orden. Las que volvieron al inventario no cuentan; las dañadas están en Mermas.",
                        fontSize = 12.sp, color = AppTheme.extra.muted)
                }
            }
        }
    }
}

@Composable
private fun HeaderPill(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
        modifier = Modifier.height(46.dp).testTag(tag)) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = AppTheme.extra.ok)
            Spacer(Modifier.width(6.dp))
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
        }
    }
}

/** Las 4 de arriba: la verde (ganancia, o lo cobrado sin permiso de ver costos), entregados, cobrado y piezas. */
@Composable
private fun ReportKpis(rep: WorkshopReport, prev: WorkshopReport, month: Long, prevName: String, seeCost: Boolean, sym: String, wide: Boolean) {
    val dark = AppTheme.extra.isDark
    val greenBg = if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF)
    val orangeBg = if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7)
    val heroValue = if (seeCost) rep.profit else rep.charged
    val heroPrev = if (seeCost) prev.profit else prev.charged
    val pct = if (heroValue == 0L && heroPrev == 0L) null else HomeStats.pct(heroValue, heroPrev)
    val hero: @Composable (Modifier) -> Unit = { m ->
        HeroSales(heroValue, pct, if (seeCost) rep.dailyProfit(month) else emptyList(), sym, m, null,
            label = if (seeCost) "Ganancia del taller" else "Cobrado en el taller", tag = "reporte-ganancia",
            deltaText = { "${if (it >= 0) "▲" else "▼"} ${kotlin.math.abs(it)} % vs. $prevName" }, compactChart = true)
    }
    val cards = buildList<@Composable (Modifier) -> Unit> {
        add { m ->
            val diff = rep.delivered - prev.delivered
            KpiCard(Icons.Rounded.PhoneAndroid, HomeColors.blueBg(), if (wide) "Equipos entregados" else "Entregados", rep.delivered.toString(), {
                if (prev.delivered == 0 && rep.delivered == 0) Text("Ninguno todavía", color = AppTheme.extra.muted, fontSize = 12.5.sp)
                else Text(androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(color = if (diff >= 0) AppTheme.extra.ok else AppTheme.extra.danger, fontWeight = FontWeight.ExtraBold)) {
                        append(if (diff >= 0) "▲ $diff" else "▼ ${-diff}")
                    }
                    append(if (diff >= 0) " más que $prevName" else " menos que $prevName")
                }, color = AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }, m)
        }
        if (seeCost) add { m ->
            KpiCard(Icons.Rounded.Payments, greenBg, "Cobrado", Money.whole(rep.charged, sym), {
                if (rep.delivered > 0) Text(androidx.compose.ui.text.buildAnnotatedString {
                    append("Promedio ")
                    withStyle(androidx.compose.ui.text.SpanStyle(color = AppTheme.extra.ok, fontWeight = FontWeight.ExtraBold)) { append(Money.whole(rep.average, sym)) }
                    append(" por equipo")
                }, color = AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                else Text("Nada cobrado todavía", color = AppTheme.extra.muted, fontSize = 12.5.sp)
            }, m)
        }
        add { m ->
            KpiCard(Icons.Rounded.Build, orangeBg, "Piezas usadas", if (seeCost) Money.whole(rep.partsCost, sym) else rep.partsQty.fmtQty(), {
                Text(when { rep.parts.isEmpty() -> "Ninguna del inventario"; rep.partsQty == 1.0 -> "1 pieza del inventario"; else -> "${rep.partsQty.fmtQty()} piezas del inventario" },
                    color = AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }, m)
        }
    }
    if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        hero(Modifier.weight(1.5f).fillMaxHeight())
        cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
    } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        hero(Modifier.fillMaxWidth().height(128.dp))
        cards.chunked(2).forEach { two ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { two.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
        }
    }
}

private fun isTablet(device: String) = device.lowercase().let { d -> listOf("tab", "ipad", "tablet", "pad ").any { it in "$d " } }

@Composable
private fun DeviceIcon(device: String) {
    val tablet = isTablet(device)
    androidx.compose.foundation.layout.Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(if (tablet) HomeColors.purple.copy(alpha = 0.14f) else HomeColors.blueBg()),
        contentAlignment = Alignment.Center) {
        Icon(if (tablet) Icons.Rounded.TabletAndroid else Icons.Rounded.PhoneAndroid, null, Modifier.size(20.dp), tint = if (tablet) HomeColors.purple else HomeColors.blueFg())
    }
}

@Composable
private fun NoteBand(note: String) {
    val (bg, _, label) = noteColors()
    Row(Modifier.padding(top = 5.dp).clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.EditNote, null, tint = label, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(note, fontSize = 12.5.sp, color = label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
    }
}

private fun profitText(p: Long, sym: String) = (if (p >= 0) "+" else "−") + Money.whole(kotlin.math.abs(p), sym)

/** Los equipos entregados: buscador, filtros y la tabla (computadora) o la lista (celular). */
@Composable
private fun DeliveredCard(
    rep: WorkshopReport, filter: WorkshopReport.Filter, onFilter: (WorkshopReport.Filter) -> Unit, query: String, onQuery: (String) -> Unit,
    showAll: Boolean, onShowAll: () -> Unit, seeCost: Boolean, sym: String, wide: Boolean,
) {
    val app = LocalAppState.current
    val codeFg = HomeColors.blueFg()
    val codeBg = HomeColors.blueBg()
    HomeCard("Equipos entregados · ${rep.delivered}", Modifier.fillMaxWidth().testTag("reporte-entregados"),
        extra = { if (wide && rep.delivered > 0) { Spacer(Modifier.weight(1f)); Text("Toca uno para ver la orden", color = AppTheme.extra.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) } }) {
        val notes = rep.orders.count { it.hasNote }
        val noProfit = rep.orders.count { it.profit <= 0 }
        val chips: @Composable () -> Unit = {
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoardChip("Todos", null, filter == WorkshopReport.Filter.ALL, "filtro-todos") { onFilter(WorkshopReport.Filter.ALL) }
                BoardChip("📝 Con nota", notes, filter == WorkshopReport.Filter.NOTE, "solo-con-nota") { onFilter(if (filter == WorkshopReport.Filter.NOTE) WorkshopReport.Filter.ALL else WorkshopReport.Filter.NOTE) }
                if (seeCost && (wide || noProfit > 0)) BoardChip("Sin ganancia", noProfit, filter == WorkshopReport.Filter.NO_PROFIT, "sin-ganancia") {
                    onFilter(if (filter == WorkshopReport.Filter.NO_PROFIT) WorkshopReport.Filter.ALL else WorkshopReport.Filter.NO_PROFIT)
                }
            }
        }
        if (rep.delivered > 0) {
            if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                SearchBox(query, onQuery, "Buscar cliente, equipo u orden", Modifier.weight(1f))
                Spacer(Modifier.width(10.dp)); chips()
            } else { SearchBox(query, onQuery, "Buscar cliente, equipo u orden", Modifier.fillMaxWidth()); Spacer(Modifier.height(8.dp)); chips() }
            Spacer(Modifier.height(8.dp))
        }
        val shown = rep.filtered(filter, query)
        if (shown.isEmpty()) Text(
            when { rep.delivered == 0 -> "Este mes no se entregaron equipos."; filter == WorkshopReport.Filter.NOTE && query.isBlank() -> "Ningún equipo entregado este mes tiene nota."
                filter == WorkshopReport.Filter.NO_PROFIT && query.isBlank() -> "Todos los equipos dejaron ganancia."; else -> "No hay equipos con \"${query.trim()}\"." },
            color = AppTheme.extra.muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 10.dp))
        val limit = if (wide) 10 else 5
        val list = if (showAll || query.isNotBlank()) shown else shown.take(limit)
        if (wide && list.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                BoardHead("Orden", 1.2f); BoardHead("Equipo", 2.8f); BoardHead("Cliente", 1.5f); BoardHead("Cobrado", 1.1f, end = true)
                if (seeCost) { BoardHead("Piezas", 1f, end = true); BoardHead("Ganancia", 1.2f, end = true) }
            }
            Divider()
        }
        list.forEachIndexed { i, o ->
            if (i > 0) Divider()
            if (wide) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.open(Screen.RepairDetail(o.id)) }.padding(horizontal = 10.dp, vertical = 10.dp).testTag("reporte-orden"),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1.2f)) { SoftTag(o.code, codeFg, codeBg) }
                Row(Modifier.weight(2.8f), verticalAlignment = Alignment.CenterVertically) {
                    DeviceIcon(o.device); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(o.device, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Entregado ${shortDayMonth(o.deliveredAt)}", fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
                        if (o.hasNote) NoteBand(o.note)
                    }
                }
                Text(o.client, Modifier.weight(1.5f).padding(start = 8.dp), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Column(Modifier.weight(1.1f), horizontalAlignment = Alignment.End) {
                    Text(Money.whole(o.charged, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1)
                    if (o.deposit in 1 until o.charged) Text("${Money.whole(o.deposit, "")} + ${Money.whole(o.charged - o.deposit, "")}", fontSize = 11.5.sp, color = AppTheme.extra.muted)
                }
                if (seeCost) {
                    Text(if (o.partsCost > 0) Money.whole(o.partsCost, sym) else "—", Modifier.weight(1f).padding(end = 4.dp), textAlign = TextAlign.End, color = AppTheme.extra.muted, fontSize = 14.sp)
                    Text(profitText(o.profit, sym), Modifier.weight(1.2f).padding(start = 12.dp), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp,
                        color = if (o.profit > 0) AppTheme.extra.ok else AppTheme.extra.danger, maxLines = 1)
                }
            } else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.open(Screen.RepairDetail(o.id)) }.padding(vertical = 10.dp).testTag("reporte-orden")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SoftTag(o.code, codeFg, codeBg); Spacer(Modifier.weight(1f))
                    if (seeCost) Text(profitText(o.profit, sym), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = if (o.profit > 0) AppTheme.extra.ok else AppTheme.extra.danger)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DeviceIcon(o.device); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(o.device, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${o.client} · ${o.chargedText(sym)} · ${shortDayMonth(o.deliveredAt)}", fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (o.hasNote) NoteBand(o.note)
            }
        }
        if (!showAll && query.isBlank() && shown.size > limit) {
            Divider()
            Text("Ver los ${shown.size} ›", Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onShowAll).padding(vertical = 12.dp).testTag("ver-todos"),
                textAlign = TextAlign.Center, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, fontSize = 14.sp)
        }
    }
}

private val shortMonths = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

/** "28 dic". */
internal fun shortDayMonth(ms: Long): String = Time.local(ms).date.let { "${it.dayOfMonth} ${shortMonths[it.monthNumber - 1]}" }

/** De dónde sale la ganancia: lo cobrado, menos el ITBIS y las piezas, con su barra. */
@Composable
private fun WhereProfitCard(rep: WorkshopReport, sym: String, taxName: String) {
    val yellow = HomeColors.yellow
    val orange = Color(0xFFE4572E)
    HomeCard("De dónde sale la ganancia", Modifier.fillMaxWidth().testTag("reporte-ganancia-taller")) {
        if (rep.charged > 0) {
            val total = rep.charged.toFloat()
            Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(9.dp))) {
                val parts = listOf(rep.profit.coerceAtLeast(0) to AppTheme.extra.ok, rep.tax to yellow, rep.cost to orange).filter { it.first > 0 }
                parts.forEach { (v, c) -> androidx.compose.foundation.layout.Box(Modifier.weight(v / total).fillMaxHeight().background(c)) }
            }
            Spacer(Modifier.height(10.dp))
        }
        WfRow("Cobrado (con el abono)", Money.format(rep.charged, sym))
        WfRow("− $taxName de lo cobrado", Money.format(rep.tax, sym), if (rep.tax > 0) Color(0xFFB07A00) else AppTheme.extra.muted)
        WfRow("− Piezas y servicios", Money.format(rep.cost, sym), if (rep.cost > 0) orange else AppTheme.extra.muted)
        Divider()
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ganancia", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            com.vitrinapos.ui.components.FitText(Money.format(rep.profit, sym), 26.sp, fontWeight = FontWeight.Black, minSize = 16.sp,
                color = if (rep.profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger)
        }
        if (rep.charged > 0) Row(Modifier.padding(top = 6.dp)) {
            Text("Te quedas con ", color = AppTheme.extra.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("${rep.keepPct} %", color = AppTheme.extra.ok, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            Text(" de lo cobrado", color = AppTheme.extra.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun WfRow(label: String, value: String, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (color == Color.Unspecified) Color.Unspecified else AppTheme.extra.muted)
        Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = color)
    }
}

/** Los equipos por marca. */
@Composable
private fun BrandCard(rep: WorkshopReport) {
    val brands = rep.byBrand()
    if (brands.isEmpty()) return
    HomeCard("Por marca", Modifier.fillMaxWidth().testTag("reporte-marcas")) {
        val mx = brands.maxOf { it.second }.coerceAtLeast(1)
        brands.forEachIndexed { i, (name, n) ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.width(96.dp), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                MeterBar(n.toFloat() / mx, Modifier.weight(1f))
                Text(n.toString(), Modifier.width(32.dp), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            }
        }
    }
}

/** Las piezas del inventario usadas en el mes. */
@Composable
private fun PartsCard(rep: WorkshopReport, seeCost: Boolean, sym: String) {
    HomeCard("Piezas usadas", Modifier.fillMaxWidth().testTag("reporte-piezas")) {
        if (rep.parts.isEmpty()) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (AppTheme.extra.isDark) Color(0xFF262B29) else Color(0xFFF3F5F4)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Build, null, tint = AppTheme.extra.muted, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
            Text("Este mes no se usaron piezas del inventario en el taller.", color = AppTheme.extra.muted, fontSize = 13.5.sp)
        }
        rep.parts.forEachIndexed { i, p ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    if (seeCost) Text("costo ${Money.format(p.cost, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text(p.qty.fmtQty(), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            }
        }
    }
}

/** El reporte del taller para imprimir (A4): el resumen y la lista de los equipos. */
suspend fun AppState.workshopReportPdf(rep: WorkshopReport, monthName: String, seeCost: Boolean): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    return withContext(platform.io) {
        val f = java.io.File(repo.docsDir, com.vitrinapos.ui.components.safeFileName("Reporte del taller $monthName") + ".pdf")
        platform.writePdf(f) { p ->
            val w = p.pageWidth
            val left = 40f
            val right = w - 40f
            var y = 60f
            p.text(left, y, s.businessName, 15f, bold = true); y += 18f
            p.text(left, y, "Reporte del taller · $monthName", 12.5f, bold = true); y += 15f
            p.text(left, y, "Impreso el ${Time.longDate(Time.now())}", 9.5f, color = 0xFF55605C); y += 24f
            fun kv(a: String, b: String, bold: Boolean = false) {
                p.text(left, y, a, 10.5f, bold = bold); p.text(right, y, b, 10.5f, bold = bold, align = PdfCanvas.TextAlign.Right); y += 7f
                p.line(left, y, right, y, 0xFFDDE3E0, 0.6f); y += 13f
            }
            kv("Equipos entregados", rep.delivered.toString())
            kv("Cobrado (con el abono)", Money.format(rep.charged, sym))
            if (seeCost) {
                kv("${s.taxName} de lo cobrado", "−" + Money.format(rep.tax, sym))
                kv("Piezas y servicios", "−" + Money.format(rep.cost, sym))
                kv("Ganancia del taller", Money.format(rep.profit, sym), bold = true)
            }
            y += 12f
            val cols = if (seeCost) listOf(left, left + 62f, left + 250f, right - 120f, right) else listOf(left, left + 62f, left + 290f, right)
            fun head() {
                p.text(cols[0], y, "Orden", 9f, bold = true, color = 0xFF55605C); p.text(cols[1], y, "Equipo", 9f, bold = true, color = 0xFF55605C)
                p.text(cols[2], y, "Cliente", 9f, bold = true, color = 0xFF55605C)
                if (seeCost) { p.text(cols[3], y, "Cobrado", 9f, bold = true, color = 0xFF55605C, align = PdfCanvas.TextAlign.Right); p.text(cols[4], y, "Ganancia", 9f, bold = true, color = 0xFF55605C, align = PdfCanvas.TextAlign.Right) }
                else p.text(cols[3], y, "Cobrado", 9f, bold = true, color = 0xFF55605C, align = PdfCanvas.TextAlign.Right)
                y += 6f; p.line(left, y, right, y, 0xFF1B2421, 0.8f); y += 13f
            }
            fun cut(t: String, max: Float, size: Float): String { var x = t; while (x.length > 3 && p.textWidth(x, size) > max) x = x.dropLast(2); return if (x == t) t else x.trimEnd() + "…" }
            head()
            rep.orders.forEach { o ->
                if (y > p.pageHeight - 60f) { p.newPage(); y = 60f; head() }
                p.text(cols[0], y, o.code, 9.5f, bold = true)
                p.text(cols[1], y, cut(o.device, cols[2] - cols[1] - 8f, 9.5f), 9.5f)
                p.text(cols[2], y, cut(o.client, (if (seeCost) cols[3] - 70f else cols[3] - 70f) - cols[2], 9.5f), 9.5f)
                if (seeCost) { p.text(cols[3], y, Money.whole(o.charged, sym), 9.5f, align = PdfCanvas.TextAlign.Right); p.text(cols[4], y, Money.whole(o.profit, sym), 9.5f, bold = true, align = PdfCanvas.TextAlign.Right) }
                else p.text(cols[3], y, Money.whole(o.charged, sym), 9.5f, align = PdfCanvas.TextAlign.Right)
                y += 5f
                if (o.hasNote) { y += 7f; p.text(cols[1], y, cut("Nota: " + o.note, right - cols[1], 8.5f), 8.5f, color = 0xFF8A5A00); y += 3f }
                p.line(left, y, right, y, 0xFFE6EAE8, 0.5f); y += 13f
            }
            if (rep.parts.isNotEmpty()) {
                y += 10f
                if (y > p.pageHeight - 100f) { p.newPage(); y = 60f }
                p.text(left, y, "Piezas usadas", 11f, bold = true); y += 16f
                rep.parts.forEach { part ->
                    if (y > p.pageHeight - 60f) { p.newPage(); y = 60f }
                    p.text(left, y, cut(part.name, right - left - 140f, 9.5f), 9.5f)
                    p.text(right - (if (seeCost) 90f else 0f), y, part.qty.fmtQty(), 9.5f, bold = true, align = PdfCanvas.TextAlign.Right)
                    if (seeCost) p.text(right, y, Money.whole(part.cost, sym), 9.5f, align = PdfCanvas.TextAlign.Right)
                    y += 15f
                }
            }
        }
        f
    }
}
