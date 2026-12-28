package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Warehouse
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.TransferLine
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Branch
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Almacenes =================

/** Lo que conviene pasar de un almacén a un lugar que vende para llegar al mínimo. */
data class StockHint(val product: Product, val from: Branch, val to: Branch, val qty: Double)

private fun hints(products: List<Product>, places: List<Branch>, stock: Map<Long, Map<Long, Double>>): Map<Long, StockHint> {
    val stores = places.filter { it.warehouse == 0L }
    val depots = places.filter { it.warehouse == 1L }
    if (depots.isEmpty()) return emptyMap()
    val out = HashMap<Long, StockHint>()
    for (p in products) {
        if (p.minStock <= 0) continue
        val s = stock[p.id] ?: continue
        for (st in stores) {
            val have = s[st.id] ?: 0.0
            if (have >= p.minStock) continue
            val depot = depots.maxByOrNull { s[it.id] ?: 0.0 } ?: continue
            val there = s[depot.id] ?: 0.0
            if (there <= 0) continue
            out[p.id] = StockHint(p, depot, st, minOf(p.minStock - have, there))
            break
        }
    }
    return out
}

/** Almacenes y sucursales: qué hay en cada lugar, su valor y qué conviene pasar a la tienda. */
@Composable
fun WarehousesScreen(initialTab: Int = 0) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val branches by app.repo.branches.collectAsState()
    val products by app.repo.products.collectAsState()
    val places = branches.filter { it.active == 1L }
    val stock by produceState(emptyMap<Long, Map<Long, Double>>(), products, branches) { value = app.repo.stockByPlace() }
    var query by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val tracked = products.filter { it.trackStock == 1L }
    val hint = remember(tracked, places, stock) { hints(tracked, places, stock) }
    val canMove = app.can(Permission.ADJUST_STOCK)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Almacenes", subtitle = "${places.count { it.warehouse == 1L }} almacenes · ${places.count { it.warehouse == 0L }} que venden",
            onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (app.can(Permission.SETTINGS)) com.vitrinapos.ui.components.SquareIconButton(androidx.compose.material.icons.Icons.Rounded.Add, "Nuevo almacén", primary = true) { creating = true }
        }
        if (canMove) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (places.size > 1) Button(onClick = { app.open(Screen.MoveStock()) }, shape = RoundedCornerShape(12.dp)) { Text("Mover mercancía") }
            OutlinedButton(onClick = { app.open(Screen.StockCount) }, shape = RoundedCornerShape(12.dp)) { Text("Conteo") }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth > 900.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Una tarjeta por lugar: si vende o solo guarda, cuántos productos y cuánto vale.
                val cols = if (wide) 3 else places.size
                places.chunked(cols.coerceAtLeast(1)).forEach { row ->
                    Row(if (wide) Modifier else Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { b ->
                            val items = stock.mapNotNull { (pid, m) -> (m[b.id] ?: 0.0).takeIf { it > 1e-9 }?.let { pid to it } }
                            val byId = products.associateBy { it.id }
                            val value = items.sumOf { (pid, q) -> ((byId[pid]?.cost ?: 0L) * q).toLong() }
                            AppCard(if (wide) Modifier.weight(1f) else Modifier.width(250.dp), onClick = { app.open(Screen.BranchDetail(b.id)) }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(b.name + if (b.id == 1L) " (Principal)" else "", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    com.vitrinapos.ui.components.Pill(if (b.warehouse == 1L) "Solo guarda" else "Vende",
                                        if (b.warehouse == 1L) AppTheme.extra.warn else AppTheme.extra.ok, if (b.warehouse == 1L) AppTheme.extra.warnSoft else AppTheme.extra.okSoft)
                                }
                                Text("${items.size} productos · valor ${Money.format(value, sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
                            }
                        }
                        if (wide) repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (places.none { it.warehouse == 1L }) AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("Agrega un almacén", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("Un depósito o bodega donde guardas mercancía. No vende ni tiene caja, y no cuenta como sucursal de tu plan.", fontSize = 13.sp)
                }
                // Una sola lista a la vez: las existencias o lo que hay que pasar a la tienda.
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.vitrinapos.ui.components.FlatFilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Existencias · ${tracked.size}") }, shape = RoundedCornerShape(10.dp))
                    com.vitrinapos.ui.components.FlatFilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Para pasar a la tienda · ${hint.size}") }, shape = RoundedCornerShape(10.dp))
                }
                if (tab == 1) {
                    if (hint.isEmpty()) EmptyState(Icons.Rounded.Warehouse, "Todo al día", "Ningún producto está por debajo de su mínimo donde se vende (o no hay en el almacén para pasar).")
                    else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                        hint.values.sortedBy { it.product.fullName.lowercase() }.forEachIndexed { i, h ->
                            if (i > 0) Divider()
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(h.product.fullName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("En ${h.to.name}: ${(stock[h.product.id]?.get(h.to.id) ?: 0.0).fmtQty()} (mínimo ${h.product.minStock.fmtQty()})", fontSize = 12.sp, color = AppTheme.extra.danger)
                                    Text("Hay ${(stock[h.product.id]?.get(h.from.id) ?: 0.0).fmtQty()} en ${h.from.name}", fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                                if (canMove) OutlinedButton(onClick = { app.open(Screen.MoveStock(h.from.id, h.to.id, h.product.id, h.qty)) }, shape = RoundedCornerShape(10.dp)) {
                                    Text("Pasar ${h.qty.fmtQty()}", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
                if (tab == 0) {
                SearchBox(query, { query = it }, "Buscar producto por nombre o código", Modifier.fillMaxWidth())
                val list = tracked.filter { query.isBlank() || it.fullName.contains(query.trim(), true) || it.code.contains(query.trim(), true) }
                    .sortedBy { it.fullName.lowercase() }.take(200)
                if (list.isEmpty()) EmptyState(Icons.Rounded.Warehouse, "Sin productos", "Los productos que llevan existencias salen aquí, con lo que hay en cada lugar.")
                else if (wide) StockTable(list, places, stock, hint)
                else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    list.forEachIndexed { i, p ->
                        if (i > 0) Divider()
                        val s = stock[p.id].orEmpty()
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.fullName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(places.sumOf { s[it.id] ?: 0.0 }.fmtQty(), fontWeight = FontWeight.ExtraBold)
                            }
                            Text(places.joinToString(" · ") { "${it.name} ${(s[it.id] ?: 0.0).fmtQty()}" }, fontSize = 12.sp, color = AppTheme.extra.muted)
                            hint[p.id]?.let { h -> Text("Mínimo en ${h.to.name}: ${p.minStock.fmtQty()} · pasar ${h.qty.fmtQty()} de ${h.from.name}", fontSize = 12.sp, color = AppTheme.extra.danger,
                                modifier = if (canMove) Modifier.clickable { app.open(Screen.MoveStock(h.from.id, h.to.id, p.id, h.qty)) } else Modifier) }
                        }
                    }
                }
                if (tracked.size > 200 && query.isBlank()) Text("Se muestran 200: busca para ver los demás.", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text("Un almacén guarda mercancía pero no vende (sin caja ni ventas); la sucursal vende de lo suyo. Las compras entran al almacén que elijas y los traslados quedan en el kárdex.",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
    }
    if (creating) BranchDialog(null, warehouseDefault = true, onDone = { creating = false })
}

@Composable
private fun StockTable(list: List<Product>, places: List<Branch>, stock: Map<Long, Map<Long, Double>>, hint: Map<Long, StockHint>) {
    val app = LocalAppState.current
    AppCard(padding = PaddingValues(0.dp)) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text("Producto", Modifier.weight(2.2f), fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
            places.forEach { Text(it.name, Modifier.weight(1f), fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, maxLines = 1) }
            Text("Total", Modifier.weight(0.8f), fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
            Text("Mínimo para vender", Modifier.weight(1.8f), fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        }
        list.forEach { p ->
            Divider()
            val s = stock[p.id].orEmpty()
            val h = hint[p.id]
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(2.2f)) {
                    Text(p.fullName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.code.isNotBlank()) Text(p.code, fontSize = 11.sp, color = AppTheme.extra.muted)
                }
                places.forEach { b ->
                    val q = s[b.id] ?: 0.0
                    Text(q.fmtQty(), Modifier.weight(1f), textAlign = TextAlign.End, fontSize = 14.sp,
                        color = if (b.warehouse == 0L && p.minStock > 0 && q < p.minStock) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (b.warehouse == 0L && p.minStock > 0 && q < p.minStock) FontWeight.Bold else FontWeight.Normal)
                }
                Text(places.sumOf { s[it.id] ?: 0.0 }.fmtQty(), Modifier.weight(0.8f), textAlign = TextAlign.End, fontWeight = FontWeight.Bold)
                Text(if (p.minStock <= 0) "—" else p.minStock.fmtQty() + (h?.let { " · pasar ${it.qty.fmtQty()} de ${it.from.name}" } ?: ""), Modifier.weight(1.8f)
                    .then(if (h != null) Modifier.clickable { app.open(Screen.MoveStock(h.from.id, h.to.id, p.id, h.qty)) } else Modifier),
                    textAlign = TextAlign.End, fontSize = 13.sp, color = if (h != null) MaterialTheme.colorScheme.primary else AppTheme.extra.muted, maxLines = 1)
            }
        }
    }
}

/** Mover mercancía de un lugar a otro, al momento (queda en el kárdex de los dos). */
@Composable
fun MoveStockScreen(fromId: Long?, toId: Long?, productId: Long?, qty: Double?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val branches by app.repo.branches.collectAsState()
    val products by app.repo.products.collectAsState()
    val places = branches.filter { it.active == 1L }
    var from by remember { mutableStateOf(fromId ?: places.firstOrNull { it.warehouse == 1L }?.id ?: app.repo.branchId) }
    var to by remember { mutableStateOf(toId ?: places.firstOrNull { it.id != from && it.warehouse == 0L }?.id) }
    data class Line(val product: Product, val qty: Double?)
    val lines = remember { mutableStateListOf<Line>() }
    LaunchedEffect(productId) {
        val p = productId?.let { id -> products.firstOrNull { it.id == id } } ?: return@LaunchedEffect
        if (lines.none { it.product.id == p.id }) lines += Line(p, qty)
    }
    val stock by produceState(emptyMap<Long, Map<Long, Double>>(), products, branches) { value = app.repo.stockByPlace() }
    var picking by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val ok = !busy && to != null && to != from && lines.isNotEmpty() && lines.all { (it.qty ?: 0.0) > 0 && (it.qty ?: 0.0) <= (stock[it.product.id]?.get(from) ?: 0.0) + 1e-9 }
    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.moveStock(from, to!!, lines.map { TransferLine(it.product.id, it.qty ?: 0.0) }, note) }
                .onSuccess { app.toast("Mercancía movida"); app.back() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Mover mercancía", onBack = { app.back() }) { TextButton(enabled = ok, onClick = ::save) { Text("Mover") } }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("De", fontWeight = FontWeight.Bold)
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                places.forEach { b -> com.vitrinapos.ui.components.FlatFilterChip(selected = from == b.id, onClick = { from = b.id; if (to == b.id) to = null }, label = { Text(b.name) }, shape = RoundedCornerShape(10.dp)) }
            }
            Text("A", fontWeight = FontWeight.Bold)
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                places.filter { it.id != from }.forEach { b -> com.vitrinapos.ui.components.FlatFilterChip(selected = to == b.id, onClick = { to = b.id }, label = { Text(b.name) }, shape = RoundedCornerShape(10.dp)) }
            }
            SectionTitle("Productos")
            lines.forEachIndexed { i, l ->
                val there = stock[l.product.id]?.get(from) ?: 0.0
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(l.product.fullName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Hay ${there.fmtQty()} en ${places.firstOrNull { it.id == from }?.name ?: ""}", fontSize = 12.sp,
                                color = if ((l.qty ?: 0.0) > there + 1e-9) AppTheme.extra.danger else AppTheme.extra.muted)
                        }
                        QtyInput(l.qty, { lines[i] = l.copy(qty = it) }, "Cantidad", Modifier.width(120.dp))
                        IconButton(onClick = { lines.removeAt(i) }) { Text("✕") }
                    }
                }
            }
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("+ Agregar producto") }
            if (LocalAppState.current.sees(com.vitrinapos.data.Feature.IMEI)) Text("Los productos con IMEI se pasan con Transferencias (eligiendo cada unidad).", fontSize = 12.sp, color = AppTheme.extra.muted)
            TextInput(note, { note = it }, "Nota (opcional)")
            Button(enabled = ok, onClick = ::save, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Text(if (busy) "Moviendo…" else "Mover ${lines.sumOf { it.qty ?: 0.0 }.fmtQty()} unidades", fontWeight = FontWeight.Bold)
            }
        }
    }
    if (picking) ProductPickerDialog(products.filter { it.trackStock == 1L && it.serialized == 0L && (stock[it.id]?.get(from) ?: 0.0) > 0 },
        onPick = { p -> picking = false; if (lines.none { it.product.id == p.id }) lines += Line(p, 1.0) }, onDismiss = { picking = false }, title = "¿Qué vas a mover?")
}
