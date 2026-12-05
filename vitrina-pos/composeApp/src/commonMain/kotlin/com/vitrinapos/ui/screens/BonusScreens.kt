package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Regalía pascual =================

private fun months(m: Double) = if (m == Math.floor(m)) m.toLong().toString() else m.toString()

@Composable
private fun BonusChip(text: String, ok: Boolean) {
    val fg = if (ok) AppTheme.extra.ok else AppTheme.extra.muted
    Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (ok) fg.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
fun BonusTab(wide: Boolean) {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    val year = Time.local(Time.now()).date.year
    val users by app.repo.users.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    val rows by produceState<List<Bonus.Row>?>(null, users, refresh, s.minWage, s.bonusCommissions) { value = app.repo.bonuses(year) }
    var open by remember { mutableStateOf<Bonus.Row?>(null) }
    LaunchedOnce { EmployeesPreview.bonusOpen?.let { id -> rows?.firstOrNull { it.userId == id }?.let { open = it } } }
    val left = Bonus.daysLeft(Time.now())
    fun f(c: Long) = Money.format(c, sym)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.then(if (wide) Modifier else Modifier.widthIn(max = 720.dp)).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppCard(color = AppTheme.extra.warn.copy(alpha = 0.12f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🎄", fontSize = 26.sp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Regalía pascual $year · se paga a más tardar el 20 de diciembre", fontWeight = FontWeight.Bold)
                        Text(
                            (when { left > 1 -> "Faltan $left días. "; left == 1 -> "Falta 1 día. "; left == 0 -> "Es hoy. "; else -> "La fecha ya pasó. " }) +
                                "Es la doceava parte de lo que ganó de salario en el año. No lleva descuentos de AFP, SFS ni ISR.",
                            fontSize = 13.sp, color = AppTheme.extra.muted,
                        )
                    }
                }
            }
            val list = rows
            AppCard {
                when {
                    list == null -> Text("Calculando…", color = AppTheme.extra.muted)
                    list.isEmpty() -> Text("No hay empleados. Créelos en Usuarios y ponga su salario en su ficha.", color = AppTheme.extra.muted)
                    wide -> {
                        val cols = listOf("Empleado" to 2f, "Entró" to 1.2f, "Salario mensual" to 1.3f, "Meses en $year" to 1f, "Salario del año" to 1.4f, "Regalía" to 1.3f, "" to 1.2f)
                        Row(Modifier.padding(vertical = 6.dp)) { cols.forEachIndexed { i, (h, w) -> Text(h, Modifier.weight(w), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (i < 2) TextAlign.Start else TextAlign.End) } }
                        Divider()
                        list.forEachIndexed { i, r ->
                            if (i > 0) Divider()
                            Row(Modifier.fillMaxWidth().clickable { if (r.missingSalary) app.open(Screen.UserDetail(r.userId)) else open = r }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(2f)) { Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1); Text(r.job + if (r.salary <= 0) " · sin salario fijo" else "", fontSize = 12.sp, color = AppTheme.extra.muted) }
                                Text(if (r.hiredAt > 0) Time.shortDate(r.hiredAt) + " " + Time.local(r.hiredAt).year else "—", Modifier.weight(1.2f))
                                Text(if (r.salary > 0) f(r.salary) else "—", Modifier.weight(1.3f), textAlign = TextAlign.End, color = if (r.salary > 0) Color.Unspecified else MaterialTheme.colorScheme.error)
                                Text(months(r.months), Modifier.weight(1f), textAlign = TextAlign.End)
                                Text(if (r.missingSalary) "Falta el salario" else f(r.yearSalary), Modifier.weight(1.4f), textAlign = TextAlign.End, color = if (r.missingSalary) MaterialTheme.colorScheme.error else Color.Unspecified)
                                Text(if (r.paidAt != null) f(r.paidAmount) else if (r.missingSalary) "—" else f(r.amount), Modifier.weight(1.3f), textAlign = TextAlign.End, fontWeight = FontWeight.Bold)
                                Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) {
                                    when {
                                        r.paidAt != null -> BonusChip("Pagada ${Time.shortDate(r.paidAt!!)}", true)
                                        r.missingSalary -> Text("Ponerlo", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                        else -> BonusChip("Por pagar", false)
                                    }
                                }
                            }
                        }
                    }
                    else -> list.forEachIndexed { i, r ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().clickable { if (r.missingSalary) app.open(Screen.UserDetail(r.userId)) else open = r }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.name, fontWeight = FontWeight.SemiBold)
                                Text(if (r.missingSalary) "Falta el salario fijo · tócalo para ponerlo" else "${f(r.salary)} × ${months(r.months)} meses = ${f(r.yearSalary)}",
                                    fontSize = 12.sp, color = if (r.missingSalary) MaterialTheme.colorScheme.error else AppTheme.extra.muted)
                                Spacer(Modifier.height(3.dp))
                                if (r.paidAt != null) BonusChip("Pagada ${Time.shortDate(r.paidAt!!)}", true) else if (!r.missingSalary) BonusChip("Por pagar", false)
                            }
                            if (!r.missingSalary) Text(f(if (r.paidAt != null) r.paidAmount else r.amount), fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (!list.isNullOrEmpty()) {
                    Divider()
                    val total = list.sumOf { if (it.paidAt != null) it.paidAmount else it.amount }
                    val paid = list.sumOf { if (it.paidAt != null) it.paidAmount else 0 }
                    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Total · pagado ${f(paid)} · falta ${f(total - paid)}", Modifier.weight(1f), color = AppTheme.extra.muted, fontSize = 13.sp)
                        Text(f(total), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    ResponsiveRow(wide) { bm1, bm2 ->
                        Button(onClick = {
                            val head = listOf("Empleado", "Puesto", "Entró", "Salario mensual", "Meses", "Salario del año", "Comisiones", "Regalía", "Pagada")
                            val data = list.map { r -> listOf(r.name, r.job, if (r.hiredAt > 0) Time.date(r.hiredAt) else "", Money.plain(r.salary), months(r.months), Money.plain(r.yearSalary),
                                Money.plain(r.commissions), Money.plain(if (r.paidAt != null) r.paidAmount else r.amount), r.paidAt?.let { Time.date(it) } ?: "") }
                            files.saveAs("Regalía pascual $year.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                { it.write(Sheets.writeXlsx(listOf("Regalía $year" to listOf(head) + data))) }) { ok -> if (ok) app.toast("Regalía exportada") }
                        }, bm1.height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("Exportar (Excel)") }
                        OutlinedButton(onClick = {
                            scope.launch { runCatching { app.openPdf(app.bonusReceiptsPdf(list.filter { !it.missingSalary }, year), "Recibos regalía $year") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                        }, bm2.height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("Recibos de todos (PDF)") }
                    }
                    Text("\"Meses en $year\" cuenta desde que entró (en su ficha). Si el salario cambió en el año, toque al empleado y corrija el salario del año. " +
                        "Al pagarla queda como gasto de \"Nómina y comisiones\" en Contabilidad.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
                }
            }
            BonusSettings()
        }
    }
    open?.let { r -> BonusDialog(r, year) { open = null; EmployeesPreview.bonusOpen = null; refresh++ } }
}

/** Dos botones uno al lado del otro en la computadora, uno debajo del otro en el celular. */
@Composable
private fun ResponsiveRow(wide: Boolean, content: @Composable (Modifier, Modifier) -> Unit) {
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { content(Modifier.weight(1f), Modifier.weight(1f)) }
    else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content(Modifier.fillMaxWidth(), Modifier.fillMaxWidth()) }
}

@Composable
private fun LaunchedOnce(block: () -> Unit) { androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(300); block() } }

@Composable
private fun BonusSettings() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    var wage by remember { mutableStateOf<Long?>(s.minWage.takeIf { it > 0 }) }
    fun save(change: (com.vitrinapos.data.AppSettings) -> com.vitrinapos.data.AppSettings) = scope.launch { runCatching { app.repo.updateSettings(change) }.onFailure { app.toast(it.message ?: "No se pudo") } }
    AppCard {
        Text("Ajustes de la regalía", fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyInput(wage, { wage = it }, "Salario mínimo que le aplica a tu negocio", Modifier.weight(1f))
            if ((wage ?: 0) != s.minWage) Button(onClick = { save { it.copy(minWage = wage ?: 0) } }, shape = RoundedCornerShape(12.dp)) { Text("Guardar") }
        }
        Text(
            "Para el tope: la regalía no puede pasar de 5 salarios mínimos" + (if (s.minWage > 0) " (aquí ${Money.format(s.minWage * 5, s.currencySymbol)})" else "") +
                ". Pregúntele a su contador cuál le toca según el tamaño del negocio. Vacío = sin tope.",
            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp),
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Incluir las comisiones en el cálculo"); Text("Algunas empresas las cuentan. Consúltelo con su contador.", fontSize = 12.sp, color = AppTheme.extra.muted) }
            Switch(s.bonusCommissions, { v -> save { it.copy(bonusCommissions = v) } })
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Recordarme desde el 10 de diciembre"); Text("Un aviso en Inicio si falta alguien por pagar", fontSize = 12.sp, color = AppTheme.extra.muted) }
            Switch(s.bonusReminder, { v -> save { it.copy(bonusReminder = v) } })
        }
    }
}

@Composable
private fun BonusDialog(r: Bonus.Row, year: Int, onDone: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val cash by app.repo.openCash.collectAsState()
    var yearSalary by remember { mutableStateOf<Long?>(r.yearSalary) }
    var fromCash by remember { mutableStateOf(cash != null) }
    var busy by remember { mutableStateOf(false) }
    val (amount, capped) = Bonus.amount(yearSalary ?: 0, r.commissions, s.minWage)
    fun f(c: Long) = Money.format(c, sym)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Regalía de ${r.name.substringBefore(' ')}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)) {
                    Text(if (r.hiredAt > 0) "Entró el ${Time.date(r.hiredAt)} → ${months(r.months)} meses trabajados en $year" else "Sin fecha de entrada: se cuentan los 12 meses", fontSize = 13.sp)
                    Text("${f(r.salary)} × ${months(r.months)} = ${f(r.yearSalary)} de salario en el año", fontSize = 13.sp)
                    if (r.commissions > 0) Text("+ comisiones del año: ${f(r.commissions)}", fontSize = 13.sp)
                    Text("${f((yearSalary ?: 0) + r.commissions)} ÷ 12 = ${f(amount)}" + if (capped) " (tope de 5 salarios mínimos)" else "", fontWeight = FontWeight.Bold)
                }
                if (r.paidAt == null) {
                    MoneyInput(yearSalary, { yearSalary = it }, "Salario del año (si cambió, corríjalo)")
                    if (cash != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sacar ${f(amount)} de la caja", Modifier.weight(1f)); Switch(fromCash, { fromCash = it })
                    }
                    Text("Sin descuentos: la regalía no paga AFP, SFS ni ISR.", fontSize = 12.sp, color = AppTheme.extra.muted)
                } else Text("Pagada el ${Time.date(r.paidAt!!)}: ${f(r.paidAmount)}.", color = AppTheme.extra.ok)
                TextButton(onClick = {
                    val row = if (r.paidAt == null) r.copy(yearSalary = yearSalary ?: 0, amount = amount) else r.copy(amount = r.paidAmount)
                    scope.launch { runCatching { app.openPdf(app.bonusReceiptsPdf(listOf(row), year), "Recibo regalía ${r.name}") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }) { Text("🧾 Recibo para firmar") }
            }
        },
        confirmButton = {
            if (r.paidAt == null && app.can(Permission.USERS)) Button(onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching {
                        if (fromCash && cash != null && amount > 0) app.repo.cashMove(CashMoveType.OUT, amount, "Regalía pascual $year · ${r.name}")
                        app.repo.payBonus(r, year, amount)
                    }.onSuccess { app.toast("Regalía de ${r.name} pagada"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                    busy = false
                }
            }, enabled = amount > 0 && !busy, shape = RoundedCornerShape(12.dp)) { Text("Marcar como pagada") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cerrar") } },
    )
}

/** Recibos de regalía para firmar (A4, uno por página). */
suspend fun AppState.bonusReceiptsPdf(rows: List<Bonus.Row>, year: Int): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    val profiles = repo.users.value.associateBy { it.id }
    return withContext(platform.io) {
        val f = java.io.File(repo.docsDir, if (rows.size == 1) "Recibo regalía ${rows[0].name}.pdf" else "Recibos regalía $year.pdf")
        platform.writePdf(f) { p ->
            rows.forEachIndexed { i, r ->
                if (i > 0) p.newPage()
                val w = p.pageWidth
                var y = 70f
                p.text(48f, y, s.businessName, 16f, bold = true); y += 16f
                if (s.taxId.isNotBlank()) { p.text(48f, y, "RNC ${s.taxId}", 9.5f, color = 0xFF55605C); y += 14f }
                y += 18f
                p.text(48f, y, "Recibo de pago · Regalía pascual (salario de Navidad) $year", 13.5f, bold = true); y += 17f
                p.text(48f, y, if (r.paidAt != null) "Pagado el ${Time.longDate(r.paidAt!!)}" else "Fecha: ${Time.longDate(Time.now())}", 10f, color = 0xFF55605C); y += 28f
                val u = profiles[r.userId]
                p.text(48f, y, "Empleado: ${r.name} · ${r.job}", 11f, bold = true); y += 15f
                p.text(48f, y, listOfNotNull(u?.cedula?.takeIf { it.isNotBlank() }?.let { "Cédula: $it" }, if (r.hiredAt > 0) "Entró: ${Time.date(r.hiredAt)}" else null).joinToString(" · "), 10f); y += 26f
                fun row(a: String, b: Long, bold: Boolean = false) {
                    p.text(48f, y, a, 10.5f, bold = bold); p.text(w - 48f, y, Money.format(b, sym), 10.5f, bold = bold, align = PdfCanvas.TextAlign.Right); y += 8f
                    p.line(48f, y, w - 48f, y, if (bold) 0xFF1B2421 else 0xFFCCD3D0, if (bold) 1.4f else 0.6f); y += 14f
                }
                row("Salario del año $year (${months(r.months)} meses)", r.yearSalary)
                if (r.commissions > 0) row("Comisiones del año", r.commissions)
                row("Doceava parte (÷ 12)" + if (r.capped) " · con el tope de 5 salarios mínimos" else "", r.amount)
                row("Descuentos (no aplican: art. 222 del Código de Trabajo)", 0)
                row("Total recibido", if (r.paidAt != null) r.paidAmount else r.amount, bold = true)
                y += 70f
                p.line(48f, y, 250f, y, 0xFF1B2421); p.line(w - 250f, y, w - 48f, y, 0xFF1B2421); y += 14f
                p.text(48f, y, "Recibí conforme: ${r.name}", 9.5f); p.text(w - 250f, y, "Entregado por", 9.5f)
            }
        }
        f
    }
}

/** Aviso en Inicio del 10 al 20 de diciembre si falta alguien por cobrar su regalía. */
@Composable
fun BonusReminderCard() {
    val app = LocalAppState.current
    val s = app.settings
    val d = Time.local(Time.now()).date
    if (!s.bonusReminder || d.monthNumber != 12 || d.dayOfMonth < 10 || d.dayOfMonth > Bonus.DEADLINE_DAY || !app.can(Permission.USERS)) return
    val users by app.repo.users.collectAsState()
    val pending by produceState(0, users) { value = app.repo.bonuses(d.year).count { it.paidAt == null && !it.missingSalary && it.amount > 0 } }
    if (pending == 0) return
    val left = Bonus.daysLeft(Time.now())
    AppCard(Modifier.clickable { EmployeesPreview.tab = 2; app.open(Screen.Employees) }, color = AppTheme.extra.warn.copy(alpha = 0.12f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🎄", fontSize = 24.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Regalía pascual: falta${if (pending > 1) "n" else ""} $pending por pagar", fontWeight = FontWeight.Bold)
                Text(if (left > 0) "Vence el 20 de diciembre (en $left día${if (left > 1) "s" else ""})" else "Vence hoy", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            Text("Ver", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}
