package com.vitrinapos.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ShoppingCart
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.QuoteBoard
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Quote
import com.vitrinapos.db.QuoteItem
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

/** El letrero del estado de una cotización (en español y con su color). */
@Composable
internal fun QuoteStateTag(q: Quote, now: Long) {
    when {
        q.status == QuoteStatus.SOLD -> BoardToneTagSold(q)
        QuoteBoard.expired(q, now) -> ToneTag("Vencida", BoardTone.RED)
        q.status == QuoteStatus.ACCEPTED -> ToneTag("Aceptada", BoardTone.PURPLE)
        q.status == QuoteStatus.SENT -> ToneTag("Enviada", BoardTone.BLUE)
        q.status == QuoteStatus.DRAFT -> ToneTag("Borrador", BoardTone.GRAY)
        else -> ToneTag(QuoteStatus.label(q.status), BoardTone.GRAY)
    }
}

@Composable
private fun BoardToneTagSold(q: Quote) {
    val app = LocalAppState.current
    val sale by produceState<com.vitrinapos.db.Sale?>(null, q.saleId) { value = q.saleId?.let { app.repo.saleById(it) } }
    ToneTag(sale?.let { "Vendida · venta #${it.number}" } ?: "Vendida", BoardTone.GREEN)
}

/** "15 ene", o "Vence en 2 días" en naranja si vence esta semana. */
@Composable
private fun DueCell(q: Quote, now: Long) {
    val left = QuoteBoard.daysLeft(q, now)
    val at = QuoteBoard.expiresAt(q)
    when {
        q.status == QuoteStatus.SOLD || at == null -> Text("—", fontSize = 13.5.sp, color = AppTheme.extra.muted)
        left != null && left <= 7 -> ToneTag(when (left) { 0 -> "Vence hoy"; 1 -> "Vence mañana"; else -> "Vence en $left días" }, BoardTone.ORANGE)
        else -> Text(shortDayMonth(at), fontSize = 13.5.sp, color = AppTheme.extra.muted)
    }
}

/** Pasa la cotización al carrito para cobrarla (igual que "Convertir en venta" dentro de la cotización). */
internal suspend fun AppState.convertQuote(q: Quote) {
    repo.setQuoteStatus(q.id, QuoteStatus.ACCEPTED)
    clearCart()
    cart.addAll(repo.quoteToCart(q.id))
    cartClient = q.clientId?.let { repo.clientById(it) }
    cartDiscount = q.discount
    cartQuoteId = q.id
    // Venta al por mayor (86): la venta sigue por mayor (y dice quién lo dejó en la cotización).
    cartWholesale = q.wholesale == 1L && wholesaleOn()
    cartWholesaleBy = if (cartWholesale) q.wholesaleBy.ifBlank { "Cotización ${QuoteBoard.code(q.number)}" } else ""
    open(Screen.Checkout)
}

/**
 * Cotizaciones (maqueta aprobada maq-modulos): arriba lo pendiente, lo vendido este mes, lo enviado y lo que vence esta
 * semana; el buscador y los filtros por estado; en la computadora la tabla y la cotización elegida al lado (convertir en
 * venta, WhatsApp y PDF), y en el celular una tarjeta por cotización.
 */
@Composable
fun QuotesBoardScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val quotes by app.repo.quotes.collectAsState()
    var filter by rememberSaveable { mutableStateOf(QuoteBoard.Filter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val now = remember(quotes) { Time.now() }
    val shown = remember(quotes, filter, query, now) { QuoteBoard.shown(quotes, filter, query, now) }
    val sum = remember(quotes, now) { QuoteBoard.summary(quotes, Time.startOfMonth(now), now) }
    val files = rememberFileExchange()

    fun export() {
        val head = listOf("Cotización", "Cliente", "Fecha", "Vence", "Estado", "ITBIS", "Total", "Hecha por")
        val data = shown.map { q -> listOf(QuoteBoard.code(q.number), q.clientName, Time.date(q.createdAt), QuoteBoard.expiresAt(q)?.let { Time.date(it) } ?: "",
            if (QuoteBoard.expired(q, now)) "Vencida" else QuoteStatus.label(q.status), Money.plain(q.tax), Money.plain(q.total), q.userName) }
        files.saveAs("Cotizaciones.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Cotizaciones" to listOf(head) + data))) }) { ok -> if (ok) app.toast("Cotizaciones exportadas") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Cotizaciones", subtitle = "${sum.pendingCount} ${if (sum.pendingCount == 1) "pendiente" else "pendientes"}", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (wide) {
                    BoardTopButton(Icons.Rounded.GridOn, "Excel", "cotizaciones-excel") { export() }
                    Spacer(Modifier.width(8.dp))
                    BoardTopButton(Icons.Rounded.Add, "Cotización", "cotizaciones-nueva", cta = true) { app.open(Screen.QuoteEditor()) }
                } else if (quotes.isNotEmpty()) SquareIconButton(Icons.Rounded.GridOn, "Exportar cotizaciones") { export() }
            }
            val tools: @Composable () -> Unit = {
                val chips: @Composable () -> Unit = {
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        QuoteBoard.Filter.entries.forEach { f ->
                            BoardChip(f.label, QuoteBoard.count(quotes, f, now), f == filter, "cotizaciones-${f.name.lowercase()}") { filter = f; picked = null }
                        }
                    }
                }
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchBox(query, { query = it; picked = null }, "Buscar cliente o número", Modifier.width(340.dp)); Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) { chips() }
                } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SearchBox(query, { query = it }, "Cliente o número", Modifier.fillMaxWidth()); chips() }
            }
            val emptyText = if (query.isNotBlank()) "Ninguna cotización con \"${query.trim()}\"." else "Ninguna cotización en este filtro."
            if (quotes.isEmpty()) EmptyState(Icons.Rounded.Description, "Sin cotizaciones", "Crea una cotización con fotos de tus productos y envíala en PDF.")
            else if (wide) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QuoteKpis(sum, sym, wide = true); tools()
                val sel = shown.firstOrNull { it.id == picked } ?: shown.firstOrNull()
                Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BoardSurface(Modifier.weight(1.75f).fillMaxHeight()) {
                        Column {
                            BoardTableHead {
                                BoardHead("Cotización", 1.2f); BoardHead("Cliente", 1.8f); BoardHead("Fecha", 0.8f); BoardHead("Vence", 1.2f); BoardHead("Estado", 1.6f); BoardHead("Total", 1.5f, end = true)
                            }
                            if (shown.isEmpty()) Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(18.dp))
                            TouchLazyColumn(Modifier.fillMaxSize()) {
                                items(shown, key = { it.id }) { q ->
                                    BoardTableRow(q.id == sel?.id, "cotizacion-fila", { picked = q.id }) {
                                        Box(Modifier.weight(1.2f)) { BoardCode(QuoteBoard.code(q.number)) }
                                        Text(q.clientName, Modifier.weight(1.8f), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(quoteDay(q.createdAt), Modifier.weight(0.8f), fontSize = 13.5.sp, color = AppTheme.extra.muted, maxLines = 1)
                                        Box(Modifier.weight(1.2f)) { DueCell(q, now) }
                                        Box(Modifier.weight(1.6f)) { QuoteStateTag(q, now) }
                                        Text(Money.format(q.total, sym), Modifier.weight(1.5f), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                    if (sel != null) QuoteSidePanel(sel, now, sym, Modifier.weight(1f).fillMaxHeight())
                }
            } else Box(Modifier.weight(1f).fillMaxWidth()) {
                TouchLazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "kpis") { QuoteKpis(sum, sym, wide = false) }
                    item(key = "tools") { tools() }
                    if (shown.isEmpty()) item(key = "vacio") { Text(emptyText, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 16.dp)) }
                    items(shown, key = { it.id }) { q -> QuoteCard(q, now, sym) { app.open(Screen.QuoteEditor(q.id)) } }
                }
            }
        }
        if (!wide) BoardFab("Cotización", "cotizaciones-fab") { app.open(Screen.QuoteEditor()) }
    }
}

/** "Hoy", "Ayer" o "28 dic". */
private fun quoteDay(ms: Long): String {
    val d = Time.local(ms).date
    val today = Time.local(Time.now()).date
    return when { d == today -> "Hoy"; d.toEpochDays() == today.toEpochDays() - 1 -> "Ayer"; else -> shortDayMonth(ms) }
}

@Composable
private fun QuoteKpis(sum: QuoteBoard.Summary, sym: String, wide: Boolean) {
    val dark = AppTheme.extra.isDark
    val cards = listOf<@Composable (Modifier) -> Unit>(
        { m -> ColorKpi(Icons.Rounded.HourglassBottom, HomeColors.yellowBg(), "Pendientes", Money.whole(sum.pendingTotal, sym), null,
            if (sum.pendingCount == 0) "nada pendiente" else "${sum.pendingCount} sin vender", m, tag = "cotizaciones-pendientes") },
        { m -> ColorKpi(Icons.Rounded.CheckCircle, if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF), if (wide) "Vendidas este mes" else "Vendidas", sum.soldMonth.toString(), null,
            Money.whole(sum.soldMonthTotal, sym) + (sum.soldPct?.let { " · $it % de las enviadas" } ?: ""), m, subColor = if (sum.soldMonth > 0) AppTheme.extra.ok else null, tag = "cotizaciones-vendidas") },
        { m -> ColorKpi(Icons.AutoMirrored.Rounded.Send, HomeColors.blueBg(), if (wide) "Enviadas este mes" else "Enviadas", sum.sentMonth.toString(), null, "por WhatsApp o PDF", m, tag = "cotizaciones-enviadas") },
        { m -> ColorKpi(Icons.Rounded.HourglassBottom, if (dark) Color(0xFF3A2418) else Color(0xFFFDEDE7), if (wide) "Vencen esta semana" else "Vencen pronto", sum.dueWeek.toString(),
            if (sum.dueWeek > 0) Color(0xFFE4572E) else null, if (sum.dueWeek > 0) "llámalos antes de que venzan" else "ninguna por vencer", m, tag = "cotizaciones-vencen") },
    )
    BoardKpis(wide, cards)
}

/** La cotización elegida (computadora): convertir en venta, WhatsApp y PDF, los productos y los totales. */
@Composable
private fun QuoteSidePanel(q: Quote, now: Long, sym: String, modifier: Modifier) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val items by produceState(emptyList<QuoteItem>(), q.id, q.updatedAt) { value = app.repo.quoteItems(q.id) }
    val client by produceState<com.vitrinapos.db.Client?>(null, q.clientId) { value = q.clientId?.let { app.repo.clientById(it) } }
    val sold = q.status == QuoteStatus.SOLD
    val until = QuoteBoard.expiresAt(q)
    BoardSurface(modifier.testTag("cotizacion-ficha")) {
        Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
            BoardPanelHead({ Box(Modifier.width(54.dp)) { com.vitrinapos.ui.components.Avatar(q.clientName, 54.dp, square = true) } }, QuoteBoard.code(q.number),
                q.clientName + (until?.let { if (sold) "" else " · válida hasta ${shortDayMonth(it)}" }.orEmpty())) { QuoteStateTag(q, now) }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoardAction(Icons.Rounded.ShoppingCart, "Convertir en venta", main = true, Modifier.weight(1.3f).testTag("cotizacion-convertir"), enabled = !sold && items.isNotEmpty()) {
                    scope.launch { runCatching { app.convertQuote(q) }.onFailure { app.toast("Error: ${it.message}") } }
                }
                val number = client?.phone?.let { whatsappNumber(it, app.settings.whatsappCountry) }
                val business = app.settings.businessName
                BoardAction(Icons.AutoMirrored.Rounded.Chat, "WhatsApp", main = false, Modifier.weight(1f).testTag("cotizacion-whatsapp"), enabled = number != null) {
                    if (number != null) {
                        val text = java.net.URLEncoder.encode(QuoteBoard.whatsappText(q, business, sym), "UTF-8").replace("+", "%20")
                        if (!app.platform.openUrl("https://wa.me/$number?text=$text")) app.toast("No se pudo abrir WhatsApp")
                        else if (q.status == QuoteStatus.DRAFT) scope.launch { app.repo.setQuoteStatus(q.id, QuoteStatus.SENT) }
                    }
                }
                BoardAction(Icons.Rounded.PictureAsPdf, "PDF", main = false, Modifier.weight(1f).testTag("cotizacion-pdf")) {
                    scope.launch {
                        if (q.status == QuoteStatus.DRAFT) app.repo.setQuoteStatus(q.id, QuoteStatus.SENT)
                        // Se abre en el visor de la app: desde ahí se comparte, se imprime en hoja o se guarda.
                        app.quotePdf(q.id)?.let { app.openPdf(it, "Cotización ${QuoteBoard.code(q.number)}") }
                    }
                }
            }
            BoardSection("Productos", "✏️ Abrir", "cotizacion-abrir") { app.open(Screen.QuoteEditor(q.id)) }
            items.forEachIndexed { i, it ->
                if (i > 0) Divider()
                BoardItemLine(it.name, "${it.qty.fmtQty()} × ${Money.whole(it.price, sym)}", Money.whole(kotlin.math.round(it.qty * it.price).toLong(), sym))
            }
            Spacer(Modifier.height(8.dp))
            val lines = buildList {
                if (q.discount > 0) add("Descuento" to "-${Money.format(q.discount, sym)}")
                add("Subtotal" to Money.format(q.total - q.tax, sym))
                add("ITBIS" to Money.format(q.tax, sym))
            }
            BoardTotals(lines, Money.format(q.total, sym))
            BoardSection("Historial")
            Column {
                if (sold && q.saleId != null) HistoryLine("Vendida", Time.dateTime(q.updatedAt))
                else if (q.updatedAt > q.createdAt + 60_000) HistoryLine("Último cambio · ${QuoteStatus.label(q.status)}", Time.dateTime(q.updatedAt))
                HistoryLine("Creada", Time.dateTime(q.createdAt) + (if (q.userName.isNotBlank()) " · ${q.userName}" else ""))
            }
        }
    }
}

@Composable
private fun HistoryLine(title: String, sub: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(title, fontSize = 14.sp)
        Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

/** La tarjeta de una cotización en el celular. */
@Composable
private fun QuoteCard(q: Quote, now: Long, sym: String, onClick: () -> Unit) {
    BoardSurface(Modifier.fillMaxWidth().testTag("cotizacion-tarjeta"), onClick = onClick, radius = 16) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoardCode(QuoteBoard.code(q.number)); Spacer(Modifier.weight(1f))
                val left = QuoteBoard.daysLeft(q, now)
                if (left != null && left <= 7) ToneTag(when (left) { 0 -> "Vence hoy"; 1 -> "Vence mañana"; else -> "Vence en $left días" }, BoardTone.ORANGE) else QuoteStateTag(q, now)
            }
            Spacer(Modifier.height(8.dp))
            Text(q.clientName, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(quoteDay(q.createdAt) + (QuoteBoard.expiresAt(q)?.takeIf { q.status != QuoteStatus.SOLD }?.let { " · vence ${shortDayMonth(it)}" }.orEmpty()),
                fontSize = 12.5.sp, color = AppTheme.extra.muted)
            Spacer(Modifier.height(9.dp)); Divider(); Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(QuoteStatus.label(q.status), Modifier.weight(1f), fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
                Text(Money.whole(q.total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
            }
        }
    }
}
