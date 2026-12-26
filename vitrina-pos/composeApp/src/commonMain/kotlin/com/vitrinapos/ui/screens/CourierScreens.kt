package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.CourierRules
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.PayTone
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Time
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.courierCuadre
import com.vitrinapos.data.courierDeliveries
import com.vitrinapos.data.courierRules
import com.vitrinapos.data.deliveriesVersion
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.lines
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.returnDelivery
import com.vitrinapos.data.sendDeliveryLocation
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.data.toWeigh
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.platform.PlatformBackHandler
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.platform.rememberLocationTracker
import com.vitrinapos.print.methodEmoji
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ================= Pedidos a domicilio (77): el mensajero =================

/**
 * Lo único que ve un usuario con el rol Mensajero: "Mis entregas" (por llevar y entregadas), "Mi cuadre" y salir. Con
 * "Ver su ubicación en el mapa" encendido, mientras lleva un pedido, su celular manda dónde está cada minuto.
 */
@Composable
fun CourierShell(app: AppState) {
    val me = app.user ?: return
    var tab by remember { mutableStateOf(DeliveryPreview.courierTab) }
    var charging by remember { mutableStateOf(DeliveryPreview.chargeId) }
    val flow = remember(app.repo) { app.repo.deliveriesVersion() }
    val v by flow.collectAsState(0L)
    val now = rememberDeliveryClock()
    val mine = remember(v, now / 60_000, me.id) { app.repo.courierDeliveries(me.id, now) }
    val rules = remember(v, me.id) { app.repo.courierRules(me.id) }
    PlatformBackHandler(enabled = charging != null) { charging = null }
    // Atrás: de "Mi cuadre" vuelve a "Mis entregas"; en "Mis entregas" pide un segundo toque para salir (como en la caja).
    PlatformBackHandler(enabled = charging == null && tab == 1) { tab = 0 }
    PlatformBackHandler(enabled = charging == null && tab != 1 && !app.exitArmed) { app.exitArmed = true; app.info(com.vitrinapos.EXIT_HINT, 2_000) }
    if (app.exitArmed) LaunchedEffect(Unit) { kotlinx.coroutines.delay(2_000); app.exitArmed = false }
    CourierLocationSender(mine, rules)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 620.dp).fillMaxSize()) {
                    val d = charging?.let { id -> mine.firstOrNull { it.id == id } }
                    when {
                        d != null && d.status != DeliveryStatus.DONE -> Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
                            ChargePanel(d, rules, onDone = { charging = null }, onBack = { charging = null })
                        }
                        tab == 1 -> CourierCuadre(me.id, me.name, mine, now)
                        else -> MyDeliveries(me.name, mine, rules) { charging = it }
                    }
                }
            }
            if (charging == null) Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("🛵" to "Mis entregas", "💵" to "Mi cuadre", "↩" to "Salir").forEachIndexed { i, (e, label) ->
                        val sel = tab == i
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { if (i == 2) app.logout() else tab = i }.padding(vertical = 6.dp)
                            .testTag("mensajero-tab-$i"), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(e, fontSize = 20.sp)
                            Text(label, fontSize = 12.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                color = if (sel) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
                        }
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.TopCenter).padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            com.vitrinapos.ui.components.ToastHost(app.snackbar)
            com.vitrinapos.ui.components.SavingPill(app.repo.working)
        }
    }
}

/**
 * La ubicación (opción A): solo con el permiso del dueño y mientras lleva un pedido en camino; cada minuto, con la app
 * abierta. Antes de pedirle el permiso a Android se le explica para qué es.
 */
@Composable
private fun CourierLocationSender(mine: List<com.vitrinapos.db.Delivery>, rules: CourierRules) {
    val app = LocalAppState.current
    val tracker = rememberLocationTracker()
    val out = mine.filter { Delivery.sendsLocation(rules.shareLocation, it.status) }.map { it.id }
    var explain by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    val active = tracker.supported && out.isNotEmpty()
    LaunchedEffect(active, tracker.granted()) {
        if (!active) { tracker.stop(); return@LaunchedEffect }
        if (!tracker.granted()) { if (!asked) explain = true; return@LaunchedEffect }
        tracker.start()
        while (true) {
            delay(5_000)
            tracker.last()?.let { (la, lo) -> out.forEach { id -> runCatching { app.repo.sendDeliveryLocation(id, la, lo) } } }
            delay(55_000)
        }
    }
    if (explain) AppAlertDialog(
        onDismissRequest = { explain = false; asked = true },
        title = { Text("📍 Tu ubicación mientras llevas el pedido") },
        text = { Text("La tienda puede ver dónde vas mientras llevas un pedido, para decirle al cliente cuánto falta. Solo se manda con Vitrina abierta y " +
            "mientras el pedido va en camino; al entregarlo se deja de mandar. Android te va a pedir el permiso de ubicación.") },
        confirmButton = { EnterTextButton(onClick = { explain = false; asked = true; tracker.request { ok -> if (ok) tracker.start() else app.toast("Sin el permiso de ubicación la tienda no ve dónde vas") } }) { Text("Seguir") } },
        dismissButton = { TextButton(onClick = { explain = false; asked = true }) { Text("Ahora no") } },
    )
}

@Composable
private fun CourierHeader(title: String, subtitle: String, name: String) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 24.sp)
            Text(subtitle, color = AppTheme.extra.muted, fontSize = 14.sp)
        }
        Text("🛵 ${name.substringBefore(' ')}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 12.dp, vertical = 5.dp))
    }
}

/** 8a · Mis entregas: por llevar (con Llamar, WhatsApp y Mapa) y las entregadas de hoy. */
@Composable
private fun MyDeliveries(name: String, mine: List<com.vitrinapos.db.Delivery>, rules: CourierRules, onCharge: (Long) -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var tab by remember { mutableStateOf(0) }
    val toCarry = mine.filter { it.status == DeliveryStatus.NEW || it.status == DeliveryStatus.PREP || it.status == DeliveryStatus.OUT }
        .sortedWith(compareBy({ if (it.status == DeliveryStatus.OUT) 0 else 1 }, { it.number }))
    val done = mine.filter { it.status == DeliveryStatus.DONE && (it.deliveredAt ?: 0) >= Time.startOfDay() }.sortedByDescending { it.deliveredAt }
    Column(Modifier.fillMaxSize()) {
        CourierHeader("Mis entregas", "Hoy · ${toCarry.size} por llevar", name)
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Por llevar ${toCarry.size}", "Entregadas ${done.size}").forEachIndexed { i, label ->
                val sel = tab == i
                Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                        .border(1.dp, if (sel) MaterialTheme.colorScheme.primary else ex.line, RoundedCornerShape(50)).clickable { tab = i }
                        .padding(horizontal = 18.dp, vertical = 8.dp).testTag("entregas-tab-$i"))
            }
        }
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tab == 0) {
                if (toCarry.isEmpty()) Text("No tienes pedidos por llevar. Cuando la tienda te asigne uno, sale aquí.", color = ex.muted, modifier = Modifier.padding(8.dp))
                toCarry.forEach { d -> CourierCard(d, rules, onCharge) { act -> scope.launch { runCatching { act() }.onFailure { app.toast(cloudError(it)) } } } }
            } else {
                if (done.isEmpty()) Text("Todavía no has entregado pedidos hoy.", color = ex.muted, modifier = Modifier.padding(8.dp))
                done.forEach { d ->
                    AppCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("#${d.number} ${d.clientName}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${methodEmoji(d.method)} ${Money.whole(d.paid, sym)}", fontWeight = FontWeight.Bold)
                        }
                        Text("Entregado ${d.deliveredAt?.let { Time.time(it) }.orEmpty()} · ${d.method}", color = ex.muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CourierCard(d: com.vitrinapos.db.Delivery, rules: CourierRules, onCharge: (Long) -> Unit, run: (suspend () -> Unit) -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val s = app.settings
    val sym = s.currencySymbol
    var confirmPaid by remember { mutableStateOf(false) }
    AppCard(Modifier.fillMaxWidth().testTag("entrega-${d.number}"), padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text("#${d.number} · ${d.clientName}", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text((if (d.toWeigh().isNotEmpty()) "~" else "") + Money.whole(d.total, sym), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Text("📍 " + listOf(d.address, d.reference).filter { it.isNotBlank() }.joinToString(" · "), color = ex.muted, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (pill, tone) = Delivery.courierPill(d.pay)
            PayPill(pill, tone)
            Delivery.changeNote(d.changeFor, d.total, sym)?.takeIf { d.pay == DeliveryPay.CASH }?.let { com.vitrinapos.ui.components.FitText(" · $it", 14.sp, Modifier.weight(1f), color = ex.muted, minSize = 11.sp) }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val tel = Delivery.telUrl(d.phone)
            val wa = whatsappNumber(d.phone, s.whatsappCountry)
            ContactButton("📞 Llamar", Modifier.weight(1f), enabled = tel != null) { if (tel != null && !app.platform.openUrl(tel)) app.toast("No se pudo llamar") }
            ContactButton("💬 WhatsApp", Modifier.weight(1f), enabled = wa != null) {
                val text = "Hola, soy ${app.repo.currentUser.value?.name?.substringBefore(' ').orEmpty()} de ${s.businessName}: voy con tu pedido #${d.number}."
                if (wa != null && !app.platform.openUrl("https://wa.me/$wa?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20"))) app.toast("No se pudo abrir WhatsApp")
            }
            ContactButton("🗺️ Mapa", Modifier.weight(1f)) { if (!app.platform.openUrl(Delivery.mapUrl(d.address, d.reference, d.mapLink))) app.toast("No se pudo abrir el mapa") }
        }
        Spacer(Modifier.height(10.dp))
        val pending = d.toWeigh().isNotEmpty()
        when {
            d.status != DeliveryStatus.OUT && pending -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Falta pesar en la tienda")
            }
            d.status != DeliveryStatus.OUT -> OutlinedButton(onClick = { run { app.repo.moveDelivery(d.id, DeliveryStatus.OUT) } }, modifier = Modifier.fillMaxWidth().height(50.dp)
                .testTag("salir-${d.number}"), shape = RoundedCornerShape(14.dp)) { Text("Salir con este", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            DeliveryPay.prepaid(d.pay) -> Button(onClick = { confirmPaid = true }, modifier = Modifier.fillMaxWidth().height(50.dp).testTag("entregado-${d.number}"),
                shape = RoundedCornerShape(14.dp)) { Text("Entregado", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            else -> Button(onClick = { onCharge(d.id) }, modifier = Modifier.fillMaxWidth().height(50.dp).testTag("llegue-${d.number}"), shape = RoundedCornerShape(14.dp)) {
                Text("Llegué · cobrar y entregar", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            }
        }
    }
    if (confirmPaid) AppAlertDialog(
        onDismissRequest = { confirmPaid = false },
        title = { Text("Entregar el pedido #${d.number}") },
        text = { Text(if (d.pay == DeliveryPay.ONLINE) "Ya pagó con tarjeta en la app: no cobres nada." else "Ya pagó por transferencia: no cobres nada. La transferencia la confirma la tienda en Caja y bancos.") },
        confirmButton = { EnterTextButton(onClick = { confirmPaid = false; run { app.repo.chargeDelivery(d.id, if (d.pay == DeliveryPay.ONLINE) PaymentMethods.CARD else PaymentMethods.TRANSFER); app.toast("Pedido #${d.number} entregado") } }) { Text("Entregado") } },
        dismissButton = { TextButton(onClick = { confirmPaid = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun ContactButton(text: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier.height(46.dp), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
        com.vitrinapos.ui.components.FitText(text, 15.sp, fontWeight = FontWeight.Bold, minSize = 11.sp)
    }
}

/**
 * 8b · Cobrar: "¿Cómo pagó?" (efectivo con lo que recibió y el cambio, tarjeta con el verifone, transferencia con su
 * banco y la foto del comprobante, o fiao), "✓ Entregado y cobrado" y "No lo recibió · devolver a la tienda". También lo
 * usa la tienda ("Llegó · cobrar aquí") con [courier] = null.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChargePanel(d: com.vitrinapos.db.Delivery, courier: CourierRules?, onDone: () -> Unit, onBack: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    // Vitrina Pedidos (83): lo que ya pagó en la app (tarjeta y puntos); el mensajero cobra solo lo que falta.
    val app3 = rememberShopCharge(d)
    val due = app3?.let { com.vitrinapos.data.ShopPay.Split(d.total, it.prepaid, it.pointsMoney).due } ?: d.total
    val paid = DeliveryPay.prepaid(d.pay) || (app3 != null && due == 0L)
    var method by remember { mutableStateOf(DeliveryPay.method(d.pay)) }
    var received by remember(due) { mutableStateOf<Long?>(if (d.changeFor > due) d.changeFor else due) }
    var auth by remember { mutableStateOf("") }
    var last4 by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf(d.accountId) }
    var ref by remember { mutableStateOf(d.payRef) }
    var photo by remember { mutableStateOf("") }
    var showItems by remember { mutableStateOf(false) }
    var back by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val client = d.clientId?.let { id -> app.repo.clients.collectAsState().value.firstOrNull { it.id == id } }
    val owed = remember(d.clientId) { d.clientId?.let { app.repo.db.saleQueries.balanceOfClient(it).executeAsOne() } ?: 0L }
    val problem = Delivery.chargeProblem(method, due, received ?: 0, courier, client?.id, client?.name ?: d.clientName, client?.creditLimit ?: 0, owed, sym)
    // Vitrina Pedidos: pidió factura con RNC. El crédito fiscal (E31) con su RNC y su nombre ya sale elegido (se puede cambiar).
    val askedRnc = remember(d.id) { if (d.origin == com.vitrinapos.data.DeliveryOrigin.APP) app.repo.shopOrderOf(d.id)?.takeIf { it.rnc.isNotBlank() } else null }
    val fiscalOn = app.settings.fiscalEnabled
    val hasE31 = remember(d.id, fiscalOn) { fiscalOn && askedRnc != null && runCatching { app.repo.fiscal.hasNumbers(com.vitrinapos.fiscal.EcfType.CREDITO_FISCAL) }.getOrDefault(false) }
    var rncNum by remember(d.id) { mutableStateOf(askedRnc?.rnc.orEmpty()) }
    val rncName = askedRnc?.rncName?.ifBlank { null } ?: d.clientName
    var consumo by remember(d.id) { mutableStateOf(false) }
    val rnc = askedRnc?.let { Delivery.rncPlan(rncNum, rncName, fiscalOn, hasE31) }
    val fiscal = rnc?.takeIf { it.credit && !consumo }?.let { com.vitrinapos.data.FiscalChoice(com.vitrinapos.fiscal.EcfType.CREDITO_FISCAL.code, it.rnc, it.name) }
    val picker = rememberImagePicker { temp ->
        if (temp == null) return@rememberImagePicker
        scope.launch { runCatching { app.repo.importImage(temp, "t") }.onSuccess { photo = it.orEmpty(); if (it != null) app.toast("Foto del comprobante guardada") }; temp.delete() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.testTag("cobrar-pedido")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Text("←", fontSize = 26.sp) }
            Column {
                Text("Cobrar #${d.number}", fontWeight = FontWeight.Bold, fontSize = 24.sp)
                Text("${d.clientName} · ${Delivery.count(d.lines())} artículos", color = ex.muted, fontSize = 14.sp)
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            Text("Total a cobrar", color = ex.muted, fontSize = 15.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Text(Money.format(due, sym), fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            if (app3 != null) Text(listOfNotNull(app3.prepaid.takeIf { it > 0 }?.let { "💳 Pagó ${Money.format(it, sym)} con tarjeta en la app" },
                app3.pointsMoney.takeIf { it > 0 }?.let { "⭐ ${com.vitrinapos.data.Loyalty.fmt(app3.points)} puntos = ${Money.format(it, sym)}" }).joinToString(" · ") + " · total ${Money.format(d.total, sym)}",
                color = ex.ok, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().testTag("cobrar-app-pagado"), textAlign = TextAlign.Center)
            Text(if (showItems) "Ocultar artículos ‹" else "Ver artículos ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().clickable { showItems = !showItems }.padding(4.dp), textAlign = TextAlign.Center)
            if (showItems) {
                d.lines().forEach { l ->
                    Row {
                        Column(Modifier.weight(1f)) { Text("${l.qty.fmtQty()}  ${l.name}", fontSize = 14.sp); LineNoteChip(l.note, fontSize = 12.sp) }
                        Text(Money.plain(Math.round(l.qty * l.price)), fontSize = 14.sp)
                    }
                }
                if (d.fee > 0) Row { Text("Envío", modifier = Modifier.weight(1f), fontSize = 14.sp); Text(Money.plain(d.fee), fontSize = 14.sp) }
            }
        }
        if (rnc != null) RncChargeBanner(rnc, consumo, rncNum, fixable = fiscalOn && hasE31 && !com.vitrinapos.fiscal.TaxId.check(askedRnc!!.rnc).valid, onRnc = { rncNum = it.filter(Char::isDigit).take(11) }, onConsumo = { consumo = it })
        AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
            Text("¿Cómo pagó?", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(10.dp))
            if (paid) Text(when {
                d.pay == DeliveryPay.PAID -> "🏦 Ya pagó por transferencia: no cobres nada. La tienda la confirma en Caja y bancos."
                d.pay == DeliveryPay.ONLINE -> "💳 Ya pagó con tarjeta en la app: no cobres nada."
                else -> "⭐ Lo paga todo con sus puntos: no cobres nada."
            }, fontSize = 15.sp)
            else {
                val options = listOf(
                    Triple(PaymentMethods.CASH, "💵 Efectivo", ""), Triple(PaymentMethods.CARD, "💳 Tarjeta", "con el verifone"),
                    Triple(PaymentMethods.TRANSFER, "🏦 Transferencia", ""), Triple(PaymentMethods.CREDIT, "📒 Fiao", "a su cuenta"),
                )
                options.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                        row.forEach { (m, title, sub) ->
                            val sel = method == m
                            val off = (m == PaymentMethods.CARD && courier != null && !courier.canCard) || (m == PaymentMethods.CREDIT && courier != null && !courier.canCredit)
                            Column(Modifier.weight(1f).height(76.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                                .border(if (sel) 1.5.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else ex.line, RoundedCornerShape(14.dp))
                                .clickable(enabled = !off) { method = m }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("pago-$m")) {
                                com.vitrinapos.ui.components.FitText(title, 17.sp, Modifier.fillMaxWidth(), fontWeight = FontWeight.Bold, color = if (off) ex.muted else Color.Unspecified, minSize = 12.sp)
                                Text(if (off) "sin permiso" else sub, fontSize = 14.sp, color = if (off) ex.muted else Color.Unspecified)
                            }
                        }
                    }
                }
                when (method) {
                    PaymentMethods.CASH -> {
                        MoneyInput(received, { received = it }, "Recibí", Modifier.fillMaxWidth().testTag("recibi"))
                        val change = Delivery.change(due, received ?: 0)
                        Text("Devuelve: ${Money.format(change, sym)}", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = ex.ok,
                            modifier = Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.okSoft).padding(horizontal = 16.dp, vertical = 12.dp))
                    }
                    PaymentMethods.CARD -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(auth, { auth = it.take(20) }, "Aprobación (opcional)", Modifier.weight(1f))
                        TextInput(last4, { last4 = it.filter(Char::isDigit).take(4) }, "Últimos 4", Modifier.weight(1f), keyboard = KeyboardType.Number)
                    }
                    PaymentMethods.TRANSFER -> {
                        val banks = app.repo.bankAccounts.collectAsState().value.filter { it.kind == com.vitrinapos.data.Banks.BANK && it.active == 1L }
                        if (banks.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            banks.forEach { b -> FlatFilterChip((accountId ?: banks.firstOrNull { it.isDefault == 1L }?.id) == b.id, { accountId = b.id }, { Text("🏦 ${b.name}") }) }
                        }
                        TextInput(ref, { ref = it.take(40) }, "Referencia (opcional)")
                        OutlinedButton(onClick = { picker.takePhoto() }, shape = RoundedCornerShape(12.dp)) { Text(if (photo.isBlank()) "📷 Foto del comprobante" else "✓ Foto guardada · otra") }
                    }
                    PaymentMethods.CREDIT -> Text(
                        problem ?: "Queda a la cuenta de ${client?.name ?: d.clientName}: debe ${Money.format(owed, sym)} de ${Money.format(client?.creditLimit ?: 0, sym)} de límite.",
                        color = if (problem != null) ex.danger else ex.muted, fontSize = 14.sp,
                    )
                }
            }
        }
        if (!paid) Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Si es tarjeta: ") }
            append("número de aprobación del verifone (opcional) y últimos 4 de la tarjeta.\n")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Si es transferencia: ") }
            append("banco y foto del comprobante; la caja la confirma después.")
        }, color = ex.muted, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, ex.line, RoundedCornerShape(16.dp)).padding(16.dp))
        if (problem != null && !paid && method != PaymentMethods.CREDIT) Text(problem, color = ex.danger, fontSize = 14.sp)
        Button(
            onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching {
                        app.repo.chargeDelivery(d.id, when { d.pay == DeliveryPay.PAID -> PaymentMethods.TRANSFER; d.pay == DeliveryPay.ONLINE -> PaymentMethods.CARD; paid -> PaymentMethods.CASH; else -> method },
                            if (method == PaymentMethods.CASH && !paid) received ?: due else 0, auth, last4, accountId, ref, photo, fiscal)
                    }.onSuccess { app.toast("Pedido #${d.number} entregado y cobrado"); onDone() }.onFailure { app.toast(cloudError(it)) }
                    busy = false
                }
            },
            enabled = !busy && (paid || problem == null), modifier = Modifier.fillMaxWidth().height(58.dp).testTag("entregado-cobrado"), shape = RoundedCornerShape(16.dp),
        ) { Text(if (busy) "Guardando…" else "✓ Entregado y cobrado", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        OutlinedButton(onClick = { back = true }, modifier = Modifier.fillMaxWidth().height(50.dp).testTag("no-lo-recibio"), shape = RoundedCornerShape(16.dp)) {
            Text("No lo recibió · devolver a la tienda", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
    if (back) ReturnDialog(d, onDismiss = { back = false }) { reason ->
        back = false
        scope.launch {
            runCatching { app.repo.returnDelivery(d.id, reason) }.onSuccess { app.toast("Pedido #${d.number}: vuelve a la tienda"); onDone() }.onFailure { app.toast(cloudError(it)) }
        }
    }
}

/**
 * Vitrina Pedidos: el cartel azul de "Pidió factura con RNC" al cobrar (maqueta D): el nombre y el RNC que puso el cliente y
 * el comprobante que queda elegido (crédito fiscal E31, o consumo si no se puede, con el porqué). Se puede cambiar a consumo
 * y corregir un RNC que no es válido.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RncChargeBanner(plan: Delivery.RncPlan, consumo: Boolean, rncNum: String, fixable: Boolean, onRnc: (String) -> Unit, onConsumo: (Boolean) -> Unit) {
    val (fg, bg) = com.vitrinapos.ui.components.infoColors()
    val state = plan.state
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg).padding(horizontal = 16.dp, vertical = 12.dp).testTag("cobrar-rnc")) {
        Text("🧾", fontSize = 20.sp, modifier = Modifier.padding(end = 10.dp, top = 2.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Pidió factura con RNC", color = fg, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(plan.who, color = fg, fontSize = 14.sp)
            val line = Delivery.rncText(state, consumo)
            if (state == Delivery.RncState.READY) Text(buildAnnotatedString {
                val bold = if (consumo) "Consumo (E32)" else "Crédito fiscal (E31)"
                val i = line.indexOf(bold)
                if (i < 0) append(line) else {
                    append(line.substring(0, i)); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }; append(line.substring(i + bold.length))
                }
            }, color = fg, fontSize = 14.sp, modifier = Modifier.testTag("cobrar-rnc-comprobante"))
            else Text(line, color = if (state == Delivery.RncState.NO_FISCAL) fg else AppTheme.extra.warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("cobrar-rnc-comprobante"))
            if (state == Delivery.RncState.READY) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                FlatFilterChip(!consumo, { onConsumo(false) }, { Text("Crédito fiscal") }, modifier = Modifier.testTag("rnc-credito"))
                FlatFilterChip(consumo, { onConsumo(true) }, { Text("Consumo") }, modifier = Modifier.testTag("rnc-consumo"))
            }
            if (fixable) {
                val chk = com.vitrinapos.fiscal.TaxId.check(rncNum)
                TextInput(rncNum, onRnc, "RNC o cédula del cliente", Modifier.fillMaxWidth().padding(top = 6.dp).testTag("rnc-corregir"), keyboard = KeyboardType.Number,
                    error = if (!chk.valid) chk.message.ifBlank { "Escribe el RNC (9 números) o la cédula (11)" } else null)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReturnDialog(d: com.vitrinapos.db.Delivery, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var reason by remember { mutableStateOf("") }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Por qué no lo recibió?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("El pedido #${d.number} vuelve a la tienda. No se cobra nada y la mercancía no se toca.", fontSize = 13.sp, color = AppTheme.extra.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Delivery.returnReasons.forEach { r -> FlatFilterChip(reason == r, { reason = r }, { Text(r) }) } }
                TextInput(reason, { reason = it.take(200) }, "Motivo", Modifier.fillMaxWidth().testTag("motivo"))
            }
        },
        confirmButton = { EnterTextButton(onClick = { onSave(reason) }, enabled = reason.isNotBlank(), modifier = Modifier.testTag("devolver-confirmar")) { Text("Devolver a la tienda") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** 8c · Mi cuadre: lo cobrado de cada forma, los envíos ganados y el efectivo en la mano (para entregarlo en la caja). */
@Composable
private fun CourierCuadre(meId: Long, name: String, mine: List<com.vitrinapos.db.Delivery>, now: Long) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val c = remember(mine, now / 60_000) { app.repo.courierCuadre(meId, now) }
    var all by remember { mutableStateOf(false) }
    val done = mine.filter { it.status == DeliveryStatus.DONE && (it.deliveredAt ?: 0) >= Time.startOfDay(now) }.sortedByDescending { it.deliveredAt }
    val first = name.substringBefore(' ')
    Column(Modifier.fillMaxSize()) {
        CourierHeader("Mi cuadre", "Hoy", name)
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AppCard(Modifier.fillMaxWidth().testTag("mi-cuadre"), padding = PaddingValues(horizontal = 22.dp, vertical = 8.dp)) {
                CuadreRow("Entregas", c.count.toString())
                CuadreRow("💵 Efectivo cobrado", Money.format(c.cash, sym), bold = true)
                CuadreRow("💳 Tarjeta (verifone)", Money.format(c.card, sym))
                CuadreRow("🏦 Transferencias", Money.format(c.transfer, sym), note = c.transferPending.takeIf { it > 0 }?.let { "$it por confirmar" })
                CuadreRow("📒 Fiao", Money.format(c.credit, sym))
                CuadreRow("Envíos ganados", Money.format(c.fees, sym), last = true)
                HorizontalDivider(thickness = 2.5.dp, color = MaterialTheme.colorScheme.onSurface)
                Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Efectivo en tu mano", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(Money.format(c.inHand, sym), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            }
            Text(buildAnnotatedString {
                append("Entrega el efectivo en la caja. El cajero lo recibe en ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Pedidos a domicilio → $first → Recibir") }
                append(" y queda cuadrado.")
            }, color = ex.warn, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ex.warnSoft).padding(16.dp))
            if (done.isNotEmpty()) AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 22.dp, vertical = 14.dp)) {
                Text("Entregadas hoy", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                val shown = if (all) done else done.take(3)
                shown.forEach { d ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text("#${d.number} ${d.clientName}", fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${methodEmoji(d.method)} ${Money.whole(d.paid, sym)}", fontSize = 16.sp)
                    }
                    HorizontalDivider(color = ex.line)
                }
                if (done.size > shown.size) Text("+ ${done.size - shown.size} más", color = ex.muted, modifier = Modifier.fillMaxWidth().clickable { all = true }.padding(top = 10.dp),
                    textAlign = TextAlign.Center)
            }
        }
    }
}
