@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItem
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.WashPrices
import com.vitrinapos.data.WashStatus
import com.vitrinapos.data.Washes
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.data.fmtQty
import com.vitrinapos.db.Client
import com.vitrinapos.db.Product
import com.vitrinapos.db.WashTicket
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TrackUnsaved
import com.vitrinapos.ui.components.initials
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

// ============================================================================
// Piezas comunes del lavadero
// ============================================================================

/** La hora de ahora, al día cada 30 segundos (para los minutos de espera y de lavado). */
@Composable
internal fun rememberNow(): Long {
    val now by produceState(Time.now()) { while (true) { delay(30_000); value = Time.now() } }
    return now
}

/** Los turnos de hoy (y los que quedaron abiertos de antes), al día. */
@Composable
private fun rememberBoard(app: AppState, now: Long): List<WashTicket> {
    val day = Washes.day(now)
    val flow = remember(day) { app.repo.washBoard(day) }
    return flow.collectAsState(emptyList()).value
}

fun vehicleIcon(type: String): ImageVector = when (VehicleType.of(type)) {
    VehicleType.MOTO -> Icons.Rounded.TwoWheeler
    VehicleType.CARRO -> Icons.Rounded.DirectionsCar
    VehicleType.YIPETA -> Icons.Rounded.AirportShuttle
    VehicleType.CAMIONETA -> Icons.Rounded.LocalShipping
    VehicleType.CAMION -> Icons.Rounded.DirectionsBus
}

/** Color de cada etapa: (letras, fondo suave). */
@Composable
private fun stageColors(status: String): Pair<Color, Color> {
    val ex = AppTheme.extra
    return when (status) {
        WashStatus.WASHING -> Color(0xFF1E6FD9) to Color(0xFF1E6FD9).copy(alpha = if (ex.isDark) 0.22f else 0.12f)
        WashStatus.DETAIL -> ex.warn to ex.warnSoft
        WashStatus.READY -> ex.ok to ex.okSoft
        WashStatus.CANCELLED -> ex.danger to ex.dangerSoft
        else -> ex.muted to MaterialTheme.colorScheme.surfaceVariant
    }
}

/** La placa como en el vehículo: letras de máquina sobre fondo crema. */
@Composable
fun PlateTag(plate: String, big: Boolean = false) {
    if (plate.isBlank()) return
    Text(
        plate,
        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = if (big) 20.sp else 14.sp,
        color = Color(0xFF111111), maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFFFF8E1))
            .border(1.5.dp, Color(0xFF222222), RoundedCornerShape(6.dp)).padding(horizontal = if (big) 10.dp else 7.dp, vertical = 1.dp),
    )
}

@Composable
private fun ServicePills(items: List<WashItem>) {
    if (items.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { Pill(it.name, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) }
    }
}

private fun vehicleLine(t: WashTicket) =
    listOf(t.model, t.color, VehicleType.of(t.vehicleType).label).filter { it.isNotBlank() }.joinToString(" · ")

/** Espera aproximada de cada turno en cola (id → minutos) y la de uno nuevo. */
private fun waitsOf(board: List<WashTicket>, bays: Int, now: Long): Pair<Map<Long, Int>, Int> {
    val open = board.filter { it.status in WashStatus.open }.sortedBy { it.createdAt }
    val (list, next) = Washes.waits(open.map { Triple(it.status, it.minutes, it.startedAt) }, bays, now)
    val queue = open.filter { it.status == WashStatus.QUEUE }
    return queue.mapIndexed { i, t -> t.id to list[i] }.toMap() to next
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier, note: String? = null, color: Color = Color.Unspecified, noteColor: Color = Color.Unspecified, compact: Boolean = false) {
    AppCard(modifier) {
        Text(label, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1)
        Text(value, fontSize = if (compact || value.length > 11) 20.sp else 26.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
        if (note != null) Text(note, fontSize = 12.sp, color = if (noteColor == Color.Unspecified) AppTheme.extra.muted else noteColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Escoge bahía y lavador al empezar a lavar. */
@Composable
private fun StartWashDialog(app: AppState, t: WashTicket, board: List<WashTicket>, onDone: () -> Unit) {
    val s = app.settings
    val scope = rememberSafeScope()
    val busyBays = board.filter { it.id != t.id && (it.status == WashStatus.WASHING || it.status == WashStatus.DETAIL) }.map { it.bay.toInt() }.toSet()
    // Un lavador que es un usuario desactivado no sale para elegir.
    val washers = com.vitrinapos.data.Bajas.withoutInactive(Therapists.parse(s.washers).map { it.name }, app.repo.users.value) { it }
    val busyWashers = board.filter { it.id != t.id && it.status == WashStatus.WASHING }.map { it.washer }.toSet()
    var bay by remember { mutableStateOf(t.bay.toInt().takeIf { it > 0 } ?: (1..s.washBays).firstOrNull { it !in busyBays } ?: 1) }
    var washer by remember { mutableStateOf(t.washer.ifBlank { washers.firstOrNull { it !in busyWashers } ?: washers.firstOrNull() ?: "" }) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Empezar a lavar ${Washes.turn(t.number)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Bahía", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..s.washBays).forEach { b ->
                        FlatFilterChip(selected = bay == b, onClick = { bay = b },
                            label = { Text(if (b in busyBays) "Bahía $b · ocupada" else "Bahía $b") })
                    }
                }
                if (washers.isNotEmpty()) {
                    Text("Lavador", fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        washers.forEach { w -> FlatFilterChip(selected = washer == w, onClick = { washer = w }, label = { Text(w) }) }
                    }
                } else Text("Agrega los lavadores en “Bahías y lavadores” para saber quién lavó cada vehículo.", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(onClick = {
                scope.launch {
                    runCatching { app.repo.setWashStatus(t.id, WashStatus.WASHING, bay, washer) }
                        .onSuccess { onDone() }.onFailure { app.toast(it.message ?: "No se pudo cambiar") }
                }
            }) { Text("Empezar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

/** Pasa un turno a la etapa que sigue (al empezar, pregunta bahía y lavador). */
private fun advance(app: AppState, scope: kotlinx.coroutines.CoroutineScope, t: WashTicket, askStart: (WashTicket) -> Unit) {
    val next = WashStatus.next(t.status) ?: return
    if (next == WashStatus.WASHING) return askStart(t)
    if (next == WashStatus.DELIVERED && t.needsCharge()) return app.chargeWash(t)
    scope.launch {
        runCatching { app.repo.setWashStatus(t.id, next) }.onFailure { app.toast(it.message ?: "No se pudo cambiar"); return@launch }
        // Listo: enseguida se ofrece avisarle al cliente por WhatsApp (con el enlace para ver que ya está listo).
        if (next == WashStatus.READY && app.settingsNow.washNotifyReady && whatsappNumber(t.phone, app.settingsNow.whatsappCountry) != null) {
            app.snackbar.currentSnackbarData?.dismiss()
            val r = app.snackbar.showSnackbar("${Washes.turn(t.number)} está listo", actionLabel = "Avisar por WhatsApp", duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) sendWashWhatsApp(app, app.repo.washById(t.id) ?: t)
        }
    }
}

/** ¿Falta cobrar este turno? (uno de un socio o gratis por sellos que quedó en 0 no se cobra). */
fun WashTicket.needsCharge() = saleId == null && total > 0

/** Mensaje al cliente por WhatsApp: que su vehículo ya está listo, o en qué va (con el enlace en vivo si hay nube). */
fun sendWashWhatsApp(app: AppState, x: WashTicket) {
    val s = app.settingsNow
    val number = whatsappNumber(x.phone, s.whatsappCountry) ?: return app.toast("Este turno no tiene un teléfono válido")
    val name = x.clientName.substringBefore(' ').ifBlank { "" }
    val vehicle = listOf(x.model, x.color.lowercase()).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "vehículo" }
    val live = app.washLiveLink(x.code)
    val text = if (x.status == WashStatus.READY)
        "Hola${if (name.isNotBlank()) " $name" else ""}, su $vehicle (placa ${x.plate}) ya está listo en ${s.businessName}. Turno ${Washes.turn(x.number)}" +
            (if (x.saleId == null) ". Total: ${Money.format(x.total, s.currencySymbol)}" else "") + ". ¡Le esperamos!"
    else "Hola${if (name.isNotBlank()) " $name" else ""}, su $vehicle (placa ${x.plate}) está en el turno ${Washes.turn(x.number)} de ${s.businessName}: " +
        WashStatus.label(x.status).lowercase() + ". Le avisamos cuando esté listo." + (live?.let { " Véalo en vivo aquí: $it" } ?: "")
    val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Aviso"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
}

private fun nextLabel(status: String) = when (WashStatus.next(status)) {
    WashStatus.WASHING -> "Empezar a lavar"
    WashStatus.DETAIL -> "Pasar a detalles"
    WashStatus.READY -> "Marcar listo"
    WashStatus.DELIVERED -> "Entregar"
    else -> ""
}

// ============================================================================
// Inicio del lavadero (tablero pequeño)
// ============================================================================

@Composable
fun WashHomeScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val now = rememberNow()
    val board = rememberBoard(app, now)
    val products by app.repo.products.collectAsState()
    val services = remember(products) { app.repo.washServices(products) }
    val day = Washes.day(now)
    val today = board.filter { it.day == day && it.status != WashStatus.CANCELLED }
    var sold by remember { mutableStateOf(0L) }
    LaunchedEffect(board.count { it.saleId != null }, day) { sold = runCatching { app.repo.salesSummary(Time.startOfDay()).second }.getOrDefault(0L) }
    val waits = today.mapNotNull { t -> t.startedAt?.let { (it - t.createdAt) / 60_000 } }
    val washTimes = today.mapNotNull { t -> val a = t.startedAt; val b = t.readyAt; if (a != null && b != null) (b - a) / 60_000 else null }
    val count = { st: String -> board.count { it.status == st } }
    // Reservas en línea de hoy y las próximas.
    val bookings by remember { app.repo.bookings() }.collectAsState(emptyList())
    val tomorrowStart = Time.addDays(Time.startOfDay(now), 1)
    val washBookings = bookings.filter { it.kind == com.vitrinapos.data.BookingKind.WASH }
    val todayBookings = washBookings.filter { it.startAt in Time.startOfDay(now) until tomorrowStart && it.status != com.vitrinapos.data.BookingStatus.CANCELLED }
    // Solo la página del lavadero (las reservas de masajes están en Masajes).
    val washBookingOn = com.vitrinapos.data.Bookings.conf(s, com.vitrinapos.data.BookingKind.WASH).on
    val upcoming = washBookings.filter { it.status in com.vitrinapos.data.BookingStatus.live && it.startAt >= now - 30 * 60_000 }.sortedBy { it.startAt }.take(5)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(if (wide) 24.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${Time.greeting()}, ${app.user?.name?.substringBefore(' ') ?: ""}".trimEnd(',', ' '), style = if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("${Time.weekday(now)} ${Time.longDate(now)} · ${Time.time(now)}", color = ex.muted, fontSize = 13.sp, maxLines = 1)
                }
                if (wide) {
                    OutlinedButton(onClick = { app.washScanOpen = true }, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Escanear")
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (wide) Button(onClick = { app.open(Screen.WashTicketForm()) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Nuevo turno")
                }
            }
            SuspendedHomeCard()
            val low = remember(products) { app.repo.lowWashSupplies(products) }
            if (low.isNotEmpty()) AppCard(color = ex.warnSoft, onClick = { app.open(if (app.allows(Screen.Purchases)) Screen.Purchases else Screen.Catalog) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Warning, null, tint = ex.warn)
                    Spacer(Modifier.width(12.dp))
                    Text("Se están acabando: " + low.take(3).joinToString(" · ") { "${it.name} (quedan ${it.stock.fmtQty()} ${it.unit})" } +
                        (if (low.size > 3) " y ${low.size - 3} más" else ""), modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Text("Pedir", color = ex.warn, fontWeight = FontWeight.Bold)
                }
            }
            if (services.isEmpty() || !s.washSetupDone) AppCard(color = ex.warnSoft, onClick = { app.open(Screen.WashSetup) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.LocalCarWash, null, tint = ex.warn)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Prepara tu lavadero", fontWeight = FontWeight.Bold)
                        Text(if (services.isEmpty()) "Agrega los servicios con sus precios por tamaño, las bahías y los lavadores." else "Revisa las bahías y los lavadores.", fontSize = 13.sp)
                    }
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = ex.warn)
                }
            }
            val stats: @Composable (Modifier) -> Unit = { m ->
                StatTile("Vehículos hoy", today.size.toString(), m, note = "${today.count { it.status == WashStatus.DELIVERED }} entregados")
                StatTile("Vendido hoy", Money.format(sold, s.currencySymbol), m)
                StatTile("Espera promedio", if (waits.isEmpty()) "—" else "${waits.average().toInt()} min", m,
                    note = if (washTimes.isEmpty()) null else "tiempo de lavado ${washTimes.average().toInt()} min")
                if (washBookingOn) StatTile("Reservas de hoy", todayBookings.size.toString(), m,
                    note = app.bookingsNewWash.takeIf { it > 0 }?.let { "$it ${if (it == 1) "nueva" else "nuevas"} por internet" }, noteColor = ex.cta)
                else StatTile("Listos para entregar", count(WashStatus.READY).toString(), m, color = ex.ok)
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { stats(Modifier.weight(1f)) }
            else {
                // En el celular, de dos en dos.
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile("Vehículos hoy", today.size.toString(), Modifier.weight(1f), note = "${today.count { it.status == WashStatus.DELIVERED }} entregados", compact = true)
                        StatTile("Vendido hoy", Money.format(sold, s.currencySymbol), Modifier.weight(1f), compact = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile("Espera promedio", if (waits.isEmpty()) "—" else "${waits.average().toInt()} min", Modifier.weight(1f), compact = true)
                        StatTile("Listos", count(WashStatus.READY).toString(), Modifier.weight(1f), color = ex.ok, compact = true)
                    }
                }
            }
            val now1: @Composable (Modifier) -> Unit = { m ->
                AppCard(m) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ahora mismo", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("Abrir los turnos ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.selectTab(Screen.WashBoard) }.padding(4.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(WashStatus.QUEUE to "En cola", WashStatus.WASHING to "Lavando", WashStatus.DETAIL to "Detalles", WashStatus.READY to "Listos").forEach { (st, label) ->
                            val (fg, bg) = stageColors(st)
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(bg).clickable { app.selectTab(Screen.WashBoard) }.padding(vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(count(st).toString(), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = if (st == WashStatus.QUEUE) MaterialTheme.colorScheme.onSurface else fg)
                                Text(label, fontSize = 13.sp, maxLines = 1)
                            }
                        }
                    }
                    val ready = board.filter { it.status == WashStatus.READY }
                    Spacer(Modifier.height(14.dp))
                    Text("Para entregar", fontWeight = FontWeight.Bold)
                    if (ready.isEmpty()) Text("Ningún vehículo esperando que lo recojan.", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                    ready.forEach { t ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.open(Screen.WashTicketDetail(t.id)) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(Washes.turn(t.number), fontWeight = FontWeight.Bold, color = ex.ok)
                            Spacer(Modifier.width(8.dp)); PlateTag(t.plate); Spacer(Modifier.width(8.dp))
                            Text(t.clientName.ifBlank { vehicleLine(t) }, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), fontSize = 14.sp)
                            if (t.needsCharge()) Text(Money.format(t.total, s.currencySymbol), fontWeight = FontWeight.Bold)
                            else Pill("Pagado", ex.ok, ex.okSoft)
                        }
                    }
                    if (washBookingOn) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Próximas reservas", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("Ver todas ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.Bookings(com.vitrinapos.data.BookingKind.WASH)) }.padding(4.dp))
                        }
                        if (upcoming.isEmpty()) Text("No hay reservas por llegar.", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                        upcoming.forEach { b ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.bookingShown = b.id }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(if (b.startAt >= tomorrowStart) "${Time.dayName(b.startAt)} ${Time.time(b.startAt)}" else Time.time(b.startAt),
                                    fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 76.dp))
                                PlateTag(b.plate); if (b.plate.isNotBlank()) Spacer(Modifier.width(8.dp))
                                Text("${b.clientName} · ${VehicleType.of(b.vehicleType).label} · ${WashItems.parse(b.items).joinToString(" + ") { it.name }}",
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), fontSize = 14.sp)
                                if (b.source == com.vitrinapos.data.BookingSource.WEB) Pill("por internet", ex.cta, ex.cta.copy(alpha = 0.12f))
                            }
                        }
                    }
                }
            }
            val right: @Composable (Modifier) -> Unit = { m ->
                AppCard(m) {
                    Text("Vehículos por hora", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    val byHour = today.groupingBy { Time.local(it.createdAt).hour }.eachCount()
                    // De 8 a. m. a 6 p. m. (o las horas con vehículos), como mucho 14 barras.
                    val loD = byHour.keys.minOrNull() ?: 8; val hiD = byHour.keys.maxOrNull() ?: 18
                    var lo = minOf(loD, 8); var hi = maxOf(hiD, 18)
                    while (hi - lo > 13 && hi > hiD) hi--
                    while (hi - lo > 13 && lo < loD) lo++
                    val hours = lo..hi
                    val max = (byHour.values.maxOrNull() ?: 0).coerceAtLeast(1)
                    val nowHour = Time.local(now).hour
                    Row(Modifier.fillMaxWidth().height(130.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                        hours.forEach { h ->
                            val n = byHour[h] ?: 0
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                                if (n > 0) Text(n.toString(), fontSize = 10.sp, color = ex.muted)
                                Box(Modifier.fillMaxWidth().height((80f * n / max).coerceAtLeast(4f).dp).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                    .background(if (h == nowHour) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer))
                                Text(((h + 11) % 12 + 1).toString(), fontSize = 10.sp, color = ex.muted)
                            }
                        }
                    }
                    val washers = Therapists.parse(s.washers)
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Lavadores", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (app.allows(Screen.WashSetup)) Text("Cambiar", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.WashSetup) }.padding(4.dp))
                    }
                    if (washers.isEmpty()) Text("Agrega los lavadores para saber cuántos lava cada uno.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(vertical = 6.dp))
                    washers.forEach { w ->
                        val mine = today.filter { it.washer == w.name }
                        val doing = board.firstOrNull { it.washer == w.name && (it.status == WashStatus.WASHING || it.status == WashStatus.DETAIL) }
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                Text(initials(w.name), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(w.name + (doing?.bay?.takeIf { it > 0 }?.let { " · Bahía $it" } ?: ""), modifier = Modifier.weight(1f), maxLines = 1)
                            Text("${mine.count { it.status == WashStatus.READY || it.status == WashStatus.DELIVERED }} hoy · " +
                                (doing?.let { "${WashStatus.label(it.status).lowercase()} ${Washes.turn(it.number)}" } ?: "libre"), fontSize = 12.sp, color = ex.muted)
                        }
                    }
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { now1(Modifier.weight(1.2f)); right(Modifier.weight(1f)) }
            else { now1(Modifier.fillMaxWidth()); right(Modifier.fillMaxWidth()) }
        }
    }
}

// ============================================================================
// Turnos (tablero por etapas)
// ============================================================================

@Composable
fun WashBoardScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val now = rememberNow()
    val board = rememberBoard(app, now)
    val (waits, _) = remember(board, now, s.washBays) { waitsOf(board, s.washBays, now) }
    var starting by remember { mutableStateOf<WashTicket?>(null) }
    starting?.let { StartWashDialog(app, it, board) { starting = null } }
    val stages = listOf(WashStatus.QUEUE, WashStatus.WASHING, WashStatus.DETAIL, WashStatus.READY)
    val open = board.filter { it.status in WashStatus.open }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Turnos", subtitle = "Hoy · ${Time.weekday(now).lowercase()} ${Time.longDate(now)}") {
            OutlinedButton(onClick = { app.washScanOpen = true }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Rounded.QrCodeScanner, "Escanear ticket", Modifier.size(18.dp))
            }
            Button(onClick = { app.open(Screen.WashTicketForm()) }, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Nuevo turno")
            }
        }
        if (open.isEmpty()) {
            EmptyState(Icons.Rounded.LocalCarWash, "No hay vehículos en el lavadero", "Cuando llegue uno, toca “Nuevo turno”: se imprime su ticket con el número y el código.") {
                Button(onClick = { app.open(Screen.WashTicketForm()) }) { Text("Nuevo turno") }
            }
            return@Column
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val card: @Composable (WashTicket) -> Unit = { t -> WashCard(app, t, waits[t.id], now, onAdvance = { advance(app, scope, t) { x -> starting = x } }) }
            if (maxWidth >= 900.dp) {
                Row(Modifier.fillMaxSize().padding(horizontal = 14.dp).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    stages.forEach { st ->
                        val list = open.filter { it.status == st }.sortedBy { it.createdAt }
                        val (fg, _) = stageColors(st)
                        Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp)) {
                            Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(fg))
                                Spacer(Modifier.width(8.dp))
                                Text(WashStatus.label(st), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                                val extra = if (st == WashStatus.QUEUE && list.isNotEmpty()) " · espera ~${waits.values.maxOrNull() ?: 0} min" else ""
                                Text("${list.size}$extra", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp, vertical = 2.dp))
                            }
                            TouchLazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp)) {
                                items(list, key = { it.id }) { card(it) }
                            }
                        }
                    }
                }
            } else {
                var tab by remember { mutableStateOf(WashStatus.QUEUE) }
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        stages.forEach { st ->
                            FlatFilterChip(selected = tab == st, onClick = { tab = st }, label = { Text("${when (st) { WashStatus.QUEUE -> "En cola"; WashStatus.WASHING -> "Lavando"; WashStatus.DETAIL -> "Detalles"; else -> "Listos" }} · ${open.count { it.status == st }}") })
                        }
                    }
                    val list = open.filter { it.status == tab }.sortedBy { it.createdAt }
                    if (list.isEmpty()) Text("Nada en “${WashStatus.label(tab)}”.", color = ex.muted, modifier = Modifier.padding(24.dp))
                    TouchLazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(14.dp)) {
                        items(list, key = { it.id }) { card(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun WashCard(app: AppState, t: WashTicket, wait: Int?, now: Long, onAdvance: () -> Unit) {
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val (fg, bg) = stageColors(t.status)
    val ready = t.status == WashStatus.READY
    AppCard(Modifier.fillMaxWidth(), onClick = { app.open(Screen.WashTicketDetail(t.id)) }, color = if (ready) bg else MaterialTheme.colorScheme.surface,
        padding = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Washes.turn(t.number), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (ready) ex.ok else MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            PlateTag(t.plate)
            Spacer(Modifier.weight(1f))
            Icon(vehicleIcon(t.vehicleType), VehicleType.of(t.vehicleType).label, tint = fg, modifier = Modifier.size(26.dp))
        }
        val line = vehicleLine(t)
        if (line.isNotBlank()) Text(line, fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (t.memberId != null && !ready) Text("Membresía ✓", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.ok, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(6.dp))
        ServicePills(WashItems.parse(t.items))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (t.status) {
                WashStatus.QUEUE -> {
                    Text(
                        if (t.reservation.isNotBlank()) "Reservado" else listOf(t.clientName.substringBefore(' '), t.phone).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (wait != null) Text("~$wait min", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ex.warn)
                }
                WashStatus.WASHING, WashStatus.DETAIL -> {
                    Text(listOf(t.washer, t.bay.takeIf { it > 0 }?.let { "Bahía $it" } ?: "").filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 13.sp, color = ex.muted, maxLines = 1, modifier = Modifier.weight(1f))
                    val since = t.startedAt?.let { ((now - it) / 60_000).toInt() } ?: 0
                    Text(if (t.minutes > 0) "$since / ${t.minutes} min" else "$since min", fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        color = if (t.minutes in 1 until since) ex.danger else ex.warn)
                }
                WashStatus.READY -> {
                    if (t.needsCharge()) Text(Money.format(t.total, sym), fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    else Row(Modifier.weight(1f)) { Pill(if (t.saleId != null) "Pagado" else if (t.memberId != null) "Membresía ✓" else "Sin cobro", Color.White, ex.ok) }
                }
            }
            Spacer(Modifier.width(6.dp))
            if (!ready) FilledTonalIconButton(onClick = onAdvance, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, nextLabel(t.status), Modifier.size(18.dp))
            }
        }
        if (ready) {
            Spacer(Modifier.height(8.dp))
            if (t.needsCharge()) Button(onClick = { app.chargeWash(t) }, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta)) { Text("Cobrar y entregar", fontWeight = FontWeight.Bold) }
            else OutlinedButton(onClick = onAdvance, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) { Text("Entregar", fontWeight = FontWeight.Bold) }
        }
    }
}

// ============================================================================
// Nuevo turno / editar turno
// ============================================================================

@Composable
fun WashTicketFormScreen(id: Long?, plateArg: String) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val now = rememberNow()
    val board = rememberBoard(app, now)
    val products by app.repo.products.collectAsState()
    val clients by app.repo.clients.collectAsState()
    val services = remember(products) { app.repo.washServices(products) }

    var loaded by remember { mutableStateOf(id == null) }
    var original by remember { mutableStateOf<WashTicket?>(null) }
    var plate by remember { mutableStateOf(Washes.plate(plateArg)) }
    var type by remember { mutableStateOf(VehicleType.CARRO) }
    var color by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var client by remember { mutableStateOf<Client?>(null) }
    var clientName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<Long>() }
    val extras = remember { mutableStateListOf<WashItem>() }
    var pickClient by remember { mutableStateOf(false) }
    var pickProduct by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<WashTicket>>(emptyList()) }
    var autoFilled by remember { mutableStateOf(false) }
    var useReward by remember { mutableStateOf(true) }
    var member by remember { mutableStateOf<com.vitrinapos.db.WashMember?>(null) }
    var useMember by remember { mutableStateOf(true) }

    LaunchedEffect(id) {
        if (id == null) return@LaunchedEffect
        val t = app.repo.washById(id) ?: return@LaunchedEffect app.back().let { }
        original = t
        plate = t.plate; type = VehicleType.of(t.vehicleType); color = t.color; model = t.model
        clientName = t.clientName; phone = t.phone; note = t.note
        client = t.clientId?.let { app.repo.clientById(it) }
        val items = WashItems.parse(t.items)
        val serviceIds = app.repo.washServices().map { it.id }.toSet()
        items.forEach { i -> if (i.productId != null && i.productId in serviceIds) chosen += i.productId!! else extras += i }
        autoFilled = true
        loaded = true
    }
    // Al escribir la placa: si ya vino antes, se llenan solos el vehículo y el cliente.
    LaunchedEffect(plate) {
        delay(300)
        history = runCatching { app.repo.plateHistory(plate, 500) }.getOrDefault(emptyList())
        member = if (id == null) runCatching { app.repo.washMemberForPlate(plate) }.getOrNull() else null
        val last = history.firstOrNull()
        if (last != null && !autoFilled && id == null) {
            autoFilled = true
            type = VehicleType.of(last.vehicleType)
            if (color.isBlank()) color = last.color
            if (model.isBlank()) model = last.model
            if (clientName.isBlank()) clientName = last.clientName
            if (phone.isBlank()) phone = last.phone
            if (client == null) client = last.clientId?.let { app.repo.clientById(it) }
            // Lo que se hizo la última vez queda marcado (se puede cambiar).
            if (chosen.isEmpty()) {
                val ids = app.repo.washServices().map { it.id }.toSet()
                WashItems.parse(last.items).mapNotNull { it.productId }.filter { it in ids }.forEach { chosen += it }
            }
        }
    }

    fun priceOf(p: Product) = WashPrices.parse(p.washPrices)?.priceFor(type, p.price) ?: p.price
    fun minutesOf(p: Product) = WashPrices.parse(p.washPrices)?.minutes ?: 0
    val items = services.filter { it.id in chosen }.map { WashItem(it.id, it.name, priceOf(it), minutesOf(it)) } + extras
    // Membresía: si la placa es de un socio al día, los servicios que cubre su plan salen incluidos.
    val memberPlan = member?.let { m -> products.firstOrNull { it.id == m.productId }?.let { com.vitrinapos.data.WashPlan.parse(it.washPlan) } }
    val memberProblem: String? = member?.let { m ->
        when {
            memberPlan == null -> "El plan ya no existe"
            m.paidUntil < now -> "venció el ${Time.date(m.paidUntil)}"
            !memberPlan.covers(type) -> "su plan no cubre ${type.label.lowercase()}"
            m.washes > 0 && m.used >= m.washes -> "ya usó sus ${m.washes} lavados"
            else -> null
        }
    }
    val memberOn = member != null && memberProblem == null && useMember
    val coveredIds = if (memberOn) memberPlan!!.services.toSet() else emptySet()
    // Sellos: si a esta placa le toca el lavado gratis, se descuenta el servicio de lavado más caro (hasta el tope).
    val rewardDue = id == null && !memberOn && plate.length >= 3 && Washes.rewardDue(history.filter { it.plate == plate }, s.washStampsEvery)
    val rewardOff = if (rewardDue && useReward) items.filter { it.productId != null && services.any { p -> p.id == it.productId } }.maxOfOrNull { it.price }
        ?.let { if (s.washStampCap > 0) minOf(it, s.washStampCap) else it } ?: 0L else 0L
    val memberOff = items.filter { it.productId != null && it.productId in coveredIds }.sumOf { Math.round(it.price * it.qty) }
    val total = items.sumOf { Math.round(it.price * it.qty) } - rewardOff - memberOff
    val (_, wait) = remember(board, now, s.washBays) { waitsOf(board, s.washBays, now) }
    val ahead = board.count { it.status == WashStatus.QUEUE && it.id != id }
    val turnLabel = original?.let { Washes.turn(it.number) } ?: Washes.turn((board.filter { it.day == Washes.day(now) }.maxOfOrNull { it.number } ?: 0) + 1)
    TrackUnsaved(loaded && (plate.isNotBlank() || chosen.isNotEmpty() || extras.isNotEmpty()) && !busy && id == null)

    fun save(print: Boolean) {
        if (busy) return
        if (items.isEmpty()) { app.toast("Elige al menos un servicio"); return }
        busy = true
        scope.launch {
            val o = original
            runCatching {
                app.repo.saveWashTicket(id, plate, type, color, model, client, clientName, phone, items, note,
                    bay = o?.bay?.toInt() ?: 0, washer = o?.washer ?: "", reservation = o?.reservation ?: "", reward = rewardDue && useReward && rewardOff > 0,
                    memberId = if (memberOn && memberOff > 0) member?.id else null)
            }.onSuccess { newId ->
                app.unsaved = null
                val t = app.repo.washById(newId)
                if (print && t != null) app.print(Ticket.forWash(app.settingsNow, t, ahead, wait, app.repo.thisBranch, app.washLiveLink(t.code),
                    stampLine(app, runCatching { app.repo.plateHistory(t.plate, 500) }.getOrDefault(emptyList()))))
                app.toast(if (id == null) "Turno ${t?.let { Washes.turn(it.number) } ?: ""} creado" else "Cambios guardados")
                app.back()
            }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }

    if (pickClient) ClientPickerDialog(clients, onPick = { c -> client = c; if (c != null) { clientName = c.name; if (c.phone.isNotBlank()) phone = c.phone }; pickClient = false },
        onNew = { pickClient = false; app.open(Screen.ClientForm(null)) }, onDismiss = { pickClient = false })
    if (pickProduct) ProductPickerDialog(products.filter { it.active == 1L && it.washPrices.isBlank() && it.sessions == 0L }, onPick = { p ->
        val i = extras.indexOfFirst { it.productId == p.id }
        if (i >= 0) extras[i] = extras[i].copy(qty = extras[i].qty + 1) else extras += WashItem(p.id, p.name, p.price, 0)
        pickProduct = false
    }, onDismiss = { pickProduct = false }, title = "Agregar producto o servicio")

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (id == null) "Nuevo turno" else "Editar turno", onBack = { app.back() }) {
            Text(turnLabel, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp))
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp)
                .widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Text("Placa", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                Spacer(Modifier.height(6.dp))
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { if (id == null && plateArg.isBlank()) runCatching { focus.requestFocus() } }
                OutlinedTextField(
                    value = plate, onValueChange = { plate = Washes.plate(it); if (it.isBlank()) autoFilled = false },
                    singleLine = true, placeholder = { Text("A123456", fontFamily = FontFamily.Monospace, fontSize = 26.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 28.sp, textAlign = TextAlign.Center, letterSpacing = 4.sp, color = Color(0xFF111111)),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color(0xFFFFF8E1), unfocusedContainerColor = Color(0xFFFFF8E1),
                        focusedBorderColor = Color(0xFF222222), unfocusedBorderColor = Color(0xFF222222)),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                val last = history.firstOrNull { it.id != id }
                if (last != null) {
                    val visits = history.count { it.id != id && it.status != WashStatus.CANCELLED }
                    Text("✓ Ya vino $visits ${if (visits == 1) "vez" else "veces"}" +
                        listOf(last.model, last.color.lowercase()).filter { it.isNotBlank() }.joinToString(" ").let { if (it.isBlank()) "" else " · $it" } +
                        (if (last.clientName.isNotBlank()) " · cliente: ${last.clientName}" else "") + " · última vez ${Time.relativeDay(last.createdAt).lowercase()}",
                        color = ex.ok, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                } else if (plate.length >= 3) Text("Vehículo nuevo", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                member?.let { m ->
                    val good = memberProblem == null
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (good) Color(0xFF127A4F) else ex.warnSoft).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("💳", fontSize = 22.sp); Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${m.planName} · ${m.clientName}", fontWeight = FontWeight.Bold, color = if (good) Color.White else ex.warn)
                            Text(if (good) (if (m.washes > 0) "Quedan ${m.washes - m.used} de ${m.washes} lavados${if (m.monthly == 1L) " este mes" else ""}" else "Lavados ilimitados") +
                                " · ${if (m.monthly == 1L) "renueva" else "vence"} el ${Time.shortDate(m.paidUntil)}"
                                else "La membresía $memberProblem: este turno se cobra normal", fontSize = 12.sp, color = if (good) Color.White.copy(alpha = 0.9f) else ex.warn)
                        }
                        if (good) Switch(checked = useMember, onCheckedChange = { useMember = it })
                    }
                }
                if (s.washStampsEvery > 0 && plate.length >= 3 && id == null && !memberOn) {
                    val mine = history.filter { it.plate == plate }
                    if (rewardDue) Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).background(ex.cta.copy(alpha = 0.12f)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("🎁", fontSize = 22.sp); Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("¡Le toca su lavado gratis!", fontWeight = FontWeight.Bold, color = ex.cta)
                            Text("Completó ${s.washStampsEvery - 1} sellos" + (if (s.washStampCap > 0) " · cubre hasta ${Money.format(s.washStampCap, sym)}" else ""), fontSize = 12.sp)
                        }
                        Switch(checked = useReward, onCheckedChange = { useReward = it })
                    } else Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Sellos: ", fontSize = 13.sp, color = ex.muted)
                        StampDots(Washes.stamps(mine, s.washStampsEvery), s.washStampsEvery)
                    }
                }
            }
            AppCard {
                Text("Tipo de vehículo (el precio cambia solo)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VehicleType.entries.forEach { v ->
                        val on = type == v
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else ex.line, RoundedCornerShape(14.dp))
                                .clickable { type = v }.padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(vehicleIcon(v.name), null, tint = if (on) MaterialTheme.colorScheme.primary else ex.muted, modifier = Modifier.size(26.dp))
                            Text(v.label, fontSize = 12.sp, maxLines = 1, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Color", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Washes.colors.forEach { (name, argb) ->
                        val on = color.equals(name, ignoreCase = true)
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else ex.line, CircleShape)
                                .padding(if (on) 4.dp else 0.dp).clip(CircleShape).background(Color(argb)).clickable { color = if (on) "" else name },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextInput(model, { model = it }, "Marca y modelo", Modifier.weight(1.4f), placeholder = "Toyota RAV4")
                    TextInput(color, { color = it }, "Color", Modifier.weight(1f))
                }
            }
            AppCard {
                Text("Servicios", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
                if (services.isEmpty()) {
                    Text("Aún no tienes servicios de lavado con precio por tamaño.", modifier = Modifier.padding(vertical = 8.dp))
                    OutlinedButton(onClick = { scope.launch { runCatching { app.repo.seedWashServices() }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                        shape = RoundedCornerShape(12.dp)) { Text("Agregar los servicios de siempre") }
                }
                services.forEach { p ->
                    val on = p.id in chosen
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { if (on) chosen -= p.id else chosen += p.id }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = on, onCheckedChange = { if (it) chosen += p.id else chosen -= p.id })
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontSize = 16.sp)
                            minutesOf(p).takeIf { it > 0 }?.let { Text("$it min", fontSize = 12.sp, color = ex.muted) }
                        }
                        if (p.id in coveredIds) Pill("Incluido", ex.ok, ex.okSoft) else Text(Money.format(priceOf(p), sym), fontWeight = FontWeight.Bold)
                    }
                }
                extras.toList().forEachIndexed { i, x ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { extras.removeAt(i) }) { Icon(Icons.Rounded.Delete, "Quitar", tint = ex.danger) }
                        Text((if (x.qty != 1.0) "${x.qty.fmtQty()} × " else "") + x.name, modifier = Modifier.weight(1f))
                        Text(Money.format(Math.round(x.price * x.qty), sym), fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = { pickProduct = true }) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar producto (ambientador, cera…)")
                }
            }
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Cliente (opcional)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ex.muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { pickClient = true }) { Text(if (client == null) "Elegir de la lista" else "Cambiar") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextInput(clientName, { clientName = it; if (client != null && it != client?.name) client = null }, "Nombre", Modifier.weight(1f))
                    TextInput(phone, { phone = it }, "Teléfono (WhatsApp)", Modifier.weight(1f), keyboard = KeyboardType.Phone)
                }
                Spacer(Modifier.height(8.dp))
                TextInput(note, { note = it }, "Nota (rayones, objetos de valor…)", singleLine = false, minLines = 1)
            }
        }
        Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val narrow = maxWidth < 560.dp
                val sum: @Composable (Modifier) -> Unit = { m ->
                    Column(m) {
                        if (id == null) Text(if (ahead == 0) "Es el siguiente" else "Espera aprox. $wait min · $ahead delante", fontSize = 12.sp, color = ex.muted, maxLines = 1)
                        if (memberOff > 0) Text("Cubierto por ${member?.planName}: ${Money.format(memberOff, sym)}", fontSize = 12.sp, color = ex.ok, maxLines = 1)
                    Text(Money.format(total, sym) + (if (rewardOff > 0) "  🎁" else ""), fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                val buttons: @Composable RowScope.() -> Unit = {
                    if (id == null) {
                        OutlinedButton(onClick = { save(false) }, enabled = !busy && items.isNotEmpty(), shape = RoundedCornerShape(12.dp),
                            modifier = if (narrow) Modifier.weight(1f) else Modifier) { Text("Solo crear", maxLines = 1) }
                        Button(onClick = { save(true) }, enabled = !busy && items.isNotEmpty(), shape = RoundedCornerShape(12.dp),
                            modifier = if (narrow) Modifier.weight(1.4f) else Modifier) { Text("Crear e imprimir", maxLines = 1) }
                    } else Button(onClick = { save(false) }, enabled = !busy && items.isNotEmpty(), shape = RoundedCornerShape(12.dp),
                        modifier = if (narrow) Modifier.weight(1f) else Modifier) { Text("Guardar cambios") }
                }
                if (narrow) Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sum(Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
                } else Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sum(Modifier.weight(1f))
                    buttons()
                }
            }
        }
    }
}

// ============================================================================
// Detalle del turno (lo que se ve al escanear el ticket)
// ============================================================================

@Composable
fun WashTicketDetailScreen(id: Long) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val now = rememberNow()
    val board = rememberBoard(app, now)
    var t by remember { mutableStateOf<WashTicket?>(null) }
    var missing by remember { mutableStateOf(false) }
    LaunchedEffect(id, board) { t = app.repo.washById(id); missing = t == null }
    var starting by remember { mutableStateOf<WashTicket?>(null) }
    var cancel by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var tipOpen by remember { mutableStateOf(false) }
    starting?.let { StartWashDialog(app, it, board) { starting = null } }

    val x = t
    if (x == null) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Turno", onBack = { app.back() })
            if (missing) EmptyState(Icons.Rounded.LocalCarWash, "Ese turno no existe", "Puede ser de otra sucursal o haberse borrado.")
        }
        return
    }
    if (cancel) ConfirmDialog("Cancelar el turno ${Washes.turn(x.number)}", "El vehículo sale de la lista de turnos. No se puede deshacer.", "Cancelar turno",
        onConfirm = { cancel = false; scope.launch { runCatching { app.repo.setWashStatus(x.id, WashStatus.CANCELLED) }.onFailure { app.toast(it.message ?: "No se pudo") } } },
        onDismiss = { cancel = false }, destructive = true)
    if (tipOpen) {
        var tip by remember { mutableStateOf<Long?>(x.tip.takeIf { it > 0 }) }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { tipOpen = false },
            title = { Text("Propina para ${x.washer}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Se suma a lo que se le paga a ${x.washer} en “Lavadores y pagos”.", fontSize = 13.sp, color = ex.muted)
                    MoneyInput(tip, { tip = it }, "Propina")
                }
            },
            confirmButton = {
                com.vitrinapos.ui.components.EnterButton(onClick = {
                    tipOpen = false
                    scope.launch { runCatching { app.repo.setWashTip(x.id, tip ?: 0) }.onSuccess { app.toast("Propina anotada") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { tipOpen = false }) { Text("Cancelar") } },
        )
    }
    val (waits, _) = remember(board, now, s.washBays) { waitsOf(board, s.washBays, now) }
    val items = WashItems.parse(x.items)
    val isOpen = x.status in WashStatus.open

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Turno ${Washes.turn(x.number)}", subtitle = WashStatus.label(x.status), onBack = { app.back() }) {
            IconButton(onClick = {
                val ahead = board.count { it.status == WashStatus.QUEUE && it.createdAt < x.createdAt }
                app.print(Ticket.forWash(app.settingsNow, x, ahead, waits[x.id] ?: 0, app.repo.thisBranch, app.washLiveLink(x.code)))
            }) { Icon(Icons.Rounded.Print, "Reimprimir ticket") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Más opciones") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (isOpen) DropdownMenuItem(text = { Text("Editar el turno") }, leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; app.open(Screen.WashTicketForm(x.id)) })
                    val prev = WashStatus.flow.getOrNull(WashStatus.flow.indexOf(x.status) - 1)
                    if (isOpen && prev != null) DropdownMenuItem(text = { Text("Volver a “${WashStatus.label(prev)}”") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Undo, null) },
                        onClick = { menu = false; scope.launch { runCatching { app.repo.setWashStatus(x.id, prev) }.onFailure { app.toast(it.message ?: "No se pudo") } } })
                    if (isOpen && x.saleId == null) DropdownMenuItem(text = { Text("Cancelar el turno", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.Close, null, tint = MaterialTheme.colorScheme.error) }, onClick = { menu = false; cancel = true })
                    x.saleId?.let { sid -> DropdownMenuItem(text = { Text("Ver la venta") }, leadingIcon = { Icon(Icons.Rounded.ReceiptLong, null) },
                        onClick = { menu = false; app.open(Screen.SaleDetail(sid)) }) }
                }
            }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 16.dp)
                .widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Cabecera de color con el número y las etapas.
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF0B63B5), Color(0xFF0E8FC0)))).padding(18.dp),
            ) {
                Text("Llegó ${Time.relativeDay(x.createdAt).lowercase()} · ${Time.time(x.createdAt)}", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Washes.turn(x.number), color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = x.plate.isNotBlank()) { app.open(Screen.WashVehicle(x.plate)) }) { PlateTag(x.plate, big = true) }
                    Spacer(Modifier.weight(1f))
                    Icon(vehicleIcon(x.vehicleType), null, tint = Color.White, modifier = Modifier.size(40.dp))
                }
                Spacer(Modifier.height(10.dp))
                val stages = listOf(WashStatus.QUEUE, WashStatus.WASHING, WashStatus.DETAIL, WashStatus.READY)
                val at = if (x.status == WashStatus.DELIVERED) 4 else stages.indexOf(x.status)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    stages.forEachIndexed { i, st ->
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(if (i <= at) Color.White else Color.White.copy(alpha = 0.3f)))
                            Spacer(Modifier.height(4.dp))
                            Text(if (st == WashStatus.DETAIL) "Detalles" else if (st == WashStatus.READY) "Listo" else WashStatus.label(st), color = Color.White,
                                fontSize = 12.sp, fontWeight = if (i == at) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                        }
                    }
                }
                if (x.status == WashStatus.CANCELLED) Text("CANCELADO", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val box: @Composable (String, String) -> Unit = { label, value ->
                    AppCard(Modifier.weight(1f)) {
                        Text(label, fontSize = 13.sp, color = ex.muted)
                        Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                when (x.status) {
                    WashStatus.QUEUE -> {
                        box("Delante", board.count { it.status == WashStatus.QUEUE && it.createdAt < x.createdAt }.toString())
                        box("Espera aprox.", "${waits[x.id] ?: 0} min")
                    }
                    WashStatus.WASHING, WashStatus.DETAIL -> {
                        box("Lo está lavando", listOf(x.washer.ifBlank { "—" }, x.bay.takeIf { it > 0 }?.let { "Bahía $it" } ?: "").filter { it.isNotBlank() }.joinToString(" · "))
                        box("Falta aprox.", "${Washes.remaining(x.minutes, x.startedAt, now)} min")
                    }
                    WashStatus.READY -> {
                        box("Listo desde", x.readyAt?.let { Time.time(it) } ?: "—")
                        box("Total", Money.format(x.total, sym))
                    }
                    else -> {
                        box(if (x.status == WashStatus.DELIVERED) "Entregado" else "Cancelado", (x.deliveredAt ?: x.updatedAt).let { Time.dateTime(it) })
                        box("Total", Money.format(x.total, sym))
                    }
                }
            }
            AppCard {
                val who = listOf(listOf(x.model, x.color.lowercase()).filter { it.isNotBlank() }.joinToString(" "), x.clientName, x.phone).filter { it.isNotBlank() }
                Text(who.joinToString(" · ").ifBlank { VehicleType.of(x.vehicleType).label }, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                ServicePills(items)
                Spacer(Modifier.height(8.dp))
                items.forEach { i ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text((if (i.qty != 1.0) "${i.qty.fmtQty()} × " else "") + i.name, modifier = Modifier.weight(1f), color = ex.muted)
                        Text(Money.format(Math.round(i.price * i.qty), sym))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Total", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (x.saleId != null) { Pill("Pagado", ex.ok, ex.okSoft); Spacer(Modifier.width(8.dp)) }
                    Text(Money.format(x.total, sym), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
                if (x.note.isNotBlank()) Text("Nota: ${x.note}", fontSize = 13.sp, color = ex.warn, modifier = Modifier.padding(top = 8.dp))
                Text("Ticket ${x.code}" + (if (x.userName.isNotBlank()) " · lo recibió ${x.userName}" else ""), fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
            }
            WashPhotos(app, x)
            // Acciones
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                val next = WashStatus.next(x.status)
                if (isOpen && next != null && !(next == WashStatus.DELIVERED && x.needsCharge())) OutlinedButton(
                    onClick = { advance(app, scope, x) { starting = it } }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp),
                ) { Text(nextLabel(x.status), fontWeight = FontWeight.Bold) }
                val number = whatsappNumber(x.phone, s.whatsappCountry)
                if (isOpen && number != null) OutlinedButton(onClick = { sendWashWhatsApp(app, x) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp)) {
                    Text(if (x.status == WashStatus.READY) "Avisar por WhatsApp" else "Escribir por WhatsApp", fontWeight = FontWeight.Bold)
                }
                if (x.washer.isNotBlank() && x.status != WashStatus.CANCELLED && x.status != WashStatus.QUEUE) OutlinedButton(onClick = { tipOpen = true },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp)) {
                    Text(if (x.tip > 0) "Propina: ${Money.format(x.tip, sym)}" else "Propina", fontWeight = FontWeight.Bold)
                }
                if (isOpen && x.needsCharge()) Button(onClick = { app.chargeWash(x) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta)) {
                    Text("Cobrar ${Money.format(x.total, sym)}", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ============================================================================
// Servicios y precios por tamaño
// ============================================================================

@Composable
fun WashServicesScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val services = remember(products) { app.repo.washServices(products) }
    var editing by remember { mutableStateOf<Product?>(null) }
    var creating by remember { mutableStateOf(false) }
    if (editing != null || creating) WashServiceDialog(app, editing) { editing = null; creating = false }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Servicios y precios", subtitle = "El precio cambia según el tamaño del vehículo", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            Button(onClick = { creating = true }, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Nuevo servicio")
            }
        }
        if (services.isEmpty()) {
            EmptyState(Icons.Rounded.LocalCarWash, "Aún no hay servicios de lavado", "Empieza con los de siempre (lavado básico, completo, encerado, motor y aspirado) y cambia los precios a tu gusto.") {
                Button(onClick = { scope.launch { runCatching { app.repo.seedWashServices() }.onSuccess { app.toast("Servicios agregados") }.onFailure { app.toast(it.message ?: "No se pudo") } } }) {
                    Text("Agregar los servicios de siempre")
                }
            }
            return@Column
        }
        TouchLazyColumn(Modifier.weight(1f).widthIn(max = 900.dp).align(Alignment.CenterHorizontally), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(services, key = { it.id }) { p ->
                val w = WashPrices.parse(p.washPrices) ?: WashPrices()
                AppCard(Modifier.fillMaxWidth(), onClick = { editing = p }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        if (w.minutes > 0) Text("${w.minutes} min", fontSize = 13.sp, color = ex.muted)
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        VehicleType.entries.forEach { v ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(vehicleIcon(v.name), v.label, tint = ex.muted, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(Money.format(w.priceFor(v, p.price), s.currencySymbol), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            item {
                Text("Los productos que se venden con el lavado (ambientador, cera…) se agregan en el turno con “Agregar producto”.",
                    fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(4.dp))
            }
        }
    }
}

@Composable
private fun WashServiceDialog(app: AppState, p: Product?, onDone: () -> Unit) {
    val scope = rememberSafeScope()
    val w = p?.let { WashPrices.parse(it.washPrices) } ?: WashPrices()
    var name by remember { mutableStateOf(p?.name ?: "") }
    var minutes by remember { mutableStateOf(w.minutes.takeIf { it > 0 }?.toString() ?: "") }
    val prices = remember { mutableStateMapOf<VehicleType, Long?>().apply { VehicleType.entries.forEach { v -> put(v, p?.let { w.priceFor(v, it.price) }) } } }
    var busy by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val ok = name.isNotBlank() && (prices[VehicleType.CARRO] ?: 0) > 0
    // Insumos que gasta en cada lavado (se descuentan de las existencias al terminar el lavado).
    val supplies = remember { mutableStateListOf<com.vitrinapos.data.WashSupply>().apply { addAll(w.supplies) } }
    val supplyQty = remember { mutableStateMapOf<Long, String>().apply { w.supplies.forEach { put(it.productId, it.qty.fmtQty()) } } }
    var pickSupply by remember { mutableStateOf(false) }
    val allProducts by app.repo.products.collectAsState()
    if (pickSupply) ProductPickerDialog(allProducts.filter { it.active == 1L && it.isService == 0L && it.id !in supplies.map { s -> s.productId } }, onPick = { pr ->
        supplies += com.vitrinapos.data.WashSupply(pr.id, 1.0); supplyQty[pr.id] = "1"; pickSupply = false
    }, onDismiss = { pickSupply = false }, title = "Insumo que gasta")
    if (delete && p != null) ConfirmDialog("Quitar “${p.name}”", "Ya no saldrá al crear turnos. Las ventas de antes no cambian.", "Quitar",
        onConfirm = { delete = false; scope.launch { runCatching { app.repo.deleteProduct(p.id) }.onSuccess { onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } } },
        onDismiss = { delete = false }, destructive = true)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (p == null) "Nuevo servicio" else "Editar servicio") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(name, { name = it }, "Nombre del servicio")
                TextInput(minutes, { minutes = it.filter(Char::isDigit).take(3) }, "Minutos que tarda", keyboard = KeyboardType.Number)
                Text("Precio por tamaño (deja en blanco el que no aplica: usa el de carro)", fontSize = 13.sp, color = AppTheme.extra.muted)
                VehicleType.entries.forEach { v ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(vehicleIcon(v.name), null, tint = AppTheme.extra.muted, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        MoneyInput(prices[v], { prices[v] = it }, v.label, Modifier.weight(1f))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("Insumos por lavado (opcional)", fontWeight = FontWeight.SemiBold)
                Text("Se descuentan solos de las existencias al terminar cada lavado.", fontSize = 12.sp, color = AppTheme.extra.muted)
                supplies.toList().forEach { sup ->
                    val pr = allProducts.firstOrNull { it.id == sup.productId }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pr?.name ?: "Producto borrado", modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        OutlinedTextField(supplyQty[sup.productId] ?: "", { t -> supplyQty[sup.productId] = t.filter { c -> c.isDigit() || c == '.' }.take(8) },
                            singleLine = true, modifier = Modifier.width(96.dp), suffix = { Text(pr?.unit ?: "", fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        IconButton(onClick = { supplies.remove(sup) }) { Icon(Icons.Rounded.Delete, "Quitar", tint = AppTheme.extra.danger) }
                    }
                }
                TextButton(onClick = { pickSupply = true }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar insumo") }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = ok && !busy, onClick = {
                busy = true
                val base = prices[VehicleType.CARRO] ?: 0
                val map = prices.mapNotNull { (k, v) -> v?.takeIf { it > 0 }?.let { k.name to it } }.toMap()
                val wp = WashPrices(map, minutes.toIntOrNull() ?: 0, supplies.mapNotNull { sup ->
                    supplyQty[sup.productId]?.toDoubleOrNull()?.takeIf { it > 0 }?.let { com.vitrinapos.data.WashSupply(sup.productId, it) } })
                scope.launch {
                    runCatching {
                        app.repo.saveProduct(ProductDraft(
                            id = p?.id, name = name.trim(), code = p?.code ?: "", categoryId = p?.categoryId, supplierId = p?.supplierId,
                            cost = p?.cost ?: 0, price = base, initialStock = 0.0, minStock = 0.0, unit = p?.unit ?: "servicio",
                            taxable = p?.let { it.taxable == 1L } ?: true, trackStock = false, imagePath = p?.imagePath, description = p?.description ?: "",
                            isService = true, washPrices = wp,
                        ))
                    }.onSuccess { onDone() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                }
            }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (p != null) TextButton(onClick = { delete = true }) { Text("Quitar", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDone) { Text("Cancelar") }
            }
        },
    )
}

// ============================================================================
// Bahías y lavadores
// ============================================================================

@Composable
fun WashSetupScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val services = remember(products) { app.repo.washServices(products) }
    var bays by remember { mutableStateOf(s.washBays) }
    var stampsEvery by remember { mutableStateOf(s.washStampsEvery) }
    var stampCap by remember { mutableStateOf(s.washStampCap) }
    val washers = remember { mutableStateListOf<Therapist>().apply { addAll(Therapists.parse(s.washers).ifEmpty { listOf(Therapist("", 0)) }) } }
    var busy by remember { mutableStateOf(false) }
    val dirty = bays != s.washBays || Therapists.format(washers) != s.washers || !s.washSetupDone || stampsEvery != s.washStampsEvery || stampCap != s.washStampCap
    TrackUnsaved(dirty && !busy)

    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                if (services.isEmpty()) app.repo.seedWashServices()
                app.repo.updateSettings { it.copy(washBays = bays.coerceIn(1, 30), washers = Therapists.format(washers), washSetupDone = true,
                    washStampsEvery = stampsEvery, washStampCap = stampCap) }
            }.onSuccess { app.unsaved = null; app.toast("Listo: tu lavadero está preparado"); if (app.stack.isNotEmpty()) app.back() else app.selectTab(Screen.WashHome) }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Bahías y lavadores", subtitle = "Prepara tu lavadero", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp)
                .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Text("Bahías", fontWeight = FontWeight.Bold)
                Text("Cuántos vehículos se pueden lavar a la vez. Con esto se calcula la espera.", fontSize = 13.sp, color = ex.muted)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = { bays = (bays - 1).coerceAtLeast(1) }) { Icon(Icons.Rounded.Remove, "Menos") }
                    Text(bays.toString(), fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp), textAlign = TextAlign.Center)
                    FilledTonalIconButton(onClick = { bays = (bays + 1).coerceAtMost(30) }) { Icon(Icons.Rounded.Add, "Más") }
                    Spacer(Modifier.width(12.dp))
                    Text(if (bays == 1) "bahía" else "bahías", color = ex.muted)
                }
            }
            AppCard {
                Text("Lavadores", fontWeight = FontWeight.Bold)
                Text("Quién lava y su comisión (%). Se elige al empezar a lavar cada vehículo.", fontSize = 13.sp, color = ex.muted)
                Spacer(Modifier.height(8.dp))
                washers.toList().forEachIndexed { i, w ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                        TextInput(w.name, { washers[i] = w.copy(name = it.replace(";", "").replace(":", "")) }, "Nombre", Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        TextInput(w.pct.toString(), { washers[i] = w.copy(pct = it.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 100) ?: 0) },
                            "Comisión %", Modifier.width(120.dp), keyboard = KeyboardType.Number)
                        IconButton(onClick = { washers.removeAt(i); if (washers.isEmpty()) washers += Therapist("", 0) }) { Icon(Icons.Rounded.Delete, "Quitar", tint = ex.danger) }
                    }
                }
                TextButton(onClick = { washers += Therapist("", washers.lastOrNull()?.pct ?: 0) }) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar lavador")
                }
            }
            AppCard {
                Text("Sellos de fidelidad", fontWeight = FontWeight.Bold)
                Text("Cada vehículo junta un sello por lavado; al completarlos, el siguiente lavado sale gratis (el servicio de lavado más caro del turno).",
                    fontSize = 13.sp, color = ex.muted)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Apagado", 5 to "El 5.º gratis", 8 to "El 8.º", 10 to "El 10.º", 12 to "El 12.º").forEach { (n, l) ->
                        FlatFilterChip(selected = stampsEvery == n, onClick = { stampsEvery = n }, label = { Text(l) })
                    }
                }
                if (stampsEvery > 0) MoneyInput(stampCap.takeIf { it > 0 }, { stampCap = it ?: 0 }, "Cubre hasta (opcional; vacío = el servicio completo)", Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            AppCard(onClick = { app.open(Screen.WashServices) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Servicios y precios", fontWeight = FontWeight.Bold)
                        Text(if (services.isEmpty()) "Al guardar se agregan los de siempre; después los cambias." else "${services.size} servicios: ${services.joinToString(", ") { it.name }}",
                            fontSize = 13.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = ex.muted)
                }
            }
        }
        Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = { save() }, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("Guardar") }
            }
        }
    }
}

// ============================================================================
// Escanear ticket (lector o cámara)
// ============================================================================

@Composable
fun WashScanDialog(app: AppState) {
    val scope = rememberSafeScope()
    var code by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
    fun go(c: String) {
        if (c.isBlank()) return
        scope.launch { if (app.openWashByCode(c)) app.washScanOpen = false else { app.platform.scanFeedback(false); app.toast("No se encontró ese ticket ni esa placa hoy") } }
    }
    val camera = com.vitrinapos.platform.rememberBarcodeScanner { go(it) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { app.washScanOpen = false },
        icon = { Icon(Icons.Rounded.QrCodeScanner, null) },
        title = { Text("Escanear ticket") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Pasa el ticket por el lector de códigos: se abre solo. También puedes escribir el código o la placa.", fontSize = 14.sp)
                OutlinedTextField(
                    value = code, onValueChange = { v -> if (v.endsWith("\n")) go(v.trim()) else code = v.uppercase() },
                    singleLine = true, placeholder = { Text("L034-7K3P o A123456") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { go(code) }, onDone = { go(code) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus), shape = RoundedCornerShape(12.dp),
                )
                if (camera != null) OutlinedButton(onClick = camera, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Usar la cámara")
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterButton(onClick = { go(code) }, enabled = code.isNotBlank()) { Text("Buscar") } },
        dismissButton = { TextButton(onClick = { app.washScanOpen = false }) { Text("Cerrar") } },
    )
}

// ============================================================================
// Inicio del centro de masajes
// ============================================================================

@Composable
fun SpaHomeScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val now = rememberNow()
    val dayStart = Time.startOfDay(now)
    var appts by remember { mutableStateOf<List<com.vitrinapos.db.Appointment>>(emptyList()) }
    var sold by remember { mutableStateOf(0L) }
    val tick by app.repo.membershipTick.collectAsState()
    LaunchedEffect(dayStart, tick, now / 60_000) {
        appts = runCatching { app.repo.appointmentsBetween(dayStart, Time.addDays(dayStart, 1)) }.getOrDefault(emptyList())
        sold = runCatching { app.repo.salesSummary(dayStart).second }.getOrDefault(0L)
    }
    val live = appts.filter { it.status != AppointmentStatus.CANCELLED }
    val next = live.filter { it.startAt >= now - 15 * 60_000 && it.status in setOf(AppointmentStatus.PENDING, AppointmentStatus.CONFIRMED, AppointmentStatus.ARRIVED) }.sortedBy { it.startAt }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(if (wide) 24.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${Time.greeting()}, ${app.user?.name?.substringBefore(' ') ?: ""}".trimEnd(',', ' '), style = if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("${Time.weekday(now)} ${Time.longDate(now)} · ${Time.time(now)}", color = ex.muted, fontSize = 13.sp, maxLines = 1)
                }
                Button(onClick = { app.open(Screen.AppointmentForm()) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Nueva cita")
                }
            }
            SuspendedHomeCard()
            if (!s.spaSetupDone) AppCard(color = ex.warnSoft, onClick = { app.open(Screen.SpaSetup) }) {
                Text("Prepara tu centro", fontWeight = FontWeight.Bold)
                Text("Servicios, cabinas, terapeutas y horario.", fontSize = 13.sp)
            }
            val tiles = listOf(
                Triple("Citas de hoy", live.size.toString(), "${live.count { it.status == AppointmentStatus.DONE }} terminadas"),
                Triple("Vendido hoy", Money.format(sold, s.currencySymbol), null),
                Triple("En cabina", live.count { it.status == AppointmentStatus.IN_ROOM }.toString(), null),
                Triple("Próxima", next.firstOrNull()?.let { Time.time(it.startAt) } ?: "—", next.firstOrNull()?.clientName),
            )
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { tiles.forEach { (a, b, c) -> StatTile(a, b, Modifier.weight(1f), note = c) } }
            else tiles.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { (a, b, c) -> StatTile(a, b, Modifier.weight(1f), note = c, compact = true) } } }
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Citas de hoy", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("Abrir la agenda ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.selectTab(Screen.Agenda) }.padding(4.dp))
                }
                if (live.isEmpty()) Text("No hay citas para hoy.", color = ex.muted, modifier = Modifier.padding(vertical = 10.dp))
                live.sortedBy { it.startAt }.forEach { a ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { app.open(Screen.AppointmentDetail(a.id)) }.padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(Time.time(a.startAt), fontWeight = FontWeight.Bold, modifier = Modifier.width(76.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.clientName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOf(a.service, a.therapist, a.room).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = ex.muted, maxLines = 1)
                        }
                        val done = a.status == AppointmentStatus.DONE
                        Pill(when (a.status) {
                            AppointmentStatus.PENDING -> "Pendiente"; AppointmentStatus.CONFIRMED -> "Confirmada"; AppointmentStatus.ARRIVED -> "Llegó"
                            AppointmentStatus.IN_ROOM -> "En cabina"; AppointmentStatus.DONE -> "Terminada"; AppointmentStatus.NO_SHOW -> "No vino"; else -> a.status
                        }, if (done) ex.ok else MaterialTheme.colorScheme.primary, if (done) ex.okSoft else MaterialTheme.colorScheme.primaryContainer)
                    }
                }
            }
        }
    }
}


/** Fotos del vehículo al recibirlo (rayones, golpes): se toman con la cámara o se eligen, y quedan en el turno. */
@Composable
private fun WashPhotos(app: AppState, x: WashTicket) {
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val photos = x.photos.split(',').filter { it.isNotBlank() }
    var busy by remember { mutableStateOf(false) }
    var big by remember { mutableStateOf<String?>(null) }
    val picker = com.vitrinapos.platform.rememberImagePicker { temp ->
        if (temp == null) return@rememberImagePicker
        busy = true
        scope.launch {
            runCatching {
                val name = app.repo.importImage(temp, "w") ?: throw IllegalStateException("No se pudo guardar la foto")
                app.repo.setWashPhotos(x.id, photos + name)
            }.onFailure { app.toast(it.message ?: "No se pudo guardar la foto") }
            busy = false
        }
    }
    big?.let { name ->
        com.vitrinapos.ui.components.AppAlertDialog(onDismissRequest = { big = null }, confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { big = null }) { Text("Cerrar") } },
            dismissButton = { TextButton(onClick = {
                big = null
                scope.launch { runCatching { app.repo.setWashPhotos(x.id, photos - name) }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }) { Text("Quitar foto", color = MaterialTheme.colorScheme.error) } },
            text = { com.vitrinapos.ui.components.ProductImage(name, "Foto", Modifier.fillMaxWidth().heightIn(max = 520.dp).aspectRatio(4f / 3f), maxSide = 1400) })
    }
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Fotos del vehículo", fontWeight = FontWeight.Bold)
                Text("Al recibirlo: rayones, golpes u objetos de valor. Quedan guardadas con el turno.", fontSize = 12.sp, color = ex.muted)
            }
            if (photos.size < 12 && x.status != WashStatus.CANCELLED) {
                if (picker.canTakePhoto) TextButton(onClick = { picker.takePhoto() }, enabled = !busy) { Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Tomar") }
                TextButton(onClick = { picker.pickFromGallery() }, enabled = !busy) { Text(if (picker.canTakePhoto) "Elegir" else "Agregar foto") }
            }
        }
        if (photos.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            photos.forEach { n ->
                Box(Modifier.size(92.dp).clip(RoundedCornerShape(10.dp)).clickable { big = n }) {
                    com.vitrinapos.ui.components.ProductImage(n, "Foto", Modifier.fillMaxSize(), maxSide = 300)
                }
            }
        }
    }
}
