package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SpaAgenda
import com.vitrinapos.data.SpaOff
import com.vitrinapos.data.SpaStatus
import com.vitrinapos.data.leavesFlow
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
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

// ================= Centro de masajes, fase B: agenda y terapeutas =================

private const val MIN = 60_000L

/**
 * Colores de cada estado de una cita (la franja y el fondo): por confirmar en gris, confirmada en verde, llegó en azul, en
 * cabina en lila, terminada en gris claro y no vino en rojo. El amarillo queda para "Quiere cambiarla" (WhatsApp).
 */
@Composable
fun apptColors(status: String): Pair<Color, Color> {
    val ex = AppTheme.extra
    val lilac = if (ex.isDark) Color(0xFFB9A6F0) else Color(0xFF7B61C9)
    val lilacSoft = if (ex.isDark) Color(0xFF2E2840) else Color(0xFFEDE7FB)
    val blue = if (ex.isDark) Color(0xFF8DB8EE) else Color(0xFF2F6FB5)
    val blueSoft = if (ex.isDark) Color(0xFF1E2B3A) else Color(0xFFE4EEFA)
    return when (status) {
        AppointmentStatus.DONE -> ex.muted.copy(alpha = 0.7f) to MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        AppointmentStatus.IN_ROOM -> lilac to lilacSoft
        AppointmentStatus.ARRIVED -> blue to blueSoft
        AppointmentStatus.NO_SHOW, AppointmentStatus.CANCELLED -> ex.danger to ex.dangerSoft
        AppointmentStatus.PENDING -> ex.muted to MaterialTheme.colorScheme.surface
        else -> ex.ok to ex.okSoft
    }
}

/** El color de una cita en la agenda (la franja de la izquierda y el fondo). Todo color de una cita sale de aquí. */
@Composable
fun apptStyle(a: Appointment): Pair<Color, Color> = apptColorsOf(a)

/** Los estados que salen en la leyenda de la agenda, en orden. */
private val legendStatuses = listOf(
    AppointmentStatus.PENDING, AppointmentStatus.CONFIRMED, AppointmentStatus.ARRIVED, AppointmentStatus.IN_ROOM, AppointmentStatus.DONE, AppointmentStatus.NO_SHOW,
)

/** Los íconos de una cita en la agenda: 📦 con paquete, 🎁 si el paquete es regalo, ⚠ si el cliente tiene notas de salud. Todos salen de aquí. */
fun apptBadges(a: Appointment, info: com.vitrinapos.data.AgendaInfo): List<String> = listOfNotNull(
    "📦".takeIf { a.packageId != null },
    "🎁".takeIf { a.packageId != null && a.packageId in info.giftPackages },
    "⚠".takeIf { a.clientId != null && a.clientId in info.healthClients },
)

/** "En cabina · faltan 18 min", "No vino (2.ª vez)" o el estado. */
fun apptStatusText(a: Appointment, now: Long, info: com.vitrinapos.data.AgendaInfo): String = when (a.status) {
    AppointmentStatus.IN_ROOM -> {
        val left = (a.end() - now + MIN - 1) / MIN
        if (left > 0) "En cabina · faltan $left min" else "En cabina · ya debía terminar"
    }
    AppointmentStatus.NO_SHOW -> info.noShowNth[a.id]?.takeIf { it >= 2 }?.let { "No vino ($it.ª vez)" } ?: AppointmentStatus.label(a.status)
    else -> apptLabelOf(a)
}

/** La hora de ahora, al día cada minuto (la línea roja de la agenda y "faltan N min"). */
@Composable
private fun rememberMinute(): Long {
    val now by produceState(Time.now()) {
        while (true) {
            kotlinx.coroutines.delay(MIN - Time.now() % MIN + 50)
            value = Time.now()
        }
    }
    return now
}

/** ¿Quien entró puede ver Recursos Humanos? Si no, de un permiso solo se dice "no está disponible" (no el tipo). */
@Composable
private fun seesLeaveKind(): Boolean {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val me by app.repo.currentUser.collectAsState()
    return com.vitrinapos.data.HrPrivacy.level(me, users) >= com.vitrinapos.data.HrPrivacy.STAFF
}

private fun Appointment.end() = startAt + minutes * MIN

/** Agenda: lista en el celular; en la computadora, columnas por terapeuta o por cabina (o por día en la semana) y el panel del día. */
@Composable
fun AgendaScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val st = app.settings
    val version by app.repo.agendaVersion.collectAsState()
    val uses by app.repo.recentSessionUses.collectAsState()
    val blockTick by app.repo.spaBlockTick.collectAsState()
    val leaves by app.repo.leavesFlow.collectAsState(emptyList())
    var day by remember { mutableStateOf(Time.startOfDay()) }
    var week by remember { mutableStateOf(false) }
    // Terapeutas | Cabinas: con Cabinas, una columna por cabina (y los botones de arriba son las cabinas).
    var byRoom by remember { mutableStateOf(false) }
    var who by remember { mutableStateOf<String?>(null) }
    var blocking by remember { mutableStateOf(false) }
    var unblock by remember { mutableStateOf<SpaOff?>(null) }
    val weekStart = remember(day) { Time.addDays(day, -Time.local(day).dayOfWeek.ordinal) }
    val from = if (week) weekStart else day
    val to = Time.addDays(from, if (week) 7 else 1)
    val list by produceState(emptyList<Appointment>(), from, to, version, uses) { value = app.repo.appointmentsBetween(from, to) }
    val offs by produceState(emptyList<SpaOff>(), from, to, blockTick, leaves, st.spaTherapists) { value = app.repo.spaOff(from, to) }
    val info by produceState(com.vitrinapos.data.AgendaInfo(), list) { value = app.repo.agendaInfo(list) }
    val now = rememberMinute()
    val showKind = seesLeaveKind()
    val staff = app.repo.therapists()
    val therapists = staff.map { it.name }
    val rooms = st.spaRooms.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val shown = list.filter { who == null || (if (byRoom) it.room == who else it.therapist == who) }
    // Lo bloqueado y las vacaciones: de todos, o del terapeuta elegido (con una cabina elegida, nada).
    val shownOffs = offs.filter { who == null || (!byRoom && it.therapist == who) }
    val today = day == Time.startOfDay()
    val gone = setOf(AppointmentStatus.CANCELLED, AppointmentStatus.NO_SHOW)
    fun move(a: Appointment, start: Long, therapist: String, room: String = a.room) {
        scope.launch {
            runCatching {
                app.repo.saveAppointment(Op.SaveAppointment(a.id, a.clientId, a.clientName, a.phone, a.productId, a.service, a.packageId, therapist, room, start, a.minutes.toInt(), a.note))
            }.onSuccess {
                app.toast("Cita movida a las ${Time.time(start)}" + (if (therapist != a.therapist && therapist.isNotBlank()) " con $therapist" else "") +
                    if (room != a.room && room.isNotBlank()) " · $room" else "")
            }.onFailure { app.toast(it.message ?: "No se pudo mover") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        val title = if (week) "Semana del ${Time.shortDate(weekStart)} al ${Time.shortDate(Time.addDays(weekStart, 6))}"
        else "${if (today) "Hoy · " else ""}${Time.weekday(day)} ${Time.longDate(day)}"
        val live = list.filter { it.status !in gone }
        val confirmed = live.count { it.status != AppointmentStatus.PENDING }
        ScreenHeader("Agenda", subtitle = "$title · ${live.size} citas · $confirmed ${if (confirmed == 1) "confirmada" else "confirmadas"}", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            TextButton(onClick = { app.open(Screen.AgendaReminders) }) { Text("Recordar mañana") }
            SquareIconButton(Icons.Rounded.Add, "Nueva cita", primary = true) { app.open(Screen.AppointmentForm(day = day)) }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // En el celular van en dos filas: el día arriba y Terapeutas | Cabinas con sus botones abajo.
            val narrow = maxWidth < 760.dp
            val nav: @Composable () -> Unit = {
                IconButton(onClick = { day = Time.addDays(day, if (week) -7 else -1) }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, if (week) "Semana anterior" else "Día anterior") }
                com.vitrinapos.ui.components.FlatFilterChip(selected = today, onClick = { day = Time.startOfDay() }, label = { Text("Hoy") }, shape = RoundedCornerShape(10.dp))
                IconButton(onClick = { day = Time.addDays(day, if (week) 7 else 1) }) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, if (week) "Semana siguiente" else "Día siguiente") }
                // Ir a un día en el calendario.
                var jump by remember { mutableStateOf(false) }
                IconButton(onClick = { jump = true }, modifier = Modifier.testTag("calendario-agenda")) { Text("📅", fontSize = 18.sp) }
                if (jump) com.vitrinapos.ui.components.DatePickerDialog("Ir al día", Time.local(day).date, { jump = false }, future = true) { d -> day = Time.startOfDay(d); jump = false }
                Segment(listOf("Día", "Semana"), if (week) 1 else 0, Modifier.padding(horizontal = 6.dp)) { week = it == 1 }
            }
            val filters: @Composable () -> Unit = {
                Segment(listOf("Terapeutas", "Cabinas"), if (byRoom) 1 else 0, Modifier.testTag("terapeutas-cabinas")) { val r = it == 1; if (r != byRoom) { byRoom = r; who = null } }
                com.vitrinapos.ui.components.FlatFilterChip(selected = who == null, onClick = { who = null }, label = { Text("Todos") }, shape = RoundedCornerShape(10.dp))
                (if (byRoom) rooms else therapists).forEach { t ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = who == t, onClick = { who = if (who == t) null else t }, label = { Text(t) }, shape = RoundedCornerShape(10.dp))
                }
                TextButton(onClick = { blocking = true }, modifier = Modifier.testTag("bloquear-horas")) { Text("Bloquear horas") }
            }
            if (narrow) Column(Modifier.padding(horizontal = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { nav() }
                Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) { filters() }
            } else Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                nav()
                Row(Modifier.weight(1f).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { filters() }
            }
        }
        // Recordatorio por WhatsApp: los clientes que pidieron cambiar su cita (AgendaWhatsApp.kt).
        WaChangeNotice()
        AgendaNotices(shown)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val desk = maxWidth > 900.dp
            val side = maxWidth > 1180.dp
            val closed = closedRanges(st.spaOpen, st.spaClose)
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (desk && week) {
                        val days = (0..6).map { Time.addDays(weekStart, it) }
                        // En la semana, lo bloqueado y las vacaciones solo con un terapeuta elegido (si no, se mezclan).
                        val weekOffs = if (who != null && !byRoom) shownOffs else emptyList()
                        val cols = days.map { d -> AgendaCol("${Time.weekday(d).replaceFirstChar { it.uppercase() }} ${Time.local(d).dayOfMonth}", null, closed, day = d, offs = weekOffs) }
                        AgendaGrid(shown, cols, colOf = { a -> days.indexOfLast { it <= a.startAt }.coerceAtLeast(0) }, caption = agendaCaption(st.spaBuffer),
                            info = info, now = now, nowCols = setOfNotNull(days.indexOf(Time.startOfDay(now)).takeIf { it >= 0 }), showKind = showKind,
                            onOff = { unblock = it },
                            onOpen = { app.open(Screen.AppointmentDetail(it.id)) },
                            onMove = { a, dCol, dMin -> move(a, Time.addDays(Time.startOfDay(a.startAt), dCol) + (a.startAt - Time.startOfDay(a.startAt)) + dMin * MIN, a.therapist) })
                    } else if (desk && who == null && byRoom && rooms.isNotEmpty()) {
                        // Una columna por cabina; las citas sin cabina, en "Sin cabina".
                        val extra = shown.any { it.room.isBlank() || it.room !in rooms }
                        val cols = rooms.map { r -> AgendaCol(r, null, closed, day = day) } + if (extra) listOf(AgendaCol("Sin cabina", null, closed, day = day)) else emptyList()
                        AgendaGrid(shown, cols, colOf = { a -> rooms.indexOf(a.room).takeIf { it >= 0 } ?: rooms.size }, caption = agendaCaption(st.spaBuffer),
                            info = info, now = now, nowCols = if (today) cols.indices.toSet() else emptySet(), showKind = showKind, onOff = { unblock = it },
                            onOpen = { app.open(Screen.AppointmentDetail(it.id)) },
                            onMove = { a, dCol, dMin ->
                                val col = (rooms.indexOf(a.room).takeIf { it >= 0 } ?: rooms.size) + dCol
                                move(a, a.startAt + dMin * MIN, a.therapist, rooms.getOrNull(col) ?: a.room)
                            })
                    } else if (desk && who == null && therapists.isNotEmpty() && !week) {
                        val extra = shown.any { it.therapist.isBlank() || it.therapist !in therapists }
                        val cols = staff.map { t ->
                            val busyNow = today && shown.any { it.therapist == t.name && it.status !in gone && it.status != AppointmentStatus.DONE && it.startAt <= Time.now() && it.end() > Time.now() }
                            val mine = shownOffs.filter { it.therapist == t.name }
                            AgendaCol(t.name, t.name, closed + offRanges(t), if (!busyNow && today && mine.none { it.isLeave } && shown.none { it.therapist == t.name && it.status !in gone }) "libre" else null,
                                day = day, offs = mine)
                        } + if (extra) listOf(AgendaCol("Sin asignar", null, closed, day = day)) else emptyList()
                        AgendaGrid(shown, cols, colOf = { a -> therapists.indexOf(a.therapist).takeIf { it >= 0 } ?: therapists.size }, caption = agendaCaption(st.spaBuffer),
                            info = info, now = now, nowCols = if (today) cols.indices.toSet() else emptySet(), showKind = showKind, onOff = { unblock = it },
                            onOpen = { app.open(Screen.AppointmentDetail(it.id)) },
                            onMove = { a, dCol, dMin ->
                                val col = (therapists.indexOf(a.therapist).takeIf { it >= 0 } ?: therapists.size) + dCol
                                move(a, a.startAt + dMin * MIN, therapists.getOrNull(col) ?: a.therapist)
                            })
                    } else if (shown.isEmpty() && shownOffs.isEmpty()) {
                        EmptyState(Icons.Rounded.CalendarMonth, "Sin citas", "Toca + para agendar. Con un paquete, al terminar la cita se usa la sesión y sale su ticket.")
                    } else {
                        Column(
                            Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 720.dp).align(Alignment.TopCenter),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // La línea roja de "ahora": antes de la primera cita de hoy que todavía no empieza.
                            val todayStart = Time.startOfDay(now)
                            val todayIdx = shown.indices.filter { Time.startOfDay(shown[it].startAt) == todayStart }
                            val nowIdx = when {
                                todayIdx.isEmpty() -> if (today && !week) 0 else -1
                                else -> todayIdx.firstOrNull { shown[it].startAt > now } ?: (todayIdx.last() + 1)
                            }
                            var last = -1L
                            shown.forEachIndexed { i, a ->
                                val d = Time.startOfDay(a.startAt)
                                if (week && d != last) { last = d; SectionTitle("${Time.weekday(d).replaceFirstChar { it.uppercase() }} ${Time.longDate(d)}") }
                                if (i == nowIdx) NowLine(now)
                                AppointmentCard(a, info, now) { app.open(Screen.AppointmentDetail(a.id)) }
                            }
                            if (nowIdx == shown.size) NowLine(now)
                            // Horas bloqueadas (se quitan tocándolas) y, al final, quién está de vacaciones.
                            shownOffs.filter { !it.isLeave }.forEach { o ->
                                AppCard(onClick = { unblock = o }, color = MaterialTheme.colorScheme.surfaceVariant) {
                                    Text("🚫 " + SpaAgenda.text(o, showKind), fontSize = 13.sp)
                                    Text("Toca para quitarlo", fontSize = 11.sp, color = AppTheme.extra.muted)
                                }
                            }
                            shownOffs.filter { it.isLeave }.distinctBy { it.therapist }.forEach { o ->
                                Text((if (showKind) "🌴 " else "🚫 ") + SpaAgenda.text(o, showKind, now) + " (no sale para dar citas).", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            AgendaLegend()
                        }
                    }
                }
                if (side) AgendaSidePanel(Modifier.width(300.dp).fillMaxHeight())
            }
        }
    }
    if (blocking) BlockHoursSheet(day, therapists, who.takeIf { !byRoom }) { blocking = false }
    unblock?.let { o ->
        val blockId = o.blockId
        if (blockId == null) {
            // Las vacaciones y permisos se cambian en Recursos Humanos.
            com.vitrinapos.ui.components.AppAlertDialog(onDismissRequest = { unblock = null }, title = { Text(o.therapist) },
                text = { Text(SpaAgenda.text(o, showKind, now) + ". " + if (showKind) "Se cambia en Recursos Humanos." else "No se le pueden dar citas esos días.") },
                confirmButton = { TextButton(onClick = { unblock = null }) { Text("Entendido") } })
        } else com.vitrinapos.ui.components.ConfirmDialog("¿Quitar lo bloqueado?", SpaAgenda.text(o, true) + ". Se le podrán dar citas otra vez.", "Quitar",
            onConfirm = { scope.launch { runCatching { app.repo.removeSpaBlock(blockId) }.onSuccess { app.toast("Horas desbloqueadas") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
            onDismiss = { unblock = null })
    }
}

/**
 * Avisos arriba de la agenda (por ejemplo, quien pidió cambiar su cita por WhatsApp). Por ahora no hay ninguno: aquí se
 * ponen, uno debajo del otro.
 */
@Composable
private fun AgendaNotices(@Suppress("UNUSED_PARAMETER") list: List<Appointment>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { }
}

/** Dos o más opciones pegadas (Día | Semana, Terapeutas | Cabinas): la elegida en verde suave. */
@Composable
private fun Segment(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    Row(modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(10.dp))) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Text(label, Modifier.clickable { onPick(i) }.background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).padding(horizontal = 12.dp, vertical = 7.dp),
                fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
    }
}

/** La línea roja de "ahora" en la lista del celular. */
@Composable
private fun NowLine(now: Long) {
    val red = AppTheme.extra.danger
    Row(Modifier.fillMaxWidth().testTag("ahora"), verticalAlignment = Alignment.CenterVertically) {
        Text(hhmm(now), Modifier.clip(RoundedCornerShape(6.dp)).background(red).padding(horizontal = 6.dp, vertical = 1.dp), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.weight(1f).height(2.dp).background(red))
    }
}

/** La leyenda de los colores y los íconos (abajo de la agenda). */
@Composable
private fun AgendaLegend() {
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).testTag("leyenda"), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            legendStatuses.forEach { s ->
                val (fg, bg) = apptColors(s)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(bg).border(1.dp, fg.copy(alpha = 0.5f), RoundedCornerShape(3.dp))) {
                        Box(Modifier.width(4.dp).fillMaxHeight().background(fg))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(AppointmentStatus.label(s), fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
            }
        }
        Text("📦 paquete · 🎁 regalo · ⚠ salud", fontSize = 11.sp, color = AppTheme.extra.muted)
    }
}

private fun agendaCaption(buffer: Int) = "Lo sombreado es fuera del horario o el almuerzo" + (if (buffer > 0) "; entre citas quedan $buffer min para preparar la cabina" else "") + ". Arrastra una cita para moverla."

/**
 * Columna de la cuadrícula: título, avatar (terapeuta) y los minutos del día en que no se trabaja. [day]: el día de la
 * columna; [offs]: sus horas bloqueadas y vacaciones (rayadas, con lo que dicen).
 */
private data class AgendaCol(val title: String, val avatar: String?, val off: List<Pair<Int, Int>>, val badge: String? = null, val day: Long = 0, val offs: List<SpaOff> = emptyList())

private fun closedRanges(open: String, close: String): List<Pair<Int, Int>> =
    listOfNotNull(com.vitrinapos.data.Clock.parse(open)?.let { 0 to it }, com.vitrinapos.data.Clock.parse(close)?.let { it to 24 * 60 })

private fun offRanges(t: Therapist): List<Pair<Int, Int>> = listOfNotNull(
    t.start?.let { 0 to it }, t.end?.let { it to 24 * 60 }, t.lunch?.let { it to it + Therapist.LUNCH },
)

@Composable
private fun AppointmentCard(a: Appointment, info: com.vitrinapos.data.AgendaInfo = com.vitrinapos.data.AgendaInfo(), now: Long = Time.now(), onClick: () -> Unit) {
    val (fg, bg) = apptStyle(a)
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(62.dp)) {
                Text(Time.time(a.startAt).substringBefore(' '), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${Time.time(a.startAt).substringAfter(' ', "")} · ${a.minutes}′", fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1)
            }
            Box(Modifier.width(5.dp).height(50.dp).background(fg, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.clientName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    apptBadges(a, info).takeIf { it.isNotEmpty() }?.let { Spacer(Modifier.width(6.dp)); Text(it.joinToString(" "), fontSize = 13.sp) }
                    ApptWaIcon(a)
                }
                Text(listOf(a.service, a.therapist, a.room).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                ApptNoShowTag(a, info)
                ApptExtrasLine(a)
                // En cabina: cuánto le falta, debajo (la etiqueta queda corta).
                if (a.status == AppointmentStatus.IN_ROOM) Text(apptStatusText(a, now, info).removePrefix("En cabina · ").replaceFirstChar { it.uppercase() },
                    fontSize = 12.sp, color = fg, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Pill(if (a.status == AppointmentStatus.IN_ROOM) AppointmentStatus.label(a.status) else apptStatusText(a, now, info), fg, bg)
        }
    }
}

/** Cuadrícula (computadora): una columna por terapeuta, cabina o día, con lo no laborable rayado. Las citas se arrastran. */
@Composable
private fun AgendaGrid(
    list: List<Appointment>, cols: List<AgendaCol>, colOf: (Appointment) -> Int, caption: String,
    info: com.vitrinapos.data.AgendaInfo, now: Long, nowCols: Set<Int>, showKind: Boolean, onOff: (SpaOff) -> Unit,
    onOpen: (Appointment) -> Unit, onMove: (Appointment, Int, Long) -> Unit,
) {
    // De la hora de abrir a la de cerrar del centro (o de 9 a 6), y más si hay citas fuera de eso.
    val st = LocalAppState.current.settings
    var first = (com.vitrinapos.data.Clock.parse(st.spaOpen) ?: (9 * 60)) / 60
    var last = ((com.vitrinapos.data.Clock.parse(st.spaClose) ?: (18 * 60)) + 59) / 60
    if (list.isNotEmpty()) {
        first = minOf(first, list.minOf { Time.local(it.startAt).hour })
        last = maxOf(last, list.maxOf { Time.local(it.end() - 1).hour } + 1)
    }
    val hours = (first until last.coerceAtMost(24)).toList()
    val rowH = 64.dp
    val hatch = AppTheme.extra.muted.copy(alpha = 0.16f)
    val offHatch = AppTheme.extra.warn.copy(alpha = 0.28f)
    val density = androidx.compose.ui.platform.LocalDensity.current
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Spacer(Modifier.width(56.dp))
            cols.forEach { c ->
                Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (c.avatar != null) { Avatar(c.avatar, 28.dp); Spacer(Modifier.width(8.dp)) }
                    Text(c.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    c.badge?.let { Spacer(Modifier.width(6.dp)); Pill(it, AppTheme.extra.ok, AppTheme.extra.okSoft) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState())) {
            Column {
                hours.forEach { h ->
                    Row(Modifier.height(rowH).fillMaxWidth().border(0.5.dp, AppTheme.extra.muted.copy(alpha = 0.15f))) {
                        Text(com.vitrinapos.data.Clock.label(h * 60), Modifier.width(56.dp).padding(6.dp), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().height(rowH * hours.size).padding(start = 56.dp)) {
                val colW = maxWidth / cols.size
                val colPx = with(density) { colW.toPx() }
                val rowPx = with(density) { rowH.toPx() }
                // Fuera del horario y almuerzo: rayado.
                cols.forEachIndexed { i, c ->
                    c.off.forEach { (a, b) ->
                        val top = (a.coerceAtLeast(first * 60) - first * 60) / 60f
                        val bottom = (b.coerceAtMost(hours.size * 60 + first * 60) - first * 60) / 60f
                        if (bottom > top) Box(
                            Modifier.offset(x = colW * i, y = rowH * top).width(colW).height(rowH * (bottom - top))
                                .hatched(hatch),
                        )
                    }
                }
                // Horas bloqueadas y vacaciones: rayado con lo que dicen (lo bloqueado se quita tocándolo).
                cols.forEachIndexed { i, c ->
                    c.offs.forEach { o ->
                        if (c.day == 0L || o.endAt <= c.day || o.startAt >= Time.addDays(c.day, 1)) return@forEach
                        val a = ((maxOf(o.startAt, c.day) - c.day) / MIN).toInt()
                        val b = ((minOf(o.endAt, Time.addDays(c.day, 1)) - c.day) / MIN).toInt()
                        val top = (a.coerceAtLeast(first * 60) - first * 60) / 60f
                        val bottom = (b.coerceAtMost(hours.size * 60 + first * 60) - first * 60) / 60f
                        if (bottom > top) Box(
                            Modifier.offset(x = colW * i, y = rowH * top).width(colW).height(rowH * (bottom - top))
                                .hatched(offHatch).clickable { onOff(o) }.testTag("bloqueo-${o.therapist}").padding(4.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            // Lo bloqueado de un rato, corto ("Bloqueado · Diligencia"); las vacaciones, con su fecha.
                            val tall = bottom - top >= 1.5f
                            Column(
                                Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, AppTheme.extra.warn.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val main = if (o.isLeave) (if (showKind) "🌴 " else "🚫 ") + SpaAgenda.text(o, showKind, now)
                                else "🚫 Bloqueado" + (if (o.reason.isNotBlank()) " · ${o.reason}" else "") + if (tall) " · ${SpaAgenda.hours(o)}" else ""
                                Text(main, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
                                    color = AppTheme.extra.warn, maxLines = if (tall) 3 else 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                if (o.isLeave || tall) Text(if (o.isLeave) (if (showKind) "Aprobado en Recursos Humanos" else "No se le pueden dar citas") else "Toca para quitarlo",
                                    fontSize = 10.sp, lineHeight = 13.sp, color = AppTheme.extra.muted, maxLines = 1)
                            }
                        }
                    }
                }
                list.forEach { a ->
                    val col = colOf(a).coerceIn(0, cols.size - 1)
                    val t = Time.local(a.startAt)
                    val top = (t.hour - first) + t.minute / 60f
                    val (fg, bg) = apptStyle(a)
                    var drag by remember(a.id, a.startAt, a.therapist, a.room) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                    val movable = a.status != AppointmentStatus.DONE
                    Row(
                        Modifier.offset(x = colW * col + 4.dp, y = rowH * top + 2.dp)
                            .offset { androidx.compose.ui.unit.IntOffset(drag.x.toInt(), drag.y.toInt()) }
                            .width(colW - 8.dp).height((rowH * (a.minutes / 60f) - 4.dp).coerceAtLeast(28.dp))
                            .then(if (drag != androidx.compose.ui.geometry.Offset.Zero) Modifier.zIndexTop() else Modifier)
                            .clip(RoundedCornerShape(10.dp)).background(bg).border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .then(
                                if (movable) Modifier.pointerInput(a.id, a.startAt, a.therapist, a.room) {
                                    detectDragGestures(
                                        onDragEnd = {
                                            val dCol = kotlin.math.round(drag.x / colPx).toInt().coerceIn(-col, cols.size - 1 - col)
                                            val dMin = (kotlin.math.round(drag.y / rowPx * 4) * 15).toLong()
                                            drag = androidx.compose.ui.geometry.Offset.Zero
                                            if (dCol != 0 || dMin != 0L) onMove(a, dCol, dMin)
                                        },
                                        onDragCancel = { drag = androidx.compose.ui.geometry.Offset.Zero },
                                    ) { change, amount -> change.consume(); drag += amount }
                                } else Modifier,
                            )
                            .clickable { onOpen(a) },
                    ) {
                        // La franja del color del estado.
                        Box(Modifier.width(5.dp).fillMaxHeight().background(fg))
                        Column(Modifier.weight(1f).padding(start = 7.dp, end = 6.dp, top = 5.dp, bottom = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${Time.time(a.startAt)} · ${a.clientName}", fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 16.sp,
                                    color = if (a.status == AppointmentStatus.PENDING) MaterialTheme.colorScheme.onSurface else fg,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                apptBadges(a, info).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" "), fontSize = 11.sp, maxLines = 1) }
                                ApptWaIcon(a)
                            }
                            // Extras (95): en una cita corta van junto al servicio; si cabe, en su línea.
                            val extra = com.vitrinapos.data.SpaExtras.agendaText(a).takeIf { a.minutes < 75 }?.let { " $it" }.orEmpty()
                            Text(listOf(a.service + extra, a.room).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (a.minutes >= 75) ApptExtrasLine(a, 11.sp, MaterialTheme.colorScheme.onSurface)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(apptStatusText(a, now, info), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                                    color = if (a.status in setOf(AppointmentStatus.IN_ROOM, AppointmentStatus.NO_SHOW)) fg else AppTheme.extra.muted,
                                    fontWeight = if (a.status == AppointmentStatus.IN_ROOM) FontWeight.Bold else FontWeight.Normal)
                                // Masajes (94): "Faltó N veces" al lado del estado (la tarjeta de 1 hora no tiene otra línea).
                                info.noShows[a.id]?.let { Spacer(Modifier.width(4.dp)); NoShowPill(it) }
                            }
                        }
                    }
                }
                // La línea roja de "ahora" (en la semana, solo en la columna de hoy).
                val nm = Time.local(now).let { it.hour * 60 + it.minute }
                if (nowCols.isNotEmpty() && nm >= first * 60 && nm < (first + hours.size) * 60) {
                    val y = rowH * ((nm - first * 60) / 60f)
                    nowCols.forEach { i -> Box(Modifier.offset(x = colW * i, y = y - 1.dp).width(colW).height(2.dp).background(AppTheme.extra.danger).zIndex(5f).testTag("ahora")) }
                }
            }
            val nm = Time.local(now).let { it.hour * 60 + it.minute }
            if (nowCols.isNotEmpty() && nm >= first * 60 && nm < (first + hours.size) * 60) {
                Text(hhmm(now), Modifier.offset(x = 4.dp, y = rowH * ((nm - first * 60) / 60f) - 9.dp).zIndex(6f).clip(RoundedCornerShape(6.dp)).background(AppTheme.extra.danger)
                    .padding(horizontal = 6.dp, vertical = 1.dp), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Column(Modifier.padding(vertical = 6.dp)) {
            AgendaLegend()
            Text(caption, fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Bloquear horas de un terapeuta (por un rato o todo el día): no se le dan citas ni se ofrecen en la página de reservas. */
@Composable
private fun BlockHoursSheet(day: Long, staff: List<String>, preset: String?, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var who by remember { mutableStateOf(preset ?: staff.firstOrNull()) }
    var date by remember { mutableStateOf(day) }
    var cal by remember { mutableStateOf(false) }
    var allDay by remember { mutableStateOf(false) }
    var fromText by remember { mutableStateOf("2:00 pm") }
    var toText by remember { mutableStateOf("4:00 pm") }
    var reason by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val a = parseTime(fromText); val b = parseTime(toText)
    val ok = !busy && who != null && (allDay || (a != null && b != null && b > a))
    com.vitrinapos.ui.components.AdaptiveSheet(onDismiss = onDismiss, tag = "hoja-bloquear") { phone ->
        com.vitrinapos.ui.components.SheetTitle("Bloquear horas", onDismiss)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            com.vitrinapos.ui.components.DropdownField("Terapeuta", who, staff, { it }, { who = it }, noneLabel = null)
            com.vitrinapos.ui.components.SelectField("Día", "${Time.weekday(date)} ${Time.shortDate(date)}") { cal = true }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                com.vitrinapos.ui.components.FlatFilterChip(selected = allDay, onClick = { allDay = !allDay }, label = { Text("Todo el día") }, shape = RoundedCornerShape(10.dp))
            }
            if (!allDay) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(fromText, { fromText = it }, "Desde", Modifier.weight(1f), error = if (a == null) "Ej. 2:00 pm" else null)
                TextInput(toText, { toText = it }, "Hasta", Modifier.weight(1f), error = if (b == null) "Ej. 4:00 pm" else if (a != null && b <= a) "Después de \"Desde\"" else null)
            }
            TextInput(reason, { reason = it }, "Motivo (opcional)")
            Text("Sale rayado en la agenda y no se ofrece en la página de reservas. Se quita tocándolo.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        com.vitrinapos.ui.components.SheetButtons(phone, secondary = { m -> OutlinedButton(onClick = onDismiss, modifier = m, shape = RoundedCornerShape(12.dp)) { Text("Cancelar") } }) { m ->
            Button(enabled = ok, onClick = {
                val t = who ?: return@Button
                val start = if (allDay) date else date + (a ?: return@Button)
                val end = if (allDay) Time.addDays(date, 1) else date + (b ?: return@Button)
                busy = true
                scope.launch {
                    runCatching {
                        app.repo.saveSpaBlock(t, start, end, reason)
                        app.repo.appointmentsBetween(Time.startOfDay(start), Time.addDays(Time.startOfDay(start), 1))
                            .count { it.therapist == t && it.startAt < end && it.end() > start && it.status !in setOf(AppointmentStatus.CANCELLED, AppointmentStatus.NO_SHOW, AppointmentStatus.DONE) }
                    }.onSuccess { n -> app.toast("Horas bloqueadas" + if (n > 0) " · ojo: $t tiene $n ${if (n == 1) "cita" else "citas"} a esas horas" else ""); onDismiss() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            }, modifier = m.testTag("bloquear"), shape = RoundedCornerShape(12.dp)) { Text("Bloquear", fontWeight = FontWeight.Bold) }
        }
    }
    if (cal) com.vitrinapos.ui.components.DatePickerDialog("¿Qué día?", Time.local(date).date, { cal = false }, future = true) { d -> date = Time.startOfDay(d); cal = false }
}

/** Rayado diagonal para lo que no es horario de trabajo. */
private fun Modifier.hatched(color: Color): Modifier = this.drawBehind {
    drawRect(color.copy(alpha = color.alpha * 0.35f))
    val step = 12.dp.toPx()
    clipRect {
        var x = -size.height
        while (x < size.width) {
            drawLine(color, androidx.compose.ui.geometry.Offset(x, size.height), androidx.compose.ui.geometry.Offset(x + size.height, 0f), strokeWidth = 1.5.dp.toPx())
            x += step
        }
    }
}

private fun Modifier.zIndexTop(): Modifier = this.zIndex(10f)

/** Panel del día (computadora): citas, cabinas libres, por confirmar mañana, cumpleaños y paquetes por renovar. */
@Composable
private fun AgendaSidePanel(modifier: Modifier) {
    val app = LocalAppState.current
    val version by app.repo.agendaVersion.collectAsState()
    val uses by app.repo.recentSessionUses.collectAsState()
    val t by produceState<com.vitrinapos.data.SpaToday?>(null, version, uses) { value = app.repo.spaToday() }
    val x = t ?: return
    Column(modifier.touchVerticalScroll(rememberScrollState()).padding(end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppCard(Modifier.weight(1f)) {
                Text("Citas hoy", fontSize = 12.sp, color = AppTheme.extra.muted)
                Text("${x.appointments}", fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
            }
            AppCard(Modifier.weight(1f)) {
                Text("Cabinas libres", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${x.roomsFree} de ${x.rooms}", fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
            }
        }
        AppCard {
            Text("Por confirmar mañana", fontWeight = FontWeight.Bold)
            Text(if (x.toConfirmTomorrow == 0) "Nada pendiente" else "${x.toConfirmTomorrow} ${if (x.toConfirmTomorrow == 1) "cita" else "citas"} · envía el recordatorio por WhatsApp",
                fontSize = 13.sp, color = AppTheme.extra.muted)
            if (x.toConfirmTomorrow > 0) Button(onClick = { app.open(Screen.AgendaReminders) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(12.dp)) {
                Text("Enviar recordatorios")
            }
        }
        AppCard {
            Text("Cumpleaños esta semana", fontWeight = FontWeight.Bold)
            if (x.birthdays.isEmpty()) Text("Ninguno", fontSize = 13.sp, color = AppTheme.extra.muted)
            x.birthdays.take(6).forEach { (c, d) ->
                Row(Modifier.fillMaxWidth().clickable { app.open(Screen.ClientDetail(c.id)) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("🎂 ${c.name}", fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (d == Time.startOfDay()) "hoy" else Time.weekday(d), fontSize = 12.sp, color = AppTheme.extra.muted)
                }
            }
        }
        AppCard(Modifier.fillMaxWidth(), onClick = { app.open(Screen.Spa) }) {
            Text("Paquetes por renovar", fontWeight = FontWeight.Bold)
            Text(if (x.toRenew.isEmpty()) "Nadie por ahora" else "${x.toRenew.size} ${if (x.toRenew.size == 1) "cliente" else "clientes"} con 1 sesión o menos",
                fontSize = 13.sp, color = AppTheme.extra.muted)
            x.toRenew.take(3).forEach { (c, _) -> Text("· ${c.name}", fontSize = 13.sp, maxLines = 1) }
        }
    }
}

/** Nueva cita o cambiar una. [copyOf]: una cita nueva con todo lo de esa ("Otra fecha…" al terminar una cita). */
@Composable
fun AppointmentFormScreen(id: Long?, clientId: Long?, packageId: Long?, day: Long?, copyOf: Long? = null) {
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
    var dateCal by remember { mutableStateOf(false) }
    var time by remember { mutableStateOf("10:00") }
    var minutes by remember { mutableStateOf(60) }
    // Extras (95): los marcados y los que ya tenía la cita (con su precio de ese día). [minutes] es lo del servicio.
    var extras by remember { mutableStateOf(emptySet<Long>()) }
    var hadExtras by remember { mutableStateOf(emptyList<com.vitrinapos.data.ApptExtra>()) }
    val extraDefs = rememberSpaExtras()
    var note by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // Repetir: cada [every] semanas, [times] citas en total (contando esta).
    var repeat by remember { mutableStateOf(false) }
    var every by remember { mutableStateOf(1) }
    var times by remember { mutableStateOf(4) }
    val packs by produceState(emptyList<com.vitrinapos.db.ClientPackage>(), client?.id) {
        value = client?.let { c -> app.repo.packagesOfClient(c.id).filter { it.status == SpaStatus.OK && it.used < it.sessions && ((it.expiresAt ?: 0) == 0L || it.expiresAt!! > Time.now()) } } ?: emptyList()
    }
    LaunchedEffect(id, copyOf) {
        val a = (id ?: copyOf)?.let { app.repo.appointment(it) } ?: return@LaunchedEffect
        client = a.clientId?.let { c -> app.repo.clientById(c) }; name = a.clientName; phone = a.phone; pack = a.packageId; productId = a.productId
        service = a.service; therapist = a.therapist; room = a.room; date = Time.startOfDay(a.startAt); time = Time.time(a.startAt).let { hhmm(a.startAt) }
        minutes = a.minutes.toInt() - com.vitrinapos.data.SpaExtras.minutes(a); note = a.note
        hadExtras = com.vitrinapos.data.SpaExtras.of(a); extras = hadExtras.map { it.id }.toSet()
        // Copia de otra cita: el día que se pidió (de entrada, una semana después) y sin su nota.
        if (id == null) { date = day ?: Time.addDays(Time.startOfDay(a.startAt), 7); note = "" }
    }
    LaunchedEffect(packs) {
        // Con un paquete elegido (o uno solo), el servicio es ese paquete.
        val p = packs.firstOrNull { it.id == pack } ?: packs.singleOrNull()?.takeIf { pack == null && id == null }
        if (p != null) { pack = p.id; productId = p.productId; service = p.name }
    }
    val services = products.filter { it.isService == 1L && it.active == 1L }
    val parsed = parseTime(time)
    // Quien tiene esas horas bloqueadas o está de vacaciones sale apagado, con el motivo.
    val blockTick by app.repo.spaBlockTick.collectAsState()
    val showKind = seesLeaveKind()
    val startAt = parsed?.let { date + it }
    val chosenExtras = com.vitrinapos.data.SpaExtras.pick(com.vitrinapos.data.SpaExtras.forService(extraDefs, productId), hadExtras, extras)
    val total = minutes + com.vitrinapos.data.SpaExtras.minutes(chosenExtras)
    val offs by produceState(emptyList<SpaOff>(), startAt, total, blockTick) { value = startAt?.let { app.repo.spaOff(it, it + total * MIN) } ?: emptyList() }
    val offOf = offs.groupBy { it.therapist }.mapValues { it.value.first() }
    val ok = !busy && name.isNotBlank() && service.isNotBlank() && parsed != null && therapist !in offOf
    fun save() {
        val start = date + (parsed ?: return)
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                val op = Op.SaveAppointment(id, client?.id, name, phone, productId, service, pack, therapist, room, start, total, note, extras = chosenExtras)
                app.repo.saveAppointment(op)
                // Repetir: las demás, una por una (las que no caben se dicen).
                if (id == null && repeat && times > 1) app.repo.scheduleRepeats(op, firstWeeks = every, everyWeeks = every, count = times - 1, fallback = false) else null
            }.onSuccess { r -> app.toast(if (r == null) "Cita guardada" else repeatText(r, 1)); app.back() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (id == null) "Nueva cita" else "Cambiar cita", onBack = { app.back() }) {
            TextButton(enabled = ok, onClick = ::save) { Text("Guardar") }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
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
            // Masajes (94): "Faltó N veces" si el cliente llegó al número de la regla de Reservas en línea.
            NoShowFormTag(client?.id, client?.phone ?: phone)
            SectionTitle("Servicio")
            if (packs.isNotEmpty()) {
                Text("Paquetes del cliente", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    packs.forEach { p ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = pack == p.id, onClick = { pack = p.id; productId = p.productId; service = p.name; minutesIn(p.name)?.let { minutes = it } },
                            label = { Text("${p.name} · quedan ${p.sessions - p.used}") }, shape = RoundedCornerShape(10.dp))
                    }
                }
            }
            Text(if (packs.isNotEmpty()) "O un servicio suelto (se cobra al terminar)" else "Servicio (se cobra al terminar)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                services.filter { it.sessions == 0L }.forEach { p ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = pack == null && productId == p.id, onClick = { pack = null; productId = p.id; service = p.name; minutesIn(p.name)?.let { minutes = it } },
                        label = { Text("${p.name} · ${Money.format(p.price, app.settings.currencySymbol)}") }, shape = RoundedCornerShape(10.dp))
                }
            }
            ApptExtrasPicker(com.vitrinapos.data.SpaExtras.forService(extraDefs, productId), hadExtras, extras, { extras = it }, minutes,
                if (pack != null) 0 else products.firstOrNull { it.id == productId }?.price ?: 0, pack != null)
            SectionTitle("Cuándo")
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (0..6).forEach { i ->
                    val d = Time.addDays(Time.startOfDay(), i)
                    com.vitrinapos.ui.components.FlatFilterChip(selected = date == d, onClick = { date = d }, label = { Text(when (i) { 0 -> "Hoy"; 1 -> "Mañana"; else -> "${Time.weekday(d).take(3)} ${Time.shortDate(d)}" }) }, shape = RoundedCornerShape(10.dp))
                }
                // Otro día: el calendario.
                val other = date.takeIf { d -> (0..6).none { Time.addDays(Time.startOfDay(), it) == d } }
                com.vitrinapos.ui.components.FlatFilterChip(selected = other != null, onClick = { dateCal = true }, shape = RoundedCornerShape(10.dp), modifier = Modifier.testTag("calendario-cita"),
                    label = { Text(other?.let { "📅 ${Time.weekday(it).take(3)} ${Time.shortDate(it)}" } ?: "📅 Otro día") })
            }
            if (dateCal) com.vitrinapos.ui.components.DatePickerDialog("¿Qué día es la cita?", Time.local(date).date, { dateCal = false }, future = true,
                min = Time.local(Time.now()).date) { d -> date = Time.startOfDay(d); dateCal = false }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(time, { time = it }, "Hora (ej. 2:30 pm)", Modifier.weight(1f), error = if (parsed == null) "Escribe la hora como 10:00 o 2:30 pm" else null)
                Row(Modifier.weight(1.4f).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(30, 45, 60, 90, 120).forEach { m -> com.vitrinapos.ui.components.FlatFilterChip(selected = minutes == m, onClick = { minutes = m }, label = { Text("$m min") }, shape = RoundedCornerShape(10.dp)) }
                }
            }
            SectionTitle("Terapeuta y cabina")
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                app.repo.therapists().forEach { t ->
                    val off = offOf[t.name]
                    com.vitrinapos.ui.components.FlatFilterChip(selected = therapist == t.name, enabled = off == null || therapist == t.name, onClick = { therapist = if (therapist == t.name) "" else t.name },
                        label = { Text(if (off == null) t.name else "${t.name} · ${SpaAgenda.short(off, showKind)}") }, shape = RoundedCornerShape(10.dp))
                }
            }
            if (offs.isNotEmpty()) AppCard(Modifier.fillMaxWidth(), color = AppTheme.extra.warnSoft) {
                Text(offs.distinctBy { it.therapist }.joinToString(" y ") { SpaAgenda.text(it, showKind) } + ".", fontSize = 13.sp, color = AppTheme.extra.warn)
            }
            if (rooms.isNotEmpty()) Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rooms.forEach { r -> com.vitrinapos.ui.components.FlatFilterChip(selected = room == r, onClick = { room = if (room == r) "" else r }, label = { Text(r) }, shape = RoundedCornerShape(10.dp)) }
            }
            TextInput(note, { note = it }, "Nota (opcional)")
            if (id == null) RepeatRow(repeat, { repeat = it }, every, { every = it }, times, { times = it }, "Cada $every ${if (every == 1) "semana" else "semanas"} · $times citas (contando esta)")
            Button(enabled = ok, onClick = ::save, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Text(if (busy) "Guardando…" else "Guardar cita", fontWeight = FontWeight.Bold)
            }
        }
    }
    if (pick) ClientPickerDialog(clients, onPick = { c -> client = c; name = c?.name ?: ""; phone = c?.phone ?: ""; pack = null; pick = false },
        onNew = { pick = false; app.open(Screen.ClientForm()) }, onDismiss = { pick = false })
}

/** "Repetir": encendido, cada 1 / 2 / 4 semanas y cuántas citas. */
@Composable
private fun RepeatRow(on: Boolean, onOn: (Boolean) -> Unit, every: Int, onEvery: (Int) -> Unit, times: Int, onTimes: (Int) -> Unit, summary: String) {
    Column(Modifier.fillMaxWidth().testTag("repetir"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().clickable { onOn(!on) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Repetir", fontWeight = FontWeight.Bold)
                Text(summary, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            androidx.compose.material3.Switch(checked = on, onCheckedChange = onOn)
        }
        if (on) Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(1, 2, 4).forEach { w ->
                com.vitrinapos.ui.components.FlatFilterChip(selected = every == w, onClick = { onEvery(w) }, label = { Text("Cada $w ${if (w == 1) "semana" else "semanas"}") }, shape = RoundedCornerShape(10.dp))
            }
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = { onTimes((times - 1).coerceAtLeast(2)) }) { Text("−", fontSize = 18.sp) }
            Text("$times citas", fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { onTimes((times + 1).coerceAtMost(12)) }) { Text("+", fontSize = 18.sp) }
        }
    }
}

/** "Se agendaron 4 citas" y, si alguna no cupo, cuál y por qué. [already]: las que ya se habían agendado antes (la primera). */
fun repeatText(r: com.vitrinapos.data.RepeatResult, already: Int = 0): String {
    val n = r.created.size + already
    val ok = if (n == 1) "Se agendó 1 cita" else "Se agendaron $n citas"
    if (r.failed.isEmpty()) return ok
    return ok + ". No cupo: " + r.failed.joinToString("; ") { (d, why) -> "${Time.weekday(d)} ${Time.shortDate(d)} ($why)" }
}

/** "Relajante 90 min" → 90. */
private fun minutesIn(name: String): Int? = Regex("(\\d{2,3})\\s*min").find(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 15..240 }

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
    var tip by remember { mutableStateOf<Long?>(null) }
    // Al terminar: "¿Agendamos la próxima?" y, al cerrarla, lo que seguía (el ticket de la sesión o cobrar).
    var askNext by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Masajes (96): antes, "Notas de la sesión".
    var askNotes by remember { mutableStateOf(false) }
    fun set(status: String, then: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.setAppointmentStatus(id, status, if (status == AppointmentStatus.DONE) tip ?: 0 else 0) }
                .onSuccess { useId ->
                    busy = false
                    if (status == AppointmentStatus.DONE) { askNotes = true; askNext = { if (useId > 0) app.open(Screen.SessionTicket(useId)); then?.invoke() } }
                }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cita", subtitle = a?.let { "${Time.weekday(it.startAt)} ${Time.longDate(it.startAt)}" }, onBack = { app.back() }) {
            if (a != null && a!!.status != AppointmentStatus.DONE) TextButton(onClick = { app.open(Screen.AppointmentForm(id)) }) { Text("Cambiar") }
        }
        val x = a ?: return@Column
        val (fg, bg) = apptColorsOf(x)
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${Time.time(x.startAt)} a ${Time.time(x.end())}", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Text("${x.minutes} min", fontSize = 13.sp, color = AppTheme.extra.muted)
                    }
                    Pill(apptLabelOf(x), fg, bg)
                }
                Spacer(Modifier.height(8.dp)); Divider(); Spacer(Modifier.height(8.dp))
                Text(x.clientName, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = if (x.clientId != null) Modifier.clickable { app.open(Screen.ClientDetail(x.clientId!!)) } else Modifier)
                if (x.phone.isNotBlank()) Text(x.phone, fontSize = 13.sp, color = AppTheme.extra.muted)
                Text(x.service + if (x.packageId != null) " · con paquete" else "", fontSize = 14.sp)
                ApptExtrasLine(x, 13.sp)
                Text(listOf(x.therapist, x.room).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Sin terapeuta ni cabina" }, fontSize = 13.sp, color = AppTheme.extra.muted)
                if (x.note.isNotBlank()) Text("Nota: ${x.note}", fontSize = 13.sp)
                ApptWaLine(x)
            }
            client?.healthNotes?.takeIf { it.isNotBlank() }?.let {
                AppCard(color = AppTheme.extra.warnSoft) { Text("⚠ Antes de empezar: $it", fontSize = 13.sp, color = AppTheme.extra.warn) }
            }
            LastSessionCard(x)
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
                // Propina para el terapeuta (sale en su reporte del mes).
                if (x.therapist.isNotBlank() && x.status in setOf(AppointmentStatus.ARRIVED, AppointmentStatus.IN_ROOM))
                    com.vitrinapos.ui.components.MoneyInput(tip, { tip = it }, "Propina para ${x.therapist} (opcional)")
                // Terminar: con paquete, usa la sesión y sale el ticket; sin paquete, se cobra el servicio en Vender. Los extras (95)
                // se cobran siempre, cada uno en su línea.
                val product = x.productId?.let { pid -> app.repo.products.collectAsState().value.firstOrNull { it.id == pid } }
                val withExtras = apptFinishText(x, product, app.settings.currencySymbol)
                if (x.packageId != null) OutlinedButton(enabled = !busy, onClick = { set(AppointmentStatus.DONE) { if (withExtras != null) chargeAppointment(app, x, product, client) } },
                    modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Text(withExtras ?: "Terminar y usar la sesión")
                } else {
                    OutlinedButton(enabled = !busy, onClick = {
                        set(AppointmentStatus.DONE) { chargeAppointment(app, x, product, client) }
                    }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                        Text(withExtras ?: if (product != null) "Terminar y cobrar ${Money.format(product.price, app.settings.currencySymbol)}" else "Terminar")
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
            if (x.status == AppointmentStatus.DONE && x.tip > 0) Text("Propina para ${x.therapist}: ${Money.format(x.tip, app.settings.currencySymbol)}", fontSize = 13.sp, color = AppTheme.extra.muted)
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
    val after = askNext
    if (after != null && a != null && askNotes) SessionNotesSheet(a!!) { askNotes = false }
    else if (after != null && a != null) NextAppointmentSheet(a!!) { askNext = null; after() }
}

/**
 * "¿Agendamos la próxima?" al terminar una cita: en 1, 2 o 4 semanas con la misma terapeuta, hora y cabina (si a esa hora no
 * se puede, la primera libre de ese día, y lo dice), "Otra fecha…" (Nueva cita con todo lleno) o "Repetir" varias de una vez
 * (de entrada, las sesiones que le quedan en el paquete). En el celular sale como una hoja de abajo.
 */
@Composable
fun NextAppointmentSheet(a: Appointment, onClose: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val weeks = listOf(1, 2, 4)
    val pack by produceState<com.vitrinapos.db.ClientPackage?>(null, a.packageId) { value = a.packageId?.let { app.repo.packageById(it) } }
    val left = pack?.let { (it.sessions - it.used).toInt().coerceAtLeast(0) }
    val slots by produceState<Map<Int, com.vitrinapos.data.NextSlot?>>(emptyMap(), a.id) { value = weeks.associateWith { app.repo.proposeNext(a.id, it) } }
    var pick by remember { mutableStateOf(1) }
    var repeat by remember { mutableStateOf(false) }
    var times by remember(left) { mutableStateOf((left ?: 4).coerceIn(2, 12)) }
    var busy by remember { mutableStateOf(false) }
    fun weeksText(w: Int) = if (w == 1) "1 semana" else "$w semanas"
    com.vitrinapos.ui.components.AdaptiveSheet(onDismiss = onClose, width = 480.dp, maxHeight = 680.dp, tag = "hoja-proxima") { phone ->
        com.vitrinapos.ui.components.SheetTitle("¿Agendamos la próxima?", onClose,
            subtitle = listOfNotNull(a.clientName, a.service, left?.let { "le ${if (it == 1) "queda 1 sesión" else "quedan $it sesiones"} del paquete" }).joinToString(" · "),
            // En el celular no cabe en una línea: baja a dos en vez de cortarse.
            subtitleLines = 2)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            weeks.forEach { w ->
                val sl = slots[w]
                val at = sl?.startAt
                val on = pick == w
                val line = when {
                    sl == null -> "Buscando…"
                    at == null -> "${Time.weekday(sl.day)} ${Time.shortDate(sl.day)} · ${sl.why}"
                    else -> "${Time.weekday(at)} ${Time.shortDate(at)} · ${Time.time(at)}" + listOf(sl.therapist, sl.room).filter { it.isNotBlank() }.joinToString("") { " · $it" } +
                        if (!sl.exact) " (${sl.why})" else ""
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent)
                        .border(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(12.dp))
                        .clickable(enabled = at != null || repeat) { pick = w }.testTag("proxima-$w").padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("En ${weeksText(w)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(line, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                    }
                    if (at != null) Text(if (on) "✓ libre" else "libre", fontSize = 12.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp))
                    .clickable { app.open(Screen.AppointmentForm(copyOf = a.id, day = Time.addDays(Time.startOfDay(a.startAt), 7))); onClose() }
                    .testTag("proxima-otra").padding(horizontal = 12.dp, vertical = 11.dp),
            ) { Text("Otra fecha…", fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            RepeatRow(repeat, { repeat = it }, pick, { pick = it }, times, { times = it },
                "Cada ${weeksText(pick)} · $times citas" + if (left != null && times == left.coerceIn(2, 12)) " (las sesiones que le quedan)" else "")
        }
        com.vitrinapos.ui.components.SheetButtons(phone, secondary = { m -> OutlinedButton(onClick = onClose, modifier = m, shape = RoundedCornerShape(12.dp)) { Text("Ahora no") } }) { m ->
            val chosen = slots[pick]
            Button(enabled = !busy && (repeat || chosen?.startAt != null), onClick = {
                busy = true
                // Con el paquete si todavía le quedan sesiones; si no, el servicio suelto (se cobra al terminar).
                val keepPack = a.packageId != null && (left ?: 0) > 0
                val base = Op.SaveAppointment(null, a.clientId, a.clientName, a.phone, a.productId, a.service, a.packageId.takeIf { keepPack }, a.therapist, a.room, a.startAt, a.minutes.toInt(),
                    extras = com.vitrinapos.data.SpaExtras.of(a))
                scope.launch {
                    runCatching {
                        if (repeat) repeatText(app.repo.scheduleRepeats(base, firstWeeks = pick, everyWeeks = pick, count = times, fallback = true))
                        else {
                            val at = chosen?.startAt ?: throw com.vitrinapos.data.RuleException("Ese día no hay hora libre")
                            app.repo.saveAppointment(base.copy(startAt = at, room = chosen.room))
                            "Cita agendada: ${Time.weekday(at)} ${Time.shortDate(at)} a las ${Time.time(at)}"
                        }
                    }.onSuccess { app.toast(it); onClose() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo agendar") }
                }
            }, modifier = m.testTag("agendar-proxima"), shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Agendando…" else "Agendar", fontWeight = FontWeight.Bold) }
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
    // Las comisiones de los terapeutas vienen en el plan Masajes y en Masajes Pro.
    val withCommission = app.planHas("comisiones")
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Terapeutas", fontWeight = FontWeight.Bold)
                Text(if (list.isEmpty()) "Sin configurar: se usan los usuarios, sin comisión" else list.joinToString(" · ") { t ->
                    val (a, b) = t.start to t.end
                    t.name + (if (withCommission) " ${t.pct} %" else "") + if (a != null && b != null) " (${com.vitrinapos.data.Clock.label(a)}–${com.vitrinapos.data.Clock.label(b)})" else ""
                }, fontSize = 12.sp, color = AppTheme.extra.muted)
                val st = app.settings
                if (st.spaOpen.isNotBlank() || st.spaBuffer > 0) Text(
                    listOfNotNull(
                        com.vitrinapos.data.Clock.parse(st.spaOpen)?.let { o -> com.vitrinapos.data.Clock.parse(st.spaClose)?.let { c -> "Centro de ${com.vitrinapos.data.Clock.label(o)} a ${com.vitrinapos.data.Clock.label(c)}" } },
                        st.spaBuffer.takeIf { it > 0 }?.let { "$it min entre citas" },
                    ).joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (app.can(Permission.SETTINGS)) Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { edit = true }) { Text("Cambiar") }
                TextButton(onClick = { app.open(Screen.SpaSetup) }) { Text("Horario y servicios") }
            }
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
                if (withCommission) Column(horizontalAlignment = Alignment.End) {
                    Text(Money.format(r.commission + r.tips, sym), fontWeight = FontWeight.Bold)
                    Text("comisión ${r.pct} %" + if (r.tips > 0) " + propinas ${Money.format(r.tips, sym)}" else "", fontSize = 11.sp, color = AppTheme.extra.muted)
                }
            }
        }
    }
    if (edit) {
        val users by app.repo.users.collectAsState()
        // Su ficha de empleado (Recursos Humanos): solo con el módulo en el plan.
        val hr = app.planHas(com.vitrinapos.data.PlanModules.HR)
        val leaves by app.repo.leavesFlow.collectAsState(emptyList())
        val upcoming by app.repo.agendaVersion.collectAsState()
        val showKind = seesLeaveKind()
        var see by remember { mutableStateOf<List<Appointment>?>(null) }
        val rows = remember {
            androidx.compose.runtime.mutableStateListOf<Therapist>().apply {
                addAll(list.ifEmpty { users.filter { it.active == 1L }.map { Therapist(it.name, 0) } })
            }
        }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { edit = false },
            title = { Text("Terapeutas y comisión") },
            text = {
                Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("La comisión es el % del valor de cada sesión que da (del paquete, su precio entre las sesiones).", fontSize = 12.sp, color = AppTheme.extra.muted)
                    rows.forEachIndexed { i, t ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextInput(t.name, { rows[i] = rows[i].copy(name = it) }, "Nombre", Modifier.weight(1.4f))
                            TextInput(t.pct.toString(), { v -> rows[i] = rows[i].copy(pct = v.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 100) ?: 0) }, "%", Modifier.weight(0.7f),
                                keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                            IconButton(onClick = { rows.removeAt(i) }) { Text("✕") }
                        }
                        TherapistHours(t) { rows[i] = it }
                        if (hr) {
                            com.vitrinapos.ui.components.DropdownField("Su ficha de empleado (Recursos Humanos)", users.firstOrNull { it.id == t.userId },
                                users.filter { it.active == 1L || it.id == t.userId }, { it.name }, { u -> rows[i] = rows[i].copy(userId = u?.id) }, noneLabel = "Sin ficha")
                            if (t.userId != null) TherapistLeaves(t, leaves, upcoming, showKind) { see = it }
                        }
                        if (i < rows.size - 1) Divider()
                    }
                    TextButton(onClick = { rows.add(Therapist("", 0)) }) { Text("+ Agregar terapeuta") }
                }
            },
            confirmButton = {
                com.vitrinapos.ui.components.EnterButton(onClick = {
                    scope.launch { app.repo.updateSettings { it.copy(spaTherapists = Therapists.format(rows)) }; edit = false; app.toast("Terapeutas guardados") }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { edit = false }) { Text("Cancelar") } },
        )
        // "Ver y moverlas": las citas que tiene en sus vacaciones (se abren para cambiarlas).
        see?.let { list ->
            com.vitrinapos.ui.components.AppAlertDialog(
                onDismissRequest = { see = null },
                title = { Text("Citas para mover") },
                text = {
                    Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { a -> AppointmentCard(a) { see = null; edit = false; app.open(Screen.AppointmentDetail(a.id)) } }
                    }
                },
                confirmButton = { TextButton(onClick = { see = null }) { Text("Cerrar") } },
            )
        }
    }
}

/**
 * Debajo de su ficha: sus vacaciones o permisos aprobados que vienen ("🌴 Vacaciones aprobadas: 10 al 14 dic") y, si ya
 * tenía citas esos días, "⚠ Tiene 2 citas esos días: Ver y moverlas".
 */
@Composable
private fun TherapistLeaves(t: Therapist, leaves: List<com.vitrinapos.db.Vacation>, upcoming: List<Appointment>, showKind: Boolean, onSee: (List<Appointment>) -> Unit) {
    val today = Time.local(Time.now()).date.toString()
    val mine = leaves.filter { it.userId == t.userId && it.status == com.vitrinapos.data.Hr.APPROVED && it.toDay >= today }.sortedBy { it.fromDay }
    Text("Sus vacaciones y permisos aprobados no dejan darle citas.", fontSize = 12.sp, color = AppTheme.extra.muted)
    if (mine.isEmpty()) return
    fun day(d: String) = runCatching { Time.startOfDay(kotlinx.datetime.LocalDate.parse(d)) }.getOrNull()
    val ranges = mine.mapNotNull { l -> day(l.fromDay)?.let { a -> day(l.toDay)?.let { b -> Triple(l, a, Time.addDays(b, 1)) } } }
    val clash = upcoming.filter { a ->
        a.therapist == t.name && a.status !in setOf(AppointmentStatus.CANCELLED, AppointmentStatus.NO_SHOW, AppointmentStatus.DONE) &&
            ranges.any { (_, from, to) -> a.startAt < to && a.end() > from }
    }.sortedBy { it.startAt }
    AppCard(color = AppTheme.extra.warnSoft, modifier = Modifier.fillMaxWidth()) {
        ranges.forEach { (l, from, to) ->
            val span = if (l.fromDay == l.toDay) Time.shortDate(from) else "${Time.local(from).dayOfMonth} al ${Time.shortDate(to - 1)}"
            Text(if (showKind) "🌴 ${com.vitrinapos.data.Hr.leaveLabel(l.kind)} aprobadas: $span".replace("Licencia médica aprobadas", "Licencia médica aprobada").replace("Permiso personal aprobadas", "Permiso personal aprobado")
                else "🚫 No disponible: $span", fontSize = 12.sp, color = AppTheme.extra.warn)
        }
        if (clash.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("⚠ Tiene ${clash.size} ${if (clash.size == 1) "cita" else "citas"} esos días: ", fontSize = 12.sp, color = AppTheme.extra.warn)
            Text(if (clash.size == 1) "Ver y moverla" else "Ver y moverlas", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { onSee(clash) }.testTag("ver-y-moverlas"))
        }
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
