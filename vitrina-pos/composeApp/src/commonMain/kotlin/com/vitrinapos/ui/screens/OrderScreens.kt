package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.OrderStation
import com.vitrinapos.data.OrderStatus
import com.vitrinapos.data.Orders
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.mainEcf
import com.vitrinapos.db.SaleOrder
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.TouchLazyColumn
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Vender y cobrar en caja =================
// El vendedor arma el pedido y lo envía a la caja (OrderNew → OrderSent); la caja lo cobra (OrdersToCharge);
// despacho lo entrega (OrdersToDeliver). Lo que hace cada equipo: OrderSettings.

private val Green = Color(0xFF0E7C66)

/** El celular del vendedor: el pedido antes de enviarlo (cliente, nota para caja, total y "Enviar a caja"). */
@Composable
fun OrderNewScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val clients by app.repo.clients.collectAsState()
    var pickClient by remember { mutableStateOf(false) }
    var noteDialog by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Int?>(null) }
    val rnc = app.cartClient?.docId?.filter { it.isDigit() }.orEmpty()
    var ecf by remember(app.cartClient) { mutableStateOf(if (s.fiscalEnabled && rnc.length in listOf(9, 11)) 31 else 0) }
    val totals = app.repo.totalsFor(app.cart, app.cartDiscount, s)
    val me = app.user
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Pedido nuevo", onBack = { app.back() }, help = false) {
            if (me != null) Pill("Vendedor · ${me.name}", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer, Modifier.padding(end = 8.dp))
        }
        if (app.cart.isEmpty()) {
            EmptyState(Icons.Rounded.Inventory2, "El pedido está vacío", "Toca los productos en Vender para agregarlos.") {
                Button(onClick = { app.selectTab(Screen.Pos) }) { Text("Ir a Vender") }
            }
            return@Column
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = 560.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                app.cart.forEachIndexed { i, l ->
                    if (i > 0) com.vitrinapos.ui.components.Divider()
                    Row(Modifier.fillMaxWidth().clickable { edit = i }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProductImage(l.imagePath, l.name.substringBefore(" · "), Modifier.size(38.dp), textSize = 12)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${l.qty.fmtQty()} × ${Money.format(l.price, s.currencySymbol)}", fontSize = 12.sp, color = ex.muted)
                        }
                        Text(Money.plain(l.amount), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                OrderField("Cliente", app.cartClient?.let { c -> c.name + (c.docId.takeIf { it.isNotBlank() }?.let { " · RNC $it" } ?: "") } ?: "Consumidor final", bold = true) { pickClient = true }
                com.vitrinapos.ui.components.Divider()
                CallNameField(app.cartCallName, { app.setCartCallName(it); nameError = false }, nameError, Modifier.padding(vertical = 10.dp))
                com.vitrinapos.ui.components.Divider()
                OrderField("Nota para caja", app.cartNote.ifBlank { "Agregar" }, muted = app.cartNote.isBlank()) { noteDialog = true }
                if (s.fiscalEnabled) {
                    com.vitrinapos.ui.components.Divider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Comprobante", color = ex.muted, modifier = Modifier.weight(1f))
                        listOf(0 to "Consumo", 31 to "Crédito fiscal").forEach { (code, label) ->
                            com.vitrinapos.ui.components.FlatFilterChip(selected = ecf == code, onClick = { ecf = code }, label = { Text(label, fontSize = 12.sp) },
                                shape = RoundedCornerShape(10.dp), modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
            AppCard {
                if (totals.discount > 0) Row {
                    Text("Descuento", color = ex.muted, modifier = Modifier.weight(1f))
                    Text("-" + Money.format(totals.discount, s.currencySymbol), color = ex.muted)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Total", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(Money.format(totals.total, s.currencySymbol), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                }
                if (s.orderReserve) Text("La mercancía queda apartada mientras el cliente paga", fontSize = 12.sp, color = ex.muted)
            }
            Button(
                onClick = {
                    if (app.cartCallName.isBlank()) nameError = true
                    else if (!busy) { busy = true; scope.launch { app.sendToCaja(ecf); busy = false } }
                },
                enabled = !busy, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.White),
            ) { Text(if (busy) "Enviando…" else "🧾 Enviar a caja", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            OldPrincipalNote()
            if (app.onlySendsOrders(s)) Text("Este equipo no cobra: solo prepara pedidos", fontSize = 12.sp, color = ex.muted,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            else TextButton(onClick = { app.replace(Screen.Checkout) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Cobrar aquí") }
        }
    }
    if (pickClient) ClientPickerDialog(clients, onPick = { app.cartClient = it; pickClient = false }, onNew = { pickClient = false; app.open(Screen.ClientForm()) }, onDismiss = { pickClient = false })
    if (noteDialog) {
        var text by remember { mutableStateOf(app.cartNote) }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { noteDialog = false },
            title = { Text("Nota para caja") },
            text = { TextInput(text, { text = it.take(200) }, "Por ejemplo: lleva factura con RNC", singleLine = false, minLines = 2) },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { app.cartNote = text.trim(); noteDialog = false }) { Text("Listo") } },
            dismissButton = { TextButton(onClick = { noteDialog = false }) { Text("Cancelar") } },
        )
    }
    edit?.let { i ->
        val line = app.cart.getOrNull(i)
        if (line == null) edit = null
        else LineEditDialog(line, canChangePrice = app.can(Permission.CHANGE_PRICES), onDismiss = { edit = null }, onSave = { qty, price ->
            edit = null
            if (qty <= 0) app.cart.removeAt(i) else { app.cart[i] = line.copy(price = price, listPrice = if (price == line.price) line.listPrice else 0, listPct = if (price == line.price) line.listPct else 0); app.setLineQty(i, qty) }
        })
    }
}

/**
 * "¿A nombre de quién?": el nombre para llamar al cliente (lo dice en la caja con su número y sale en la TV). Con
 * cliente se llena solo con su nombre; con consumidor final el vendedor lo escribe (obligatorio, cualquier texto corto).
 */
@Composable
fun CallNameField(value: String, onChange: (String) -> Unit, error: Boolean, modifier: Modifier = Modifier, hint: Boolean = true) {
    Column(modifier.fillMaxWidth()) {
        TextInput(value, { onChange(it.take(Orders.CALL_NAME_MAX)) }, "¿A nombre de quién?", placeholder = "Por ejemplo: Juan Méndez",
            error = if (error) "Escribe el nombre: el cliente lo dice en la caja con su número" else null,
            trailing = { Icon(Icons.Rounded.Person, null, tint = AppTheme.extra.muted) })
        val tv = Orders.tvName(value)
        if (!error && hint) Text("El cliente dice en la caja su número y este nombre." + if (tv.isNotBlank()) " En la TV sale «$tv»." else "", fontSize = 11.sp,
            color = AppTheme.extra.muted, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
    }
}

@Composable
private fun OrderField(label: String, value: String, bold: Boolean = false, muted: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AppTheme.extra.muted, modifier = Modifier.padding(end = 12.dp))
        Text(value, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, fontSize = if (bold) 15.sp else 13.sp,
            color = if (muted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** Lo que se dice del pedido debajo del QR: "RD$ 10,030.00 · 3 artículos · vence a las 5:40 p. m." */
fun orderSummary(o: SaleOrder, sym: String): String {
    val n = Orders.count(Orders.items(o))
    return listOfNotNull(
        Money.format(o.total, sym), "${n.fmtQty()} ${if (n == 1.0) "artículo" else "artículos"}",
        o.expiresAt?.takeIf { o.status == OrderStatus.OPEN }?.let { "vence a las ${Time.time(it)}" },
    ).joinToString(" · ")
}

/** El mensaje de WhatsApp del pedido: el número y el nombre con que lo llaman en la caja. */
fun orderWhatsApp(business: String, o: SaleOrder, sym: String): String {
    val name = Orders.callName(o)
    return "$business: su pedido es el ${o.number}" + (if (name.isNotBlank()) " a nombre de $name" else "") + " (${orderSummary(o, sym)}). " +
        if (name.isNotBlank()) "Pase a pagar en caja y diga su número y su nombre." else "Pase a pagar en caja con este número."
}

/** Imprime el papelito del pedido (o avisa que no hay impresora). */
fun AppState.printOrderSlip(o: SaleOrder) {
    print(Ticket.forOrder(settingsNow, o, Orders.qr(o), repo.branches.value.firstOrNull { it.id == o.branchId })) { toast("Elige la impresora de tickets en Configuración → Impresora y ticket") }
}

/** "✅ Enviado a caja": el número grande, el QR y el papelito. */
@Composable
fun OrderSentScreen(uid: String) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val flow = remember(uid) { app.repo.db.saleOrderQueries.byUid(uid).asFlow().mapToOneOrNull(Dispatchers.IO) }
    val o by flow.collectAsState(null)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Pedido enviado", onBack = { app.selectTab(Screen.Pos) })
        val order = o ?: return@Column
        val qr = remember(order.uid, order.number) { Orders.qr(order) }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp)
                .widthIn(max = 520.dp).align(Alignment.CenterHorizontally),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Text(when (order.status) { OrderStatus.OPEN -> "✅"; OrderStatus.PAID, OrderStatus.DELIVERED -> "💵"; else -> "⛔" }, fontSize = 40.sp)
            Text(when (order.status) {
                OrderStatus.OPEN -> "Enviado a caja"
                OrderStatus.PAID, OrderStatus.DELIVERED -> "Ya lo cobró la caja"
                // El detalle (se anuló su venta, cuándo y quién) va en la nota de abajo.
                OrderStatus.VOID -> "Pedido anulado"
                else -> OrderStatus.label(order)
            }, fontWeight = FontWeight.Bold, color = if (order.status == OrderStatus.VOID || order.status == OrderStatus.EXPIRED) ex.danger else MaterialTheme.colorScheme.onSurface)
            if (order.status == OrderStatus.VOID) OrderStatusNote(order)
            Text(order.number, fontWeight = FontWeight.Black, fontSize = 58.sp, color = Green, letterSpacing = 2.sp, maxLines = 1)
            val name = Orders.callName(order)
            if (name.isNotBlank()) Text(name, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 36.sp, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 0.dp))
            Text(if (name.isNotBlank()) "Dile al cliente que pase a caja con su número y su nombre" else "Dile al cliente que pase a caja con este número",
                color = ex.muted, textAlign = TextAlign.Center)
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (qr != null) QrCodeImage(qr, Modifier.size(180.dp))
                    else Text("Este pedido tiene muchos artículos: la caja lo busca por su número.", fontSize = 13.sp, color = ex.muted, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(orderSummary(order, s.currencySymbol), fontSize = 12.sp, color = ex.muted, textAlign = TextAlign.Center)
                }
            }
            val old by app.repo.oldPrincipal.collectAsState()
            if (Regex("^P-[A-Z]\\d-").containsMatchIn(order.number) && order.id >= com.vitrinapos.data.OfflineQueue.PROVISIONAL)
                com.vitrinapos.ui.components.InfoNote(
                    if (old != null) "${Orders.oldPrincipalText(old!!)}. El pedido quedó guardado en este equipo y se envía solo al actualizarlo. Mientras tanto, la caja escanea el QR del papelito o de esta pantalla."
                    else "Sin conexión: el pedido llega a la caja cuando vuelva. Mientras tanto, la caja escanea el QR del papelito o de esta pantalla.")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { app.printOrderSlip(order) }, modifier = Modifier.weight(1f).heightIn(min = 52.dp), shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                    Text("🖨 Imprimir papelito", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2, textAlign = TextAlign.Center)
                }
                OutlinedButton(onClick = {
                    val phone = order.clientId?.let { id -> app.repo.clients.value.firstOrNull { it.id == id }?.phone }.orEmpty()
                    sendLinkWhatsApp(app, phone, orderWhatsApp(s.businessName, order, s.currencySymbol))
                }, modifier = Modifier.weight(1f).heightIn(min = 52.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                    Text("💬 Enviar por WhatsApp", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 2, textAlign = TextAlign.Center)
                }
            }
            Button(
                onClick = { app.selectTab(Screen.Pos) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.White),
            ) { Text("+ Pedido nuevo", fontWeight = FontWeight.Bold) }
        }
    }
}

/** "hace 9 min" en verde, amarillo o rojo; "vence en 5 min" en rojo. */
@Composable
private fun WaitPill(o: SaleOrder, now: Long) {
    val ex = AppTheme.extra
    val soon = Orders.dueSoon(o, now)
    if (soon != null) { Pill(soon, ex.danger, ex.dangerSoft); return }
    val (text, level) = Orders.waited(o.createdAt, now)
    when (level) {
        0 -> Pill(text, ex.ok, ex.okSoft)
        1 -> Pill(text, ex.warn, ex.warnSoft)
        else -> Pill(text, ex.danger, ex.dangerSoft)
    }
}

/** El reloj de la caja: "hace X min" se mueve solo. */
@Composable
private fun rememberOrderClock(): Long {
    var now by remember { mutableLongStateOf(Time.now()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = Time.now() } }
    return now
}

/** La caja: los pedidos por cobrar en vivo. En la computadora, la lista y el pedido abierto lado a lado. */
@Composable
fun OrdersToChargeScreen(wide: Boolean) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val all by app.repo.openOrders.collectAsState()
    val branch = app.repo.branchId
    val now = rememberOrderClock()
    // Los más nuevos arriba (el que acaba de mandar el vendedor es el que viene a pagar).
    // Áreas del negocio: la caja de un área ve sus pedidos (y los que llevan algo de su área); la de las dos, todos.
    val orders = com.vitrinapos.data.Areas.ordersFor(all.filter { it.branchId == branch }, app.visibleAreas(s)).sortedByDescending { it.createdAt }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(orders.map { it.id }) { if (wide && (selected == null || orders.none { it.id == selected })) selected = orders.firstOrNull()?.id }
    fun found(o: SaleOrder?) {
        if (o == null) return
        query = ""
        if (o.status != OrderStatus.OPEN) { app.toast("El pedido ${o.number} está ${Orders.lowerFirst(OrderStatus.detail(o))}"); return }
        if (wide) selected = o.id else app.open(Screen.OrderDetail(o.id))
    }
    val scanner = com.vitrinapos.platform.rememberBarcodeScanner { code -> scope.launch { found(app.openOrderByCode(code)) } }
    // Busca por número, por el nombre para llamarlo, el cliente o el vendedor (el QR escaneado se abre al darle Enter).
    val shown = if (query.isBlank() || query.trim().startsWith(Orders.QR_PREFIX)) orders else orders.filter { Orders.matches(it, query) }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.then(if (wide) Modifier.width(430.dp) else Modifier.weight(1f)).fillMaxHeight()) {
            ScreenHeader("Pedidos en caja", subtitle = if (orders.isEmpty()) null else "${orders.size} ${if (orders.size == 1) "pedido" else "pedidos"} esperando")
            if (app.turnCallOn(s)) TurnCallChip(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchBox(query, { query = it }, "Número, nombre o escanea", Modifier.weight(1f),
                    onSubmit = {
                        // Un nombre ("Juan"): si hay uno solo, se abre; si hay varios, quedan en la lista para elegir por el número.
                        if (Orders.fromQr(query) == null && Orders.normalize(query) == null) {
                            if (shown.size == 1) found(shown.first()) else if (shown.isEmpty()) app.toast("No hay pedidos a nombre de ${query.trim()}")
                        } else scope.launch { found(app.openOrderByCode(query)) }
                    })
                if (scanner != null) {
                    Spacer(Modifier.width(8.dp))
                    com.vitrinapos.ui.components.SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear el papelito", primary = true) { scanner() }
                }
            }
            if (shown.isEmpty()) EmptyState(Icons.Rounded.ReceiptLong, "No hay pedidos por cobrar", "Cuando un vendedor envíe un pedido, sale aquí al momento.")
            else TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(shown, key = { it.id }) { o -> OrderRow(o, s.currencySymbol, now, wide && o.id == selected) { found(o) } }
            }
        }
        if (wide) {
            val o = orders.firstOrNull { it.id == selected }
            Box(Modifier.weight(1f).fillMaxHeight().padding(top = 12.dp, end = 16.dp, bottom = 16.dp)) {
                AppCard(Modifier.fillMaxSize()) {
                    if (o == null) EmptyState(Icons.Rounded.ReceiptLong, "Elige un pedido", "Escanea el papelito del cliente o tócalo en la lista.")
                    else OrderPanel(o, onDone = { selected = null })
                }
            }
        }
    }
}

@Composable
private fun OrderRow(o: SaleOrder, sym: String, now: Long, selected: Boolean, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val n = Orders.count(Orders.items(o))
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else ex.line, shape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(o.number, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = Green, modifier = Modifier.widthIn(min = 76.dp), maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val name = Orders.callName(o)
            Text(name.ifBlank { o.clientName.ifBlank { Orders.WALK_IN } }, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (name.isBlank()) ex.muted else MaterialTheme.colorScheme.onSurface)
            Text(listOfNotNull(o.clientName.takeIf { it.isNotBlank() && it != Orders.WALK_IN && it != name },
                o.sellerName.ifBlank { "Vendedor" }, "${n.fmtQty()} ${if (n == 1.0) "artículo" else "artículos"}").joinToString(" · "),
                fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Money.plain(o.total), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(2.dp))
            WaitPill(o, now)
        }
    }
}

/** Un pedido por cobrar en el celular (la misma parte derecha de la computadora). */
@Composable
fun OrderDetailScreen(id: Long) {
    val app = LocalAppState.current
    val o by remember(id) { app.repo.orderFlow(id) }.collectAsState(null)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(o?.number ?: "Pedido", onBack = { app.back() })
        val order = o ?: return@Column
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            AppCard { OrderPanel(order, onDone = { app.back() }) }
        }
    }
}

/** El pedido abierto: cliente, vendedor, nota, productos, total, comprobante y la regla de los precios; Anular, Llamar y Cobrar. */
@Composable
private fun OrderPanel(o: SaleOrder, onDone: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    var askVoid by remember { mutableStateOf(false) }
    val lines = remember(o.items) { Orders.items(o) }
    val rnc = o.clientDoc.ifBlank { o.clientId?.let { id -> app.repo.clients.value.firstOrNull { it.id == id }?.docId }.orEmpty() }
    // Un pedido que ya no está por cobrar (por ejemplo, se anuló su venta): se ve su estado, sin Cobrar ni Anular.
    val open = o.status == OrderStatus.OPEN || o.status == OrderStatus.EXPIRED
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!open) OrderStatusNote(o)
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                val name = Orders.callName(o)
                Text("${o.number} · ${name.ifBlank { o.clientName.ifBlank { Orders.WALK_IN } }}", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(o.clientName.takeIf { it.isNotBlank() && it != name }?.let { "Cliente: $it" }, "Vendedor: ${o.sellerName.ifBlank { "-" }}", rnc.takeIf { it.isNotBlank() }?.let { "RNC $it" }, o.note.takeIf { it.isNotBlank() }?.let { "\"$it\"" })
                    .joinToString(" · "), fontSize = 12.sp, color = ex.muted)
            }
            Spacer(Modifier.width(8.dp))
            // Llamar en la TV: solo con la cuenta en la nube (la pantalla de la TV se abre por internet).
            if (open && s.ordersOn && Orders.tvCallAvailable(app.repo.role)) OutlinedButton(onClick = {
                scope.launch { runCatching { app.repo.callOrder(o.id, app.orderStation().name) }.onSuccess { app.toast("Llamando ${o.number} en la TV") }.onFailure { app.toast(it.message ?: "No se pudo llamar") } }
            }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Rounded.Campaign, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Llamar")
            }
            Spacer(Modifier.width(6.dp))
            if (open) OutlinedButton(onClick = { askVoid = true }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                Text("Anular", color = ex.danger, fontWeight = FontWeight.Bold)
            }
        }
        // La tabla de productos.
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf("Producto" to 3f, "Cant." to 0.8f, "Precio" to 1.2f, "Importe" to 1.2f).forEachIndexed { i, (h, w) ->
                Text(h, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.weight(w), textAlign = if (i == 0) TextAlign.Start else TextAlign.End)
            }
        }
        com.vitrinapos.ui.components.Divider()
        lines.forEach { l ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(3f)) {
                    Text(l.name, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val p = l.productId?.let { id -> app.repo.products.value.firstOrNull { it.id == id } }
                    if (p != null && p.controlled.isNotEmpty()) Text("Controlado: la caja pide la receta", fontSize = 11.sp, color = ex.warn)
                    else if (p?.rxRequired == 1L) Text("Pide receta", fontSize = 11.sp, color = ex.warn)
                }
                Text(l.qty.fmtQty(), fontSize = 13.sp, modifier = Modifier.weight(0.8f), textAlign = TextAlign.End)
                Text(Money.plain(l.price), fontSize = 13.sp, modifier = Modifier.weight(1.2f), textAlign = TextAlign.End)
                Text(Money.plain(l.amount), fontSize = 13.sp, modifier = Modifier.weight(1.2f), textAlign = TextAlign.End)
            }
            com.vitrinapos.ui.components.Divider()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Total", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(Money.format(o.total, s.currencySymbol), fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
        }
        // El comprobante pedido y la regla de los precios: lado a lado si caben; si no (celular), uno debajo del otro.
        val rule = when (s.orderPrices) {
            Orders.PRICES_YES -> "El cajero puede cambiar precios"
            Orders.PRICES_NO -> "El cajero no puede cambiar precios"
            else -> "El cajero no puede cambiar precios (pide PIN)"
        }
        val badge: @Composable () -> Unit = {
            if (s.fiscalEnabled) {
                val t = com.vitrinapos.fiscal.EcfType.of(o.ecfType.toInt().takeIf { it > 0 } ?: 32)
                Pill("Factura de ${t.short.lowercase()} (${t.prefix})", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 520.dp) Row(verticalAlignment = Alignment.CenterVertically) {
                badge(); Spacer(Modifier.weight(1f)); Text(rule, fontSize = 11.sp, color = ex.muted, maxLines = 1)
            } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                badge(); Text(rule, fontSize = 11.sp, color = ex.muted)
            }
        }
        if (open) Button(
            onClick = { app.chargeOrder(o) }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta),
        ) { Text("Cobrar · ${Money.format(o.total, s.currencySymbol)}", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
    if (askVoid) {
        var reason by remember { mutableStateOf("") }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { askVoid = false },
            title = { Text("Anular el pedido ${o.number}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("La mercancía apartada queda libre otra vez. Queda anotado en la actividad.", fontSize = 13.sp)
                    TextInput(reason, { reason = it.take(120) }, "¿Por qué? (opcional)")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askVoid = false
                    scope.launch { runCatching { app.repo.voidOrder(o.id, reason) }.onSuccess { app.toast("Pedido ${o.number} anulado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo anular") } }
                }) { Text("Anular", color = ex.danger) }
            },
            dismissButton = { TextButton(onClick = { askVoid = false }) { Text("Cancelar") } },
        )
    }
}

/** Despacho: los pedidos pagados que faltan por entregar. */
@Composable
fun OrdersToDeliverScreen() {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val list by remember { app.repo.toDeliverFlow() }.collectAsState(emptyList())
    val orders = list.filter { it.branchId == app.repo.branchId }
    var query by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf<SaleOrder?>(null) }
    fun open(text: String) = scope.launch {
        val o = app.openOrderByCode(text) ?: return@launch
        query = ""
        when (o.status) {
            OrderStatus.PAID -> confirm = o
            OrderStatus.DELIVERED -> app.toast("El pedido ${o.number} ya se entregó")
            OrderStatus.VOID -> app.toast("El pedido ${o.number} está ${Orders.lowerFirst(OrderStatus.detail(o))}: no se entrega")
            else -> app.toast("El pedido ${o.number} no se ha pagado: que pase por la caja")
        }
    }
    val scanner = com.vitrinapos.platform.rememberBarcodeScanner { open(it) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Por entregar") { if (orders.isNotEmpty()) Pill(orders.size.toString(), ex.warn, ex.warnSoft, Modifier.padding(end = 8.dp)) }
        Row(Modifier.padding(horizontal = 16.dp).widthIn(max = 720.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(query, { query = it }, "Escanea el papelito pagado o escribe el número", Modifier.weight(1f), onSubmit = { open(query) })
            if (scanner != null) { Spacer(Modifier.width(8.dp)); com.vitrinapos.ui.components.SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear el papelito", primary = true) { scanner() } }
        }
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f).widthIn(max = 720.dp)) {
            if (orders.isEmpty()) item { EmptyState(Icons.Rounded.CheckCircle, "Nada por entregar", "Los pedidos que la caja cobra salen aquí hasta que se entregan.") }
            items(orders, key = { it.id }) { o ->
                val encf by androidx.compose.runtime.produceState("", o.saleId) { value = o.saleId?.let { runCatching { app.repo.ecfForSale(it).mainEcf()?.encf }.getOrNull() }.orEmpty() }
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${o.number} · ${Orders.callName(o).ifBlank { o.clientName }}", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(o.paidAt?.let { "Pagado ${Time.time(it)}" }, encf.takeIf { it.isNotBlank() }?.let { "Factura $it" } ?: o.saleNumber?.let { "Venta #${com.vitrinapos.data.saleNumberText(it)}" })
                                .joinToString(" · "), fontSize = 12.sp, color = ex.muted)
                            Text(Orders.items(o).joinToString(" · ") { l -> l.name.substringBefore(" · ").split(' ').take(2).joinToString(" ") + if (l.qty != 1.0) " ×${l.qty.fmtQty()}" else "" },
                                fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { confirm = o }, shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.White)) { Text("Entregado") }
                    }
                }
            }
            item { Text("Al escanear el papelito sellado \"PAGADO\", se abre el pedido para entregarlo.", fontSize = 12.sp, color = ex.muted) }
        }
    }
    confirm?.let { o ->
        ConfirmDialog("Entregar ${o.number}", "${o.clientName} · ${Orders.items(o).size} productos. Entrégale la mercancía al cliente.", "Entregado",
            onConfirm = { confirm = null; scope.launch { runCatching { app.repo.deliverOrder(o.id) }.onSuccess { app.toast("${o.number} entregado") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
            onDismiss = { confirm = null })
    }
}

/** Configuración → Cobrar en caja: el interruptor, lo que hace cada equipo y las reglas. */
@Composable
fun OrderSettingsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    fun save(change: (com.vitrinapos.data.AppSettings) -> com.vitrinapos.data.AppSettings) = scope.launch {
        runCatching { app.repo.updateSettings(change) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
    }
    val here = app.orderStation(s)
    val stations = (Orders.stations(s).let { l -> if (l.none { it.id == here.id }) listOf(here) + l else l })
    var editing by remember { mutableStateOf<OrderStation?>(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cobrar en caja", onBack = { app.back() }) { Switch(s.ordersOn, { on -> save { it.copy(ordersOn = on) } }, Modifier.padding(end = 8.dp)) }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp).widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Los vendedores preparan pedidos y la caja cobra.", fontSize = 13.sp, color = ex.muted)
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                Text("¿Qué hace cada equipo?", fontWeight = FontWeight.Bold)
                stations.forEachIndexed { i, st ->
                    if (i > 0) com.vitrinapos.ui.components.Divider()
                    Row(Modifier.fillMaxWidth().clickable { editing = st }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(st.name + if (st.id == here.id) " (este equipo)" else "", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(st.kind.ifBlank { "Equipo" }, fontSize = 12.sp, color = ex.muted)
                        }
                        if (st.sells) Pill("Vende", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer, Modifier.padding(start = 4.dp))
                        if (st.charges) Pill("Cobra", ex.ok, ex.okSoft, Modifier.padding(start = 4.dp))
                        if (st.delivers) Pill("Entrega", ex.warn, ex.warnSoft, Modifier.padding(start = 4.dp))
                    }
                }
                Text("Cada equipo sale aquí solo la primera vez que abre la app con esto encendido: la computadora vende y cobra; el celular vende. " +
                    "Tócalo para cambiar lo que hace (un equipo puede vender y cobrar).", fontSize = 11.sp, color = ex.muted)
            }
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                OrderSwitch("Apartar la mercancía del pedido", s.orderReserve) { v -> save { it.copy(orderReserve = v) } }
                com.vitrinapos.ui.components.Divider()
                OrderChoice("El pedido vence en", Orders.expiryLabel(s.orderExpiry), Orders.expiryOptions.map { it to Orders.expiryLabel(it) }) { v -> save { it.copy(orderExpiry = v) } }
                com.vitrinapos.ui.components.Divider()
                OrderChoice("La caja puede cambiar precios", Orders.pricesLabel(s.orderPrices),
                    listOf(Orders.PRICES_YES, Orders.PRICES_PIN, Orders.PRICES_NO).map { it to Orders.pricesLabel(it) }) { v -> save { it.copy(orderPrices = v) } }
                com.vitrinapos.ui.components.Divider()
                OrderSwitch("Usar despacho (por entregar)", s.orderDispatch) { v -> save { it.copy(orderDispatch = v) } }
                com.vitrinapos.ui.components.Divider()
                // La TV funciona por la nube: trabajando solo en la red del local (o en un equipo) no hay TV.
                val tv = Orders.tvCallAvailable(app.repo.role)
                OrderSwitch("Llamar el pedido en la TV", s.orderTvCall && tv, enabled = tv, note = if (tv) null else Orders.TV_NEEDS_CLOUD) { v -> save { it.copy(orderTvCall = v) } }
            }
            val old by app.repo.oldPrincipal.collectAsState()
            if (old != null) OldPrincipalNote()
            Text("Al vencer, el pedido se anula solo y lo apartado vuelve a estar disponible." +
                if (Orders.tvCallAvailable(app.repo.role)) " Con \"Llamar el pedido en la TV\", la TV de los clientes muestra \"Pase a caja\" al enviarlo; la caja también lo llama con \"Llamar\"." else "",
                fontSize = 12.sp, color = ex.muted)
        }
    }
    editing?.let { st ->
        var name by remember(st) { mutableStateOf(st.name) }
        var sells by remember(st) { mutableStateOf(st.sells) }
        var charges by remember(st) { mutableStateOf(st.charges) }
        var delivers by remember(st) { mutableStateOf(st.delivers) }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("¿Qué hace este equipo?") },
            text = {
                Column {
                    TextInput(name, { name = it.take(40) }, "Nombre (Caja 1, Celular de Luis…)")
                    listOf(Triple("Vende (prepara pedidos)", sells) { v: Boolean -> sells = v }, Triple("Cobra", charges) { v: Boolean -> charges = v },
                        Triple("Entrega (despacho)", delivers) { v: Boolean -> delivers = v }).forEach { (label, on, set) ->
                        Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on, { set(it) }); Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                com.vitrinapos.ui.components.EnterTextButton(enabled = name.isNotBlank() && (sells || charges || delivers), onClick = {
                    val updated = st.copy(name = name.trim(), sells = sells, charges = charges, delivers = delivers)
                    editing = null
                    save { cur ->
                        val l = Orders.stations(cur)
                        cur.copy(orderStations = Orders.encodeStations(if (l.any { it.id == st.id }) l.map { if (it.id == st.id) updated else it } else l + updated))
                    }
                }) { Text("Guardar") }
            },
            dismissButton = {
                Row {
                    if (st.id != here.id && Orders.stations(s).any { it.id == st.id }) TextButton(onClick = {
                        editing = null
                        save { cur -> cur.copy(orderStations = Orders.encodeStations(Orders.stations(cur).filter { it.id != st.id })) }
                    }) { Text("Quitar", color = ex.danger) }
                    TextButton(onClick = { editing = null }) { Text("Cancelar") }
                }
            },
        )
    }
}

@Composable
private fun OrderSwitch(title: String, on: Boolean, enabled: Boolean = true, note: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!on) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
            if (note != null) Text(note, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        Switch(on, onChange, enabled = enabled)
    }
}

/** El estado del pedido que ya no está por cobrar: "Anulado (se anuló su venta)" con la fecha y quién. */
@Composable
private fun OrderStatusNote(o: SaleOrder) {
    val ex = AppTheme.extra
    val bad = o.status == OrderStatus.VOID || o.status == OrderStatus.EXPIRED
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (bad) ex.dangerSoft else ex.okSoft).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(OrderStatus.label(o), fontWeight = FontWeight.Bold, color = if (bad) ex.danger else ex.ok)
        val when_ = listOfNotNull(o.voidedAt?.takeIf { o.status == OrderStatus.VOID }?.let { Time.dateTime(it) }, o.voidedBy.takeIf { o.status == OrderStatus.VOID && it.isNotBlank() }?.let { "por $it" })
        if (when_.isNotEmpty()) Text(when_.joinToString(" "), fontSize = 12.sp, color = ex.muted)
        if (OrderStatus.saleVoided(o)) Text("La venta${o.saleNumber?.let { " #${com.vitrinapos.data.saleNumberText(it)}" } ?: ""} se anuló: el pedido no se cobra ni se entrega.",
            fontSize = 12.sp, color = ex.muted)
        else if (o.status == OrderStatus.VOID && o.voidReason.isNotBlank()) Text("Motivo: ${o.voidReason}", fontSize = 12.sp, color = ex.muted)
    }
}

/** Red del local: el equipo principal tiene una versión vieja y no entiende los pedidos. */
@Composable
fun OldPrincipalNote() {
    val app = LocalAppState.current
    val old by app.repo.oldPrincipal.collectAsState()
    val name = old ?: return
    com.vitrinapos.ui.components.InfoNote(Orders.oldPrincipalText(name) + ". Mientras tanto, los pedidos quedan en este equipo con su QR.")
}

@Composable
private fun <T> OrderChoice(title: String, value: String, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f))
            Text("$value ▾", fontWeight = FontWeight.Bold)
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (v, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPick(v) }) }
        }
    }
}

/**
 * Este equipo entra solo a la lista de "¿Qué hace cada equipo?" la primera vez que abre la app con el modo encendido, con
 * su papel de fábrica (computadora: vende y cobra; celular: vende). No pide el permiso de Configuración: es una operación
 * del equipo (Op.RegisterStation) que solo lo agrega si no está y nunca cambia el papel de otro. Cambiar el papel sí lo pide.
 */
suspend fun AppState.registerOrderStation() {
    // De la base (no del flujo, que puede ir unos milisegundos atrasado).
    val s = kotlinx.coroutines.withContext(Dispatchers.IO) { repo.currentSettings() }
    if (!s.ordersOn || Orders.stations(s).any { it.id == repo.deviceId }) return
    // Un principal con una versión vieja no lo entiende: se anota cuando lo actualicen.
    if (repo.oldPrincipal.value != null) return
    runCatching { repo.registerStation(Orders.station(s, repo.deviceId, repo.localDeviceName, platform.isDesktop)) }
}

/** Pedidos de un período en Reportes: cobrados, vencidos, anulados, espera y por vendedor. */
@Composable
fun OrdersReportCard(from: Long, to: Long, branch: Long?) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val r by androidx.compose.runtime.produceState<com.vitrinapos.data.Repository.OrderReport?>(null, from, to, branch) { value = app.repo.orderReport(from, to, branch) }
    val rep = r ?: return
    if (rep.made == 0) return
    AppCard {
        Text("Pedidos (vender y cobrar en caja)", fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("Cobrados" to rep.paid.toString(), "Vencidos" to rep.expired.toString(), "Anulados" to rep.voided.toString(),
                "Espera promedio" to "${rep.avgWaitMin} min").forEach { (k, v) ->
                Column { Text(v, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp); Text(k, fontSize = 11.sp, color = ex.muted) }
            }
        }
        // Los cobrados cuya venta se anuló: no cuentan como cobrados (ni en la comisión); se ven con la fecha y quién.
        if (rep.saleVoided.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Anulados (se anuló su venta)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.muted)
            rep.saleVoided.take(8).forEach { o ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${o.number} · ${Orders.callName(o).ifBlank { o.clientName }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(o.saleNumber?.let { "Venta #${com.vitrinapos.data.saleNumberText(it)}" }, o.voidedAt?.let { Time.dateTime(it) }, o.voidedBy.takeIf { it.isNotBlank() }?.let { "por $it" })
                            .joinToString(" · "), fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(Money.format(o.total, s.currencySymbol), color = ex.danger, fontWeight = FontWeight.Bold)
                }
            }
            if (rep.saleVoided.size > 8) Text("y ${rep.saleVoided.size - 8} más", fontSize = 12.sp, color = ex.muted)
        }
        if (rep.bySeller.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Ventas por vendedor", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.muted)
            rep.bySeller.forEach { (name, n, amount) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(name, modifier = Modifier.weight(1f))
                    Text("$n ${if (n == 1) "pedido" else "pedidos"}", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
                    Text(Money.format(amount, s.currencySymbol), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
