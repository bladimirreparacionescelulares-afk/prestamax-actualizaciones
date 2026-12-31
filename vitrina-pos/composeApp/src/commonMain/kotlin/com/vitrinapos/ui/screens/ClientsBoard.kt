package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.People
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.ClientBoard
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.clientOwed
import com.vitrinapos.data.label
import com.vitrinapos.data.clientTotals
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Sale
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme

// ================= Clientes =================

private val monthNames = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

/** "Hoy", "Ayer" o "15 dic". */
private fun lastBuy(ms: Long?): String {
    if (ms == null) return "—"
    val d = Time.local(ms).date
    val today = Time.local(Time.now()).date
    return when { d == today -> "Hoy"; d.toEpochDays() == today.toEpochDays() - 1 -> "Ayer"; else -> shortDayMonth(ms) }
}

/**
 * Clientes (maqueta aprobada maq-taller-clientes): arriba cuántos son, cuánto te deben, cuántos compraron este mes y el
 * mejor cliente; el buscador, los filtros y el orden; en la computadora la tabla y la ficha del cliente elegido al lado, y
 * en el celular una tarjeta por cliente. Los archivados siguen aparte ("Ver archivados").
 */
@Composable
fun ClientsScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val all by app.repo.clients.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val payments by app.repo.recentCreditPayments.collectAsState()
    val version by app.repo.debtsVersion.collectAsState()
    val balances by app.repo.creditBalances.collectAsState()
    val totals by produceState(emptyMap<Long, ClientBoard.Totals>(), recent, all) { value = app.repo.clientTotals() }
    val owed by produceState(emptyMap<Long, ClientBoard.Owe>(), recent, payments, version, all) { value = runCatching { app.repo.clientOwed() }.getOrDefault(emptyMap()) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(ClientBoard.Filter.ALL) }
    var sort by rememberSaveable { mutableStateOf(ClientBoard.Sort.MOST) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val archived = all.filter { it.archived == 1L }
    if (archived.isEmpty() && showArchived) showArchived = false
    val active = if (showArchived) archived else all.filter { it.archived == 0L }
    val rows = remember(active, totals, owed, balances) { ClientBoard.rows(active, totals, owed, balances) }
    val today = Time.local(Time.now()).date
    val shown = remember(rows, filter, query, sort, today) { ClientBoard.shown(rows, filter, query, sort, today) }
    val sum = remember(rows) { ClientBoard.summary(rows, Time.startOfMonth()) }
    val files = rememberFileExchange()
    val owedToThem = balances.values.sum()

    fun export() {
        val head = listOf("Nombre", "Teléfono", "Cédula o RNC", "Correo", "Dirección", "Compras", "Total comprado", "Última compra", "Debe", "Saldo a favor", "Cliente desde")
        val data = shown.map { r -> listOf(r.c.name, r.c.phone, r.c.docId, r.c.email, r.c.address, r.buys.toString(), Money.plain(r.total), r.lastAt?.let { Time.date(it) } ?: "",
            Money.plain(r.owed), Money.plain(r.credit), Time.date(r.c.createdAt)) }
        files.saveAs("Clientes.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Clientes" to listOf(head) + data))) }) { ok -> if (ok) app.toast("Clientes exportados") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        Column(Modifier.fillMaxSize()) {
            if (showArchived) ScreenHeader("Clientes archivados", subtitle = "${archived.size} archivados · no salen al buscar en Vender", onBack = { showArchived = false })
            else ScreenHeader("Clientes", subtitle = "${active.size} registrados" + if (owedToThem > 0) " · les debes ${Money.format(owedToThem, sym)} en saldo a favor" else "",
                onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (wide) {
                    Surface(onClick = { export() }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
                        modifier = Modifier.height(46.dp).testTag("clientes-exportar")) {
                        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.GridOn, null, Modifier.size(18.dp), tint = AppTheme.extra.ok); Spacer(Modifier.width(6.dp))
                            Text("Exportar", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(onClick = { app.open(Screen.ClientForm()) }, shape = RoundedCornerShape(12.dp), color = AppTheme.extra.cta, modifier = Modifier.height(46.dp).testTag("clientes-nuevo")) {
                        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(20.dp), tint = AppTheme.extra.onCta); Spacer(Modifier.width(4.dp))
                            Text("Cliente", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = AppTheme.extra.onCta)
                        }
                    }
                } else if (active.isNotEmpty()) SquareIconButton(Icons.Rounded.GridOn, "Exportar clientes") { export() }
            }
            val archivedLink: @Composable () -> Unit = {
                if (!showArchived && archived.isNotEmpty()) Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Archive, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 4.dp).width(16.dp))
                    Text("Ver archivados (${archived.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { showArchived = true; query = ""; filter = ClientBoard.Filter.ALL }.padding(2.dp).testTag("ver-archivados"))
                }
                if (showArchived) Text("Un archivado no sale al buscar en Vender ni al elegir cliente; sus ventas siguen con su nombre. Tócalo para recuperarlo.",
                    fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(bottom = 8.dp))
            }
            val tools: @Composable () -> Unit = {
                val chips: @Composable () -> Unit = {
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        BoardChip("Todos", rows.size, filter == ClientBoard.Filter.ALL, "clientes-todos") { filter = ClientBoard.Filter.ALL }
                        val owe = ClientBoard.count(rows, ClientBoard.Filter.OWE, today)
                        if (owe > 0 || filter == ClientBoard.Filter.OWE) BoardChip("💳 Me deben", owe, filter == ClientBoard.Filter.OWE, "clientes-deben") { filter = ClientBoard.Filter.OWE }
                        BoardChip("⭐ Frecuentes", ClientBoard.count(rows, ClientBoard.Filter.FREQUENT, today), filter == ClientBoard.Filter.FREQUENT, "clientes-frecuentes") { filter = ClientBoard.Filter.FREQUENT }
                        BoardChip("💤 Sin compras", ClientBoard.count(rows, ClientBoard.Filter.NONE, today), filter == ClientBoard.Filter.NONE, "clientes-sin-compras") { filter = ClientBoard.Filter.NONE }
                        if (ClientBoard.hasBirthdays(rows)) BoardChip("🎂 Cumpleaños", ClientBoard.count(rows, ClientBoard.Filter.BIRTHDAY, today), filter == ClientBoard.Filter.BIRTHDAY, "clientes-cumple") { filter = ClientBoard.Filter.BIRTHDAY }
                        if (!wide) SortPicker(sort) { sort = it }
                    }
                }
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchBox(query, { query = it }, "Buscar por nombre, teléfono o documento", Modifier.width(340.dp)); Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) { chips() }
                    Spacer(Modifier.width(8.dp)); SortPicker(sort) { sort = it }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SearchBox(query, { query = it }, "Nombre, teléfono o cédula", Modifier.fillMaxWidth()); chips() }
            }
            if (active.isEmpty()) {
                Column(Modifier.padding(horizontal = 16.dp)) { archivedLink() }
                EmptyState(Icons.Rounded.People, "Sin clientes todavía", "Registra a tus clientes para ver lo que compran y enviarles cotizaciones.")
            } else if (wide) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!showArchived) ClientKpis(sum, sym, wide = true)
                archivedLink()
                tools()
                val sel = shown.firstOrNull { it.c.id == picked } ?: shown.firstOrNull()
                Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ClientTable(shown, sel?.c?.id, sym, Modifier.weight(1.75f).fillMaxHeight()) { r -> if (showArchived) app.open(Screen.ClientDetail(r.c.id)) else picked = r.c.id }
                    if (sel != null) ClientSidePanel(sel, sym, Modifier.weight(1f).fillMaxHeight())
                }
            } else Box(Modifier.weight(1f).fillMaxWidth()) {
                TouchLazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!showArchived) item(key = "kpis") { ClientKpis(sum, sym, wide = false) }
                    item(key = "tools") { Column { archivedLink(); tools() } }
                    if (shown.isEmpty()) item(key = "vacio") { Text(if (query.isNotBlank()) "Nadie con \"${query.trim()}\"." else "Ningún cliente en este filtro.", color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 16.dp)) }
                    items(shown, key = { it.c.id }) { r -> ClientCard(r, sym) { app.open(Screen.ClientDetail(r.c.id)) } }
                }
            }
        }
        if (!wide && !showArchived) ExtendedFloatingActionButton(
            onClick = { app.open(Screen.ClientForm()) },
            containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta, shape = RoundedCornerShape(18.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Cliente", fontWeight = FontWeight.Bold) },
        )
    }
}

@Composable
private fun SortPicker(sort: ClientBoard.Sort, onPick: (ClientBoard.Sort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
            modifier = Modifier.height(40.dp).testTag("clientes-ordenar")) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ordenar: ${sort.label} ▾", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
            }
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            ClientBoard.Sort.entries.forEach { s ->
                DropdownMenuItem(text = { Text(s.label, fontWeight = if (s == sort) FontWeight.Bold else FontWeight.Normal) }, onClick = { open = false; onPick(s) })
            }
        }
    }
}

@Composable
private fun ClientKpis(sum: ClientBoard.Summary, sym: String, wide: Boolean) {
    val dark = AppTheme.extra.isDark
    val greenBg = if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF)
    val orangeBg = if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7)
    val small = 12.5.sp
    val cards = listOf<@Composable (Modifier) -> Unit>(
        { m -> KpiCard(Icons.Rounded.Groups, greenBg, "Clientes", sum.count.toString(), {
            if (sum.newThisMonth > 0) Row { Text("${sum.newThisMonth}", color = AppTheme.extra.ok, fontWeight = FontWeight.ExtraBold, fontSize = small); Text(if (sum.newThisMonth == 1) " nuevo este mes" else " nuevos este mes", color = AppTheme.extra.muted, fontSize = small, fontWeight = FontWeight.SemiBold) }
            else Text("Ninguno nuevo este mes", color = AppTheme.extra.muted, fontSize = small)
        }, m) },
        { m -> OwedKpi(sum, sym, orangeBg, m) },
        { m -> KpiCard(Icons.Rounded.ShoppingBag, HomeColors.blueBg(), if (wide) "Compraron este mes" else "Compraron", sum.boughtThisMonth.toString(), {
            Text(if (wide) "de ${sum.count} clientes" else "de ${sum.count} clientes, este mes", color = AppTheme.extra.muted, fontSize = small, fontWeight = FontWeight.SemiBold)
        }, m) },
        { m -> KpiCard(Icons.Rounded.Star, HomeColors.yellowBg(), "Mejor cliente", sum.best?.c?.name ?: "—", {
            val b = sum.best
            if (b != null) Text(androidx.compose.ui.text.buildAnnotatedString {
                withStyle(androidx.compose.ui.text.SpanStyle(color = AppTheme.extra.ok, fontWeight = FontWeight.ExtraBold)) { append(Money.whole(b.total, sym)) }
                append(" en ${b.buys} ${if (b.buys == 1) "compra" else "compras"}")
            }, color = AppTheme.extra.muted, fontSize = small, fontWeight = FontWeight.SemiBold)
            else Text("Sin compras todavía", color = AppTheme.extra.muted, fontSize = small)
        }, m) },
    )
    if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) { cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
    else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.chunked(2).forEach { two -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { two.forEach { it(Modifier.weight(1f).fillMaxHeight()) } } }
    }
}

/** "Te deben": en rojo lo que deben los clientes, cuántos y cuántos con algo vencido. Al tocarla abre Cuentas por cobrar. */
@Composable
private fun OwedKpi(sum: ClientBoard.Summary, sym: String, bg: Color, m: Modifier) {
    val app = LocalAppState.current
    Surface(m.clip(RoundedCornerShape(18.dp)).then(if (app.allows(Screen.Receivables)) Modifier.clickable { app.open(Screen.Receivables) } else Modifier).testTag("clientes-te-deben"),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(bg), contentAlignment = Alignment.Center) { com.vitrinapos.ui.theme.AppIcon(Icons.Rounded.CreditCard, null, 16.dp) }
                Spacer(Modifier.width(8.dp))
                Text("Te deben", color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(Money.whole(sum.owed, sym), fontWeight = FontWeight.Black, fontSize = 22.sp, maxLines = 1, color = if (sum.owed > 0) Color(0xFFE4572E) else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(2.dp))
            Text(if (sum.owing == 0) "Nadie te debe" else "${sum.owing} ${if (sum.owing == 1) "cliente" else "clientes"} · ${sum.late} ${if (sum.late == 1) "vencido" else "vencidos"}",
                color = if (sum.late > 0) AppTheme.extra.danger else AppTheme.extra.muted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** El letrero del estado: "Debe RD$…" (rojo si está vencido), "Al día" o "Sin compras". */
@Composable
private fun StateTag(r: ClientBoard.Row, sym: String) {
    val dark = AppTheme.extra.isDark
    when {
        r.owed > 0 -> SoftTag("Debe ${Money.whole(r.owed, sym)}", if (r.owe?.late == true) AppTheme.extra.danger else Color(0xFFD04A22), if (dark) Color(0xFF3A2418) else Color(0xFFFDECE6))
        r.none -> SoftTag("Sin compras", AppTheme.extra.muted, if (dark) Color(0xFF262B29) else Color(0xFFF0F2F1))
        else -> SoftTag("Al día", AppTheme.extra.ok, AppTheme.extra.okSoft)
    }
}

@Composable
private fun Initials(name: String, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size)) { Avatar(name, size, square = true) }
}

@Composable
private fun ClientTable(rows: List<ClientBoard.Row>, selected: Long?, sym: String, modifier: Modifier, onPick: (ClientBoard.Row) -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                BoardHead("Cliente", 2.4f); BoardHead("Compras", 0.8f); BoardHead("Última compra", 1.2f); BoardHead("Total comprado", 1.4f, end = true); BoardHead("Estado", 1.5f, end = true)
            }
            Divider()
            if (rows.isEmpty()) Text("Ningún cliente con este filtro o búsqueda.", color = AppTheme.extra.muted, modifier = Modifier.padding(18.dp))
            TouchLazyColumn(Modifier.fillMaxSize()) {
                items(rows, key = { it.c.id }) { r ->
                    val on = r.c.id == selected
                    Column {
                        Row(Modifier.fillMaxWidth().background(if (on) AppTheme.extra.okSoft.copy(alpha = 0.55f) else Color.Transparent).clickable { onPick(r) }
                            .then(if (on) Modifier.border(width = 0.dp, color = Color.Transparent) else Modifier).padding(horizontal = 18.dp, vertical = 10.dp).testTag("cliente-fila"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(2.4f), verticalAlignment = Alignment.CenterVertically) {
                                if (on) Box(Modifier.width(3.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(AppTheme.extra.ok))
                                Spacer(Modifier.width(if (on) 7.dp else 10.dp))
                                Initials(r.c.name, 40.dp); Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(r.c.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                        if (r.c.wholesale == 1L && LocalAppState.current.settings.wholesaleOn) { Spacer(Modifier.width(6.dp)); WholesaleBadge() }
                                    }
                                    Text(r.c.phone.ifBlank { "Sin teléfono" }, fontSize = 13.sp, color = AppTheme.extra.muted)
                                }
                            }
                            Text(r.buys.toString(), Modifier.weight(0.8f), fontSize = 14.sp)
                            Text(lastBuy(r.lastAt), Modifier.weight(1.2f), fontSize = 14.sp, color = AppTheme.extra.muted)
                            Text(if (r.total > 0) Money.whole(r.total, sym) else "—", Modifier.weight(1.4f), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                            Row(Modifier.weight(1.5f), horizontalArrangement = Arrangement.End) { StateTag(r, sym) }
                        }
                        Divider()
                    }
                }
            }
        }
    }
}

/** La ficha del cliente elegido (computadora): acciones, lo que debe con su abono, sus números, sus últimas compras y sus datos. */
@Composable
private fun ClientSidePanel(r: ClientBoard.Row, sym: String, modifier: Modifier) {
    val app = LocalAppState.current
    val c = r.c
    val recent by app.repo.recentSales.collectAsState()
    val sales by produceState(emptyList<Sale>(), c.id, recent) { value = app.repo.salesByClient(c.id).filter { it.status == com.vitrinapos.data.SaleStatus.OK }.take(3) }
    var payFiado by remember(c.id) { mutableStateOf<Long?>(null) }
    var payCredit by remember(c.id) { mutableStateOf(false) }
    var payDebt by remember(c.id) { mutableStateOf<com.vitrinapos.data.Debts.Row?>(null) }
    payFiado?.let { FiadoCollectSheet(it) { payFiado = null } }
    payDebt?.let { DebtPayDialog(it) { payDebt = null } }
    if (payCredit) CreditPaymentDialog(c.id, c.name, null, r.owe?.salesBalance ?: 0) { n -> payCredit = false; if (n != null) app.open(Screen.CreditReceipt(n)) }
    Surface(modifier.testTag("cliente-ficha"), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Initials(c.name, 54.dp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.Black, fontSize = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val d = Time.local(c.createdAt).date
                    Text("Cliente desde ${monthNames[d.monthNumber - 1]} ${d.year}", fontSize = 13.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
                }
                if (r.frequent) SoftTag("⭐ Frecuente", Color(0xFF9A6A00), HomeColors.yellowBg())
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val number = whatsappNumber(c.phone, app.settings.whatsappCountry)
                SideAction(Icons.Rounded.ShoppingCart, "Vender", main = true, Modifier.weight(1f).testTag("ficha-vender")) { app.cartClient = c; app.selectTab(Screen.Pos) }
                SideAction(Icons.Rounded.Chat, "WhatsApp", main = false, Modifier.weight(1f), enabled = number != null) {
                    if (number != null && !app.platform.openUrl("https://wa.me/$number")) app.toast("No se pudo abrir WhatsApp")
                }
                SideAction(Icons.Rounded.Edit, "Editar", main = false, Modifier.weight(1f)) { app.open(Screen.ClientForm(c.id)) }
            }
            val owe = r.owe
            if (owe != null) {
                Spacer(Modifier.height(12.dp))
                val dark = AppTheme.extra.isDark
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (dark) Color(0xFF3A2418) else Color(0xFFFDECE6))
                    .border(1.5.dp, if (dark) Color(0xFF6A3A28) else Color(0xFFF3C3B3), RoundedCornerShape(14.dp)).padding(12.dp).testTag("ficha-deuda"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Debe ${Money.whole(owe.amount, sym)}", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                        Text(owe.label + if (owe.late) " · vencido" else "", fontSize = 12.5.sp, color = if (owe.late) AppTheme.extra.danger else Color(0xFF8A4A33), fontWeight = FontWeight.SemiBold)
                    }
                    if (app.can(Permission.COLLECT)) Surface(onClick = {
                        when { owe.fiadoId != null -> payFiado = owe.fiadoId; owe.salesBalance > 0 -> payCredit = true; owe.debt != null -> payDebt = owe.debt; else -> app.open(Screen.ClientDetail(c.id)) }
                    }, shape = RoundedCornerShape(10.dp), color = Color(0xFFE4572E), modifier = Modifier.testTag("ficha-abono")) {
                        Text("Abono", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumBox("Total comprado", Money.whole(r.total, sym), Modifier.weight(1f)); NumBox("Compras", r.buys.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumBox("Promedio", Money.whole(r.average, sym), Modifier.weight(1f)); NumBox("Saldo a favor", Money.whole(r.credit, sym), Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Últimas compras", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text("Ver todas", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.ClientDetail(c.id)) }.padding(4.dp).testTag("ficha-ver-todas"))
            }
            if (sales.isEmpty()) Text("Todavía no tiene compras.", color = AppTheme.extra.muted, fontSize = 13.5.sp, modifier = Modifier.padding(vertical = 8.dp))
            sales.forEachIndexed { i, s ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.SaleDetail(s.id)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${lastBuy(s.createdAt)} · ${s.paymentMethod}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Text(Money.whole(s.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            InfoLine(Icons.Rounded.Phone, c.phone.ifBlank { null })
            InfoLine(Icons.Rounded.Badge, c.docId.takeIf { it.isNotBlank() }?.let { "Cédula o RNC $it" })
            InfoLine(Icons.Rounded.LocationOn, c.address.ifBlank { null })
        }
    }
}

@Composable
private fun SideAction(icon: ImageVector, label: String, main: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp), color = if (main) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = if (main) null else BorderStroke(1.dp, AppTheme.extra.line), modifier = modifier.height(64.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val fg = if (main) MaterialTheme.colorScheme.onPrimary else if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted
            Icon(icon, null, Modifier.size(20.dp), tint = if (main) fg else if (enabled) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
            Spacer(Modifier.height(3.dp))
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = fg)
        }
    }
}

@Composable
private fun NumBox(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(if (AppTheme.extra.isDark) Color(0xFF262B29) else Color(0xFFF3F5F4)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
        com.vitrinapos.ui.components.FitText(value, 18.sp, fontWeight = FontWeight.Black, minSize = 13.sp)
    }
}

@Composable
private fun InfoLine(icon: ImageVector, text: String?) {
    if (text == null) return
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), tint = AppTheme.extra.muted); Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 13.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
    }
}

/** La tarjeta de un cliente en el celular. */
@Composable
private fun ClientCard(r: ClientBoard.Row, sym: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
        modifier = Modifier.fillMaxWidth().testTag("cliente-tarjeta")) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Initials(r.c.name, 44.dp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.c.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (r.c.wholesale == 1L && LocalAppState.current.settings.wholesaleOn) { Spacer(Modifier.width(6.dp)); WholesaleBadge() }
                    }
                    Text(r.c.phone.ifBlank { "Sin teléfono" }, fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                Spacer(Modifier.width(8.dp))
                StateTag(r, sym)
            }
            if (!r.none) {
                Spacer(Modifier.height(9.dp)); Divider(); Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${r.buys} ${if (r.buys == 1) "compra" else "compras"} · última ${lastBuy(r.lastAt).lowercase()}" +
                        (if (r.credit > 0) " · saldo a favor ${Money.whole(r.credit, sym)}" else ""),
                        Modifier.weight(1f), fontSize = 13.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Money.whole(r.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }
            }
        }
    }
}
