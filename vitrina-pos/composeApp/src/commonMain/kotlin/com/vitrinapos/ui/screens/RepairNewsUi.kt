package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import com.vitrinapos.sees
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.RepairNews
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.deviceName
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.SheetButtons
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import java.net.URLEncoder

// ================= Taller: novedad al cliente =================

/** El ámbar del recordatorio "⏳ 3 días sin novedad · Enviar". */
private val NewsAmber = Color(0xFFB7791F)
private val NewsAmberSoft = Color(0xFFFFF4DC)
private val NewsAmberLine = Color(0xFFE6B03C)

/**
 * Solo para las capturas de la guía: la ventana abierta en la orden ([openFor]) o en la lista del taller ([listFor]), con
 * este texto ya escrito ([text]) y "Cambiar la entrega estimada" encendido ([eta]).
 */
object RepairNewsPreview {
    var openFor: Long? = null
    var listFor: Long? = null
    var text: String? = null
    var eta = false
    /** Como un negocio en la nube con la consulta en línea (las capturas no tienen nube). */
    var online = false
    fun clear() { openFor = null; listFor = null; text = null; eta = false; online = false }
}

/**
 * "Enviar novedad al cliente": ventana en la computadora y hoja de abajo en el celular. Los mensajes rápidos (tocar uno
 * llena el texto), el texto que se puede cambiar, "Cambiar la entrega estimada" (como al editar la orden) y "Avisarle
 * también por WhatsApp" (con el enlace de su consulta). El cliente la ve en la página de su orden.
 */
@Composable
fun RepairNewsSheet(r: RepairOrder, onDismiss: () -> Unit, startEta: Boolean = false, startWhatsApp: Boolean = false) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    LaunchedEffect(Unit) { app.ensureRepairKey() }
    val quick = remember(s.repairNewsQuick) { RepairNews.quick(s.repairNewsQuick) }
    // Sin la consulta en línea el cliente no tiene página: la novedad solo le llega por WhatsApp.
    val online = (app.graph.inCloud || RepairNewsPreview.online) && app.sees(com.vitrinapos.data.Feature.TALLER, s) && s.repairOnline
    var text by remember(r.id) { mutableStateOf(RepairNewsPreview.text ?: quick.firstOrNull().orEmpty()) }
    var etaOn by remember { mutableStateOf(startEta || RepairNewsPreview.eta) }
    var etaDays by remember { mutableStateOf(1) }
    var calendar by remember { mutableStateOf(false) }
    var whatsApp by remember { mutableStateOf(startWhatsApp || !online) }
    var busy by remember { mutableStateOf(false) }
    // Sin un teléfono que sirva, después de enviar se abre "Avisar por WhatsApp" para escribirlo.
    var waText by remember { mutableStateOf<String?>(null) }
    val client by produceState<com.vitrinapos.db.Client?>(null, r.clientId) { value = r.clientId?.let { app.repo.clientById(it) } }
    val newEta = if (etaOn) Time.addDays(Time.startOfDay(), etaDays) + 18 * 3_600_000L else null
    val clean = RepairNews.clean(text)

    fun send() {
        if (busy || clean.isEmpty()) return
        busy = true
        scope.launch {
            runCatching { app.repo.sendRepairNews(r.id, clean, newEta) }
                .onSuccess {
                    app.toast(if (online) "Novedad enviada: el cliente ya la ve en su página" else "Novedad guardada en el historial")
                    if (!whatsApp) { onDismiss(); return@onSuccess }
                    val number = whatsappNumber(RepairPhone.initial(client?.phone, r.clientPhone), s.whatsappCountry)
                    val msg = RepairNews.whatsAppText(s, r, clean, app.repairStatusLink(r.number))
                    if (number != null && app.platform.openUrl("https://wa.me/$number?text=" + URLEncoder.encode(msg, "UTF-8").replace("+", "%20"))) {
                        // Queda en el historial como "💬 Aviso por WhatsApp: Novedad" (con el mismo estado: no cambia la orden).
                        runCatching { app.repo.setRepairStatus(r.id, r.status, RepairReturns.whatsAppNote(RepairNews.WHATSAPP_TITLE)) }
                        onDismiss()
                    } else waText = clean
                }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo enviar la novedad") }
        }
    }

    waText?.let { t ->
        WhatsAppDialog(r, news = t, onDismiss = onDismiss)
        return
    }
    AdaptiveSheet(onDismiss = onDismiss, width = 600.dp, maxHeight = 860.dp, tag = "enviar-novedad") { phone ->
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("Enviar novedad al cliente", fontSize = if (phone) 19.sp else 21.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(2.dp))
                Text(
                    buildAnnotatedString {
                        append(listOf(r.deviceName, r.clientName.trim()).filter { it.isNotBlank() }.joinToString(" · ") + " · sigue ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(RepairStatus.label(r.status)) }
                        append(if (online) ". El cliente lo verá en su página de consulta." else ".")
                    },
                    fontSize = 13.5.sp, color = AppTheme.extra.muted, lineHeight = 18.sp,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, "Cerrar", tint = AppTheme.extra.muted) }
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("MENSAJES RÁPIDOS", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, letterSpacing = 0.8.sp)
            quick.forEachIndexed { i, q ->
                val on = clean == q
                Surface(
                    onClick = { text = q }, shape = RoundedCornerShape(14.dp),
                    color = if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
                    modifier = Modifier.fillMaxWidth().testTag("novedad-rapida-$i"),
                ) { Text(q, fontSize = 14.5.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) }
            }
            Spacer(Modifier.height(2.dp))
            TextInput(
                text, { text = it.take(RepairNews.MAX_LEN) }, "Mensaje para el cliente", singleLine = false, minLines = 3,
                hint = "Puedes cambiar el texto antes de enviarlo." + if (text.length > RepairNews.MAX_LEN - 60) " (${text.length}/${RepairNews.MAX_LEN})" else "",
                hintColor = AppTheme.extra.muted, modifier = Modifier.fillMaxWidth().testTag("novedad-texto"),
            )
            if (!online) WarnNote("Tu negocio no tiene la consulta en línea encendida: el cliente solo verá la novedad si le avisas por WhatsApp.")
            NewsToggle(
                "Cambiar la entrega estimada",
                (r.estimatedAt?.let { "Ahora: ${Time.relativeDay(it).lowercase()} ${Time.time(it)}" } ?: "Ahora: sin fecha") +
                    (newEta?.let { " → " + DatePick.dayShort(Time.local(it).date) } ?: ""),
                etaOn, "novedad-entrega",
            ) { etaOn = it }
            if (etaOn) {
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val presets = listOf(1 to "Mañana", 2 to "2 días", 3 to "3 días", 7 to "1 semana")
                    presets.forEach { (n, t) -> FlatFilterChip(selected = etaDays == n, onClick = { etaDays = n }, label = { Text(t) }, shape = RoundedCornerShape(10.dp)) }
                    val other = etaDays.takeIf { n -> presets.none { it.first == n } }
                    FlatFilterChip(selected = other != null, onClick = { calendar = true }, shape = RoundedCornerShape(10.dp),
                        label = { Text(other?.let { "📅 " + DatePick.dayShort(Time.local(Time.addDays(Time.startOfDay(), it)).date) } ?: "📅 Otro día") })
                }
            }
            HorizontalDivider(color = AppTheme.extra.line)
            NewsToggle("Avisarle también por WhatsApp", "Con el enlace de su consulta", whatsApp, "novedad-whatsapp") { whatsApp = it }
        }
        SheetButtons(
            phone,
            secondary = { m ->
                OutlinedButton(onClick = onDismiss, modifier = m, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, AppTheme.extra.line)) {
                    Text("Cancelar", fontWeight = FontWeight.Bold)
                }
            },
        ) { m ->
            EnterButton(
                onClick = ::send, enabled = !busy && clean.isNotEmpty(), modifier = m.testTag("novedad-enviar"), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
                contentPadding = PaddingValues(horizontal = 22.dp),
            ) { Text("Enviar novedad", fontWeight = FontWeight.Bold, fontSize = 15.5.sp, maxLines = 1) }
        }
    }
    if (calendar) {
        val today = Time.local(Time.now()).date
        com.vitrinapos.ui.components.DatePickerDialog("Entrega estimada", Time.local(Time.addDays(Time.startOfDay(), etaDays)).date, { calendar = false },
            future = true, min = today) { day -> etaDays = (day.toEpochDays() - today.toEpochDays()).toInt().coerceAtLeast(0); calendar = false }
    }
}

/** Un renglón con su interruptor ("Cambiar la entrega estimada", "Avisarle también por WhatsApp"). */
@Composable
private fun NewsToggle(title: String, sub: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChange(!checked) }.padding(vertical = 6.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked, onChange)
    }
}

/** "⏳ 3 días sin novedad · Enviar" en ámbar con borde punteado: tocarlo abre "Enviar novedad al cliente". */
@Composable
fun RepairNewsChip(days: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val dark = AppTheme.extra.isDark
    val fg = if (dark) Color(0xFFF2C46B) else NewsAmber
    val bg = if (dark) Color(0xFF3A2E14) else NewsAmberSoft
    Text(
        RepairNews.staleText(days), color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(999.dp)).background(bg)
            .drawBehind {
                drawRoundRect(NewsAmberLine, cornerRadius = CornerRadius(size.height / 2), style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f))))
            }
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 3.dp).testTag("sin-novedad"),
    )
}

/** El botón "💬 Enviar novedad al cliente" de la orden (mientras el equipo sigue en el taller). */
@Composable
fun RepairNewsButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, modifier = modifier.fillMaxWidth().height(46.dp).testTag("enviar-novedad-orden"), shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, AppTheme.extra.line),
    ) { Text("💬 Enviar novedad al cliente", fontWeight = FontWeight.Bold) }
}

// ================= Configuración → Taller =================

/** "Recordar enviar novedad después de": Nunca, 1 día, 2 días… */
@Composable
fun RepairNewsRemindRow(days: Int, onChange: (Int) -> Unit) {
    AppCard {
        Text("Recordar enviar novedad después de", fontWeight = FontWeight.SemiBold)
        Text("En la lista del taller sale \"⏳ N días sin novedad\" cuando un equipo lleva esos días sin cambiar de estado ni recibir una novedad.",
            fontSize = 12.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (RepairNews.remindOptions + listOf(days).filter { it !in RepairNews.remindOptions }).forEach { n ->
                FlatFilterChip(selected = days == n, onClick = { onChange(n) }, label = { Text(RepairNews.remindLabel(n)) }, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("recordar-novedad-$n"))
            }
        }
    }
}

/** "Mensajes rápidos de novedad": agregar, cambiar, quitar y ordenar (vacío = los de fábrica). */
@Composable
fun RepairNewsQuickEditor(stored: String, onChange: (String) -> Unit) {
    val list = RepairNews.quick(stored)
    var editing by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    fun save(l: List<String>) = onChange(RepairNews.formatQuick(l))
    AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp), modifier = Modifier.testTag("mensajes-rapidos")) {
        Text("Mensajes rápidos de novedad", fontWeight = FontWeight.SemiBold)
        Text("Salen en \"Enviar novedad al cliente\": tocar uno llena el texto. Toca uno para cambiarlo.", fontSize = 12.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(4.dp))
        list.forEachIndexed { i, q ->
            if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { editing = i }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    IconButton(onClick = { save(list.toMutableList().apply { add(i - 1, removeAt(i)) }) }, enabled = i > 0, modifier = Modifier.size(28.dp)) { Icon(Icons.Rounded.KeyboardArrowUp, "Subir") }
                    IconButton(onClick = { save(list.toMutableList().apply { add(i + 1, removeAt(i)) }) }, enabled = i < list.lastIndex, modifier = Modifier.size(28.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "Bajar") }
                }
                Spacer(Modifier.width(8.dp))
                Text(q, fontSize = 14.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = { save(list.filterIndexed { j, _ -> j != i }) }, enabled = list.size > 1) { Icon(Icons.Rounded.Delete, "Quitar", tint = AppTheme.extra.danger) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (list.size < RepairNews.QUICK_MAX) TextButton(onClick = { adding = true }, modifier = Modifier.testTag("agregar-mensaje-rapido")) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar mensaje")
            }
            Spacer(Modifier.weight(1f))
            if (stored.isNotBlank()) TextButton(onClick = { onChange("") }) { Text("Volver a los de fábrica") }
        }
    }
    editing?.let { i ->
        QuickMessageDialog(list.getOrElse(i) { "" }, onDismiss = { editing = null }) { t -> save(list.toMutableList().apply { set(i, t) }); editing = null }
    }
    if (adding) QuickMessageDialog("", onDismiss = { adding = false }) { t -> save(list + t); adding = false }
}

@Composable
private fun QuickMessageDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.isBlank()) "Nuevo mensaje rápido" else "Cambiar el mensaje") },
        text = {
            TextInput(text, { text = it.take(RepairNews.MAX_LEN) }, "Mensaje para el cliente", singleLine = false, minLines = 3,
                placeholder = "Ej.: Ya tenemos la pieza; hoy lo terminamos.")
        },
        confirmButton = { EnterTextButton(enabled = RepairNews.clean(text).isNotEmpty(), onClick = { onSave(RepairNews.clean(text)) }) { Text("Aceptar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
