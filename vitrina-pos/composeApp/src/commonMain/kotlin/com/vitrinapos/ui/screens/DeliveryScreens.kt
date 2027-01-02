package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CourierDay
import com.vitrinapos.data.CourierRules
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayTone
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Scale
import com.vitrinapos.data.Time
import com.vitrinapos.data.clientAddresses
import com.vitrinapos.data.courierCuadre
import com.vitrinapos.data.courierRules
import com.vitrinapos.data.courierUsers
import com.vitrinapos.data.deliveriesVersion
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.handoverDelivery
import com.vitrinapos.data.lines
import com.vitrinapos.data.liveDeliveries
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.saveCourier
import com.vitrinapos.data.saveDelivery
import com.vitrinapos.data.toWeigh
import com.vitrinapos.data.weighDelivery
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.AppUser
import com.vitrinapos.print.deliveryPrepTicket
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Pedidos a domicilio (80): la tienda =================

/** Para las capturas y las pruebas: lo que la pantalla abre sola. */
object DeliveryPreview {
    var detailId: Long? = null
    var tab: String? = null
    var couriers = false
    var chargeId: Long? = null
    var courierTab: Int = 0
    /** "Llegó · cobrar aquí" ya abierto en el detalle de ese pedido (la tienda). */
    var chargeHere: Long? = null
    fun reset() { detailId = null; tab = null; couriers = false; chargeId = null; courierTab = 0; chargeHere = null }
}

/** Los pedidos de la tienda, al día con cada cambio (de este equipo o de otro). */
@Composable
internal fun rememberLiveDeliveries(): List<com.vitrinapos.db.Delivery> {
    val app = LocalAppState.current
    val flow = remember(app.repo) { app.repo.deliveriesVersion() }
    val v by flow.collectAsState(0L)
    val now = rememberDeliveryClock()
    return remember(v, now / 60_000) { app.repo.liveDeliveries(now) }
}

/** La hora, que avanza cada 30 segundos ("hace 3 min"). */
@Composable
internal fun rememberDeliveryClock(): Long {
    var now by remember { mutableStateOf(Time.now()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = Time.now() } }
    return now
}

@Composable
internal fun payColors(t: PayTone): Pair<Color, Color> {
    val ex = AppTheme.extra
    return when (t) {
        PayTone.OK -> ex.ok to ex.okSoft
        PayTone.WARN -> ex.warn to ex.warnSoft
        PayTone.DANGER -> ex.danger to ex.dangerSoft
        PayTone.INFO -> com.vitrinapos.ui.components.infoColors()
    }
}

@Composable
internal fun PayPill(text: String, tone: PayTone, modifier: Modifier = Modifier) {
    val (fg, bg) = payColors(tone)
    Text(text, modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 3.dp), color = fg,
        fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

/** "#58 · María Pérez        RD$1,840". */
@Composable
internal fun DeliveryTitleRow(d: com.vitrinapos.db.Delivery, big: Boolean = false) {
    val sym = LocalAppState.current.settings.currencySymbol
    Row(verticalAlignment = Alignment.Top) {
        Text("#${d.number} · ${d.clientName}", fontWeight = FontWeight.Bold, fontSize = if (big) 18.sp else 15.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        Text((if (d.toWeigh().isNotEmpty()) "~" else "") + Money.whole(d.total, sym), fontWeight = FontWeight.Bold, fontSize = if (big) 18.sp else 15.sp, maxLines = 1)
    }
}

private val columns = listOf(
    Triple(DeliveryStatus.NEW, "🆕", "Nuevos"), Triple(DeliveryStatus.PREP, "🧺", "Preparando"),
    Triple(DeliveryStatus.OUT, "🛵", "En camino"), Triple(DeliveryStatus.DONE, "✅", "Entregados hoy"),
)

/** Los pedidos de cada columna (los que no lo recibieron vuelven a "Nuevos"). */
private fun inColumn(list: List<com.vitrinapos.db.Delivery>, status: String, now: Long): List<com.vitrinapos.db.Delivery> = when (status) {
    DeliveryStatus.NEW -> list.filter { it.status == DeliveryStatus.NEW || it.status == DeliveryStatus.BACK }.sortedBy { it.number }
    DeliveryStatus.DONE -> list.filter { it.status == DeliveryStatus.DONE && (it.deliveredAt ?: 0) >= Time.startOfDay(now) }.sortedByDescending { it.deliveredAt }
    else -> list.filter { it.status == status }.sortedBy { it.number }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeliveriesScreen(wide: Boolean) {
    val app = LocalAppState.current
    val list = rememberLiveDeliveries()
    val now = rememberDeliveryClock()
    var detail by remember { mutableStateOf(DeliveryPreview.detailId) }
    var couriersOpen by remember { mutableStateOf(DeliveryPreview.couriers) }
    var tab by rememberSaveable { mutableStateOf(DeliveryPreview.tab ?: DeliveryStatus.NEW) }
    val active = list.count { it.status == DeliveryStatus.NEW || it.status == DeliveryStatus.PREP || it.status == DeliveryStatus.OUT }
    val canSell = app.can(Permission.SELL) || app.can(Permission.ORDER_PREPARE)
    fun openDetail(id: Long) { if (wide) detail = id else app.open(Screen.DeliveryDetail(id)) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Pedidos a domicilio", subtitle = (if (wide) "Hoy · " else "") + "$active ${if (active == 1) "activo" else "activos"}",
            onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (wide) OutlinedButton(onClick = { couriersOpen = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.testTag("mensajeros")) {
                Text("🛵 Mensajeros", fontWeight = FontWeight.Bold)
            }
            // Vitrina Pedidos (81): la página de pedidos del negocio.
            if (wide && app.can(Permission.SETTINGS)) OutlinedButton(onClick = { app.open(Screen.ShopSettings) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.testTag("vender-app")) {
                Text("📱 Vender en la app", fontWeight = FontWeight.Bold)
            }
            if (canSell) Button(onClick = { app.open(Screen.DeliveryForm()) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.testTag("nuevo-pedido")) {
                Text(if (wide) "+ Nuevo pedido" else "+ Nuevo", fontWeight = FontWeight.Bold)
            }
        }
        val couriers = app.repo.courierUsers()
        val cuadres = remember(list, couriers, now / 60_000) { couriers.map { it to app.repo.courierCuadre(it.id, now) }.filter { (_, c) -> c.count > 0 || c.inHand > 0 } }
        if (wide) {
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    columns.forEach { (status, emoji, title) ->
                        val items = inColumn(list, status, now)
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(8.dp)
                                .testTag("columna-$status"),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("$emoji $title", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                                Text(items.size.toString(), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            val shown = if (status == DeliveryStatus.DONE) items.take(2) else items
                            shown.forEach { d -> DeliveryCard(d, now, phone = false) { openDetail(d.id) } }
                            if (items.size > shown.size) Text("+ ${items.size - shown.size} más", color = AppTheme.extra.muted, fontSize = 14.sp,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            if (items.isEmpty()) Text("Ninguno", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp))
                        }
                    }
                }
                if (cuadres.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    cuadres.forEach { (u, c) -> CourierCuadreCard(u, c, Modifier.width(590.dp)) }
                }
                if (couriers.isEmpty()) NoCouriersNote()
            }
        } else {
            Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                columns.forEach { (status, _, title) ->
                    val n = inColumn(list, status, now).size
                    val sel = tab == status
                    val label = if (status == DeliveryStatus.DONE) "Entregados" else title
                    Text("$label $n", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.dp, if (sel) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(50))
                            .clickable { tab = status }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("pestana-$status"))
                }
            }
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 6.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val items = inColumn(list, tab, now)
                items.forEach { d -> DeliveryCard(d, now, phone = true) { openDetail(d.id) } }
                if (items.isEmpty()) Text(if (tab == DeliveryStatus.NEW) "No hay pedidos nuevos" else "Ninguno", color = AppTheme.extra.muted,
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp))
                cuadres.forEach { (u, c) -> CourierCuadreCard(u, c, Modifier.fillMaxWidth()) }
                OutlinedButton(onClick = { couriersOpen = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("🛵 Mensajeros y envío") }
            }
        }
    }
    detail?.let { id ->
        val d = list.firstOrNull { it.id == id } ?: app.repo.deliveryById(id)
        if (d == null) detail = null
        else AppAlertDialog(
            onDismissRequest = { detail = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.widthIn(max = 800.dp).padding(24.dp),
            confirmButton = {},
            text = {
                Column(Modifier.touchVerticalScroll(rememberScrollState())) {
                    // Vitrina Pedidos (81): el pedido nuevo de la app se acepta o se rechaza primero.
                    if (d.origin == DeliveryOrigin.APP && d.status == DeliveryStatus.NEW) ShopOrderBody(d, dialog = true) { detail = null }
                    else DeliveryDetailBody(d, dialog = true) { detail = null }
                }
            },
        )
    }
    // Vitrina Pedidos (81): un pedido de la app que acaba de llegar se abre solo (una vez) en la computadora.
    val opened = remember { mutableSetOf<Long>() }
    LaunchedEffect(list.map { it.id }) {
        val fresh = list.filter { isFreshShopOrder(it, Time.now()) }.maxByOrNull { it.number }
        if (wide && detail == null && fresh != null && opened.add(fresh.id)) detail = fresh.id
        list.filter { it.origin == DeliveryOrigin.APP }.forEach { opened.add(it.id) }
    }
    if (couriersOpen) CouriersDialog { couriersOpen = false }
}

@Composable
private fun NoCouriersNote() {
    com.vitrinapos.ui.components.InfoNote("Para asignar los pedidos crea un usuario con el rol Mensajero (delivery) en Usuarios y permisos. " +
        "El mensajero instala Vitrina en su celular y solo ve sus entregas.")
}

/** Una tarjeta del tablero. En el celular lleva el botón de lo que sigue ("Empezar a preparar"). */
@Composable
private fun DeliveryCard(d: com.vitrinapos.db.Delivery, now: Long, phone: Boolean, onClick: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    AppCard(Modifier.fillMaxWidth().testTag("pedido-${d.number}"), onClick = onClick, padding = PaddingValues(horizontal = if (phone) 16.dp else 13.dp, vertical = 12.dp)) {
        DeliveryTitleRow(d)
        Text("📍 ${d.address}", color = ex.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        val (pill, tone) = Delivery.pill(d.status, d.pay, d.method, d.total, sym)
        PayPill(pill, tone)
        Spacer(Modifier.height(4.dp))
        val foot = when (d.status) {
            DeliveryStatus.NEW -> listOf(DeliveryOrigin.label(d.origin), Delivery.ago(d.createdAt, now)).filter { it.isNotBlank() }.joinToString(" · ")
            DeliveryStatus.BACK -> "↩ No lo recibió: ${d.returnReason}"
            DeliveryStatus.PREP -> "Preparando: ${d.preparedBy.ifBlank { "—" }}" + d.toWeigh().size.takeIf { it > 0 }?.let { " · falta pesar $it" }.orEmpty()
            DeliveryStatus.OUT -> "🛵 ${d.courierName.substringBefore(' ')} · salió ${d.outAt?.let { Time.time(it) }.orEmpty()}"
            else -> d.courierName.takeIf { it.isNotBlank() }?.let { "🛵 ${it.substringBefore(' ')}" }.orEmpty()
        }
        if (foot.isNotBlank()) Text(foot, color = if (d.status == DeliveryStatus.BACK) ex.danger else ex.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (phone && d.status == DeliveryStatus.NEW && (app.can(Permission.SELL) || app.can(Permission.ORDER_PREPARE))) {
            Spacer(Modifier.height(10.dp))
            // Vitrina Pedidos (81): el de la app primero se acepta (el cliente lo ve en su enlace).
            if (d.origin == DeliveryOrigin.APP) Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Ver y aceptar", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            } else
            Button(onClick = { scope.launch { runCatching { app.repo.moveDelivery(d.id, DeliveryStatus.PREP) }.onFailure { app.toast(cloudError(it)) } } },
                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("Empezar a preparar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
}

/** "🛵 Junior · cuadre del día" con "Recibir RD$…" (el efectivo entra a la caja abierta de este equipo). */
@Composable
internal fun CourierCuadreCard(u: AppUser, c: CourierDay, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val first = u.name.substringBefore(' ')
    AppCard(modifier.testTag("cuadre-${u.id}"), padding = PaddingValues(horizontal = 22.dp, vertical = 16.dp)) {
        Text("🛵 $first · cuadre del día", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        CuadreRow("Pedidos entregados", c.count.toString())
        CuadreRow("Cobró en efectivo", Money.format(c.cash, sym))
        CuadreRow("Cobró con tarjeta (verifone)", Money.format(c.card, sym))
        if (c.transfer > 0) CuadreRow("Transferencias", Money.format(c.transfer, sym) + if (c.transferPending > 0) " · ${c.transferPending} por confirmar" else "")
        if (c.credit > 0) CuadreRow("Fiao", Money.format(c.credit, sym))
        CuadreRow("Envíos (para el mensajero)", Money.format(c.fees, sym), last = true)
        HorizontalDivider(thickness = 2.5.dp, color = MaterialTheme.colorScheme.onSurface)
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Debe entregar en caja", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Text(Money.format(c.inHand, sym), fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        if (c.inHand > 0 && app.can(Permission.CASH)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = { ask = true }, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp).testTag("recibir-${u.id}")) {
                Text(if (busy) "Recibiendo…" else "Recibir ${Money.whole(c.inHand, sym)}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
    if (ask) AppAlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Recibir el efectivo de $first") },
        text = { Text("Cuenta el efectivo: deben ser ${Money.format(c.inHand, sym)} de ${c.pendingIds.size} ${if (c.pendingIds.size == 1) "pedido" else "pedidos"}. Entra a la caja abierta de este equipo como una entrada.") },
        confirmButton = {
            EnterTextButton(onClick = {
                ask = false; busy = true
                scope.launch {
                    runCatching { app.repo.handoverDelivery(u.id, c.inHand, c.pendingIds) }
                        .onSuccess { app.toast("Recibido: ${Money.format(c.inHand, sym)} de $first en la caja") }
                        .onFailure { app.toast(cloudError(it)) }
                    busy = false
                }
            }, modifier = Modifier.testTag("recibir-confirmar")) { Text("Recibir ${Money.whole(c.inHand, sym)}") }
        },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Cancelar") } },
    )
}

@Composable
internal fun CuadreRow(label: String, value: String, bold: Boolean = false, last: Boolean = false, note: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 16.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
        Text(value, fontSize = 16.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        if (note != null) Text(" · $note", fontSize = 13.sp, color = AppTheme.extra.muted)
    }
    if (!last) HorizontalDivider(color = AppTheme.extra.line)
}

// ---------------- El pedido ----------------

@Composable
fun DeliveryDetailScreen(id: Long) {
    val app = LocalAppState.current
    val list = rememberLiveDeliveries()
    val d = list.firstOrNull { it.id == id } ?: app.repo.deliveryById(id)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(d?.let { "Pedido #${it.number}" } ?: "Pedido", subtitle = d?.let { "${it.clientName} · ${DeliveryStatus.label(it.status).lowercase()}" }, onBack = { app.back() })
        if (d == null) return@Column
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            if (d.origin == DeliveryOrigin.APP && d.status == DeliveryStatus.NEW) ShopOrderBody(d, dialog = false) { app.back() }
            else DeliveryDetailBody(d, dialog = false) { app.back() }
        }
    }
}

/** Vitrina Pedidos: la nota del cliente para un producto ("📝 Picado en presas, sin pellejo"), en amarillo debajo del producto. */
@Composable
internal fun LineNoteChip(note: String, modifier: Modifier = Modifier, fontSize: androidx.compose.ui.unit.TextUnit = 14.sp) {
    if (note.isBlank()) return
    val ex = AppTheme.extra
    Text("📝 $note", modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).background(ex.warnSoft).padding(horizontal = 8.dp, vertical = 3.dp).testTag("nota-producto"),
        color = ex.warn, fontWeight = FontWeight.Bold, fontSize = fontSize)
}

/** Un campo de solo lectura con su título chiquito ("Dirección", "Paga", "Mensajero"). */
@Composable
private fun Field(label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
        content()
    }
}

/** El detalle del pedido (en la computadora, en una ventana sobre el tablero; en el celular, su pantalla). */
@Composable
fun DeliveryDetailBody(d: com.vitrinapos.db.Delivery, dialog: Boolean, onClose: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val s = app.settings
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val now = rememberDeliveryClock()
    val lines = d.lines()
    val weigh = d.toWeigh().toSet()
    val approx = weigh.isNotEmpty()
    val canSell = app.can(Permission.SELL) || app.can(Permission.ORDER_PREPARE)
    var pickCourier by remember { mutableStateOf(false) }
    var weighing by remember { mutableStateOf<Int?>(null) }
    var voiding by remember { mutableStateOf(false) }
    var charging by remember { mutableStateOf(DeliveryPreview.chargeHere == d.id && d.status == DeliveryStatus.OUT) }
    var busy by remember { mutableStateOf(false) }
    fun act(block: suspend () -> Unit) = scope.launch { busy = true; runCatching { block() }.onFailure { app.toast(cloudError(it)) }; busy = false }
    /** "🛵 Salió · avisar al cliente": sale con el mensajero y se abre el WhatsApp del cliente con el mensaje. */
    fun goOut(courierId: Long?) = act {
        app.repo.moveDelivery(d.id, DeliveryStatus.OUT, courierId)
        val fresh = app.repo.deliveryById(d.id) ?: d
        app.toast("Salió con ${fresh.courierName.substringBefore(' ')}")
        whatsappNumber(fresh.phone, s.whatsappCountry)?.let { n ->
            val text = Delivery.outMessage(fresh.number, fresh.courierName, fresh.total, fresh.toWeigh().isNotEmpty(), sym)
            if (!app.platform.openUrl("https://wa.me/$n?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20"))) app.toast("No se pudo abrir WhatsApp")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("detalle-pedido")) {
        if (dialog) {
            Text("Pedido #${d.number} · ${d.clientName}", fontWeight = FontWeight.Bold, fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurface)
        }
        Text(listOf(DeliveryOrigin.label(d.origin).replace("por ", "Llegó por "), d.phone, if (!dialog) "" else DeliveryStatus.label(d.status).takeIf { d.status != DeliveryStatus.NEW }.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" · "), color = ex.muted, fontSize = 14.sp)
        Field("Dirección", Modifier.fillMaxWidth()) {
            Text(buildAnnotatedString {
                append(d.address)
                if (d.reference.isNotBlank()) withStyle(SpanStyle(color = ex.muted, fontSize = 14.sp)) { append(" · ${d.reference}") }
            }, fontSize = 17.sp)
            if (d.mapLink.isNotBlank() || d.status == DeliveryStatus.OUT) TextButton(onClick = { app.platform.openUrl(Delivery.mapUrl(d.address, d.reference, d.mapLink)) },
                contentPadding = PaddingValues(0.dp)) { Text("🗺️ Ver la dirección en el mapa", fontSize = 13.sp) }
        }
        AppCard(padding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)) {
            lines.forEachIndexed { i, l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(l.qty.fmtQty(), fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.width(50.dp), fontSize = 16.sp)
                    Column(Modifier.weight(1f)) {
                        Text(buildAnnotatedString {
                            append(l.name)
                            if (i in weigh) withStyle(SpanStyle(color = ex.muted, fontSize = 14.sp)) { append(" · se pesa al preparar") }
                        }, fontSize = 16.sp)
                        LineNoteChip(l.note)
                    }
                    if (i in weigh && canSell && DeliveryStatus.editable(d.status)) TextButton(onClick = { weighing = i }, modifier = Modifier.testTag("pesar-$i")) { Text("Pesar") }
                    Text((if (i in weigh) "~" else "") + Money.plain(Math.round(l.qty * l.price)), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                HorizontalDivider(color = ex.line)
            }
            if (d.fee > 0) {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Spacer(Modifier.width(50.dp))
                    Text("Envío" + d.zone.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty(), fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(Money.plain(d.fee), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
            HorizontalDivider(thickness = 2.5.dp, color = MaterialTheme.colorScheme.onSurface)
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Text(if (approx) "Total aprox." else "Total", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Text(Money.format(d.total, sym), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Paga", Modifier.weight(1f)) { Text(DeliveryPay.label(d.pay), fontSize = 17.sp) }
            if (d.pay == DeliveryPay.CASH && d.changeFor > 0) Field("Cambio para", Modifier.weight(1f)) {
                Text(buildAnnotatedString {
                    append(Money.whole(d.changeFor, sym))
                    val carry = Delivery.changeToCarry(d.changeFor, d.total)
                    if (carry > 0) withStyle(SpanStyle(color = ex.muted, fontSize = 14.sp)) { append(" (lleva ${Money.whole(carry, sym)})") }
                }, fontSize = 17.sp)
            }
        }
        val canChangeCourier = canSell && (d.status == DeliveryStatus.NEW || d.status == DeliveryStatus.PREP || d.status == DeliveryStatus.BACK)
        Field("Mensajero", Modifier.fillMaxWidth().testTag("campo-mensajero"), onClick = if (canChangeCourier) ({ pickCourier = true }) else null) {
            Text(if (d.courierName.isBlank()) "Sin asignar · toca para elegir" else "🛵 ${d.courierName}", fontSize = 17.sp,
                color = if (d.courierName.isBlank()) ex.muted else Color.Unspecified)
        }
        if (d.note.isNotBlank()) Text("Nota: ${d.note}", fontSize = 14.sp, color = ex.muted)
        if (d.origin == DeliveryOrigin.APP) ShopOrderExtras(d)
        when (d.status) {
            DeliveryStatus.OUT -> WhereCard(d, now)
            DeliveryStatus.DONE -> Text("✅ Entregado ${d.deliveredAt?.let { Time.time(it) }.orEmpty()} · cobrado con ${d.method.lowercase()} · ${Money.format(d.paid, sym)}" +
                (d.saleNumber?.takeIf { it > 0 }?.let { " · venta #$it" }.orEmpty()), color = ex.ok, fontWeight = FontWeight.SemiBold)
            DeliveryStatus.BACK -> Text("↩ No lo recibió: ${d.returnReason}", color = ex.danger, fontWeight = FontWeight.SemiBold)
            DeliveryStatus.VOID -> Text("Anulado: ${d.returnReason}", color = ex.muted)
            else -> {}
        }
        if (d.status == DeliveryStatus.NEW || d.status == DeliveryStatus.PREP) {
            val msg = Delivery.outMessage(d.number, d.courierName.ifBlank { "el mensajero" }, d.total, approx, sym)
            Text(buildAnnotatedString {
                append("Al salir se le manda al cliente: ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("\"$msg\"") }
            }, color = ex.ok, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.okSoft).padding(horizontal = 16.dp, vertical = 12.dp))
        }
        // Lo que se puede hacer.
        if (canSell) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            if (DeliveryStatus.editable(d.status)) TextButton(onClick = { onClose(); app.open(Screen.DeliveryForm(d.id)) }) { Text("Editar") }
            if (DeliveryStatus.canMove(d.status, DeliveryStatus.VOID)) TextButton(onClick = { voiding = true }) { Text("Anular", color = ex.danger) }
            if (d.status == DeliveryStatus.NEW) TextButton(onClick = { act { app.repo.moveDelivery(d.id, DeliveryStatus.PREP) } }, modifier = Modifier.testTag("empezar")) { Text("Empezar a preparar") }
            if (d.status == DeliveryStatus.BACK) TextButton(onClick = { act { app.repo.moveDelivery(d.id, DeliveryStatus.NEW) } }) { Text("Volver a enviar") }
            if (d.status == DeliveryStatus.OUT) TextButton(onClick = { charging = true }, modifier = Modifier.testTag("cobrar-tienda")) { Text("Llegó · cobrar aquí") }
        }
        if (d.status == DeliveryStatus.NEW || d.status == DeliveryStatus.PREP) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            OutlinedButton(onClick = { app.print(deliveryPrepTicket(app.settingsNow, d)) { app.toast("Elige la impresora de tickets en Configuración → Impresora y ticket") } },
                shape = RoundedCornerShape(14.dp), modifier = Modifier.height(52.dp).testTag("imprimir-preparar")) {
                Text("Imprimir para preparar", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            if (canSell) Button(onClick = { if (d.courierId == null) pickCourier = true else goOut(null) }, enabled = !busy, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.height(52.dp).testTag("salio")) { Text("🛵 Salió · avisar al cliente", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
    if (pickCourier) CourierPickDialog(d.courierId, onDismiss = { pickCourier = false }) { u ->
        pickCourier = false
        if (d.status == DeliveryStatus.NEW || d.status == DeliveryStatus.PREP) {
            if (d.courierId == null) goOut(u.id) else act { app.repo.moveDelivery(d.id, d.status, u.id) }
        } else act { app.repo.moveDelivery(d.id, d.status, u.id) }
    }
    weighing?.let { i ->
        val l = lines.getOrNull(i)
        if (l == null) weighing = null else WeighDialog(l, onDismiss = { weighing = null }) { q ->
            weighing = null
            act { app.repo.weighDelivery(d.id, mapOf(i to q)) }
        }
    }
    if (voiding) ConfirmDialog("Anular el pedido #${d.number}", "El pedido sale del tablero. No se registró venta ni se tocó la existencia.", "Anular",
        onConfirm = { act { app.repo.moveDelivery(d.id, DeliveryStatus.VOID, reason = "Anulado en la tienda") }; onClose() }, onDismiss = { voiding = false }, destructive = true)
    if (charging) AppAlertDialog(
        onDismissRequest = { charging = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.widthIn(max = 560.dp).padding(20.dp),
        confirmButton = {},
        text = { Column(Modifier.touchVerticalScroll(rememberScrollState())) { ChargePanel(d, courier = null, onDone = { charging = false; onClose() }, onBack = { charging = false }) } },
    )
}

/** Opción A (aprobada): "📍 Ver dónde va" abre Google Maps con el punto del mensajero (sin mapa dentro de Vitrina). */
@Composable
private fun WhereCard(d: com.vitrinapos.db.Delivery, now: Long) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val share = d.courierId?.let { app.repo.courierRules(it).shareLocation } ?: false
    AppCard(Modifier.fillMaxWidth().testTag("donde-va"), padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.vitrinapos.ui.components.FitText("🛵 ${d.courierName.substringBefore(' ')} · salió ${d.outAt?.let { Time.time(it) }.orEmpty()}", 17.sp, Modifier.weight(1f),
                fontWeight = FontWeight.Bold, minSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            PayPill("En camino", PayTone.OK)
        }
        val lat = d.lat; val lng = d.lng; val at = d.locAt
        if (lat != null && lng != null && at != null) {
            Text(listOfNotNull("Última ubicación: ${Delivery.ago(at, now)}", Delivery.distanceText(lat, lng, d.mapLink)).joinToString(" · "), color = ex.muted, fontSize = 14.sp)
            Spacer(Modifier.height(10.dp))
            Button(onClick = { if (!app.platform.openUrl(Delivery.whereUrl(lat, lng))) app.toast("No se pudo abrir Google Maps") }, modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp)) { com.vitrinapos.ui.components.FitText("📍 Ver dónde va (abre Google Maps)", 16.sp, fontWeight = FontWeight.Bold, minSize = 11.sp) }
        } else Text(if (share) "Todavía no ha mandado su ubicación (la manda cada minuto con Vitrina abierta en su celular)."
            else "No comparte su ubicación. Se enciende en su usuario: \"Ver su ubicación en el mapa\".", color = ex.muted, fontSize = 14.sp)
    }
}

@Composable
private fun CourierPickDialog(current: Long?, onDismiss: () -> Unit, onPick: (AppUser) -> Unit) {
    val app = LocalAppState.current
    val couriers = app.repo.courierUsers()
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Quién lo lleva?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (couriers.isEmpty()) NoCouriersNote()
                couriers.forEach { u ->
                    val sel = u.id == current
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp)).clickable { onPick(u) }.padding(14.dp).testTag("mensajero-${u.id}"),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("🛵 ${u.name}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (u.phone.isNotBlank()) Text(u.phone, color = AppTheme.extra.muted, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** "Pesar": el peso de verdad de lo que se pesa al preparar (cambia el total). */
@Composable
private fun WeighDialog(l: CartLine, onDismiss: () -> Unit, onSave: (Double) -> Unit) {
    var text by remember { mutableStateOf("") }
    val q = text.replace(',', '.').toDoubleOrNull()
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pesar ${l.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("El cliente pidió ${l.qty.fmtQty()} (aprox.). Escribe lo que pesó: el total se ajusta.", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextInput(text, { text = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(8) }, "Peso", keyboard = KeyboardType.Decimal,
                    modifier = Modifier.fillMaxWidth().testTag("peso"))
            }
        },
        confirmButton = { EnterTextButton(onClick = { q?.let(onSave) }, enabled = q != null && q > 0, modifier = Modifier.testTag("peso-guardar")) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------------- Mensajeros y envío ----------------

/** "🛵 Mensajeros": los mensajeros con lo de hoy, y lo que se cobra de envío (por zona) y si lleva ITBIS. */
@Composable
private fun CouriersDialog(onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val canSettings = app.can(Permission.SETTINGS)
    var fee by remember { mutableStateOf<Long?>(app.settingsNow.deliveryFee) }
    var taxable by remember { mutableStateOf(app.settingsNow.deliveryFeeTaxable) }
    val zones = remember { mutableStateListOf<DeliveryZone>().also { it.addAll(Delivery.zones(app.settingsNow.deliveryZones)) } }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mensajeros y envío") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val couriers = app.repo.courierUsers()
                if (couriers.isEmpty()) NoCouriersNote()
                couriers.forEach { u ->
                    val c = app.repo.courierCuadre(u.id)
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp))
                        .clickable { onDismiss(); app.open(Screen.UserDetail(u.id)) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("🛵 ${u.name}", fontWeight = FontWeight.SemiBold)
                            Text("${c.count} entregas hoy · tiene ${Money.format(c.inHand, sym)} en efectivo", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Text("Ver ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text("Envío", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                MoneyInput(fee, { fee = it }, "Lo que se cobra de envío (sin zona)")
                zones.forEachIndexed { i, z ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextInput(z.name, { zones[i] = z.copy(name = it.take(40)) }, "Zona", Modifier.weight(1.4f))
                        MoneyInput(z.fee, { zones[i] = z.copy(fee = it ?: 0) }, "Envío", Modifier.weight(1f))
                        TextButton(onClick = { zones.removeAt(i) }) { Text("Quitar") }
                    }
                }
                TextButton(onClick = { zones.add(DeliveryZone("", fee ?: 0)) }) { Text("+ Zona con otro precio") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("El envío lleva ITBIS", fontWeight = FontWeight.SemiBold)
                        Text("Es un servicio: como los demás servicios, va con ITBIS en la factura", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Switch(taxable, { taxable = it })
                }
                if (!canSettings) Text("Para cambiar el envío hace falta el permiso Configuración del negocio.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            EnterTextButton(enabled = canSettings, onClick = {
                scope.launch {
                    runCatching {
                        app.repo.updateSettings { it.copy(deliveryFee = fee ?: 0, deliveryFeeTaxable = taxable, deliveryZones = Delivery.encodeZones(zones.toList())) }
                    }.onSuccess { app.toast("Envío guardado"); onDismiss() }.onFailure { app.toast(cloudError(it)) }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/** En la ficha del usuario mensajero (8d): lo que gana por envío y lo que puede hacer. Se guarda al momento. */
@Composable
fun CourierSettingsCard(u: AppUser) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val flow = remember(app.repo) { app.repo.deliveriesVersion() }
    val v by flow.collectAsState(0L)
    val rules = remember(v, u.id) { app.repo.courierRules(u.id) }
    var fee by remember(rules.fee) { mutableStateOf<Long?>(rules.fee) }
    val canEdit = app.can(Permission.USERS)
    fun save(r: CourierRules) = scope.launch { runCatching { app.repo.saveCourier(u.id, r) }.onFailure { app.toast(cloudError(it)) } }
    AppCard(Modifier.fillMaxWidth().testTag("ficha-mensajero"), padding = PaddingValues(horizontal = 22.dp, vertical = 16.dp)) {
        Text("Mensajero", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            MoneyInput(fee, { fee = it }, "Cobra por envío", Modifier.weight(1f), hint = if (rules.byZone) "Gana lo que se cobra de envío en cada pedido (por zona)" else null)
            if ((fee ?: 0) != rules.fee && canEdit) TextButton(onClick = { save(rules.copy(fee = fee ?: 0)) }) { Text("Guardar") }
        }
        CourierSwitch("o por zona", "Gana lo que se cobra de envío en cada pedido", rules.byZone, canEdit) { save(rules.copy(byZone = it, fee = fee ?: rules.fee)) }
        CourierSwitch("Puede cobrar con tarjeta", "Lleva un verifone del negocio", rules.canCard, canEdit) { save(rules.copy(canCard = it)) }
        CourierSwitch("Puede dar fiao", "Solo a clientes con crédito y dentro de su límite", rules.canCredit, canEdit) { save(rules.copy(canCredit = it)) }
        CourierSwitch("Ver su ubicación en el mapa", if (rules.shareLocation) "Solo mientras lleva un pedido: se ve con \"📍 Ver dónde va\"" else "Apagado · se puede encender después",
            rules.shareLocation, canEdit, last = true) { save(rules.copy(shareLocation = it)) }
    }
}

@Composable
private fun CourierSwitch(title: String, detail: String, on: Boolean, enabled: Boolean, last: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            Text(detail, fontSize = 13.sp, color = AppTheme.extra.muted)
        }
        Switch(on, onChange, enabled = enabled, modifier = Modifier.testTag("mensajero-$title"))
    }
    if (!last) HorizontalDivider(color = AppTheme.extra.line)
}

// ---------------- Pedido nuevo ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeliveryFormScreen(id: Long?) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val s = app.settings
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val existing = remember(id) { id?.let { app.repo.deliveryById(it) } }
    val clients by app.repo.clients.collectAsState()
    val products by app.repo.products.collectAsState()
    var clientId by remember { mutableStateOf(existing?.clientId) }
    var name by remember { mutableStateOf(existing?.clientName ?: "") }
    var phone by remember { mutableStateOf(existing?.phone ?: "") }
    var origin by remember { mutableStateOf(existing?.origin ?: DeliveryOrigin.WHATSAPP) }
    var address by remember { mutableStateOf(existing?.address ?: "") }
    var reference by remember { mutableStateOf(existing?.reference ?: "") }
    var mapLink by remember { mutableStateOf(existing?.mapLink ?: "") }
    var zone by remember { mutableStateOf(existing?.zone ?: "") }
    val lines = remember { mutableStateListOf<CartLine>().also { l -> existing?.let { l.addAll(it.lines()) } } }
    val weigh = remember { mutableStateListOf<Int>().also { w -> existing?.let { w.addAll(it.toWeigh()) } } }
    var fee by remember { mutableStateOf<Long?>(existing?.fee ?: Delivery.feeFor("", s)) }
    var pay by remember { mutableStateOf(existing?.pay ?: DeliveryPay.CASH) }
    var changeFor by remember { mutableStateOf<Long?>(existing?.changeFor?.takeIf { it > 0 }) }
    var accountId by remember { mutableStateOf(existing?.accountId) }
    var payRef by remember { mutableStateOf(existing?.payRef ?: "") }
    var courierId by remember { mutableStateOf(existing?.courierId) }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var pickClient by remember { mutableStateOf(false) }
    var pickProduct by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val uid = remember { UUID.randomUUID().toString() }
    // Venta al por mayor (86): el pedido por mayor, igual que el carrito (su venta queda como venta por mayor).
    val wholesale = rememberWholesaleEdit(existing?.wholesale == 1L)
    val client = clients.firstOrNull { it.id == clientId }
    val zones = Delivery.zones(s.deliveryZones)
    val total = Delivery.total(lines, fee ?: 0, zone, s)
    val couriers = app.repo.courierUsers()
    val owed = remember(clientId) { clientId?.let { app.repo.db.saleQueries.balanceOfClient(it).executeAsOne() } ?: 0L }
    val creditProblem = Delivery.creditProblem(total, null, client?.id, client?.name ?: name.ifBlank { "El cliente" }, client?.creditLimit ?: 0, owed, sym)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(existing?.let { "Pedido #${it.number}" } ?: "Pedido nuevo", subtitle = "Pedidos a domicilio", onBack = { app.back() })
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 760.dp)
            .align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Cliente y por dónde llegó.
            AppCard {
                Text("Cliente", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeliveryOrigin.all.forEach { o -> FlatFilterChip(origin == o, { origin = o }, { Text(DeliveryOrigin.label(o)) }) }
                }
                Spacer(Modifier.height(6.dp))
                if (client != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(client.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Text(listOf(client.phone, if (client.creditLimit > 0) "crédito ${Money.whole(client.creditLimit, sym)}" else "").filter { it.isNotBlank() }.joinToString(" · "),
                                fontSize = 13.sp, color = ex.muted)
                        }
                        TextButton(onClick = { pickClient = true }) { Text("Cambiar") }
                        TextButton(onClick = { clientId = null }) { Text("Quitar") }
                    }
                } else {
                    OutlinedButton(onClick = { pickClient = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("elegir-cliente")) { Text("Elegir un cliente registrado") }
                    Spacer(Modifier.height(6.dp))
                    Text("O escribe uno nuevo:", fontSize = 13.sp, color = ex.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(name, { name = it.take(80) }, "Nombre", Modifier.weight(1f).testTag("cliente-nombre"))
                        TextInput(phone, { phone = it.take(30) }, "Teléfono (WhatsApp)", Modifier.weight(1f).testTag("cliente-telefono"), keyboard = KeyboardType.Phone)
                    }
                }
            }
            // Dirección (las de antes del cliente a un toque).
            AppCard {
                Text("Dirección", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                val saved = remember(clientId) { clientId?.let { app.repo.clientAddresses(it) } ?: emptyList() }
                if (saved.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    saved.take(4).forEach { a ->
                        FlatFilterChip(address == a.address, { address = a.address; reference = a.reference; mapLink = a.mapLink; if (a.zone.isNotBlank()) { zone = a.zone; fee = Delivery.feeFor(a.zone, s) } },
                            { Text("📍 " + a.address, maxLines = 1) })
                    }
                }
                TextInput(address, { address = it.take(200) }, "Calle y número, sector", Modifier.fillMaxWidth().testTag("direccion"))
                TextInput(reference, { reference = it.take(160) }, "Referencia (casa verde, frente al colmado)")
                TextInput(mapLink, { mapLink = it.take(400) }, "Ubicación (opcional): pega el enlace que mandó por WhatsApp o Google Maps")
                if (zones.isNotEmpty()) {
                    Text("Zona", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        zones.forEach { z -> FlatFilterChip(zone.equals(z.name, true), { zone = z.name; fee = z.fee }, { Text("${z.name} · ${Money.whole(z.fee, sym)}") }) }
                    }
                }
            }
            // Productos.
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                Text("Productos", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 4.dp))
                if (s.wholesaleOn) WholesaleEditBar(app, wholesale, client, lines, what = "pedido", pinTitle = "Vender al por mayor")
                lines.forEachIndexed { i, l ->
                    Row(Modifier.fillMaxWidth().clickable { edit = i }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(l.qty.fmtQty(), fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.width(46.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (i in weigh) Text("se pesa al preparar · aprox.", fontSize = 12.sp, color = ex.muted)
                            LineNoteChip(l.note, fontSize = 12.sp)
                            WholesaleLineTag(app, l, wholesale.on)
                        }
                        Text((if (i in weigh) "~" else "") + Money.plain(Math.round(l.qty * l.price)), fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider(color = ex.line)
                }
                TextButton(onClick = { pickProduct = true }, modifier = Modifier.testTag("agregar-producto")) { Text("+ Agregar producto") }
            }
            // Envío, cómo paga y el mensajero.
            AppCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoneyInput(fee, { fee = it }, "Envío" + zone.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), Modifier.weight(1f))
                    Column(Modifier.weight(1f).padding(top = 8.dp), horizontalAlignment = Alignment.End) {
                        Text(if (weigh.isNotEmpty()) "Total aprox." else "Total", color = ex.muted, fontSize = 13.sp)
                        Text(Money.format(total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                    }
                }
                Text("¿Cómo paga?", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeliveryPay.all.forEach { p ->
                        FlatFilterChip(pay == p, { pay = p }, { Text(when (p) { DeliveryPay.CASH -> "💵 Efectivo"; DeliveryPay.CARD -> "💳 Tarjeta al recibir"; DeliveryPay.PAID -> "🏦 Ya pagó (transferencia)"; else -> "📒 Fiao" }) },
                            modifier = Modifier.testTag("paga-$p"))
                    }
                }
                when (pay) {
                    DeliveryPay.CASH -> MoneyInput(changeFor, { changeFor = it }, "Cambio para (con cuánto paga)",
                        hint = changeFor?.takeIf { it > total }?.let { "El mensajero lleva ${Money.whole(it - total, sym)} de cambio" })
                    DeliveryPay.PAID -> {
                        val banks = app.repo.bankAccounts.collectAsState().value.filter { it.kind == com.vitrinapos.data.Banks.BANK && it.active == 1L }
                        if (banks.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            banks.forEach { b -> FlatFilterChip((accountId ?: banks.firstOrNull { it.isDefault == 1L }?.id) == b.id, { accountId = b.id }, { Text("🏦 ${b.name}") }) }
                        }
                        TextInput(payRef, { payRef = it.take(40) }, "Referencia de la transferencia (opcional)")
                        Text("Queda por confirmar en Caja y bancos, como las demás transferencias.", fontSize = 12.sp, color = ex.muted)
                    }
                    DeliveryPay.CREDIT -> if (creditProblem != null) Text(creditProblem, color = ex.danger, fontSize = 13.sp)
                        else Text("Queda a la cuenta de ${client?.name}: debe ${Money.format(owed, sym)} de ${Money.format(client?.creditLimit ?: 0, sym)}", fontSize = 13.sp, color = ex.muted)
                    else -> Text("El mensajero cobra con el verifone del negocio.", fontSize = 12.sp, color = ex.muted)
                }
                Text("Mensajero", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
                if (couriers.isEmpty()) NoCouriersNote()
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlatFilterChip(courierId == null, { courierId = null }, { Text("Después") })
                    couriers.forEach { u -> FlatFilterChip(courierId == u.id, { courierId = u.id }, { Text("🛵 ${u.name}") }, modifier = Modifier.testTag("elige-mensajero-${u.id}")) }
                }
                TextInput(note, { note = it.take(300) }, "Nota (opcional)", Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    scope.launch {
                        runCatching {
                            app.repo.saveDelivery(Op.SaveDelivery(
                                id = existing?.id, uid = uid, clientId = clientId, clientName = client?.name ?: name, phone = client?.phone?.ifBlank { phone } ?: phone,
                                address = address, reference = reference, mapLink = mapLink, zone = zone, lines = lines.toList(), weigh = weigh.toList(), fee = fee ?: 0,
                                pay = pay, changeFor = if (pay == DeliveryPay.CASH) changeFor ?: 0 else 0, accountId = accountId, payRef = payRef, origin = origin, note = note,
                                courierId = courierId, wholesale = wholesale.on && app.wholesaleOn(),
                            ))
                        }.onSuccess { newId ->
                            val n = app.repo.deliveryById(newId)?.number
                            app.toast(if (existing == null) "Pedido #${n ?: ""} guardado" else "Pedido #${n ?: ""} cambiado")
                            app.back()
                        }.onFailure { app.toast(cloudError(it)) }
                        busy = false
                    }
                },
                enabled = !busy && lines.isNotEmpty() && address.isNotBlank() && (client != null || name.isNotBlank()) && !(pay == DeliveryPay.CREDIT && creditProblem != null),
                modifier = Modifier.fillMaxWidth().height(54.dp).testTag("guardar-pedido"), shape = RoundedCornerShape(14.dp),
            ) { Text(if (busy) "Guardando…" else if (existing == null) "Guardar pedido" else "Guardar cambios", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
    if (pickClient) ClientPickerDialog(clients, onPick = { c ->
        pickClient = false
        clientId = c?.id
        if (c != null) {
            if (phone.isBlank()) phone = c.phone
            if (address.isBlank()) app.repo.clientAddresses(c.id).firstOrNull()?.let { a -> address = a.address; reference = a.reference; mapLink = a.mapLink
                if (a.zone.isNotBlank()) { zone = a.zone; fee = Delivery.feeFor(a.zone, s) } } ?: run { if (c.address.isNotBlank()) address = c.address }
        }
    }, onNew = { pickClient = false }, onDismiss = { pickClient = false })
    if (pickProduct) ProductPickerDialog(products.filter { it.active == 1L }, onPick = { p ->
        pickProduct = false
        val i = lines.indexOfFirst { it.productId == p.id && it.packQty == 1.0 }
        if (i >= 0 && !Scale.isWeight(p.unit)) lines[i] = lines[i].copy(qty = lines[i].qty + 1)
        else {
            lines.add(CartLine.of(p, 1.0))
            // Lo que se vende por peso se pesa al preparar: el total queda aproximado hasta pesarlo.
            if (Scale.isWeight(p.unit)) weigh.add(lines.size - 1)
        }
    }, onDismiss = { pickProduct = false })
    edit?.let { i ->
        val l = lines.getOrNull(i)
        if (l == null) edit = null
        else LineEditDialog(l, canChangePrice = app.can(Permission.CHANGE_PRICES), onDismiss = { edit = null }, onSave = { q, price ->
            edit = null
            if (q <= 0) {
                lines.removeAt(i)
                val rest = weigh.filter { it != i }.map { if (it > i) it - 1 else it }
                weigh.clear(); weigh.addAll(rest)
            } else lines[i] = l.copy(qty = q, price = price)
        })
    }
}

// ---------------- El aviso y el número en el menú ----------------

/** Avisa (sonido y mensaje) cuando llega un pedido nuevo hecho en otro equipo. */
suspend fun watchDeliveries(app: AppState) {
    if (app.repo.currentUser.value?.role == Roles.COURIER) return
    var known: Set<Long>? = null
    app.repo.deliveriesVersion().collect {
        val list = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.repo.liveDeliveries() } }.getOrDefault(emptyList())
        // Vitrina Pedidos (81): también los de la app que entraron aceptados solos (Preparando).
        val fresh = list.filter { it.status == DeliveryStatus.NEW || (it.origin == DeliveryOrigin.APP && it.status == DeliveryStatus.PREP && it.preparedAt == it.createdAt) }
        val before = known
        known = fresh.map { it.id }.toSet()
        if (before != null) fresh.filter { it.id !in before && it.deviceId != app.repo.deviceId }.maxByOrNull { it.number }?.let { d ->
            app.platform.scanFeedback(true)
            app.toast((if (d.origin == DeliveryOrigin.APP) "📱 Pedido nuevo de la app #" else "🛵 Pedido nuevo #") + "${d.number} · ${d.clientName}")
        }
    }
}

/** El número de pedidos nuevos (sin empezar) junto a "A domicilio" en el menú. */
@Composable
fun DeliveryNavBadge() {
    val list = rememberLiveDeliveries()
    val n = list.count { it.status == DeliveryStatus.NEW || it.status == DeliveryStatus.BACK }
    if (n > 0) {
        Spacer(Modifier.width(6.dp))
        Text(n.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(AppTheme.extra.cta).padding(horizontal = 7.dp, vertical = 2.dp))
    }
}
