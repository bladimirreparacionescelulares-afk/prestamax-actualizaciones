package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.ClientCredits
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.db.Client
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

/**
 * Saldo a favor en la ficha del cliente: cuánto tiene, de dónde salió cada peso (cambio guardado, devolución, usado en
 * una venta…) y los botones "+ Dar saldo" y "Devolver en efectivo" (con el permiso "Saldo a favor de clientes").
 */
@Composable
fun ClientSaldoSection(client: Client) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val history by remember(client.id) { app.repo.clientCreditFlow(client.id) }.collectAsState(emptyList())
    val balance = history.sumOf { it.amount }
    val canManage = app.can(Permission.CLIENT_CREDIT)
    var give by remember { mutableStateOf(false) }
    var cashOut by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var showAll by remember(client.id) { mutableStateOf(false) }
    if (history.isEmpty() && !canManage) return
    val (blue, soft) = creditBlue()
    com.vitrinapos.ui.components.AppCard(Modifier.testTag("ficha-saldo")) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(soft).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Saldo a favor", Modifier.weight(1f), color = blue, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            com.vitrinapos.ui.components.FitText(Money.format(balance, sym), 22.sp, fontWeight = FontWeight.ExtraBold, color = blue, minSize = 15.sp)
        }
        if (history.isEmpty()) Text("Todavía no tiene saldo. Se le guarda al cobrar (el cambio), al devolverle algo o con “Dar saldo”.",
            fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
        val shown = if (showAll) history else history.take(8)
        shown.forEachIndexed { i, m ->
            if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.fillMaxWidth().clickable(enabled = m.saleId != null && m.saleId!! > 0) { m.saleId?.let { app.open(Screen.SaleDetail(it)) } }
                .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    // Lo quitado lleva su motivo a la vista: "Quitado · “Se puso por error”".
                    val removed = m.kind == ClientCredits.REMOVED
                    Text(listOfNotNull(ClientCredits.label(m.kind), m.saleNumber?.takeIf { it > 0 }?.let { "venta #$it" },
                        m.note.takeIf { removed && it.isNotBlank() }?.let { "“$it”" }).joinToString(" · "),
                        fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(Time.dateTime(m.createdAt), m.note.takeIf { !removed && it.isNotBlank() }, m.userName.takeIf { it.isNotBlank() }).joinToString(" · "),
                        fontSize = 11.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text((if (m.amount > 0) "+" else "−") + Money.plain(kotlin.math.abs(m.amount)), fontWeight = FontWeight.Bold,
                    color = if (m.amount > 0) AppTheme.extra.ok else AppTheme.extra.danger)
            }
        }
        if (history.size > 8 && !showAll) TextButton(onClick = { showAll = true }) { Text("Ver todo (${history.size})") }
        if (canManage) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { give = true }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("+ Dar saldo", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok)
                }
                OutlinedButton(onClick = { cashOut = true }, enabled = balance > 0, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                    Text("Devolver en efectivo", fontWeight = FontWeight.Bold, color = if (balance > 0) AppTheme.extra.ok else AppTheme.extra.muted, maxLines = 2,
                        lineHeight = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            // Quitar saldo (se puso por error, se le devolvió por fuera, venció): no toca la caja.
            if (balance > 0) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { remove = true }, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("saldo-quitar"), shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.extra.danger.copy(alpha = 0.45f))) {
                    Text("− Quitar saldo", fontWeight = FontWeight.Bold, color = AppTheme.extra.danger)
                }
            }
        }
    }
    if (give) SaldoDialog(client, balance, cash = false) { give = false }
    if (cashOut) SaldoDialog(client, balance, cash = true) { cashOut = false }
    if (remove) RemoveSaldoDialog(client, balance) { remove = false }
}

/**
 * "Quitar saldo a favor": cuánto (Todo u otra cantidad, nunca más de lo que tiene) y el motivo (obligatorio, con atajos).
 * No sale dinero de la caja; queda en el historial del cliente y en la actividad con el nombre de quien lo quitó.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun RemoveSaldoDialog(client: Client, balance: Long, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var amount by remember { mutableStateOf<Long?>(balance.takeIf { it > 0 }) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val tooMuch = (amount ?: 0) > balance
    val ok = (amount ?: 0) > 0 && !tooMuch && note.isNotBlank() && !busy
    val ex = AppTheme.extra
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = {
            Column {
                Text("Quitar saldo a favor")
                Text("${client.name} · tiene ${Money.format(balance, sym)}", fontSize = 13.sp, color = ex.muted)
            }
        },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MoneyInput(amount, { amount = it }, "Cuánto quitar", Modifier.fillMaxWidth().testTag("quitar-monto"),
                    error = if (tooMuch) "Solo tiene ${Money.format(balance, sym)}" else null)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.vitrinapos.ui.components.FlatFilterChip(selected = amount == balance, onClick = { amount = balance }, label = { Text("Todo", fontWeight = FontWeight.Bold) },
                        shape = RoundedCornerShape(50))
                    com.vitrinapos.ui.components.FlatFilterChip(selected = amount != balance, onClick = { if (amount == balance) amount = null }, label = { Text("Otra cantidad", fontWeight = FontWeight.Bold) },
                        shape = RoundedCornerShape(50))
                }
                TextInput(note, { note = it.take(200) }, "Motivo (obligatorio)", Modifier.fillMaxWidth().testTag("quitar-motivo"),
                    placeholder = "Se puso por error en la venta #0012")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ClientCredits.removeReasons.forEach { r ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = note == r, onClick = { note = r }, label = { Text(r, fontWeight = FontWeight.SemiBold) },
                            shape = RoundedCornerShape(50))
                    }
                }
                Text("No sale dinero de la caja. Queda anotado en el historial del cliente y en la actividad, con tu nombre.",
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(12.dp),
                    color = ex.warn, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 17.sp)
                Button(enabled = ok, onClick = {
                    busy = true
                    scope.launch {
                        runCatching { app.repo.removeClientCredit(client.id, amount ?: 0, note) }
                            .onSuccess { app.toast("Saldo quitado"); onDone() }
                            .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                    }
                }, shape = RoundedCornerShape(12.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = ex.danger, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("quitar-ok")) {
                    com.vitrinapos.ui.components.SavingLabel("Quitar ${Money.format(amount?.takeIf { it > 0 && !tooMuch } ?: 0, sym)}", busy)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone, enabled = !busy) { Text("Cancelar") } },
    )
}

/** "+ Dar saldo" (monto y motivo) o "Devolver en efectivo" (hasta lo que tiene; sale de la caja de este equipo). */
@Composable
internal fun SaldoDialog(client: Client, balance: Long, cash: Boolean, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var amount by remember { mutableStateOf<Long?>(if (cash && balance > 0) balance else null) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val tooMuch = cash && (amount ?: 0) > balance
    val ok = (amount ?: 0) > 0 && !tooMuch && (cash || note.isNotBlank()) && !busy
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text(if (cash) "Devolver en efectivo" else "Dar saldo a favor") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (cash) "${client.name} tiene ${Money.format(balance, sym)}. El efectivo sale de la caja abierta de este equipo y se ve en el cierre."
                    else "Queda en el saldo de ${client.name} para su próxima compra. No entra dinero a la caja.", fontSize = 13.sp, color = AppTheme.extra.muted)
                MoneyInput(amount, { amount = it }, "Monto", Modifier.fillMaxWidth().testTag("saldo-monto"), error = if (tooMuch) "Tiene ${Money.format(balance, sym)}" else null)
                TextInput(note, { note = it }, if (cash) "Nota (opcional)" else "Motivo *", Modifier.fillMaxWidth().testTag("saldo-nota"),
                    placeholder = if (cash) null else "Compensación, regalo, error en una venta…")
                if (!cash && (amount ?: 0) > 0) Text("Tendrá ${Money.format(balance + (amount ?: 0), sym)}", fontSize = 13.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                busy = true
                scope.launch {
                    runCatching {
                        if (cash) app.repo.cashOutClientCredit(client.id, amount ?: 0, note) else app.repo.giveClientCredit(client.id, amount ?: 0, note)
                    }.onSuccess {
                        app.toast(if (cash) "Saldo devuelto en efectivo" else "Saldo a favor guardado")
                        onDone()
                    }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                }
            }, shape = RoundedCornerShape(12.dp)) { com.vitrinapos.ui.components.SavingLabel(if (cash) "Devolver" else "Dar saldo", busy) }
        },
        dismissButton = { TextButton(onClick = onDone, enabled = !busy) { Text("Cancelar") } },
    )
}
