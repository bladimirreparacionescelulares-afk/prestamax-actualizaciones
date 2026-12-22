package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.RepairDeposit
import com.vitrinapos.data.RepairDeposits
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.code
import com.vitrinapos.data.label
import com.vitrinapos.data.deviceName
import com.vitrinapos.db.RepairEvent
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Abono que ya estaba en la caja y nota de la orden =================

/** Colores de la nota de la orden: fondo ámbar suave, borde ámbar y "Nota:" en marrón (en oscuro, el amarillo del tema). */
@Composable
fun noteColors(): Triple<Color, Color, Color> {
    val ex = AppTheme.extra
    return if (ex.isDark) Triple(ex.warnSoft, ex.warn.copy(alpha = 0.55f), ex.warn)
    else Triple(Color(0xFFFFF8E6), Color(0xFFF1D58A), Color(0xFF8A5A00))
}

/** La nota de la orden en su recuadro ámbar: "Nota: Dejó el abono el 16/12… Cambiar". Sin [onChange], no se cambia aquí. */
@Composable
fun RepairNoteBox(note: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, onChange: (() -> Unit)? = null) {
    val (bg, border, label) = noteColors()
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).border(1.5.dp, border, RoundedCornerShape(12.dp))
            .then(if (onChange != null) Modifier.clickable(onClick = onChange) else Modifier).padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("nota-orden"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Rounded.EditNote, null, tint = label, modifier = Modifier.size(18.dp).padding(top = 1.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = label, fontWeight = FontWeight.ExtraBold)) { append("Nota: ") }
                append(note)
                if (onChange != null) {
                    append("  ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold)) { append("Cambiar") }
                }
            },
            fontSize = 13.5.sp, lineHeight = 19.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}

/** La nota en una línea, para las listas (Taller y el reporte): en ámbar, con su icono. */
@Composable
fun RepairNoteLine(note: String, modifier: Modifier = Modifier) {
    val (_, _, label) = noteColors()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.EditNote, null, tint = label, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(note, fontSize = 12.5.sp, color = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Agregar o cambiar la nota de la orden. Vacía la quita. Cada cambio queda en el historial. */
@Composable
fun RepairNoteDialog(r: RepairOrder, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var text by remember(r.id) { mutableStateOf(r.notes) }
    var busy by remember { mutableStateOf(false) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (r.notes.isBlank()) "Agregar nota" else "Cambiar la nota") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(text, { text = it.take(RepairDeposits.NOTE_MAX) }, "Nota de ${r.code}", singleLine = false, minLines = 3,
                    placeholder = "Ej.: Dejó el abono antes de registrar el equipo")
                Text("La ven en la orden, en la venta de la entrega y en el reporte del taller. Cada cambio queda en el historial.",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = !busy && text.trim() != r.notes.trim(), onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.setRepairNote(r.id, text) }
                        .onSuccess { app.toast(if (text.isBlank()) "Nota quitada" else "Nota guardada"); onDismiss() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar la nota") }
                }
            }) { Text(if (text.isBlank() && r.notes.isNotBlank()) "Quitar la nota" else "Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Las formas de pagar un abono del taller: las de siempre y "Ya está en la caja". */
val depositMethods = PaymentMethods.all + PaymentMethods.IN_DRAWER

/** Cómo se ve cada forma en los botones. */
fun depositMethodLabel(m: String) = if (m == PaymentMethods.IN_DRAWER) "Ya está en la caja" else m

/**
 * "¿Cómo pagó el abono?": Efectivo, Tarjeta, Transferencia o "Ya está en la caja". Con "Ya está en la caja" se pide el día
 * en que lo dejó y se explica que no se suma a la caja. Cuatro en fila en la computadora; dos y dos en el celular.
 */
@Composable
fun DepositMethodPicker(method: String, onMethod: (String) -> Unit, leftOn: String, onLeftOn: (String) -> Unit, modifier: Modifier = Modifier) {
    val today = Time.local(Time.now()).date
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("¿Cómo pagó el abono?", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val perRow = if (maxWidth >= 520.dp) 4 else 2
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                depositMethods.chunked(perRow).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { m -> MethodChip(depositMethodLabel(m), method == m, Modifier.weight(1f)) { onMethod(m) } }
                    }
                }
            }
        }
        if (method == PaymentMethods.IN_DRAWER) {
            val error = RepairDeposits.leftOnError(leftOn, today)
            com.vitrinapos.ui.components.DatePickerField(leftOn, onLeftOn, "¿Qué día lo dejó?", error = error, max = today, tag = "dia-que-lo-dejo")
            val (fg, bg) = infoColors()
            Text(
                buildAnnotatedString {
                    append("El abono queda en la orden y en Ventas, pero ")
                    withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("no se suma a la caja") }
                    append(": ese dinero ya lo contaste cuando abriste la caja.")
                },
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 14.dp, vertical = 10.dp).testTag("abono-en-caja-aviso"),
                color = fg, fontSize = 13.sp, lineHeight = 18.sp,
            )
            if (error == null && Payroll.parseDay(leftOn) == today)
                Text("¿Lo dejó hoy, después de abrir la caja? Entonces elige Efectivo: ese dinero todavía no está contado.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

@Composable
private fun MethodChip(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick, shape = RoundedCornerShape(10.dp),
        color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, if (on) primary else AppTheme.extra.line),
        modifier = modifier.heightIn(min = 48.dp).testTag("abono-forma-$text"),
    ) {
        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, textAlign = TextAlign.Center,
                color = if (on) primary else MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Los abonos de la orden (se vuelven a leer cuando cambia la orden). */
@Composable
fun rememberRepairDeposits(r: RepairOrder?): List<RepairDeposit> {
    val app = LocalAppState.current
    val list by produceState(emptyList<RepairDeposit>(), r?.id, r?.deposit, r?.updatedAt) { value = if (r != null && r.deposit > 0) app.repo.repairDeposits(r) else emptyList() }
    return list
}

/** "+ Abono" en una orden que sigue en el taller: el monto, cómo pagó y, si ya estaba en la caja, qué día lo dejó. */
@Composable
fun AddRepairDepositDialog(r: RepairOrder, owed: Long?, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    var amount by remember { mutableStateOf<Long?>(null) }
    var method by remember { mutableStateOf(PaymentMethods.CASH) }
    var leftOn by remember { mutableStateOf(Time.date(Time.now())) }
    var busy by remember { mutableStateOf(false) }
    var openCashAsk by remember { mutableStateOf(false) }
    val openCash by app.repo.openCash.collectAsState()
    val needsCash = method != PaymentMethods.IN_DRAWER && s.requireCash && openCash == null
    val dayOk = method != PaymentMethods.IN_DRAWER || RepairDeposits.leftOnError(leftOn, Time.local(Time.now()).date) == null
    val a = amount ?: 0
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Abono a ${r.code}") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (owed != null && owed > 0) Text("Debe ${Money.format(owed, s.currencySymbol)} al retirar.", color = AppTheme.extra.muted, fontSize = 13.sp)
                MoneyInput(amount, { amount = it }, "Monto del abono",
                    hint = if (owed != null && a > owed && owed > 0) "Es más de lo que debe (${Money.format(a - owed, s.currencySymbol)} de más)" else null,
                    hintColor = AppTheme.extra.warn)
                DepositMethodPicker(method, { method = it }, leftOn, { leftOn = it })
                if (needsCash) WarnNote("Para cobrar el abono abre la caja primero.", action = "Abrir caja ›", onAction = { openCashAsk = true })
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = !busy && a > 0 && dayOk && !needsCash, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.addRepairDeposit(r.id, a, method, if (method == PaymentMethods.IN_DRAWER) Payroll.parseDay(leftOn) else null) }
                        .onSuccess { app.toast("Abono registrado en ${r.code}"); onDismiss() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo registrar el abono") }
                }
            }) { Text("Registrar abono") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (openCashAsk) OpenCashDialog(onDismiss = { openCashAsk = false }, onOpened = { openCashAsk = false })
}

/**
 * El historial de la orden: cada estado, cada abono ("💵 Abono RD$2,000.00 · Efectivo", punto dorado), cada cambio de la nota
 * (en naranja), las fotos, el diagnóstico del técnico y el presupuesto aprobado, con quién y cuándo. El aviso "Ya está listo"
 * justo después de marcarlo listo sale en ese mismo renglón ("· 💬 avisado por WhatsApp"). [photos]: las fotos de la
 * orden ahora (para "Recibido · 📷 3 fotos").
 */
@Composable
fun RepairHistoryCard(events: List<RepairEvent>, modifier: Modifier = Modifier, photos: Int? = null) {
    val chrono = remember(events) { events.sortedWith(compareBy({ it.createdAt }, { it.id })) }
    val first = chrono.firstOrNull()?.id
    // Los avisos por WhatsApp que van en el renglón del cambio de estado de antes (y el renglón que los lleva).
    val folded = remember(chrono) {
        val out = HashMap<Long, Long>() // aviso -> cambio de estado
        var prev: RepairEvent? = null
        var prevStatus: String? = null
        var lastChange: RepairEvent? = null
        for (e in chrono) {
            if (com.vitrinapos.data.RepairInfo.isSideEvent(e.status)) continue
            // Solo "Ya está listo" justo después de marcarlo listo (los demás avisos tienen su propio renglón con el título).
            val wa = com.vitrinapos.data.RepairReturns.whatsAppTitle(e) == com.vitrinapos.data.RepairMessages.READY_TITLE
            if (wa && prev != null && prev.id == lastChange?.id && prev.status == e.status) out[e.id] = prev.id
            if (e.status != prevStatus) lastChange = e
            prevStatus = e.status
            prev = e
        }
        out
    }
    val notified = folded.values.toSet()
    // Las fotos con que se recibió: las de ahora menos las agregadas después y más las quitadas.
    val atReception = photos?.let { n ->
        n - chrono.filter { it.status == com.vitrinapos.data.RepairInfo.PHOTOS_ADDED }.sumOf { com.vitrinapos.data.RepairInfo.photoCount(it.note) } +
            chrono.filter { it.status == com.vitrinapos.data.RepairInfo.PHOTO_REMOVED }.sumOf { com.vitrinapos.data.RepairInfo.photoCount(it.note) }
    }?.coerceAtLeast(0) ?: 0
    val shown = events.filter { it.id !in folded }
    AppCard(modifier, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        shown.forEachIndexed { i, e ->
            if (i > 0) Divider()
            val note = RepairDeposits.isNoteEvent(e.status)
            val info = com.vitrinapos.data.RepairInfo.isInfoEvent(e.status)
            // Novedad al cliente: lo que vio en la página de su orden.
            val news = com.vitrinapos.data.RepairNews.isNews(e.status)
            // Un aviso por WhatsApp se guarda con el mismo estado: no es otro "Entregado", es el aviso.
            val whatsApp = if (note || info || news) null else com.vitrinapos.data.RepairReturns.whatsAppTitle(e)
            // Un abono después de recibir se guarda con el mismo estado: no es otro "Recibido", es el abono.
            val deposit = if (whatsApp == null) com.vitrinapos.data.RepairInfo.depositLine(e, e.id == first) else null
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                androidx.compose.foundation.layout.Box(
                    Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(when {
                        note -> AppTheme.extra.cta
                        news -> NewsBlue
                        whatsApp != null -> WhatsAppGreen
                        deposit != null -> DepositGold
                        e.status == com.vitrinapos.data.RepairInfo.DIAGNOSIS -> Color(0xFF6B5FD3)
                        else -> MaterialTheme.colorScheme.primary
                    }),
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    val title = when {
                        note -> RepairDeposits.noteLabel(e.status)
                        news -> "💬 Novedad al cliente"
                        e.status == com.vitrinapos.data.RepairInfo.DIAGNOSIS -> if (e.note == "Diagnóstico quitado") "🔒 Diagnóstico quitado" else "🔒 Diagnóstico del técnico"
                        info -> e.note.ifBlank { RepairStatus.label(e.status) }
                        whatsApp != null -> com.vitrinapos.data.RepairReturns.whatsAppLine(whatsApp)
                        deposit != null -> deposit
                        else -> RepairStatus.label(e.status)
                    }
                    if (deposit != null && " · " in deposit) Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(deposit.substringBefore(" · ")) }
                            append(" · " + deposit.substringAfter(" · "))
                        },
                    ) else Text(title, fontWeight = FontWeight.SemiBold)
                    val detail = when {
                        note -> e.note.takeIf { it.isNotBlank() }?.let { "\"" + shortNote(it) + "\"" }
                        news -> e.note.takeIf { it.isNotBlank() }?.let { "\"" + shortNote(it, 70) + "\"" }
                        e.status == com.vitrinapos.data.RepairInfo.DIAGNOSIS -> e.note.takeIf { it.isNotBlank() && it != "Diagnóstico quitado" }?.let { "\"" + shortNote(it) + "\"" }
                        info || whatsApp != null || deposit != null -> null
                        else -> e.note.ifBlank { null }
                    }
                    val extra = listOfNotNull(
                        "💬 avisado por WhatsApp".takeIf { e.id in notified },
                        (if (atReception == 1) "📷 1 foto" else "📷 $atReception fotos").takeIf { e.id == first && atReception > 0 },
                    )
                    Text(
                        (listOfNotNull("${Time.relativeDay(e.createdAt)} ${Time.time(e.createdAt)}", e.userName.ifBlank { null }, detail) + extra).joinToString(" · "),
                        fontSize = 12.sp, color = AppTheme.extra.muted,
                    )
                }
            }
        }
    }
}

/** El punto dorado de los abonos en el historial. */
private val DepositGold = androidx.compose.ui.graphics.Color(0xFFD9A21B)

/** El punto azul de las novedades al cliente en el historial. */
private val NewsBlue = androidx.compose.ui.graphics.Color(0xFF2F6FD6)

/** El punto verde de los avisos por WhatsApp en el historial. */
private val WhatsAppGreen = androidx.compose.ui.graphics.Color(0xFF25A35A)

/** Las primeras palabras de la nota para el historial ("Dejó el abono el 16/12…"). */
fun shortNote(text: String, max: Int = 28): String {
    val t = text.trim().replace(Regex("\\s+"), " ")
    if (t.length <= max) return t
    val cut = t.take(max).substringBeforeLast(' ').ifBlank { t.take(max) }
    return cut.trimEnd(',', '.', ';', ':') + "…"
}

/** El abono en la orden: "Abono (ya estaba en la caja · 16/12)". */
fun depositLine(deposits: List<RepairDeposit>, prefix: String = "Abono"): String = com.vitrinapos.data.depositTitle(deposits, prefix)

/** Para la venta: la orden de la entrega o la del abono (la línea "Abono reparación REP-0143"). */
fun repairOfSale(saleId: Long, itemNames: List<Pair<String, String>>, repairs: List<RepairOrder>): RepairOrder? =
    repairs.firstOrNull { it.saleId == saleId } ?: itemNames.firstOrNull { it.first.startsWith(RepairDeposits.LINE_PREFIX) }?.let { (_, code) ->
        repairs.firstOrNull { it.code == code }
    }

/**
 * En el detalle de una venta del taller: la orden, su nota y, en la venta de la entrega, de dónde sale lo cobrado
 * ("Total de la reparación", "Abono anterior (16/12 · ya estaba en la caja)" y "Cobrado hoy · Efectivo"). En la venta de
 * un abono, cómo se pagó (y si ya estaba en la caja, qué día lo dejó).
 */
@Composable
fun RepairSaleCard(sale: com.vitrinapos.db.Sale, r: RepairOrder, modifier: Modifier = Modifier, together: Int = 1) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val deposits = rememberRepairDeposits(r)
    val allLines by app.repo.repairLines.collectAsState()
    val lines = allLines.filter { it.repairId == r.id }
    val delivery = r.saleId == sale.id
    val seeCost = canSeeCosts()
    AppCard(modifier.fillMaxWidth().testTag("venta-orden")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${sale.label} · ${r.code}", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Text(listOf(r.deviceName, r.clientName).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            TextButton(onClick = { app.open(com.vitrinapos.Screen.RepairDetail(r.id)) }) { Text("Ver la orden") }
        }
        if (r.notes.isNotBlank()) { Spacer(Modifier.size(6.dp)); RepairNoteBox(r.notes) }
        Spacer(Modifier.size(4.dp))
        if (delivery) {
            val charge = com.vitrinapos.data.RepairCharge.of(r.estimate, r.labor, lines)
            lines.forEach { l -> com.vitrinapos.ui.components.KeyValue(l.name + if (l.free == 1L) " (sin cobrar)" else "", Money.format(com.vitrinapos.data.RepairLines.amount(l), sym)) }
            if (lines.isNotEmpty() && charge.labor > 0) com.vitrinapos.ui.components.KeyValue("Mano de obra", Money.format(charge.labor, sym))
            com.vitrinapos.ui.components.KeyValue("Total de la reparación", Money.format(r.total, sym), valueColor = MaterialTheme.colorScheme.onSurface)
            if (deposits.isEmpty() && r.deposit > 0) com.vitrinapos.ui.components.KeyValue("Abono anterior", "−" + Money.format(r.deposit, sym))
            deposits.forEach { d -> com.vitrinapos.ui.components.KeyValue("Abono anterior (${RepairDeposits.short(d.day)} · ${if (d.inDrawer) "ya estaba en la caja" else d.method})", "−" + Money.format(d.amount, sym)) }
            Divider()
            val today = Time.startOfDay(sale.createdAt) == Time.startOfDay()
            // Cobrar juntos (85): la venta es de todos los equipos; aquí se dice.
            com.vitrinapos.ui.components.KeyValue((if (today) "Cobrado hoy" else "Cobrado al entregar") + (if (together > 1) " por los $together equipos" else "") + " · ${sale.paymentMethod}",
                Money.format(sale.total, sym), strong = true)
            if (seeCost) {
                val tax = if (sale.total > 0) Math.round(r.total.toDouble() * sale.tax / sale.total) else 0L
                com.vitrinapos.ui.components.KeyValue("Costo de las piezas", Money.format(charge.cost, sym))
                val profit = r.total - tax - charge.cost
                com.vitrinapos.ui.components.KeyValue("Ganancia", Money.format(profit, sym), valueColor = if (profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger)
            }
        } else {
            val d = deposits.firstOrNull { it.saleId == sale.id }
            com.vitrinapos.ui.components.KeyValue("Abono a la orden", Money.format(sale.total, sym), strong = true)
            if (d != null && d.inDrawer) Text(
                "Ya estaba en la caja: el cliente lo dejó el ${RepairDeposits.dmy(d.day)} y ese dinero se contó al abrir la caja. Por eso no se sumó otra vez.",
                fontSize = 12.5.sp, color = AppTheme.extra.muted,
            )
        }
    }
}
