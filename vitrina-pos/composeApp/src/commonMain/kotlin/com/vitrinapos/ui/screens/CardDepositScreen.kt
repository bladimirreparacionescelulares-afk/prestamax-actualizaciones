package com.vitrinapos.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Banks
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.db.BankMove
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

// ================= Caja y bancos (Fase 2): llegó el depósito de las tarjetas =================

/** "del 6 al 8 dic" (o "del 8 dic"). */
private fun range(moves: List<BankMove>): String {
    if (moves.isEmpty()) return ""
    val a = moves.minOf { it.createdAt }; val b = moves.maxOf { it.createdAt }
    if (Time.startOfDay(a) == Time.startOfDay(b)) return "del ${Time.shortDate(a)}"
    val sameMonth = Time.local(a).monthNumber == Time.local(b).monthNumber
    return "del ${if (sameMonth) Time.local(a).dayOfMonth.toString() else Time.shortDate(a)} al ${Time.shortDate(b)}"
}

/**
 * "Tarjetas por depositar": lo cobrado con tarjeta que el procesador (Azul) todavía no ha depositado, y registrar su
 * depósito: los cobros que llegaron, la comisión (por ciento, se guarda en la cuenta), el ITBIS de la comisión (18 %),
 * la retención y lo que llegó al banco. Si llegó otro monto, la diferencia queda como comisión.
 */
@Composable
fun CardDepositScreen(id: Long, wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val accounts by app.repo.bankAccounts.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val cards = accounts.firstOrNull { it.id == id }
    val banks = accounts.filter { it.kind == Banks.BANK && it.active == 1L }
    var tick by remember { mutableIntStateOf(0) }
    val pending by produceState<List<BankMove>?>(null, id, tick, recent) { value = app.repo.unsettledCards(id) }
    val history by produceState(emptyList<com.vitrinapos.db.CardSettle>(), id, tick) { value = app.repo.recentSettles(id) }
    var picked by remember { mutableStateOf<Set<Long>?>(null) }
    LaunchedEffect(pending) { if (picked == null && pending != null) picked = pending!!.map { it.id }.toSet() }
    var pctText by remember(cards?.id) { mutableStateOf((cards?.feePct?.takeIf { it > 0 } ?: Banks.DEFAULT_FEE_PCT).let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() }) }
    var retention by remember { mutableStateOf<Long?>(0) }
    var arrived by remember { mutableStateOf<Long?>(null) }
    var edited by remember { mutableStateOf(false) }
    var bank by remember { mutableStateOf(banks.firstOrNull { it.isDefault == 1L } ?: banks.firstOrNull()) }
    var processor by remember(cards?.id) { mutableStateOf(cards?.processor?.ifBlank { null } ?: "Azul") }
    var doc by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val chosen = pending.orEmpty().filter { it.id in picked.orEmpty() }
    val gross = chosen.sumOf { it.amount }
    val pct = pctText.replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 20.0) ?: 0.0
    val expected = Banks.settle(gross, pct, retention ?: 0)
    // Mientras no se escriba otro monto, "Llegó al banco" sigue el cálculo.
    LaunchedEffect(expected.net) { if (!edited) arrived = expected.net }
    val s = Banks.settle(gross, pct, retention ?: 0, arrived ?: expected.net)
    val problem = when {
        chosen.isEmpty() -> "Marca los cobros que llegaron"
        gross <= 0 -> "Los cobros marcados no suman nada"
        bank == null -> "Agrega la cuenta de banco donde llegan los depósitos"
        (arrived ?: 0) <= 0 -> "Escribe cuánto llegó al banco"
        s.fee < 0 -> "Llegó más de lo cobrado: revisa el monto"
        else -> null
    }

    @Composable
    fun summary(modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Registrar depósito de ${processor.ifBlank { "las tarjetas" }}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        AppCard {
            SettleLine("Cobros ${range(chosen)} (${chosen.size})", Money.format(gross, sym), bold = true)
            SettleLine("Comisión (${pctText.ifBlank { "0" }} %)", "−" + Money.format(s.fee, sym).removePrefix(sym).trim(), ex.danger)
            SettleLine("ITBIS de la comisión", "−" + Money.format(s.feeTax, sym).removePrefix(sym).trim(), ex.danger)
            SettleLine("Retención (si aplica)", "−" + Money.format(s.retention, sym).removePrefix(sym).trim(), ex.danger)
            Divider()
            SettleLine("Llegó al banco", Money.format(s.net, sym), big = true)
            if (s.diff != 0L && s.fee >= 0) Text(
                if (s.diff > 0) "Llegaron ${Money.format(s.diff, sym)} menos de lo calculado: esa diferencia queda como comisión."
                else "Llegaron ${Money.format(-s.diff, sym)} más de lo calculado: la comisión baja.", fontSize = 12.sp, color = ex.warn,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(pctText, { pctText = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5); edited = false }, "Comisión (%)", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
            MoneyInput(retention, { retention = it; edited = false }, "Retención", Modifier.weight(1f))
        }
        MoneyInput(arrived, { arrived = it; edited = true }, "Llegó al banco")
        Text("Si llegó otro monto, escríbelo y la diferencia queda como comisión.", fontSize = 12.sp, color = ex.muted)
        if (banks.isEmpty()) Text("Agrega primero la cuenta de banco en Caja y bancos.", color = ex.danger, fontSize = 13.sp)
        else DropdownField("Al banco", bank, banks, { Banks.short(it) }, { bank = it ?: bank }, noneLabel = null)
        Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Procesador", fontSize = 12.sp, color = ex.muted)
            listOf("Azul", "CardNet", "Visanet").forEach { p -> FlatFilterChip(selected = processor == p, onClick = { processor = p }, label = { Text(p, fontSize = 12.sp) }) }
        }
        TextInput(doc, { doc = it.take(40) }, "Referencia del depósito (opcional)")
        problem?.takeIf { chosen.isNotEmpty() || pending?.isNotEmpty() == true }?.let { Text(it, fontSize = 12.sp, color = ex.danger) }
        Button(
            onClick = {
                val b = bank ?: return@Button
                busy = true
                scope.launch {
                    runCatching { app.repo.settleCards(id, b.id, chosen, pct, s, processor, doc) }
                        .onSuccess {
                            app.toast("Depósito registrado: ${Money.format(s.net, sym)} a ${Banks.short(b)}")
                            busy = false; picked = null; arrived = null; edited = false; retention = 0; doc = ""; tick++
                        }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo registrar"); tick++ }
                }
            },
            enabled = !busy && problem == null,
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Registrar depósito", fontWeight = FontWeight.Bold) }
    }

    @Composable
    fun charges(modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val list = pending.orEmpty()
        SectionTitle("Cobros por depositar", action = if (list.isEmpty()) null else if (picked.orEmpty().size == list.size) "Quitar todos" else "Marcar todos",
            onAction = { picked = if (picked.orEmpty().size == list.size) emptySet() else list.map { it.id }.toSet() })
        if (pending == null) Text("Cargando…", color = ex.muted)
        else if (list.isEmpty()) AppCard { Text("No hay cobros con tarjeta por depositar.", color = ex.muted) }
        else AppCard(padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            list.groupBy { Time.startOfDay(it.createdAt) }.entries.sortedByDescending { it.key }.forEachIndexed { gi, (day, ms) ->
                if (gi > 0) Divider()
                val all = ms.all { it.id in picked.orEmpty() }
                Row(Modifier.fillMaxWidth().clickable { picked = if (all) picked.orEmpty() - ms.map { it.id }.toSet() else picked.orEmpty() + ms.map { it.id } }
                    .padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(all, { picked = if (all) picked.orEmpty() - ms.map { it.id }.toSet() else picked.orEmpty() + ms.map { it.id } })
                    Text("${Time.relativeDay(day)} · ${ms.size} ${if (ms.size == 1) "cobro" else "cobros"}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Text(Money.format(ms.sumOf { it.amount }, sym), fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
                }
                ms.forEach { m ->
                    val on = m.id in picked.orEmpty()
                    Row(Modifier.fillMaxWidth().clickable { picked = if (on) picked.orEmpty() - m.id else picked.orEmpty() + m.id }.padding(start = 28.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { picked = if (on) picked.orEmpty() - m.id else picked.orEmpty() + m.id })
                        Text(m.note.substringBefore(" · ").ifBlank { Banks.kindLabel(m.kind) } + " · ${Time.time(m.createdAt)}", Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Money.format(m.amount, sym), fontSize = 13.sp, color = if (m.amount < 0) ex.danger else MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(end = 8.dp))
                    }
                }
            }
        }
        if (history.isNotEmpty()) {
            SectionTitle("Depósitos anteriores")
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                history.forEachIndexed { i, h ->
                    if (i > 0) Divider()
                    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val moved = h.status == Banks.MOVED
                        val to = accounts.firstOrNull { it.id == h.bankId }?.let { Banks.short(it) }
                        Column(Modifier.weight(1f)) {
                            Text("${Time.relativeDay(h.createdAt)} · ${if (moved) "Movido" else h.processor.ifBlank { "Tarjetas" }} · ${h.count} ${if (h.count == 1L) "cobro" else "cobros"}",
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (moved) listOfNotNull(to?.let { "A $it" } ?: "Mover entre cuentas", "cobros por ${Money.format(h.gross, sym)}".takeIf { h.gross != h.net }).joinToString(" · ")
                                else "Cobrado ${Money.format(h.gross, sym)} · comisión ${Money.format(h.fee + h.feeTax + h.retention, sym)}", fontSize = 12.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text(Money.format(h.net, sym), fontWeight = FontWeight.Bold, color = ex.ok)
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(cards?.name ?: "Tarjetas por depositar", onBack = { app.back() })
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = if (wide) 1180.dp else 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val all = pending.orEmpty()
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Por depositar", fontSize = 12.sp, color = ex.muted)
                        Text(Money.format(all.sumOf { it.amount }, sym), fontSize = 26.sp, fontWeight = FontWeight.Black, maxLines = 1)
                    }
                    Pill("${all.size} ${if (all.size == 1) "cobro" else "cobros"}", ex.warn, ex.warnSoft)
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                charges(Modifier.weight(1.1f))
                summary(Modifier.weight(1f))
            } else {
                summary(Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                charges(Modifier.fillMaxWidth())
            }
        }
    }
}

/** Una línea del desglose: el concepto a la izquierda y el monto a la derecha. */
@Composable
private fun SettleLine(label: String, value: String, color: androidx.compose.ui.graphics.Color? = null, bold: Boolean = false, big: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = if (big) 16.sp else 14.sp, fontWeight = if (big) FontWeight.Bold else FontWeight.Normal,
            color = if (big) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted, maxLines = 2)
        Spacer(Modifier.width(8.dp))
        Text(value, fontSize = if (big) 17.sp else 14.sp, fontWeight = if (big || bold) FontWeight.Bold else FontWeight.SemiBold,
            color = color ?: MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}
