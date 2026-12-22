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
import com.vitrinapos.Screen
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingSlot
import com.vitrinapos.data.BookingSource
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Bookings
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
object BookingPreview { var base: String? = null }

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

@Composable
fun BookingsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val list by remember { app.repo.bookings() }.collectAsState(emptyList())
    val seen = remember { app.repo.metaGet("booking.seen")?.toLongOrNull() ?: 0L }
    // Al abrir la lista, lo que llegó por internet ya se vio (deja de contar en el menú).
    LaunchedEffect(list.maxOfOrNull { it.id }) { list.maxOfOrNull { it.id }?.let { app.markBookingsSeen(it) } }
    var tab by rememberSaveable { mutableStateOf(0) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val phone = maxWidth < 600.dp
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Reservas en línea", subtitle = "Tu página para que los clientes reserven solos", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (phone) FilledIconButton(onClick = { app.open(Screen.BookingForm()) }) { Icon(Icons.Rounded.Add, "Nueva reserva") }
            else Button(onClick = { app.open(Screen.BookingForm()) }, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Reserva")
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth >= 900.dp) Row(Modifier.fillMaxSize().padding(horizontal = 14.dp).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState())) { BookingSettings(app, s) }
                Column(Modifier.weight(1.1f).fillMaxHeight().touchVerticalScroll(rememberScrollState())) { BookingInbox(app, list, seen) }
            } else Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Reservas" + (app.bookingsNew.takeIf { it > 0 }?.let { " · $it nuevas" } ?: "")) })
                    FlatFilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Mi página y ajustes") })
                }
                Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp)) {
                    if (tab == 0) BookingInbox(app, list, seen) else BookingSettings(app, s)
                }
            }
        }
    }
    }
}

@Composable
private fun BookingInbox(app: AppState, list: List<Booking>, seen: Long) {
    val ex = AppTheme.extra
    val now = Time.now()
    val live = list.filter { it.status in BookingStatus.live && it.startAt >= Time.startOfDay() }.sortedBy { it.startAt }
    val done = list.filter { it !in live }.sortedByDescending { it.updatedAt }.take(20)
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Próximas reservas", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            if (app.bookingsNew > 0) Pill("${app.bookingsNew} ${if (app.bookingsNew == 1) "nueva" else "nuevas"}", Color.White, ex.cta)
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
            (if (app.settings.modCarwash) " y pasa a la cola con su turno." else " y su cita pasa a “Llegó”."),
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
        Pill(tag, fg, bg, Modifier.widthIn(min = 64.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${b.clientName} · ${bookingWhat(b)}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Time.dayName(b.startAt)} ${Time.time(b.startAt)} · ${WashItems.parse(b.items).joinToString(" + ") { it.name }} · ${b.code}",
                fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (b.status == BookingStatus.CANCELLED && b.cancelledBy.isNotBlank()) Text(if (b.cancelledBy == "Cliente") "desde su enlace" else b.cancelledBy, fontSize = 12.sp, color = ex.muted)
        else OutlinedButton(onClick = { app.bookingShown = b.id }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Ver") }
    }
}

/** Ajustes de la página de reservas (el enlace, el QR, el horario y los límites). */
@Composable
private fun BookingSettings(app: AppState, s: AppSettings) {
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
    // Borrador de los ajustes: se guardan juntos con "Guardar".
    var d by remember(s) { mutableStateOf(s) }
    if (d.bookingSlug.isBlank()) d = d.copy(bookingSlug = Bookings.slug(s.businessName).ifBlank { "mi-negocio" })
    val dirty = d.copy() != s && listOf(d.bookingOn != s.bookingOn, d.bookingSlug != s.bookingSlug, d.bookingConfirm != s.bookingConfirm, d.bookingDays != s.bookingDays,
        d.bookingOpen != s.bookingOpen, d.bookingClose != s.bookingClose, d.bookingStep != s.bookingStep, d.bookingPerHour != s.bookingPerHour,
        d.bookingMinHours != s.bookingMinHours, d.bookingMaxDays != s.bookingMaxDays, d.bookingHidden != s.bookingHidden, d.bookingPerPhone != s.bookingPerPhone,
        d.bookingMapsUrl != s.bookingMapsUrl).any { it }
    var busy by remember { mutableStateOf(false) }
    TrackUnsaved(dirty && !busy)
    val link = if (base.isBlank()) "" else "$base/${s.bookingSlug.ifBlank { d.bookingSlug }}"
    val clipboard = LocalClipboardManager.current
    var editSlug by remember { mutableStateOf(false) }
    var pickServices by remember { mutableStateOf(false) }

    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.updateSettings { d.copy(bookingSlug = Bookings.slug(d.bookingSlug)) } }
                .onSuccess { app.unsaved = null; app.toast(if (d.bookingOn) "Listo: tu página de reservas está al día" else "Cambios guardados"); editSlug = false }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }

    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recibir reservas por internet", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Switch(checked = d.bookingOn, onCheckedChange = { d = d.copy(bookingOn = it) }, enabled = canEdit)
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        // El enlace con su QR
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (link.isNotBlank() && s.bookingSlug.isNotBlank()) QrCodeImage(link, Modifier.size(104.dp).clip(RoundedCornerShape(8.dp)).background(Color.White))
            else Box(Modifier.size(104.dp).clip(RoundedCornerShape(8.dp)).background(ex.line), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.QrCode2, null, tint = ex.muted) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Tu enlace", fontSize = 13.sp, color = ex.muted)
                if (editSlug || s.bookingSlug.isBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(base.substringAfter("://").ifBlank { "…" } + "/", fontSize = 13.sp, color = ex.muted, maxLines = 1)
                    }
                    OutlinedTextField(d.bookingSlug, { d = d.copy(bookingSlug = it.lowercase().replace(' ', '-').filter { c -> c.isLetterOrDigit() || c == '-' }.take(40)) },
                        singleLine = true, enabled = canEdit, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text("Solo letras, números y guiones (sin acentos)") })
                } else {
                    Text(link.removePrefix("https://"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (canEdit) Text("Cambiar enlace", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { editSlug = true }.padding(vertical = 2.dp))
                }
                if (link.isNotBlank() && s.bookingSlug.isNotBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedButton(onClick = { clipboard.setText(AnnotatedString(link)); app.toast("Enlace copiado") }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Copiar") }
                    OutlinedButton(onClick = { app.platform.shareText("Reserva en ${s.businessName} desde tu celular: $link", "Reservas") }, shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Compartir") }
                    OutlinedButton(onClick = {
                        val what = listOfNotNull("Lavado de vehículos".takeIf { s.modCarwash }, "Masajes".takeIf { s.modSpa }).joinToString(" y ")
                        app.print(Ticket.forBookingPoster(app.settingsNow, link, what))
                    }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Imprimir cartel con QR") }
                    TextButton(onClick = { app.platform.openUrl(link) }) { Text("Ver mi página") }
                }
            }
        }
        if (!s.bookingOn && d.bookingOn) Text("Toca “Guardar” para abrir tu página.", fontSize = 13.sp, color = ex.warn, modifier = Modifier.padding(top = 8.dp))
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Confirmar cada reserva", fontWeight = FontWeight.SemiBold)
                Text(if (d.bookingConfirm) "Encendido: esperan a que las confirmes" else "Apagado: entran confirmadas solas", fontSize = 13.sp, color = ex.muted)
            }
            Switch(checked = d.bookingConfirm, onCheckedChange = { d = d.copy(bookingConfirm = it) }, enabled = canEdit)
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)

        Text("Horario", fontWeight = FontWeight.SemiBold)
        val days = Bookings.days(d.bookingDays)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom").forEachIndexed { i, n ->
                val on = (i + 1) in days
                FlatFilterChip(selected = on, enabled = canEdit, onClick = {
                    d = d.copy(bookingDays = (if (on) days - (i + 1) else days + (i + 1)).sorted().joinToString(","))
                }, label = { Text(n) })
            }
        }
        if (s.modSpa && (s.spaOpen.isNotBlank() || s.spaClose.isNotBlank()) && !s.modCarwash)
            Text("Masajes usa el horario del centro (${s.spaOpen} a ${s.spaClose}).", fontSize = 13.sp, color = ex.muted)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(d.bookingOpen, { d = d.copy(bookingOpen = it.take(8)) }, "Abre", Modifier.weight(1f), placeholder = "08:00",
                error = if (Clock.parse(d.bookingOpen) == null) "Hora no válida" else null)
            TextInput(d.bookingClose, { d = d.copy(bookingClose = it.take(8)) }, "Cierra", Modifier.weight(1f), placeholder = "18:00",
                error = if (Clock.parse(d.bookingClose) == null) "Hora no válida" else null)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Text("Una hora cada", fontSize = 14.sp, modifier = Modifier.padding(end = 8.dp))
            listOf(15, 30, 60).forEach { m -> FlatFilterChip(selected = d.bookingStep == m, enabled = canEdit, onClick = { d = d.copy(bookingStep = m) }, label = { Text("$m min") },
                modifier = Modifier.padding(end = 6.dp)) }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)

        if (s.modCarwash) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Cuántos por hora", fontWeight = FontWeight.SemiBold)
                    Text(if (d.bookingPerHour == 0) "Según tus ${s.washBays} bahías (deja 1 libre para los que llegan sin reserva)" else "Vehículos con reserva en cada hora",
                        fontSize = 13.sp, color = ex.muted)
                }
                Stepper(Bookings.perHour(d), canEdit, min = 1, max = 50) { d = d.copy(bookingPerHour = it) }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        }

        Text("Con cuánto tiempo", fontWeight = FontWeight.SemiBold)
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Desde", fontSize = 14.sp, modifier = Modifier.padding(end = 6.dp))
            listOf(0 to "ya", 1 to "1 h antes", 2 to "2 h", 24 to "1 día").forEach { (h, l) ->
                FlatFilterChip(selected = d.bookingMinHours == h, enabled = canEdit, onClick = { d = d.copy(bookingMinHours = h) }, label = { Text(l) }, modifier = Modifier.padding(end = 6.dp))
            }
        }
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Hasta", fontSize = 14.sp, modifier = Modifier.padding(end = 6.dp))
            listOf(7, 14, 30, 60).forEach { n ->
                FlatFilterChip(selected = d.bookingMaxDays == n, enabled = canEdit, onClick = { d = d.copy(bookingMaxDays = n) }, label = { Text("$n días") }, modifier = Modifier.padding(end = 6.dp))
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)

        val products by app.repo.products.collectAsState()
        val bookable = remember(products) {
            products.filter { p -> p.active == 1L && p.isService == 1L && ((s.modCarwash && p.washPrices.isNotBlank()) ||
                (s.modSpa && p.washPrices.isBlank() && p.sessions == 0L && p.membership == 0L)) }.sortedBy { it.name.lowercase() }
        }
        val hidden = d.bookingHidden.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = canEdit) { pickServices = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Servicios que se ven", fontWeight = FontWeight.SemiBold)
                Text("${bookable.count { it.id !in hidden }} de ${bookable.size} servicios", fontSize = 13.sp, color = ex.muted)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = ex.muted)
        }
        if (pickServices) com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { pickServices = false },
            title = { Text("Servicios que se ven en tu página") },
            text = {
                Column(Modifier.touchVerticalScroll(rememberScrollState())) {
                    bookable.forEach { p ->
                        val on = p.id !in hidden
                        Row(Modifier.fillMaxWidth().clickable {
                            val next = if (on) hidden + p.id else hidden - p.id
                            d = d.copy(bookingHidden = next.joinToString(","))
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = on, onCheckedChange = null)
                            Text(p.name, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { pickServices = false }) { Text("Listo") } },
        )
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Protección", fontWeight = FontWeight.SemiBold)
                Text("Máximo ${d.bookingPerPhone} ${if (d.bookingPerPhone == 1) "reserva" else "reservas"} por teléfono al día · contra robots", fontSize = 13.sp, color = ex.muted)
            }
            Stepper(d.bookingPerPhone, canEdit, min = 1, max = 10) { d = d.copy(bookingPerPhone = it) }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ex.line)
        TextInput(d.bookingMapsUrl, { d = d.copy(bookingMapsUrl = it.trim().take(300)) }, "Enlace de Google Maps para “Cómo llegar” (opcional)")
        if (canEdit) Button(onClick = { save() }, enabled = dirty && !busy && Clock.parse(d.bookingOpen) != null && Clock.parse(d.bookingClose) != null,
            shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(if (busy) "Guardando…" else "Guardar") }
        else Text("Solo quien tiene permiso de Configuración cambia estos ajustes.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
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
                        val text = when (x.status) {
                            BookingStatus.CANCELLED -> "Hola $first, tu reserva ${x.code} en ${s.businessName} de ${Time.dayName(x.startAt).lowercase()} a las ${Time.time(x.startAt)} quedó cancelada."
                            else -> "Hola $first, tu reserva ${x.code} en ${s.businessName} está confirmada para ${Time.dayName(x.startAt).lowercase()} a las ${Time.time(x.startAt)}" +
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
    val kinds = listOfNotNull(BookingKind.WASH.takeIf { s.modCarwash }, BookingKind.SPA.takeIf { s.modSpa })
    var kind by remember { mutableStateOf(kindArg.takeIf { it in kinds } ?: kinds.firstOrNull() ?: BookingKind.WASH) }
    var services by remember { mutableStateOf<List<Product>>(emptyList()) }
    LaunchedEffect(kind) { services = app.repo.bookableServices(kind, web = false) }
    val chosen = remember { mutableStateListOf<Long>() }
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
    LaunchedEffect(kind, day, chosen.toList(), therapist) {
        // En el mostrador se pueden ver todos los días de la semana (el negocio decide).
        slots = runCatching { app.repo.bookingSlots(kind, Time.local(day).date, chosen.toList(), therapist, now = Time.now() - s.bookingMinHours * 3_600_000L) }.getOrDefault(emptyList())
        if (slot != null && slots.none { it.startAt == slot?.startAt && it.free }) slot = null
    }
    fun priceOf(p: Product) = if (kind == BookingKind.WASH) WashPrices.parse(p.washPrices)?.priceFor(type, p.price) ?: p.price else p.price
    val total = services.filter { it.id in chosen }.sumOf { priceOf(it) }
    val ok = chosen.isNotEmpty() && slot != null && name.trim().length >= 2 && phone.filter(Char::isDigit).length >= 10
    TrackUnsaved((chosen.isNotEmpty() || name.isNotBlank()) && !busy)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Nueva reserva", subtitle = "Por teléfono o en persona", onBack = { app.back() })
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
                if (services.isEmpty()) Text("No hay servicios para reservar todavía.", color = ex.muted, modifier = Modifier.padding(vertical = 6.dp))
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
                    (0 until s.bookingMaxDays.coerceIn(7, 60)).forEach { i ->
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
                            app.repo.createBooking(Op.CreateBooking(kind, at.startAt, chosen.toList(), name, phone, type.name, plate, therapist, note, BookingSource.COUNTER))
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
