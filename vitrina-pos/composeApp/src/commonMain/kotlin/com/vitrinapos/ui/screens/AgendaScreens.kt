package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SpaStatus
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Appointment
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Centro de masajes, fase B: agenda y terapeutas =================

private const val MIN = 60_000L

/** Colores de cada estado de una cita. */
@Composable
fun apptColors(status: String): Pair<Color, Color> {
    val ex = AppTheme.extra
    val lilac = if (ex.isDark) Color(0xFFB9A6F0) else Color(0xFF7B61C9)
    val lilacSoft = if (ex.isDark) Color(0xFF2E2840) else Color(0xFFEDE7FB)
    return when (status) {
        AppointmentStatus.DONE -> ex.muted to MaterialTheme.colorScheme.surfaceVariant
        AppointmentStatus.IN_ROOM -> lilac to lilacSoft
        AppointmentStatus.ARRIVED -> ex.ok to ex.okSoft
        AppointmentStatus.NO_SHOW, AppointmentStatus.CANCELLED -> ex.danger to ex.dangerSoft
        AppointmentStatus.PENDING -> ex.warn to ex.warnSoft
        else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
    }
}

private fun Appointment.end() = startAt + minutes * MIN

/** Agenda del día: lista en el celular y columnas por terapeuta en la computadora. */
@Composable
fun AgendaScreen() {
    val app = LocalAppState.current
    val version by app.repo.agendaVersion.collectAsState()
    val uses by app.repo.recentSessionUses.collectAsState()
    var day by remember { mutableStateOf(Time.startOfDay()) }
    var who by remember { mutableStateOf<String?>(null) }
    val list by produceState(emptyList<Appointment>(), day, version, uses) { value = app.repo.appointmentsBetween(day, Time.addDays(day, 1)) }
    val therapists = app.repo.therapists().map { it.name }
    val shown = list.filter { who == null || it.therapist == who }
    val today = day == Time.startOfDay()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Agenda", subtitle = "${if (today) "Hoy · " else ""}${Time.weekday(day)} ${Time.longDate(day)} · ${list.count { it.status != AppointmentStatus.CANCELLED }} citas",
            onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            TextButton(onClick = { app.open(Screen.AgendaReminders) }) { Text("Recordar mañana") }
            SquareIconButton(Icons.Rounded.Add, "Nueva cita", primary = true) { app.open(Screen.AppointmentForm(day = day)) }
        }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { day = Time.addDays(day, -1) }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Día anterior") }
            FilterChip(selected = today, onClick = { day = Time.startOfDay() }, label = { Text("Hoy") }, shape = RoundedCornerShape(10.dp))
            IconButton(onClick = { day = Time.addDays(day, 1) }) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Día siguiente") }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = who == null, onClick = { who = null }, label = { Text("Todos") }, shape = RoundedCornerShape(10.dp))
                therapists.forEach { t -> FilterChip(selected = who == t, onClick = { who = t }, label = { Text(t) }, shape = RoundedCornerShape(10.dp)) }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (shown.isEmpty()) {
                EmptyState(Icons.Rounded.CalendarMonth, "Sin citas", "Toca + para agendar. Con un paquete, al terminar la cita se usa la sesión y sale su ticket.")
            } else if (maxWidth > 900.dp && who == null && therapists.isNotEmpty()) {
                AgendaGrid(shown, therapists) { app.open(Screen.AppointmentDetail(it.id)) }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 720.dp).align(Alignment.TopCenter),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) { shown.forEach { a -> AppointmentCard(a) { app.open(Screen.AppointmentDetail(a.id)) } } }
            }
        }
    }
}

@Composable
private fun AppointmentCard(a: Appointment, onClick: () -> Unit) {
    val (fg, bg) = apptColors(a.status)
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(62.dp)) {
                Text(Time.time(a.startAt).substringBefore(' '), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${Time.time(a.startAt).substringAfter(' ', "")} · ${a.minutes}′", fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1)
            }
            Box(Modifier.width(3.dp).height(50.dp).background(fg, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(a.clientName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(a.service, a.therapist, a.room).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                if (a.packageId != null) Text("Con paquete", fontSize = 12.sp, color = apptColors(AppointmentStatus.IN_ROOM).first, fontWeight = FontWeight.SemiBold)
            }
            Pill(AppointmentStatus.label(a.status), fg, bg)
        }
    }
}

/** Cuadrícula por terapeuta (computadora). */
@Composable
private fun AgendaGrid(list: List<Appointment>, therapists: List<String>, onOpen: (Appointment) -> Unit) {
    val first = (list.minOf { Time.local(it.startAt).hour }).coerceAtMost(9)
    val last = (list.maxOf { Time.local(it.end() - 1).hour } + 1).coerceAtLeast(18)
    val hours = (first until last).toList()
    val cols = therapists + if (list.any { it.therapist.isBlank() || it.therapist !in therapists }) listOf("Sin asignar") else emptyList()
    val rowH = 64.dp
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Spacer(Modifier.width(56.dp))
            cols.forEach { t -> Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { Avatar(t, 28.dp); Spacer(Modifier.width(8.dp)); Text(t, fontWeight = FontWeight.Bold) } }
        }
        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Column {
                hours.forEach { h ->
                    Row(Modifier.height(rowH).fillMaxWidth().border(0.5.dp, AppTheme.extra.muted.copy(alpha = 0.15f))) {
                        Text(if (h == 0) "12 am" else if (h < 12) "$h am" else if (h == 12) "12 pm" else "${h - 12} pm", Modifier.width(56.dp).padding(6.dp), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().height(rowH * hours.size).padding(start = 56.dp)) {
                val colW = maxWidth / cols.size
                list.forEach { a ->
                    val col = cols.indexOf(a.therapist.takeIf { it in therapists } ?: "Sin asignar").coerceAtLeast(0)
                    val t = Time.local(a.startAt)
                    val top = (t.hour - first) + t.minute / 60f
                    val (fg, bg) = apptColors(a.status)
                    Column(
                        Modifier.offset(x = colW * col + 4.dp, y = rowH * top + 2.dp).width(colW - 8.dp).height((rowH * (a.minutes / 60f) - 4.dp).coerceAtLeast(28.dp))
                            .clip(RoundedCornerShape(10.dp)).background(bg).border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .clickable { onOpen(a) }.padding(8.dp),
                    ) {
                        Text("${Time.time(a.startAt)} · ${a.clientName}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(a.service, a.room).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(AppointmentStatus.label(a.status) + if (a.packageId != null) " · con paquete" else "", fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Nueva cita o cambiar una. */
@Composable
fun AppointmentFormScreen(id: Long?, clientId: Long?, packageId: Long?, day: Long?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val clients by app.repo.clients.collectAsState()
    val products by app.repo.products.collectAsState()
    var client by remember { mutableStateOf(clientId?.let { c -> clients.firstOrNull { it.id == c } }) }
    var name by remember { mutableStateOf(client?.name ?: "") }
    var phone by remember { mutableStateOf(client?.phone ?: "") }
    var pack by remember { mutableStateOf(packageId) }
    var productId by remember { mutableStateOf<Long?>(null) }
    var service by remember { mutableStateOf("") }
    var therapist by remember { mutableStateOf("") }
    val rooms = app.settings.spaRooms.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    var room by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(day ?: Time.startOfDay()) }
    var time by remember { mutableStateOf("10:00") }
    var minutes by remember { mutableStateOf(60) }
    var note by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val packs by produceState(emptyList<com.vitrinapos.db.ClientPackage>(), client?.id) {
        value = client?.let { c -> app.repo.packagesOfClient(c.id).filter { it.status == SpaStatus.OK && it.used < it.sessions && ((it.expiresAt ?: 0) == 0L || it.expiresAt!! > Time.now()) } } ?: emptyList()
    }
    LaunchedEffect(id) {
        val a = id?.let { app.repo.appointment(it) } ?: return@LaunchedEffect
        client = a.clientId?.let { c -> app.repo.clientById(c) }; name = a.clientName; phone = a.phone; pack = a.packageId; productId = a.productId
        service = a.service; therapist = a.therapist; room = a.room; date = Time.startOfDay(a.startAt); time = Time.time(a.startAt).let { hhmm(a.startAt) }
        minutes = a.minutes.toInt(); note = a.note
    }
    LaunchedEffect(packs) {
        // Con un paquete elegido (o uno solo), el servicio es ese paquete.
        val p = packs.firstOrNull { it.id == pack } ?: packs.singleOrNull()?.takeIf { pack == null && id == null }
        if (p != null) { pack = p.id; productId = p.productId; service = p.name }
    }
    val services = products.filter { it.isService == 1L && it.active == 1L }
    val parsed = parseTime(time)
    val ok = !busy && name.isNotBlank() && service.isNotBlank() && parsed != null
    fun save() {
        val start = date + (parsed ?: return)
        busy = true
        scope.launch {
            runCatching {
                app.repo.saveAppointment(Op.SaveAppointment(id, client?.id, name, phone, productId, service, pack, therapist, room, start, minutes, note))
            }.onSuccess { app.toast("Cita guardada"); app.back() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (id == null) "Nueva cita" else "Cambiar cita", onBack = { app.back() }) {
            TextButton(enabled = ok, onClick = ::save) { Text("Guardar") }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionTitle("Cliente")
            AppCard(onClick = { pick = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(name.ifBlank { "?" }, 40.dp); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(client?.name ?: "Elegir cliente", fontWeight = FontWeight.Bold)
                        Text(client?.phone?.ifBlank { null } ?: "O escribe abajo el nombre y el teléfono", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                }
                client?.healthNotes?.takeIf { it.isNotBlank() }?.let { Text("⚠ $it", fontSize = 12.sp, color = AppTheme.extra.warn, modifier = Modifier.padding(top = 6.dp)) }
            }
            if (client == null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextInput(name, { name = it }, "Nombre *", Modifier.weight(1f))
                TextInput(phone, { phone = it }, "Teléfono", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Phone)
            }
            SectionTitle("Servicio")
            if (packs.isNotEmpty()) {
                Text("Paquetes del cliente", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    packs.forEach { p ->
                        FilterChip(selected = pack == p.id, onClick = { pack = p.id; productId = p.productId; service = p.name },
                            label = { Text("${p.name} · quedan ${p.sessions - p.used}") }, shape = RoundedCornerShape(10.dp))
                    }
                }
            }
            Text(if (packs.isNotEmpty()) "O un servicio suelto (se cobra al terminar)" else "Servicio (se cobra al terminar)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                services.filter { it.sessions == 0L }.forEach { p ->
                    FilterChip(selected = pack == null && productId == p.id, onClick = { pack = null; productId = p.id; service = p.name },
                        label = { Text("${p.name} · ${Money.format(p.price, app.settings.currencySymbol)}") }, shape = RoundedCornerShape(10.dp))
                }
            }
            SectionTitle("Cuándo")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (0..6).forEach { i ->
                    val d = Time.addDays(Time.startOfDay(), i)
                    FilterChip(selected = date == d, onClick = { date = d }, label = { Text(when (i) { 0 -> "Hoy"; 1 -> "Mañana"; else -> "${Time.weekday(d).take(3)} ${Time.shortDate(d)}" }) }, shape = RoundedCornerShape(10.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(time, { time = it }, "Hora (ej. 2:30 pm)", Modifier.weight(1f), error = if (parsed == null) "Escribe la hora como 10:00 o 2:30 pm" else null)
                Row(Modifier.weight(1.4f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(30, 45, 60, 90, 120).forEach { m -> FilterChip(selected = minutes == m, onClick = { minutes = m }, label = { Text("$m min") }, shape = RoundedCornerShape(10.dp)) }
                }
            }
            SectionTitle("Terapeuta y cabina")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                app.repo.therapists().forEach { t -> FilterChip(selected = therapist == t.name, onClick = { therapist = if (therapist == t.name) "" else t.name }, label = { Text(t.name) }, shape = RoundedCornerShape(10.dp)) }
            }
            if (rooms.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rooms.forEach { r -> FilterChip(selected = room == r, onClick = { room = if (room == r) "" else r }, label = { Text(r) }, shape = RoundedCornerShape(10.dp)) }
            }
            TextInput(note, { note = it }, "Nota (opcional)")
            Button(enabled = ok, onClick = ::save, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Text(if (busy) "Guardando…" else "Guardar cita", fontWeight = FontWeight.Bold)
            }
        }
    }
    if (pick) ClientPickerDialog(clients, onPick = { c -> client = c; name = c?.name ?: ""; phone = c?.phone ?: ""; pack = null; pick = false },
        onNew = { pick = false; app.open(Screen.ClientForm()) }, onDismiss = { pick = false })
}

private fun hhmm(ms: Long): String { val t = Time.local(ms); return "${t.hour}:${t.minute.toString().padStart(2, '0')}" }

/** "10", "10:30", "2:30 pm", "14:30" → milisegundos desde el inicio del día. Sin "pm", de 1 a 7 se toma como de la tarde. */
fun parseTime(text: String): Long? {
    val t = text.trim().lowercase().replace(".", "").replace(" ", "")
    val pm = t.endsWith("pm") || t.endsWith("p")
    val am = t.endsWith("am") || t.endsWith("a")
    val core = t.removeSuffix("pm").removeSuffix("am").removeSuffix("p").removeSuffix("a")
    val parts = core.split(':')
    var h = parts.getOrNull(0)?.toIntOrNull() ?: return null
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    if (h !in 0..23 || m !in 0..59) return null
    if (pm && h < 12) h += 12
    if (am && h == 12) h = 0
    if (!pm && !am && h in 1..7) h += 12
    return (h * 60L + m) * MIN
}

/** Detalle de una cita: estado, terminarla (usa la sesión o se cobra), recordatorio por WhatsApp. */
@Composable
fun AppointmentDetailScreen(id: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val version by app.repo.agendaVersion.collectAsState()
    val uses by app.repo.recentSessionUses.collectAsState()
    val a by produceState<Appointment?>(null, id, version, uses) { value = app.repo.appointment(id) }
    val client by produceState<com.vitrinapos.db.Client?>(null, a?.clientId) { value = a?.clientId?.let { app.repo.clientById(it) } }
    var busy by remember { mutableStateOf(false) }
    fun set(status: String) {
        busy = true
        scope.launch {
            runCatching { app.repo.setAppointmentStatus(id, status) }
                .onSuccess { useId -> busy = false; if (status == AppointmentStatus.DONE && useId > 0) app.open(Screen.SessionTicket(useId)) }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cita", subtitle = a?.let { "${Time.weekday(it.startAt)} ${Time.longDate(it.startAt)}" }, onBack = { app.back() }) {
            if (a != null && a!!.status != AppointmentStatus.DONE) TextButton(onClick = { app.open(Screen.AppointmentForm(id)) }) { Text("Cambiar") }
        }
        val x = a ?: return@Column
        val (fg, bg) = apptColors(x.status)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${Time.time(x.startAt)} a ${Time.time(x.end())}", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Text("${x.minutes} min", fontSize = 13.sp, color = AppTheme.extra.muted)
                    }
                    Pill(AppointmentStatus.label(x.status), fg, bg)
                }
                Spacer(Modifier.height(8.dp)); Divider(); Spacer(Modifier.height(8.dp))
                Text(x.clientName, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = if (x.clientId != null) Modifier.clickable { app.open(Screen.ClientDetail(x.clientId!!)) } else Modifier)
                if (x.phone.isNotBlank()) Text(x.phone, fontSize = 13.sp, color = AppTheme.extra.muted)
                Text(x.service + if (x.packageId != null) " · con paquete" else "", fontSize = 14.sp)
                Text(listOf(x.therapist, x.room).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Sin terapeuta ni cabina" }, fontSize = 13.sp, color = AppTheme.extra.muted)
                if (x.note.isNotBlank()) Text("Nota: ${x.note}", fontSize = 13.sp)
            }
            client?.healthNotes?.takeIf { it.isNotBlank() }?.let {
                AppCard(color = AppTheme.extra.warnSoft) { Text("⚠ Antes de empezar: $it", fontSize = 13.sp, color = AppTheme.extra.warn) }
            }
            if (x.status != AppointmentStatus.DONE && x.status != AppointmentStatus.CANCELLED) {
                val next = when (x.status) {
                    AppointmentStatus.PENDING -> AppointmentStatus.CONFIRMED
                    AppointmentStatus.CONFIRMED -> AppointmentStatus.ARRIVED
                    AppointmentStatus.ARRIVED -> AppointmentStatus.IN_ROOM
                    else -> AppointmentStatus.DONE
                }
                if (next != AppointmentStatus.DONE) Button(enabled = !busy, onClick = { set(next) }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Text(when (next) { AppointmentStatus.CONFIRMED -> "Confirmar"; AppointmentStatus.ARRIVED -> "Llegó"; else -> "Pasar a cabina" }, fontWeight = FontWeight.Bold)
                }
                // Terminar: con paquete, usa la sesión y sale el ticket; sin paquete, se cobra el servicio en Vender.
                if (x.packageId != null) OutlinedButton(enabled = !busy, onClick = { set(AppointmentStatus.DONE) }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("Terminar y usar la sesión")
                } else {
                    val product = x.productId?.let { pid -> app.repo.products.collectAsState().value.firstOrNull { it.id == pid } }
                    OutlinedButton(enabled = !busy, onClick = {
                        set(AppointmentStatus.DONE)
                        if (product != null) { app.cart.add(CartLine.of(product)); app.cartClient = client; app.selectTab(Screen.Pos); app.open(Screen.Checkout) }
                    }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                        Text(if (product != null) "Terminar y cobrar ${Money.format(product.price, app.settings.currencySymbol)}" else "Terminar")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !busy, onClick = { set(AppointmentStatus.NO_SHOW) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("No vino") }
                    OutlinedButton(enabled = !busy, onClick = { set(AppointmentStatus.CANCELLED) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Text("Cancelar cita", color = AppTheme.extra.danger)
                    }
                }
            }
            if (x.status == AppointmentStatus.DONE && x.useId != null) OutlinedButton(onClick = { app.open(Screen.SessionTicket(x.useId!!)) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Text("Ver ticket de la sesión")
            }
            val number = whatsappNumber(x.phone.ifBlank { client?.phone ?: "" }, app.settings.whatsappCountry)
            val business = app.settings.businessName
            if (number != null && x.status in setOf(AppointmentStatus.PENDING, AppointmentStatus.CONFIRMED)) TextButton(onClick = {
                val text = "Hola ${x.clientName.substringBefore(' ')}, le recordamos su cita en $business: ${x.service}, " +
                    "${Time.weekday(x.startAt).lowercase()} ${Time.longDate(x.startAt)} a las ${Time.time(x.startAt)}" +
                    (if (x.therapist.isNotBlank()) " con ${x.therapist}" else "") + ". Por favor confírmenos. ¡Gracias!"
                val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Recordatorio"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
            }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Enviar recordatorio por WhatsApp") }
        }
    }
}

/** Terapeutas y comisiones: quiénes son, su %, y lo que hizo cada uno este mes. */
@Composable
fun TherapistsSection() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val uses by app.repo.recentSessionUses.collectAsState()
    val version by app.repo.agendaVersion.collectAsState()
    val from = Time.startOfMonth()
    val report by produceState(emptyList<com.vitrinapos.data.TherapistReport>(), uses, version, app.settings.spaTherapists) {
        value = app.repo.therapistReport(from, Long.MAX_VALUE)
    }
    var edit by remember { mutableStateOf(false) }
    val list = Therapists.parse(app.settings.spaTherapists)
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Terapeutas", fontWeight = FontWeight.Bold)
                Text(if (list.isEmpty()) "Sin configurar: se usan los usuarios, sin comisión" else list.joinToString(" · ") { "${it.name} ${it.pct} %" }, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (app.can(Permission.SETTINGS)) TextButton(onClick = { edit = true }) { Text("Cambiar") }
        }
    }
    SectionTitle("Este mes")
    if (report.isEmpty()) Text("Todavía no hay sesiones este mes.", fontSize = 13.sp, color = AppTheme.extra.muted)
    else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        report.forEachIndexed { i, r ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(r.name, 36.dp); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name, fontWeight = FontWeight.SemiBold)
                    Text("${r.sessions} ${if (r.sessions == 1) "sesión" else "sesiones"} · ${Money.format(r.value, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Money.format(r.commission, sym), fontWeight = FontWeight.Bold)
                    Text("comisión ${r.pct} %", fontSize = 11.sp, color = AppTheme.extra.muted)
                }
            }
        }
    }
    if (edit) {
        val users by app.repo.users.collectAsState()
        val rows = remember {
            androidx.compose.runtime.mutableStateListOf<Therapist>().apply {
                addAll(list.ifEmpty { users.filter { it.active == 1L }.map { Therapist(it.name, 0) } })
            }
        }
        AlertDialog(
            onDismissRequest = { edit = false },
            title = { Text("Terapeutas y comisión") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("La comisión es el % del valor de cada sesión que da (del paquete, su precio entre las sesiones).", fontSize = 12.sp, color = AppTheme.extra.muted)
                    rows.forEachIndexed { i, t ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextInput(t.name, { rows[i] = t.copy(name = it) }, "Nombre", Modifier.weight(1.4f))
                            TextInput(t.pct.toString(), { v -> rows[i] = t.copy(pct = v.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 100) ?: 0) }, "%", Modifier.weight(0.7f),
                                keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                            IconButton(onClick = { rows.removeAt(i) }) { Text("✕") }
                        }
                    }
                    TextButton(onClick = { rows.add(Therapist("", 0)) }) { Text("+ Agregar terapeuta") }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch { app.repo.updateSettings { it.copy(spaTherapists = Therapists.format(rows)) }; edit = false; app.toast("Terapeutas guardados") }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { edit = false }) { Text("Cancelar") } },
        )
    }
}

/** Próximas citas del cliente (en su ficha). */
@Composable
fun ClientAppointments(clientId: Long) {
    val app = LocalAppState.current
    val version by app.repo.agendaVersion.collectAsState()
    val list by produceState(emptyList<Appointment>(), clientId, version) {
        value = app.repo.appointmentsOfClient(clientId).filter { it.startAt >= Time.startOfDay() && it.status !in setOf(AppointmentStatus.CANCELLED, AppointmentStatus.DONE, AppointmentStatus.NO_SHOW) }
            .sortedBy { it.startAt }
    }
    if (list.isEmpty()) return
    SectionTitle("Próximas citas")
    list.forEach { a -> AppointmentCard(a) { app.open(Screen.AppointmentDetail(a.id)) } }
}
