package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.StatusKind
import com.vitrinapos.data.Time
import com.vitrinapos.data.code
import com.vitrinapos.data.deviceName
import com.vitrinapos.data.warrantyUntil
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme

// ================= Reingresar un equipo (70) =================

/** Solo para las capturas de la guía: la orden con "¿Por qué vuelve?" abierto y lo escrito en la recepción del reingreso. */
object ReentryPreview {
    var openFor: Long? = null
    var draft: ((com.vitrinapos.data.RepairDraft) -> com.vitrinapos.data.RepairDraft)? = null
}

/** Azul de los avisos del reingreso ("2.ª vez en el taller", "Reingreso de REP-0003"). */
@Composable
internal fun returnInk(): Color = if (AppTheme.extra.isDark) Color(0xFFAFB8FF) else Color(0xFF2F3C9E)

@Composable
internal fun returnSoft(): Color = if (AppTheme.extra.isDark) Color(0xFF262A40) else Color(0xFFEEF0FC)

/** "2.ª vez en el taller". */
fun visitText(n: Int) = "$n.ª vez en el taller"

/** "2.ª vez en el taller" en azul (en la tarjeta del equipo, desde la segunda vez). */
@Composable
fun VisitPill(n: Int, modifier: Modifier = Modifier) {
    if (n >= 2) Pill(visitText(n), returnInk(), returnSoft(), modifier.testTag("vez-en-el-taller"))
}

/** En la lista del taller y en el cliente: "↻ Volvió" (otro arreglo o revisión) o "🛡️ Garantía". */
@Composable
fun ReturnChip(kind: String, modifier: Modifier = Modifier) {
    when (RepairReturns.clean(kind)) {
        RepairReturns.WARRANTY -> Pill("🛡️ Garantía", AppTheme.extra.ok, AppTheme.extra.okSoft, modifier)
        RepairReturns.NEW, RepairReturns.CHECK -> Pill("↻ Volvió", returnInk(), returnSoft(), modifier)
    }
}

/** En la orden entregada: "↻ Reingresar este equipo" y debajo, en pequeño, para qué sirve. */
@Composable
fun ReentryButton(onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.fillMaxWidth().height(46.dp).testTag("reingresar"), shape = RoundedCornerShape(12.dp),
    ) { Text("↻ Reingresar este equipo", fontWeight = FontWeight.Bold) }
    Text(
        "Por garantía o para otro arreglo: sus datos ya quedan puestos", fontSize = 12.5.sp, color = AppTheme.extra.muted,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
}

/**
 * "¿Por qué vuelve?": garantía (solo con la garantía vigente), otro arreglo nuevo o solo revisión. Enter sigue con lo
 * elegido y Esc cancela. En el celular sale como hoja desde abajo.
 */
@Composable
fun ReentryDialog(r: RepairOrder, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val until = r.warrantyUntil
    val active = RepairReturns.warrantyActive(r)
    var kind by remember { mutableStateOf(RepairReturns.NEW) }
    AdaptiveSheet(onDismiss, width = 620.dp, maxHeight = 680.dp, tag = "reingresar-ventana") { _ ->
        Text("Reingresar el ${r.deviceName}", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("¿Por qué vuelve? Los datos del cliente y del equipo ya quedan puestos.", fontSize = 14.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val problem = shortNote(r.problem, 40).ifBlank { "La misma falla" }
            ReturnOption(
                "🛡️", "Garantía: la misma falla", kind == RepairReturns.WARRANTY, enabled = active,
                pill = when {
                    active && until != null -> "vigente hasta ${Time.shortDate(until)}" to true
                    until != null -> "garantía vencida" to false
                    else -> "sin garantía" to false
                },
                text = if (active) "$problem otra vez. Sin costo, ligada a ${r.code}."
                else if (until != null) "La garantía venció el ${Time.shortDate(until)}: recíbelo como otro arreglo o para revisión."
                else "Se entregó sin garantía: recíbelo como otro arreglo o para revisión.",
                tag = "motivo-garantia",
            ) { kind = RepairReturns.WARRANTY }
            ReturnOption(
                "🔧", "Otro arreglo nuevo", kind == RepairReturns.NEW,
                text = "Algo distinto (pin de carga, bocina, cámara…). Orden nueva con su precio, su recibo y su propia garantía." +
                    if (active) " La garantía de ${r.code} sigue igual." else "",
                tag = "motivo-nuevo",
            ) { kind = RepairReturns.NEW }
            ReturnOption(
                "🔍", "Solo revisión", kind == RepairReturns.CHECK,
                text = "Que lo miren sin saber todavía qué tiene. Puedes cobrar el diagnóstico o no.",
                tag = "motivo-revision",
            ) { kind = RepairReturns.CHECK }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(46.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
            EnterButton(
                onClick = { onPick(kind) }, enabled = kind != RepairReturns.WARRANTY || active,
                shape = RoundedCornerShape(12.dp), modifier = Modifier.height(46.dp).testTag("reingresar-seguir"),
            ) { Text("Seguir ›", fontWeight = FontWeight.Bold) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReturnOption(
    icon: String, title: String, selected: Boolean, text: String, enabled: Boolean = true,
    pill: Pair<String, Boolean>? = null, tag: String, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
        color = if (selected) cs.primaryContainer.copy(alpha = 0.55f) else cs.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) cs.primary else AppTheme.extra.line),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp).alpha(if (enabled) 1f else 0.55f), verticalAlignment = Alignment.Top) {
            Text(icon, fontSize = 22.sp, modifier = Modifier.width(36.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterVertically))
                    pill?.let { (t, ok) ->
                        Pill(t, if (ok) AppTheme.extra.ok else AppTheme.extra.danger, if (ok) AppTheme.extra.okSoft else AppTheme.extra.dangerSoft,
                            Modifier.align(Alignment.CenterVertically))
                    }
                }
                Text(text, fontSize = 13.5.sp, color = AppTheme.extra.muted)
            }
        }
    }
}

/**
 * "Historial del equipo · 2 arreglos": todas las órdenes del mismo equipo (por los reingresos y por el IMEI), la más nueva
 * primero y numeradas. La de esta pantalla dice "Esta"; las otras se abren con "Ver ›".
 */
@Composable
fun DeviceHistoryCard(current: Long?, history: List<RepairOrder>, modifier: Modifier = Modifier, card: Boolean = true) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val body: @Composable () -> Unit = {
        Text("Historial del equipo · ${history.size} ${if (history.size == 1) "arreglo" else "arreglos"}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        history.forEachIndexed { i, o ->
            if (i > 0) com.vitrinapos.ui.components.Divider()
            val mine = o.id == current
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !mine) { app.open(Screen.RepairDetail(o.id)) }
                    .padding(vertical = 9.dp).testTag("historial-equipo-${o.code}"),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Text("${history.size - i}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${o.code} · ${o.problem.trim().removePrefix(RepairReturns.warrantyProblem(o)).ifBlank { o.deviceName }}",
                        fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(historyLine(o, sym), fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                Spacer(Modifier.width(8.dp))
                if (mine) Pill("Esta", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                else Text("Ver ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
        com.vitrinapos.ui.components.Divider()
        Text(
            "Se junta por el IMEI y por los reingresos: cada arreglo tiene su número, su precio, su recibo y su garantía.",
            fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp),
        )
    }
    if (card) AppCard(modifier.fillMaxWidth().testTag("historial-equipo")) { body() }
    else Column(modifier.fillMaxWidth().testTag("historial-equipo")) { body() }
}

/** "17 dic → entregado 18 dic · RD$300 · garantía hasta 17 ene" (o el estado, si sigue en el taller). */
private fun historyLine(o: RepairOrder, sym: String): String {
    val parts = mutableListOf<String>()
    val kind = RepairStatus.kind(o.status)
    val delivered = o.deliveredAt
    parts += if (delivered != null && RepairStatus.isClosed(o.status)) {
        "${Time.shortDate(o.createdAt)} → ${if (kind == StatusKind.NOT_REPAIRED) "sin reparar" else "entregado"} ${Time.shortDate(delivered)}"
    } else "${Time.shortDate(o.createdAt)} · ${RepairStatus.label(o.status).lowercase()}"
    if (RepairStatus.isClosed(o.status)) parts += Money.whole(o.total, sym)
    if (o.returnKind == RepairReturns.WARRANTY) parts += "por garantía"
    val until = o.warrantyUntil
    if (until != null) parts += if (Time.now() <= until) "garantía hasta ${Time.shortDate(until)}" else "garantía vencida"
    return parts.joinToString(" · ")
}

/** "Ver historial" desde la recepción: la misma lista, en una ventana. */
@Composable
fun DeviceHistoryDialog(history: List<RepairOrder>, onDismiss: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(Modifier.heightIn(max = 520.dp).widthIn(min = 320.dp).touchVerticalScroll(rememberScrollState())) {
                DeviceHistoryCard(null, history, card = false)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/**
 * "↻ Reingreso de REP-0003 · otro arreglo · 3.ª vez en el taller": arriba de la recepción en modo reingreso, con lo que
 * ya quedó copiado y "Ver historial".
 */
@Composable
fun ReentryBanner(prev: RepairOrder, kind: String, visit: Int, withUnlock: Boolean, onHistory: () -> Unit) {
    val ink = returnInk()
    Surface(shape = RoundedCornerShape(16.dp), color = returnSoft(), modifier = Modifier.fillMaxWidth().testTag("aviso-reingreso")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("↻", color = ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.ExtraBold)); append("Reingreso de ${prev.code}"); pop()
                        append(" · ${RepairReturns.label(kind)} · ${visitText(visit)}")
                    },
                    color = ink, fontSize = 16.sp,
                )
                Text(
                    (if (withUnlock) "Cliente, equipo, IMEI, color y código de desbloqueo copiados." else "Cliente, equipo, IMEI y color copiados.") +
                        " Solo pon lo que tiene ahora.", color = ink, fontSize = 13.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onHistory, modifier = Modifier.testTag("ver-historial")) { Text("Ver historial", fontWeight = FontWeight.Bold) }
        }
    }
}

/** Al escribir o escanear un IMEI que ya vino: "Este equipo ya vino 2 veces · Usar sus datos". No traba nada. */
@Composable
fun SerialMatchNotice(times: Int, onUse: () -> Unit, onHistory: () -> Unit) {
    val ink = returnInk()
    Surface(shape = RoundedCornerShape(12.dp), color = returnSoft(), modifier = Modifier.fillMaxWidth().testTag("ya-vino")) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("↻", color = ink, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(
                "Este equipo ya vino ${if (times == 1) "1 vez" else "$times veces"}", color = ink, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp,
                modifier = Modifier.weight(1f).clickable(onClick = onHistory),
            )
            TextButton(onClick = onUse, modifier = Modifier.testTag("usar-sus-datos")) { Text("Usar sus datos", fontWeight = FontWeight.Bold) }
        }
    }
}

/** Una fila "ya puesto" del reingreso: el dato y, a la derecha, "Cambiar" (o lo que se le pase). */
@Composable
fun ReentryRow(text: String, modifier: Modifier = Modifier, action: String? = null, trailing: String? = null, tag: String? = null, onAction: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        trailing?.let { Text(it, fontSize = 13.sp, color = AppTheme.extra.muted) }
        if (action != null && onAction != null) Text(
            action, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 6.dp, vertical = 4.dp).let { m -> tag?.let { m.testTag(it) } ?: m },
        )
    }
}

/**
 * La recepción en modo reingreso (la maqueta aprobada): arriba el aviso; a la izquierda "El equipo · ya puesto ✓" (con
 * "Cambiar", que abre los campos de siempre) y "¿Cómo llega hoy?"; a la derecha "¿Qué tiene ahora?" con la falla, el dinero,
 * la entrega, el técnico y "Recibir equipo · REP-…". En el celular, todo uno debajo del otro. Es una pantalla: Enter no guarda.
 */
@Composable
fun ReentryForm(
    prev: RepairOrder, kind: String, d: com.vitrinapos.data.RepairDraft, onDraft: (com.vitrinapos.data.RepairDraft) -> Unit,
    repairs: List<RepairOrder>, showErrors: Boolean, busy: Boolean, sameArrival: Boolean, nextCode: String,
    scroll: androidx.compose.foundation.ScrollState,
    onSameArrival: (Boolean) -> Unit,
    editClient: Boolean, onEditClient: () -> Unit, editDevice: Boolean, onEditDevice: () -> Unit,
    clientFields: @Composable () -> Unit, deviceFields: @Composable () -> Unit, arrivalFields: @Composable () -> Unit, depositExtras: @Composable () -> Unit,
    techs: List<String>, etaDays: Int?, onEta: (Int) -> Unit,
    printLabel: Boolean, onPrintLabel: (Boolean) -> Unit, printReceipt: Boolean, onPrintReceipt: (Boolean) -> Unit, canReceipt: Boolean,
    onHistory: () -> Unit, onCancel: () -> Unit, onSave: () -> Unit,
) {
    val app = LocalAppState.current
    val s = app.settings
    val cs = MaterialTheme.colorScheme
    val visit = remember(prev, repairs) { RepairReturns.deviceHistory(prev, repairs).size + 1 }
    val prevActive = RepairReturns.warrantyActive(prev)
    val deviceCard: @Composable () -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("reingreso-equipo"), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("El equipo", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Spacer(Modifier.width(8.dp))
                Pill("ya puesto ✓", cs.primary, cs.primaryContainer)
            }
            Spacer(Modifier.height(4.dp))
            if (editClient) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { clientFields() }
            else ReentryRow(
                "👤 " + listOfNotNull(d.clientName.ifBlank { null }, d.clientPhone.ifBlank { null }?.let { com.vitrinapos.data.Phones.display(it, s.whatsappCountry) }).joinToString(" · "),
                action = "Cambiar", tag = "cambiar-cliente", onAction = onEditClient,
            )
            com.vitrinapos.ui.components.Divider()
            if (editDevice) Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { deviceFields() }
            else {
                val device = listOf(d.brand, d.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { com.vitrinapos.data.DeviceTypes.label(d.deviceType) }
                ReentryRow("📱 $device" + if (d.color.isNotBlank()) " · ${d.color}" else "", action = "Cambiar", tag = "cambiar-equipo", onAction = onEditDevice)
                if (d.serial.isNotBlank()) {
                    com.vitrinapos.ui.components.Divider()
                    ReentryRow((if (d.deviceType == com.vitrinapos.data.DeviceTypes.PHONE) "IMEI " else "Serie ") + d.serial.trim())
                }
                // El código se borra al entregar: si tenía uno, se pide otra vez (con "Poner" se abren los campos del equipo).
                if (d.unlockType != com.vitrinapos.data.UnlockTypes.NONE) {
                    com.vitrinapos.ui.components.Divider()
                    if (d.unlockCode.isNotBlank()) ReentryRow("🔒 Código de desbloqueo", trailing = "el mismo de antes · ••••")
                    else ReentryRow("🔒 ${com.vitrinapos.data.UnlockTypes.label(d.unlockType)}: pídeselo otra vez", action = "Poner", tag = "poner-desbloqueo", onAction = onEditDevice)
                }
            }
        }
    }
    val arrivalCard: @Composable () -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("como-llega"), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            Text("¿Cómo llega hoy?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(true to "Igual que la vez pasada", false to "Tiene algo nuevo").forEach { (same, label) ->
                    val on = sameArrival == same
                    Surface(
                        onClick = { onSameArrival(same) }, shape = RoundedCornerShape(12.dp),
                        color = if (on) cs.primaryContainer else cs.surface,
                        border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) cs.primary else AppTheme.extra.line),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(if (same) "llega-igual" else "llega-nuevo"),
                    ) {
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text(label, fontWeight = FontWeight.Bold, color = cs.primary, textAlign = TextAlign.Center, fontSize = 15.sp)
                        }
                    }
                }
            }
            val before = com.vitrinapos.print.Ticket.repairConditionLines(prev.conditionText, prev.accessories)
            Text(
                "La vez pasada: " + (before.joinToString(" · ").replaceFirstChar { it.lowercase() }.ifBlank { "no se anotaron daños ni accesorios" }) + ".",
                fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp),
            )
            if (!sameArrival) Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { arrivalFields() }
        }
    }
    val nowCard: @Composable () -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("que-tiene-ahora"), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("¿Qué tiene ahora?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                com.vitrinapos.ui.components.TextInput(
                    d.problem, { onDraft(d.copy(problem = it)) }, "Falla", singleLine = false,
                    error = if (showErrors && d.problem.isBlank()) "Escribe qué tiene" else null,
                    placeholder = if (kind == RepairReturns.CHECK) "Ej.: se apaga solo, no sabe qué tiene" else "Ej.: no carga, cambiar pin de carga",
                )
                when (kind) {
                    RepairReturns.WARRANTY -> Text(
                        "Sin costo: es la garantía de ${prev.code}.", fontWeight = FontWeight.SemiBold, color = AppTheme.extra.ok, fontSize = 14.sp,
                    )
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (kind == RepairReturns.CHECK) com.vitrinapos.ui.components.MoneyInput(d.diagnosisFee.takeIf { it > 0 }, { onDraft(d.copy(diagnosisFee = it ?: 0)) }, "Diagnóstico", Modifier.weight(1f))
                        else com.vitrinapos.ui.components.MoneyInput(d.estimate.takeIf { it > 0 }, { onDraft(d.copy(estimate = it ?: 0)) }, "Presupuesto", Modifier.weight(1f))
                        com.vitrinapos.ui.components.MoneyInput(d.deposit.takeIf { it > 0 }, { onDraft(d.copy(deposit = it ?: 0)) }, "Abono", Modifier.weight(1f))
                    }
                }
                if (kind == RepairReturns.CHECK) Text("Si la revisión no se cobra, deja el diagnóstico en cero.", fontSize = 12.sp, color = AppTheme.extra.muted)
                depositExtras()
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val etas = listOf(0 to "Hoy", 1 to "Mañana", 2 to "En 2 días", 3 to "En 3 días", 7 to "En 1 semana", 15 to "En 15 días")
                    com.vitrinapos.ui.components.DropdownField(
                        "Entrega estimada", etas.firstOrNull { it.first == etaDays }, etas, { it.second }, { it?.let { e -> onEta(e.first) } },
                        Modifier.weight(1f), noneLabel = null,
                    )
                    if (techs.isNotEmpty()) com.vitrinapos.ui.components.DropdownField(
                        "Técnico", d.technician.ifBlank { null }, (techs + d.technician).filter { it.isNotBlank() }.distinct(), { it }, { onDraft(d.copy(technician = it ?: "")) },
                        Modifier.weight(1f), noneLabel = "Sin asignar",
                    ) else com.vitrinapos.ui.components.TextInput(d.technician, { onDraft(d.copy(technician = it)) }, "Técnico", Modifier.weight(1f))
                }
                val until = prev.warrantyUntil
                val note = when (kind) {
                    RepairReturns.WARRANTY -> "🛡️ Garantía de ${prev.code}: no se cobra. La orden de antes se queda como estaba" +
                        (until?.let { " (garantía hasta el ${Time.shortDate(it)})" } ?: "") + "."
                    RepairReturns.CHECK -> "🔍 Solo revisión: cuando sepas qué tiene, pon el presupuesto en la orden." +
                        if (prevActive && until != null) " La garantía de ${prev.code} sigue hasta el ${Time.shortDate(until)}." else ""
                    else -> if (prevActive && until != null) "🛡️ La garantía de ${prev.code} (${shortNote(prev.problem, 32).lowercase()}) sigue vigente hasta el ${Time.shortDate(until)}: no se toca."
                    else "🔧 Orden nueva: con su precio, su recibo y su propia garantía de ${d.warrantyDays} días."
                }
                Surface(shape = RoundedCornerShape(12.dp), color = AppTheme.extra.okSoft, modifier = Modifier.fillMaxWidth().testTag("nota-garantia")) {
                    Text(note, color = AppTheme.extra.ok, fontSize = 13.5.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Al recibir, imprimir:", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.align(Alignment.CenterVertically))
                    com.vitrinapos.ui.components.FlatFilterChip(selected = printLabel, onClick = { onPrintLabel(!printLabel) }, label = { Text("Etiqueta") }, shape = RoundedCornerShape(10.dp))
                    if (canReceipt) com.vitrinapos.ui.components.FlatFilterChip(selected = printReceipt, onClick = { onPrintReceipt(!printReceipt) }, label = { Text("Comprobante") }, shape = RoundedCornerShape(10.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(0.8f).heightIn(min = 50.dp), shape = RoundedCornerShape(12.dp)) {
                        Text("Cancelar", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Button(
                        onClick = onSave, enabled = !busy, modifier = Modifier.weight(1.2f).heightIn(min = 50.dp).testTag("recibir-reingreso"), shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) {
                        if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                        else Text("Recibir equipo · $nextCode", fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(
            Modifier.fillMaxWidth().touchVerticalScroll(scroll).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = if (wide) 1180.dp else 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ReentryBanner(prev, kind, visit, withUnlock = prev.unlockCode.isNotBlank(), onHistory = onHistory)
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(14.dp)) { deviceCard(); arrivalCard() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) { nowCard() }
                } else { deviceCard(); arrivalCard(); nowCard() }
            }
        }
    }
}
