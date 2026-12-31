package com.vitrinapos.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.PayableBoard
import com.vitrinapos.data.Payables
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.payableSeries
import com.vitrinapos.data.payablesPaid
import com.vitrinapos.db.Payable
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

private val payMonths = listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")

/** "Lun 5 ene · en 5 días", "Venció hace 2 días". */
private fun dueCell(p: Payable, now: Long): String {
    if (p.status == Payables.PAID) return "Pagada el ${shortDayMonth(p.updatedAt)}"
    val due = p.dueAt ?: return "Sin fecha"
    if (due < now) return dueText(due, now).replaceFirstChar { it.uppercase() }
    val days = PayableBoard.daysLeft(due, now)
    val left = when (days) { 0 -> "hoy"; 1 -> "mañana"; else -> "en $days días" }
    return "${Time.weekday(due).take(3).replaceFirstChar { it.uppercase() }} ${shortDayMonth(due)} · $left"
}

/**
 * Cuentas por pagar (maqueta aprobada maq-modulos): arriba lo que debes en total, lo vencido, lo de esta semana y lo pagado
 * este mes; los filtros, la búsqueda y en la computadora la tabla con "Pagar" en cada fila, los próximos 30 días y la
 * ficha de la cuenta elegida (sus pagos anteriores). Se quedan como estaban: el área, la compra sin comprobante (E41),
 * agregar una cuenta, ver por proveedor y las pagadas de los últimos 90 días.
 */
@Composable
fun PayablesBoardScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val openAll by app.repo.openPayables.collectAsState()
    val areas by app.repo.areas.collectAsState()
    val area = app.reportArea(app.settings)
    val open = remember(openAll, area, areas) { if (area == null) openAll else openAll.filter { it.areaId == area } }
    var filter by rememberSaveable { mutableStateOf(PayableBoard.Filter.OPEN) }
    var bySupplier by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    var paying by remember { mutableStateOf<Payable?>(null) }
    val now = Time.now()
    val paid by produceState(emptyList<Payable>(), open, area) { value = app.repo.paidPayables(Time.addDays(Time.startOfDay(), -90)).filter { area == null || it.areaId == area } }
    val paidMonth by produceState(emptyList<Long>(), open, area) { value = app.repo.payablesPaid(Time.startOfMonth(), Long.MAX_VALUE, area) }
    val sum = remember(open, paidMonth) { PayableBoard.summary(open, paidMonth, now) }
    val base = if (filter == PayableBoard.Filter.PAID) paid else open
    val shown = remember(base, filter, query) { PayableBoard.search(base.filter { PayableBoard.matches(it, filter, now) }, query) }
    val files = rememberFileExchange()
    val canPay = app.can(Permission.PURCHASES)

    fun export() {
        val head = listOf("A quién", "Concepto", "Tipo", "Documento", "Vence", "Monto", "Debe", "Se repite", "Estado")
        val rows = shown.map { p -> listOf(PayableBoard.who(p), p.concept, Payables.kindLabel(p.kind), p.docNumber, p.dueAt?.let { Time.date(it) } ?: "", Money.plain(p.amount), Money.plain(p.balance),
            if (p.recurring == Payables.MONTHLY) "Cada mes" else "", when (p.status) { Payables.PAID -> "Pagada"; Payables.VOID -> "Anulada"; else -> if (PayableBoard.late(p, now)) "Vencida" else "Por pagar" }) }
        files.saveAs("Cuentas por pagar.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Por pagar" to listOf(head) + rows))) }) { ok -> if (ok) app.toast("Cuentas exportadas") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        val phoneSel = if (wide) null else picked?.let { id -> (open + paid).firstOrNull { it.id == id } }
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Cuentas por pagar", subtitle = "Lo que debes", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (app.settings.fiscalEnabled && app.allows(Screen.PurchaseEcf)) {
                    BoardTopButton(Icons.Rounded.ReceiptLong, if (wide) "Compra sin comprobante (E41)" else "E41", "porpagar-e41") { app.open(Screen.PurchaseEcf) }
                    Spacer(Modifier.width(8.dp))
                }
                if (wide) {
                    BoardTopButton(Icons.Rounded.GridOn, "Excel", "porpagar-excel") { export() }
                    Spacer(Modifier.width(8.dp))
                    BoardTopButton(Icons.Rounded.Add, "Agregar cuenta", "porpagar-nueva", cta = true) { app.open(Screen.PayableForm()) }
                } else if (open.isNotEmpty() || paid.isNotEmpty()) SquareIconButton(Icons.Rounded.GridOn, "Exportar cuentas") { export() }
            }
            val tools: @Composable () -> Unit = {
                val chips: @Composable () -> Unit = {
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        PayableBoard.Filter.entries.forEach { f ->
                            val n = (if (f == PayableBoard.Filter.PAID) paid else open).count { PayableBoard.matches(it, f, now) }
                            if (f == PayableBoard.Filter.OPEN || n > 0 || filter == f) BoardChip(f.label, n, filter == f && !bySupplier, "porpagar-${f.name.lowercase()}") { filter = f; bySupplier = false }
                        }
                        BoardChip(if (bySupplier) "Por proveedor ▴" else "Por proveedor ▾", null, bySupplier, "porpagar-por-proveedor") { bySupplier = !bySupplier }
                    }
                }
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchBox(query, { query = it }, "Proveedor, concepto o documento", Modifier.width(260.dp)); Spacer(Modifier.width(10.dp)); Box(Modifier.weight(1f)) { chips() }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SearchBox(query, { query = it }, "Proveedor, concepto o documento", Modifier.fillMaxWidth()); chips() }
            }
            val emptyTitle = when {
                query.isNotBlank() -> "Ninguna cuenta con \"${query.trim()}\"."
                filter == PayableBoard.Filter.PAID -> "Nada pagado en 90 días."
                open.isEmpty() -> "No le debes a nadie. Las compras a crédito y las facturas a crédito que te llegan entran solas; los gastos fijos (luz, alquiler) los agregas tú."
                else -> "Ninguna cuenta en este filtro."
            }
            if (wide) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AreaSelector()
                PayableKpis(sum, sym, wide = true)
                tools()
                val sel = shown.firstOrNull { it.id == picked } ?: shown.firstOrNull()
                Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1.75f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        BoardSurface(Modifier.fillMaxWidth().weight(1f)) {
                            if (bySupplier) SupplierGroups(open, sym)
                            else Column {
                                BoardTableHead {
                                    BoardHead("A quién", 2.0f); BoardHead("Concepto", 1.1f); BoardHead("Documento", 1.5f); BoardHead("Vence", 1.7f); BoardHead("Monto", 1.2f, end = true); Spacer(Modifier.width(92.dp))
                                }
                                if (shown.isEmpty()) Text(emptyTitle, color = AppTheme.extra.muted, modifier = Modifier.padding(18.dp))
                                TouchLazyColumn(Modifier.fillMaxSize()) {
                                    items(shown, key = { it.id }) { p ->
                                        val late = PayableBoard.late(p, now)
                                        BoardTableRow(p.id == sel?.id, "porpagar-fila", { picked = p.id }) {
                                            Row(Modifier.weight(2.0f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Avatar(PayableBoard.who(p), 38.dp, square = true); Spacer(Modifier.width(10.dp))
                                                Column(Modifier.weight(1f)) {
                                                    Text(PayableBoard.who(p), fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    KindTag(p)
                                                }
                                            }
                                            Text(PayableBoard.what(p), Modifier.weight(1.1f).padding(end = 6.dp), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Box(Modifier.weight(1.5f).padding(end = 6.dp)) { if (p.docNumber.isNotBlank()) BoardCode(p.docNumber) else Text("—", color = AppTheme.extra.muted) }
                                            Text(dueCell(p, now), Modifier.weight(1.7f), fontSize = 13.5.sp, fontWeight = if (late) FontWeight.Bold else FontWeight.Normal,
                                                color = if (late) AppTheme.extra.danger else AppTheme.extra.muted, maxLines = 2)
                                            Column(Modifier.weight(1.2f), horizontalAlignment = Alignment.End) {
                                                Text(Money.whole(if (p.status == Payables.PAID) p.amount else p.balance, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1)
                                                if (p.status == Payables.OPEN && p.balance < p.amount) Text("de ${Money.whole(p.amount, sym)}", fontSize = 11.5.sp, color = AppTheme.extra.muted)
                                            }
                                            Box(Modifier.width(92.dp), contentAlignment = Alignment.CenterEnd) {
                                                if (p.status == Payables.OPEN && canPay) PayButton(late, "porpagar-pagar") { paying = p }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Next30(open, sym, now, Modifier.fillMaxWidth())
                    }
                    if (sel != null && !bySupplier) PayableSidePanel(sel, sym, Modifier.weight(1f).fillMaxHeight())
                    else BoardSurface(Modifier.weight(1f).fillMaxHeight()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(if (bySupplier) "Toca un filtro para volver a ver las cuentas una por una." else "Elige una cuenta para ver sus pagos.", color = AppTheme.extra.muted, textAlign = TextAlign.Center)
                        }
                    }
                }
            } else if (phoneSel != null) {
                com.vitrinapos.platform.PlatformBackHandler(enabled = true) { picked = null }
                TextButton(onClick = { picked = null }, modifier = Modifier.padding(horizontal = 8.dp).testTag("porpagar-volver")) { Text("‹ Todas las cuentas", fontWeight = FontWeight.Bold) }
                PayableSidePanel(phoneSel, sym, Modifier.weight(1f).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
            } else Box(Modifier.weight(1f).fillMaxWidth()) {
                TouchLazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "area") { AreaSelector() }
                    item(key = "kpis") { PayableKpis(sum, sym, wide = false) }
                    item(key = "tools") { tools() }
                    if (bySupplier) item(key = "grupos") { BoardSurface(Modifier.fillMaxWidth()) { SupplierGroups(open, sym, scroll = false) } }
                    else {
                        if (shown.isEmpty()) item(key = "vacio") { Text(emptyTitle, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 16.dp)) }
                        items(shown, key = { it.id }) { p -> PayableCard(p, sym, now, canPay, { paying = p }) { picked = p.id } }
                        if (open.isNotEmpty() && filter != PayableBoard.Filter.PAID) item(key = "proximos") { Next30(open, sym, now, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
        if (!wide && phoneSel == null) BoardFab("Cuenta", "porpagar-fab") { app.open(Screen.PayableForm()) }
    }
    paying?.let { p -> PayPayableDialog(p) { paying = null } }
}

@Composable
private fun PayButton(late: Boolean, tag: String, onClick: () -> Unit) {
    Button(onClick = onClick, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp).testTag(tag),
        colors = if (late) ButtonDefaults.buttonColors(containerColor = Color(0xFFE4572E), contentColor = Color.White) else ButtonDefaults.buttonColors()) {
        Text("Pagar", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
    }
}

@Composable
private fun KindTag(p: Payable) {
    when {
        p.recurring == Payables.MONTHLY -> Text("🔁 Cada mes", fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
        p.kind == Payables.PURCHASE -> Text("A crédito", fontSize = 12.sp, maxLines = 1, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
        else -> Text(Payables.kindLabel(p.kind), fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SupplierGroups(open: List<Payable>, sym: String, scroll: Boolean = true) {
    val groups = remember(open) { PayableBoard.bySupplier(open) }
    Column((if (scroll) Modifier.touchVerticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 16.dp, vertical = 6.dp).testTag("porpagar-grupos")) {
        if (groups.isEmpty()) Text("No le debes a nadie.", color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 12.dp))
        groups.forEachIndexed { i, (name, n, total) ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, 36.dp, square = true); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$n ${if (n == 1) "cuenta" else "cuentas"}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text(Money.format(total, sym), fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun Next30(open: List<Payable>, sym: String, now: Long, modifier: Modifier) {
    val list = remember(open) { PayableBoard.next30(open, now) }
    if (list.isEmpty()) return
    BoardSurface(modifier.testTag("porpagar-proximos")) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("Próximos 30 días", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            list.take(5).forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shortDayMonth(p.dueAt ?: now), Modifier.width(64.dp), fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.primary)
                    Text(listOf(PayableBoard.who(p), PayableBoard.what(p)).distinct().joinToString(" · ") + if (p.recurring == Payables.MONTHLY) " (se repite)" else "",
                        Modifier.weight(1f), fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Money.whole(p.balance, sym), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                }
            }
            if (list.size > 5) Text("y ${list.size - 5} más", fontSize = 12.5.sp, color = AppTheme.extra.muted)
        }
    }
}

@Composable
private fun PayableKpis(sum: PayableBoard.Summary, sym: String, wide: Boolean) {
    val dark = AppTheme.extra.isDark
    val now = Time.now()
    val cards = listOf<@Composable (Modifier) -> Unit>(
        { m -> DebtHero(sum, sym, m) },
        { m -> ColorKpi(Icons.Rounded.WarningAmber, if (dark) Color(0xFF3A1E1E) else Color(0xFFFDE8E8), "Vencido", Money.whole(sum.overdue, sym), if (sum.overdue > 0) AppTheme.extra.danger else null,
            if (sum.overdueCount == 0) "nada vencido" else "${sum.overdueCount} ${if (sum.overdueCount == 1) "cuenta" else "cuentas"}" +
                (sum.firstLate?.let { " · ${PayableBoard.what(it).ifBlank { PayableBoard.who(it) }}, ${dueText(it.dueAt, now).removePrefix("venció ")}" }.orEmpty()), m, tag = "porpagar-vencido") },
        { m -> ColorKpi(Icons.Rounded.CalendarMonth, if (dark) Color(0xFF332A17) else Color(0xFFFFF6E0), "Esta semana", Money.whole(sum.week, sym), null,
            if (sum.weekCount == 0) "nada esta semana" else "${sum.weekCount} ${if (sum.weekCount == 1) "cuenta" else "cuentas"}" +
                (sum.firstWeek?.dueAt?.let { " · ${Time.weekday(it).take(3)} ${shortDayMonth(it)}" }.orEmpty()), m, tag = "porpagar-semana") },
        { m -> ColorKpi(Icons.Rounded.CheckCircle, if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF), if (wide) "Pagado este mes" else "Pagado", Money.whole(sum.paidMonth, sym), null,
            "en ${sum.paidMonthCount} ${if (sum.paidMonthCount == 1) "pago" else "pagos"}", m, tag = "porpagar-pagado") },
    )
    BoardKpis(wide, cards, heroFirst = true)
}

/** El cuadro grande rojo: lo que debes en total. */
@Composable
private fun DebtHero(sum: PayableBoard.Summary, sym: String, modifier: Modifier) {
    val red = if (sum.total > 0) Color(0xFFD9483B) else Color(0xFF14866D)
    Surface(modifier.testTag("porpagar-total"), shape = RoundedCornerShape(18.dp), color = red) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(if (sum.total > 0) "Debes en total" else "No debes nada", color = Color.White.copy(alpha = 0.9f), fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
            Spacer(Modifier.height(6.dp))
            com.vitrinapos.ui.components.FitText(Money.whole(sum.total, sym), 30.sp, Modifier.fillMaxWidth().height(42.dp), fontWeight = FontWeight.Black, minSize = 18.sp, color = Color.White)
            Spacer(Modifier.height(2.dp))
            Text("${sum.openCount} ${if (sum.openCount == 1) "cuenta abierta" else "cuentas abiertas"}", color = Color.White.copy(alpha = 0.9f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** La ficha de la cuenta elegida: lo que se debe, pagar, editar, anular y sus pagos anteriores. */
@Composable
private fun PayableSidePanel(p: Payable, sym: String, modifier: Modifier) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val now = Time.now()
    var tick by remember(p.id) { mutableIntStateOf(0) }
    val series by produceState(emptyList<PayableBoard.Pay>(), p.id, p.balance, p.status, tick) { value = app.repo.payableSeries(p) }
    var paying by remember(p.id) { mutableStateOf(false) }
    var voiding by remember(p.id) { mutableStateOf(false) }
    var reason by remember(p.id) { mutableStateOf("") }
    val can = app.can(Permission.PURCHASES)
    val late = PayableBoard.late(p, now)
    val mineOk = series.any { it.payableId == p.id }
    val canVoid = p.status == Payables.OPEN && p.kind != Payables.PURCHASE && !mineOk && app.can(Permission.VOID_SALES)
    val (year, avg) = remember(series) { PayableBoard.yearStats(series, now) }
    BoardSurface(modifier.testTag("porpagar-ficha")) {
        Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
            val title = listOf(PayableBoard.who(p), PayableBoard.what(p)).filter { it.isNotBlank() }.distinct().joinToString(" · ")
            val sub = listOfNotNull(
                if (p.recurring == Payables.MONTHLY) "Se repite cada mes" + (p.dueAt?.let { " · el día ${Time.local(it).date.dayOfMonth}" }.orEmpty()) else Payables.kindLabel(p.kind),
                p.docNumber.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            BoardPanelHead({ Avatar(PayableBoard.who(p), 54.dp, square = true) }, title, sub, tag = {
                when {
                    p.status == Payables.PAID -> ToneTag("Pagada", BoardTone.GREEN)
                    p.status == Payables.VOID -> ToneTag("Anulada", BoardTone.GRAY)
                    late -> ToneTag("Vencida", BoardTone.RED)
                    else -> ToneTag("Por pagar", BoardTone.ORANGE)
                }
            })
            if (p.status == Payables.OPEN) {
                Spacer(Modifier.height(12.dp))
                BoardAlertBox("Debes ${Money.whole(p.balance, sym)}",
                    listOfNotNull(p.dueAt?.let { if (it < now) "Venció el ${Time.weekday(it).take(3)} ${shortDayMonth(it)}" else dueText(it, now).replaceFirstChar { c -> c.uppercase() } } ?: "Sin fecha",
                        if (p.balance < p.amount) "de ${Money.whole(p.amount, sym)}" else null).joinToString(" · "),
                    if (can) "Pagar" else null, "porpagar-deuda", buttonColor = if (late) Color(0xFFE4572E) else MaterialTheme.colorScheme.primary, late = late) { paying = true }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.status == Payables.OPEN && can) BoardAction(Icons.Rounded.Edit, "Editar", main = false, Modifier.weight(1f).testTag("porpagar-editar")) { app.open(Screen.PayableForm(p.id)) }
                if (canVoid) BoardAction(Icons.Rounded.Block, "Anular", main = false, Modifier.weight(1f).testTag("porpagar-anular")) { voiding = true; reason = "" }
                BoardAction(Icons.Rounded.Visibility, "Ver todo", main = false, Modifier.weight(1f).testTag("porpagar-abrir")) { app.open(Screen.PayableDetail(p.id)) }
            }
            if (series.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BoardNum("Pagado este año", Money.whole(year, sym), Modifier.weight(1f))
                    BoardNum(if (p.recurring == Payables.MONTHLY) "Promedio al mes" else "Pagos", if (p.recurring == Payables.MONTHLY) Money.whole(avg, sym) else series.size.toString(), Modifier.weight(1f))
                }
            }
            BoardSection("Pagos anteriores")
            if (series.isEmpty()) Text("Todavía no tiene pagos.", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
            var lastMonth = ""
            series.take(12).forEach { pay ->
                val d = Time.local(pay.createdAt).date
                val m = payMonths[d.monthNumber - 1] + if (d.year != Time.local(now).date.year) " ${d.year}" else ""
                if (m != lastMonth) { Text(m, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)); lastMonth = m }
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOf(shortDayMonth(pay.createdAt), pay.method, pay.note).filter { it.isNotBlank() }.joinToString(" · "), Modifier.weight(1f), fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Money.whole(pay.amount, sym), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                }
            }
            if (p.note.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text("Nota: ${p.note}", fontSize = 12.5.sp, color = AppTheme.extra.muted) }
            p.purchaseId?.let { pid -> TextButton(onClick = { app.open(Screen.PurchaseDetail(pid)) }) { Text("Ver la compra") } }
            Spacer(Modifier.height(8.dp))
            Text("Al pagar en efectivo, el dinero sale de la caja abierta. Puedes pagar una parte y el resto queda pendiente.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
    if (paying) PayPayableDialog(p) { paying = false; tick++ }
    if (voiding) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { voiding = false },
        title = { Text("Anular la cuenta") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Ya no saldrá en cuentas por pagar.", fontSize = 13.sp); TextInput(reason, { reason = it }, "Motivo") } },
        confirmButton = {
            TextButton(enabled = reason.isNotBlank(), onClick = {
                scope.launch { runCatching { app.repo.voidPayable(p.id, reason) }.onSuccess { voiding = false; app.toast("Anulada") }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }) { Text("Anular", color = AppTheme.extra.danger) }
        },
        dismissButton = { TextButton(onClick = { voiding = false }) { Text("Cancelar") } },
    )
}

/** La tarjeta de una cuenta en el celular, con su botón Pagar. */
@Composable
private fun PayableCard(p: Payable, sym: String, now: Long, canPay: Boolean, onPay: () -> Unit, onClick: () -> Unit) {
    val late = PayableBoard.late(p, now)
    BoardSurface(Modifier.fillMaxWidth().testTag("porpagar-tarjeta"), onClick = onClick, radius = 16) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp)) { Avatar(PayableBoard.who(p), 44.dp, square = true) }; Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(listOf(PayableBoard.who(p), PayableBoard.what(p)).distinct().joinToString(" · "), fontWeight = FontWeight.Bold, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(if (p.recurring == Payables.MONTHLY) "🔁 Cada mes" else null, p.docNumber.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { Payables.kindLabel(p.kind) },
                        fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Text(Money.whole(if (p.status == Payables.PAID) p.amount else p.balance, sym), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(dueCell(p, now), Modifier.weight(1f), fontSize = 13.sp, fontWeight = if (late) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (late) AppTheme.extra.danger else AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.status == Payables.OPEN && canPay) PayButton(late, "porpagar-tarjeta-pagar", onPay)
            }
        }
    }
}
