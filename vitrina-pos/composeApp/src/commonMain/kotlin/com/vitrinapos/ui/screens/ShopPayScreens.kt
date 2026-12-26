package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Money
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopPay
import com.vitrinapos.data.linkShopCustomer
import com.vitrinapos.data.shopCustomersOfPhone
import com.vitrinapos.data.shopChargeView
import com.vitrinapos.data.shopLinkOf
import com.vitrinapos.data.shopLinksOfClient
import com.vitrinapos.data.shopVersion
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Vitrina Pedidos, fase 3 (83): el directorio, los pagos en la app y el vínculo con la cuenta =================

/** "Aparecer en el directorio": la categoría, el sector, la descripción corta y (opcional) la ubicación del negocio. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShopDirectoryFields(c: ShopConfig, businessType: String, canEdit: Boolean, onChange: (ShopConfig) -> Unit) {
    val ex = AppTheme.extra
    val auto = ShopPay.category(c.copy(category = ""), businessType)
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("En el directorio sales en:", fontSize = 13.sp, color = ex.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ShopPay.categories.filter { it != ShopPay.BAKERY }.forEach { k ->
                val on = (c.category.ifBlank { auto.orEmpty() }) == k
                FlatFilterChip(on, { onChange(c.copy(category = if (k == auto) "" else k)) }, { Text("${ShopPay.categoryEmoji(k)} ${ShopPay.categoryLabel(k)}") },
                    Modifier.testTag("dir-cat-$k"), enabled = canEdit)
            }
            FlatFilterChip(c.bakery, { onChange(c.copy(bakery = !c.bakery)) }, { Text("🥖 También Panaderías") }, Modifier.testTag("dir-panaderia"), enabled = canEdit)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(c.sector, { onChange(c.copy(sector = it.take(60))) }, "Sector del negocio", Modifier.weight(1f).testTag("dir-sector"), placeholder = "Los Mina",
                error = if (c.sector.isBlank()) "Escribe tu sector" else null)
            TextInput(c.blurb, { onChange(c.copy(blurb = it.take(120))) }, "Descripción corta (opcional)", Modifier.weight(1.4f).testTag("dir-descripcion"),
                placeholder = "Carnes, víveres y bebidas frías")
        }
        TextInput(c.mapLink, { onChange(c.copy(mapLink = it.take(400))) }, "Ubicación en Google Maps (opcional)", Modifier.fillMaxWidth().testTag("dir-mapa"),
            placeholder = "Pega el enlace de tu negocio en Google Maps",
            hint = if (com.vitrinapos.data.Delivery.coordsIn(c.mapLink) != null) "📍 Ubicación lista: los clientes ven a qué distancia estás" else "Con la ubicación, la app dice “a 900 m” en tu tarjeta")
        Text("Los clientes ven tu logo, abierto o cerrado según tu horario, el tiempo, el envío y el mínimo. Nunca los datos de tus clientes.",
            fontSize = 12.sp, color = ex.muted)
    }
}

/** Las formas de pago de la fase 3 en "Vender en la app": tarjeta en la app (con la pasarela del negocio), puntos y fiao. */
@Composable
fun ShopPayChips(c: ShopConfig, canEdit: Boolean, onChange: (ShopConfig) -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val provider = ShopPay.cardProvider(c.copy(cardNow = true), s)
    val loyaltyOn = Loyalty.of(s).on
    FlatFilterChip(c.cardNow && provider != null, { onChange(c.copy(cardNow = !c.cardNow, cardProvider = provider.orEmpty())) },
        { Text(if (provider != null) "💳 Tarjeta en la app (${Payments.providerName(provider)})" else "💳 Tarjeta en la app · conecta Azul o CardNET", fontWeight = FontWeight.Bold) },
        Modifier.testTag("pago-tarjeta-app"), enabled = canEdit && provider != null)
    FlatFilterChip(c.points && loyaltyOn, { onChange(c.copy(points = !c.points)) },
        { Text(if (loyaltyOn) "⭐ Puntos" else "⭐ Puntos · enciéndelos en Configuración", fontWeight = FontWeight.Bold) }, Modifier.testTag("pago-puntos"), enabled = canEdit && loyaltyOn)
    FlatFilterChip(c.credit, { onChange(c.copy(credit = !c.credit)) }, { Text("📒 Fiao (clientes aprobados)", fontWeight = FontWeight.Bold) },
        Modifier.testTag("pago-fiao"), enabled = canEdit)
    if (provider == null && canEdit && app.graph.cloud != null) TextButton(onClick = { app.open(com.vitrinapos.Screen.PayOnline) }, modifier = Modifier.testTag("conectar-cobros")) {
        Text("Conectar Azul o CardNET (Cobros en línea) ›")
    }
}

/** El texto de "Paga" de un pedido de la app (con lo de la fase 3: tarjeta en la app, puntos y fiao). */
fun shopPayText(d: com.vitrinapos.db.Delivery, o: com.vitrinapos.db.ShopOrder?, sym: String, card: String = ""): String {
    val method = o?.payMethod.orEmpty().ifBlank { if (d.pay == DeliveryPay.CARD) Shop.PAY_CARD else Shop.PAY_CASH }
    val base = when (method) {
        Shop.PAY_CARD_NOW -> "Pagado · tarjeta ✓" + (if (card.isNotBlank()) " $card" else "")
        else -> Shop.payLabel(method)
    }
    val pts = o?.takeIf { it.points > 0 }?.let { " · ⭐ ${Loyalty.fmt(it.points)} puntos (−${Money.whole(it.pointsMoney, sym)})" }.orEmpty()
    return base + (if (d.pay == DeliveryPay.CASH && d.changeFor > d.total) " · cambio de ${Money.whole(d.changeFor, sym)}" else "") +
        (if (d.pay == DeliveryPay.PAID) " · por confirmar" else "") + pts
}

/**
 * En la ventana del pedido de la app: la cuenta de Vitrina Pedidos con que pidió y su vínculo con un cliente del negocio
 * ("Vincular con su cuenta de Vitrina Pedidos"; con el vínculo ve sus puntos y, si tiene crédito, pide fiao).
 */
@Composable
fun ShopLinkBox(d: com.vitrinapos.db.Delivery, o: com.vitrinapos.db.ShopOrder?) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val customer = o?.customerId ?: return
    val v by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
    val link = remember(customer, v) { app.repo.shopLinkOf(customer) }
    val clients by app.repo.clients.collectAsState()
    val client = link?.let { l -> clients.firstOrNull { it.id == l.clientId } }
    var picking by remember { mutableStateOf(false) }
    var unlinking by remember { mutableStateOf(false) }
    val scope = rememberSafeScope()
    val canLink = app.can(Permission.CLIENTS) || app.can(Permission.SETTINGS)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(com.vitrinapos.ui.components.infoColors().second).padding(horizontal = 14.dp, vertical = 8.dp)
        .testTag("vinculo-app"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (link != null && client != null) {
                Text("🔗 Vinculado con el cliente ${client.name}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(ShopPay.accountText(link.name, link.phone, link.email, link.verified == 1L) + if (link.auto == 1L) " · mismo correo" else "", fontSize = 12.sp, color = ex.muted)
            } else {
                Text("Pidió con su cuenta de Vitrina Pedidos", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("Vincúlala con su ficha de cliente: verá sus puntos y, si le das crédito, podrá pedir fiao.", fontSize = 12.sp, color = ex.muted)
            }
        }
        if (canLink) {
            if (link != null) TextButton(onClick = { unlinking = true }, modifier = Modifier.testTag("desvincular-app")) { Text("Desvincular") }
            else OutlinedButton(onClick = { picking = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("vincular-app")) {
                Text("Vincular con su cuenta", fontWeight = FontWeight.Bold)
            }
        }
    }
    if (picking) LinkClientDialog(d.clientName, d.phone, onDismiss = { picking = false }) { clientId ->
        picking = false
        scope.launch {
            runCatching { app.repo.linkShopCustomer(customer, clientId, d.clientName, d.phone) }
                .onSuccess { app.toast("Listo: su cuenta de Vitrina Pedidos quedó vinculada") }.onFailure { app.toast(cloudError(it)) }
        }
    }
    if (unlinking) ConfirmDialog("Desvincular la cuenta", "Su cuenta de Vitrina Pedidos ya no verá sus puntos ni podrá pedir fiao. Puedes volver a vincularla.", "Desvincular",
        onConfirm = {
            unlinking = false
            scope.launch { runCatching { app.repo.linkShopCustomer(customer, null) }.onSuccess { app.toast("Cuenta desvinculada") }.onFailure { app.toast(cloudError(it)) } }
        }, onDismiss = { unlinking = false })
}

/** Elegir el cliente con que se vincula la cuenta: los que tienen su teléfono primero, buscar o crear uno con sus datos. */
@Composable
private fun LinkClientDialog(name: String, phone: String, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val clients by app.repo.clients.collectAsState()
    var q by remember { mutableStateOf("") }
    val key = Shop.phoneKey(phone)
    val list = remember(clients, q) {
        val all = clients.filter { it.archived == 0L }
        val same = all.filter { key.length >= 10 && Shop.phoneKey(it.phone) == key }
        val found = if (q.isBlank()) emptyList() else all.filter { it.name.contains(q.trim(), true) || Shop.phoneKey(it.phone).contains(q.filter(Char::isDigit).ifBlank { "~" }) }
        (same + found).distinctBy { it.id }.take(30)
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vincular con su cuenta de Vitrina Pedidos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$name · $phone", fontSize = 14.sp, color = ex.muted)
                TextInput(q, { q = it.take(40) }, "Buscar cliente (nombre o teléfono)", Modifier.fillMaxWidth().testTag("vincular-buscar"))
                TouchLazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    items(list, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(c.id) }.padding(vertical = 10.dp, horizontal = 6.dp)
                            .testTag("vincular-${c.id}"), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.name, fontWeight = FontWeight.SemiBold)
                                Text(listOf(c.phone, if (c.creditLimit > 0) "fiao hasta ${Money.whole(c.creditLimit, app.settings.currencySymbol)}" else "").filter { it.isNotBlank() }.joinToString(" · "),
                                    fontSize = 12.sp, color = ex.muted)
                            }
                            if (key.length >= 10 && Shop.phoneKey(c.phone) == key) Text("mismo teléfono", fontSize = 12.sp, color = ex.ok)
                        }
                        HorizontalDivider(color = ex.line)
                    }
                }
                if (list.isEmpty()) Text(if (q.isBlank()) "Ningún cliente tiene su teléfono. Búscalo o créalo con sus datos." else "No encontramos ese cliente.", fontSize = 13.sp, color = ex.muted)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    runCatching { app.repo.saveClient(null, name.trim().ifBlank { "Cliente de la app" }, phone, "", "", "", "Vitrina Pedidos") }
                        .onSuccess { onPick(it) }.onFailure { app.toast(cloudError(it)) }
                }
            }, modifier = Modifier.testTag("vincular-nuevo")) { Text("Crear cliente con sus datos") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** En la ficha del cliente: su cuenta de Vitrina Pedidos (vinculada o las que pidieron con su teléfono para vincular). */
@Composable
fun ClientShopLinkSection(client: com.vitrinapos.db.Client) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val v by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
    val links = remember(client.id, v) { app.repo.shopLinksOfClient(client.id) }
    val candidates = remember(client.phone, v) { app.repo.shopCustomersOfPhone(client.phone).filter { c -> links.none { it.customerId == c.customerId } && app.repo.shopLinkOf(c.customerId!!) == null } }
    if (links.isEmpty() && candidates.isEmpty()) return
    val canLink = app.can(Permission.CLIENTS) || app.can(Permission.SETTINGS)
    var unlink by remember { mutableStateOf<Long?>(null) }
    AppCard(Modifier.fillMaxWidth().testTag("ficha-vitrina")) {
        Text("📱 Vitrina Pedidos", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        links.forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("🔗 Su cuenta está vinculada", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(ShopPay.accountText(l.name, l.phone, l.email, l.verified == 1L), fontSize = 12.sp, color = ex.muted)
                    Text("En la app ve sus puntos" + if (client.creditLimit > 0) " y puede pedir fiao" else "", fontSize = 12.sp, color = ex.muted)
                }
                if (canLink) TextButton(onClick = { unlink = l.customerId }, modifier = Modifier.testTag("ficha-desvincular")) { Text("Desvincular") }
            }
        }
        candidates.forEach { c ->
            Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text("Pidió por la app con su teléfono", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(ShopPay.accountText(c.clientName, c.phone, "", false) + if (c.verified == 1L) " · cuenta verificada ✓" else "", fontSize = 12.sp, color = ex.muted)
                Spacer(Modifier.height(6.dp))
                if (canLink) OutlinedButton(onClick = {
                    scope.launch {
                        runCatching { app.repo.linkShopCustomer(c.customerId!!, client.id, c.clientName, c.phone) }
                            .onSuccess { app.toast("Listo: su cuenta de Vitrina Pedidos quedó vinculada") }.onFailure { app.toast(cloudError(it)) }
                    }
                }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("ficha-vincular")) { Text("Vincular con su cuenta de Vitrina Pedidos", fontWeight = FontWeight.Bold) }
            }
        }
    }
    unlink?.let { id ->
        ConfirmDialog("Desvincular la cuenta", "Su cuenta de Vitrina Pedidos ya no verá sus puntos ni podrá pedir fiao. Puedes volver a vincularla.", "Desvincular",
            onConfirm = { unlink = null; scope.launch { runCatching { app.repo.linkShopCustomer(id, null) }.onFailure { app.toast(cloudError(it)) } } },
            onDismiss = { unlink = null })
    }
}

/** En "Cobrar" (tienda o mensajero): lo que ya pagó en la app (tarjeta y puntos) y lo que queda por cobrar. null = nada de eso. */
@Composable
fun rememberShopCharge(d: com.vitrinapos.db.Delivery): com.vitrinapos.data.ShopCharge? {
    val app = LocalAppState.current
    val v by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
    return remember(d.id, d.updatedAt, v) { runCatching { app.repo.shopChargeView(d) }.getOrNull() }
}
