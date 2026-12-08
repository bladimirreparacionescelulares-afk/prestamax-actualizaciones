@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Controlled
import com.vitrinapos.data.ControlledRx
import com.vitrinapos.data.Money
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.pdf.DocPdf
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

/*
 * Farmacia, fase 3 (1.74): medicamentos controlados (la receta al cobrar y el libro de controlados) y el pedido sugerido.
 */

// ================= Al cobrar: la receta del controlado =================

/** En Cobrar, si hay controlados: los datos de la receta (sin ellos no deja cobrar). Devuelve si están completos. */
@Composable
internal fun CheckoutControlled(): Boolean {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val controlled = app.cart.mapNotNull { l -> products.firstOrNull { it.id == l.productId && it.controlled.isNotEmpty() }?.let { it to l.qty } }
    if (controlled.isEmpty()) return true
    var sheet by remember { mutableStateOf(false) }
    val rx = app.cartRx
    val ok = Controlled.missing(rx) == null
    AppCard(color = if (ok) MaterialTheme.colorScheme.surface else AppTheme.extra.dangerSoft, onClick = { sheet = true }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (ok) "Receta del controlado" else "Falta la receta del controlado", fontWeight = FontWeight.Bold, color = if (ok) Color.Unspecified else AppTheme.extra.danger)
                Text(
                    if (ok && rx != null) "${rx.patient} · ${rx.doctor} (exequátur ${rx.exequatur}) · receta ${rx.number}"
                    else controlled.joinToString(", ") { it.first.fullName } + ": escribe paciente, médico, exequátur y número de receta.",
                    fontSize = 12.5.sp, color = AppTheme.extra.muted,
                )
            }
            Text(if (ok) "Editar" else "Escribir", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (sheet) ControlledSheet(controlled.joinToString(", ") { "${it.first.fullName} · ${it.second.fmtQty()} und" }) { sheet = false }
    return ok
}

@Composable
internal fun ControlledSheet(what: String, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val old = app.cartRx
    var patient by remember { mutableStateOf(old?.patient ?: app.cartClient?.name ?: "") }
    var cedula by remember { mutableStateOf(old?.cedula ?: app.cartClient?.docId ?: "") }
    var doctor by remember { mutableStateOf(old?.doctor ?: "") }
    var exequatur by remember { mutableStateOf(old?.exequatur ?: "") }
    var number by remember { mutableStateOf(old?.number ?: "") }
    var date by remember { mutableStateOf(old?.date?.let { Time.date(it) } ?: Time.date(Time.now())) }
    var kept by remember { mutableStateOf(old?.kept ?: true) }
    val parsedDate = Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").matchEntire(date.trim())?.destructured?.let { (d, m, y) ->
        runCatching { Time.startOfDay(kotlinx.datetime.LocalDate(y.toInt(), m.toInt(), d.toInt())) }.getOrNull()
    }
    val draft = ControlledRx(patient.trim(), cedula.trim(), doctor.trim(), exequatur.trim(), number.trim(), parsedDate, kept)
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { onDismiss() }, contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 600.dp).clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(MaterialTheme.colorScheme.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(44.dp, 5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
                Text("Receta de medicamento controlado", fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text("$what · queda en el libro de controlados", fontSize = 13.sp, color = AppTheme.extra.muted)
                Label("PACIENTE")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(patient, { patient = it.take(80) }, "Nombre", Modifier.weight(1.4f))
                    TextInput(cedula, { cedula = it.filter { c -> c.isDigit() || c == '-' }.take(13) }, "Cédula", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                }
                Label("MÉDICO")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(doctor, { doctor = it.take(80) }, "Nombre", Modifier.weight(1.4f))
                    TextInput(exequatur, { exequatur = it.take(20) }, "Exequátur", Modifier.weight(1f))
                }
                Label("RECETA")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(number, { number = it.take(30) }, "Número de receta", Modifier.weight(1f))
                    TextInput(date, { date = it.filter { c -> c.isDigit() || c == '/' }.take(10) }, "Fecha de la receta", Modifier.weight(1f),
                        keyboard = androidx.compose.ui.text.input.KeyboardType.Number, error = if (parsedDate == null) "dd/mm/aaaa" else null)
                }
                AppCard(onClick = { kept = !kept }, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Me quedo con la receta original", fontWeight = FontWeight.SemiBold)
                            Text("Se archiva con el libro", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Switch(kept, { kept = it })
                    }
                }
                Controlled.missing(draft)?.let { Text(it, fontSize = 12.5.sp, color = AppTheme.extra.warn) }
                Button(
                    onClick = { app.cartRx = draft; onDismiss() },
                    enabled = Controlled.missing(draft) == null && parsedDate != null, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
                ) { Text("Guardar y seguir cobrando", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))

// ================= Libro de controlados =================

@Composable
fun ControlledBookScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    var monthStart by remember { mutableStateOf(Time.startOfMonth()) }
    val monthEnd = Time.startOfMonth(Time.addDays(monthStart, 32)) - 1
    val recent by app.repo.recentSales.collectAsState()
    val rows by produceState(emptyList<Repository.BookRow>(), monthStart, app.repo.products.collectAsState().value.size, recent) { value = app.repo.controlledBook(monthStart, monthEnd) }
    var picked by remember { mutableStateOf<Long?>(null) }
    var editRegent by remember { mutableStateOf(false) }
    val s = app.settings
    val title = "${Time.longDate(monthStart).substringAfter(" de ").replaceFirstChar { it.uppercase() }}"
    val byProduct = rows.groupBy { it.move.productId }
    fun export(pdf: Boolean) {
        if (rows.isEmpty()) { app.toast("No hay movimientos de controlados en $title"); return }
        if (pdf) scope.launch { runCatching { app.openPdf(bookPdf(app, rows, title), "Libro de controlados $title") }.onFailure { app.toast(it.message ?: "No se pudo") } }
        else files.saveAs("Libro de controlados $title.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", {
            it.write(Sheets.writeXlsx(listOf("Controlados" to listOf(listOf("Fecha", "Medicamento", "Tipo", "Movimiento", "Paciente", "Cédula", "Médico", "Exequátur", "Receta", "Entra", "Sale", "Saldo")) +
                rows.map { r -> bookCells(r) }), numeric = setOf(9, 10, 11), widths = listOf(12, 28, 14, 26, 22, 15, 22, 12, 14, 8, 8, 8)))
        }) { ok -> if (ok) app.toast("Excel guardado") }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Libro de controlados", if (wide) "$title · ${s.businessName}" + (s.regent.takeIf { it.isNotBlank() }?.let { " · Regente: $it" } ?: "") else "Lo que entra y sale de cada controlado", onBack = { app.back() }) {
                if (wide) {
                    OutlinedButton(onClick = { monthStart = Time.startOfMonth(monthStart - 1) }, shape = RoundedCornerShape(12.dp)) { Text("‹ Mes anterior") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { export(true) }, shape = RoundedCornerShape(12.dp)) { Text("📄 Imprimir el libro") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { export(false) }, shape = RoundedCornerShape(12.dp)) { Text("📊 Excel") }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val cur = Time.startOfMonth()
                    listOf(cur, Time.startOfMonth(cur - 1), Time.startOfMonth(Time.startOfMonth(cur - 1) - 1)).forEach { m ->
                        FlatFilterChip(selected = monthStart == m, onClick = { monthStart = m; picked = null },
                            label = { Text(Time.longDate(m).substringAfter(" de ").replaceFirstChar { it.uppercase() }) }, shape = RoundedCornerShape(10.dp))
                    }
                    TextButton(onClick = { editRegent = true }) { Text(if (s.regent.isBlank()) "＋ Regente" else "Regente: ${s.regent}", maxLines = 1) }
                }
                if (rows.isEmpty()) EmptyState(Icons.Rounded.MenuBook, "Sin movimientos de controlados en $title",
                    "Marca los productos como “Medicamento controlado” en su ficha; sus compras y ventas salen aquí con la receta.")
                else if (wide) AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    val cols = listOf("Fecha" to 0.7f, "Medicamento" to 1.5f, "Movimiento" to 1.5f, "Paciente" to 1.3f, "Cédula" to 1.1f, "Médico" to 1.3f, "Exequátur" to 0.9f, "Receta" to 1f, "Entra" to 0.5f, "Sale" to 0.5f, "Saldo" to 0.6f)
                    Row(Modifier.padding(vertical = 8.dp)) { cols.forEachIndexed { i, (t, w) -> Text(t, Modifier.weight(w), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (i >= 8) TextAlign.End else null) } }
                    HorizontalDivider(color = AppTheme.extra.line)
                    rows.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                        val c = bookCells(r)
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(Time.shortDate(r.move.createdAt), Modifier.weight(0.7f), fontSize = 12.5.sp)
                            Text(r.product?.fullName ?: "", Modifier.weight(1.5f), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c[3], Modifier.weight(1.5f), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (r.rx == null && r.move.qty > 0) Text(r.move.note.substringAfter(" · ", ""), Modifier.weight(5.6f), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
                            else {
                                Text(c[4], Modifier.weight(1.3f), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(c[5], Modifier.weight(1.1f), fontSize = 12.5.sp, maxLines = 1)
                                Text(c[6], Modifier.weight(1.3f), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(c[7], Modifier.weight(0.9f), fontSize = 12.5.sp, maxLines = 1)
                                Text(c[8], Modifier.weight(1f), fontSize = 12.5.sp, maxLines = 1)
                            }
                            Text(c[9], Modifier.weight(0.5f), fontSize = 12.5.sp, textAlign = TextAlign.End)
                            Text(c[10], Modifier.weight(0.5f), fontSize = 12.5.sp, textAlign = TextAlign.End)
                            Text(c[11], Modifier.weight(0.6f), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
                        }
                    }
                } else {
                    AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                        byProduct.entries.forEachIndexed { i, (pid, list) ->
                            if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                            val p = list.first().product
                            val inQ = list.filter { it.move.qty > 0 }.sumOf { it.move.qty }
                            val outQ = -list.filter { it.move.qty < 0 }.sumOf { it.move.qty }
                            Row(Modifier.fillMaxWidth().clickable { picked = if (picked == pid) null else pid }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.dangerSoft), contentAlignment = Alignment.Center) {
                                    Text((p?.name ?: "?").take(2).uppercase(), color = AppTheme.extra.danger, fontWeight = FontWeight.Black)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p?.fullName ?: "", fontWeight = FontWeight.Bold)
                                    Text("${Controlled.label(p?.controlled ?: "")} · entró ${inQ.fmtQty()} · salió ${outQ.fmtQty()} · quedan ${list.last().move.balance.fmtQty()}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                }
                                Text(if (picked == pid) "⌃" else "›", fontSize = 20.sp, color = AppTheme.extra.muted)
                            }
                        }
                    }
                    val sel = picked ?: byProduct.keys.firstOrNull()
                    byProduct[sel]?.let { list ->
                        Text("${list.first().product?.fullName?.uppercase()} · ${title.uppercase()}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                        AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            list.reversed().forEachIndexed { i, r ->
                                if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                                Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(bookCells(r)[3].let { m -> "${if (r.move.qty > 0) "Entró" else "Salió"} ${kotlin.math.abs(r.move.qty).fmtQty()} · $m" }, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        val rx = r.rx
                                        if (rx != null) {
                                            Text("${Time.shortDate(r.move.createdAt)} · ${rx.patient}" + (rx.cedula.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""), fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                            Text("${rx.doctor} · exequátur ${rx.exequatur} · receta ${rx.rxNumber}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                        } else Text("${Time.shortDate(r.move.createdAt)} · ${r.move.note}", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
                                    }
                                    Text(r.move.balance.fmtQty(), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { export(true) }, Modifier.weight(1.2f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("📄 Imprimir el libro", maxLines = 1) }
                        OutlinedButton(onClick = { export(false) }, Modifier.weight(0.8f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("📊 Excel", maxLines = 1) }
                    }
                }
            }
        }
    }
    if (editRegent) {
        var text by remember { mutableStateOf(s.regent) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editRegent = false },
            title = { Text("Regente de la farmacia") },
            text = { TextInput(text, { text = it.take(80) }, "Nombre y exequátur", placeholder = "Lic. María Gómez (exequátur 4455-10)") },
            confirmButton = { TextButton(onClick = { scope.launch { app.repo.updateSettings { it.copy(regent = text.trim()) }; editRegent = false } }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { editRegent = false }) { Text("Cancelar") } },
        )
    }
}

/** Las celdas de una línea del libro (para la tabla, el Excel y el PDF). */
private fun bookCells(r: Repository.BookRow): List<String> {
    val m = r.move
    val what = when (m.type) {
        MoveType.SALE -> r.saleNumber?.let { "Venta #$it" } ?: "Venta"
        MoveType.VOID -> "Anulación" + (r.saleNumber?.let { " venta #$it" } ?: "")
        MoveType.RETURN -> "Devolución" + (r.saleNumber?.let { " venta #$it" } ?: "")
        MoveType.PURCHASE -> m.note.substringBefore(" · ").ifBlank { "Compra" }
        else -> MoveType.label(m.type)
    }
    val rx = r.rx
    return listOf(
        Time.date(m.createdAt), r.product?.fullName ?: "", Controlled.label(r.product?.controlled ?: ""), what,
        rx?.patient ?: "", rx?.cedula ?: "", rx?.doctor ?: "", rx?.exequatur ?: "", rx?.rxNumber ?: "",
        if (m.qty > 0) m.qty.fmtQty() else "", if (m.qty < 0) (-m.qty).fmtQty() else "", m.balance.fmtQty(),
    )
}

private suspend fun bookPdf(app: AppState, rows: List<Repository.BookRow>, title: String): java.io.File {
    val s = app.settingsNow
    val doc = DocPdf.Doc(
        title = "LIBRO DE CONTROLADOS", number = title, shortTitle = "Libro de controlados $title",
        partyLabel = "FARMACIA", partyName = s.businessName,
        partyLines = listOfNotNull(s.taxId.takeIf { it.isNotBlank() }?.let { "RNC $it" }, s.regent.takeIf { it.isNotBlank() }?.let { "Regente: $it" }),
        meta = listOf(Triple("Mes", title, false), Triple("Movimientos", rows.size.toString(), false)),
        rows = rows.map { r ->
            val c = bookCells(r)
            val detail = if (r.rx != null) " · ${c[4]}${c[5].takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""} · ${c[6]} exeq. ${c[7]} · receta ${c[8]}" else ""
            DocPdf.Row(Time.shortDate(r.move.createdAt), "${c[1]} · ${c[3]}$detail", r.move.qty, 0, 0, exempt = true)
        },
        amounts = listOf(DocPdf.Amount("Entradas", rows.filter { it.move.qty > 0 }.sumOf { it.move.qty }.fmtQty()), DocPdf.Amount("Salidas", (-rows.filter { it.move.qty < 0 }.sumOf { it.move.qty }).fmtQty())),
        total = "",
        notesTitle = "Firma del regente", notes = "\n______________________________",
        thanks = "",
    )
    return withContext(app.platform.io) {
        val file = java.io.File(app.repo.docsDir, com.vitrinapos.ui.components.safeFileName("Libro de controlados $title") + ".pdf")
        app.platform.writePdf(file) { c -> DocPdf.draw(c, s, app.repo.imageFile(s.logoPath), doc) }
        file
    }
}

// ================= Pedido sugerido =================

@Composable
fun ReorderScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val suppliers by app.repo.suppliers.collectAsState()
    var days by remember { mutableStateOf(30) }
    var supplier by remember { mutableStateOf<Long?>(-1L) }
    val all by produceState(emptyList<Repository.Reorder>(), days) { value = app.repo.reorderSuggestions(days) }
    val qty = remember(days) { mutableStateMapOf<Long, Double>() }
    val bySupplier = all.groupBy { it.product.supplierId }
    val firstSupplier = bySupplier.keys.filterNotNull().maxByOrNull { bySupplier[it]?.size ?: 0 }
    val sel: Long = (if (supplier == -1L) firstSupplier ?: 0L else supplier) ?: 0L
    // 0 = todos; -2 = los que no tienen proveedor.
    val list = when (sel) { 0L -> all; -2L -> all.filter { it.product.supplierId == null }; else -> all.filter { it.product.supplierId == sel } }
    fun q(r: Repository.Reorder) = qty[r.product.id] ?: r.suggested
    val total = list.sumOf { (q(it) * it.product.cost).roundToLong() }
    val units = list.sumOf { q(it) }
    val sym = app.settings.currencySymbol
    val bizName = app.settings.businessName
    val sp = suppliers.firstOrNull { it.id == sel }
    fun text(): String = buildString {
        append("Pedido de $bizName")
        sp?.let { append(" para ${it.name}") }
        append(":\n")
        list.filter { q(it) > 0 }.forEach { append("• ${it.product.fullName}: ${q(it).fmtQty()}\n") }
        append("Gracias.")
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Pedido sugerido", if (wide) "Según lo vendido en los últimos 60 días · que alcance para $days días" else "Lo que hace falta pedir, según lo que se vende", onBack = { app.back() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Que alcance para", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 45).forEach { d -> FlatFilterChip(selected = days == d, onClick = { days = d }, label = { Text("$d días") }, shape = RoundedCornerShape(10.dp)) }
                }
                Text("Proveedor", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    bySupplier.keys.filterNotNull().forEach { id ->
                        FlatFilterChip(selected = sel == id, onClick = { supplier = id },
                            label = { Text("${suppliers.firstOrNull { it.id == id }?.name ?: "Proveedor"} · ${bySupplier[id]?.size ?: 0}") }, shape = RoundedCornerShape(10.dp))
                    }
                    if (bySupplier[null] != null) FlatFilterChip(selected = sel == -2L, onClick = { supplier = -2L }, label = { Text("Sin proveedor · ${bySupplier[null]?.size}") }, shape = RoundedCornerShape(10.dp))
                    FlatFilterChip(selected = sel == 0L, onClick = { supplier = 0L }, label = { Text("Todos · ${all.size}") }, shape = RoundedCornerShape(10.dp))
                }
                if (list.isEmpty()) EmptyState(Icons.Rounded.PlaylistAdd, "No hace falta pedir nada", "Con lo que se vende y lo que hay, alcanza para $days días.")
                else AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    if (wide) {
                        val cols = listOf("Producto" to 2f, "Proveedor" to 1.6f, "Vende por día" to 0.9f, "Quedan" to 0.7f, "Por vencer" to 0.8f, "Mínimo" to 0.7f, "Alcanza" to 0.9f, "Pedir" to 0.8f, "Costo" to 1f)
                        Row(Modifier.padding(vertical = 8.dp)) { cols.forEachIndexed { i, (t, w) -> Text(t, Modifier.weight(w), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (i >= 2) TextAlign.End else null) } }
                        HorizontalDivider(color = AppTheme.extra.line)
                    }
                    list.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                        val cover = r.coverDays
                        val coverText = if (r.stock <= 0) "Agotado" else cover?.let { "Alcanza para ${it.toInt()} días" } ?: "Bajo el mínimo"
                        val coverColor = if (r.stock <= 0 || (cover ?: 0.0) < 10) AppTheme.extra.danger else AppTheme.extra.warn
                        if (wide) Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(r.product.fullName, Modifier.weight(2f), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(suppliers.firstOrNull { it.id == r.product.supplierId }?.name ?: "—", Modifier.weight(1.6f), fontSize = 13.sp, maxLines = 1)
                            Text("%.1f".format(r.perDay), Modifier.weight(0.9f), fontSize = 13.sp, textAlign = TextAlign.End)
                            Text(r.stock.fmtQty(), Modifier.weight(0.7f), fontSize = 13.sp, textAlign = TextAlign.End)
                            Text(r.expiring.fmtQty(), Modifier.weight(0.8f), fontSize = 13.sp, textAlign = TextAlign.End, color = if (r.expiring > 0) AppTheme.extra.warn else Color.Unspecified)
                            Text(r.product.minStock.fmtQty(), Modifier.weight(0.7f), fontSize = 13.sp, textAlign = TextAlign.End)
                            Text(if (r.stock <= 0) "agotado" else cover?.let { "${it.toInt()} días" } ?: "—", Modifier.weight(0.9f), fontSize = 13.sp, textAlign = TextAlign.End, color = coverColor)
                            Box(Modifier.weight(0.8f), contentAlignment = Alignment.CenterEnd) { QtyBox(q(r)) { qty[r.product.id] = it } }
                            Text(Money.plain((q(r) * r.product.cost).roundToLong()), Modifier.weight(1f), fontSize = 13.sp, textAlign = TextAlign.End)
                        } else Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.product.fullName, fontWeight = FontWeight.Bold)
                                Text(listOfNotNull(if (r.perDay > 0) "Vende ${"%.1f".format(r.perDay)}/día" else "Sin ventas", "quedan ${r.stock.fmtQty()}", r.product.minStock.takeIf { it > 0 }?.let { "mínimo ${it.fmtQty()}" },
                                    r.expiring.takeIf { it > 0 }?.let { "${it.fmtQty()} vencen pronto" }).joinToString(" · "), fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                Text(coverText, fontSize = 12.5.sp, color = coverColor)
                            }
                            QtyBox(q(r)) { qty[r.product.id] = it }
                        }
                    }
                }
                if (list.isNotEmpty()) {
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${list.count { q(it) > 0 }} productos · ${units.fmtQty()} und", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("≈ ${Money.format(total, sym)}", fontWeight = FontWeight.Black)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                val phone = sp?.phone?.filter(Char::isDigit).orEmpty().let { if (it.length == 10) "1$it" else it }
                                val url = "https://wa.me/${phone}?text=" + java.net.URLEncoder.encode(text(), "UTF-8").replace("+", "%20")
                                if (!app.platform.openUrl(url)) app.toast("No se pudo abrir WhatsApp")
                            },
                            modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366), contentColor = Color.White),
                        ) { Text("WhatsApp al proveedor", fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center, lineHeight = 16.sp) }
                        OutlinedButton(onClick = {
                            scope.launch { runCatching { app.openPdf(reorderPdf(app, list.map { it to q(it) }, sp?.name), "Pedido sugerido") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                        }, Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("📄 PDF") }
                    }
                    Button(
                        onClick = { app.open(Screen.StockEntry(supplierId = sel.takeIf { it > 0L }, items = list.filter { q(it) > 0 }.associate { it.product.id to q(it) })) },
                        enabled = app.can(com.vitrinapos.data.Permission.PURCHASES), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
                    ) { Text("Cuando llegue: pasar a compra", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

/** Cantidad a pedir, editable. */
@Composable
private fun QtyBox(value: Double, onChange: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(value.fmtQty()) }
    BasicTextField(
        text, { t -> text = t.filter { it.isDigit() || it == '.' }.take(7); text.toDoubleOrNull()?.let(onChange) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
        textStyle = TextStyle(fontWeight = FontWeight.Black, fontSize = 16.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier.width(58.dp).clip(RoundedCornerShape(10.dp)).border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface).padding(vertical = 7.dp),
    )
}

private suspend fun reorderPdf(app: AppState, lines: List<Pair<Repository.Reorder, Double>>, supplier: String?): java.io.File {
    val s = app.settingsNow
    val rows = lines.filter { it.second > 0 }.map { (r, q) -> DocPdf.Row(r.product.code, r.product.fullName, q, r.product.cost, (q * r.product.cost).roundToLong(), exempt = r.product.taxable == 0L) }
    val doc = DocPdf.Doc(
        title = "PEDIDO", number = Time.date(Time.now()), shortTitle = "Pedido",
        partyLabel = "PROVEEDOR", partyName = supplier ?: "Varios proveedores", partyLines = emptyList(),
        meta = listOf(Triple("Fecha", Time.date(Time.now()), false), Triple("Productos", rows.size.toString(), false)),
        rows = rows, amounts = listOf(DocPdf.Amount("Unidades", lines.sumOf { it.second }.fmtQty())),
        total = Money.format(rows.sumOf { it.amount }, s.currencySymbol), notesTitle = "Nota", notes = "Montos aproximados al último costo.", thanks = "",
    )
    return withContext(app.platform.io) {
        val file = java.io.File(app.repo.docsDir, "Pedido sugerido.pdf")
        app.platform.writePdf(file) { c -> DocPdf.draw(c, s, app.repo.imageFile(s.logoPath), doc) }
        file
    }
}
