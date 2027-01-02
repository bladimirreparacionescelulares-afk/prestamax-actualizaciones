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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.SalesBoard
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.label
import com.vitrinapos.data.salesBoardPage
import com.vitrinapos.data.salesBoardParts
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

private const val SALES_PAGE = 200

/** El color del letrero de la forma de pago. */
internal fun payTone(s: Sale, missing: Boolean = false): BoardTone = when {
    s.status == SaleStatus.VOID || missing -> BoardTone.RED
    s.balance > 0 || s.paymentMethod == PaymentMethods.CREDIT -> BoardTone.ORANGE
    s.paymentMethod == PaymentMethods.CASH || s.paymentMethod == PaymentMethods.IN_DRAWER -> BoardTone.GREEN
    s.paymentMethod == PaymentMethods.CARD -> BoardTone.BLUE
    s.paymentMethod == PaymentMethods.TRANSFER -> BoardTone.PURPLE
    s.paymentMethod == PaymentMethods.COMBINED -> BoardTone.YELLOW
    else -> BoardTone.GRAY
}

/**
 * Ventas (maqueta aprobada maq-modulos): el periodo arriba, lo vendido en verde con la comparación, cuántas ventas, el
 * ticket promedio y lo que quedó a crédito; el buscador y los filtros por forma de pago; en la computadora la tabla y el
 * detalle de la venta elegida al lado, y en el celular una tarjeta por venta agrupadas por día.
 */
@Composable
fun SalesBoardScreen(initialRange: Int = 0) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val recent by app.repo.recentSales.collectAsState()
    val missing by app.repo.missingTransferSales.collectAsState()
    var rangeIndex by rememberSaveable { mutableIntStateOf(initialRange) }
    val range = SalesBoard.Range.of(rangeIndex)
    var method by rememberSaveable { mutableStateOf(SalesBoard.Method.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    // Al cambiar de minuto no hace falta recalcular: el periodo se mide al abrir y con cada venta nueva.
    val span = remember(range, recent) { SalesBoard.span(range) }
    // De a poco (2.7e): las primeras 200 y más al llegar al final; los totales los calcula la base.
    var limit by rememberSaveable(range, method, query) { mutableIntStateOf(SALES_PAGE) }
    val sales by produceState(emptyList<Sale>(), span, method, query, limit, recent) { value = app.repo.salesBoardPage(span.from, span.to, method, query, limit) }
    val parts by produceState(emptyList<SalesBoard.Part>(), span, recent) { value = app.repo.salesBoardParts(span.from, span.to) }
    val before by produceState<Long?>(null, span, recent) { value = if (span.prevFrom != null && span.prevTo != null) app.repo.salesSummary(span.prevFrom!!, span.prevTo!!).second else null }
    val sum = remember(parts) { SalesBoard.summary(parts) }
    val files = rememberFileExchange()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var fetching by remember { mutableStateOf(false) }
    var noMore by remember(range) { mutableStateOf(false) }
    var cloudBefore by remember(range) { mutableStateOf<Long?>(null) }

    fun export() = scope.launch {
        val all = app.repo.salesBoardPage(span.from, span.to, method, query, 1_000_000)
        val head = listOf("Venta", "Fecha", "Hora", "Cliente", "Cajero", "Forma de pago", "Estado", "ITBIS", "Total", "Debe")
        val data = all.map { s -> listOf(s.number.toString(), Time.date(s.createdAt), Time.time(s.createdAt), s.clientName, s.userName, s.paymentMethod,
            if (s.status == SaleStatus.VOID) "Anulada" else "Válida", Money.plain(s.tax), Money.plain(s.total), Money.plain(s.balance)) }
        files.saveAs("Ventas.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Ventas" to listOf(head) + data))) }) { ok -> if (ok) app.toast("Ventas exportadas") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        val rangeChips: @Composable () -> Unit = {
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SalesBoard.Range.entries.forEach { r -> BoardChip(r.label, null, r == range, "ventas-periodo-${r.index}") { rangeIndex = r.index; picked = null } }
            }
        }
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Ventas", subtitle = "${range.label} · ${sum.count} ${if (sum.count == 1) "venta" else "ventas"}", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (wide) {
                    rangeChips(); Spacer(Modifier.width(10.dp))
                    // Cambiar por otro producto (84): los vales de cambio (lo que está a favor de los clientes).
                    BoardTopButton(Icons.Rounded.SwapHoriz, "Vales de cambio", "ventas-vales") { app.open(Screen.ChangeVouchers) }
                    Spacer(Modifier.width(8.dp))
                    BoardTopButton(Icons.Rounded.GridOn, "Excel", "ventas-excel") { export() }
                } else {
                    SquareIconButton(Icons.Rounded.SwapHoriz, "Vales de cambio") { app.open(Screen.ChangeVouchers) }
                    if (sum.count > 0) { Spacer(Modifier.width(6.dp)); SquareIconButton(Icons.Rounded.GridOn, "Exportar ventas") { export() } }
                }
            }
            val kpis: @Composable () -> Unit = { SalesKpis(range, sum, before, sym, wide) }
            val tools: @Composable () -> Unit = {
                val chips: @Composable () -> Unit = {
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SalesBoard.Method.entries.forEach { m ->
                            val n = sum.counts[m] ?: 0
                            // Las formas de pago que no se usaron en el periodo no salen (menos la elegida y "Todas").
                            if (m == SalesBoard.Method.ALL || n > 0 || m == method) BoardChip(m.label, n, m == method, "ventas-filtro-${m.name.lowercase()}") { method = m; picked = null }
                        }
                    }
                }
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchBox(query, { query = it; picked = null }, "Buscar venta, cliente o producto", Modifier.width(340.dp)); Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) { chips() }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SearchBox(query, { query = it }, "Venta, cliente o producto", Modifier.fillMaxWidth()); chips() }
            }
            val more: @Composable () -> Unit = {
                if (sales.size >= limit) {
                    LaunchedEffect(limit) { limit += SALES_PAGE }
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                } else if (range == SalesBoard.Range.ALL && app.repo.keepsRecentOnly && method == SalesBoard.Method.ALL && query.isBlank()) {
                    // 2.7f: este equipo guarda 90 días; lo anterior se trae de la nube (o del principal) por partes.
                    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Este equipo guarda las ventas de los últimos ${com.vitrinapos.data.History.DAYS} días.", fontSize = 13.sp, color = AppTheme.extra.muted)
                        if (noMore) Text("No hay ventas anteriores.", fontSize = 13.sp, color = AppTheme.extra.muted)
                        else OutlinedButton(onClick = {
                            scope.launch {
                                fetching = true
                                runCatching { app.repo.fetchOlderSales(cloudBefore ?: com.vitrinapos.data.History.cutoff()) }
                                    .onSuccess { (n, oldest) -> if (n == 0) noMore = true else { cloudBefore = oldest; limit = sales.size + n } }
                                    .onFailure { app.toast(it.message ?: "No se pudieron traer las ventas") }
                                fetching = false
                            }
                        }, enabled = !fetching) {
                            if (fetching) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                            Text(if (fetching) "Trayendo ventas…" else "Ver ventas anteriores")
                        }
                    }
                }
            }
            val emptyText = when {
                query.isNotBlank() -> "Ninguna venta con \"${query.trim()}\"."
                method != SalesBoard.Method.ALL -> "Ninguna venta con este filtro."
                else -> null
            }
            if (wide) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                kpis(); tools()
                val sel = sales.firstOrNull { it.id == picked } ?: sales.firstOrNull()
                Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BoardSurface(Modifier.weight(1.75f).fillMaxHeight()) {
                        Column {
                            BoardTableHead {
                                BoardHead("Venta", 0.8f); BoardHead("Hora", 1.1f); BoardHead("Cliente", 1.9f); BoardHead("Cajero", 1.1f); BoardHead("Pago", 1.9f); BoardHead("Total", 1.2f, end = true)
                            }
                            if (sales.isEmpty()) {
                                if (emptyText != null) Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(18.dp))
                                else EmptyState(Icons.AutoMirrored.Rounded.ReceiptLong, "Sin ventas en este periodo", "Las ventas que cobres aparecerán aquí.")
                            }
                            TouchLazyColumn(Modifier.fillMaxSize()) {
                                items(sales, key = { it.id }) { s -> SaleTableRow(s, s.id == sel?.id, s.id in missing, range, sym) { picked = s.id } }
                                item(key = "más") { more() }
                            }
                        }
                    }
                    if (sel != null) SaleSidePanel(sel, sel.id in missing, sym, Modifier.weight(1f).fillMaxHeight())
                }
            } else Box(Modifier.weight(1f).fillMaxWidth()) {
                TouchLazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "periodo") { rangeChips() }
                    item(key = "kpis") { kpis() }
                    item(key = "tools") { tools() }
                    if (sales.isEmpty()) item(key = "vacio") {
                        if (emptyText != null) Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 16.dp))
                        else EmptyState(Icons.AutoMirrored.Rounded.ReceiptLong, "Sin ventas en este periodo", "Las ventas que cobres aparecerán aquí.")
                    }
                    var lastDay = ""
                    sales.forEach { s ->
                        val day = Time.relativeDay(s.createdAt)
                        if (day != lastDay) {
                            lastDay = day
                            item(key = "d$day${s.id}") { Text(day.uppercase(), fontSize = 12.5.sp, fontWeight = FontWeight.Black, color = AppTheme.extra.muted, letterSpacing = 0.5.sp, modifier = Modifier.padding(top = 6.dp)) }
                        }
                        item(key = s.id) { SaleCard(s, s.id in missing, sym) { app.open(Screen.SaleDetail(s.id)) } }
                    }
                    item(key = "más") { more() }
                }
            }
        }
    }
}

@Composable
private fun SalesKpis(range: SalesBoard.Range, sum: SalesBoard.Summary, before: Long?, sym: String, wide: Boolean) {
    val dark = AppTheme.extra.isDark
    val pct = before?.let { SalesBoard.pct(sum.total, it) }
    val vs = SalesBoard.versus(range)
    val cards = listOf<@Composable (Modifier) -> Unit>(
        { m -> HeroSales(sum.total, pct, emptyList(), sym, m, null, label = SalesBoard.heroLabel(range), tag = "ventas-vendido",
            deltaText = { "${if (it >= 0) "▲" else "▼"} ${kotlin.math.abs(it)} % $vs" }) },
        { m -> ColorKpi(Icons.Rounded.Receipt, HomeColors.blueBg(), "Ventas", sum.count.toString(), null,
            if (sum.withClient > 0) "${sum.withClient} con cliente registrado" else "ninguna con cliente", m, tag = "ventas-cuantas") },
        { m -> ColorKpi(Icons.Rounded.Payments, if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF), if (wide) "Ticket promedio" else "Promedio", Money.whole(sum.average, sym), null, "por venta", m, tag = "ventas-promedio") },
        { m -> ColorKpi(Icons.Rounded.CreditCard, if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7), if (wide) "A crédito" else "Crédito", Money.whole(sum.creditTotal, sym),
            if (sum.creditTotal > 0) Color(0xFFE4572E) else null,
            if (sum.creditCount == 0) "ninguna a crédito" else "${sum.creditCount} ${if (sum.creditCount == 1) "venta" else "ventas"}" + (if (sum.creditOwed > 0) " · debe ${Money.whole(sum.creditOwed, sym)}" else " · ya cobradas"),
            m, tag = "ventas-credito") },
    )
    BoardKpis(wide, cards, heroFirst = true)
}

/** "3:58 p. m." hoy, o "28 dic · 3:58 p. m." en un periodo largo. */
private fun saleWhen(s: Sale, range: SalesBoard.Range): String =
    if (range == SalesBoard.Range.TODAY) Time.time(s.createdAt) else "${shortDayMonth(s.createdAt)} · ${Time.time(s.createdAt)}"

@Composable
private fun SaleTableRow(s: Sale, selected: Boolean, missing: Boolean, range: SalesBoard.Range, sym: String, onClick: () -> Unit) {
    val voided = s.status == SaleStatus.VOID
    BoardTableRow(selected, "venta-fila", onClick) {
        Box(Modifier.weight(0.8f)) { BoardCode("#${s.number}") }
        Text(saleWhen(s, range), Modifier.weight(1.1f), fontSize = 13.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val named = s.clientId != null || (s.clientName.isNotBlank() && s.clientName != "Consumidor final")
        Text(if (named) s.clientName else "Sin cliente", Modifier.weight(1.9f), fontSize = 14.sp, fontWeight = if (named) FontWeight.Bold else FontWeight.Normal,
            color = if (named) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(s.userName.ifBlank { "—" }, Modifier.weight(1.1f), fontSize = 13.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1.9f)) { ToneTag(if (missing && !voided) "Transferencia no llegó" else SalesBoard.payLabel(s, sym), payTone(s, missing)) }
        Text(Money.format(s.total, sym), Modifier.weight(1.2f), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp,
            color = if (voided) AppTheme.extra.muted else if (missing) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/** El detalle de la venta elegida (computadora): acciones, lo que debe con su abono, lo que se vendió y los totales. */
@Composable
private fun SaleSidePanel(s: Sale, missing: Boolean, sym: String, modifier: Modifier) {
    val app = LocalAppState.current
    val recent by app.repo.recentSales.collectAsState()
    val items by produceState(emptyList<SaleItem>(), s.id, recent) { value = app.repo.saleItems(s.id) }
    var pay by remember(s.id) { mutableStateOf(false) }
    if (pay) CreditPaymentDialog(s.clientId, s.clientName, s.id, s.balance) { n -> pay = false; if (n != null) app.open(Screen.CreditReceipt(n)) }
    val voided = s.status == SaleStatus.VOID
    BoardSurface(modifier.testTag("venta-ficha")) {
        Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
            BoardPanelHead({ NumberBadge("#${s.number}") }, "Venta #${s.number}",
                Time.relativeDay(s.createdAt) + " " + Time.time(s.createdAt) + (if (s.userName.isNotBlank()) " · ${s.userName}" else "")) {
                ToneTag(if (voided) "Anulada" else if (s.balance > 0) "Crédito" else if (s.paymentMethod == PaymentMethods.IN_DRAWER) PaymentMethods.CASH else s.paymentMethod, payTone(s, missing))
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // El ticket, compartir, anular y la nota de crédito están en la venta: un toque y se abre.
                BoardAction(Icons.Rounded.Visibility, "Ver e imprimir", main = true, Modifier.weight(1f).testTag("venta-abrir")) { app.open(Screen.SaleDetail(s.id)) }
                val canReturn = !voided && s.id > 0 && app.can(Permission.RETURNS)
                BoardAction(Icons.Rounded.Replay, "Devolver", main = false, Modifier.weight(1f).testTag("venta-devolver"), enabled = canReturn) { app.open(Screen.SaleReturn(s.id)) }
                BoardAction(Icons.Rounded.Person, "Cliente", main = false, Modifier.weight(1f), enabled = s.clientId != null) { s.clientId?.let { app.open(Screen.ClientDetail(it)) } }
            }
            if (!voided && s.balance > 0) {
                Spacer(Modifier.height(12.dp))
                val late = s.dueAt != null && s.dueAt!! < Time.startOfDay()
                BoardAlertBox("Debe ${Money.whole(s.balance, sym)}", s.clientName + (s.dueAt?.let { " · vence ${shortDayMonth(it)}" } ?: "") + if (late) " · vencida" else "",
                    if (app.can(Permission.COLLECT)) "Abono" else null, "venta-deuda", late = late) { pay = true }
            }
            if (missing && !voided) {
                Spacer(Modifier.height(12.dp))
                BoardAlertBox("La transferencia no llegó", "Revísala en Caja y bancos.", null, "venta-transferencia")
            }
            BoardSection("Lo que se vendió")
            items.forEachIndexed { i, it ->
                if (i > 0) Divider()
                BoardItemLine(it.name, "${it.qty.fmtQty()} × ${Money.whole(it.price, sym)}", Money.whole(kotlin.math.round(it.qty * it.price).toLong(), sym))
            }
            Spacer(Modifier.height(8.dp))
            val lines = buildList {
                if (s.discount > 0) add("Descuento" to "-${Money.format(s.discount, sym)}")
                add("Subtotal" to Money.format(s.total - s.tax, sym))
                add("ITBIS" to Money.format(s.tax, sym))
                if (s.giftPaid > 0) add("Con tarjeta de regalo" to Money.format(s.giftPaid, sym))
            }
            BoardTotals(lines, Money.format(s.total, sym))
            Spacer(Modifier.height(10.dp))
            if (s.clientId != null) BoardInfo(Icons.Rounded.Person, s.clientName)
        }
    }
}

/** La tarjeta de una venta en el celular. */
@Composable
private fun SaleCard(s: Sale, missing: Boolean, sym: String, onClick: () -> Unit) {
    val voided = s.status == SaleStatus.VOID
    BoardSurface(Modifier.fillMaxWidth().testTag("venta-tarjeta"), onClick = onClick, radius = 16) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoardCode("#${s.number}"); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val named = s.clientId != null || (s.clientName.isNotBlank() && s.clientName != "Consumidor final")
                    Text(if (named) s.clientName else "Sin cliente", fontWeight = FontWeight.Bold, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Time.time(s.createdAt) + (if (s.userName.isNotBlank()) " · ${s.userName}" else ""), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                Text(Money.whole(s.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, color = if (voided) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(9.dp)); Divider(); Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.label, Modifier.weight(1f), fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                ToneTag(if (missing && !voided) "Transferencia no llegó" else SalesBoard.payLabel(s, sym), payTone(s, missing))
            }
        }
    }
}
