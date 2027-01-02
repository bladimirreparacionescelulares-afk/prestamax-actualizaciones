package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.ApptReminders
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.net.WaApptSend
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Masajes: Recordatorios de citas (maqueta aprobada, frame B) =================
// Arriba los ajustes ("Recordar las citas por WhatsApp solo", un día antes, el mismo día, al agendar y las plantillas en Meta);
// debajo "Mañana" con cómo va cada cita (enviado, leído, confirmó, sin permiso → WhatsApp a mano, Llamar). En la computadora, a
// la derecha, lo que le llega al cliente. Sin WhatsApp automático, la lista sigue a mano como antes y se dice cómo conectarlo.
// Sale en Masajes → Reservas en línea → "Recordatorios de citas" y con "Recordar mañana" de la agenda. Lo manda la nube.

/** Para las capturas y las pruebas: cómo van los recordatorios sin preguntarle a la nube. */
object CitasPreview {
    var sends: List<WaApptSend>? = null
    fun reset() { sends = null }
}

@Composable
fun AgendaRemindersScreen() {
    val app = LocalAppState.current
    val version by app.repo.agendaVersion.collectAsState()
    val pub by app.repo.waConf.collectAsState()
    val cfg by app.repo.apptRemindConf.collectAsState()
    val clients by app.repo.clients.collectAsState()
    val tomorrow = Time.addDays(Time.startOfDay(), 1)
    val list by produceState(emptyList<com.vitrinapos.db.Appointment>(), version) {
        value = app.repo.appointmentsBetween(tomorrow, Time.addDays(tomorrow, 1)).filter { ApptReminders.active(it.status) }
    }
    // Cómo va cada recordatorio en Meta (enviado, entregado, leído): lo sabe la nube. Sin ella, lo que bajó a este equipo.
    val cloud = app.graph.cloud
    val sends by produceState(CitasPreview.sends ?: emptyList(), version, pub.on) {
        if (CitasPreview.sends == null && cloud != null && pub.on) runCatching { cloud.waAppts(tomorrow, Time.addDays(tomorrow, 1)) }.onSuccess { value = it.sends }
    }
    val auto = cfg.on && WhatsAppAuto.ready(pub, WhatsAppAuto.Tpl.APPT_REMINDER)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Recordatorios de citas", subtitle = "Masajes · las citas de mañana por WhatsApp", onBack = { app.back() })
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            val settings: @Composable () -> Unit = { if (pub.on) ReminderSettings(cfg, pub) else ConnectCard() }
            val tomorrowCard: @Composable () -> Unit = { TomorrowCard(tomorrow, list, clients, sends, auto, cfg) }
            if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { settings(); tomorrowCard() }
                Column(Modifier.width(340.dp).touchVerticalScroll(rememberScrollState())) { ClientPreview(list.firstOrNull()) }
            } else Column(
                Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).widthIn(max = 720.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { settings(); tomorrowCard(); ClientPreview(list.firstOrNull()) }
        }
    }
}

/** Una fila de los ajustes: el título, lo de abajo (con "Cambiar" si se puede) y su interruptor o su botón. */
@Composable
private fun SettingRow(title: String, sub: @Composable () -> Unit, last: Boolean = false, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontSize = 15.sp); sub() }
        end()
    }
    if (!last) HorizontalDivider(color = AppTheme.extra.line)
}

@Composable
private fun Sub(text: String, onChange: (() -> Unit)? = null) {
    val ex = AppTheme.extra
    Text(buildAnnotatedString {
        append(text)
        if (onChange != null) { append(" · "); withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)) { append("Cambiar") } }
    }, fontSize = 13.sp, color = ex.muted, modifier = if (onChange != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable { onChange() } else Modifier)
}

/** Los ajustes (con WhatsApp automático conectado). Cada interruptor se guarda al tocarlo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderSettings(cfg: ApptReminders.Config, pub: WhatsAppAuto.Public) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    val canEdit = app.can(Permission.SETTINGS)
    var pickHour by remember { mutableStateOf(false) }
    var pickBefore by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun save(c: ApptReminders.Config) {
        scope.launch { runCatching { app.repo.saveApptRemindConf(c) }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
    }
    AppCard(Modifier.fillMaxWidth().testTag("recordatorios-ajustes")) {
        if (pub.check.isNotBlank()) Text(pub.check, fontSize = 13.sp, color = ex.danger, modifier = Modifier.padding(bottom = 4.dp))
        SettingRow("Recordar las citas por WhatsApp solo", { Sub("Con tu WhatsApp automático · a los clientes que aceptaron mensajes") }) {
            Switch(cfg.on, { save(cfg.copy(on = it)) }, enabled = canEdit, modifier = Modifier.testTag("recordar-solo"))
        }
        SettingRow("Un día antes", { Sub("A las ${Fiados.hourText(cfg.hour)}", if (canEdit && cfg.on) ({ pickHour = true }) else null) }) {
            Switch(cfg.dayBefore, { save(cfg.copy(dayBefore = it)) }, enabled = canEdit && cfg.on)
        }
        SettingRow("El mismo día", { Sub("${cfg.hoursBefore} ${if (cfg.hoursBefore == 1) "hora" else "horas"} antes de la cita", if (canEdit && cfg.on) ({ pickBefore = true }) else null) }) {
            Switch(cfg.sameDay, { save(cfg.copy(sameDay = it)) }, enabled = canEdit && cfg.on)
        }
        SettingRow("Al agendar", { Sub("\"Tu cita quedó agendada…\" (también las de la página de reservas)") }) {
            Switch(cfg.onBooking, { save(cfg.copy(onBooking = it, bookingSince = if (it && !cfg.onBooking) Time.now() else cfg.bookingSince)) },
                enabled = canEdit && cfg.on, modifier = Modifier.testTag("al-agendar"))
        }
        val tpls = listOf(WhatsAppAuto.Tpl.APPT_REMINDER, WhatsAppAuto.Tpl.APPT_BOOKED)
        val missing = tpls.any { pub.tpl(it).status == WhatsAppAuto.NONE || pub.tpl(it).status == WhatsAppAuto.REJECTED }
        SettingRow("Plantillas en Meta", {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tpls.forEach { t ->
                    Text(t.title, fontSize = 13.sp, color = ex.muted)
                    val st = pub.tpl(t).status
                    val (fg, bg) = when (st) { WhatsAppAuto.APPROVED -> ex.ok to ex.okSoft; WhatsAppAuto.PENDING -> ex.warn to ex.warnSoft; WhatsAppAuto.NONE -> ex.muted to ex.line; else -> ex.danger to ex.dangerSoft }
                    Pill(WhatsAppAuto.statusLabel(st), fg, bg)
                }
            }
        }, last = true) {
            val cloud = app.graph.cloud
            if (canEdit && cloud != null) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { if (missing) cloud.waCreateTemplates() else cloud.waRefreshTemplates() }
                        .onSuccess { app.toast(if (missing) "Listo: Meta las revisa (suele tardar unos minutos)" else "Plantillas al día") }
                        .onFailure { app.toast(it.message ?: "No se pudo hablar con Meta") }
                    busy = false
                }
            }) { Text(if (missing) "✨ Crear en Meta" else "↻ Ver cómo van", fontWeight = FontWeight.SemiBold) }
        }
        if (!canEdit) Text("Solo quien tiene permiso de Configuración cambia estos ajustes.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
    }
    if (pickHour) ChoiceDialog("Un día antes, a las", ApptReminders.hours.toList(), cfg.hour, { Fiados.hourText(it) }, { pickHour = false }) { save(cfg.copy(hour = it)) }
    if (pickBefore) ChoiceDialog("El mismo día, antes de la cita", ApptReminders.hoursBeforeChoices, cfg.hoursBefore, { "$it ${if (it == 1) "hora" else "horas"}" }, { pickBefore = false }) {
        save(cfg.copy(hoursBefore = it))
    }
}

/** Elegir una de varias opciones (la hora, cuántas horas antes). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceDialog(title: String, options: List<Int>, selected: Int, label: (Int) -> String, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { o ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = o == selected, onClick = { onPick(o); onDismiss() }, label = { Text(label(o)) })
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/** Sin WhatsApp automático: "Recordar mañana" sigue a mano y se dice cómo conectarlo. */
@Composable
private fun ConnectCard() {
    val app = LocalAppState.current
    AppCard(Modifier.fillMaxWidth().testTag("recordatorios-conectar"), color = AppTheme.extra.warnSoft) {
        Text("Recordar las citas por WhatsApp solo", fontWeight = FontWeight.Bold)
        Text("Para que los recordatorios salgan solos (y la cita se confirme sola cuando el cliente toque \"Sí, confirmo\"), conecta el WhatsApp automático " +
            "en Configuración → Mensajes → WhatsApp automático. Mientras tanto, toca WhatsApp en cada cita: el mensaje ya va escrito.", fontSize = 13.sp)
        if (app.can(Permission.SETTINGS)) Button(onClick = { app.open(Screen.WhatsAppSettings) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 8.dp)) {
            Text("Conectar WhatsApp automático")
        }
    }
}

/** "Mañana": cómo va el recordatorio de cada cita y, si hace falta, WhatsApp a mano o Llamar. */
@Composable
private fun TomorrowCard(
    tomorrow: Long, list: List<com.vitrinapos.db.Appointment>, clients: List<com.vitrinapos.db.Client>, sends: List<WaApptSend>, auto: Boolean, cfg: ApptReminders.Config,
) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    val business = app.settings.businessName
    val country = app.settings.whatsappCountry
    AppCard(Modifier.fillMaxWidth().testTag("recordatorios-manana")) {
        Text("Mañana · ${Time.weekday(tomorrow)} ${Time.shortDate(tomorrow)}", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(bottom = 4.dp))
        if (list.isEmpty()) EmptyState(Icons.Rounded.Spa, "Nada que recordar", "No hay citas por confirmar para mañana.")
        list.forEachIndexed { i, a ->
            val client = ApptReminders.clientOf(a, clients, country)
            val phone = ApptReminders.phoneOf(a, client)
            // El último recordatorio (un día antes o el mismo día) y cómo va en Meta.
            val send = sends.filter { it.id == a.id && it.kind != ApptReminders.BOOKED }.maxByOrNull { it.at }
            val status = when (send?.status) { "sent", "delivered", "read", "failed" -> send.status; "error" -> "failed"; else -> null }
            val row = ApptReminders.row(cfg, a, auto, client?.waOptIn == 1L, whatsappNumber(phone, country) != null, send?.at?.takeIf { status != null }, status)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("${Time.time(a.startAt).substringBefore(' ')} · ${a.clientName}") }
                        if (a.therapist.isNotBlank()) append(" · ${a.therapist}")
                    }, fontSize = 14.sp)
                    Text(buildAnnotatedString {
                        append(row.text)
                        if (row.done.isNotBlank()) { append(" · "); withStyle(SpanStyle(color = ex.ok, fontWeight = FontWeight.Bold)) { append(row.done) } }
                    }, fontSize = 12.sp, color = if (a.waChangeAt != null) ex.warn else ex.muted)
                }
                when (row.action) {
                    ApptReminders.Action.CALL -> whatsappNumber(phone, country)?.let { n ->
                        TextButton(onClick = { if (!app.platform.openUrl("tel:+$n")) app.toast("Llama al $phone") }) { Text("Llamar", fontSize = 13.sp) }
                    }
                    ApptReminders.Action.WHATSAPP -> WhatsAppButton(phone,
                        if (a.waChangeAt != null) ApptReminders.changeText(a.clientName, a.startAt)
                        else "Hola ${a.clientName.substringBefore(' ')}, le recordamos su cita de mañana en $business a las ${Time.time(a.startAt)}: " +
                            a.service + (if (a.therapist.isNotBlank()) " con ${a.therapist}" else "") + ". Por favor confírmenos. ¡Gracias!",
                        label = if (a.remindedAt != null && a.waChangeAt == null) "Otra vez" else "WhatsApp") {
                        if (a.waChangeAt == null) scope.launch { runCatching { app.repo.markReminded(a.id) } }
                    }
                    ApptReminders.Action.NONE -> {}
                }
            }
            if (i < list.lastIndex) HorizontalDivider(color = ex.line)
        }
    }
}

/** Lo que le llega al cliente: el recordatorio con sus dos botones y la respuesta a "Sí, confirmo" (con la primera cita de mañana). */
@Composable
private fun ClientPreview(a: com.vitrinapos.db.Appointment?) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val s = app.settings
    val now = Time.now()
    val start = a?.startAt ?: (Time.addDays(Time.startOfDay(), 1) + 9 * 3_600_000L)
    val name = a?.clientName ?: "Laura"
    val maps = com.vitrinapos.data.Bookings.mapsUrl(s, com.vitrinapos.data.BookingKind.SPA)
    val params = listOf(ApptReminders.firstName(name), com.vitrinapos.data.Bookings.pageName(s, com.vitrinapos.data.BookingKind.SPA).ifBlank { "tu negocio" },
        ApptReminders.whenText(start, now), a?.let { ApptReminders.serviceText(it.service, it.therapist) } ?: "Relajante 60 min con Ana", ApptReminders.mapsLine(maps))
    val chat = if (ex.isDark) Color(0xFF1F2C34) else Color(0xFFEFE7DD)
    val bubble = if (ex.isDark) Color(0xFF2A3942) else Color.White
    val mine = if (ex.isDark) Color(0xFF005C4B) else Color(0xFFD9FDD3)
    AppCard(Modifier.fillMaxWidth().testTag("recordatorios-vista")) {
        Text("Lo que le llega al cliente", fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(chat).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(WhatsAppAuto.fill(WhatsAppAuto.Tpl.APPT_REMINDER, params), fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bubble).padding(10.dp))
            listOf("✓ Sí, confirmo", "↺ Necesito cambiarla").forEach {
                Text(it, fontSize = 13.sp, color = Color(0xFF0B8A7A), fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bubble).padding(8.dp))
            }
            Text("✓ Sí, confirmo", fontSize = 13.sp, modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(10.dp)).background(mine).padding(horizontal = 10.dp, vertical = 6.dp))
            Text(ApptReminders.thanksText(name, start, now), fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bubble).border(0.dp, Color.Transparent, RoundedCornerShape(10.dp)).padding(10.dp))
        }
        Text("Si responde \"Necesito cambiarla\": le llega \"${ApptReminders.CHANGE_REPLY}\" y en la agenda sale el aviso amarillo para el negocio.",
            fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
    }
}
