@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.AccountBalanceWallet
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
import com.vitrinapos.data.Debts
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
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.touchVerticalScroll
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

/** Las pestañas como pastillas: "Del negocio · 12", "Personales · 3 🔒", "Vencidos · 2". */
@Composable
private fun TabPill(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(999.dp), modifier = Modifier.testTag(tag),
        color = if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
    ) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp,
            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

private fun dmy(d: LocalDate) = RepairDeposits.dmy(d)
private fun sinceText(iso: String) = runCatching { LocalDate.parse(iso) }.getOrNull()?.let { d ->
    listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")[d.monthNumber - 1] + ". ${d.year}"
} ?: iso

// ================= Por cobrar =================

private class ReceivablesData(val sales: List<Sale>, val debts: List<Debts.Row>, val credits: List<com.vitrinapos.db.CreditPayment>)

/** Por cobrar: las ventas a crédito y las deudas sin venta del negocio, las personales (solo el dueño) y las vencidas. */
@Composable
fun ReceivablesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val recent by app.repo.recentSales.collectAsState()
    val payments by app.repo.recentCreditPayments.collectAsState()
    val version by app.repo.debtsVersion.collectAsState()
    val canPersonal = app.can(Permission.PERSONAL_DEBTS)
    val canBusiness = app.can(Permission.SELL_CREDIT)
    val data by produceState<ReceivablesData?>(null, recent, payments, version, canPersonal) {
        value = ReceivablesData(app.repo.receivables(), app.repo.debtRows(if (canPersonal) null else false),
            app.repo.creditPaymentsBetween(Time.startOfMonth(), Long.MAX_VALUE))
    }
    val loaded = data
    var tab by remember { mutableIntStateOf(DebtPreview.tab ?: 0) }
    var adding by remember { mutableStateOf(DebtPreview.addOpen) }
    if (adding) AddDebtSheet(onDismiss = { adding = false; DebtPreview.addOpen = false }) { kind -> adding = false; DebtPreview.addOpen = false; app.open(Screen.DebtForm(kind)) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Por cobrar", subtitle = "Lo que te deben", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (canBusiness || canPersonal) Button(onClick = { adding = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("agregar-deuda"),
                    contentPadding = PaddingValues(horizontal = if (wide) 18.dp else 12.dp, vertical = 8.dp)) {
                    Text(if (wide) "+ Agregar deuda" else "+ Deuda", fontWeight = FontWeight.ExtraBold)
                }
            }
            val d = loaded ?: return@Column
            val byClient = d.sales.groupBy { it.clientId to it.clientName }.map { (k, list) -> Triple(k, list, list.maxOf { overdueDays(it) }) }
            val biz = d.debts.filter { !it.personal && it.open }
            val mine = d.debts.filter { it.personal && it.open }
            val lateClients = byClient.filter { it.third > 0 }
            val lateDebts = biz.filter { it.lateDays > 0 }
            val tabs = buildList {
                add(Triple(0, "Del negocio · ${byClient.size + biz.size}", "tab-negocio"))
                if (canPersonal) add(Triple(1, "Personales · ${mine.size} 🔒", "tab-personales"))
                if (wide || !canPersonal) add(Triple(2, "Vencidos · ${lateClients.size + lateDebts.size}", "tab-vencidos"))
            }
            if (tabs.none { it.first == tab }) tab = 0
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                tabs.forEach { (i, t, tag) -> TabPill(t, tab == i, tag) { tab = i } }
            }
            val list: @Composable (Modifier) -> Unit = { m ->
                when (tab) {
                    1 -> PersonalList(mine, sym, m)
                    else -> BusinessList(if (tab == 2) lateClients else byClient, if (tab == 2) lateDebts else biz, sym, tab == 2, m)
                }
            }
            val summary: @Composable (Modifier) -> Unit = { m ->
                if (tab == 1) PersonalSummary(d.debts.filter { it.personal }, sym, m)
                else BusinessSummary(d, sym, m)
            }
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) { list(Modifier.weight(1.45f)); summary(Modifier.weight(1f)) }
                else { list(Modifier.fillMaxWidth()); summary(Modifier.fillMaxWidth()) }
            }
        }
    }
}

/** Una fila de la lista: nombre con su etiqueta y debajo de qué es; a la derecha cuánto y desde cuándo (o vencida). */
@Composable
private fun DebtListRow(name: String, personal: Boolean, sub: String, amount: String, amountSub: String, late: Long, onClick: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().let { m -> onClick?.let { m.clickable(onClick = it) } ?: m }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
                Text(name, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                DebtTag(personal)
            }
            Text(sub, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(amount, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = if (late > 0) AppTheme.extra.danger else Color.Unspecified)
            if (late > 0) Pill(if (late == 1L) "Vencida 1 día" else "Vencida $late días", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
            else Text(amountSub, fontSize = 12.5.sp, color = AppTheme.extra.muted)
        }
    }
}

@Composable
private fun BusinessList(clients: List<Triple<Pair<Long?, String>, List<Sale>, Long>>, debts: List<Debts.Row>, sym: String, onlyLate: Boolean, modifier: Modifier) {
    val app = LocalAppState.current
    AppCard(modifier) {
        Text(if (onlyLate) "Lo vencido (del negocio)" else "Lo que te deben (del negocio)", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        if (clients.isEmpty() && debts.isEmpty()) {
            EmptyState(Icons.Rounded.AccountBalanceWallet, if (onlyLate) "Nada vencido" else "Nadie te debe",
                if (onlyLate) "Todas las cuentas están al día." else "Las ventas a crédito y las deudas del negocio salen aquí. Toca «+ Agregar deuda» para anotar un fiado de antes o un préstamo.")
            return@AppCard
        }
        val rows = clients.map { Triple(it.third, it.second.sumOf { s -> s.balance }, it as Any) } + debts.map { Triple(it.lateDays, it.d.balance, it as Any) }
        rows.sortedWith(compareByDescending<Triple<Long, Long, Any>> { it.first }.thenByDescending { it.second }).forEachIndexed { i, (_, _, item) ->
            if (i > 0) Divider()
            if (item is Debts.Row) DebtListRow(item.d.clientName, false, Debts.summaryLine(item), Money.whole(item.d.balance, sym),
                "de " + Money.whole(item.d.total, ""), item.lateDays) { app.open(Screen.DebtDetail(item.d.id)) }
            else {
                @Suppress("UNCHECKED_CAST") val t = item as Triple<Pair<Long?, String>, List<Sale>, Long>
                val sales = t.second
                DebtListRow(t.first.second, false, (if (sales.size == 1) "1 venta a crédito" else "${sales.size} ventas a crédito") + " · desde ${Time.date(sales.minOf { it.createdAt })}",
                    Money.whole(sales.sumOf { it.balance }, sym), sales.minBy { it.dueAt ?: Long.MAX_VALUE }.dueAt?.let { "vence ${Time.shortDate(it)}" } ?: "", t.third,
                    t.first.first?.let { id -> { app.open(Screen.ClientDetail(id)) } })
            }
        }
    }
}

@Composable
private fun PersonalList(rows: List<Debts.Row>, sym: String, modifier: Modifier) {
    val app = LocalAppState.current
    AppCard(modifier.testTag("lista-personales")) {
        Text("Lo que te deben a ti (tu dinero)", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        if (rows.isEmpty()) {
            EmptyState(Icons.Rounded.AccountBalanceWallet, "Nadie te debe a ti",
                "Anota aquí lo que te deben de tu dinero: un préstamo tuyo, algo tuyo que vendiste o una deuda vieja. No se mezcla con el negocio.")
            return@AppCard
        }
        rows.sortedWith(compareByDescending<Debts.Row> { it.lateDays }.thenByDescending { it.d.createdAt }).forEachIndexed { i, r ->
            if (i > 0) Divider()
            val sub = if (r.d.plan == Debts.FREE) "desde ${sinceText(r.d.sinceOn)}" else "de " + Money.whole(r.d.total, "")
            DebtListRow(r.d.clientName, true, Debts.summaryLine(r), Money.whole(r.d.balance, sym), sub, r.lateDays) { app.open(Screen.DebtDetail(r.d.id)) }
        }
    }
}

@Composable
private fun PersonalSummary(rows: List<Debts.Row>, sym: String, modifier: Modifier) {
    val s = debtSummary(rows)
    AppCard(modifier.testTag("resumen-personales")) {
        Text("Tus cuentas personales", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Line("Te deben en total", Money.whole(s.owed, sym), bold = true)
        Line("Cobrado este mes", Money.whole(s.collectedMonth, sym))
        Line("Intereses cobrados (año)", Money.whole(s.interestYear, sym))
        Line("Vencidas", s.late.toString(), color = if (s.late > 0) AppTheme.extra.danger else Color.Unspecified, last = true)
        Spacer(Modifier.height(8.dp))
        LockNote()
    }
}

@Composable
private fun BusinessSummary(d: ReceivablesData, sym: String, modifier: Modifier) {
    val app = LocalAppState.current
    val sales = d.sales
    val debts = d.debts.filter { !it.personal }
    val credits = d.credits.filter { it.status == CreditStatus.OK }
    val ds = debtSummary(debts)
    val owed = sales.sumOf { it.balance } + ds.owed
    val late = sales.filter { overdueDays(it) > 0 }.sumOf { it.balance } + ds.lateAmount
    AppCard(modifier.testTag("resumen-negocio")) {
        Text("Cuentas del negocio", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Line("Te deben en total", Money.whole(owed, sym), bold = true)
        Line("Vencido", Money.whole(late, sym), color = if (late > 0) AppTheme.extra.danger else Color.Unspecified)
        Line("Cobrado este mes", Money.whole(credits.sumOf { it.amount } + ds.collectedMonth, sym))
        Line("Intereses cobrados (año)", Money.whole(ds.interestYear, sym), last = true)
        Spacer(Modifier.height(8.dp))
        ColorNote("Entra en el balance del negocio. Lo que te pagan entra a la caja o al banco como abono: no es una venta, no lleva ITBIS ni comprobante." +
            if (app.can(Permission.PERSONAL_DEBTS)) " Lo que te deben a ti de tu dinero va en Personales." else "", MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft)
    }
}

// ================= Agregar deuda: ¿de dónde viene? =================

@Composable
fun AddDebtSheet(onDismiss: () -> Unit, onNext: (String) -> Unit) {
    val app = LocalAppState.current
    val options = buildList {
        if (app.can(Permission.SELL_CREDIT)) {
            add(Triple(Debts.OLD, "🏪", "Me debía de antes" to "Un fiado o una venta de antes de usar Vitrina. No sale dinero de la caja hoy. Entra en Por cobrar y en el balance del negocio."))
            add(Triple(Debts.LOAN, "💵", "Le presté dinero del negocio" to "El dinero sale hoy de la caja o del banco. Lo que te pague vuelve al negocio y el interés cuenta como ganancia."))
        }
        if (app.can(Permission.PERSONAL_DEBTS)) add(Triple(Debts.PERSONAL, "👤", "Es personal, de mi dinero" to "Un préstamo tuyo, algo tuyo que vendiste o una deuda vieja contigo. No toca la caja, ni Ventas, ni los reportes, ni al contador."))
    }
    var choice by remember { mutableStateOf(DebtPreview.addChoice ?: options.firstOrNull()?.first) }
    AdaptiveSheet(onDismiss = onDismiss, width = 600.dp, maxHeight = 640.dp, tag = "de-donde-viene") { _ ->
        SheetTitle("Agregar deuda", onDismiss)
        Text("¿De dónde viene esta deuda? Así Vitrina sabe si es dinero del negocio o tuyo.", fontSize = 13.sp, color = AppTheme.extra.muted)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.height(2.dp))
            options.forEach { (kind, icon, texts) ->
                val on = choice == kind
                Surface(
                    onClick = { choice = kind }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().testTag("origen-$kind"),
                    color = if (on) AppTheme.extra.okSoft.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(if (on) 2.dp else 1.5.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Text(icon, fontSize = 18.sp) }
                        Column(Modifier.weight(1f)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(texts.first, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                                DebtTag(kind == Debts.PERSONAL)
                            }
                            Text(texts.second, fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 17.sp, modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) { Text("Cancelar") }
            EnterButton(onClick = { choice?.let(onNext) }, enabled = choice != null, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("seguir")) { Text("Seguir ›", fontWeight = FontWeight.Bold) }
        }
    }
}

// ================= El formulario =================

/** Un campo de fecha escrita (16/12/2026). */
@Composable
private fun DateInput(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth()) {
    TextInput(value, { onChange(it.filter { c -> c.isDigit() || c == '/' }.take(10)) }, label, modifier, keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
        error = if (value.isNotBlank() && Payroll.parseDay(value) == null) "Escríbela así: ${dmy(Time.local(Time.now()).date)}" else null)
}

@Composable
private fun Seg(options: List<Pair<String, String>>, selected: String, tagPrefix: String, onSelect: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (k, l) ->
            SegmentedButton(selected = selected == k, onClick = { onSelect(k) }, shape = SegmentedButtonDefaults.itemShape(i, options.size), icon = {},
                modifier = Modifier.testTag("$tagPrefix-$k"),
                colors = SegmentedButtonDefaults.colors(activeContainerColor = MaterialTheme.colorScheme.primary, activeContentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text(l, fontWeight = FontWeight.Bold, maxLines = 2, fontSize = 13.sp, lineHeight = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))

/** "Nueva deuda personal", "Deuda de antes" o "Préstamo del negocio": quién, cuánto, el interés, el plan y la garantía. */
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
    var amount by remember { mutableStateOf(pre?.amount) }
    var since by remember { mutableStateOf(pre?.since ?: dmy(today)) }
    var reason by remember { mutableStateOf(pre?.reason ?: Debts.reasons.first()) }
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
    val title = when (kind) { Debts.PERSONAL -> "Nueva deuda personal"; Debts.LOAN -> "Préstamo del negocio"; else -> "Deuda de antes" }
    val bank = banks.firstOrNull { it.id == bankId }
    val problem = when {
        client == null -> "Elige quién te debe"
        (amount ?: 0) <= 0 -> "Escribe cuánto"
        sinceDate == null -> "Revisa la fecha"
        kind == Debts.LOAN && source == Debts.FROM_BANK && bank == null -> "Elige el banco"
        calc?.error != null -> calc.error
        else -> null
    }

    fun save(sign: Boolean) {
        val c = client ?: return
        if (busy || problem != null || calc == null) return
        busy = true
        scope.launch {
            runCatching {
                app.repo.saveDebt(kind, c.id, c.name, amount ?: 0, sinceDate!!, c.phone, if (personal) reason else "", rate, effMode, plan,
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
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(title, subtitle = "Paso 2 de 2", onBack = { app.back() })
            val who: @Composable ColumnScope.() -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (kind == Debts.LOAN) "Préstamo del negocio" else if (personal) "Deuda personal" else "Deuda de antes", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                    Spacer(Modifier.width(8.dp)); DebtTag(personal)
                }
                SelectField(if (kind == Debts.LOAN) "¿A quién le prestas?" else "¿Quién te debe?",
                    client?.let { "👤 " + listOf(it.name, it.phone).filter { s -> s.isNotBlank() }.joinToString(" · ") } ?: "Elige o crea el cliente",
                    placeholder = client == null) { picking = true }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MoneyInput(amount, { amount = it }, if (kind == Debts.LOAN) "¿Cuánto?" else "¿Cuánto te debe?", Modifier.weight(1f))
                    if (kind == Debts.LOAN) {
                        DropdownField("¿De dónde sale el dinero?", if (source == Debts.FROM_CASH) null else bankId, banks.map { it.id }, { id -> "🏦 " + (banks.firstOrNull { it.id == id }?.let { Banks.short(it) } ?: "") },
                            { id -> if (id == null) source = Debts.FROM_CASH else { source = Debts.FROM_BANK; bankId = id } }, Modifier.weight(1f), noneLabel = "💵 La caja")
                    } else DateInput(since, { since = it }, "¿Desde cuándo?", Modifier.weight(1f))
                }
                if (personal) {
                    Label("¿Por qué te debe?")
                    val chips: @Composable (String) -> Unit = { r ->
                        val on = reason == r
                        Surface(onClick = { reason = r }, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag("razon-$r"),
                            color = if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.5.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line)) {
                            Box(Modifier.padding(8.dp), contentAlignment = Alignment.Center) {
                                Text(r, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                    val perRow = if (wide) 4 else 2
                    Debts.reasons.chunked(perRow).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { rowItems.forEach { r -> Box(Modifier.weight(1f)) { chips(r) } } }
                    }
                }
                Label("¿Cobra interés?")
                Seg(listOf("no" to "No", "si" to "Sí"), if (withRate) "si" else "no", "interes") { withRate = it == "si" }
                if (withRate) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextInput(rateText, { rateText = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5) }, "Interés (el que acuerden)", Modifier.weight(1f),
                            keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal, trailing = { Text("%", fontWeight = FontWeight.Bold) },
                            accent = MaterialTheme.colorScheme.primary)
                        val modes = if (plan == Debts.FREE) listOf(Debts.ONCE) else Debts.rateModes
                        DropdownField("¿Cómo se cuenta?", effMode.takeIf { it in modes } ?: modes.first(), modes, { Debts.modeLabel(it) }, { m -> if (m != null) mode = m }, Modifier.weight(1f), noneLabel = null)
                    }
                    Text(if (plan == Debts.FREE) "Con «Cuando pueda» el interés va una sola vez sobre el total" else "Al mes · por cada cuota · o una sola vez sobre el total",
                        fontSize = 12.5.sp, color = AppTheme.extra.muted)
                }
            }
            val planFields: @Composable ColumnScope.() -> Unit = {
                Text("¿Cómo te va a pagar?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                Seg(Debts.plans.map { it to Debts.planLabel(it) }, plan, "plan") { plan = it; installment = null }
                if (plan == Debts.CUOTAS) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextInput(countText, { countText = it.filter { c -> c.isDigit() }.take(3); installment = null }, "¿Cuántas cuotas?", Modifier.weight(1f),
                            keyboard = androidx.compose.ui.text.input.KeyboardType.Number, accent = MaterialTheme.colorScheme.primary,
                            error = if (countText.isNotBlank() && count !in 1..Debts.MAX_CUOTAS) "De 1 a ${Debts.MAX_CUOTAS}" else null)
                        DropdownField("¿Cada cuánto?", freq, Debts.freqs, { Debts.freqLabel(it) }, { f -> if (f != null) { freq = f; installment = null } }, Modifier.weight(1f), noneLabel = null)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DateInput(first.ifBlank { firstDate?.let(::dmy) ?: "" }, { first = it }, "Primera cuota", Modifier.weight(1f))
                        MoneyInput(installment ?: calc?.each?.takeIf { calc.error == null && it > 0 }, { installment = it?.takeIf { v -> v > 0 } }, "Valor de cada cuota", Modifier.weight(1f),
                            hint = if (installment == null) "Calculado · lo puedes cambiar" else "Escrito a mano · la última se ajusta")
                    }
                } else if (plan == Debts.ON_DATE) DateInput(first.ifBlank { firstDate?.let(::dmy) ?: "" }, { first = it }, "¿Qué día te paga todo?")
                if (calc != null && calc.error == null) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 4.dp).testTag("resumen-plan")) {
                        Line(if (kind == Debts.OLD) "Debía" else "Prestado", Money.format(amount ?: 0, sym))
                        if (calc.interest > 0) Line(Debts.interestLabel(rate, effMode, calc.months, calc.cuotas.size), Money.format(calc.interest, sym))
                        Line("Total a cobrar", Money.format(calc.total, sym), bold = true, last = calc.cuotas.isEmpty())
                        if (calc.cuotas.isNotEmpty()) Text(Debts.cuotasText(calc.cuotas, freq, sym) +
                            (if (calc.cuotas.size > 1) " · la última el ${dmy(calc.last!!)}" else "") + " · te avisa un día antes",
                            fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 6.dp))
                    }
                } else calc?.error?.let { err -> Text(err, color = AppTheme.extra.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            }
            val extras: @Composable ColumnScope.() -> Unit = {
                TextInput(guarantee, { guarantee = it.take(200) }, "Garantía (opcional)", placeholder = "Ej.: dejó un celular, una cadena…",
                    trailing = { TextButton(onClick = { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() }) { Text(if (photo.isBlank()) "📷" else "📷 ✓") } })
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
                problem?.let { if (client != null || amount != null) Text(it, color = AppTheme.extra.danger, fontSize = 12.5.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { save(false) }, enabled = problem == null && !busy, modifier = Modifier.weight(1f).height(50.dp).testTag("guardar-deuda"), shape = RoundedCornerShape(12.dp)) {
                        Text("Guardar", fontWeight = FontWeight.Bold)
                    }
                    Button(onClick = { save(true) }, enabled = problem == null && !busy, modifier = Modifier.weight(1.4f).height(50.dp).testTag("guardar-y-firmar"), shape = RoundedCornerShape(12.dp)) {
                        Text("Guardar y que firme ✍️", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
            val preview: @Composable ColumnScope.() -> Unit = {
                Text("Cuotas", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                val cs = calc?.takeIf { it.error == null }?.cuotas.orEmpty()
                if (cs.isEmpty()) Text(if (plan == Debts.FREE) "Cuando pueda: sin fechas fijas." else "Escribe el monto y el plan para ver las cuotas.", color = AppTheme.extra.muted, fontSize = 13.sp)
                cs.take(24).forEach { c -> Line("${c.n} · ${dmy(c.due)}", Money.whole(c.amount, sym)) }
                if (cs.size > 24) Text("… y ${cs.size - 24} más", color = AppTheme.extra.muted, fontSize = 12.5.sp)
                if (calc != null && calc.error == null) Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("Total a cobrar", Modifier.weight(1f), fontWeight = FontWeight.ExtraBold); Text(Money.whole(calc.total, sym), fontWeight = FontWeight.ExtraBold)
                }
            }
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).then(if (wide) Modifier else Modifier.widthIn(max = 680.dp)).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val card: @Composable (Modifier, @Composable ColumnScope.() -> Unit) -> Unit = { m, content ->
                    AppCard(m) { Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
                }
                if (kind == Debts.LOAN) {
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                        card(Modifier.weight(1.45f)) { who(); planFields(); extras() }
                        card(Modifier.weight(1f)) { preview() }
                    } else card(Modifier.fillMaxWidth()) { who(); planFields(); extras() }
                } else if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                    card(Modifier.weight(1.45f)) { who() }
                    card(Modifier.weight(1.2f)) { planFields(); extras() }
                } else { card(Modifier.fillMaxWidth()) { who() }; card(Modifier.fillMaxWidth()) { planFields(); extras() } }
            }
        }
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
                AppCard(m.testTag("ficha-deuda")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Text("👤", fontSize = 22.sp) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(d.clientName, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp); DebtTag(personal) }
                            Text(listOf(if (personal) d.reason.ifBlank { "Personal" } else Debts.kindLabel(d.kind), "desde ${r.since?.let(::dmy) ?: d.sinceOn}",
                                Debts.rateText(d.rate, d.rateMode)).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp, color = AppTheme.extra.muted)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(when (d.status) { Debts.PAID -> "Pagada completa"; Debts.FORGIVEN -> "Perdonada"; else -> "Te debe" }, fontSize = 13.sp, color = AppTheme.extra.muted)
                    Text(Money.format(d.balance, sym), fontSize = 30.sp, fontWeight = FontWeight.Black, color = if (r.lateDays > 0) AppTheme.extra.danger else Color.Unspecified)
                    Text("de ${Money.whole(d.total, sym)} (" + (if (d.interest > 0) "${Money.whole(d.principal, "")} + ${Money.whole(d.interest, "")} de interés" else "sin interés") +
                        ") · pagó ${Money.whole(r.paid, sym)}" + if (d.forgiven > 0) " · perdonó ${Money.whole(d.forgiven, sym)}" else "", fontSize = 13.sp, color = AppTheme.extra.muted)
                    Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        Box(Modifier.fillMaxWidth(r.progress).height(8.dp).background(MaterialTheme.colorScheme.primary))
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
            if (photoBig) AppAlertDialog(onDismissRequest = { photoBig = false }, confirmButton = { EnterTextButton(onClick = { photoBig = false }) { Text("Cerrar") } },
                text = { com.vitrinapos.ui.components.ProductImage(r.d.guaranteePhoto, "Garantía", Modifier.fillMaxWidth().heightIn(max = 520.dp), maxSide = 1400) })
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
    val text = Debts.reminderText(r.d.clientName, s.businessName, r.d.balance, r.next, s.currencySymbol, r.personal)
    val number = whatsappNumber(r.d.clientPhone, s.whatsappCountry)
    if (number == null) { app.platform.shareText(text, "Recordatorio"); app.toast("Este cliente no tiene teléfono: el mensaje se copió para pegarlo"); return }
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
    AdaptiveSheet(onDismiss = { if (!busy) onDone() }, width = 560.dp, maxHeight = 700.dp, tag = "registrar-abono-ventana") { _ ->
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
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            OutlinedButton(onClick = { if (!busy) onDone() }, shape = RoundedCornerShape(12.dp)) { Text("Cancelar") }
            EnterButton(enabled = !busy && a in 1..r.d.balance, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("guardar-abono"), onClick = {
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
                    Seg(Debts.plans.map { it to Debts.planLabel(it) }, plan, "replan") { plan = it }
                    if (plan == Debts.CUOTAS) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextInput(countText, { countText = it.filter { c -> c.isDigit() }.take(3) }, "¿Cuántas cuotas?", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                        DropdownField("¿Cada cuánto?", freq, Debts.freqs, { Debts.freqLabel(it) }, { f -> if (f != null) freq = f }, Modifier.weight(1f), noneLabel = null)
                    }
                    if (plan != Debts.FREE) DateInput(first, { first = it }, if (plan == Debts.CUOTAS) "Primera cuota" else "¿Qué día te paga todo?")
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
                ", desde el ${r.since?.let(::dmy) ?: d.sinceOn}, y me comprometo a pagarla así:")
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
                Text((mine.firstOrNull()?.d?.reason?.ifBlank { null } ?: "Personal") + " · solo tú lo ves", fontSize = 12.sp, color = AppTheme.extra.muted)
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

