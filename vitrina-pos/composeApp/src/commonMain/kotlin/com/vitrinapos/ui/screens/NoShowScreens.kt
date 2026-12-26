package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AgendaInfo
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BookingConf
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.Bookings
import com.vitrinapos.db.Client
import com.vitrinapos.data.NoShowRecord
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SpaNoShows
import com.vitrinapos.data.Time
import com.vitrinapos.data.forgiveNoShows
import com.vitrinapos.data.noShowWarning
import com.vitrinapos.data.noShowsOf
import com.vitrinapos.db.Appointment
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Masajes (94): clientes que faltan =================
// La regla en Masajes → Reservas en línea, "Faltó N veces" en la agenda y en Nueva cita, y las faltas en la ficha del cliente
// (con "Perdonar las faltas"). Lo que se cuenta y la regla de la página de reservas están en SpaNoShows (núcleo).

/** La etiqueta roja "Faltó 2 veces" (agenda y Nueva cita). */
@Composable
fun NoShowPill(n: Int, modifier: Modifier = Modifier) {
    Pill(SpaNoShows.label(n), AppTheme.extra.danger, AppTheme.extra.dangerSoft, modifier.testTag("falto"))
}

/** "Faltó N veces" en la tarjeta de una cita de la agenda (solo con la regla encendida y si llega al número). */
@Composable
fun ApptNoShowTag(a: Appointment, info: AgendaInfo, modifier: Modifier = Modifier) {
    val n = info.noShows[a.id] ?: return
    NoShowPill(n, modifier.padding(top = 3.dp))
}

/** "Faltó N veces" en Nueva cita, con el cliente elegido o el teléfono escrito. */
@Composable
fun NoShowFormTag(clientId: Long?, phone: String) {
    val app = LocalAppState.current
    val key = SpaNoShows.phoneKey(phone)
    val n by produceState<Int?>(null, clientId, key, app.settings.bookingSpa) { value = app.repo.noShowWarning(clientId, phone) }
    n?.let { NoShowPill(it) }
}

/** Una opción de "Qué pasa en la página de reservas" (con su círculo a la derecha, como en la maqueta). */
@Composable
private fun NoShowOption(title: String, subtitle: String, selected: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else ex.line, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick).testTag(tag)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            Text(subtitle, fontSize = 12.sp, color = ex.muted)
        }
        RadioButton(selected = selected, onClick = null, enabled = enabled)
    }
}

/**
 * "Clientes que faltan" en Masajes → Reservas en línea: el interruptor (apagado de entrada), desde cuántas faltas y qué pasa
 * en la página. Cambia el borrador [c] de la página; se guarda con "Guardar", como lo demás.
 */
@Composable
fun NoShowRuleCard(s: AppSettings, c: BookingConf, canEdit: Boolean, onChange: (BookingConf) -> Unit) {
    val ex = AppTheme.extra
    val saved = Bookings.conf(s, BookingKind.SPA)
    AppCard(Modifier.fillMaxWidth().testTag("clientes-que-faltan")) {
        Text("Clientes que faltan", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Aplicar una regla a quien falta", fontSize = 15.sp)
                Text("Cuenta las citas marcadas \"No vino\" en los últimos ${SpaNoShows.MONTHS} meses", fontSize = 13.sp, color = ex.muted)
            }
            Switch(checked = c.noShowOn, onCheckedChange = { onChange(c.copy(noShowOn = it)) }, enabled = canEdit, modifier = Modifier.testTag("faltas-regla"))
        }
        if (c.noShowOn) {
            Spacer(Modifier.height(8.dp))
            DropdownField("Desde cuántas faltas", c.noShowMin, (1..5).toList(), { SpaNoShows.times(it) }, { it?.let { n -> if (canEdit) onChange(c.copy(noShowMin = n)) } },
                noneLabel = null)
            Text("Qué pasa en la página de reservas", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
            NoShowOption(SpaNoShows.actionTitle(SpaNoShows.DEPOSIT), "Aunque el servicio no pida depósito (usa el de Cobros)", c.noShowDo == SpaNoShows.DEPOSIT, canEdit, "faltas-deposito") {
                onChange(c.copy(noShowDo = SpaNoShows.DEPOSIT))
            }
            NoShowOption(SpaNoShows.actionTitle(SpaNoShows.BLOCK), "Le dice que llame o escriba por WhatsApp", c.noShowDo == SpaNoShows.BLOCK, canEdit, "faltas-no-dejar") {
                onChange(c.copy(noShowDo = SpaNoShows.BLOCK))
            }
            NoShowOption(SpaNoShows.actionTitle(SpaNoShows.WARN), "Reserva normal; en la agenda sale \"${SpaNoShows.label(c.noShowMin)}\"", c.noShowDo == SpaNoShows.WARN, canEdit, "faltas-avisar") {
                onChange(c.copy(noShowDo = SpaNoShows.WARN))
            }
            // Sin depósitos en Cobros en línea no se le puede cobrar: la página le pide que llame o escriba.
            if (c.noShowDo == SpaNoShows.DEPOSIT && !Payments.depositOn(s)) Text(
                "Para cobrarle el depósito, enciende los depósitos en Cobros en línea. Mientras tanto, la página le pide que llame o escriba.",
                fontSize = 12.sp, color = ex.warn, modifier = Modifier.padding(top = 6.dp),
            )
            Text("En la agenda y en Nueva cita siempre sale el aviso, elijas lo que elijas.", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        }
        if (c.noShowOn != saved.noShowOn || (c.noShowOn && (c.noShowMin != saved.noShowMin || c.noShowDo != saved.noShowDo)))
            Text("Toca “Guardar” para aplicarlo.", fontSize = 13.sp, color = ex.warn, modifier = Modifier.padding(top = 8.dp))
    }
}

/** "mar 24 nov · Relajante 60 min". */
private fun missTitle(a: Appointment) = "${Time.weekday(a.startAt)} ${Time.shortDate(a.startAt)} · ${a.service}"

/**
 * Las faltas en la ficha del cliente (con la regla encendida y al menos una falta): "Faltó 2 de 9 citas", la lista y
 * "Perdonar las faltas" (quien registra clientes o da las citas).
 */
@Composable
fun ClientNoShows(client: Client) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    val version by app.repo.agendaVersion.collectAsState()
    var tick by remember { mutableStateOf(0) }
    val rule = SpaNoShows.rule(app.settings)
    val rec by produceState(NoShowRecord(emptyList(), 0), client.id, client.phone, version, tick, rule) {
        value = if (rule == null) NoShowRecord(emptyList(), 0) else app.repo.noShowsOf(client.id, client.phone)
    }
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    if (rule == null || rec.count == 0) return
    val reached = rec.count >= rule.noShowMin
    AppCard(Modifier.fillMaxWidth().testTag("faltas-ficha")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(client.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                if (client.phone.isNotBlank()) Text(client.phone, fontSize = 12.sp, color = ex.muted)
            }
            Spacer(Modifier.width(8.dp))
            Pill(SpaNoShows.ofText(rec.count, rec.total), if (reached) ex.danger else ex.warn, if (reached) ex.dangerSoft else ex.warnSoft)
        }
        rec.misses.sortedByDescending { it.startAt }.forEach { a ->
            Divider()
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(missTitle(a), fontSize = 14.sp)
                Text(listOf("No vino", a.therapist).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = ex.muted)
            }
        }
        Text("Cuentan las de los últimos ${SpaNoShows.MONTHS} meses.", fontSize = 12.sp, color = ex.muted)
        if (app.can(Permission.CLIENTS) || app.can(Permission.SELL)) OutlinedButton(
            onClick = { asking = true }, enabled = !busy, shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag("perdonar-faltas"),
        ) { Text("Perdonar las faltas") }
    }
    if (asking) ConfirmDialog(
        title = "Perdonar las faltas",
        message = "Las ${SpaNoShows.times(rec.count)} de ${client.name} ya no cuentan para la regla de Reservas en línea. Sus citas siguen diciendo \"No vino\".",
        confirm = "Perdonar",
        onConfirm = {
            asking = false; busy = true
            scope.launch {
                runCatching { app.repo.forgiveNoShows(client.id, rec.misses.map { it.id }) }
                    .onSuccess { app.toast("Faltas perdonadas") }.onFailure { app.toast(it.message ?: "No se pudo") }
                busy = false; tick++
            }
        },
        onDismiss = { asking = false },
    )
}
