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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Accounting
import com.vitrinapos.data.Money
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.accountantSheets
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.holdings
import com.vitrinapos.data.journal
import com.vitrinapos.data.classifiedExpenses
import com.vitrinapos.data.setExpenseCategory
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Contabilidad ligera =================

object AccountingPreview { var tab = 0; var month: Pair<Int, Int>? = null }

private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** Elegir categoría con un toque (la marcada en verde). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryChips(cats: List<String>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cats.forEach { c ->
            val on = c == selected
            Box(
                Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(99.dp))
                    .clickable { onSelect(if (on) "" else c) }.padding(horizontal = 11.dp, vertical = 5.dp),
            ) { Text(c, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
        }
    }
}

@Composable
private fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(99.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) { Text(text, fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
}

@Composable
fun AccountingScreen() {
    val app = LocalAppState.current
    var tab by remember { mutableIntStateOf(AccountingPreview.tab) }
    val now = Time.local(Time.now()).date
    var ym by remember { mutableStateOf(AccountingPreview.month ?: (now.year to now.monthNumber)) }
    var refresh by remember { mutableIntStateOf(0) }
    val (y, m) = ym
    val month by produceState<Accounting.Month?>(null, ym, refresh) { value = app.repo.accountingMonth(y, m) }
    val prev by produceState<Accounting.Month?>(null, ym) {
        val (py, pm) = if (m == 1) (y - 1) to 12 else y to (m - 1)
        value = app.repo.accountingMonth(py, pm)
    }
    fun shift(d: Int) { val t = y * 12 + (m - 1) + d; ym = (t / 12) to (t % 12 + 1) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Contabilidad", subtitle = "Cómo va el negocio y lo del contador", onBack = { app.back() })
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Resumen", "Gastos", "Contador").forEachIndexed { i, t -> Pill(t, i == tab) { tab = i } }
            Spacer(Modifier.weight(1f))
        }
        Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { shift(-1) }) { Text("‹ Anterior") }
            Text(Accounting.monthName(y, m), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
            TextButton(onClick = { shift(1) }, enabled = y * 12 + m < now.year * 12 + now.monthNumber) { Text("Siguiente ›") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            when (tab) {
                0 -> SummaryTab(month, prev, wide) { tab = 1 }
                1 -> ExpensesTab(month, wide) { refresh++ }
                else -> AccountantTab(y, m, wide)
            }
        }
    }
}

@Composable
private fun Scroll(wide: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.then(if (wide) Modifier else Modifier.widthIn(max = 720.dp)).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

private fun change(now: Long, before: Long?): Pair<String, Boolean>? {
    if (before == null || before == 0L) return null
    val pct = Math.round((now - before) * 100.0 / kotlin.math.abs(before))
    return "${if (pct >= 0) "▲" else "▼"} ${kotlin.math.abs(pct)} % vs el mes anterior" to (pct >= 0)
}

@Composable
private fun Kpi(label: String, value: String, sub: String?, good: Boolean?, highlight: Boolean = false, modifier: Modifier, negative: Boolean = false) {
    AppCard(modifier, color = if (highlight && negative) MaterialTheme.colorScheme.errorContainer else if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
        // Los montos grandes se achican en el celular en vez de cortarse.
        BoxWithConstraints { Text(value, fontWeight = FontWeight.Bold, maxLines = 1,
            fontSize = (maxWidth.value / (value.length * 0.8f)).coerceIn(12f, 20f).sp,
            color = if (negative) MaterialTheme.colorScheme.error else if (highlight) MaterialTheme.colorScheme.primary else Color.Unspecified) }
        if (sub != null) Text(sub, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            color = when (good) { true -> AppTheme.extra.ok; false -> MaterialTheme.colorScheme.error; null -> AppTheme.extra.muted })
    }
}

@Composable
private fun Line(a: String, b: String, bold: Boolean = false, muted: Boolean = false, indent: Boolean = false, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp).padding(start = if (indent) 16.dp else 0.dp)) {
        Text(a, Modifier.weight(1f), fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, color = if (muted) AppTheme.extra.muted else color, fontSize = if (muted) 13.sp else 14.sp)
        Text(b, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, color = if (muted) AppTheme.extra.muted else color, fontSize = if (muted) 13.sp else 14.sp)
    }
}

@Composable
private fun SummaryTab(m: Accounting.Month?, prev: Accounting.Month?, wide: Boolean, toExpenses: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    fun f(c: Long) = Money.format(c, sym)
    val h by produceState<Accounting.Holdings?>(null) { value = app.repo.holdings() }
    if (m == null) { Scroll(wide) { Text("Calculando…", color = AppTheme.extra.muted) }; return }
    Scroll(wide) {
        val k = listOf<@Composable (Modifier) -> Unit>(
            { md -> change(m.sales, prev?.sales).let { Kpi("Ventas (sin ITBIS)", f(m.sales), it?.first, it?.second, modifier = md) } },
            { md -> Kpi("Ganancia bruta", f(m.gross), "${String.format("%.0f", m.margin)} % de margen", null, modifier = md) },
            { md -> change(m.totalExpenses, prev?.totalExpenses).let { Kpi("Gastos del mes", f(m.totalExpenses), it?.first, it?.second?.not(), modifier = md) } },
            { md -> change(m.profit, prev?.profit).let { Kpi(if (m.profit < 0) "Pérdida del mes" else "Ganancia del mes", f(m.profit), it?.first, it?.second, highlight = true, modifier = md, negative = m.profit < 0) } },
        )
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { k.forEach { it(Modifier.weight(1f)) } }
        else { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { k[0](Modifier.weight(1f)); k[1](Modifier.weight(1f)) }; Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { k[2](Modifier.weight(1f)); k[3](Modifier.weight(1f)) } }

        val results: @Composable (Modifier) -> Unit = { md ->
            AppCard(md) {
                Text("Estado de resultados (sencillo)", fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
                Line("Ventas", f(m.sales)); Divider()
                Line("− Costo de lo vendido", f(m.cost)); Divider()
                Line("= Ganancia bruta", f(m.gross), bold = true); Divider()
                Line("− Gastos", f(m.totalExpenses)); Divider()
                m.byCategory().forEach { (c, a) ->
                    if (c.isBlank()) Row(Modifier.fillMaxWidth().clickable(onClick = toExpenses).padding(vertical = 7.dp).padding(start = 16.dp)) {
                        Text("Sin clasificar · ${m.unclassified.size} gasto${if (m.unclassified.size > 1) "s" else ""}", Modifier.weight(1f), color = MaterialTheme.colorScheme.error, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(f(a), color = AppTheme.extra.muted, fontSize = 13.sp)
                    } else Line(c, f(a), muted = true, indent = true)
                    Divider()
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.onSurface))
                Line(if (m.profit < 0) "= Pérdida del mes" else "= Ganancia del mes", f(m.profit), bold = true, color = if (m.profit < 0) MaterialTheme.colorScheme.error else Color.Unspecified)
                Text("El costo sale del costo de cada producto al venderlo. Las compras de mercancía no son gasto: entran al inventario.",
                    fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
            }
        }
        val side: @Composable (Modifier) -> Unit = { md ->
            Column(md, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppCard {
                    Text("ITBIS de ${Accounting.monthName(m.year, m.month).substringBefore(' ').lowercase()}", fontWeight = FontWeight.Bold)
                    Line("Cobrado en ventas", f(m.itbisSales)); Divider()
                    Line("Pagado en compras y gastos (606)", f(m.itbisPurchases)); Divider()
                    if (m.itbisToPay >= 0) Line("A pagar (estimado) · IT-1, vence el 20", f(m.itbisToPay), bold = true)
                    else Line("Saldo a favor (estimado) · pasa al mes siguiente", f(-m.itbisToPay), bold = true, color = AppTheme.extra.ok)
                    TextButton(onClick = { app.open(com.vitrinapos.Screen.DgiiReports) }) { Text("Ver Reportes DGII →") }
                }
                AppCard {
                    Text("Lo que tienes hoy", fontWeight = FontWeight.Bold)
                    val x = h
                    if (x == null) Text("Calculando…", color = AppTheme.extra.muted) else {
                        Line("Efectivo en caja", f(x.cash)); Divider()
                        Line("Inventario (al costo)", f(x.inventory)); Divider()
                        Line("Te deben (por cobrar)", f(x.receivable)); Divider()
                        Line("Debes (por pagar)", f(x.payable), color = if (x.payable > 0) MaterialTheme.colorScheme.error else Color.Unspecified)
                    }
                }
            }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { results(Modifier.weight(1.3f)); side(Modifier.weight(1f)) }
        else { results(Modifier); side(Modifier) }
    }
}

@Composable
private fun ExpensesTab(m: Accounting.Month?, wide: Boolean, onChanged: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val cats = Accounting.categories(app.settings)
    val known by produceState(emptyList<Pair<String, String>>(), m) { value = app.repo.classifiedExpenses() }
    if (m == null) { Scroll(wide) { Text("Calculando…", color = AppTheme.extra.muted) }; return }
    Scroll(wide) {
        Text("${m.expenses.size} gastos · ${Money.format(m.totalExpenses, sym)}" + if (m.unclassified.isNotEmpty()) " · ${m.unclassified.size} sin clasificar" else "",
            fontWeight = FontWeight.Bold)
        if (m.expenses.isEmpty()) Text("No hay gastos en este mes. Los gastos salen de la caja (Caja → Gasto) y de las cuentas por pagar que no son compras de mercancía.",
            fontSize = 13.sp, color = AppTheme.extra.muted)
        val list = m.expenses.sortedWith(compareBy({ it.category.isNotBlank() }, { -it.date }))
        val cols = if (wide) 2 else 1
        list.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { e ->
                    val missing = e.category.isBlank()
                    val tip = if (missing) Accounting.suggest(e.text, known, cats) else null
                    AppCard(Modifier.weight(1f).then(if (missing) Modifier.border(1.5.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f), RoundedCornerShape(16.dp)) else Modifier)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(e.text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${e.detail} · ${Time.shortDate(e.date)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            Text(Money.format(e.amount, sym), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (e.source == Accounting.COMMISSION) Text("Nómina y comisiones (de Empleados)", fontSize = 12.sp, color = AppTheme.extra.muted)
                        else CategoryChips(cats, e.category) { c ->
                            scope.launch { runCatching { app.repo.setExpenseCategory(e, c) }.onSuccess { onChanged() }.onFailure { app.toast(it.message ?: "No se pudo") } }
                        }
                        if (tip != null) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Sin clasificar · Vitrina sugiere: $tip", fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                            TextButton(onClick = { scope.launch { runCatching { app.repo.setExpenseCategory(e, tip) }.onSuccess { onChanged() } } }) { Text("Usar") }
                        } else if (missing) Text("Sin clasificar", fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                if (row.size < cols) Spacer(Modifier.weight(1f))
            }
        }
        Text("Las categorías se cambian en Para el contador → Categorías. Vitrina aprende: la próxima vez que escribas lo mismo, la sugiere sola.",
            fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

@Composable
private fun AccountantTab(y: Int, m: Int, wide: Boolean) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    val options = listOf(
        "resumen" to "Resumen y estado de resultados", "ventas" to "Ventas del mes (como el 607)", "gastos" to "Compras y gastos (606)",
        "diario" to "Libro diario (asientos)", "cuentas" to "Cuentas por cobrar y por pagar", "caja" to "Caja: movimientos del mes", "inventario" to "Inventario valorado",
    )
    var picked by remember { mutableStateOf(options.map { it.first }.toSet() - "inventario") }
    var email by remember { mutableStateOf(s.accountantEmail) }
    var cats by remember { mutableStateOf(s.expenseCats.replace(";", ", ")) }
    var busy by remember { mutableStateOf(false) }
    val name = "Contabilidad ${Accounting.monthName(y, m)} · ${s.businessName}".replace('/', '-')
    suspend fun bytes(): ByteArray = Sheets.writeXlsx(app.repo.accountantSheets(y, m, picked))
    Scroll(wide) {
        val left: @Composable (Modifier) -> Unit = { md ->
            AppCard(md) {
                Text("Para el contador · ${Accounting.monthName(y, m)}", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                options.forEachIndexed { i, (k, label) ->
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().clickable { picked = if (k in picked) picked - k else picked + k }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(k in picked, { picked = if (it) picked + k else picked - k }); Text(label)
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextInput(email, { email = it.trim().take(80) }, "Correo del contador", keyboard = KeyboardType.Email, placeholder = "contador@correo.com")
                Spacer(Modifier.height(10.dp))
                Button(onClick = {
                    if (busy) return@Button
                    busy = true
                    scope.launch {
                        runCatching { val b = bytes(); files.saveAs("$name.xlsx", XLSX, { it.write(b) }) { ok -> if (ok) app.toast("Excel guardado") } }
                            .onFailure { app.toast(it.message ?: "No se pudo") }
                        busy = false
                    }
                }, enabled = picked.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Preparando…" else "Descargar Excel") }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = {
                    if (busy) return@OutlinedButton
                    busy = true
                    scope.launch {
                        runCatching {
                            if (email != s.accountantEmail) app.repo.updateSettings { it.copy(accountantEmail = email) }
                            val b = bytes()
                            val f = withContext(app.platform.io) { java.io.File(app.repo.docsDir, "$name.xlsx").also { it.writeBytes(b) } }
                            app.platform.shareFile(f, XLSX, "Contabilidad de ${Accounting.monthName(y, m)}" + if (email.isNotBlank()) " para $email" else "")
                        }.onFailure { app.toast(it.message ?: "No se pudo") }
                        busy = false
                    }
                }, enabled = picked.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Enviar al contador") }
                Text("Enviar abre el correo o WhatsApp con el archivo. Los archivos 606 y 607 para la DGII siguen en Reportes DGII.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
            }
        }
        val right: @Composable (Modifier) -> Unit = { md ->
            Column(md, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                JournalPreview(y, m)
                AppCard {
                    Text("Categorías de gastos", fontWeight = FontWeight.Bold)
                    TextInput(cats, { cats = it.take(400) }, "Separadas por coma", singleLine = false, minLines = 2)
                    val clean = cats.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(";")
                    if (clean != s.expenseCats && clean.isNotBlank()) Button(onClick = {
                        scope.launch { runCatching { app.repo.updateSettings { it.copy(expenseCats = clean) } }.onSuccess { app.toast("Categorías guardadas") } }
                    }, modifier = Modifier.padding(top = 8.dp), shape = RoundedCornerShape(12.dp)) { Text("Guardar categorías") }
                }
            }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { left(Modifier.width(380.dp)); right(Modifier.weight(1f)) }
        else { left(Modifier); right(Modifier) }
    }
}

@Composable
private fun JournalPreview(y: Int, m: Int) {
    val app = LocalAppState.current
    val j by produceState<List<Accounting.Entry>?>(null, y, m) { value = app.repo.journal(y, m) }
    AppCard {
        Text("Libro diario · ${Accounting.monthName(y, m)}", fontWeight = FontWeight.Bold)
        Text("Vista previa de la hoja \"Libro diario\" del Excel", fontSize = 12.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(6.dp))
        val list = j
        if (list == null) Text("Calculando…", color = AppTheme.extra.muted)
        else if (list.isEmpty()) Text("No hay movimientos en este mes.", color = AppTheme.extra.muted, fontSize = 13.sp)
        else {
            Row(Modifier.padding(vertical = 4.dp)) {
                listOf("Fecha" to 0.7f, "Cuenta" to 1.6f, "Detalle" to 2f, "Débito" to 1f, "Crédito" to 1f).forEachIndexed { i, (h, w) ->
                    Text(h, Modifier.weight(w), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (i >= 3) TextAlign.End else TextAlign.Start)
                }
            }
            Divider()
            list.take(14).forEach { e ->
                Row(Modifier.padding(vertical = 4.dp)) {
                    Text(if (e.debit > 0 && e.detail.isNotEmpty()) Time.local(e.date).let { "${it.dayOfMonth.toString().padStart(2, '0')}/${it.monthNumber.toString().padStart(2, '0')}" } else "", Modifier.weight(0.7f), fontSize = 12.sp)
                    Text(e.account, Modifier.weight(1.6f).padding(start = if (e.credit > 0) 14.dp else 0.dp), fontSize = 12.sp, maxLines = 1)
                    Text(e.detail, Modifier.weight(2f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = AppTheme.extra.muted)
                    Text(if (e.debit > 0) Money.plain(e.debit) else "", Modifier.weight(1f), fontSize = 12.sp, textAlign = TextAlign.End)
                    Text(if (e.credit > 0) Money.plain(e.credit) else "", Modifier.weight(1f), fontSize = 12.sp, textAlign = TextAlign.End)
                }
            }
            if (list.size > 14) Text("… y ${list.size - 14} líneas más en el Excel", fontSize = 12.sp, color = AppTheme.extra.muted)
            Divider()
            Row(Modifier.padding(vertical = 6.dp)) {
                Text("Totales del mes", Modifier.weight(4.3f), fontWeight = FontWeight.Bold, textAlign = TextAlign.End, fontSize = 13.sp)
                Text(Money.plain(list.sumOf { it.debit }), Modifier.weight(1f), fontWeight = FontWeight.Bold, textAlign = TextAlign.End, fontSize = 13.sp)
                Text(Money.plain(list.sumOf { it.credit }), Modifier.weight(1f), fontWeight = FontWeight.Bold, textAlign = TextAlign.End, fontSize = 13.sp)
            }
            Text("Un asiento por día para las ventas (no uno por factura). Siempre cuadra: débitos = créditos.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}
