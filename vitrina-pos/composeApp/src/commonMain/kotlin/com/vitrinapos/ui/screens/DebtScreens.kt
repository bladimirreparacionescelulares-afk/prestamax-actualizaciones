@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import com.vitrinapos.data.isInitial

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CreditStatus
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.fiadoRows
import com.vitrinapos.data.Money
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RepairDeposits
import com.vitrinapos.data.Time
import com.vitrinapos.data.debtPayment
import com.vitrinapos.data.debtRow
import com.vitrinapos.data.debtRows
import com.vitrinapos.data.debtRowsOfClient
import com.vitrinapos.data.debtDueSoon
import com.vitrinapos.data.debtSummary
import com.vitrinapos.data.ownerCashPending
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Client
import com.vitrinapos.db.Sale
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.DatePickerField
import com.vitrinapos.ui.components.SheetButtons
import com.vitrinapos.ui.typingField
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SelectField
import com.vitrinapos.ui.components.SheetTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Deudas sin venta (69): Por cobrar, agregar deuda, su ficha, abonos y la caja =================

/** Para las capturas de pantalla: abrir una ventana o llenar el formulario como en la maqueta. */
object DebtPreview {
    var addOpen = false
    var addChoice: String? = null
    var tab: Int? = null
    var payOpen = false
    var payMethod: String? = null
    var form: Form? = null

    class Form(
        val amount: Long, val since: String, val reason: String = Debts.reasons.first(), val rate: Double = 0.0, val mode: String = Debts.MONTH,
        val plan: String = Debts.FREE, val count: Int = 1, val freq: String = Debts.MONTHLY, val first: String = "", val guarantee: String = "", val note: String = "",
        val source: String = Debts.FROM_CASH, val bankId: Long? = null,
        /** Lo escrito en "Otro" y el paso del celular (1: quién, cuánto y por qué; 2: cómo te va a pagar). */
        val other: String = "", val step: Int = 1,
    )

    fun reset() { addOpen = false; addChoice = null; tab = null; payOpen = false; payMethod = null; form = null }
}

/** Morado de lo personal (solo el dueño) y azul del préstamo del negocio. */
@Composable internal fun personalInk() = if (AppTheme.extra.isDark) Color(0xFFB9B0FF) else Color(0xFF4B3FA6)
@Composable internal fun personalSoft() = if (AppTheme.extra.isDark) Color(0xFF2A2742) else Color(0xFFF1F0FB)
@Composable private fun blueInk() = if (AppTheme.extra.isDark) Color(0xFF8DB4F5) else Color(0xFF2563C9)
@Composable private fun blueSoft() = if (AppTheme.extra.isDark) Color(0xFF1E2A3D) else Color(0xFFE6EEFB)

/** La etiqueta: "Del negocio" (verde) o "Personal · solo tú" (morado). */
@Composable
fun DebtTag(personal: Boolean, modifier: Modifier = Modifier) {
    if (personal) Pill("Personal · solo tú", personalInk(), personalSoft(), modifier)
    else Pill("Del negocio", MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft, modifier)
}

@Composable
private fun LockNote() = Text(
    "🔒 Solo la ven los dueños. No entra en la caja, en Ventas, en los reportes, en el cierre del año ni en el paquete del contador.",
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(personalSoft()).padding(horizontal = 12.dp, vertical = 9.dp).testTag("nota-personal"),
    color = personalInk(), fontSize = 12.5.sp, lineHeight = 17.sp,
)

@Composable
private fun ColorNote(text: String, fg: Color, bg: Color, tag: String? = null) = Text(
    text, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 12.dp, vertical = 9.dp).let { m -> tag?.let { m.testTag(it) } ?: m },
    color = fg, fontSize = 12.5.sp, lineHeight = 17.sp,
)

@Composable
private fun Line(label: String, value: String, bold: Boolean = false, color: Color = Color.Unspecified, last: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Text(value, fontSize = 14.sp, fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.SemiBold, color = color)
    }
    if (!last) Divider()
}

private fun dmy(d: LocalDate) = RepairDeposits.dmy(d)

/** Lo que sale en el formulario de cada motivo: el dibujito y el texto. */
private fun reasonChip(r: String) = Debts.reasonIcon(r) + " " + r

/** Las iniciales y sus colores para una persona de la lista (rojo si va atrasada, azul el préstamo, morado lo personal). */
@Composable
private fun DebtAvatar(name: String, fg: Color, bg: Color, size: androidx.compose.ui.unit.Dp = 42.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(13.dp)).background(bg), contentAlignment = Alignment.Center) {
        Text(com.vitrinapos.ui.components.initials(name), color = fg, fontWeight = FontWeight.Black, fontSize = (size.value * 0.36f).sp)
    }
}

/** Una pastilla redonda (la del motivo: "Fiado de antes", "Préstamo", "Le arreglé la pantalla…"). */
@Composable
private fun RoundPill(text: String, fg: Color, bg: Color, modifier: Modifier = Modifier) = Text(
    text, modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 9.dp, vertical = 3.dp),
    color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
)

/** Los colores del motivo: ámbar lo de antes, azul el préstamo, morado lo personal, verde la venta a crédito. */
@Composable
private fun reasonColors(kind: String?): Pair<Color, Color> = when (kind) {
    Debts.OLD -> AppTheme.extra.warn to AppTheme.extra.warnSoft
    Debts.LOAN -> blueInk() to blueSoft()
    Debts.PERSONAL -> personalInk() to personalSoft()
    else -> MaterialTheme.colorScheme.primary to AppTheme.extra.okSoft
}

/** Un botón chiquito redondo de la tarjeta ("💵 Abono", "💬 Recordar"). */
@Composable
private fun CardChip(text: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(99.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.heightIn(min = 36.dp).testTag(tag)) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
            Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
        }
    }
}

/** El control de opciones del diseño nuevo (fondo gris y la elegida en blanco): "No / Sí", "Cuando pueda / En cuotas / En una fecha". */
@Composable
private fun SegPills(options: List<Pair<String, String>>, selected: String, tagPrefix: String, tags: List<String>? = null, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { i, (k, l) ->
            val on = selected == k
            Surface(onClick = { onSelect(k) }, shape = RoundedCornerShape(11.dp), color = if (on) MaterialTheme.colorScheme.surface else Color.Transparent,
                shadowElevation = if (on) 2.dp else 0.dp, modifier = Modifier.weight(1f).heightIn(min = 42.dp).testTag(tags?.getOrNull(i) ?: "$tagPrefix-$k")) {
                Box(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(l, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, lineHeight = 16.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        color = if (on) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
                }
            }
        }
    }
}

// ================= Por cobrar =================

private class ReceivablesData(val sales: List<Sale>, val debts: List<Debts.Row>, val credits: List<com.vitrinapos.db.CreditPayment>, val clients: Map<Long, Client>,
    /** Fiados de equipos (88): los activos (su venta a crédito sale como el fiado, no como una venta suelta). */
    val fiados: List<com.vitrinapos.data.Fiados.Row> = emptyList())

/** Una tarjeta de la lista: una deuda sin venta, o las ventas a crédito de un cliente. */
private class OweItem(
    val name: String, val kind: String?, val pill: String, val balance: Long, val total: Long, val lateDays: Long,
    /** La próxima fecha que le toca (para "Esta semana"). */
    val due: LocalDate?, val dueAmount: Long, val free: Boolean, val row: Debts.Row? = null, val clientId: Long? = null, val phone: String = "", val sales: Int = 0,
    val fiado: com.vitrinapos.data.Fiados.Row? = null,
)

private enum class OweFilter(val label: String) { ALL("Todas"), LATE("Vencidas"), WEEK("Esta semana"), OK("Al día") }

/** Por cobrar: arriba cuánto te deben (con lo vencido y lo cobrado), las pestañas del negocio y personales, y cada deuda en su tarjeta. */
@Composable
fun ReceivablesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val recent by app.repo.recentSales.collectAsState()
    val payments by app.repo.recentCreditPayments.collectAsState()
    val version by app.repo.debtsVersion.collectAsState()
    val allClients by app.repo.clients.collectAsState()
    val canPersonal = app.can(Permission.PERSONAL_DEBTS)
    val canBusiness = app.can(Permission.SELL_CREDIT)
    val data by produceState<ReceivablesData?>(null, recent, payments, version, canPersonal, allClients) {
        value = ReceivablesData(app.repo.receivables(), app.repo.debtRows(if (canPersonal) null else false),
            app.repo.creditPaymentsBetween(Time.startOfMonth(), Long.MAX_VALUE), allClients.associateBy { it.id },
            app.repo.fiadoRows().filter { it.active && it.f.saleId != null })
    }
    val loaded = data
    var tab by rememberSaveable { mutableIntStateOf(DebtPreview.tab ?: 0) }
    var filter by rememberSaveable { mutableStateOf(OweFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf(DebtPreview.addOpen) }
    var paying by remember { mutableStateOf<Debts.Row?>(null) }
    var creditPay by remember { mutableStateOf<OweItem?>(null) }
    var fiadoPay by remember { mutableStateOf<Long?>(null) }
    var showCollected by remember { mutableStateOf(false) }
    if (showCollected) data?.let { d -> CollectedSheet(d, tab == 1, sym) { showCollected = false } }
    fiadoPay?.let { id -> FiadoCollectSheet(id) { fiadoPay = null } }
    if (adding) AddDebtSheet(onDismiss = { adding = false; DebtPreview.addOpen = false }) { kind -> adding = false; DebtPreview.addOpen = false; app.open(Screen.DebtForm(kind)) }
    paying?.let { r -> DebtPayDialog(r) { paying = null } }
    creditPay?.let { it -> CreditPaymentDialog(it.clientId, it.name, null, it.balance) { n -> creditPay = null; if (n != null) app.open(Screen.CreditReceipt(n)) } }
    val today = Time.local(Time.now()).date
    val canAdd = canBusiness || canPersonal
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Cuentas por cobrar", subtitle = "Lo que te deben", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (wide && canAdd) Button(onClick = { adding = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp).testTag("agregar-deuda"),
                    contentPadding = PaddingValues(horizontal = 20.dp)) { Text("+ Agregar deuda", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp) }
            }
            val d = loaded ?: return@Column
            if (!canPersonal) tab = 0
            val fiadoSales = d.fiados.mapNotNull { it.f.saleId }.toSet()
            val fiadoItems = d.fiados.filter { it.owed > 0 }.map { r ->
                OweItem(r.f.clientName, null, "📱 Fiado ${r.code}", r.owed, r.planTotal + r.feesDue, r.lateDays.toLong(), r.next?.c?.due, r.next?.left ?: 0, false,
                    clientId = r.f.clientId, phone = r.f.clientPhone, fiado = r)
            }
            val salesItems = d.sales.filter { it.id !in fiadoSales }.groupBy { it.clientId to it.clientName }.map { (k, list) ->
                val late = list.maxOf { overdueDays(it) }
                val nextSale = list.filter { it.dueAt != null }.minByOrNull { it.dueAt!! }
                OweItem(k.second, null, if (list.size == 1) "Venta a crédito" else "${list.size} ventas a crédito", list.sumOf { it.balance }, list.sumOf { it.total }, late,
                    nextSale?.dueAt?.let { Time.local(it).date }, nextSale?.balance ?: 0, nextSale == null, clientId = k.first,
                    phone = k.first?.let { d.clients[it]?.phone }.orEmpty(), sales = list.size)
            }
            fun item(r: Debts.Row) = OweItem(r.d.clientName, r.d.kind, Debts.reasonLabel(r.d.kind, r.d.reason), r.d.balance, r.d.total, r.lateDays,
                r.next?.c?.due, r.next?.left ?: 0, r.d.plan == Debts.FREE, row = r)
            val biz = salesItems + fiadoItems + d.debts.filter { !it.personal && it.open }.map(::item)
            val mine = d.debts.filter { it.personal && it.open }.map(::item)
            val items = if (tab == 1) mine else biz
            val weekEnd = today.plus(kotlinx.datetime.DatePeriod(days = 7))
            fun pass(i: OweItem, f: OweFilter) = when (f) {
                OweFilter.ALL -> true
                OweFilter.LATE -> i.lateDays > 0
                OweFilter.WEEK -> i.lateDays == 0L && i.due != null && i.due <= weekEnd
                OweFilter.OK -> i.lateDays == 0L
            }
            val q = query.trim().lowercase()
            val shown = items.filter { pass(it, filter) && (q.isEmpty() || it.name.lowercase().contains(q)) }
                .sortedWith(compareByDescending<OweItem> { it.lateDays }.thenBy { it.due ?: LocalDate(9999, 1, 1) }.thenByDescending { it.balance })
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = if (wide) 16.dp else 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OweHero(d, tab == 1, sym, wide) { showCollected = true }
                    val tabs: @Composable (Modifier) -> Unit = { m ->
                        if (canPersonal) Box(m) {
                            SegPills(listOf("0" to "🏪 Del negocio · ${biz.size}", "1" to "🔒 Personales · ${mine.size}"), tab.toString(), "tab",
                                listOf("tab-negocio", "tab-personales")) { tab = it.toInt(); filter = OweFilter.ALL }
                        }
                    }
                    val chips: @Composable (Modifier) -> Unit = { m ->
                        Row(m.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OweFilter.entries.forEach { f ->
                                val n = items.count { pass(it, f) }
                                val label = when (f) { OweFilter.LATE -> "🔴 ${f.label} · $n"; else -> f.label }
                                val on = filter == f
                                Surface(onClick = { filter = f }, shape = RoundedCornerShape(99.dp), color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line), modifier = Modifier.testTag("filtro-${f.name.lowercase()}")) {
                                    Text(label, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, maxLines = 1,
                                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                    if (wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        tabs(Modifier.width(500.dp)); Spacer(Modifier.weight(1f)); chips(Modifier)
                        com.vitrinapos.ui.components.SearchBox(query, { query = it }, "Buscar cliente", Modifier.width(300.dp))
                    } else { tabs(Modifier.fillMaxWidth()); chips(Modifier.fillMaxWidth()) }
                    if (shown.isEmpty()) OweEmpty(tab == 1, filter, items.isEmpty(), canAdd) { adding = true }
                    else {
                        val cols = if (wide) 2 else 1
                        shown.chunked(cols).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                pair.forEach { i -> OweCard(i, sym, today, wide, Modifier.weight(1f), onPay = {
                                    if (i.fiado != null) fiadoPay = i.fiado.f.id else if (i.row != null) paying = i.row else creditPay = i
                                }) }
                                if (pair.size < cols) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (tab == 1) LockNote()
                    else ColorNote("Entra en el balance del negocio. Lo que te pagan entra a la caja o al banco como abono: no es una venta, no lleva ITBIS ni comprobante." +
                        if (canPersonal) " Lo que te deben a ti de tu dinero va en Personales." else "", MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft)
                }
                if (!wide && canAdd) Button(onClick = { adding = true }, shape = RoundedCornerShape(16.dp), elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 18.dp).height(54.dp).testTag("agregar-deuda"),
                    contentPadding = PaddingValues(horizontal = 20.dp)) { Text("+ Agregar deuda", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp) }
            }
        }
    }
}

/** Arriba: cuánto te deben en grande (verde lo del negocio, morado lo personal) con lo vencido, lo cobrado este mes y los intereses. */
@Composable
private fun OweHero(d: ReceivablesData, personal: Boolean, sym: String, wide: Boolean, onCollected: () -> Unit = {}) {
    val owed: Long; val late: Long; val collected: Long; val interest: Long
    if (personal) {
        val s = debtSummary(d.debts.filter { it.personal })
        owed = s.owed; late = s.lateAmount; collected = s.collectedMonth; interest = s.interestYear
    } else {
        val ds = debtSummary(d.debts.filter { !it.personal })
        owed = d.sales.sumOf { it.balance } + ds.owed
        // Fiados de equipos: su venta vence con la última cuota; lo vencido es lo de sus cuotas atrasadas.
        val fiadoSales = d.fiados.mapNotNull { it.f.saleId }.toSet()
        late = d.sales.filter { it.id !in fiadoSales && overdueDays(it) > 0 }.sumOf { it.balance } + ds.lateAmount + d.fiados.filter { it.lateDays > 0 }.sumOf { it.owed }
        collected = d.credits.filter { it.status == CreditStatus.OK && !it.isInitial() }.sumOf { it.amount } + ds.collectedMonth
        interest = ds.interestYear
    }
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(
        if (personal) listOf(Color(0xFF4B3FA6), Color(0xFF6E5BD6)) else listOf(Color(0xFF0E7C6B), Color(0xFF14A08A)))
    val title = if (personal) "Te deben a ti (tu dinero)" else "Te deben en total (del negocio)"
    val stats = listOf(Triple("Vencido", late, true), Triple(if (wide) "Cobrado este mes" else "Cobrado (mes)", collected, false), Triple(if (wide) "Intereses del año" else "Intereses (año)", interest, false))
    val tag = if (personal) "resumen-personales" else "resumen-negocio"
    if (wide) Row(Modifier.fillMaxWidth().height(116.dp).testTag(tag), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1.2f).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(brush).padding(horizontal = 22.dp, vertical = 18.dp)) {
            Text(title, color = Color.White.copy(alpha = 0.92f), fontWeight = FontWeight.Bold, fontSize = 14.sp)
            com.vitrinapos.ui.components.FitText(Money.whole(owed, sym), 40.sp, fontWeight = FontWeight.Black, color = Color.White, minSize = 24.sp)
        }
        stats.forEach { (l, v, red) ->
            val isCollected = l.startsWith("Cobrado")
            AppCard(Modifier.weight(1f).fillMaxHeight().then(if (isCollected) Modifier.testTag("cobrado-mes-tarjeta") else Modifier),
                onClick = if (isCollected) onCollected else null, padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l, fontSize = 13.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (isCollected) Text("Ver ›", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
                com.vitrinapos.ui.components.FitText(Money.whole(v, sym), 26.sp, fontWeight = FontWeight.Black, minSize = 16.sp,
                    color = when { red && v > 0 -> AppTheme.extra.danger; l.startsWith("Cobrado") && v > 0 -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurface })
            }
        }
    } else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(brush).padding(16.dp).testTag(tag)) {
        Text(title, color = Color.White.copy(alpha = 0.92f), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        com.vitrinapos.ui.components.FitText(Money.whole(owed, sym), 32.sp, fontWeight = FontWeight.Black, color = Color.White, minSize = 20.sp)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            stats.forEach { (l, v, red) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.13f))
                    .then(if (l.startsWith("Cobrado")) Modifier.clickable(onClick = onCollected).testTag("cobrado-mes-tarjeta") else Modifier).padding(horizontal = 8.dp, vertical = 7.dp)) {
                    Text(l, fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f), maxLines = 1)
                    com.vitrinapos.ui.components.FitText(Money.whole(v, sym), 15.sp, fontWeight = FontWeight.Black, minSize = 11.sp,
                        color = if (red && v > 0) Color(0xFFFFD2CD) else Color.White)
                }
            }
        }
    }
}

/** Una deuda en su tarjeta: quién, por qué, cuánto debe de cuánto, la barra de lo pagado, cómo va y los botones de abono y recordar. */
@Composable
private fun OweCard(i: OweItem, sym: String, today: LocalDate, wide: Boolean, modifier: Modifier, onPay: () -> Unit) {
    val app = LocalAppState.current
    val r = i.row
    val personal = i.kind == Debts.PERSONAL
    val (pfg, pbg) = reasonColors(i.kind)
    val (afg, abg) = when {
        i.lateDays > 0 -> AppTheme.extra.danger to AppTheme.extra.dangerSoft
        i.kind == Debts.LOAN -> blueInk() to blueSoft()
        personal -> personalInk() to personalSoft()
        else -> MaterialTheme.colorScheme.primary to AppTheme.extra.okSoft
    }
    val open: (() -> Unit)? = when {
        i.fiado != null -> ({ app.open(Screen.FiadoDetail(i.fiado.f.id)) })
        r != null -> ({ app.open(Screen.DebtDetail(r.d.id)) })
        i.clientId != null -> ({ app.open(Screen.ClientDetail(i.clientId)) })
        else -> null
    }
    val canPay = app.can(if (personal) Permission.PERSONAL_DEBTS else Permission.COLLECT) && (r != null || i.clientId != null)
    AppCard(modifier.testTag("deuda-${i.name}"), onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DebtAvatar(i.name, afg, abg)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(i.name, fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    RoundPill(i.pill, pfg, pbg, Modifier.widthIn(max = if (wide) 280.dp else 128.dp).testTag("motivo"))
                }
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    append("Debe ")
                    pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)); append(Money.whole(i.balance, sym)); pop()
                    append(" de ${Money.whole(i.total, sym)}")
                }, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1)
            }
        }
        val paid = if (i.total <= 0) 0f else (1f - i.balance.toFloat() / i.total).coerceIn(0f, 1f)
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (paid > 0f) Box(Modifier.fillMaxWidth(paid).height(6.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primary))
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val (status, color) = when {
                i.lateDays > 0 -> "⚠️ Vencida hace ${i.lateDays} ${if (i.lateDays == 1L) "día" else "días"}" to AppTheme.extra.danger
                i.due != null && (r == null || r.d.plan != Debts.FREE) -> (if (r?.d?.plan == Debts.ON_DATE) "Paga todo: " else if (r == null && i.fiado == null) "Vence: " else "Próxima cuota: ") +
                    (if (i.due == today) "hoy" else DatePick.dayShort(i.due)) + " · " + Money.whole(i.dueAmount, sym) to MaterialTheme.colorScheme.primary
                else -> (if (r == null) "Sin fecha de pago" else "Cuando pueda") to AppTheme.extra.muted
            }
            Text(status, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = color, maxLines = 2, lineHeight = 16.sp)
            Spacer(Modifier.width(8.dp))
            CardChip("💵 Abono", "abono-${i.name}", canPay, onPay)
            Spacer(Modifier.width(6.dp))
            CardChip(if (wide) "💬 Recordar" else "💬", "recordar-${i.name}") {
                if (i.fiado != null) app.remindFiado(i.fiado) else if (r != null) remind(app, r) else remindText(app, i.name, i.phone, Debts.reminderText(i.name, app.settingsNow.businessName, i.balance, null, sym, false))
            }
        }
    }
}

/** Sin nada que mostrar: nadie te debe (o nada con ese filtro). */
@Composable
private fun OweEmpty(personal: Boolean, filter: OweFilter, none: Boolean, canAdd: Boolean, onAdd: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag(if (personal) "lista-personales" else "lista-negocio"), padding = PaddingValues(horizontal = 20.dp, vertical = 28.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(if (personal) personalSoft() else AppTheme.extra.okSoft), contentAlignment = Alignment.Center) {
                Text(if (personal) "🔒" else if (none) "💼" else "✅", fontSize = 28.sp)
            }
            val (t, m) = when {
                !none -> when (filter) {
                    OweFilter.LATE -> "Nada vencido" to "Todas las cuentas están al día."
                    OweFilter.WEEK -> "Nada para esta semana" to "Ninguna cuota vence en los próximos 7 días."
                    else -> "No hay ninguna así" to "Prueba con otro filtro o borra la búsqueda."
                }
                personal -> "Nadie te debe a ti" to "Anota aquí lo que te deben de tu dinero: un préstamo tuyo, algo tuyo que vendiste o una deuda vieja. No se mezcla con el negocio."
                else -> "Nadie te debe" to "Las ventas a crédito y las deudas del negocio salen aquí. Toca «+ Agregar deuda» para anotar un fiado de antes o un préstamo."
            }
            Text(t, fontWeight = FontWeight.Black, fontSize = 18.sp)
            Text(m, fontSize = 13.5.sp, color = AppTheme.extra.muted, lineHeight = 19.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
            if (none && canAdd) OutlinedButton(onClick = onAdd, shape = RoundedCornerShape(14.dp), modifier = Modifier.padding(top = 4.dp).height(46.dp)) {
                Text("+ Agregar deuda", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

// ================= Agregar deuda: ¿de dónde viene? =================

/** "Agregar deuda": las tres opciones son tarjetas que llevan directo al formulario (sin botones abajo). Se cierra con ✕, Esc o tocando fuera. */
@Composable
fun AddDebtSheet(onDismiss: () -> Unit, onNext: (String) -> Unit) {
    val app = LocalAppState.current
    val options = buildList {
        if (app.can(Permission.SELL_CREDIT)) {
            add(Triple(Debts.OLD, "🏪", "Me debía de antes" to "Un fiado o venta de antes de usar Vitrina. No sale dinero de la caja hoy."))
            add(Triple(Debts.LOAN, "💵", "Le presté dinero del negocio" to "Sale hoy de la caja o del banco. Lo que te pague vuelve al negocio y el interés es ganancia."))
        }
        if (app.can(Permission.PERSONAL_DEBTS)) add(Triple(Debts.PERSONAL, "👤", "Es personal, de mi dinero" to "Un préstamo tuyo o algo tuyo que vendiste. No toca la caja, ni Ventas, ni los reportes, ni al contador."))
    }
    AdaptiveSheet(onDismiss = onDismiss, width = 560.dp, maxHeight = 640.dp, tag = "de-donde-viene") { _ ->
        SheetTitle("Agregar deuda", onDismiss, "¿De dónde viene? Toca una opción.")
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            options.forEach { (kind, icon, texts) ->
                val personal = kind == Debts.PERSONAL
                Surface(
                    onClick = { onNext(kind) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().testTag("origen-$kind"),
                    color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.5.dp, if (DebtPreview.addChoice == kind) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Text(icon, fontSize = 21.sp) }
                        Column(Modifier.weight(1f)) {
                            Text(texts.first, fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
                            Text(texts.second, fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp))
                            RoundPill(if (personal) "🔒 Solo tú" else "Del negocio", if (personal) personalInk() else MaterialTheme.colorScheme.primary,
                                if (personal) personalSoft() else AppTheme.extra.okSoft, Modifier.padding(top = 7.dp))
                        }
                        Text("›", fontSize = 26.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// ================= El formulario =================

@Composable
private fun Label(text: String) = Text(text, fontWeight = FontWeight.Black, fontSize = 14.5.sp, modifier = Modifier.padding(top = 6.dp))

/** El monto en grande ("RD$ 3,000"), con las comas mientras se escribe. */
@Composable
private fun BigAmount(cents: Long?, onChange: (Long?) -> Unit, label: String, sym: String, boxed: Boolean = true) {
    var text by remember { mutableStateOf(cents?.let { Money.toInput(it) } ?: "") }
    androidx.compose.runtime.LaunchedEffect(cents) { if (Money.parse(text) != cents) text = cents?.let { Money.toInput(it) } ?: "" }
    Column(Modifier.fillMaxWidth().then(if (boxed) Modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)
        .border(1.dp, AppTheme.extra.line, RoundedCornerShape(16.dp)) else Modifier).padding(horizontal = 16.dp, vertical = if (boxed) 14.dp else 2.dp)) {
        Text(label, Modifier.fillMaxWidth(), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            val style = androidx.compose.ui.text.TextStyle(fontSize = 36.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface,
                textAlign = androidx.compose.ui.text.style.TextAlign.Start)
            Text("$sym ", style = style)
            androidx.compose.foundation.text.BasicTextField(
                text, { t -> val clean = t.filter { it.isDigit() || it == '.' }.let { s -> val i = s.indexOf('.'); if (i < 0) s.take(11) else s.take(i + 3) }; text = clean; onChange(Money.parse(clean)) },
                singleLine = true, textStyle = style, keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                visualTransformation = ThousandsTransformation, cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.width(IntrinsicSize.Min).widthIn(min = 28.dp).testTag("monto-deuda").typingField(),
                decorationBox = { inner -> Box { if (text.isEmpty()) Text("0", style = style.copy(color = AppTheme.extra.muted.copy(alpha = 0.6f))); inner() } },
            )
        }
    }
}

/** "3000.5" se ve "3,000.5" (las comas no se escriben: las pone esto). */
private object ThousandsTransformation : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val raw = text.text
        val dot = raw.indexOf('.').let { if (it < 0) raw.length else it }
        val out = StringBuilder()
        val o2t = IntArray(raw.length + 1)
        for (i in raw.indices) {
            if (i in 1 until dot && (dot - i) % 3 == 0) out.append(',')
            o2t[i] = out.length
            out.append(raw[i])
        }
        o2t[raw.length] = out.length
        val t2o = IntArray(out.length + 1)
        var o = 0
        for (t in 0..out.length) { while (o < raw.length && o2t[o + 1] <= t) o++; t2o[t] = o }
        return androidx.compose.ui.text.input.TransformedText(androidx.compose.ui.text.AnnotatedString(out.toString()), object : androidx.compose.ui.text.input.OffsetMapping {
            override fun originalToTransformed(offset: Int) = o2t[offset.coerceIn(0, raw.length)]
            override fun transformedToOriginal(offset: Int) = t2o[offset.coerceIn(0, out.length)]
        })
    }
}

/** Un cuadrito de solo mirar, como un campo ("Son · RD$150/mes"). */
@Composable
private fun InfoBox(label: String, value: String, modifier: Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Column(modifier.padding(top = 8.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        Text(label, fontSize = 11.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = color, maxLines = 1)
    }
}

/** "Nueva deuda", "Nueva deuda personal" o "Préstamo del negocio": en el celular en dos pasos (quién, cuánto y por qué; cómo te va a pagar), en la computadora en una pantalla de dos columnas. */
@Composable
fun DebtFormScreen(kind: String, clientId: Long? = null) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val today = Time.local(Time.now()).date
    val pre = remember { DebtPreview.form }
    val clients by app.repo.clients.collectAsState()
    var client by remember { mutableStateOf<Client?>(null) }
    var clientLoaded by remember { mutableStateOf(clientId == null) }
    if (!clientLoaded) { clients.firstOrNull { it.id == clientId }?.let { client = it; clientLoaded = true } }
    var picking by remember { mutableStateOf(false) }
    var newClient by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(pre?.step ?: 1) }
    var amount by remember { mutableStateOf(pre?.amount) }
    var since by remember { mutableStateOf(pre?.since ?: dmy(today)) }
    val reasons = Debts.reasonsFor(kind)
    val preReason = pre?.reason?.takeIf { it.isNotBlank() }
    var reason by remember { mutableStateOf(preReason?.let { if (it in reasons) it else Debts.OTHER } ?: reasons.firstOrNull() ?: "") }
    var otherText by remember { mutableStateOf(pre?.other?.ifBlank { null } ?: preReason?.takeIf { it !in reasons }.orEmpty()) }
    var withRate by remember { mutableStateOf((pre?.rate ?: 0.0) > 0) }
    var rateText by remember { mutableStateOf(pre?.rate?.takeIf { it > 0 }?.let { Debts.pct(it).removeSuffix(" %") } ?: "") }
    var mode by remember { mutableStateOf(pre?.mode ?: Debts.MONTH) }
    var plan by remember { mutableStateOf(pre?.plan ?: if (kind == Debts.LOAN) Debts.CUOTAS else Debts.FREE) }
    var countText by remember { mutableStateOf((pre?.count ?: 4).toString()) }
    var freq by remember { mutableStateOf(pre?.freq ?: Debts.MONTHLY) }
    var first by remember { mutableStateOf(pre?.first ?: "") }
    var installment by remember { mutableStateOf<Long?>(null) }
    var guarantee by remember { mutableStateOf(pre?.guarantee ?: "") }
    var photo by remember { mutableStateOf("") }
    var note by remember { mutableStateOf(pre?.note ?: "") }
    val banks = app.repo.bankAccounts.collectAsState().value.filter { it.kind == Banks.BANK && it.active == 1L }
    var source by remember { mutableStateOf(pre?.source ?: Debts.FROM_CASH) }
    var bankId by remember { mutableStateOf(pre?.bankId ?: banks.firstOrNull()?.id) }
    var busy by remember { mutableStateOf(false) }
    var signFor by remember { mutableStateOf<Long?>(null) }
    val picker = com.vitrinapos.platform.rememberImagePicker { temp ->
        if (temp != null) scope.launch { runCatching { app.repo.importImage(temp, "d") }.getOrNull()?.let { photo = it } }
    }

    val sinceDate = if (kind == Debts.LOAN) today else Payroll.parseDay(since)
    val rate = if (withRate) rateText.replace(',', '.').toDoubleOrNull() ?: 0.0 else 0.0
    val count = countText.toIntOrNull() ?: 0
    // Si cambia el plan o la frecuencia, la primera cuota sugerida se pone sola (mientras no la escriban).
    val firstDate = Payroll.parseDay(first) ?: sinceDate?.let { if (plan == Debts.ON_DATE) Debts.dueDate(it, Debts.MONTHLY, 1) else Debts.suggestedFirst(it, freq) }
    val effMode = if (!withRate) Debts.NONE else if (plan == Debts.FREE) Debts.ONCE else mode
    val calc = if (amount == null || sinceDate == null) null else Debts.calc(Debts.Terms(amount ?: 0, rate, effMode, plan, if (plan == Debts.CUOTAS) count else 1, freq, firstDate, installment, sinceDate))
    val personal = kind == Debts.PERSONAL
    val title = when (kind) { Debts.PERSONAL -> "Nueva deuda personal"; Debts.LOAN -> "Préstamo del negocio"; else -> "Nueva deuda" }
    val origin = when (kind) { Debts.PERSONAL -> "Personal · solo tú"; Debts.LOAN -> "Le presté dinero · Del negocio"; else -> "Me debía de antes · Del negocio" }
    val bank = banks.firstOrNull { it.id == bankId }
    val savedReason = if (reasons.isEmpty()) "" else Debts.reasonToSave(reason, otherText)
    val problem1 = when {
        client == null -> "Elige quién te debe"
        (amount ?: 0) <= 0 -> "Escribe cuánto"
        sinceDate == null -> "Revisa la fecha"
        sinceDate > today.plus(kotlinx.datetime.DatePeriod(days = 1)) -> "La deuda no puede ser de después de hoy"
        kind == Debts.LOAN && source == Debts.FROM_BANK && bank == null -> "Elige el banco"
        savedReason == null -> "Escribe el porqué"
        else -> null
    }
    val problem = problem1 ?: calc?.error

    fun save(sign: Boolean) {
        val c = client ?: return
        if (busy || problem != null || calc == null) return
        busy = true
        scope.launch {
            runCatching {
                app.repo.saveDebt(kind, c.id, c.name, amount ?: 0, sinceDate!!, c.phone, savedReason.orEmpty(), rate, effMode, plan,
                    if (plan == Debts.CUOTAS) count else 1, freq, if (plan == Debts.FREE) null else firstDate, installment, guarantee, photo, note,
                    if (kind == Debts.LOAN) source else "", if (kind == Debts.LOAN && source == Debts.FROM_BANK) bank?.let { PayFrom(it.id) } else null)
            }.onSuccess { id ->
                DebtPreview.form = null
                app.toast(if (kind == Debts.LOAN) "Préstamo anotado" else "Deuda anotada")
                if (sign) signFor = id else app.replace(Screen.DebtDetail(id))
            }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }

    signFor?.let { id ->
        com.vitrinapos.ui.components.SignatureDialog("Firma de ${client?.name.orEmpty()}", "Al firmar acepta que debe ${calc?.total?.let { Money.format(it, sym) } ?: ""} y el plan de pago",
            landscape = false, onSave = { strokes ->
                scope.launch {
                    runCatching { app.repo.signDebt(id, personal, strokes) }.onFailure { app.toast(it.message ?: "No se pudo guardar la firma") }
                    signFor = null; app.replace(Screen.DebtDetail(id))
                }
            }, onDismiss = { signFor = null; app.replace(Screen.DebtDetail(id)) })
    }
    if (picking) com.vitrinapos.ui.components.ClientPickerDialog(clients, onPick = { c -> if (c != null) client = c; picking = false }, onNew = { picking = false; newClient = true }, onDismiss = { picking = false })
    if (newClient) QuickClientDialog(onDone = { c -> newClient = false; if (c != null) client = c })

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        // Paso 1: cuánto, quién, desde cuándo (o de dónde sale el dinero) y por qué.
        val first1: @Composable ColumnScope.() -> Unit = {
            BigAmount(amount, { amount = it }, if (kind == Debts.LOAN) "¿Cuánto le prestas?" else "¿Cuánto te debe?", sym, boxed = !wide)
            Label(if (kind == Debts.LOAN) "¿A quién le prestas?" else "¿Quién te debe?")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(onClick = { picking = true }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.5.dp, AppTheme.extra.line),
                    modifier = Modifier.weight(1f).heightIn(min = 58.dp).testTag("quien-debe")) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val c = client
                        if (c != null) {
                            DebtAvatar(c.name, MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft, 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (c.phone.isNotBlank()) Text(c.phone, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
                            }
                        } else Text("Elige o crea el cliente", Modifier.weight(1f).padding(start = 6.dp), color = AppTheme.extra.muted, fontSize = 15.sp)
                        Icon(Icons.Rounded.ExpandMore, null, tint = AppTheme.extra.muted)
                    }
                }
                OutlinedButton(onClick = { newClient = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.heightIn(min = 58.dp).testTag("cliente-nuevo"),
                    contentPadding = PaddingValues(horizontal = 14.dp)) { Text("+ Nuevo", fontWeight = FontWeight.ExtraBold) }
            }
            if (kind == Debts.LOAN) {
                Label("¿De dónde sale el dinero?")
                DropdownField("Sale de", if (source == Debts.FROM_CASH) null else bankId, banks.map { it.id }, { id -> "🏦 " + (banks.firstOrNull { it.id == id }?.let { Banks.short(it) } ?: "") },
                    { id -> if (id == null) source = Debts.FROM_CASH else { source = Debts.FROM_BANK; bankId = id } }, noneLabel = "💵 La caja")
            } else {
                Label("¿Desde cuándo?")
                DatePickerField(since, { since = it }, "Día/mes/año", max = today.plus(kotlinx.datetime.DatePeriod(days = 1)), tag = "desde-cuando", title = "¿Desde cuándo?")
            }
            if (reasons.isNotEmpty()) {
                Label("¿Por qué te debe?")
                reasons.chunked(2).forEach { rowItems ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowItems.forEach { r ->
                            val on = reason == r
                            Surface(onClick = { reason = r }, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("razon-$r"),
                                color = if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.5.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line)) {
                                Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                                    Text(reasonChip(r), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 2,
                                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
                if (reason == Debts.OTHER) TextInput(otherText, { otherText = it.take(Debts.OTHER_MAX) }, "Escribe el porqué *", Modifier.fillMaxWidth().testTag("razon-otro-texto"),
                    placeholder = com.vitrinapos.data.BusinessCopy.debtReasonPlaceholder(LocalAppState.current.settings), accent = MaterialTheme.colorScheme.primary,
                    error = if (otherText.isBlank()) "Escribe por qué te debe" else null, hint = "${otherText.length}/${Debts.OTHER_MAX}",
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences)
            }
        }
        // Paso 2: el interés, cómo te va a pagar, la garantía y la nota.
        val second: @Composable ColumnScope.() -> Unit = {
            Label("¿Cobra interés?")
            SegPills(listOf("no" to "No", "si" to "Sí"), if (withRate) "si" else "no", "interes") { withRate = it == "si" }
            if (withRate) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    TextInput(rateText, { rateText = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5) }, "Interés", Modifier.weight(1f),
                        keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal, trailing = { Text("%", fontWeight = FontWeight.Bold) }, placeholder = "El que acuerden")
                    val per = Math.round((amount ?: 0) * rate / 100.0)
                    InfoBox("Son", Money.whole(per, sym) + when (effMode) { Debts.MONTH -> "/mes"; Debts.PER_CUOTA -> "/cuota"; else -> " una vez" }, Modifier.weight(1f))
                }
                if (plan != Debts.FREE) DropdownField("¿Cómo se cuenta?", effMode.takeIf { it in Debts.rateModes } ?: Debts.MONTH, Debts.rateModes, { Debts.modeLabel(it) }, { m -> if (m != null) mode = m }, noneLabel = null)
                else Text("Con «Cuando pueda» el interés va una sola vez sobre el total", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Label("Forma de pago")
            SegPills(Debts.plans.map { it to if (it == Debts.ON_DATE) "En una fecha" else Debts.planLabel(it) }, plan, "plan") { plan = it; installment = null }
            if (plan == Debts.CUOTAS) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(countText, { countText = it.filter { c -> c.isDigit() }.take(3); installment = null }, "¿Cuántas cuotas?", Modifier.weight(0.8f),
                        keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
                        error = if (countText.isNotBlank() && count !in 1..Debts.MAX_CUOTAS) "De 1 a ${Debts.MAX_CUOTAS}" else null)
                    DropdownField("¿Cada cuánto?", freq, Debts.freqs, { Debts.freqLabel(it) }, { f -> if (f != null) { freq = f; installment = null } }, Modifier.weight(1.2f), noneLabel = null)
                }
                DatePickerField(first.ifBlank { firstDate?.let(::dmy) ?: "" }, { first = it }, "Primera cuota", future = true, min = sinceDate, tag = "primera-cuota")
                MoneyInput(installment ?: calc?.each?.takeIf { calc.error == null && it > 0 }, { installment = it?.takeIf { v -> v > 0 } }, "Valor de cada cuota",
                    hint = if (installment == null) "Calculado · lo puedes cambiar" else "Escrito a mano · la última se ajusta")
            } else if (plan == Debts.ON_DATE) DatePickerField(first.ifBlank { firstDate?.let(::dmy) ?: "" }, { first = it }, "¿Qué día te paga todo?", future = true, min = sinceDate, tag = "paga-todo")
            if (calc != null && calc.error == null) PlanPreview(calc, kind, amount ?: 0, rate, effMode, freq, sym)
            else calc?.error?.let { err -> Text(err, color = AppTheme.extra.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(guarantee, { guarantee = it.take(200) }, "Garantía (opcional)", Modifier.weight(1f), placeholder = "Ej.: dejó un celular, una cadena…")
                Surface(onClick = { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() }, shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.padding(top = 8.dp).size(52.dp, 56.dp).testTag("foto-garantia")) {
                    Box(contentAlignment = Alignment.Center) { Text(if (photo.isBlank()) "📷" else "📷✓", fontSize = 20.sp) }
                }
            }
            if (photo.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                com.vitrinapos.ui.components.ProductImage(photo, "Foto de la garantía", Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)), maxSide = 300)
                TextButton(onClick = { photo = "" }) { Text("Quitar foto") }
            }
            TextInput(note, { note = it.take(300) }, "Nota (opcional)")
            when (kind) {
                Debts.PERSONAL -> LockNote()
                Debts.LOAN -> ColorNote("Sale hoy de " + (if (source == Debts.FROM_CASH) "la caja" else "${bank?.let { Banks.short(it) } ?: "el banco"}") +
                    ". Lo que te pague vuelve al banco o a la caja; " + (if ((calc?.interest ?: 0) > 0) "los ${Money.whole(calc!!.interest, sym)} de interés cuentan como otros ingresos del negocio" else "si cobra interés, cuenta como otros ingresos del negocio") +
                    ". Entra en Por cobrar y en el balance.", blueInk(), blueSoft(), "nota-prestamo")
                else -> ColorNote("No sale dinero hoy. Entra en Por cobrar y en el balance del negocio; lo que te pague entra a la caja o al banco como abono (no es una venta).",
                    MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft)
            }
        }
        val saveButtons: @Composable (Modifier) -> Unit = { m ->
            Row(m, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { save(false) }, enabled = problem == null && !busy, modifier = Modifier.weight(1f).height(52.dp).testTag("guardar-deuda"), shape = RoundedCornerShape(14.dp)) {
                    Text("Guardar", fontWeight = FontWeight.ExtraBold)
                }
                Button(onClick = { save(true) }, enabled = problem == null && !busy, modifier = Modifier.weight(1.4f).height(52.dp).testTag("guardar-y-firmar"), shape = RoundedCornerShape(14.dp)) {
                    Text("Guardar y que firme ✍️", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
        }
        val problemText: @Composable () -> Unit = { (if (step == 1 && !wide) problem1 else problem)?.let { if (client != null || amount != null) Text(it, color = AppTheme.extra.danger, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold) } }
        Column(Modifier.fillMaxSize()) {
            if (wide) {
                ScreenHeader(title, subtitle = origin, onBack = { app.back() }) { RoundPill("Paso 2 de 2", MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft) }
                Row(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    AppCard(Modifier.weight(1f), padding = PaddingValues(18.dp)) { Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = first1) }
                    AppCard(Modifier.weight(1f), padding = PaddingValues(18.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            second()
                            problemText()
                            saveButtons(Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                }
            } else {
                val two = step == 2
                ScreenHeader(if (two) "¿Cómo te va a pagar?" else title,
                    subtitle = if (two) listOfNotNull(client?.name, amount?.let { Money.whole(it, sym) }).joinToString(" · ") else origin,
                    onBack = { if (two) step = 1 else app.back() }) { RoundPill(if (two) "2 de 2" else "1 de 2", MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft) }
                Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp).widthIn(max = 680.dp).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) { if (two) second() else first1() }
                // Los botones quedan fijos abajo, sobre la barra del celular (la pantalla ya deja ese espacio).
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        problemText()
                        if (two) saveButtons(Modifier.fillMaxWidth())
                        else Button(onClick = { step = 2 }, enabled = problem1 == null, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("seguir-paso-2"), shape = RoundedCornerShape(14.dp)) {
                            Text("Seguir: cómo te va a pagar ›", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

/** Cómo queda: "4 cuotas de RD$825 · Total RD$3,300", el interés, las fechas de cada cuota y cuándo es la última. */
@Composable
private fun PlanPreview(calc: Debts.Calc, kind: String, amount: Long, rate: Double, mode: String, freq: String, sym: String) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 12.dp).testTag("resumen-plan"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val cs = calc.cuotas
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                cs.size > 1 -> "${cs.size} cuotas de ${Money.whole(cs.first().amount, sym)}"
                cs.size == 1 -> "Un solo pago el ${dmy(cs.first().due)}"
                else -> "Cuando pueda · sin fechas fijas"
            }, Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text("Total a cobrar", fontSize = 12.sp, color = AppTheme.extra.muted)
                Text(Money.format(calc.total, sym), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        if (calc.interest > 0) Text("${if (kind == Debts.OLD) "Debía" else "Prestado"} ${Money.whole(amount, sym)} + ${Debts.interestLabel(rate, mode, calc.months, cs.size)} ${Money.whole(calc.interest, sym)}",
            fontSize = 12.5.sp, color = AppTheme.extra.muted)
        if (cs.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            cs.take(8).forEach { c ->
                Text(DatePick.dayMonth(c.due), Modifier.clip(RoundedCornerShape(99.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, AppTheme.extra.line, RoundedCornerShape(99.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
            if (cs.size > 8) Text("+${cs.size - 8} más", Modifier.padding(horizontal = 4.dp, vertical = 4.dp), fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
        }
        if (cs.isNotEmpty()) Text(Debts.cuotasText(cs, freq, sym) + (if (cs.size > 1) " · la última el ${dmy(calc.last!!)}" else "") + " · te avisa un día antes",
            fontSize = 12.5.sp, color = AppTheme.extra.muted)
    }
}

/** Crear un cliente rápido (nombre y teléfono) para la deuda. */
@Composable
private fun QuickClientDialog(onDone: (Client?) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    AppAlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("Nuevo cliente") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(name, { name = it }, "Nombre *")
            TextInput(phone, { phone = it }, "Teléfono (para recordarle por WhatsApp)", keyboard = androidx.compose.ui.text.input.KeyboardType.Phone)
        } },
        confirmButton = {
            EnterTextButton(enabled = name.isNotBlank(), onClick = {
                scope.launch {
                    runCatching { app.repo.saveClient(null, name.trim(), phone.trim(), "", "", "", "") }
                        .onSuccess { id -> onDone(app.repo.clientById(id)) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancelar") } },
    )
}

// ================= La ficha de la deuda =================

@Composable
fun DebtDetailScreen(id: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val sym = s.currencySymbol
    val version by app.repo.debtsVersion.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    val row by produceState<Debts.Row?>(null, id, version, refresh) { value = app.repo.debtRow(id) }
    // Se lee aquí (y no dentro del BoxWithConstraints): así la ficha se vuelve a dibujar sola cuando llegan los datos.
    val loaded = row
    var paying by remember { mutableStateOf(DebtPreview.payOpen) }
    var more by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf(false) }
    var photoBig by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val r = loaded
        val personal = r?.personal == true
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(r?.let { "Deuda de ${it.d.clientName}" } ?: "Deuda", subtitle = r?.let { if (personal) (if (wide) "Personal · solo la ves tú" else "Personal · solo tú") else Debts.kindLabel(it.d.kind) }, onBack = { app.back() })
            if (r == null) return@Column
            if (personal && !app.can(Permission.PERSONAL_DEBTS)) {
                Text("Esta deuda solo la ve el dueño.", Modifier.padding(16.dp), color = AppTheme.extra.muted); return@Column
            }
            val d = r.d
            val canPay = r.open && app.can(if (personal) Permission.PERSONAL_DEBTS else Permission.COLLECT)
            val head: @Composable (Modifier) -> Unit = { m ->
                AppCard(m.testTag("ficha-deuda"), padding = PaddingValues(16.dp)) {
                    val (afg, abg) = when {
                        r.lateDays > 0 -> AppTheme.extra.danger to AppTheme.extra.dangerSoft
                        d.kind == Debts.LOAN -> blueInk() to blueSoft()
                        personal -> personalInk() to personalSoft()
                        else -> MaterialTheme.colorScheme.primary to AppTheme.extra.okSoft
                    }
                    val (pfg, pbg) = reasonColors(d.kind)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DebtAvatar(d.clientName, afg, abg, 50.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(d.clientName, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp); DebtTag(personal)
                            }
                            Text(listOf("desde ${r.since?.let(::dmy) ?: d.sinceOn}", Debts.rateText(d.rate, d.rateMode)).filter { it.isNotBlank() }.joinToString(" · "),
                                fontSize = 13.sp, color = AppTheme.extra.muted)
                        }
                    }
                    // Por qué le debe: la opción elegida, o lo que se escribió en "Otro" (completo).
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (d.kind == Debts.LOAN) "💵" else Debts.reasonIcon(d.reason), fontSize = 15.sp)
                        if (Debts.isWrittenReason(d.kind, d.reason)) Text("Por qué: ${d.reason}", Modifier.weight(1f).testTag("motivo-escrito"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        else RoundPill(Debts.reasonLabel(d.kind, d.reason), pfg, pbg, Modifier.testTag("motivo"))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(when (d.status) { Debts.PAID -> "Pagada completa"; Debts.FORGIVEN -> "Perdonada"; else -> "Te debe" }, fontSize = 13.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    Text(Money.format(d.balance, sym), fontSize = 32.sp, fontWeight = FontWeight.Black, color = if (r.lateDays > 0) AppTheme.extra.danger else Color.Unspecified)
                    Text("de ${Money.whole(d.total, sym)} (" + (if (d.interest > 0) "${Money.whole(d.principal, "")} + ${Money.whole(d.interest, "")} de interés" else "sin interés") +
                        ")" + if (d.forgiven > 0) " · perdonó ${Money.whole(d.forgiven, sym)}" else "", fontSize = 13.sp, color = AppTheme.extra.muted)
                    Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        if (r.progress > 0f) Box(Modifier.fillMaxWidth(r.progress).height(8.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary))
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text("Pagó ${Money.whole(r.paid, sym)}", Modifier.weight(1f), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        Text("${Math.round(r.progress * 100)} %", fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { paying = true }, enabled = canPay, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("registrar-abono"), shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                            Text("Registrar abono", fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        OutlinedButton(onClick = { remind(app, r) }, enabled = r.open, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) { Text("💬 Recordarle", fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { if (d.signature.isBlank()) signing = true else scope.launch { runCatching { app.openPdf(app.debtAgreementPdf(r), "Acuerdo de ${d.clientName}") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                            Text(if (d.signature.isBlank()) "✍️ Que firme" else "📄 Acuerdo firmado", fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        OutlinedButton(onClick = { more = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("mas"), shape = RoundedCornerShape(12.dp)) { Text("⋯ Más", fontWeight = FontWeight.Bold) }
                    }
                }
            }
            val cuotas: @Composable (Modifier) -> Unit = { m ->
                AppCard(m) {
                    Text("Cuotas", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    if (r.states.isEmpty()) Text(if (d.plan == Debts.FREE) "Cuando pueda: sin fechas fijas. Lo que pague se descuenta de lo que debe." else "Sin cuotas.", fontSize = 13.sp, color = AppTheme.extra.muted,
                        modifier = Modifier.padding(top = 6.dp))
                    val today = Time.local(Time.now()).date
                    r.states.forEachIndexed { i, st ->
                        if (i > 0) Divider()
                        val (bg, fg, mark) = when (st.status) {
                            Debts.Status.PAID -> Triple(AppTheme.extra.okSoft, MaterialTheme.colorScheme.primary, "✓")
                            Debts.Status.LATE -> Triple(AppTheme.extra.dangerSoft, AppTheme.extra.danger, "${st.c.n}")
                            Debts.Status.NEXT -> Triple(AppTheme.extra.warnSoft, AppTheme.extra.warn, "${st.c.n}")
                            else -> Triple(MaterialTheme.colorScheme.surfaceVariant, AppTheme.extra.muted, "${st.c.n}")
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) { Text(mark, color = fg, fontWeight = FontWeight.Black, fontSize = 12.sp) }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("${st.c.n} · ${RepairDeposits.short(st.c.due)}", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                                val days = today.toEpochDays() - st.c.due.toEpochDays()
                                val sub = when (st.status) {
                                    Debts.Status.PAID -> "Pagada"
                                    Debts.Status.LATE -> "Vencida hace $days ${if (days == 1) "día" else "días"}" + if (st.paid > 0) " · pagó ${Money.whole(st.paid, sym)}" else ""
                                    Debts.Status.NEXT -> "Próxima · " + (if (-days == 0) "vence hoy" else "faltan ${-days} días") + if (st.paid > 0) " · pagó ${Money.whole(st.paid, sym)}" else ""
                                    else -> if (st.paid > 0) "Pagó ${Money.whole(st.paid, sym)}" else ""
                                }
                                if (sub.isNotBlank()) Text(sub, fontSize = 12.5.sp, color = if (st.status == Debts.Status.LATE) AppTheme.extra.danger else AppTheme.extra.muted)
                            }
                            Text(Money.whole(st.c.amount, ""), fontWeight = FontWeight.ExtraBold, color = if (st.status == Debts.Status.LATE) AppTheme.extra.danger else Color.Unspecified)
                        }
                    }
                }
            }
            val history: @Composable (Modifier) -> Unit = { m ->
                AppCard(m) {
                    Text("Garantía y historial", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    if (d.guarantee.isNotBlank() || d.guaranteePhoto.isNotBlank()) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("📷 " + d.guarantee.ifBlank { "Garantía" }, Modifier.weight(1f), fontSize = 14.sp)
                        if (d.guaranteePhoto.isNotBlank()) TextButton(onClick = { photoBig = true }) { Text("Ver foto", fontWeight = FontWeight.Bold) }
                    }
                    if (d.note.isNotBlank()) Text("Nota: ${d.note}", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 4.dp))
                    val items = (Debts.events(d.events).map { (at, t) -> Triple(at, if (t.startsWith("Firmó")) "✍️" else if (t.startsWith("Perdonó")) "🤝" else if (t.startsWith("Reprogramó")) "📅" else "📝", t) to null as com.vitrinapos.db.DebtPayment? } +
                        r.pays.map { p -> Triple(p.createdAt, if (p.status == Banks.OK) "💵" else "↩️", "Abono ${Money.whole(p.amount, sym)} · " + (if (p.personal == 1L) Debts.methodLabel(p.method) else p.method) +
                            if (p.status != Banks.OK) " · anulado" else "") to p }).sortedByDescending { it.first.first }
                    items.forEach { (e, p) ->
                        Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(e.second, fontSize = 15.sp)
                            Column(Modifier.weight(1f)) {
                                Text(e.third, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                Text(Time.dateTime(e.first) + (p?.userName?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            if (p != null && p.status == Banks.OK && app.can(if (personal) Permission.PERSONAL_DEBTS else Permission.VOID_SALES) && d.status != Debts.FORGIVEN)
                                VoidPayButton(p, personal) { refresh++ }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).then(if (wide) Modifier else Modifier.widthIn(max = 680.dp)).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1.45f), verticalArrangement = Arrangement.spacedBy(12.dp)) { head(Modifier.fillMaxWidth()); cuotas(Modifier.fillMaxWidth()) }
                    history(Modifier.weight(1f))
                } else { head(Modifier.fillMaxWidth()); cuotas(Modifier.fillMaxWidth()); history(Modifier.fillMaxWidth()) }
            }
        }
        if (r != null) {
            if (paying) DebtPayDialog(r) { paying = false; DebtPreview.payOpen = false; refresh++ }
            if (more) DebtMoreSheet(r, onDismiss = { more = false }) { refresh++ }
            if (signing) com.vitrinapos.ui.components.SignatureDialog("Firma de ${r.d.clientName}", "Al firmar acepta que debe ${Money.format(r.d.total, sym)} y el plan de pago",
                landscape = !wide && maxWidth < 600.dp, onSave = { strokes ->
                    scope.launch { runCatching { app.repo.signDebt(r.d.id, r.personal, strokes) }.onSuccess { app.toast("Firma guardada"); refresh++ }.onFailure { app.toast(it.message ?: "No se pudo") }; signing = false }
                }, onDismiss = { signing = false })
            // La foto de la garantía en grande (acercar, mover, guardar), como las fotos del taller.
            if (photoBig) PhotoViewer(listOf(r.d.guaranteePhoto), 0, onDismiss = { photoBig = false }, label = "Garantía", subtitle = r.d.clientName, fileBase = "garantia")
        }
    }
}

@Composable
private fun VoidPayButton(p: com.vitrinapos.db.DebtPayment, personal: Boolean, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var ask by remember { mutableStateOf(false) }
    var reason by remember { mutableStateOf("") }
    TextButton(onClick = { ask = true }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Anular", color = AppTheme.extra.danger, fontSize = 12.sp) }
    if (ask) AppAlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Anular el abono") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Lo abonado vuelve a deberse.", fontSize = 13.sp)
            TextInput(reason, { reason = it }, "Motivo")
        } },
        confirmButton = { TextButton(enabled = reason.isNotBlank(), onClick = {
            scope.launch { runCatching { app.repo.voidDebtPayment(p.id, personal, reason) }.onSuccess { ask = false; app.toast("Abono anulado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } }
        }) { Text("Anular", color = AppTheme.extra.danger) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Cancelar") } },
    )
}

/** "Recordarle": un WhatsApp con lo que debe y su próxima cuota. */
private fun remind(app: AppState, r: Debts.Row) {
    val s = app.settingsNow
    remindText(app, r.d.clientName, r.d.clientPhone, Debts.reminderText(r.d.clientName, s.businessName, r.d.balance, r.next, s.currencySymbol, r.personal))
}

/** Manda [text] por WhatsApp al teléfono (o lo copia para pegarlo si no tiene). */
private fun remindText(app: AppState, name: String, phone: String, text: String) {
    val s = app.settingsNow
    val number = whatsappNumber(phone, s.whatsappCountry)
    if (number == null) { app.platform.shareText(text, "Recordatorio"); app.toast("${name.ifBlank { "Este cliente" }} no tiene teléfono: el mensaje se copió para pegarlo"); return }
    val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Recordatorio"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
}

// ================= Registrar abono =================

@Composable
fun DebtPayDialog(r: Debts.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val sym = s.currencySymbol
    val personal = r.personal
    val suggested = r.next?.left?.coerceAtMost(r.d.balance) ?: r.d.balance
    var amount by remember { mutableStateOf<Long?>(suggested) }
    var method by remember { mutableStateOf(DebtPreview.payMethod ?: if (personal) Debts.HAND else PaymentMethods.CASH) }
    var note by remember { mutableStateOf("") }
    var sendReceipt by remember { mutableStateOf(r.d.clientPhone.isNotBlank() || DebtPreview.payOpen) }
    var busy by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf<com.vitrinapos.print.Ticket?>(null) }
    val a = amount ?: 0
    val banks = app.repo.bankAccounts.collectAsState().value.filter { it.kind == Banks.BANK && it.active == 1L }
    var bankId by remember { mutableStateOf(app.repo.transferAccountFor()?.id) }
    receipt?.let { t ->
        TicketPreviewDialog("Recibo de abono", t, rememberTicketLogo(s), onDismiss = { receipt = null; onDone() },
            confirmButton = { TextButton(onClick = { app.print(t) { app.open(Screen.Settings) }; receipt = null; onDone() }) { Text("Imprimir") } },
            dismissButton = { TextButton(onClick = { receipt = null; onDone() }) { Text("Listo") } })
        return
    }
    AdaptiveSheet(onDismiss = { if (!busy) onDone() }, width = 560.dp, maxHeight = 700.dp, tag = "registrar-abono-ventana") { phone ->
        SheetTitle("Registrar abono · ${r.d.clientName}", { if (!busy) onDone() }, "Te debe ${Money.format(r.d.balance, sym)}" + if (personal) " (deuda personal)" else "")
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.height(4.dp))
            MoneyInput(amount, { amount = it }, "¿Cuánto pagó?", error = if (a > r.d.balance) "Debe ${Money.format(r.d.balance, sym)}" else null)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOfNotNull(r.next?.left?.takeIf { it in 1 until r.d.balance }?.let { it to "La cuota" }, r.d.balance to "Todo").forEach { (v, l) ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = amount == v, onClick = { amount = v }, label = { Text("$l · ${Money.whole(v, sym)}") }, shape = RoundedCornerShape(10.dp))
                }
            }
            if (personal) {
                Label("¿Dónde recibiste el dinero?")
                val opts = listOf(Debts.HAND to "👛 En mi mano", Debts.ACCOUNT to "🏦 En mi cuenta", Debts.DRAWER to "🧾 Lo cobraron en la caja")
                BoxWithConstraints {
                    val three = maxWidth >= 460.dp
                    val chip: @Composable (Pair<String, String>, Modifier) -> Unit = { (k, l), m ->
                        val on = method == k
                        Surface(onClick = { method = k }, shape = RoundedCornerShape(10.dp), modifier = m.heightIn(min = 46.dp).testTag("donde-$k"),
                            color = if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface, border = BorderStroke(1.5.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line)) {
                            Box(Modifier.padding(8.dp), contentAlignment = Alignment.Center) { Text(l, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                        }
                    }
                    if (three) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { opts.forEach { chip(it, Modifier.weight(1f)) } }
                    else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { opts.forEach { chip(it, Modifier.fillMaxWidth()) } }
                }
                when (method) {
                    Debts.DRAWER -> ColorNote(if (app.repo.openCash.collectAsState().value == null) "La caja de este equipo está cerrada: ábrela o anótalo desde la caja donde lo cobraron."
                        else "Entra a la caja pero queda apartado como dinero tuyo: al cerrar, la caja te dice que lo saques. No cuenta como venta ni como retiro del dueño.",
                        AppTheme.extra.warn, AppTheme.extra.warnSoft, "nota-en-caja")
                    else -> ColorNote("No toca la caja del negocio: queda anotado solo en tus cuentas personales.", personalInk(), personalSoft())
                }
            } else {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Debts.businessMethods.forEachIndexed { i, m ->
                        SegmentedButton(selected = method == m, onClick = { method = m }, shape = SegmentedButtonDefaults.itemShape(i, Debts.businessMethods.size)) { Text(m, fontSize = 12.sp, maxLines = 1) }
                    }
                }
                if (method == PaymentMethods.TRANSFER && banks.size > 1) DropdownField("¿A qué cuenta llegó?", bankId, banks.map { it.id }, { id -> banks.firstOrNull { it.id == id }?.let { Banks.short(it) } ?: "" },
                    { bankId = it }, noneLabel = null)
                Text("Entra " + (when (method) { PaymentMethods.CASH -> "a la caja"; PaymentMethods.CARD -> "a Tarjetas por depositar"; else -> "al banco (por confirmar)" }) +
                    " como abono: no es una venta, no lleva ITBIS ni comprobante." + if (r.d.interest > 0) " La parte del interés cuenta como otros ingresos." else "", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            TextInput(note, { note = it }, "Nota (opcional)")
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { sendReceipt = !sendReceipt }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("📲 Enviarle el recibo por WhatsApp", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("\"Recibo de abono · no es factura\"", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Switch(sendReceipt, { sendReceipt = it })
            }
            if (a in 1..r.d.balance) Text("Queda debiendo ${Money.format(r.d.balance - a, sym)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = if (r.d.balance - a == 0L) AppTheme.extra.ok else AppTheme.extra.warn)
        }
        SheetButtons(phone, secondary = { m -> OutlinedButton(onClick = { if (!busy) onDone() }, shape = RoundedCornerShape(14.dp), modifier = m) { Text("Cancelar", fontWeight = FontWeight.Bold) } }) { m ->
            EnterButton(enabled = !busy && a in 1..r.d.balance, shape = RoundedCornerShape(14.dp), modifier = m.testTag("guardar-abono"), onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.payDebt(r.d.id, personal, a, method, if (method == PaymentMethods.TRANSFER) bankId else null, note) }
                        .onSuccess { pid ->
                            app.toast("Abono guardado")
                            val pr = app.repo.debtPayment(pid)
                            if (sendReceipt && pr != null) {
                                val text = Debts.receiptText(pr.second.clientName, if (personal) app.repo.currentUser.value?.name ?: s.businessName else s.businessName, pr.first.amount, pr.second.balance,
                                    pr.first.createdAt, pr.first.number, sym)
                                val number = whatsappNumber(pr.second.clientPhone, s.whatsappCountry)
                                val url = number?.let { "https://wa.me/$it?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20") }
                                if (url == null || !app.platform.openUrl(url)) app.platform.shareText(text, "Recibo de abono")
                            }
                            if (!personal && pr != null) receipt = com.vitrinapos.print.Ticket.forDebtPayment(s, pr.first, pr.second) else onDone()
                        }
                        .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                    busy = false
                }
            }) { Text(if (busy) "Guardando…" else "Guardar abono", fontWeight = FontWeight.Bold) }
        }
    }
}

// ================= ⋯ Más: reprogramar, perdonar, borrar =================

@Composable
private fun DebtMoreSheet(r: Debts.Row, onDismiss: () -> Unit, onChanged: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var step by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var plan by remember { mutableStateOf(Debts.CUOTAS) }
    var countText by remember { mutableStateOf("4") }
    var freq by remember { mutableStateOf(r.d.freq.ifBlank { Debts.MONTHLY }) }
    val today = Time.local(Time.now()).date
    var first by remember { mutableStateOf(dmy(Debts.suggestedFirst(today, Debts.WEEKLY))) }
    val personal = r.personal
    val canAdmin = app.can(if (personal) Permission.PERSONAL_DEBTS else Permission.VOID_SALES)
    val canPlan = app.can(if (personal) Permission.PERSONAL_DEBTS else Permission.SELL_CREDIT)
    fun go(block: suspend () -> Unit, ok: String) {
        scope.launch { runCatching { block() }.onSuccess { app.toast(ok); onChanged(); onDismiss() }.onFailure { app.toast(it.message ?: "No se pudo") } }
    }
    AdaptiveSheet(onDismiss = onDismiss, width = 520.dp, maxHeight = 640.dp) { _ ->
        SheetTitle(when (step) { "plan" -> "Reprogramar lo que falta"; "perdonar" -> "Perdonar lo que falta"; "borrar" -> "Borrar la deuda"; else -> "Más" }, onDismiss,
            "${r.d.clientName} · debe ${Money.format(r.d.balance, sym)}")
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (step) {
                "plan" -> {
                    SegPills(Debts.plans.map { it to if (it == Debts.ON_DATE) "En una fecha" else Debts.planLabel(it) }, plan, "replan") { plan = it }
                    if (plan == Debts.CUOTAS) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextInput(countText, { countText = it.filter { c -> c.isDigit() }.take(3) }, "¿Cuántas cuotas?", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                        DropdownField("¿Cada cuánto?", freq, Debts.freqs, { Debts.freqLabel(it) }, { f -> if (f != null) freq = f }, Modifier.weight(1f), noneLabel = null)
                    }
                    if (plan != Debts.FREE) DatePickerField(first, { first = it }, if (plan == Debts.CUOTAS) "Primera cuota" else "¿Qué día te paga todo?", future = true, min = today, tag = "reprogramar-fecha")
                    val count = countText.toIntOrNull() ?: 0
                    val fd = Payroll.parseDay(first)
                    if (plan == Debts.CUOTAS && fd != null && count in 1..Debts.MAX_CUOTAS) {
                        val (cs, err) = Debts.schedule(r.d.balance, count, freq, fd)
                        Text(err ?: (Debts.cuotasText(cs, freq, sym) + " · la última el ${dmy(cs.last().due)}"), fontSize = 13.sp, color = if (err != null) AppTheme.extra.danger else AppTheme.extra.muted)
                    }
                    Button(onClick = { go({ app.repo.rescheduleDebt(r.d.id, personal, plan, count, freq, if (plan == Debts.FREE) null else fd) }, "Deuda reprogramada") },
                        enabled = plan == Debts.FREE || (fd != null && (plan != Debts.CUOTAS || count in 1..Debts.MAX_CUOTAS)), modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) {
                        Text("Guardar el plan nuevo", fontWeight = FontWeight.Bold)
                    }
                }
                "perdonar" -> {
                    Text("La deuda se cierra: ya no te debe ${Money.format(r.d.balance, sym)}. Queda en el historial con el motivo." +
                        if (!personal) " Lo que faltaba de capital cuenta como gasto del negocio (cuentas que no se cobraron)." else "", fontSize = 13.sp)
                    TextInput(reason, { reason = it }, "¿Por qué la perdonas?")
                    Button(onClick = { go({ app.repo.forgiveDebt(r.d.id, personal, reason) }, "Deuda perdonada") }, enabled = reason.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.danger)) {
                        Text("Perdonar lo que falta", fontWeight = FontWeight.Bold)
                    }
                }
                "borrar" -> {
                    Text("Se borra como si nunca se hubiera anotado." + if (r.d.kind == Debts.LOAN) " El dinero del préstamo vuelve a " + (if (r.d.source == Debts.FROM_CASH) "la caja." else "el banco.") else "", fontSize = 13.sp)
                    Button(onClick = { go({ app.repo.deleteDebt(r.d.id, personal); app.back() }, "Deuda borrada") }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.danger)) { Text("Borrar la deuda", fontWeight = FontWeight.Bold) }
                }
                else -> {
                    val item: @Composable (String, String, String, Boolean, () -> Unit) -> Unit = { icon, t, sub, enabled, onClick ->
                        Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(icon, fontSize = 20.sp); Spacer(Modifier.width(12.dp))
                                Column { Text(t, fontWeight = FontWeight.Bold, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted); Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted) }
                            }
                        }
                    }
                    item("📅", "Reprogramar lo que falta", "Cuotas nuevas: cuántas, cada cuánto y desde cuándo", r.open && canPlan) { step = "plan" }
                    item("🤝", "Perdonar lo que falta", "Cierra la deuda y queda en el historial", r.open && canAdmin) { step = "perdonar" }
                    item("🗑", "Borrar la deuda", if (r.ok.isEmpty()) "Solo si se anotó por error (no tiene abonos)" else "Tiene abonos: no se puede borrar", r.ok.isEmpty() && canAdmin) { step = "borrar" }
                    item("📄", "Ver el acuerdo (PDF)", "Con los montos, el plan, la garantía y la firma", true) {
                        scope.launch { runCatching { app.openPdf(app.debtAgreementPdf(r), "Acuerdo de ${r.d.clientName}") }.onFailure { app.toast(it.message ?: "No se pudo") }; onDismiss() }
                    }
                }
            }
        }
    }
}

// ================= Acuerdo firmado (PDF) =================

suspend fun AppState.debtAgreementPdf(r: Debts.Row): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    val d = r.d
    val photo = repo.imageFile(d.guaranteePhoto.takeIf { it.isNotBlank() })
    return withContext(platform.io) {
        val safe = java.text.Normalizer.normalize(d.clientName, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9 ._-]"), "")
        val f = java.io.File(repo.docsDir, "Acuerdo de pago $safe.pdf")
        platform.writePdf(f) { p ->
            val w = p.pageWidth
            var y = 66f
            fun para(text: String, size: Float = 10.5f) {
                var line = ""
                for (word in text.split(' ')) {
                    val next = if (line.isEmpty()) word else "$line $word"
                    if (p.textWidth(next, size) > w - 112f && line.isNotEmpty()) { p.text(56f, y, line, size); y += size * 1.55f; line = word } else line = next
                }
                if (line.isNotEmpty()) { p.text(56f, y, line, size); y += size * 1.55f }
            }
            p.text(w / 2, y, "ACUERDO DE PAGO", 15f, bold = true, align = PdfCanvas.TextAlign.Center); y += 16f
            val lender = if (r.personal) (repo.currentUser.value?.name ?: s.businessName) else s.businessName + if (s.taxId.isNotBlank()) " · RNC ${s.taxId}" else ""
            p.text(w / 2, y, lender, 10f, color = 0xFF55605C, align = PdfCanvas.TextAlign.Center); y += 28f
            para("Yo, ${d.clientName}" + (if (d.clientPhone.isNotBlank()) ", teléfono ${d.clientPhone}" else "") + ", reconozco que debo a $lender la suma de " +
                "${Money.format(d.principal, sym)}" + (if (d.interest > 0) " más ${Money.format(d.interest, sym)} de interés (${Debts.rateText(d.rate, d.rateMode)}), para un total de ${Money.format(d.total, sym)}" else "") +
                ", desde el ${r.since?.let(::dmy) ?: d.sinceOn}" + (if (d.reason.isNotBlank() && d.kind != Debts.LOAN) ", por: ${d.reason}" else "") + ", y me comprometo a pagarla así:")
            y += 6f
            if (r.cuotas.isEmpty()) para("Cuando pueda, abonando hasta saldar la deuda.")
            r.cuotas.take(40).forEach { c ->
                p.text(64f, y, "Cuota ${c.n} · ${dmy(c.due)}", 10f); p.text(w - 56f, y, Money.format(c.amount, sym), 10f, align = PdfCanvas.TextAlign.Right); y += 5f
                p.line(56f, y, w - 56f, y, 0xFFDDE3E0, 0.5f); y += 12f
            }
            if (r.cuotas.size > 40) para("… y ${r.cuotas.size - 40} cuotas más, según el plan.")
            y += 6f
            p.text(64f, y, "Total a pagar", 11f, bold = true); p.text(w - 56f, y, Money.format(d.total, sym), 11f, bold = true, align = PdfCanvas.TextAlign.Right); y += 24f
            if (d.guarantee.isNotBlank()) para("Garantía: ${d.guarantee}.")
            if (photo != null && photo.exists() && y < 560f) { runCatching { p.image(photo, 56f, y, 120f, 90f) }; y += 100f }
            if (d.note.isNotBlank()) para("Nota: ${d.note}")
            y += 60f
            if (d.signature.isNotBlank()) for (st in com.vitrinapos.data.Signature.fit(d.signature, 68f, y - 58f, 180f, 52f)) for (i in 1 until st.size) p.line(st[i - 1].x, st[i - 1].y, st[i].x, st[i].y, 0xFF1B2A6B, 1.3f)
            p.line(56f, y, 260f, y, 0xFF1B2421); p.line(w - 260f, y, w - 56f, y, 0xFF1B2421); y += 14f
            p.text(158f, y, d.clientName, 10f, align = PdfCanvas.TextAlign.Center); p.text(w - 158f, y, lender.substringBefore(" · "), 10f, align = PdfCanvas.TextAlign.Center); y += 12f
            p.text(158f, y, "Quien debe", 9f, color = 0xFF55605C, align = PdfCanvas.TextAlign.Center); p.text(w - 158f, y, "A quien se le debe", 9f, color = 0xFF55605C, align = PdfCanvas.TextAlign.Center); y += 26f
            d.signedAt?.let { p.text(w / 2, y, "Firmado en Vitrina POS · ${Time.dateTime(it)}", 8f, color = 0xFF6B7572, align = PdfCanvas.TextAlign.Center); y += 12f }
            p.text(w / 2, y, Time.longDate(Time.now()), 9f, color = 0xFF6B7572, align = PdfCanvas.TextAlign.Center)
        }
        f
    }
}

// ================= Ficha del cliente: le debe al negocio y te debe a ti =================

@Composable
fun ClientDebtBoxes(client: Client) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val version by app.repo.debtsVersion.collectAsState()
    val payments by app.repo.recentCreditPayments.collectAsState()
    val canPersonal = app.can(Permission.PERSONAL_DEBTS)
    class C(val sales: List<Sale>, val debts: List<Debts.Row>)
    val data by produceState(C(emptyList(), emptyList()), client.id, version, payments) {
        value = C(app.repo.salesOfClient(client.id).filter { it.balance > 0 && it.status == com.vitrinapos.data.SaleStatus.OK }, app.repo.debtRowsOfClient(client.id).filter { it.open })
    }
    val biz = data.debts.filter { !it.personal }
    val mine = data.debts.filter { it.personal }
    val bizOwed = data.sales.sumOf { it.balance } + biz.sumOf { it.d.balance }
    val mineOwed = mine.sumOf { it.d.balance }
    if (bizOwed == 0L && (!canPersonal || mineOwed == 0L)) return
    var payBiz by remember { mutableStateOf<Debts.Row?>(null) }
    var payMine by remember { mutableStateOf<Debts.Row?>(null) }
    var creditPay by remember { mutableStateOf(false) }
    AppCard(Modifier.fillMaxWidth().testTag("cajas-deudas")) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text("Le debe al negocio", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                com.vitrinapos.ui.components.FitText(Money.format(bizOwed, sym), 20.sp, fontWeight = FontWeight.Black, minSize = 14.sp)
                Text(listOfNotNull(data.sales.size.takeIf { it > 0 }?.let { if (it == 1) "1 venta a crédito" else "$it ventas a crédito" },
                    biz.size.takeIf { it > 0 }?.let { if (it == 1) "1 deuda" else "$it deudas" }).joinToString(" · ").ifBlank { "Al día" }, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (canPersonal) Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(personalSoft()).padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text("🔒 Te debe a ti", fontSize = 12.5.sp, color = personalInk())
                com.vitrinapos.ui.components.FitText(Money.format(mineOwed, sym), 20.sp, fontWeight = FontWeight.Black, color = personalInk(), minSize = 14.sp)
                Text((mine.firstOrNull()?.d?.let { Debts.reasonLabel(it.kind, it.reason) } ?: "Personal") + " · solo tú lo ves", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { if (data.sales.isNotEmpty()) creditPay = true else biz.firstOrNull()?.let { payBiz = it } }, enabled = bizOwed > 0 && app.can(Permission.COLLECT),
                modifier = Modifier.weight(1f).heightIn(min = 46.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                Text("Abono al negocio", fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            if (canPersonal) OutlinedButton(onClick = { mine.firstOrNull()?.let { payMine = it } }, enabled = mineOwed > 0, modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                Text("Abono personal", fontWeight = FontWeight.Bold, color = personalInk(), maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        (biz + if (canPersonal) mine else emptyList()).forEach { r ->
            Divider()
            Row(Modifier.fillMaxWidth().clickable { app.open(Screen.DebtDetail(r.d.id)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(Debts.summaryLine(r), fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp); DebtTag(r.personal) }
                }
                Text(Money.whole(r.d.balance, sym), fontWeight = FontWeight.Bold, color = if (r.lateDays > 0) AppTheme.extra.danger else Color.Unspecified)
            }
        }
    }
    payBiz?.let { r -> DebtPayDialog(r) { payBiz = null } }
    payMine?.let { r -> DebtPayDialog(r) { payMine = null } }
    if (creditPay) CreditPaymentDialog(client.id, client.name, null, data.sales.sumOf { it.balance }) { n -> creditPay = false; if (n != null) app.open(Screen.CreditReceipt(n)) }
}

// ================= Caja: el dinero del dueño apartado =================

/**
 * "🔒 Dinero tuyo en la caja": lo cobrado en la caja de una deuda personal. El dueño ve de quién es; los demás, "Dinero del
 * dueño (apartado)" sin nombres. "Ya lo saqué" lo saca de la caja (no es gasto ni retiro del dueño); "Lo dejo para mañana"
 * lo deja (sigue en lo que debe haber hasta que se saque).
 */
@Composable
fun OwnerCashCard(pending: Long, onChanged: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var later by remember { mutableStateOf(false) }
    if (pending <= 0 || later) return
    val owner = app.can(Permission.PERSONAL_DEBTS)
    val names by produceState(emptyList<String>(), pending, owner) { value = if (owner) app.repo.ownerCashPending().map { it.second }.distinct() else emptyList() }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(personalSoft()).padding(horizontal = 14.dp, vertical = 12.dp).testTag("dinero-dueno")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (owner) "🔒 Dinero tuyo en la caja" else "🔒 Dinero del dueño (apartado)", Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = personalInk())
            Text(Money.format(pending, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = personalInk())
        }
        Text(if (owner) "Abono de ${names.joinToString(" y ").ifBlank { "una deuda personal" }} (deuda personal). Sácalo: no es del negocio."
            else "Es del dueño, no del negocio: sepáralo y entrégaselo. Está incluido en lo que debe haber hasta que se saque.",
            fontSize = 13.sp, color = personalInk(), modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch { runCatching { app.repo.takeOwnerCash() }.onSuccess { app.toast("Listo: salió de la caja ${Money.format(it, sym)}"); onChanged() }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }, enabled = app.can(Permission.CASH), shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = personalInk(), contentColor = personalSoft()),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), modifier = Modifier.testTag("ya-lo-saque")) { Text("Ya lo saqué", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = { later = true }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("Lo dejo para mañana", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** "¿Por qué sale aparte?" (al lado del cierre de la caja en la computadora). */
@Composable
fun OwnerCashInfo(modifier: Modifier = Modifier) {
    AppCard(modifier) {
        Text("¿Por qué sale aparte?", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(6.dp))
        Text("Se cobró en la caja un abono de una deuda personal. Ese dinero está en la gaveta pero no es del negocio, así que:", fontSize = 13.5.sp, lineHeight = 20.sp)
        listOf("no suma a las ventas del día", "no cuenta como ganancia ni para la DGII", "al sacarlo, no queda como “retiro del dueño”").forEach {
            Text("•  $it", fontSize = 13.5.sp, lineHeight = 20.sp)
        }
    }
}

// ================= Inicio: cuotas que vencen mañana =================

/** El aviso de Inicio: las cuotas que vencen mañana o ya vencidas (las personales, solo para el dueño). */
@Composable
fun DebtDueCard() {
    val app = LocalAppState.current
    val canBiz = app.can(Permission.COLLECT)
    val canMine = app.can(Permission.PERSONAL_DEBTS)
    if (!canBiz && !canMine) return
    val version by app.repo.debtsVersion.collectAsState()
    val due by produceState(emptyList<Pair<Debts.Row, Debts.CuotaState>>(), version, canMine) {
        value = app.repo.debtDueSoon(personal = canMine).filter { (r, _) -> if (r.personal) canMine else canBiz }
    }
    if (due.isEmpty()) return
    val sym = app.settings.currencySymbol
    val tomorrow = kotlinx.datetime.LocalDate.fromEpochDays(Time.local(Time.now()).date.toEpochDays() + 1)
    AppCard(onClick = { app.open(Screen.Receivables) }, color = AppTheme.extra.warnSoft, modifier = Modifier.testTag("aviso-cuotas")) {
        Text("Cuotas por cobrar", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
        due.take(3).forEach { (r, c) ->
            Text((if (c.c.due == tomorrow) "Mañana" else if (c.status == Debts.Status.LATE) "Vencida" else "Hoy") + ": ${r.d.clientName} · ${Money.format(c.left, sym)}" + if (r.personal) " 🔒" else "", fontSize = 13.sp)
        }
        if (due.size > 3) Text("y ${due.size - 3} más. Toca para verlas.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}


/** Un cobro del mes en la lista de "Cobrado este mes". */
private class CollectedRow(val name: String, val detail: String, val amount: Long, val at: Long, val saleId: Long?)

/**
 * "Cobrado este mes", abierto: cada abono que entró este mes (de quién, cuándo, cómo y de qué venta o deuda), con el total.
 * No entra el abono inicial de una venta a crédito: se pagó al comprar, no es una deuda cobrada.
 */
@Composable
private fun CollectedSheet(d: ReceivablesData, personal: Boolean, sym: String, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val month = Time.startOfMonth()
    val rows = buildList {
        if (!personal) d.credits.filter { it.status == CreditStatus.OK && !it.isInitial() }.forEach { p ->
            val who = p.clientId?.let { d.clients[it]?.name } ?: "Cliente"
            add(CollectedRow(who, "Recibo #${p.number} · ${p.method}" + if (p.note.isNotBlank()) " · ${p.note}" else "", p.amount, p.createdAt, p.saleId))
        }
        d.debts.filter { it.personal == personal }.forEach { r ->
            r.ok.filter { it.createdAt >= month }.forEach { p ->
                add(CollectedRow(r.d.clientName, "Deuda · ${p.method}" + if (p.interest > 0) " · interés ${Money.format(p.interest, sym)}" else "", p.amount, p.createdAt, null))
            }
        }
    }.sortedByDescending { it.at }
    AdaptiveSheet(onDismiss = onDismiss, width = 560.dp, maxHeight = 700.dp, tag = "cobrado-mes-ventana") { _ ->
        SheetTitle("Cobrado este mes", onDismiss, "${rows.size} ${if (rows.size == 1) "abono" else "abonos"} · ${Money.format(rows.sumOf { it.amount }, sym)}")
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState())) {
            if (rows.isEmpty()) Text("Este mes todavía no se ha cobrado nada.", color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 16.dp))
            rows.forEachIndexed { i, r ->
                if (i > 0) com.vitrinapos.ui.components.Divider()
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .then(if (r.saleId != null) Modifier.clickable { onDismiss(); app.open(Screen.SaleDetail(r.saleId)) } else Modifier)
                    .padding(vertical = 10.dp, horizontal = 4.dp).testTag("cobrado-fila"), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text("${Time.shortDate(r.at)} ${Time.time(r.at)} · ${r.detail}", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(Money.format(r.amount, sym), fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("No cuenta el abono inicial de las ventas a crédito: ese dinero se pagó al momento de comprar, no es una deuda cobrada.",
                fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}
