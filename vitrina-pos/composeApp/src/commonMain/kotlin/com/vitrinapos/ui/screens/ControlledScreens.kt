@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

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
    com.vitrinapos.ui.components.SheetDialog(onDismiss, spacing = 8.dp, tag = "hoja-controlado", footer = {
        Controlled.missing(draft)?.let { Text(it, fontSize = 12.5.sp, color = AppTheme.extra.warn) }
        com.vitrinapos.ui.components.EnterButton(
            onClick = { app.cartRx = draft; onDismiss() },
            enabled = Controlled.missing(draft) == null && parsedDate != null, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Guardar y seguir cobrando", fontWeight = FontWeight.Bold) }
    }) {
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
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { editRegent = false },
            title = { Text("Regente de la farmacia") },
            text = { TextInput(text, { text = it.take(80) }, "Nombre y exequátur", placeholder = "Lic. María Gómez (exequátur 4455-10)") },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { scope.launch { app.repo.updateSettings { it.copy(regent = text.trim()) }; editRegent = false } }) { Text("Guardar") } },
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
