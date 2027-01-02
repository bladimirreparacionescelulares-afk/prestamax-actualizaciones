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
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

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
    var tab by rememberSaveable { mutableIntStateOf(AccountingPreview.tab) }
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
    // Cierre del año: en enero se propone el año que acaba de terminar.
    var closeYear by remember { mutableIntStateOf(YearClosePreview.year ?: com.vitrinapos.data.YearEnd.suggestedYear(now)) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Contabilidad", subtitle = "Cómo va el negocio y lo del contador", onBack = { app.back() })
        // En el celular las pestañas se deslizan (no se cortan).
        Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Resumen", "Gastos", "TSS y DGII", "Contador", "Cierre del año").forEachIndexed { i, t -> Pill(t, i == tab) { tab = i } }
        }
        // El cierre va por año.
        if (tab == 4) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { closeYear-- }) { Text("‹ ${closeYear - 1}") }
            Text("Año $closeYear", fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
            TextButton(onClick = { closeYear++ }, enabled = closeYear < now.year) { Text("${closeYear + 1} ›") }
        }
        // Lo de la TSS y la DGII va por todos los meses (no por el mes elegido).
        if (tab != 2 && tab != 4) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { shift(-1) }) { Text("‹ Anterior") }
            Text(Accounting.monthName(y, m), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
            TextButton(onClick = { shift(1) }, enabled = y * 12 + m < now.year * 12 + now.monthNumber) { Text("Siguiente ›") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            when (tab) {
                0 -> SummaryTab(month, prev, wide) { tab = 1 }
                1 -> ExpensesTab(month, wide) { refresh++ }
                // 1.87: pagar la TSS y el IR-3 de la nómina es de Recursos Humanos y nómina (módulo rrhh).
                2 -> if (app.planHas(com.vitrinapos.data.PlanModules.HR)) GovTab(wide)
                    else Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.TopCenter) {
                        PlanLockedCard(com.vitrinapos.data.PlanModules.HR, Modifier.widthIn(max = 560.dp).fillMaxWidth(), title = "TSS y DGII (IR-3) de la nómina")
                    }
                3 -> AccountantTab(y, m, wide)
                else -> YearCloseTab(closeYear, wide)
            }
        }
    }
}

@Composable
private fun Scroll(wide: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.then(if (wide) Modifier else Modifier.widthIn(max = 720.dp)).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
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
                // Deudas sin venta: el interés cobrado de los préstamos del negocio a clientes (no es venta).
                if (m.otherIncome != 0L) { Line("+ Otros ingresos (intereses de préstamos)", f(m.otherIncome)); Divider() }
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
                        Line("Debes (cuentas, TSS y DGII)", f(x.payable), color = if (x.payable > 0) MaterialTheme.colorScheme.error else Color.Unspecified)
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
                        else if (e.source == Accounting.GOV) Text("Recargos (de TSS y DGII)", fontSize = 12.sp, color = AppTheme.extra.muted)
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
        "cierre" to "Cierre del año: balance, equipos, préstamos y retiros",
    )
    var picked by remember { mutableStateOf(options.map { it.first }.toSet() - "inventario" - "cierre") }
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

// ---------- TSS, INFOTEP y DGII (IR-3) ----------

/** Fecha corta: "3 dic". */
private fun shortDay(d: kotlinx.datetime.LocalDate) = "${d.dayOfMonth} " + listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")[d.monthNumber - 1]

@Composable
private fun DueChip(text: String, kind: Int) {
    val (fg, bg) = when (kind) {
        1 -> AppTheme.extra.ok to AppTheme.extra.okSoft
        2 -> AppTheme.extra.warn to AppTheme.extra.warnSoft
        else -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
    }
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun GovTab(wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var refresh by remember { mutableIntStateOf(0) }
    val dues by produceState<List<com.vitrinapos.data.GovDue>?>(null, refresh) { value = app.repo.govDues() }
    var paying by remember { mutableStateOf<com.vitrinapos.data.GovDue?>(null) }
    var voiding by remember { mutableStateOf<com.vitrinapos.db.GovPayment?>(null) }
    val list = dues
    if (list == null) { Scroll(wide) { Text("Calculando…", color = AppTheme.extra.muted) }; return }
    val today = Time.local(Time.now()).date
    // Los meses con algo pendiente y los últimos seis.
    val periods = list.map { it.period }.distinct().let { ps -> ps.filterIndexed { i, p -> i < 6 || list.any { it.period == p && it.left > 0 } } }
    val total = list.sumOf { it.left }

    val listCard: @Composable (Modifier) -> Unit = { md ->
        AppCard(md) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Por pagar a la TSS y a la DGII", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("Sale solo de cada nómina pagada: lo retenido a los empleados y lo que aporta el negocio", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text("Debes hoy", fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    Text(Money.format(total, sym), fontWeight = FontWeight.Black, fontSize = if (wide) 22.sp else 18.sp, color = if (total > 0) Color.Unspecified else AppTheme.extra.ok)
                }
            }
            if (periods.isEmpty()) Text("Todavía no hay nóminas pagadas. Cuando pagues una (Empleados → Nómina), aquí sale lo que toca pagar a la TSS, al INFOTEP y a la DGII.",
                fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 10.dp))
            periods.forEach { p ->
                val rows = list.filter { it.period == p }
                Text(com.vitrinapos.data.Gov.periodName(p).uppercase(), fontWeight = FontWeight.Black, fontSize = 12.sp, color = AppTheme.extra.muted,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
                rows.forEachIndexed { i, d ->
                    if (i > 0) Divider()
                    val due = com.vitrinapos.data.Gov.due(d.period, d.kind)
                    val pays = d.payments.filter { it.voided == 0L }
                    val sub = when {
                        d.left == 0L && pays.isNotEmpty() -> pays.first().let { "Pagado el ${shortDay(Time.local(it.paidAt).date)} · ${com.vitrinapos.data.Gov.sourceLabel(it.source)}" + if (it.ref.isNotBlank()) " · ${it.ref}" else "" }
                        pays.isNotEmpty() -> "Pagado ${Money.format(d.paid, sym)} · falta ${Money.format(d.left, sym)}"
                        d.kind == com.vitrinapos.data.Gov.TSS -> "Empleados ${Money.format(d.employee, sym)} + patrono ${Money.format(d.employer, sym)} · factura del SUIR"
                        d.kind == com.vitrinapos.data.Gov.INFOTEP -> "Se paga con la factura de la TSS"
                        else -> "Lo retenido a los empleados · se declara en la Oficina Virtual"
                    }
                    val chip: @Composable () -> Unit = {
                        when {
                            d.left == 0L -> DueChip("Pagado", 1)
                            today > due -> DueChip("Venció ${shortDay(due)}", 3)
                            else -> DueChip("Vence ${shortDay(due)}", 2)
                        }
                    }
                    if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(com.vitrinapos.data.Gov.label(d.kind), fontWeight = FontWeight.Bold)
                            Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
                            // Un pago parcial anotado por error también se puede anular.
                            if (d.left > 0 && pays.isNotEmpty()) Text("Anular el último pago", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { voiding = pays.first() }.padding(top = 2.dp))
                        }
                        chip()
                        Text(Money.format(d.owed, sym), fontWeight = FontWeight.Bold, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = 130.dp))
                        Box(Modifier.width(92.dp), contentAlignment = Alignment.CenterEnd) {
                            if (d.left > 0) Button(onClick = { paying = d }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Pagar") }
                            else if (pays.isNotEmpty()) TextButton(onClick = { voiding = pays.first() }) { Text("Anular", fontSize = 12.sp, color = AppTheme.extra.muted) }
                        }
                    } else Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(com.vitrinapos.data.Gov.short(d.kind), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(Money.format(d.owed, sym), fontWeight = FontWeight.Bold)
                        }
                        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            chip()
                            Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (d.left > 0) Button(onClick = { paying = d }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Pagar ${com.vitrinapos.data.Gov.short(d.kind)}") }
                        if (pays.isNotEmpty()) TextButton(onClick = { voiding = pays.first() }) { Text(if (d.left > 0) "Anular el último pago" else "Anular el pago", fontSize = 12.sp, color = AppTheme.extra.muted) }
                    }
                }
            }
        }
    }
    val explain: @Composable () -> Unit = {
        AppCard(color = AppTheme.extra.okSoft) {
            Text("¿Por qué un apartado aparte?", fontWeight = FontWeight.Bold)
            Text("El costo de los empleados ya entró como gasto cuando se pagó la nómina. Al pagar aquí la TSS o el IR-3 solo se rebaja lo que debes: no se cuenta dos veces como gasto. Los recargos sí son gasto.",
                fontSize = 13.sp)
        }
    }
    val form: @Composable () -> Unit = { paying?.let { d -> GovPayForm(d, onDone = { ok -> paying = null; if (ok) refresh++ }) } }
    if (wide) Scroll(wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listCard(Modifier.weight(1.45f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { form(); explain() }
        }
    } else {
        Scroll(wide) { listCard(Modifier.fillMaxWidth()); explain() }
        paying?.let { d ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { paying = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                Box(Modifier.fillMaxWidth(0.94f).widthIn(max = 460.dp)) { form() }
            }
        }
    }
    voiding?.let { g ->
        com.vitrinapos.ui.components.ConfirmDialog(
            title = "¿Anular este pago?",
            message = "${com.vitrinapos.data.Gov.short(g.kind)} de ${com.vitrinapos.data.Gov.periodName(g.period)} · ${Money.format(g.amount + g.surcharge, sym)}" +
                if (g.source == com.vitrinapos.data.Gov.CASH) ". El efectivo vuelve a la caja." else ".",
            confirm = "Anular", destructive = true,
            onConfirm = {
                voiding = null
                scope.launch { runCatching { app.repo.voidGovPayment(g.id) }.onSuccess { app.toast("Pago anulado"); refresh++ }.onFailure { app.toast(it.message ?: "No se pudo") } }
            },
            onDismiss = { voiding = null },
        )
    }
}

@Composable
private fun GovPayForm(d: com.vitrinapos.data.GovDue, onDone: (Boolean) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val cash by app.repo.openCash.collectAsState()
    var amount by remember(d) { mutableStateOf<Long?>(d.left) }
    var surcharge by remember(d) { mutableStateOf<Long?>(null) }
    var ref by remember(d) { mutableStateOf("") }
    var dateText by remember(d) { mutableStateOf(Time.date(Time.now())) }
    var choice by rememberPayChoice(preferCash = false)
    var prior by remember(d) { mutableStateOf(false) }
    // Por fuera: "Transferencia" queda como banco (sin cuenta en Vitrina), como antes; "Otro", otro.
    val source = when {
        prior -> com.vitrinapos.data.Gov.PRIOR
        choice.kind == PayChoice.CASH -> com.vitrinapos.data.Gov.CASH
        choice.kind == PayChoice.BANK -> com.vitrinapos.data.Gov.BANK
        choice.otherMethod == "Otro" -> com.vitrinapos.data.Gov.OTHER
        else -> com.vitrinapos.data.Gov.BANK
    }
    var busy by remember { mutableStateOf(false) }
    val day = com.vitrinapos.data.Payroll.parseDay(dateText)
    androidx.compose.material3.Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary), shadowElevation = 4.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column {
                Text("Pagar ${if (d.kind == com.vitrinapos.data.Gov.IR3) "el IR-3" else "la " + d.kind} de ${com.vitrinapos.data.Gov.periodName(d.period).substringBefore(' ').lowercase()}",
                    fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("Lo de la nómina: ${Money.format(d.left, sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            com.vitrinapos.ui.components.MoneyInput(amount, { amount = it }, "Monto pagado")
            com.vitrinapos.ui.components.MoneyInput(surcharge, { surcharge = it }, "Recargos o multa (si pagaste tarde) · esto sí es gasto")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.vitrinapos.ui.components.DatePickerField(dateText, { dateText = it }, "Fecha (día/mes/año)", Modifier.weight(1f), error = if (day == null) "Ej.: 2/12/2026" else null, title = "Fecha del pago")
                TextInput(ref, { ref = it }, "Número de factura o recibo", Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { prior = !prior }) {
                androidx.compose.material3.Checkbox(prior, { prior = it })
                Text("Ya estaba pagado antes de usar Vitrina", fontSize = 14.sp)
            }
            if (prior) Text("Solo se quita de lo que debes (no mueve la caja, los bancos ni el libro diario).", fontSize = 12.sp, color = AppTheme.extra.muted)
            else PayFromPicker((amount ?: 0) + (surcharge ?: 0), choice, { choice = it }, title = "¿De dónde salió el dinero?", otherLabel = "Por fuera de Vitrina",
                otherMethods = listOf(com.vitrinapos.data.PaymentMethods.TRANSFER, "Otro"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onDone(false) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) { Text("Cancelar") }
                Button(onClick = {
                    if (busy || day == null) return@Button
                    busy = true
                    scope.launch {
                        runCatching { app.repo.payGovernment(d, amount ?: 0, surcharge ?: 0, ref, source, Time.startOfDay(day) + 12 * 3_600_000L, if (prior) null else choice.bank) }
                            .onSuccess { app.toast("Pago guardado"); onDone(true) }.onFailure { app.toast(it.message ?: "No se pudo") }
                        busy = false
                    }
                }, enabled = !busy && day != null && (amount ?: 0) + (surcharge ?: 0) > 0 && (prior || !choice.fromCash || cash != null), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1.4f)) {
                    Text(if (busy) "Guardando…" else "✓ Guardar el pago", maxLines = 1)
                }
            }
        }
    }
}
