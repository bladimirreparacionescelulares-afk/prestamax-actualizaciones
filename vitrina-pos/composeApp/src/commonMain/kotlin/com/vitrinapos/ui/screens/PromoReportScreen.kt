package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PromoReport
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.promoReport
import com.vitrinapos.platform.FileExchange
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.DatePickerField
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FitText
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SheetTitle
import com.vitrinapos.ui.components.TouchLazyRow
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.datetime.LocalDate

// ================= Reportes → Promociones (74) =================
// "Lo que rebajaron las promociones": cuánto rebajó cada promoción, en cuántas ventas, lo vendido en esas ventas y su
// ganancia. En la computadora, los cuatro números y la tabla; en el celular, la tarjeta naranja y la lista con barras.
// Las cuentas están en data/PromoReport.kt.

/** Para las pruebas y las capturas: el periodo con que abre. */
object PromoReportPreview { var period = PromoReport.Period.MONTH; fun reset() { period = PromoReport.Period.MONTH } }

/** El naranja de la maqueta (lo rebajado). */
@Composable
private fun promoOrange(): Color = if (AppTheme.extra.isDark) Color(0xFFFF8A5C) else Color(0xFFC2410C)
private val barOrange = Color(0xFFF06A3C)

/** "Promociones" en Reportes: la tarjeta que abre el reporte (con las promociones encendidas o ya en uso). */
@Composable
fun PromoReportEntry() {
    val app = LocalAppState.current
    if (!app.allows(Screen.PromoReport) || !app.extraShown(com.vitrinapos.data.ExtraModule.PROMOS)) return
    AppCard(onClick = { app.open(Screen.PromoReport) }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp), modifier = Modifier.testTag("reportes-promociones")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Promociones", fontWeight = FontWeight.Bold)
                Text("Lo que rebajó cada promoción, en cuántas ventas y lo que se vendió con ella", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Text("Ver ›", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
fun PromoReportScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val recent by app.repo.recentSales.collectAsState()
    val version by app.repo.promosVersion.collectAsState()
    var period by rememberSaveable { mutableStateOf(PromoReportPreview.period) }
    var customFrom by remember { mutableStateOf<LocalDate?>(null) }
    var customTo by remember { mutableStateOf<LocalDate?>(null) }
    var picking by remember { mutableStateOf(false) }
    val (from, to) = PromoReport.range(period, Time.now(), from = customFrom, to = customTo)
    val title = PromoReport.periodTitle(period, customFrom, customTo)
    // Sucursales: el administrador ve "Todas" o una; los demás, la suya (como en Reportes).
    val branches by app.repo.branches.collectAsState()
    val activeBranches = branches.filter { it.active == 1L }
    val multi = activeBranches.size > 1
    val seeAll = app.can(Permission.SETTINGS)
    var branchSel by remember { mutableStateOf<Long?>(if (multi && !seeAll) app.repo.branchId else null) }
    val area = app.reportArea(s)
    // Se lee aquí (fuera de BoxWithConstraints): así la pantalla se vuelve a dibujar en cuanto llega el reporte.
    val report = produceState<PromoReport.Result?>(null, from, to, branchSel, area, recent, version) { value = app.repo.promoReport(from, to, branchSel, area) }.value
    var open by remember { mutableStateOf<PromoReport.Row?>(null) }
    val files = com.vitrinapos.platform.rememberFileExchange()
    val excel = { report?.let { app.exportPromoReport(files, it, title) } ?: Unit }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(if (wide) "Lo que rebajaron las promociones" else "Promociones · $title", subtitle = if (wide) s.businessName.ifBlank { null } else null, onBack = { app.back() }) {
                if (wide) ExcelButton(excel)
            }
            TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                items(PromoReport.Period.entries.size) { i ->
                    val p = PromoReport.Period.entries[i]
                    val label = if (p == PromoReport.Period.CUSTOM && period == p) title else p.label
                    Box(Modifier.testTag("promo-periodo-${p.name}")) { CategoryChip(label, period == p) { if (p == PromoReport.Period.CUSTOM) picking = true else period = p } }
                }
            }
            if (app.areasOn(s)) AreaSelector(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            if (multi && seeAll) {
                Spacer(Modifier.height(8.dp))
                TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { CategoryChip("Todas las sucursales", branchSel == null) { branchSel = null } }
                    items(activeBranches.size) { i -> val b = activeBranches[i]; CategoryChip(b.name, branchSel == b.id) { branchSel = b.id } }
                }
            } else if (multi) Text("Sucursal: ${app.repo.thisBranch?.name.orEmpty()}", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Column(
                Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 1200.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val r = report ?: return@Column
                if (wide) {
                    PromoKpis(r, sym)
                    PromoTable(r, sym) { open = it }
                } else {
                    PromoHero(r, sym)
                    PromoList(r, sym) { open = it }
                    OutlinedButton(onClick = excel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(52.dp).testTag("reporte-excel")) {
                        Text("⬇ Descargar en Excel", fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    if (picking) PeriodSheet(customFrom, customTo, onDismiss = { picking = false }) { a, b -> customFrom = a; customTo = b; period = PromoReport.Period.CUSTOM; picking = false }
    open?.let { row -> PromoSalesSheet(row, report ?: PromoReport.Result.EMPTY, title, sym) { open = null } }
}

// ---------------- Computadora ----------------

@Composable
private fun PromoKpi(label: String, value: String, modifier: Modifier, color: Color? = null, group: List<String>) {
    AppCard(modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Text(label, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
        FitText(value, 26.sp, Modifier.fillMaxWidth(), FontWeight.ExtraBold, color ?: MaterialTheme.colorScheme.onSurface, minSize = 14.sp, group = group)
    }
}

/** Rebajado en total · Ventas con promoción · Vendido con promoción · Ganancia de esas ventas. */
@Composable
private fun PromoKpis(r: PromoReport.Result, sym: String) {
    val values = listOf(pesos(r.saved, sym), count(r.sales), pesos(r.sold, sym), pesos(r.profit, sym))
    Row(Modifier.fillMaxWidth().testTag("promo-kpis"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PromoKpi("Rebajado en total", values[0], Modifier.weight(1f), promoOrange(), values)
        PromoKpi("Ventas con promoción", values[1], Modifier.weight(1f), null, values)
        PromoKpi("Vendido con promoción", values[2], Modifier.weight(1f), null, values)
        PromoKpi("Ganancia de esas ventas", values[3], Modifier.weight(1f), if (r.profit < 0) AppTheme.extra.danger else MaterialTheme.colorScheme.primary, values)
    }
}

/** El letrero del tipo (naranja suave). */
@Composable
private fun KindChip(text: String) {
    if (text.isBlank()) return
    Text(text, Modifier.clip(RoundedCornerShape(99.dp)).background(barOrange.copy(alpha = 0.13f)).padding(horizontal = 10.dp, vertical = 2.dp),
        color = promoOrange(), fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1)
}

/** La barra naranja: lo rebajado comparado con la que más rebajó. */
@Composable
private fun SavedBar(value: Long, max: Long, modifier: Modifier) {
    val f = if (max <= 0) 0f else (value.toFloat() / max).coerceIn(0f, 1f)
    Box(modifier.height(8.dp).clip(RoundedCornerShape(99.dp)).background(AppTheme.extra.line)) {
        if (f > 0f) Box(Modifier.fillMaxWidth(f.coerceAtLeast(0.03f)).fillMaxHeight().clip(RoundedCornerShape(99.dp)).background(barOrange))
    }
}

@Composable
private fun RowScope.Head(text: String, weight: Float, end: Boolean = false) =
    Text(text, Modifier.weight(weight), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (end) TextAlign.End else TextAlign.Start, maxLines = 1)

@Composable
private fun EmptyPromos() {
    EmptyState(Icons.Rounded.LocalOffer, "Ninguna promoción se usó en este periodo",
        "Cuando la caja aplique una promoción (3x2, combo, cupón…), aquí sale cuánto le rebajó al cliente y lo que se vendió con ella.")
}

@Composable
private fun PromoTable(r: PromoReport.Result, sym: String, onOpen: (PromoReport.Row) -> Unit) {
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
        if (r.rows.isEmpty()) { EmptyPromos(); return@AppCard }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Head("Promoción", 2.6f); Head("Tipo", 1.2f); Head("Veces", 0.6f, end = true)
            Spacer(Modifier.width(20.dp)); Head("Rebajado", 2.4f); Head("Vendido con ella", 1.5f, end = true)
        }
        r.rows.forEach { row ->
            Divider()
            Row(Modifier.fillMaxWidth().clickable { onOpen(row) }.padding(horizontal = 8.dp, vertical = 12.dp).testTag("promo-fila-${row.promoId}"), verticalAlignment = Alignment.CenterVertically) {
                Text(row.name, Modifier.weight(2.6f).padding(end = 8.dp), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Box(Modifier.weight(1.2f)) { KindChip(row.chip) }
                Text(count(row.times), Modifier.weight(0.6f), textAlign = TextAlign.End, fontSize = 15.sp)
                Spacer(Modifier.width(20.dp))
                Row(Modifier.weight(2.4f), verticalAlignment = Alignment.CenterVertically) {
                    SavedBar(row.saved, r.maxSaved, Modifier.weight(1f))
                    Text(pesos(row.saved, sym), Modifier.widthIn(min = 110.dp).padding(start = 12.dp), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textAlign = TextAlign.End, maxLines = 1)
                }
                Text(pesos(row.sold, sym), Modifier.weight(1.5f), textAlign = TextAlign.End, fontSize = 15.sp, maxLines = 1)
            }
        }
        Text("Toca una promoción para ver sus ventas. \"Rebajado\" es lo que el cliente se ahorró; las devoluciones lo restan.",
            fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp))
    }
}

// ---------------- Celular ----------------

/** La tarjeta naranja: Rebajado en total y, debajo, las ventas, lo vendido y la ganancia. */
@Composable
private fun PromoHero(r: PromoReport.Result, sym: String) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brush.horizontalGradient(listOf(Color(0xFFF06A3C), Color(0xFFF2895C))))
            .padding(horizontal = 18.dp, vertical = 16.dp).testTag("promo-hero"),
    ) {
        Text("Rebajado en total", color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp)
        FitText(pesos(r.saved, sym), 34.sp, Modifier.fillMaxWidth(), FontWeight.ExtraBold, Color.White, minSize = 18.sp)
        Text("${count(r.sales)} ${if (r.sales == 1) "venta" else "ventas"} · vendido ${pesos(r.sold, sym)} · ganancia ${pesos(r.profit, sym)}",
            color = Color.White, fontSize = 13.sp, lineHeight = 17.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PromoList(r: PromoReport.Result, sym: String, onOpen: (PromoReport.Row) -> Unit) {
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
        if (r.rows.isEmpty()) { EmptyPromos(); return@AppCard }
        r.rows.forEachIndexed { i, row ->
            if (i > 0) Divider()
            Column(Modifier.fillMaxWidth().clickable { onOpen(row) }.padding(vertical = 12.dp).testTag("promo-fila-${row.promoId}")) {
                Row(verticalAlignment = Alignment.Top) {
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.name, fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        KindChip(row.chip)
                    }
                    Text(pesos(row.saved, sym), fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, color = promoOrange(), modifier = Modifier.padding(start = 8.dp), maxLines = 1)
                }
                Text("${if (row.times == 1) "1 vez" else "${count(row.times)} veces"} · vendido ${pesos(row.sold, sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
                Spacer(Modifier.height(8.dp))
                Row { SavedBar(row.saved, r.maxSaved, Modifier.weight(3f)); Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ---------------- Ventanas ----------------

/** "Elegir fechas": desde y hasta con el calendario. */
@Composable
private fun PeriodSheet(from0: LocalDate?, to0: LocalDate?, onDismiss: () -> Unit, onPick: (LocalDate, LocalDate) -> Unit) {
    val today = Time.local(Time.now()).date
    var from by remember { mutableStateOf(DatePick.format(from0 ?: today)) }
    var to by remember { mutableStateOf(DatePick.format(to0 ?: today)) }
    val a = DatePick.parse(from); val b = DatePick.parse(to)
    AdaptiveSheet(onDismiss = onDismiss, width = 460.dp, tag = "promo-fechas") {
        SheetTitle("Elegir fechas", onDismiss)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DatePickerField(from, { from = it }, "Desde", max = today, tag = "promo-desde")
            DatePickerField(to, { to = it }, "Hasta", max = today, tag = "promo-hasta")
            Button(onClick = { if (a != null && b != null) onPick(a, b) }, enabled = a != null && b != null, shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("promo-fechas-ver")) { Text("Ver", fontWeight = FontWeight.ExtraBold) }
        }
    }
}

/** Las ventas de una promoción en el periodo (tocar una abre la venta). */
@Composable
private fun PromoSalesSheet(row: PromoReport.Row, r: PromoReport.Result, period: String, sym: String, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val lines = r.saleLines.filter { row.promoId in it.promos }
    AdaptiveSheet(onDismiss = onDismiss, width = 560.dp, maxHeight = 760.dp, tag = "promo-ventas") {
        SheetTitle(row.name, onDismiss, subtitle = "$period · ${if (row.times == 1) "1 venta" else "${count(row.times)} ventas"} · rebajó ${pesos(row.saved, sym)}")
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState())) {
            lines.forEachIndexed { i, l ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clickable { onDismiss(); app.open(Screen.SaleDetail(l.saleId)) }.padding(vertical = 10.dp).testTag("promo-venta-${l.saleId}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(PromoReport.saleLabel(l.number), fontWeight = FontWeight.SemiBold)
                        Text("${Time.relativeDay(l.createdAt)} ${Time.time(l.createdAt)}" + (if (l.clientName.isNotBlank()) " · ${l.clientName}" else ""),
                            fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(pesos(l.sold, sym), fontWeight = FontWeight.Bold)
                        Text(buildAnnotatedString { withStyle(SpanStyle(color = promoOrange())) { append("rebajó ${pesos(l.saved, sym)}") } }, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

// ---------------- Excel ----------------

private const val PROMO_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** "⬇ Excel": el resumen con la tabla y las ventas con promoción. */
fun AppState.exportPromoReport(files: FileExchange, r: PromoReport.Result, period: String) {
    val sheets = PromoReport.sheets(r, period, settingsNow.businessName) { Time.dateTime(it) }
    val name = PromoReport.fileName(period, Time.date(Time.now()).replace("/", "-"))
    runCatching {
        val bytes = Sheets.writeXlsx(sheets, numeric = PromoReport.NUMERIC, widths = listOf(34, 22, 12, 14, 16, 40))
        files.saveAs(name, PROMO_XLSX, { it.write(bytes) }) { ok -> if (ok) toast("Excel guardado") }
    }.onFailure { toast(it.message ?: "No se pudo guardar el Excel") }
}
