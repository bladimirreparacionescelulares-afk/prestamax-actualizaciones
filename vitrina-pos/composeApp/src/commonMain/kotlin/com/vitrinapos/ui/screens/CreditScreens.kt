package com.vitrinapos.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CreditStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.label
import com.vitrinapos.db.Client
import com.vitrinapos.db.CreditPayment
import com.vitrinapos.db.Sale
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Ventas a crédito: cuentas por cobrar, abonos y recibos =================

private const val DAY = 86_400_000L

/** Días de atraso de una venta a crédito (0 si no está vencida). */
fun overdueDays(sale: Sale, now: Long = Time.now()): Long = sale.dueAt?.let { if (now > it) (now - it) / DAY + 1 else 0L } ?: 0L

/** Etiqueta del vencimiento: "Vencida hace 5 días", "Vence hoy", "Vence el 12/12/2026". */
@Composable
fun DuePill(sale: Sale) {
    val ex = AppTheme.extra
    val due = sale.dueAt ?: return
    val late = overdueDays(sale)
    val days = (Time.startOfDay(due) - Time.startOfDay()) / DAY
    when {
        late > 0 -> Pill(if (late == 1L) "Vencida ayer" else "Vencida hace $late días", ex.danger, ex.dangerSoft)
        days == 0L -> Pill("Vence hoy", ex.warn, ex.warnSoft)
        days <= 7 -> Pill("Vence en $days días", ex.warn, ex.warnSoft)
        else -> Pill("Vence el ${Time.date(due)}", ex.muted, AppTheme.extra.okSoft.copy(alpha = 0f))
    }
}

/** Cuentas por cobrar: quién debe, cuánto y desde cuándo. */
@Composable
fun ReceivablesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val recent by app.repo.recentSales.collectAsState()
    val payments by app.repo.recentCreditPayments.collectAsState()
    val open by produceState(emptyList<Sale>(), recent, payments) { value = app.repo.receivables() }
    var onlyLate by remember { mutableStateOf(false) }
    val byClient = open.groupBy { it.clientId to it.clientName }.map { (k, list) -> Triple(k, list, list.maxOf { overdueDays(it) }) }
        .sortedWith(compareByDescending<Triple<Pair<Long?, String>, List<Sale>, Long>> { it.third }.thenByDescending { it.second.sumOf { s -> s.balance } })
    val shown = if (onlyLate) byClient.filter { it.third > 0 } else byClient
    val total = open.sumOf { it.balance }
    val late = open.filter { overdueDays(it) > 0 }.sumOf { it.balance }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cuentas por cobrar", subtitle = "Ventas a crédito pendientes", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
        LazyColumn(
            Modifier.widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("Por cobrar", Money.format(total, sym), Modifier.weight(1f), accent = true)
                    AppCard(Modifier.weight(1f), padding = PaddingValues(14.dp), color = if (late > 0) AppTheme.extra.dangerSoft else androidx.compose.material3.MaterialTheme.colorScheme.surface) {
                        Text("Vencido", fontSize = 12.sp, color = AppTheme.extra.muted)
                        Text(Money.format(late, sym), fontWeight = FontWeight.Bold, fontSize = 19.sp, color = if (late > 0) AppTheme.extra.danger else androidx.compose.ui.graphics.Color.Unspecified)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.vitrinapos.ui.components.FlatFilterChip(selected = !onlyLate, onClick = { onlyLate = false }, label = { Text("Todos · ${byClient.size}") }, shape = RoundedCornerShape(10.dp))
                    com.vitrinapos.ui.components.FlatFilterChip(selected = onlyLate, onClick = { onlyLate = true }, label = { Text("Vencidos · ${byClient.count { it.third > 0 }}") }, shape = RoundedCornerShape(10.dp))
                }
            }
            if (shown.isEmpty()) item {
                EmptyState(Icons.Rounded.AccountBalanceWallet, if (onlyLate) "Nada vencido" else "Nadie te debe",
                    if (onlyLate) "Todas las cuentas están al día." else "Las ventas a crédito pendientes aparecen aquí. Para vender a crédito elige “Crédito” al cobrar.")
            }
            items(shown, key = { "${it.first.first}-${it.first.second}" }) { (key, sales, lateDays) ->
                val (clientId, name) = key
                AppCard(onClick = clientId?.let { id -> { app.open(Screen.ClientDetail(id)) } }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.vitrinapos.ui.components.Avatar(name, 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(if (sales.size == 1) "1 venta · desde ${Time.date(sales.minOf { it.createdAt })}" else "${sales.size} ventas · desde ${Time.date(sales.minOf { it.createdAt })}",
                                fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Money.format(sales.sumOf { it.balance }, sym), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            if (lateDays > 0) Pill(if (lateDays == 1L) "1 día vencida" else "$lateDays días vencida", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                            else DuePill(sales.minBy { it.dueAt ?: Long.MAX_VALUE })
                        }
                    }
                }
            }
        }
    }
}

/**
 * Registrar un abono. Con [saleId] va a esa venta; si no, a las ventas del cliente, de la más vieja a la más nueva.
 * [onDone] recibe el número del recibo (o null si se canceló).
 */
@Composable
fun CreditPaymentDialog(clientId: Long?, clientName: String, saleId: Long?, owed: Long, onDone: (Long?) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var amount by remember { mutableStateOf<Long?>(owed) }
    var method by remember { mutableStateOf(PaymentMethods.CASH) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val a = amount ?: 0
    val ok = !busy && a in 1..owed
    AlertDialog(
        onDismissRequest = { if (!busy) onDone(null) },
        title = { Text("Registrar abono") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(clientName, fontWeight = FontWeight.SemiBold)
                Text("Debe ${Money.format(owed, sym)}" + if (saleId == null) " en total. El abono se aplica a las ventas más viejas primero." else " en esta venta.",
                    fontSize = 13.sp, color = AppTheme.extra.muted)
                MoneyInput(amount, { amount = it }, "Monto del abono", error = if (a > owed) "Debe ${Money.format(owed, sym)}" else null)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(owed to "Todo", owed / 2 to "La mitad").filter { it.first > 0 }.forEach { (v, l) ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = amount == v, onClick = { amount = v }, label = { Text(l) }, shape = RoundedCornerShape(10.dp))
                    }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    PaymentMethods.all.forEachIndexed { i, m ->
                        SegmentedButton(selected = method == m, onClick = { method = m }, shape = SegmentedButtonDefaults.itemShape(i, PaymentMethods.all.size)) {
                            Text(m, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
                TextInput(note, { note = it }, "Nota (opcional)")
                if (a in 1..owed) Text("Queda debiendo ${Money.format(owed - a, sym)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = if (owed - a == 0L) AppTheme.extra.ok else AppTheme.extra.warn)
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching { app.repo.receiveCreditPayment(clientId, saleId, a, method, note) }
                        .onSuccess { onDone(it) }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo registrar") }
                }
            }) { Text(if (busy) "Guardando…" else "Registrar ${Money.format(a, sym)}") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onDone(null) }) { Text("Cancelar") } },
    )
}

/** Recibo de un abono: vista del ticket, imprimir y anular. */
@Composable
fun CreditReceiptScreen(number: Long) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val payments by app.repo.recentCreditPayments.collectAsState()
    data class R(val rows: List<CreditPayment>, val name: String, val numbers: Map<Long, Long>, val balance: Long, val previous: Long?)
    val data by produceState<R?>(null, number, payments) {
        val rows = app.repo.creditReceipt(number)
        if (rows.isEmpty()) { value = null; return@produceState }
        val clientId = rows.first().clientId
        val sales = rows.map { it.saleId }.distinct().mapNotNull { app.repo.saleById(it) }
        val balance = clientId?.let { app.repo.clientBalance(it) } ?: sales.sumOf { it.balance }
        // "Saldo anterior" solo si es el último abono del cliente (si no, el saldo de hoy ya incluye otros movimientos).
        val latest = clientId == null || app.repo.paymentsOfClient(clientId).firstOrNull { it.status == CreditStatus.OK }?.number == number
        val ok = rows.all { it.status == CreditStatus.OK }
        value = R(rows, sales.firstOrNull()?.clientName ?: "Cliente", sales.associate { it.id to it.number }, balance,
            if (latest && ok) balance + rows.sumOf { it.amount } else null)
    }
    var askVoid by remember { mutableStateOf(false) }
    var reason by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Recibo #${number.toString().padStart(4, '0')}", subtitle = data?.let { "${it.name} · ${Time.dateTime(it.rows.first().createdAt)}" }, onBack = { app.back() })
        val d = data ?: return@Column
        val ticket = Ticket.forCreditPayment(s, d.rows, d.name, d.numbers, d.balance, d.previous)
        val voided = d.rows.all { it.status == CreditStatus.VOID }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (voided) AppCard(color = AppTheme.extra.dangerSoft) { Text("Este recibo está anulado: lo abonado volvió a la cuenta del cliente.", color = AppTheme.extra.danger, fontWeight = FontWeight.SemiBold) }
            Surface(shape = RoundedCornerShape(8.dp), color = androidx.compose.ui.graphics.Color.White, shadowElevation = 2.dp, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                TicketPreview(ticket, Modifier.padding(horizontal = 14.dp, vertical = 16.dp), rememberTicketLogo(s))
            }
        }
        Surface(shadowElevation = 8.dp) {
            Row(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { app.print(ticket) { app.open(Screen.Settings) } }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(6.dp)); Text("Imprimir")
                }
                if (!voided && app.can(Permission.VOID_SALES)) OutlinedButton(onClick = { askVoid = true }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("Anular recibo", color = AppTheme.extra.danger)
                }
            }
        }
    }
    if (askVoid) AlertDialog(
        onDismissRequest = { askVoid = false },
        title = { Text("Anular el recibo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Lo abonado vuelve a deberse. Si fue en efectivo de otro día, sale de la caja de hoy.", fontSize = 13.sp)
                TextInput(reason, { reason = it }, "Motivo")
            }
        },
        confirmButton = {
            TextButton(enabled = reason.isNotBlank(), onClick = {
                scope.launch { runCatching { app.repo.voidCreditPayment(number, reason) }.onSuccess { askVoid = false; app.toast("Recibo anulado") }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }) { Text("Anular", color = AppTheme.extra.danger) }
        },
        dismissButton = { TextButton(onClick = { askVoid = false }) { Text("Cancelar") } },
    )
}

/** Límite de crédito de un cliente (0 = sin crédito). */
@Composable
fun CreditLimitDialog(client: Client, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var limit by remember { mutableStateOf<Long?>(client.creditLimit.takeIf { it > 0 }) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Crédito de ${client.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Lo máximo que te puede deber entre todas sus ventas a crédito. Déjalo en 0 para no venderle a crédito.", fontSize = 13.sp, color = AppTheme.extra.muted)
                MoneyInput(limit, { limit = it }, "Límite de crédito")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(500_000L, 1_000_000L, 2_500_000L).forEach { v ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = limit == v, onClick = { limit = v }, label = { Text(Money.format(v, sym)) }, shape = RoundedCornerShape(10.dp))
                    }
                }
            }
        },
        confirmButton = {
            val saving = com.vitrinapos.ui.components.rememberSaving()
            Button(onClick = {
                if (saving) return@Button
                scope.launch {
                    runCatching { app.repo.setCreditLimit(client, limit ?: 0) }
                        .onSuccess { app.toast(if ((limit ?: 0) > 0) "Crédito aprobado" else "Sin crédito"); onDone() }
                        .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            }) { com.vitrinapos.ui.components.SavingLabel("Guardar", saving) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

/** Crédito en la ficha del cliente: lo que debe, su límite, ventas pendientes y abonos. */
@Composable
fun ClientCreditSection(client: Client) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val payments by app.repo.recentCreditPayments.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    data class C(val open: List<Sale>, val paid: List<CreditPayment>)
    val data by produceState(C(emptyList(), emptyList()), client.id, payments, recent) {
        value = C(app.repo.salesOfClient(client.id).filter { it.balance > 0 && it.status == com.vitrinapos.data.SaleStatus.OK }, app.repo.paymentsOfClient(client.id))
    }
    var pay by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf(false) }
    var editLimit by remember { mutableStateOf(false) }
    val owed = data.open.sumOf { it.balance }
    val canSetLimit = app.can(Permission.SELL_CREDIT) && app.can(Permission.CLIENTS)
    if (client.creditLimit <= 0 && owed == 0L && data.paid.isEmpty()) {
        if (canSetLimit) OutlinedButton(onClick = { editLimit = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Rounded.AccountBalanceWallet, null); Spacer(Modifier.width(6.dp)); Text("Darle crédito")
        }
        if (editLimit) CreditLimitDialog(client) { editLimit = false }
        return
    }
    SectionTitle("Crédito")
    AppCard(color = if (data.open.any { overdueDays(it) > 0 }) AppTheme.extra.dangerSoft else androidx.compose.material3.MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Debe", fontSize = 12.sp, color = AppTheme.extra.muted)
                // En el celular, junto al límite, la cifra se achica en vez de partirse en dos líneas.
                com.vitrinapos.ui.components.FitText(Money.format(owed, sym), 24.sp, fontWeight = FontWeight.Bold, color = if (owed > 0) AppTheme.extra.danger else AppTheme.extra.ok, minSize = 16.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(if (client.creditLimit > 0) "Límite ${Money.format(client.creditLimit, sym)}" else "Sin crédito", fontSize = 13.sp, color = AppTheme.extra.muted)
                if (client.creditLimit > 0) Text("Disponible ${Money.format((client.creditLimit - owed).coerceAtLeast(0), sym)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.ok)
                if (canSetLimit) TextButton(onClick = { editLimit = true }, contentPadding = PaddingValues(0.dp)) { Text("Cambiar límite", fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (owed > 0 && app.can(Permission.COLLECT)) Button(onClick = { pay = true }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Rounded.AccountBalanceWallet, null); Spacer(Modifier.width(6.dp)); Text("Registrar abono")
            }
            if (owed > 0 && app.can(Permission.COLLECT) && (app.graph.cloud != null || PayPreview.on) && com.vitrinapos.data.Payments.linksOn(app.settings)) OutlinedButton(
                onClick = { link = true }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
            ) { Text("Enviar enlace de pago") }
            if (client.creditLimit > owed && app.can(Permission.SELL_CREDIT)) OutlinedButton(
                onClick = { app.cartClient = client; app.cartPayMethod = PaymentMethods.CREDIT; app.selectTab(Screen.Pos) },
                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
            ) { Text("Venderle a crédito") }
        }
    }
    if (link) PayLinkDialog(PayLinkDraft(
        com.vitrinapos.data.Payments.TO_RECEIVABLE, client.id, null, client.name, client.phone,
        "Saldo pendiente" + data.open.take(3).joinToString(" y ", prefix = " · ") { it.label }.takeIf { data.open.isNotEmpty() }.orEmpty(),
        data.open.joinToString("\n") { "${it.label}|${it.balance}" }, owed, null, "${client.name} · debe ${Money.format(owed, sym)}",
    )) { link = false }
    if (data.open.isNotEmpty()) AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        data.open.forEachIndexed { i, sale ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    TextButton(onClick = { app.open(Screen.SaleDetail(sale.id)) }, contentPadding = PaddingValues(0.dp)) {
                        Text("${sale.label} · ${Time.date(sale.createdAt)}", fontWeight = FontWeight.SemiBold)
                    }
                    Text("De ${Money.format(sale.total, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Money.format(sale.balance, sym), fontWeight = FontWeight.Bold)
                    DuePill(sale)
                }
            }
        }
    }
    val paidOk = data.paid.groupBy { it.number }.entries.take(10)
    if (paidOk.isNotEmpty()) {
        SectionTitle("Abonos")
        AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            paidOk.forEachIndexed { i, (n, rows) ->
                if (i > 0) Divider()
                val voided = rows.all { it.status == CreditStatus.VOID }
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        TextButton(onClick = { app.open(Screen.CreditReceipt(n)) }, contentPadding = PaddingValues(0.dp)) {
                            Text("Recibo #${n.toString().padStart(4, '0')}", fontWeight = FontWeight.SemiBold)
                        }
                        Text("${Time.dateTime(rows.first().createdAt)} · ${rows.first().method}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    if (voided) Pill("Anulado", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                    Spacer(Modifier.width(8.dp))
                    Text(Money.format(rows.sumOf { it.amount }, sym), fontWeight = FontWeight.Bold, color = if (voided) AppTheme.extra.muted else AppTheme.extra.ok)
                }
            }
        }
    }
    if (pay) CreditPaymentDialog(client.id, client.name, null, owed) { n -> pay = false; if (n != null) app.open(Screen.CreditReceipt(n)) }
    if (editLimit) CreditLimitDialog(client) { editLimit = false }
}

/** Crédito en el detalle de una venta: lo que falta, el vencimiento y sus abonos. */
@Composable
fun SaleCreditCard(sale: Sale) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    if (sale.paymentMethod != PaymentMethods.CREDIT) return
    val payments by app.repo.recentCreditPayments.collectAsState()
    val rows by produceState(emptyList<CreditPayment>(), sale.id, payments) { value = app.repo.paymentsOfSale(sale.id) }
    val fresh by produceState(sale, sale.id, payments) { value = app.repo.saleById(sale.id) ?: sale }
    var pay by remember { mutableStateOf(false) }
    val voided = sale.status == com.vitrinapos.data.SaleStatus.VOID
    AppCard(color = if (!voided && overdueDays(fresh) > 0) AppTheme.extra.dangerSoft else androidx.compose.material3.MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Venta a crédito", fontWeight = FontWeight.Bold)
                Text(if (fresh.balance > 0) "Falta ${Money.format(fresh.balance, sym)} de ${Money.format(fresh.total, sym)}" else if (voided) "Anulada" else "Pagada completa",
                    fontSize = 13.sp, color = if (fresh.balance > 0) AppTheme.extra.danger else AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
            }
            if (fresh.balance > 0 && !voided) DuePill(fresh)
        }
        rows.forEach { r ->
            KeyValue(
                "${if (r.note == "Abono inicial") "Abono inicial" else "Recibo #${r.number}"} · ${Time.shortDate(r.createdAt)} · ${r.method}" +
                    if (r.status == CreditStatus.VOID) " · anulado" else "",
                Money.format(r.amount, sym),
            )
        }
        if (fresh.balance > 0 && !voided && sale.id > 0 && app.can(Permission.COLLECT)) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = { pay = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("Registrar abono") }
        }
    }
    if (pay) CreditPaymentDialog(sale.clientId, sale.clientName, sale.id, fresh.balance) { n -> pay = false; if (n != null) app.open(Screen.CreditReceipt(n)) }
}
