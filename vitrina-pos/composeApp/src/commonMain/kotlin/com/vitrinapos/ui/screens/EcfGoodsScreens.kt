package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Accounting
import com.vitrinapos.data.EcfEntry
import com.vitrinapos.data.EcfNewProduct
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.db.EcfReceived
import com.vitrinapos.db.Product
import com.vitrinapos.fiscal.Receptor
import com.vitrinapos.fiscal.TaxId
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// =====================================================================================================================
// Entrar mercancía desde la factura del suplidor (61): Facturas recibidas con su columna "Inventario", la pantalla para
// entrar la mercancía (computadora y celular), elegir el producto (y que Vitrina lo recuerde), "Es un gasto" y "Listo".
// =====================================================================================================================

/** Para las capturas y las pruebas de pantalla: abrir "Elegir el producto" de una línea, ver todas, entrar sola o el diálogo del gasto. */
object EcfGoodsPreview {
    var chooserLine: Int? = null
    var chooserQuery: String = ""
    var showAll: Boolean = false
    var autoEnter: Boolean = false
    var expenseFor: Long? = null
    fun reset() { chooserLine = null; chooserQuery = ""; showAll = false; autoEnter = false; expenseFor = null }
}

/** "RD$48,350" (sin centavos si no tiene). */
private fun wholeMoney(c: Long, sym: String) = Money.format(c, sym).removeSuffix(".00")

/** "11 de enero". */
private fun dayMonth(ms: Long) = Time.longDate(ms).substringBeforeLast(" de ")

/** "12 dic" de la fecha de la factura ("12-12-2026"). */
private fun ecfDay(r: EcfReceived) = EcfEntry.issuedAt(r.issuedOn)?.let { Time.shortDate(it) } ?: Time.shortDate(r.receivedAt)

private val summaries = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Boolean>>()

/** Cuántas líneas trae la factura y si son solo servicios (se recuerda: el XML no cambia). */
private fun detailSummary(r: EcfReceived): Pair<Int, Boolean> = summaries.getOrPut("${r.id}:${r.xml.length}") {
    Receptor.readDetail(r.xml)?.items?.let { it.size to (it.isNotEmpty() && it.all { i -> i.service }) } ?: (0 to false)
}

/** El nombre del suplidor como está guardado (por su RNC); si no está guardado, como lo dice la factura. */
fun supplierName(r: EcfReceived, suppliers: List<com.vitrinapos.db.Supplier>): String =
    suppliers.firstOrNull { TaxId.digits(it.docId) == r.issuerRnc }?.name?.takeIf { it.isNotBlank() } ?: r.issuerName.ifBlank { "RNC ${TaxId.format(r.issuerRnc)}" }

/** Lo que pasa con una factura recibida en el inventario. */
private enum class InvState { PENDING, ENTERED, EXPENSE, NOT_GOODS, REJECTED }

private fun invState(r: EcfReceived, entered: com.vitrinapos.db.Purchase?): InvState = when {
    entered != null -> InvState.ENTERED
    r.inventory == EcfEntry.EXPENSE -> InvState.EXPENSE
    r.type !in EcfEntry.GOODS_TYPES -> InvState.NOT_GOODS
    r.status == "REJECTED" -> InvState.REJECTED
    else -> InvState.PENDING
}

/** Una pastilla de colores con el estado de la factura en el inventario. */
@Composable
private fun InvChip(state: InvState, purchase: com.vitrinapos.db.Purchase?, r: EcfReceived) {
    val ex = AppTheme.extra
    when (state) {
        InvState.PENDING -> Pill("Sin entrar", ex.warn, ex.warnSoft)
        InvState.ENTERED -> Pill("✓ Entró · compra #${purchase?.number ?: ""}", ex.ok, ex.okSoft)
        InvState.EXPENSE -> Pill("Gasto · ${r.expenseCategory.ifBlank { "sin categoría" }}", ex.muted, MaterialTheme.colorScheme.surfaceContainerHigh)
        InvState.NOT_GOODS -> Pill(if (r.type == 34L) "Nota de crédito" else "Nota de débito", ex.muted, MaterialTheme.colorScheme.surfaceContainerHigh)
        InvState.REJECTED -> Pill("Rechazada", ex.danger, ex.dangerSoft)
    }
}

/** La aprobación comercial y la confirmación con la DGII, en una línea corta. */
private fun answerText(r: EcfReceived): Pair<String, Int> = when {
    r.dgiiCheck == "FAILED" -> "La DGII no la confirma" to -1
    r.dgiiCheck == "PENDING" -> "Por verificar con la DGII" to 0
    r.status == "APPROVED" -> "Aprobada" to 1
    r.status == "REJECTED" -> "Rechazada" to -1
    else -> "Por aprobar" to 0
}

@Composable
private fun answerColor(k: Int) = when (k) { 1 -> AppTheme.extra.ok; -1 -> AppTheme.extra.danger; else -> AppTheme.extra.warn }

/** Botones de segmento (Todas · Sin entrar al inventario · Por aprobar). */
@Composable
private fun Segments(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, ex.line, RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, (k, label) ->
            if (i > 0) Box(Modifier.width(1.dp).height(34.dp).background(ex.line))
            val on = k == selected
            Text(
                label, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                color = if (on) ex.ok else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.background(if (on) ex.okSoft else Color.Transparent).clickable { onSelect(k) }.padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

// =============================== 1 · Facturas recibidas ===============================

@Composable
fun ReceivedInvoicesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val received by app.repo.ecfReceived.collectAsState()
    val purchases by app.repo.purchases.collectAsState()
    val entered = remember(received, purchases) { app.repo.ecfPurchases(received, purchases) }
    // Cuántas líneas trae cada una (se lee el XML fuera de la pantalla).
    // Cuántas líneas trae cada una y si son solo servicios (cada XML se lee una sola vez).
    val details = remember(received) { received.associate { r -> r.id to detailSummary(r) } }
    val suppliers by app.repo.suppliers.collectAsState()
    fun nameOf(r: EcfReceived) = supplierName(r, suppliers)
    val canBuy = app.can(Permission.PURCHASES)
    var filter by rememberSaveable { mutableStateOf("all") }
    var expenseFor by remember { mutableStateOf<EcfReceived?>(null) }
    LaunchedEffect(received.size) { EcfGoodsPreview.expenseFor?.let { e -> received.firstOrNull { it.id == e }?.let { expenseFor = it } } }
    val pending = received.filter { invState(it, entered[it.id]) == InvState.PENDING }
    val toAnswer = received.filter { it.status == "PENDING" }
    val list = when (filter) { "pending" -> pending; "answer" -> toAnswer; else -> received }
    val segments = listOf("all" to "Todas", "pending" to "Sin entrar al inventario · ${pending.size}", "answer" to "Por aprobar · ${toAnswer.size}")
    fun open(r: EcfReceived) = app.open(Screen.FiscalReceivedDetail(r.id))
    fun enter(r: EcfReceived) = app.open(Screen.EcfGoods(r.id))
    /** Todas las líneas son servicios: no es mercancía. */
    fun onlyServices(r: EcfReceived) = details[r.id]?.second == true
    val note = "Las facturas electrónicas de tus suplidores llegan solas aquí. Las que no son mercancía (luz, teléfono, reparaciones) las marcas como gasto."

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            if (wide) ScreenHeader("Facturas recibidas", onBack = { app.back() }) {
                Segments(segments, filter, { filter = it })
            } else ScreenHeader("Facturas recibidas", subtitle = "De tus suplidores · e-CF", onBack = { app.back() })
            Column(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).widthIn(max = if (wide) 1200.dp else 720.dp).align(Alignment.CenterHorizontally)
                    .padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!wide) Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("all" to "Todas", "pending" to "Sin entrar · ${pending.size}", "answer" to "Por aprobar · ${toAnswer.size}").forEach { (k, t) ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(t, fontSize = 12.5.sp, maxLines = 1, softWrap = false) })
                    }
                }
                if (list.isEmpty()) Text(
                    if (received.isEmpty()) "Todavía no llegan facturas. Llegan solas a la nube cuando un suplidor te factura con tu RNC."
                    else if (filter == "pending") "Ya entraste todas las facturas de mercancía." else "No hay facturas en este grupo.",
                    color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp),
                )
                if (wide && list.isNotEmpty()) Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                    Column(Modifier.padding(horizontal = 22.dp, vertical = 10.dp)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            @Composable fun h(t: String, m: Modifier) = Text(t, m, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                            h("Suplidor", Modifier.weight(2.4f)); h("e-CF", Modifier.weight(1.4f)); h("Fecha", Modifier.weight(0.6f)); h("Líneas", Modifier.weight(0.6f))
                            h("Total", Modifier.weight(1.3f)); h("Inventario", Modifier.weight(1.8f)); Spacer(Modifier.weight(2.3f))
                        }
                        list.forEach { r ->
                            Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                            val st = invState(r, entered[r.id])
                            Row(Modifier.fillMaxWidth().clickable { open(r) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(2.4f).padding(end = 8.dp)) {
                                    Text(nameOf(r), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("RNC ${TaxId.format(r.issuerRnc)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                                Column(Modifier.weight(1.4f)) {
                                    Text(r.encf, fontSize = 13.5.sp)
                                    val (a, k) = answerText(r)
                                    Text(a, fontSize = 11.5.sp, color = answerColor(k), fontWeight = FontWeight.Medium)
                                }
                                Text(ecfDay(r), Modifier.weight(0.6f), fontSize = 13.5.sp)
                                Text(details[r.id]?.first?.takeIf { it > 0 }?.toString() ?: "—", Modifier.weight(0.6f), fontSize = 13.5.sp)
                                Text(Money.format(r.total, sym), Modifier.weight(1.3f), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Box(Modifier.weight(1.8f)) { InvChip(st, entered[r.id], r) }
                                Row(Modifier.weight(2.3f), verticalAlignment = Alignment.CenterVertically) {
                                    when {
                                        st == InvState.PENDING && canBuy && onlyServices(r) -> TextButton(onClick = { expenseFor = r }) { Text("Es un gasto, no mercancía", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
                                        st == InvState.PENDING && canBuy -> {
                                            Button(onClick = { enter(r) }, shape = RoundedCornerShape(20.dp), contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.height(36.dp)) {
                                                Text("Entrar mercancía", fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, softWrap = false)
                                            }
                                            MoreMenu(r, onExpense = { expenseFor = r }, onOpen = { open(r) })
                                        }
                                        st == InvState.ENTERED -> TextButton(onClick = { entered[r.id]?.let { app.open(Screen.PurchaseDetail(it.id)) } }) { Text("Ver", fontWeight = FontWeight.Bold) }
                                        else -> TextButton(onClick = { open(r) }) { Text("Ver", fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!wide) list.forEach { r ->
                    val st = invState(r, entered[r.id])
                    AppCard(onClick = { open(r) }) {
                        Row(verticalAlignment = Alignment.Top) {
                            Text(nameOf(r), Modifier.weight(1f).padding(end = 8.dp), fontWeight = FontWeight.Bold)
                            Text(Money.format(r.total, sym), fontWeight = FontWeight.Bold)
                        }
                        Text("${r.encf} · ${ecfDay(r)}" + (details[r.id]?.first?.takeIf { it > 0 }?.let { " · $it\u00A0líneas" } ?: ""), fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            InvChip(st, entered[r.id], r)
                            val (a, k) = answerText(r)
                            Text(a, fontSize = 12.sp, color = answerColor(k), fontWeight = FontWeight.Medium)
                        }
                        if (st == InvState.PENDING && canBuy) {
                            if (!onlyServices(r)) Button(onClick = { enter(r) }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp), shape = RoundedCornerShape(14.dp)) {
                                Text("Entrar mercancía", fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { expenseFor = r }, modifier = Modifier.fillMaxWidth()) { Text("Es un gasto, no mercancía", fontWeight = FontWeight.Bold) }
                        }
                    }
                }
                Text(note, fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = if (wide) 4.dp else 0.dp))
            }
        }
    }
    expenseFor?.let { r -> EcfExpenseDialog(r) { expenseFor = null } }
}

@Composable
private fun MoreMenu(r: EcfReceived, onExpense: () -> Unit, onOpen: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, "Más", tint = AppTheme.extra.muted) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Es un gasto, no mercancía") }, onClick = { open = false; onExpense() })
            DropdownMenuItem(text = { Text("Ver la factura") }, onClick = { open = false; onOpen() })
        }
    }
}

/** "Es un gasto, no mercancía": se elige la categoría (sigue contando para el 606). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EcfExpenseDialog(r: EcfReceived, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val cats = Accounting.categories(app.settings)
    val text = remember(r.xml) { r.issuerName + " " + Receptor.readDetail(r.xml)?.items?.joinToString(" ") { it.name }.orEmpty() }
    var cat by remember { mutableStateOf(Accounting.suggest(text, emptyList(), cats) ?: "") }
    var busy by remember { mutableStateOf(false) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Es un gasto, no mercancía") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("La factura de ${r.issuerName.ifBlank { TaxId.format(r.issuerRnc) }} por ${Money.format(r.total, app.settings.currencySymbol)} cuenta como gasto en Contabilidad y sigue en el 606. No entra al inventario.", fontSize = 14.sp)
                Text("¿De qué es?", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    cats.forEach { c -> com.vitrinapos.ui.components.FlatFilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) }, shape = RoundedCornerShape(10.dp)) }
                }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = cat.isNotBlank() && !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.markEcfExpense(r.id, cat) }.onSuccess { app.toast("Marcada como gasto · $cat"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            }) { Text("Marcar como gasto") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDone) { Text("Cancelar") } },
    )
}

// =============================== 2 a 5 · Entrar mercancía ===============================

/** Lo que salió al entrar: para la pantalla "Listo". */
private data class Done(val purchaseId: Long, val number: Long, val products: Int, val units: Double, val created: Int, val raised: Int,
                        val credit: Boolean, val total: Long, val dueAt: Long?, val labels: List<Long>)

@Composable
fun EcfGoodsScreen(id: Long) {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val scope = rememberSafeScope()
    val received by app.repo.ecfReceived.collectAsState()
    val products by app.repo.products.collectAsState()
    val suppliers by app.repo.suppliers.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val r = received.firstOrNull { it.id == id }
    var done by remember { mutableStateOf<Done?>(null) }
    if (r == null) { Column { ScreenHeader("Entrar mercancía", onBack = { app.back() }); Text("Esta factura ya no está.", color = AppTheme.extra.muted, modifier = Modifier.padding(16.dp)) }; return }
    done?.let { DoneView(it, supplierName(r, suppliers)); return }
    val detail = remember(r.xml) { Receptor.readDetail(r.xml) }
    val already by produceState<com.vitrinapos.db.Purchase?>(null, r.purchaseId, r.inventory) { value = app.repo.ecfPurchase(r.id) }
    if (detail == null || detail.items.isEmpty()) {
        NoDetail(r); return
    }
    already?.let { pu -> AlreadyIn(r, pu); return }
    if (r.inventory == EcfEntry.EXPENSE) { AlreadyIn(r, null); return }
    val memory by produceState<Map<String, EcfEntry.Memory>?>(null, r.issuerRnc) { value = app.repo.ecfMemory(r.issuerRnc) }
    val canCatalog = app.can(Permission.CATALOG_EDIT)
    var keep by remember { mutableStateOf(s.ecfKeepMargin) }
    var margin by remember { mutableStateOf(s.ecfNewMargin) }
    var lines by remember { mutableStateOf<List<EcfEntry.Line>?>(null) }
    LaunchedEffect(memory, products.isNotEmpty()) {
        val m = memory ?: return@LaunchedEffect
        if (lines != null) return@LaunchedEffect
        lines = withContext(app.platform.io) {
            EcfEntry.plan(detail, r.total - r.tax, r.issuerRnc, products, m, s, keep, margin) { item -> guessCategory(item.name, categories, products) }
        }
    }
    val ecfPayable by produceState(false, r.id) { value = withContext(app.platform.io) { app.repo.db.payableQueries.byReceived(r.id).executeAsList().isNotEmpty() } }
    var payment by remember { mutableStateOf(if (detail.credit) PaymentMethods.CREDIT else PaymentMethods.CASH) }
    LaunchedEffect(ecfPayable) { if (ecfPayable) payment = PaymentMethods.CREDIT }
    val issued = EcfEntry.issuedAt(r.issuedOn) ?: r.receivedAt
    var dueAt by remember { mutableStateOf(com.vitrinapos.data.Payables.parseEcfDate(detail.dueDate) ?: (Time.addDays(Time.startOfDay(issued), 30) + 86_399_000L)) }
    var chooserFor by remember { mutableStateOf<Int?>(null) }
    var newFor by remember { mutableStateOf<Int?>(null) }
    var packFor by remember { mutableStateOf<Int?>(null) }
    var dueDialog by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val supplierSaved = suppliers.any { TaxId.digits(it.docId) == r.issuerRnc }
    val shownName = supplierName(r, suppliers)
    val ls = lines
    com.vitrinapos.ui.components.TrackUnsaved(ls != null && !saving)

    fun update(i: Int, f: (EcfEntry.Line) -> EcfEntry.Line) { lines = lines?.toMutableList()?.also { it[i] = f(it[i]) } }
    fun repriced(l: EcfEntry.Line, force: Boolean = false) = EcfEntry.repriceLine(l, s, keep, margin, force)

    fun submit() {
        val cur = lines ?: return
        val pending = cur.count { it.pending }
        if (pending > 0) {
            val sim = cur.count { it.kind == EcfEntry.Kind.SIMILAR && !it.confirmed }
            app.toast(if (sim > 0) "Confirma primero ${if (sim == 1) "el parecido" else "los $sim parecidos"}: Sí, es este o Elegir otro" else "Di cuántas unidades trae cada empaque marcado con ?")
            filter = if (sim > 0) "similar" else "pending"; showAll = true
            return
        }
        if (!canCatalog && cur.any { it.kind == EcfEntry.Kind.NEW && it.product == null }) {
            app.toast("Para crear productos nuevos necesitas el permiso Crear y editar productos"); return
        }
        val out = EcfEntry.toLines(cur)?.let { l -> if (canCatalog) l else l.map { it.copy(price = null) } } ?: return
        if (saving) return
        saving = true
        scope.launch {
            runCatching {
                val pid = app.repo.enterEcfGoods(r.id, out, payment, if (payment == PaymentMethods.CREDIT) dueAt else null)
                if (app.can(Permission.SETTINGS) && (keep != s.ecfKeepMargin || margin != s.ecfNewMargin))
                    runCatching { app.repo.saveSettings(app.repo.currentSettings().copy(ecfKeepMargin = keep, ecfNewMargin = margin)) }
                val pu = app.repo.purchaseById(pid)
                val inLines = cur.filter { it.kind != EcfEntry.Kind.SKIP }
                val raisedIds = inLines.filter { it.product != null && (it.price ?: 0) > it.product!!.price }.mapNotNull { it.product?.id }
                val newNames = inLines.filter { it.product == null }.mapNotNull { it.newProduct?.name }
                val now = app.repo.products.value
                val createdIds = newNames.mapNotNull { n -> now.lastOrNull { it.name == n }?.id }
                Done(pid, pu?.number ?: 0, inLines.size, inLines.sumOf { it.units }, newNames.size, raisedIds.size, payment == PaymentMethods.CREDIT,
                    r.total, if (payment == PaymentMethods.CREDIT) dueAt else null, (createdIds + raisedIds).distinct())
            }.onSuccess { done = it }.onFailure { saving = false; app.toast(it.message ?: "No se pudo entrar la mercancía") }
        }
    }

    LaunchedEffect(ls != null) {
        if (ls == null) return@LaunchedEffect
        if (EcfGoodsPreview.showAll) showAll = true
        EcfGoodsPreview.chooserLine?.let { chooserFor = it }
        if (EcfGoodsPreview.autoEnter) {
            lines = ls.map { if (it.kind == EcfEntry.Kind.SIMILAR) repriced(it.copy(confirmed = true, via = "confirmado")) else it }
            submit()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            val sub = listOf(shownName, "RNC ${TaxId.format(r.issuerRnc)}", "e-CF ${r.encf}", ecfDay(r)).joinToString(" · ") +
                if (supplierSaved) " · suplidor ya guardado" else " · suplidor nuevo: se guarda con su RNC"
            ScreenHeader("Entrar mercancía", subtitle = if (wide) sub else null, onBack = { app.back() }) {
                Text("${detail.items.size} líneas", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(end = 6.dp))
            }
            if (ls == null) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)); return@Column }
            val have = ls.count { it.kind == EcfEntry.Kind.SAME || it.kind == EcfEntry.Kind.REMEMBERED || (it.kind == EcfEntry.Kind.SIMILAR && it.confirmed) }
            val similar = ls.count { it.kind == EcfEntry.Kind.SIMILAR && !it.confirmed }
            val created = ls.count { it.kind == EcfEntry.Kind.NEW && it.product == null }
            val entering = ls.count { it.kind != EcfEntry.Kind.SKIP }
            val nextNumber = remember(app.repo.purchases.value.size) { (app.repo.purchases.value.maxOfOrNull { it.number } ?: 0) + 1 }
            val warnDgii = r.dgiiCheck == "PENDING" || r.dgiiCheck == "FAILED"
            if (wide) Column(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).widthIn(max = 1240.dp).align(Alignment.CenterHorizontally).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (warnDgii) DgiiWarning(r)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Kpi("Ya los tengo", have.toString(), "mismo código o ya usados antes", null, Modifier.weight(1f)) { filter = null }
                    Kpi("Parecidos", similar.toString(), if (similar == 0) "ninguno por confirmar" else "confírmalos", 1, Modifier.weight(1f), filter == "similar") { filter = if (filter == "similar") null else "similar"; showAll = true }
                    Kpi("Nuevos", created.toString(), "se crean", 2, Modifier.weight(1f), filter == "new") { filter = if (filter == "new") null else "new"; showAll = true }
                    Kpi("Total factura", wholeMoney(r.total, sym), "${s.taxName} ${wholeMoney(r.tax, sym)}", null, Modifier.weight(1f)) {}
                }
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                    Column(Modifier.padding(horizontal = 22.dp, vertical = 8.dp)) {
                        TableHeader()
                        val shown = ls.withIndex().filter { (_, l) -> lineFilter(l, filter) }
                        val visible = if (showAll || filter != null) shown else shown.take(6)
                        visible.forEach { (i, l) ->
                            Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                            DeskRow(l, sym, canCatalog, s.pricesIncludeTax, s.taxRate, margin,
                                onConfirm = { update(i) { repriced(it.copy(confirmed = true, via = "confirmado")) } }, onChoose = { chooserFor = i }, onNew = { newFor = i }, onPack = { packFor = i },
                                onPrice = { p -> update(i) { it.copy(price = p, priceTouched = true, newProduct = it.newProduct?.let { n -> n.copy(price = p ?: n.price) }) } })
                        }
                        if (filter != null && shown.isEmpty()) Text("No hay líneas en este grupo.", color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 12.dp))
                        if (shown.size > visible.size || filter != null) Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (filter == null) {
                                Text("… ${shown.size - visible.size} líneas más · ", fontSize = 13.sp, color = AppTheme.extra.muted)
                                Text("Ver todas", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { showAll = true })
                            } else Text("Ver todas las líneas", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { filter = null; showAll = true })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PricesCard(keep, margin, canCatalog, Modifier.weight(1f), onKeep = { keep = it; lines = lines?.let { l -> EcfEntry.reprice(l, s, it, margin) } },
                        onMargin = { m -> margin = m; lines = lines?.let { l -> EcfEntry.reprice(l, s, keep, m) } })
                    PaymentCard(payment, dueAt, ecfPayable, Modifier.weight(1f), onPayment = { payment = it }, onDue = { dueDialog = true })
                    AppCard(Modifier.weight(1f), padding = PaddingValues(16.dp)) {
                        Text("Se crea la compra #$nextNumber con su NCF para el 606", fontSize = 13.sp, color = AppTheme.extra.muted)
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { submit() }, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp), shape = RoundedCornerShape(23.dp)) {
                            Text(if (saving) "Entrando…" else "Entrar $entering ${if (entering == 1) "producto" else "productos"} al inventario", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        }
                    }
                }
            } else {
                // En el celular: una tarjeta por línea, primero lo que hay que confirmar.
                val order = remember(ls.map { it.kind }) {
                    ls.indices.sortedBy { i -> val l = ls[i]; when { l.kind == EcfEntry.Kind.SIMILAR -> 0; l.packQty == null -> 1; l.kind == EcfEntry.Kind.NEW -> 3; l.kind == EcfEntry.Kind.SKIP -> 4; else -> 2 } }
                }
                Column(
                    Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).widthIn(max = 720.dp).align(Alignment.CenterHorizontally).padding(horizontal = 14.dp).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AppCard(padding = PaddingValues(14.dp)) {
                        Text(shownName, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("${r.encf} · ${Money.format(r.total, sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
                        if (!supplierSaved) Text("Suplidor nuevo: se guarda con su RNC", fontSize = 12.sp, color = AppTheme.extra.muted)
                        FlowRowChips(have, similar, created)
                    }
                    if (warnDgii) DgiiWarning(r)
                    order.forEach { i ->
                        val l = ls[i]
                        PhoneCard(l, sym, canCatalog, s.pricesIncludeTax, s.taxRate, margin,
                            onConfirm = { update(i) { repriced(it.copy(confirmed = true, via = "confirmado")) } }, onChoose = { chooserFor = i }, onNew = { newFor = i }, onPack = { packFor = i },
                            onPrice = { p -> update(i) { it.copy(price = p, priceTouched = true, newProduct = it.newProduct?.let { n -> n.copy(price = p ?: n.price) }) } })
                    }
                    PricesCard(keep, margin, canCatalog, Modifier.fillMaxWidth(), onKeep = { keep = it; lines = lines?.let { l -> EcfEntry.reprice(l, s, it, margin) } },
                        onMargin = { m -> margin = m; lines = lines?.let { l -> EcfEntry.reprice(l, s, keep, m) } })
                    PaymentCard(payment, dueAt, ecfPayable, Modifier.fillMaxWidth(), onPayment = { payment = it }, onDue = { dueDialog = true })
                    Text("Se crea la compra #$nextNumber con su NCF para el 606.", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 4.dp))
                }
                Surface(color = MaterialTheme.colorScheme.background) {
                    Button(onClick = { submit() }, enabled = !saving, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).height(52.dp), shape = RoundedCornerShape(16.dp)) {
                        Text(if (saving) "Entrando…" else "Entrar $entering ${if (entering == 1) "producto" else "productos"}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
            }
        }
        val wideNow = maxWidth >= 840.dp
        chooserFor?.let { i ->
            val l = lines?.getOrNull(i)
            if (l == null) chooserFor = null
            else ChooserHost(wideNow, onDismiss = { chooserFor = null }) {
                ChooserContent(l, r, products, canCatalog, onBack = { chooserFor = null },
                    onPick = { p, q, remember ->
                        update(i) { repriced(it.copy(kind = if (it.kind == EcfEntry.Kind.SKIP || it.kind == EcfEntry.Kind.NEW) EcfEntry.Kind.SIMILAR else it.kind, product = p, confirmed = true,
                            packQty = q, remember = remember, newProduct = null, via = "lo elegiste", priceTouched = false), force = true) }
                        chooserFor = null
                    },
                    onCreate = { q, remember ->
                        update(i) { cur ->
                            val n = EcfEntry.newProductFor(cur.item, detail, s, guessCategory(cur.item.name, categories, products), 0)
                            repriced(cur.copy(kind = EcfEntry.Kind.NEW, product = null, confirmed = true, packQty = q, remember = remember, newProduct = n, via = "nuevo", priceTouched = false), force = true)
                        }
                        chooserFor = null; newFor = i
                    },
                    onSkip = { update(i) { it.copy(kind = EcfEntry.Kind.SKIP, product = null, newProduct = null, packQty = it.packQty ?: 1.0, via = "no entra al inventario") }; chooserFor = null },
                )
            }
        }
        newFor?.let { i ->
            val l = lines?.getOrNull(i)
            val n = l?.newProduct
            if (l == null || n == null) newFor = null
            else NewProductDialog(n, l, categories, onDismiss = { newFor = null }, onChoose = { newFor = null; chooserFor = i }) { np ->
                update(i) { val x = it.copy(newProduct = np.copy(price = it.price ?: np.price)); if (!x.priceTouched) repriced(x, true) else x }
                newFor = null
            }
        }
        packFor?.let { i ->
            val l = lines?.getOrNull(i)
            if (l == null) packFor = null
            else PackDialog(l, onDismiss = { packFor = null }) { name, q, rem ->
                update(i) { repriced(it.copy(packName = name, packQty = q, remember = rem || it.remember)) }
                packFor = null
            }
        }
        if (dueDialog) DueDialog(issued, dueAt, onDismiss = { dueDialog = false }) { dueAt = it; dueDialog = false }
    }
}

private fun lineFilter(l: EcfEntry.Line, f: String?) = when (f) {
    "similar" -> l.kind == EcfEntry.Kind.SIMILAR && !l.confirmed
    "new" -> l.kind == EcfEntry.Kind.NEW && l.product == null
    "pending" -> l.pending
    else -> true
}

/** La categoría de un producto nuevo: la que se llama como lo que dice la factura, o la del producto más parecido. */
private fun guessCategory(name: String, categories: List<com.vitrinapos.db.Category>, products: List<Product>): Long? {
    val words = EcfEntry.tokens(name).filter { it.length >= 4 && it.none(Char::isDigit) }
    categories.firstOrNull { c -> EcfEntry.tokens(c.name).any { t -> words.any { w -> t.startsWith(w.take(5)) || w.startsWith(t.take(5)) } } }?.let { return it.id }
    return products.filter { it.categoryId != null }.map { it to EcfEntry.similarity(name, it.name) }.filter { it.second >= 0.3 }.maxByOrNull { it.second }?.first?.categoryId
}

@Composable
private fun FlowRowChips(have: Int, similar: Int, created: Int) {
    val ex = AppTheme.extra
    val (ifg, ibg) = infoColors()
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Pill("$have los tengo", ex.ok, ex.okSoft)
        Pill("$similar ${if (similar == 1) "parecido" else "parecidos"}", ex.warn, ex.warnSoft)
        Pill("$created ${if (created == 1) "nuevo" else "nuevos"}", ifg, ibg)
    }
}

@Composable
private fun DgiiWarning(r: EcfReceived) {
    val bad = r.dgiiCheck == "FAILED"
    AppCard(color = if (bad) AppTheme.extra.dangerSoft else AppTheme.extra.warnSoft) {
        Text(if (bad) "La DGII no confirma esta factura" else "Todavía por verificar con la DGII", fontWeight = FontWeight.Bold, color = if (bad) AppTheme.extra.danger else AppTheme.extra.warn)
        Text("La mercancía puede entrar, pero la compra entra al 606 cuando la DGII la confirme (o la aceptes de todos modos). Revísala con el suplidor antes de pagarla.", fontSize = 13.sp)
    }
}

/** Una tarjeta de arriba: Ya los tengo, Parecidos (ámbar), Nuevos (azul) o el total. */
@Composable
private fun Kpi(title: String, value: String, sub: String, tone: Int?, modifier: Modifier, selected: Boolean = false, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val (ifg, ibg) = infoColors()
    val (fg, bg, border) = when (tone) {
        1 -> Triple(ex.warn, ex.warnSoft, ex.warn.copy(alpha = 0.35f))
        2 -> Triple(ifg, ibg, ifg.copy(alpha = 0.3f))
        else -> Triple(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.surface, ex.line)
    }
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp), color = bg, border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) fg else border)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(title, fontSize = 13.sp, color = if (tone == null) ex.muted else fg.copy(alpha = 0.85f))
            com.vitrinapos.ui.components.FitText(value, 28.sp, Modifier.fillMaxWidth(), fontWeight = FontWeight.ExtraBold, color = fg, minSize = 18.sp)
            Text(sub, fontSize = 12.5.sp, color = if (tone == null) ex.muted else fg.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val W_TEXT = 2.7f
private val W_PACK = 1.1f
private val W_IN = 0.85f
private val W_COST = 1.15f
private val W_PROD = 2.5f
private val W_PRICE = 1.1f

@Composable
private fun TableHeader() {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun h(t: String, w: Float) = Text(t, Modifier.weight(w), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
        h("Lo que dice la factura", W_TEXT); h("Viene en", W_PACK); h("Entra", W_IN); h("Costo und", W_COST); h("Producto en Vitrina", W_PROD); h("Precio venta", W_PRICE)
    }
}

/** "cód. 7460123400089 · 10 × RD$1,140.00" o "sin código · 4 × RD$3,144.00". */
private fun itemSub(i: Receptor.Item, sym: String): String {
    val code = i.codes.firstOrNull()?.second
    val price = Math.round(i.unitPrice * 100)
    return (if (code != null) "cód. $code" else "sin código") + " · ${i.qty.fmtQty()} × ${Money.format(price, sym)}"
}

/** Unidades que entran: "50 und". */
private fun unitsText(l: EcfEntry.Line): String {
    if (l.kind == EcfEntry.Kind.SKIP) return "—"
    if (l.packQty == null) return "?"
    val unit = l.product?.unit ?: l.newProduct?.unit ?: "und"
    return "${l.units.fmtQty()} $unit"
}

@Composable
private fun CostCell(l: EcfEntry.Line, sym: String, modifier: Modifier) {
    Column(modifier) {
        if (l.kind == EcfEntry.Kind.SKIP || l.packQty == null) { Text("—", fontSize = 14.sp, color = AppTheme.extra.muted); return@Column }
        Text(Money.format(l.unitCost, sym), fontSize = 14.sp)
        if (l.trend != 0) Text("antes ${Money.plain(l.oldCost).removeSuffix(".00")} ${if (l.trend > 0) "▲" else "▼"}", fontSize = 12.sp, fontWeight = FontWeight.Bold,
            color = if (l.trend > 0) AppTheme.extra.danger else AppTheme.extra.ok)
    }
}

/** El producto de Vitrina: ✓ verde, ≈ ámbar (con Sí, es este · Elegir otro), Nuevo azul (con categoría e ITBIS · Cambiar). */
@Composable
private fun ProductCell(l: EcfEntry.Line, canCatalog: Boolean, modifier: Modifier, onConfirm: () -> Unit, onChoose: () -> Unit, onNew: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val (ifg, ibg) = infoColors()
    val primary = MaterialTheme.colorScheme.primary
    Column(modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        when {
            l.kind == EcfEntry.Kind.SKIP -> {
                Pill("No entra al inventario", ex.muted, MaterialTheme.colorScheme.surfaceContainerHigh)
                LinkLine(l.via, "Cambiar", onChoose)
            }
            l.kind == EcfEntry.Kind.SIMILAR && !l.confirmed -> {
                Pill("≈ ${l.product?.fullName ?: ""}", ex.warn, ex.warnSoft)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sí, es este", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primary, modifier = Modifier.clickable(onClick = onConfirm))
                    Text(" · ", fontSize = 13.sp, color = ex.muted)
                    Text("Elegir otro", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primary, modifier = Modifier.clickable(onClick = onChoose))
                }
            }
            l.product == null && l.newProduct != null -> {
                Pill("Nuevo · se crea", ifg, ibg)
                val n = l.newProduct ?: return@Column
                val cat = app.repo.categories.value.firstOrNull { it.id == n.categoryId }?.name ?: "Sin categoría"
                val rate = Itbis.label(Itbis.lineRate(n.taxable, n.rate, app.settings.taxRate))
                LinkLine("$cat · $rate", if (canCatalog) "Cambiar" else "Elegir", if (canCatalog) onNew else onChoose)
            }
            else -> {
                Pill("✓ ${l.product?.fullName ?: ""}", ex.ok, ex.okSoft)
                LinkLine(l.via, "Cambiar", onChoose)
            }
        }
    }
}

@Composable
private fun LinkLine(text: String, link: String, onClick: () -> Unit, wrap: Boolean = false) {
    // En el celular el texto entero (que puede ocupar dos líneas) abre "Cambiar".
    if (wrap) {
        val primary = MaterialTheme.colorScheme.primary
        Text(buildAnnotatedString {
            append("$text · ")
            withStyle(SpanStyle(color = primary, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)) { append(link) }
        }, fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.clickable(onClick = onClick))
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (wrap) Text(text, fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f, fill = false))
        else Text(text, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text(" · ", fontSize = 12.sp, color = AppTheme.extra.muted)
        Text(link, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable(onClick = onClick))
    }
}

/** La casilla del precio de venta (en pesos enteros), con "ganas N %". */
@Composable
private fun PriceField(l: EcfEntry.Line, enabled: Boolean, included: Boolean, business: Double, margin: Int, wide: Boolean, onPrice: (Long?) -> Unit) {
    val ex = AppTheme.extra
    val price = l.price ?: 0
    var text by remember(l.item.line) { mutableStateOf(if (price > 0) Money.toInput(price) else "") }
    LaunchedEffect(l.price) { if (Money.parse(text) != l.price) text = l.price?.takeIf { it > 0 }?.let { Money.toInput(it) } ?: "" }
    val rate = l.product?.let { Itbis.lineRate(it.taxable == 1L, it.taxRate, business) } ?: l.newProduct?.let { Itbis.lineRate(it.taxable, it.rate, business) } ?: 0.0
    val gain = EcfEntry.gainPct(price, l.unitCost, rate, included)
    Column(horizontalAlignment = if (wide) Alignment.Start else Alignment.End) {
        Box(
            Modifier.width(if (wide) 96.dp else 112.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, ex.line, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            BasicTextField(
                text, { v -> text = v.filter { it.isDigit() || it == '.' }.take(9); onPrice(Money.parse(text)) }, enabled = enabled, singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                decorationBox = { inner -> Row(verticalAlignment = Alignment.CenterVertically) { if (!wide) Text("RD$ ", fontSize = 15.sp, fontWeight = FontWeight.Bold); Box { inner() } } },
            )
        }
        if (wide && l.kind != EcfEntry.Kind.SKIP && l.packQty != null) {
            val isNew = l.product == null
            val t = when {
                gain == null -> ""
                gain < 0 -> "pierdes ${(-gain).toInt()} %"
                isNew && !l.priceTouched -> "con tu margen $margin %"
                else -> "ganas ${gain.toInt()} %"
            }
            if (t.isNotEmpty()) Text(t, fontSize = 12.sp, color = if ((gain ?: 0.0) < 0) ex.danger else ex.muted, modifier = Modifier.padding(top = 2.dp))
            val old = l.product?.price
            if (old != null && price > 0 && price != old) Text("antes ${Money.plain(old).removeSuffix(".00")}", fontSize = 11.5.sp, color = ex.muted)
        }
    }
}

@Composable
private fun DeskRow(
    l: EcfEntry.Line, sym: String, canCatalog: Boolean, included: Boolean, business: Double, margin: Int,
    onConfirm: () -> Unit, onChoose: () -> Unit, onNew: () -> Unit, onPack: () -> Unit, onPrice: (Long?) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(W_TEXT).padding(end = 10.dp)) {
            Text(l.item.name.uppercase(), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(itemSub(l.item, sym), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.weight(W_PACK).padding(end = 6.dp)) {
            if (l.kind == EcfEntry.Kind.SKIP) Text("—", fontSize = 14.sp, color = AppTheme.extra.muted)
            else if (l.packQty == null) Text("${l.packName} de ?", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.warn,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(AppTheme.extra.warnSoft).clickable(onClick = onPack).padding(horizontal = 8.dp, vertical = 4.dp))
            else Text(EcfEntry.packText(l.packName, l.packQty), fontSize = 14.sp, modifier = Modifier.clickable(onClick = onPack))
        }
        Text(unitsText(l), Modifier.weight(W_IN), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        CostCell(l, sym, Modifier.weight(W_COST))
        ProductCell(l, canCatalog, Modifier.weight(W_PROD), onConfirm, onChoose, onNew)
        Box(Modifier.weight(W_PRICE)) {
            if (l.kind != EcfEntry.Kind.SKIP) PriceField(l, canCatalog, included, business, margin, true, onPrice)
        }
    }
}

@Composable
private fun PhoneCard(
    l: EcfEntry.Line, sym: String, canCatalog: Boolean, included: Boolean, business: Double, margin: Int,
    onConfirm: () -> Unit, onChoose: () -> Unit, onNew: () -> Unit, onPack: () -> Unit, onPrice: (Long?) -> Unit,
) {
    val ex = AppTheme.extra
    val (ifg, ibg) = infoColors()
    AppCard(padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(l.item.name.uppercase(), Modifier.weight(1f).padding(end = 8.dp), fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
            when {
                l.kind == EcfEntry.Kind.SKIP -> Pill("No entra", ex.muted, MaterialTheme.colorScheme.surfaceContainerHigh)
                l.kind == EcfEntry.Kind.SIMILAR && !l.confirmed -> Pill("≈ Parecido", ex.warn, ex.warnSoft)
                l.product == null -> Pill("Nuevo", ifg, ibg)
                else -> Pill("✓ Lo tengo", ex.ok, ex.okSoft)
            }
        }
        if (l.kind != EcfEntry.Kind.SKIP) {
            val line = buildAnnotatedString {
                if (l.packQty == null) withStyle(SpanStyle(color = ex.warn, fontWeight = FontWeight.Bold)) { append("${l.packName} de ? (toca para decir cuántas trae)") }
                else {
                    append(EcfEntry.packText(l.packName, l.packQty)); append(" → entran ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(unitsText(l)) }
                    append(" · costo ${Money.format(l.unitCost, sym).removeSuffix(".00")}")
                    if (l.trend != 0) withStyle(SpanStyle(color = if (l.trend > 0) ex.danger else ex.ok, fontWeight = FontWeight.Bold)) {
                        append(" antes\u00A0${Money.plain(l.oldCost).removeSuffix(".00")}\u00A0${if (l.trend > 0) "▲" else "▼"}")
                    }
                }
            }
            Text(line, fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 3.dp).clickable(onClick = onPack))
        } else Text(l.via, fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 3.dp))
        when {
            l.kind == EcfEntry.Kind.SKIP -> TextButton(onClick = onChoose, contentPadding = PaddingValues(0.dp)) { Text("Cambiar", fontWeight = FontWeight.Bold) }
            l.kind == EcfEntry.Kind.SIMILAR && !l.confirmed -> {
                Text(buildAnnotatedString { append("¿Es "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(l.product?.fullName ?: "") }; append("?") },
                    fontSize = 13.5.sp, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onConfirm, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(14.dp)) { Text("Sí, es este", fontWeight = FontWeight.Bold) }
                    OutlinedButton(onClick = onChoose, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(14.dp)) { Text("Elegir otro", fontWeight = FontWeight.Bold) }
                }
            }
            else -> {
                val n = l.newProduct
                val p = l.product
                if (p != null) LinkLine(p.fullName + " · " + l.via, "Cambiar", onChoose, wrap = true)
                else if (n != null) {
                    val app = LocalAppState.current
                    val cat = app.repo.categories.value.firstOrNull { it.id == n.categoryId }?.name ?: "Sin categoría"
                    LinkLine("${n.name} · $cat · ${Itbis.label(Itbis.lineRate(n.taxable, n.rate, business))}", if (canCatalog) "Cambiar" else "Elegir", if (canCatalog) onNew else onChoose, wrap = true)
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val rate = l.product?.let { Itbis.lineRate(it.taxable == 1L, it.taxRate, business) } ?: n?.let { Itbis.lineRate(it.taxable, it.rate, business) } ?: 0.0
                    val gain = EcfEntry.gainPct(l.price ?: 0, l.unitCost, rate, included)
                    Column(Modifier.weight(1f)) {
                        Text(if (l.product == null && !l.priceTouched) "Precio (margen $margin %)" else "Precio de venta", fontSize = 14.sp)
                        if (gain != null && l.packQty != null) Text(if (gain < 0) "pierdes ${(-gain).toInt()} %" else "ganas ${gain.toInt()} %" +
                            (l.product?.price?.takeIf { it != l.price && (l.price ?: 0) > 0 }?.let { " · antes ${Money.plain(it).removeSuffix(".00")}" } ?: ""),
                            fontSize = 12.sp, color = if (gain < 0) ex.danger else ex.muted)
                    }
                    PriceField(l, canCatalog, included, business, margin, false, onPrice)
                }
            }
        }
    }
}

@Composable
private fun PricesCard(keep: Boolean, margin: Int, enabled: Boolean, modifier: Modifier, onKeep: (Boolean) -> Unit, onMargin: (Int) -> Unit) {
    AppCard(modifier, padding = PaddingValues(16.dp)) {
        Text("Precios", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Si el costo subió, subir el precio para ganar lo mismo", Modifier.weight(1f).padding(end = 10.dp), fontSize = 14.sp)
            Switch(keep, onKeep, enabled = enabled)
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Margen para los nuevos", Modifier.weight(1f), fontSize = 14.sp)
            var text by remember { mutableStateOf(margin.toString()) }
            Box(Modifier.width(64.dp).clip(RoundedCornerShape(10.dp)).border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 6.dp)) {
                BasicTextField(text, { v -> text = v.filter(Char::isDigit).take(3); text.toIntOrNull()?.let(onMargin) }, enabled = enabled, singleLine = true,
                    textStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Text(" %", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PaymentCard(payment: String, dueAt: Long, locked: Boolean, modifier: Modifier, onPayment: (String) -> Unit, onDue: () -> Unit) {
    AppCard(modifier, padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cómo se pagó", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(end = 10.dp))
            Segments(listOf(PaymentMethods.CASH to "Contado", PaymentMethods.CREDIT to "A crédito"), payment, { if (!locked) onPayment(it) })
        }
        Spacer(Modifier.height(8.dp))
        if (payment == PaymentMethods.CREDIT) Text(
            buildAnnotatedString {
                append("Vence el ${dayMonth(dueAt)} · ")
                append(if (locked) "ya está en " else "entra en ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Por pagar") }
            },
            fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.clickable(enabled = !locked, onClick = onDue),
        ) else Text("Ya la pagaste: no queda nada por pagar.", fontSize = 13.sp, color = AppTheme.extra.muted)
        if (locked) Text("La factura llegó a crédito: se paga en Por pagar.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

// =============================== 4 · Elegir el producto ===============================

@Composable
private fun ChooserHost(wide: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (wide) Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.background, modifier = Modifier.width(560.dp).heightIn(max = 820.dp)) {
            Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    } else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun ChooserContent(
    l: EcfEntry.Line, r: EcfReceived, products: List<Product>, canCatalog: Boolean, onBack: () -> Unit,
    onPick: (Product, Double, Boolean) -> Unit, onCreate: (Double, Boolean) -> Unit, onSkip: () -> Unit,
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    var query by remember { mutableStateOf(EcfGoodsPreview.chooserQuery) }
    var qty by remember { mutableStateOf((l.packQty ?: 0.0).takeIf { it > 0 }?.fmtQty() ?: "") }
    var keepIt by remember { mutableStateOf(true) }
    val factor = qty.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }
    val pickable = products.filter { it.active == 1L && it.isService == 0L && it.serialized == 0L }
    val results = remember(query, products) {
        if (query.isBlank()) (l.candidates.ifEmpty { pickable.map { it to EcfEntry.similarity(l.item.name, it.fullName) }.filter { it.second > 0.25 }.sortedByDescending { it.second }.map { it.first } }).take(6)
        else pickable.filter { it.matches(query) }.sortedByDescending { EcfEntry.similarity(l.item.name, it.fullName) }.take(8)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
        Text("Elegir el producto", fontWeight = FontWeight.Bold, fontSize = 20.sp)
    }
    Surface(shape = RoundedCornerShape(16.dp), color = ex.warnSoft, border = BorderStroke(1.dp, ex.warn.copy(alpha = 0.3f))) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text("La factura dice", fontSize = 12.5.sp, color = ex.muted)
            Text(l.item.name.uppercase(), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            Text("${EcfEntry.packText(l.packName, l.packQty)} · ${Money.format(Math.round(l.item.unitPrice * 100), sym)}" + if (l.item.qty != 1.0) " · vienen ${l.item.qty.fmtQty()}" else "", fontSize = 13.sp)
        }
    }
    SearchBox(query, { query = it }, "Buscar en mi catálogo", Modifier.fillMaxWidth())
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
            if (results.isEmpty()) Text(if (query.isBlank()) "Busca el producto por su nombre o su código." else "No hay productos con \"$query\".", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(vertical = 10.dp))
            results.forEachIndexed { i, p ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                Row(Modifier.fillMaxWidth().clickable(enabled = factor != null) { onPick(p, factor ?: 1.0, keepIt) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("${wholeMoney(p.price, sym)} · tengo ${p.stock.fmtQty()}", fontSize = 12.sp, color = ex.muted, fontWeight = FontWeight.SemiBold)
                    }
                    Text("Elegir", fontWeight = FontWeight.Bold, color = if (factor != null) MaterialTheme.colorScheme.primary else ex.muted, fontSize = 14.sp)
                }
            }
            if (canCatalog) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                Column(Modifier.fillMaxWidth().clickable(enabled = factor != null) { onCreate(factor ?: 1.0, keepIt) }.padding(vertical = 10.dp)) {
                    Text("+ Crear producto nuevo", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text("con el nombre, ITBIS y unidad de la factura", fontSize = 12.sp, color = ex.muted, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    AppCard(padding = PaddingValues(16.dp)) {
        Text("¿Cuántas unidades trae?", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("1 ${l.packName.lowercase().ifBlank { "empaque" }} =", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Box(Modifier.width(96.dp).clip(RoundedCornerShape(10.dp)).border(1.5.dp, if (factor == null) ex.warn else ex.line, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                BasicTextField(qty, { v -> qty = v.filter { it.isDigit() || it == '.' }.take(6) }, singleLine = true,
                    textStyle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            Text("unidades", fontSize = 14.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        }
        if (factor == null) Text("Escribe cuántas unidades trae para poder elegir.", fontSize = 12.sp, color = ex.warn, modifier = Modifier.padding(top = 4.dp))
    }
    Surface(shape = RoundedCornerShape(16.dp), color = ex.okSoft, border = BorderStroke(1.dp, ex.ok.copy(alpha = 0.25f))) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text("Recordar para la próxima", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("Cuando este suplidor mande \"${l.item.name.uppercase()}\" se usará este producto solo.", fontSize = 12.5.sp)
            }
            Switch(keepIt, { keepIt = it })
        }
    }
    TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) { Text("No entra al inventario (flete, algo para el negocio)", color = ex.muted, textAlign = TextAlign.Center) }
}

/** Cambiar el producto nuevo: nombre, código, categoría, ITBIS y unidad. */
@Composable
private fun NewProductDialog(n: EcfNewProduct, l: EcfEntry.Line, categories: List<com.vitrinapos.db.Category>, onDismiss: () -> Unit, onChoose: () -> Unit, onSave: (EcfNewProduct) -> Unit) {
    val app = LocalAppState.current
    var name by remember { mutableStateOf(n.name) }
    var code by remember { mutableStateOf(n.code) }
    var cat by remember { mutableStateOf(categories.firstOrNull { it.id == n.categoryId }) }
    val business = app.settings.taxRate
    var choice by remember { mutableStateOf(Itbis.choiceOf(n.taxable, n.rate, business)) }
    var unit by remember { mutableStateOf(n.unit) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Producto nuevo") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("La factura dice: ${l.item.name.uppercase()}", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextInput(name, { name = it.take(80) }, "Nombre *")
                TextInput(code, { code = it.trim().take(40) }, "Código de barras", placeholder = "Vacío: se asigna uno para su etiqueta")
                ProductCategoryField(cat?.id, { cat = it })
                Text(app.settings.taxName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Itbis.Choice.entries.forEach { c -> com.vitrinapos.ui.components.FlatFilterChip(selected = choice == c, onClick = { choice = c }, label = { Text(c.title) }, shape = RoundedCornerShape(10.dp)) }
                }
                Text("Se vende por", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("und", "lb", "kg", "lt", "gal").forEach { u -> com.vitrinapos.ui.components.FlatFilterChip(selected = unit == u, onClick = { unit = u }, label = { Text(com.vitrinapos.data.Scale.unitName(u)) }, shape = RoundedCornerShape(10.dp)) }
                }
                TextButton(onClick = onChoose) { Text("Mejor elijo uno que ya tengo") }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = name.isNotBlank(), onClick = {
                val (taxable, rate) = Itbis.draftOf(choice)
                onSave(n.copy(name = name.trim(), code = code.trim(), categoryId = cat?.id, taxable = taxable, rate = Itbis.stored(rate.takeIf { taxable }, business), unit = unit))
            }) { Text("Listo") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** "¿Cuántas unidades trae?" desde la columna "Viene en". */
@Composable
private fun PackDialog(l: EcfEntry.Line, onDismiss: () -> Unit, onSave: (String, Double, Boolean) -> Unit) {
    var name by remember { mutableStateOf(l.packName.ifBlank { "Caja" }) }
    var qty by remember { mutableStateOf(l.packQty?.fmtQty() ?: "") }
    var keepIt by remember { mutableStateOf(true) }
    val q = qty.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Cuántas unidades trae?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(l.item.name.uppercase(), fontWeight = FontWeight.Bold)
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Unidad", "Caja", "Fardo", "Paquete", "Docena", "Saco").forEach { p ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = name == p, onClick = { name = p; if (p == "Unidad") qty = "1"; if (p == "Docena") qty = "12" }, label = { Text(p) }, shape = RoundedCornerShape(10.dp))
                    }
                }
                TextInput(qty, { qty = it.filter { c -> c.isDigit() || c == '.' }.take(6) }, "1 ${name.lowercase()} = ¿cuántas unidades?", keyboard = KeyboardType.Decimal)
                if (q != null) Text("Entran ${(l.item.qty * q).fmtQty()} unidades", fontSize = 13.sp, color = AppTheme.extra.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recordar para la próxima", Modifier.weight(1f), fontSize = 14.sp)
                    Switch(keepIt, { keepIt = it })
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterButton(enabled = q != null, onClick = { onSave(name, q ?: 1.0, keepIt) }) { Text("Listo") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun DueDialog(issued: Long, dueAt: Long, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Cuándo vence?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ahora: el ${dayMonth(dueAt)}", fontSize = 13.sp, color = AppTheme.extra.muted)
                listOf(15, 30, 45, 60, 90).forEach { d ->
                    val at = Time.addDays(Time.startOfDay(issued), d) + 86_399_000L
                    TextButton(onClick = { onSave(at) }, modifier = Modifier.fillMaxWidth()) { Text("A $d días · ${dayMonth(at)}", modifier = Modifier.fillMaxWidth()) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// =============================== Casos especiales ===============================

/** Una factura sin el detalle de sus artículos (las de antes, o una que no trae líneas). */
@Composable
private fun NoDetail(r: EcfReceived) {
    val app = LocalAppState.current
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Entrar mercancía", subtitle = "${r.issuerName} · ${r.encf}", onBack = { app.back() })
        Column(Modifier.widthIn(max = 640.dp).align(Alignment.CenterHorizontally).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppCard(color = AppTheme.extra.warnSoft) {
                Text("Esta factura no trae el detalle de sus artículos", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                Text("Llegó sin sus líneas (o es de antes y no se guardó completa), así que no se pueden reconocer los productos solos. Regístrala como compra a mano: el RNC, el e-NCF y el ITBIS ya van puestos.", fontSize = 13.5.sp)
            }
            Button(onClick = { app.replace(stockEntryFor(r)) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Registrar como compra (con su NCF)", fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** La compra a mano desde una factura recibida (con su RNC, e-NCF, fecha e ITBIS). */
fun stockEntryFor(r: EcfReceived): Screen.StockEntry = Screen.StockEntry(
    rnc = r.issuerRnc, ncf = r.encf, date = EcfEntry.issuedAt(r.issuedOn), tax = r.tax, note = "Factura electrónica de ${r.issuerName.ifBlank { r.issuerRnc }}",
)

/** Ya entró (o es un gasto). */
@Composable
private fun AlreadyIn(r: EcfReceived, pu: com.vitrinapos.db.Purchase?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Entrar mercancía", subtitle = "${r.issuerName} · ${r.encf}", onBack = { app.back() })
        Column(Modifier.widthIn(max = 640.dp).align(Alignment.CenterHorizontally).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (pu != null) {
                AppCard(color = AppTheme.extra.okSoft) {
                    Text("✓ Esta factura ya entró · compra #${pu.number}", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok)
                    Text("Entró el ${Time.dateTime(pu.createdAt)}" + (if (pu.userName.isNotBlank()) " · ${pu.userName}" else "") + ". Una factura entra una sola vez.", fontSize = 13.5.sp)
                }
                Button(onClick = { app.replace(Screen.PurchaseDetail(pu.id)) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Ver la compra", fontWeight = FontWeight.Bold) }
            } else {
                AppCard {
                    Text("Marcada como gasto · ${r.expenseCategory}", fontWeight = FontWeight.Bold)
                    Text("Cuenta como gasto en Contabilidad y está en el 606. No entra al inventario.", fontSize = 13.5.sp)
                }
                OutlinedButton(onClick = {
                    scope.launch { runCatching { app.repo.markEcfExpense(r.id, "", undo = true) }.onSuccess { app.toast("Ya no está marcada como gasto") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("No es un gasto: quitar la marca") }
            }
        }
    }
}

// =============================== 5 · Listo ===============================

@Composable
private fun DoneView(d: Done, supplier: String) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val (ifg, ibg) = infoColors()
    Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState())) {
        Column(Modifier.widthIn(max = 520.dp).align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(76.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF2FB463)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(56.dp))
            }
            Text("¡Mercancía entrada!", fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, textAlign = TextAlign.Center)
            Text("Compra #${d.number} · $supplier", fontSize = 14.sp, color = ex.muted, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DoneCard("Productos", d.products.toString(), "${d.units.fmtQty()} unidades", null, Modifier.weight(1f))
                DoneCard("Nuevos", d.created.toString(), "ya en el catálogo", ifg to ibg, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DoneCard("Precios que subieron", d.raised.toString(), "porque subió el costo", ex.warn to ex.warnSoft, Modifier.weight(1f))
                if (d.credit) DoneCard("Por pagar", wholeMoney(d.total, sym), d.dueAt?.let { "vence ${Time.shortDate(it)}" } ?: "", null, Modifier.weight(1f))
                else DoneCard("Pagada", wholeMoney(d.total, sym), "al contado", null, Modifier.weight(1f))
            }
            if (d.labels.isNotEmpty() && app.allows(Screen.LabelDesigner)) DoneButton("Imprimir etiquetas de precio (${d.labels.size})") {
                app.openLabelsFor(d.labels.map { com.vitrinapos.AppState.LabelItem(it, 1) })
            }
            DoneButton("Ver la compra") { app.replace(Screen.PurchaseDetail(d.purchaseId)) }
            DoneButton("Ir a Facturas recibidas") { app.back() }
            Text("Si te equivocaste, puedes deshacerla hoy desde la compra.", fontSize = 13.sp, color = ex.muted, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun DoneCard(title: String, value: String, sub: String, tone: Pair<Color, Color>?, modifier: Modifier) {
    val ex = AppTheme.extra
    Surface(modifier.heightIn(min = 104.dp), shape = RoundedCornerShape(16.dp), color = tone?.second ?: MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tone?.first?.copy(alpha = 0.3f) ?: ex.line)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(title, fontSize = 13.sp, color = tone?.first ?: ex.muted)
            com.vitrinapos.ui.components.FitText(value, 26.sp, Modifier.fillMaxWidth(), fontWeight = FontWeight.ExtraBold, color = tone?.first ?: MaterialTheme.colorScheme.onSurface, minSize = 16.sp)
            Text(sub, fontSize = 12.5.sp, color = tone?.first?.copy(alpha = 0.85f) ?: ex.muted)
        }
    }
}

@Composable
private fun DoneButton(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, AppTheme.extra.line),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}
