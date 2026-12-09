package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Money
import com.vitrinapos.data.PayLine
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.PayrollRates
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.UserAvatar
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

// ================= Nómina quincenal =================

object PayrollPreview { var openUser: Long? = null }

private val monthsShort = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

/** Quincenas para elegir: la actual, la otra mitad del mes y la anterior. */
private fun periods(): List<Pair<String, Pair<Long, Long>>> {
    val now = Time.now()
    val cur = Attendance.fortnight(now)
    val prev = Attendance.fortnight(Time.startOfDay(cur.first.plus(DatePeriod(days = -1))))
    val d = Time.local(now).date
    val first = LocalDate(d.year, d.monthNumber, 1)
    val last = first.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
    fun r(a: LocalDate, b: LocalDate) = Time.startOfDay(a) to Time.startOfDay(b.plus(DatePeriod(days = 1)))
    val m = monthsShort[d.monthNumber - 1]
    return listOf(
        "1 – 15 $m" to r(first, LocalDate(d.year, d.monthNumber, 15)),
        "16 – ${last.dayOfMonth} $m" to r(LocalDate(d.year, d.monthNumber, 16), last),
        "Anterior" to r(prev.first, prev.second),
    )
}

private fun periodTitle(from: Long, to: Long): String {
    val a = Time.local(from).date; val b = Time.local(to - 1).date
    return "${a.dayOfMonth} – ${b.dayOfMonth} de " + listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")[b.monthNumber - 1] + " ${b.year}"
}

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
}

private fun m2(c: Long) = Money.plain(c)

/** 7.10 % */
private fun pc(x: Double) = String.format(java.util.Locale.US, "%.2f", x) + " %"

@Composable
fun PayrollTab(wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    var period by remember { mutableIntStateOf(if (Time.local(Time.now()).date.dayOfMonth <= 15) 0 else 1) }
    var refresh by remember { mutableIntStateOf(0) }
    val (from, to) = periods()[period].second
    val paid by produceState<com.vitrinapos.db.Payroll?>(null, from, refresh) { value = app.repo.paidPayroll(from, to) }
    val lines by produceState<List<PayLine>?>(null, from, refresh, paid, app.settings.payrollRates) {
        value = paid?.let { Payroll.decodeLines(it.lines) } ?: app.repo.payrollDraft(from, to)
    }
    var open by remember { mutableStateOf<PayLine?>(null) }
    var paying by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(lines) { PayrollPreview.openUser?.let { id -> lines?.firstOrNull { it.userId == id }?.let { open = it; PayrollPreview.openUser = null } } }
    fun f(c: Long) = Money.format(c, sym)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.then(if (wide) Modifier else Modifier.widthIn(max = 720.dp)).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { app.open(Screen.EmployeeAdvances) }, shape = RoundedCornerShape(12.dp)) { Text("Avances y préstamos") }
                OutlinedButton(onClick = { app.open(Screen.EmployeeVacations) }, shape = RoundedCornerShape(12.dp)) { Text("Vacaciones") }
            }
            val list = lines
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Nómina · ${periodTitle(from, to)}", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    val p = paid
                    Text(if (p != null) "Pagada ${Time.shortDate(p.paidAt)}" else "Borrador", fontWeight = FontWeight.Bold, fontSize = 12.sp,
                        color = if (p != null) AppTheme.extra.ok else AppTheme.extra.warn,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background((if (p != null) AppTheme.extra.ok else AppTheme.extra.warn).copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 3.dp))
                }
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { periods().forEachIndexed { i, (l, _) -> Chip(l, i == period) { period = i } } }
                when {
                    list == null -> Text("Calculando…", color = AppTheme.extra.muted)
                    list.isEmpty() -> Text("No hay a quién pagar en esta quincena. Ponga el salario fijo o la comisión en la ficha de cada empleado.", color = AppTheme.extra.muted, fontSize = 13.sp)
                    wide -> {
                        val cols = listOf("Empleado" to 1.8f, "Salario" to 1f, "Comisiones" to 1f, "Horas extra" to 1.1f, "Bruto" to 1.1f, "AFP" to 0.9f, "SFS" to 0.9f, "ISR" to 0.9f, "Otros desc." to 1.1f, "Neto a pagar" to 1.2f)
                        Row(Modifier.padding(vertical = 6.dp)) { cols.forEachIndexed { i, (h, w) -> Text(h, Modifier.weight(w), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (i == 0) TextAlign.Start else TextAlign.End) } }
                        Divider()
                        @Composable fun cell(v: Long, w: Float, neg: Boolean = false, bold: Boolean = false) =
                            Text(if (v == 0L) "—" else (if (neg) "−" else "") + m2(v), Modifier.weight(w), textAlign = TextAlign.End, fontSize = 13.sp,
                                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, color = if (neg && v != 0L) MaterialTheme.colorScheme.error else Color.Unspecified)
                        list.forEachIndexed { i, l ->
                            if (i > 0) Divider()
                            Row(Modifier.fillMaxWidth().clickable { open = l }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1.8f)) {
                                    Text(l.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text(l.job + if (l.absences > 0) " · ${l.absences} falta${if (l.absences > 1) "s" else ""}" else "", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                                }
                                cell(l.salary, 1f); cell(l.commissions, 1f)
                                Text(if (l.overtime == 0L) "—" else m2(l.overtime) + " (${Attendance.hours(l.overtimeMin)})", Modifier.weight(1.1f), textAlign = TextAlign.End, fontSize = 13.sp)
                                cell(l.gross, 1.1f, bold = true); cell(l.afp, 0.9f, true); cell(l.sfs, 0.9f, true); cell(l.isr, 0.9f, true); cell(l.advances + l.deductions, 1.1f, true)
                                cell(l.net, 1.2f, bold = true)
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.onSurface))
                        Row(Modifier.padding(vertical = 9.dp)) {
                            Text("Total", Modifier.weight(1.8f), fontWeight = FontWeight.Bold)
                            cell(list.sumOf { it.salary }, 1f); cell(list.sumOf { it.commissions }, 1f); cell(list.sumOf { it.overtime }, 1.1f)
                            cell(list.sumOf { it.gross }, 1.1f, bold = true); cell(list.sumOf { it.afp }, 0.9f, true); cell(list.sumOf { it.sfs }, 0.9f, true); cell(list.sumOf { it.isr }, 0.9f, true)
                            cell(list.sumOf { it.advances + it.deductions }, 1.1f, true); cell(list.sumOf { it.net }, 1.2f, bold = true)
                        }
                    }
                    else -> {
                        list.forEachIndexed { i, l ->
                            if (i > 0) Divider()
                            Row(Modifier.fillMaxWidth().clickable { open = l }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(l.name, fontWeight = FontWeight.SemiBold)
                                    Text("Bruto ${f(l.gross)} · descuentos ${f(l.gross - l.net)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                                Text(f(l.net), fontWeight = FontWeight.Bold)
                            }
                        }
                        Divider()
                        Row(Modifier.padding(vertical = 10.dp)) { Text("Neto a pagar", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(f(list.sumOf { it.net }), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                    }
                }
                if (!list.isNullOrEmpty()) Text("Toque un empleado para ver su volante y agregarle un bono o un descuento en esta quincena.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
            }
            if (!list.isNullOrEmpty()) {
                val r = PayrollRates.parse(app.settings.payrollRates)
                val employer: @Composable (Modifier) -> Unit = { md ->
                    AppCard(md) {
                        Text("Lo que paga el negocio además (patrono)", fontWeight = FontWeight.Bold)
                        @Composable fun line(a: String, v: Long, bold: Boolean = false) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { Text(a, Modifier.weight(1f), fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal); Text(f(v), fontWeight = FontWeight.Bold) }
                        }
                        line("AFP patronal · ${pc(r.afpPat)}", list.sumOf { it.afpPat }); Divider()
                        line("SFS patronal · ${pc(r.sfsPat)}", list.sumOf { it.sfsPat }); Divider()
                        line("Riesgos laborales · ${pc(r.srl)}", list.sumOf { it.srl }); Divider()
                        line("INFOTEP · ${pc(r.infotep)}", list.sumOf { it.infotep }); Divider()
                        line("Costo total de la nómina", list.sumOf { it.gross + it.employer }, bold = true)
                    }
                }
                val pay: @Composable (Modifier) -> Unit = { md ->
                    AppCard(md) {
                        Text("Para pagar (de esta quincena)", fontWeight = FontWeight.Bold)
                        @Composable fun line(a: String, sub: String, v: Long) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(a); Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted) }
                                Text(f(v), fontWeight = FontWeight.Bold)
                            }
                        }
                        line("A los empleados (neto)", "Lo que reciben en mano o por transferencia", list.sumOf { it.net }); Divider()
                        line("TSS (lo del empleado + lo del patrono)", "Se paga cada mes por el SUIR de la TSS", list.sumOf { it.afp + it.sfs + it.afpPat + it.sfsPat + it.srl }); Divider()
                        line("ISR retenido (IR-3)", "Se declara y paga cada mes en la DGII", list.sumOf { it.isr }); Divider()
                        line("INFOTEP", "", list.sumOf { it.infotep })
                        Spacer(Modifier.height(10.dp))
                        if (paid == null && app.can(Permission.USERS)) Button(onClick = { paying = true }, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Pagar nómina") }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scope.launch { runCatching { app.openPdf(app.payslipsPdf(list, from, to, paid?.paidAt), "Volantes ${periodTitle(from, to)}") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                                Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("Volantes (PDF)") }
                            OutlinedButton(onClick = {
                                val head = listOf("Empleado", "Cédula", "Salario", "Comisiones", "Horas extra", "Bonos", "Bruto", "AFP", "SFS", "ISR", "Avances", "Otros descuentos", "Neto",
                                    "AFP patrono", "SFS patrono", "Riesgos laborales", "INFOTEP")
                                val people = app.repo.users.value.associateBy { it.id }
                                val data = list.map { l -> listOf(l.name, people[l.userId]?.cedula.orEmpty(), m2(l.salary), m2(l.commissions), m2(l.overtime), m2(l.bonus), m2(l.gross),
                                    m2(l.afp), m2(l.sfs), m2(l.isr), m2(l.advances), m2(l.deductions), m2(l.net), m2(l.afpPat), m2(l.sfsPat), m2(l.srl), m2(l.infotep)) }
                                files.saveAs("Nómina ${periodTitle(from, to)}.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    { it.write(Sheets.writeXlsx(listOf("Nómina" to listOf(head) + data))) }) { ok -> if (ok) app.toast("Nómina exportada") }
                            }, Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("Excel") }
                        }
                        Text("Al pagarla: las cuotas de los avances se descuentan, el gasto queda en Contabilidad (Nómina y comisiones) y el neto puede salir de la caja.",
                            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { employer(Modifier.weight(1f)); pay(Modifier.weight(1f)) }
                else { employer(Modifier); pay(Modifier) }
            }
            PayrollRatesCard()
        }
    }
    open?.let { l -> PayslipDialog(l, from, to, paid == null) { open = null; refresh++ } }
    if (paying) PayDialog(lines.orEmpty(), from, to) { done -> paying = false; if (done) refresh++ }
}

@Composable
private fun PayDialog(lines: List<PayLine>, from: Long, to: Long, onDone: (Boolean) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val cash by app.repo.openCash.collectAsState()
    var choice by rememberPayChoice(preferCash = false)
    var busy by remember { mutableStateOf(false) }
    val net = lines.sumOf { it.net }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text("Pagar la nómina") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${periodTitle(from, to)} · ${lines.size} empleado${if (lines.size > 1) "s" else ""}")
                Text("Neto a pagar: ${Money.format(net, app.settings.currencySymbol)}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                PayFromPicker(net, choice, { choice = it }, title = "¿De dónde sale el neto?", otherLabel = "Por fuera (no sale de Vitrina)")
                Text("Después no se puede cambiar esta quincena. Las cuotas de los avances quedan descontadas.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching { app.repo.payPayroll(from, to, lines, choice.fromCash, choice.bank) }
                        .onSuccess { app.toast("Nómina pagada"); onDone(true) }.onFailure { app.toast(it.message ?: "No se pudo") }
                    busy = false
                }
            }, enabled = !busy && (!choice.fromCash || cash != null), shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Pagando…" else "Pagar nómina") }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text("Cancelar") } },
    )
}

@Composable
private fun PayslipDialog(l: PayLine, from: Long, to: Long, draft: Boolean, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val r = PayrollRates.parse(app.settings.payrollRates)
    var bonus by remember { mutableStateOf<Long?>(l.bonus.takeIf { it > 0 }) }
    var bonusNote by remember { mutableStateOf(l.bonusNote) }
    var ded by remember { mutableStateOf<Long?>(l.deductions.takeIf { it > 0 }) }
    var dedNote by remember { mutableStateOf(l.deductionNote) }
    var edit by remember { mutableStateOf(false) }
    fun f(c: Long) = Money.format(c, sym)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("${l.name} · ${periodTitle(from, to)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                @Composable fun line(a: String, sub: String?, v: Long, neg: Boolean = false) {
                    if (v == 0L && sub == null) return
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(a); if (sub != null) Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted) }
                        Text((if (neg && v != 0L) "−" else "") + m2(v), fontWeight = FontWeight.Bold, color = if (neg && v != 0L) MaterialTheme.colorScheme.error else Color.Unspecified)
                    }
                }
                Text("Gana", fontWeight = FontWeight.Bold)
                line("Salario", if (l.monthlySalary > 0) "${f(l.monthlySalary)} al mes" else null, l.salary)
                if (l.commissions > 0) line("Comisiones", if (l.salesPct > 0 && l.sold > 0) "${l.salesPct.toString().removeSuffix(".0")} % de ${f(l.sold)}" else null, l.commissions)
                if (l.overtime > 0) line("Horas extra · ${Attendance.hours(l.overtimeMin)}", "de su asistencia · con ${r.overtime.toString().removeSuffix(".0")} % de recargo", l.overtime)
                if (l.bonus > 0) line("Bono", l.bonusNote.ifBlank { null }, l.bonus)
                Divider()
                Text("Se descuenta", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                line("AFP · ${pc(r.afpEmp)}", null, l.afp, true)
                line("SFS · ${pc(r.sfsEmp)}", null, l.sfs, true)
                line("ISR", if (l.isr == 0L) "No llega a la escala" else null, l.isr, true)
                if (l.advances > 0) line("Avances", "cuota de esta quincena", l.advances, true)
                if (l.deductions > 0) line("Otro descuento", l.deductionNote.ifBlank { null }, l.deductions, true)
                Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { Text("Neto a pagar", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(f(l.net), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MaterialTheme.colorScheme.primary) }
                if (draft && app.can(Permission.USERS)) {
                    if (!edit) TextButton(onClick = { edit = true }) { Text("+ Bono o descuento en esta quincena") }
                    else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MoneyInput(bonus, { bonus = it }, "Bono", Modifier.weight(1f)); TextInput(bonusNote, { bonusNote = it.take(60) }, "Por qué", Modifier.weight(1f)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MoneyInput(ded, { ded = it }, "Descuento", Modifier.weight(1f)); TextInput(dedNote, { dedNote = it.take(60) }, "Por qué", Modifier.weight(1f)) }
                        Button(onClick = {
                            scope.launch {
                                runCatching {
                                    app.repo.setPayrollAdjust(l.userId, from, Payroll.BONUS, bonus ?: 0, bonusNote)
                                    app.repo.setPayrollAdjust(l.userId, from, Payroll.DEDUCT, ded ?: 0, dedNote)
                                }.onSuccess { app.toast("Guardado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                            }
                        }, shape = RoundedCornerShape(12.dp)) { Text("Guardar") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { runCatching { app.openPdf(app.payslipsPdf(listOf(l), from, to, null), "Volante ${l.name}") }.onFailure { app.toast(it.message ?: "No se pudo") } } }) { Text("Ver volante (PDF)") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cerrar") } },
    )
}

/** Volantes de pago (A4, uno por página). */
suspend fun AppState.payslipsPdf(lines: List<PayLine>, from: Long, to: Long, paidAt: Long?): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    val people = repo.users.value.associateBy { it.id }
    return withContext(platform.io) {
        val f = java.io.File(repo.docsDir, if (lines.size == 1) com.vitrinapos.ui.components.safeFileName("Volante ${lines[0].name}") + ".pdf" else "Volantes ${Time.date(from).replace('/', '-')}.pdf")
        platform.writePdf(f) { p ->
            lines.forEachIndexed { i, l ->
                if (i > 0) p.newPage()
                val w = p.pageWidth
                var y = 64f
                p.text(48f, y, s.businessName, 15f, bold = true); y += 15f
                if (s.taxId.isNotBlank()) { p.text(48f, y, "RNC ${s.taxId}", 9f, color = 0xFF55605C); y += 13f }
                y += 14f
                p.text(48f, y, "Volante de pago · ${periodTitle(from, to)}", 13f, bold = true); y += 15f
                p.text(48f, y, if (paidAt != null) "Pagado el ${Time.longDate(paidAt)}" else "Borrador (todavía no se ha pagado)", 9.5f, color = 0xFF55605C); y += 24f
                val u = people[l.userId]
                p.text(48f, y, "Empleado: ${l.name} · ${l.job}", 10.5f, bold = true); y += 14f
                p.text(48f, y, listOfNotNull(u?.cedula?.takeIf { it.isNotBlank() }?.let { "Cédula: $it" }, u?.hiredAt?.takeIf { it > 0 }?.let { "Entró: ${Time.date(it)}" }).joinToString(" · "), 9.5f); y += 22f
                fun row(a: String, v: Long, neg: Boolean = false, bold: Boolean = false) {
                    if (v == 0L && !bold) return
                    p.text(60f, y, a, 10f, bold = bold); p.text(w - 48f, y, (if (neg) "−" else "") + Money.format(v, sym), 10f, bold = bold, align = PdfCanvas.TextAlign.Right); y += 7f
                    p.line(48f, y, w - 48f, y, if (bold) 0xFF1B2421 else 0xFFDDE3E0, if (bold) 1.2f else 0.5f); y += 12f
                }
                p.text(48f, y, "INGRESOS", 9f, bold = true, color = 0xFF55605C); y += 14f
                row("Salario", l.salary); row("Comisiones", l.commissions); row("Horas extra (${Attendance.hours(l.overtimeMin)})", l.overtime); row("Bono" + if (l.bonusNote.isNotBlank()) " · ${l.bonusNote}" else "", l.bonus)
                row("Total devengado", l.gross, bold = true)
                y += 6f
                p.text(48f, y, "DESCUENTOS", 9f, bold = true, color = 0xFF55605C); y += 14f
                row("AFP (pensión)", l.afp, true); row("SFS (seguro de salud)", l.sfs, true); row("ISR", l.isr, true); row("Avances", l.advances, true)
                row("Otro descuento" + if (l.deductionNote.isNotBlank()) " · ${l.deductionNote}" else "", l.deductions, true)
                row("Total de descuentos", l.gross - l.net, neg = true, bold = true)
                y += 6f
                p.rect(48f, y - 4f, w - 96f, 26f, 0xFFE6F3EE, 6f)
                p.text(60f, y + 13f, "NETO A PAGAR", 11f, bold = true); p.text(w - 60f, y + 13f, Money.format(l.net, sym), 12f, bold = true, align = PdfCanvas.TextAlign.Right)
                y += 90f
                p.line(48f, y, 250f, y, 0xFF1B2421); p.line(w - 250f, y, w - 48f, y, 0xFF1B2421); y += 14f
                p.text(48f, y, "Recibí conforme: ${l.name}", 9.5f); p.text(w - 250f, y, "Entregado por", 9.5f)
            }
        }
        f
    }
}

// ---------- Ajustes de la nómina (tasas) ----------

@Composable
private fun PayrollRatesCard() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val saved = PayrollRates.parse(app.settings.payrollRates)
    var open by remember { mutableStateOf(false) }
    var v by remember(app.settings.payrollRates) { mutableStateOf(saved) }
    AppCard {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ajustes de la nómina", fontWeight = FontWeight.Bold)
                Text("AFP ${saved.afpEmp} % · SFS ${saved.sfsEmp} % · ISR exento hasta RD$ ${"%,d".format(saved.isr1)} al año. Verifíquelos con su contador o en la TSS y la DGII.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Text(if (open) "Cerrar" else "Cambiar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        if (open) {
            Spacer(Modifier.height(8.dp))
            @Composable fun num(label: String, value: Double, set: (Double) -> Unit, md: Modifier) {
                var t by remember(value) { mutableStateOf(value.toString().removeSuffix(".0")) }
                TextInput(t, { x -> t = x.filter { c -> c.isDigit() || c == '.' }.take(8); t.toDoubleOrNull()?.let(set) }, label, md, keyboard = KeyboardType.Decimal)
            }
            @Composable fun whole(label: String, value: Long, set: (Long) -> Unit, md: Modifier) {
                var t by remember(value) { mutableStateOf(if (value == 0L) "" else value.toString()) }
                TextInput(t, { x -> t = x.filter(Char::isDigit).take(9); set(t.toLongOrNull() ?: 0) }, label, md, keyboard = KeyboardType.Number)
            }
            Text("TSS (%)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                num("AFP empleado", v.afpEmp, { v = v.copy(afpEmp = it) }, Modifier.weight(1f)); num("AFP patrono", v.afpPat, { v = v.copy(afpPat = it) }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                num("SFS empleado", v.sfsEmp, { v = v.copy(sfsEmp = it) }, Modifier.weight(1f)); num("SFS patrono", v.sfsPat, { v = v.copy(sfsPat = it) }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                num("Riesgos laborales", v.srl, { v = v.copy(srl = it) }, Modifier.weight(1f)); num("INFOTEP", v.infotep, { v = v.copy(infotep = it) }, Modifier.weight(1f))
            }
            Text("Topes de cotización", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
            whole("Salario mínimo cotizable (RD$ al mes, vacío = sin topes)", v.minCotizable, { v = v.copy(minCotizable = it) }, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                whole("AFP (salarios)", v.capAfp.toLong(), { v = v.copy(capAfp = it.toInt()) }, Modifier.weight(1f))
                whole("SFS (salarios)", v.capSfs.toLong(), { v = v.copy(capSfs = it.toInt()) }, Modifier.weight(1f))
                whole("Riesgos (salarios)", v.capSrl.toLong(), { v = v.copy(capSrl = it.toInt()) }, Modifier.weight(1f))
            }
            Text("ISR · escala anual (RD$)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                whole("Exento hasta", v.isr1, { v = v.copy(isr1 = it) }, Modifier.weight(1f))
                whole("15 % hasta", v.isr2, { v = v.copy(isr2 = it) }, Modifier.weight(1f))
                whole("20 % hasta", v.isr3, { v = v.copy(isr3 = it) }, Modifier.weight(1f))
            }
            num("Recargo de horas extra (%)", v.overtime, { v = v.copy(overtime = it) }, Modifier.fillMaxWidth())
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { runCatching { app.repo.updateSettings { it.copy(payrollRates = v.encode()) } }.onSuccess { app.toast("Tasas guardadas") } } },
                    enabled = v != saved && v.isr1 < v.isr2 && v.isr2 < v.isr3, shape = RoundedCornerShape(12.dp)) { Text("Guardar tasas") }
                TextButton(onClick = { v = PayrollRates() }) { Text("Volver a las de siempre") }
            }
        }
    }
}

// ---------- Avances y préstamos ----------

@Composable
fun AdvancesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val list by remember { app.repo.advancesFlow }.collectAsState(emptyList())
    val cash by app.repo.openCash.collectAsState()
    val people = users.filter { it.active == 1L && it.role != com.vitrinapos.data.Roles.ADMIN || it.salary > 0 }
    var who by remember { mutableStateOf(people.firstOrNull()?.id) }
    var amount by remember { mutableStateOf<Long?>(null) }
    var cuotas by remember { mutableStateOf("1") }
    var note by remember { mutableStateOf("") }
    var choice by rememberPayChoice(preferCash = true)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Avances y préstamos", subtitle = "Se descuentan solos en la nómina", onBack = { app.back() })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val open = list.filter { it.amount > it.paidBack }
                AppCard {
                    if (open.isEmpty()) Text("Nadie debe avances.", color = AppTheme.extra.muted)
                    open.forEachIndexed { i, a ->
                        if (i > 0) Divider()
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.userName, fontWeight = FontWeight.SemiBold)
                                Text("${Time.shortDate(a.createdAt)} · ${Money.format(a.amount, sym)} en ${a.installments} cuota${if (a.installments > 1) "s" else ""}" + if (a.note.isNotBlank()) " · ${a.note}" else "", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            Text("Debe ${Money.format(a.amount - a.paidBack, sym)}", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (app.can(Permission.USERS)) AppCard {
                    Text("Nuevo avance", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        people.forEach { u -> Chip(u.name, who == u.id) { who = u.id } }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MoneyInput(amount, { amount = it }, "Monto", Modifier.weight(1f))
                        TextInput(cuotas, { cuotas = it.filter(Char::isDigit).take(2) }, "En cuántas quincenas", Modifier.weight(1f), keyboard = KeyboardType.Number)
                    }
                    TextInput(note, { note = it.take(80) }, "Nota (opcional)")
                    PayFromPicker(amount ?: 0, choice, { choice = it }, title = "¿De dónde sale?", otherLabel = "Por fuera (no sale de Vitrina)")
                    Button(onClick = {
                        val id = who ?: return@Button
                        scope.launch {
                            runCatching { app.repo.giveAdvance(id, amount ?: 0, cuotas.toIntOrNull() ?: 1, note, choice.fromCash && cash != null, choice.bank) }
                                .onSuccess { app.toast("Avance guardado"); amount = null; note = "" }.onFailure { app.toast(it.message ?: "No se pudo") }
                        }
                    }, enabled = who != null && (amount ?: 0) > 0 && (cuotas.toIntOrNull() ?: 0) > 0 && (!choice.fromCash || cash != null), modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Dar avance") }
                    Text("Cada quincena se descuenta la cuota sola en la nómina y sale en el volante.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

// ---------- Vacaciones ----------

@Composable
fun VacationsScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val list by remember { app.repo.vacationsFlow }.collectAsState(emptyList())
    val now = Time.now()
    val people = users.filter { it.active == 1L && (it.role != com.vitrinapos.data.Roles.ADMIN || it.salary > 0) }
    var who by remember { mutableStateOf(people.firstOrNull()?.id) }
    var fromT by remember { mutableStateOf("") }
    var toT by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Vacaciones", subtitle = "14 días al cumplir un año · 18 a partir de 5 años", onBack = { app.back() })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppCard {
                    people.forEachIndexed { i, u ->
                        if (i > 0) Divider()
                        val due = Payroll.vacationDays(u.hiredAt, now)
                        val since = if (u.hiredAt > 0) Time.startOfDay(Payroll.lastAnniversary(u.hiredAt, now)) else 0L
                        val taken = list.filter { it.userId == u.id && Time.startOfDay(LocalDate.parse(it.fromDay)) >= since }.sumOf { it.days }.toInt()
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            UserAvatar(u.name, u.photo, 36.dp); Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(u.name, fontWeight = FontWeight.SemiBold)
                                Text(when {
                                    u.hiredAt <= 0 -> "Falta la fecha de entrada (en su ficha)"
                                    due == 0 -> "Entró el ${Time.date(u.hiredAt)} · todavía no le tocan"
                                    else -> "${Payroll.yearsWorked(u.hiredAt, now)} año${if (Payroll.yearsWorked(u.hiredAt, now) > 1) "s" else ""} · le tocan $due días · tomó $taken"
                                }, fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            if (due > 0) Text("Le quedan ${(due - taken).coerceAtLeast(0)}", fontWeight = FontWeight.Bold)
                            else if (u.hiredAt > 0) Text("En " + monthsShort[Time.local(u.hiredAt).date.monthNumber - 1] + " " + (Time.local(u.hiredAt).date.year + 1), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                    }
                }
                if (app.can(Permission.USERS)) AppCard {
                    Text("Registrar vacaciones", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        people.forEach { u -> Chip(u.name, who == u.id) { who = u.id } }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(fromT, { fromT = it.filter { c -> c.isDigit() || c == '/' }.take(10) }, "Desde", Modifier.weight(1f), placeholder = "dd/mm/aaaa")
                        TextInput(toT, { toT = it.filter { c -> c.isDigit() || c == '/' }.take(10) }, "Hasta", Modifier.weight(1f), placeholder = "dd/mm/aaaa")
                    }
                    val a = Payroll.parseDay(fromT); val b = Payroll.parseDay(toT)
                    val u = people.firstOrNull { it.id == who }
                    val days = if (a != null && b != null && b >= a && u != null) Payroll.workDays(a, b, WorkSchedule.parse(u.schedule)) else 0
                    Button(onClick = {
                        val id = who ?: return@Button
                        scope.launch { runCatching { app.repo.saveVacation(id, a!!, b!!, days, "") }.onSuccess { app.toast("Vacaciones guardadas"); fromT = ""; toT = "" }.onFailure { app.toast(it.message ?: "No se pudo") } }
                    }, enabled = days > 0, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp), shape = RoundedCornerShape(12.dp)) {
                        Text(if (days > 0) "Guardar · $days día${if (days > 1) "s" else ""} laborable${if (days > 1) "s" else ""}" else "Guardar")
                    }
                    Text("En la asistencia esos días salen como \"Vacaciones\", no como falta.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
                }
                if (list.isNotEmpty()) AppCard {
                    Text("Vacaciones registradas", fontWeight = FontWeight.Bold)
                    val names = users.associate { it.id to it.name }
                    list.take(30).forEachIndexed { i, v ->
                        if (i > 0) Divider()
                        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(names[v.userId] ?: "—", fontWeight = FontWeight.SemiBold)
                                Text("${Time.date(Time.startOfDay(LocalDate.parse(v.fromDay)))} al ${Time.date(Time.startOfDay(LocalDate.parse(v.toDay)))} · ${v.days} días", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            if (app.can(Permission.USERS)) TextButton(onClick = { scope.launch { runCatching { app.repo.voidVacation(v.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } }) { Text("Quitar", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
}
