package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SpaNotes
import com.vitrinapos.data.Time
import com.vitrinapos.data.lastSpaNote
import com.vitrinapos.data.saveSpaNote
import com.vitrinapos.data.saveSpaNoteOptions
import com.vitrinapos.data.spaNoteOf
import com.vitrinapos.data.spaNoteOptionsFlow
import com.vitrinapos.data.spaNoteOptionsNow
import com.vitrinapos.data.spaNotesOfClient
import com.vitrinapos.data.spaNotesTick
import com.vitrinapos.db.Appointment
import com.vitrinapos.db.SpaNote
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Masajes (96): la nota de cada sesión =================

/** Una opción para tocar (zona, aceite): verde suave y en negrita si está elegida; con borde si no. */
@Composable
private fun NoteChip(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text,
        Modifier.clip(shape).background(if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (on) AppTheme.extra.okSoft else AppTheme.extra.line, shape).clickable(onClick = onClick).testTag(tag)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) AppTheme.extra.ok else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
    )
}

/** Suave | Media | Fuerte, pegados (tocar la elegida la quita). */
@Composable
private fun PressureSegment(selected: String, onPick: (String) -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.clip(shape).border(1.dp, AppTheme.extra.line, shape)) {
        SpaNotes.PRESSURES.forEach { p ->
            val on = p == selected
            Text(SpaNotes.pressureLabel(p), Modifier.clickable { onPick(if (on) "" else p) }.background(if (on) AppTheme.extra.okSoft else Color.Transparent)
                .testTag("nota-presion-$p").padding(horizontal = 12.dp, vertical = 6.dp),
                fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) AppTheme.extra.ok else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
    }
}

/**
 * "Notas de la sesión · Laura Méndez" al terminar la cita, antes de "¿Agendamos la próxima?": zonas (varias), presión, aceite
 * (uno) y "Cómo va / para la próxima". "Saltar" no guarda nada. En la computadora es una ventana y en el celular una hoja
 * de abajo. Si la cita ya tenía su nota, sale llena (guardar la cambia).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionNotesSheet(a: Appointment, onClose: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val optsFlow = remember(app.repo) { app.repo.spaNoteOptionsFlow() }
    val opts by optsFlow.collectAsState(remember(app.repo) { app.repo.spaNoteOptionsNow() })
    val zones = remember { mutableStateListOf<String>() }
    var pressure by remember { mutableStateOf("") }
    var oil by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Si ya tenía nota (se terminó otra vez, o desde otro equipo), sale llena.
    val old by produceState<SpaNote?>(null, a.id) { value = app.repo.spaNoteOf(a.id) }
    var filled by remember { mutableStateOf(false) }
    old?.let { n ->
        if (!filled) {
            filled = true
            zones.clear(); zones.addAll(SpaNotes.split(n.zones)); pressure = n.pressure; oil = n.oil; note = n.note
        }
    }
    com.vitrinapos.ui.components.AdaptiveSheet(onDismiss = onClose, width = 520.dp, maxHeight = 640.dp, tag = "hoja-notas") { phone ->
        com.vitrinapos.ui.components.SheetTitle("Notas de la sesión · ${a.clientName}", onClose,
            subtitle = listOf(a.service, a.therapist, "${Time.dayName(a.startAt).lowercase()} ${Time.time(a.startAt)}").filter { it.isNotBlank() }.joinToString(" · "),
            subtitleLines = 2)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Zonas", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (opts.zones + zones.filter { z -> opts.zones.none { it.equals(z, true) } }).forEach { z ->
                    val on = zones.any { it.equals(z, true) }
                    NoteChip(z, on, "nota-zona-$z") { if (on) zones.removeAll { it.equals(z, true) } else zones += z }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Presión", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            PressureSegment(pressure) { pressure = it }
            Spacer(Modifier.height(4.dp))
            Text("Aceite", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (opts.oils + listOf(oil).filter { o -> o.isNotBlank() && opts.oils.none { it.equals(o, true) } }).forEach { o ->
                    val on = oil.equals(o, true)
                    NoteChip(o, on, "nota-aceite-$o") { oil = if (on) "" else o }
                }
            }
            Spacer(Modifier.height(4.dp))
            TextInput(note, { note = it.take(500) }, "Cómo va / para la próxima", singleLine = false)
        }
        com.vitrinapos.ui.components.SheetButtons(phone, secondary = { m ->
            OutlinedButton(onClick = onClose, modifier = m.testTag("nota-saltar"), shape = RoundedCornerShape(12.dp)) { Text("Saltar") }
        }) { m ->
            val empty = zones.isEmpty() && pressure.isBlank() && oil.isBlank() && note.isBlank()
            Button(enabled = !busy && !empty, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.saveSpaNote(a.id, zones.toList(), pressure, oil, note) }
                        .onSuccess { app.toast("Nota guardada"); onClose() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar la nota") }
                }
            }, modifier = m.testTag("nota-guardar"), shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Guardando…" else "Guardar", fontWeight = FontWeight.Bold) }
        }
    }
}

/** "Última vez: espalda y cuello, presión media, lavanda." y la nota, para la cita siguiente del mismo cliente. */
fun lastVisitText(n: SpaNote) = buildAnnotatedString {
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Última vez: ") }
    val s = SpaNotes.summary(n)
    append(if (s.isNotBlank()) "$s." else "${Time.shortDate(n.sessionAt)}.")
    if (n.note.isNotBlank()) append("\n\"${n.note}\"")
}

/** En el detalle de la cita: la última nota del mismo cliente (no sale si no hay). */
@Composable
fun LastSessionCard(a: Appointment) {
    val app = LocalAppState.current
    val tickFlow = remember(app.repo) { app.repo.spaNotesTick() }
    val tick by tickFlow.collectAsState(0L)
    val last by produceState<SpaNote?>(null, a.id, a.clientId, a.startAt, tick) { value = app.repo.lastSpaNote(a) }
    val n = last ?: return
    AppCard(Modifier.fillMaxWidth().testTag("ultima-vez")) {
        Text(lastVisitText(n), fontSize = 13.sp)
        Text(listOf(Time.shortDate(n.sessionAt), n.therapist).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

/**
 * La línea de tiempo de las sesiones del cliente en su ficha: fecha, servicio y terapeuta; zonas, presión y aceite; y la nota.
 * Solo sale si tiene notas.
 */
@Composable
fun ClientSessionTimeline(clientId: Long) {
    val app = LocalAppState.current
    val tickFlow = remember(app.repo) { app.repo.spaNotesTick() }
    val tick by tickFlow.collectAsState(0L)
    val notes by produceState(emptyList<SpaNote>(), clientId, tick) { value = app.repo.spaNotesOfClient(clientId) }
    if (notes.isEmpty()) return
    SectionTitle("Historial de sesiones")
    AppCard(Modifier.testTag("historial-sesiones"), padding = PaddingValues(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp)) {
        notes.forEachIndexed { i, n ->
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                // La línea de tiempo: un punto por sesión y la raya que los une.
                Box(Modifier.width(18.dp).fillMaxHeight()) {
                    Box(Modifier.align(Alignment.TopCenter).width(2.dp).fillMaxHeight().background(AppTheme.extra.line))
                    Box(Modifier.padding(top = 4.dp).align(Alignment.TopCenter).size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).padding(bottom = if (i < notes.lastIndex) 14.dp else 0.dp)) {
                    val day = if (Time.startOfDay(n.sessionAt) == Time.startOfDay()) "Hoy" else Time.shortDate(n.sessionAt)
                    Text(listOf(day, n.service.removeSuffix(" min"), n.therapist).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    SpaNotes.detail(n).takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 12.sp, color = AppTheme.extra.muted) }
                    if (n.note.isNotBlank()) Text(n.note, fontSize = 13.sp)
                }
            }
        }
    }
}

/** Masajes → Terapeutas: las zonas y los aceites que salen en la nota de la sesión (vienen con unos de entrada). */
@Composable
fun SpaNoteOptionsCard() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val optsFlow = remember(app.repo) { app.repo.spaNoteOptionsFlow() }
    val opts by optsFlow.collectAsState(remember(app.repo) { app.repo.spaNoteOptionsNow() })
    var edit by remember { mutableStateOf(false) }
    val canEdit = app.can(Permission.SETTINGS)
    AppCard(Modifier.testTag("opciones-notas"), onClick = if (canEdit) ({ edit = true }) else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Notas de la sesión", fontWeight = FontWeight.Bold)
                Text("Zonas: ${opts.zones.joinToString(", ")}", fontSize = 12.sp, color = AppTheme.extra.muted)
                Text("Aceites: ${opts.oils.joinToString(", ")}", fontSize = 12.sp, color = AppTheme.extra.muted)
                Text("Presión: Suave, Media o Fuerte", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (canEdit) TextButton(onClick = { edit = true }) { Text("Cambiar") }
        }
    }
    if (edit) {
        var zones by remember { mutableStateOf(opts.zones.joinToString(", ")) }
        var oils by remember { mutableStateOf(opts.oils.joinToString(", ")) }
        var busy by remember { mutableStateOf(false) }
        com.vitrinapos.ui.components.AdaptiveSheet(onDismiss = { edit = false }, width = 480.dp, tag = "hoja-opciones-notas") { phone ->
            com.vitrinapos.ui.components.SheetTitle("Notas de la sesión", { edit = false }, subtitle = "Lo que se toca al terminar la cita", subtitleLines = 2)
            Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextInput(zones, { zones = it }, "Zonas (separadas por coma)", singleLine = false)
                TextInput(oils, { oils = it }, "Aceites (separados por coma)", singleLine = false)
                Text("Si dejas una vacía, vuelven las de entrada.", fontSize = 12.sp, color = AppTheme.extra.muted)
                TextButton(onClick = { zones = SpaNotes.DEFAULT_ZONES.joinToString(", "); oils = SpaNotes.DEFAULT_OILS.joinToString(", ") }) { Text("Volver a las de entrada") }
            }
            com.vitrinapos.ui.components.SheetButtons(phone, secondary = { m -> OutlinedButton(onClick = { edit = false }, modifier = m, shape = RoundedCornerShape(12.dp)) { Text("Cancelar") } }) { m ->
                Button(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        runCatching { app.repo.saveSpaNoteOptions(SpaNotes.split(zones), SpaNotes.split(oils)) }
                            .onSuccess { app.toast("Guardado"); edit = false }
                            .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                    }
                }, modifier = m.testTag("opciones-notas-guardar"), shape = RoundedCornerShape(12.dp)) { Text("Guardar", fontWeight = FontWeight.Bold) }
            }
        }
    }
}
