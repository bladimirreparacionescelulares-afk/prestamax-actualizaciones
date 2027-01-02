package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.lines
import com.vitrinapos.data.acceptShopOrder
import com.vitrinapos.data.blockShopPhone
import com.vitrinapos.data.rejectShopOrder
import com.vitrinapos.data.setShopItems
import com.vitrinapos.data.shopBlocks
import com.vitrinapos.data.shopMarks
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.data.shopPhoneBlocked
import com.vitrinapos.data.shopCustomerHistory
import com.vitrinapos.data.shopVersion
import com.vitrinapos.data.toWeigh
import com.vitrinapos.print.Ticket
import com.vitrinapos.print.deliveryPrepTicket
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.TrackUnsaved
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Vitrina Pedidos (81): "Vender en la app" y el pedido que llega de la app =================

/** Para las capturas y las pruebas: la dirección de la nube sin conectarse. */
object ShopPreview {
    var base: String? = null
    fun reset() { base = null }
}

/** Una zona de la pantalla: el sector, su envío y su tiempo. */
private data class ZoneRow(val name: String, val fee: Long?, val time: String)

/** "07:00-21:00" → "7:00 a. m. – 9:00 p. m." (para escribirlo y leerlo igual). */
private fun hoursText(h: String): String = Shop.range(h)?.let { (a, b) -> "${Shop.label(a)} – ${Shop.label(b)}" }.orEmpty()

/** Lo que escribió el dueño → "07:00-21:00" (vacío = cerrado; null = no se entiende). */
private fun hoursValue(text: String): String? {
    val t = text.trim()
    if (t.isEmpty() || t.equals("cerrado", true)) return ""
    return Shop.range(t)?.let { (a, b) -> "${com.vitrinapos.data.Clock.format(a)}-${com.vitrinapos.data.Clock.format(b)}" }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShopSettingsScreen(wide: Boolean) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val s = app.settings
    val scope = rememberSafeScope()
    val canEdit = app.can(Permission.SETTINGS)
    val saved = remember(s.shopConfig) { Shop.config(s) }
    var c by remember(s.shopConfig) { mutableStateOf(saved) }
    var slug by remember(s.bookingSlug) { mutableStateOf(s.bookingSlug.ifBlank { Bookings.slug(s.businessName).ifBlank { "mi-negocio" } }) }
    var weekdays by remember(s.shopConfig) { mutableStateOf(hoursText(saved.hours.getOrNull(0).orEmpty())) }
    var sunday by remember(s.shopConfig) { mutableStateOf(hoursText(saved.hours.getOrNull(6).orEmpty())) }
    var fee by remember(s.deliveryFee) { mutableStateOf<Long?>(s.deliveryFee) }
    val zones = remember(s.deliveryZones, s.shopConfig) {
        mutableStateListOf<ZoneRow>().also { l -> l.addAll(Delivery.zones(s.deliveryZones).map { z -> ZoneRow(z.name, z.fee, (saved.zoneTimes[z.name] ?: saved.eta).replace("-", "–")) }) }
    }
    var editSlug by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var blocks by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var base by remember { mutableStateOf(ShopPreview.base ?: app.bookingBaseUrl) }
    LaunchedEffect(Unit) { if (base.isBlank() && app.graph.cloud != null) { app.loadBookingBase(); base = app.bookingBaseUrl } }
    val link = Shop.link(base, s.bookingSlug)
    val clipboard = LocalClipboardManager.current
    val wk = hoursValue(weekdays)
    val su = hoursValue(sunday)

    fun draft(): ShopConfig {
        val hours = List(6) { wk ?: c.hours.getOrNull(it).orEmpty() } + (su ?: c.hours.getOrNull(6).orEmpty())
        val times = zones.filter { it.name.isNotBlank() }.associate { it.name.trim() to it.time.replace("–", "-").trim() }
        return c.copy(hours = hours, zoneTimes = times)
    }
    val d = draft()
    val zonesText = Delivery.encodeZones(zones.map { DeliveryZone(it.name, it.fee ?: 0) })
    val dirty = Shop.encode(d) != Shop.encode(saved) || zonesText != s.deliveryZones || (fee ?: 0) != s.deliveryFee ||
        (slug != s.bookingSlug && (editSlug || s.bookingSlug.isBlank()))
    TrackUnsaved(dirty && !busy)
    val problem = when {
        wk == null -> "Revisa el horario de lunes a sábado (ej.: 7:00 am - 9:00 pm)"
        su == null -> "Revisa el horario del domingo (ej.: 8:00 am - 1:00 pm, o déjalo vacío si cierras)"
        zones.any { it.name.isNotBlank() && Shop.etaRange(it.time) == null } -> "Revisa el tiempo de cada sector (ej.: 40-60)"
        Bookings.slug(slug).length < 3 -> "El enlace debe tener por lo menos 3 letras o números"
        else -> Shop.problem(d)
    }

    fun save() {
        if (busy) return
        problem?.let { app.toast(it); return }
        busy = true
        scope.launch {
            runCatching {
                app.repo.updateSettings {
                    it.copy(shopConfig = Shop.encode(d), deliveryZones = zonesText, deliveryFee = fee ?: 0).copy(bookingSlug = Bookings.slug(slug))
                        .copy(modDelivery = it.modDelivery || d.on)
                }
            }.onSuccess { app.unsaved = null; editSlug = false; app.toast(if (d.on) "Listo: tu página de pedidos está al día" else "Cambios guardados") }
                .onFailure { app.toast(cloudError(it)) }
            busy = false
        }
    }

    @Composable
    fun ToggleRow(title: String, sub: String, checked: Boolean, tag: String, enabled: Boolean = canEdit, bold: Boolean = false, pill: String? = null, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, fontSize = 16.sp)
                    if (pill != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(pill, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.warn,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(ex.warnSoft).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
                if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, color = ex.muted)
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked, onChange, enabled = enabled)
        }
    }

    @Composable
    fun LinkCard(modifier: Modifier) = AppCard(modifier, padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        ToggleRow("Mi negocio aparece en Vitrina Pedidos", "Los clientes ven tu catálogo y te piden a domicilio", c.on, "tienda-encendida", bold = true) { c = c.copy(on = it) }
        HorizontalDivider(color = ex.line)
        if (app.graph.cloud == null && ShopPreview.base == null) {
            Text("Vitrina Pedidos funciona con la nube: tu página vive en internet. Para tenerla, este negocio tiene que trabajar en la nube de Vitrina POS.",
                fontSize = 13.sp, color = ex.warn, modifier = Modifier.padding(vertical = 10.dp))
        } else Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🔗 Tu enlace", fontSize = 15.sp)
                if (editSlug || s.bookingSlug.isBlank()) {
                    TextInput(slug, { slug = it.lowercase().replace(' ', '-').filter { ch -> ch.isLetterOrDigit() || ch == '-' }.take(40) }, "Tu enlace (…/t/)",
                        Modifier.fillMaxWidth().testTag("tienda-enlace"), hint = "Solo letras, números y guiones (sin acentos). Es el mismo de las reservas.")
                } else {
                    Text(link.removePrefix("https://").ifBlank { "…/t/${s.bookingSlug}" }.let { if (it.length > 30) it.substringBefore('/').take(7) + "…/t/" + s.bookingSlug else it },
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (canEdit) Text("Cambiar enlace", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { editSlug = true }.padding(vertical = 2.dp))
                }
            }
            if (link.isNotBlank() && !editSlug) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(link)); app.toastCopied("Enlace copiado") }, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("tienda-copiar")) { Text("Copiar", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { app.print(shopPoster(app.settingsNow, link)) { app.toast("Elige la impresora de tickets en Configuración → Impresora y ticket") } },
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("tienda-qr")) { Text("🔳 QR para imprimir", fontWeight = FontWeight.Bold) }
            }
        }
        if (link.isNotBlank() && !wide && !editSlug) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            QrCodeImage(link, Modifier.size(88.dp).clip(RoundedCornerShape(8.dp)).background(Color.White))
            Spacer(Modifier.width(12.dp))
            Text("Pon el QR en el mostrador, en tu WhatsApp y en tus redes: el cliente lo escanea y pide.", fontSize = 13.sp, color = ex.muted)
        }
        HorizontalDivider(color = ex.line)
        ToggleRow("Aparecer en el directorio", "Que te encuentren clientes nuevos (si lo apagas, solo entran con tu enlace)", c.directory, "tienda-directorio") { c = c.copy(directory = it) }
        if (c.directory) ShopDirectoryFields(c, s.businessType, canEdit) { c = it }
        HorizontalDivider(color = ex.line)
        ToggleRow("Pedir sin cuenta", if (c.guest) "Cualquiera pide con su nombre y teléfono. Los que tienen cuenta salen como cliente verificado ✓"
            else "El cliente entra con su cuenta de Vitrina Pedidos (correo confirmado) para pedir", c.guest, "tienda-sin-cuenta") { c = c.copy(guest = it) }
    }

    @Composable
    fun HoursCard(modifier: Modifier) = AppCard(modifier, padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        Text("Horario y estado", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(weekdays, { weekdays = it.take(40) }, "Lunes a sábado", Modifier.weight(1f).testTag("horario-semana"), placeholder = "7:00 am - 9:00 pm",
                error = if (wk == null) "Ej.: 7:00 am - 9:00 pm" else null)
            TextInput(sunday, { sunday = it.take(40) }, "Domingo", Modifier.weight(1f).testTag("horario-domingo"), placeholder = "Cerrado",
                error = if (su == null) "Ej.: 8:00 am - 1:00 pm" else null)
        }
        ToggleRow("Aceptar pedidos solo (sin tocar)", "Si lo apagas, cada pedido espera que lo aceptes", c.autoAccept, "tienda-solo") { c = c.copy(autoAccept = it) }
        HorizontalDivider(color = ex.line)
        ToggleRow("Estoy lleno ahora", "Suma ${Shop.BUSY_MINUTES} min al tiempo y lo dice en la app", c.busy, "tienda-lleno") { c = c.copy(busy = it) }
    }

    @Composable
    fun ProductsCard(modifier: Modifier) = AppCard(modifier, padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        val products by app.repo.products.collectAsState()
        val sv by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
        val marks = remember(sv) { app.repo.shopMarks() }
        val shown = remember(products, marks, d.onlyMarked, d.hideNoPhoto) { products.count { Shop.shown(it, d, marks[it.id]) } }
        Text("Productos en la app", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.5.dp, ex.line, RoundedCornerShape(12.dp))) {
            listOf(false to "Todos los que tienen existencia", true to "Solo los que yo marque").forEach { (v, label) ->
                val on = c.onlyMarked == v
                Text(label, Modifier.weight(1f).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                    .clickable(enabled = canEdit) { c = c.copy(onlyMarked = v) }.padding(vertical = 11.dp, horizontal = 6.dp).testTag("tienda-productos-$v"),
                    color = if (on) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, fontSize = 15.sp)
            }
        }
        ToggleRow("Esconder los que no tienen foto", "", c.hideNoPhoto, "tienda-sin-foto") { c = c.copy(hideNoPhoto = it) }
        HorizontalDivider(color = ex.line)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { picking = true }.padding(vertical = 10.dp).testTag("tienda-elegir"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$shown ${if (shown == 1) "producto se ve" else "productos se ven"} en la app", fontSize = 15.sp)
                Text("Los servicios, los de receta y los que no tienen existencia no salen", fontSize = 12.sp, color = ex.muted)
            }
            Text(if (c.onlyMarked) "Marcar ›" else "Esconder alguno ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }

    @Composable
    fun ZonesCard(modifier: Modifier) = AppCard(modifier, padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        Text("Zonas de entrega", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        if (zones.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text("Sector", Modifier.weight(1.4f), fontSize = 13.sp, color = ex.muted, fontWeight = FontWeight.Bold)
            Text("Envío", Modifier.weight(1f), fontSize = 13.sp, color = ex.muted, fontWeight = FontWeight.Bold)
            Text("Tiempo", Modifier.weight(1f), fontSize = 13.sp, color = ex.muted, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(40.dp))
        }
        zones.forEachIndexed { i, z ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextInput(z.name, { zones[i] = z.copy(name = it.take(40)) }, "Sector", Modifier.weight(1.4f).testTag("zona-$i"))
                MoneyInput(z.fee, { zones[i] = z.copy(fee = it) }, "Envío", Modifier.weight(1f))
                TextInput(z.time, { zones[i] = z.copy(time = it.take(12)) }, "Tiempo", Modifier.weight(1f), placeholder = "40–60",
                    error = if (z.name.isNotBlank() && Shop.etaRange(z.time) == null) "Ej.: 40-60" else null)
                TextButton(onClick = { zones.removeAt(i) }, enabled = canEdit, modifier = Modifier.width(40.dp), contentPadding = PaddingValues(0.dp)) { Text("✕", color = ex.muted) }
            }
        }
        if (zones.isEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MoneyInput(fee, { fee = it }, "Envío", Modifier.weight(1f))
            TextInput(c.eta.replace("-", "–"), { c = c.copy(eta = it.replace("–", "-").take(12)) }, "Tiempo (minutos)", Modifier.weight(1f), placeholder = "40–60",
                error = if (Shop.etaRange(c.eta) == null) "Ej.: 40-60" else null)
        }
        TextButton(onClick = { zones.add(ZoneRow("", fee ?: 0, c.eta.replace("-", "–"))) }, enabled = canEdit, modifier = Modifier.testTag("agregar-sector"),
            contentPadding = PaddingValues(horizontal = 0.dp)) { Text("+ Agregar sector", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MoneyInput(c.minimum.takeIf { it > 0 }, { c = c.copy(minimum = it ?: 0) }, "Pedido mínimo", Modifier.weight(1f).testTag("tienda-minimo"))
            MoneyInput(c.freeFrom.takeIf { it > 0 }, { c = c.copy(freeFrom = it ?: 0) }, "Envío gratis desde", Modifier.weight(1f))
        }
    }

    @Composable
    fun PayCard(modifier: Modifier) = AppCard(modifier, padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        Text("Formas de pago en la app", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlatFilterChip(c.cash, { c = c.copy(cash = !c.cash) }, { Text("💵 Efectivo al recibir", fontWeight = FontWeight.Bold) }, Modifier.testTag("pago-efectivo"), enabled = canEdit)
            FlatFilterChip(c.card, { c = c.copy(card = !c.card) }, { Text("💳 Tarjeta al recibir", fontWeight = FontWeight.Bold) }, Modifier.testTag("pago-tarjeta"), enabled = canEdit)
            FlatFilterChip(c.transfer, { c = c.copy(transfer = !c.transfer) }, { Text("🏦 Transferencia", fontWeight = FontWeight.Bold) }, Modifier.testTag("pago-transferencia"), enabled = canEdit)
            ShopPayChips(c, canEdit) { c = it }
        }
        if (c.transfer) TextInput(c.transferInfo, { c = c.copy(transferInfo = it.take(300)) }, "¿A dónde transfieren? (banco, cuenta y a nombre de quién)",
            Modifier.fillMaxWidth().padding(top = 10.dp).testTag("tienda-transferencia"), singleLine = false, minLines = 2,
            hint = "El cliente sube la foto del comprobante; la transferencia queda por confirmar en Caja y bancos.")
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(buildAnnotatedString {
                append("Clientes nuevos: máximo ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(if (c.newPhoneOpen == 0) "sin límite de" else c.newPhoneOpen.toString()) }
                append(if (c.newPhoneOpen == 1) " pedido contra entrega abierto. " else " pedidos contra entrega abiertos. ")
                append("Puedes bloquear a quien no reciba.")
            }, color = ex.warn, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { c = c.copy(newPhoneOpen = (c.newPhoneOpen - 1).coerceAtLeast(0)) }, enabled = canEdit && c.newPhoneOpen > 0) { Text("−", fontSize = 18.sp) }
            TextButton(onClick = { c = c.copy(newPhoneOpen = (c.newPhoneOpen + 1).coerceAtMost(10)) }, enabled = canEdit && c.newPhoneOpen < 10) { Text("+", fontSize = 18.sp) }
        }
        val sv by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
        val nBlocked = remember(sv) { app.repo.shopBlocks().size }
        if (nBlocked > 0) TextButton(onClick = { blocks = true }, contentPadding = PaddingValues(0.dp)) { Text("🚫 Teléfonos bloqueados ($nBlocked) ›") }
    }

    /** "Oferta destacada": un cartel arriba en Inicio de Vitrina Pedidos y en tu página (opcional). */
    @Composable
    fun FeaturedCard(modifier: Modifier) = AppCard(modifier, padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        Text("🔥 Oferta destacada (opcional)", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Sale arriba en Vitrina Pedidos, por ejemplo: Envío gratis desde RD$1,000", fontSize = 13.sp, color = ex.muted)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(c.featuredTitle, { c = c.copy(featuredTitle = it.take(Shop.FEATURED_TITLE_MAX)) }, "Título", Modifier.weight(1f).testTag("tienda-oferta-titulo"),
                placeholder = "Envío gratis")
            TextInput(c.featuredText, { c = c.copy(featuredText = it.take(Shop.FEATURED_TEXT_MAX)) }, "Detalle", Modifier.weight(1.4f).testTag("tienda-oferta-detalle"),
                placeholder = "En pedidos desde RD$1,000")
        }
        Text(if (c.featuredTitle.isBlank()) "Déjalo vacío si no tienes una oferta ahora." else "Los clientes la ven como “${c.featuredTitle.trim()} en ${s.businessName.ifBlank { "tu negocio" }}”. Bórrala cuando se acabe.",
            fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Vender en la app", subtitle = "Vitrina Pedidos · Configuración", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (canEdit) Button(onClick = { save() }, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.testTag("tienda-guardar")) {
                Text(if (busy) "Guardando…" else "Guardar", fontWeight = FontWeight.Bold)
            }
        }
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            if (!canEdit) Text("Solo quien tiene permiso de Configuración cambia estos ajustes.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(bottom = 8.dp))
            if (dirty && problem != null) Text(problem, color = ex.danger, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(16.dp)) { LinkCard(Modifier.fillMaxWidth()); HoursCard(Modifier.fillMaxWidth()); ProductsCard(Modifier.fillMaxWidth()) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { ZonesCard(Modifier.fillMaxWidth()); PayCard(Modifier.fillMaxWidth()); FeaturedCard(Modifier.fillMaxWidth()) }
            } else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                LinkCard(Modifier.fillMaxWidth()); HoursCard(Modifier.fillMaxWidth()); ZonesCard(Modifier.fillMaxWidth()); PayCard(Modifier.fillMaxWidth()); FeaturedCard(Modifier.fillMaxWidth())
                ProductsCard(Modifier.fillMaxWidth())
            }
        }
    }
    if (picking) ShopProductsDialog(d) { picking = false }
    if (blocks) BlockedPhonesDialog { blocks = false }
}

/** El cartel con el QR del enlace (impresora de tickets). */
fun shopPoster(s: com.vitrinapos.data.AppSettings, link: String): Ticket {
    val t = Ticket.of(s)
    t.center(s.businessName.ifBlank { "Mi Tienda" }, Ticket.Style.Bold)
    t.rule()
    t.center("PIDE DESDE TU CELULAR", Ticket.Style.Bold)
    t.center("y te lo llevamos a tu casa")
    t.blank()
    t.qr(link)
    t.blank()
    t.center("Escanea el código con la cámara,")
    t.center("elige tus productos y listo.")
    t.blank()
    t.center(link.removePrefix("https://"))
    return t
}

/** "En la app": marcar (o esconder) productos uno por uno, con búsqueda. Se guarda al momento. */
@Composable
private fun ShopProductsDialog(c: ShopConfig, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val sv by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
    val marks = remember(sv) { app.repo.shopMarks() }
    var q by remember { mutableStateOf("") }
    val list = remember(products, q) {
        products.filter { Shop.sellable(it) && (q.isBlank() || it.fullName.contains(q.trim(), true) || it.code.contains(q.trim())) }.sortedBy { it.fullName.lowercase() }.take(300)
    }
    val canEdit = app.can(Permission.CATALOG_EDIT) || app.can(Permission.SETTINGS)
    AppAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 620.dp),
        title = { Text(if (c.onlyMarked) "Marca los productos que se ven" else "Esconde los que no quieres en la app") },
        text = {
            Column {
                TextInput(q, { q = it }, "Buscar producto", Modifier.fillMaxWidth().testTag("buscar-producto-app"))
                Spacer(Modifier.height(6.dp))
                TouchLazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it.id }) { p ->
                        val on = if (c.onlyMarked) marks[p.id] == true else marks[p.id] != false
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = canEdit) {
                            scope.launch { runCatching { app.repo.setShopItems(listOf(p.id), !on) }.onFailure { app.toast(cloudError(it)) } }
                        }.padding(vertical = 2.dp).testTag("en-app-${p.id}"), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on, null)
                            Column(Modifier.weight(1f)) {
                                Text(p.fullName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (p.trackStock == 1L && p.stock <= 0.0) Text("Sin existencia: no sale aunque esté marcado", fontSize = 12.sp, color = ex.muted)
                                else if (c.hideNoPhoto && p.imagePath.isNullOrBlank()) Text("Sin foto: no sale", fontSize = 12.sp, color = ex.muted)
                            }
                            Text(Money.format(p.price, app.settings.currencySymbol), color = ex.muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { EnterTextButton(onClick = onDismiss) { Text("Listo") } },
    )
}

@Composable
private fun BlockedPhonesDialog(onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sv by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
    val list = remember(sv) { app.repo.shopBlocks() }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Teléfonos bloqueados") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState())) {
                if (list.isEmpty()) Text("Ninguno", color = AppTheme.extra.muted)
                list.forEach { b ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(listOf(b.name, b.phoneKey).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.SemiBold)
                            listOfNotNull(b.reason.ifBlank { null }, if (b.customerId != null) "también su cuenta" else null).joinToString(" · ").takeIf { it.isNotEmpty() }
                                ?.let { Text(it, fontSize = 12.sp, color = AppTheme.extra.muted) }
                        }
                        TextButton(onClick = { scope.launch { runCatching { app.repo.blockShopPhone(b.phoneKey, false) }.onFailure { app.toast(cloudError(it)) } } }) { Text("Desbloquear") }
                    }
                }
            }
        },
        confirmButton = { EnterTextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

// ---------------- El pedido que llega de la app ----------------

/** Lo que trae un pedido de la app (lo de la tabla shopOrder), al día con cada cambio. */
@Composable
private fun rememberShopOrder(deliveryId: Long): com.vitrinapos.db.ShopOrder? {
    val app = LocalAppState.current
    val v by remember(app.repo) { app.repo.shopVersion() }.collectAsState(0L)
    return remember(deliveryId, v) { app.repo.shopOrderOf(deliveryId) }
}

/** "📱 Vitrina Pedidos" (azul), como en el tablero. */
@Composable
fun ShopBadge(modifier: Modifier = Modifier) {
    val (fg, bg) = com.vitrinapos.ui.components.infoColors()
    Text("📱 Vitrina Pedidos", modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 12.dp, vertical = 4.dp), color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
}

/** Un campo de solo lectura con su título chiquito. */
@Composable
private fun ShopField(label: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) { content() }
    }
}

/** "María Pérez · 809-555-0142 · 3er pedido · cliente verificado ✓" (cuenta el teléfono y la cuenta de Vitrina Pedidos). */
@Composable
private fun shopWho(d: com.vitrinapos.db.Delivery, o: com.vitrinapos.db.ShopOrder?): String {
    val app = LocalAppState.current
    val who = remember(d.id, d.updatedAt, o?.updatedAt) { o?.let { app.repo.shopCustomerHistory(it) } ?: Shop.Who(0, false, false) }
    return Shop.whoText(d.clientName, d.phone, who)
}

/**
 * La ventana del pedido nuevo de la app (como el detalle del pedido, con Aceptar, Rechazar… e Imprimir). [dialog]: en la
 * computadora, sobre el tablero; en el celular, su pantalla.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShopOrderBody(d: com.vitrinapos.db.Delivery, dialog: Boolean, onClose: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val o = rememberShopOrder(d.id)
    val lines = d.lines()
    val weigh = d.toWeigh().toSet()
    val canSell = app.can(Permission.SELL) || app.can(Permission.ORDER_PREPARE)
    var eta by remember(o?.eta) { mutableStateOf(o?.eta?.ifBlank { null } ?: Shop.eta(Shop.config(app.settingsNow), d.zone)) }
    var rejecting by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun act(block: suspend () -> Unit) = scope.launch { busy = true; runCatching { block() }.onFailure { app.toast(cloudError(it)) }; busy = false }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("pedido-app")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.vitrinapos.ui.components.FitText("🔔 Pedido nuevo de la app · #${d.number}", if (dialog) 21.sp else 18.sp, Modifier.weight(1f),
                fontWeight = FontWeight.Bold, minSize = 14.sp)
            Spacer(Modifier.width(8.dp))
            ShopBadge()
        }
        Text(shopWho(d, o), color = ex.muted, fontSize = 14.sp)
        ShopField("Entregar en", Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(buildAnnotatedString {
                    append(d.address)
                    if (d.reference.isNotBlank()) withStyle(SpanStyle(color = ex.muted, fontSize = 14.sp)) { append(" · ${d.reference}") }
                }, fontSize = 17.sp, modifier = Modifier.weight(1f, fill = false))
                Text(" · ver en el mapa", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { app.platform.openUrl(Delivery.mapUrl(d.address, d.reference, d.mapLink)) })
            }
            if (d.mapLink.isNotBlank()) Text("📍 Mandó su ubicación", fontSize = 12.sp, color = ex.ok)
        }
        AppCard(padding = PaddingValues(horizontal = 22.dp, vertical = 8.dp)) {
            lines.forEachIndexed { i, l ->
                val tag = when {
                    i in weigh -> " · se pesa"
                    l.promo != null -> " (${l.promo!!.label.removePrefix("Promo ").replace("lleva ", "").replace(" paga ", "x")})"
                    l.listPrice > l.price -> if (l.listPct > 0) " (−${l.listPct} %)" else " (oferta)"
                    else -> ""
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("${l.qty.fmtQty()} × ${l.name}$tag", fontSize = 16.sp)
                        LineNoteChip(l.note)
                    }
                    Text((if (i in weigh) "~" else "") + Money.plain(Math.round(l.qty * l.price)), fontSize = 16.sp)
                }
                HorizontalDivider(color = ex.line)
            }
            if (d.fee > 0) {
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                    Text("Envío" + d.zone.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty(), fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(Money.plain(d.fee), fontSize = 16.sp)
                }
            }
            HorizontalDivider(thickness = 2.5.dp, color = MaterialTheme.colorScheme.onSurface)
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Text(if (weigh.isNotEmpty()) "Total aprox." else "Total", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Text(Money.format(d.total, sym), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShopField("Paga", Modifier.weight(1f)) {
                val card = remember(o?.paymentId) { o?.paymentId?.let { app.repo.db.paymentQueries.byId(it).executeAsOneOrNull()?.card }.orEmpty() }
                Text(shopPayText(d, o, sym, card), fontSize = 17.sp, color = if (d.pay == DeliveryPay.ONLINE) ex.ok else androidx.compose.ui.graphics.Color.Unspecified)
            }
            ShopField("Si algo no hay", Modifier.weight(1f)) { Text(Shop.ifMissingLabel(o?.ifMissing.orEmpty()).ifBlank { "—" }, fontSize = 17.sp) }
        }
        if (d.note.isNotBlank()) ShopField("Nota", Modifier.fillMaxWidth()) { Text(d.note, fontSize = 17.sp) }
        ShopLinkBox(d, o)
        if (o != null && o.rnc.isNotBlank()) ShopField("Factura con RNC (crédito fiscal)", Modifier.fillMaxWidth()) {
            Text("${o.rnc}${o.rncName.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}", fontSize = 17.sp)
            Text(if (app.settings.fiscalEnabled) "Al cobrarlo, el crédito fiscal con este RNC ya sale elegido." else "La facturación electrónica no está encendida: la factura con RNC se hace aparte.",
                fontSize = 12.sp, color = ex.muted)
        }
        if (o != null && o.payPhoto.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
            var viewing by remember { mutableStateOf(false) }
            PhotoThumb(o.payPhoto, Modifier.size(72.dp)) { viewing = true }
            Spacer(Modifier.width(12.dp))
            Text("Comprobante de la transferencia: confírmala en Caja y bancos cuando entre al banco.", fontSize = 14.sp, color = ex.muted, modifier = Modifier.weight(1f))
            if (viewing) PhotoViewer(listOf(o.payPhoto), 0, onDismiss = { viewing = false })
        }
        if (d.status == DeliveryStatus.NEW && canSell) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tiempo:", fontSize = 14.sp, color = ex.muted)
                val base = Shop.etaRange(Shop.eta(Shop.config(app.settings), d.zone)) ?: (40 to 60)
                listOf(base, base.first + 20 to base.second + 20, base.first + 40 to base.second + 40).forEach { (a, b) ->
                    val t = "$a–$b min"
                    FlatFilterChip(eta == t, { eta = t }, { Text(if (dialog) t else "$a–$b", maxLines = 1) })
                }
            }
            @Composable
            fun RejectBtn(m: Modifier) = OutlinedButton(onClick = { rejecting = true }, shape = RoundedCornerShape(14.dp), modifier = m.height(52.dp).testTag("rechazar-app"),
                contentPadding = PaddingValues(horizontal = 14.dp)) {
                Text("Rechazar…", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
            }
            @Composable
            fun PrintBtn(m: Modifier) = OutlinedButton(onClick = { app.print(shopPrepTicket(app.settingsNow, d, o)) { app.toast("Elige la impresora de tickets en Configuración → Impresora y ticket") } },
                shape = RoundedCornerShape(14.dp), modifier = m.height(52.dp).testTag("imprimir-app"), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("🖨️ Imprimir", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1) }
            @Composable
            fun AcceptBtn(m: Modifier) = Button(onClick = { act { app.repo.acceptShopOrder(d.id, eta); app.toast("Aceptado: el cliente ya lo ve en su enlace") } }, enabled = !busy,
                shape = RoundedCornerShape(14.dp), modifier = m.height(52.dp).testTag("aceptar-app"), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Aceptar · $eta", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1) }
            if (dialog) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                RejectBtn(Modifier); PrintBtn(Modifier); AcceptBtn(Modifier)
            } else {
                // En el celular: Aceptar ancho y debajo Rechazar e Imprimir.
                AcceptBtn(Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { RejectBtn(Modifier.weight(1f)); PrintBtn(Modifier.weight(1f)) }
            }
            if (app.can(Permission.SETTINGS) || app.can(Permission.CLIENTS)) TextButton(onClick = { blocking = true }, modifier = Modifier.testTag("bloquear-cliente"),
                contentPadding = PaddingValues(horizontal = 0.dp)) { Text("🚫 Bloquear este cliente (no recibe o pide en broma)", color = ex.danger, fontSize = 14.sp) }
        }
    }
    }
    if (rejecting) RejectDialog(onDismiss = { rejecting = false }) { reason ->
        rejecting = false
        act { app.repo.rejectShopOrder(d.id, reason); app.toast("Rechazado: el cliente ve el motivo en su enlace"); onClose() }
    }
    if (blocking) ConfirmDialog("Bloquear a ${d.clientName}", "El teléfono ${d.phone}${if (o?.customerId != null) " y su cuenta de Vitrina Pedidos" else ""} ya no podrá pedir por la app. Puedes desbloquearlo en Vender en la app.", "Bloquear",
        onConfirm = { blocking = false; act { app.repo.blockShopPhone(d.phone, true, d.clientName, "Pedido #${d.number}", o?.customerId); app.toast("Cliente bloqueado en la app") } },
        onDismiss = { blocking = false }, destructive = true)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RejectDialog(onDismiss: () -> Unit, onReject: (String) -> Unit) {
    var reason by remember { mutableStateOf("") }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Por qué no lo puedes tomar?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("El cliente lo verá en la página de su pedido.", fontSize = 13.sp, color = AppTheme.extra.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Shop.rejectReasons.forEach { r -> FlatFilterChip(reason == r, { reason = r }, { Text(r) }) }
                }
                TextInput(reason, { reason = it.take(160) }, "Motivo", Modifier.fillMaxWidth().testTag("motivo-rechazo"))
            }
        },
        confirmButton = { EnterTextButton(onClick = { onReject(reason.trim()) }, enabled = reason.isNotBlank()) { Text("Rechazar pedido") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Volver") } },
    )
}

/** Lo de la app en el detalle de un pedido que ya se aceptó: "Si algo no hay", RNC, el comprobante y bloquear. */
@Composable
fun ShopOrderExtras(d: com.vitrinapos.db.Delivery) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val o = rememberShopOrder(d.id) ?: return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(com.vitrinapos.ui.components.infoColors().second).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text("📱 Vitrina Pedidos · ${shopWho(d, o)}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        val bits = listOfNotNull(
            Shop.ifMissingLabel(o.ifMissing).takeIf { it.isNotBlank() }?.let { "Si algo no hay: ${it.lowercase()}" },
            o.rnc.takeIf { it.isNotBlank() }?.let { "Factura con RNC $it" + o.rncName.takeIf { n -> n.isNotBlank() }?.let { n -> " ($n)" }.orEmpty() },
            o.eta.takeIf { it.isNotBlank() && o.acceptedAt != null }?.let { "Se le dijo: $it" },
            o.rejectReason.takeIf { it.isNotBlank() }?.let { "Rechazado: $it" },
        )
        if (bits.isNotEmpty()) Text(bits.joinToString(" · "), fontSize = 13.sp, color = ex.muted)
        if (o.paymentId != null || o.points > 0) Text(shopPayText(d, o, app.settings.currencySymbol), fontSize = 13.sp, color = ex.ok)
        if (o.payPhoto.isNotBlank()) {
            var viewing by remember { mutableStateOf(false) }
            TextButton(onClick = { viewing = true }, contentPadding = PaddingValues(0.dp)) { Text("🧾 Ver el comprobante de la transferencia") }
            if (viewing) PhotoViewer(listOf(o.payPhoto), 0, onDismiss = { viewing = false })
        }
        if (o.customerId != null) { Spacer(Modifier.height(6.dp)); ShopLinkBox(d, o) }
    }
}

/** El papel para preparar con lo de la app ("Si algo no hay" y el RNC). */
fun shopPrepTicket(s: com.vitrinapos.data.AppSettings, d: com.vitrinapos.db.Delivery, o: com.vitrinapos.db.ShopOrder?): Ticket {
    val t = deliveryPrepTicket(s, d)
    t.left("Llegó por Vitrina Pedidos")
    if (o != null) {
        Shop.ifMissingLabel(o.ifMissing).takeIf { it.isNotBlank() }?.let { t.left("Si algo no hay: $it") }
        if (o.rnc.isNotBlank()) t.left("Factura con RNC: ${o.rnc}" + o.rncName.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty())
    }
    return t
}

/** Para el tablero: abre solo la ventana del pedido nuevo de la app (una vez por pedido y solo si llegó hace poco). */
fun isFreshShopOrder(d: com.vitrinapos.db.Delivery, now: Long) = d.origin == DeliveryOrigin.APP && d.status == DeliveryStatus.NEW && now - d.createdAt < 10 * 60_000L
