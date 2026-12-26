package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.deviceName
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairMessages
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.Time
import com.vitrinapos.data.code
import com.vitrinapos.data.photoList
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import java.net.URLEncoder

// ================= Fotos, diagnóstico del técnico, presupuesto aprobado y "¿Le aviso por WhatsApp?" (73) =================

/** Solo para las capturas: abre "¿Le aviso por WhatsApp?" en esa orden (null = como siempre). */
object ReadyPromptPreview {
    var openFor: Long? = null
}

/** Un borde punteado (el cuadro de "+ Foto"). */
private fun Modifier.dashedBorder(color: Color, radius: Float = 12f): Modifier = drawBehind {
    val r = radius * density
    drawRoundRect(color, cornerRadius = CornerRadius(r, r), style = Stroke(width = 1.6f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f * density, 5f * density))))
}

/**
 * "📷 Fotos · N": las fotos de la orden (tocar una la abre en grande) y "+ Foto" para agregar más en cualquier momento,
 * también después de entregar (con la cámara o de la galería). Sin permiso del taller solo se ven.
 */
@Composable
fun RepairPhotosCard(r: RepairOrder, onOpen: (Int) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val canEdit = app.can(Permission.WORKSHOP)
    val photos = r.photoList
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val picker = rememberImagePicker { temp ->
        if (temp != null) {
            busy = true
            scope.launch {
                try {
                    val name = app.repo.importImage(temp, "r")
                    temp.delete()
                    if (name == null) { app.toast("No se pudo leer la foto"); return@launch }
                    // Las fotos de ahora (otro equipo pudo agregar una mientras tanto).
                    val now = app.repo.repairById(r.id)?.photoList ?: photos
                    runCatching { app.repo.setRepairPhotos(r.id, now + name) }
                        .onSuccess { app.toast("Foto agregada a ${r.code}") }
                        .onFailure { app.toast(it.message ?: "No se pudo agregar la foto") }
                } finally { busy = false }
            }
        }
    }
    fun add() { if (picker.canTakePhoto) menu = true else picker.pickFromGallery() }
    AppCard(Modifier.fillMaxWidth().testTag("fotos-orden")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📷 Fotos" + if (photos.isNotEmpty()) " · ${photos.size}" else "", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (canEdit) Box {
                Text(
                    "+ Agregar foto", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !busy) { add() }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("agregar-foto"),
                )
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Tomar foto") }, onClick = { menu = false; picker.takePhoto() })
                    DropdownMenuItem(text = { Text("Elegir de la galería") }, onClick = { menu = false; picker.pickFromGallery() })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val perRow = 4
            val ratio = if (maxWidth >= 480.dp) 1.75f else 1.06f
            val slots: List<String?> = photos + if (canEdit) listOf(null) else emptyList()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                slots.chunked(perRow).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { ph ->
                            val m = Modifier.weight(1f).aspectRatio(ratio)
                            if (ph != null) PhotoThumb(ph, m.testTag("foto-orden-${photos.indexOf(ph)}"), maxSide = 640) { onOpen(photos.indexOf(ph)) }
                            else Box(
                                m.clip(RoundedCornerShape(12.dp)).dashedBorder(AppTheme.extra.muted.copy(alpha = 0.55f)).clickable(enabled = !busy) { add() }.testTag("mas-foto"),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                else Text("＋ Foto", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (photos.isNotEmpty()) "Toca una para verla en grande (acercar, pasar a la siguiente, compartir)."
            else "Fotos de golpes y rayones, o de la pieza cambiada: protegen al negocio si el cliente reclama.",
            fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 17.sp,
        )
    }
}

/** El fondo lila del diagnóstico del técnico (en oscuro, un gris con un toque lila). */
@Composable
private fun diagnosisColors(): Pair<Color, Color> =
    if (AppTheme.extra.isDark) Color(0xFF26243A) to Color(0xFFC9C3F5) else Color(0xFFF5F4FD) to Color(0xFF4B3FA6)

/**
 * "🔒 Diagnóstico del técnico · solo lo ve el taller" con el texto; tocarlo lo cambia. Nunca sale en el recibo, la venta,
 * la página del cliente ni el WhatsApp.
 */
@Composable
fun RepairDiagnosisBox(text: String, onChange: (() -> Unit)?) {
    val (bg, accent) = diagnosisColors()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg)
            .then(if (onChange != null) Modifier.clickable(onClick = onChange) else Modifier).padding(horizontal = 12.dp, vertical = 9.dp)
            .testTag("diagnostico-tecnico"),
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)) { append("🔒 Diagnóstico del técnico") }
                withStyle(SpanStyle(color = AppTheme.extra.muted)) { append(" · solo lo ve el taller") }
                if (onChange != null) {
                    append("  ")
                    withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append("Cambiar") }
                }
            },
            fontSize = 13.5.sp,
        )
        Text(text, fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 18.sp)
    }
}

/** Escribir o cambiar el diagnóstico del técnico. Vacío lo quita. */
@Composable
fun RepairDiagnosisDialog(r: RepairOrder, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var text by remember(r.id) { mutableStateOf(r.diagnosis) }
    var busy by remember { mutableStateOf(false) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (r.diagnosis.isBlank()) "Diagnóstico del técnico" else "Cambiar el diagnóstico") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(text, { text = it.take(RepairInfo.DIAGNOSIS_MAX) }, "Qué tiene el equipo y qué se le hizo", singleLine = false, minLines = 3,
                    placeholder = "Ej.: Puerto de carga sulfatado; se limpió y se cambió el flex")
                Text("🔒 Solo lo ve el taller: no sale en el recibo, la venta, la página del cliente ni el WhatsApp.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            EnterTextButton(enabled = !busy && text.trim() != r.diagnosis.trim(), onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.setRepairDiagnosis(r.id, text) }
                        .onSuccess { app.toast(if (text.isBlank()) "Diagnóstico quitado" else "Diagnóstico guardado"); onDismiss() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar el diagnóstico") }
                }
            }) { Text(if (text.isBlank() && r.diagnosis.isNotBlank()) "Quitar el diagnóstico" else "Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** "Presupuesto aprobado   ✓ por WhatsApp · 19/12 3:30 p. m." (tocarlo lo cambia). */
@Composable
fun RepairApprovedRow(r: RepairOrder, onChange: (() -> Unit)?) {
    val at = r.approvedAt ?: return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).then(if (onChange != null) Modifier.clickable(onClick = onChange) else Modifier)
            .padding(vertical = 3.dp).testTag("presupuesto-aprobado"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Presupuesto aprobado", color = AppTheme.extra.muted, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(12.dp))
        val d = Time.local(at)
        Text(
            textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f),
            text =
            "✓ ${RepairInfo.channelPhrase(r.approvedVia)} · ${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')} ${Time.time(at)}",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** "¿Por dónde aprobó el presupuesto?": WhatsApp, En persona o Llamada. Ya aprobado, también "Quitar la aprobación". */
@Composable
fun RepairApprovalDialog(r: RepairOrder, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var via by remember { mutableStateOf(RepairInfo.channel(r.approvedVia) ?: RepairInfo.WHATSAPP) }
    var busy by remember { mutableStateOf(false) }
    fun save(v: String) {
        busy = true
        scope.launch {
            runCatching { app.repo.setRepairApproval(r.id, v) }
                .onSuccess { app.toast(if (v.isBlank()) "Se quitó la aprobación" else "Presupuesto aprobado · $v"); onDismiss() }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Presupuesto aprobado") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("¿Por dónde lo aprobó el cliente?", fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RepairInfo.channels.forEach { c ->
                        FlatFilterChip(selected = via == c, onClick = { via = c }, label = { Text(c) }, shape = RoundedCornerShape(10.dp))
                    }
                }
                Text("Queda en el historial con la hora. El cliente no lo ve.", fontSize = 12.sp, color = AppTheme.extra.muted)
                if (r.approvedAt != null) TextButton(onClick = { save("") }, enabled = !busy) { Text("Quitar la aprobación", color = AppTheme.extra.danger) }
            }
        },
        confirmButton = { EnterTextButton(enabled = !busy, onClick = { save(via) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Hay a quién avisarle por WhatsApp (un teléfono que sirve). */
fun canWhatsApp(r: RepairOrder, country: String): Boolean = whatsappNumber(r.clientPhone, country) != null

/**
 * "✅ Listo para entregar · ¿Le aviso a <cliente> por WhatsApp?" al marcar la orden como lista: el mensaje ya escrito (con
 * el saldo de "Debe pagar al retirar", o "Ya está pagado") y "Ahora no" / "💬 Enviar por WhatsApp" (Enter envía, Esc no).
 */
@Composable
fun ReadyWhatsAppDialog(r: RepairOrder, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    LaunchedEffect(Unit) { app.ensureRepairKey() }
    val link = app.repairStatusLink(r.number)
    val allLines by app.repo.repairLines.collectAsState()
    val text = RepairMessages.ready(s, r, link, RepairInfo.linesTotal(r, allLines))
    val number = whatsappNumber(r.clientPhone, s.whatsappCountry)
    val green = Color(0xFF1FA45B)
    // WhatsApp automático: si el cliente aceptó y "Equipo listo" está aprobado y encendido, la nube ya se lo avisa sola.
    val clients by app.repo.clients.collectAsState()
    val waConf by app.repo.waConf.collectAsState()
    val client = r.clientId?.let { id -> clients.firstOrNull { it.id == id } }
    if (app.graph.cloud != null && com.vitrinapos.data.WhatsAppAuto.willSend(waConf, com.vitrinapos.data.WhatsAppAuto.Tpl.REPAIR_READY,
            client?.copy(phone = r.clientPhone.ifBlank { client.phone }), s.whatsappCountry)) {
        AppAlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag("listo-whatsapp-automatico"),
            title = { Text("✅ Listo para entregar", fontWeight = FontWeight.ExtraBold, fontSize = 21.sp) },
            text = { Text("💬 A ${r.clientName.trim()} le llega solo por WhatsApp automático que su ${r.deviceName} está listo.", fontSize = 14.sp, lineHeight = 20.sp) },
            confirmButton = { EnterButton(onClick = onDismiss, colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = Color.White), shape = RoundedCornerShape(12.dp)) { Text("Listo", fontWeight = FontWeight.Bold) } },
        )
        return
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("listo-whatsapp"),
        title = {
            Column {
                Text("✅ Listo para entregar", fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
                Spacer(Modifier.height(2.dp))
                Text("¿Le aviso a ${r.clientName.trim()} por WhatsApp?", style = MaterialTheme.typography.bodyMedium, color = AppTheme.extra.muted)
            }
        },
        text = {
            Surface(shape = RoundedCornerShape(14.dp), color = if (AppTheme.extra.isDark) Color(0xFF1C2E25) else Color(0xFFEAF6EF), modifier = Modifier.fillMaxWidth()) {
                Text(text, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(14.dp).heightIn(max = 260.dp).touchVerticalScroll(rememberScrollState()))
            }
        },
        confirmButton = {
            EnterButton(
                enabled = number != null,
                onClick = {
                    val url = "https://wa.me/$number?text=" + URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                    if (app.platform.openUrl(url)) {
                        // Queda en el historial como "💬 Aviso por WhatsApp: Ya está listo" (no cambia el estado).
                        scope.launch { runCatching { app.repo.setRepairStatus(r.id, r.status, RepairReturns.whatsAppNote(RepairMessages.READY_TITLE)) } }
                    } else {
                        app.platform.shareText(text, "Mensaje para ${r.clientName}")
                        app.toast("No se pudo abrir WhatsApp: el mensaje se copió para pegarlo")
                    }
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
                modifier = Modifier.testTag("enviar-whatsapp"),
            ) { Text("💬 Enviar por WhatsApp", fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1) }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, AppTheme.extra.line),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) { Text("Ahora no", fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1) }
        },
    )
}
