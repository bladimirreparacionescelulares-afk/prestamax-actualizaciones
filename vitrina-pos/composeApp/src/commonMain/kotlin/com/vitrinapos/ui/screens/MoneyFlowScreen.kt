package com.vitrinapos.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Accounting
import com.vitrinapos.data.Banks
import com.vitrinapos.data.Money
import com.vitrinapos.data.MoneyFlow
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.moneyFlow
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Caja y bancos (Fase 2): flujo de dinero =================

private val IN_COLOR = Color(0xFF14806A)
private val OUT_COLOR = Color(0xFFEE9F8A)

/** Un botón con menú ("Últimos 6 meses ▾"). */
@Composable
private fun <T> MenuButton(text: String, options: List<T>, label: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(12.dp)) { Text("$text ▾", fontWeight = FontWeight.Bold, maxLines = 1) }
        DropdownMenu(open, { open = false }) { options.forEach { o -> DropdownMenuItem(text = { Text(label(o)) }, onClick = { open = false; onPick(o) }) } }
    }
}

/**
 * Flujo de dinero: cuánto entró y cuánto salió cada mes (por defecto los últimos 6) de todas las cuentas o de una, y el
 * detalle del mes elegido: ventas cobradas, abonos, pagos a suplidores, gastos, nómina, comisiones de tarjetas y lo que
 * quedó. Pasar dinero entre cuentas propias no cuenta como entrada ni salida.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun MoneyFlowScreen(wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val files = rememberFileExchange()
    val accounts by app.repo.bankAccounts.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    var count by remember { mutableStateOf(6) }
    var account by remember { mutableStateOf(MoneyFlow.ALL) }
    val options = listOf(MoneyFlow.ALL, MoneyFlow.CASH) + accounts.filter { it.active == 1L }.map { it.id.toString() }
    fun accountLabel(a: String) = when (a) {
        MoneyFlow.ALL -> "Todas las cuentas"
        MoneyFlow.CASH -> "Caja"
        else -> accounts.firstOrNull { it.id.toString() == a }?.let { Banks.short(it) } ?: "Cuenta"
    }
    val months = MoneyFlow.months(count)
    val data by produceState<List<MoneyFlow.Month>?>(null, count, account, recent, accounts) {
        val (y, m) = months.first()
        val from = Accounting.range(y, m).first
        val to = Time.addDays(Time.startOfDay(), 1)
        value = MoneyFlow.group(app.repo.moneyFlow(from, to, account), months)
    }
    var picked by remember(count, account) { mutableStateOf<Int?>(null) }
    val list = data.orEmpty()
    val sel = list.getOrNull(picked ?: (list.size - 1))

    fun export(xlsx: Boolean) {
        val sheets = MoneyFlow.sheets(list, accountLabel(account))
        val day = Time.date(Time.now()).replace("/", "-")
        if (xlsx) files.saveAs("Flujo de dinero $day.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(sheets, numeric = (1..count).toSet(), widths = listOf(26) + List(count) { 14 })) }) { ok -> if (ok) app.toast("Flujo de dinero guardado") }
        else files.saveAs("Flujo de dinero $day.csv", "text/csv", { it.write(Sheets.writeText(sheets.first().second, ';')) }) { ok -> if (ok) app.toast("Flujo de dinero guardado") }
    }

    @Composable
    fun controls() {
        MenuButton(if (count == 12) "Último año" else "Últimos $count meses", listOf(3, 6, 12), { if (it == 12) "Último año" else "Últimos $it meses" }) { count = it }
        MenuButton(accountLabel(account), options, ::accountLabel) { account = it }
        MenuButton("Exportar", listOf(true, false), { if (it) "Excel (.xlsx)" else "CSV" }) { export(it) }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Flujo de dinero", subtitle = if (wide) null else "Lo que entró y salió cada mes", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { controls() }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = if (wide) 1180.dp else 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!wide) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { controls() }
            if (data == null) { Text("Cargando…", color = ex.muted); return@Column }
            val chart = @Composable { m: Modifier ->
                AppCard(m) {
                    Text("Entró y salió por mes", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    FlowChart(list, picked ?: (list.size - 1)) { picked = it }
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(IN_COLOR)); Spacer(Modifier.width(4.dp))
                        Text("Entró", fontSize = 12.sp, color = ex.muted); Spacer(Modifier.width(12.dp))
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(OUT_COLOR)); Spacer(Modifier.width(4.dp))
                        Text("Salió", fontSize = 12.sp, color = ex.muted)
                        Spacer(Modifier.weight(1f))
                        Text("Toca un mes para ver su detalle", fontSize = 11.sp, color = ex.muted)
                    }
                }
            }
            val detail = @Composable { m: Modifier ->
                AppCard(m) {
                    val s = sel ?: return@AppCard
                    Text(Accounting.monthName(s.year, s.month), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(4.dp))
                    val cats = s.byCategory()
                    if (cats.isEmpty()) Text("No se movió dinero este mes.", color = ex.muted, fontSize = 13.sp)
                    cats.forEach { (c, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Text(c, Modifier.weight(1f), fontSize = 14.sp)
                            Text((if (v >= 0) "+" else "−") + Money.format(kotlin.math.abs(v), sym).removePrefix(sym).trim(), fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                color = if (v >= 0) IN_COLOR else ex.danger)
                        }
                    }
                    Divider()
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text("Quedó", Modifier.weight(1f), fontWeight = FontWeight.Black, fontSize = 17.sp)
                        Text((if (s.left >= 0) "+" else "−") + Money.format(kotlin.math.abs(s.left), sym).removePrefix(sym).trim(), fontWeight = FontWeight.Black, fontSize = 17.sp,
                            color = if (s.left >= 0) IN_COLOR else ex.danger)
                    }
                    Text("Entró ${Money.format(s.inflow, sym)} · salió ${Money.format(s.outflow, sym)}", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { chart(Modifier.weight(1.6f)); detail(Modifier.weight(1f)) }
            else { chart(Modifier.fillMaxWidth()); detail(Modifier.fillMaxWidth()) }
            Text("No cuenta como entrada ni salida pasar dinero entre tus cuentas: depositar la caja, mover entre bancos, sacar efectivo para la caja ni el depósito de las tarjetas. " +
                "Las ventas a crédito entran cuando el cliente abona.", fontSize = 12.sp, color = ex.muted)
        }
    }
}

/** Barras de cada mes: verde lo que entró y salmón lo que salió. El mes elegido, con su nombre en negrita. */
@Composable
private fun FlowChart(months: List<MoneyFlow.Month>, selected: Int, onPick: (Int) -> Unit) {
    val ex = AppTheme.extra
    val max = months.maxOfOrNull { maxOf(it.inflow, it.outflow) }?.coerceAtLeast(1) ?: 1
    Column {
        Row(Modifier.fillMaxWidth().height(170.dp)) {
            months.forEachIndexed { i, m ->
                Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(8.dp)).background(if (i == selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent)
                    .clickable { onPick(i) }.padding(horizontal = 6.dp)) {
                    Canvas(Modifier.fillMaxSize().padding(top = 6.dp)) {
                        val gap = size.width * 0.08f
                        val bw = (size.width - gap) / 2f
                        val hIn = size.height * (m.inflow.toFloat() / max)
                        val hOut = size.height * (m.outflow.toFloat() / max)
                        drawRoundRect(IN_COLOR, Offset(0f, size.height - hIn), Size(bw, hIn), CornerRadius(6f, 6f))
                        drawRoundRect(OUT_COLOR, Offset(bw + gap, size.height - hOut), Size(bw, hOut), CornerRadius(6f, 6f))
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            months.forEachIndexed { i, m ->
                Text(m.label, Modifier.weight(1f).clickable { onPick(i) }, textAlign = TextAlign.Center, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Clip,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal, color = if (i == selected) MaterialTheme.colorScheme.onSurface else ex.muted)
            }
        }
    }
}
