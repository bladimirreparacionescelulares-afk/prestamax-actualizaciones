@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Dgii606
import com.vitrinapos.data.DgiiMonth
import com.vitrinapos.data.Money
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.TaxId
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

private val monthNames = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
private fun monthTitle(ym: YearMonth) = monthNames[ym.monthValue - 1].replaceFirstChar { it.uppercase() } + " ${ym.year}"

/** El mes que toca declarar: hasta el día 20 es el mes pasado; después, el que corre. */
private fun defaultMonth(today: LocalDate = LocalDate.now(Ecf.zone)): YearMonth =
    if (today.dayOfMonth <= 20) YearMonth.from(today).minusMonths(1) else YearMonth.from(today)

/** Reportes para la DGII: las fechas del mes, el 606 y la ayuda para el IT-1 y el IR-17. */
@Composable
fun DgiiReportsScreen() {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val today = remember { LocalDate.now(Ecf.zone) }
    var ym by remember { mutableStateOf(defaultMonth(today)) }
    val months = remember { (2 downTo 0).map { YearMonth.from(today).minusMonths(it.toLong()) } }
    val data by produceState<DgiiMonth?>(null, ym, app.settings.dgii606) { value = runCatching { app.repo.dgiiMonth(ym.year, ym.monthValue) }.getOrNull() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 860.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Reportes para la DGII", subtitle = "Lo que presentas cada mes en la Oficina Virtual", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
            Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                months.forEach { m -> FlatFilterChip(selected = ym == m, onClick = { ym = m }, label = { Text(monthTitle(m)) }) }
            }
            val d = data
            if (d == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 16.dp).widthIn(max = 1200.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Las fechas: en el mes siguiente al que se declara.
                val next = ym.plusMonths(1)
                val due = listOf(
                    Triple(10, "IR-17", "Retenciones de ISR"),
                    Triple(15, "606", "Compras y gastos"),
                    Triple(20, "IT-1", "ITBIS del mes"),
                )
                @Composable fun dueCard(mod: Modifier, day: Int, name: String, what: String) = AppCard(mod) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.size(50.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text("$day", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, color = MaterialTheme.colorScheme.primary)
                            Text(monthNames[next.monthValue - 1].take(3).uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(name, fontWeight = FontWeight.Bold); Text(what, fontSize = 12.sp, color = ex.muted, maxLines = 1) }
                        val left = java.time.temporal.ChronoUnit.DAYS.between(today, next.atDay(day)).toInt()
                        Pill(when { left < 0 -> "Venció"; left == 0 -> "Hoy"; left == 1 -> "Mañana"; else -> "en $left días" },
                            if (left < 0) ex.danger else if (left <= 5) ex.warn else ex.muted,
                            if (left < 0) ex.dangerSoft else if (left <= 5) ex.warnSoft else MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { due.forEach { (dd, n, w) -> dueCard(Modifier.weight(1f), dd, n, w) } }
                else due.forEach { (dd, n, w) -> dueCard(Modifier.fillMaxWidth(), dd, n, w) }

                @Composable fun card606(mod: Modifier) = AppCard(mod) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("606 · Compras y gastos", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        if (d.pending > 0) Pill("${d.pending} por revisar", ex.warn, ex.warnSoft)
                    }
                    FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Registros" to "${d.rows.size}", "Total facturado" to Money.format(d.rows.sumOf { it.total }, sym), "ITBIS facturado" to Money.format(d.purchasesItbis, sym))
                            .forEach { (k, v) -> Column { Text(k, fontSize = 12.sp, color = ex.muted); Text(v, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold) } }
                    }
                    val by = d.rows.groupBy { it.source }
                    listOf(
                        Dgii606.PURCHASE to "compras de inventario", Dgii606.RECEIVED to "facturas electrónicas recibidas",
                        Dgii606.E41 to "comprobantes de compras (E41)", Dgii606.E43 to "gastos menores (E43)", Dgii606.PAYABLE to "gastos fijos con comprobante",
                    ).forEach { (src, label) -> by[src]?.let { l -> Text("✓ ${l.size} $label", fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp)) } }
                    if (d.rows.isEmpty()) Text("No hay compras con comprobante en este mes. Si no tuviste compras, el 606 se envía en cero.", fontSize = 13.sp, color = ex.muted)
                    if (d.pending > 0) Text("Falta elegir el tipo de gasto o completar datos en ${d.pending}.", fontSize = 13.sp, color = ex.warn, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { app.open(Screen.Dgii606(ym.year, ym.monthValue)) }, shape = RoundedCornerShape(12.dp)) { Text("Revisar el 606") }
                        Download606Button(d, ym)
                    }
                }
                @Composable fun sideCards(mod: Modifier) = Column(mod, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppCard(Modifier.fillMaxWidth()) {
                        Text("607 y 608 · Ventas y anulados", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            if (app.settings.fiscalEnabled) "No los envías por tus e-CF: la DGII ya los recibe cuando los emites, y las anulaciones se hacen con notas de crédito."
                            else "Vitrina no emite NCF impresos. Si usas talonarios de otro sistema, esos se reportan desde allí. Con la facturación electrónica activa no hace falta enviarlos.",
                            fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    AppCard(Modifier.fillMaxWidth()) {
                        Text("Para el IT-1 (ayuda)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        @Composable fun line(k: String, v: String, strong: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(k, Modifier.weight(1f), fontSize = 14.sp, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal)
                            Text(v, fontWeight = FontWeight.Bold, fontSize = if (strong) 17.sp else 14.sp)
                        }
                        line("ITBIS cobrado en ventas", Money.format(d.salesItbis, sym))
                        line("ITBIS pagado en compras (606)", "− " + Money.format(d.purchasesItbis, sym))
                        if (d.itbisRetained > 0) line("ITBIS que retuviste (E41)", Money.format(d.itbisRetained, sym))
                        HorizontalDivider(color = ex.line)
                        line(if (d.itbisToPay >= 0) "Te tocaría pagar aprox." else "Saldo a tu favor aprox.", Money.format(kotlin.math.abs(d.itbisToPay), sym), strong = true)
                    }
                    AppCard(Modifier.fillMaxWidth()) {
                        Text("Para el IR-17", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        val ret = d.rows.filter { it.isrRet > 0 }
                        if (ret.isEmpty()) Text("No retuviste ISR este mes.", fontSize = 13.sp, color = ex.muted)
                        else Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("ISR que retuviste (${ret.size} E41)", fontSize = 14.sp)
                                Text(ret.joinToString(", ") { it.name }, fontSize = 12.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Text(Money.format(d.isrRetained, sym), fontWeight = FontWeight.Bold)
                        }
                    }
                    Text("Son montos de ayuda tomados de Vitrina; revísalos con tu contador antes de declarar.", fontSize = 12.sp, color = ex.muted)
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) { card606(Modifier.weight(1.25f)); sideCards(Modifier.weight(1f)) }
                else { card606(Modifier.fillMaxWidth()); sideCards(Modifier.fillMaxWidth()) }
            }
        }
    }
}

/** Descargar el TXT del 606 con el nombre que pide la DGII. */
@Composable
private fun Download606Button(d: DgiiMonth, ym: YearMonth, compact: Boolean = false) {
    val app = LocalAppState.current
    val files = com.vitrinapos.platform.rememberFileExchange()
    var confirm by remember { mutableStateOf(false) }
    val rnc = TaxId.digits(app.settings.fiscalRnc)
    fun save() {
        val period = Dgii606.period(ym.year, ym.monthValue)
        val text = Dgii606.txt(rnc, period, d.rows)
        files.saveAs(Dgii606.fileName(rnc, period), "text/plain", { it.write(text.toByteArray(Charsets.ISO_8859_1)) }) { ok -> if (ok) app.toast("606 guardado: súbelo en la Oficina Virtual") }
    }
    OutlinedButton(onClick = { if (rnc.isEmpty()) app.toast("Pon el RNC del negocio en Facturación electrónica → Datos del negocio") else if (d.pending > 0) confirm = true else save() },
        shape = RoundedCornerShape(12.dp)) { Text(if (compact) "⬇ TXT" else "Descargar TXT", maxLines = 1) }
    if (confirm) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Faltan ${d.pending} por revisar") },
        text = { Text("La DGII rechaza el archivo si una línea no tiene el tipo de gasto, el RNC del suplidor o el ITBIS. Revísalas primero.") },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { confirm = false; app.open(Screen.Dgii606(ym.year, ym.monthValue)) }) { Text("Revisar") } },
        dismissButton = { TextButton(onClick = { confirm = false; save() }) { Text("Descargar igual") } },
    )
}

/** Revisar el 606: cada compra con su tipo de gasto, sus montos y su forma de pago. */
@Composable
fun Dgii606Screen(year: Int, month: Int) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val ym = YearMonth.of(year, month)
    val data by produceState<DgiiMonth?>(null, app.settings.dgii606) { value = runCatching { app.repo.dgiiMonth(year, month) }.getOrNull() }
    var onlyPending by remember { mutableStateOf(false) }
    var itbisFor by remember { mutableStateOf<Dgii606.Row?>(null) }
    var rncFor by remember { mutableStateOf<Dgii606.Row?>(null) }
    rncFor?.let { r ->
        var v by remember { mutableStateOf("") }
        val ok = TaxId.check(v).valid
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { rncFor = null },
            title = { Text("RNC de ${r.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Está en la factura (${r.ncf}). Se recuerda para ${r.name}.", fontSize = 13.sp, color = ex.muted)
                    com.vitrinapos.ui.components.TextInput(v, { v = it }, "RNC o cédula", keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
                        error = if (v.isNotBlank() && !ok) "Revisa el número" else null)
                }
            },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(enabled = ok, onClick = { val x = v; rncFor = null; scope.launch { app.repo.setDgii606Rnc(r, x) } }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { rncFor = null }) { Text("Cancelar") } },
        )
    }
    itbisFor?.let { r ->
        var v by remember { mutableStateOf<Long?>(null) }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { itbisFor = null },
            title = { Text("ITBIS de ${r.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Míralo en la factura (${r.ncf}). Si no tiene ITBIS, escribe 0.", fontSize = 13.sp, color = ex.muted)
                    MoneyInput(v, { v = it }, "ITBIS")
                }
            },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(enabled = v != null, onClick = { val c = v ?: 0; itbisFor = null; scope.launch { app.repo.setDgii606Itbis(r, c) } }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { itbisFor = null }) { Text("Cancelar") } },
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val d = data
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("606 · ${monthTitle(ym)}", subtitle = d?.let { "${it.rows.size} registros" + if (it.pending > 0) " · ${it.pending} por revisar" else " · listo para enviar" }, onBack = { app.back() }) {
                if (d != null && wide) Download606Button(d, ym)
            }
            if (d == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
            Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FlatFilterChip(selected = !onlyPending, onClick = { onlyPending = false }, label = { Text("Todos") })
                FlatFilterChip(selected = onlyPending, onClick = { onlyPending = true }, label = { Text("Por revisar · ${d.pending}") })
                if (!wide) { Spacer(Modifier.weight(1f)); Download606Button(d, ym, compact = true) }
            }
            val list = if (onlyPending) d.rows.filter { it.problem != null } else d.rows
            val sym = app.settings.currencySymbol
            fun m(c: Long) = if (c == 0L) "—" else Money.plain(c)
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 16.dp).widthIn(max = 1300.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (list.isEmpty()) AppCard(Modifier.fillMaxWidth()) { Text(if (onlyPending) "Todo está completo. 👏" else "No hay compras con comprobante en este mes.", color = ex.muted) }
                else AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        listOf("Fecha" to 0.6f, "Suplidor" to 1.6f, "NCF" to 1.3f, "Origen" to 0.9f, "Tipo de gasto" to 1.7f, "Bienes" to 0.9f, "Servicios" to 0.9f, "ITBIS" to 0.8f, "Retenido" to 0.8f)
                            .forEach { (h, w) -> Text(h, Modifier.weight(w), fontSize = 11.sp, color = ex.muted, fontWeight = FontWeight.Bold) }
                    }
                    list.forEachIndexed { i, r ->
                        if (i > 0 || wide) HorizontalDivider(color = ex.line)
                        @Composable fun typePicker() {
                            var open by remember { mutableStateOf(false) }
                            Box {
                                val missing = r.type.isBlank()
                                Text(if (missing) "Elegir tipo ▾" else "${r.type} ${Dgii606.typeName(r.type)} ▾", fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = if (missing) ex.warn else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (missing) ex.warnSoft else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { open = true }.padding(horizontal = 8.dp, vertical = 4.dp))
                                DropdownMenu(open, { open = false }) {
                                    Dgii606.TYPES.forEach { (code, name) ->
                                        DropdownMenuItem(text = { Text("$code · $name") }, onClick = { open = false; scope.launch { app.repo.setDgii606Type(r, code) } })
                                    }
                                }
                            }
                        }
                        @Composable fun itbisCell() {
                            if (r.itbisUnknown) Text("ITBIS?", fontSize = 12.5.sp, color = ex.warn, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(ex.warnSoft).clickable { itbisFor = r }.padding(horizontal = 8.dp, vertical = 3.dp))
                            else Text(m(r.itbis), fontSize = 13.sp, modifier = if (r.source == Dgii606.PAYABLE) Modifier.clickable { itbisFor = r } else Modifier)
                        }
                        if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(com.vitrinapos.data.Time.shortDate(r.date), Modifier.weight(0.6f), fontSize = 13.sp)
                            Column(Modifier.weight(1.6f)) {
                                Text(r.name, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (r.rnc.isBlank()) "Sin RNC · escribirlo" else TaxId.format(r.rnc), fontSize = 12.sp, color = if (r.rnc.isBlank()) ex.danger else ex.muted,
                                    modifier = if (r.rnc.isBlank()) Modifier.clickable { rncFor = r } else Modifier)
                            }
                            Text(r.ncf, Modifier.weight(1.3f), fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
                            Box(Modifier.weight(0.9f)) { Pill(r.source, ex.muted, MaterialTheme.colorScheme.surfaceVariant) }
                            Box(Modifier.weight(1.7f).padding(end = 10.dp)) { typePicker() }
                            Text(m(r.goods), Modifier.weight(0.9f), fontSize = 13.sp)
                            Text(m(r.services), Modifier.weight(0.9f), fontSize = 13.sp)
                            Box(Modifier.weight(0.8f)) { itbisCell() }
                            Text(m(r.itbisRet + r.isrRet), Modifier.weight(0.8f), fontSize = 13.sp)
                        } else Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${com.vitrinapos.data.Time.shortDate(r.date)} · ${r.ncf}", fontSize = 12.sp, color = ex.muted)
                                }
                                Text(Money.format(r.total + r.itbis, sym), fontWeight = FontWeight.Bold)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Pill(r.source, ex.muted, MaterialTheme.colorScheme.surfaceVariant)
                                typePicker()
                                if (r.itbisUnknown) itbisCell()
                            }
                            r.problem?.takeIf { it.startsWith("Falta el RNC") }?.let { Text("$it · escribirlo", fontSize = 12.sp, color = ex.danger, modifier = Modifier.clickable { rncFor = r }) }
                        }
                    }
                }
                Text("El tipo de gasto que eliges se recuerda para ese suplidor. El archivo sale con el nombre que pide la DGII (${Dgii606.fileName(TaxId.digits(app.settings.fiscalRnc).ifBlank { "RNC" }, Dgii606.period(year, month))}) " +
                    "y se sube en la Oficina Virtual → Formato de envío de datos.", fontSize = 12.sp, color = ex.muted)
            }
        }
    }
}
