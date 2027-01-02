package com.vitrinapos.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Accounting
import com.vitrinapos.data.BankReconcile
import com.vitrinapos.data.Banks
import com.vitrinapos.data.Money
import com.vitrinapos.data.ReconMatch
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Statement
import com.vitrinapos.data.StatementField
import com.vitrinapos.data.Time
import com.vitrinapos.data.TransferCheck
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

// ================= Caja y bancos (Fase 2): cuadrar con el estado de cuenta =================

private const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** Lo que se leyó del archivo del banco (solo en este equipo: el archivo no se sube). */
class LoadedStatement(val fileName: String, val rows: List<List<String>>, val statement: Statement)

/**
 * Cuadrar un banco con su estado de cuenta: se sube el Excel o CSV del banco, se emparejan sus filas con los movimientos
 * de Vitrina y se ve lo que coincide, lo que solo está en el banco (anotarlo como gasto o entrada) y lo que no está en el
 * banco (marcar que la transferencia no llegó). "Terminar cuadre" guarda las filas y confirma las transferencias que salieron.
 * El archivo se lee en el equipo; para terminar hace falta internet (confirma muchas transferencias a la vez).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BankReconScreen(id: Long, wide: Boolean, preset: LoadedStatement? = null) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val files = rememberFileExchange()
    val accounts by app.repo.bankAccounts.collectAsState()
    val pendingCount by app.repo.pendingTransfers.collectAsState()
    val acc = accounts.firstOrNull { it.id == id }
    var loaded by remember { mutableStateOf(preset) }
    var columns by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var bankBalance by remember(loaded) { mutableStateOf(loaded?.statement?.closing) }
    var expenseOf by remember { mutableStateOf<ReconMatch?>(null) }
    var missingOf by remember { mutableStateOf<TransferCheck?>(null) }
    var finishing by remember { mutableStateOf(false) }
    val st = loaded?.statement
    val list by produceState<List<ReconMatch>?>(null, st, tick, pendingCount) {
        value = if (st == null || st.lines.isEmpty()) null else BankReconcile.match(st.lines, app.repo.reconMoves(id, st.from!!, st.to!!), app.repo::moveRef)
    }
    val appBalance by produceState<Long?>(null, st, tick, pendingCount) { value = st?.to?.let { app.repo.balanceAt(id, it + 86_400_000L) } }
    val history by produceState(emptyList<com.vitrinapos.db.BankRecon>(), id, tick) { value = app.repo.recons(id) }
    val checks by produceState(emptyList<TransferCheck>(), tick, pendingCount) { value = app.repo.transferChecks(Banks.PENDING) }

    fun open() = files.openNamed(arrayOf(MIME_XLSX, "text/csv", "text/plain", "text/comma-separated-values", "application/vnd.ms-excel", "*/*"),
        read = { name, input ->
            val bytes = input.readBytes()
            scope.launch {
                val r = withContext(app.platform.io) { runCatching { Sheets.read(name.ifBlank { "estado" }, bytes).let { rows -> rows to BankReconcile.read(rows) } } }
                r.onFailure { app.toast("No se pudo leer el archivo: ${it.message}") }
                r.getOrNull()?.let { (rows, s) ->
                    if (rows.isEmpty()) { app.toast("El archivo está vacío"); return@let }
                    loaded = LoadedStatement(name.ifBlank { "Estado de cuenta" }, rows, s)
                    columns = !s.usable || s.lines.isEmpty()
                }
            }
        }, onDone = { ok -> if (!ok) app.toast("No se abrió el archivo") })

    val month = st?.to?.let { Accounting.monthName(Time.local(it).year, Time.local(it).monthNumber).substringBefore(' ').lowercase() }
    val title = if (wide) "Cuadrar " + (acc?.let { Banks.short(it) } ?: "banco") + (month?.let { " · $it" } ?: "")
        else "Cuadrar " + (acc?.let { shortName(it) } ?: "banco")
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title, subtitle = if (wide) null else month?.let { "Estado de cuenta de $it" } ?: "Con el estado de cuenta del banco", onBack = { app.back() }) {
            if (wide) {
                OutlinedButton(onClick = ::open, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Subir estado de cuenta (Excel o CSV)")
                }
                if (list != null) Button(onClick = { finishing = true }, shape = RoundedCornerShape(12.dp), enabled = bankBalance != null) { Text("Terminar cuadre", fontWeight = FontWeight.Bold) }
            }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = if (wide) 1180.dp else 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = ::open, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Subir estado", fontSize = 13.sp)
                }
                if (list != null) Button(onClick = { finishing = true }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp), enabled = bankBalance != null) {
                    Text("Terminar cuadre", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            val l = loaded
            if (l == null) {
                AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("Sube el estado de cuenta del banco", fontWeight = FontWeight.Bold)
                    Text("Descárgalo de la página del banco (Popular, Banreservas, BHD…) en Excel o CSV. Vitrina busca solas la fecha, la descripción, " +
                        "el monto y la referencia, y lo compara con lo que tiene anotado. El archivo se lee aquí: no se sube a la nube.", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = ::open, shape = RoundedCornerShape(12.dp)) { Text("Elegir el archivo") }
                }
            } else if (columns) {
                ColumnChooser(l) { map, header ->
                    val s = BankReconcile.read(l.rows, header, map)
                    if (s.lines.isEmpty()) app.toast("Con esas columnas no salen movimientos: revisa la fecha y el monto")
                    else { loaded = LoadedStatement(l.fileName, l.rows, s); columns = false }
                }
            } else if (st != null) {
                val rows = list.orEmpty()
                val matched = rows.count { it.status == BankReconcile.MATCH }
                val review = rows.count { it.status != BankReconcile.MATCH }
                val diff = (bankBalance ?: 0) - (appBalance ?: 0)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${st.lines.size} movimientos · ${Time.shortDate(st.from!!)} al ${Time.shortDate(st.to!!)}", fontSize = 13.sp, color = ex.muted)
                        Text(l.fileName, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { columns = true }) { Text("Cambiar columnas", fontSize = 13.sp) }
                }
                val diffColor = if (diff != 0L && bankBalance != null) ex.danger else ex.ok
                if (wide) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 4) {
                    val m = Modifier.weight(1f).widthIn(min = 150.dp)
                    Figure("Saldo según el banco", bankBalance?.let { Money.format(it, sym) } ?: "Escríbelo abajo", m)
                    Figure("Saldo en Vitrina", appBalance?.let { Money.format(it, sym) } ?: "…", m)
                    Figure("Coinciden", "$matched", m, color = ex.ok)
                    Figure("Diferencia", if (bankBalance == null) "—" else Money.format(diff, sym), m,
                        color = diffColor, background = if (diff != 0L && bankBalance != null) ex.dangerSoft else null,
                        sub = if (review > 0) "$review por revisar" else "todo coincide")
                } else AppCard {
                    // Celular: las cifras en una sola tarjeta, una por línea (los montos grandes no caben de dos en dos).
                    @Composable fun fig(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) =
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), fontSize = 14.sp, color = ex.muted)
                            Text(value, fontSize = 17.sp, fontWeight = FontWeight.Black, color = color, maxLines = 1)
                        }
                    fig("Saldo según el banco", bankBalance?.let { Money.format(it, sym) } ?: "—")
                    fig("Saldo en Vitrina", appBalance?.let { Money.format(it, sym) } ?: "…")
                    fig("Coinciden", "$matched", ex.ok)
                    Divider()
                    fig("Diferencia" + if (review > 0) " · $review por revisar" else "", if (bankBalance == null) "—" else Money.format(diff, sym), diffColor)
                }
                if (st.closing == null) MoneyInput(bankBalance, { bankBalance = it }, "Saldo según el banco (al final del estado de cuenta)")
                if (list == null) Text("Comparando…", color = ex.muted)
                else if (wide) ReconTable(rows, sym, onExpense = { expenseOf = it }, onMissing = { r -> checks.firstOrNull { it.move.id == r.move?.id }?.let { missingOf = it } })
                else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    rows.forEachIndexed { i, r ->
                        if (i > 0) Divider()
                        ReconPhoneRow(r, sym, canMissing = checks.any { it.move.id == r.move?.id }, onExpense = { expenseOf = r },
                            onMissing = { checks.firstOrNull { it.move.id == r.move?.id }?.let { missingOf = it } })
                    }
                }
            }
            if (history.isNotEmpty() && (l == null || !columns)) {
                SectionTitle("Cuadres anteriores")
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    history.forEachIndexed { i, h ->
                        if (i > 0) Divider()
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Del ${Time.shortDate(h.fromAt)} al ${Time.shortDate(h.toAt)}", fontWeight = FontWeight.SemiBold)
                                Text("${h.matched} coinciden · ${h.onlyBank + h.onlyApp} diferencias · ${h.userName.ifBlank { "—" }} · ${Time.shortDate(h.createdAt)}", fontSize = 12.sp, color = ex.muted)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(Money.format(h.bankBalance, sym), fontWeight = FontWeight.Bold)
                                val d = h.bankBalance - h.appBalance
                                Text(if (d == 0L) "cuadró" else "diferencia ${Money.format(d, sym)}", fontSize = 12.sp, color = if (d == 0L) ex.ok else ex.danger)
                            }
                        }
                    }
                }
            }
        }
    }
    expenseOf?.let { r -> ReconEntryDialog(id, r, onDismiss = { expenseOf = null }) { expenseOf = null; tick++ } }
    missingOf?.let { c -> TransferMissingDialog(c, onDismiss = { missingOf = null }) { missingOf = null; tick++ } }
    if (finishing) {
        val rows = list.orEmpty()
        val confirm = rows.count { it.status == BankReconcile.MATCH && it.move?.status == Banks.PENDING }
        val diff = (bankBalance ?: 0) - (appBalance ?: 0)
        com.vitrinapos.ui.components.ConfirmDialog(
            "Terminar cuadre",
            "Se guarda el cuadre con ${rows.size} filas" + (if (confirm > 0) " y se confirman $confirm transferencias que salieron en el banco" else "") + ". " +
                if (diff == 0L) "El banco y Vitrina cuadran." else "Queda una diferencia de ${Money.format(diff, sym)}.",
            "Terminar cuadre",
            onConfirm = {
                finishing = false
                val l = loaded ?: return@ConfirmDialog
                scope.launch {
                    runCatching { app.repo.finishRecon(id, l.statement, rows, bankBalance ?: 0, appBalance ?: 0, l.fileName) }
                        .onSuccess { app.toast("Cuadre guardado"); loaded = null; tick++ }
                        .onFailure { app.toast(it.message ?: "No se pudo guardar el cuadre") }
                }
            },
            onDismiss = { finishing = false },
        )
    }
}

/** Una cifra arriba del cuadre. */
@Composable
private fun Figure(label: String, value: String, modifier: Modifier, color: Color? = null, background: Color? = null, sub: String? = null) {
    AppCard(modifier, color = background ?: MaterialTheme.colorScheme.surface) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Black, color = color ?: MaterialTheme.colorScheme.onSurface, maxLines = 1)
        if (sub != null) Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

@Composable
private fun StatusPill(status: String) {
    val ex = AppTheme.extra
    when (status) {
        BankReconcile.MATCH -> Pill("Coincide", ex.ok, ex.okSoft)
        BankReconcile.ONLY_BANK -> Pill("Solo en el banco", ex.warn, ex.warnSoft)
        else -> Pill("No está en el banco", ex.danger, ex.dangerSoft)
    }
}

private fun amountText(a: Long, sym: String) = (if (a >= 0) "+" else "−") + Money.format(kotlin.math.abs(a), sym).removePrefix(sym).trim()

@Composable
private fun ReconTable(rows: List<ReconMatch>, sym: String, onExpense: (ReconMatch) -> Unit, onMissing: (ReconMatch) -> Unit) {
    val ex = AppTheme.extra
    val w = listOf(0.7f, 2.6f, 1.2f, 2.2f, 1.4f, 1.5f)
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.padding(vertical = 6.dp)) {
            listOf("Fecha", "En el banco", "Monto", "En Vitrina", "Estado", "").forEachIndexed { i, h ->
                Text(h, Modifier.weight(w[i]).padding(end = 10.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.muted, textAlign = if (i == 2) TextAlign.End else TextAlign.Start)
            }
        }
        rows.forEach { r ->
            Divider()
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Time.shortDate(r.date), Modifier.weight(w[0]), fontSize = 13.sp, maxLines = 1)
                Text(r.line?.let { l -> l.text.ifBlank { l.ref.ifBlank { "Movimiento" } } } ?: "—", Modifier.weight(w[1]).padding(end = 10.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(amountText(r.amount, sym), Modifier.weight(w[2]).padding(end = 10.dp), fontSize = 13.sp, textAlign = TextAlign.End, maxLines = 1,
                    color = if (r.amount < 0) ex.danger else MaterialTheme.colorScheme.onSurface, fontWeight = if (r.amount < 0) FontWeight.Bold else FontWeight.Normal)
                Text(r.move?.let { m -> m.note.ifBlank { Banks.kindLabel(m.kind) } } ?: "—", Modifier.weight(w[3]).padding(end = 10.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.weight(w[4])) { StatusPill(r.status) }
                Row(Modifier.weight(w[5]), horizontalArrangement = Arrangement.End) { RowAction(r, onExpense, onMissing) }
            }
        }
    }
}

@Composable
private fun RowAction(r: ReconMatch, onExpense: (ReconMatch) -> Unit, onMissing: (ReconMatch) -> Unit, canMissing: Boolean = true) {
    when {
        r.status == BankReconcile.ONLY_BANK -> TextButton(onClick = { onExpense(r) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(if (r.amount < 0) "Anotar como gasto" else "Anotar como entrada", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
        }
        r.status == BankReconcile.ONLY_APP && r.move?.status == Banks.PENDING && canMissing -> TextButton(onClick = { onMissing(r) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text("Marcar “No llegó”", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
        }
    }
}

@Composable
private fun ReconPhoneRow(r: ReconMatch, sym: String, canMissing: Boolean, onExpense: () -> Unit, onMissing: () -> Unit) {
    val ex = AppTheme.extra
    Column(Modifier.padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.line?.text?.ifBlank { null } ?: r.move?.note?.ifBlank { null } ?: "Movimiento", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            Text(amountText(r.amount, sym), fontWeight = FontWeight.Bold, color = if (r.amount < 0) ex.danger else MaterialTheme.colorScheme.onSurface)
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Time.shortDate(r.date) + (r.move?.takeIf { r.line != null }?.let { " · ${it.note.substringBefore(" · ")}" } ?: ""), Modifier.weight(1f), fontSize = 12.sp, color = ex.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            StatusPill(r.status)
        }
        if (r.status != BankReconcile.MATCH) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RowAction(r, { onExpense() }, { onMissing() }, canMissing)
        }
    }
}

/** "Anotar como gasto" (o como entrada) una fila que solo está en el banco, con la fecha del banco. */
@Composable
private fun ReconEntryDialog(accountId: Long, r: ReconMatch, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val line = r.line ?: return
    val income = line.amount > 0
    val cats = Accounting.categories(app.settings)
    var note by remember { mutableStateOf(line.text.ifBlank { if (income) "Entrada del banco" else "Cargo del banco" }) }
    var category by remember { mutableStateOf<String?>(if (income) null else cats.firstOrNull { it.contains("banc", true) }) }
    var busy by remember { mutableStateOf(false) }
    Sheet(onDismiss, footer = {
        Button(
            onClick = {
                busy = true
                scope.launch {
                    runCatching {
                        app.repo.bankEntry(accountId, kotlin.math.abs(line.amount), note, category.orEmpty(), Banks.FORM_DEBIT, line.ref, income = income, at = line.date + 12 * 3_600_000L)
                    }.onSuccess { app.toast(if (income) "Entrada anotada" else "Gasto anotado"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo anotar") }
                }
            },
            enabled = !busy && note.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
        ) { Text(if (income) "Anotar entrada" else "Anotar gasto", fontWeight = FontWeight.Bold) }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
    }) {
        Text(if (income) "Anotar como entrada" else "Anotar como gasto", style = MaterialTheme.typography.titleLarge)
        Text("${Time.longDate(line.date)} · ${Money.format(kotlin.math.abs(line.amount), sym)}", fontWeight = FontWeight.SemiBold)
        TextInput(note, { note = it.take(120) }, if (income) "¿De qué es?" else "¿Qué fue?")
        if (!income) DropdownField("Categoría", category, cats, { it }, { category = it }, noneLabel = "Sin clasificar")
        Text(if (income) "Entra al banco con la fecha del estado de cuenta (no es una venta)." else "Sale del banco con la fecha del estado de cuenta y queda en los gastos del mes.",
            fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

/** Elegir a mano qué es cada columna cuando el archivo del banco no se reconoce solo. */
@Composable
private fun ColumnChooser(l: LoadedStatement, onApply: (List<StatementField?>, Int) -> Unit) {
    val ex = AppTheme.extra
    val found = BankReconcile.findHeader(l.rows)
    var header by remember { mutableStateOf(found.coerceAtLeast(0)) }
    val width = l.rows.maxOfOrNull { it.size } ?: 0
    var map by remember(header) { mutableStateOf(BankReconcile.guess(l.rows.getOrNull(header).orEmpty()).let { g -> List(width) { g.getOrNull(it) } }) }
    AppCard {
        Text("¿Qué es cada columna?", fontWeight = FontWeight.Bold)
        Text("No se reconocieron solas. Elige al menos la fecha y el monto (o el débito y el crédito).", fontSize = 13.sp, color = ex.muted)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Los títulos están en la fila ${header + 1}", Modifier.weight(1f), fontSize = 13.sp)
            TextButton(onClick = { if (header > 0) header-- }) { Text("Arriba") }
            TextButton(onClick = { if (header < l.rows.size - 2) header++ }) { Text("Abajo") }
        }
    }
    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(width) { c ->
            AppCard(Modifier.width(210.dp)) {
                Text(l.rows.getOrNull(header)?.getOrNull(c)?.ifBlank { null } ?: "Columna ${c + 1}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                l.rows.drop(header + 1).take(3).forEach { r -> Text(r.getOrNull(c).orEmpty().ifBlank { "—" }, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.height(6.dp))
                DropdownField("Es", map.getOrNull(c), StatementField.entries.toList(), { it.label }, { f ->
                    map = map.mapIndexed { i, old -> if (i == c) f else if (f != null && f != StatementField.IGNORE && old == f) null else old }
                }, noneLabel = "No usar")
            }
        }
    }
    val ok = StatementField.DATE in map && (StatementField.AMOUNT in map || StatementField.DEBIT in map || StatementField.CREDIT in map)
    Button(onClick = { onApply(map, header) }, enabled = ok, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Usar estas columnas", fontWeight = FontWeight.Bold) }
    if (!ok) Text("Falta la fecha o el monto.", fontSize = 12.sp, color = ex.danger)
}
