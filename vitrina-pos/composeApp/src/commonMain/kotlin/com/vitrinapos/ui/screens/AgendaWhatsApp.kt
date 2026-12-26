package com.vitrinapos.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.ApptReminders
import com.vitrinapos.data.Time
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Appointment
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Masajes: lo del recordatorio por WhatsApp en la agenda (maqueta aprobada, frame A) =================
// Piezas aparte para juntarlas fácil con el resto de la agenda: el ícono de la cita (💬✓ confirmó, 💬↺ quiere cambiarla), el
// estado amarillo "Quiere cambiarla" y el aviso de arriba ("José Martínez pidió cambiar su cita…  Abrir WhatsApp · Mover cita").

/** ¿El cliente pidió cambiar esta cita por WhatsApp (y todavía no se movió ni se quitó el aviso)? */
fun Appointment.wantsChange(): Boolean = waChangeAt != null && ApptReminders.active(status)

/** El ícono de WhatsApp de la cita: 💬↺ quiere cambiarla, 💬✓ confirmó por WhatsApp (null = nada). */
fun apptWaMark(a: Appointment): String? = when {
    a.wantsChange() -> "💬↺"
    a.waConfirmedAt != null -> "💬✓"
    else -> null
}

/** Los colores de la cita: amarillo si quiere cambiarla; si no, los de su estado. */
@Composable
fun apptColorsOf(a: Appointment): Pair<Color, Color> = if (a.wantsChange()) AppTheme.extra.warn to AppTheme.extra.warnSoft else apptColors(a.status)

/** El estado que se ve: "Quiere cambiarla" o el de siempre. */
fun apptLabelOf(a: Appointment): String = if (a.wantsChange()) "Quiere cambiarla" else AppointmentStatus.label(a.status)

/** "de las 4:30 p. m." hoy; "del vie 11 dic a las 4:30 p. m." otro día. */
private fun whenOf(a: Appointment): String =
    if (Time.startOfDay(a.startAt) == Time.startOfDay()) "de las ${Time.time(a.startAt)}" else "del ${Time.weekday(a.startAt)} ${Time.shortDate(a.startAt)} a las ${Time.time(a.startAt)}"

/** Abre el WhatsApp del negocio con el mensaje para buscar otra hora. */
private fun openChange(app: com.vitrinapos.AppState, a: Appointment, phone: String) {
    val n = whatsappNumber(phone, app.settingsNow.whatsappCountry) ?: return app.toast("Esta cita no tiene teléfono")
    val text = ApptReminders.changeText(a.clientName, a.startAt)
    val url = "https://wa.me/$n?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Mensaje"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
}

/**
 * El aviso amarillo de arriba de la agenda: los clientes que pidieron cambiar su cita por WhatsApp (hoy en adelante), hasta que
 * el negocio la mueve o toca ✕. En la computadora: Abrir WhatsApp · Mover cita · ✕; en el celular, "Ver" abre la cita.
 */
@Composable
fun WaChangeNotice() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val version by app.repo.agendaVersion.collectAsState()
    val list by produceState(emptyList<Appointment>(), version) { value = app.repo.appointmentsWantingChange() }
    if (list.isEmpty()) return
    val clients by app.repo.clients.collectAsState()
    val ex = AppTheme.extra
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        val wide = maxWidth >= 700.dp
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            list.take(3).forEach { a ->
                val phone = ApptReminders.phoneOf(a, a.clientId?.let { id -> clients.firstOrNull { it.id == id } })
                val box = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).border(1.dp, ex.warn.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                if (wide) Row(box.padding(horizontal = 12.dp, vertical = 4.dp).testTag("aviso-cambiar-${a.id}"), verticalAlignment = Alignment.CenterVertically) {
                    Text("💬", fontSize = 16.sp, modifier = Modifier.padding(end = 8.dp))
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(a.clientName) }
                        append(" pidió cambiar su cita ${whenOf(a)} (respondió \"Necesito cambiarla\")")
                    }, fontSize = 13.sp, color = ex.warn, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { openChange(app, a, phone) }) { Text("Abrir WhatsApp", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    TextButton(onClick = { app.open(Screen.AppointmentForm(a.id)) }) { Text("Mover cita", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    TextButton(onClick = { scope.launch { runCatching { app.repo.clearAppointmentWa(a.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                        modifier = Modifier.testTag("quitar-aviso-${a.id}")) { Text("✕", color = ex.muted) }
                } else Row(box.clickable { app.open(Screen.AppointmentDetail(a.id)) }.padding(12.dp).testTag("aviso-cambiar-${a.id}"), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("💬 ${a.clientName}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ex.warn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("quiere cambiar su cita ${whenOf(a)}", fontSize = 12.sp, color = ex.warn)
                    }
                    Text("Ver", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (list.size > 3) Text("y ${list.size - 3} más", fontSize = 12.sp, color = ex.muted)
        }
    }
}

/** En el detalle de la cita: "💬 Confirmó por WhatsApp a las …" o "↺ Pidió cambiarla" (con Abrir WhatsApp y Quitar el aviso). */
@Composable
fun ApptWaLine(a: Appointment) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    if (a.wantsChange()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("💬↺ Pidió cambiarla por WhatsApp a las ${Time.time(a.waChangeAt!!)}", fontSize = 13.sp, color = ex.warn, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        TextButton(onClick = { openChange(app, a, a.phone.ifBlank { a.clientId?.let { id -> app.repo.clients.value.firstOrNull { it.id == id }?.phone }.orEmpty() }) }) {
            Text("WhatsApp", fontSize = 13.sp)
        }
        TextButton(onClick = { scope.launch { runCatching { app.repo.clearAppointmentWa(a.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } }) {
            Text("Quitar aviso", fontSize = 13.sp, color = ex.muted)
        }
    } else a.waConfirmedAt?.let { Text("💬✓ Confirmó por WhatsApp a las ${Time.time(it)}", fontSize = 13.sp, color = ex.ok, fontWeight = FontWeight.SemiBold) }
}

/** El ícono 💬✓ / 💬↺ al lado del nombre en la cita de la agenda (nada si no respondió por WhatsApp). */
@Composable
fun ApptWaIcon(a: Appointment) {
    val mark = apptWaMark(a) ?: return
    Text(mark, fontSize = 11.sp, color = if (a.wantsChange()) AppTheme.extra.warn else AppTheme.extra.ok, maxLines = 1, modifier = Modifier.padding(start = 4.dp).width(30.dp))
}
