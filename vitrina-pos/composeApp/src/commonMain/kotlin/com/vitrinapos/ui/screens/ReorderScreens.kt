package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.OrderLine
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SupplierOrders
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.pdf.DocPdf
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Pedido sugerido por proveedor (todos los negocios: Inventario → Pedido sugerido) =================

/** La presentación elegida a mano para una fila (null adentro = por unidad). */
private class PackPick(val pack: Pack?)

/** Una fila lista para mandar: cuántas, en qué presentación y a qué costo. */
private class OrderRow(val item: SupplierOrders.Item, val qty: Double, val pack: Pack?) {
    val product get() = item.product
    val units get() = qty * (pack?.qty ?: 1.0)
    val amount get() = Math.round(units * item.unitCost)
    val qtyText get() = SupplierOrders.qtyText(qty, pack, product.unit)
    fun orderLine(): OrderLine = SupplierOrders.orderLine(product.id, qty, pack, item.unitCost)
}

private const val ALL = 0L
private const val NONE = -2L

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ReorderScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    var days by rememberSaveable { mutableStateOf(30) }
    var filter by rememberSaveable { mutableStateOf(ALL) }
    var noReorderChanged by remember { mutableIntStateOf(0) }
    val groups = produceState<List<SupplierOrders.Group>?>(null, days, noReorderChanged) { value = app.repo.supplierOrders(days) }.value
    val orders by app.repo.purchaseOrders.collectAsState()
    // Lo que cambió el dueño antes de mandarlo (se reinicia al cambiar los días).
    val edits = remember(days) { mutableStateMapOf<Long, Double>() }
    val picks = remember(days) { mutableStateMapOf<Long, PackPick>() }
    val removed = remember(days) { mutableStateListOf<Long>() }
    val canBuy = app.can(Permission.PURCHASES)

    fun packOf(i: SupplierOrders.Item): Pack? = picks[i.product.id].let { if (it != null) it.pack else i.pack }
    fun rowOf(i: SupplierOrders.Item): OrderRow {
        val pack = packOf(i)
        return OrderRow(i, edits[i.product.id] ?: SupplierOrders.rounded(i.reorder.suggested, pack, i.product.unit), pack)
    }
    fun rowsOf(g: SupplierOrders.Group) = g.items.filter { it.product.id !in removed }.map(::rowOf)

    // Computadora o celular por el ancho (sin BoxWithConstraints: así lo que carga después se pinta seguro).
    val density = androidx.compose.ui.platform.LocalDensity.current
    var widthPx by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().onSizeChanged { widthPx = it.width }) {
        val wide = with(density) { widthPx.toDp() } >= 900.dp
        val all = groups.orEmpty()
        val shown = when (filter) { ALL -> all; NONE -> all.filter { it.supplierId == null }; else -> all.filter { it.supplierId == filter } }
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Pedido sugerido", if (wide) "Lo que hace falta pedir a cada proveedor, según lo vendido en los últimos 60 días" else "Lo que hace falta pedir, por proveedor", onBack = { app.back() })
            Column(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)
                    .widthIn(max = 1180.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Los filtros: para cuántos días y de qué proveedor.
                FilterLabel("Que alcance para")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 45).forEach { d -> FlatFilterChip(selected = days == d, onClick = { days = d }, label = { Text("$d días") }, shape = RoundedCornerShape(10.dp)) }
                }
                if (all.size > 1 || all.any { it.supplierId == null }) FilterLabel("Proveedor")
                if (all.size > 1 || all.any { it.supplierId == null }) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = filter == ALL, onClick = { filter = ALL }, label = { Text("Todos · ${all.sumOf { it.items.size }}") }, shape = RoundedCornerShape(10.dp))
                    all.forEach { g ->
                        val id = g.supplierId ?: NONE
                        FlatFilterChip(selected = filter == id, onClick = { filter = id }, label = { Text("${g.name} · ${g.items.size}") }, shape = RoundedCornerShape(10.dp))
                    }
                }
                // Lo que ya se pidió y no ha llegado.
                if (orders.isNotEmpty()) AppCard(onClick = { app.open(Screen.Purchases) }, color = AppTheme.extra.okSoft, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                    Text("${orders.size} ${if (orders.size == 1) "pedido por recibir" else "pedidos por recibir"} · toca para verlos", fontWeight = FontWeight.SemiBold, color = AppTheme.extra.ok, fontSize = 13.5.sp)
                }
                // "No volver a pedir" (Reportes → No se mueven): cuántos no salen aquí y volver a pedirlos.
                NoReorderNote { noReorderChanged++ }
                when {
                    groups == null -> {}
                    shown.isEmpty() -> EmptyState(Icons.Rounded.PlaylistAdd, "No hace falta pedir nada", "Con lo que se vende y lo que hay, alcanza para $days días.")
                    else -> shown.forEach { g ->
                        val rows = rowsOf(g)
                        val gone = g.items.count { it.product.id in removed }
                        SupplierOrderCard(
                            app, g, rows, gone, days, wide, canBuy, orders.filter { it.supplierId == g.supplierId && g.supplierId != null },
                            onQty = { id, q -> edits[id] = q },
                            onPack = { i, k -> picks[i.product.id] = PackPick(k); edits.remove(i.product.id) },
                            onRemove = { id -> removed += id },
                            onRestore = { removed.removeAll { id -> g.items.any { it.product.id == id } } },
                            onWhatsapp = { sendWhatsapp(app, g, rows) },
                            onPdf = {
                                scope.launch {
                                    runCatching { app.openPdf(supplierOrderPdf(app, g, rows, days), "Pedido · ${g.name}") }.onFailure { app.toast(it.message ?: "No se pudo hacer el PDF") }
                                }
                            },
                            onConvert = {
                                scope.launch {
                                    val lines = rows.filter { it.qty > 0 }.map { it.orderLine() }
                                    runCatching { app.repo.savePurchaseOrder(null, g.supplierId, if (g.supplierId == null) "" else g.name, lines) }
                                        .onSuccess { id ->
                                            app.toast("Pedido guardado: regístralo cuando llegue la mercancía")
                                            app.open(Screen.StockEntry(supplierId = g.supplierId, orderId = id, orderLines = lines, orderAt = Time.now()))
                                        }
                                        .onFailure { app.toast(it.message ?: "No se pudo guardar el pedido") }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterLabel(text: String) = Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp))

@Composable
private fun SupplierOrderCard(
    app: AppState, g: SupplierOrders.Group, rows: List<OrderRow>, gone: Int, days: Int, wide: Boolean, canBuy: Boolean,
    pending: List<com.vitrinapos.db.PurchaseOrder>,
    onQty: (Long, Double) -> Unit, onPack: (SupplierOrders.Item, Pack?) -> Unit, onRemove: (Long) -> Unit, onRestore: () -> Unit,
    onWhatsapp: () -> Unit, onPdf: () -> Unit, onConvert: () -> Unit,
) {
    val sym = app.settings.currencySymbol
    val total = rows.sumOf { it.amount }
    val ready = rows.any { it.qty > 0 }
    AppCard(Modifier.fillMaxWidth().testTag("pedido-${g.supplierId ?: "sin"}"), padding = PaddingValues(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                Text(if (g.supplierId == null) SupplierOrders.NO_SUPPLIER else "Pedido sugerido · ${g.name}", fontWeight = FontWeight.Black, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(buildAnnotatedString {
                    append("Que alcance para ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$days días") }
                    append(" · según lo vendido")
                    if (g.supplierId == null) append(" · ponles proveedor en su ficha")
                }, fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            if (wide && total > 0) Text("≈ ${Money.format(total, sym)}", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(end = 6.dp))
        }
        pending.firstOrNull()?.let { o ->
            Text("Ya tienes un pedido por recibir del ${Time.date(o.createdAt)} · Abrir", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.ok,
                modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(AppTheme.extra.okSoft).clickable { app.open(purchaseOrderEntry(o)) }
                    .padding(horizontal = 8.dp, vertical = 4.dp))
        }
        Spacer(Modifier.height(6.dp))
        if (wide && rows.isNotEmpty()) {
            Row(Modifier.padding(vertical = 6.dp, horizontal = 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Producto", Modifier.weight(3f), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                Text("Último costo", Modifier.weight(1f), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.End)
                Text("Pedir", Modifier.weight(1.5f), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.End)
                Text("Importe", Modifier.weight(1f), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.End)
                Spacer(Modifier.width(44.dp))
            }
        }
        rows.forEachIndexed { i, r ->
            HorizontalDivider(color = AppTheme.extra.line)
            val out = r.item.reorder.stock <= 0
            val name = r.product.fullName
            // "6/día" no se parte en dos renglones.
            val detail = SupplierOrders.detail(r.item.reorder).replace("/día", "/\u2060día")
            if (wide) Row(Modifier.padding(vertical = 6.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(buildAnnotatedString {
                    append(name)
                    withStyle(SpanStyle(color = if (out) AppTheme.extra.danger else AppTheme.extra.muted, fontSize = 13.sp)) { append(" · $detail") }
                }, Modifier.weight(3f), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(r.item.unitCost.takeIf { it > 0 }?.let { Money.plain(Math.round(it * (r.pack?.qty ?: 1.0))) } ?: "—", Modifier.weight(1f), fontSize = 13.sp, textAlign = TextAlign.End,
                    color = AppTheme.extra.muted)
                Box(Modifier.weight(1.5f), contentAlignment = Alignment.CenterEnd) { QtyWithUnit(r, out, onQty, onPack, unitWidth = 92.dp) }
                Text(if (r.amount > 0) Money.plain(r.amount) else "—", Modifier.weight(1f), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
                IconButton(onClick = { onRemove(r.product.id) }, Modifier.size(44.dp)) { Icon(Icons.Rounded.Close, "Quitar $name", tint = AppTheme.extra.muted, modifier = Modifier.size(18.dp)) }
            } else Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(detail, fontSize = 12.5.sp, color = if (out) AppTheme.extra.danger else AppTheme.extra.muted)
                }
                QtyWithUnit(r, out, onQty, onPack)
                IconButton(onClick = { onRemove(r.product.id) }, Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, "Quitar $name", tint = AppTheme.extra.muted, modifier = Modifier.size(18.dp)) }
            }
        }
        if (rows.isEmpty()) Text("Quitaste todos los productos de este pedido.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
        HorizontalDivider(color = AppTheme.extra.line)
        if (!wide && rows.isNotEmpty()) Row(Modifier.padding(top = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${rows.count { it.qty > 0 }} ${if (rows.count { it.qty > 0 } == 1) "producto" else "productos"}", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
            if (total > 0) Text("≈ ${Money.format(total, sym)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        if (gone > 0) TextButton(onClick = onRestore) { Text("Quitaste $gone · volver a ponerlos") }
        Spacer(Modifier.height(8.dp))
        // Las acciones: mandarlo al proveedor (WhatsApp o PDF) o guardarlo como compra por recibir.
        val btnH = 54.dp
        Row(Modifier.padding(end = 6.dp).let { if (wide) it.widthIn(max = 640.dp).align(Alignment.End) else it }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onWhatsapp, enabled = ready, modifier = Modifier.weight(if (wide) 1f else 1.25f).height(btnH), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(if (wide) "📲 Enviar por WhatsApp" else "Enviar por WhatsApp", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 16.sp, fontSize = 13.5.sp)
            }
            OutlinedButton(onClick = onPdf, enabled = ready, modifier = Modifier.weight(if (wide) 1f else 0.75f).height(btnH), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("📄 PDF", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
            }
            Button(onClick = onConvert, enabled = ready && canBuy, modifier = Modifier.weight(1.2f).height(btnH), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("Convertir en compra", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 16.sp, fontSize = 13.5.sp)
            }
        }
        if (!canBuy) Text("Para convertirlo en compra hace falta el permiso Compras.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
    }
}

/** La cantidad a pedir (editable) con su unidad; si el producto tiene presentaciones, tocar la unidad deja elegir otra. */
@Composable
private fun QtyWithUnit(r: OrderRow, out: Boolean, onQty: (Long, Double) -> Unit, onPack: (SupplierOrders.Item, Pack?) -> Unit, unitWidth: androidx.compose.ui.unit.Dp = 90.dp) {
    val p = r.product
    val pres = if (p.serialized == 1L || com.vitrinapos.data.Scale.isWeight(p.unit)) emptyList() else Packs.presentations(p).filter { it.qty >= 2 }
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        QtyBox(r.qty, out, Modifier.testTag("pedir-${p.id}")) { onQty(p.id, it) }
        Spacer(Modifier.width(4.dp))
        Box {
            val unit = r.pack?.let { Packs.nameOf(it, r.qty) } ?: SupplierOrders.unitWord(p.unit, r.qty)
            Column(
                Modifier.width(unitWidth).clip(RoundedCornerShape(8.dp)).let { if (pres.isNotEmpty()) it.clickable { menu = true } else it }.padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Text(unit + if (pres.isNotEmpty()) " ▾" else "", fontSize = 12.5.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, color = if (out) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface)
                if (r.pack != null) Text("(${r.units.fmtQty()})", fontSize = 11.5.sp, color = AppTheme.extra.muted)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Por unidad") }, onClick = { menu = false; onPack(r.item, null) })
                pres.forEach { k -> DropdownMenuItem(text = { Text("${k.name} (${k.qty.fmtQty()})") }, onClick = { menu = false; onPack(r.item, k) }) }
            }
        }
    }
}

/** La cantidad a pedir: un número que se escribe (con decimales en lo pesado). */
@Composable
private fun QtyBox(value: Double, out: Boolean, modifier: Modifier = Modifier, onChange: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(value.fmtQty()) }
    BasicTextField(
        text, { t -> text = t.filter { it.isDigit() || it == '.' }.take(7); text.toDoubleOrNull()?.let(onChange) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = TextStyle(fontWeight = FontWeight.Black, fontSize = 16.sp, textAlign = TextAlign.Center, color = if (out) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface),
        modifier = modifier.width(58.dp).clip(RoundedCornerShape(10.dp)).border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface).padding(vertical = 8.dp),
    )
}

/** El texto del pedido para el proveedor. */
private fun orderText(app: AppState, g: SupplierOrders.Group, rows: List<OrderRow>): String =
    SupplierOrders.whatsappText(app.settingsNow.businessName, Time.now(), g.name.takeIf { g.supplierId != null }, rows.filter { it.qty > 0 }.map { it.qtyText to it.product.fullName })

/**
 * "Enviar por WhatsApp": con el teléfono del proveedor abre WhatsApp con el pedido escrito; sin teléfono (o si WhatsApp no
 * abre), el celular abre "Compartir" y la computadora lo copia para pegarlo.
 */
private fun sendWhatsapp(app: AppState, g: SupplierOrders.Group, rows: List<OrderRow>) {
    val text = orderText(app, g, rows)
    val number = whatsappNumber(g.phone, app.settingsNow.whatsappCountry)
    if (number != null && app.platform.openUrl(SupplierOrders.whatsappUrl(number, text))) return
    app.platform.shareText(text, "Pedido · ${g.name}")
    if (app.platform.isDesktop) app.toast(if (number == null) "El proveedor no tiene teléfono: el pedido se copió para pegarlo en WhatsApp" else "No se pudo abrir WhatsApp: el pedido se copió")
    else if (number == null) app.toast("El proveedor no tiene teléfono: elige dónde mandarlo")
}

/** La hoja del pedido (A4) con el logo del negocio, el proveedor, la fecha y Producto · Cantidad · Último costo. */
private suspend fun supplierOrderPdf(app: AppState, g: SupplierOrders.Group, rows: List<OrderRow>, days: Int): java.io.File {
    val s = app.settingsNow
    val list = rows.filter { it.qty > 0 }
    val docRows = list.map { r ->
        DocPdf.Row(r.product.code, r.product.fullName, r.units, Math.round(r.item.unitCost * (r.pack?.qty ?: 1.0)), r.amount,
            exempt = r.product.taxable == 0L, qtyText = r.qtyText)
    }
    val total = list.sumOf { it.amount }
    val now = Time.now()
    val doc = DocPdf.Doc(
        title = "PEDIDO", number = Time.date(now), shortTitle = "Pedido",
        partyLabel = "PROVEEDOR", partyName = if (g.supplierId == null) SupplierOrders.NO_SUPPLIER else g.name,
        partyLines = listOfNotNull(g.phone.takeIf { it.isNotBlank() }?.let { "Tel. $it" }),
        meta = listOf(Triple("Fecha", Time.date(now), true), Triple("Alcanza para", "$days días", false), Triple("Productos", list.size.toString(), false)),
        rows = docRows, amounts = emptyList(),
        total = if (total > 0) Money.format(total, s.currencySymbol) else "—", totalLabel = "ESTIMADO",
        qtyHeader = "Cantidad", priceHeader = "Último costo",
        notesTitle = "Nota", notes = "El estimado es con el último costo de cada producto, sin ITBIS.", thanks = "Gracias.",
    )
    return withContext(app.platform.io) {
        val file = java.io.File(app.repo.docsDir, com.vitrinapos.ui.components.safeFileName("Pedido ${g.name}") + ".pdf")
        app.platform.writePdf(file) { c -> DocPdf.draw(c, s, app.repo.imageFile(s.logoPath), doc) }
        file
    }
}
