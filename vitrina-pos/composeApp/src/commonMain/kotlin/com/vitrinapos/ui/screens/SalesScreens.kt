@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import com.vitrinapos.data.envaseTicketForSale
import com.vitrinapos.data.classifiedExpenses
import com.vitrinapos.data.pointsOfSale

import com.vitrinapos.data.mainEcf
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.drawText
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PointOfSale
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import androidx.compose.ui.platform.testTag
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.label
import com.vitrinapos.data.fmtQty
import com.vitrinapos.db.CashSession
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToLong
import com.vitrinapos.ui.components.TouchLazyRow
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Historial =================

private const val PAGE = 200

@Composable
fun SalesHistoryScreen(initialRange: Int = 0) {
    val app = LocalAppState.current
    val recent by app.repo.recentSales.collectAsState()
    var range by rememberSaveable { mutableIntStateOf(initialRange) }
    val ranges = listOf("Hoy", "7 días", "30 días", "Todo")
    val today = Time.startOfDay()
    val from = when (range) { 0 -> today; 1 -> Time.addDays(today, -6); 2 -> Time.addDays(today, -29); else -> 0L }
    // De a poco (2.7e): las primeras 200 y más al llegar al final; los totales los calcula la base.
    var limit by rememberSaveable(range) { mutableIntStateOf(PAGE) }
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var fetching by remember { mutableStateOf(false) }
    var noMore by remember(range) { mutableStateOf(false) }
    var cloudBefore by remember(range) { mutableStateOf<Long?>(null) }
    val sales by produceState(emptyList<Sale>(), range, recent, limit) { value = app.repo.salesPage(from, limit) }
    val summary by produceState(0L to 0L, range, recent) { value = app.repo.salesSummary(from) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Ventas", subtitle = "${summary.first} ventas · ${Money.format(summary.second, app.settings.currencySymbol)}",
            onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            // Cambiar por otro producto (84): los vales de cambio (lo que está a favor de los clientes).
            TextButton(onClick = { app.open(Screen.ChangeVouchers) }) { Text("Vales de cambio") }
        }
        TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ranges.size) { i -> CategoryChip(ranges[i], range == i) { range = i } }
        }
        if (sales.isEmpty()) EmptyState(Icons.AutoMirrored.Rounded.ReceiptLong, "Sin ventas en este periodo", "Las ventas que cobres aparecerán aquí.")
        TouchLazyColumn(contentPadding = PaddingValues(16.dp)) {
            var lastDay = ""
            sales.forEach { sale ->
                val day = Time.relativeDay(sale.createdAt)
                if (day != lastDay) {
                    lastDay = day
                    item(key = "d$day${sale.id}") { Text(day, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                }
                item(key = sale.id) {
                    SaleRow(sale) { app.open(Screen.SaleDetail(sale.id)) }
                    Divider()
                }
            }
            if (sales.size >= limit) item(key = "más") {
                LaunchedEffect(limit) { limit += PAGE }
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
            } else if (range == 3 && app.repo.keepsRecentOnly) item(key = "nube") {
                // 2.7f: este equipo guarda 90 días; lo anterior se trae de la nube (o del principal) por partes.
                Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Este equipo guarda las ventas de los últimos ${com.vitrinapos.data.History.DAYS} días.", fontSize = 13.sp, color = AppTheme.extra.muted)
                    if (noMore) Text("No hay ventas anteriores.", fontSize = 13.sp, color = AppTheme.extra.muted)
                    else OutlinedButton(onClick = {
                        scope.launch {
                            fetching = true
                            runCatching { app.repo.fetchOlderSales(cloudBefore ?: com.vitrinapos.data.History.cutoff()) }
                                .onSuccess { (n, oldest) -> if (n == 0) noMore = true else { cloudBefore = oldest; limit = sales.size + n } }
                                .onFailure { app.toast(it.message ?: "No se pudieron traer las ventas") }
                            fetching = false
                        }
                    }, enabled = !fetching) {
                        if (fetching) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                        Text(if (fetching) "Trayendo ventas…" else "Ver ventas anteriores")
                    }
                }
            }
        }
    }
}

/** Genera la factura A4 de la venta (con su e-CF, si tiene) y devuelve el archivo. */
suspend fun com.vitrinapos.AppState.salePdf(saleId: Long): java.io.File? {
    val sale = repo.saleById(saleId) ?: return null
    val items = repo.saleItems(saleId)
    val client = sale.clientId?.let { repo.clientById(it) }
    val ecf = repo.ecfForSale(saleId).mainEcf()
    val s = settingsNow
    return kotlinx.coroutines.withContext(platform.io) {
        val file = java.io.File(repo.docsDir, com.vitrinapos.pdf.SalePdf.fileName(sale, ecf))
        val pays = repo.salePays(saleId)
        platform.writePdf(file) { c -> com.vitrinapos.pdf.SalePdf.draw(c, s, sale, items, client, ecf, repo.imageFile(s.logoPath), pays, weightUnits()) }
        file
    }
}

// ================= Detalle de venta =================

@Composable
fun SaleDetailScreen(id: Long) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var refresh by remember { mutableIntStateOf(0) }
    val data by produceState<Pair<Sale, List<SaleItem>>?>(null, id, refresh) {
        val sale = app.repo.saleById(id)
        value = sale?.let { it to app.repo.saleItems(id) }
    }
    var confirmVoid by remember { mutableStateOf(false) }
    val (sale, items) = data ?: run {
        Column { ScreenHeader("Venta", onBack = { app.back() }) }
        return
    }
    val repairs by app.repo.repairs.collectAsState()
    val allDocs by app.repo.ecfDocs.collectAsState()
    val docs = allDocs.filter { it.saleId == sale.id }
    val ecf = docs.mainEcf()
    val creditNote = docs.firstOrNull { it.type == 34L }
    var showCreditNote by remember { mutableStateOf(false) }
    var debitNote by remember { mutableStateOf(false) }
    var authVoid by remember { mutableStateOf(StaffCardPreview.voidAsk) }
    var sharing by remember { mutableStateOf(false) }
    var voidReason by remember { mutableStateOf("") }
    // Farmacia: lo que cubrió el seguro sale en el ticket (1.72).
    val insurance by androidx.compose.runtime.produceState<com.vitrinapos.db.InsuranceAuth?>(null, sale.id, sale.insured) { value = if (sale.insured > 0) app.repo.insuranceForSale(sale.id) else null }
    // Formas de pago (pago combinado y transferencias por confirmar o que no llegaron).
    val missing by app.repo.missingTransferSales.collectAsState()
    val pending by app.repo.pendingTransfers.collectAsState()
    val pays by produceState(emptyList<com.vitrinapos.db.SalePay>(), id, refresh, sale.balance, missing, pending) { value = app.repo.salePays(id) }
    // Saldo a favor: lo usado y el cambio guardado con esta venta (salen en el ticket).
    val credits by produceState(emptyList<com.vitrinapos.db.ClientCredit>(), id, refresh) { value = if (sale.clientId != null) app.repo.creditOfSale(id) else emptyList() }
    // Envases retornables (74): los depósitos de la venta, lo que trajo el cliente y lo que le queda (aparte del total).
    val envases by produceState<com.vitrinapos.data.EnvaseTicket?>(null, id, refresh, sale.status) { value = app.repo.envaseTicketForSale(id, sale.clientId) }
    // Puntos para clientes: lo que ganó, usó y le quedó (sale en el ticket).
    val points by produceState<com.vitrinapos.data.Loyalty.SaleInfo?>(null, id, refresh) { value = if (sale.clientId != null) app.repo.pointsOfSale(id) else null }
    // Cambiar por otro producto (84): los vales de cambio con que se pagó ("Cambio venta #128  -450.00").
    val changes by produceState(emptyList<Ticket.ChangeLine>(), id, refresh) { value = if (sale.giftPaid > 0) app.saleChangeLines(id) else emptyList() }
    // Taller: las órdenes entregadas con esta venta (varias si se cobraron juntas, 85) y sus abonos para el ticket por equipo.
    val saleRepairs = repairsOfSale(sale.id, items, repairs)
    val saleDeposits = rememberDepositsOf(saleRepairs.takeIf { it.size >= 2 }.orEmpty())
    val ticket = if (showCreditNote && creditNote != null) Ticket.forSale(s, sale, items, ecf = creditNote, branch = app.repo.branchById(sale.branchId), units = app.weightUnits())
        else Ticket.forSale(s, sale, items, repair = repairs.firstOrNull { it.saleId == sale.id }, repairs = saleRepairs, deposits = saleDeposits, ecf = ecf, branch = app.repo.branchById(sale.branchId), insurance = insurance, pays = pays, units = app.weightUnits(),
            area = app.repo.ticketArea(sale, items, s), station = app.repo.ticketStation(sale, s), credits = credits, envases = envases, points = points, changes = changes)
    val fresh = Time.now() - sale.createdAt < 120_000
    val voided = sale.status == SaleStatus.VOID
    val returns by produceState(emptyList<com.vitrinapos.db.SaleReturn>(), id, refresh) { value = app.repo.returnsBySale(id) }
    val returnedItems by produceState(emptyList<com.vitrinapos.db.SaleReturnItem>(), id, refresh) { value = app.repo.returnItemsBySale(id) }
    val fullyReturned = items.isNotEmpty() && returnedItems.sumOf { it.qty } >= items.sumOf { it.qty } - 1e-9

    // Taller: la orden de esta venta (la de la entrega o la de un abono), con su nota y su historial.
    val saleRepair = repairOfSale(sale.id, items.map { it.name to it.code }, repairs)
    val repairEvents by produceState(emptyList<com.vitrinapos.db.RepairEvent>(), saleRepair) { value = saleRepair?.let { app.repo.repairEvents(it.id) }.orEmpty() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(sale.label, subtitle = Time.dateTime(sale.createdAt) + (if (sale.userName.isNotBlank()) " · ${sale.userName}" else ""), onBack = { app.back() })
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        // Computadora: la venta a la izquierda y el historial de la orden a la derecha.
        val twoCol = maxWidth >= 900.dp && saleRepair != null
        Column(
            Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Row(Modifier.widthIn(max = if (twoCol) 1180.dp else 720.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (fresh && !voided) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AppTheme.extra.okSoft).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = AppTheme.extra.ok, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Venta registrada", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok, fontSize = 17.sp)
                        Text(Money.format(sale.total - sale.insured, s.currencySymbol) + " · " + sale.paymentMethod, color = AppTheme.extra.ok)
                        if (sale.insured > 0) Text("+ ${Money.format(sale.insured, s.currencySymbol)} que cubre ${insurance?.insurerName ?: "el seguro"}", color = AppTheme.extra.ok, fontSize = 13.sp)
                    }
                    if ((sale.paymentMethod == PaymentMethods.CASH || pays.size > 1) && sale.changeDue > 0) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Cambio", fontSize = 12.sp, color = AppTheme.extra.ok)
                            Text(Money.format(sale.changeDue, s.currencySymbol), fontWeight = FontWeight.Bold, fontSize = 22.sp, color = AppTheme.extra.ok)
                        }
                    }
                }
            }
            // La DGII rechazó el comprobante (2.7c): se puede volver a emitir con otro número y los datos corregidos.
            if (ecf != null && !voided && canReissue(ecf)) {
                var reissue by remember { mutableStateOf(false) }
                if (reissue) ReissueEcfDialog(ecf) { reissue = false }
                com.vitrinapos.ui.components.AppCard(color = AppTheme.extra.dangerSoft) {
                    Text(if (ecf.status == com.vitrinapos.data.EcfStatus.REJECTED) "La DGII rechazó el comprobante" else "El comprobante tiene un error",
                        fontWeight = FontWeight.Bold, color = AppTheme.extra.danger)
                    Text("${ecf.encf}" + (ecf.message.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""), fontSize = 13.sp)
                    Text("Esta venta no tiene un comprobante válido. Corrige los datos del cliente y vuelve a emitirlo: sale con un número nuevo y el ticket se actualiza.",
                        fontSize = 12.sp, color = AppTheme.extra.muted)
                    if (app.can(com.vitrinapos.data.Permission.FISCAL) && app.can(com.vitrinapos.data.Permission.VOID_SALES))
                        Button(onClick = { reissue = true }, shape = RoundedCornerShape(12.dp)) { Text("Volver a emitir") }
                }
            }
            if (saleRepairs.size >= 2) saleRepairs.forEach { RepairSaleCard(sale, it, together = saleRepairs.size) }
            else if (saleRepair != null) RepairSaleCard(sale, saleRepair)
            SalePaysCard(sale, pays)
            SaleCreditCard(sale)
            SaleGiftCards(sale.id)
            // El cobro se cortó a mitad (2.7b): la venta quedó aquí y se confirma al volver la red, sin cobrarse dos veces.
            val meta by app.repo.meta.collectAsState()
            if (sale.id < 0 && meta["dudosa.${sale.id}"] == "1") {
                com.vitrinapos.ui.components.AppCard(color = AppTheme.extra.warnSoft) {
                    Text("Por confirmar", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                    Text(
                        "La conexión se cortó mientras se cobraba. La venta quedó guardada en este equipo y se confirma sola cuando vuelva la red. " +
                            "No se cobra ni se registra dos veces." + if (ecf != null) " Si ya estaba registrada con otro comprobante, se avisa en Facturación electrónica." else "",
                        fontSize = 13.sp,
                    )
                }
            }
            if (sale.id < 0 && ecf != null && app.repo.fiscal.cloudMode) {
                com.vitrinapos.ui.components.AppCard(color = AppTheme.extra.warnSoft) {
                    Text("Sin internet", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                    Text("Comprobante ${ecf.encf} firmado en este equipo. La nube lo envía a la DGII cuando vuelva la red.", fontSize = 13.sp)
                }
            }
            if (voided) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AppTheme.extra.dangerSoft).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Block, null, tint = AppTheme.extra.danger); Spacer(Modifier.width(10.dp))
                    Text("Venta anulada. El inventario se devolvió.", color = AppTheme.extra.danger, fontWeight = FontWeight.SemiBold)
                }
            }
            if (returns.isNotEmpty()) {
                com.vitrinapos.ui.components.AppCard(color = AppTheme.extra.warnSoft) {
                    Text(if (fullyReturned) "Devuelta completa" else "Devolución parcial", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                    returns.forEach { r ->
                        val names = returnedItems.filter { it.returnId == r.id }.joinToString(", ") { "${it.qty.fmtQty()} ${it.name}" }
                        Text("${Time.dateTime(r.createdAt)} · ${Money.format(r.total, s.currencySymbol)} en ${r.method.lowercase()}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(listOf(names, r.reason).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                }
            }
            if (docs.isNotEmpty()) {
                com.vitrinapos.ui.components.AppCard {
                    docs.forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.encf, fontWeight = FontWeight.Bold)
                                Text(com.vitrinapos.fiscal.EcfType.of(d.type.toInt()).title, fontSize = 12.sp, color = AppTheme.extra.muted)
                                if (d.message.isNotBlank()) Text(d.message, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                            }
                            EcfStatusPill(d.status)
                        }
                        EcfDeliveryBlock(d)
                    }
                    if (creditNote != null) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.vitrinapos.ui.components.FlatFilterChip(selected = !showCreditNote, onClick = { showCreditNote = false }, label = { Text("Factura") })
                        com.vitrinapos.ui.components.FlatFilterChip(selected = showCreditNote, onClick = { showCreditNote = true }, label = { Text("Nota de crédito") })
                    }
                }
            }
            // Vista previa del ticket
            Text("Ticket de ${s.paperWidthMm} mm", style = MaterialTheme.typography.titleSmall)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(6.dp), color = androidx.compose.ui.graphics.Color.White, shadowElevation = 3.dp) {
                    TicketPreview(ticket, Modifier.padding(horizontal = 12.dp, vertical = 16.dp), rememberTicketLogo(s), zoomable = true)
                }
            }
        }
        if (twoCol) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("Historial de ${saleRepair?.let { com.vitrinapos.data.repairCode(it.number) }.orEmpty()}")
            RepairHistoryCard(repairEvents)
        }
        }
        }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SaleActionTile(Icons.Rounded.Print, "Imprimir", Modifier.weight(1f)) {
                        app.print(if (ecf != null) ticket else Ticket.forSale(s, sale, items, reprint = !fresh, branch = app.repo.branchById(sale.branchId), insurance = insurance, pays = pays, units = app.weightUnits(),
                            area = app.repo.ticketArea(sale, items, s), station = app.repo.ticketStation(sale, s), credits = credits, envases = envases, points = points, changes = changes)) { app.open(Screen.Settings) }
                    }
                    SaleActionTile(Icons.Rounded.Share, "Compartir", Modifier.weight(1f)) { sharing = true }
                    if (!voided && !fullyReturned && sale.id > 0 && app.can(com.vitrinapos.data.Permission.RETURNS))
                        SaleActionTile(returnIcon, "Devolver", Modifier.weight(1f)) { app.open(Screen.SaleReturn(sale.id)) }
                    if (!voided && returns.isEmpty() && app.can(com.vitrinapos.data.Permission.VOID_SALES))
                        SaleActionTile(Icons.Rounded.Block, "Anular", Modifier.weight(1f), danger = true) {
                            if (sale.createdAt < Time.startOfDay() && app.needsAdminAuth) authVoid = true else confirmVoid = true
                        }
                }
                if (ecf != null && !voided && sale.id > 0 && s.fiscalEnabled && app.can(com.vitrinapos.data.Permission.SELL)) TextButton(onClick = { debitNote = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Nota de débito: cobrar un cargo adicional" + docs.count { it.type == 33L }.takeIf { it > 0 }.let { n -> if (n == null) "" else " · ya tiene $n" })
                }
                Button(
                    onClick = { app.selectTab(Screen.Pos) },
                    modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
                ) { Text("Nueva venta", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            }
        }
    }
    if (sharing) SaleShareDialog(sale, ticket) { sharing = false }
    if (debitNote) DebitNoteDialog(sale.id) { debitNote = false }
    if (authVoid) com.vitrinapos.ui.components.AdminAuthDialog(
        "Anular una venta de otro día", "Esta venta es del ${Time.date(sale.createdAt)}. Si se pagó en efectivo, el dinero sale de la caja de hoy.",
        com.vitrinapos.data.AuthAction.VOID_SALE, "Venta #${sale.number}",
        onAuthorized = { authVoid = false; confirmVoid = true }, onDismiss = { authVoid = false },
    )
    if (confirmVoid && ecf != null) {
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { confirmVoid = false },
            title = { Text("Anular con nota de crédito") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Esta venta tiene el comprobante ${ecf.encf}. Para anularla se emite una nota de crédito electrónica (E34) por el total, firmada y enviada a la DGII. Los productos vuelven al inventario.")
                    com.vitrinapos.ui.components.TextInput(voidReason, { voidReason = it }, "Motivo (sale en la nota de crédito)")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmVoid = false
                    scope.launch {
                        runCatching { app.repo.voidSale(id, voidReason) }
                            .onSuccess { refresh++; showCreditNote = true; app.toast("Nota de crédito emitida") }
                            .onFailure { app.toast(it.message ?: "No se pudo anular") }
                    }
                }) { Text("Emitir nota de crédito", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmVoid = false }) { Text("Cancelar") } },
        )
    } else if (confirmVoid) {
        ConfirmDialog("Anular ${sale.label.lowercase()}", "La venta quedará anulada y los productos vuelven al inventario.", "Anular venta",
            onConfirm = { scope.launch { runCatching { app.repo.voidSale(id) }.onSuccess { refresh++; app.toast("Venta anulada") }.onFailure { app.toast(it.message ?: "No se pudo anular") } } },
            onDismiss = { confirmVoid = false }, destructive = true)
    }
}

// ================= Reportes =================

@Composable
fun ReportsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val products by app.repo.products.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    var range by rememberSaveable { mutableIntStateOf(1) }
    val ranges = listOf("Hoy", "7 días", "30 días", "Este mes")
    val today = Time.startOfDay()
    val from = when (range) { 0 -> today; 1 -> Time.addDays(today, -6); 2 -> Time.addDays(today, -29); else -> Time.startOfMonth() }
    val to = Time.addDays(today, 1)
    // Sucursales: el administrador ve "Todas" o una; los demás, la suya.
    val branches by app.repo.branches.collectAsState()
    val activeBranches = branches.filter { it.active == 1L }
    val multi = activeBranches.size > 1
    val seeAll = app.can(com.vitrinapos.data.Permission.SETTINGS)
    var branchSel by remember { mutableStateOf<Long?>(if (multi && !seeAll) app.repo.branchId else null) }
    fun inBranch(b: Long) = branchSel == null || b == branchSel
    // Áreas del negocio: el área elegida (Todo el negocio · Colmado · Ferretería). Una venta de dos áreas cuenta en cada una
    // con lo suyo (lo vendido, el ITBIS y el costo de sus líneas).
    val areaList by app.repo.areas.collectAsState()
    val area = app.reportArea(s)
    val data by produceState<List<Sale>?>(null, range, recent, area) {
        val all = app.repo.salesBetween(from, to)
        value = if (area == null) all else app.repo.salesOfArea(all.filter { it.status == SaleStatus.OK }, area, from, to)
    }
    val allSales = data.orEmpty().filter { it.status == SaleStatus.OK }
    val sales = allSales.filter { inBranch(it.branchId) }
    // Por forma de pago: cada parte de un pago combinado en su forma (y, con un área, solo su parte de cada venta).
    val byMethod by produceState(emptyMap<String, Pair<Long, Int>>(), sales, area) {
        value = app.repo.methodTotals(from, to, sales, if (area == null) emptyMap() else app.repo.areaShares(app.repo.salesBetween(from, to).filter { it.status == SaleStatus.OK }, area, from, to))
    }
    // Más vendidos: los suma la base (no se cargan todos los artículos del periodo).
    val top by produceState(emptyList<Triple<String, Double, Long>>(), range, recent, branchSel, area) { value = app.repo.topProducts(from, to, branchSel, area = area) }
    // Mermas (a costo) con su fecha, para las pérdidas de cada día.
    val lossMoves by produceState(emptyList<Pair<Long, Long>>(), range, recent, branchSel, area) {
        val inArea = area?.let { a -> app.repo.inArea(app.repo.db.productQueries.selectActive().executeAsList(), a, s).map { it.id }.toSet() }
        value = app.repo.lossesBetween(from, to).filter { inBranch(it.branchId) && (inArea == null || it.productId in inArea) }.map { it.createdAt to (-it.qty * it.unitCost).roundToLong() }
    }
    val extra by produceState<Triple<List<com.vitrinapos.db.SaleReturn>, Long, Long>?>(null, range, recent, branchSel, lossMoves, area) {
        value = Triple(
            (if (area == null) app.repo.returnsBetween(from, to) else app.repo.returnsOfArea(area, from, to)).filter { inBranch(it.branchId) },
            lossMoves.sumOf { it.second },
            // Las compras son de todo el negocio (no se reparten por área).
            if (area != null) 0 else app.repo.purchasesBetween(from, to).filter { inBranch(it.branchId) }.sumOf { it.total },
        )
    }
    // Los gastos del periodo (caja y cuentas por pagar) del área elegida.
    val areaExpenses by produceState<Long?>(null, range, recent, area) { value = if (app.areasOn(s)) app.repo.expensesOfArea(from, to, area) else null }
    val areaRows by produceState<List<com.vitrinapos.data.Areas.Row>?>(null, range, recent, area) {
        value = if (app.areasOn(s) && area == null) app.repo.areaSummary(from, to, branchSel) else null
    }
    // El periodo anterior del mismo largo, para comparar.
    val before by produceState<Long?>(null, range, recent, branchSel, area) {
        val len = to - from
        val prev = app.repo.salesBetween(from - len, from).filter { it.status == SaleStatus.OK && inBranch(it.branchId) }
        value = (if (area == null) prev else app.repo.salesOfArea(prev, area, from - len, from)).sumOf { it.total - it.giftPaid }
    }
    // Existencias de la sucursal elegida (o de todas).
    val stockMap by produceState<Map<Long, Double>?>(null, branchSel, products) {
        value = if (!multi) null else app.repo.stockAllBranches().let { all ->
            if (branchSel == null) all.values.flatMap { it.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() } else all[branchSel] ?: emptyMap()
        }
    }
    val returns = extra?.first.orEmpty()
    val returned = returns.sumOf { it.total }
    // Lo pagado con tarjetas de regalo de monto ya se contó cuando se vendió la tarjeta.
    val total = sales.sumOf { it.total - it.giftPaid } - returned
    val profit = sales.sumOf { it.total - it.tax - it.costTotal } - returns.sumOf { it.total - it.tax - it.cost } - (extra?.second ?: 0)
    val sym = s.currencySymbol
    // Reportes de súper (77): pestañas Resumen · Por hora · Por cajero · Por categoría · No se mueven (SuperReportScreens.kt).
    var tab by rememberSaveable { mutableIntStateOf(ReportsPreview.tab) }
    var superRefresh by remember { mutableIntStateOf(0) }
    val sup = rememberSuperData(from, to, branchSel, area, recent to superRefresh)
    val hours = remember(sales) { com.vitrinapos.data.SuperReports.byHour(sales.map { com.vitrinapos.data.SuperReports.SalePoint(it.createdAt, it.total - it.giftPaid) }) }
    val kpis = com.vitrinapos.data.SuperReports.kpis(total + returned, sales.size, sup.stale(com.vitrinapos.data.SuperReports.STALE_DEFAULT))
    val files = com.vitrinapos.platform.rememberFileExchange()
    val catName = rememberCategoryNames()
    var widthPx by remember { mutableIntStateOf(0) }
    val wide = with(androidx.compose.ui.platform.LocalDensity.current) { widthPx.toDp() } >= 900.dp

    Column(Modifier.fillMaxSize().onSizeChanged { widthPx = it.width }) {
        val excel = {
            val lossesNow = returned + (extra?.second ?: 0)
            val grossNow = profit + (extra?.second ?: 0) + returns.sumOf { it.total - it.tax - it.cost }
            app.exportSuperReport(files, tab, range, kpis, listOf("Ganancia" to grossNow, "Pérdidas" to lossesNow, "Ganancia neta" to grossNow - lossesNow), hours, sup, catName)
        }
        ScreenHeader("Reportes", subtitle = reportSubtitle(tab, range, wide, s.businessName), onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            // En el celular "⬇ Excel" va al lado de los periodos (arriba no cabe con el título).
            if (wide) ExcelButton(excel)
            if (app.allows(Screen.DgiiReports)) OutlinedButton(onClick = { app.open(Screen.DgiiReports) }, shape = RoundedCornerShape(12.dp)) { Text("Reportes DGII") }
        }
        ReportTabs(tab, { tab = it; ReportsPreview.tab = it }, Modifier.padding(bottom = 8.dp))
        if (tab != ReportTab.STALE) TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            items(ranges.size) { i -> CategoryChip(ranges[i], range == i) { range = i } }
            if (!wide) item { ExcelButton(excel) }
        } else if (!wide) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) { ExcelButton(excel) }
        if (app.areasOn(s)) AreaSelector(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        if (multi && seeAll) {
            Spacer(Modifier.height(8.dp))
            TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { CategoryChip("Todas las sucursales", branchSel == null) { branchSel = null } }
                items(activeBranches.size) { i -> val b = activeBranches[i]; CategoryChip(b.name, branchSel == b.id) { branchSel = b.id } }
            }
        } else if (multi) Text("Sucursal: ${app.repo.thisBranch?.name.orEmpty()}", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        if (tab != ReportTab.SUMMARY) SuperTabBody {
            when (tab) {
                ReportTab.HOURS -> HoursTab(hours, range, wide)
                ReportTab.CASHIERS -> CashiersTab(sup.cashiers, range, wide)
                ReportTab.CATEGORIES -> CategoriesTab(sup.categories, range, wide)
                else -> StaleTab(sup, wide) { superRefresh++ }
            }
        } else Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 1200.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Reportes de súper (77): lo vendido, los clientes, el ticket promedio y el dinero parado; por hora, por cajero y por categoría.
            val cmp = before?.takeIf { it > 0 }?.let { b -> ((total + returned - b) * 100.0 / b).roundToInt() }
            // Venta al por mayor (85): lo vendido y la ganancia por detalle y por mayor (también de un área).
            WholesaleReportCards(from, to, branchSel, recent, wide, area)
            SuperSummaryTop(kpis, range, cmp, hours, sup, wide) { tab = it; ReportsPreview.tab = it }
            // Carnet de permisos (87): las autorizaciones de los encargados (con su carnet, Mi carnet o su PIN).
            if (app.allows(Screen.Authorizations)) AppCard(onClick = { app.open(Screen.Authorizations) }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp), modifier = Modifier.testTag("reportes-autorizaciones")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Autorizaciones", fontWeight = FontWeight.Bold)
                        Text("Quién autorizó qué, a quién y cómo (carnet, Mi carnet o PIN)", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Text("Ver ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
            // Caja y bancos (Fase 2): el flujo de dinero, a un toque.
            if (app.allows(Screen.MoneyFlow)) AppCard(onClick = { app.open(Screen.MoneyFlow) }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Flujo de dinero", fontWeight = FontWeight.Bold)
                        Text("Lo que entró y salió de la caja y los bancos cada mes", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Text("Ver ›", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
            // Promociones (74): lo que rebajó cada una (con las promociones encendidas o ya en uso).
            PromoReportEntry()
            // Fiados de equipos (88): cartera, cobrado, atrasos y ganancia por interés.
            FiadoReportCard()
            // Taller (65): piezas usadas por mes y la ganancia del taller.
            if (s.modTaller && app.allows(Screen.WorkshopReport)) AppCard(onClick = { app.open(Screen.WorkshopReport) }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Taller: piezas usadas y ganancia", fontWeight = FontWeight.Bold)
                        Text("Las piezas que salieron para las reparaciones y lo que dejó el taller cada mes", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Text("Ver ›", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
            // Pérdidas: mermas a costo y devoluciones. La ganancia neta les resta las pérdidas.
            val losses = returned + (extra?.second ?: 0)
            val grossProfit = profit + (extra?.second ?: 0) + returns.sumOf { it.total - it.tax - it.cost }
            // Las tres cifras se achican juntas si una no cabe (montos grandes en el celular), así no se cortan. Lo vendido, los
            // clientes y el ticket promedio están arriba (SuperKpis).
            val figures = listOf(grossProfit, losses, grossProfit - losses).map { Money.format(it, sym) }
            val profitCards: List<@Composable (Modifier) -> Unit> = listOf(
                { m -> ReportCard("Ganancia", Money.format(grossProfit, sym), m, MaterialTheme.colorScheme.primary,
                    if (total + returned > 0) "${(grossProfit * 100.0 / (total + returned)).roundToInt()} % de lo vendido · ${sales.size} ${if (sales.size == 1) "venta" else "ventas"}" else "${sales.size} ventas",
                    accent = true, group = figures) },
                { m -> ReportCard("Pérdidas", Money.format(losses, sym), m, if (losses > 0) AppTheme.extra.danger else null,
                    if (losses > 0) "mermas ${Money.format(extra?.second ?: 0, sym)} · devoluciones ${Money.format(returned, sym)}" else "Sin mermas ni devoluciones", group = figures) },
                { m -> ReportCard("Ganancia neta", Money.format(grossProfit - losses, sym), m, null, "ganancia menos pérdidas", group = figures) },
            )
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { profitCards.forEach { it(Modifier.weight(1f)) } }
            else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { profitCards.take(2).forEach { it(Modifier.weight(1f)) } }
                profitCards[2](Modifier.fillMaxWidth())
            }

            // Áreas del negocio: ventas, vendido, ganancia, gastos, inventario a costo y la caja de cada área.
            areaRows?.let { rows ->
                SectionTitle("Por área")
                BoxWithConstraints { AreaTable(rows, areaList, sym, maxWidth > 600.dp) }
            }
            if (area != null) areaExpenses?.let { e ->
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                    KeyValue("Gastos de ${areaList.firstOrNull { it.id == area }?.name.orEmpty()} (caja y cuentas por pagar)", Money.format(e, sym))
                    KeyValue("Ganancia menos gastos", Money.format(grossProfit - losses - e, sym), strong = true)
                }
            }
            // Comparación entre sucursales (solo con "Todas").
            if (multi && branchSel == null) {
                SectionTitle("Por sucursal")
                val perBranch = activeBranches.map { b -> b to allSales.filter { it.branchId == b.id }.sumOf { it.total - it.giftPaid } }
                val maxB = perBranch.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
                AppCard {
                    perBranch.forEach { (b, amount) ->
                        Column(Modifier.padding(vertical = 6.dp).clickable { branchSel = b.id }) {
                            Row { Text(b.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text(Money.format(amount, sym), fontWeight = FontWeight.Bold) }
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)) {
                                Box(Modifier.fillMaxWidth(amount.toFloat() / maxB).height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            }
                        }
                    }
                }
            }

            if (range != 0) {
                SectionTitle("Ventas por día")
                AppCard {
                    val days = generateSequence(from) { Time.addDays(it, 1) }.takeWhile { it < to }.toList()
                    val perDay = days.map { d ->
                        val e = Time.addDays(d, 1)
                        val list = sales.filter { it.createdAt >= d && it.createdAt < e }
                        val sold = list.sumOf { it.total - it.giftPaid }
                        val lost = returns.filter { it.createdAt >= d && it.createdAt < e }.sumOf { it.total } + lossMoves.filter { it.first >= d && it.first < e }.sumOf { it.second }
                        DayTotals(d, list.size, sold, list.sumOf { it.total - it.tax - it.costTotal }, lost)
                    }
                    DayChart(perDay)
                }
                DayTable(perDay = generateSequence(from) { Time.addDays(it, 1) }.takeWhile { it < to }.toList().map { d ->
                    val e = Time.addDays(d, 1)
                    val list = sales.filter { it.createdAt >= d && it.createdAt < e }
                    DayTotals(d, list.size, list.sumOf { it.total - it.giftPaid }, list.sumOf { it.total - it.tax - it.costTotal },
                        returns.filter { it.createdAt >= d && it.createdAt < e }.sumOf { it.total } + lossMoves.filter { it.first >= d && it.first < e }.sumOf { it.second })
                })
            }

            SectionTitle("Por forma de pago")
            AppCard {
                (PaymentMethods.all + PaymentMethods.CREDIT + PaymentMethods.IN_DRAWER).forEach { m ->
                    val (amount, n) = byMethod[m] ?: (0L to 0)
                    if ((m != PaymentMethods.CREDIT && m != PaymentMethods.IN_DRAWER) || n > 0) KeyValue("$m · $n", Money.format(amount, sym))
                }
                // Taller: el abono que ya estaba en la caja es un cobro, pero ese efectivo ya se contó al abrir la caja.
                if ((byMethod[PaymentMethods.IN_DRAWER]?.second ?: 0) > 0) Text("\"Ya estaba en la caja\": abonos del taller que se guardaron en la caja sin registrar. Cuentan como cobro, pero no se suman otra vez a la caja.",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
                val combined = sales.count { it.paymentMethod == PaymentMethods.COMBINED }
                if (combined > 0) Text("$combined ${if (combined == 1) "venta con pago combinado: cada parte cuenta" else "ventas con pago combinado: cada parte cuenta"} en su forma.",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
                val insured = sales.filter { it.insured > 0 }
                if (insured.isNotEmpty()) KeyValue("Cubierto por seguros (ARS) · ${insured.size}", Money.format(insured.sumOf { it.insured }, sym), valueColor = AppTheme.extra.muted)
                val gift = sales.filter { it.giftPaid > 0 }
                if (gift.isNotEmpty()) KeyValue("Pagado con tarjetas de regalo · ${gift.size}", Money.format(gift.sumOf { it.giftPaid }, sym), valueColor = AppTheme.extra.muted)
                val credit = sales.filter { it.paymentMethod == PaymentMethods.CREDIT || (it.paymentMethod == PaymentMethods.COMBINED && it.balance > 0) }
                if (credit.isNotEmpty()) KeyValue("De lo vendido a crédito, falta cobrar", Money.format(credit.sumOf { it.balance }, sym), valueColor = AppTheme.extra.warn)
                Divider()
                KeyValue("${s.taxName} cobrado", Money.format(sales.sumOf { it.tax }, sym))
                KeyValue("Descuentos", Money.format(sales.sumOf { it.discount }, sym))
                if (returned > 0) KeyValue("Devoluciones · ${returns.size}", "−" + Money.format(returned, sym), valueColor = AppTheme.extra.danger)
                if ((extra?.second ?: 0) > 0) KeyValue("Mermas (a costo)", "−" + Money.format(extra?.second ?: 0, sym), valueColor = AppTheme.extra.danger)
                if ((extra?.third ?: 0) > 0) KeyValue("Compras registradas", Money.format(extra?.third ?: 0, sym))
            }

            // Vender y cobrar en caja: pedidos cobrados, vencidos, anulados, la espera y las ventas de cada vendedor.
            OrdersReportCard(from, to, branchSel)
            SectionTitle("Más vendidos")
            if (top.isEmpty()) Text("Sin ventas en este periodo.", color = AppTheme.extra.muted)
            else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                val max = top.maxOf { it.third }.coerceAtLeast(1)
                top.forEachIndexed { i, (name, qty, amount) ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}.", color = AppTheme.extra.muted, modifier = Modifier.width(26.dp))
                            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Text(Money.format(amount, sym), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        Text(if (qty == 1.0) "1 vendido" else "${qty.fmtQty()} vendidos", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 26.dp))
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.padding(start = 26.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)) {
                            Box(Modifier.fillMaxWidth(amount.toFloat() / max).height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                        }
                    }
                }
            }

            SectionTitle((if (multi) "Inventario · ${if (branchSel == null) "todas las sucursales" else activeBranches.firstOrNull { it.id == branchSel }?.name.orEmpty()}" else "Inventario") +
                (area?.let { a -> " · " + areaList.firstOrNull { it.id == a }?.name.orEmpty() } ?: ""))
            AppCard {
                val withStock = app.repo.inArea(stockMap?.let { m -> products.map { it.copy(stock = m[it.id] ?: 0.0) } } ?: products, area, s)
                val tracked = withStock.filter { it.trackStock == 1L && it.stock > 0 }
                KeyValue("Productos activos", withStock.size.toString())
                KeyValue("Unidades en existencia", tracked.sumOf { it.stock }.fmtQty())
                KeyValue("Valor a costo", Money.format(tracked.sumOf { (it.stock * it.cost).roundToLong() }, sym))
                KeyValue("Valor a precio de venta", Money.format(tracked.sumOf { (it.stock * it.price).roundToLong() }, sym))
                KeyValue("Con stock bajo", withStock.count { it.trackStock == 1L && it.stock <= it.minStock }.toString())
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { app.open(Screen.Inventory) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.History, null); Spacer(Modifier.width(6.dp)); Text("Ir a Inventario")
                }
            }
        }
    }
}

/** Lo de un día en Reportes: ventas, lo vendido, la ganancia y las pérdidas (mermas a costo y devoluciones). */
data class DayTotals(val day: Long, val count: Int, val sold: Long, val profit: Long, val losses: Long)

@Composable
private fun ReportCard(label: String, value: String, modifier: Modifier, valueColor: androidx.compose.ui.graphics.Color?, note: String,
    noteColor: androidx.compose.ui.graphics.Color = AppTheme.extra.muted, accent: Boolean = false, group: List<String> = emptyList()) {
    AppCard(modifier, padding = PaddingValues(14.dp), color = if (accent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
        com.vitrinapos.ui.components.FitText(value, 19.sp, Modifier.fillMaxWidth(), FontWeight.Bold, valueColor ?: MaterialTheme.colorScheme.onSurface, minSize = 12.sp, group = group)
        Text(note, fontSize = 11.sp, color = noteColor, maxLines = 2, lineHeight = 14.sp, overflow = TextOverflow.Ellipsis)
    }
}

/** Ventas por día: ganancia (verde fuerte) y costo e ITBIS (verde claro) hacia arriba, pérdidas (rojo) hacia abajo, y cuántas ventas. */
@Composable
private fun DayChart(data: List<DayTotals>) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val dark = AppTheme.extra.isDark
    val profitC = MaterialTheme.colorScheme.primary
    val costC = if (dark) androidx.compose.ui.graphics.Color(0xFF2F6E60) else androidx.compose.ui.graphics.Color(0xFF9ED8C8)
    val lossC = androidx.compose.ui.graphics.Color(0xFFE0533D)
    val countC = AppTheme.extra.cta
    val grid = AppTheme.extra.line
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = AppTheme.extra.muted
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val best = data.maxByOrNull { it.sold }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(profitC to "Ganancia", costC to "Costo e ITBIS", lossC to "Pérdidas", countC to "Ventas").forEach { (c, l) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(c)); Spacer(Modifier.width(4.dp)); Text(l, fontSize = 11.sp, color = muted)
                }
            }
        }
    }
    if (best != null && best.sold > 0) Text("Mejor día: ${Time.weekday(best.day)} ${Time.shortDate(best.day)} · ${Money.format(best.sold, sym)}", fontSize = 11.sp, color = muted,
        modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(8.dp))
    val maxUp = (data.maxOfOrNull { it.sold } ?: 0).coerceAtLeast(1)
    val maxDown = data.maxOfOrNull { it.losses } ?: 0
    Canvas(Modifier.fillMaxWidth().height(if (maxDown > 0) 200.dp else 170.dp)) {
        val n = data.size.coerceAtLeast(1)
        val labelH = 16.dp.toPx()
        val downH = if (maxDown > 0) 34.dp.toPx() else 0f
        val topPad = 18.dp.toPx()
        val base = size.height - labelH - downH - 6.dp.toPx()
        val upH = base - topPad
        val slot = size.width / n
        val bw = (slot * 0.56f).coerceAtMost(38.dp.toPx())
        for (i in 0..3) { val y = base - upH * i / 3f; drawLine(grid, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f) }
        val small = androidx.compose.ui.text.TextStyle(fontSize = 9.sp, color = muted)
        data.forEachIndexed { i, d ->
            val cx = slot * i + slot / 2
            if (d.sold > 0) {
                val total = upH * d.sold / maxUp
                val p = (upH * d.profit.coerceAtLeast(0) / maxUp).coerceAtMost(total)
                drawRoundRect(costC, androidx.compose.ui.geometry.Offset(cx - bw / 2, base - total), androidx.compose.ui.geometry.Size(bw, total), androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                drawRect(profitC, androidx.compose.ui.geometry.Offset(cx - bw / 2, base - p), androidx.compose.ui.geometry.Size(bw, p))
                if (n <= 14) {
                    val t = measurer.measure(Money.short(d.sold), androidx.compose.ui.text.TextStyle(fontSize = 9.sp, color = ink, fontWeight = FontWeight.Bold))
                    drawText(t, topLeft = androidx.compose.ui.geometry.Offset(cx - t.size.width / 2f, base - total - t.size.height - 2f))
                }
                if (d.count > 0 && n <= 14) {
                    val r = 7.dp.toPx()
                    val c = androidx.compose.ui.geometry.Offset(cx + bw / 2 + r * 0.6f, base - total + r)
                    drawCircle(countC, r, c)
                    val t = measurer.measure("${d.count}", androidx.compose.ui.text.TextStyle(fontSize = 8.sp, color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold))
                    drawText(t, topLeft = androidx.compose.ui.geometry.Offset(c.x - t.size.width / 2f, c.y - t.size.height / 2f))
                }
            }
            if (d.losses > 0 && maxDown > 0) {
                val h = (downH - 12.dp.toPx()) * d.losses / maxDown
                drawRoundRect(lossC, androidx.compose.ui.geometry.Offset(cx - bw / 2, base + 2f), androidx.compose.ui.geometry.Size(bw, h.coerceAtLeast(3f)), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            }
            if (n <= 14 || i % (n / 7 + 1) == 0) {
                val t = measurer.measure(if (n <= 7) Time.weekday(d.day) else Time.local(d.day).dayOfMonth.toString(), small)
                drawText(t, topLeft = androidx.compose.ui.geometry.Offset(cx - t.size.width / 2f, size.height - t.size.height))
            }
        }
        drawLine(ink.copy(alpha = 0.5f), androidx.compose.ui.geometry.Offset(0f, base), androidx.compose.ui.geometry.Offset(size.width, base), 1.2f)
    }
}

/** La tabla de cada día con movimiento (el más reciente arriba). */
@Composable
private fun DayTable(perDay: List<DayTotals>) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val rows = perDay.filter { it.count > 0 || it.losses > 0 }.reversed()
    if (rows.isEmpty()) return
    BoxWithConstraints {
        val wide = maxWidth > 560.dp
        AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            Row(Modifier.padding(vertical = 8.dp)) {
                Text("Día", Modifier.weight(1.3f), fontSize = 11.sp, color = AppTheme.extra.muted)
                if (wide) Text("Ventas", Modifier.weight(0.6f), fontSize = 11.sp, color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                Text("Vendido", Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                Text("Ganancia", Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                Text("Pérdidas", Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                if (wide) Text("Neto", Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
            rows.forEach { d ->
                Divider()
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${Time.weekday(d.day).replaceFirstChar { it.uppercase() }} ${Time.shortDate(d.day)}", Modifier.weight(1.3f), fontSize = 12.5.sp, maxLines = 1)
                    if (wide) Text("${d.count}", Modifier.weight(0.6f), fontSize = 12.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    Text(if (d.sold > 0) Money.format(d.sold, sym) else "—", Modifier.weight(1f), fontSize = 12.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
                    Text(if (d.count > 0) Money.format(d.profit, sym) else "—", Modifier.weight(1f), fontSize = 12.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
                    Text(if (d.losses > 0) Money.format(d.losses, sym) else "—", Modifier.weight(1f), fontSize = 12.5.sp, color = if (d.losses > 0) AppTheme.extra.danger else AppTheme.extra.muted,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
                    if (wide) Text(Money.format(d.profit - d.losses, sym), Modifier.weight(1f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DayBars(data: List<Pair<Long, Long>>) {
    val app = LocalAppState.current
    val max = (data.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
    val bar = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainer
    val best = data.maxByOrNull { it.second }
    if (best != null && best.second > 0) {
        Text("Mejor día: ${Time.weekday(best.first)} ${Time.shortDate(best.first)} · ${Money.format(best.second, app.settings.currencySymbol)}",
            fontSize = 12.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(8.dp))
    }
    Canvas(Modifier.fillMaxWidth().height(130.dp)) {
        val n = data.size.coerceAtLeast(1)
        val slot = size.width / n
        val w = (slot * 0.62f).coerceAtMost(28.dp.toPx())
        data.forEachIndexed { i, (_, v) ->
            val x = i * slot + (slot - w) / 2
            drawRoundRect(track, Offset(x, 0f), Size(w, size.height), CornerRadius(6.dp.toPx()))
            val h = size.height * v / max.toFloat()
            if (h > 0) drawRoundRect(bar, Offset(x, size.height - h), Size(w, h), CornerRadius(6.dp.toPx()))
        }
    }
    if (data.size <= 10) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            data.forEach { (d, _) -> Text(Time.weekday(d), Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
    }
}

// ================= Caja =================

@Composable
fun CashScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val open by app.repo.openCash.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    var amount by remember { mutableStateOf<Long?>(null) }
    var notes by remember { mutableStateOf("") }
    var confirmClose by remember { mutableStateOf(false) }
    var moveKind by remember { mutableStateOf<String?>(if (CashOutPreview.open) com.vitrinapos.data.CashMoveType.OUT else null) }
    var refresh by remember { mutableIntStateOf(0) }
    val debtsVersion by app.repo.debtsVersion.collectAsState()
    val summary by produceState<com.vitrinapos.data.Repository.CashSummary?>(null, open, recent, refresh, debtsVersion) { value = open?.let { app.repo.cashSummary(it) } }
    val expected = summary?.expected
    // Áreas del negocio: quien ve los reportes ve los cierres de todas las cajas, del área elegida; los demás, los de este equipo.
    val byArea = app.areasOn(s) && app.can(com.vitrinapos.data.Permission.REPORTS)
    val areaSel = app.reportArea(s)
    val areaList by app.repo.areas.collectAsState()
    val history by produceState(emptyList<CashSession>(), open, byArea, areaSel) { value = if (byArea) app.repo.cashClosings(areaSel) else app.repo.cashHistory() }
    val sym = s.currencySymbol
    // Cierre a ciegas: quien no es administrador cuenta antes de ver lo que debía haber.
    val blind = s.blindClose && app.needsAdminAuth
    val bills = remember { androidx.compose.runtime.mutableStateMapOf<Long, Int>().apply { putAll(CashCountPreview.bills) } }
    LaunchedEffect(open?.id) { if (CashCountPreview.bills.isNotEmpty() && amount == null && open != null) amount = bills.entries.sumOf { it.key * it.value }.takeIf { it > 0 } }
    var closeResult by remember { mutableStateOf(false) }
    // Ventas en espera en este equipo: se decide antes de cerrar (cobrarlas o borrarlas al cerrar).
    var heldAsk by remember { mutableStateOf(false) }
    var dropHeld by remember { mutableStateOf(false) }
    var needAuth by remember { mutableStateOf(false) }
    var lastClose by remember { mutableStateOf<com.vitrinapos.print.Ticket?>(null) }
    // Depositar efectivo en el banco (Caja y bancos), desde la caja o al cerrarla.
    var depositing by remember { mutableStateOf(false) }
    val hasBanks = app.planHas(com.vitrinapos.data.PlanModules.BANKS) && app.repo.bankAccounts.collectAsState().value.any { it.kind == com.vitrinapos.data.Banks.BANK && it.active == 1L }
    if (depositing) DepositCashDialog(onDismiss = { depositing = false }) { depositing = false; refresh++ }

    // Lo contado: con los billetes y monedas, o escrito a mano ("Escribir el total").
    var manual by remember { mutableStateOf(false) }
    val here = app.repo.localDeviceName
    fun resetCount() {
        val before = bills.toMap(); val beforeAmount = amount; val beforeManual = manual
        if (before.isEmpty() && beforeAmount == null) { app.toast("Ya está todo en 0"); return }
        bills.clear(); amount = null; manual = false
        app.toastAction("Todo quedó en 0 para volver a contar", "Deshacer") {
            bills.clear(); bills.putAll(before); amount = beforeAmount; manual = beforeManual
        }
    }
    fun noteCount() {
        val counted = amount ?: return
        val n = notes
        scope.launch {
            runCatching { app.repo.cashCount(counted, n) }
                .onSuccess {
                    notes = ""; refresh++
                    val exp = expected
                    app.toast(if (blind || exp == null) "Conteo anotado. La caja sigue abierta"
                        else "Conteo anotado: " + com.vitrinapos.data.CashCounts.status(counted, exp, sym) + ". La caja sigue abierta")
                }
                .onFailure { app.toast(it.message ?: "No se pudo anotar el conteo") }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 840.dp
    Column(Modifier.fillMaxSize()) {
        val headerActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit =
            if (wide && open != null) { { Pill("● Turno abierto", AppTheme.extra.ok, AppTheme.extra.okSoft, Modifier.padding(end = 6.dp)) } } else com.vitrinapos.ui.components.NoHeaderActions
        ScreenHeader("Caja", subtitle = if (open != null) (if (wide) "Abierta · $here" else "Abierta") else "Cerrada", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null,
            actions = headerActions)
        val session = open
        val pastClosings = @Composable {
            val closed = history.filter { it.closedAt != null }
            if (byArea) { SectionTitle("Cierres anteriores"); AreaSelector() }
            if (byArea && closed.isEmpty()) Text("Sin cierres de esta área todavía.", fontSize = 13.sp, color = AppTheme.extra.muted)
            if (closed.isNotEmpty()) {
                if (!byArea) SectionTitle("Cierres anteriores")
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    closed.forEachIndexed { i, c ->
                        if (i > 0) Divider()
                        val d = (c.countedAmount ?: 0) - (c.expectedAmount ?: 0)
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${Time.shortDate(c.openedAt)} · ${Time.time(c.openedAt)} – ${Time.time(c.closedAt ?: 0)}", fontWeight = FontWeight.SemiBold)
                                Text("Contado ${Money.format(c.countedAmount ?: 0, sym)} de ${Money.format(c.expectedAmount ?: 0, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                                if (byArea) Row(verticalAlignment = Alignment.CenterVertically) {
                                    val a = areaList.firstOrNull { it.id == c.areaId }
                                    if (a != null) { AreaDot(a, 7.dp); Spacer(Modifier.width(5.dp)) }
                                    Text(listOf(com.vitrinapos.data.Areas.deviceName(s, c.deviceId).ifBlank { "Caja" }, a?.name ?: "todo el negocio", c.userName).filter { it.isNotBlank() }.joinToString(" · "),
                                        fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                                }
                            }
                            Text(if (d == 0L) "OK" else (if (d > 0) "+" else "") + Money.format(d, sym), fontWeight = FontWeight.Bold,
                                color = if (d == 0L) AppTheme.extra.ok else if (d > 0) AppTheme.extra.warn else AppTheme.extra.danger)
                        }
                    }
                }
            }
        }
        if (session == null) {
            Column(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppCard {
                    Icon(Icons.Rounded.PointOfSale, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.height(6.dp))
                    Text("Abrir caja", style = MaterialTheme.typography.titleMedium)
                    Text("Cuenta el efectivo con el que empiezas el día.", color = AppTheme.extra.muted)
                    Spacer(Modifier.height(10.dp))
                    MoneyInput(amount, { amount = it }, "Efectivo inicial")
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { scope.launch { app.repo.openCashSession(amount ?: 0); amount = null; app.toast("Caja abierta") } },
                        modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) { Text("Abrir caja", fontWeight = FontWeight.Bold) }
                }
                pastClosings()
            }
        } else {
            val summaryPart = @Composable {
                CashSummaryCard(session, summary, blind, here, hasBanks,
                    onMove = { moveKind = it }, onDeposit = { depositing = true }, onOwnerChanged = { refresh++ })
                summary?.let { sm -> if (sm.ownerPending > 0 && !blind) OwnerCashInfo(Modifier.fillMaxWidth()) }
            }
            val movesPart = @Composable { summary?.let { sm -> CashMovesCard(sm, sym, blind, todayOnly = !com.vitrinapos.data.CashCounts.stale(session.openedAt)) } }
            val countPart = @Composable {
                CashCountPanel(
                    bills, sym, amount, manual, if (blind) null else expected, wide, hasBanks, notes, blind,
                    onBills = { amount = bills.entries.sumOf { it.key * it.value }.takeIf { it > 0 }; manual = false },
                    onManual = { manual = true }, onAmount = { amount = it; if (it != null) bills.clear() },
                    onNotes = { notes = it }, onReset = ::resetCount, onDeposit = { depositing = true }, onNote = ::noteCount,
                    onClose = { if (app.heldSales.isNotEmpty() && !dropHeld) heldAsk = true else closeResult = true },
                )
            }
            if (wide) {
                // Computadora: a la izquierda lo que debe haber y los movimientos; a la derecha, contar el dinero.
                Row(
                    Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp, top = 4.dp)
                        .widthIn(max = 1440.dp).align(Alignment.CenterHorizontally),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { summaryPart(); movesPart(); pastClosings() }
                    Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(12.dp)) { countPart() }
                }
            } else {
                Column(
                    Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp, top = 4.dp)
                        .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { summaryPart(); countPart(); movesPart(); pastClosings() }
            }
        }
    }
    }
    // Retiro: "Sacar dinero de la caja" con ¿Para qué es? (gasto del negocio, es para mí o depósito al banco).
    if (moveKind == com.vitrinapos.data.CashMoveType.OUT) CashOutSheet(hasBanks,
        onDismiss = { moveKind = null },
        onExpense = { moveKind = com.vitrinapos.data.CashMoveType.EXPENSE },
        onDeposit = { moveKind = null; depositing = true },
    ) { moveKind = null; refresh++ }
    moveKind?.takeIf { it != com.vitrinapos.data.CashMoveType.OUT }?.let { kind ->
        var amt by remember(kind) { mutableStateOf<Long?>(null) }
        var why by remember(kind) { mutableStateOf("") }
        // Gasto con comprobante de gasto menor (E43): solo si la facturación electrónica está activa.
        val canE43 = kind == com.vitrinapos.data.CashMoveType.EXPENSE && app.settings.fiscalEnabled
        var e43 by remember(kind) { mutableStateOf(false) }
        // Cierre del año: lo que se paga es un equipo del negocio (no es gasto de una vez: se desgasta por años).
        val canAsset = kind == com.vitrinapos.data.CashMoveType.EXPENSE && app.can(com.vitrinapos.data.Permission.REPORTS)
        var isAsset by remember(kind) { mutableStateOf(false) }
        var assetKind by remember(kind) { mutableStateOf(com.vitrinapos.data.YearEnd.kinds.first()) }
        var cat by remember(kind) { mutableStateOf("") }
        var catTouched by remember(kind) { mutableStateOf(false) }
        val known by androidx.compose.runtime.produceState(emptyList<Pair<String, String>>(), kind) { value = app.repo.classifiedExpenses() }
        val cats = com.vitrinapos.data.Accounting.categories(app.settings)
        // Vitrina aprende: sugiere la categoría por lo que se escribe (si no se eligió a mano).
        if (!catTouched) com.vitrinapos.data.Accounting.suggest(why, known, cats)?.let { if (it != cat) cat = it }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { moveKind = null },
            title = { Text(when (kind) { com.vitrinapos.data.CashMoveType.IN -> "Entrada de efectivo"; com.vitrinapos.data.CashMoveType.EXPENSE -> "Gasto"; else -> "Retiro de efectivo" }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MoneyInput(amt, { amt = it }, "Monto")
                    TextInput(why, { why = it }, when (kind) {
                        com.vitrinapos.data.CashMoveType.IN -> "Motivo * (cambio, depósito del dueño…)"
                        com.vitrinapos.data.CashMoveType.EXPENSE -> "En qué se gastó *"
                        else -> "Motivo * (retiro del dueño, depósito al banco…)"
                    })
                    // El pago de la TSS o el IR-3 de la nómina no es otro gasto (la nómina ya lo es): va en Contabilidad.
                    if (kind == com.vitrinapos.data.CashMoveType.EXPENSE && Regex("\\b(tss|ir-?3|infotep|suir)\\b", RegexOption.IGNORE_CASE).containsMatchIn(why))
                        Text("¿Es el pago de la TSS o el IR-3 de la nómina? Anótalo en Contabilidad → TSS y DGII (puede salir de esta caja) para que no se cuente doble como gasto.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    if (kind == com.vitrinapos.data.CashMoveType.EXPENSE) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Parqueo", "Peaje", "Transporte", "Mensajería").forEach { c ->
                            com.vitrinapos.ui.components.FlatFilterChip(selected = why.startsWith(c), onClick = { why = if (why.isBlank() || why.startsWith(c)) c else "$c · $why" }, label = { Text(c) })
                        }
                    }
                    if (canAsset) androidx.compose.material3.Surface(
                        onClick = { isAsset = !isAsset }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("es-equipo"),
                        color = if (isAsset) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("¿Esto es un equipo del negocio?", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("Computadora, vitrina, aire… Se desgasta por años: va a Equipos del negocio, no a gastos", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            androidx.compose.material3.Switch(isAsset, { isAsset = it })
                        }
                    }
                    if (isAsset) com.vitrinapos.ui.components.DropdownField("Tipo de equipo", assetKind, com.vitrinapos.data.YearEnd.kinds, { it.label }, { k -> if (k != null) assetKind = k }, noneLabel = null)
                    if (kind == com.vitrinapos.data.CashMoveType.EXPENSE && !isAsset) {
                        Text("Categoría", fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                        CategoryChips(cats, cat) { cat = it; catTouched = true }
                    }
                    if (canE43 && !isAsset) androidx.compose.material3.Surface(
                        onClick = { e43 = !e43 }, shape = RoundedCornerShape(12.dp),
                        color = if (e43) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Comprobante de gasto menor (E43)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("Para gastos sin factura: así lo puedes deducir", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            androidx.compose.material3.Switch(e43, { e43 = it })
                        }
                    }
                }
            },
            confirmButton = {
                com.vitrinapos.ui.components.EnterTextButton(enabled = (amt ?: 0) > 0 && why.isNotBlank(), onClick = {
                    val a = amt ?: 0; val n = why; val withE43 = canE43 && e43; val c = if (kind == com.vitrinapos.data.CashMoveType.EXPENSE) cat else ""
                    moveKind = null
                    if (canAsset && isAsset) {
                        val k = assetKind.key
                        scope.launch {
                            runCatching { app.repo.saveAsset(null, n, k, Time.local(Time.now()).date, a, fromCash = true) }
                                .onSuccess { refresh++; app.toast("Equipo anotado en Equipos del negocio") }
                                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                        }
                        return@EnterTextButton
                    }
                    scope.launch {
                        runCatching { app.repo.cashMove(kind, a, n, withE43, c) }
                            .onSuccess { encf -> refresh++; app.toast(if (encf != null) "Gasto guardado con su comprobante $encf" else "Movimiento guardado") }
                            .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { moveKind = null }) { Text("Cancelar") } },
        )
    }
    fun doClose(authorizedBy: String) {
        val session = open ?: return
        val sm = summary ?: return
        val counted = amount ?: 0
        val who = app.repo.currentUser.value?.name ?: ""
        val billList = bills.entries.sortedByDescending { it.key }.map { it.key to it.value }
        scope.launch {
            runCatching { app.repo.closeCashSession(session, counted, notes, authorizedBy) }
                .onSuccess {
                    if (dropHeld) { app.deleteAllHeld("Al cerrar la caja"); dropHeld = false }
                    lastClose = com.vitrinapos.print.Ticket.forCashClose(s, session.openedAt, Time.now(), sm, counted, who, notes, billList, branch = app.repo.branchById(session.branchId))
                    amount = null; notes = ""; bills.clear(); app.toast("Caja cerrada")
                }
                .onFailure { app.toast(it.message ?: "No se pudo cerrar") }
        }
    }
    if (heldAsk) HeldCloseDialog(
        app,
        onCharge = { heldAsk = false; app.selectTab(Screen.Pos) },
        onDeleteAndClose = { heldAsk = false; dropHeld = true; closeResult = true },
        onDismiss = { heldAsk = false },
    )
    if (closeResult) {
        val counted = amount ?: 0
        val exp = expected ?: 0
        val diff = counted - exp
        val big = kotlin.math.abs(diff) > s.cashDiffLimit
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { closeResult = false; dropHeld = false },
            title = { Text(if (diff == 0L) "La caja cuadra" else if (diff > 0) "Sobran ${Money.format(diff, sym)}" else "Faltan ${Money.format(-diff, sym)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeyValue("Contaste", Money.format(counted, sym))
                    KeyValue("Debía haber", Money.format(exp, sym), strong = true)
                    if (big) Text("La diferencia pasa de ${Money.format(s.cashDiffLimit, sym)}: escribe el motivo" + (if (app.needsAdminAuth) " y la autoriza un administrador." else "."),
                        color = AppTheme.extra.danger, fontSize = 13.sp)
                    TextInput(notes, { notes = it }, if (big) "Motivo *" else "Nota (opcional)")
                }
            },
            confirmButton = {
                TextButton(enabled = !big || notes.isNotBlank(), onClick = {
                    closeResult = false
                    if (big && app.needsAdminAuth) needAuth = true else doClose(if (big) app.repo.currentUser.value?.name ?: "Administrador" else "")
                }) { Text("Cerrar caja") }
            },
            dismissButton = { TextButton(onClick = { closeResult = false; dropHeld = false }) { Text("Volver a contar") } },
        )
    }
    if (needAuth) com.vitrinapos.ui.components.AdminAuthDialog(
        "Diferencia en la caja", "Faltan o sobran más de ${Money.format(s.cashDiffLimit, sym)}.",
        com.vitrinapos.data.AuthAction.CASH_DIFF, "Cierre de caja",
        onAuthorized = { name -> needAuth = false; doClose(name) }, onDismiss = { needAuth = false; dropHeld = false },
    )
    lastClose?.let { t ->
        TicketPreviewDialog(
            "Caja cerrada", t, rememberTicketLogo(s), onDismiss = { lastClose = null },
            confirmButton = { TextButton(onClick = { app.print(t) { app.open(Screen.Settings) }; lastClose = null }) { Text("Imprimir corte") } },
            dismissButton = { TextButton(onClick = { lastClose = null }) { Text("Listo") } },
        )
    }
}

/** Logo del ticket ya en puntos para la vista previa (se prepara una vez por logo y papel). */
@Composable
fun rememberTicketLogo(s: com.vitrinapos.data.AppSettings): com.vitrinapos.print.MonoBitmap? {
    val app = LocalAppState.current
    return remember(s.logoPath, s.ticketLogo, s.paperWidthMm) { app.ticketLogo(s) }
}

/** Estado de un e-CF ante la DGII. */
@Composable
fun EcfStatusPill(status: String) {
    val ex = AppTheme.extra
    val (fg, bg) = when (status) {
        com.vitrinapos.data.EcfStatus.ACCEPTED -> ex.ok to ex.okSoft
        com.vitrinapos.data.EcfStatus.CONDITIONAL -> ex.warn to ex.warnSoft
        com.vitrinapos.data.EcfStatus.REJECTED, com.vitrinapos.data.EcfStatus.ERROR -> ex.danger to ex.dangerSoft
        com.vitrinapos.data.EcfStatus.SENT -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        else -> ex.warn to ex.warnSoft
    }
    com.vitrinapos.ui.components.Pill(com.vitrinapos.data.EcfStatus.label(status), fg, bg)
}

/** Capturas y pruebas: los billetes ya contados al abrir la caja (valor → cantidad). */
object CashCountPreview { var bills: Map<Long, Int> = emptyMap() }

/** Billetes y monedas de la República Dominicana (en centavos). */
private val cashDenoms = listOf(200000L, 100000L, 50000L, 20000L, 10000L, 5000L, 2500L, 1000L, 500L, 100L)

/** Azul de "Sobran" (en la caja: sobra dinero). */
@Composable
private fun overColors(): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> =
    if (AppTheme.extra.isDark) androidx.compose.ui.graphics.Color(0xFF8FB4F0) to androidx.compose.ui.graphics.Color(0xFF1C2A40)
    else androidx.compose.ui.graphics.Color(0xFF2F6FD6) to androidx.compose.ui.graphics.Color(0xFFE5EEFC)

/** Un cuadrito de color con su ícono (movimientos de la caja). */
@Composable
private fun CashTile(icon: androidx.compose.ui.graphics.vector.ImageVector, fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color, size: Int = 36) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = fg, modifier = Modifier.size((size * 0.55).dp))
    }
}

/**
 * Lo que debe haber: el efectivo inicial y "Debe haber" arriba, cada parte (ventas, abonos, gastos…), lo que no va a la
 * gaveta (tarjeta, transferencias) y los botones Entrada, Gasto y Retiro.
 */
@Composable
private fun CashSummaryCard(
    session: CashSession, summary: com.vitrinapos.data.Repository.CashSummary?, blind: Boolean, device: String, hasBanks: Boolean,
    onMove: (String) -> Unit, onDeposit: () -> Unit, onOwnerChanged: () -> Unit,
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                Text("Efectivo inicial", fontSize = 12.sp, color = ex.muted)
                com.vitrinapos.ui.components.FitText(Money.format(session.openingAmount, sym), 20.sp, Modifier.fillMaxWidth(), fontWeight = FontWeight.Black, minSize = 14.sp)
            }
            if (!blind) Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text("Debe haber", fontSize = 12.sp, color = ex.muted)
                com.vitrinapos.ui.components.FitText(summary?.expected?.let { Money.format(it, sym) } ?: "…", 22.sp, Modifier.fillMaxWidth().testTag("debe-haber"),
                    fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary, minSize = 14.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("Abierta ${Time.relativeDay(session.openedAt).lowercase()} a las ${Time.time(session.openedAt)}" + (if (device.isNotBlank()) " · $device" else "") +
            (if (blind) ". El monto esperado se ve después de contar." else ""), color = ex.muted, fontSize = 12.sp)
        summary?.let { sm ->
            // Cierre a ciegas: el dinero del dueño apartado se avisa igual (sin decir lo que debe haber).
            if (blind && sm.ownerPending > 0) { Spacer(Modifier.height(8.dp)); OwnerCashCard(sm.ownerPending, onOwnerChanged) }
            if (!blind) {
                val rows = buildList<Triple<String, String, Boolean>> {
                    add(Triple("Efectivo inicial", Money.format(sm.opening, sym), false))
                    add(Triple("Ventas en efectivo", Money.format(sm.cashSales, sym), false))
                    if (sm.collected > 0) add(Triple("Abonos a crédito en efectivo", Money.format(sm.collected, sym), false))
                    if (sm.ins > 0) add(Triple("Entradas de efectivo", Money.format(sm.ins, sym), false))
                    // Saldo a favor: el cambio que los clientes dejaron como saldo entró aquí; el que se les devolvió, salió.
                    if (sm.creditIn > 0) add(Triple("Saldo a favor recibido", Money.format(sm.creditIn, sym), false))
                    if (sm.outs > 0) add(Triple("Gastos y retiros", "−" + Money.format(sm.outs, sym), true))
                    if (sm.creditOut > 0) add(Triple("Saldo a favor devuelto", "−" + Money.format(sm.creditOut, sym), true))
                    if (sm.refunds > 0) add(Triple("Devoluciones", "−" + Money.format(sm.refunds, sym), true))
                    if (sm.deposits > 0) add(Triple("Depositado al banco", "−" + Money.format(sm.deposits, sym), true))
                }
                rows.forEachIndexed { i, (label, value, minus) ->
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), fontSize = 15.sp)
                        Text(value, fontSize = 15.sp, color = if (minus) ex.danger else MaterialTheme.colorScheme.onSurface)
                    }
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.onSurface))
                // Deudas personales cobradas en la caja: dinero del dueño apartado (no es del negocio, pero está en la gaveta).
                if (sm.ownerPending > 0 || sm.ownerOut > 0) {
                    Spacer(Modifier.height(6.dp))
                    KeyValue("Efectivo del negocio", Money.format(sm.expected - sm.ownerPending, sym))
                    if (sm.ownerOut > 0) Text("Dinero del dueño ya sacado: ${Money.format(sm.ownerOut, sym)}", fontSize = 12.sp, color = ex.muted)
                    Spacer(Modifier.height(8.dp))
                    OwnerCashCard(sm.ownerPending, onOwnerChanged)
                    Spacer(Modifier.height(4.dp))
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (sm.ownerPending > 0) "Debe haber en la gaveta" else "Debe haber en efectivo", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                    Text(Money.format(sm.expected, sym), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                }
                // Lo que se cobró sin efectivo: no está en la gaveta (así nadie lo busca al contar).
                val notHere = listOfNotNull(
                    sm.cardSales.takeIf { it > 0 }?.let { "tarjeta ${Money.format(it, sym)}" },
                    sm.transferSales.takeIf { it > 0 }?.let { "transferencias ${Money.format(it, sym)}" },
                    sm.creditSales.takeIf { it > 0 }?.let { "a crédito ${Money.format(it, sym)}" },
                )
                if (notHere.isNotEmpty()) Text("No van a la gaveta: " + notHere.joinToString(" · "), fontSize = 12.sp, color = ex.muted)
                // Taller: abonos registrados con "Ya está en la caja" (ya estaban en el efectivo inicial).
                if (sm.inDrawer > 0) Text("Abonos del taller que ya estaban en la caja: ${Money.format(sm.inDrawer, sym)}. No se suman: ya los contaste al abrir.",
                    fontSize = 12.sp, color = ex.muted)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                Triple(com.vitrinapos.data.CashMoveType.IN, "Entrada", Icons.Rounded.Add),
                Triple(com.vitrinapos.data.CashMoveType.EXPENSE, "Gasto", Icons.Rounded.Remove),
                Triple(com.vitrinapos.data.CashMoveType.OUT, "Retiro", Icons.Rounded.ArrowUpward),
            ).forEach { (kind, label, icon) ->
                OutlinedButton(onClick = { onMove(kind) }, modifier = Modifier.weight(1f).heightIn(min = 46.dp), shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                }
            }
        }
        // Caja y bancos: el efectivo que se lleva al banco sale de la caja con su boleta.
        if (hasBanks) OutlinedButton(onClick = onDeposit, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(12.dp)) {
            Text("Depositar efectivo en el banco")
        }
    }
}

/** "Movimientos de hoy": entradas, gastos, retiros y los conteos de prueba (estos solo informan). */
@Composable
private fun CashMovesCard(sm: com.vitrinapos.data.Repository.CashSummary, sym: String, blind: Boolean, todayOnly: Boolean) {
    val ex = AppTheme.extra
    val (blue, blueSoft) = overColors()
    // Los movimientos y los conteos, por hora.
    val items: List<Pair<Long, Any>> = (sm.moves.map { it.createdAt to (it as Any) } + sm.counts.map { it.createdAt to (it as Any) }).sortedBy { it.first }
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Text(if (todayOnly) "Movimientos de hoy" else "Movimientos del turno", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        if (items.isEmpty()) Text("Todavía no hay entradas, gastos ni retiros.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
        items.forEachIndexed { i, (_, it) ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                when (it) {
                    is com.vitrinapos.db.CashMove -> {
                        val sign = com.vitrinapos.data.CashMoveType.sign(it.type)
                        val icon = when (it.type) {
                            com.vitrinapos.data.CashMoveType.IN -> Icons.Rounded.Add
                            com.vitrinapos.data.CashMoveType.EXPENSE -> Icons.AutoMirrored.Rounded.ReceiptLong
                            com.vitrinapos.data.CashMoveType.DEPOSIT -> Icons.Rounded.AccountBalance
                            else -> Icons.Rounded.ArrowUpward
                        }
                        CashTile(icon, if (sign > 0) ex.ok else ex.danger, if (sign > 0) ex.okSoft else ex.dangerSoft)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            // Saldo a favor: la nota ya lo dice ("Saldo a favor de María Gómez · venta #12").
                            Text(if (com.vitrinapos.data.ClientCredits.isCashMove(it.ref)) it.note else "${com.vitrinapos.data.CashMoveType.label(it.type)} · ${it.note}",
                                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(Time.time(it.createdAt) + (if (it.userName.isNotBlank()) " · ${it.userName}" else ""), fontSize = 12.sp, color = ex.muted)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text((if (sign > 0) "+" else "−") + Money.format(it.amount, sym), fontWeight = FontWeight.Bold, color = if (sign > 0) ex.ok else ex.danger)
                    }
                    is com.vitrinapos.db.CashCount -> {
                        val d = it.counted - it.expected
                        CashTile(Icons.Rounded.Calculate, blue, blueSoft)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Conteo de prueba", fontWeight = FontWeight.Bold)
                            // Quién contó queda en la actividad; aquí, la hora y cómo iba.
                            Text(listOf(Time.time(it.createdAt), "contó ${Money.format(it.counted, sym)}", if (blind) "" else com.vitrinapos.data.CashCounts.status(it.counted, it.expected, sym))
                                .filter { t -> t.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = ex.muted)
                            if (it.note.isNotBlank()) Text(it.note, fontSize = 12.sp, color = ex.muted, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, maxLines = 2)
                        }
                        Spacer(Modifier.width(8.dp))
                        if (!blind) when {
                            d == 0L -> Pill("✓ Cuadraba", ex.ok, ex.okSoft)
                            d < 0 -> Pill("Faltaban ${Money.format(-d, sym)}", ex.danger, ex.dangerSoft)
                            else -> Pill("Sobraban ${Money.format(d, sym)}", blue, blueSoft)
                        } else Pill("Anotado", ex.muted, MaterialTheme.colorScheme.surfaceContainer)
                    }
                }
            }
        }
    }
}

/**
 * "Contar el dinero": cada billete y moneda con su subtotal, lo contado al momento (faltan, sobran o cuadra), "Volver a
 * contar" (todo en 0, con Deshacer), la nota, "Anotar conteo (sin cerrar)" y "Cerrar caja".
 */
@Composable
private fun CashCountPanel(
    bills: MutableMap<Long, Int>, sym: String, amount: Long?, manual: Boolean, expected: Long?, wide: Boolean, hasBanks: Boolean, notes: String, blind: Boolean,
    onBills: () -> Unit, onManual: () -> Unit, onAmount: (Long?) -> Unit, onNotes: (String) -> Unit, onReset: () -> Unit, onDeposit: () -> Unit,
    onNote: () -> Unit, onClose: () -> Unit,
) {
    val ex = AppTheme.extra
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                com.vitrinapos.ui.components.FitText("Contar el dinero", 17.sp, Modifier.fillMaxWidth(), fontWeight = FontWeight.ExtraBold, minSize = 14.sp)
                Text("Cuenta los billetes y monedas; el total sale solo.", fontSize = 12.5.sp, color = ex.muted, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(10.dp))
            Surface(
                onClick = onReset, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, ex.line), modifier = Modifier.testTag("volver-a-contar"),
            ) {
                Row(Modifier.padding(horizontal = if (wide) 14.dp else 11.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Replay, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Volver a contar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = if (wide) 14.sp else 13.5.sp, maxLines = 1)
                }
            }
        }
        if (hasBanks) TextButton(onClick = onDeposit, contentPadding = PaddingValues(0.dp)) {
            Text("¿Llevas efectivo al banco? Deposítalo antes de cerrar")
        }
        Spacer(Modifier.height(10.dp))
        CashCounter(bills, sym, if (wide) 2 else 1, onBills)
        Spacer(Modifier.height(12.dp))
        CountResult(amount, expected, sym, blind)
        // Quien no cuenta por billete escribe el total.
        if (manual || (amount != null && bills.isEmpty())) {
            Spacer(Modifier.height(8.dp))
            MoneyInput(amount, onAmount, "Efectivo contado")
        } else TextButton(onClick = onManual, modifier = Modifier.align(Alignment.End).heightIn(min = 36.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
            Text("¿Ya lo contaste? Escribe el total", fontSize = 12.5.sp)
        }
        Spacer(Modifier.height(6.dp))
        TextInput(notes, onNotes, "Nota (opcional)", placeholder = "Ej.: faltó un cambio de ${sym}50")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onNote, enabled = amount != null, modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("anotar-conteo"),
                shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Icon(Icons.Rounded.Calculate, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text("Anotar conteo (sin cerrar)", fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            Button(onClick = onClose, enabled = amount != null, modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("cerrar-caja"), shape = RoundedCornerShape(14.dp)) {
                Text(if (blind) "Ver resultado y cerrar" else "Cerrar caja", fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("\"Anotar conteo\" guarda cómo ibas a esa hora; la caja sigue abierta.", fontSize = 12.sp, color = ex.muted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

/** Lo contado al momento: "Contado RD$0.00" sin contar; luego "Faltan", "Sobran" o "✓ Cuadra" (a ciegas, solo lo contado). */
@Composable
private fun CountResult(amount: Long?, expected: Long?, sym: String, blind: Boolean) {
    val ex = AppTheme.extra
    val (blue, blueSoft) = overColors()
    val counted = amount ?: 0
    val diff = expected?.let { counted - it }
    val (fg, bg) = when {
        amount == null || diff == null -> MaterialTheme.colorScheme.onSurface to MaterialTheme.colorScheme.surfaceContainer
        diff == 0L -> ex.ok to ex.okSoft
        diff < 0 -> ex.danger to ex.dangerSoft
        else -> blue to blueSoft
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bg).padding(horizontal = 16.dp, vertical = 12.dp).testTag("resultado-conteo"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when { amount == null || diff == null -> Icons.Rounded.Calculate; diff == 0L -> Icons.Rounded.CheckCircle; else -> Icons.Rounded.Warning },
            null, tint = if (amount == null || diff == null) MaterialTheme.colorScheme.primary else fg, modifier = Modifier.size(30.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (amount == null || diff == null) {
                Text("Contado", fontSize = 13.sp, color = ex.muted)
                Text(Money.format(counted, sym), fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 1)
            } else {
                Text("Contado ${Money.format(counted, sym)} de ${Money.format(expected, sym)}", fontSize = 13.sp, color = fg)
                Text(when { diff == 0L -> "✓ Cuadra"; diff < 0 -> "Faltan ${Money.format(-diff, sym)}"; else -> "Sobran ${Money.format(diff, sym)}" },
                    fontSize = 24.sp, fontWeight = FontWeight.Black, color = fg, maxLines = 1)
            }
        }
        if (amount == null) Text("Cuenta los billetes\ny monedas", fontSize = 12.5.sp, color = ex.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        else if (blind) Text("Lo que debía haber\nse ve al cerrar", fontSize = 12.5.sp, color = ex.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

/**
 * Conteo por denominación: cantidad de cada billete o moneda y su subtotal ("= 1,000"), en 2 columnas si [columns] es 2 y
 * caben (en la computadora), si no en una.
 */
@Composable
private fun CashCounter(bills: MutableMap<Long, Int>, sym: String, columns: Int, onChange: () -> Unit) {
    val ex = AppTheme.extra
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (columns > 1 && maxWidth >= 480.dp) columns else 1
        // Angosto (dos columnas en una computadora pequeña): botones y subtotal un poco más chicos.
        val compact = (maxWidth - 10.dp * (cols - 1)) / cols < 300.dp
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cashDenoms.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { v ->
                        val n = bills[v] ?: 0
                        fun set(q: Int) { val c = q.coerceAtLeast(0); if (c == 0) bills.remove(v) else bills[v] = c; onChange() }
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(if (n > 0) ex.okSoft.copy(alpha = if (ex.isDark) 0.7f else 0.75f) else MaterialTheme.colorScheme.surfaceContainer)
                                .padding(start = if (compact) 10.dp else 12.dp, end = if (compact) 10.dp else 12.dp, top = 6.dp, bottom = 6.dp).testTag("billete-$v"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(Money.format(v, sym).removeSuffix(".00"), fontSize = if (compact) 14.sp else 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
                                Text(if (v >= 5000) "billete" else "moneda", fontSize = 11.sp, color = ex.muted, maxLines = 1)
                            }
                            StepButton(Icons.Rounded.Remove, "Menos", if (compact) 36 else 40) { set(n - 1) }
                            Text("$n", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.widthIn(min = if (compact) 28.dp else 34.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            StepButton(Icons.Rounded.Add, "Más", if (compact) 36 else 40) { set(n + 1) }
                            Text(if (n > 0) "= " + Money.plain(v * n).removeSuffix(".00") else "—", fontSize = if (compact) 13.sp else 14.sp,
                                fontWeight = if (n > 0) FontWeight.ExtraBold else FontWeight.Normal,
                                color = if (n > 0) MaterialTheme.colorScheme.onSurface else ex.muted, maxLines = 1, softWrap = false,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.widthIn(min = if (compact) 58.dp else 72.dp))
                        }
                    }
                    if (row.size < cols) repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Botón − / + del conteo: cuadrito blanco con borde (cómodo con el dedo). */
@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, size: Int = 40, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.size(size.dp)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) }
    }
}


/**
 * Cómo se cobró la venta (Caja y bancos): cada forma con su monto, a qué banco llegó cada transferencia y si ya se
 * confirmó. Una transferencia que no llegó se ve en rojo.
 */
@Composable
private fun SalePaysCard(sale: Sale, pays: List<com.vitrinapos.db.SalePay>) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val show = pays.size > 1 || pays.any { it.status != com.vitrinapos.data.Banks.OK }
    if (!show) return
    val accounts by app.repo.bankAccounts.collectAsState()
    val lost = pays.filter { it.status == com.vitrinapos.data.Banks.MISSING }
    com.vitrinapos.ui.components.AppCard(color = if (lost.isNotEmpty()) ex.dangerSoft else MaterialTheme.colorScheme.surface) {
        if (lost.isNotEmpty()) {
            Text("La transferencia no llegó", fontWeight = FontWeight.Bold, color = ex.danger)
            Text(
                if (sale.clientId != null) "${Money.format(lost.sumOf { it.amount }, sym)} pasaron a lo que debe ${sale.clientName}. Se cobra en Por cobrar."
                else "${Money.format(lost.sumOf { it.amount }, sym)} sin cobrar. Resuélvela a mano en Caja y bancos.",
                fontSize = 13.sp, color = ex.danger,
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(if (pays.size > 1) "Pago combinado" else "Forma de pago", fontWeight = FontWeight.Bold)
        pays.forEach { p ->
            val acc = p.accountId?.let { id -> accounts.firstOrNull { it.id == id } }
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.method, fontWeight = FontWeight.SemiBold)
                    val detail = listOfNotNull(
                        acc?.let { com.vitrinapos.data.Banks.short(it) },
                        p.ref.takeIf { it.isNotBlank() }?.let { "Ref. $it" },
                        if (p.method == PaymentMethods.CASH && p.received > p.amount) "Recibido ${Money.format(p.received, sym)} · vuelto ${Money.format(p.received - p.amount, sym)}" else null,
                        p.checkedBy.takeIf { it.isNotBlank() && p.status == com.vitrinapos.data.Banks.CONFIRMED }?.let { "Confirmada por $it" },
                    ).joinToString(" · ")
                    if (detail.isNotBlank()) Text(detail, fontSize = 12.sp, color = ex.muted)
                }
                when (p.status) {
                    com.vitrinapos.data.Banks.PENDING -> com.vitrinapos.ui.components.Pill("Por confirmar", ex.warn, ex.warnSoft)
                    com.vitrinapos.data.Banks.MISSING -> com.vitrinapos.ui.components.Pill("No llegó", ex.danger, MaterialTheme.colorScheme.surface)
                    com.vitrinapos.data.Banks.CONFIRMED -> com.vitrinapos.ui.components.Pill("Confirmada", ex.ok, ex.okSoft)
                    com.vitrinapos.data.Banks.RESOLVED -> com.vitrinapos.ui.components.Pill("Resuelta", ex.muted, MaterialTheme.colorScheme.surfaceContainer)
                }
                Spacer(Modifier.width(8.dp))
                Text(Money.format(p.amount, sym), fontWeight = FontWeight.Bold, color = if (p.status == com.vitrinapos.data.Banks.MISSING) ex.danger else androidx.compose.ui.graphics.Color.Unspecified)
            }
        }
    }
}
