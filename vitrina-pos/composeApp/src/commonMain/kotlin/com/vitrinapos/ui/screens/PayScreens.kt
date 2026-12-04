package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Time
import com.vitrinapos.db.Payment
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ============================================================================
// Cobros en línea: conectar Azul o CardNET (o la práctica), qué se cobra y lo cobrado
// ============================================================================

/** Solo para las capturas de prueba: muestra la pantalla sin estar en la nube. */
object PayPreview { var on = false }

private data class ProviderField(val key: String, val label: String, val secret: Boolean = false, val digits: Boolean = false)

private val providerFields = mapOf(
    Payments.AZUL to listOf(
        ProviderField("merchantId", "Número de comercio (Merchant ID)", digits = true),
        ProviderField("merchantName", "Nombre del comercio (como aparece en Azul)"),
        ProviderField("authKey", "Clave de autenticación (Auth Key)", secret = true),
    ),
    Payments.CARDNET to listOf(
        ProviderField("merchantNumber", "Número de comercio", digits = true),
        ProviderField("merchantTerminal", "Terminal", digits = true),
        ProviderField("merchantType", "Código de comercio (MCC)", digits = true),
        ProviderField("merchantName", "Nombre del comercio"),
    ),
)

@Composable
fun PayOnlineScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val cloud = app.graph.cloud
    val accounts = remember(s.payAccounts) { Payments.parseAccounts(s.payAccounts) }
    var connect by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun test(provider: String) = scope.launch {
        busy = true
        runCatching { cloud!!.testPayAccount(provider).message }.onSuccess { app.toast(it) }.onFailure { app.toast(it.message ?: "No se pudo probar") }
        busy = false
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val phone = maxWidth < 600.dp
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cobros en línea", subtitle = "Cobra depósitos con tarjeta, en tu propia cuenta del banco", onBack = { app.back() }) {
            if (app.allows(Screen.PaymentsReceived)) {
                if (phone) FilledTonalButton(onClick = { app.open(Screen.PaymentsReceived) }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Recibidos") }
                else OutlinedButton(onClick = { app.open(Screen.PaymentsReceived) }, shape = RoundedCornerShape(12.dp)) { Text("Cobros recibidos") }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (cloud == null && !PayPreview.on) {
                    AppCard(color = ex.warnSoft) {
                        Text("Los cobros en línea funcionan con la nube", fontWeight = FontWeight.Bold)
                        Text("La página de pago vive en internet: para cobrar con tarjeta, este negocio tiene que trabajar en la nube de Vitrina POS.", fontSize = 13.sp)
                    }
                    return@Column
                }
                val cards: List<@Composable (Modifier) -> Unit> = listOf(
                    { m -> ProviderCard(m, Payments.AZUL, "Banco Popular", accounts.firstOrNull { it.provider == Payments.AZUL }, busy,
                        "Necesitas tu cuenta de comercio con Azul con cobro por internet (Página de Pago).",
                        onConnect = { connect = Payments.AZUL }, onTest = { test(Payments.AZUL) }, onRemove = { remove = Payments.AZUL }) },
                    { m -> ProviderCard(m, Payments.CARDNET, "CardNET", accounts.firstOrNull { it.provider == Payments.CARDNET }, busy,
                        "Necesitas tu cuenta de comercio con CardNET con cobro por internet (Botón de Pago).",
                        onConnect = { connect = Payments.CARDNET }, onTest = { test(Payments.CARDNET) }, onRemove = { remove = Payments.CARDNET }) },
                    { m -> PracticeCard(m) },
                )
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(IntrinsicSize.Max)) { cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
                else cards.forEach { it(Modifier.fillMaxWidth()) }
                WhatToCharge()
                Text("Las claves se guardan cifradas en tu nube y nunca se vuelven a mostrar. Apagar un cobro lo quita de la página de reservas al instante; lo ya cobrado no cambia. " +
                    "La tarjeta del cliente se escribe en la página del banco: tu negocio nunca la ve.", fontSize = 12.sp, color = ex.muted)
            }
        }
    }
    }

    connect?.let { p -> ConnectDialog(p, accounts.firstOrNull { it.provider == p }) { connect = null } }
    remove?.let { p ->
        com.vitrinapos.ui.components.ConfirmDialog("¿Desconectar ${Payments.providerName(p)}?",
            "Se borran sus claves de la nube." + (if (s.payDepositProvider == p && s.payDeposit) " La página de reservas deja de pedir depósito." else "") + " Lo ya cobrado no cambia.",
            "Desconectar", onConfirm = {
                scope.launch {
                    runCatching { cloud!!.removePayAccount(p) }.onSuccess { app.toast(it.message) }.onFailure { app.toast(it.message ?: "No se pudo") }
                }
            }, onDismiss = { remove = null }, destructive = true)
    }
}

@Composable
private fun ProviderCard(
    modifier: Modifier, provider: String, bank: String, account: Payments.Account?, busy: Boolean, need: String,
    onConnect: () -> Unit, onTest: () -> Unit, onRemove: () -> Unit,
) {
    val ex = AppTheme.extra
    AppCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Payments.providerName(provider), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.width(8.dp))
            if (account != null) Pill("Conectado", ex.ok, ex.okSoft) else Pill("Sin conectar", ex.muted, ex.line)
        }
        Spacer(Modifier.height(8.dp))
        if (account != null) {
            Text("$bank · comercio ••••${account.hint}")
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ambiente", color = ex.muted, modifier = Modifier.weight(1f))
                Pill(if (account.env == "REAL") "Real" else "Pruebas", if (account.env == "REAL") ex.ok else ex.warn, if (account.env == "REAL") ex.okSoft else ex.warnSoft)
            }
            HorizontalDivider(color = ex.line)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                OutlinedButton(onClick = onTest, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("Probar conexión") }
                OutlinedButton(onClick = onConnect, shape = RoundedCornerShape(12.dp)) { Text("Cambiar claves") }
                TextButton(onClick = onRemove) { Text("Quitar", color = ex.danger) }
            }
        } else {
            Text(need)
            Spacer(Modifier.height(10.dp))
            Button(onClick = onConnect, shape = RoundedCornerShape(12.dp)) { Text("Conectar ${Payments.providerName(provider)}") }
        }
    }
}

@Composable
private fun PracticeCard(modifier: Modifier) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    AppCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Práctica", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.width(8.dp))
            if (s.payPractice) Pill("Encendida", ex.warn, ex.warnSoft) else Pill("Apagada", ex.muted, ex.line)
        }
        Spacer(Modifier.height(8.dp))
        Text("Cobros simulados: todo funciona igual pero nada se cobra. Para probar antes de conectar una cuenta.")
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = {
            scope.launch {
                runCatching {
                    app.repo.updateSettings {
                        // Al apagar la práctica, si los depósitos se cobraban con ella, se apagan.
                        if (it.payPractice) it.copy(payPractice = false, payDeposit = it.payDeposit && it.payDepositProvider != Payments.PRACTICE)
                        else it.copy(payPractice = true, payDepositProvider = if (Payments.ready(it, it.payDepositProvider)) it.payDepositProvider else Payments.PRACTICE)
                    }
                }.onFailure { app.toast(it.message ?: "No se pudo") }
            }
        }, shape = RoundedCornerShape(12.dp)) { Text(if (s.payPractice) "Apagar práctica" else "Encender práctica") }
    }
}

/** Qué se cobra en línea y con qué proveedor. */
@Composable
private fun WhatToCharge() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val ready = Payments.providers.filter { Payments.ready(s, it) }
    var edit by remember { mutableStateOf(false) }
    fun save(f: (com.vitrinapos.data.AppSettings) -> com.vitrinapos.data.AppSettings) = scope.launch {
        runCatching { app.repo.updateSettings(f) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
    }
    AppCard {
        Text("Qué se cobra en línea", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        // Depósito de reservas.
        val where = listOfNotNull("lavadero".takeIf { s.modCarwash }, "masajes".takeIf { s.modSpa }).joinToString(" y ").replaceFirstChar { it.uppercase() }.ifBlank { "Reservas" }
        ChargeRow("Depósito de reservas",
            "$where · ${s.payDepositPct} % del total, mínimo ${Money.format(s.payDepositMin, s.currencySymbol)} · se devuelve si cancela con ${s.payCancelHours} h",
            s.payDeposit, ready, s.payDepositProvider, enabled = ready.isNotEmpty(),
            onProvider = { p -> save { it.copy(payDepositProvider = p) } },
            onToggle = { on -> save { it.copy(payDeposit = on, payDepositProvider = if (Payments.ready(it, it.payDepositProvider)) it.payDepositProvider else ready.first()) } },
            onClick = { edit = !edit })
        if (edit) DepositRules { edit = false }
        if (ready.isEmpty()) Text("Conecta Azul o CardNET (o enciende la práctica) para poder encender un cobro.", fontSize = 12.sp, color = ex.warn)
        if (s.payDeposit && !s.bookingOn) Text("Tu página de reservas está apagada: el depósito se pide cuando la enciendas en Reservas en línea.", fontSize = 12.sp, color = ex.warn)
        HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 4.dp))
        SoonRow("Renovación automática de membresías", "El socio guarda su tarjeta desde su carnet")
        HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 4.dp))
        SoonRow("Enlace de pago por WhatsApp", "Para cobrar una cuenta pendiente o una venta a distancia")
    }
}

@Composable
private fun ChargeRow(
    title: String, sub: String, on: Boolean, providers: List<String>, provider: String, enabled: Boolean,
    onProvider: (String) -> Unit, onToggle: (Boolean) -> Unit, onClick: () -> Unit,
) {
    val ex = AppTheme.extra
    var menu by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val phone = maxWidth < 520.dp
    val text: @Composable () -> Unit = {
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(sub, fontSize = 12.sp, color = ex.muted)
        Text("Toca para cambiar el porcentaje, el mínimo y las horas", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
    }
    val controls: @Composable RowScope.() -> Unit = {
        if (providers.isNotEmpty()) Box {
            OutlinedButton(onClick = { menu = true }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(Payments.providerName(if (provider in providers) provider else providers.first()) + " ▾")
            }
            DropdownMenu(menu, { menu = false }) {
                providers.forEach { p -> DropdownMenuItem(text = { Text(Payments.providerName(p)) }, onClick = { menu = false; onProvider(p) }) }
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(on && enabled, onToggle, enabled = enabled)
    }
    if (phone) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 8.dp)) {
        text()
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, content = controls)
    } else Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { text() }
        controls()
    }
    }
}

@Composable
private fun SoonRow(title: String, sub: String) {
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = ex.muted)
            Text(sub, fontSize = 12.sp, color = ex.muted)
        }
        Pill("Pronto", ex.muted, ex.line)
    }
}

@Composable
private fun DepositRules(onDone: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    var pct by remember { mutableStateOf(s.payDepositPct.toString()) }
    var min by remember { mutableStateOf<Long?>(s.payDepositMin) }
    var hours by remember { mutableStateOf(s.payCancelHours.toString()) }
    val pctN = pct.toIntOrNull()
    val hoursN = hours.toIntOrNull()
    val ok = pctN != null && pctN in 1..100 && (min ?: -1) >= 0 && hoursN != null && hoursN in 0..72
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(pct, { pct = it.filter(Char::isDigit).take(3) }, "% del total", Modifier.weight(1f), keyboard = KeyboardType.Number,
                error = if (pctN == null || pctN !in 1..100) "De 1 a 100" else null)
            MoneyInput(min, { min = it }, "Mínimo", Modifier.weight(1f))
            TextInput(hours, { hours = it.filter(Char::isDigit).take(2) }, "Horas para cancelar", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        Text("Ejemplo: una reserva de ${Money.format(145_000, s.currencySymbol)} pide ${Money.format(Payments.deposit(145_000, pctN ?: 0, min ?: 0), s.currencySymbol)}. " +
            "Si cancela con ${hoursN ?: 0} horas o más de anticipación, se le devuelve; si cancela después o no viene, el depósito se queda.", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = ok, onClick = {
                scope.launch {
                    runCatching { app.repo.updateSettings { it.copy(payDepositPct = pctN!!, payDepositMin = min ?: 0, payCancelHours = hoursN!!) } }
                        .onSuccess { app.toast("Guardado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            }, shape = RoundedCornerShape(12.dp)) { Text("Guardar") }
            TextButton(onClick = onDone) { Text("Cancelar") }
        }
    }
}

@Composable
private fun ConnectDialog(provider: String, current: Payments.Account?, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val fields = providerFields.getValue(provider)
    val values = remember { mutableStateMapOf<String, String>() }
    var env by remember { mutableStateOf(current?.env ?: "TEST") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Al cambiar solo el ambiente se pueden dejar las claves vacías (se usan las que ya estaban).
    val ok = (current != null && fields.all { values[it.key].isNullOrBlank() }) || fields.all { !values[it.key].isNullOrBlank() }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (current != null) "Claves de ${Payments.providerName(provider)}" else "Conectar ${Payments.providerName(provider)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Estos datos te los da ${Payments.providerName(provider)} al afiliarte al cobro por internet. Se guardan cifrados en tu nube y no se vuelven a mostrar." +
                    (if (current != null) " Deja los campos vacíos para cambiar solo el ambiente." else ""), fontSize = 13.sp, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = env == "TEST", onClick = { env = "TEST" }, label = { Text("Pruebas") })
                    FlatFilterChip(selected = env == "REAL", onClick = { env = "REAL" }, label = { Text("Real (cobra de verdad)") })
                }
                fields.forEach { f ->
                    TextInput(values[f.key] ?: "", { v -> values[f.key] = if (f.digits) v.filter(Char::isDigit).take(20) else v.take(120) }, f.label,
                        keyboard = if (f.digits) KeyboardType.Number else if (f.secret) KeyboardType.Password else KeyboardType.Text,
                        visual = if (f.secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            Button(enabled = ok && !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching { app.graph.cloud!!.savePayAccount(provider, env, values.filterValues { it.isNotBlank() }) }
                        .onSuccess { app.toast(it.message); onDismiss() }.onFailure { error = it.message ?: "No se pudo conectar" }
                    busy = false
                }
            }, shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Guardando…" else "Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancelar") } },
    )
}

// ---------------------------------------------------------------------------
// Cobros recibidos
// ---------------------------------------------------------------------------

@Composable
fun PaymentsReceivedScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val since = remember { Time.addDays(Time.startOfDay(), -120) }
    val list by remember { app.repo.paymentsFlow(since) }.collectAsState(emptyList())
    var tab by remember { mutableStateOf(0) }
    var refund by remember { mutableStateOf<Payment?>(null) }
    val monthStart = remember { Time.local(Time.now()).date.let { Time.startOfDay(Time.addDays(Time.startOfDay(), -(it.dayOfMonth - 1))) } }
    val month = list.filter { it.createdAt >= monthStart && it.status in setOf(Payments.APPROVED, Payments.TO_REFUND, Payments.REFUNDED) }
    val toRefund = list.count { it.status == Payments.TO_REFUND }
    val failed = list.count { it.status == Payments.DECLINED || it.status == Payments.EXPIRED }
    val shown = when (tab) {
        1 -> list.filter { it.kind == Payments.DEPOSIT }
        2 -> list.filter { it.status == Payments.TO_REFUND }
        3 -> list.filter { it.status == Payments.DECLINED || it.status == Payments.EXPIRED }
        else -> list
    }
    val monthName = remember { listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")[Time.local(Time.now()).monthNumber - 1] }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cobros recibidos", subtitle = "$monthName · ${month.size} ${if (month.size == 1) "cobro" else "cobros"} · ${Money.format(month.sumOf { it.amount }, s.currencySymbol)}", onBack = { app.back() })
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlatFilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Todos") })
            FlatFilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Depósitos") })
            FlatFilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Por devolver" + if (toRefund > 0) " · $toRefund" else "") })
            FlatFilterChip(selected = tab == 3, onClick = { tab = 3 }, label = { Text("Fallidos" + if (failed > 0) " · $failed" else "") })
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 860.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (shown.isEmpty()) AppCard {
                    Text(if (list.isEmpty()) "Todavía no hay cobros en línea." else "No hay cobros aquí.", fontWeight = FontWeight.SemiBold)
                    Text("Cuando un cliente pague el depósito de su reserva, aparece aquí al instante.", fontSize = 13.sp, color = ex.muted)
                } else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        listOf("Fecha" to 1f, "Cliente" to 1.4f, "Qué se cobró" to 2f, "Por" to 0.8f, "Tarjeta" to 1.1f, "Monto" to 1f, "Estado" to 2f, "" to 1.1f).forEach { (t, w) ->
                            Text(t, fontSize = 12.sp, color = ex.muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(w))
                        }
                    }
                    shown.forEachIndexed { i, p ->
                        if (i > 0 || wide) HorizontalDivider(color = ex.line)
                        PaymentRow(p, wide, s.currencySymbol) { refund = p }
                    }
                }
                Text("Un depósito aprobado se descuenta al cobrar la reserva en la caja: va en la misma factura (e-CF) como pago con tarjeta. " +
                    "Para devolver, hazlo en el portal de ${listOf("Azul", "CardNET").joinToString(" o ")} y márcalo aquí.", fontSize = 12.sp, color = ex.muted)
            }
        }
    }
    refund?.let { p -> RefundDialog(p) { refund = null } }
}

@Composable
private fun statusPill(p: Payment): Pair<Pair<Color, Color>, String> {
    val ex = AppTheme.extra
    val colors = when (p.status) {
        Payments.APPROVED -> ex.ok to ex.okSoft
        Payments.DECLINED -> ex.danger to ex.dangerSoft
        Payments.TO_REFUND -> ex.warn to ex.warnSoft
        else -> ex.muted to ex.line
    }
    return colors to Payments.statusName(p.status)
}

@Composable
private fun PaymentRow(p: Payment, wide: Boolean, currency: String, onRefund: () -> Unit) {
    val ex = AppTheme.extra
    val (colors, label) = statusPill(p)
    val note = when {
        p.status == Payments.APPROVED && p.saleId != null -> "Usado en la venta"
        else -> p.message
    }
    val canRefund = (p.status == Payments.APPROVED && p.saleId == null) || p.status == Payments.TO_REFUND
    val by = Payments.providerName(p.provider)
    val action: @Composable () -> Unit = {
        if (canRefund) {
            if (p.status == Payments.TO_REFUND) Button(onClick = onRefund, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Devolver") }
            else OutlinedButton(onClick = onRefund, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Devolver") }
        }
    }
    if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(Time.dateTime(p.createdAt), modifier = Modifier.weight(1f), fontSize = 14.sp)
        Text(p.clientName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.4f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(p.concept, modifier = Modifier.weight(2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(by, modifier = Modifier.weight(0.8f))
        Text(p.card.ifBlank { "—" }, modifier = Modifier.weight(1.1f))
        Text(Money.format(p.amount, currency), modifier = Modifier.weight(1f))
        Column(Modifier.weight(2f)) {
            Pill(label, colors.first, colors.second)
            if (note.isNotBlank()) Text(note, fontSize = 12.sp, color = if (p.status == Payments.DECLINED) ex.danger else ex.muted, maxLines = 2)
        }
        Box(Modifier.weight(1.1f), contentAlignment = Alignment.CenterEnd) { action() }
    } else Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.clientName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Money.format(p.amount, currency), fontWeight = FontWeight.Bold)
        }
        Text("${p.concept} · $by" + (if (p.card.isNotBlank()) " · ${p.card}" else "") + " · ${Time.dateTime(p.createdAt)}", fontSize = 12.sp, color = ex.muted)
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Pill(label, colors.first, colors.second)
                if (note.isNotBlank()) Text(note, fontSize = 12.sp, color = if (p.status == Payments.DECLINED) ex.danger else ex.muted)
            }
            action()
        }
    }
}

@Composable
private fun RefundDialog(p: Payment, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var note by remember { mutableStateOf("") }
    val practice = p.provider == Payments.PRACTICE
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Devolver ${Money.format(p.amount, app.settings.currencySymbol)} a ${p.clientName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (practice) "Es un cobro de práctica: no se movió dinero. Al marcarlo queda como devuelto."
                    else "1. Entra al portal de ${Payments.providerName(p.provider)} y haz la devolución de esta transacción" +
                        (if (p.authCode.isNotBlank()) " (autorización ${p.authCode})" else "") + ".\n2. Luego márcala aquí como devuelta.", fontSize = 14.sp)
                TextInput(note, { note = it.take(120) }, "Nota (opcional)")
            }
        },
        confirmButton = {
            Button(onClick = {
                scope.launch {
                    runCatching { app.repo.refundPayment(p.id, note) }.onSuccess { app.toast("Marcado como devuelto"); onDismiss() }
                        .onFailure { app.toast(it.message ?: "No se pudo") }
                }
            }, shape = RoundedCornerShape(12.dp)) { Text("Ya lo devolví") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
