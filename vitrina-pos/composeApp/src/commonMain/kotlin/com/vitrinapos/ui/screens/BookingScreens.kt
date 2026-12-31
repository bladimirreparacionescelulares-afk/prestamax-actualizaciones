@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.collectAsState
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BookingConf
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingSlot
import com.vitrinapos.data.BookingSource
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.SpaExtras
import com.vitrinapos.data.Clock
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.WashPrices
import com.vitrinapos.data.Washes
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Booking
import com.vitrinapos.db.Product
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TrackUnsaved
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

/** Solo para las capturas de prueba: la dirección de las reservas sin estar en la nube. */
object BookingPreview {
    var base: String? = null
    /** La pestaña con que abre en el celular (0 = Reservas, 1 = Mi página y ajustes). */
    var tab: Int? = null
}

// ============================================================================
// Reservas en línea: ajustes de la página y las reservas que llegan
// ============================================================================

private fun bookingTag(b: Booking, seen: Long): Pair<String, Int> {
    val today = Time.startOfDay()
    return when {
        b.status == BookingStatus.CANCELLED -> "CANCELÓ" to 3
        b.status == BookingStatus.ARRIVED -> "LLEGÓ" to 2
        b.status == BookingStatus.NO_SHOW -> "NO VINO" to 3
        b.status == BookingStatus.NEW -> "POR CONFIRMAR" to 0
        b.status == BookingStatus.HOLD -> "ESPERA PAGO" to 0
        b.source == BookingSource.WEB && b.id > seen -> "NUEVA" to 0
        b.startAt < Time.addDays(today, 1) -> "HOY" to 1
        b.startAt < Time.addDays(today, 2) -> "MAÑANA" to 1
        else -> Time.dayName(b.startAt).uppercase() to 1
    }
}

private fun bookingWhat(b: Booking): String = if (b.kind == BookingKind.WASH)
    listOf(VehicleType.of(b.vehicleType).label, b.plate).filter { it.isNotBlank() }.joinToString(" ")
else WashItems.parse(b.items).firstOrNull()?.name ?: "Masaje"

/** "del lavadero" / "de masajes". */
private fun kindOf(kind: String) = if (kind == BookingKind.WASH) "del lavadero" else "de masajes"

@Composable
fun BookingsScreen(kindArg: String = "") {
    val app = LocalAppState.current
    val s = app.settings
    val kind = app.bookingKindOf(kindArg)
    val all by remember { app.repo.bookings() }.collectAsState(emptyList())
    // Solo las de este módulo: las del otro están en su propio menú.
    val list = remember(all, kind) { all.filter { it.kind == kind } }
    val seen = remember(kind) { app.bookingSeen(kind) }
    // Al abrir la lista, lo que llegó por internet ya se vio (deja de contar en el menú).
    LaunchedEffect(kind, list.maxOfOrNull { it.id }) { list.maxOfOrNull { it.id }?.let { app.markBookingsSeen(kind, it) } }
    var tab by rememberSaveable(kind) { mutableStateOf(BookingPreview.tab ?: 0) }
    // Borrador de los ajustes de la página (lo comparten la tarjeta de ajustes y la lista de servicios del lavadero).
    val draft = remember(s, kind) { mutableStateOf(Bookings.conf(s, kind)) }
    val both = app.sees(com.vitrinapos.data.Feature.CARWASH, s) && app.sees(com.vitrinapos.data.Feature.SPA, s)
    val other = if (kind == BookingKind.WASH) "las de masajes están en Masajes → Reservas en línea" else "las del lavadero están en Lavadero → Reservas en línea"

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val phone = maxWidth < 600.dp
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Reservas ${kindOf(kind)}", subtitle = if (both) "Solo ${if (kind == BookingKind.WASH) "lavados" else "masajes"} · $other" else "Tu página para que los clientes reserven solos",
            onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (phone) FilledIconButton(onClick = { app.open(Screen.BookingForm(kind)) }) { Icon(Icons.Rounded.Add, "Nueva reserva") }
            else Button(onClick = { app.open(Screen.BookingForm(kind)) }, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Reserva")
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth >= 900.dp) Row(Modifier.fillMaxSize().padding(horizontal = 14.dp).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) { BookingSettings(app, s, kind, draft) }
                Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    BookingServices(app, s, kind, draft)
                    BookingInbox(app, list, seen, kind)
                }
            } else Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val n = app.bookingsNew(kind)
                    FlatFilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Reservas" + (n.takeIf { it > 0 }?.let { " · $it ${if (it == 1) "nueva" else "nuevas"}" } ?: "")) })
                    FlatFilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Mi página y ajustes") })
                }
                Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (tab == 0) BookingInbox(app, list, seen, kind) else BookingSettings(app, s, kind, draft, services = { BookingServices(app, s, kind, draft) })
                }
            }
        }
    }
    }
}

@Composable
private fun BookingInbox(app: AppState, list: List<Booking>, seen: Long, kind: String) {
    val ex = AppTheme.extra
    val live = list.filter { it.status in BookingStatus.live && it.startAt >= Time.startOfDay() }.sortedBy { it.startAt }
    val done = list.filter { it !in live }.sortedByDescending { it.updatedAt }.take(20)
    val n = app.bookingsNew(kind)
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Reservas que llegaron" + (if (n > 0) " · $n ${if (n == 1) "nueva" else "nuevas"}" else ""), fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
        }
        if (live.isEmpty()) Text("Todavía no hay reservas. Comparte tu enlace o imprime el cartel con el QR para el mostrador.",
            color = ex.muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
        live.forEach { b -> BookingRow(app, b, seen) }
        if (done.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Recientes", fontWeight = FontWeight.SemiBold, color = ex.muted, fontSize = 13.sp)
            done.forEach { b -> BookingRow(app, b, seen) }
        }
        Spacer(Modifier.height(10.dp))
        Text("🔔 Cada reserva nueva suena y aparece aquí. Al llegar el cliente, se escanea el código de su reserva" +
            (if (kind == BookingKind.WASH) " y pasa a la cola con su turno." else " y su cita pasa a “Llegó”."),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(12.dp))
    }
}

@Composable
private fun BookingRow(app: AppState, b: Booking, seen: Long) {
    val ex = AppTheme.extra
    val (tag, tone) = bookingTag(b, seen)
    val (fg, bg) = when (tone) { 0 -> ex.cta to ex.cta.copy(alpha = 0.12f); 2 -> ex.ok to ex.okSoft; 3 -> ex.danger to ex.dangerSoft; else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.bookingShown = b.id }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${b.clientName} · ${bookingWhat(b)}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Time.dayName(b.startAt)} ${Time.time(b.startAt)} · ${WashItems.parse(b.items).joinToString(" + ") { it.name }} · ${b.code}",
                fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (b.status == BookingStatus.CANCELLED && b.cancelledBy.isNotBlank()) Text(if (b.cancelledBy == "Cliente") "desde su enlace" else b.cancelledBy, fontSize = 12.sp, color = ex.muted)
        else Pill(tag, fg, bg, Modifier.widthIn(min = 64.dp))
    }
}

/** Un color de la página: la muestra redonda. */
@Composable
private fun Swatch(c: Bookings.Swatch, size: Int = 16) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(50)).background(Color(c.main)))
}

/** Lo que se ve en la página de [kind] (el lavadero: sus servicios con precios por vehículo; masajes: lo que el negocio marca). */
@Composable
private fun BookingServices(app: AppState, s: AppSettings, kind: String, draft: MutableState<BookingConf>) {
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val canEdit = app.can(com.vitrinapos.data.Permission.SETTINGS)
    val products by app.repo.products.collectAsState()
    if (kind == BookingKind.WASH) {
        // El lavadero: sus servicios (con precios por vehículo); se esconden con "Guardar" junto con los demás ajustes de la página.
        val c = draft.value
        val list = remember(products) { products.filter { it.active == 1L && it.isService == 1L && it.washPrices.isNotBlank() }.sortedBy { it.name.lowercase() } }
        val hidden = c.hiddenIds()
        AppCard(Modifier.fillMaxWidth()) {
            Text("Servicios en la página", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Solo los servicios con precios por vehículo", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(bottom = 4.dp))
            if (list.isEmpty()) Text("Todavía no tienes servicios del lavadero. Agrégalos en Servicios y precios.", fontSize = 14.sp, color = ex.muted, modifier = Modifier.padding(vertical = 8.dp))
            list.forEach { p ->
                val on = p.id !in hidden
                HorizontalDivider(color = ex.line)
                Row(Modifier.fillMaxWidth().clickable(enabled = canEdit) {
                    draft.value = c.copy(hidden = (if (on) hidden + p.id else hidden - p.id).joinToString(","))
                }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = on, onCheckedChange = null, enabled = canEdit)
                    Text(p.name, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        return
    }
    // Masajes: solo entra lo que el negocio marca "Se reserva en Masajes" (se guarda al tocar).
    // Los del lavadero (precios por vehículo), los paquetes y las membresías nunca se reservan aquí: ni salen en la lista.
    val services = remember(products) { products.filter { it.active == 1L && it.isService == 1L && it.sessions == 0L && it.membership == 0L && it.washPrices.isBlank() } }
    val marked = services.filter { it.bookSpa == 1L }.sortedBy { it.name.lowercase() }
    val rest = services.filter { it !in marked }.sortedBy { it.name.lowercase() }
    var busy by remember { mutableStateOf<Long?>(null) }
    AppCard(Modifier.fillMaxWidth()) {
        Text("¿Qué se reserva aquí?", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Marca los masajes y tratamientos. Lo demás no sale en la página.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(bottom = 4.dp))
        if (services.isEmpty()) Text("Todavía no tienes servicios. Créalos en Productos (marca “Es un servicio”).", fontSize = 14.sp, color = ex.muted, modifier = Modifier.padding(vertical = 8.dp))
        (marked + rest).forEach { p ->
            val on = p in marked
            val hint = if (on) "" else Bookings.notSpaHint(p.name, "", p.washPrices)
            HorizontalDivider(color = ex.line)
            Row(Modifier.fillMaxWidth().clickable(enabled = canEdit && busy == null) {
                busy = p.id
                scope.launch {
                    runCatching { app.repo.setBookSpa(p.id, !on) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                    busy = null
                }
            }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = on, onCheckedChange = null, enabled = canEdit)
                Column(Modifier.padding(start = 6.dp)) {
                    Text(p.name)
                    if (hint.isNotBlank()) Text(hint, fontSize = 13.sp, color = ex.muted)
                }
            }
        }
        Text("También: en la ficha del servicio, “Se reserva en Masajes”", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 10.dp))
    }
}

/** Ajustes de la página de reservas de un módulo: su enlace, su nombre, su color, su horario y sus reglas. */
@Composable
private fun BookingSettings(app: AppState, s: AppSettings, kind: String, state: MutableState<BookingConf>, services: (@Composable () -> Unit)? = null) {
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val canEdit = app.can(com.vitrinapos.data.Permission.SETTINGS)
    val cloud = app.graph.cloud
    if (cloud == null && BookingPreview.base == null) {
        AppCard(color = ex.warnSoft) {
            Text("Las reservas en línea funcionan con la nube", fontWeight = FontWeight.Bold)
            Text("Tu página de reservas vive en internet: para tenerla, este negocio tiene que trabajar en la nube de Vitrina POS.", fontSize = 13.sp)
        }
        return
    }
    var base by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { base = BookingPreview.base ?: runCatching { cloud!!.bookingBase() }.getOrDefault("") }
    val saved = Bookings.conf(s, kind)
    // Borrador: se guarda junto con "Guardar".
    var c by state
    var d by remember(s) { mutableStateOf(s) }
    if (c.slug.isBlank()) c = c.copy(slug = (Bookings.slug(s.businessName).ifBlank { "mi-negocio" }).let { if (kind == Bookings.primaryKind(s)) it else Bookings.secondSlug(it, kind) })
    val dirty = c != saved || d.bookingPerHour != s.bookingPerHour
    var busy by remember { mutableStateOf(false) }
    TrackUnsaved(dirty && !busy)
    val link = if (base.isBlank()) "" else "$base/${saved.slug.ifBlank { c.slug }}"
    val clipboard = LocalClipboardManager.current
    var editSlug by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    var editDeposit by remember { mutableStateOf(false) }
    val what = if (kind == BookingKind.WASH) "lavadero" else "masajes"

    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                app.repo.updateSettings { now ->
                    var next = d.copy(bookingSlug = now.bookingSlug)
                    // Las dos páginas quedan guardadas: así el enlace de la otra no cambia aunque se apague un módulo.
                    // La Protección y el Google Maps quedan en esta página desde la primera vez que se guarda (antes eran del negocio):
                    // así sigue con el enlace que tenía y, si se borra, esta página ya no muestra "Cómo llegar".
                    val mine = Bookings.encode(c.copy(slug = Bookings.slug(c.slug), perPhone = c.perPhone.takeIf { it > 0 } ?: now.bookingPerPhone,
                        mapsUrl = c.mapsUrl ?: now.bookingMapsUrl))
                    val otherKind = if (kind == BookingKind.WASH) BookingKind.SPA else BookingKind.WASH
                    val other = if ((if (otherKind == BookingKind.WASH) now.bookingWash else now.bookingSpa).isBlank()) Bookings.encode(Bookings.conf(now, otherKind)) else null
                    next = if (kind == BookingKind.WASH) next.copy(bookingWash = mine, bookingSpa = other ?: now.bookingSpa) else next.copy(bookingSpa = mine, bookingWash = other ?: now.bookingWash)
                    // Sin enlace del negocio todavía (la TV, el seguimiento del ticket): se queda con el de esta página.
                    if (now.bookingSlug.isBlank()) next = next.copy(bookingSlug = Bookings.slug(c.slug))
                    next
                }
            }
                .onSuccess { app.unsaved = null; app.toast(if (c.on) "Listo: tu página $what está al día" else "Cambios guardados"); editSlug = false }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }

    AppCard(Modifier.fillMaxWidth()) {
        Text("Tu página ${kindOf(kind)}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Text("Recibir reservas por internet", fontSize = 15.sp, modifier = Modifier.weight(1f))
            Switch(checked = c.on, onCheckedChange = { c = c.copy(on = it) }, enabled = canEdit)
        }
        // El enlace (Copiar · QR)
        Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.line.copy(alpha = 0.45f)).padding(12.dp)) {
            if (editSlug || saved.slug.isBlank()) {
                Text(base.substringAfter("://").ifBlank { "…" } + "/", fontSize = 13.sp, color = ex.muted, maxLines = 1)
                OutlinedTextField(c.slug, { c = c.copy(slug = it.lowercase().replace(' ', '-').filter { ch -> ch.isLetterOrDigit() || ch == '-' }.take(40)) },
                    singleLine = true, enabled = canEdit, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("Solo letras, números y guiones (sin acentos)") })
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(link.removePrefix("https://"), fontFamily = FontFamily.Monospace, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (link.isNotBlank()) {
                    TextButton(onClick = { clipboard.setText(AnnotatedString(link)); app.toastCopied("Enlace copiado") }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Copiar", fontWeight = FontWeight.Bold) }
                    TextButton(onClick = { showQr = true }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("QR", fontWeight = FontWeight.Bold) }
                }
            }
            if (canEdit && !editSlug && saved.slug.isNotBlank()) Text("Cambiar enlace", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { editSlug = true }.padding(vertical = 2.dp))
        }
        if (!saved.on && c.on) Text("Toca “Guardar” para abrir tu página.", fontSize = 13.sp, color = ex.warn, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(8.dp))
        TextInput(c.name, { c = c.copy(name = it.take(60)) }, "Nombre en la página", placeholder = s.businessName,
            hint = if (c.name.isBlank()) "Vacío = el nombre de tu negocio" else null)
        Text("Color", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        val color = Bookings.swatch(c.color, kind)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            Bookings.COLORS.forEach { sw ->
                FlatFilterChip(selected = color.key == sw.key, enabled = canEdit, onClick = { c = c.copy(color = sw.key) },
                    label = { Row(verticalAlignment = Alignment.CenterVertically) { Swatch(sw); Spacer(Modifier.width(6.dp)); Text(sw.label) } })
            }
        }
    }
    if (showQr && link.isNotBlank()) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { showQr = false },
        title = { Text("Tu página ${kindOf(kind)}") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                QrCodeImage(link, Modifier.size(200.dp).clip(RoundedCornerShape(8.dp)).background(Color.White))
                Text(link.removePrefix("https://"), fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = { app.platform.shareText("Reserva en ${Bookings.pageName(s, kind)} desde tu celular: $link", "Reservas") }, shape = RoundedCornerShape(10.dp)) { Text("Compartir") }
                    OutlinedButton(onClick = { app.print(Ticket.forBookingPoster(app.settingsNow, link, if (kind == BookingKind.WASH) "Lavado de vehículos" else "Masajes", kind)) },
                        shape = RoundedCornerShape(10.dp)) { Text("Imprimir cartel con QR") }
                    TextButton(onClick = { app.platform.openUrl(link) }) { Text("Ver mi página") }
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { showQr = false }) { Text("Listo") } },
    )

    services?.invoke()

    // Masajes: los recordatorios de las citas por WhatsApp (su pantalla: CitasWhatsAppScreens.kt).
    if (kind == BookingKind.SPA) {
        val wa by app.repo.waConf.collectAsState()
        val rc by app.repo.apptRemindConf.collectAsState()
        AppCard(Modifier.fillMaxWidth().testTag("recordatorios-citas"), onClick = { app.open(Screen.AgendaReminders) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Recordatorios de citas", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(if (!wa.on) "A mano por WhatsApp · conecta el WhatsApp automático para que salgan solos"
                        else if (rc.on) "Por WhatsApp solo · un día antes y el mismo día; el cliente confirma con un botón" else "Por WhatsApp solo · apagado",
                        fontSize = 13.sp, color = ex.muted)
                }
                Text("Abrir", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
    }

    // Masajes (94): clientes que faltan (NoShowScreens.kt); se guarda con "Guardar", como lo demás de la página.
    if (kind == BookingKind.SPA) NoShowRuleCard(s, c, canEdit) { c = it }

    AppCard(Modifier.fillMaxWidth()) {
        Text("Horario ${kindOf(kind)}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        val days = Bookings.days(c.days)
        Text("Días · ${Bookings.daysLabel(days)}", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom").forEachIndexed { i, n ->
                val on = (i + 1) in days
                FlatFilterChip(selected = on, enabled = canEdit, onClick = {
                    c = c.copy(days = (if (on) days - (i + 1) else days + (i + 1)).sorted().joinToString(","))
                }, label = { Text(n) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(c.open, { c = c.copy(open = it.take(8)) }, "Abre", Modifier.weight(1f), placeholder = "08:00",
                error = if (Clock.parse(c.open) == null) "Hora no válida" else null, hint = Clock.parse(c.open)?.let { Clock.label(it) })
            TextInput(c.close, { c = c.copy(close = it.take(8)) }, "Cierra", Modifier.weight(1f), placeholder = "18:00",
                error = if (Clock.parse(c.close) == null) "Hora no válida" else null, hint = Clock.parse(c.close)?.let { Clock.label(it) })
        }
        // En el celular los tres no caben al lado del texto: bajan a la otra línea (sin partir "60 min").
        FlowRow(verticalArrangement = Arrangement.Center, modifier = Modifier.padding(top = 6.dp)) {
            Text("Una hora cada", fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp))
            listOf(15, 30, 60).forEach { m -> FlatFilterChip(selected = c.step == m, enabled = canEdit, onClick = { c = c.copy(step = m) }, label = { Text("$m min", maxLines = 1, softWrap = false) },
                modifier = Modifier.padding(end = 6.dp)) }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Confirmar cada reserva a mano", fontSize = 15.sp)
                Text(if (c.confirm) "Encendido: esperan a que las confirmes" else "Apagado: entran confirmadas solas", fontSize = 13.sp, color = ex.muted)
            }
            Switch(checked = c.confirm, onCheckedChange = { c = c.copy(confirm = it) }, enabled = canEdit)
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        val depositReady = com.vitrinapos.data.Payments.depositOn(s)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(enabled = canEdit && depositReady) { editDeposit = true }) {
                Text("Depósito para reservar", fontSize = 15.sp)
                Text(if (!depositReady) "Para pedirlo, enciende los depósitos en Cobros en línea"
                    else "${c.depositPct} %" + (if (c.depositMin > 0) " · mínimo ${Money.format(c.depositMin, s.currencySymbol)}" else "") + " · se devuelve si cancela con ${c.cancelHours} h · Cambiar",
                    fontSize = 13.sp, color = ex.muted)
            }
            Switch(checked = depositReady && c.deposit, onCheckedChange = { c = c.copy(deposit = it) }, enabled = canEdit && depositReady)
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        if (kind == BookingKind.WASH) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Cuántos por hora", fontSize = 15.sp)
                    Text(if (d.bookingPerHour == 0) "Según tus ${s.washBays} bahías (deja 1 libre para los que llegan sin reserva)" else "Vehículos con reserva en cada hora",
                        fontSize = 13.sp, color = ex.muted)
                }
                Stepper(Bookings.perHour(d), canEdit, min = 1, max = 50) { d = d.copy(bookingPerHour = it) }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        }
        Text("Con cuánto tiempo", fontSize = 15.sp)
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Desde", fontSize = 14.sp, modifier = Modifier.padding(end = 6.dp))
            listOf(0 to "ya", 1 to "1 h antes", 2 to "2 h", 24 to "1 día").forEach { (h, l) ->
                FlatFilterChip(selected = c.minHours == h, enabled = canEdit, onClick = { c = c.copy(minHours = h) }, label = { Text(l) }, modifier = Modifier.padding(end = 6.dp))
            }
        }
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Hasta", fontSize = 14.sp, modifier = Modifier.padding(end = 6.dp))
            listOf(7, 14, 30, 60).forEach { n ->
                FlatFilterChip(selected = c.maxDays == n, enabled = canEdit, onClick = { c = c.copy(maxDays = n) }, label = { Text("$n días") }, modifier = Modifier.padding(end = 6.dp))
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        // Protección y Google Maps: de esta página (si nunca se guardaron aquí, salen los del negocio).
        val perPhone = c.perPhone.takeIf { it > 0 } ?: s.bookingPerPhone
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Protección", fontSize = 15.sp)
                Text("Máximo $perPhone ${if (perPhone == 1) "reserva" else "reservas"} por teléfono al día en esta página · contra robots", fontSize = 13.sp, color = ex.muted)
            }
            Stepper(perPhone, canEdit, min = 1, max = 10) { c = c.copy(perPhone = it) }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        TextInput(c.mapsUrl ?: s.bookingMapsUrl, { c = c.copy(mapsUrl = it.trim().take(300)) }, "Enlace de Google Maps para “Cómo llegar” en esta página (opcional)",
            hint = if (app.sees(com.vitrinapos.data.Feature.CARWASH, s) && app.sees(com.vitrinapos.data.Feature.SPA, s)) "Sirve si los masajes están en otro local o en otra entrada. Si lo dejas vacío, esta página no muestra “Cómo llegar”." else null)
        if (canEdit) Button(onClick = { save() }, enabled = dirty && !busy && Clock.parse(c.open) != null && Clock.parse(c.close) != null && Bookings.slug(c.slug).length >= 3,
            shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(if (busy) "Guardando…" else "Guardar") }
        else Text("Solo quien tiene permiso de Configuración cambia estos ajustes.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
    }
    if (editDeposit) {
        var pct by remember { mutableStateOf(c.depositPct.toString()) }
        var min by remember { mutableStateOf((c.depositMin / 100).toString()) }
        var hours by remember { mutableStateOf(c.cancelHours.toString()) }
        val pctN = pct.toIntOrNull()?.takeIf { it in 1..100 }
        val minN = min.ifBlank { "0" }.toLongOrNull()?.takeIf { it >= 0 }
        val hoursN = hours.toIntOrNull()?.takeIf { it in 0..720 }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { editDeposit = false },
            title = { Text("Depósito de la página ${kindOf(kind)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextInput(pct, { pct = it.filter(Char::isDigit).take(3) }, "Por ciento del total", keyboard = KeyboardType.Number, error = if (pctN == null) "De 1 a 100" else null)
                    TextInput(min, { min = it.filter(Char::isDigit).take(7) }, "Mínimo (${s.currencySymbol})", keyboard = KeyboardType.Number)
                    TextInput(hours, { hours = it.filter(Char::isDigit).take(3) }, "Se devuelve si cancela con (horas)", keyboard = KeyboardType.Number, error = if (hoursN == null) "De 0 a 720" else null)
                }
            },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = {
                if (pctN != null && minN != null && hoursN != null) { c = c.copy(depositPct = pctN, depositMin = minN * 100, cancelHours = hoursN); editDeposit = false }
            }) { Text("Listo") } },
            dismissButton = { TextButton(onClick = { editDeposit = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Stepper(value: Int, enabled: Boolean, min: Int, max: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onChange((value - 1).coerceAtLeast(min)) }, enabled = enabled && value > min, modifier = Modifier.size(34.dp)) { Icon(Icons.Rounded.Remove, "Menos") }
        Text(value.toString(), fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = TextAlign.Center, modifier = Modifier.width(38.dp))
        FilledTonalIconButton(onClick = { onChange((value + 1).coerceAtMost(max)) }, enabled = enabled && value < max, modifier = Modifier.size(34.dp)) { Icon(Icons.Rounded.Add, "Más") }
    }
}

// ============================================================================
// Ventana de una reserva (al tocarla en la lista o al escanear su código)
// ============================================================================

@Composable
fun BookingDialog(app: AppState, id: Long) {
    val ex = AppTheme.extra
    val s = app.settings
    val scope = rememberSafeScope()
    val list by remember { app.repo.bookings() }.collectAsState(emptyList())
    var b by remember { mutableStateOf<Booking?>(null) }
    LaunchedEffect(id, list) { b = list.firstOrNull { it.id == id } ?: app.repo.bookingById(id) }
    var busy by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    val x = b ?: return
    fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch { runCatching { block() }.onFailure { app.toast(it.message ?: "No se pudo") }; busy = false }
    }
    if (cancel) ConfirmDialog("Cancelar la reserva ${x.code}", "Se libera la hora. Avísale al cliente por WhatsApp." +
        (if (x.paid > 0) " Su depósito de ${Money.format(x.paid, s.currencySymbol)} queda para devolver en Cobros recibidos." else ""), "Cancelar reserva",
        onConfirm = { cancel = false; act { app.repo.setBookingStatus(x.id, BookingStatus.CANCELLED) } }, onDismiss = { cancel = false }, destructive = true)
    val items = WashItems.parse(x.items)
    val live = x.status in BookingStatus.live
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { app.bookingShown = null },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(x.code, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Pill(BookingStatus.label(x.status), if (x.status == BookingStatus.CANCELLED) ex.danger else if (x.status == BookingStatus.NEW) ex.cta else ex.ok,
                    if (x.status == BookingStatus.CANCELLED) ex.dangerSoft else if (x.status == BookingStatus.NEW) ex.cta.copy(alpha = 0.12f) else ex.okSoft)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${Time.dayName(x.startAt)} · ${Time.time(x.startAt)}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("${x.clientName} · ${x.phone}")
                if (x.kind == BookingKind.WASH) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(VehicleType.of(x.vehicleType).label, modifier = Modifier.padding(end = 8.dp)); PlateTag(x.plate)
                } else if (x.therapist.isNotBlank()) Text("Con ${x.therapist}")
                items.forEach { i -> Row(Modifier.fillMaxWidth()) { Text(i.name, modifier = Modifier.weight(1f), color = ex.muted); Text(Money.format(i.price, s.currencySymbol)) } }
                Row(Modifier.fillMaxWidth()) { Text(if (x.paid > 0 || x.deposit > 0) "Total" else "Total (se paga en el local)", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(Money.format(x.total, s.currencySymbol), fontWeight = FontWeight.Bold) }
                if (x.paid > 0) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ex.okSoft).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text("Depósito pagado en línea · se descuenta al cobrar", color = ex.ok, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(Money.format(x.paid, s.currencySymbol), color = ex.ok, fontWeight = FontWeight.Bold)
                } else if (x.status == BookingStatus.HOLD) Text("Esperando que el cliente pague el depósito de ${Money.format(x.deposit, s.currencySymbol)}. Si no paga en ${com.vitrinapos.data.Payments.HOLD_MINUTES} minutos, la hora se suelta sola.",
                    fontSize = 13.sp, color = ex.warn)
                if (x.note.isNotBlank()) Text("Nota: ${x.note}", color = ex.warn, fontSize = 13.sp)
                Text((if (x.source == BookingSource.WEB) "Por internet" else "En el mostrador") + " · ${Time.dateTime(x.createdAt)}" +
                    (if (x.status == BookingStatus.CANCELLED && x.cancelledBy.isNotBlank()) " · la canceló ${if (x.cancelledBy == "Cliente") "el cliente" else x.cancelledBy}" else ""),
                    fontSize = 12.sp, color = ex.muted)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (live) Button(onClick = {
                        act {
                            val target = app.repo.arriveBooking(x.id)
                            app.bookingShown = null
                            if (x.kind == BookingKind.WASH) {
                                app.repo.washById(target)?.let { t -> app.print(Ticket.forWash(app.settingsNow, t, 0, 0, app.repo.thisBranch, app.washLiveLink(t.code))) }
                                app.toast("Pasó a la cola con su turno"); app.open(Screen.WashTicketDetail(target))
                            } else { app.toast("Llegó"); if (target > 0) app.open(Screen.AppointmentDetail(target)) }
                        }
                    }, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text(if (x.kind == BookingKind.WASH) "Llegó · pasar a la cola" else "Llegó") }
                    if (x.status == BookingStatus.NEW) OutlinedButton(onClick = { act { app.repo.setBookingStatus(x.id, BookingStatus.CONFIRMED) } }, enabled = !busy,
                        shape = RoundedCornerShape(12.dp)) { Text("Confirmar") }
                    val number = whatsappNumber(x.phone, s.whatsappCountry)
                    if (number != null && x.status != BookingStatus.ARRIVED) OutlinedButton(onClick = {
                        val first = x.clientName.substringBefore(' ')
                        val biz = Bookings.pageName(s, x.kind)
                        val text = when (x.status) {
                            BookingStatus.CANCELLED -> "Hola $first, tu reserva ${x.code} en $biz de ${Time.dayName(x.startAt).lowercase()} a las ${Time.time(x.startAt)} quedó cancelada."
                            else -> "Hola $first, tu reserva ${x.code} en $biz está confirmada para ${Time.dayName(x.startAt).lowercase()} a las ${Time.time(x.startAt)}" +
                                (if (x.kind == BookingKind.WASH && x.plate.isNotBlank()) " (placa ${x.plate})" else "") + ". ¡Te esperamos!"
                        }
                        val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                        if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Reserva"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
                    }, shape = RoundedCornerShape(12.dp)) { Text("WhatsApp") }
                    if (live && x.startAt < Time.now()) OutlinedButton(onClick = { act { app.repo.setBookingStatus(x.id, BookingStatus.NO_SHOW) } }, enabled = !busy,
                        shape = RoundedCornerShape(12.dp)) { Text("No vino") }
                    if (live) TextButton(onClick = { cancel = true }, enabled = !busy) { Text("Cancelar", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { app.bookingShown = null }) { Text("Cerrar") } },
    )
}

// ============================================================================
// Reserva del mostrador (por teléfono o en persona)
// ============================================================================

@Composable
fun BookingFormScreen(kindArg: String) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    // Desde las reservas de un módulo, la reserva es de ese módulo (sin escoger el otro).
    val kinds = listOfNotNull(BookingKind.WASH.takeIf { app.sees(com.vitrinapos.data.Feature.CARWASH, s) }, BookingKind.SPA.takeIf { app.sees(com.vitrinapos.data.Feature.SPA, s) }).let { all -> if (kindArg in all) listOf(kindArg) else all }
    var kind by remember { mutableStateOf(kindArg.takeIf { it in kinds } ?: kinds.firstOrNull() ?: BookingKind.WASH) }
    val conf = Bookings.conf(s, kind)
    var services by remember { mutableStateOf<List<Product>>(emptyList()) }
    LaunchedEffect(kind) { services = app.repo.bookableServices(kind, web = false) }
    val chosen = remember { mutableStateListOf<Long>() }
    // Masajes (95): los extras del masaje elegido ("Piedras calientes", +15 min), como en Nueva cita.
    val extraDefs = rememberSpaExtras()
    var extras by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val spaId = chosen.firstOrNull().takeIf { kind == BookingKind.SPA }
    val extraList = SpaExtras.forService(extraDefs, spaId)
    LaunchedEffect(spaId, extraList) { extras = extras.filter { id -> extraList.any { it.id == id } }.toSet() }
    var type by remember { mutableStateOf(VehicleType.CARRO) }
    var therapist by remember { mutableStateOf("") }
    val today = Time.startOfDay()
    var day by remember { mutableStateOf(today) }
    var slots by remember { mutableStateOf<List<BookingSlot>>(emptyList()) }
    var slot by remember { mutableStateOf<BookingSlot?>(null) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var plate by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(kind, day, chosen.toList(), therapist, extras) {
        // En el mostrador se pueden ver todos los días de la semana (el negocio decide). Las horas, con los minutos de los extras.
        slots = runCatching { app.repo.bookingSlots(kind, Time.local(day).date, chosen.toList(), therapist, now = Time.now() - conf.minHours * 3_600_000L, extras = extras.toList()) }.getOrDefault(emptyList())
        if (slot != null && slots.none { it.startAt == slot?.startAt && it.free }) slot = null
    }
    fun priceOf(p: Product) = if (kind == BookingKind.WASH) WashPrices.parse(p.washPrices)?.priceFor(type, p.price) ?: p.price else p.price
    val extrasPicked = extraList.filter { it.id in extras }
    val total = services.filter { it.id in chosen }.sumOf { priceOf(it) } + extrasPicked.sumOf { it.price }
    val ok = chosen.isNotEmpty() && slot != null && name.trim().length >= 2 && phone.filter(Char::isDigit).length >= 10
    TrackUnsaved((chosen.isNotEmpty() || name.isNotBlank()) && !busy)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (kinds.size == 1) "Nueva reserva ${kindOf(kind)}" else "Nueva reserva", subtitle = "Por teléfono o en persona", onBack = { app.back() })
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (kinds.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds.forEach { k -> FlatFilterChip(selected = kind == k, onClick = { kind = k; chosen.clear(); slot = null }, label = { Text(if (k == BookingKind.WASH) "Lavado" else "Masajes") }) }
            }
            AppCard {
                if (kind == BookingKind.WASH) {
                    Text("Vehículo", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                        VehicleType.entries.forEach { v -> FlatFilterChip(selected = type == v, onClick = { type = v }, label = { Text(v.label) }) }
                    }
                }
                Text(if (kind == BookingKind.WASH) "Servicios" else "Masaje", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                if (services.isEmpty()) Text(if (kind == BookingKind.SPA) "No hay masajes para reservar todavía: márcalos en Masajes → Reservas en línea (“¿Qué se reserva aquí?”)." else "No hay servicios para reservar todavía.",
                    color = ex.muted, modifier = Modifier.padding(vertical = 6.dp))
                services.forEach { p ->
                    val on = p.id in chosen
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                        if (kind == BookingKind.SPA) { chosen.clear(); chosen += p.id } else if (on) chosen -= p.id else chosen += p.id
                    }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (kind == BookingKind.SPA) RadioButton(selected = on, onClick = null) else Checkbox(checked = on, onCheckedChange = null)
                        Text(p.name, modifier = Modifier.weight(1f).padding(start = 6.dp))
                        Text(Money.format(priceOf(p), sym), fontWeight = FontWeight.Bold)
                    }
                }
                if (kind == BookingKind.SPA && spaId != null && extraList.isNotEmpty()) {
                    val svc = services.firstOrNull { it.id == spaId }
                    Box(Modifier.padding(top = 6.dp)) {
                        ApptExtrasPicker(extraList, emptyList(), extras, { extras = it }, svc?.let { Bookings.spaMinutes(it.name) } ?: 60, svc?.price ?: 0, pack = false)
                    }
                }
                if (kind == BookingKind.SPA) {
                    val people = Therapists.parse(s.spaTherapists).map { it.name }
                    if (people.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        (listOf("") + people).forEach { t -> FlatFilterChip(selected = therapist == t, onClick = { therapist = t }, label = { Text(t.ifBlank { "Cualquiera" }) }) }
                    }
                }
            }
            AppCard {
                Text("Día y hora", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (0 until conf.maxDays.coerceIn(7, 60)).forEach { i ->
                        val dms = Time.addDays(today, i)
                        FlatFilterChip(selected = day == dms, onClick = { day = dms; slot = null }, label = { Text(if (i == 0) "Hoy" else if (i == 1) "Mañana" else "${Time.weekday(dms)} ${Time.local(dms).dayOfMonth}") })
                    }
                }
                if (slots.isEmpty()) Text(if (chosen.isEmpty() && kind == BookingKind.SPA) "Elige el masaje para ver las horas." else "Ese día no se reciben reservas.", color = ex.muted, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    slots.forEach { sl -> FlatFilterChip(selected = slot?.startAt == sl.startAt, enabled = sl.free, onClick = { slot = sl }, label = { Text(sl.label) }) }
                }
            }
            AppCard {
                Text("Cliente", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextInput(name, { name = it }, "Nombre", Modifier.weight(1f))
                    TextInput(phone, { phone = it }, "Teléfono (WhatsApp)", Modifier.weight(1f), keyboard = KeyboardType.Phone)
                }
                if (kind == BookingKind.WASH) TextInput(plate, { plate = Washes.plate(it) }, "Placa (opcional)")
                TextInput(note, { note = it }, "Nota (opcional)")
            }
        }
        Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(slot?.let { "${Time.dayName(it.startAt)} · ${it.label}" } ?: "Elige día y hora", fontSize = 12.sp, color = ex.muted)
                    Text(Money.format(total, sym), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Button(onClick = {
                    val at = slot ?: return@Button
                    busy = true
                    scope.launch {
                        runCatching {
                            app.repo.createBooking(Op.CreateBooking(kind, at.startAt, chosen.toList(), name, phone, type.name, plate, therapist, note, BookingSource.COUNTER,
                                extras = if (kind == BookingKind.SPA) extras.toList() else emptyList()))
                        }.onSuccess { id ->
                            app.unsaved = null
                            app.toast("Reserva guardada")
                            app.back(); app.bookingShown = id
                        }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                    }
                }, enabled = ok && !busy, shape = RoundedCornerShape(12.dp)) { Text("Guardar reserva") }
            }
        }
    }
}
