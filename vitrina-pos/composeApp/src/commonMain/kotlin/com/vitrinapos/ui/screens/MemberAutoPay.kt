@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.db.AutoPay
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ============================================================================
// Membresías que se cobran solas (Cobros 2 · Parte B): la tarjeta del cliente, el interruptor y lo que pasa si falla.
// Lo mismo para el lavadero y el centro de masajes. La tarjeta la guarda el cliente desde un enlace (en el banco del negocio);
// aquí solo llegan la marca, los últimos 4, el vencimiento y cómo va el cobro.
// ============================================================================

/** Solo para las capturas de prueba: muestra la tarjeta sin estar en la nube. */
object AutoPayPreview { var on = false }

/** "12 de enero". */
private fun dayMonth(ms: Long): String {
    val d = Time.local(ms)
    val months = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    return "${d.dayOfMonth} de ${months[d.monthNumber - 1]}"
}

/** "12/01". */
fun dayMonthShort(ms: Long): String {
    val d = Time.local(ms)
    return "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}"
}

/** ¿El cliente ya guardó una tarjeta? */
val AutoPay.hasCard: Boolean get() = brand.isNotBlank() || last4.isNotBlank()

/**
 * La nota de la lista ("Por renovar", "Por cobrar"): "Se cobra sola el 12/01" o por qué no se pudo. null = no se cobra sola.
 * [danger] = va en rojo (falló o la tarjeta venció).
 */
data class AutoPayNote(val text: String, val danger: Boolean, val ok: Boolean, val icon: String = "")

fun autoPayNote(a: AutoPay?, dueAt: Long): AutoPayNote? {
    if (a == null || !a.hasCard) return null
    return when (a.state) {
        Payments.AUTO_FAILED -> AutoPayNote("No se pudo cobrar: ${a.reason.ifBlank { "el banco no lo aprobó" }}" +
            (a.nextTryAt?.let { " · reintento ${dayMonthShort(it)}" } ?: ""), danger = true, ok = false)
        Payments.AUTO_EXPIRED_CARD -> AutoPayNote("No se cobró: tarjeta vencida", danger = true, ok = false)
        Payments.AUTO_PENDING_SALE -> AutoPayNote(a.reason.ifBlank { "Cobrada: falta registrar la renovación" }, danger = false, ok = false)
        Payments.AUTO_UNSURE -> AutoPayNote("Cobrando… esperando al banco", danger = false, ok = false)
        Payments.AUTO_OFF -> if (a.reason.startsWith("No se pudo cobrar")) AutoPayNote(a.reason, danger = true, ok = false) else null
        // Práctica: se ve que fue de prueba mientras la membresía siga con ese vencimiento (después de renovarla vuelve a lo normal).
        Payments.AUTO_PRACTICE -> if (a.dueAt == null || a.dueAt == dueAt) AutoPayNote(a.reason.ifBlank { Payments.AUTO_PRACTICE_NOTE }, danger = false, ok = false, icon = "🧪 ")
            else if (a.active == 1L) AutoPayNote("Se cobra sola el ${dayMonthShort(dueAt)}", danger = false, ok = true) else null
        else -> if (a.active == 1L) AutoPayNote("Se cobra sola el ${dayMonthShort(dueAt)}", danger = false, ok = true) else null
    }
}

/** La nota en la lista, como una línea corta con su color. */
@Composable
fun AutoPayNoteText(n: AutoPayNote, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    Text(n.icon.ifBlank { if (n.ok) "💳 " else if (n.danger) "⚠️ " else "⏳ " } + n.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 3,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, lineHeight = 16.sp,
        color = if (n.danger) ex.danger else if (n.ok) ex.ok else ex.warn, modifier = modifier)
}

/**
 * Tarjeta "Cobro automático" del detalle de una membresía: interruptor, tarjeta del cliente, próxima renovación, qué pasa si
 * falla y el botón para mandarle el enlace (o cambiar / quitar la tarjeta). [kind]: WASH o SPA. [dueAt]: hasta cuándo está pagada.
 */
@Composable
fun AutoPayCard(kind: String, memberId: Long, clientName: String, phone: String, planName: String, dueAt: Long, live: Boolean, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val all by remember { app.repo.autoPaysFlow() }.collectAsState(emptyList())
    val a = all.firstOrNull { it.kind == kind && it.memberId == memberId }
    val canManage = app.can(Permission.COLLECT) || app.can(Permission.SELL)
    val cloud = app.graph.cloud
    val ready = Payments.autoOn(s)
    var busy by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val now = remember { Time.now() }

    fun sendLink() {
        if (busy) return
        val c = cloud ?: run { app.toast("Esto necesita internet: el enlace lo crea la nube"); return }
        busy = true
        scope.launch {
            runCatching { c.autoPayLink(kind, memberId) }
                .onSuccess { r ->
                    sendLinkWhatsApp(app, phone, Payments.autoLinkMessage(clientName, s.businessName, planName, r.url))
                    runCatching { c.pull() }
                }
                .onFailure { app.toast(it.message ?: "No se pudo crear el enlace. Revisa el internet.") }
            busy = false
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Cobro automático", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(if (a?.hasCard == true) "Tarjeta del cliente: ${Payments.cardLabel(a.brand, a.last4)}" +
                        (Payments.expiresText(a.expires).takeIf { it.isNotBlank() }?.let { " · vence $it" } ?: "")
                        else "Sin tarjeta guardada", fontSize = 13.sp, color = ex.muted)
                }
                Switch(
                    checked = a?.active == 1L && ready, enabled = canManage && a?.hasCard == true && ready && live && !busy,
                    onCheckedChange = { on ->
                        val id = a?.id ?: return@Switch
                        busy = true
                        scope.launch {
                            runCatching { app.repo.setAutoPay(id, on) }
                                .onSuccess { app.toast(if (on) "Se cobrará sola el día que vence" else "Cobro automático apagado") }
                                .onFailure { app.toast(it.message ?: "Esto necesita internet") }
                            busy = false
                        }
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // En la ventana del celular no caben en una línea: la fecha va debajo.
                if (maxWidth < 280.dp) Column {
                    Text("Próxima renovación", fontSize = 13.sp, color = ex.muted)
                    Text(if (live) dayMonth(dueAt) else "—", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Próxima renovación", fontSize = 13.sp, color = ex.muted, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(if (live) dayMonth(dueAt) else "—", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (a?.hasCard == true) "Si el cobro falla, sale en \"Por renovar\" para avisarle por WhatsApp con el enlace de pago."
                else "Mándale el enlace: guarda su tarjeta en el banco y la membresía se renueva sola el día que vence.",
                fontSize = 12.sp, color = ex.muted,
            )
            val note = autoPayNote(a, dueAt)?.takeIf { !it.ok }
            if (note != null) {
                Spacer(Modifier.height(8.dp))
                Text(note.text, fontSize = 13.sp, color = if (note.danger) ex.danger else ex.warn, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (note.danger) ex.dangerSoft else ex.warnSoft).padding(10.dp))
            } else if (a?.hasCard == true && a.active == 0L && a.reason.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(a.reason, fontSize = 12.sp, color = ex.muted)
            }
            if (a != null && !a.hasCard && a.linkCode.isNotBlank() && (a.linkExpiresAt ?: 0) > now) {
                Spacer(Modifier.height(8.dp))
                Text("📩 Enlace enviado: esperando que guarde su tarjeta (vale hasta el ${dayMonthShort(a.linkExpiresAt!!)})", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
        }
        when {
            // Sin claves de pasarela o con el interruptor del negocio apagado: el camino para activarlo.
            !ready -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(12.dp)) {
                Text(
                    if (!s.payAutoMembers) "Para que se cobre sola, enciende «Cobrar membresías solas» en Más → Cobros en línea."
                    else "Para que se cobre sola, conecta Azul (con su API) o PayPal en Más → Cobros en línea.",
                    fontSize = 13.sp, color = ex.warn, fontWeight = FontWeight.SemiBold,
                )
                if (app.allows(Screen.PayOnline)) TextButton(onClick = { app.open(Screen.PayOnline) }, contentPadding = PaddingValues(0.dp)) { Text("Ir a Cobros en línea") }
            }
            !canManage -> Text("Solo quien cobra puede cambiar el cobro automático.", fontSize = 12.sp, color = ex.muted)
            !live -> Text("Solo una membresía mensual activa se puede cobrar sola.", fontSize = 12.sp, color = ex.muted)
            cloud == null && !AutoPayPreview.on -> Text("Esto funciona con la nube: conecta este negocio a internet.", fontSize = 12.sp, color = ex.muted)
            a?.hasCard == true -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = ::sendLink, enabled = !busy, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)) {
                    Text("Cambiar tarjeta", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = { confirmRemove = true }, enabled = !busy, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)) {
                    Text("Quitar tarjeta", fontWeight = FontWeight.Bold, color = ex.danger, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
            }
            else -> OutlinedButton(onClick = ::sendLink, enabled = !busy, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)) {
                Text(if (busy) "Creando el enlace…" else if (a?.linkCode?.isNotBlank() == true) "Reenviar enlace para guardar su tarjeta" else "Enviar enlace para guardar su tarjeta",
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (confirmRemove && a != null) ConfirmDialog(
        "¿Quitar la tarjeta de $clientName?", "Se borra aquí y en el banco. La membresía ya no se cobra sola: se renueva en la caja como siempre.", "Quitar tarjeta",
        onConfirm = {
            confirmRemove = false
            val c = cloud ?: run { app.toast("Esto necesita internet"); return@ConfirmDialog }
            scope.launch {
                runCatching { c.autoPayRemove(a.id) }.onSuccess { app.toast(it.message); runCatching { c.pull() } }.onFailure { app.toast(it.message ?: "Esto necesita internet") }
            }
        },
        onDismiss = { confirmRemove = false }, destructive = true,
    )
}

/**
 * Para el aviso por WhatsApp de una membresía cuyo cobro automático falló: un enlace nuevo donde el cliente paga la renovación
 * (o cambia su tarjeta). Vacío si no aplica o no hay internet (el aviso sale igual, sin el enlace).
 */
suspend fun AppState.autoPayRetryLine(kind: String, memberId: Long): String {
    val a = runCatching { repo.db.autoPayQueries.byMember(kind, memberId).executeAsOneOrNull() }.getOrNull() ?: return ""
    if (!a.hasCard || a.state !in setOf(Payments.AUTO_FAILED, Payments.AUTO_OFF, Payments.AUTO_EXPIRED_CARD) || !Payments.autoOn(settingsNow)) return ""
    val url = runCatching { graph.cloud?.autoPayLink(kind, memberId)?.url }.getOrNull() ?: return ""
    val why = if (a.state == Payments.AUTO_EXPIRED_CARD) "tu tarjeta está vencida" else a.reason.substringAfter(": ").ifBlank { "el banco no lo aprobó" }.replaceFirstChar { it.lowercase() }
    return "\n\nNo pudimos cobrar tu ${Payments.cardLabel(a.brand, a.last4)} ($why). Paga o cambia tu tarjeta aquí: $url"
}

/** Ventana con la tarjeta "Cobro automático" (masajes: se abre desde el menú de cada miembro). */
@Composable
fun AutoPayDialog(kind: String, memberId: Long, clientName: String, phone: String, planName: String, priceText: String, dueAt: Long, live: Boolean, onDone: () -> Unit) {
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = {
            Column {
                Text(clientName)
                Text("$planName · $priceText/mes", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
        },
        text = { AutoPayCard(kind, memberId, clientName, phone, planName, dueAt, live) },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDone) { Text("Cerrar") } },
    )
}
