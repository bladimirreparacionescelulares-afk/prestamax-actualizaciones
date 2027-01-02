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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.SetMeal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PurchaseBoard
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.purchaseBoard
import com.vitrinapos.data.purchasesTotal
import com.vitrinapos.db.Payable
import com.vitrinapos.db.Purchase
import com.vitrinapos.db.PurchaseOrder
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

/** "Hoy", "Ayer" o "18 dic". */
private fun buyDay(ms: Long): String {
    val d = Time.local(ms).date.toEpochDays()
    val today = Time.local(Time.now()).date.toEpochDays()
    return when (d) { today -> "Hoy"; today - 1 -> "Ayer"; else -> shortDayMonth(ms) }
}

private fun units(lines: List<PurchaseBoard.Line>): String {
    val n = lines.size
    return "$n · ${lines.sumOf { it.qty }.fmtQty()} und."
}

/**
 * Compras (maqueta aprobada maq-modulos): el mes con sus flechas, cuánto compraste contra el mes anterior, las compras,
 * el ITBIS de compras y lo comprado a crédito; los filtros, la búsqueda y en la computadora la tabla con la ficha de la
 * compra elegida al lado. Se quedan como estaban: recibir con el escáner, la carne, los pedidos por recibir y la compra
 * completa (donde se anula o se deshace).
 */
@Composable
fun PurchasesBoardScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val tax = app.settings.taxName
    val all by app.repo.purchases.collectAsState()
    val orders by app.repo.purchaseOrders.collectAsState()
    val open by app.repo.openPayables.collectAsState()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var offset by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(PurchaseBoard.Filter.ALL) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    var removing by remember { mutableStateOf<PurchaseOrder?>(null) }
    val month = remember(offset) { PurchaseBoard.month(offset) }
    val data by produceState<Pair<List<Purchase>, Map<Long, List<PurchaseBoard.Line>>>?>(null, month, all) { value = app.repo.purchaseBoard(month.from, month.to) }
    val prev by produceState(0L, offset, all) { val (a, b) = PurchaseBoard.prevRange(offset); value = app.repo.purchasesTotal(a, b) }
    val list = data?.first.orEmpty()
    val lines = data?.second.orEmpty()
    val shown = remember(list, lines, filter, query) { PurchaseBoard.shown(list, lines, filter, query) }
    val sum = remember(list, lines, open, prev) { PurchaseBoard.summary(list, lines, open, prev) }
    val files = rememberFileExchange()
    val canBuy = app.can(Permission.PURCHASES)

    fun export() {
        val head = listOf("Compra", "Fecha de la factura", "Proveedor", "RNC", "NCF", "Productos", "Unidades", "Pago", "Subtotal", tax, "Total", "Estado")
        val rows = shown.map { p ->
            val ls = lines[p.id].orEmpty()
            listOf(p.number.toString(), Time.date(p.docDate), p.supplierName, p.supplierRnc, p.ncf, ls.size.toString(), ls.sumOf { it.qty }.fmtQty(), p.paymentMethod,
                Money.plain(p.subtotal), Money.plain(p.tax), Money.plain(p.total), if (PurchaseBoard.ok(p)) "OK" else "Anulada")
        }
        files.saveAs("Compras ${PurchaseBoard.monthName(month)}.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Compras" to listOf(head) + rows))) }) { ok -> if (ok) app.toast("Compras exportadas") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        val phoneSel = if (wide) null else picked?.let { id -> list.firstOrNull { it.id == id } }
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Compras", subtitle = "${PurchaseBoard.monthName(month)} · ${sum.count} ${if (sum.count == 1) "compra" else "compras"}" +
                (if (orders.isNotEmpty()) " · ${orders.size} por recibir" else ""), onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (wide) {
                    MonthPicker(month, offset, { offset = it })
                    Spacer(Modifier.width(8.dp))
                    BoardTopButton(Icons.Rounded.QrCodeScanner, "Recibir con el escáner", "compras-escaner") { app.open(Screen.ReceiveGoods()) }
                    Spacer(Modifier.width(8.dp))
                    BoardTopButton(Icons.Rounded.GridOn, "Excel", "compras-excel") { export() }
                    Spacer(Modifier.width(8.dp))
                    BoardTopButton(Icons.Rounded.Add, "Nueva compra", "compras-nueva", cta = true) { app.open(Screen.StockEntry()) }
                } else {
                    SquareIconButton(Icons.Rounded.QrCodeScanner, "Recibir mercancía con el escáner") { app.open(Screen.ReceiveGoods()) }
                    if (list.isNotEmpty()) SquareIconButton(Icons.Rounded.GridOn, "Exportar compras") { export() }
                }
            }
            val tools: @Composable () -> Unit = {
                val chips: @Composable () -> Unit = {
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PurchaseBoard.Filter.entries.forEach { f ->
                            val n = PurchaseBoard.count(list, f)
                            if (f == PurchaseBoard.Filter.ALL || n > 0 || filter == f) BoardChip(f.label, n, filter == f, "compras-${f.name.lowercase()}") { filter = f }
                        }
                    }
                }
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchBox(query, { query = it }, "Proveedor, NCF o producto", Modifier.width(300.dp)); Spacer(Modifier.width(10.dp)); Box(Modifier.weight(1f)) { chips() }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SearchBox(query, { query = it }, "Proveedor, NCF o producto", Modifier.fillMaxWidth()); chips() }
            }
            val extras: @Composable () -> Unit = { PurchaseExtras(orders, wide) { removing = it } }
            val emptyText = when {
                query.isNotBlank() -> "Ninguna compra con \"${query.trim()}\"."
                list.isEmpty() -> "No hay compras en ${PurchaseBoard.monthShort(month)}."
                else -> "Ninguna compra en este filtro."
            }
            if (all.isEmpty() && orders.isEmpty()) {
                EmptyState(Icons.Rounded.MoveToInbox, "Sin compras", "Registra la mercancía que te llega con su factura (NCF) y el costo se actualiza solo.") {
                    Button(onClick = { app.open(Screen.StockEntry()) }) { Text("Nueva compra") }
                }
            } else if (wide) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PurchaseKpis(sum, month, offset, sym, tax, wide = true)
                extras()
                tools()
                val sel = shown.firstOrNull { it.id == picked } ?: shown.firstOrNull()
                Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BoardSurface(Modifier.weight(1.75f).fillMaxHeight()) {
                        Column {
                            BoardTableHead {
                                BoardHead("Fecha", 0.7f); BoardHead("Proveedor", 1.7f); BoardHead("NCF", 1.6f); BoardHead("Productos", 1.0f); BoardHead("Pago", 1.5f); BoardHead("Total", 1.5f, end = true)
                            }
                            if (shown.isEmpty()) Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(18.dp))
                            TouchLazyColumn(Modifier.fillMaxSize()) {
                                items(shown, key = { it.id }) { p ->
                                    val pay = open.firstOrNull { it.purchaseId == p.id && it.balance > 0 }
                                    BoardTableRow(p.id == sel?.id, "compra-fila", { picked = p.id }) {
                                        Text(buyDay(p.docDate), Modifier.weight(0.7f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Column(Modifier.weight(1.7f).padding(end = 8.dp)) {
                                            Text(p.supplierName.ifBlank { "Sin proveedor" }, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Compra #${p.number}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                        }
                                        Box(Modifier.weight(1.6f)) { if (p.ncf.isNotBlank()) BoardCode(p.ncf) else ToneTag("Sin NCF", BoardTone.YELLOW) }
                                        Text(units(lines[p.id].orEmpty()), Modifier.weight(1.0f).padding(start = 6.dp), fontSize = 13.5.sp, color = AppTheme.extra.muted)
                                        Box(Modifier.weight(1.5f)) { PurchasePayTag(p, pay, short = true) }
                                        Text(Money.format(p.total, sym), Modifier.weight(1.5f), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1,
                                            color = if (PurchaseBoard.ok(p)) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
                                    }
                                }
                            }
                        }
                    }
                    if (sel != null) PurchaseSidePanel(sel, lines[sel.id].orEmpty(), open.firstOrNull { it.purchaseId == sel.id && it.balance > 0 }, sym, tax, Modifier.weight(1f).fillMaxHeight())
                    else BoardSurface(Modifier.weight(1f).fillMaxHeight()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("Elige una compra para ver lo que llegó.", color = AppTheme.extra.muted, textAlign = TextAlign.Center)
                        }
                    }
                }
            } else if (phoneSel != null) {
                com.vitrinapos.platform.PlatformBackHandler(enabled = true) { picked = null }
                androidx.compose.material3.TextButton(onClick = { picked = null }, modifier = Modifier.padding(horizontal = 8.dp).testTag("compra-volver")) { Text("‹ Todas las compras", fontWeight = FontWeight.Bold) }
                PurchaseSidePanel(phoneSel, lines[phoneSel.id].orEmpty(), open.firstOrNull { it.purchaseId == phoneSel.id && it.balance > 0 }, sym, tax,
                    Modifier.weight(1f).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
            } else Box(Modifier.weight(1f).fillMaxWidth()) {
                TouchLazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "mes") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { MonthPicker(month, offset, { offset = it }) } }
                    item(key = "kpis") { PurchaseKpis(sum, month, offset, sym, tax, wide = false) }
                    item(key = "extras") { extras() }
                    item(key = "tools") { tools() }
                    if (shown.isEmpty()) item(key = "vacio") { Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 16.dp)) }
                    items(shown, key = { it.id }) { p -> PurchaseCard(p, lines[p.id].orEmpty(), open.firstOrNull { it.purchaseId == p.id && it.balance > 0 }, sym) { picked = p.id } }
                }
            }
        }
        if (!wide && phoneSel == null && (all.isNotEmpty() || orders.isNotEmpty()) && canBuy) BoardFab("Nueva compra", "compras-fab") { app.open(Screen.StockEntry()) }
    }
    removing?.let { o ->
        com.vitrinapos.ui.components.ConfirmDialog(
            "¿Quitar el pedido?", "El pedido a ${o.supplierName.ifBlank { "este proveedor" }} se quita. No cambia nada del inventario.", "Quitar",
            onConfirm = { removing = null; scope.launch { runCatching { app.repo.deletePurchaseOrder(o.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } },
            onDismiss = { removing = null },
        )
    }
}

/** ‹ Diciembre 2026 › */
@Composable
private fun MonthPicker(month: PurchaseBoard.Month, offset: Int, onOffset: (Int) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.extra.line),
        modifier = Modifier.height(40.dp).testTag("compras-mes")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.TextButton(onClick = { onOffset(offset + 1) }, modifier = Modifier.testTag("compras-mes-antes")) { Text("‹", fontSize = 18.sp, fontWeight = FontWeight.Black) }
            Text(PurchaseBoard.monthName(month), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, modifier = Modifier.widthIn(min = 120.dp), textAlign = TextAlign.Center, maxLines = 1)
            androidx.compose.material3.TextButton(enabled = offset > 0, onClick = { onOffset(offset - 1) }, modifier = Modifier.testTag("compras-mes-despues")) { Text("›", fontSize = 18.sp, fontWeight = FontWeight.Black) }
        }
    }
}

@Composable
private fun PurchasePayTag(p: Purchase, pay: Payable?, short: Boolean = false) {
    when {
        !PurchaseBoard.ok(p) -> ToneTag("Anulada", BoardTone.RED)
        pay != null -> ToneTag("Crédito" + (pay.dueAt?.let { (if (short) " · " else " · vence ") + shortDayMonth(it) } ?: ""), if ((pay.dueAt ?: Long.MAX_VALUE) < Time.now()) BoardTone.RED else BoardTone.ORANGE)
        PurchaseBoard.credit(p) -> ToneTag("Crédito · pagada", BoardTone.GREEN)
        else -> ToneTag(p.paymentMethod.ifBlank { "Contado" }, BoardTone.GRAY)
    }
}

/** Pedidos por recibir (63) y la carne (carnicería): se quedan como estaban, arriba de la lista. */
@Composable
private fun PurchaseExtras(orders: List<PurchaseOrder>, wide: Boolean, onRemove: (PurchaseOrder) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val meat = app.meatShown()
    val pieces = if (meat) com.vitrinapos.data.Butcher.pending(app.repo.products.collectAsState().value).size else 0
    if (orders.isEmpty() && !meat) return
    Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (meat) {
            BoardTopButton(Icons.Rounded.SetMeal, "Recibir carne", "compras-carne") { app.open(Screen.MeatIntake) }
            if (pieces > 0) BoardTopButton(Icons.Rounded.Inventory2, "Despiezar · $pieces", "compras-despiezar") { app.open(Screen.MeatPieces) }
        }
        orders.forEach { o ->
            val ls = com.vitrinapos.data.SupplierOrders.parse(o.lines)
            val receiving = com.vitrinapos.data.Receiving.parse(o.receiving)
            Surface(onClick = { app.open(Screen.ReceiveGoods(o.id)) }, shape = RoundedCornerShape(14.dp), color = AppTheme.extra.okSoft,
                modifier = Modifier.widthIn(min = 240.dp, max = if (wide) 340.dp else 300.dp).testTag("compras-pedido")) {
                Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text((if (ls.isEmpty()) "Sin pedido" else "Pedido #${o.id}") + " · ${o.supplierName.ifBlank { com.vitrinapos.data.SupplierOrders.NO_SUPPLIER }}",
                            fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(if (ls.isEmpty()) "" else "${ls.size} ${if (ls.size == 1) "producto" else "productos"}",
                            if (ls.isEmpty()) "" else "≈ ${Money.whole(ls.sumOf { kotlin.math.round(it.qty * it.cost).toLong() }, sym)}", "del ${shortDayMonth(o.createdAt)}").filter { it.isNotBlank() }.joinToString(" · "),
                            fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                        Text(receiving?.let { com.vitrinapos.data.Receiving.progressText(it) } ?: "Toca para recibirlo cuando llegue", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            color = if (receiving != null) AppTheme.extra.warn else AppTheme.extra.ok, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onRemove(o) }) { Icon(Icons.Rounded.Delete, "Quitar pedido", tint = AppTheme.extra.muted) }
                }
            }
        }
    }
}

@Composable
private fun PurchaseKpis(sum: PurchaseBoard.Summary, month: PurchaseBoard.Month, offset: Int, sym: String, tax: String, wide: Boolean) {
    val dark = AppTheme.extra.isDark
    val before = PurchaseBoard.month(offset + 1)
    val vs = "vs. ${PurchaseBoard.monthShort(before)}" + if (offset == 0) " a la fecha" else ""
    val cards = listOf<@Composable (Modifier) -> Unit>(
        { m -> HeroSales(sum.total, sum.pct, emptyList(), sym, m, null, label = if (offset == 0) "Compraste este mes" else "Compraste en ${PurchaseBoard.monthShort(month)}", tag = "compras-total",
            deltaText = { "${if (it >= 0) "▲" else "▼"} ${kotlin.math.abs(it)} % $vs" }) },
        { m -> ColorKpi(Icons.Rounded.MoveToInbox, HomeColors.blueBg(), "Compras", sum.count.toString(), null, "${sum.units.fmtQty()} unidades recibidas", m, tag = "compras-cuantas") },
        { m -> ColorKpi(Icons.Rounded.Calculate, if (dark) Color(0xFF2C2440) else Color(0xFFF1ECFB), if (wide) "$tax de compras" else tax, Money.whole(sum.tax, sym), null,
            "va en el 606 · ${sum.withNcf} con NCF", m, tag = "compras-itbis") },
        { m -> ColorKpi(Icons.Rounded.ReceiptLong, if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7), "A crédito", Money.whole(sum.creditTotal, sym), if (sum.creditOpen > 0) Color(0xFFE4572E) else null,
            when {
                sum.creditTotal == 0L -> "ninguna a crédito"
                sum.creditOpen == 0 -> "ya pagadas"
                else -> "${sum.creditOpen} por pagar" + (sum.nextDue?.let { " · ${com.vitrinapos.data.SupplierBoard.dueText(it)}" }.orEmpty())
            }, m, tag = "compras-credito") },
    )
    BoardKpis(wide, cards, heroFirst = true)
}

/** La ficha de la compra elegida: lo que llegó, los totales, pagar si se debe y ver la compra completa. */
@Composable
private fun PurchaseSidePanel(p: Purchase, lines: List<PurchaseBoard.Line>, pay: Payable?, sym: String, tax: String, modifier: Modifier) {
    val app = LocalAppState.current
    var paying by remember(p.id) { mutableStateOf<Payable?>(null) }
    paying?.let { PayPayableDialog(it) { paying = null } }
    BoardSurface(modifier.testTag("compra-ficha")) {
        Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
            BoardPanelHead({ Avatar(p.supplierName.ifBlank { "?" }, 54.dp, square = true) }, p.supplierName.ifBlank { "Sin proveedor" },
                listOf("Compra #${p.number}", buyDay(p.docDate), p.userName.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · "))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (p.ncf.isNotBlank()) BoardCode("NCF ${p.ncf}") else ToneTag("Sin NCF", BoardTone.YELLOW)
                PurchasePayTag(p, pay)
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pay != null) BoardAction(Icons.Rounded.Payments, "Pagar", main = true, Modifier.weight(1f).testTag("compra-pagar"), enabled = app.can(Permission.PURCHASES)) { paying = pay }
                BoardAction(Icons.Rounded.Visibility, "Ver la compra", main = pay == null, Modifier.weight(1f).testTag("compra-abrir")) { app.open(Screen.PurchaseDetail(p.id)) }
            }
            if (pay != null) {
                Spacer(Modifier.height(12.dp))
                BoardAlertBox("Debes ${Money.whole(pay.balance, sym)}", listOfNotNull(pay.dueAt?.let { com.vitrinapos.data.SupplierBoard.dueText(it) },
                    if (pay.balance < pay.amount) "pagaste ${Money.whole(pay.amount - pay.balance, sym)}" else null).joinToString(" · ").ifBlank { "a crédito" },
                    null, "compra-deuda", late = (pay.dueAt ?: Long.MAX_VALUE) < Time.now())
            }
            if (!PurchaseBoard.ok(p)) {
                Spacer(Modifier.height(12.dp))
                BoardAlertBox("Compra anulada", "La mercancía salió del inventario.", null, "compra-anulada", late = true)
            }
            BoardSection("Lo que llegó")
            lines.forEach { l -> BoardItemLine(l.name, "${l.qty.fmtQty()} × ${Money.format(l.unitCost, sym)}", Money.whole(kotlin.math.round(l.qty * l.unitCost).toLong(), sym)) }
            if (lines.isEmpty()) Text("Sin productos.", color = AppTheme.extra.muted, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            BoardTotals(listOf("Subtotal" to Money.format(p.subtotal, sym), tax to Money.format(p.tax, sym)), Money.format(p.total, sym))
            Spacer(Modifier.height(10.dp))
            Text(if (PurchaseBoard.ok(p)) "El costo de cada producto se actualizó solo con esta compra. Para anularla, ábrela." else "Pago: ${p.paymentMethod}",
                fontSize = 12.5.sp, color = AppTheme.extra.muted)
            if (p.note.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text("Nota: ${p.note}", fontSize = 12.5.sp, color = AppTheme.extra.muted) }
        }
    }
}

/** La tarjeta de una compra en el celular. */
@Composable
private fun PurchaseCard(p: Purchase, lines: List<PurchaseBoard.Line>, pay: Payable?, sym: String, onClick: () -> Unit) {
    BoardSurface(Modifier.fillMaxWidth().testTag("compra-tarjeta"), onClick = onClick, radius = 16) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp)) { Avatar(p.supplierName.ifBlank { "?" }, 44.dp, square = true) }; Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.supplierName.ifBlank { "Sin proveedor" }, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${buyDay(p.docDate)} · ${p.ncf.ifBlank { "sin NCF" }}", fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Text(Money.whole(p.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = if (PurchaseBoard.ok(p)) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val n = lines.size
                Text("$n ${if (n == 1) "producto" else "productos"} · ${lines.sumOf { it.qty }.fmtQty()} und.", Modifier.weight(1f), fontSize = 13.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
                PurchasePayTag(p, pay)
            }
        }
    }
}
