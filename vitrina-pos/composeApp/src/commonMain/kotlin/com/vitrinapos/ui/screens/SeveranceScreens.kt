package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Gov
import com.vitrinapos.data.Money
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.Severance
import com.vitrinapos.data.Severances
import com.vitrinapos.data.Time
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.UserAvatar
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Liquidación de un empleado (prestaciones) =================

object SeverancePreview { var reason: String? = null; var lastDay: String? = null; var noticeWorked: Boolean? = null; var pay = false; var signing: String? = null }

/** Las partes de la liquidación: (concepto, detalle, monto, es descuento). */
fun severanceLines(sv: Severance, sym: String): List<SevRow> = buildList {
    fun d(c: Long) = Money.format(c, sym)
    val daily = d(sv.daily).substringAfter(' ').ifBlank { d(sv.daily) }
    if (sv.reason == Severances.DISMISS) add(SevRow("Preaviso",
        if (sv.noticeDays == 0) (if (sv.noticeWorked) "Se le dio el preaviso y lo trabajó" else "Menos de 3 meses: no le toca") else "${sv.noticeDays} días × $daily", sv.notice))
    if (sv.reason == Severances.DISMISS) add(SevRow("Cesantía", sv.cesantiaText, sv.cesantia))
    val vacText = listOfNotNull(
        sv.vacPending.takeIf { it > 0 }?.let { "$it días pendientes" + if (sv.vacTaken > 0) " (tomó ${sv.vacTaken})" else "" },
        sv.vacProp.takeIf { it > 0 }?.let { "$it días por la fracción del año" },
    ).joinToString(" + ").ifBlank { "No le quedan días" }
    add(SevRow("Vacaciones no tomadas", if (sv.vacPending + sv.vacProp > 0) "$vacText = ${sv.vacPending + sv.vacProp} días × $daily" else vacText, sv.vacation))
    add(SevRow("Regalía pascual proporcional", sv.bonusText, sv.bonus))
    add(SevRow("Salario pendiente", if (sv.salaryDays > 0) "Desde el ${sv.salaryFrom.toDayText()} (${sv.salaryDays} días)" else "Ya se le pagó hasta su último día", sv.salary))
    if (sv.commissions > 0) add(SevRow("Comisiones pendientes", "De ventas y servicios sin pagar", sv.commissions))
    if (sv.tips > 0) add(SevRow("Propinas pendientes", "No pagan TSS ni ISR", sv.tips))
    if (sv.afp + sv.sfs + sv.isr > 0) add(SevRow("Descuentos de ley",
        (if (sv.isr > 0) "AFP, SFS e ISR" else "AFP y SFS") + " sobre salario y vacaciones · preaviso, cesantía y regalía no pagan TSS ni ISR", -(sv.afp + sv.sfs + sv.isr)))
    if (sv.advances > 0) add(SevRow("Avance pendiente", if (sv.advanceLeft > 0) "Queda debiendo ${d(sv.advanceLeft)} (no alcanzó)" else "Lo que le faltaba de sus avances", -sv.advances))
}

data class SevRow(val label: String, val detail: String, val amount: Long)

private fun String.toDayText(): String = runCatching { kotlinx.datetime.LocalDate.parse(this).let { "${it.dayOfMonth}/${it.monthNumber}/${it.year}" } }.getOrDefault(this)

@Composable
fun SeveranceScreen(userId: Long) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val u = users.firstOrNull { it.id == userId }
    var reason by remember { mutableStateOf(SeverancePreview.reason ?: Severances.RESIGN) }
    var dayText by remember { mutableStateOf(SeverancePreview.lastDay ?: Time.date(Time.now())) }
    var noticeWorked by remember { mutableStateOf(SeverancePreview.noticeWorked ?: false) }
    var paying by remember { mutableStateOf(SeverancePreview.pay) }
    var refresh by remember { mutableIntStateOf(0) }
    var signing by remember { mutableStateOf(SeverancePreview.signing) }
    var bizSigner by remember { mutableStateOf(app.repo.currentUser.value?.name.orEmpty()) }
    val day = Payroll.parseDay(dayText)
    val done by produceState<com.vitrinapos.db.Severance?>(null, refresh) { value = app.repo.severanceOf(userId) }
    val draft by produceState<Result<Severance>?>(null, reason, day, noticeWorked, refresh, done) {
        value = if (done != null || day == null) null else runCatching { app.repo.severanceDraft(userId, reason, day, noticeWorked) }
    }
    val paid = done?.let { Severance.decode(it.detail) }
    val sv = paid ?: draft?.getOrNull()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            if (paid != null) "Liquidación de ${u?.name ?: paid.name}" else "Liquidar a ${u?.name ?: ""}",
            subtitle = listOfNotNull(u?.jobTitle?.takeIf { it.isNotBlank() }, u?.hiredAt?.takeIf { it > 0 }?.let { "entró el ${Time.date(it)}" }).joinToString(" · "),
            onBack = { app.back() },
        )
        if (u == null) return@Column
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            val form: @Composable (Modifier) -> Unit = { md ->
                Column(md, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val row = done
                    if (paid != null && row != null) {
                        AppCard(color = AppTheme.extra.okSoft) {
                            Text("✓ Liquidación pagada: ${Money.format(paid.net, sym)}", fontWeight = FontWeight.Bold)
                            Text("${Time.longDate(row.paidAt)} · ${Severances.label(paid.reason)} · último día ${paid.lastDay.toDayText()} · ${when (row.source) { Gov.CASH -> "pagado de la caja"; Gov.BANK -> "pagado por banco"; else -> "pagado por otra vía" }} · por ${row.byUser}", fontSize = 13.sp)
                            if (!row.empSigned || !row.bizSigned) Text("Ahora que firmen los dos el recibo de descargo.", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                        }
                        AppCard {
                            Text("Firmas del recibo de descargo", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(8.dp))
                            SignSlot("El empleado · ${paid.name}", null, row.empSign, row.empSignAt) { signing = com.vitrinapos.data.Signature.EMPLOYEE }
                            Spacer(Modifier.height(8.dp))
                            SignSlot("Por el negocio · ${row.bizSigner.ifBlank { bizSigner }}", if (!row.bizSigned) "Dueño o quien firma por el negocio" else null, row.bizSign, row.bizSignAt,
                                extra = if (!row.bizSigned) ({ TextInput(bizSigner, { bizSigner = it.take(80) }, "Nombre de quien firma por el negocio") }) else null,
                            ) { signing = com.vitrinapos.data.Signature.BUSINESS }
                            Text("Las firmas quedan guardadas con la liquidación (en todos los equipos) y salen en el PDF donde corresponde. Si falta una, esa línea sale en blanco para firmarla a mano.",
                                fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
                            if (!wide) OutlinedButton(onClick = { scope.launch { runCatching { app.openPdf(app.severancePdf(paid, row), "Recibo de descargo ${paid.name}") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                                Modifier.fillMaxWidth().padding(top = 8.dp).height(46.dp), shape = RoundedCornerShape(12.dp)) {
                                Text(if (row.empSigned && row.bizSigned) "🧾 Ver el recibo firmado" else "🧾 Ver el recibo de descargo", maxLines = 1)
                            }
                        }
                    } else {
                        Text("¿Por qué sale?", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                        if (wide) Severances.reasons.forEach { r ->
                            val on = r == reason
                            AppCard(Modifier.fillMaxWidth().then(if (on) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)) else Modifier),
                                onClick = { reason = r }, color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                                Text(if (r == Severances.DISMISS) "Desahucio (el negocio termina el contrato sin causa)" else Severances.label(r), fontWeight = FontWeight.Bold)
                                Text(if (r == Severances.DISMISS) "Además: preaviso y cesantía" else Severances.help(r), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                        } else {
                            ReasonChips(reason) { reason = it }
                            Text(Severances.help(reason), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextInput(dayText, { dayText = it }, "Último día de trabajo", Modifier.weight(1f), error = if (day == null) "Ej.: 20/11/2026" else null)
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Text("Tiempo trabajado", fontSize = 12.sp, color = AppTheme.extra.muted)
                                Text(sv?.let { service(it) } ?: "—", fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                        if (reason == Severances.DISMISS) Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("¿Se le dio el preaviso y lo trabajó?")
                                Text("Si se le avisó con tiempo, el preaviso no se paga", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            YesNo(noticeWorked) { noticeWorked = it }
                        }
                    }
                    if (sv != null) AppCard(color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text("Salario para el cálculo", fontWeight = FontWeight.Bold)
                        Text("Promedio del último año (salario + comisiones): ${Money.format(sv.monthly, sym)} al mes", fontSize = 13.sp)
                        Text("Salario diario: ${Money.format(sv.monthly, sym)} ÷ 23.83 = ${Money.format(sv.daily, sym)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    draft?.exceptionOrNull()?.let { Text(it.message ?: "No se pudo calcular", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) }
                    if (paid == null) Text("⚠ Revisa el cálculo con tu contador o abogado antes de pagarlo. Los casos especiales (embarazo, enfermedad, accidente de trabajo) llevan otras reglas.",
                        fontSize = 12.sp, color = AppTheme.extra.muted)
                }
            }
            val result: @Composable (Modifier) -> Unit = { md ->
                AppCard(md) {
                    Text(if (paid != null) "Lo que se le pagó" else "Lo que se le paga", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (sv == null) Text(if (draft == null && done == null) "Calculando…" else "Completa los datos para ver el cálculo", color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
                    else {
                        severanceLines(sv, sym).forEachIndexed { i, r ->
                            if (i > 0) Divider()
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.label)
                                    if (r.detail.isNotBlank()) Text(r.detail, fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text((if (r.amount < 0) "−" else "") + Money.format(kotlin.math.abs(r.amount), sym), fontWeight = FontWeight.Bold,
                                    color = if (r.amount < 0) MaterialTheme.colorScheme.error else Color.Unspecified)
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.onSurface))
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (paid != null) "Total pagado" else "Total a pagar", fontWeight = FontWeight.Black, fontSize = 17.sp, modifier = Modifier.weight(1f))
                            Text(Money.format(sv.net, sym), fontWeight = FontWeight.Black, fontSize = 17.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        val receipt: @Composable (Modifier) -> Unit = { m ->
                            val signed = done?.let { it.empSigned && it.bizSigned } == true
                            OutlinedButton(onClick = { scope.launch { runCatching { app.openPdf(app.severancePdf(sv, done), "Recibo de descargo ${sv.name}") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                                m.height(46.dp), shape = RoundedCornerShape(12.dp)) { Text(if (signed) "🧾 Ver el recibo firmado" else if (wide) "Ver el recibo de descargo" else "Recibo de descargo", maxLines = 1) }
                        }
                        if (paid != null) receipt(Modifier.fillMaxWidth())
                        else if (wide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { paying = true }, Modifier.weight(1.4f).height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("✓ Pagar y dar de baja") }
                            receipt(Modifier.weight(1f))
                        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { paying = true }, Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("✓ Pagar y dar de baja") }
                            receipt(Modifier.fillMaxWidth())
                        }
                        if (paid == null) Text("Al pagar: queda el gasto en Contabilidad (Nómina y comisiones), puede salir de la caja o del banco, el empleado se desactiva (ya no entra ni poncha) y su historial se guarda.",
                            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            val row = done
            val who = signing
            if (who != null && row != null && paid != null) {
                val emp = who == com.vitrinapos.data.Signature.EMPLOYEE
                com.vitrinapos.ui.components.SignatureDialog(
                    title = if (emp) "Firma del empleado" else "Firma por el negocio",
                    subtitle = if (emp) "${paid.name}" + (if (paid.cedula.isNotBlank()) " · cédula ${paid.cedula}" else "") + " · al firmar, declara haber recibido ${Money.format(paid.net, sym)}"
                        else "${bizSigner.ifBlank { row.bizSigner }} · Recibo de descargo de ${paid.name} · ${Money.format(paid.net, sym)}",
                    landscape = !wide && maxWidth < 600.dp,
                    onSave = { strokes ->
                        scope.launch {
                            runCatching { app.repo.signSeverance(row.id, who, strokes, bizSigner) }
                                .onSuccess { app.toast("Firma guardada"); signing = null; SeverancePreview.signing = null; refresh++ }
                                .onFailure { app.toast(it.message ?: "No se pudo") }
                        }
                    },
                    onDismiss = { signing = null; SeverancePreview.signing = null },
                )
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.then(if (wide) Modifier else Modifier.widthIn(max = 640.dp)).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { form(Modifier.weight(1f)); result(Modifier.weight(1.25f)) }
                    else { form(Modifier.fillMaxWidth()); result(Modifier.fillMaxWidth()) }
                }
            }
        }
    }
    val toPay = draft?.getOrNull()
    if (paying && toPay != null && done == null) PaySeveranceDialog(toPay) { ok -> paying = false; SeverancePreview.pay = false; if (ok) refresh++ }
}

/** Un espacio para firmar: la firma guardada (con "Volver a firmar") o el botón Firmar. */
@Composable
private fun SignSlot(title: String, hint: String?, strokes: String, at: Long?, extra: (@Composable () -> Unit)? = null, onSign: () -> Unit) {
    val signed = at != null && at > 0 && strokes.isNotBlank()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (signed) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surfaceContainer)
            .border(1.5.dp, if (signed) AppTheme.extra.ok.copy(alpha = 0.35f) else AppTheme.extra.line, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f), color = if (signed) AppTheme.extra.ok else Color.Unspecified)
            if (signed) Text("Firmado", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.ok,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp, vertical = 3.dp))
        }
        if (signed) {
            Box(Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(10.dp)).background(Color.White)) {
                com.vitrinapos.ui.components.SignatureView(strokes, Modifier.fillMaxSize().padding(horizontal = 8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Time.dateTime(at!!), fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                TextButton(onClick = onSign) { Text("Volver a firmar", fontSize = 13.sp) }
            }
        } else {
            if (hint != null) Text(hint, fontSize = 12.sp, color = AppTheme.extra.muted)
            extra?.invoke()
            Button(onClick = onSign, Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("✍ Firmar") }
        }
    }
}

private fun service(sv: Severance): String = listOfNotNull(
    sv.years.takeIf { it > 0 }?.let { "$it año${if (it > 1) "s" else ""}" },
    sv.months.takeIf { it > 0 }?.let { "$it mes${if (it > 1) "es" else ""}" },
    if (sv.years == 0 && sv.months == 0) "${sv.days} días" else null,
).joinToString(", ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReasonChips(selected: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Severances.reasons.forEach { r ->
            val on = r == selected
            Box(Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(99.dp))
                .clickable { onPick(r) }.padding(horizontal = 14.dp, vertical = 7.dp)) {
                Text(Severances.short(r), fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun YesNo(value: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(true to "Sí", false to "No").forEach { (v, t) ->
            val on = v == value
            Box(Modifier.width(56.dp).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                .clickable { onChange(v) }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(t, fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun PaySeveranceDialog(sv: Severance, onDone: (Boolean) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val cash by app.repo.openCash.collectAsState()
    var source by remember { mutableStateOf(if (cash != null) Gov.CASH else Gov.BANK) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text("Pagar y dar de baja") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${sv.name} · ${Severances.label(sv.reason)}")
                Text("Total a pagar: ${Money.format(sv.net, app.settings.currencySymbol)}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("¿De dónde sale el dinero?", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Gov.CASH, Gov.BANK, Gov.OTHER).forEach { k ->
                        val on = source == k
                        val enabled = k != Gov.CASH || cash != null
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                            .clickable(enabled = enabled) { source = k }.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                            Text(Gov.sourceLabel(k), fontWeight = FontWeight.Bold, color = if (!enabled) AppTheme.extra.muted else if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                Text("${sv.name} queda desactivado: ya no entra ni poncha. Esto no se puede deshacer desde aquí.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching { app.repo.paySeverance(sv, source) }
                        .onSuccess { app.toast("Liquidación pagada"); onDone(true) }.onFailure { app.toast(it.message ?: "No se pudo") }
                    busy = false
                }
            }, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Pagando…" else "Pagar") }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text("Cancelar") } },
    )
}

/** Recibo de descargo y finiquito (A4) para firmar. */
suspend fun AppState.severancePdf(sv: Severance, row: com.vitrinapos.db.Severance?): java.io.File {
    val paidAt = row?.paidAt
    val s = settingsNow
    val sym = s.currencySymbol
    return withContext(platform.io) {
        // Sin acentos en el nombre del archivo (algunos sistemas no los guardan bien).
        val safe = java.text.Normalizer.normalize(sv.name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9 ._-]"), "")
        val f = java.io.File(repo.docsDir, "Recibo de descargo $safe.pdf")
        platform.writePdf(f) { p ->
            val w = p.pageWidth
            var y = 70f
            p.text(w / 2, y, "RECIBO DE DESCARGO Y FINIQUITO", 15f, bold = true, align = PdfCanvas.TextAlign.Center); y += 16f
            p.text(w / 2, y, s.businessName + if (s.taxId.isNotBlank()) " · RNC ${s.taxId}" else "", 10f, color = 0xFF55605C, align = PdfCanvas.TextAlign.Center); y += 30f
            val lastDay = runCatching { kotlinx.datetime.LocalDate.parse(sv.lastDay) }.getOrNull()
            val lastText = lastDay?.let { Time.longDate(Time.startOfDay(it)) } ?: sv.lastDay
            val body = "Yo, ${sv.name}" + (if (sv.cedula.isNotBlank()) ", cédula ${sv.cedula}" else "") +
                ", declaro haber recibido de ${s.businessName} la suma de ${Money.format(sv.net, sym)} por concepto de mis prestaciones laborales y derechos adquiridos, " +
                "por terminación del contrato de trabajo por ${Severances.label(sv.reason).lowercase()} el $lastText, según el detalle:"
            y = paragraph(p, body, 56f, y, w - 112f, 10.5f) + 10f
            severanceLines(sv, sym).forEach { r ->
                p.text(60f, y, r.label, 10f); p.text(w - 56f, y, (if (r.amount < 0) "−" else "") + Money.format(kotlin.math.abs(r.amount), sym), 10f, align = PdfCanvas.TextAlign.Right); y += 4f
                if (r.detail.isNotBlank()) { y += 9f; p.text(60f, y, r.detail, 8f, color = 0xFF6B7572) }
                y += 6f; p.line(56f, y, w - 56f, y, 0xFFDDE3E0, 0.5f); y += 13f
            }
            p.line(56f, y - 8f, w - 56f, y - 8f, 0xFF1B2421, 1.2f); y += 4f
            p.text(60f, y, "Total recibido", 11f, bold = true); p.text(w - 56f, y, Money.format(sv.net, sym), 11f, bold = true, align = PdfCanvas.TextAlign.Right); y += 26f
            y = paragraph(p, "Por lo que otorgo formal recibo de descargo y finiquito a favor de ${s.businessName}, sin tener nada más que reclamar por este concepto.", 56f, y, w - 112f, 10.5f) + 70f
            // Las firmas hechas en la pantalla, cada una sobre su línea (si falta, la línea queda en blanco para firmar a mano).
            fun sign(strokes: String?, x: Float) {
                if (strokes.isNullOrBlank()) return
                for (s in com.vitrinapos.data.Signature.fit(strokes, x + 12f, y - 58f, 180f, 52f)) for (i in 1 until s.size) p.line(s[i - 1].x, s[i - 1].y, s[i].x, s[i].y, 0xFF1B2A6B, 1.3f)
            }
            sign(row?.empSign?.takeIf { row.empSigned }, 56f); sign(row?.bizSign?.takeIf { row.bizSigned }, w - 260f)
            p.line(56f, y, 260f, y, 0xFF1B2421); p.line(w - 260f, y, w - 56f, y, 0xFF1B2421); y += 14f
            val biz = row?.bizSigner?.takeIf { it.isNotBlank() && row.bizSigned }
            p.text(158f, y, sv.name, 10f, align = PdfCanvas.TextAlign.Center); p.text(w - 158f, y, biz ?: "Por el negocio", 10f, align = PdfCanvas.TextAlign.Center); y += 12f
            p.text(158f, y, "Empleado" + if (sv.cedula.isNotBlank()) " · ${sv.cedula}" else "", 9f, color = 0xFF55605C, align = PdfCanvas.TextAlign.Center)
            if (biz != null) p.text(w - 158f, y, "Por ${s.businessName}", 9f, color = 0xFF55605C, align = PdfCanvas.TextAlign.Center)
            y += 30f
            val stamps = listOfNotNull(row?.takeIf { it.empSigned }?.let { "empleado ${Time.dateTime(it.empSignAt!!)}" }, row?.takeIf { it.bizSigned }?.let { "negocio ${Time.dateTime(it.bizSignAt!!)}" })
            if (stamps.isNotEmpty()) { p.text(w / 2, y - 12f, "Firmado en Vitrina POS · " + stamps.joinToString(" · "), 8f, color = 0xFF6B7572, align = PdfCanvas.TextAlign.Center); y += 6f }
            p.text(w / 2, y, (s.address.takeIf { it.isNotBlank() }?.substringAfterLast(',')?.trim()?.let { "$it, " } ?: "") + Time.longDate(paidAt ?: Time.now()), 9f, color = 0xFF6B7572, align = PdfCanvas.TextAlign.Center)
        }
        f
    }
}

/** Un párrafo con saltos de línea según el ancho; devuelve la y de abajo. */
private fun paragraph(p: PdfCanvas, text: String, x: Float, y0: Float, width: Float, size: Float): Float {
    var y = y0
    var line = ""
    for (word in text.split(' ')) {
        val next = if (line.isEmpty()) word else "$line $word"
        if (p.textWidth(next, size) > width && line.isNotEmpty()) { p.text(x, y, line, size); y += size * 1.55f; line = word } else line = next
    }
    if (line.isNotEmpty()) { p.text(x, y, line, size); y += size * 1.55f }
    return y
}

/** Firmado de verdad: con trazos y fecha (una fila de un equipo anterior puede traer la fecha en 0). */
val com.vitrinapos.db.Severance.empSigned get() = (empSignAt ?: 0L) > 0 && empSign.isNotBlank()
val com.vitrinapos.db.Severance.bizSigned get() = (bizSignAt ?: 0L) > 0 && bizSign.isNotBlank()
