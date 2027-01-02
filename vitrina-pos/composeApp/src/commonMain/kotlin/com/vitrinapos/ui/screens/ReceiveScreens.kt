package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.Money
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PriceChange
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReceiveDraft
import com.vitrinapos.data.ReceiveLine
import com.vitrinapos.data.Receiving
import com.vitrinapos.data.SupplierOrders
import com.vitrinapos.data.Time
import com.vitrinapos.data.closeReceivedOrder
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.ncfProblem
import com.vitrinapos.data.purchaseNumber
import com.vitrinapos.data.receiveGoods
import com.vitrinapos.data.saveReceiving
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Product
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TrackUnsaved
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

/** Para las capturas y las pruebas: abrir ya con el resumen o con un código que no se conoce. */
object ReceivePreview {
    var done: ReceiveDone? = null
    var unknown: String? = null
    var last: String? = null
    fun reset() { done = null; unknown = null; last = null }
}

/** Lo que se muestra en "✅ Mercancía recibida". */
data class ReceiveDone(
    val purchaseId: Long,
    val supplier: String,
    val ncf: String,
    val products: Int,
    val units: Double,
    val total: Long,
    val credit: Boolean,
    val dueAt: Long?,
    /** (producto, precio nuevo). */
    val prices: List<Pair<Product, Long>>,
    val missing: List<Receiving.Missing>,
    val names: Map<Long, String>,
    val orderId: Long?,
    val phone: String,
)

private fun dayText(ms: Long): String = "${Time.shortDate(ms)} ${Time.local(ms).year}"

/** "RD$23,622.00" → "RD$795" en los precios redondos. */
private fun priceText(c: Long, sym: String) = Money.format(c, sym).removeSuffix(".00")

/**
 * Recibir mercancía contra el pedido con el escáner (74). Cada producto escaneado (lector USB o Bluetooth, la cámara del
 * celular o escribiendo el código) suma 1 a "Llegó"; tocar una fila deja escribir cuántos llegaron y el costo. Cada fila
 * dice si llegó completo, si falta o sobra, si no estaba en el pedido o si cambió el costo; si cambió, se elige el precio.
 * "Guardar y seguir luego" lo deja guardado en el pedido (también para otro equipo) y "Terminar" lo entra como compra.
 */
@Composable
fun ReceiveGoodsScreen(orderId: Long?, supplierId: Long?) {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val suppliers by app.repo.suppliers.collectAsState()
    val orders by app.repo.purchaseOrders.collectAsState()
    var currentOrder by remember { mutableStateOf(orderId) }
    var done by remember { mutableStateOf(ReceivePreview.done) }
    val live = orders.firstOrNull { it.id == currentOrder }
    // Al terminar, el pedido se quita (o cambia): detrás del resumen se sigue viendo como estaba.
    val kept = remember { mutableStateOf<com.vitrinapos.db.PurchaseOrder?>(null) }
    LaunchedEffect(live) { if (live != null) kept.value = live }
    val order = live ?: kept.value.takeIf { done != null }
    val byId = remember(products) { products.associateBy { it.id } }
    val lines = remember { mutableStateListOf<ReceiveLine>() }
    var loaded by remember { mutableStateOf(false) }
    var ncf by remember { mutableStateOf("") }
    var tax by remember { mutableStateOf<Long?>(null) }
    var payment by remember { mutableStateOf(PaymentMethods.CREDIT) }
    var supplierPick by remember { mutableStateOf(supplierId) }
    var dirty by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf(ReceivePreview.last) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var unknown by remember { mutableStateOf(ReceivePreview.unknown) }
    var creating by remember { mutableStateOf<String?>(null) }
    var linking by remember { mutableStateOf<String?>(null) }
    var askFinish by remember { mutableStateOf(false) }
    var editTax by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    // Lo que ya se llevaba recibido (en este equipo o en otro), o el pedido para empezar.
    LaunchedEffect(order?.id, products.isNotEmpty()) {
        if (loaded || products.isEmpty()) return@LaunchedEffect
        if (orderId != null && order == null) return@LaunchedEffect
        val draft = order?.let { Receiving.parse(it.receiving) }
        lines.clear()
        if (draft != null) {
            lines += draft.lines.filter { it.productId in byId }
            ncf = draft.ncf; tax = draft.tax; payment = draft.paymentMethod
        } else if (order != null) lines += Receiving.fromOrder(SupplierOrders.parse(order.lines)) { byId[it]?.cost }
        loaded = true
    }
    TrackUnsaved(dirty && done == null)

    val supplier = (order?.supplierId ?: supplierPick)?.let { id -> suppliers.firstOrNull { it.id == id } }
    val supplierName = supplier?.name ?: order?.supplierName.orEmpty()
    val canPrice = app.can(Permission.CATALOG_EDIT)
    fun rateOf(p: Product) = Itbis.lineRate(p.taxable == 1L, p.taxRate, s.taxRate)
    val totals = Receiving.totals(lines)
    val autoTax = Receiving.tax(lines) { id -> byId[id]?.let(::rateOf) ?: 0.0 }
    val taxNow = tax ?: autoTax
    val ncfError = ncf.takeIf { it.isNotBlank() }?.let { ncfProblem(it) }
    val now = Time.now()

    fun change(i: Int, l: ReceiveLine) { lines[i] = l; dirty = true }

    fun addScan(p: Product, k: Pack?, qty: Double = 1.0) {
        if (p.serialized == 1L) { app.toast("${p.fullName} lleva IMEI: recíbelo con Nueva compra"); app.platform.scanFeedback(false); return }
        if (p.isService == 1L) { app.toast("${p.fullName} es un servicio: no entra al inventario"); app.platform.scanFeedback(false); return }
        val cost = if (k != null) Math.round(p.cost * k.qty) else p.cost
        val (list, i) = Receiving.scan(lines, p.id, cost, k?.name.orEmpty(), k?.qty ?: 0.0, qty)
        lines.clear(); lines += list
        dirty = true
        last = p.fullName
        app.platform.scanFeedback(true)
        if (!lines[i].wasOrdered && list.size > 0 && lines[i].arrived == qty) app.toast("${p.fullName} no estaba en el pedido")
    }

    fun onCode(raw: String) {
        val code = raw.trim()
        if (code.isEmpty()) return
        app.repo.packForCode(code, products)?.let { (p, k) -> addScan(p, k); return }
        app.repo.productForCode(code, products)?.let { addScan(it, null); return }
        app.platform.scanFeedback(false)
        unknown = code
    }

    // El lector de códigos (USB o Bluetooth): en cualquier momento, aunque haya un campo escrito.
    val onWedge by rememberUpdatedState<(String) -> Unit> { code -> app.wedgeSeen = true; onCode(code) }
    DisposableEffect(Unit) {
        val stop = ScanWedge.listen { code -> if (done == null && editing == null && creating == null) { onWedge(code); true } else false }
        onDispose { stop() }
    }
    val camera = rememberBarcodeScanner { onCode(it) }

    fun draft() = ReceiveDraft(lines.toList(), ncf.trim(), tax, payment)

    fun saveLater() {
        if (saving) return
        if (lines.isEmpty()) { app.toast("Escanea lo que llegó antes de guardar"); return }
        saving = true
        scope.launch {
            runCatching { app.repo.saveReceiving(currentOrder, supplier?.id, supplierName, draft()) }
                .onSuccess { id -> currentOrder = id; dirty = false; app.unsaved = null; app.toast("Guardado: sigue cuando quieras, aquí o en otro equipo"); app.back() }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
            saving = false
        }
    }

    fun pricesToApply(): List<Pair<Product, Long>> = if (!canPrice) emptyList() else lines.filter { it.arrived > 0 }.mapNotNull { l ->
        val p = byId[l.productId] ?: return@mapNotNull null
        Receiving.chosenPrice(l, p.price, p.cost, rateOf(p), s.pricesIncludeTax)?.let { p to it }
    }.distinctBy { it.first.id }

    fun finish() {
        if (saving) return
        if (ncfError != null) { app.toast("Revisa la factura del proveedor: $ncfError"); return }
        if (lines.none { it.arrived > 0 }) { app.toast("No llegó nada: escanea lo que llegó"); return }
        saving = true
        askFinish = false
        val list = lines.toList()
        val prices = pricesToApply()
        val due = if (payment == PaymentMethods.CREDIT) Receiving.dueAt(now) else null
        scope.launch {
            runCatching {
                app.repo.receiveGoods(currentOrder, supplier?.id, supplierName, ncf, now, list, taxNow, payment, due, prices.map { PriceChange(it.first.id, it.second) })
            }.onSuccess { id ->
                dirty = false
                val missing = if (currentOrder != null) Receiving.missing(list) else emptyList()
                val t = Receiving.totals(list)
                done = ReceiveDone(id, supplierName, ncf.trim().uppercase(), t.products, t.units, t.subtotal + taxNow, payment == PaymentMethods.CREDIT, due, prices,
                    missing, list.associate { it.productId to (byId[it.productId]?.fullName ?: "") }, currentOrder, supplier?.phone.orEmpty())
            }.onFailure { app.toast(it.message ?: "No se pudo terminar") }
            saving = false
        }
    }

    fun tryFinish() {
        val pending = lines.count { it.wasOrdered && !it.checked && it.arrived <= 0 }
        if (pending > 0) askFinish = true else finish()
    }

    val title = "Recibir mercancía"
    val subtitle = listOfNotNull(currentOrder?.takeIf { order?.lines?.isNotBlank() == true }?.let { "Pedido #$it" } ?: "Sin pedido", supplierName.ifBlank { null }).joinToString(" · ")

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(title, subtitle = subtitle, onBack = { app.back() }) {
                if (wide) {
                    OutlinedButton(onClick = ::saveLater, enabled = !saving, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(44.dp).testTag("guardar-luego")) {
                        Text("Guardar y seguir luego", fontWeight = FontWeight.Bold)
                    }
                    Button(onClick = ::tryFinish, enabled = !saving, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(44.dp).testTag("terminar")) {
                        Text("Terminar", fontWeight = FontWeight.Bold)
                    }
                }
            }
            val scanBox: @Composable () -> Unit = { ScanBox(last, camera, ::onCode) }
            val table: @Composable () -> Unit = {
                ReceiveTable(lines, byId, sym, wide) { i -> editing = i }
            }
            val side: @Composable ColumnScope.() -> Unit = {
                SideCard(order, supplierName, suppliers.takeIf { currentOrder == null }, supplier, { supplierPick = it?.id; dirty = true }, ncf, { ncf = it; dirty = true }, ncfError,
                    totals, taxNow, payment, { payment = it; dirty = true }, now, sym, onTax = { editTax = true },
                    onManual = order?.takeIf { it.lines.isNotBlank() && it.receiving.isBlank() }?.let { o -> { app.replace(purchaseOrderEntry(o)) } })
                lines.forEachIndexed { i, l ->
                    val p = byId[l.productId] ?: return@forEachIndexed
                    if (Receiving.costTrend(l, p.cost) != 0) CostCard(l, p, sym, canPrice, rateOf(p), s.pricesIncludeTax) { change(i, it) }
                }
            }
            if (wide) {
                Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1.5f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        scanBox(); table()
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = side)
                }
            } else {
                Column(Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    scanBox(); table(); side()
                }
                Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = ::saveLater, enabled = !saving, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).height(52.dp).testTag("guardar-luego")) {
                            Text("Guardar y seguir luego", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 15.sp, fontSize = 13.5.sp)
                        }
                        Button(onClick = ::tryFinish, enabled = !saving, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).height(52.dp).testTag("terminar")) {
                            Text("Terminar", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    editing?.let { i ->
        val l = lines.getOrNull(i)
        val p = l?.let { byId[it.productId] }
        if (l == null || p == null) editing = null
        else LineDialog(l, p, sym, onDismiss = { editing = null }, onRemove = { lines.removeAt(i); dirty = true; editing = null }) { changed -> change(i, changed); editing = null }
    }
    unknown?.let { code ->
        UnknownReceiveDialog(code, canCreate = app.can(Permission.CATALOG_EDIT), onDismiss = { unknown = null },
            onCreate = { unknown = null; creating = code }, onPick = { unknown = null; linking = code })
    }
    creating?.let { code ->
        QuickProductDialog(code, supplier?.id, onDismiss = { creating = null }) { p -> creating = null; addScan(p, null) }
    }
    linking?.let { code ->
        ProductPickerDialog(products.filter { it.isService == 0L && it.serialized == 0L }, title = "¿Qué producto es?", onDismiss = { linking = null }, onPick = { p ->
            linking = null
            addScan(p, null)
            // El código queda guardado en el producto (si se puede): la próxima vez entra directo.
            if (app.can(Permission.CATALOG_EDIT)) scope.launch { runCatching { app.repo.addProductCode(p.id, code) }.onFailure { app.toast(it.message ?: "No se pudo guardar el código") } }
        })
    }
    if (askFinish) {
        val pending = lines.count { it.wasOrdered && !it.checked && it.arrived <= 0 }
        ConfirmDialog(
            "¿Terminar de recibir?", "$pending ${if (pending == 1) "producto del pedido no se ha revisado: cuenta" else "productos del pedido no se han revisado: cuentan"} como que no llegó.",
            "Terminar", onConfirm = ::finish, onDismiss = { askFinish = false },
        )
    }
    if (editTax) TaxDialog(taxNow, autoTax, s.taxName, onDismiss = { editTax = false }) { tax = it; dirty = true; editTax = false }
    done?.let { d -> ReceivedSheet(d, sym) }
}

// =============================== El escáner ===============================

@Composable
private fun ScanBox(last: String?, camera: (() -> Unit)?, onCode: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val primary = MaterialTheme.colorScheme.primary
    val lastText: @Composable (Modifier) -> Unit = { m ->
        Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("Último: ") }
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(last.orEmpty()) }
            append(" ✓")
        }, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = m.testTag("ultimo"))
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    // En el celular, "Último" va debajo (así cabe lo que se escribe y el aviso completo).
    val narrow = maxWidth < 520.dp
    Column(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(14.dp)).border(2.dp, primary, RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface).padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
    ) {
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
        if (camera != null) Icon(Icons.Rounded.PhotoCamera, "Escanear con la cámara", tint = primary,
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = camera).padding(4.dp).testTag("camara"))
        else Icon(Icons.Rounded.QrCodeScanner, null, tint = AppTheme.extra.muted, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            text, { t -> text = t.filter { !it.isISOControl() }.take(64) },
            singleLine = true,
            textStyle = TextStyle(fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onCode(text); text = "" }),
            modifier = Modifier.weight(1f).testTag("escanear").onPreviewKeyEvent { e ->
                if ((e.key == Key.Enter || e.key == Key.NumPadEnter) && e.type == KeyEventType.KeyDown) {
                    // El lector ya lo entregó por su cuenta: aquí solo lo escrito a mano.
                    if (text.isNotBlank()) onCode(text)
                    text = ""
                    true
                } else false
            },
            decorationBox = { inner ->
                if (text.isEmpty()) Text("Escanea cada producto que llegó…", fontSize = 15.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            },
        )
        if (last != null && !narrow) {
            Spacer(Modifier.width(10.dp))
            lastText(Modifier.widthIn(max = 260.dp))
        }
    }
    if (last != null && narrow) lastText(Modifier.padding(start = 44.dp, bottom = 4.dp))
    }
    }
}

// =============================== La tabla ===============================

private data class RowTone(val fg: Color, val bg: Color, val row: Color)

@Composable
private fun toneOf(st: Receiving.Status): RowTone {
    val ex = AppTheme.extra
    val (ifg, ibg) = infoColors()
    val a = if (ex.isDark) 0.16f else 0.06f
    return when {
        st.missing -> RowTone(ex.danger, ex.dangerSoft, ex.danger.copy(alpha = a))
        st.extra -> RowTone(ifg, ibg, ifg.copy(alpha = a))
        st.cost -> RowTone(ex.warn, ex.warnSoft, ex.warn.copy(alpha = a))
        st.kind == Receiving.Kind.PENDING -> RowTone(ex.muted, ex.line, Color.Transparent)
        else -> RowTone(ex.ok, ex.okSoft, Color.Transparent)
    }
}

@Composable
private fun ReceiveTable(lines: List<ReceiveLine>, byId: Map<Long, Product>, sym: String, wide: Boolean, onEdit: (Int) -> Unit) {
    val ex = AppTheme.extra
    AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = if (wide) 16.dp else 12.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Head("Producto", Modifier.weight(if (wide) 2.6f else 2.2f))
            Head("Pedí", Modifier.weight(1f))
            Head("Llegó", Modifier.weight(1f))
            if (wide) Head("Costo", Modifier.weight(1.6f))
        }
        androidx.compose.material3.HorizontalDivider(color = ex.line)
        if (lines.isEmpty()) Text("Todavía no has escaneado nada. Pasa el lector por cada producto que llegó (o escribe su código y Enter).",
            fontSize = 13.5.sp, color = ex.muted, modifier = Modifier.padding(vertical = 14.dp))
        lines.forEachIndexed { i, l ->
            val p = byId[l.productId] ?: return@forEachIndexed
            val st = Receiving.status(l, p.cost)
            val tone = toneOf(st)
            Row(
                Modifier.fillMaxWidth().background(tone.row).clickable { onEdit(i) }.padding(vertical = 8.dp, horizontal = 2.dp).testTag("fila-${p.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(if (wide) 2.6f else 2.2f).padding(end = 6.dp)) {
                    Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (l.hasPack) Text("${Pack(l.packName, l.packQty, 0).let { com.vitrinapos.data.Packs.nameOf(it, 1.0) }} de ${l.packQty.fmtQty()}", fontSize = 11.5.sp, color = ex.muted)
                    Pill(st.text, tone.fg, tone.bg, Modifier.padding(top = 2.dp))
                }
                Text(if (l.wasOrdered) l.ordered.fmtQty() else "—", Modifier.weight(1f), fontSize = 14.5.sp)
                Text(l.arrived.fmtQty(), Modifier.weight(1f), fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                if (wide) {
                    val old = Receiving.oldCost(l, p.cost)
                    val trend = Receiving.costTrend(l, p.cost)
                    Text(buildAnnotatedString {
                        append(Money.format(l.cost, sym))
                        if (trend != 0) withStyle(SpanStyle(color = if (trend > 0) ex.danger else ex.ok)) { append(if (trend > 0) " ▲ era " else " ▼ era "); append(Money.plain(old).removeSuffix(".00")) }
                    }, Modifier.weight(1.6f), fontSize = 14.sp)
                }
            }
            androidx.compose.material3.HorizontalDivider(color = ex.line)
        }
    }
}

@Composable
private fun Head(text: String, modifier: Modifier) {
    Text(text, modifier, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
}

// =============================== La tarjeta del pedido ===============================

@Composable
private fun SideRow(label: String, value: String, strong: Boolean = false, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = if (strong) 16.sp else 14.sp, fontWeight = if (strong) FontWeight.ExtraBold else null)
        Text(value, fontSize = if (strong) 16.sp else 14.sp, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Medium, textAlign = TextAlign.End)
    }
}

@Composable
private fun SideCard(
    order: com.vitrinapos.db.PurchaseOrder?, supplierName: String, pickFrom: List<com.vitrinapos.db.Supplier>?, supplier: com.vitrinapos.db.Supplier?,
    onSupplier: (com.vitrinapos.db.Supplier?) -> Unit, ncf: String, onNcf: (String) -> Unit, ncfError: String?, totals: Receiving.Totals, tax: Long,
    payment: String, onPayment: (String) -> Unit, now: Long, sym: String, onTax: () -> Unit, onManual: (() -> Unit)?,
) {
    val ex = AppTheme.extra
    val app = LocalAppState.current
    AppCard(Modifier.fillMaxWidth().testTag("tarjeta-pedido")) {
        val ordered = order?.lines?.isNotBlank() == true
        Text(if (ordered) "Pedido a ${supplierName.ifBlank { SupplierOrders.NO_SUPPLIER }}" else "Mercancía sin pedido", fontWeight = FontWeight.ExtraBold, fontSize = 16.5.sp)
        Spacer(Modifier.height(4.dp))
        if (pickFrom != null) DropdownField("Proveedor", supplier, pickFrom, { it.name }, onSupplier, noneLabel = "Sin proveedor")
        if (ordered && order != null) { SideRow("Pedido del", dayText(order.createdAt)); androidx.compose.material3.HorizontalDivider(color = ex.line) }
        TextInput(ncf, { onNcf(it.uppercase().filter { c -> c.isLetterOrDigit() }.take(13)) }, "Factura del proveedor (NCF)", Modifier.fillMaxWidth().padding(vertical = 4.dp),
            error = ncfError, placeholder = "B0100000123")
        SideRow("Productos", "${totals.lines} · ${totals.checked} ${if (totals.checked == 1) "revisado" else "revisados"}")
        androidx.compose.material3.HorizontalDivider(color = ex.line)
        if (tax > 0 || totals.subtotal > 0) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onTax).testTag("itbis"), verticalAlignment = Alignment.CenterVertically) {
                SideRow("${app.settings.taxName} de la factura", Money.format(tax, sym) + " ✎")
            }
            androidx.compose.material3.HorizontalDivider(color = ex.line)
        }
        // Cómo se paga: a crédito queda en Por pagar con su vencimiento.
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Pago", Modifier.weight(1f), fontSize = 14.sp)
            com.vitrinapos.ui.components.FlatFilterChip(selected = payment == PaymentMethods.CREDIT, onClick = { onPayment(PaymentMethods.CREDIT) },
                label = { Text("A crédito · vence ${Time.shortDate(Receiving.dueAt(now))}") }, shape = RoundedCornerShape(10.dp))
            com.vitrinapos.ui.components.FlatFilterChip(selected = payment == PaymentMethods.CASH, onClick = { onPayment(PaymentMethods.CASH) },
                label = { Text("Contado") }, shape = RoundedCornerShape(10.dp))
        }
        Spacer(Modifier.height(4.dp))
        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.onSurface, thickness = 2.dp)
        SideRow("Total que llegó", Money.format(totals.subtotal + tax, sym), strong = true, modifier = Modifier.testTag("total-llego"))
        if (onManual != null) Text("¿Prefieres la compra a mano? Abrirla", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onManual).padding(vertical = 4.dp).testTag("compra-a-mano"))
    }
}

// =============================== El costo cambió ===============================

@Composable
private fun CostCard(l: ReceiveLine, p: Product, sym: String, canPrice: Boolean, rate: Double, included: Boolean, onChange: (ReceiveLine) -> Unit) {
    val ex = AppTheme.extra
    val up = l.unitCost > p.cost
    val same = Receiving.sameMarginPrice(p.price, p.cost, l.unitCost, rate, included)
    val gain = Receiving.gainPct(p.price, p.cost, rate, included)
    val chosen = Receiving.chosenPrice(l, p.price, p.cost, rate, included)
    Surface(shape = RoundedCornerShape(16.dp), color = ex.warnSoft, border = BorderStroke(1.dp, ex.warn.copy(alpha = 0.35f)), modifier = Modifier.fillMaxWidth().testTag("costo-${p.id}")) {
        Column(Modifier.padding(14.dp)) {
            Text("💲 ${if (up) "Costo subió" else "Costo bajó"}: ${p.fullName}", fontWeight = FontWeight.ExtraBold, color = ex.warn, fontSize = 15.5.sp)
            Text(buildAnnotatedString {
                append("De ${priceText(p.cost, sym)} a ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(priceText(l.unitCost, sym)) }
                append(" (${Receiving.changeText(p.cost, l.unitCost)})")
                if (l.hasPack) append(" cada unidad")
                append(". Ahora lo vendes a ${priceText(p.price, sym)}.")
            }, fontSize = 13.5.sp, modifier = Modifier.padding(top = 2.dp))
            if (!canPrice) {
                Text("Para cambiar el precio hace falta el permiso para editar productos.", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
                return@Column
            }
            if (same == p.price) return@Column
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).border(1.5.dp, ex.line, RoundedCornerShape(12.dp))) {
                Seg("Dejar ${priceText(p.price, sym)}", chosen == null, Modifier.weight(1f).testTag("dejar-${p.id}")) { onChange(l.copy(priceSet = true, newPrice = null)) }
                Seg("${if (up) "Subir" else "Bajar"} a ${priceText(same, sym)}" + (gain?.let { " (misma ganancia $it %)" } ?: ""), chosen == same, Modifier.weight(1f).testTag("subir-${p.id}")) {
                    onChange(l.copy(priceSet = true, newPrice = same))
                }
            }
        }
    }
}

@Composable
private fun Seg(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Text(text, modifier.fillMaxHeight().background(if (on) primary else MaterialTheme.colorScheme.surface).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp,
        textAlign = TextAlign.Center, lineHeight = 16.sp)
}

// =============================== Ventanas ===============================

/** Tocar una fila: cuántos llegaron y a qué costo (o quitarla si no estaba en el pedido). */
@Composable
private fun LineDialog(l: ReceiveLine, p: Product, sym: String, onDismiss: () -> Unit, onRemove: () -> Unit, onSave: (ReceiveLine) -> Unit) {
    var qty by remember { mutableStateOf<Double?>(l.arrived) }
    var cost by remember { mutableStateOf<Long?>(l.cost) }
    val app = LocalAppState.current
    val what = if (l.hasPack) Pack(l.packName, l.packQty, 0).let { com.vitrinapos.data.Packs.nameOf(it, 1.0).lowercase() } else "unidad"
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(p.fullName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (l.wasOrdered) "Pediste ${l.ordered.fmtQty()}" + (if (l.hasPack) " ($what de ${l.packQty.fmtQty()})" else "") else "No estaba en el pedido",
                    fontSize = 13.5.sp, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    QtyInput(qty, { qty = it }, "¿Cuántos llegaron?", Modifier.weight(1f))
                    if (l.wasOrdered) TextButton(onClick = { qty = l.ordered }) { Text("Todo (${l.ordered.fmtQty()})") }
                }
                MoneyInput(cost, { cost = it }, "Costo por $what sin ${app.settings.taxName}")
                if (!l.wasOrdered) TextButton(onClick = onRemove) { Text("Quitar de lo recibido", color = AppTheme.extra.danger) }
            }
        },
        confirmButton = {
            EnterButton(onClick = { onSave(l.copy(arrived = (qty ?: 0.0).coerceAtLeast(0.0), cost = (cost ?: 0).coerceAtLeast(0), checked = true)) }, modifier = Modifier.testTag("listo-fila")) { Text("Listo") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** El ITBIS que dice la factura (si no, el de cada producto). */
@Composable
private fun TaxDialog(current: Long, auto: Long, taxName: String, onDismiss: () -> Unit, onSave: (Long?) -> Unit) {
    var v by remember { mutableStateOf<Long?>(current) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$taxName de la factura") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Escribe el que dice la factura del proveedor. Sin cambiarlo, es el de cada producto (${Money.format(auto, LocalAppState.current.settings.currencySymbol)}).",
                    fontSize = 13.sp, color = AppTheme.extra.muted)
                MoneyInput(v, { v = it }, taxName)
            }
        },
        confirmButton = { EnterButton(onClick = { onSave(v?.takeIf { it != auto }) }) { Text("Listo") } },
        dismissButton = { TextButton(onClick = { onSave(null) }) { Text("Usar el de cada producto") } },
    )
}

/** Un código que no es de ningún producto: crearlo rápido o decir cuál de los productos es. */
@Composable
private fun UnknownReceiveDialog(code: String, canCreate: Boolean, onDismiss: () -> Unit, onCreate: () -> Unit, onPick: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("No conozco este código") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(code, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.testTag("codigo-desconocido"))
                Text("Ningún producto tiene este código. Si es nuevo, créalo aquí mismo; si ya lo tienes, elígelo y el código queda guardado en él.",
                    fontSize = 13.5.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            if (canCreate) EnterButton(onClick = onCreate, modifier = Modifier.testTag("crear-producto")) { Text("Crear producto") }
            else TextButton(onClick = onPick) { Text("Es uno que ya tengo") }
        },
        dismissButton = {
            Row {
                if (canCreate) TextButton(onClick = onPick, modifier = Modifier.testTag("elegir-producto")) { Text("Es uno que ya tengo") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/** Crear rápido el producto que llegó: nombre, costo y precio (con el código ya puesto). */
@Composable
private fun QuickProductDialog(code: String, supplierId: Long?, onDismiss: () -> Unit, onCreated: (Product) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var name by remember { mutableStateOf("") }
    var cost by remember { mutableStateOf<Long?>(null) }
    var price by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ok = name.isNotBlank() && (price ?: 0) > 0
    fun save() {
        if (!ok || busy) return
        busy = true
        scope.launch {
            runCatching {
                val id = app.repo.saveProduct(ProductDraft(null, name.trim(), code, null, supplierId, cost ?: 0, price ?: 0, 0.0, 0.0, "und", true, true, null, ""))
                app.repo.productById(id) ?: error("No se pudo crear")
            }.onSuccess { onCreated(it) }.onFailure { app.toast(it.message ?: "No se pudo crear"); busy = false }
        }
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Producto nuevo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Código $code", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextInput(name, { name = it }, "Nombre", capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MoneyInput(cost, { cost = it }, "Costo sin ${app.settings.taxName}", Modifier.weight(1f))
                    MoneyInput(price, { price = it }, "Precio de venta", Modifier.weight(1f))
                }
                Text("Lo demás (categoría, foto, mínimo…) lo completas después en su ficha.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = { EnterButton(onClick = ::save, enabled = ok && !busy, modifier = Modifier.testTag("guardar-producto")) { Text("Crear y sumar 1") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// =============================== ✅ Mercancía recibida ===============================

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ReceivedSheet(d: ReceiveDone, sym: String) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    var pending by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val number by androidx.compose.runtime.produceState<Long?>(null, d.purchaseId) { value = app.repo.purchaseNumber(d.purchaseId) }
    /** Listo (o imprimir etiquetas): si lo que faltó no se dejó pendiente, el pedido se quita. */
    fun close(then: () -> Unit) {
        if (closing) return
        app.unsaved = null
        val id = d.orderId
        if (id == null || d.missing.isEmpty() || pending) { ReceivePreview.reset(); then(); return }
        closing = true
        scope.launch {
            runCatching { app.repo.closeReceivedOrder(id) }.onFailure { app.toast(it.message ?: "No se pudo quitar el pedido") }
            ReceivePreview.reset(); then()
        }
    }
    AdaptiveSheet(onDismiss = { close { app.back() } }, width = 560.dp, maxHeight = 760.dp, tag = "mercancia-recibida") { _ ->
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState())) {
            Text("✅ Mercancía recibida", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            Text(listOf(d.supplier.ifBlank { "Sin proveedor" }, if (d.ncf.isNotBlank()) "factura ${d.ncf}" else "sin factura", number?.let { "compra #$it" }).filterNotNull().joinToString(" · "),
                fontSize = 13.5.sp, color = ex.muted)
            Spacer(Modifier.height(12.dp))
            AppCard(Modifier.fillMaxWidth()) {
                SumRow("Entró al inventario", "${d.products} ${if (d.products == 1) "producto" else "productos"} · ${d.units.fmtQty()} ${if (d.units == 1.0) "unidad" else "unidades"}")
                androidx.compose.material3.HorizontalDivider(color = ex.line)
                if (d.credit) SumRow("Se anotó en Por pagar", Money.format(d.total, sym) + (d.dueAt?.let { " · vence ${Time.shortDate(it)}" } ?: ""))
                else SumRow("Pagada al contado", Money.format(d.total, sym))
                androidx.compose.material3.HorizontalDivider(color = ex.line)
                SumRow("Precios cambiados", if (d.prices.isEmpty()) "Ninguno" else "${d.prices.size} (" + d.prices.joinToString(", ") { (p, c) -> "${shortName(p.fullName)} → ${priceText(c, sym)}" } + ")")
            }
            if (d.missing.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Surface(shape = RoundedCornerShape(16.dp), color = ex.danger.copy(alpha = if (ex.isDark) 0.16f else 0.06f), border = BorderStroke(1.dp, ex.danger.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth().testTag("falto")) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Faltó mercancía · ${Money.format(d.missing.sumOf { it.amount }, sym)}", fontWeight = FontWeight.ExtraBold, color = ex.danger, fontSize = 16.sp)
                        d.missing.forEach { m ->
                            SumRow(d.names[m.line.productId].orEmpty(), m.text, bold = false)
                            androidx.compose.material3.HorizontalDivider(color = ex.danger.copy(alpha = 0.15f))
                        }
                        FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { claim(app, d, number, sym) }, shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface),
                                modifier = Modifier.testTag("reclamar")) { Text("💬 Reclamar por WhatsApp", fontWeight = FontWeight.Bold) }
                            OutlinedButton(onClick = { pending = true }, enabled = !pending, shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.testTag("dejar-pendiente")) {
                                Text(if (pending) "✓ Queda pendiente en el pedido #${d.orderId}" else "Dejar pendiente en el pedido", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (d.prices.isNotEmpty() && app.allows(Screen.LabelDesigner)) OutlinedButton(onClick = {
                close { app.back(); app.openLabelsFor(d.prices.map { AppState.LabelItem(it.first.id, 1) }) }
            }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("etiquetas")) { Text("🏷️ Imprimir etiquetas de precio (${d.prices.size})", fontWeight = FontWeight.Bold) }
            EnterButton(onClick = { close { app.back() } }, enabled = !closing, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("listo")) { Text("Listo", fontWeight = FontWeight.Bold) }
        }
    }
}

private fun shortName(name: String): String = name.split(' ').take(2).joinToString(" ")

@Composable
private fun SumRow(label: String, value: String, bold: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f), fontSize = 14.5.sp)
        Text(value, Modifier.weight(1.7f), fontSize = 14.5.sp, fontWeight = if (bold) FontWeight.Bold else null, textAlign = TextAlign.End)
    }
}

/** "Reclamar por WhatsApp": con el teléfono del proveedor abre WhatsApp con lo que faltó; si no, lo comparte o lo copia. */
private fun claim(app: AppState, d: ReceiveDone, number: Long?, sym: String) {
    val text = Receiving.claimText(app.settingsNow.businessName, d.orderId, d.ncf, d.missing, { d.names[it].orEmpty() }, sym) +
        (number?.let { "\n(Nuestra compra #$it)" } ?: "")
    val phone = whatsappNumber(d.phone, app.settingsNow.whatsappCountry)
    if (phone != null && app.platform.openUrl(SupplierOrders.whatsappUrl(phone, text))) return
    app.platform.shareText(text, "Lo que faltó · ${d.supplier}")
    if (app.platform.isDesktop) app.toast(if (phone == null) "El proveedor no tiene teléfono: el mensaje se copió para pegarlo en WhatsApp" else "No se pudo abrir WhatsApp: el mensaje se copió")
    else if (phone == null) app.toast("El proveedor no tiene teléfono: elige dónde mandarlo")
}
