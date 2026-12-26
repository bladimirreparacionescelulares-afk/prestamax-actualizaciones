package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AgendaInfo
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.MyAppt
import com.vitrinapos.data.MyDay
import com.vitrinapos.data.Time
import com.vitrinapos.data.myDay
import com.vitrinapos.data.spaNotesTick
import com.vitrinapos.db.Appointment
import com.vitrinapos.platform.PlatformBackHandler
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Masajes (96): "Mi agenda" para la terapeuta =================

/** Para las capturas y las pruebas: la hora de "ahora" fija (null = la de verdad). */
object MiAgendaPreview {
    var now: Long? = null
}

private const val MIN = 60_000L

/** La hora de ahora, al día cada minuto ("faltan N min"). */
@Composable
private fun rememberMyNow(): Long {
    MiAgendaPreview.now?.let { return it }
    val now by produceState(Time.now()) {
        while (true) {
            kotlinx.coroutines.delay(MIN - Time.now() % MIN + 50)
            value = Time.now()
        }
    }
    return now
}

/**
 * Lo único que ve un usuario con "Solo mi agenda": sus citas de hoy y mañana (Hoy | Mañana) con Llegó, En cabina y Terminar
 * (y la nota de la sesión al terminar), el detalle de cada una (salud, "Última vez" y lo que le queda del paquete) y su
 * comisión y propinas del día. En la computadora, la lista y el detalle lado a lado; en el celular, el detalle en una hoja.
 * Cobrar lo sigue haciendo la caja.
 */
@Composable
fun MiAgendaShell(app: AppState) {
    val me = app.user ?: return
    val scope = rememberSafeScope()
    var tomorrow by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Long?>(null) }
    var phoneDetail by remember { mutableStateOf<Long?>(null) }
    var notesFor by remember { mutableStateOf<Appointment?>(null) }
    var busy by remember { mutableStateOf(false) }
    val now = rememberMyNow()
    val today = Time.startOfDay(now)
    val day = if (tomorrow) Time.addDays(today, 1) else today
    val version by app.repo.agendaVersion.collectAsState()
    val uses by app.repo.recentSessionUses.collectAsState()
    val tickFlow = remember(app.repo) { app.repo.spaNotesTick() }
    val tick by tickFlow.collectAsState(0L)
    val settings = app.settings
    val data by produceState<MyDay?>(null, day, version, uses, tick, settings.spaTherapists, me.id) { value = app.repo.myDay(day) }
    val earn by produceState<MyDay?>(null, tomorrow, today, version, uses, settings.spaTherapists, me.id) { value = if (tomorrow) app.repo.myDay(today) else null }
    val todayEarn = if (tomorrow) earn else data
    // Atrás: cierra el detalle; si no, pide un segundo toque para salir (como en la caja).
    PlatformBackHandler(enabled = phoneDetail != null) { phoneDetail = null }
    PlatformBackHandler(enabled = phoneDetail == null && !app.exitArmed) { app.exitArmed = true; app.info(com.vitrinapos.EXIT_HINT, 2_000) }
    if (app.exitArmed) LaunchedEffect(Unit) { kotlinx.coroutines.delay(2_000); app.exitArmed = false }

    fun mark(a: Appointment, status: String) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.setAppointmentStatus(a.id, status) }
                .onSuccess { busy = false; if (status == AppointmentStatus.DONE) { notesFor = a; app.toast("Terminada: la caja la cobra") } }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        BoxWithConstraints(Modifier.fillMaxSize().testTag("mi-agenda")) {
            val wide = maxWidth >= 840.dp
            val d = data
            val list = d?.list.orEmpty()
            val pick = list.firstOrNull { it.a.id == selected }
                ?: list.firstOrNull { it.a.status == AppointmentStatus.IN_ROOM }
                ?: list.firstOrNull { it.a.status !in setOf(AppointmentStatus.DONE, AppointmentStatus.NO_SHOW) } ?: list.firstOrNull()
            Column(Modifier.fillMaxSize().padding(horizontal = if (wide) 24.dp else 14.dp)) {
                MiAgendaHeader(me.name, today, wide, tomorrow, { tomorrow = it; selected = null }, todayEarn) { app.logout() }
                when {
                    d == null -> Unit
                    d.therapist == null -> AppCard(Modifier.padding(top = 12.dp)) {
                        Text("No estás en la lista de terapeutas", fontWeight = FontWeight.Bold)
                        Text("Pide que te agreguen en Masajes → Terapeutas (con tu ficha de empleado o con tu mismo nombre) para ver tus citas aquí.",
                            fontSize = 13.sp, color = AppTheme.extra.muted)
                    }
                    wide -> Row(Modifier.weight(1f).padding(top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (list.isEmpty()) EmptyDay(tomorrow)
                            list.forEach { m -> MyApptCard(m, now, wide = true, canMark = !tomorrow && !busy, selected = m.a.id == pick?.a?.id, onOpen = { selected = m.a.id }, onMark = { mark(m.a, it) }, onNote = { notesFor = m.a }) }
                        }
                        Box(Modifier.weight(1f)) { pick?.let { MyApptDetail(it) } }
                    }
                    else -> Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(top = 10.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (list.isEmpty()) EmptyDay(tomorrow)
                        list.forEach { m ->
                            Row {
                                Text(Time.time(m.a.startAt).substringBefore(' '), fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.width(52.dp).padding(top = 10.dp))
                                Box(Modifier.weight(1f)) {
                                    MyApptCard(m, now, wide = false, canMark = !tomorrow && !busy, selected = false, onOpen = { phoneDetail = m.a.id }, onMark = { mark(m.a, it) }, onNote = { notesFor = m.a })
                                }
                            }
                        }
                        Text("Cobrar lo sigue haciendo la caja: al tocar Terminar, la cita queda terminada para que la caja la cobre.",
                            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
                    }
                }
            }
            val sheet = phoneDetail?.let { id -> list.firstOrNull { it.a.id == id } }
            if (sheet != null && !wide) com.vitrinapos.ui.components.AdaptiveSheet(onDismiss = { phoneDetail = null }, tag = "mi-cita") { _ ->
                MyApptDetail(sheet, inSheet = true)
            }
        }
        Column(Modifier.align(Alignment.TopCenter).padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            com.vitrinapos.ui.components.ToastHost(app.snackbar)
            com.vitrinapos.ui.components.SavingPill(app.repo.working)
        }
    }
    notesFor?.let { a -> SessionNotesSheet(a) { notesFor = null } }
}

/** "Hoy: RD$1,850 comisión + RD$600 propinas" (en el celular, sin la palabra "comisión"). Sin el plan de comisiones, solo las propinas. */
@Composable
private fun EarnPill(d: MyDay?, wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val withCommission = app.planHas("comisiones")
    val x = d ?: return
    if (x.therapist == null) return
    val text = if (withCommission) "Hoy: ${Money.whole(x.commission, sym)}${if (wide) " comisión" else ""} + ${Money.whole(x.tips, sym)} propinas"
        else "Hoy: ${Money.whole(x.tips, sym)} propinas"
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.ok, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(AppTheme.extra.okSoft).padding(horizontal = 8.dp, vertical = 3.dp).testTag("mi-agenda-ganado"))
}

@Composable
private fun DaySegment(tomorrow: Boolean, onPick: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.clip(shape).border(1.dp, AppTheme.extra.line, shape)) {
        listOf(false to "Hoy", true to "Mañana").forEach { (t, label) ->
            val on = t == tomorrow
            Text(label, Modifier.clickable { onPick(t) }.background(if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface)
                .testTag(if (t) "mi-agenda-manana" else "mi-agenda-hoy").padding(horizontal = 12.dp, vertical = 6.dp),
                fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) AppTheme.extra.ok else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun MiAgendaHeader(name: String, today: Long, wide: Boolean, tomorrow: Boolean, onDay: (Boolean) -> Unit, earn: MyDay?, onExit: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (wide) "$name · ${Time.weekday(today).lowercase()} ${Time.shortDate(today)}" else name, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = onExit, modifier = Modifier.height(32.dp).testTag("mi-agenda-salir")) { Text("Salir", fontSize = 13.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Mi agenda", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            if (wide) { Spacer(Modifier.width(14.dp)); DaySegment(tomorrow, onDay) }
            Spacer(Modifier.weight(1f))
            if (wide) EarnPill(earn, true)
        }
        if (!wide) {
            Spacer(Modifier.height(8.dp))
            DaySegment(tomorrow, onDay)
            Spacer(Modifier.height(10.dp))
            EarnPill(earn, false)
        }
    }
}

@Composable
private fun EmptyDay(tomorrow: Boolean) {
    Text(if (tomorrow) "No tienes citas mañana." else "No tienes más citas hoy.", color = AppTheme.extra.muted, modifier = Modifier.padding(8.dp))
}

/** Lo que dice la segunda línea de la tarjeta: "Relajante 60 min · Cabina 2" (en el celular, la cabina y el estado). */
private fun cardLine(m: MyAppt, now: Long, wide: Boolean): String {
    val a = m.a
    val status = if (a.status == AppointmentStatus.IN_ROOM) "" else AppointmentStatus.label(a.status)
    return if (wide) listOf(a.service, a.room, status.takeIf { a.status == AppointmentStatus.DONE || a.status == AppointmentStatus.NO_SHOW }.orEmpty())
        .filter { it.isNotBlank() }.joinToString(" · ")
    else listOf(if (a.status == AppointmentStatus.DONE || a.room.isBlank()) a.service.removeSuffix(" min") else a.room, status).filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * Una cita en "Mi agenda", con el color de su estado: el botón de lo que sigue (Llegó → En cabina → Terminar); terminada y
 * sin nota, "Anotar la nota". Mañana solo se ve (no se marca).
 */
@Composable
private fun MyApptCard(m: MyAppt, now: Long, wide: Boolean, canMark: Boolean, selected: Boolean, onOpen: () -> Unit, onMark: (String) -> Unit, onNote: () -> Unit) {
    val a = m.a
    val (fg, bg) = apptColorsOf(a)
    val done = a.status == AppointmentStatus.DONE || a.status == AppointmentStatus.NO_SHOW
    val info = AgendaInfo(giftPackages = if (m.gift && a.packageId != null) setOf(a.packageId!!) else emptySet(), healthClients = if (m.health.isNotBlank() && a.clientId != null) setOf(a.clientId!!) else emptySet())
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(bg).border(if (selected) 2.dp else 1.dp, if (selected) fg else fg.copy(alpha = 0.35f), shape)
            .drawWithContent { drawContent(); drawRect(fg, size = Size(4.dp.toPx(), size.height)) }
            .clickable(onClick = onOpen).testTag("mi-cita-${a.id}").padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
    ) {
        val ink = if (done) AppTheme.extra.muted else if (a.status == AppointmentStatus.IN_ROOM) fg else MaterialTheme.colorScheme.onSurface
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (wide) "${Time.time(a.startAt).substringBefore(' ')} · ${a.clientName}" else a.clientName, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            // En el celular, 📦 no cabe con lo demás: sale en el detalle.
            val badges = apptBadges(a, info).filter { wide || it != "📦" }
            if (badges.isNotEmpty()) Text(badges.joinToString(" "), fontSize = 12.sp, color = fg)
        }
        val line = cardLine(m, now, wide)
        if (a.status == AppointmentStatus.IN_ROOM && !wide) {
            Text(buildLine(line, apptStatusText(a, now, info).removePrefix("En cabina · ")), fontSize = 12.sp, color = fg)
        } else Text(line, fontSize = 12.sp, color = if (done) AppTheme.extra.muted else fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (a.status == AppointmentStatus.IN_ROOM && wide) Text(apptStatusText(a, now, info), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg)
        if (canMark) when (a.status) {
            AppointmentStatus.PENDING, AppointmentStatus.CONFIRMED -> MarkButton("Llegó", false, "mi-llego-${a.id}") { onMark(AppointmentStatus.ARRIVED) }
            AppointmentStatus.ARRIVED -> MarkButton("En cabina", false, "mi-cabina-${a.id}") { onMark(AppointmentStatus.IN_ROOM) }
            AppointmentStatus.IN_ROOM -> MarkButton("Terminar", true, "mi-terminar-${a.id}") { onMark(AppointmentStatus.DONE) }
            AppointmentStatus.DONE -> if (m.note == null) TextButton(onClick = onNote, modifier = Modifier.height(32.dp).testTag("mi-nota-${a.id}")) { Text("Anotar la nota", fontSize = 13.sp) }
            else -> Unit
        }
    }
}

private fun buildLine(a: String, b: String) = androidx.compose.ui.text.buildAnnotatedString {
    if (a.isNotBlank()) append("$a · ")
    pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append(b); pop()
}

@Composable
private fun MarkButton(text: String, primary: Boolean, tag: String, onClick: () -> Unit) {
    val m = Modifier.fillMaxWidth().padding(top = 8.dp).height(40.dp).testTag(tag)
    if (primary) Button(onClick = onClick, modifier = m, shape = RoundedCornerShape(10.dp)) { Text(text, fontWeight = FontWeight.Bold) }
    else OutlinedButton(onClick = onClick, modifier = m, shape = RoundedCornerShape(10.dp),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface)) { Text(text, fontWeight = FontWeight.Bold) }
}

/** El detalle: el aviso de salud, "Última vez", lo que le queda del paquete y la nota de hoy. Sin precios. */
@Composable
private fun MyApptDetail(m: MyAppt, inSheet: Boolean = false) {
    val a = m.a
    val body: @Composable () -> Unit = {
        Text("${a.clientName} · ${Time.time(a.startAt).substringBefore(' ')}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(listOf(a.service, a.room, AppointmentStatus.label(a.status)).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
        if (m.health.isNotBlank()) Text("⚠ Salud: ${m.health}", fontSize = 13.sp, color = AppTheme.extra.warn,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(8.dp)).background(AppTheme.extra.warnSoft).padding(10.dp).testTag("mi-salud"))
        m.last?.let { Text(lastVisitText(it), fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp).testTag("mi-ultima-vez")) }
        if (m.packLeft != null && m.packSessions != null) Text(
            "Paquete: le ${if (m.packLeft == 1) "queda 1" else "quedan ${m.packLeft}"} de ${m.packSessions} sesiones.",
            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        m.note?.let { n ->
            Text("Nota de hoy: " + listOf(com.vitrinapos.data.SpaNotes.summary(n), n.note).filter { it.isNotBlank() }.joinToString(". "),
                fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        }
        if (a.note.isNotBlank()) Text("Nota de la cita: ${a.note}", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
    }
    if (inSheet) Column(Modifier.padding(bottom = 12.dp).testTag("mi-detalle")) { body() }
    else AppCard(Modifier.fillMaxWidth().widthIn(max = 640.dp).testTag("mi-detalle"), padding = androidx.compose.foundation.layout.PaddingValues(16.dp)) { body() }
}
