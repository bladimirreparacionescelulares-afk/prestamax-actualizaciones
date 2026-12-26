@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.PurchaseEcfLine
import com.vitrinapos.fiscal.TaxId
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

/** Una línea del comprobante de compras mientras se escribe. */
private class DraftLine(name: String = "", qty: String = "1", price: Long? = null, service: Boolean = true, taxable: Boolean = true) {
    var name by mutableStateOf(name)
    var qty by mutableStateOf(qty)
    var price by mutableStateOf(price)
    var service by mutableStateOf(service)
    var taxable by mutableStateOf(taxable)
    fun toLine(): PurchaseEcfLine? {
        val q = qty.replace(',', '.').toDoubleOrNull() ?: return null
        val p = price ?: return null
        if (name.isBlank() || q <= 0 || p <= 0) return null
        return PurchaseEcfLine(name.trim(), q, p, service, taxable)
    }
}

/** Comprobante de compras (E41): compra o servicio a quien no da comprobante fiscal, con sus retenciones. */
@Composable
fun PurchaseEcfScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    var name by remember { mutableStateOf("") }
    var idNumber by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf(DraftLine()) }
    var itbisOn by remember { mutableStateOf(true) }
    var itbisPct by remember { mutableStateOf("100") }
    var isrOn by remember { mutableStateOf(true) }
    var isrPct by remember { mutableStateOf("10") }
    var pay by remember { mutableStateOf(PaymentMethods.CASH) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val check = TaxId.check(idNumber)
    val idOk = TaxId.digits(idNumber).length == 11 || check.valid
    val ready = lines.mapNotNull { it.toLine() }
    val iPct = if (itbisOn) itbisPct.toIntOrNull()?.coerceIn(0, 100) ?: 0 else 0
    val rPct = if (isrOn) isrPct.toIntOrNull()?.coerceIn(0, 100) ?: 0 else 0
    val calc = app.repo.fiscal.purchaseLines(ready, s.taxRate, iPct, rPct)
    val subtotal = ready.sumOf { it.amount }
    val itbis = Math.round(ready.filter { it.taxable }.sumOf { it.amount } * s.taxRate / 100.0)
    val itbisRet = calc.sumOf { it.itbisRet }
    val isrRet = calc.sumOf { it.isrRet }
    val total = subtotal + itbis
    val toPay = total - itbisRet - isrRet
    val ok = name.isNotBlank() && idOk && ready.isNotEmpty() && ready.size == lines.count { it.name.isNotBlank() || it.price != null } && !busy

    fun emit() {
        if (!ok) return
        busy = true
        scope.launch {
            runCatching { app.repo.issuePurchaseEcf(null, name.trim(), TaxId.digits(idNumber), ready, iPct, rPct, pay) }
                .onSuccess { encf -> app.toast("Comprobante de compras $encf emitido"); app.back() }
                .onFailure { error = it.message }
            busy = false
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 860.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Comprobante de compras (E41)", subtitle = "Cuando le compras o pagas un servicio a alguien que no da comprobante fiscal", onBack = { app.back() }) {
                if (wide) Button(onClick = { emit() }, enabled = ok, shape = RoundedCornerShape(12.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White) else Text("Emitir E41 y registrar")
                }
            }
            @Composable fun supplier() = AppCard(Modifier.fillMaxWidth()) {
                Text("Suplidor", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                TextInput(name, { name = it }, "Nombre completo *")
                Spacer(Modifier.height(6.dp))
                TextInput(idNumber, { idNumber = it }, "Cédula *", keyboard = KeyboardType.Number,
                    error = if (idNumber.isNotBlank() && !idOk) "Revisa la cédula (11 dígitos)" else null)
                if (idOk && idNumber.isNotBlank()) Text("✓ ${TaxId.format(TaxId.digits(idNumber))}", fontSize = 12.sp, color = ex.ok)
                Text("Persona sin RNC o que no emite comprobantes: agricultor, técnico, chofer, plomero…", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
            }
            @Composable fun detail() = AppCard(Modifier.fillMaxWidth()) {
                Text("Detalle", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                lines.forEachIndexed { i, l ->
                    if (i > 0) HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextInput(l.name, { l.name = it }, "Descripción", Modifier.weight(1f))
                        if (lines.size > 1) IconButton(onClick = { lines.removeAt(i) }) { Icon(Icons.Rounded.Close, "Quitar línea", tint = ex.muted) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextInput(l.qty, { l.qty = it }, "Cant.", Modifier.width(80.dp), keyboard = KeyboardType.Decimal)
                        MoneyInput(l.price, { l.price = it }, "Precio (sin ITBIS)", Modifier.weight(1f))
                    }
                    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FlatFilterChip(selected = !l.service, onClick = { l.service = false }, label = { Text("Bien") })
                        FlatFilterChip(selected = l.service, onClick = { l.service = true }, label = { Text("Servicio") })
                        FlatFilterChip(selected = l.taxable, onClick = { l.taxable = !l.taxable }, label = { Text(if (l.taxable) "Con ITBIS" else "Exento") })
                        l.toLine()?.let { Text(Money.format(it.amount, sym), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, top = 6.dp)) }
                    }
                }
                TextButton(onClick = { lines.add(DraftLine()) }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar línea") }
            }
            @Composable fun retentions() = AppCard(Modifier.fillMaxWidth()) {
                Text("Retenciones", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                @Composable fun ret(title: String, hint: String, on: Boolean, pct: String, onOn: (Boolean) -> Unit, onPct: (String) -> Unit) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(title, fontSize = 14.sp); Text(hint, fontSize = 12.sp, color = ex.muted) }
                        if (on) TextInput(pct, { v -> onPct(v.filter(Char::isDigit).take(3)) }, "%", Modifier.width(72.dp), keyboard = KeyboardType.Number)
                        Spacer(Modifier.width(8.dp))
                        Switch(on, onOn)
                    }
                }
                ret("Retener ITBIS", "Servicios de persona física: 100 % del ITBIS", itbisOn, itbisPct, { itbisOn = it }, { itbisPct = it })
                ret("Retener ISR", "Servicios de persona física: 10 %", isrOn, isrPct, { isrOn = it }, { isrPct = it })
                Text("Se aplican a los servicios. Ante la duda, consúltalo con tu contador.", fontSize = 12.sp, color = ex.muted)
            }
            @Composable fun totals() = AppCard(Modifier.fillMaxWidth()) {
                Text("Totales", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                @Composable fun row(k: String, v: String, color: Color = Color.Unspecified, big: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(k, Modifier.weight(1f), color = color, fontSize = if (big) 17.sp else 14.sp, fontWeight = if (big) FontWeight.ExtraBold else FontWeight.Normal)
                    Text(v, color = color, fontSize = if (big) 17.sp else 14.sp, fontWeight = FontWeight.Bold)
                }
                row("Monto", Money.format(subtotal, sym))
                row("ITBIS (${s.taxRate.toInt()} %)", Money.format(itbis, sym))
                if (itbisRet > 0) row("ITBIS retenido", "− " + Money.format(itbisRet, sym), ex.danger)
                if (isrRet > 0) row("ISR retenido", "− " + Money.format(isrRet, sym), ex.danger)
                HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 4.dp))
                row(name.trim().substringBefore(' ').takeIf { it.isNotBlank() }?.let { "Pagas a $it" } ?: "Pagas al suplidor", Money.format(toPay, sym), big = true)
                if (itbisRet + isrRet > 0) Text("Lo retenido (${Money.format(itbisRet + isrRet, sym)}) lo pagas a la DGII en tu declaración (IR-17 e IT-1). Se anota en Cuentas por pagar.",
                    fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
            }
            @Composable fun payNow() = AppCard(Modifier.fillMaxWidth()) {
                Text("¿Cuándo le pagas?", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(PaymentMethods.CASH to "Efectivo (sale de la caja)", PaymentMethods.TRANSFER to "Transferencia", "" to "Después").forEach { (m, label) ->
                        FlatFilterChip(selected = pay == m, onClick = { pay = m }, label = { Text(label) })
                    }
                }
            }
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).widthIn(max = 1200.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                error?.let { AppCard(Modifier.fillMaxWidth(), color = ex.dangerSoft) { Text(it, color = ex.danger, fontSize = 13.sp) } }
                if (!s.fiscalEnabled) AppCard(Modifier.fillMaxWidth(), color = ex.warnSoft) {
                    Text("Activa la facturación electrónica para emitir este comprobante (Configuración → Facturación electrónica).", fontSize = 13.sp)
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1.3f), verticalArrangement = Arrangement.spacedBy(12.dp)) { supplier(); detail() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { retentions(); totals(); payNow() }
                } else { supplier(); detail(); retentions(); totals(); payNow() }
            }
            if (!wide) Surface(shadowElevation = 8.dp) {
                Button(onClick = { emit() }, enabled = ok, modifier = Modifier.fillMaxWidth().padding(12.dp).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White) else Text("Emitir E41 · pagas ${Money.format(toPay, sym)}", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Nota de débito (E33) sobre una venta facturada: un cargo adicional. */
@Composable
fun DebitNoteDialog(saleId: Long, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var concept by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf<Long?>(null) }
    var taxable by remember { mutableStateOf(true) }
    var method by remember { mutableStateOf(PaymentMethods.CASH) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Nota de débito") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Cobra un cargo adicional sobre esta venta (intereses por atraso, un cargo olvidado). Sale con su comprobante E33.", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextInput(concept, { concept = it }, "Motivo del cargo *")
                MoneyInput(amount, { amount = it }, "Monto (con ITBIS)")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Lleva ITBIS", Modifier.weight(1f)); Switch(taxable, { taxable = it })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(PaymentMethods.CASH, PaymentMethods.CARD, PaymentMethods.TRANSFER).forEach { m ->
                        FlatFilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) })
                    }
                }
                error?.let { Text(it, color = AppTheme.extra.danger, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && concept.isNotBlank() && (amount ?: 0) > 0, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.issueDebitNote(saleId, concept.trim(), amount ?: 0, taxable, method) }
                        .onSuccess { app.toast("Nota de débito $it emitida"); onDone() }
                        .onFailure { error = it.message }
                    busy = false
                }
            }) { Text(if (busy) "Emitiendo…" else "Emitir y cobrar") }
        },
        dismissButton = { TextButton(onClick = onDone, enabled = !busy) { Text("Cancelar") } },
    )
}
