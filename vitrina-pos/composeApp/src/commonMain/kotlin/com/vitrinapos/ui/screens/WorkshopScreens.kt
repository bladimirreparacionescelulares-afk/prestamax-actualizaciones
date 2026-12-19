package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AskPrices
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RepairCharge
import com.vitrinapos.data.RepairLines
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.SaleDetail
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkshopReport
import com.vitrinapos.data.code
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.sellPrice
import com.vitrinapos.db.Product
import com.vitrinapos.db.RepairLine
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SheetTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

/** Quien ve los costos (y la ganancia): el dueño, el administrador, "Reportes y ganancias" o "Cambiar costos". */
@Composable
fun canSeeCosts(): Boolean = LocalAppState.current.let { it.can(Permission.REPORTS) || it.can(Permission.COST_EDIT) }

// ================= Precio y costo al vender =================

/**
 * La ventana de un servicio con "Precio y costo al vender" (liberaciones, desbloqueos…): el detalle que se pide, cuánto
 * costó y cuánto se cobra (lo último que se usó, o lo de la ficha), la ganancia en vivo y la última vez que se vendió.
 * Sin permiso de ver costos, solo el detalle y lo que se cobra (el costo queda el de la ficha).
 * [askCost] = false (un servicio normal en el taller): solo el precio.
 */
@Composable
fun AskPriceSheet(p: Product, button: String, onDismiss: () -> Unit, askCost: Boolean = true, onConfirm: (price: Long, cost: Long, detail: String) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val seeCost = canSeeCosts() && askCost
    val label = p.askDetail.trim().takeIf { askCost && it.isNotEmpty() }
    var detail by remember { mutableStateOf("") }
    var cost by remember { mutableStateOf<Long?>(p.cost) }
    var price by remember { mutableStateOf<Long?>(p.sellPrice) }
    var touched by remember { mutableStateOf(false) }
    val last by produceState<com.vitrinapos.db.LastItemOfProduct?>(null, p.id) { value = runCatching { app.repo.lastSoldOf(p.id) }.getOrNull() }
    // Lo último que se usó para este servicio (si no lo han cambiado todavía).
    LaunchedEffect(last) {
        val l = last ?: return@LaunchedEffect
        if (!touched && askCost) { cost = l.cost; price = l.price }
    }
    AdaptiveSheet(onDismiss = onDismiss, width = 480.dp, maxHeight = 620.dp, tag = "precio-al-vender") {
        SheetTitle(p.fullName, onDismiss)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (label != null) TextInput(detail, { detail = it }, label, accent = MaterialTheme.colorScheme.primary, placeholder = "Ej.: Samsung A15 · 356789…")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (seeCost) MoneyInput(cost, { cost = it; touched = true }, "Te costó", Modifier.weight(1f))
                MoneyInput(price, { price = it; touched = true }, if (askCost) "Cobras" else "Precio al cliente", Modifier.weight(1f),
                    error = if ((price ?: 0) <= 0 && touched) "Escribe cuánto cobras" else null)
            }
            val c = cost ?: 0
            val pr = price ?: 0
            if (seeCost && pr > 0) {
                val good = pr >= c
                Text(
                    if (good) AskPrices.gainText(pr, c, sym) else "Pierdes ${Money.whole(c - pr, sym)}",
                    color = if (good) AppTheme.extra.ok else AppTheme.extra.danger, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (good) AppTheme.extra.okSoft else AppTheme.extra.dangerSoft)
                        .padding(horizontal = 14.dp, vertical = 10.dp).testTag("precio-al-vender-ganancia"),
                )
            }
            last?.takeIf { askCost }?.let { l ->
                Text(AskPrices.lastText(l.detail, l.cost, l.price, l.soldAt, seeCost), fontSize = 13.sp, color = AppTheme.extra.muted)
            }
        }
        Spacer(Modifier.height(12.dp))
        com.vitrinapos.ui.components.EnterButton(
            onClick = { onConfirm(price ?: 0, if (seeCost) (cost ?: 0) else p.cost, detail) },
            enabled = (price ?: 0) > 0 && (cost ?: 0) >= 0,
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text(button, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

/** Vender: tocar o escanear un servicio con precio y costo al vender. */
@Composable
fun AskPriceCartSheet(productId: Long) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val p = products.firstOrNull { it.id == productId } ?: run { app.askPricePicker = null; return }
    AskPriceSheet(p, "Agregar al carrito", onDismiss = { app.askPricePicker = null }) { price, cost, detail ->
        app.askPricePicker = null
        app.addAskPriced(p, price, cost, detail)
    }
}

// ================= Piezas y servicios de la orden =================

/** Solo para las capturas de la guía: la ficha de la orden con "Pieza del inventario" o "Quitar" ya abiertos. */
object WorkshopPreview {
    var part = false
    var partQuery = ""
    var partPick: Long? = null
    var removeFirst = false
    /** El menú "Consultar" del IMEI ya abierto (para las capturas). */
    var lookup = false
    /** Reporte del taller con "Solo las que tienen nota" ya marcado (para las capturas). */
    var onlyNotes = false
}

private fun RepairLine.isPart() = kind == RepairLines.PART

/**
 * "Piezas y servicios" en la ficha de la orden: las piezas del inventario (salieron al agregarlas), los servicios y la mano
 * de obra; abajo lo que paga el cliente, el abono, lo que debe al retirar y (con permiso de ver costos) el costo y la
 * ganancia.
 */
@Composable
fun RepairLinesCard(r: RepairOrder, lines: List<RepairLine>, products: List<Product>, deposits: List<com.vitrinapos.data.RepairDeposit> = emptyList()) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val seeCost = canSeeCosts()
    val open = !RepairStatus.isClosed(r.status)
    val canEdit = open && app.can(Permission.WORKSHOP)
    val charge = RepairCharge.of(r.estimate, r.labor, lines)
    var addPart by remember { mutableStateOf(WorkshopPreview.part) }
    var addService by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(if (WorkshopPreview.removeFirst) lines.firstOrNull { it.isPart() } else null) }
    var labor by remember { mutableStateOf(false) }
    val byId = remember(products) { products.associateBy { it.id } }

    AppCard(Modifier.fillMaxWidth().testTag("orden-piezas")) {
        Text("Piezas y servicios", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        if (lines.isEmpty() && open) Text(
            "Lo que pongas aquí sale del inventario en ese momento, y al entregar ya está todo listo para cobrar.",
            fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
        )
        lines.forEach { l ->
            val p = l.productId?.let(byId::get)
            val sub = buildList {
                if (l.isPart()) add("${l.qty.fmtQty()} ×")
                if (l.free == 1L) add("sin cobrar")
                if (seeCost) add("costo ${Money.whole(RepairLines.cost(l), "")}")
                if (l.isPart() && open && p != null && p.trackStock == 1L) add("quedan ${p.stock.fmtQty()}")
                SaleDetail.mask(l.detail).takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ")
            LineRow(
                if (l.isPart()) Icons.Rounded.Inventory2 else Icons.Rounded.Handyman, l.name,
                if (l.isPart()) "Inventario" else "Servicio", l.isPart(), sub,
                if (l.free == 1L) "0" else Money.whole(RepairLines.amount(l), ""),
                onRemove = if (canEdit) ({ removing = l }) else null,
            )
            Divider()
        }
        // Mano de obra: lo que queda del presupuesto (o lo que se puso a mano).
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = canEdit) { labor = true }.padding(vertical = 8.dp).testTag("orden-mano-de-obra"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Icons.Rounded.Build)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Mano de obra", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(if (charge.laborAuto && lines.isNotEmpty()) "sin costo · lo que queda del presupuesto" else "sin costo", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            Text(Money.whole(charge.labor, ""), fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        if (canEdit) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { addPart = true }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("+ Pieza del inventario", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { addService = true }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("+ Servicio", fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        if (lines.isNotEmpty() || !charge.laborAuto) {
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp)) {
                SumRow("El cliente paga", Money.format(charge.total, sym), big = true)
                // "Abono (ya estaba en la caja · 16/12)": se ve de dónde salió el abono.
                if (r.deposit > 0) SumRow(depositLine(deposits), "−" + Money.format(r.deposit, sym), small = true)
                if (open) SumRow("Debe al retirar", Money.format((charge.total - r.deposit).coerceAtLeast(0), sym), big = true, color = AppTheme.extra.cta)
                if (seeCost) {
                    DashedLine()
                    SumRow("Costo (piezas y servicios)", Money.format(charge.cost, sym), small = true)
                    SumRow("Ganancia", Money.format(charge.profit, sym), big = true, color = if (charge.profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger)
                }
            }
            if (seeCost) Text("La ganancia solo la ve quien tiene permiso de ver costos.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }

    if (addPart) RepairPartSheet(r, products, onDismiss = { addPart = false }, initialQuery = WorkshopPreview.partQuery, initialPick = WorkshopPreview.partPick)
    if (addService) RepairServiceSheet(r, products, onDismiss = { addService = false })
    removing?.let { l -> RemoveRepairLineSheet(l, onDismiss = { removing = null }) }
    if (labor) RepairLaborDialog(r, lines, onDismiss = { labor = false }) { amount ->
        labor = false
        scope.launch { runCatching { app.repo.setRepairLabor(r.id, amount) }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
    }
}

@Composable
private fun LineIcon(icon: ImageVector) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun LineRow(icon: ImageVector, name: String, badge: String, part: Boolean, sub: String, amount: String, onRemove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        LineIcon(icon)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                val (fg, bg) = if (part) AppTheme.extra.ok to AppTheme.extra.okSoft else infoColors()
                Pill(badge, fg, bg)
            }
            if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(amount, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            if (onRemove != null) Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Quitar", onClick = onRemove), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Quitar $name", tint = AppTheme.extra.danger, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun SumRow(label: String, value: String, big: Boolean = false, small: Boolean = false, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (small) 0.dp else 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = if (small) 13.sp else 17.sp, color = if (small) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface)
        Text(value, fontSize = if (small) 13.sp else 19.sp, fontWeight = if (big) FontWeight.ExtraBold else FontWeight.Normal, color = if (small) AppTheme.extra.muted else color)
    }
}

@Composable
private fun DashedLine() {
    val c = AppTheme.extra.muted.copy(alpha = 0.5f)
    Canvas(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp)) {
        drawLine(c, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
    }
}

/**
 * "Pieza del inventario": buscar o escanear, ver cuántas quedan y su costo, la cantidad, el precio al cliente (el de la
 * ficha, se puede cambiar) y "Sin cobrar" (garantía o regalo). Las agotadas salen en gris y no se pueden elegir.
 */
@Composable
fun RepairPartSheet(r: RepairOrder, products: List<Product>, onDismiss: () -> Unit, initialQuery: String = "", initialPick: Long? = null) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val seeCost = canSeeCosts()
    var q by remember { mutableStateOf(initialQuery) }
    var pick by remember { mutableStateOf(initialPick) }
    var qty by remember { mutableStateOf<Double?>(1.0) }
    var price by remember { mutableStateOf<Long?>(initialPick?.let { id -> products.firstOrNull { it.id == id }?.sellPrice }) }
    var free by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val parts = products.filter { it.active == 1L && it.isService == 0L && it.washPlan.isBlank() }
    fun choose(p: Product) { pick = p.id; price = p.sellPrice; qty = 1.0 }
    val scanner = rememberBarcodeScanner { code ->
        val p = app.repo.productForCode(code, parts)
        if (p == null) app.toast("No hay una pieza con ese código") else { q = p.name; choose(p) }
    }
    val list = parts.filter { it.matches(q) }.take(40)
    val chosen = parts.firstOrNull { it.id == pick }
    val left = chosen?.let { if (it.trackStock == 1L) it.stock else null }
    val tooMany = left != null && (qty ?: 0.0) > left + 1e-9
    AdaptiveSheet(onDismiss = onDismiss, width = 520.dp, maxHeight = 720.dp, phoneHeight = 0.9f, tag = "pieza-del-inventario") {
        SheetTitle("Pieza del inventario", onDismiss)
        Spacer(Modifier.height(8.dp))
        SearchBox(q, { q = it }, "Buscar o escanear la pieza", Modifier.fillMaxWidth(), trailingExtra = scanner?.let { sc ->
            { IconButton(onClick = sc) { Icon(Icons.Rounded.QrCodeScanner, "Escanear", tint = MaterialTheme.colorScheme.primary) } }
        })
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(top = 6.dp)) {
            if (list.isEmpty()) Text("No hay piezas con ese nombre.", color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 12.dp))
            list.forEachIndexed { i, p ->
                if (i > 0) Divider()
                val out = p.trackStock == 1L && p.stock <= 0
                val imei = p.serialized == 1L
                val enabled = !out && !imei
                val sel = p.id == pick
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                        .clickable(enabled = enabled) { choose(p) }.padding(horizontal = 6.dp, vertical = 8.dp).alpha(if (enabled) 1f else 0.5f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProductImage(p.imagePath, p.name, Modifier.size(44.dp), textSize = 14)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        when {
                            out -> Text("Agotada", fontSize = 13.sp, color = AppTheme.extra.danger)
                            imei -> Text("Lleva IMEI · se agrega al entregar", fontSize = 13.sp, color = AppTheme.extra.muted)
                            else -> Text(listOfNotNull(
                                if (p.trackStock == 1L) "Quedan ${p.stock.fmtQty()}" else "Sin control de existencias",
                                if (seeCost) "costo ${Money.whole(p.cost, "")}" else null,
                            ).joinToString(" · "), fontSize = 13.sp, color = AppTheme.extra.muted)
                        }
                    }
                    Text(Money.whole(p.sellPrice, ""), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QtyInput(qty, { qty = it }, "Cantidad", Modifier.weight(1f))
            MoneyInput(if (free) 0 else price, { price = it }, "Precio al cliente", Modifier.weight(1f))
        }
        if (tooMany) Text("Solo quedan ${left?.fmtQty()}", color = AppTheme.extra.danger, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { free = !free }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append("Sin cobrar"); pop(); append(" (garantía o regalo)")
                }, fontSize = 15.sp)
                Text("Sale del inventario, pero no se cobra", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            Switch(free, { free = it })
        }
        Spacer(Modifier.height(8.dp))
        com.vitrinapos.ui.components.EnterButton(
            onClick = {
                val p = chosen ?: return@EnterButton
                busy = true
                scope.launch {
                    try {
                        app.repo.addRepairLine(r.id, p.id, qty ?: 1.0, if (free) 0 else price ?: 0, free = free)
                        app.toast("${p.fullName}: salió del inventario para ${r.code}")
                        onDismiss()
                    } catch (e: Exception) { app.toast(e.message ?: "No se pudo agregar") } finally { busy = false }
                }
            },
            enabled = chosen != null && (qty ?: 0.0) > 0 && !tooMany && !busy && (free || (price ?: -1) >= 0),
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Usar en esta orden", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

/** "+ Servicio" en la orden: se elige el servicio y se dice cuánto se cobra (y, si es de precio al vender, cuánto costó). */
@Composable
fun RepairServiceSheet(r: RepairOrder, products: List<Product>, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var q by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Product?>(null) }
    val services = products.filter { it.active == 1L && it.isService == 1L && it.sessions == 0L && it.washPlan.isBlank() }
    chosen?.let { p ->
        AskPriceSheet(p, "Usar en esta orden", onDismiss = { chosen = null }, askCost = p.askPrice == 1L) { price, cost, detail ->
            scope.launch {
                try {
                    app.repo.addRepairLine(r.id, p.id, 1.0, price, cost.takeIf { p.askPrice == 1L }, detail = detail)
                    app.toast("${p.fullName} agregado a ${r.code}")
                    chosen = null
                    onDismiss()
                } catch (e: Exception) { app.toast(e.message ?: "No se pudo agregar") }
            }
        }
        return
    }
    AdaptiveSheet(onDismiss = onDismiss, width = 480.dp, maxHeight = 640.dp, tag = "servicio-de-la-orden") {
        SheetTitle("Servicio", onDismiss, subtitle = "Liberaciones, servicios de páginas, trabajos de otro taller…")
        Spacer(Modifier.height(8.dp))
        SearchBox(q, { q = it }, "Buscar el servicio", Modifier.fillMaxWidth())
        Column(Modifier.weight(1f, fill = false).heightIn(min = 120.dp).touchVerticalScroll(rememberScrollState()).padding(top = 6.dp)) {
            val list = services.filter { it.matches(q) }
            if (list.isEmpty()) Text(
                if (services.isEmpty()) "Todavía no tienes servicios. Créalos en Productos → Nuevo → Servicio." else "No hay servicios con ese nombre.",
                color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 12.dp),
            )
            list.forEachIndexed { i, p ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { chosen = p }.padding(horizontal = 6.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LineIcon(Icons.Rounded.Handyman)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        if (p.askPrice == 1L) Text("Precio y costo al vender", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(Money.whole(p.sellPrice, ""), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (p.askPrice == 1L) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** Quitar una línea de la orden. Una pieza: "¿Qué pasó con la pieza?" (vuelve al inventario o se dañó y va a mermas). */
@Composable
fun RemoveRepairLineSheet(l: RepairLine, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val part = l.kind == RepairLines.PART
    var back by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    AdaptiveSheet(onDismiss = onDismiss, width = 460.dp, tag = "quitar-pieza") {
        SheetTitle("Quitar ${l.name}", onDismiss, subtitle = if (part) "¿Qué pasó con la pieza?" else "Se quita de la orden (no se cobra).")
        if (part) {
            Spacer(Modifier.height(10.dp))
            FateOption(Icons.AutoMirrored.Rounded.Undo, "Vuelve al inventario (no se usó)", back) { back = true }
            Spacer(Modifier.height(8.dp))
            FateOption(Icons.Rounded.Close, "Se dañó · va a mermas", !back, danger = true) { back = false }
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                busy = true
                scope.launch {
                    try {
                        app.repo.removeRepairLine(l.id, back)
                        app.toast(if (!part) "${l.name}: quitado" else if (back) "${l.name} volvió al inventario" else "${l.name} quedó en mermas")
                        onDismiss()
                    } catch (e: Exception) { app.toast(e.message ?: "No se pudo quitar") } finally { busy = false }
                }
            },
            enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Quitar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

/** Una opción de "¿Qué pasó con la pieza?" (la elegida con su borde de color). */
@Composable
fun FateOption(icon: ImageVector, text: String, selected: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val fg = if (!selected) MaterialTheme.colorScheme.onSurface else if (danger) ex.danger else ex.ok
    Surface(
        onClick = onClick, shape = RoundedCornerShape(22.dp), color = if (!selected) MaterialTheme.colorScheme.surface else if (danger) ex.dangerSoft else ex.okSoft,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) fg else ex.line), modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

/** La mano de obra de la orden: un monto, o "lo que queda del presupuesto". */
@Composable
fun RepairLaborDialog(r: RepairOrder, lines: List<RepairLine>, onDismiss: () -> Unit, onSave: (Long?) -> Unit) {
    val sym = LocalAppState.current.settings.currencySymbol
    val auto = RepairCharge.of(r.estimate, null, lines).labor
    var amount by remember { mutableStateOf<Long?>(r.labor) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mano de obra") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MoneyInput(amount, { amount = it }, "Mano de obra")
                Text(
                    "Vacío: lo que queda del presupuesto después de las piezas y servicios (${Money.format(auto, sym)}). Así el cliente paga lo que se le dijo.",
                    fontSize = 13.sp, color = AppTheme.extra.muted,
                )
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { onSave(amount) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ================= Reporte del taller =================

/** "Piezas usadas en el taller" por mes (producto y cantidad) y "Ganancia del taller" (solo con permiso de ver costos). */
@Composable
fun WorkshopReportScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val seeCost = canSeeCosts()
    var month by remember { mutableLongStateOf(WorkshopReport.month(Time.now()).first) }
    val lines by app.repo.repairLines.collectAsState()
    val repairs by app.repo.repairs.collectAsState()
    val report by produceState<WorkshopReport?>(null, month, lines, repairs) { value = app.repo.workshopReport(month) }
    var onlyNotes by remember { mutableStateOf(WorkshopPreview.onlyNotes) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Reporte del taller", subtitle = "Equipos entregados, piezas usadas y ganancia", onBack = { app.back() })
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        // Computadora: los equipos entregados a la izquierda y las piezas y la ganancia a la derecha.
        val wide = maxWidth >= 900.dp
        Column(
            Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Column(Modifier.widthIn(max = if (wide) 1180.dp else 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { month = WorkshopReport.shift(month, -1) }) { Icon(Icons.Rounded.ChevronLeft, "Mes anterior") }
                Text(WorkshopReport.monthName(month), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconButton(onClick = { month = WorkshopReport.shift(month, 1) }, enabled = month < WorkshopReport.month(Time.now()).first) { Icon(Icons.Rounded.ChevronRight, "Mes siguiente") }
            }
            val rep = report
            val delivered: @Composable () -> Unit = {
                AppCard(Modifier.fillMaxWidth().testTag("reporte-entregados")) {
                    Text("Equipos entregados", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                    Text(WorkshopReport.monthName(month).substringBefore(' '), fontSize = 13.sp, color = AppTheme.extra.muted)
                    Spacer(Modifier.height(6.dp))
                    val shown = rep?.ordersShown(onlyNotes).orEmpty()
                    if (rep != null && shown.isEmpty()) Text(if (onlyNotes) "Ningún equipo entregado este mes tiene nota." else "Este mes no se entregaron equipos.", color = AppTheme.extra.muted, fontSize = 14.sp)
                    shown.forEachIndexed { i, o ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.open(Screen.RepairDetail(o.id)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${o.code} · ${o.device}", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${o.client} · ${o.chargedText(sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
                                if (o.hasNote) RepairNoteLine(o.note)
                            }
                            if (seeCost) Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                                Text((if (o.profit >= 0) "+" else "−") + Money.whole(kotlin.math.abs(o.profit), ""), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp,
                                    color = if (o.profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger)
                                Text("ganancia", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                        }
                    }
                    Divider()
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onlyNotes = !onlyNotes }.padding(vertical = 4.dp).testTag("solo-con-nota"), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(onlyNotes, { onlyNotes = it })
                        Text("Solo las que tienen nota", fontSize = 14.sp)
                        val n = rep?.orders?.count { it.hasNote } ?: 0
                        if (n > 0) Text(" · $n", fontSize = 14.sp, color = AppTheme.extra.muted)
                    }
                }
            }
            val totals: @Composable () -> Unit = {
            AppCard(Modifier.fillMaxWidth().testTag("reporte-piezas")) {
                Text("Piezas usadas en el taller", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Text(WorkshopReport.monthName(month).substringBefore(' '), fontSize = 13.sp, color = AppTheme.extra.muted)
                Spacer(Modifier.height(6.dp))
                if (rep != null && rep.parts.isEmpty()) Text("Este mes no se usaron piezas del inventario en el taller.", color = AppTheme.extra.muted, fontSize = 14.sp)
                rep?.parts?.forEachIndexed { i, p ->
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontSize = 15.sp)
                            if (seeCost) Text("costo ${Money.format(p.cost, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Text(p.qty.fmtQty(), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
                if (rep != null && seeCost) {
                    Divider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Ganancia del taller", Modifier.weight(1f), fontSize = 15.sp)
                        Text(Money.whole(rep.profit, sym), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = if (rep.profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger)
                    }
                }
            }
            if (rep != null && seeCost) AppCard(Modifier.fillMaxWidth().testTag("reporte-ganancia-taller")) {
                Text("Ganancia del taller", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Text("De los equipos entregados en el mes", fontSize = 13.sp, color = AppTheme.extra.muted)
                Spacer(Modifier.height(6.dp))
                KeyValue("Equipos entregados", rep.delivered.toString())
                KeyValue("Cobrado (con el abono)", Money.format(rep.charged, sym))
                if (rep.tax > 0) KeyValue("${app.settings.taxName} de lo cobrado", "−" + Money.format(rep.tax, sym))
                KeyValue("Costo de piezas y servicios", "−" + Money.format(rep.cost, sym))
                Divider()
                KeyValue("Ganancia", Money.format(rep.profit, sym), strong = true, valueColor = if (rep.profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger)
            }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(12.dp)) { delivered() }
                Column(Modifier.weight(0.85f), verticalArrangement = Arrangement.spacedBy(12.dp)) { totals() }
            } else { delivered(); totals() }
            if (!seeCost) Text("La ganancia solo la ve quien tiene permiso de ver costos.", fontSize = 12.sp, color = AppTheme.extra.muted)
            Text(
                "Las piezas cuentan el mes en que salieron del inventario para una orden. Las que volvieron al inventario no cuentan; las dañadas están en Mermas.",
                fontSize = 12.sp, color = AppTheme.extra.muted,
            )
        }
        }
        }
    }
}
