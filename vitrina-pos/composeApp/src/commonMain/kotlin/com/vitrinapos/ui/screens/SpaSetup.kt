package com.vitrinapos.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Clock
import com.vitrinapos.data.SpaPreset
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

/**
 * "Prepara tu centro" (centro de masajes): servicios con precio, cabinas, terapeutas con comisión y horario, y el
 * horario del centro. Sale al crear la cuenta como centro de masajes y queda en Inicio hasta terminarlo.
 */
@Composable
fun SpaSetupScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val users by app.repo.users.collectAsState()
    var step by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val existing = app.repo.products.value.map { it.name.lowercase() }.toSet()
    val presets = remember { mutableStateListOf<SpaPreset>().apply { addAll(SpaPreset.defaults) } }
    val on = remember { mutableStateListOf<Boolean>().apply { addAll(SpaPreset.defaults.map { it.name.lowercase() !in existing }) } }
    val rooms = remember { mutableStateListOf<String>().apply { addAll(s.spaRooms.split(',').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("Cabina 1", "Cabina 2") }) } }
    val therapists = remember {
        mutableStateListOf<Therapist>().apply {
            addAll(Therapists.parse(s.spaTherapists).ifEmpty { users.filter { it.active == 1L }.map { Therapist(it.name, 30) } }.ifEmpty { listOf(Therapist("", 30)) })
        }
    }
    var open by remember { mutableStateOf(s.spaOpen.ifBlank { "09:00" }) }
    var close by remember { mutableStateOf(s.spaClose.ifBlank { "19:00" }) }
    var buffer by remember { mutableStateOf(if (s.spaSetupDone) s.spaBuffer else 10) }
    val steps = listOf(
        WizardStep("Servicios y precios", "${on.count { it }} elegidos"),
        WizardStep("Cabinas", "${rooms.count { it.isNotBlank() }} cabinas"),
        WizardStep("Terapeutas", therapists.filter { it.name.isNotBlank() }.joinToString(", ") { it.name }.ifBlank { "Quién da los masajes" }),
        WizardStep("Horario", "${Clock.parse(open)?.let(Clock::label) ?: "?"} a ${Clock.parse(close)?.let(Clock::label) ?: "?"}"),
    )
    val hoursOk = Clock.parse(open) != null && Clock.parse(close) != null && Clock.parse(open)!! < Clock.parse(close)!!
    fun finish() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                app.repo.setupSpa(presets.filterIndexed { i, _ -> on[i] }, rooms, therapists.filter { it.name.isNotBlank() },
                    Clock.format(Clock.parse(open)!!), Clock.format(Clock.parse(close)!!), buffer)
            }.onSuccess { app.toast("¡Tu centro está listo!"); app.back(); app.open(com.vitrinapos.Screen.Agenda) }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    WizardFrame(steps, step, onBack = { if (step > 0) step-- else app.back() }) { wide ->
        if (wide) Text("Prepara tu centro", color = AppTheme.extra.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (step) {
                0 -> ServicesStep(presets, on, wide)
                1 -> RoomsStep(rooms, wide)
                2 -> TherapistsStep(therapists, wide)
                else -> HoursStep(open, { open = it }, close, { close = it }, buffer, { buffer = it }, wide)
            }
            val next = listOf("cabinas", "terapeutas y comisión", "horario", "").drop(step).filter { it.isNotBlank() }
            if (next.isNotEmpty()) Text("Siguiente: ${next.joinToString(" · ")}", fontSize = 12.sp, color = AppTheme.extra.muted)
            Button(
                enabled = !busy && (step < 3 || hoursOk),
                onClick = { if (step < 3) step++ else finish() },
                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            ) { Text(if (busy) "Guardando…" else if (step < 3) "Continuar" else "Listo, abrir la agenda", fontWeight = FontWeight.Bold) }
            TextButton(onClick = { app.spaSetupLater = true; app.back() }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Lo hago después") }
        }
    }
}

@Composable
private fun ColumnScope.ServicesStep(presets: MutableList<SpaPreset>, on: MutableList<Boolean>, wide: Boolean) {
    WizardTitle("Tus servicios y precios", "Te dejamos los más comunes. Enciende los que ofreces y ajusta el precio; después puedes crear más.", wide)
    AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        presets.forEachIndexed { i, p ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = on[i], onCheckedChange = { on[i] = it })
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(p.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp)
                    Text(p.detail, fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                MoneyInput(p.price, { v -> presets[i] = p.copy(price = v ?: 0) }, "Precio", Modifier.width(if (wide) 150.dp else 112.dp))
            }
        }
    }
}

@Composable
private fun ColumnScope.RoomsStep(rooms: MutableList<String>, wide: Boolean) {
    WizardTitle("Tus cabinas", "Así la agenda no pone dos citas en la misma cabina a la vez.", wide)
    AppCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rooms.forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextInput(r, { rooms[i] = it.replace(",", " ") }, "Cabina ${i + 1}", Modifier.weight(1f))
                    if (rooms.size > 1) IconButton(onClick = { rooms.removeAt(i) }) { Text("✕") }
                }
            }
            TextButton(onClick = { rooms.add("Cabina ${rooms.size + 1}") }) { Text("+ Agregar cabina") }
        }
    }
}

@Composable
private fun ColumnScope.TherapistsStep(list: MutableList<Therapist>, wide: Boolean) {
    WizardTitle("Terapeutas y comisión", "Su % de cada sesión, su horario y la hora de almuerzo: la agenda no les pone citas fuera de eso.", wide)
    list.forEachIndexed { i, t ->
        AppCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextInput(t.name, { list[i] = t.copy(name = it) }, "Nombre", Modifier.weight(1.4f))
                    TextInput(t.pct.toString(), { v -> list[i] = t.copy(pct = v.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 100) ?: 0) }, "Comisión %",
                        Modifier.weight(0.8f), keyboard = KeyboardType.Number)
                    if (list.size > 1) IconButton(onClick = { list.removeAt(i) }) { Text("✕") }
                }
                TherapistHours(t) { list[i] = it }
            }
        }
    }
    TextButton(onClick = { list.add(Therapist("", 30)) }) { Text("+ Agregar terapeuta") }
}

/** Entrada, salida y almuerzo de un terapeuta (vacío = sin límite). */
@Composable
fun TherapistHours(t: Therapist, onChange: (Therapist) -> Unit) {
    var start by remember(t.name) { mutableStateOf(t.start?.let { Clock.format(it) } ?: "") }
    var end by remember(t.name) { mutableStateOf(t.end?.let { Clock.format(it) } ?: "") }
    var lunch by remember(t.name) { mutableStateOf(t.lunch?.let { Clock.format(it) } ?: "") }
    fun emit() = onChange(t.copy(start = Clock.parse(start), end = Clock.parse(end), lunch = Clock.parse(lunch)))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextInput(start, { start = it; emit() }, "Entra", Modifier.weight(1f), error = if (start.isNotBlank() && Clock.parse(start) == null) "Ej. 9:00" else null)
        TextInput(end, { end = it; emit() }, "Sale", Modifier.weight(1f), error = if (end.isNotBlank() && Clock.parse(end) == null) "Ej. 17:00" else null)
        TextInput(lunch, { lunch = it; emit() }, "Almuerzo (1 h)", Modifier.weight(1f), error = if (lunch.isNotBlank() && Clock.parse(lunch) == null) "Ej. 13:00" else null)
    }
}

@Composable
private fun ColumnScope.HoursStep(open: String, onOpen: (String) -> Unit, close: String, onClose: (String) -> Unit, buffer: Int, onBuffer: (Int) -> Unit, wide: Boolean) {
    WizardTitle("Horario del centro", "La agenda solo deja citas dentro del horario, con tiempo para preparar la cabina entre una y otra.", wide)
    AppCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextInput(open, onOpen, "Abre", Modifier.weight(1f), error = if (Clock.parse(open) == null) "Ej. 9:00" else null)
                TextInput(close, onClose, "Cierra", Modifier.weight(1f), error = if (Clock.parse(close) == null) "Ej. 19:00" else null)
            }
            Text("Minutos para preparar la cabina entre citas", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 5, 10, 15).forEach { m ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = buffer == m, onClick = { onBuffer(m) }, label = { Text(if (m == 0) "Nada" else "$m min") }, shape = RoundedCornerShape(10.dp))
                }
            }
        }
    }
}
