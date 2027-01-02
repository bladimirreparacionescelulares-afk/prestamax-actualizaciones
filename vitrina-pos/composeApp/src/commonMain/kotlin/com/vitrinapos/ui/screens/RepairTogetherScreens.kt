package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.PartFate
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairCharge
import com.vitrinapos.data.RepairDeposit
import com.vitrinapos.data.RepairDue
import com.vitrinapos.data.RepairHandoff
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairLines
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.RepairsTogether
import com.vitrinapos.data.SaleDetail
import com.vitrinapos.data.StatusKind
import com.vitrinapos.data.code
import com.vitrinapos.data.deviceName
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.mainEcf
import com.vitrinapos.db.RepairLine
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.QtyStepper
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Taller: cobrar juntos varios equipos del mismo cliente (85) =================

/**
 * "Entregar" desde cualquier lugar (la lista, el tablero, la orden): si el cliente tiene otros equipos en el taller, antes
 * pregunta si se cobran juntos; si no, abre la entrega de siempre.
 */
fun AppState.startDelivery(r: RepairOrder) {
    if (RepairsTogether.openOf(r, repo.repairs.value).size >= 2) deliverAsk = r.id else open(Screen.RepairDeliver(r.id))
}

/** El azul del aviso "👥 Milicen tiene 3 equipos" (el mismo de los reingresos). */
@Composable
fun TogetherChip(r: RepairOrder, n: Int, modifier: Modifier = Modifier) {
    Pill("👥 " + RepairsTogether.chipText(r, n), returnInk(), returnSoft(), modifier.testTag("juntos-${r.code}"))
}

/** Lo que debe cada orden ("RD$1,300", "Pagado" o "—"), como en la lista del taller. */
private fun dueText(d: RepairDue, sym: String): String = when (d.kind) {
    RepairDue.Kind.OWES, RepairDue.Kind.NOT_REPAIRED -> Money.whole(d.amount, sym)
    RepairDue.Kind.PAID -> "Pagado"
    else -> "—"
}

private fun dueAmount(d: RepairDue): Long = if (d.kind == RepairDue.Kind.OWES || d.kind == RepairDue.Kind.NOT_REPAIRED) d.amount else 0L

/** El icono del tipo de equipo en su cuadrito (como en la lista). */
@Composable
private fun DeviceBox(r: RepairOrder, size: androidx.compose.ui.unit.Dp = 44.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(deviceIcon(r.deviceType), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * La pregunta al tocar "Entregar" (en el celular, una hoja desde abajo): "Milicen Ramos tiene 3 equipos en el taller".
 * Lo que está listo sale marcado; lo demás sin marcar, con "(todavía no está listo)", pero se puede marcar.
 */
@Composable
fun DeliverTogetherAskHost() {
    val app = LocalAppState.current
    val id = app.deliverAsk ?: return
    val repairs by app.repo.repairs.collectAsState()
    val lines by app.repo.repairLines.collectAsState()
    val r = repairs.firstOrNull { it.id == id }
    if (r == null || RepairStatus.isClosed(r.status)) { androidx.compose.runtime.LaunchedEffect(id) { app.deliverAsk = null }; return }
    val sym = app.settings.currencySymbol
    val list = RepairsTogether.openOf(r, repairs)
    val checked = remember(id) { mutableStateMapOf<Long, Boolean>().apply { list.forEach { put(it.id, it.id == r.id || RepairsTogether.preselected(it)) } } }
    val picked = list.filter { checked[it.id] == true }
    val total = picked.sumOf { dueAmount(RepairInfo.due(it, lines.filter { l -> l.repairId == it.id })) }
    fun close() { app.deliverAsk = null }
    AdaptiveSheet(::close, width = 640.dp, maxHeight = 760.dp, tag = "juntos-pregunta") { phone ->
        Text(RepairsTogether.askTitle(r, list.size), fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text("Puedes cobrarlos juntos: un solo cobro, un solo ticket y una sola factura.", fontSize = 14.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            list.forEach { o ->
                val on = checked[o.id] == true
                val ready = RepairStatus.isReady(o.status)
                val due = RepairInfo.due(o, lines.filter { it.repairId == o.id })
                Surface(
                    onClick = { checked[o.id] = !on }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.fillMaxWidth().testTag("juntos-marcar-${o.code}"),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CheckBox(on)
                        Spacer(Modifier.width(12.dp))
                        DeviceBox(o, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(o.deviceName, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (on || ready) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
                            Text(
                                "${o.code} · ${RepairStatus.short(o.status)}" + if (ready) "" else " (todavía no está listo)",
                                fontSize = 13.sp, color = if (ready) AppTheme.extra.muted else AppTheme.extra.warn,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(dueText(due, sym), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = 1)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${picked.size} ${if (picked.size == 1) "equipo" else "equipos"}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(Money.whole(total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        }
        Button(
            onClick = { close(); app.open(Screen.RepairDeliverMany(picked.map { it.id })) }, enabled = picked.size >= 2,
            modifier = Modifier.fillMaxWidth().height(if (phone) 52.dp else 50.dp).testTag("juntos-cobrar"), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
        ) { Text(if (picked.size >= 2) "Cobrar los ${picked.size} juntos" else "Marca otro equipo para cobrarlos juntos", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { close(); app.open(Screen.RepairDeliver(r.id)) },
            modifier = Modifier.fillMaxWidth().height(if (phone) 50.dp else 46.dp).testTag("juntos-solo"), shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, AppTheme.extra.line),
        ) { Text("Entregar solo el ${RepairsTogether.shortDevice(r)}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** La cajita marcada (verde con ✓) o vacía. */
@Composable
private fun CheckBox(on: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).background(if (on) primary else Color.Transparent)
            .border(2.dp, if (on) primary else AppTheme.extra.line, RoundedCornerShape(7.dp)),
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp)) }
}

/** Lo que se va llenando de una orden en la entrega junta: lo mismo que la entrega de una sola. */
private class OrderDraft(r: RepairOrder, s: AppSettings, labor: Long, first: Boolean) {
    var repaired by mutableStateOf(RepairStatus.kind(r.status) != StatusKind.NOT_REPAIRED)
    var taxService by mutableStateOf(s.pricesIncludeTax && s.taxRate > 0)
    var service by mutableStateOf(serviceLine(r, repaired, taxService, labor))
    val fates = mutableStateMapOf<Long, Boolean>()
    val parts = mutableStateListOf<CartLine>()
    var open by mutableStateOf(first)
}

/**
 * "Entregar 2 equipos": arriba los equipos de esta entrega (tocar uno lo quita; "＋" agrega otro del mismo cliente), una
 * tarjeta por equipo con todo lo de su entrega (reparado o sin reparar, mano de obra, piezas y su abono) y el cobro de
 * todos: una sola venta, un solo ticket y una sola factura. En la computadora el cobro va a la derecha.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepairDeliverManyScreen(ids: List<Long>) {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val repairs by app.repo.repairs.collectAsState()
    val products by app.repo.products.collectAsState()
    val allLines by app.repo.repairLines.collectAsState()
    val selected = remember { mutableStateListOf<Long>().apply { addAll(ids.distinct()) } }
    val drafts = remember { HashMap<Long, OrderDraft>() }
    var method by remember { mutableStateOf(PaymentMethods.CASH) }
    var received by remember { mutableStateOf<Long?>(null) }
    var note by remember { mutableStateOf("") }
    var printIt by remember { mutableStateOf(s.printerId.isNotBlank()) }
    var picking by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    val anchor = repairs.firstOrNull { it.id == ids.firstOrNull() }
    val orders = selected.mapNotNull { id -> repairs.firstOrNull { it.id == id }?.takeIf { RepairsTogether.isOpen(it) } }
    if (anchor == null || orders.isEmpty()) {
        Column { ScreenHeader("Entregar", onBack = { app.back() }) }
        return
    }
    val others = RepairsTogether.openOf(anchor, repairs).filter { it.id !in selected }
    fun linesOf(r: RepairOrder) = allLines.filter { it.repairId == r.id }
    fun draftOf(r: RepairOrder): OrderDraft = drafts.getOrPut(r.id) {
        OrderDraft(r, s, RepairCharge.of(r.estimate, r.labor, linesOf(r)).labor, first = drafts.isEmpty())
    }
    // Lo que se manda de cada orden y lo que suma (como en la entrega de una sola).
    fun sendLines(d: OrderDraft) = listOf(d.service).filter { it.price > 0 } + d.parts
    fun totalOf(r: RepairOrder): Long {
        val d = draftOf(r)
        val fromOrder = if (d.repaired) linesOf(r).map { RepairLines.cartLine(it) } else emptyList()
        return app.repo.totalsFor(sendLines(d) + fromOrder, 0).total
    }
    val totals = orders.map { r -> val d = draftOf(r); app.repo.totalsFor(sendLines(d) + (if (d.repaired) linesOf(r).map { RepairLines.cartLine(it) } else emptyList()), 0) }
    val gross = totals.sumOf { it.total }
    val tax = totals.sumOf { it.tax }
    val deposits = orders.sumOf { it.deposit }
    val balance = gross - deposits
    val tooMuch = orders.filter { it.deposit > totalOf(it) }
    val cashIn = received ?: balance.coerceAtLeast(0)
    val change = if (method == PaymentMethods.CASH) cashIn - balance else 0
    val canCharge = tooMuch.isEmpty() && (method != PaymentMethods.CASH || cashIn >= balance) && !busy

    fun charge() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val handoffs = orders.map { r ->
                    val d = draftOf(r)
                    val parts = linesOf(r).filter { it.kind == RepairLines.PART }
                    RepairHandoff(r.id, if (d.repaired) sendLines(d) else listOf(d.service).filter { it.price > 0 }, d.repaired,
                        if (d.repaired) emptyList() else parts.map { PartFate(it.id, d.fates[it.id] ?: true) }.filter { !it.back })
                }
                val saleId = app.repo.deliverRepairs(handoffs, method, if (method == PaymentMethods.CASH) cashIn else balance.coerceAtLeast(0), note)
                if (printIt) printDeliveryTogether(app, saleId)
                app.toast("${orders.size} equipos entregados")
                app.back()
            } catch (e: Exception) {
                app.toast(e.message ?: "No se pudo entregar")
            } finally { busy = false }
        }
    }

    val n = orders.size
    val buttonText = if (balance > 0) "Cobrar ${Money.whole(balance, sym)} y entregar $n ${if (n == 1) "equipo" else "equipos"}" else "Entregar $n ${if (n == 1) "equipo" else "equipos"}"
    val chargeButton: @Composable (Modifier, Boolean) -> Unit = { m, phone ->
        Button(
            onClick = ::charge, enabled = canCharge, modifier = m.fillMaxWidth().height(56.dp).testTag("juntos-entregar"), shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = AppTheme.extra.onCta)
            else Text(buttonText, fontWeight = FontWeight.Bold, fontSize = if (phone) 15.sp else 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    val chipsCard: @Composable () -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("juntos-equipos")) {
            Text("Equipos en esta entrega", fontSize = 14.sp, color = AppTheme.extra.muted)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                orders.forEach { o ->
                    Surface(
                        onClick = { if (selected.size > 1) selected.remove(o.id) else app.toast("Debe quedar al menos un equipo") },
                        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary), modifier = Modifier.testTag("juntos-quitar-${o.code}"),
                    ) {
                        Text("✓ ${o.deviceName}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp), maxLines = 1)
                    }
                }
                others.forEach { o ->
                    Surface(
                        onClick = { selected.add(o.id) }, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.testTag("juntos-agregar-${o.code}"),
                    ) {
                        Text("＋ ${o.deviceName} · ${RepairStatus.short(o.status).lowercase()}", color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp), maxLines = 1)
                    }
                }
            }
        }
    }

    val orderCards: @Composable (Boolean) -> Unit = { phone ->
        orders.forEach { r ->
            OrderCard(r, draftOf(r), linesOf(r), totalOf(r), sym, s, phone, onPick = { picking = r.id })
        }
        Text("Toca un equipo para abrirlo: cada uno puede ir \"Reparado\" o \"Sin reparar\", con sus piezas.", fontSize = 13.sp, color = AppTheme.extra.muted)
    }

    val cobroCard: @Composable () -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("juntos-cobro")) {
            Text("Cobro", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            orders.forEachIndexed { i, r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${r.deviceName} · ${r.code}", fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Money.format(totals[i].total, sym), fontSize = 15.sp)
                }
                HorizontalDivider(color = AppTheme.extra.line)
            }
            if (tax > 0) {
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                    Text("${s.taxName} incluido", fontSize = 13.5.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                    Text(Money.format(tax, sym), fontSize = 13.5.sp, color = AppTheme.extra.muted)
                }
                HorizontalDivider(color = AppTheme.extra.line)
            }
            if (deposits > 0) {
                val who = orders.filter { it.deposit > 0 }.joinToString(", ") { RepairsTogether.shortDevice(it) }
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Abonos recibidos", fontSize = 15.sp)
                    Text(" ($who)", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("-" + Money.format(deposits, sym), fontSize = 15.sp, color = AppTheme.extra.ok)
                }
            }
            HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("A cobrar", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Text(Money.format(balance.coerceAtLeast(0), sym), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.testTag("juntos-a-cobrar"))
            }
            tooMuch.forEach { Text("${it.code}: el abono es mayor que el total. Sube el precio o devuelve la diferencia por fuera.", color = AppTheme.extra.danger, fontSize = 13.sp) }
            if (balance > 0) {
                Spacer(Modifier.height(4.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    PaymentMethods.all.forEachIndexed { i, m ->
                        SegmentedButton(selected = method == m, onClick = { method = m }, shape = SegmentedButtonDefaults.itemShape(i, PaymentMethods.all.size)) { Text(m, fontSize = 12.sp, maxLines = 1) }
                    }
                }
                if (method == PaymentMethods.CASH) {
                    Spacer(Modifier.height(10.dp))
                    MoneyInput(received, { received = it }, "Recibido en efectivo")
                    if (change > 0) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text("Cambio", fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(Money.format(change, sym), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.ok)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            TextInput(note, { note = it }, "Nota de entrega (opcional)")
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = s.printerId.isNotBlank()) { printIt = !printIt }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Imprimir un solo comprobante", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("Con la garantía de cada equipo", fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                Switch(printIt, { printIt = it }, enabled = s.printerId.isNotBlank())
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Entregar $n ${if (n == 1) "equipo" else "equipos"}",
            subtitle = listOf(anchor.clientName, anchor.clientPhone).filter { it.isNotBlank() }.joinToString(" · "), onBack = { app.back() })
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth >= 900.dp) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1.15f).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        chipsCard(); orderCards(false)
                    }
                    Column(Modifier.weight(1f).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        cobroCard(); chargeButton(Modifier, false)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { chipsCard(); orderCards(true); cobroCard() }
                    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) { chargeButton(Modifier.padding(16.dp), true) }
                }
            }
        }
    }
    picking?.let { rid ->
        val d = drafts[rid]
        ProductPickerDialog(products, onPick = { p ->
            picking = null
            if (d != null) {
                val i = d.parts.indexOfFirst { it.productId == p.id }
                if (i >= 0) d.parts[i] = d.parts[i].copy(qty = d.parts[i].qty + 1) else d.parts.add(CartLine.of(p))
            }
        }, onDismiss = { picking = null }, title = "Repuesto usado")
    }
}

/** Una orden en la entrega junta: cerrada, el equipo con lo suyo; abierta, todo lo de su entrega. */
@Composable
private fun OrderCard(r: RepairOrder, d: OrderDraft, orderLines: List<RepairLine>, total: Long, sym: String, s: AppSettings, phone: Boolean, onPick: () -> Unit) {
    val deposits = rememberRepairDeposits(r)
    val orderParts = orderLines.filter { it.kind == RepairLines.PART }
    fun setRepaired(v: Boolean) {
        d.repaired = v
        d.service = serviceLine(r, v, d.taxService, RepairCharge.of(r.estimate, r.labor, orderLines).labor)
        if (!v) d.parts.clear()
    }
    AppCard(Modifier.fillMaxWidth().testTag("juntos-orden-${r.code}"), padding = PaddingValues(0.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { d.open = !d.open }.padding(14.dp).testTag("juntos-abrir-${r.code}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeviceBox(r, if (phone) 40.dp else 44.dp)
            Spacer(Modifier.width(if (phone) 10.dp else 12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.deviceName, fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 16.sp else 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${r.code} · " + if (d.repaired && r.warrantyDays > 0) "garantía ${r.warrantyDays} días" else "sin garantía", fontSize = if (phone) 12.5.sp else 13.sp,
                    color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Text(Money.whole(total, sym), fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 16.sp else 18.sp, maxLines = 1)
            Icon(if (d.open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, if (d.open) "Cerrar" else "Abrir", tint = AppTheme.extra.muted)
        }
        if (d.open) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = d.repaired, onClick = { setRepaired(true) }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Reparado") }
                SegmentedButton(selected = !d.repaired, onClick = { setRepaired(false) }, shape = SegmentedButtonDefaults.itemShape(1, 2), modifier = Modifier.testTag("juntos-sin-reparar-${r.code}")) { Text("Sin reparar") }
            }
            if (!d.repaired) Text("Se cobra el diagnóstico (puedes cambiarlo o dejarlo en cero). No lleva garantía.", fontSize = 12.sp, color = AppTheme.extra.muted)
            TextInput(d.service.name, { d.service = d.service.copy(name = it) }, "Concepto")
            MoneyInput(d.service.price.takeIf { it > 0 }, { d.service = d.service.copy(price = it ?: 0) }, if (d.repaired) "Mano de obra" else "Diagnóstico")
            if (s.taxRate > 0) {
                Row(Modifier.fillMaxWidth().clickable { d.taxService = !d.taxService; d.service = d.service.copy(taxable = d.taxService) }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Lleva ${s.taxName} ${s.taxRate.fmtQty()}%" + if (s.pricesIncludeTax) " (incluido en el precio)" else " (se suma)", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(d.taxService, { d.taxService = it; d.service = d.service.copy(taxable = it) })
                }
            }
            if (d.repaired) orderLines.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(l.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(
                                if (l.kind == RepairLines.PART) (if (l.qty != 1.0) "${l.qty.fmtQty()} × · " else "") + "ya salió del inventario" else "Servicio",
                                "sin cobrar".takeIf { l.free == 1L },
                                SaleDetail.mask(l.detail).ifBlank { null },
                            ).joinToString(" · "),
                            fontSize = 12.5.sp, color = AppTheme.extra.muted,
                        )
                    }
                    Text(Money.whole(RepairLines.amount(l), sym), fontWeight = FontWeight.Bold)
                }
            }
            if (!d.repaired && orderParts.isNotEmpty()) {
                Text("¿Qué pasó con las piezas?", fontWeight = FontWeight.Bold)
                Text("No se cobran. Cada pieza vuelve al inventario o, si se dañó, va a mermas.", fontSize = 13.sp, color = AppTheme.extra.muted)
                orderParts.forEach { l ->
                    val back = d.fates[l.id] ?: true
                    Column(Modifier.fillMaxWidth().testTag("juntos-destino-${l.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${l.qty.fmtQty()} × ${l.name}", fontWeight = FontWeight.SemiBold)
                        FateOption(Icons.AutoMirrored.Rounded.Undo, "Vuelve al inventario (no se usó)", back) { d.fates[l.id] = true }
                        FateOption(Icons.Rounded.Close, "Se dañó · va a mermas", !back, danger = true) { d.fates[l.id] = false }
                    }
                }
            }
            if (!d.repaired && orderLines.any { it.kind != RepairLines.PART })
                Text("Los servicios de la orden no se cobran al entregarlo sin reparar.", fontSize = 13.sp, color = AppTheme.extra.muted)
            if (d.repaired) {
                d.parts.forEachIndexed { i, l ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(l.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Money.format(l.amount, sym), fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        }
                        QtyStepper(l.qty, { q -> if (q <= 0) d.parts.removeAt(i) else d.parts[i] = l.copy(qty = q) })
                    }
                }
                Text(
                    "+ Otro repuesto del inventario", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onPick).padding(vertical = 4.dp).testTag("juntos-repuesto-${r.code}"),
                )
            }
            if (r.deposit > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(depositLine(deposits, "Abono recibido"), fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("-" + Money.format(r.deposit, sym), fontSize = 14.sp, color = AppTheme.extra.ok)
            }
            if (r.notes.isNotBlank()) RepairNoteBox(r.notes)
        }
    }
}

// ================= La venta de varios equipos =================

/** Las órdenes que se entregaron con esta venta, en el orden del ticket (una sola, o varias si se cobraron juntas). */
fun repairsOfSale(saleId: Long, items: List<com.vitrinapos.db.SaleItem>, repairs: List<RepairOrder>): List<RepairOrder> {
    val list = repairs.filter { it.saleId == saleId && RepairStatus.isClosed(it.status) }
    return if (list.size < 2) list else RepairsTogether.groups(items.map { RepairsTogether.Item(it, it.name, it.code) }, list).map { it.first }
}

/** Los abonos de cada orden (por su id), para el ticket por equipo. */
@Composable
fun rememberDepositsOf(list: List<RepairOrder>): Map<Long, List<RepairDeposit>> {
    val app = LocalAppState.current
    val map by produceState(emptyMap<Long, List<RepairDeposit>>(), list.map { it.id to it.updatedAt }) {
        value = list.filter { it.deposit > 0 }.associate { it.id to app.repo.repairDeposits(it) }
    }
    return map
}

/** El ticket de la entrega de varios equipos (o de uno, como siempre). */
suspend fun AppState.deliveryTicketOf(saleId: Long, repairs: List<RepairOrder>): Ticket? {
    val sale = repo.saleById(saleId) ?: return null
    val items = repo.saleItems(saleId)
    val deposits = repairs.filter { it.deposit > 0 }.associate { it.id to repo.repairDeposits(it) }
    return Ticket.forSale(settingsNow, sale, items, repair = repairs.firstOrNull(), ecf = repo.ecfForSale(saleId).mainEcf(), branch = repo.branchById(sale.branchId),
        repairs = repairs, deposits = deposits)
}

/** Imprime el comprobante único de la entrega de varios equipos (con la garantía de cada uno). */
suspend fun printDeliveryTogether(app: AppState, saleId: Long) {
    val list = app.repo.repairsOfSale(saleId)
    app.deliveryTicketOf(saleId, list)?.let { app.print(it) }
}
