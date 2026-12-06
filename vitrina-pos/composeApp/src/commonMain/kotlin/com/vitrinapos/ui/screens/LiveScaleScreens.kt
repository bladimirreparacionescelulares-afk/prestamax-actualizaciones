package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LiveScaleService
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.Money
import com.vitrinapos.data.Scale
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Báscula conectada a la caja (1.69) =================

/** Lo que dice la báscula, en palabras, con su color. */
@Composable
private fun statusPill(ui: LiveScaleService.Ui): Triple<String, Color, Color> {
    val x = AppTheme.extra
    val r = ui.reading
    return when (ui.status) {
        LiveScaleService.Status.OK -> when (r?.state) {
            LiveScale.State.STABLE -> Triple("● Estable", x.ok, x.okSoft)
            LiveScale.State.MOTION -> Triple("◌ Moviéndose… espera", x.warn, x.warnSoft)
            LiveScale.State.ZERO -> Triple("Pon el producto en la báscula", x.warn, x.warnSoft)
            LiveScale.State.OVER -> Triple("Pasó la capacidad de la báscula", x.danger, x.dangerSoft)
            LiveScale.State.UNDER -> Triple("Bajo cero: pulsa CERO en la báscula", x.warn, x.warnSoft)
            null -> Triple("Esperando el peso…", x.warn, x.warnSoft)
        }
        LiveScaleService.Status.CONNECTING -> Triple("Conectando…", x.warn, x.warnSoft)
        LiveScaleService.Status.OFF -> Triple("Apagada", x.muted, x.line)
        else -> Triple("No responde", x.danger, x.dangerSoft)
    }
}

/** La ventana de pesar al vender: peso en vivo, se agrega cuando está quieto (o se escribe a mano). */
@Composable
fun WeighDialog() {
    val app = LocalAppState.current
    val id = app.weighing ?: return
    val products by app.repo.products.collectAsState()
    val p = products.firstOrNull { it.id == id } ?: run { app.weighing = null; return }
    val s = app.settings
    DisposableEffect(id) {
        app.liveScale.acquire(app.settingsNow)
        onDispose { app.liveScale.release() }
    }
    val ui by app.liveScale.state.collectAsState()
    var manual by remember(id) { mutableStateOf(false) }
    var typed by remember(id) { mutableStateOf("") }
    val sym = s.currencySymbol
    val r = ui.reading
    val live = ui.status == LiveScaleService.Status.OK && r != null
    val w = if (manual) typed.replace(',', '.').toDoubleOrNull()?.let { Scale.round3(it) } ?: 0.0 else if (live) LiveScale.inUnit(r!!, p.unit) else 0.0
    val canAdd = if (manual) w > 0 else live && r!!.state == LiveScale.State.STABLE && w > 0
    val failed = !manual && (ui.status == LiveScaleService.Status.NO_ANSWER || ui.status == LiveScaleService.Status.ERROR)
    val amount = if (w > 0) CartLine.of(p, w).amount else 0L
    fun close() { app.weighing = null }
    fun add() { if (canAdd && app.addWeighed(p, w, fromScale = !manual)) close() }

    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val phone = maxWidth < 600.dp
            Box(
                Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { close() },
                contentAlignment = if (phone) Alignment.BottomCenter else Alignment.Center,
            ) {
                Column(
                    Modifier.then(if (phone) Modifier.fillMaxWidth() else Modifier.width(520.dp))
                        .clip(if (phone) RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) else RoundedCornerShape(26.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable(remember { MutableInteractionSource() }, null) {}
                        .imePadding()
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                ) {
                    if (phone) Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp).size(44.dp, 5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
                    Text(p.name, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("${Money.format(p.price, sym)} por ${Scale.unitName(p.unit)}" + if (!phone && !manual) " · pon el producto en la báscula" else "",
                        fontSize = 14.sp, color = AppTheme.extra.muted)
                    Spacer(Modifier.height(14.dp))
                    if (manual) {
                        TextInput(typed, { v -> typed = v.filter { it.isDigit() || it == '.' || it == ',' }.take(8) }, "Peso en ${Scale.unitName(p.unit)}s",
                            keyboard = KeyboardType.Decimal, placeholder = "0.000")
                        Spacer(Modifier.height(10.dp))
                    } else if (failed) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(AppTheme.extra.dangerSoft).padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("⚠", fontSize = 28.sp)
                            Text("La báscula no responde", fontWeight = FontWeight.Bold, color = AppTheme.extra.danger)
                            Text(ui.message, fontSize = 13.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center)
                        }
                        Spacer(Modifier.height(10.dp))
                    } else {
                        val (label, fg, bg) = statusPill(ui)
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)).padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                val unknown = !live || (r!!.state == LiveScale.State.MOTION && w == 0.0)
                                Text(if (unknown) "—" else Scale.fmt3(w.coerceAtLeast(0.0)), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold,
                                    fontSize = if (phone) 52.sp else 62.sp, color = if (live && w > 0) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
                                Text(" ${p.unit}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 24.sp, modifier = Modifier.padding(bottom = 10.dp))
                            }
                            Pill(label, fg, bg)
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (w > 0) Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${Scale.fmt3(w)} ${p.unit} × ${Money.format(p.price, sym)}", modifier = Modifier.weight(1f))
                        Text(Money.format(amount, sym), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    }
                    if (!manual && !failed && !phone) {
                        Spacer(Modifier.height(6.dp))
                        Text("El peso se actualiza solo. Si pusiste una funda o bandeja, quítala con el botón TARA de la báscula antes de pesar.",
                            fontSize = 12.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(14.dp))
                    val addLabel = if (w > 0) "Agregar ${Scale.fmt3(w)} ${p.unit}" else "Agregar"
                    val cta = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta)
                    when {
                        failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { app.liveScale.restart(app.settingsNow) }, shape = RoundedCornerShape(12.dp)) { Text("Reintentar") }
                            Spacer(Modifier.weight(1f))
                            Button(onClick = { manual = true }, shape = RoundedCornerShape(12.dp)) { Text("✎ Escribir el peso") }
                        }
                        phone -> {
                            Button(onClick = { add() }, enabled = canAdd, colors = cta, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                                Text(addLabel, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                TextButton(onClick = { manual = !manual }) { Text(if (manual) "⚖ Usar la báscula" else "✎ Escribir a mano") }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { close() }) { Text("Cancelar", color = AppTheme.extra.muted) }
                            }
                        }
                        else -> Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { manual = !manual }) { Text(if (manual) "⚖ Usar la báscula" else "✎ Escribir a mano") }
                            Spacer(Modifier.weight(1f))
                            OutlinedButton(onClick = { close() }, shape = RoundedCornerShape(12.dp)) { Text("Cancelar") }
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { add() }, enabled = canAdd, colors = cta, shape = RoundedCornerShape(12.dp)) { Text(addLabel, fontWeight = FontWeight.Bold) }
                        }
                    }
                    if (!manual && !failed && live && r!!.state == LiveScale.State.MOTION) {
                        Text("Se activa cuando el peso se queda quieto.", fontSize = 12.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                }
            }
        }
    }
}

/** Ajustes → Báscula: la báscula conectada a la caja (propia de este equipo). */
@Composable
fun LiveScaleCard(compact: Boolean) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val ui by app.liveScale.state.collectAsState()
    var ports by remember { mutableStateOf<List<PrinterDevice>?>(null) }
    var detecting by remember { mutableStateOf<String?>(null) }
    val android = !app.platform.isDesktop

    fun refresh() = scope.launch { ports = app.platform.serialPorts() }
    LaunchedEffect(Unit) { refresh() }
    DisposableEffect(s.liveScaleOn) {
        if (s.liveScaleOn) app.liveScale.acquire(app.settingsNow)
        onDispose { if (s.liveScaleOn) app.liveScale.release() }
    }
    fun save(change: (AppSettings) -> AppSettings) = scope.launch {
        runCatching { app.repo.updateSettings(change) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
        app.liveScale.restart(app.settingsNow)
    }
    fun pick(d: PrinterDevice) = save { it.copy(liveScalePort = d.id, liveScalePortName = d.name) }

    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Báscula conectada a la caja", fontWeight = FontWeight.Bold)
                Text(if (compact) "El peso entra solo a la venta." else "Pones el producto en la báscula y el peso entra solo a la venta.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(s.liveScaleOn, { on ->
                val first = ports?.firstOrNull()
                save { if (on && it.liveScalePort.isBlank() && first != null) it.copy(liveScaleOn = true, liveScalePort = first.id, liveScalePortName = first.name) else it.copy(liveScaleOn = on) }
            })
        }
        if (!s.liveScaleOn) {
            Spacer(Modifier.height(6.dp))
            Text("Enciéndelo si tu caja tiene una báscula conectada por cable (puerto serie o USB" + (if (android) " con cable OTG" else "") +
                "). Los productos por libra, kilo u onza se pesan al tocarlos en Vender.", fontSize = 12.sp, color = AppTheme.extra.muted)
            return@AppCard
        }
        Spacer(Modifier.height(10.dp))
        // El peso en vivo.
        val (label, fg, bg) = statusPill(ui)
        val r = ui.reading
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(AppTheme.extra.okSoft.copy(alpha = 0.6f)).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (ui.status == LiveScaleService.Status.OK && r != null) Scale.fmt3(r.weight) else "—", fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold, fontSize = if (compact) 30.sp else 38.sp, color = MaterialTheme.colorScheme.primary)
                Text(" " + (r?.unit ?: s.liveScaleUnit), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 6.dp))
            }
            Column(Modifier.weight(1f)) {
                Pill(label, fg, bg)
                Text(if (ui.status == LiveScaleService.Status.ERROR || ui.status == LiveScaleService.Status.NO_ANSWER) ui.message
                    else "Conectada · " + ui.config.ifBlank { LiveScale.shortName(s.liveScaleProto) }, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (!compact) OutlinedButton(onClick = { app.liveScale.restart(app.settingsNow) }, shape = RoundedCornerShape(12.dp)) { Text("Probar de nuevo") }
        }
        Small(if (android) "Conectada por USB (cable OTG)" else "Puerto donde está conectada")
        val list = ports.orEmpty()
        val current = list.firstOrNull { it.id == s.liveScalePort } ?: s.liveScalePort.takeIf { it.isNotBlank() }?.let { PrinterDevice(it, s.liveScalePortName.ifBlank { it }) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            DropdownField("Puerto", current, (list + listOfNotNull(current)).distinctBy { it.id }, { it.name }, { d -> d?.let { pick(it) } },
                modifier = Modifier.weight(1f), noneLabel = null)
            TextButton(onClick = { refresh() }) { Text("Buscar ⟳") }
        }
        if (ports != null && list.isEmpty()) Text(
            if (android) "No se ve ninguna báscula por USB. Conéctala con el cable OTG y toca Buscar. Android pedirá permiso: toca Aceptar."
            else "No se ve ningún puerto. Conecta la báscula y toca Buscar.", fontSize = 12.sp, color = AppTheme.extra.warn,
        )
        Small("Tipo de báscula (cómo habla con la caja)")
        Seg(LiveScale.protocols.map { it to if (compact) LiveScale.shortName(it) else LiveScale.protocolName(it) }, s.liveScaleProto, { v -> save { it.copy(liveScaleProto = v) } })
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                val port = s.liveScalePort
                if (port.isBlank()) { app.toast("Primero elige el puerto"); return@OutlinedButton }
                detecting = "Buscando cómo habla la báscula…"
                scope.launch {
                    val found = app.liveScale.detect(port, s.liveScaleUnit) { msg -> detecting = msg }
                    detecting = null
                    if (found == null) {
                        app.toast("La báscula no respondió con ningún tipo. Revisa el cable, que esté encendida y el puerto.")
                        app.liveScale.restart(app.settingsNow)
                    }
                    else {
                        save { it.copy(liveScaleProto = found.protocol, liveScaleBaud = found.baud, liveScaleFormat = found.format) }
                        app.toast("¡Encontrada! ${LiveScale.protocolName(found.protocol)} · ${found.baud} · ${found.format}")
                    }
                }
            },
            enabled = detecting == null, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        ) { Text(detecting ?: "✨ Detectar sola") }
        if (!compact) Text("La mayoría de las básculas de caja usan Toledo. Si no sabes cuál es la tuya, toca Detectar sola: Vitrina prueba cada tipo hasta que la báscula responde.",
            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        Small("Velocidad")
        Seg(LiveScale.bauds.map { it.toString() to it.toString() }, s.liveScaleBaud.toString(), { v -> save { it.copy(liveScaleBaud = v.toInt()) } })
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Small("Datos")
                Seg(LiveScale.formats.map { it to it }, s.liveScaleFormat, { v -> save { it.copy(liveScaleFormat = v) } })
            }
            Column(Modifier.weight(1f)) {
                Small(if (compact) "Pesa en" else "La báscula pesa en")
                Seg(listOf("lb" to if (compact) "lb" else "Libras", "kg" to if (compact) "kg" else "Kilos"), s.liveScaleUnit, { v -> save { it.copy(liveScaleUnit = v) } })
            }
        }
        Small("Decimales (si la báscula manda el peso sin punto)")
        Seg(listOf("0" to "Automático", "2" to "2", "3" to "3"), s.liveScaleDecimals.toString(), { v -> save { it.copy(liveScaleDecimals = v.toInt()) } })
        Spacer(Modifier.height(8.dp))
        Text(
            "Si la báscula no responde o se desconecta, en la caja se puede escribir el peso a mano. La tara (funda o bandeja) la quita la báscula con su botón TARA." +
                " Si el peso sale 10 veces más grande o más chico, cambia los decimales.",
            fontSize = 12.sp, color = AppTheme.extra.muted,
        )
    }
}
