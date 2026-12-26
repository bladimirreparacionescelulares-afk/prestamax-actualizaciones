package com.vitrinapos.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CreditStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.db.Payable
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Cuentas por pagar =================

private const val DAY = 86_400_000L

/** "venció hace 3 días", "vence hoy", "vence el viernes", "vence el 5 dic". */
fun dueText(due: Long?, now: Long = Time.now()): String {
    due ?: return "sin fecha"
    val days = Math.floorDiv(Time.startOfDay(due) - Time.startOfDay(now), DAY).toInt()
    return when {
        days < -1 -> "venció hace ${-days} días"
        days == -1 -> "venció ayer"
        days == 0 -> "vence hoy"
        days == 1 -> "vence mañana"
        days < 7 -> "vence el ${Time.weekday(due)}"
        else -> "vence el ${Time.shortDate(due)}"
    }
}

/** La lista: lo vencido, lo de esta semana y el total; por pagar, vencidas, pagadas y por proveedor. */
@Composable
fun PayablesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val openAll by app.repo.openPayables.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var paying by remember { mutableStateOf<Payable?>(null) }
    val now = Time.now()
    // Áreas del negocio: los gastos del área elegida (los de todo el negocio, como el alquiler, salen en "Todo el negocio").
    val areas by app.repo.areas.collectAsState()
    val area = app.reportArea(app.settings)
    val open = remember(openAll, area, areas) { if (area == null) openAll else openAll.filter { it.areaId == area } }
    val sum = app.repo.payablesSummary(open, now)
    val paid by produceState(emptyList<Payable>(), open, tab, area) { value = if (tab == 2) app.repo.paidPayables(Time.addDays(Time.startOfDay(), -90)).filter { area == null || it.areaId == area } else emptyList() }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cuentas por pagar", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (app.settings.fiscalEnabled && app.allows(Screen.PurchaseEcf)) OutlinedButton(onClick = { app.open(Screen.PurchaseEcf) }, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.ReceiptLong, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Compra sin comprobante (E41)", maxLines = 1)
            }
            SquareIconButton(Icons.Rounded.Add, "Nueva cuenta", primary = true) { app.open(Screen.PayableForm()) }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 1000.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AreaSelector()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Triple("Vencido", sum.overdue, AppTheme.extra.danger), Triple("Esta semana", sum.week, AppTheme.extra.warn),
                    Triple("Total", sum.total, androidx.compose.material3.MaterialTheme.colorScheme.onSurface)).forEach { (k, v, c) ->
                    AppCard(Modifier.weight(1f), padding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)) {
                        Text(k, fontSize = 12.sp, color = AppTheme.extra.muted)
                        // En el celular, las tres cifras se achican juntas para que ninguna se corte.
                        com.vitrinapos.ui.components.FitText(Money.format(v, sym), 14.sp, fontWeight = FontWeight.ExtraBold, color = if (v > 0) c else AppTheme.extra.muted,
                            group = listOf(sum.overdue, sum.week, sum.total).map { Money.format(it, sym) })
                    }
                }
            }
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Por pagar · ${open.size}", "Vencidas · ${sum.overdueCount}", "Pagadas", "Por proveedor").forEachIndexed { i, l ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(l) }, shape = RoundedCornerShape(10.dp))
                }
            }
            val list = when (tab) { 0 -> open; 1 -> open.filter { (it.dueAt ?: Long.MAX_VALUE) < now }; 2 -> paid; else -> emptyList() }
            if (tab == 3) {
                val groups = open.groupBy { it.supplierName.ifBlank { it.concept } }.map { (k, v) -> Triple(k, v.size, v.sumOf { it.balance }) }.sortedByDescending { it.third }
                if (groups.isEmpty()) EmptyState(Icons.Rounded.ReceiptLong, "No le debes a nadie", "Las compras a crédito y las facturas a crédito que te llegan aparecen aquí.")
                else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    groups.forEachIndexed { i, (name, n, total) ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(name, fontWeight = FontWeight.Bold)
                                Text("$n ${if (n == 1) "cuenta" else "cuentas"}", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            Text(Money.format(total, sym), fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            } else if (list.isEmpty()) {
                EmptyState(Icons.Rounded.ReceiptLong, if (tab == 2) "Nada pagado en 90 días" else "No hay cuentas por pagar",
                    "Las compras a crédito y las facturas electrónicas a crédito que te llegan entran solas. Los gastos fijos (luz, alquiler) los agregas con +.")
            } else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                list.forEachIndexed { i, p ->
                    if (i > 0) Divider()
                    PayableRow(p, now) { app.open(Screen.PayableDetail(p.id)) }
                }
            }
            if (tab != 2 && open.isNotEmpty() && app.can(Permission.PURCHASES)) {
                Text("Toca una cuenta para pagarla toda o una parte, con cualquier forma de pago. Si pagas en efectivo, sale de la caja.",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
    }
    paying?.let { p -> PayPayableDialog(p) { paying = null } }
}

@Composable
private fun PayableRow(p: Payable, now: Long, onClick: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val late = p.status == Payables.OPEN && (p.dueAt ?: Long.MAX_VALUE) < now
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(p.supplierName.ifBlank { p.concept }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = listOf(
                if (p.kind == Payables.EXPENSE) "Gasto fijo" else if (p.supplierName.isBlank()) Payables.kindLabel(p.kind) else p.concept,
                p.docNumber,
                if (p.status == Payables.PAID) "pagada el ${Time.shortDate(p.updatedAt)}" else dueText(p.dueAt, now),
            ).filter { it.isNotBlank() }
            Text(detail.joinToString(" · "), fontSize = 12.sp, color = if (late) AppTheme.extra.danger else AppTheme.extra.muted, maxLines = 2)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Money.format(if (p.status == Payables.PAID) p.amount else p.balance, sym), fontWeight = FontWeight.ExtraBold)
            val small = when {
                p.status == Payables.OPEN && p.balance < p.amount -> "de ${Money.format(p.amount, sym)}"
                p.recurring == Payables.MONTHLY -> "mensual"
                else -> null
            }
            small?.let { Text(it, fontSize = 11.sp, color = AppTheme.extra.muted) }
        }
    }
}

/** Pagar toda la cuenta o una parte, desde la caja, un banco (con su forma y referencia) o por fuera. */
@Composable
fun PayPayableDialog(p: Payable, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var amount by remember { mutableStateOf<Long?>(p.balance) }
    var choice by rememberPayChoice(preferCash = false)
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val ok = !busy && (amount ?: 0) in 1..p.balance && (choice.kind != PayChoice.CASH || app.repo.openCash.value != null)
    Sheet({ if (!busy) onDone() }, footer = {
        Button(
            onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    val method = when (choice.kind) { PayChoice.CASH -> PaymentMethods.CASH; PayChoice.BANK -> PaymentMethods.TRANSFER; else -> choice.otherMethod }
                    runCatching { app.repo.payPayable(p.id, amount ?: 0, method, note, bank = choice.bank) }
                        .onSuccess { app.toast(if (amount == p.balance) "Cuenta pagada" else "Pago registrado"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            },
            enabled = ok, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text(if (busy) "Guardando…" else "Pagar ${Money.format(amount ?: 0, sym)}", fontWeight = FontWeight.Bold) }
        Text("Igual en los gastos y en el pago de la nómina.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        TextButton(enabled = !busy, onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }) {
        Text("Pagar ${if (p.kind == Payables.PURCHASE || p.supplierName.isNotBlank()) "factura" else "cuenta"}", style = MaterialTheme.typography.titleLarge)
        com.vitrinapos.ui.components.AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(p.supplierName.ifBlank { p.concept }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(if (p.supplierName.isNotBlank()) p.concept else "", p.docNumber.takeIf { it.isNotBlank() && !p.concept.contains(it) }?.let { "Factura $it" } ?: "",
                        p.dueAt?.let { "vence ${Time.shortDate(it)}" } ?: "").filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                }
                Text(Money.format(p.balance, sym), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            }
        }
        MoneyInput(amount, { amount = it }, "Cuánto pagas", error = if ((amount ?: 0) > p.balance) "Es más de lo que se debe" else null)
        PayFromPicker(amount ?: 0, choice, { choice = it }, otherMethods = listOf(PaymentMethods.TRANSFER, PaymentMethods.CARD))
        TextInput(note, { note = it }, "Nota (opcional)")
    }
}

/** Una cuenta: lo que se debe, sus pagos, pagar, cambiar o anular. */
@Composable
fun PayableDetailScreen(id: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val open by app.repo.openPayables.collectAsState()
    var tick by remember { mutableStateOf(0) }
    val p by produceState<Payable?>(null, id, open, tick) { value = app.repo.payable(id) }
    val payments by produceState(emptyList<com.vitrinapos.db.PayablePayment>(), id, open, tick) { value = app.repo.payablePayments(id) }
    var paying by remember { mutableStateOf(false) }
    var voidPay by remember { mutableStateOf<com.vitrinapos.db.PayablePayment?>(null) }
    var voidAll by remember { mutableStateOf(false) }
    var reason by remember { mutableStateOf("") }
    val can = app.can(Permission.PURCHASES)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(p?.supplierName?.ifBlank { p?.concept } ?: "Cuenta", subtitle = p?.let { Payables.kindLabel(it.kind) }, onBack = { app.back() }) {
            val x = p
            if (x != null && can && x.status == Payables.OPEN
)
                TextButton(onClick = { app.open(Screen.PayableForm(id)) }) { Text("Cambiar") }
        }
        val x = p ?: return@Column
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (x.status == Payables.PAID) "Pagada" else "Se debe", fontSize = 13.sp, color = AppTheme.extra.muted)
                        Text(Money.format(if (x.status == Payables.PAID) x.amount else x.balance, sym), fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
                    }
                    when (x.status) {
                        Payables.PAID -> Pill("Pagada", AppTheme.extra.ok, AppTheme.extra.okSoft)
                        Payables.VOID -> Pill("Anulada", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                        else -> if ((x.dueAt ?: Long.MAX_VALUE) < Time.now()) Pill("Vencida", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                    }
                }
                Spacer(Modifier.height(8.dp)); Divider(); Spacer(Modifier.height(4.dp))
                KeyValue("Concepto", x.concept)
                if (x.docNumber.isNotBlank()) KeyValue(if (x.kind == Payables.ECF) "e-NCF" else "NCF / factura", x.docNumber)
                KeyValue("Monto", Money.format(x.amount, sym))
                if (x.amount != x.balance && x.status == Payables.OPEN) KeyValue("Pagado", Money.format(x.amount - x.balance, sym))
                KeyValue("Vence", x.dueAt?.let { "${Time.date(it)} · ${dueText(it)}" } ?: "Sin fecha")
                if (x.recurring == Payables.MONTHLY) KeyValue("Se repite", "Cada mes (al pagarla sale la del mes siguiente)")
                if (x.note.isNotBlank()) KeyValue("Nota", x.note)
                x.purchaseId?.let { pid -> TextButton(onClick = { app.open(Screen.PurchaseDetail(pid)) }) { Text("Ver la compra") } }
            }
            if (x.status == Payables.OPEN && can) Button(onClick = { paying = true }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Registrar un pago", fontWeight = FontWeight.Bold)
            }
            if (payments.isNotEmpty()) {
                SectionTitle("Pagos")
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    payments.forEachIndexed { i, pay ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${Money.format(pay.amount, sym)} · ${pay.method}", fontWeight = FontWeight.SemiBold)
                                Text(listOf(Time.dateTime(pay.createdAt), pay.userName, pay.note).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            if (pay.status != CreditStatus.OK) Pill("Anulado", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                            else if (app.can(Permission.VOID_SALES) && x.status != Payables.VOID) TextButton(onClick = { voidPay = pay; reason = "" }) {
                                Text("Anular", color = AppTheme.extra.danger, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            if (x.status == Payables.OPEN && x.kind != Payables.PURCHASE && payments.none { it.status == CreditStatus.OK } && app.can(Permission.VOID_SALES))
                TextButton(onClick = { voidAll = true; reason = "" }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Anular esta cuenta", color = AppTheme.extra.danger) }
        }
    }
    if (paying) p?.let { PayPayableDialog(it) { paying = false; tick++ } }
    if (voidPay != null || voidAll) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { voidPay = null; voidAll = false },
        title = { Text(if (voidAll) "Anular la cuenta" else "Anular el pago") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (voidAll) "Ya no saldrá en cuentas por pagar." else "Lo pagado vuelve a deberse" + if (voidPay?.method == PaymentMethods.CASH) " y el efectivo vuelve a la caja." else ".", fontSize = 13.sp)
                TextInput(reason, { reason = it }, "Motivo")
            }
        },
        confirmButton = {
            TextButton(enabled = reason.isNotBlank(), onClick = {
                scope.launch {
                    runCatching { if (voidAll) app.repo.voidPayable(id, reason) else app.repo.voidPayablePayment(voidPay!!.id, reason) }
                        .onSuccess { voidPay = null; voidAll = false; tick++; app.toast("Anulado") }.onFailure { app.toast(it.message ?: "No se pudo") }
                }
            }) { Text("Anular", color = AppTheme.extra.danger) }
        },
        dismissButton = { TextButton(onClick = { voidPay = null; voidAll = false }) { Text("Cancelar") } },
    )
}

/** Nueva cuenta (gasto fijo u otra) o cambiar una. */
@Composable
fun PayableFormScreen(id: Long?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val suppliers by app.repo.suppliers.collectAsState()
    var kind by remember { mutableStateOf(Payables.EXPENSE) }
    var auto by remember { mutableStateOf(false) }
    var concept by remember { mutableStateOf("") }
    var supplierName by remember { mutableStateOf("") }
    var doc by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf<Long?>(null) }
    var due by remember { mutableStateOf(Time.date(Time.addDays(Time.startOfDay(), 15))) }
    var monthly by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("") }
    var areaId by remember { mutableStateOf<Long?>(app.reportArea()) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        val p = id?.let { app.repo.payable(it) } ?: return@LaunchedEffect
        kind = p.kind; auto = p.kind == Payables.PURCHASE || p.kind == Payables.ECF
        concept = p.concept; supplierName = p.supplierName; doc = p.docNumber; amount = p.amount
        due = p.dueAt?.let { Time.date(it) } ?: ""; monthly = p.recurring == Payables.MONTHLY; note = p.note; areaId = p.areaId
    }
    val dueAt = parseDay(due)
    val ok = !busy && concept.isNotBlank() && (amount ?: 0) > 0 && (due.isBlank() || dueAt != null)
    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                app.repo.savePayable(id, kind, suppliers.firstOrNull { it.name.equals(supplierName.trim(), true) }, supplierName, concept, doc, amount ?: 0,
                    dueAt?.let { it + 86_399_000L }, if (kind == Payables.EXPENSE && monthly) Payables.MONTHLY else "", note,
                    areaId = if (app.areasOn()) areaId ?: 0 else null)
            }.onSuccess { app.toast("Cuenta guardada"); app.back() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (id == null) "Nueva cuenta por pagar" else "Cambiar la cuenta", onBack = { app.back() }) {
            TextButton(enabled = ok, onClick = ::save) { Text("Guardar") }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!auto) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                com.vitrinapos.ui.components.FlatFilterChip(selected = kind == Payables.EXPENSE, onClick = { kind = Payables.EXPENSE }, label = { Text("Gasto fijo (luz, alquiler…)") }, shape = RoundedCornerShape(10.dp))
                com.vitrinapos.ui.components.FlatFilterChip(selected = kind == Payables.OTHER, onClick = { kind = Payables.OTHER }, label = { Text("Otra cuenta") }, shape = RoundedCornerShape(10.dp))
            }
            if (!auto) TextInput(concept, { concept = it }, "Qué se paga *", placeholder = if (kind == Payables.EXPENSE) "Luz, alquiler del local, internet…" else "Préstamo, mercancía…")
            if (!auto) TextInput(supplierName, { supplierName = it }, "A quién (opcional)", placeholder = "Edesur, Claro, dueño del local…")
            if (!auto) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MoneyInput(amount, { amount = it }, "Monto *", Modifier.weight(1f))
                TextInput(doc, { doc = it.uppercase().take(19) }, "NCF o factura", Modifier.weight(1f))
            }
            com.vitrinapos.ui.components.DatePickerField(due, { due = it }, "Vence (día/mes/año)", future = true, error = if (due.isNotBlank() && dueAt == null) "Usa día/mes/año" else null, title = "¿Cuándo vence?")
            if (kind == Payables.EXPENSE && !auto) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Se repite cada mes", fontWeight = FontWeight.SemiBold)
                    Text("Al pagarla, sale sola la del mes siguiente.", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                androidx.compose.material3.Switch(checked = monthly, onCheckedChange = { monthly = it })
            }
            TextInput(note, { note = it }, "Nota (opcional)")
            // Áreas del negocio: de qué área es el gasto (o de todo el negocio, como el alquiler del local).
            if (app.areasOn()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Área del gasto", fontWeight = FontWeight.SemiBold)
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AreaChip(null, "Todo el negocio", areaId == null) { areaId = null }
                    app.activeAreas().forEach { a -> AreaChip(a, a.name, areaId == a.id) { areaId = a.id } }
                }
            }
            Button(enabled = ok, onClick = ::save, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) { Text(if (busy) "Guardando…" else "Guardar") }
        }
    }
}

/** "5/12/2026" → inicio de ese día. */
private fun parseDay(text: String): Long? {
    val p = text.trim().split('/').mapNotNull { it.toIntOrNull() }
    if (p.size != 3) return null
    val y = if (p[2] < 100) 2000 + p[2] else p[2]
    return runCatching { Time.startOfDay(kotlinx.datetime.LocalDate(y, p[1], p[0])) }.getOrNull()
}

/** En Inicio: cuentas por pagar vencidas (para quien hace las compras). */
@Composable
fun OverduePayablesCard() {
    val app = LocalAppState.current
    if (!app.can(Permission.PURCHASES)) return
    val open by app.repo.openPayables.collectAsState()
    val sum = app.repo.payablesSummary(open)
    if (sum.overdue == 0L && sum.week == 0L) return
    val late = sum.overdue > 0
    AppCard(onClick = { app.open(Screen.Payables) }, color = if (late) AppTheme.extra.dangerSoft else AppTheme.extra.warnSoft) {
        Text(if (late) "Cuentas por pagar vencidas" else "Cuentas por pagar esta semana", fontWeight = FontWeight.Bold,
            color = if (late) AppTheme.extra.danger else AppTheme.extra.warn)
        Text(if (late) "${sum.overdueCount} ${if (sum.overdueCount == 1) "cuenta vencida" else "cuentas vencidas"}: ${Money.format(sum.overdue, app.settings.currencySymbol)}. Toca para pagar."
            else "Vencen ${Money.format(sum.week, app.settings.currencySymbol)} en los próximos 7 días.", fontSize = 13.sp)
    }
}
