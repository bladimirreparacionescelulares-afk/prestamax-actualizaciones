package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.RequestQuote
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Banks
import com.vitrinapos.data.Money
import com.vitrinapos.data.MoneyAccount
import com.vitrinapos.data.MoneyOverview
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.TransferCheck
import com.vitrinapos.db.BankAccount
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Caja y bancos (Fase 1) =================

/** Colores suaves de cada tipo de cuenta (como en la maqueta): verde la caja, azul los bancos, ámbar las tarjetas. */
internal fun tileColors(kind: String, index: Int, dark: Boolean): Pair<Color, Color> = when (kind) {
    Banks.CASH -> Color(0xFF1E9E6A) to Color(if (dark) 0xFF1F3A32 else 0xFFE3F6EC)
    Banks.CARDS -> Color(0xFFC98A06) to Color(if (dark) 0xFF3A3018 else 0xFFFFF3D6)
    else -> if (index % 2 == 0) Color(0xFF2F6FD6) to Color(if (dark) 0xFF1E2A3F else 0xFFE5EEFC)
        else Color(0xFF8A4FC8) to Color(if (dark) 0xFF2E2240 else 0xFFF1E8FB)
}

internal fun kindIcon(kind: String): ImageVector = when (kind) {
    Banks.CASH -> Icons.Rounded.Payments
    Banks.CARDS -> Icons.Rounded.CreditCard
    else -> Icons.Rounded.AccountBalance
}

fun methodIcon(method: String): ImageVector = when (method) {
    PaymentMethods.CASH -> Icons.Rounded.Payments
    PaymentMethods.CARD -> Icons.Rounded.CreditCard
    PaymentMethods.TRANSFER -> Icons.Rounded.AccountBalance
    else -> Icons.Rounded.RequestQuote
}

@Composable
internal fun KindTile(kind: String, index: Int = 0, icon: ImageVector = kindIcon(kind), size: Int = 42) {
    val (fg, bg) = tileColors(kind, index, AppTheme.extra.isDark)
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = fg, modifier = Modifier.size((size * 0.52).dp))
    }
}

/** Datos de la pantalla: se vuelven a leer cuando cambia algo (una venta, una cuenta, la caja, una transferencia). */
@Composable
private fun rememberOverview(tick: Int): Triple<MoneyOverview?, List<TransferCheck>, List<TransferCheck>> {
    val app = LocalAppState.current
    val pending by app.repo.pendingTransfers.collectAsState()
    val accounts by app.repo.bankAccounts.collectAsState()
    val open by app.repo.openCash.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val missing by app.repo.missingTransferSales.collectAsState()
    var clock by remember { mutableIntStateOf(0) }
    // Las cajas de otros equipos cambian sin que este se entere al momento: se revisa cada medio minuto.
    LaunchedEffect(Unit) { while (true) { delay(30_000); clock++ } }
    val ov by produceState<MoneyOverview?>(null, tick, pending, accounts, open, recent, missing, clock) { value = app.repo.moneyOverview() }
    val checks by produceState(emptyList<TransferCheck>(), tick, pending, accounts, recent) { value = app.repo.transferChecks(Banks.PENDING) }
    val lost by produceState(emptyList<TransferCheck>(), tick, pending, missing) { value = app.repo.transferChecks(Banks.MISSING) }
    return Triple(ov, checks, lost)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BanksScreen(wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val canBanks = app.can(Permission.BANKS)
    var tick by remember { mutableIntStateOf(0) }
    val (ov, checks, lost) = rememberOverview(tick)
    var deposit by remember { mutableStateOf(false) }
    var move by remember { mutableStateOf<Long?>(null) }
    var moving by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<BankAccount?>(null) }
    var creating by remember { mutableStateOf(false) }
    var missingOf by remember { mutableStateOf<TransferCheck?>(null) }
    var resolveOf by remember { mutableStateOf<TransferCheck?>(null) }
    var withdraw by remember { mutableStateOf(false) }
    var expense by remember { mutableStateOf(false) }
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    fun confirm(c: TransferCheck) = scope.launch {
        runCatching { app.repo.checkTransfer(c.move.id, Banks.CONFIRMED) }
            .onSuccess { tick++; app.toast("Transferencia confirmada") }.onFailure { app.toast(it.message ?: "No se pudo confirmar") }
    }
    val accounts = ov?.accounts.orEmpty().filter { canBanks || it.kind == Banks.CASH }
    val cashHere = ov?.accounts?.firstOrNull { it.kind == Banks.CASH && it.deviceId == app.repo.deviceId && it.session?.closedAt == null }
    // 1.87: la caja es de todos los planes; los bancos (cuentas, depósitos, transferencias, tarjetas, cuadre) son del módulo bancos.
    val bankPlan = app.planHas(com.vitrinapos.data.PlanModules.BANKS)
    val hasBanks = bankPlan && ov?.accounts?.any { it.kind == Banks.BANK } == true

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Caja y bancos", subtitle = if (wide) "Dónde está el dinero del negocio" else "Dónde está el dinero", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (wide) {
                if (cashHere != null && hasBanks) OutlinedButton(onClick = { deposit = true }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Depositar efectivo")
                }
                if (canBanks && hasBanks) OutlinedButton(onClick = { move = null; moving = true }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Mover entre cuentas")
                }
                if (canBanks) Button(onClick = { creating = true }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Cuenta")
                }
            } else if (canBanks) Button(onClick = { creating = true }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.Add, "Agregar cuenta", Modifier.size(22.dp))
            }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = if (wide) 1180.dp else 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (ov == null) { Text("Cargando…", color = ex.muted); return@Column }
            // Arriba, todo el dinero del negocio de un vistazo (quien ve los saldos de los bancos).
            if (canBanks) MoneyHero(ov, sym, wide, bankPlan)
            // Las cajas: una tarjeta por equipo, con el aviso de las que se quedaron abiertas de otros días.
            val cash = accounts.filter { it.kind == Banks.CASH }
            if (cash.isNotEmpty()) CashBoxesSection(cash, ov.staleCash().size, sym, wide) { openAccount(app, it) }
            val others = accounts.filter { it.kind != Banks.CASH }
            if (canBanks && bankPlan && !hasBanks) AddBankCard(wide) { creating = true }
            if (others.isNotEmpty()) {
                SectionTitle(if (hasBanks) "Bancos y tarjetas" else "Tarjetas")
                if (wide) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 4) {
                        var bankIndex = 0
                        others.forEach { a ->
                            val i = if (a.kind == Banks.BANK) bankIndex++ else 0
                            WideAccountCard(a, i, sym, Modifier.weight(1f).widthIn(min = 220.dp)) { openAccount(app, a) }
                        }
                        if (others.size % 4 != 0) repeat(4 - others.size % 4) { Spacer(Modifier.weight(1f).widthIn(min = 220.dp)) }
                    }
                } else {
                    var bankIndex = 0
                    others.forEach { a ->
                        val i = if (a.kind == Banks.BANK) bankIndex++ else 0
                        PhoneAccountCard(a, i, sym) { openAccount(app, a) }
                    }
                }
            }
            if (!wide && canBanks && ov.pendingCount > 0) Surface(shape = RoundedCornerShape(14.dp), color = ex.warnSoft, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text("${ov.pendingCount} ${if (ov.pendingCount == 1) "transferencia por confirmar" else "transferencias por confirmar"}", fontWeight = FontWeight.Bold, color = ex.warn)
                    Text("${Money.format(ov.pendingAmount, sym)} · revisa que llegaron al banco", fontSize = 12.sp, color = ex.warn)
                }
            }
            if (wide) {
                if (canBanks && hasBanks) QuickActions(wide = true, cashOpen = cashHere != null, cards = ov.accounts.firstOrNull { it.kind == Banks.CARDS },
                    onWithdraw = { withdraw = true }, onExpense = { expense = true })
            } else {
                if ((cashHere != null && hasBanks) || (canBanks && hasBanks)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (cashHere != null && hasBanks) OutlinedButton(onClick = { deposit = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Depositar efectivo", textAlign = TextAlign.Center, fontSize = 13.sp)
                    }
                    if (canBanks && hasBanks) OutlinedButton(onClick = { move = null; moving = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Mover entre cuentas", textAlign = TextAlign.Center, fontSize = 13.sp)
                    }
                }
                if (canBanks && hasBanks) QuickActions(wide = false, cashOpen = cashHere != null, cards = ov.accounts.firstOrNull { it.kind == Banks.CARDS },
                    onWithdraw = { withdraw = true }, onExpense = { expense = true })
            }
            if (!bankPlan) PlanLockedCard(com.vitrinapos.data.PlanModules.BANKS, Modifier.widthIn(max = 640.dp).fillMaxWidth(), title = "Bancos, depósitos y transferencias")
            if (!canBanks) AppCard { Text("Los saldos de los bancos los ve quien tiene el permiso “Caja y bancos”. Toca tu caja para abrirla, cerrarla o anotar un gasto.", fontSize = 13.sp, color = ex.muted) }
            if (canBanks && checks.isNotEmpty()) {
                SectionTitle("Transferencias por confirmar")
                if (wide) TransferTable(checks, sym, onConfirm = ::confirm, onMissing = { missingOf = it }, onOpen = { c -> c.move.saleId?.let { app.open(Screen.SaleDetail(it)) } })
                else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    checks.forEachIndexed { i, c ->
                        if (i > 0) Divider()
                        TransferRow(c, sym, onConfirm = { confirm(c) }, onMissing = { missingOf = c })
                    }
                }
            }
            if (canBanks && lost.isNotEmpty()) {
                SectionTitle("Transferencias que no llegaron")
                AppCard(color = ex.dangerSoft, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    lost.forEachIndexed { i, c ->
                        if (i > 0) Divider()
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(checkTitle(c), fontWeight = FontWeight.SemiBold, color = ex.danger, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOf(c.clientName.ifBlank { "Consumidor final" }, c.account?.let { Banks.short(it) } ?: "", "marcada por ${c.move.checkedBy}".takeIf { c.move.checkedBy.isNotBlank() } ?: "")
                                    .filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = ex.muted)
                            }
                            Text(Money.format(c.move.amount, sym), fontWeight = FontWeight.Bold, color = ex.danger)
                            Spacer(Modifier.width(6.dp))
                            TextButton(onClick = { resolveOf = c }) { Text("Resolver") }
                        }
                    }
                }
            }
        }
    }
    if (deposit) DepositCashDialog(onDismiss = { deposit = false }) { deposit = false; tick++ }
    if (withdraw) CashFromBankDialog(onDismiss = { withdraw = false }) { withdraw = false; tick++ }
    if (expense) ExpenseDialog(onDismiss = { expense = false }) { expense = false; tick++ }
    if (moving) MoveMoneyDialog(move, onDismiss = { moving = false }) { moving = false; tick++ }
    if (creating || editing != null) BankAccountDialog(editing, onDismiss = { creating = false; editing = null }) { creating = false; editing = null; tick++ }
    missingOf?.let { c -> TransferMissingDialog(c, onDismiss = { missingOf = null }) { missingOf = null; tick++ } }
    resolveOf?.let { c -> TransferResolveDialog(c, onDismiss = { resolveOf = null }) { resolveOf = null; tick++ } }
}

private fun openAccount(app: com.vitrinapos.AppState, a: MoneyAccount) {
    when {
        a.kind == Banks.CASH && a.deviceId == app.repo.deviceId -> app.open(Screen.Cash)
        a.kind == Banks.CASH -> app.toast("Esa caja es de otro equipo: se abre y se cierra desde ese equipo")
        a.id != null && a.kind == Banks.CARDS && app.can(Permission.BANKS) -> app.open(Screen.CardDeposit(a.id!!))
        a.id != null && app.can(Permission.BANKS) -> app.open(Screen.BankAccount(a.id!!))
    }
}

/** "RD$18,845" (sin los centavos cuando son cero), para las pastillas de arriba. */
private fun short(v: Long, sym: String) = Money.format(v, sym).removeSuffix(".00")

/**
 * "Dinero del negocio hoy": el total (sin el dinero del dueño apartado) y de dónde sale: en las cajas, en bancos, tarjetas
 * por depositar y el dinero del dueño apartado en las gavetas (si hay).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoneyHero(ov: MoneyOverview, sym: String, wide: Boolean, bankPlan: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    val dark = androidx.compose.ui.graphics.lerp(primary, Color.Black, 0.28f)
    val on = Color.White
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(primary, dark)))
            .padding(horizontal = 20.dp, vertical = if (wide) 18.dp else 20.dp).testTag("dinero-del-negocio"),
    ) {
        Text("Dinero del negocio hoy", fontSize = 15.sp, color = on.copy(alpha = 0.88f))
        Text(Money.format(ov.businessTotal, sym), fontSize = if (wide) 34.sp else 36.sp, fontWeight = FontWeight.Black, color = on, maxLines = 1)
        Spacer(Modifier.height(10.dp))
        val chips = buildList {
            add(Triple(Icons.Rounded.Payments, "En las cajas", ov.inCash))
            if (bankPlan) add(Triple(Icons.Rounded.AccountBalance, "En bancos", ov.inBanks))
            if (bankPlan) add(Triple(Icons.Rounded.CreditCard, "Tarjetas por depositar", ov.inCards))
            if (ov.ownerApartado > 0) add(Triple(Icons.Rounded.Lock, "Dinero del dueño apartado", ov.ownerApartado))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (wide) 6 else 1) {
            chips.forEach { (icon, label, v) ->
                Row(Modifier.clip(RoundedCornerShape(50)).background(on.copy(alpha = 0.14f)).padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = on, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("$label ${short(v, sym)}", color = on, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
    }
}

/** Naranja de "¿Se quedó abierta?" (tinte y borde de la tarjeta). */
@Composable
private fun staleColors(): Triple<Color, Color, Color> {
    val ex = AppTheme.extra
    return if (ex.isDark) Triple(Color(0xFFFFA36C), Color(0xFF33241B), Color(0xFF6B4029))
    else Triple(Color(0xFFC8501E), Color(0xFFFFF7F1), Color(0xFFF2B999))
}

/** "Cajas · N turnos abiertos": una tarjeta por equipo (3 por fila en la computadora) y el aviso de las de otros días. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CashBoxesSection(cash: List<MoneyAccount>, stale: Int, sym: String, wide: Boolean, onOpen: (MoneyAccount) -> Unit) {
    val ex = AppTheme.extra
    val openCount = cash.count { it.session?.closedAt == null }
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cajas · $openCount ${if (openCount == 1) "turno abierto" else "turnos abiertos"}", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            if (wide) Text("Toca una para ver sus movimientos", fontSize = 13.sp, color = ex.muted)
        }
        Spacer(Modifier.height(12.dp))
        val cols = if (wide) 3 else 1
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp), maxItemsInEachRow = cols) {
            cash.forEach { a -> CashBoxCard(a, sym, Modifier.weight(1f)) { onOpen(a) } }
            if (cash.size % cols != 0) repeat(cols - cash.size % cols) { Spacer(Modifier.weight(1f)) }
        }
        if (stale > 0) {
            val (fg, _, _) = staleColors()
            Spacer(Modifier.height(12.dp))
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.ExtraBold)) {
                        append(if (stale == 1) "⚠ 1 caja sigue abierta de otro día." else "⚠ $stale cajas siguen abiertas de otros días.")
                    }
                    append(if (stale == 1) " Si nadie está cobrando en ese equipo, ciérrala con su conteo para que el dinero de cada día cuadre."
                        else " Si nadie está cobrando en esos equipos, ciérralas con su conteo para que el dinero de cada día cuadre.")
                },
                color = fg, fontSize = 14.sp, lineHeight = 19.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.dangerSoft).padding(horizontal = 16.dp, vertical = 11.dp).testTag("cajas-de-otros-dias"),
            )
        }
    }
}

/** Una caja: el equipo, quién la abrió, cuánto debe haber, cuándo se abrió (o su última venta) y "Ver caja ›". */
@Composable
private fun CashBoxCard(a: MoneyAccount, sym: String, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val s = a.session
    val open = s != null && s.closedAt == null
    val stale = open && com.vitrinapos.data.CashCounts.stale(s!!.openedAt)
    val (sFg, sBg, sBorder) = staleColors()
    Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), color = if (stale) sBg else MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(if (stale) 1.5.dp else 1.dp, if (stale) sBorder else ex.line), modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Payments, null, tint = Color(0xFF1E9E6A), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(a.deviceName.ifBlank { a.name }, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (s != null && s.userName.isNotBlank()) Text(s.userName, fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Money.format(a.balance, sym), fontSize = 26.sp, fontWeight = FontWeight.Black, maxLines = 1)
            Text(
                when {
                    s == null -> a.detail
                    open -> com.vitrinapos.data.CashCounts.openedLine(s.openedAt, a.lastSaleAt)
                    else -> "Cerrada ${Time.relativeDay(s.closedAt!!).lowercase()} ${Time.time(s.closedAt!!)} · lo contado"
                },
                fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    stale -> Pill("⚠ ¿Se quedó abierta?", sFg, ex.dangerSoft)
                    open -> Pill("● Abierta hoy ${Time.time(s!!.openedAt)}", ex.ok, ex.okSoft)
                    else -> Pill("Cerrada", ex.muted, MaterialTheme.colorScheme.surfaceContainer)
                }
                Spacer(Modifier.weight(1f))
                Text("Ver caja ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1)
            }
        }
    }
}

/** Sin cuentas de banco: una fila con el banco, qué se gana y "＋ Agregar cuenta de banco" (en el celular, el botón abajo). */
@Composable
private fun AddBankCard(wide: Boolean, onAdd: () -> Unit) {
    val ex = AppTheme.extra
    AppCard(padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
        val button = @Composable { m: Modifier ->
            Button(onClick = onAdd, shape = RoundedCornerShape(12.dp), modifier = m.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Agregar cuenta de banco", fontWeight = FontWeight.Bold)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindTile(Banks.BANK, size = 52)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Agrega tus cuentas de banco", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text("Así cada transferencia cae en su cuenta, confirmas que llegó y depositas el efectivo de la caja con su boleta.", fontSize = 13.5.sp, color = ex.muted)
            }
            if (wide) { Spacer(Modifier.width(16.dp)); button(Modifier) }
        }
        if (!wide) { Spacer(Modifier.height(12.dp)); button(Modifier.fillMaxWidth()) }
    }
}

/**
 * Caja y bancos (Fase 2): sacar efectivo del banco para la caja, anotar un gasto, el depósito de las tarjetas, el flujo
 * de dinero y cuadrar con el estado de cuenta, a un toque.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickActions(wide: Boolean, cashOpen: Boolean, cards: MoneyAccount?, onWithdraw: () -> Unit, onExpense: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val items = buildList<Triple<ImageVector, String, () -> Unit>> {
        if (cashOpen) add(Triple(Icons.Rounded.Payments, "Sacar efectivo para la caja", onWithdraw))
        add(Triple(Icons.Rounded.RequestQuote, "Anotar un gasto", onExpense))
        if (cards != null && cards.id != null) add(Triple(Icons.Rounded.CreditCard,
            if (cards.balance > 0) "Llegó el depósito de las tarjetas (${Money.format(cards.balance, sym)})" else "Depósitos de las tarjetas", { app.open(Screen.CardDeposit(cards.id!!)) }))
        add(Triple(Icons.Rounded.BarChart, "Flujo de dinero", { app.open(Screen.MoneyFlow) }))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (wide) 4 else 2) {
        items.forEach { (icon, text, go) ->
            OutlinedButton(onClick = go, shape = RoundedCornerShape(if (wide) 12.dp else 14.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = if (wide) Modifier else Modifier.weight(1f).heightIn(min = 48.dp)) {
                Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(text, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

/** "Popular ••4521" (sin "Banco"), para filas y tablas angostas. */
internal fun shortName(a: BankAccount) = Banks.short(a.name.removePrefix("Banco ").removePrefix("banco "), a.last4)

private fun checkTitle(c: TransferCheck): String = when {
    c.saleNumber != null -> "Venta #${com.vitrinapos.data.saleNumberText(c.saleNumber!!)}"
    c.move.creditNumber != null -> "Abono #${c.move.creditNumber}"
    else -> Banks.kindLabel(c.move.kind)
}

@Composable
private fun PhoneAccountCard(a: MoneyAccount, index: Int, sym: String, onClick: () -> Unit) {
    val ex = AppTheme.extra
    AppCard(onClick = onClick, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindTile(a.kind, index)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(a.detail, fontSize = 12.sp, color = ex.muted, maxLines = 2)
                if (a.pendingCount > 0) Pill("${a.pendingCount} por confirmar", ex.warn, ex.warnSoft, Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(Money.format(a.balance, sym), fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
        }
    }
}

@Composable
private fun WideAccountCard(a: MoneyAccount, index: Int, sym: String, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val (fg, bg) = tileColors(a.kind, index, ex.isDark)
    val tinted = a.pendingCount > 0 || a.kind == Banks.CARDS
    AppCard(modifier, onClick = onClick, color = if (tinted) bg else MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIcon(a.kind), null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(a.account?.takeIf { a.kind == Banks.BANK }?.let { Banks.short(it) } ?: a.name, fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(Money.format(a.balance, sym), fontSize = 24.sp, fontWeight = FontWeight.Black, color = if (tinted) fg else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        Text(when {
            a.kind == Banks.CASH -> if (a.session?.closedAt == null) "turno abierto" else "caja cerrada"
            a.pendingCount > 0 -> "${a.pendingCount} por confirmar"
            a.kind == Banks.CARDS -> "Azul · por depositar"
            else -> "al día"
        }, fontSize = 12.sp, color = ex.muted)
    }
}

@Composable
private fun TransferRow(c: TransferCheck, sym: String, onConfirm: () -> Unit, onMissing: () -> Unit) {
    val ex = AppTheme.extra
    Column(Modifier.padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(checkTitle(c), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("+" + Money.format(c.move.amount, sym).removePrefix(sym).trim(), fontWeight = FontWeight.Bold, color = ex.ok)
        }
        Text(listOf("${Time.relativeDay(c.move.createdAt)} ${Time.time(c.move.createdAt)}", c.ref.takeIf { it.isNotBlank() }?.let { "Ref. $it" } ?: "",
            c.clientName, c.account?.let { shortName(it) } ?: "").filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = ex.muted, maxLines = 2)
        CheckButtons(onConfirm, onMissing)
    }
}

/** "No llegó" y "Confirmar", a la derecha, debajo del movimiento. */
@Composable
private fun CheckButtons(onConfirm: () -> Unit, onMissing: () -> Unit) {
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onMissing, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("No llegó", fontSize = 13.sp, color = ex.danger) }
        Spacer(Modifier.width(6.dp))
        Surface(onClick = onConfirm, shape = RoundedCornerShape(8.dp), color = ex.okSoft) {
            Text("Confirmar", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ex.ok, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
        }
    }
}

@Composable
private fun TransferTable(checks: List<TransferCheck>, sym: String, onConfirm: (TransferCheck) -> Unit, onMissing: (TransferCheck) -> Unit, onOpen: (TransferCheck) -> Unit) {
    val ex = AppTheme.extra
    val widths = listOf(1.3f, 0.8f, 1.6f, 1.4f, 1.1f, 1.1f, 1.6f)
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.padding(vertical = 6.dp)) {
            listOf("Fecha", "Venta", "Cliente", "Cuenta", "Referencia", "Monto", "").forEachIndexed { i, h ->
                Text(h, Modifier.weight(widths[i]), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.muted, textAlign = if (i == 5) TextAlign.End else TextAlign.Start)
            }
        }
        checks.forEach { c ->
            Divider()
            Row(Modifier.clickable { onOpen(c) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${Time.relativeDay(c.move.createdAt)} ${Time.time(c.move.createdAt)}", Modifier.weight(widths[0]), fontSize = 13.sp, maxLines = 1)
                Text(c.saleNumber?.let { "#${com.vitrinapos.data.saleNumberText(it)}" } ?: c.move.creditNumber?.let { "Abono #$it" } ?: "—", Modifier.weight(widths[1]), fontSize = 13.sp, maxLines = 1)
                Text(c.clientName.ifBlank { "Consumidor final" }, Modifier.weight(widths[2]).padding(end = 10.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(c.account?.let { shortName(it) } ?: "—", Modifier.weight(widths[3]).padding(end = 10.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(c.ref.ifBlank { "—" }, Modifier.weight(widths[4]), fontSize = 13.sp, maxLines = 1)
                Text(Money.format(c.move.amount, sym), Modifier.weight(widths[5]), fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, maxLines = 1)
                Row(Modifier.weight(widths[6]), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onConfirm(c) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Confirmar", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                    Text("·", color = ex.muted)
                    TextButton(onClick = { onMissing(c) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("No llegó", fontSize = 13.sp, color = ex.danger) }
                }
            }
        }
    }
}

// ---------- Una cuenta con sus movimientos ----------

@Composable
fun BankAccountScreen(id: Long) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var tick by remember { mutableIntStateOf(0) }
    val (ov, _, _) = rememberOverview(tick)
    val acc = ov?.accounts?.firstOrNull { it.id == id }
    val pending by app.repo.pendingTransfers.collectAsState()
    val moves by produceState(emptyList<TransferCheck>(), id, tick, pending, ov) { value = app.repo.bankMoves(id) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var missingOf by remember { mutableStateOf<TransferCheck?>(null) }
    var withdraw by remember { mutableStateOf(false) }
    val account = acc?.account ?: app.repo.bankAccounts.collectAsState().value.firstOrNull { it.id == id }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(account?.let { Banks.short(it) } ?: "Cuenta", onBack = { app.back() }) {
            if (account?.kind == Banks.CARDS) TextButton(onClick = { app.open(Screen.CardDeposit(id)) }) { Text("Registrar depósito", fontWeight = FontWeight.Bold) }
            if (account?.kind == Banks.BANK) {
                TextButton(onClick = { withdraw = true }) { Text("Sacar efectivo", fontWeight = FontWeight.Bold) }
                TextButton(onClick = { app.open(Screen.BankRecon(id)) }) { Text("Cuadrar", fontWeight = FontWeight.Bold) }
            }
            if (account != null) IconButton(onClick = { editing = true }) { Icon(Icons.Rounded.Edit, "Cambiar la cuenta") }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Saldo", fontSize = 12.sp, color = ex.muted)
                        Text(Money.format(acc?.balance ?: 0, sym), fontSize = 26.sp, fontWeight = FontWeight.Black, maxLines = 1)
                        account?.let { a ->
                            val sub = listOf(a.accountType, if (a.isDefault == 1L) "predeterminada para transferencias" else "", if (a.opening != 0L) "saldo inicial ${Money.format(a.opening, sym)}" else "")
                                .filter { it.isNotBlank() }.joinToString(" · ")
                            if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = ex.muted)
                        }
                    }
                    if ((acc?.pendingCount ?: 0) > 0) Pill("${acc?.pendingCount} por confirmar", ex.warn, ex.warnSoft)
                }
            }
            val tabs = listOf("Todos", "Por confirmar", "Entradas", "Salidas")
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min).clip(RoundedCornerShape(14.dp)).border(1.dp, ex.line, RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surface)) {
                tabs.forEachIndexed { i, t ->
                    Box(Modifier.weight(1f).fillMaxHeight().clickable { filter = i }.background(if (filter == i) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .padding(vertical = 10.dp, horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(t, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                            color = if (filter == i) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            val shown = moves.filter { c ->
                when (filter) {
                    1 -> c.move.status == Banks.PENDING
                    2 -> c.move.amount > 0
                    3 -> c.move.amount < 0
                    else -> true
                }
            }
            if (shown.isEmpty()) Text(if (moves.isEmpty()) "Esta cuenta todavía no tiene movimientos." else "Nada en este filtro.", color = ex.muted, modifier = Modifier.padding(8.dp))
            else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                shown.forEachIndexed { i, c ->
                    if (i > 0) Divider()
                    MoveRow(c, sym, onConfirm = {
                        scope.launch {
                            runCatching { app.repo.checkTransfer(c.move.id, Banks.CONFIRMED) }.onSuccess { tick++; app.toast("Transferencia confirmada") }
                                .onFailure { app.toast(it.message ?: "No se pudo confirmar") }
                        }
                    }, onMissing = { missingOf = c }, onOpen = { c.move.saleId?.let { app.open(Screen.SaleDetail(it)) } })
                }
            }
        }
    }
    if (editing && account != null) BankAccountDialog(account, onDismiss = { editing = false }) { editing = false; tick++ }
    if (moving) MoveMoneyDialog(id, onDismiss = { moving = false }) { moving = false; tick++ }
    if (withdraw) CashFromBankDialog(id, onDismiss = { withdraw = false }) { withdraw = false; tick++ }
    missingOf?.let { c -> TransferMissingDialog(c, onDismiss = { missingOf = null }) { missingOf = null; tick++ } }
}

@Composable
private fun MoveRow(c: TransferCheck, sym: String, onConfirm: () -> Unit, onMissing: () -> Unit, onOpen: () -> Unit) {
    val ex = AppTheme.extra
    val m = c.move
    val off = m.status == Banks.MISSING || m.status == Banks.VOID || m.status == Banks.RESOLVED
    val title = when (m.kind) {
        Banks.SALE, Banks.CREDIT -> checkTitle(c) + if (m.status == Banks.OK && m.checkedBy.isNotBlank()) " ✓" else ""
        Banks.MOVE -> m.note.substringBefore(" · ").ifBlank { "Movimiento entre cuentas" }
        Banks.DEPOSIT -> "Depósito de caja"
        Banks.PAY, Banks.EXPENSE, Banks.INCOME, Banks.PAYROLL, Banks.WITHDRAW, Banks.SETTLE, Banks.FEE -> m.note.substringBefore(" · ").ifBlank { Banks.kindLabel(m.kind) }
        else -> Banks.kindLabel(m.kind)
    }
    val detail = when {
        m.kind == Banks.SALE && m.status == Banks.OK && m.checkedBy.isNotBlank() -> "Confirmada por ${m.checkedBy}"
        else -> listOf(
            "${Time.relativeDay(m.createdAt)} ${Time.time(m.createdAt)}",
            if (m.kind == Banks.DEPOSIT && m.doc.isNotBlank()) "Boleta ${m.doc}" else c.ref.takeIf { it.isNotBlank() }?.let { "Ref. $it" } ?: "",
            if (m.kind == Banks.MOVE) "Mover entre cuentas" else if (m.kind == Banks.SALE || m.kind == Banks.CREDIT) c.clientName else m.note.substringAfter(" · ", ""),
            listOf(m.method, if (m.doc.isNotBlank() && m.kind != Banks.DEPOSIT && c.ref.isBlank()) "Ref. ${m.doc}" else "", m.category).filter { it.isNotBlank() }.joinToString(" · "),
            if (m.reconId != null) "cuadrado" else "",
            if (m.kind == Banks.DEPOSIT) m.userName else "",
            Banks.statusLabel(m.status).takeIf { off } ?: "",
        ).filter { it.isNotBlank() }.joinToString(" · ")
    }
    Column(Modifier.clickable(enabled = m.saleId != null, onClick = onOpen).padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (off) ex.muted else MaterialTheme.colorScheme.onSurface)
                Text(detail, fontSize = 12.sp, color = ex.muted, maxLines = 2)
            }
            Spacer(Modifier.width(8.dp))
            val text = (if (m.amount >= 0) "+" else "−") + Money.format(kotlin.math.abs(m.amount), sym).removePrefix(sym).trim()
            Text(text, fontWeight = FontWeight.Bold, color = when { off -> ex.muted; m.amount >= 0 -> ex.ok; else -> ex.danger })
        }
        if (m.status == Banks.PENDING) CheckButtons(onConfirm, onMissing)
    }
}

// ---------- Hojas: depositar, mover, cuenta, no llegó ----------

/**
 * Hoja de abajo en el celular y ventana al centro en la computadora. Lo de [footer] (el botón de guardar y "Cancelar")
 * queda fijo abajo, siempre a la vista encima de la barra de gestos y del teclado; lo de arriba se desliza.
 */
@Composable
internal fun Sheet(onDismiss: () -> Unit, footer: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    com.vitrinapos.ui.components.SheetDialog(
        onDismiss, centerWhenWide = true, wideWidth = 520.dp, corner = 22.dp, handle = false,
        padding = androidx.compose.foundation.layout.PaddingValues(18.dp), tag = "hoja-banco", footer = footer,
    ) { content() }
}

/** Depositar efectivo de la caja de este equipo en un banco, con el número de boleta (opcional). */
@Composable
fun DepositCashDialog(onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val open by app.repo.openCash.collectAsState()
    val inCash by produceState<Long?>(null, open) { value = open?.let { app.repo.expectedCash(it) } }
    val banks = app.repo.bankAccounts.collectAsState().value.filter { it.kind == Banks.BANK && it.active == 1L }
    var account by remember { mutableStateOf(banks.firstOrNull { it.isDefault == 1L } ?: banks.firstOrNull()) }
    var amount by remember { mutableStateOf<Long?>(null) }
    var doc by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Se propone depositar lo que hay, dejando lo redondo de cambio para mañana.
    LaunchedEffect(inCash) {
        if (amount == null) inCash?.let { c -> amount = ((c - (open?.openingAmount ?: 0)) / 10_000 * 10_000).takeIf { it > 0 } ?: c.takeIf { it > 0 } }
    }
    val left = (inCash ?: 0) - (amount ?: 0)
    Sheet(onDismiss, footer = {
        com.vitrinapos.ui.components.EnterButton(
            onClick = {
                val a = account ?: return@EnterButton
                busy = true
                scope.launch {
                    runCatching { app.repo.depositCash(a.id, amount ?: 0, doc) }
                        .onSuccess { app.toast("Depósito anotado: ${Money.format(amount ?: 0, sym)} a ${Banks.short(a)}"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo depositar") }
                }
            },
            enabled = !busy && open != null && account != null && (amount ?: 0) > 0 && left >= 0,
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Depositar ${Money.format(amount ?: 0, sym)}", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Ahora no") }
    }) {
        Text("Depositar efectivo en el banco", style = MaterialTheme.typography.titleLarge)
        Text(if (open == null) "La caja de este equipo está cerrada: ábrela para depositar." else "En la caja hay ${inCash?.let { Money.format(it, sym) } ?: "…"}",
            fontSize = 13.sp, color = AppTheme.extra.muted)
        MoneyInput(amount, { amount = it }, "Monto a depositar", error = if (left < 0) "En la caja no hay tanto" else null)
        if (banks.isEmpty()) Text("Primero agrega una cuenta de banco en Caja y bancos.", color = AppTheme.extra.danger, fontSize = 13.sp)
        else DropdownField("En la cuenta", account, banks, { Banks.short(it) }, { account = it ?: account }, noneLabel = null)
        TextInput(doc, { doc = it.take(30) }, "Número de boleta (opcional)", keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
        if (open != null && left >= 0) Text("Quedan ${Money.format(left, sym)} en la caja para mañana.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

/** Pasar dinero de una cuenta a otra (por ejemplo, lo de las tarjetas cuando el banco lo liquida). */
@Composable
fun MoveMoneyDialog(fromId: Long?, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val list = app.repo.bankAccounts.collectAsState().value.filter { it.active == 1L }
    val ov by produceState<MoneyOverview?>(null) { value = app.repo.moneyOverview() }
    var from by remember { mutableStateOf(list.firstOrNull { it.id == fromId } ?: list.firstOrNull { it.kind == Banks.CARDS } ?: list.firstOrNull()) }
    var to by remember { mutableStateOf(list.firstOrNull { it.kind == Banks.BANK && it.id != from?.id && it.isDefault == 1L } ?: list.firstOrNull { it.kind == Banks.BANK && it.id != from?.id }) }
    var amount by remember { mutableStateOf<Long?>(null) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val have = ov?.accounts?.firstOrNull { it.id == from?.id }?.balance
    Sheet(onDismiss, footer = {
        com.vitrinapos.ui.components.EnterButton(
            onClick = {
                val f = from ?: return@EnterButton; val t = to ?: return@EnterButton
                busy = true
                scope.launch {
                    runCatching { app.repo.moveMoney(f.id, t.id, amount ?: 0, note) }
                        .onSuccess { app.toast("Listo: ${Money.format(amount ?: 0, sym)} a ${Banks.short(t)}"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo mover") }
                }
            },
            enabled = !busy && from != null && to != null && from?.id != to?.id && (amount ?: 0) > 0,
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Mover ${Money.format(amount ?: 0, sym)}", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }) {
        Text("Mover entre cuentas", style = MaterialTheme.typography.titleLarge)
        DropdownField("Sale de", from, list, { Banks.short(it) }, { from = it ?: from }, noneLabel = null)
        if (have != null) Text("Hay ${Money.format(have, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
        DropdownField("Entra a", to, list.filter { it.id != from?.id }, { Banks.short(it) }, { to = it ?: to }, noneLabel = null)
        MoneyInput(amount, { amount = it }, "Monto", error = if (have != null && (amount ?: 0) > have) "En esa cuenta no hay tanto" else null)
        TextInput(note, { note = it }, "Nota (opcional)")
        if (from?.kind == Banks.CARDS) Text(
            "Los cobros con tarjeta más viejos que cubre este monto quedan como depositados. Si el banco descontó comisión, mejor usa \"Registrar depósito\" en la cuenta de tarjetas.",
            fontSize = 12.sp, color = AppTheme.extra.muted,
        )
    }
}

/** Crear o cambiar una cuenta de banco (o la de tarjetas por depositar). */
@Composable
fun BankAccountDialog(account: BankAccount?, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val kind = account?.kind ?: Banks.BANK
    var name by remember { mutableStateOf(account?.name ?: "") }
    var type by remember { mutableStateOf(account?.accountType?.ifBlank { null } ?: Banks.CHECKING) }
    var last4 by remember { mutableStateOf(account?.last4 ?: "") }
    var opening by remember { mutableStateOf<Long?>(account?.opening) }
    var active by remember { mutableStateOf(account?.active != 0L) }
    var default by remember { mutableStateOf(account?.isDefault == 1L || (account == null && app.repo.bankAccounts.value.none { it.kind == Banks.BANK && it.active == 1L })) }
    var busy by remember { mutableStateOf(false) }
    Sheet(onDismiss, footer = {
        com.vitrinapos.ui.components.EnterButton(
            onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.saveBankAccount(account?.id, kind, name, if (kind == Banks.BANK) type else "", last4, opening ?: 0, active, default) }
                        .onSuccess { app.toast("Cuenta guardada"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                }
            },
            enabled = !busy && (name.isNotBlank() || kind == Banks.CARDS),
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Guardar", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }) {
        Text(if (account == null) "Nueva cuenta de banco" else "Cambiar la cuenta", style = MaterialTheme.typography.titleLarge)
        TextInput(name, { name = it }, if (kind == Banks.CARDS) "Nombre" else "Banco *", placeholder = "Banco Popular, Banreservas, BHD…")
        if (kind == Banks.BANK) {
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Popular", "Banreservas", "BHD", "Scotiabank", "Santa Cruz").forEach { b ->
                    FlatFilterChip(selected = name.trim().equals(b, true) || name.trim().equals("Banco $b", true), onClick = { name = if (b == "Popular") "Banco Popular" else b }, label = { Text(b, fontSize = 12.sp) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Banks.CHECKING, Banks.SAVINGS).forEach { t -> FlatFilterChip(selected = type == t, onClick = { type = t }, label = { Text(t) }) }
            }
            TextInput(last4, { last4 = it.filter { c -> c.isDigit() }.take(20) }, "Últimos 4 números de la cuenta", keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
                placeholder = "4521")
        }
        MoneyInput(opening, { opening = it }, "Saldo que tiene hoy (saldo inicial)")
        if (kind == Banks.BANK) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Predeterminada para transferencias", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("Sale primero al cobrar con transferencia", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(default, { default = it })
        }
        if (account != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Activa", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("Desactivada ya no sale para cobrar ni en el total", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(active, { active = it })
        }
    }
}

/** "No llegó": explica qué pasa con la venta antes de marcarla. */
@Composable
fun TransferMissingDialog(c: TransferCheck, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var note by remember { mutableStateOf("") }
    val withClient = c.clientName.isNotBlank() && c.clientName != "Consumidor final"
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿No llegó la transferencia?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${checkTitle(c)} · ${Money.format(c.move.amount, sym)}", fontWeight = FontWeight.SemiBold)
                Text(when {
                    c.move.creditNumber != null -> "El abono se anula y ${c.clientName.ifBlank { "el cliente" }} vuelve a deber ese monto."
                    withClient -> "La venta queda en rojo y ${Money.format(c.move.amount, sym)} pasan a lo que debe ${c.clientName} (Por cobrar)."
                    else -> "La venta queda en rojo y en “Transferencias que no llegaron” hasta que la resuelvas a mano (por ejemplo, si te pagan en efectivo)."
                }, fontSize = 13.sp)
                TextInput(note, { note = it }, "Nota (opcional)")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    runCatching { app.repo.checkTransfer(c.move.id, Banks.MISSING, note) }
                        .onSuccess { app.toast("Marcada: no llegó"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            }) { Text("No llegó", color = AppTheme.extra.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Resolver a mano una transferencia que no llegó (consumidor final): queda la nota en la actividad. */
@Composable
private fun TransferResolveDialog(c: TransferCheck, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var note by remember { mutableStateOf("") }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Resolver transferencia") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${checkTitle(c)} · ${Money.format(c.move.amount, sym)}", fontWeight = FontWeight.SemiBold)
                Text("¿Llegó después? Toca “Sí llegó”. ¿Se cobró de otra forma o no se va a cobrar? Escribe cómo se resolvió.", fontSize = 13.sp)
                TextInput(note, { note = it }, "Cómo se resolvió *")
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = {
                    scope.launch { runCatching { app.repo.checkTransfer(c.move.id, Banks.CONFIRMED) }.onSuccess { app.toast("Transferencia confirmada"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }) { Text("Sí llegó") }
                TextButton(enabled = note.isNotBlank(), onClick = {
                    scope.launch { runCatching { app.repo.checkTransfer(c.move.id, Banks.RESOLVED, note) }.onSuccess { app.toast("Resuelta"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }) { Text("Guardar") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------- Cobrar: transferencia a una cuenta y pago combinado ----------

/** "A la cuenta: Popular ••4521 · Cambiar ›" (al cobrar con transferencia). */
@Composable
fun TransferAccountRow(selected: Long?, onSelect: (Long) -> Unit) {
    val app = LocalAppState.current
    // 1.87: a qué cuenta llegó la transferencia es de "Caja y bancos" (módulo bancos); sin él, se cobra sin elegir cuenta.
    if (!app.planHas(com.vitrinapos.data.PlanModules.BANKS)) return
    val banks = app.repo.bankAccounts.collectAsState().value.filter { it.kind == Banks.BANK && it.active == 1L }
    val ex = AppTheme.extra
    if (banks.isEmpty()) {
        Text("Sin cuentas de banco: agrégalas en Caja y bancos para saber a dónde llegó cada transferencia.", fontSize = 12.sp, color = ex.muted)
        return
    }
    val acc = banks.firstOrNull { it.id == selected } ?: banks.first()
    var open by remember { mutableStateOf(false) }
    val (fg, bg) = tileColors(Banks.BANK, 0, ex.isDark)
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).clickable(enabled = banks.size > 1) { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("A la cuenta: ${shortName(acc)}", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (banks.size > 1) Text("Cambiar ›", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = fg)
        }
        DropdownMenu(open, { open = false }) {
            banks.forEach { b -> DropdownMenuItem(text = { Text(Banks.short(b) + if (b.isDefault == 1L) " · predeterminada" else "") }, onClick = { open = false; onSelect(b.id) }) }
        }
    }
}

/**
 * Pago combinado: una fila por forma con su monto. El efectivo lleva lo recibido y el vuelto; la transferencia, su
 * cuenta. Abajo, si cuadra (la suma es exacto lo que falta por cobrar).
 */
@Composable
fun CombinedPayCard(
    parts: SnapshotStateList<PayPart>, due: Long, client: com.vitrinapos.db.Client?, owed: Long, canCredit: Boolean, onPickClient: () -> Unit,
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    // Al empezar: el efectivo cubre todo y una transferencia en cero (al escribir uno, el otro se completa solo).
    LaunchedEffect(Unit) {
        if (parts.isEmpty()) {
            parts += PayPart(PaymentMethods.CASH, due, received = due)
            parts += PayPart(PaymentMethods.TRANSFER, 0, accountId = app.repo.transferAccountFor()?.id)
        }
    }
    LaunchedEffect(due) {
        if (parts.size == 2 && parts.sumOf { it.amount } != due) parts[1] = parts[1].copy(amount = (due - parts[0].amount).coerceAtLeast(0))
    }
    fun setAmount(i: Int, v: Long) {
        val p = parts[i]
        parts[i] = p.copy(amount = v, received = if (p.method == PaymentMethods.CASH && p.received < v) v else p.received)
        // Con dos formas, la otra se completa sola con lo que falta.
        if (parts.size == 2) {
            val j = 1 - i
            val rest = (due - v).coerceAtLeast(0)
            parts[j] = parts[j].copy(amount = rest, received = if (parts[j].method == PaymentMethods.CASH) maxOf(parts[j].received, rest) else 0)
        }
    }
    parts.forEachIndexed { i, p ->
        AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KindTile(when (p.method) { PaymentMethods.CASH -> Banks.CASH; PaymentMethods.CARD -> Banks.CARDS; else -> Banks.BANK }, if (p.method == PaymentMethods.CREDIT) 1 else 0, methodIcon(p.method), 36)
                Spacer(Modifier.width(10.dp))
                Text(p.method, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                MoneyInput(p.amount.takeIf { it > 0 }, { setAmount(i, it ?: 0) }, "Monto", Modifier.width(150.dp))
                if (parts.size > 2 || (parts.size == 2 && p.amount == 0L)) IconButton(onClick = { parts.removeAt(i) }) { Icon(Icons.Rounded.Close, "Quitar") }
            }
            when (p.method) {
                PaymentMethods.CASH -> Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    MoneyInput(p.received.takeIf { it > 0 }, { v -> parts[i] = p.copy(received = v ?: 0) }, "Recibido", Modifier.width(170.dp),
                        error = if (p.received in 1 until p.amount) "Menos de lo que cubre" else null)
                    Spacer(Modifier.weight(1f))
                    Text("Vuelto ${Money.format((p.received - p.amount).coerceAtLeast(0), sym)}", fontWeight = FontWeight.Bold, color = ex.ok)
                }
                PaymentMethods.TRANSFER -> Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TransferAccountRow(p.accountId) { id -> parts[i] = p.copy(accountId = id) }
                    TextInput(p.ref, { v -> parts[i] = p.copy(ref = v.take(40)) }, "Referencia (opcional)")
                }
                PaymentMethods.CREDIT -> Column(Modifier.padding(top = 6.dp)) {
                    when {
                        client == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Elige el cliente para dejarle esta parte a crédito", Modifier.weight(1f), fontSize = 12.sp, color = ex.warn)
                            TextButton(onClick = onPickClient) { Text("Elegir") }
                        }
                        client.creditLimit <= 0 -> Text("${client.name} no tiene crédito aprobado (ponle un límite en su ficha).", fontSize = 12.sp, color = ex.danger)
                        owed + p.amount > client.creditLimit -> Text("Pasa su límite: debe ${Money.format(owed, sym)} y su límite es ${Money.format(client.creditLimit, sym)}.", fontSize = 12.sp, color = ex.danger)
                        else -> Text("Queda a crédito de ${client.name} · ya debe ${Money.format(owed, sym)} de ${Money.format(client.creditLimit, sym)}", fontSize = 12.sp, color = ex.muted)
                    }
                }
            }
        }
    }
    var adding by remember { mutableStateOf(false) }
    val options = Banks.combinable.filter { m ->
        when (m) {
            PaymentMethods.CASH, PaymentMethods.CREDIT -> parts.none { it.method == m } && (m != PaymentMethods.CREDIT || canCredit)
            else -> true
        }
    }
    Box {
        TextButton(onClick = { adding = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text("+ Agregar otra forma (tarjeta, crédito…)", fontWeight = FontWeight.Bold)
        }
        DropdownMenu(adding, { adding = false }) {
            options.forEach { m ->
                DropdownMenuItem(leadingIcon = { Icon(methodIcon(m), null) }, text = { Text(m) }, onClick = {
                    adding = false
                    val rest = (due - parts.sumOf { it.amount }).coerceAtLeast(0)
                    parts += PayPart(m, rest, received = if (m == PaymentMethods.CASH) rest else 0, accountId = if (m == PaymentMethods.TRANSFER) app.repo.transferAccountFor()?.id else null)
                })
            }
        }
    }
    val real = parts.filter { it.amount > 0 }
    val diff = due - real.sumOf { it.amount }
    val ok = Banks.problem(real, due, sym) == null
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (ok) ex.okSoft else ex.warnSoft).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when {
                ok -> "✓ Cuadra: falta ${Money.format(0, sym)}"
                diff > 0 -> "Falta ${Money.format(diff, sym)}"
                diff < 0 -> "Sobran ${Money.format(-diff, sym)}"
                else -> Banks.problem(real, due, sym) ?: ""
            },
            Modifier.weight(1f), fontWeight = FontWeight.Bold, color = if (ok) ex.ok else ex.warn,
        )
        Text("${real.size} ${if (real.size == 1) "forma" else "formas"}", fontWeight = FontWeight.Bold, color = if (ok) ex.ok else ex.warn)
    }
}
