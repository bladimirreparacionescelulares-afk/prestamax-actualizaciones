package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Payments
import com.vitrinapos.data.TasaDolar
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
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

// ============================================================================
// Cobros en línea: conectar Azul o CardNET (o la práctica), qué se cobra y lo cobrado
// ============================================================================

/** Solo para las capturas de prueba: muestra la pantalla sin estar en la nube. */
object PayPreview {
    var on = false; var tab = 0; var draft: PayLinkDraft? = null
    /** La hoja de la tasa del dólar abierta y la lectura de la nube que se muestra (sin nube). */
    var rateSheet = false; var reading: com.vitrinapos.net.DollarRateInfo? = null
}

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
    Payments.PAYPAL to listOf(
        ProviderField("clientId", "Client ID"),
        ProviderField("secret", "Secret", secret = true),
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
        ScreenHeader("Cobros en línea", subtitle = "Cobra depósitos y enlaces con tarjeta o PayPal, en tus propias cuentas", onBack = { app.back() }) {
            if (app.allows(Screen.PaymentsReceived)) {
                if (phone) FilledTonalButton(onClick = { app.open(Screen.PaymentsReceived) }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Recibidos") }
                else OutlinedButton(onClick = { app.open(Screen.PaymentsReceived) }, shape = RoundedCornerShape(12.dp)) { Text("Cobros recibidos") }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    { m -> ProviderCard(m, Payments.PAYPAL, "PayPal Business", accounts.firstOrNull { it.provider == Payments.PAYPAL }, busy,
                        "Para que tus clientes paguen con PayPal (en dólares). Necesitas una cuenta PayPal Business.",
                        onConnect = { connect = Payments.PAYPAL }, onTest = { test(Payments.PAYPAL) }, onRemove = { remove = Payments.PAYPAL }) },
                    { m -> PracticeCard(m) },
                )
                if (wide) cards.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(IntrinsicSize.Max)) { row.forEach { it(Modifier.weight(1f).fillMaxHeight()) } } }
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
            if (account?.vault == true) { Spacer(Modifier.width(6.dp)); Pill("Cobra membresías solas", ex.ok, ex.okSoft) }
        }
        Spacer(Modifier.height(8.dp))
        if (account != null) {
            Text("$bank · ${if (provider == Payments.PAYPAL) "cuenta" else "comercio"} ••••${account.hint}")
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ambiente", color = ex.muted, modifier = Modifier.weight(1f))
                Pill(if (account.env == "REAL") "Real" else if (provider == Payments.PAYPAL) "Sandbox" else "Pruebas", if (account.env == "REAL") ex.ok else ex.warn, if (account.env == "REAL") ex.okSoft else ex.warnSoft)
            }
            if (provider == Payments.PAYPAL) PaypalRate()
            HorizontalDivider(color = ex.line)
            Spacer(Modifier.height(8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
    val ready = Payments.cardProviders.filter { Payments.ready(s, it) }
    val paypal = Payments.paypalReady(s)
    var edit by remember { mutableStateOf(false) }
    fun save(f: (com.vitrinapos.data.AppSettings) -> com.vitrinapos.data.AppSettings) = scope.launch {
        runCatching { app.repo.updateSettings(f) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
    }
    AppCard {
        Text("Qué se cobra en línea", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        // Depósito de reservas.
        val where = listOfNotNull("lavadero".takeIf { app.sees(com.vitrinapos.data.Feature.CARWASH, s) }, "masajes".takeIf { app.sees(com.vitrinapos.data.Feature.SPA, s) }).joinToString(" y ").replaceFirstChar { it.uppercase() }.ifBlank { "Reservas" }
        // Con lavadero y masajes, cada página tiene su depósito (sus filas salen debajo, cada una con su "Cambiar").
        val two = app.sees(com.vitrinapos.data.Feature.CARWASH, s) && app.sees(com.vitrinapos.data.Feature.SPA, s)
        ChargeRow("Depósito de reservas",
            if (two) "$where · lo que se pide para apartar la cita"
            else "$where · ${s.payDepositPct} % del total, mínimo ${Money.format(s.payDepositMin, s.currencySymbol)} · se devuelve si cancela con ${s.payCancelHours} h",
            s.payDeposit, ready, s.payDepositProvider, enabled = ready.isNotEmpty() || paypal,
            onProvider = { p -> save { it.copy(payDepositProvider = p) } },
            onToggle = { on -> save { it.copy(payDeposit = on, payDepositProvider = if (Payments.ready(it, it.payDepositProvider) || ready.isEmpty()) it.payDepositProvider else ready.first(),
                payDepositPaypal = it.payDepositPaypal || (on && ready.isEmpty())) } },
            paypal = if (paypal) s.payDepositPaypal else null, onPaypal = { v -> save { it.copy(payDepositPaypal = v) } },
            hint = if (two) null else "Toca para cambiar el porcentaje, el mínimo y las horas", onClick = { if (!two) edit = !edit })
        if (two) DepositPages() else if (edit) DepositRules { edit = false }
        if (ready.isEmpty() && !paypal) Text("Conecta Azul, CardNET o PayPal (o enciende la práctica) para poder encender un cobro." +
            (if (Payments.ready(s, Payments.PAYPAL) && s.payPaypalRate <= 0) " A PayPal le falta la tasa del dólar." else ""), fontSize = 12.sp, color = ex.warn)
        if (s.payDeposit && com.vitrinapos.data.BookingKind.all.none { com.vitrinapos.data.Bookings.moduleOn(s, it) && com.vitrinapos.data.Bookings.conf(s, it).on })
            Text("Tu página de reservas está apagada: el depósito se pide cuando la enciendas en Reservas en línea.", fontSize = 12.sp, color = ex.warn)
        HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 4.dp))
        if (app.sees(com.vitrinapos.data.Feature.CARWASH, s) || app.sees(com.vitrinapos.data.Feature.SPA, s)) AutoMembersRow()
        HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 4.dp))
        ChargeRow("Enlace de pago por WhatsApp", "Para cobrar una cuenta pendiente, el adelanto de una cotización o una venta a distancia",
            s.payLink, ready, s.payLinkProvider, enabled = ready.isNotEmpty() || paypal, hint = null,
            onProvider = { p -> save { it.copy(payLinkProvider = p) } },
            onToggle = { on -> save { it.copy(payLink = on, payLinkProvider = if (Payments.ready(it, it.payLinkProvider) || ready.isEmpty()) it.payLinkProvider else ready.first(),
                payLinkPaypal = it.payLinkPaypal || (on && ready.isEmpty())) } },
            paypal = if (paypal) s.payLinkPaypal else null, onPaypal = { v -> save { it.copy(payLinkPaypal = v) } },
            onClick = {})
    }
}

@Composable
private fun ChargeRow(
    title: String, sub: String, on: Boolean, providers: List<String>, provider: String, enabled: Boolean, hint: String?,
    onProvider: (String) -> Unit, onToggle: (Boolean) -> Unit, onClick: () -> Unit,
    /** null = PayPal no está listo; si no, si este cobro ofrece también PayPal. */
    paypal: Boolean? = null, onPaypal: (Boolean) -> Unit = {},
) {
    val ex = AppTheme.extra
    var menu by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val phone = maxWidth < 520.dp
    val text: @Composable () -> Unit = {
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(sub, fontSize = 12.sp, color = ex.muted)
        hint?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary) }
    }
    val controls: @Composable RowScope.() -> Unit = {
        if (paypal != null) {
            FlatFilterChip(selected = paypal, onClick = { onPaypal(!paypal) }, label = { Text(if (paypal) "✓ También PayPal" else "+ PayPal") })
            Spacer(Modifier.width(8.dp))
        }
        if (providers.isNotEmpty()) Box {
            OutlinedButton(onClick = { menu = true }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text("Tarjeta: " + Payments.providerName(if (provider in providers) provider else providers.first()) + " ▾")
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

/** "Cobrar membresías solas" (Cobros 2 · Parte B): apagado hasta que el dueño lo encienda. */
@Composable
private fun AutoMembersRow() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val providers = Payments.autoProviders(s)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val phone = maxWidth < 520.dp
        val text: @Composable () -> Unit = {
            Text("Cobrar membresías solas", fontWeight = FontWeight.SemiBold)
            Text(if (providers.isNotEmpty()) "El cliente guarda su tarjeta con un enlace por WhatsApp y su membresía se cobra sola el día que vence · con " +
                providers.joinToString(" o ") { Payments.providerName(it) }
                else "Necesita Azul con su API (Auth1, Auth2 y certificado: toca Cambiar claves en Azul) o PayPal con la tasa del dólar",
                fontSize = 12.sp, color = if (providers.isEmpty()) ex.warn else ex.muted)
            if (s.payAutoMembers && providers.isNotEmpty()) Text("En cada membresía: Enviar enlace para guardar su tarjeta", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
        }
        val toggle: @Composable () -> Unit = {
            Switch(s.payAutoMembers && providers.isNotEmpty(), { on ->
                scope.launch { runCatching { app.repo.updateSettings { it.copy(payAutoMembers = on) } }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
            }, enabled = providers.isNotEmpty())
        }
        if (phone) Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            text()
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) { toggle() }
        } else Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { text() }
            Spacer(Modifier.width(10.dp))
            toggle()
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

/**
 * Lavadero y masajes: el depósito de cada página de reservas, con su "Cambiar" (abre [DepositRules] solo para esa página).
 * En el celular, el texto corto.
 */
@Composable
private fun DepositPages() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    var editing by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val phone = maxWidth < 520.dp
        // En la computadora, con una raya a la izquierda (son parte del renglón de arriba).
        val line = ex.line
        Column(Modifier.fillMaxWidth().then(if (phone) Modifier else Modifier.drawBehind { drawRect(line, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height)) }
            .padding(start = 13.dp)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(com.vitrinapos.data.BookingKind.WASH, com.vitrinapos.data.BookingKind.SPA).forEach { k ->
                val c = com.vitrinapos.data.Bookings.conf(s, k)
                val min = Money.format(c.depositMin, s.currencySymbol)
                val rule = when {
                    !c.deposit -> "No pide depósito"
                    phone -> "${c.depositPct} %" + (if (c.depositMin > 0) " · mín. $min" else "") + " · ${c.cancelHours} h"
                    else -> "${c.depositPct} % del total" + (if (c.depositMin > 0) " · mínimo $min" else "") + " · se devuelve si cancela con ${c.cancelHours} h"
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ex.line.copy(alpha = 0.45f)).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Color(com.vitrinapos.data.Bookings.swatch(c.color, k).main)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(com.vitrinapos.data.BookingKind.label(k), fontWeight = FontWeight.SemiBold)
                        Text(rule, fontSize = 12.sp, color = ex.muted)
                    }
                    if (app.can(com.vitrinapos.data.Permission.SETTINGS))
                        TextButton(onClick = { editing = if (editing == k) null else k }) { Text("Cambiar", fontWeight = FontWeight.Bold) }
                }
            }
            editing?.let { k -> key(k) { DepositRules(kind = k) { editing = null } } }
        }
    }
}

/** El porcentaje, el mínimo y las horas del depósito: de todo (un solo módulo) o, con [kind], solo de esa página de reservas. */
@Composable
private fun DepositRules(kind: String? = null, onDone: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val page = kind?.let { com.vitrinapos.data.Bookings.conf(s, it) }
    var pct by remember { mutableStateOf((page?.depositPct ?: s.payDepositPct).toString()) }
    var min by remember { mutableStateOf<Long?>(page?.depositMin ?: s.payDepositMin) }
    var hours by remember { mutableStateOf((page?.cancelHours ?: s.payCancelHours).toString()) }
    val pctN = pct.toIntOrNull()
    val hoursN = hours.toIntOrNull()
    // La página acepta hasta 720 horas (como en su Reservas en línea); lo de todo, hasta 72.
    val ok = pctN != null && pctN in 1..100 && (min ?: -1) >= 0 && hoursN != null && hoursN in 0..(if (kind != null) 720 else 72)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (kind != null) Text("Depósito de la página de ${if (kind == com.vitrinapos.data.BookingKind.WASH) "lavadero" else "masajes"}", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(pct, { pct = it.filter(Char::isDigit).take(3) }, "% del total", Modifier.weight(1f), keyboard = KeyboardType.Number,
                error = if (pctN == null || pctN !in 1..100) "De 1 a 100" else null)
            MoneyInput(min, { min = it }, "Mínimo", Modifier.weight(1f))
            TextInput(hours, { hours = it.filter(Char::isDigit).take(if (kind != null) 3 else 2) }, "Horas para cancelar", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        Text("Ejemplo: una reserva de ${Money.format(145_000, s.currencySymbol)} pide ${Money.format(Payments.deposit(145_000, pctN ?: 0, min ?: 0), s.currencySymbol)}. " +
            "Si cancela con ${hoursN ?: 0} horas o más de anticipación, se le devuelve; si cancela después o no viene, el depósito se queda.", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = ok, onClick = {
                scope.launch {
                    runCatching {
                        app.repo.updateSettings {
                            if (kind != null) com.vitrinapos.data.Bookings.depositForPage(it, kind, pctN!!, min ?: 0, hoursN!!)
                            else {
                                // Va a las dos páginas de reservas (lavadero y masajes), que guardan cada una lo suyo.
                                fun page(k: String) = com.vitrinapos.data.Bookings.encode(com.vitrinapos.data.Bookings.conf(it, k).copy(depositPct = pctN!!, depositMin = min ?: 0, cancelHours = hoursN!!))
                                it.copy(payDepositPct = pctN!!, payDepositMin = min ?: 0, payCancelHours = hoursN!!)
                                    .copy(bookingWash = page(com.vitrinapos.data.BookingKind.WASH), bookingSpa = page(com.vitrinapos.data.BookingKind.SPA))
                            }
                        }
                    }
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
    var rate by remember { mutableStateOf(app.settingsNow.payPaypalRate.takeIf { it > 0 }?.let { "%.2f".format(it / 100.0) } ?: "") }
    val rateCents = rate.replace(",", ".").toDoubleOrNull()?.let { Math.round(it * 100) } ?: 0L
    val isPaypal = provider == Payments.PAYPAL
    // Azul: su API (opcional) para cobrar membresías solas con la tarjeta guardada.
    val files = com.vitrinapos.platform.rememberFileExchange()
    var certBytes by remember { mutableStateOf<ByteArray?>(null) }
    var showApi by remember { mutableStateOf(provider == Payments.AZUL && current?.vault == true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Al cambiar solo el ambiente se pueden dejar las claves vacías (se usan las que ya estaban).
    val ok = ((current != null && fields.all { values[it.key].isNullOrBlank() }) || fields.all { !values[it.key].isNullOrBlank() }) && (!isPaypal || rateCents in 1_00..1000_00)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (current != null) "Claves de ${Payments.providerName(provider)}" else "Conectar ${Payments.providerName(provider)}") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text((if (isPaypal) "Necesitas una cuenta PayPal Business. En developer.paypal.com → Apps & Credentials creas una app y copias el Client ID y el Secret."
                    else "Estos datos te los da ${Payments.providerName(provider)} al afiliarte al cobro por internet.") + " Se guardan cifrados en tu nube y no se vuelven a mostrar." +
                    (if (current != null) " Deja los campos vacíos para cambiar solo el ambiente." else ""), fontSize = 13.sp, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = env == "TEST", onClick = { env = "TEST" }, label = { Text(if (isPaypal) "Pruebas (sandbox)" else "Pruebas") })
                    FlatFilterChip(selected = env == "REAL", onClick = { env = "REAL" }, label = { Text("Real (cobra de verdad)") })
                }
                fields.forEach { f ->
                    TextInput(values[f.key] ?: "", { v -> values[f.key] = if (f.digits) v.filter(Char::isDigit).take(20) else v.take(120) }, f.label,
                        keyboard = if (f.digits) KeyboardType.Number else if (f.secret) KeyboardType.Password else KeyboardType.Text,
                        visual = if (f.secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
                }
                if (provider == Payments.AZUL) {
                    if (!showApi) TextButton(onClick = { showApi = true }, contentPadding = PaddingValues(0.dp)) { Text("+ Para cobrar membresías solas (API de Azul, opcional)") }
                    else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("API de Azul (para cobrar membresías solas)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Azul te da Auth1, Auth2 y un certificado (.p12) al afiliarte a su API (Webservices). Con eso, la tarjeta que guarda el cliente se puede cobrar sola." +
                            (if (current?.vault == true) " Ya está puesta: deja vacío para no cambiarla." else ""), fontSize = 12.sp, color = AppTheme.extra.muted)
                        TextInput(values["auth1"] ?: "", { values["auth1"] = it.take(120) }, "Auth1")
                        TextInput(values["auth2"] ?: "", { values["auth2"] = it.take(120) }, "Auth2", keyboard = KeyboardType.Password, visual = PasswordVisualTransformation())
                        OutlinedButton(onClick = {
                            files.open(arrayOf("application/x-pkcs12", "application/octet-stream", "*/*"), read = { certBytes = it.readBytes() }, onDone = { ok -> if (!ok) app.toast("No se abrió el archivo") })
                        }, shape = RoundedCornerShape(12.dp)) { Text(if (certBytes == null) "Elegir el certificado .p12" else "Certificado listo (${(certBytes!!.size + 1023) / 1024} KB)") }
                        TextInput(values["azulCertPass"] ?: "", { values["azulCertPass"] = it.take(120) }, "Contraseña del certificado", visual = PasswordVisualTransformation())
                    }
                }
                if (isPaypal) {
                    TextInput(rate, { rate = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(8) }, "Tasa del dólar (RD$ por US$1)", keyboard = KeyboardType.Decimal,
                        error = if (rate.isNotBlank() && rateCents !in 1_00..1000_00) "Escribe la tasa, por ejemplo 59.35" else null)
                    if (rateCents > 0) Text("Ejemplo: un depósito de RD$500 se cobra como US$${"%.2f".format(Payments.usd(50_000, rateCents) / 100.0)}.", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = ok && !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching {
                        if (isPaypal) app.repo.updateSettings { it.copy(payPaypalRate = rateCents) }
                        app.graph.cloud!!.savePayAccount(provider, env, values.filterValues { it.isNotBlank() } +
                            (certBytes?.let { mapOf("azulCert" to java.util.Base64.getEncoder().encodeToString(it)) } ?: emptyMap()))
                    }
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
    var tab by remember { mutableStateOf(PayPreview.tab) }
    var refund by remember { mutableStateOf<Payment?>(null) }
    val links by remember { app.repo.payLinksFlow(since) }.collectAsState(emptyList())
    val now = remember(links) { Time.now() }
    val waiting = links.count { Payments.linkState(it.status, it.expiresAt, now) == Payments.LINK_OPEN }
    var newLink by remember { mutableStateOf(PayPreview.draft) }
    val monthStart = remember { Time.local(Time.now()).date.let { Time.startOfDay(Time.addDays(Time.startOfDay(), -(it.dayOfMonth - 1))) } }
    val month = list.filter { it.createdAt >= monthStart && it.status in setOf(Payments.APPROVED, Payments.TO_REFUND, Payments.REFUNDED) }
    val toRefund = list.count { it.status == Payments.TO_REFUND }
    val failed = list.count { it.status == Payments.DECLINED || it.status == Payments.EXPIRED }
    val shown = when (tab) {
        1 -> list.filter { it.kind == Payments.DEPOSIT }
        3 -> list.filter { it.status == Payments.TO_REFUND }
        4 -> list.filter { it.status == Payments.DECLINED || it.status == Payments.EXPIRED }
        else -> list
    }
    var phoneW by remember { mutableStateOf(false) }
    val monthName = remember { listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")[Time.local(Time.now()).monthNumber - 1] }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cobros recibidos", subtitle = "$monthName · ${month.size} ${if (month.size == 1) "cobro" else "cobros"} · ${Money.format(month.sumOf { it.amount }, s.currencySymbol)}", onBack = { app.back() }) {
            if (Payments.linksOn(s) && (app.graph.cloud != null || PayPreview.on)) Button(onClick = { newLink = PayLinkDraft(Payments.TO_SALE, concept = "Venta a distancia") },
                shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text(if (phoneW) "+ Enlace" else "Nuevo enlace") }
        }
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlatFilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Todos") })
            FlatFilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Depósitos") })
            FlatFilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Enlaces" + if (waiting > 0) " · $waiting esperando" else "") })
            FlatFilterChip(selected = tab == 3, onClick = { tab = 3 }, label = { Text("Por devolver" + if (toRefund > 0) " · $toRefund" else "") })
            FlatFilterChip(selected = tab == 4, onClick = { tab = 4 }, label = { Text("Fallidos" + if (failed > 0) " · $failed" else "") })
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 860.dp
            SideEffect { phoneW = maxWidth < 600.dp }
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (tab == 2) { LinksList(links, wide, now) { newLink = it } } else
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
                Text(if (tab == 2) "Un enlace pagado entra solo: el abono a su cuenta por cobrar, o queda pagado para descontarlo al registrar la venta (o la cotización). Uno vencido o anulado ya no se puede pagar."
                    else "Un depósito aprobado se descuenta al cobrar la reserva en la caja: va en la misma factura (e-CF) como pago con tarjeta. " +
                    "Para devolver, hazlo en el portal de Azul o CardNET (o en tu cuenta de PayPal) y márcalo aquí. Lo de PayPal se cobra en dólares: se ven los dos montos.", fontSize = 12.sp, color = ex.muted)
            }
        }
    }
    refund?.let { p -> RefundDialog(p) { refund = null } }
    newLink?.let { d -> PayLinkDialog(d) { newLink = null } }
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
        Text(p.card.ifBlank { "—" }, modifier = Modifier.weight(1.1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(Modifier.weight(1f)) {
            Text(Money.format(p.amount, currency))
            if (p.usd > 0) Text(usdText(p.usd), fontSize = 12.sp, color = ex.muted)
        }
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
        Text("${p.concept} · $by" + (if (p.usd > 0) " · ${usdText(p.usd)}" else "") + (if (p.card.isNotBlank()) " · ${p.card}" else "") + " · ${Time.dateTime(p.createdAt)}", fontSize = 12.sp, color = ex.muted)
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
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Devolver ${Money.format(p.amount, app.settings.currencySymbol)} a ${p.clientName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (practice) "Es un cobro de práctica: no se movió dinero. Al marcarlo queda como devuelto."
                    else "1. Entra ${if (p.provider == Payments.PAYPAL) "a tu cuenta de PayPal" else "al portal de " + Payments.providerName(p.provider)} y haz la devolución de esta transacción" +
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

// ---------------------------------------------------------------------------
// Enlace de pago por WhatsApp
// ---------------------------------------------------------------------------

/** Lo que se quiere cobrar con un enlace. [max]: lo más que se puede cobrar (null = sin tope). */
data class PayLinkDraft(
    val target: String, val clientId: Long? = null, val quoteId: Long? = null, val clientName: String = "", val phone: String = "",
    val concept: String = "", val detail: String = "", val max: Long? = null, val amount: Long? = null, val subtitle: String = "",
)

/** Dirección pública de un enlace ya creado. */
suspend fun payLinkUrl(app: com.vitrinapos.AppState, code: String): String =
    (com.vitrinapos.ui.screens.BookingPreview.base ?: runCatching { app.graph.cloud!!.bookingBase() }.getOrDefault("")) + "/p/" + code

/** Manda el mensaje con el enlace por WhatsApp (o lo copia si no se puede abrir). */
fun sendLinkWhatsApp(app: com.vitrinapos.AppState, phone: String, text: String) {
    val number = com.vitrinapos.data.whatsappNumber(phone, app.settingsNow.whatsappCountry)
    val url = "https://wa.me/${number ?: ""}?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Enlace de pago"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
}

@Composable
fun PayLinkDialog(draft: PayLinkDraft, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val provider = Payments.linkProvider(s) ?: Payments.PAYPAL.takeIf { Payments.linkPaypal(s) }
    val free = draft.target == Payments.TO_SALE && draft.clientId == null
    var name by remember { mutableStateOf(draft.clientName) }
    var phone by remember { mutableStateOf(draft.phone) }
    var all by remember { mutableStateOf(draft.max != null && draft.amount == null) }
    var other by remember { mutableStateOf<Long?>(draft.amount ?: if (draft.max == null) null else draft.max) }
    var concept by remember { mutableStateOf(draft.concept) }
    var days by remember { mutableStateOf(3) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var made by remember { mutableStateOf<String?>(null) }
    val amount = if (all) draft.max ?: 0 else other ?: 0
    val over = draft.max != null && amount > draft.max
    val ok = provider != null && amount > 0 && !over && name.isNotBlank()
    val sym = s.currencySymbol
    val preview = Payments.linkMessage(name, Money.format(amount, sym), s.businessName, concept.trim(), made ?: "…/p/(código)")

    fun go(then: (String, String) -> Unit) {
        if (busy) return
        made?.let { then(it, Payments.linkMessage(name, Money.format(amount, sym), s.businessName, concept.trim(), it)); return }
        busy = true; error = null
        scope.launch {
            runCatching {
                app.graph.cloud!!.createPayLink(com.vitrinapos.net.PayLinkReq(draft.target, draft.clientId, draft.quoteId, name.trim(), phone.trim(), concept.trim(),
                    if (all) draft.detail else "", amount, days))
            }.onSuccess { r ->
                made = r.url
                then(r.url, Payments.linkMessage(name, Money.format(amount, sym), s.businessName, concept.trim(), r.url))
            }.onFailure { error = it.message ?: "No se pudo crear el enlace" }
            busy = false
        }
    }

    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Column {
                Text("Enviar enlace de pago")
                if (draft.subtitle.isNotBlank()) Text(draft.subtitle, fontSize = 13.sp, color = ex.muted)
            }
        },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (provider == null) {
                    Text("Los enlaces de pago están apagados. Enciéndelos en Más → Cobros en línea.", color = ex.warn, fontSize = 14.sp)
                    return@Column
                }
                if (free) {
                    TextInput(name, { name = it.take(80) }, "Nombre del cliente")
                    TextInput(phone, { phone = it.take(20) }, "WhatsApp del cliente", keyboard = KeyboardType.Phone)
                }
                if (draft.max != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = all, onClick = { all = true }, label = { Text("Todo · ${Money.format(draft.max, sym)}") })
                    FlatFilterChip(selected = !all, onClick = { all = false }, label = { Text("Otro monto") })
                }
                if (!all) MoneyInput(other, { other = it }, "Monto a cobrar", error = if (over) "Pasa de ${Money.format(draft.max!!, sym)}" else null)
                TextInput(concept, { concept = it.take(120) }, "Por qué le cobras (lo ve el cliente)")
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Vence en", color = ex.muted, fontSize = 13.sp)
                    listOf(1, 3, 7, 15).forEach { d -> FlatFilterChip(selected = days == d, onClick = { days = d }, label = { Text(if (d == 1) "1 día" else "$d días") }) }
                }
                Text("El cliente paga con " + listOfNotNull(Payments.linkProvider(s)?.let { "tarjeta (${Payments.providerName(it)})" },
                    "PayPal (${usdText(Payments.usd(amount, s.payPaypalRate))})".takeIf { Payments.linkPaypal(s) }).joinToString(" o ") +
                    (if (provider == Payments.PRACTICE) " · práctica: no se cobra nada" else ""), fontSize = 13.sp, color = ex.muted)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(12.dp)) {
                    Text("Así le llega por WhatsApp:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(preview, fontSize = 13.sp)
                }
                Text("Al pagar, " + (if (draft.target == Payments.TO_RECEIVABLE) "el abono se anota solo en su cuenta" else "queda pagado para descontarlo al registrar la venta") +
                    " y te llega el aviso. Puedes anular el enlace cuando quieras.", fontSize = 12.sp, color = ex.muted)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = ok && !busy, onClick = {
                    go { url, _ -> clipboard.setText(androidx.compose.ui.text.AnnotatedString(url)); app.toastCopied("Enlace copiado") }
                }, shape = RoundedCornerShape(12.dp)) { Text("Copiar enlace") }
                Button(enabled = ok && !busy, onClick = { go { _, text -> sendLinkWhatsApp(app, phone, text); onDismiss() } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366), contentColor = Color.White), shape = RoundedCornerShape(12.dp)) {
                    Text(if (busy) "Creando…" else "Enviar por WhatsApp")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(if (made != null) "Cerrar" else "Cancelar") } },
    )
}

/** Los enlaces enviados: esperando, pagados, vencidos o anulados. */
@Composable
private fun LinksList(links: List<com.vitrinapos.db.PayLink>, wide: Boolean, now: Long, onAnother: (PayLinkDraft) -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    var cancel by remember { mutableStateOf<com.vitrinapos.db.PayLink?>(null) }
    if (links.isEmpty()) { AppCard {
        Text("Todavía no has enviado enlaces de pago.", fontWeight = FontWeight.SemiBold)
        Text("Desde la cuenta por cobrar de un cliente, una cotización o “Nuevo enlace”, mándale por WhatsApp un enlace para pagar con tarjeta.", fontSize = 13.sp, color = ex.muted)
    }; return }
    AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            listOf("Enviado" to 1f, "Cliente" to 1.3f, "Por qué" to 2f, "Por" to 0.8f, "Monto" to 1f, "Estado" to 2f, "" to 1.7f).forEach { (t, w) ->
                Text(t, fontSize = 12.sp, color = ex.muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(w))
            }
        }
        links.forEachIndexed { i, l ->
            if (i > 0 || wide) HorizontalDivider(color = ex.line)
            val st = Payments.linkState(l.status, l.expiresAt, now)
            val (fg, bg) = when (st) { Payments.LINK_PAID -> ex.ok to ex.okSoft; Payments.LINK_OPEN -> ex.warn to ex.warnSoft; else -> ex.muted to ex.line }
            val note = when (st) {
                Payments.LINK_OPEN -> "Vence ${Time.dayName(l.expiresAt).lowercase()}" + (if (l.opens > 0) " · lo abrió ${l.opens} ${if (l.opens == 1L) "vez" else "veces"}" else " · no lo ha abierto")
                Payments.LINK_PAID -> if (l.target == Payments.TO_RECEIVABLE) "Abono anotado" else "Se descuenta al registrar la venta"
                Payments.LINK_CANCELLED -> "Lo anulaste"
                else -> "No lo pagó"
            }
            val again = PayLinkDraft(l.target, l.clientId, l.quoteId, l.clientName, l.phone, l.concept, "", null, l.amount)
            val actions: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (st == Payments.LINK_OPEN) {
                        OutlinedButton(onClick = {
                            scope.launch { val url = payLinkUrl(app, l.code); sendLinkWhatsApp(app, l.phone, Payments.linkMessage(l.clientName, Money.format(l.amount, s.currencySymbol), s.businessName, l.concept, url)) }
                        }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Reenviar") }
                        OutlinedButton(onClick = { cancel = l }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Anular", color = ex.danger) }
                    } else if (st != Payments.LINK_PAID) OutlinedButton(onClick = { onAnother(again) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Enviar otro") }
                }
            }
            if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Time.dateTime(l.createdAt), modifier = Modifier.weight(1f), fontSize = 14.sp)
                Text(l.clientName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(l.concept, modifier = Modifier.weight(2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Payments.providerName(l.provider), modifier = Modifier.weight(0.8f))
                Text(Money.format(l.amount, s.currencySymbol), modifier = Modifier.weight(1f))
                Column(Modifier.weight(2f)) { Pill(Payments.linkStateName(st), fg, bg); Text(note, fontSize = 12.sp, color = ex.muted) }
                Box(Modifier.weight(1.7f), contentAlignment = Alignment.CenterEnd) { actions() }
            } else Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Row { Text(l.clientName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(Money.format(l.amount, s.currencySymbol), fontWeight = FontWeight.Bold) }
                Text("${l.concept} · ${Payments.providerName(l.provider)} · ${Time.dateTime(l.createdAt)}", fontSize = 12.sp, color = ex.muted)
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Pill(Payments.linkStateName(st), fg, bg); Text(note, fontSize = 12.sp, color = ex.muted) }
                    actions()
                }
            }
        }
    }
    cancel?.let { l ->
        com.vitrinapos.ui.components.ConfirmDialog("¿Anular el enlace de ${l.clientName}?", "Ya no se podrá pagar. Si todavía debe, puedes enviarle otro.", "Anular enlace",
            onConfirm = { scope.launch { runCatching { app.repo.cancelPayLink(l.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } },
            onDismiss = { cancel = null }, destructive = true)
    }
}

/**
 * La tasa del dólar del negocio para PayPal (maqueta aprobada, frame C): dice si es "sola cada día" (la pone la nube cada
 * mañana con la lectura del día y el margen del negocio) y "Cambiar" abre la hoja (en la computadora, la misma ventana).
 * Si la tasa leída saltó 5 % o más, no se puso sola: el aviso amarillo pregunta si se usa la nueva o se sigue con la de ahora.
 */
@Composable
private fun PaypalRate() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val auto by app.repo.payRateAuto.collectAsState()
    val cloud by app.repo.payRateCloud.collectAsState()
    var sheet by remember { mutableStateOf(PayPreview.rateSheet) }
    val rate = s.payPaypalRate
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Tasa del dólar de tu negocio" + if (auto.on) " · sola cada día" else "", fontSize = 11.sp, color = ex.muted)
                Text(if (rate > 0) "RD$ ${TasaDolar.rateText(rate)} por US$1" else "Sin tasa: PayPal no se ofrece", fontWeight = FontWeight.SemiBold,
                    color = if (rate > 0) MaterialTheme.colorScheme.onSurface else ex.warn)
                if (auto.on && cloud.base > 0)
                    Text("${TasaDolar.sourceShort(cloud.src)} ${TasaDolar.rateText(cloud.base)} + ${auto.margin} % · ${rateWhen(cloud.at)}", fontSize = 11.sp, color = ex.muted)
            }
            TextButton(onClick = { sheet = true }, modifier = Modifier.testTag("tasa-cambiar")) { Text("Cambiar") }
        }
        if (auto.on && cloud.pend > 0) {
            val pct = TasaDolar.changePct(cloud.base, cloud.pend)
            val next = TasaDolar.final(cloud.pend, auto.margin)
            Column(Modifier.padding(top = 4.dp, bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ex.warnSoft).padding(10.dp)) {
                Text("La tasa ${TasaDolar.moved(pct)} ${TasaDolar.pctText(pct)} %", fontWeight = FontWeight.Bold, color = ex.warn)
                Text("${TasaDolar.sourceShort(cloud.src)}: ${TasaDolar.rateText(cloud.base)} → ${TasaDolar.rateText(cloud.pend)}. No se puso sola: tus clientes siguen viendo RD$ ${TasaDolar.rateText(rate)}.",
                    fontSize = 12.sp, color = ex.warn)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        scope.launch { runCatching { app.repo.savePayRate(cloud = cloud.copy(base = cloud.pend, at = Time.now(), pend = 0, pendAt = 0), rate = next) }
                            .onSuccess { app.toast("Listo: tu tasa es RD$ ${TasaDolar.rateText(next)}") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                    }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Text("Usar ${TasaDolar.rateText(next)} (${TasaDolar.rateText(cloud.pend)} + ${auto.margin} %)", fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = {
                        scope.launch { runCatching { app.repo.savePayRate(cloud = cloud.copy(pend = 0, pendAt = 0)) }.onFailure { app.toast(it.message ?: "No se pudo") } }
                    }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Seguir con ${TasaDolar.rateText(rate)}", fontSize = 13.sp) }
                }
            }
        }
    }
    if (sheet) PaypalRateSheet(auto, cloud, rate) { sheet = false; PayPreview.rateSheet = false }
}

/** "hoy 7:00 a. m.", "ayer 7:00 a. m." o "26 dic 7:00 a. m.". */
private fun rateWhen(ms: Long) = "${Time.relativeDay(ms).replaceFirstChar { it.lowercase() }} ${Time.time(ms)}"

/**
 * La hoja "Tasa del dólar": "Sola cada día" (la del Banco Central más el margen, de 0 % a 10 %) o "La escribo yo" (la que
 * ponga se queda hasta que la cambie). Abajo, cómo queda hoy con un ejemplo. Se guarda en una sola operación (sin internet,
 * en la cola); si la nube todavía no tenía la lectura, la pone ella al llegar la operación.
 */
@Composable
private fun PaypalRateSheet(auto: TasaDolar.Auto, cloud: TasaDolar.Cloud, rate: Long, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    var on by remember { mutableStateOf(auto.on || rate <= 0) }
    var margin by remember { mutableStateOf(auto.margin) }
    var text by remember { mutableStateOf(if (rate > 0) TasaDolar.rateText(rate) else "") }
    var busy by remember { mutableStateOf(false) }
    // La lectura más nueva de la nube (la misma para todos); sin internet, la última que se aplicó aquí.
    val fetched by produceState(PayPreview.reading) {
        if (!PayPreview.on) value = runCatching { app.graph.cloud?.dollarRate() }.getOrNull()?.takeIf { it.rate > 0 }
    }
    val read = fetched?.rate ?: cloud.base
    val src = fetched?.source ?: cloud.src
    val typed = text.replace(",", ".").toDoubleOrNull()?.let { Math.round(it * 100) } ?: 0L
    val preview = if (on) (if (read > 0) TasaDolar.final(read, margin) else 0L) else typed
    val ok = !busy && (if (on) true else typed in 1_00..1000_00)
    com.vitrinapos.ui.components.AdaptiveSheet(onDismiss = onDismiss, width = 460.dp, maxHeight = 640.dp, tag = "hoja-tasa") { phone ->
        com.vitrinapos.ui.components.SheetTitle("Tasa del dólar", onDismiss)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RateOption(on, "Sola cada día", "La del ${TasaDolar.sourceName(src).replace(" · venta", " (venta)")} más tu margen. Si salta más de 5 %, te pregunta.", "tasa-sola") { on = true }
            if (on) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Margen", fontSize = 14.sp, modifier = Modifier.weight(1f))
                FilledTonalIconButton(onClick = { margin = (margin - 1).coerceAtLeast(0) }, enabled = margin > 0, modifier = Modifier.size(36.dp)) { Text("−", fontWeight = FontWeight.Bold) }
                Text("$margin %", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 12.dp))
                FilledTonalIconButton(onClick = { margin = (margin + 1).coerceAtMost(TasaDolar.MARGIN_MAX) }, enabled = margin < TasaDolar.MARGIN_MAX, modifier = Modifier.size(36.dp)) { Text("+", fontWeight = FontWeight.Bold) }
            }
            RateOption(!on, "La escribo yo", "Se queda la que pongas hasta que la cambies.", "tasa-mano") { on = false }
            if (!on) TextInput(text, { text = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(8) }, "RD$ por US$1", keyboard = KeyboardType.Decimal,
                error = if (text.isNotBlank() && typed !in 1_00..1000_00) "Escribe la tasa, por ejemplo 59.35" else null)
            Text(if (preview > 0) "Hoy: RD$ ${TasaDolar.rateText(preview)} por US$1 · un depósito de RD$ 500 se cobra US$ ${"%.2f".format(Payments.usd(50_000, preview) / 100.0)}"
                else "La tasa del día se pone sola cuando la nube la lea (cada mañana a las 7:00 a. m.).",
                fontSize = 12.sp, color = ex.muted, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).padding(10.dp))
        }
        com.vitrinapos.ui.components.SheetButtons(phone) { m ->
            Button(enabled = ok, onClick = {
                busy = true
                scope.launch {
                    runCatching {
                        if (on) {
                            // Al encenderla, la lectura de hoy (si se tiene) queda como la aplicada; si no, la pone la nube.
                            val c = if (!auto.on) TasaDolar.Cloud(base = read.takeIf { fetched != null } ?: 0, src = src, at = if (fetched != null) Time.now() else 0)
                                else cloud.copy(pend = 0, pendAt = 0).takeIf { cloud.pend > 0 }
                            val base = c?.base ?: cloud.base
                            app.repo.savePayRate(TasaDolar.Auto(true, margin), c, if (base > 0) TasaDolar.final(base, margin) else null)
                        } else app.repo.savePayRate(TasaDolar.Auto(false, margin), if (cloud.pend > 0) cloud.copy(pend = 0, pendAt = 0) else null, typed)
                    }.onSuccess { app.toast(if (on) "Listo: la tasa se pone sola cada día" else "Tasa guardada"); onDismiss() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            }, modifier = m.testTag("tasa-guardar"), shape = RoundedCornerShape(12.dp)) { Text("Guardar", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun RateOption(selected: Boolean, title: String, sub: String, tag: String, onClick: () -> Unit) {
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else ex.line, RoundedCornerShape(12.dp))
        .clickable(onClick = onClick).testTag(tag).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
        RadioButton(selected = selected, onClick = onClick, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(top = 3.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(sub, fontSize = 12.sp, color = ex.muted)
        }
    }
}
