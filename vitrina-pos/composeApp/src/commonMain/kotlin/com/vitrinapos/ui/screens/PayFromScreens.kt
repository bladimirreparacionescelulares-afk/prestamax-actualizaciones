package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Accounting
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.Money
import com.vitrinapos.data.MoneyOverview
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchHorizontalScroll

// ================= Caja y bancos (Fase 2): ¿de dónde sale el dinero? =================

/**
 * De dónde sale un pago: la caja de este equipo (como siempre), un banco (con su forma y la referencia o el número de
 * cheque) u "otra forma" (se pagó por fuera y no se anota en ninguna cuenta, como antes).
 */
data class PayChoice(
    val kind: String = CASH,
    val accountId: Long? = null,
    val form: String = Banks.FORM_TRANSFER,
    val ref: String = "",
    /** Con "otra forma": cómo se pagó (para las cuentas por pagar). */
    val otherMethod: String = PaymentMethods.TRANSFER,
) {
    val fromCash get() = kind == CASH
    val bank: PayFrom? get() = if (kind == BANK && accountId != null) PayFrom(accountId, form, ref.trim()) else null

    companion object {
        const val CASH = "CAJA"
        const val BANK = "BANCO"
        const val OTHER = "OTRO"
    }
}

/**
 * Lo que sale primero: la caja abierta si [preferCash]; si no, el banco predeterminado; sin bancos, "otra forma" (como
 * se pagaba antes) o la caja. Quien no tiene "Caja y bancos" no ve los bancos.
 */
@Composable
fun rememberPayChoice(preferCash: Boolean = true, allowOther: Boolean = true): androidx.compose.runtime.MutableState<PayChoice> {
    val app = LocalAppState.current
    return remember {
        val open = app.repo.openCash.value != null
        val banks = if (app.can(Permission.BANKS)) app.repo.bankAccounts.value.filter { it.kind == Banks.BANK && it.active == 1L } else emptyList()
        val bank = banks.firstOrNull { it.isDefault == 1L } ?: banks.firstOrNull()
        mutableStateOf(
            when {
                preferCash && open -> PayChoice(PayChoice.CASH)
                bank != null -> PayChoice(PayChoice.BANK, bank.id)
                allowOther -> PayChoice(PayChoice.OTHER)
                else -> PayChoice(PayChoice.CASH)
            },
        )
    }
}

/**
 * "Pagar desde": la caja y cada banco con su saldo; con un banco, la forma (Transferencia, Cheque o Débito) y la
 * referencia. Si en el banco no alcanza según Vitrina, avisa pero deja pagar (el banco puede ir adelantado: lo pone al
 * día el cuadre con el estado de cuenta). En la caja sí tiene que alcanzar.
 */
@Composable
fun PayFromPicker(
    amount: Long,
    choice: PayChoice,
    onChange: (PayChoice) -> Unit,
    title: String = "Pagar desde",
    allowCash: Boolean = true,
    allowOther: Boolean = true,
    otherLabel: String = "Otra forma (por fuera)",
    otherMethods: List<String> = emptyList(),
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val open by app.repo.openCash.collectAsState()
    val accounts by app.repo.bankAccounts.collectAsState()
    val canBanks = app.can(Permission.BANKS)
    val banks = if (canBanks) accounts.filter { it.kind == Banks.BANK && it.active == 1L } else emptyList()
    val ov by produceState<MoneyOverview?>(null, accounts, open) { value = app.repo.moneyOverview() }
    val inCash by produceState<Long?>(null, open) { value = open?.let { app.repo.expectedCash(it) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        if (allowCash) SourceRow(
            selected = choice.kind == PayChoice.CASH, enabled = open != null, kind = Banks.CASH, index = 0,
            name = app.repo.localDeviceName.let { n -> if (n.contains("caja", true)) n else "Caja · $n" }, amount = if (open == null) "cerrada" else inCash?.let { Money.format(it, sym) } ?: "…",
        ) { onChange(choice.copy(kind = PayChoice.CASH)) }
        banks.forEachIndexed { i, b ->
            SourceRow(
                selected = choice.kind == PayChoice.BANK && choice.accountId == b.id, enabled = true, kind = Banks.BANK, index = i,
                name = shortName(b), amount = ov?.accounts?.firstOrNull { it.id == b.id }?.balance?.let { Money.format(it, sym) } ?: "…",
            ) { onChange(choice.copy(kind = PayChoice.BANK, accountId = b.id)) }
        }
        if (allowOther) SourceRow(
            selected = choice.kind == PayChoice.OTHER, enabled = true, kind = PayChoice.OTHER, index = 0, name = otherLabel, amount = "",
        ) { onChange(choice.copy(kind = PayChoice.OTHER)) }
        if (!canBanks && accounts.any { it.kind == Banks.BANK && it.active == 1L })
            Text("Para pagar desde un banco hace falta el permiso “Caja y bancos”.", fontSize = 12.sp, color = ex.muted)
        when (choice.kind) {
            PayChoice.CASH -> {
                if (open == null) Text("La caja de este equipo está cerrada: ábrela para pagar en efectivo.", fontSize = 12.sp, color = ex.danger)
                else if (inCash != null && amount > inCash!!) Text("En la caja solo hay ${Money.format(inCash!!, sym)}.", fontSize = 12.sp, color = ex.danger)
                else Text("El efectivo sale de la caja y cuenta en el cierre.", fontSize = 12.sp, color = ex.muted)
            }
            PayChoice.BANK -> {
                Text("Forma", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.muted)
                Segmented(Banks.forms, choice.form) { onChange(choice.copy(form = it)) }
                TextInput(choice.ref, { onChange(choice.copy(ref = it.take(40))) }, if (choice.form == Banks.FORM_CHECK) "Número de cheque" else "Referencia o número de cheque",
                    placeholder = if (choice.form == Banks.FORM_CHECK) "000123" else "TRF-889120")
                val b = banks.firstOrNull { it.id == choice.accountId }
                val have = ov?.accounts?.firstOrNull { it.id == choice.accountId }?.balance
                if (b != null && have != null && amount > have) Text(
                    "Según Vitrina en ${Banks.short(b)} hay ${Money.format(have, sym)}. Se paga igual: el saldo queda en negativo hasta que cuadres con el estado de cuenta.",
                    fontSize = 12.sp, color = ex.warn,
                )
            }
            else -> {
                if (otherMethods.isNotEmpty()) Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    otherMethods.forEach { m -> FlatFilterChip(selected = choice.otherMethod == m, onClick = { onChange(choice.copy(otherMethod = m)) }, label = { Text(m) }, shape = RoundedCornerShape(10.dp)) }
                }
                Text("No sale de la caja ni de un banco de Vitrina (por ejemplo, lo pagó el dueño de su bolsillo).", fontSize = 12.sp, color = ex.muted)
            }
        }
    }
}

/** Una fila de "Pagar desde": el círculo, el ícono, el nombre y el saldo. La elegida, con borde y fondo suave. */
@Composable
private fun SourceRow(selected: Boolean, enabled: Boolean, kind: String, index: Int, name: String, amount: String, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val primary = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) primary else ex.line, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) primary else ex.muted, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(primary))
        }
        Spacer(Modifier.width(10.dp))
        if (kind == PayChoice.OTHER) Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.MoreHoriz, null, tint = ex.muted, modifier = Modifier.size(16.dp))
        } else KindTile(kind, index, size = 28)
        Spacer(Modifier.width(10.dp))
        // El nombre se achica (con "…") antes que el saldo, y siempre queda un espacio entre los dos.
        Text(name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else ex.muted)
        if (amount.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            Text(amount, fontWeight = FontWeight.Bold, fontSize = if (selected) 14.sp else 13.sp, maxLines = 1, softWrap = false,
                color = if (selected) MaterialTheme.colorScheme.onSurface else ex.muted)
        }
    }
}

/** Botones pegados en fila (como "Transferencia | Cheque | Débito"). */
@Composable
internal fun Segmented(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).border(1.dp, ex.line, RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surface)) {
        options.forEachIndexed { i, o ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(ex.line))
            Box(Modifier.weight(1f).fillMaxHeight().clickable { onSelect(o) }.background(if (o == selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .padding(vertical = 10.dp, horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Text(o, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1,
                    color = if (o == selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

// ---------- Anotar un gasto (de la caja o de un banco) ----------

/** Un gasto con su categoría: sale de la caja (como siempre) o de un banco. */
@Composable
fun ExpenseDialog(accountId: Long? = null, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val cats = Accounting.categories(app.settings)
    var amount by remember { mutableStateOf<Long?>(null) }
    var note by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    val start = rememberPayChoice(preferCash = accountId == null, allowOther = false)
    var choice by remember { mutableStateOf(if (accountId != null) PayChoice(PayChoice.BANK, accountId, Banks.FORM_DEBIT) else start.value) }
    var busy by remember { mutableStateOf(false) }
    Sheet(onDismiss, footer = {
        Button(
            onClick = {
                busy = true
                scope.launch {
                    runCatching {
                        val b = choice.bank
                        if (b != null) app.repo.bankEntry(b.accountId, amount ?: 0, note, category.orEmpty(), b.method, b.ref)
                        else app.repo.cashMove(CashMoveType.EXPENSE, amount ?: 0, note, category = category.orEmpty())
                    }.onSuccess { app.toast("Gasto anotado: ${Money.format(amount ?: 0, sym)}"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo anotar") }
                }
            },
            enabled = !busy && (amount ?: 0) > 0 && note.isNotBlank() && (choice.kind != PayChoice.CASH || app.repo.openCash.value != null),
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Pagar ${Money.format(amount ?: 0, sym)}", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }) {
        Text("Anotar un gasto", style = MaterialTheme.typography.titleLarge)
        MoneyInput(amount, { amount = it }, "Monto")
        TextInput(note, { note = it.take(120) }, "¿Qué se pagó? *", placeholder = "Cargo por manejo de cuenta, gasolina…")
        DropdownField("Categoría", category, cats, { it }, { category = it }, noneLabel = "Sin clasificar")
        PayFromPicker(amount ?: 0, choice, { choice = it }, allowCash = app.can(Permission.CASH), allowOther = false)
    }
}

// ---------- Sacar efectivo del banco para la caja ----------

/** Sacar efectivo de un banco: sale del banco y entra a la caja abierta de este equipo (cuenta en el cierre). */
@Composable
fun CashFromBankDialog(accountId: Long? = null, onDismiss: () -> Unit, initial: Long? = null, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val open by app.repo.openCash.collectAsState()
    val banks = app.repo.bankAccounts.collectAsState().value.filter { it.kind == Banks.BANK && it.active == 1L }
    val ov by produceState<MoneyOverview?>(null, banks) { value = app.repo.moneyOverview() }
    var account by remember { mutableStateOf(banks.firstOrNull { it.id == accountId } ?: banks.firstOrNull { it.isDefault == 1L } ?: banks.firstOrNull()) }
    var amount by remember { mutableStateOf(initial) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val have = ov?.accounts?.firstOrNull { it.id == account?.id }?.balance
    fun label(b: com.vitrinapos.db.BankAccount) = shortName(b) + (ov?.accounts?.firstOrNull { it.id == b.id }?.balance?.let { " · ${Money.format(it, sym)}" } ?: "")
    Sheet(onDismiss, footer = {
        Button(
            onClick = {
                val a = account ?: return@Button
                busy = true
                scope.launch {
                    runCatching { app.repo.cashFromBank(a.id, amount ?: 0, note) }
                        .onSuccess { app.toast("Listo: ${Money.format(amount ?: 0, sym)} entraron a la caja"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo anotar") }
                }
            },
            enabled = !busy && open != null && account != null && (amount ?: 0) > 0,
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Sacar ${Money.format(amount ?: 0, sym)}", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }) {
        Text("Sacar efectivo para la caja", style = MaterialTheme.typography.titleLarge)
        Text("Para tener cambio o pagar algo en efectivo.", fontSize = 13.sp, color = ex.muted)
        MoneyInput(amount, { amount = it }, "Monto")
        if (banks.isEmpty()) Text("Primero agrega una cuenta de banco en Caja y bancos.", color = ex.danger, fontSize = 13.sp)
        else DropdownField("Del banco", account, banks, ::label, { account = it ?: account }, noneLabel = null)
        if (have != null && (amount ?: 0) > have) Text("Según Vitrina en ese banco hay ${Money.format(have, sym)}. Se anota igual: revisa el saldo al cuadrar con el estado de cuenta.",
            fontSize = 12.sp, color = ex.warn)
        DropdownField("A la caja", open, listOfNotNull(open), { app.repo.localDeviceName.let { n -> if (n.contains("caja", true)) n else "Caja · $n" } + " (turno abierto)" }, {}, noneLabel = "La caja de este equipo está cerrada")
        if (open == null) Text("Abre la caja de este equipo para recibir el efectivo.", fontSize = 12.sp, color = ex.danger)
        TextInput(note, { note = it.take(80) }, "Nota (opcional)", placeholder = "Para cambio")
    }
}
