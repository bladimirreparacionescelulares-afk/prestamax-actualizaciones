package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.ChangeVoucher
import com.vitrinapos.data.ChangeVouchers
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.VoucherInCart
import com.vitrinapos.data.changeVoucher
import com.vitrinapos.data.changeVoucherOfReturn
import com.vitrinapos.data.changeVoucherOut
import com.vitrinapos.data.changeVoucherUses
import com.vitrinapos.data.changeVouchers
import com.vitrinapos.data.changeVouchersOfSale
import com.vitrinapos.print.Ticket
import com.vitrinapos.print.TicketImage
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Cambiar por otro producto (84): el vale de cambio en Vender, en Cobrar y su lista =================

/** "Cambio de la venta #128" o "Vale VC-7K3P". */
private fun VoucherInCart.title() = if (fromReturn) "Cambio de la venta #${originNumber ?: "—"}" else "Vale $code"

/** Una opción grande para elegir (lo que sobra, "¿No va a escoger ahora?"): marcada en verde, apagada si no se puede. */
@Composable
internal fun ChoiceTile(title: String, detail: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String = "", onClick: () -> Unit) {
    val ex = AppTheme.extra
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.clip(shape)
            .background(if (selected && enabled) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface)
            .border(if (selected && enabled) 1.5.dp else 1.dp, if (selected && enabled) MaterialTheme.colorScheme.primary else ex.line, shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp)
            .let { if (tag.isNotBlank()) it.testTag(tag) else it },
    ) {
        val alpha = if (enabled) 1f else 0.45f
        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
        Text(detail, fontSize = 13.sp, lineHeight = 16.sp, color = (if (enabled) MaterialTheme.colorScheme.onSurface else ex.muted).copy(alpha = if (enabled) 0.85f else alpha))
    }
}

/** El aviso azul arriba del carrito: "🔄 Cambio de la venta #128 · Devolvió: … · RD$450.00 a favor ✕". */
@Composable
fun ChangeBanner(modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val v = app.cartVoucher ?: return
    val (blue, soft) = creditBlue()
    Surface(
        shape = RoundedCornerShape(16.dp), color = soft, border = BorderStroke(1.dp, blue.copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth().testTag("cambio-aviso"),
    ) {
        BoxWithConstraints {
        // Angosto (el carrito de la computadora o el celular): el monto va debajo del título, así el título se lee completo.
        val narrow = maxWidth < 480.dp
        Row(Modifier.padding(start = 14.dp, end = 2.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (v.fromReturn) "🔄" else "🎟️", fontSize = 22.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(v.title(), fontWeight = FontWeight.ExtraBold, color = blue, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (narrow) Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = blue)) { append(Money.format(v.balance, app.settings.currencySymbol)) }
                    append(" a favor")
                }, fontSize = 14.sp, color = AppTheme.extra.muted)
                if (v.items.isNotBlank()) Text("Devolvió: ${v.items}", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = if (narrow) 1 else 2, overflow = TextOverflow.Ellipsis)
            }
            if (!narrow) Column(horizontalAlignment = Alignment.End) {
                Text(Money.format(v.balance, app.settings.currencySymbol), fontWeight = FontWeight.ExtraBold, color = blue, fontSize = 17.sp, maxLines = 1)
                Text("a favor", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            IconButton(onClick = { app.voucherAsk = Screen.Pos }, modifier = Modifier.testTag("cambio-quitar")) {
                Icon(Icons.Rounded.Close, "No va a escoger ahora", tint = AppTheme.extra.muted)
            }
        }
        }
    }
}

/**
 * "¿No va a escoger ahora?": con la ✕ del aviso o al salir de Vender con el cambio sin usar. Imprimir el vale (lo usa
 * otro día) o devolver el dinero de la caja. "Seguir vendiendo" lo deja como estaba.
 */
@Composable
fun VoucherAskDialog() {
    val app = LocalAppState.current
    val target = app.voucherAsk ?: return
    val v = app.cartVoucher
    if (v == null) { LaunchedEffect(Unit) { app.voucherAsk = null }; return }
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var money by remember(v.code) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val canRefund = app.can(Permission.RETURNS)
    fun leave() {
        app.voucherAsk = null; app.cartVoucher = null
        if (target != Screen.Pos) app.selectTab(target)
    }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) app.voucherAsk = null },
        title = { Text("¿No va a escoger ahora?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("cambio-preguntar")) {
                Text(buildAnnotatedString {
                    append("Quedan "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(Money.format(v.balance, sym)) }
                    append(if (v.fromReturn) " a favor del cambio de la venta #${v.originNumber ?: "—"}." else " a favor en el vale ${v.code}.")
                }, fontSize = 14.sp, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
                    ChoiceTile("🎟️ Imprimir vale de cambio", "Lo usa otro día: se escanea en Vender", !money, Modifier.weight(1f).fillMaxHeight(), tag = "cambio-imprimir-opcion") { money = false }
                    ChoiceTile("💵 Devolver el dinero", if (canRefund) "Sale de la caja (como siempre)" else "Pide a quien hace devoluciones", money, Modifier.weight(1f).fillMaxHeight(),
                        enabled = canRefund, tag = "cambio-dinero-opcion") { money = true }
                }
                val days = app.settings.changeVoucherDays
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text("El vale vence", fontSize = 11.5.sp, color = AppTheme.extra.muted)
                    Text(buildAnnotatedString {
                        if (days > 0) { append("a los "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$days días") } } else append("no vence")
                        append(" · lo cambias en Configuración")
                    }, fontSize = 15.sp)
                }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    if (money) {
                        runCatching { app.repo.changeVoucherOut(v.code, ChangeVouchers.LEFT_CASH, note = "No escogió otro producto") }
                            .onSuccess { app.toast("Se devolvieron ${Money.format(v.balance, sym)} de la caja"); leave() }
                            .onFailure { busy = false; app.toast(it.message ?: "No se pudo devolver") }
                    } else {
                        leave()
                        app.printChangeVoucher(v.code, openIfNoPrinter = true)
                    }
                }
            }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("cambio-preguntar-ok")) {
                Text(if (money) "Devolver ${Money.format(v.balance, sym)}" else "Imprimir vale")
            }
        },
        dismissButton = { OutlinedButton(onClick = { app.voucherAsk = null }, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("Seguir vendiendo") } },
    )
}

/** Imprime el vale como está ahora (con lo que le queda). Sin impresora: abre el vale en pantalla ([openIfNoPrinter]). */
suspend fun AppState.printChangeVoucher(code: String, openIfNoPrinter: Boolean = false) {
    val v = repo.changeVoucher(code) ?: return
    val s = settingsNow
    print(Ticket.forChangeVoucher(s, v, repo.branchById(repo.branchId))) { if (openIfNoPrinter) open(Screen.ChangeVoucherDetail(v.code)) }
}

/**
 * Un vale escaneado o escrito en Vender: sale arriba igual que un cambio ("🎟️ Vale VC-7K3P · RD$450.00 a favor").
 * Uno usado o vencido se dice claro. Devuelve true si quedó en la venta.
 */
suspend fun AppState.useVoucherCode(code: String): Boolean {
    val v = repo.changeVoucher(code)
    val now = Time.now()
    val err = when {
        v == null -> "No hay ningún vale con el código ${ChangeVouchers.normalize(code)}"
        v.status == GiftCards.VOID -> "El vale ${v.code} está anulado"
        v.status == GiftCards.USED || v.balance <= 0 -> "El vale ${v.code} ya se usó"
        v.expired(now) -> "El vale ${v.code} venció el ${Time.date(v.expiresAt!!)}"
        cartVoucher?.let { it.code != v.code } == true -> "Esta venta ya tiene un cambio: cóbrala primero"
        else -> null
    }
    if (err != null || v == null) { platform.scanFeedback(false); toastError(err ?: "No se pudo"); return false }
    cartVoucher = VoucherInCart(v.code, v.balance, v.originNumber, v.items, fromReturn = false, clientId = v.clientId)
    toast("🎟️ Vale ${v.code} · ${Money.format(v.balance, settingsNow.currencySymbol)} a favor")
    return true
}

/** Después de "Devolver y elegir el otro producto": Vender con el cambio arriba (y el cliente de la venta, si tenía). */
suspend fun AppState.startExchange(returnId: Long, client: com.vitrinapos.db.Client?) {
    val v = repo.changeVoucherOfReturn(returnId)
    if (v == null || v.balance <= 0) { toast("Devolución registrada"); back(); return }
    cartVoucher = VoucherInCart(v.code, v.balance, v.originNumber, v.items, fromReturn = true, clientId = client?.id)
    if (cartClient == null && client != null) cartClient = client
    toast("Devolución registrada · ${Money.format(v.balance, settingsNow.currencySymbol)} a favor para el otro producto")
    selectTab(Screen.Pos)
}

/** En Cobrar: lo que paga el cambio, lo que falta o sobra y qué hacer con lo que sobra. */
@Composable
fun CheckoutVoucherCard(total: Long, choice: String, cashOpen: Boolean, onChoice: (String) -> Unit) {
    val app = LocalAppState.current
    val v = app.cartVoucher ?: return
    val sym = app.settings.currencySymbol
    val (blue, _) = creditBlue()
    val st = ChangeVouchers.settle(total, v.balance)
    val hasClient = app.cartClient != null
    AppCard(Modifier.testTag("cobrar-cambio")) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text("Total", Modifier.weight(1f)); Text(Money.format(total, sym))
        }
        HorizontalDivider(color = AppTheme.extra.line)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text((if (v.fromReturn) "🔄 Cambio · venta #${v.originNumber ?: "—"}" else "🎟️ Vale ${v.code}"), Modifier.weight(1f), color = blue, fontWeight = FontWeight.ExtraBold)
            Text("−" + Money.format(v.balance, sym), color = blue, fontWeight = FontWeight.ExtraBold)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface, thickness = 2.dp)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (st.left > 0) {
                Text("Sobran", Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Text(Money.format(st.left, sym), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = AppTheme.extra.ok)
            } else {
                Text("Falta por pagar", Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Text(Money.format(st.due, sym), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            }
        }
        if (st.left > 0) {
            Text("¿Qué hacemos con lo que sobra?", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
            val left = Money.format(st.left, sym).removeSuffix(".00")
            val tiles: List<@Composable (Modifier) -> Unit> = listOf(
                { m -> ChoiceTile("💵 Devolver", if (cashOpen) "en efectivo de la caja" else "abre la caja para devolver", choice == ChangeVouchers.LEFT_CASH, m, enabled = cashOpen, tag = "sobra-efectivo") { onChoice(ChangeVouchers.LEFT_CASH) } },
                { m -> ChoiceTile("🎟️ Darle un vale", "de $left para otro día", choice == ChangeVouchers.LEFT_VALE, m, tag = "sobra-vale") { onChoice(ChangeVouchers.LEFT_VALE) } },
                { m -> ChoiceTile("👤 Saldo a favor", if (hasClient) "de ${app.cartClient?.name}" else "solo con cliente", choice == ChangeVouchers.LEFT_SALDO, m, enabled = hasClient, tag = "sobra-saldo") { onChoice(ChangeVouchers.LEFT_SALDO) } },
            )
            BoxWithConstraints {
                if (maxWidth >= 420.dp) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { tiles.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
                else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { tiles.forEach { it(Modifier.fillMaxWidth()) } }
            }
        }
    }
}

/** El botón de Cobrar cuando sobra: "Terminar · devolver RD$150.00". */
fun voucherPayLabel(choice: String, left: Long, sym: String): String = when (choice) {
    ChangeVouchers.LEFT_CASH -> "Terminar · devolver ${Money.format(left, sym)}"
    ChangeVouchers.LEFT_SALDO -> "Terminar · ${Money.format(left, sym)} al saldo"
    else -> "Terminar · vale de ${Money.format(left, sym)}"
}

/**
 * Después de cobrar con el cambio: lo que sobra se devuelve en efectivo, pasa al saldo o queda en el mismo vale (se
 * imprime). Si no se pudo devolver (caja sin efectivo), queda en el vale y se imprime: nunca se pierde.
 * Devuelve la nota para el ticket ("Sobró RD$150.00: se devolvió en efectivo").
 */
suspend fun AppState.settleVoucherLeft(saleId: Long, v: VoucherInCart, left: Long, choice: String, clientId: Long?): String {
    if (left <= 0) return ""
    val sym = settingsNow.currencySymbol
    val amount = Money.format(left, sym)
    fun keep(why: String?): String {
        if (why != null) toast("$why Lo que sobra queda en el vale ${v.code}.")
        scope.launch { printChangeVoucher(v.code) }
        return "Sobró $amount: queda en el vale ${v.code}"
    }
    return when (choice) {
        ChangeVouchers.LEFT_CASH -> runCatching { repo.changeVoucherOut(v.code, ChangeVouchers.LEFT_CASH, left, saleId = saleId) }
            .fold({ toast("Devuelve $amount en efectivo"); "Sobró $amount: se devolvió en efectivo" }, { keep("No se pudo devolver en efectivo: ${it.message}.") })
        ChangeVouchers.LEFT_SALDO -> runCatching { repo.changeVoucherOut(v.code, ChangeVouchers.LEFT_SALDO, left, clientId = clientId, saleId = saleId) }
            .fold({ "Sobró $amount: pasó al saldo a favor" }, { keep("No se pudo pasar al saldo: ${it.message}.") })
        else -> keep(null)
    }
}

/** Las líneas de los vales con que se pagó una venta, para su ticket ([note]: lo que pasó con lo que sobró). */
suspend fun AppState.saleChangeLines(saleId: Long, note: String = ""): List<Ticket.ChangeLine> = runCatching {
    repo.changeVouchersOfSale(saleId).mapIndexed { i, (v, paid) ->
        val left = note.takeIf { i == 0 && it.isNotBlank() } ?: repo.changeVoucherUses(v.code).firstOrNull { it.saleId == saleId && it.kind.isNotBlank() }?.let { u ->
            "Sobró ${Money.format(u.amount, settingsNow.currencySymbol)}: " + if (u.kind == ChangeVouchers.LEFT_CASH) "se devolvió en efectivo" else "pasó al saldo a favor"
        }.orEmpty()
        Ticket.ChangeLine(
            if (v.returnId != null && v.originNumber != null) "Cambio venta #${v.originNumber}" else "Vale ${v.code}", paid,
            if (v.returnId != null && v.items.isNotBlank()) "Cambio de: ${v.items} (${v.originText})" else "", left,
        )
    }
}.getOrDefault(emptyList())

// ---------- Ventas → Vales de cambio ----------

@Composable
private fun voucherPill(v: ChangeVoucher) {
    val ex = AppTheme.extra
    val label = v.statusLabel()
    val (fg, bg) = when (label) {
        "Activo" -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        "Vencido" -> ex.danger to ex.dangerSoft
        else -> ex.muted to MaterialTheme.colorScheme.surfaceVariant
    }
    Pill(label, fg, bg)
}

/** Los vales de cambio: lo que está a favor de los clientes, los usados y los vencidos. */
@Composable
fun ChangeVouchersScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val tick by app.repo.giftTick.collectAsState()
    val list by produceState<List<ChangeVoucher>?>(null, tick) { value = app.repo.changeVouchers() }
    var filter by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Vales de cambio", subtitle = "De las devoluciones con \"Cambiar por otro producto\"", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
        val all = list ?: return@Column
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 1000.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (all.isEmpty()) {
                EmptyState(Icons.Rounded.Print, "Todavía no hay vales", "Al devolver con \"Cambiar por otro producto\", lo que no se usa queda en un vale con su código. Aquí ves los activos, los usados y los vencidos.")
                return@Column
            }
            val now = Time.now()
            val active = all.filter { it.usable }
            val expired = all.filter { it.status == GiftCards.ACTIVE && it.balance > 0 && it.expired(now) }
            BoxWithConstraints {
                val cols = if (maxWidth > 700.dp) 4 else 2
                val tiles = listOf(
                    "Por usar (a favor)" to Money.format(active.sumOf { it.balance }, sym),
                    "Activos" to "${active.size}",
                    "Usados" to "${all.count { it.status == GiftCards.USED }}",
                    "Vencidos" to "${expired.size} · ${Money.format(expired.sumOf { it.balance }, sym)}",
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    tiles.chunked(cols).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (k, value) ->
                                AppCard(Modifier.weight(1f)) {
                                    Text(k, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Todos", "Activos", "Usados", "Vencidos").forEachIndexed { i, l -> CategoryChip(l, filter == i) { filter = i } }
            }
            all.filter { v ->
                when (filter) { 1 -> v.usable; 2 -> v.status == GiftCards.USED; 3 -> v.status == GiftCards.ACTIVE && v.expired(now); else -> true }
            }.forEach { v ->
                AppCard(onClick = { app.open(Screen.ChangeVoucherDetail(v.code)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(v.code, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(8.dp)); voucherPill(v)
                            }
                            Text("De la ${v.originText}" + (if (v.items.isNotBlank()) " · ${v.items}" else ""), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Hecho el ${Time.date(v.createdAt)}" + (v.expiresAt?.let { " · vence el ${Time.date(it)}" } ?: " · no vence"), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Money.format(v.balance, sym), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                            if (v.balance != v.amount) Text("de ${Money.format(v.amount, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                    }
                }
            }
            Text("Un vale no se cambia por dinero: se usa en Vender (escanéalo o escribe su código). Si el cliente no quiere otro producto, \"Devolver en efectivo\" lo saca de la caja como una devolución.",
                fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

/** Un vale: como sale impreso, lo que se hizo con él, imprimirlo, compartirlo, usarlo en Vender o devolverlo en efectivo. */
@Composable
fun ChangeVoucherDetailScreen(code: String) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val tick by app.repo.giftTick.collectAsState()
    val v by produceState<ChangeVoucher?>(null, code, tick) { value = app.repo.changeVoucher(code) }
    val uses by produceState(emptyList<com.vitrinapos.db.GiftUse>(), code, tick) { value = app.repo.changeVoucherUses(code) }
    var confirmCash by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer()
    val logo = rememberTicketLogo(app.settings)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Vale $code", onBack = { app.back() })
        val vale = v ?: return@Column
        val ticket = Ticket.forChangeVoucher(app.settings, vale, app.repo.branchById(app.repo.branchId))
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Money.format(vale.balance, sym), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, modifier = Modifier.weight(1f))
                    voucherPill(vale)
                }
                Text("De la ${vale.originText}" + (if (vale.items.isNotBlank()) " · ${vale.items}" else ""), fontSize = 13.sp, color = AppTheme.extra.muted)
                Text(vale.expiresAt?.let { "Vence el ${Time.date(it)}" } ?: "No vence", fontSize = 13.sp, color = if (vale.expired()) AppTheme.extra.danger else AppTheme.extra.muted)
                if (vale.usable) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { scope.launch { if (app.useVoucherCode(vale.code)) app.selectTab(Screen.Pos) } }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                            Text("Usar en Vender")
                        }
                        if (app.can(Permission.RETURNS)) OutlinedButton(onClick = { confirmCash = true }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("Devolver en efectivo") }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White), contentAlignment = Alignment.TopCenter) {
                TicketPreview(ticket, Modifier.padding(horizontal = 8.dp, vertical = 14.dp), logo)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { scope.launch { app.printChangeVoucher(vale.code) } }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(6.dp)); Text("Imprimir")
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        val file = File(app.repo.docsDir, "Vale de cambio ${vale.code}.png")
                        val ok = runCatching { val img = TicketImage.render(ticket, logo, measurer); withContext(app.platform.io) { app.platform.writePng(img, file) } }.isSuccess
                        if (ok) app.platform.shareFile(file, "image/png", "Vale de cambio ${vale.code}") else app.toast("No se pudo crear la imagen")
                    }
                }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Compartir")
                }
            }
            if (uses.isNotEmpty()) {
                SectionTitle("Lo que se hizo con el vale")
                AppCard {
                    uses.forEach { u ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(ChangeVouchers.leftLabel(u.kind), fontWeight = FontWeight.SemiBold)
                                Text(Time.dateTime(u.createdAt) + (if (u.userName.isNotBlank()) " · ${u.userName}" else ""), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            Text("−" + Money.format(u.amount, sym), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        if (confirmCash) com.vitrinapos.ui.components.ConfirmDialog(
            "Devolver en efectivo", "Salen ${Money.format(vale.balance, sym)} de la caja de este equipo y el vale ${vale.code} queda usado.", "Devolver",
            onConfirm = {
                confirmCash = false
                scope.launch {
                    runCatching { app.repo.changeVoucherOut(vale.code, ChangeVouchers.LEFT_CASH) }
                        .onSuccess { app.toast("Se devolvieron ${Money.format(vale.balance, sym)} de la caja") }.onFailure { app.toast(it.message ?: "No se pudo devolver") }
                }
            },
            onDismiss = { confirmCash = false },
        )
    }
}
