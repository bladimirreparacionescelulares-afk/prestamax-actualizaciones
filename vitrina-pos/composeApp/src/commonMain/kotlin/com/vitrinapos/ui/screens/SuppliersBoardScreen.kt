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
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.SupplierBoard
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.purchasesOfSupplier
import com.vitrinapos.data.supplierTotals
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Payable
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme

private fun supLastBuy(ms: Long?): String {
    if (ms == null) return "—"
    val d = Time.local(ms).date
    val today = Time.local(Time.now()).date
    return when { d == today -> "Hoy"; d.toEpochDays() == today.toEpochDays() - 1 -> "Ayer"; else -> shortDayMonth(ms) }
}

private val supMonths = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

/**
 * Proveedores (maqueta aprobada maq-modulos), igual que Clientes: arriba cuántos son, cuánto les debes, cuánto les
 * compraste este mes y el principal; el buscador, los filtros y el orden; en la computadora la tabla y la ficha del
 * proveedor elegido al lado (nueva compra, lo que le debes, los productos que te vende y sus compras), y en el celular una
 * tarjeta por proveedor.
 */
@Composable
fun SuppliersBoardScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val suppliers by app.repo.suppliers.collectAsState()
    val products by app.repo.products.collectAsState()
    val payables by app.repo.openPayables.collectAsState()
    val purchases by app.repo.purchases.collectAsState()
    val totals by produceState(emptyMap<Long, SupplierBoard.Totals>(), purchases, suppliers) { value = app.repo.supplierTotals() }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(SupplierBoard.Filter.ALL) }
    var sort by rememberSaveable { mutableStateOf(SupplierBoard.Sort.MOST) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val rows = remember(suppliers, totals, products, payables) { SupplierBoard.rows(suppliers, totals, products, payables) }
    val shown = remember(rows, filter, query, sort) { SupplierBoard.shown(rows, filter, query, sort) }
    val sum = remember(rows) { SupplierBoard.summary(rows) }
    val files = rememberFileExchange()

    fun export() {
        val head = listOf("Nombre", "Contacto", "Teléfono", "RNC o documento", "Correo", "Dirección", "Productos", "Bajo mínimo", "Compras", "Comprado este año", "Última compra", "Le debes")
        val data = shown.map { r -> listOf(r.s.name, r.s.contact, r.s.phone, r.s.docId, r.s.email, r.s.address, r.products.toString(), r.low.toString(), r.buys.toString(),
            Money.plain(r.year), r.t?.lastAt?.let { Time.date(it) } ?: "", Money.plain(r.owed)) }
        files.saveAs("Proveedores.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Proveedores" to listOf(head) + data))) }) { ok -> if (ok) app.toast("Proveedores exportados") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        val phoneSel = if (wide) null else picked?.let { id -> rows.firstOrNull { it.s.id == id } }
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Proveedores", subtitle = "${suppliers.size} registrados", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                // Envases retornables (74): cascos y botellas con depósito, el camión y el conteo.
                if (app.extraShown(com.vitrinapos.data.ExtraModule.ENVASES)) TextButton(onClick = { app.open(Screen.Envases) }, modifier = Modifier.testTag("abrir-envases")) { Text("🍺 Envases", fontWeight = FontWeight.Bold) }
                if (wide) {
                    BoardTopButton(Icons.Rounded.GridOn, "Exportar", "proveedores-exportar") { export() }
                    Spacer(Modifier.width(8.dp))
                    BoardTopButton(Icons.Rounded.Add, "Proveedor", "proveedores-nuevo", cta = true) { app.open(Screen.SupplierForm()) }
                } else if (suppliers.isNotEmpty()) SquareIconButton(Icons.Rounded.GridOn, "Exportar proveedores") { export() }
            }
            val tools: @Composable () -> Unit = {
                val chips: @Composable () -> Unit = {
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        BoardChip("Todos", rows.size, filter == SupplierBoard.Filter.ALL, "proveedores-todos") { filter = SupplierBoard.Filter.ALL }
                        val owe = SupplierBoard.count(rows, SupplierBoard.Filter.OWE)
                        if (owe > 0 || filter == SupplierBoard.Filter.OWE) BoardChip("🧾 Les debo", owe, filter == SupplierBoard.Filter.OWE, "proveedores-debo") { filter = SupplierBoard.Filter.OWE }
                        val low = SupplierBoard.count(rows, SupplierBoard.Filter.LOW)
                        if (low > 0 || filter == SupplierBoard.Filter.LOW) BoardChip("📉 Productos bajos", low, filter == SupplierBoard.Filter.LOW, "proveedores-bajos") { filter = SupplierBoard.Filter.LOW }
                        BoardChip("💤 Sin compras", SupplierBoard.count(rows, SupplierBoard.Filter.NONE), filter == SupplierBoard.Filter.NONE, "proveedores-sin-compras") { filter = SupplierBoard.Filter.NONE }
                        if (!wide) SupplierSortPicker(sort) { sort = it }
                    }
                }
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchBox(query, { query = it }, "Nombre, contacto, teléfono o RNC", Modifier.width(300.dp)); Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) { chips() }
                    Spacer(Modifier.width(8.dp)); SupplierSortPicker(sort) { sort = it }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SearchBox(query, { query = it }, "Nombre, teléfono o RNC", Modifier.fillMaxWidth()); chips() }
            }
            val emptyText = if (query.isNotBlank()) "Ningún proveedor con \"${query.trim()}\"." else "Ningún proveedor en este filtro."
            if (suppliers.isEmpty()) {
                EmptyState(Icons.Rounded.LocalShipping, "Sin proveedores", "Registra a quién le compras para saber qué te surte cada uno.") {
                    Button(onClick = { app.open(Screen.SupplierForm()) }) { Text("Nuevo proveedor") }
                }
            } else if (wide) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SupplierKpis(sum, sym, wide = true); tools()
                val sel = shown.firstOrNull { it.s.id == picked } ?: shown.firstOrNull()
                Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BoardSurface(Modifier.weight(1.75f).fillMaxHeight()) {
                        Column {
                            BoardTableHead {
                                BoardHead("Proveedor", 2.3f); BoardHead("Productos", 1.2f); BoardHead("Última", 0.9f); BoardHead("Este año", 1.2f, end = true); BoardHead("Estado", 1.8f, end = true)
                            }
                            if (shown.isEmpty()) Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(18.dp))
                            TouchLazyColumn(Modifier.fillMaxSize()) {
                                items(shown, key = { it.s.id }) { r ->
                                    BoardTableRow(r.s.id == sel?.s?.id, "proveedor-fila", { picked = r.s.id }) {
                                        Row(Modifier.weight(2.3f).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Avatar(r.s.name, 40.dp, square = true); Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(r.s.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(listOf(r.s.contact, r.s.phone).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Sin contacto" }, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Row(Modifier.weight(1.2f), verticalAlignment = Alignment.CenterVertically) {
                                            Text(r.products.toString(), fontSize = 14.sp, color = if (r.products == 0) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface)
                                            if (r.low > 0) { Spacer(Modifier.width(6.dp)); ToneTag("${r.low} ${if (r.low == 1) "bajo" else "bajos"}", BoardTone.ORANGE) }
                                        }
                                        Text(supLastBuy(r.t?.lastAt), Modifier.weight(0.9f), fontSize = 14.sp, color = AppTheme.extra.muted)
                                        Text(if (r.year > 0) Money.whole(r.year, sym) else "—", Modifier.weight(1.2f), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1)
                                        Row(Modifier.weight(1.8f), horizontalArrangement = Arrangement.End) { SupplierStateTag(r, sym) }
                                    }
                                }
                            }
                        }
                    }
                    if (sel != null) SupplierSidePanel(sel, sym, Modifier.weight(1f).fillMaxHeight())
                }
            } else if (phoneSel != null) {
                // En el celular, la ficha del proveedor ocupa la pantalla; atrás vuelve a la lista.
                com.vitrinapos.platform.PlatformBackHandler(enabled = true) { picked = null }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { picked = null }, modifier = Modifier.testTag("proveedor-volver")) { Text("‹ Todos los proveedores", fontWeight = FontWeight.Bold) }
                }
                SupplierSidePanel(phoneSel, sym, Modifier.weight(1f).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
            } else Box(Modifier.weight(1f).fillMaxWidth()) {
                TouchLazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "kpis") { SupplierKpis(sum, sym, wide = false) }
                    item(key = "tools") { tools() }
                    if (shown.isEmpty()) item(key = "vacio") { Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 16.dp)) }
                    items(shown, key = { it.s.id }) { r -> SupplierCard(r, sym) { picked = r.s.id } }
                }
            }
        }
        if (!wide && suppliers.isNotEmpty() && phoneSel == null) BoardFab("Proveedor", "proveedores-fab") { app.open(Screen.SupplierForm()) }
    }
}

@Composable
private fun SupplierSortPicker(sort: SupplierBoard.Sort, onPick: (SupplierBoard.Sort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.extra.line),
            modifier = Modifier.height(40.dp).testTag("proveedores-ordenar")) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { Text("Ordenar: ${sort.label} ▾", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1) }
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            SupplierBoard.Sort.entries.forEach { s ->
                DropdownMenuItem(text = { Text(s.label, fontWeight = if (s == sort) FontWeight.Bold else FontWeight.Normal) }, onClick = { open = false; onPick(s) })
            }
        }
    }
}

@Composable
private fun SupplierStateTag(r: SupplierBoard.Row, sym: String) {
    when {
        r.owed > 0 -> ToneTag("Debes ${Money.whole(r.owed, sym)}", if (r.late) BoardTone.RED else BoardTone.ORANGE)
        r.none -> ToneTag("Sin compras", BoardTone.GRAY)
        else -> ToneTag("Al día", BoardTone.GREEN)
    }
}

@Composable
private fun SupplierKpis(sum: SupplierBoard.Summary, sym: String, wide: Boolean) {
    val dark = AppTheme.extra.isDark
    val cards = listOf<@Composable (Modifier) -> Unit>(
        { m -> ColorKpi(Icons.Rounded.LocalShipping, if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF), "Proveedores", sum.count.toString(), null,
            "${sum.withProducts} ${if (sum.withProducts == 1) "producto" else "productos"} con proveedor", m, tag = "proveedores-cuantos") },
        { m -> ColorKpi(Icons.Rounded.ReceiptLong, if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7), "Les debes", Money.whole(sum.owed, sym), if (sum.owed > 0) Color(0xFFE4572E) else null,
            if (sum.owing == 0) "no le debes a nadie" else "${sum.owing} ${if (sum.owing == 1) "proveedor" else "proveedores"}" + (sum.nextDue?.let { " · ${SupplierBoard.dueText(it)}" }.orEmpty()),
            m, subColor = if (sum.late > 0) AppTheme.extra.danger else null, tag = "proveedores-debes") },
        { m -> ColorKpi(Icons.Rounded.Inventory2, HomeColors.blueBg(), if (wide) "Compraste este mes" else "Este mes", Money.whole(sum.month, sym), null,
            "en ${sum.monthBuys} ${if (sum.monthBuys == 1) "compra" else "compras"}", m, tag = "proveedores-mes") },
        { m -> ColorKpi(Icons.Rounded.Star, HomeColors.yellowBg(), "Principal", sum.main?.s?.name ?: "—", null,
            sum.main?.let { "${Money.whole(it.month, sym)} este mes" } ?: "sin compras este mes", m, subColor = if (sum.main != null) AppTheme.extra.ok else null, tag = "proveedores-principal") },
    )
    BoardKpis(wide, cards)
}

/** La ficha del proveedor elegido (computadora). */
@Composable
private fun SupplierSidePanel(r: SupplierBoard.Row, sym: String, modifier: Modifier) {
    val app = LocalAppState.current
    val s = r.s
    val products by app.repo.products.collectAsState()
    val payables by app.repo.openPayables.collectAsState()
    val purchases by app.repo.purchases.collectAsState()
    val last by produceState(emptyList<com.vitrinapos.db.Purchase>(), s.id, purchases) { value = app.repo.purchasesOfSupplier(s.id, 3) }
    val mine = remember(products, s.id) {
        products.filter { it.active == 1L && it.supplierId == s.id }.sortedWith(compareByDescending<com.vitrinapos.db.Product> { SupplierBoard.isLow(it) }.thenBy { it.name.lowercase() })
    }
    val firstOpen = remember(payables, s.id) { payables.filter { it.supplierId == s.id && it.balance > 0 }.minByOrNull { it.dueAt ?: Long.MAX_VALUE } }
    var paying by remember(s.id) { mutableStateOf<Payable?>(null) }
    paying?.let { PayPayableDialog(it) { paying = null } }
    BoardSurface(modifier.testTag("proveedor-ficha")) {
        Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
            val d = Time.local(s.createdAt).date
            BoardPanelHead({ Avatar(s.name, 54.dp, square = true) }, s.name,
                listOf(s.docId.takeIf { it.isNotBlank() }?.let { "RNC $it" }, "desde ${supMonths[d.monthNumber - 1]} ${d.year}").filterNotNull().joinToString(" · "))
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoardAction(Icons.Rounded.MoveToInbox, "Nueva compra", main = true, Modifier.weight(1.2f).testTag("proveedor-compra"), enabled = app.can(Permission.PURCHASES)) { app.open(Screen.StockEntry(s.id)) }
                val number = whatsappNumber(s.phone, app.settings.whatsappCountry)
                BoardAction(Icons.AutoMirrored.Rounded.Chat, "WhatsApp", main = false, Modifier.weight(1f), enabled = number != null) {
                    if (number != null && !app.platform.openUrl("https://wa.me/$number")) app.toast("No se pudo abrir WhatsApp")
                }
                BoardAction(Icons.Rounded.Edit, "Editar", main = false, Modifier.weight(1f)) { app.open(Screen.SupplierForm(s.id)) }
            }
            if (firstOpen != null) {
                Spacer(Modifier.height(12.dp))
                val more = r.openCount - 1
                BoardAlertBox("Le debes ${Money.whole(r.owed, sym)}",
                    listOf(firstOpen.docNumber.takeIf { it.isNotBlank() }?.let { "Factura $it" } ?: firstOpen.concept, firstOpen.dueAt?.let { SupplierBoard.dueText(it) }, if (more > 0) "y $more más" else null)
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                    if (app.can(Permission.PURCHASES)) "Pagar" else null, "proveedor-deuda", buttonColor = MaterialTheme.colorScheme.primary, late = r.late) { paying = firstOpen }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoardNum("Comprado este año", Money.whole(r.year, sym), Modifier.weight(1f)); BoardNum("Compras", r.buys.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoardNum("Promedio", Money.whole(r.average, sym), Modifier.weight(1f)); BoardNum("Productos", r.products.toString(), Modifier.weight(1f))
            }
            BoardSection("Productos que te vende", if (r.low > 0 && app.allows(Screen.Reorder)) "Pedido sugerido" else null, "proveedor-pedido") { app.open(Screen.Reorder) }
            if (mine.isEmpty()) Text("Ningún producto tiene a este proveedor. Elígelo en la ficha del producto.", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
            mine.take(6).forEachIndexed { i, p ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Costo ${Money.whole(p.cost, sym)}" + if (p.trackStock == 1L) " · quedan ${p.stock.fmtQty()}" else "", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    if (p.trackStock == 1L) { Spacer(Modifier.width(8.dp)); when { p.stock < 0 -> ToneTag("En negativo", BoardTone.RED); SupplierBoard.isLow(p) -> ToneTag(if (p.stock <= 0) "Agotado" else "Bajo mínimo", if (p.stock <= 0) BoardTone.RED else BoardTone.ORANGE); else -> ToneTag("Bien", BoardTone.GREEN) } }
                }
            }
            if (mine.size > 6) Text("y ${mine.size - 6} más", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp))
            BoardSection("Últimas compras", if (r.buys > 3) "Ver todas" else null, "proveedor-compras") { app.open(Screen.Purchases) }
            if (last.isEmpty()) Text("Todavía no le has comprado.", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
            last.forEachIndexed { i, p ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Compra #${p.number}" + if (p.ncf.isNotBlank()) " · ${p.ncf}" else "", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${supLastBuy(p.createdAt)} · ${p.paymentMethod.lowercase()}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Text(Money.whole(p.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            BoardInfo(Icons.Rounded.Phone, listOf(s.phone, s.contact).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null })
            BoardInfo(Icons.Rounded.Mail, s.email.ifBlank { null })
            BoardInfo(Icons.Rounded.LocationOn, s.address.ifBlank { null })
            if (s.notes.isNotBlank()) BoardInfo(Icons.Rounded.Badge, s.notes)
        }
    }
}

/** La tarjeta de un proveedor en el celular. */
@Composable
private fun SupplierCard(r: SupplierBoard.Row, sym: String, onClick: () -> Unit) {
    BoardSurface(Modifier.fillMaxWidth().testTag("proveedor-tarjeta"), onClick = onClick, radius = 16) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp)) { Avatar(r.s.name, 44.dp, square = true) }; Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.s.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(r.s.contact, r.s.phone).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Sin contacto" }, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                SupplierStateTag(r, sym)
            }
            if (r.products > 0 || !r.none) {
                Spacer(Modifier.height(9.dp)); Divider(); Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull("${r.products} ${if (r.products == 1) "producto" else "productos"}", if (r.low > 0) "${r.low} ${if (r.low == 1) "bajo" else "bajos"}" else null,
                        r.t?.lastAt?.let { "última ${supLastBuy(it).lowercase()}" }).joinToString(" · "),
                        Modifier.weight(1f), fontSize = 13.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r.year > 0) Text(Money.whole(r.year, sym), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }
            }
        }
    }
}
