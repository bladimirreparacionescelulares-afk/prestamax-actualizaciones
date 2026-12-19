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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportReview
import com.vitrinapos.data.ImportReview.Cell
import com.vitrinapos.data.ImportReview.Eval
import com.vitrinapos.data.ImportReview.Field
import com.vitrinapos.data.ImportReview.Kind
import com.vitrinapos.data.ImportRowView
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SheetEdit
import com.vitrinapos.data.fmtQty
import androidx.compose.ui.platform.testTag
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

// ================= Importar productos · paso 3 "Revisar y corregir" =================

/** Los filtros de la lista. */
private enum class ReviewFilter(val title: String) {
    ALL("Todos"), NO_PRICE("Falta precio"), NEW("Nuevos"), EXISTING("Ya existen"), WEIGHED("Por peso"), HINT("¿Por peso?"), ERROR("Con error");

    fun matches(e: Eval, ctx: ImportReview.Ctx) = when (this) {
        ALL -> true
        NO_PRICE -> e.kind == Kind.NO_PRICE
        NEW -> e.kind == Kind.NEW
        EXISTING -> e.existing != null && e.kind != Kind.ERROR
        WEIGHED -> e.kind != Kind.ERROR && ImportReview.weighed(e)
        HINT -> ImportReview.hinted(e, ctx)
        ERROR -> e.kind == Kind.ERROR
    }
}

/** Qué hacer si el producto ya existe (el texto de la píldora). */
private val policies = listOf(
    ImportPolicy.PRICES to "Actualizar precio y costo", ImportPolicy.ADD_STOCK to "Actualizar y sumar la existencia",
    ImportPolicy.SET_STOCK to "Actualizar y reemplazar la existencia", ImportPolicy.SKIP to "No tocarlo",
)

/** Cuántas filas se pintan de una vez (con "Ver más" al final). */
private const val PAGE = 300

private val blue = Color(0xFF1E63C6)
private val blueSoft = Color(0xFFE6EFFC)

/**
 * El paso 3: lo que viene en el archivo como la lista de Escanear y crear. Costo, precio y "Tengo" (y el nombre y la
 * categoría) se escriben ahí mismo; Enter baja y Tab pasa a la derecha. Nada se guarda hasta "Terminar".
 */
@Composable
internal fun ColumnScope.ImportReviewStep(
    view: List<ImportRowView>, policy: String, onPolicy: (String) -> Unit,
    /** Lo corregido y lo quitado: se cambian con una función sobre el valor de ese momento (dos cambios seguidos no se pisan). */
    edits: Map<Cell, String>, onEdits: ((Map<Cell, String>) -> Map<Cell, String>) -> Unit, removed: Set<Int>, onRemoved: ((Set<Int>) -> Set<Int>) -> Unit,
    wide: Boolean, progress: Pair<Int, Int>?, onExportErrors: (List<ImportRowView>) -> Unit,
    onFinish: (List<com.vitrinapos.data.ImportItem>) -> Unit, onCancel: () -> Unit,
    /** Los que se marcan "por peso" aquí se venden por esta unidad (la elegida en "¿Qué es cada columna?"). */
    weightUnit: String = "lb",
) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val s = app.settings
    val seeCost = app.can(Permission.REPORTS) || app.can(Permission.COST_EDIT)
    val costEdit = app.can(Permission.COST_EDIT)
    val areas = app.areasOn()
    val lines = remember(view) { ImportReview.lines(view) }
    val byRow = remember(lines) { lines.associateBy { it.row } }
    val ctx = remember(products, policy, categories, seeCost, costEdit, s.taxRate, areas) {
        ImportReview.Ctx(products, policy, s.taxRate, categories.associate { it.id to it.name }, { p -> if (areas) app.areaOf(p)?.name.orEmpty() else "" },
            seeCost = seeCost, costEdit = costEdit, sym = s.currencySymbol)
    }
    val evals = remember(lines, edits, removed, ctx) { ImportReview.evaluate(lines, edits, removed, ctx) }
    val byEval = remember(evals) { evals.filterNotNull().associateBy { it.line.row } }
    val counts = ImportReview.counts(evals)
    var filter by remember { mutableStateOf(ReviewFilter.ALL) }
    // Las filas del filtro se toman al elegirlo: la que se corrige no se va de la lista mientras se escribe.
    val shownRows = remember(filter, lines, removed, ctx) {
        val l = evals.filterNotNull().filter { filter.matches(it, ctx) }
        (if (wide) l else l.sortedBy { e -> when { e.kind == Kind.NO_PRICE -> 0; e.belowCost || e.kind == Kind.ERROR -> 1; else -> 2 } }).map { it.line.row }
    }
    val shown = shownRows.mapNotNull { byEval[it] }
    var limit by remember(filter) { mutableStateOf(PAGE) }
    var bulkOpen by remember { mutableStateOf(false) }
    var askNoPrice by remember { mutableStateOf(false) }
    var askCancel by remember { mutableStateOf(false) }
    val toImport = ImportReview.toImport(evals)
    // Por peso: los que ya van por peso, los que lo parecen por su nombre y los códigos que parecen etiquetas de la báscula.
    val weighedCount = evals.count { it != null && it.kind != Kind.ERROR && ImportReview.weighed(it) }
    val hintRows = evals.filterNotNull().filter { ImportReview.hinted(it, ctx) }
    val weighCols = weighedCount > 0 || hintRows.isNotEmpty()
    // Solo si el negocio usa la báscula (etiquetas encendidas o productos por peso): si no, ningún código se confunde.
    val usesScale = s.scaleOn || weighedCount > 0 || products.any { it.active == 1L && com.vitrinapos.data.Scale.isWeight(it.unit) }
    val scaleLike = remember(evals, s.scalePrefixes, usesScale) { if (usesScale) ImportReview.scaleLikeCodes(evals, com.vitrinapos.data.Scale.prefixes(s)) else emptyList() }
    // "Dejarlos así" o "Darles un código nuevo": se pregunta una sola vez (al terminar).
    var scaleLikeDone by remember { mutableStateOf(false) }
    var askScaleLike by remember { mutableStateOf(false) }
    fun mark(rows: List<Eval>) {
        if (rows.isEmpty()) return
        onEdits { ImportReview.markWeighed(it, byRow, rows, weightUnit) }
        val u = if (weightUnit == "kg") "kilo" else "libra"
        app.toast(if (rows.size == 1) "${rows[0].item?.name.orEmpty()} se vende por $u" else "${rows.size} productos se venden por $u")
    }

    fun put(row: Int, f: Field, raw: String) {
        val l = byRow[row] ?: return
        ImportReview.check(f, raw)?.let { app.toast("$it: no se cambió"); return }
        onEdits { ImportReview.put(it, l, f, raw) }
    }
    fun remove(e: Eval) {
        onRemoved { it + e.line.row }
        val name = e.item?.name?.ifBlank { null } ?: "Fila ${e.line.row}"
        app.toastAction("Se quitó «$name» de esta importación", "Deshacer") { onRemoved { it - e.line.row } }
    }
    fun finish() = onFinish(toImport)
    /** Sigue con lo corregido en [e] (lo de recién, que todavía no llegó a la pantalla). */
    fun proceed(e: Map<Cell, String>) {
        val ev = ImportReview.evaluate(lines, e, removed, ctx)
        if (ImportReview.counts(ev).noPrice > 0) askNoPrice = true else onFinish(ImportReview.toImport(ev))
    }
    val askFinish = { if (scaleLike.isNotEmpty() && !scaleLikeDone) askScaleLike = true else if (counts.noPrice > 0) askNoPrice = true else finish() }
    val askLeave = { if (edits.isNotEmpty() || removed.isNotEmpty()) askCancel = true else onCancel() }

    if (askNoPrice) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { askNoPrice = false },
        title = { Text("${counts.noPrice} sin precio no se van a crear") },
        text = { Text("Un producto sin precio no se puede vender. Si terminas ahora, ${if (counts.noPrice == 1) "ese no se crea" else "esos no se crean"} y lo demás sí. Si los quieres, ponles precio en la lista (o usa Cambiar varios).") },
        confirmButton = { TextButton(onClick = { askNoPrice = false; finish() }) { Text(finishLabel(counts, toImport.isEmpty()) + " sin ellos") } },
        dismissButton = { TextButton(onClick = { askNoPrice = false; filter = ReviewFilter.NO_PRICE }) { Text("Ponerles precio") } },
    )
    if (askScaleLike) ScaleLikeDialog(scaleLike, onDismiss = { askScaleLike = false },
        onNewCodes = {
            askScaleLike = false; scaleLikeDone = true
            val next = ImportReview.newCodes(edits, byRow, scaleLike, ctx)
            onEdits { next }
            app.toast("${scaleLike.size} ${if (scaleLike.size == 1) "producto lleva" else "productos llevan"} un código nuevo de Vitrina")
            proceed(next)
        },
        onKeep = { askScaleLike = false; scaleLikeDone = true; proceed(edits) })
    if (askCancel) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { askCancel = false },
        title = { Text("¿Salir sin importar?") },
        text = { Text("Nada se guardó. Se pierde lo que corregiste aquí (${edits.keys.map { it.row }.toSet().size + removed.size} filas).") },
        confirmButton = { TextButton(onClick = { askCancel = false; onCancel() }) { Text("Salir sin importar", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askCancel = false }) { Text("Seguir revisando") } },
    )
    if (bulkOpen) ReviewBulkDialog(shown, ctx, filter == ReviewFilter.NO_PRICE, s.pricesIncludeTax, onDismiss = { bulkOpen = false }) { ch ->
        val next = ImportReview.apply(edits, byRow, ch)
        val n = ch.keys.count { next[it] != edits[it] }
        onEdits { ImportReview.apply(it, byRow, ch) }
        app.toast(if (n == 0) "No cambió nada" else "$n ${if (n == 1) "fila quedó" else "filas quedaron"} en amarillo")
    }

    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
    // Ventana baja (Windows sin pantalla completa): tarjetas de arriba sin la línea de ayuda.
    val short = maxHeight < 640.dp
    Column(Modifier.fillMaxSize()) {
    val tools: @Composable () -> Unit = {
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(onClick = { bulkOpen = true }, enabled = shown.isNotEmpty()) {
                Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                Text("Cambiar varios · ${"%,d".format(shown.size)} que se ven", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
            }
            PolicyPill(policy, onPolicy)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        if (wide) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                fun sub(t: String) = if (short) "" else t
                Stat("En el archivo", counts.rows - counts.removed, sub("filas con producto" + if (counts.removed > 0) " · ${counts.removed} quitadas" else ""), 0, filter == ReviewFilter.ALL, Modifier.weight(1f)) { filter = ReviewFilter.ALL }
                Stat("Nuevos", counts.new, sub("se crean al terminar"), 1, filter == ReviewFilter.NEW, Modifier.weight(1f)) { filter = ReviewFilter.NEW }
                Stat("Ya existen", counts.update + counts.same, sub("se les cambia lo que traiga el archivo"), 0, filter == ReviewFilter.EXISTING, Modifier.weight(1f)) { filter = ReviewFilter.EXISTING }
                Stat("Falta precio", counts.noPrice, sub("ponlos abajo · sin precio no se pueden crear"), 2, filter == ReviewFilter.NO_PRICE, Modifier.weight(1f)) { filter = ReviewFilter.NO_PRICE }
                if (counts.error > 0) Stat("Con error", counts.error, sub("no se importan · corrígelos en el archivo"), 3, filter == ReviewFilter.ERROR, Modifier.weight(1f)) { filter = ReviewFilter.ERROR }
            }
        } else {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Nuevos", counts.new, "", 1, filter == ReviewFilter.NEW, Modifier.weight(1f)) { filter = if (filter == ReviewFilter.NEW) ReviewFilter.ALL else ReviewFilter.NEW }
                Stat("Falta precio", counts.noPrice, "", 2, filter == ReviewFilter.NO_PRICE, Modifier.weight(1f)) { filter = if (filter == ReviewFilter.NO_PRICE) ReviewFilter.ALL else ReviewFilter.NO_PRICE }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    val filters = ReviewFilter.entries.map { f ->
        f to when (f) {
            ReviewFilter.ALL -> counts.rows - counts.removed; ReviewFilter.NO_PRICE -> counts.noPrice; ReviewFilter.NEW -> counts.new
            ReviewFilter.EXISTING -> counts.update + counts.same; ReviewFilter.ERROR -> counts.error
            ReviewFilter.WEIGHED -> weighedCount; ReviewFilter.HINT -> hintRows.size
        }
    }.filter { (f, n) -> n > 0 || f == filter || f == ReviewFilter.ALL || (f !in setOf(ReviewFilter.ERROR, ReviewFilter.WEIGHED, ReviewFilter.HINT) && !weighCols) }
    // "N productos parecen por peso por su nombre": se marcan todos de una vez (o uno a uno en su fila).
    if (hintRows.isNotEmpty()) WeighHintBanner(hintRows.size, wide) { mark(hintRows) }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        if (wide) ReviewTable(shown, limit, { limit += PAGE }, filters, filter, { filter = it }, edits, ctx, compact = maxWidth < 1100.dp, tools = tools,
            errors = counts.error, onExportErrors = { onExportErrors(view.filter { v -> byEval[v.row]?.kind == Kind.ERROR }) }, onPut = ::put, onRemove = ::remove,
            weighCols = weighCols, onWeigh = { e -> mark(listOf(e)) })
        else ReviewCards(shown, limit, { limit += PAGE }, filters, filter, { filter = it }, edits, ctx, tools, onPut = ::put, onRemove = ::remove, onWeigh = { e -> mark(listOf(e)) })
    }
    // Abajo: lo que falta y Terminar.
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
        progress?.let { (d, t) -> LinearProgressIndicator(progress = { d.toFloat() / t }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
        val pending = listOfNotNull(
            counts.noPrice.takeIf { it > 0 }?.let { "$it sin precio no se pueden crear" },
            counts.below.takeIf { it > 0 }?.let { "$it por revisar" },
            counts.error.takeIf { it > 0 }?.let { "$it con error no se importan" },
        ).joinToString(" · ")
        val note: @Composable (Modifier) -> Unit = { m ->
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface, fontSize = if (wide) 15.sp else 13.sp)) { append("Nada se guarda todavía.") }
                if (pending.isNotEmpty()) append("  $pending")
                if (wide) append("  · Al terminar se puede deshacer por 24 horas.")
            }, m, fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
        }
        val busy = progress != null
        val label = if (busy) "Importando ${progress!!.first} de ${progress.second}…" else finishLabel(counts, toImport.isEmpty())
        if (wide) Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            note(Modifier.weight(1f).padding(end = 12.dp))
            OutlinedButton(onClick = askLeave, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp),
                border = BorderStroke(1.dp, AppTheme.extra.line)) { Text("Cancelar", color = AppTheme.extra.danger, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Button(onClick = askFinish, enabled = !busy && toImport.isNotEmpty(), shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp)) {
                Text(label, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        } else Column(Modifier.padding(top = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                note(Modifier.weight(1f))
                TextButton(onClick = askLeave, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Cancelar", color = AppTheme.extra.danger, fontWeight = FontWeight.Bold) }
            }
            Button(onClick = askFinish, enabled = !busy && toImport.isNotEmpty(), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(50.dp),
                contentPadding = PaddingValues(horizontal = 10.dp)) { Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
    }
    }
}

/** "Terminar: crear 121 y actualizar 24". */
private fun finishLabel(c: ImportReview.Counts, empty: Boolean): String = when {
    empty -> "Terminar"
    c.update == 0 -> "Terminar: crear ${"%,d".format(c.new)}"
    c.new == 0 -> "Terminar: actualizar ${"%,d".format(c.update)}"
    else -> "Terminar: crear ${"%,d".format(c.new)} y actualizar ${"%,d".format(c.update)}"
}

@Composable
private fun Stat(label: String, n: Int, sub: String, tone: Int, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val (bg, border, fg) = when (tone) {
        1 -> Triple(if (ex.isDark) Color(0xFF1C2A40) else blueSoft, if (ex.isDark) Color(0xFF2A3D5C) else Color(0xFFCDDCF5), if (ex.isDark) Color(0xFF8FB4F0) else blue)
        2 -> Triple(ex.warnSoft, ex.warn.copy(alpha = 0.3f), ex.warn)
        3 -> Triple(ex.dangerSoft, ex.danger.copy(alpha = 0.3f), ex.danger)
        else -> Triple(MaterialTheme.colorScheme.surface, ex.line, MaterialTheme.colorScheme.onSurface)
    }
    Surface(onClick = onClick, modifier = modifier.fillMaxHeight(), shape = RoundedCornerShape(16.dp), color = bg,
        border = BorderStroke(if (on) 2.dp else 1.dp, if (on) fg.copy(alpha = 0.8f) else border)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(label, fontSize = 12.5.sp, color = ex.muted, maxLines = 1)
            Text("%,d".format(n), fontSize = 24.sp, fontWeight = FontWeight.Black, color = fg, lineHeight = 28.sp)
            if (sub.isNotEmpty()) Text(sub, fontSize = 11.5.sp, color = ex.muted, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Pill(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(99.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Row(Modifier.heightIn(min = 38.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}

/** "Si el producto ya existe: Actualizar precio y costo ▾". */
@Composable
private fun PolicyPill(policy: String, onPolicy: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Pill(onClick = { open = true }) {
            Text(buildAnnotatedString {
                append("Si el producto ya existe: ")
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(policies.firstOrNull { it.first == policy }?.second ?: "") }
                append("  ▾")
            }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(open, { open = false }) {
            policies.forEach { (k, l) ->
                DropdownMenuItem({ Text(l, fontWeight = if (k == policy) FontWeight.Bold else FontWeight.Normal) }, { open = false; if (k != policy) onPolicy(k) })
            }
        }
    }
}

/** Los botones de filtro: Todos · Falta precio · Nuevos · Ya existen · Con error. */
@Composable
private fun FilterChips(filters: List<Pair<ReviewFilter, Int>>, selected: ReviewFilter, onPick: (ReviewFilter) -> Unit, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    Row(modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        filters.forEach { (f, n) ->
            val on = f == selected
            Text("${f.title} · ${"%,d".format(n)}", Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) ex.okSoft else MaterialTheme.colorScheme.surface)
                .border(1.dp, if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else ex.line, RoundedCornerShape(99.dp))
                .clickable { onPick(f) }.padding(horizontal = 12.dp, vertical = 6.dp),
                fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
    }
}

/** Cómo se pinta una celda: corregida o distinta de lo que hay (amarilla), falta el precio (ámbar) o precio bajo el costo (roja). */
private enum class Tone { PLAIN, CHANGED, MISSING, BAD }

private fun tone(e: Eval, f: Field, edits: Map<Cell, String>, ctx: ImportReview.Ctx): Tone {
    if (f == Field.PRICE && e.kind == Kind.NO_PRICE) return Tone.MISSING
    if (f == Field.PRICE && e.belowCost) return Tone.BAD
    if (ImportReview.edited(edits, e.line.row, f)) return Tone.CHANGED
    if (ImportReview.before(e, f, ctx)?.startsWith("antes") == true) return Tone.CHANGED
    return Tone.PLAIN
}

@Composable
private fun kindChip(e: Eval): Triple<String, Color, Color> {
    val ex = AppTheme.extra
    return when {
        e.belowCost -> Triple("Precio menor que el costo", ex.danger, ex.dangerSoft)
        e.kind == Kind.NEW -> Triple(e.note, if (ex.isDark) Color(0xFF8FB4F0) else blue, if (ex.isDark) Color(0xFF1C2A40) else blueSoft)
        e.kind == Kind.NO_PRICE -> Triple(e.note, ex.warn, ex.warnSoft)
        e.kind == Kind.ERROR -> Triple(e.note, ex.danger, ex.dangerSoft)
        e.kind == Kind.UPDATE -> Triple(e.note, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), MaterialTheme.colorScheme.surfaceContainerHigh)
        else -> Triple(e.note, ex.muted, MaterialTheme.colorScheme.surfaceContainer)
    }
}

// ---------------- Por peso ----------------

/** "Por peso · 4" (verde) o "¿Por peso?" (amarillo: se toca para marcar la fila). Nada en las demás. */
@Composable
private fun WeighTag(e: Eval, ctx: ImportReview.Ctx, onWeigh: (Eval) -> Unit, number: Boolean = true) {
    val ex = AppTheme.extra
    val shape = RoundedCornerShape(99.dp)
    when {
        e.kind != Kind.ERROR && ImportReview.weighed(e) -> {
            val n = if (number) ImportReview.scaleNumberOf(e) else ""
            Text("Por peso" + if (n.isNotBlank()) " · $n" else "", Modifier.clip(shape).background(ex.okSoft).padding(horizontal = 8.dp, vertical = 3.dp),
                color = ex.ok, fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
        ImportReview.hinted(e, ctx) -> Text("¿Por peso?", Modifier.clip(shape).background(ex.warnSoft).clickable { onWeigh(e) }
            .padding(horizontal = 8.dp, vertical = 3.dp).testTag("por-peso-${e.line.row}"),
            color = if (ex.isDark) ex.warn else Color(0xFF9A6700), fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** La franja amarilla: "4 productos parecen por peso por su nombre (dicen "libra", "lb" o "granel")" · Marcarlos por peso. */
@Composable
private fun WeighHintBanner(n: Int, wide: Boolean, onMark: () -> Unit) {
    val ex = AppTheme.extra
    val fg = if (ex.isDark) ex.warn else Color(0xFF7A4B00)
    val text = boldText("**$n ${if (n == 1) "producto parece" else "productos parecen"} por peso** por su nombre (dice${if (n == 1) "" else "n"} \"libra\", \"lb\" o \"granel\").")
    val button: @Composable () -> Unit = {
        Button(onClick = onMark, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("marcar-por-peso"), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Marcarlos por peso", fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
    val m = Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(14.dp)).background(ex.warnSoft).padding(horizontal = 14.dp, vertical = 10.dp)
    if (wide) Row(m, verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = fg, fontSize = 14.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f).padding(end = 12.dp)); button()
    } else Column(m) {
        Text(text, color = fg, fontSize = 13.5.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 8.dp)); button()
    }
}

/**
 * Antes de terminar: los productos nuevos con un código de 13 números que empieza como las etiquetas de la báscula
 * (20…). "Darles un código nuevo de Vitrina" o "Dejarlos así" (sirve si la báscula usa otro prefijo).
 */
@Composable
private fun ScaleLikeDialog(rows: List<Eval>, onDismiss: () -> Unit, onNewCodes: () -> Unit, onKeep: () -> Unit) {
    val ex = AppTheme.extra
    val n = rows.size
    val starts = rows.mapNotNull { it.item?.code?.take(2) }.distinct().sorted()
    val first = rows.first().item
    val other = (20..29).map { it.toString() }.firstOrNull { it !in starts } ?: "21"
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth(0.94f), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(22.dp)) {
                Text("Antes de terminar", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 12.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.dangerSoft).padding(horizontal = 16.dp, vertical = 14.dp).testTag("codigos-bascula")) {
                    Text(boldText("**$n ${if (n == 1) "producto tiene" else "productos tienen"} un código que empieza con ${andList(starts)}** (como las etiquetas de la báscula). " +
                        "Al escanear${if (n == 1) "lo" else "los"}, Vitrina podría tomar${if (n == 1) "lo" else "los"} por una etiqueta."), color = ex.danger, fontSize = 14.sp, lineHeight = 19.sp)
                    Text("Ej.: ${first?.name.orEmpty()} · ${first?.code.orEmpty()}", color = ex.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 14.dp)) {
                    Button(onClick = onNewCodes, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("codigo-nuevo")) { Text("Darles un código nuevo de Vitrina", fontWeight = FontWeight.Bold) }
                    OutlinedButton(onClick = onKeep, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("dejarlos-asi")) { Text("Dejarlos así", fontWeight = FontWeight.Bold) }
                }
                Text("\"Dejarlos así\" funciona si tu báscula usa otro prefijo (por ejemplo, $other).", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}

// ---------------- Computadora: la tabla ----------------

private val fields = Field.cells

@Composable
private fun ReviewTable(
    shown: List<Eval>, limit: Int, onMore: () -> Unit, filters: List<Pair<ReviewFilter, Int>>, filter: ReviewFilter, onFilter: (ReviewFilter) -> Unit,
    edits: Map<Cell, String>, ctx: ImportReview.Ctx, compact: Boolean, tools: @Composable () -> Unit, errors: Int, onExportErrors: () -> Unit,
    onPut: (Int, Field, String) -> Unit, onRemove: (Eval) -> Unit,
    /** Con productos por peso: las columnas Unidad y Báscula, y "¿Por peso?" en la fila (se toca para marcarla). */
    weighCols: Boolean = false, onWeigh: (Eval) -> Unit = {},
) {
    val ex = AppTheme.extra
    val rows = shown.take(limit)
    val list = rememberLazyListState()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val focus = remember { HashMap<Pair<Int, Int>, FocusRequester>() }
    fun requester(row: Int, col: Int) = focus.getOrPut(row to col) { FocusRequester() }
    /** Enter baja (y sube con Mayús), Tab pasa a la derecha (Mayús+Tab a la izquierda); salta lo que no se edita. */
    fun move(row: Int, col: Int, dRow: Int, dCol: Int) {
        var i = rows.indexOfFirst { it.line.row == row }
        if (i < 0) return
        var c = col
        var guard = 0
        do {
            if (dCol != 0) { c += dCol; if (c > fields.lastIndex) { c = 0; i++ } else if (c < 0) { c = fields.lastIndex; i-- } } else i += dRow
            if (i !in rows.indices) return
        } while (!ImportReview.editable(rows[i], fields[c], ctx) && ++guard < 400)
        val target = i; val tc = c
        scope.launch {
            val first = list.firstVisibleItemIndex
            val count = list.layoutInfo.visibleItemsInfo.size
            if (target < first || target > first + count - 2) list.scrollToItem((target - 1).coerceAtLeast(0))
            delay(16)
            runCatching { requester(rows[target].line.row, tc).requestFocus() }
        }
    }
    val codeW = 118.dp; val catW = if (compact) 116.dp else 132.dp; val moneyW = 100.dp; val stockW = 78.dp; val whatW = if (compact) 170.dp else 220.dp
    val unitW = 70.dp; val scaleW = 64.dp
    Surface(Modifier.fillMaxWidth().fillMaxHeight(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Lo que viene en el archivo", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, maxLines = 1)
                    Text(buildAnnotatedString {
                        append("Escribe como en Excel · ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Enter") }; append(" baja · ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Tab") }; append(" a la derecha · el zafacón quita la fila")
                    }, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilterChips(filters, filter, onFilter, Modifier.widthIn(max = 640.dp))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Head("Fila", Modifier.width(44.dp).padding(start = 8.dp))
                Head("Producto", Modifier.weight(1f).padding(start = 9.dp))
                if (!compact) Head("Código", Modifier.width(codeW))
                Head("Categoría", Modifier.width(catW).padding(start = 9.dp))
                Head("Costo", Modifier.width(moneyW).padding(start = 6.dp))
                Head("Precio", Modifier.width(moneyW).padding(start = 6.dp))
                Head("Tengo", Modifier.width(stockW).padding(start = 6.dp))
                if (weighCols) {
                    Head("Unidad", Modifier.width(unitW).padding(start = 10.dp))
                    Head("Báscula", Modifier.width(scaleW).padding(start = 6.dp))
                }
                Head("Qué pasa", Modifier.width(whatW).padding(start = 10.dp))
                Spacer(Modifier.width(40.dp))
            }
            if (rows.isEmpty()) Text("Nada en este filtro.", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 18.dp, horizontal = 8.dp))
            TouchLazyColumn(Modifier.weight(1f), state = list) {
                itemsIndexed(rows, key = { _, e -> e.line.row }) { i, e ->
                    val row = e.line.row
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$row", Modifier.width(44.dp).padding(start = 8.dp), fontSize = 12.sp, color = ex.muted)
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            ReviewCell(e, Field.NAME, edits, ctx, Modifier.fillMaxWidth(), requester(row, 0), plain = true, onMove = { dr, dc -> move(row, 0, dr, dc) }) { onPut(row, Field.NAME, it) }
                            val code = e.item?.code.orEmpty()
                            if (compact && code.isNotBlank()) Text(code, fontSize = 11.5.sp, color = ex.muted, maxLines = 1, modifier = Modifier.padding(start = 9.dp))
                        }
                        if (!compact) Text(e.item?.code.orEmpty().ifBlank { "—" }, Modifier.width(codeW).padding(end = 6.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        ReviewCell(e, Field.CATEGORY, edits, ctx, Modifier.width(catW), requester(row, 1), plain = true,
                            suffix = if (ctx.newCategory(e.item?.category.orEmpty())) "(nueva)" else "", onMove = { dr, dc -> move(row, 1, dr, dc) }) { onPut(row, Field.CATEGORY, it) }
                        ReviewCell(e, Field.COST, edits, ctx, Modifier.width(moneyW).padding(start = 6.dp), requester(row, 2), onMove = { dr, dc -> move(row, 2, dr, dc) }) { onPut(row, Field.COST, it) }
                        ReviewCell(e, Field.PRICE, edits, ctx, Modifier.width(moneyW).padding(start = 6.dp), requester(row, 3), onMove = { dr, dc -> move(row, 3, dr, dc) }) { onPut(row, Field.PRICE, it) }
                        ReviewCell(e, Field.STOCK, edits, ctx, Modifier.width(stockW).padding(start = 6.dp), requester(row, 4), onMove = { dr, dc -> move(row, 4, dr, dc) }) { onPut(row, Field.STOCK, it) }
                        if (weighCols) {
                            val weighed = ImportReview.weighed(e)
                            val unit = ImportReview.unitOf(e)
                            Text(if (unit.isBlank()) "—" else com.vitrinapos.data.Units.label(unit).lowercase(), Modifier.width(unitW).padding(start = 10.dp), fontSize = 13.sp,
                                fontWeight = if (weighed) FontWeight.Bold else FontWeight.Normal, color = if (ImportReview.edited(edits, row, Field.UNIT)) ex.warn else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val number = ImportReview.scaleNumberOf(e)
                            Text(if (weighed || ImportReview.hinted(e, ctx)) number.ifBlank { "—" } else "", Modifier.width(scaleW).padding(start = 6.dp).testTag("bascula-$row"),
                                fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (number.isBlank()) ex.muted else MaterialTheme.colorScheme.onSurface, maxLines = 1)
                        }
                        Box(Modifier.width(whatW).padding(start = 10.dp)) {
                            val (t, fg, bg) = kindChip(e)
                            Column {
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(t, Modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
                                        color = fg, fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    WeighTag(e, ctx, onWeigh, number = false)
                                }
                                if (e.belowCost && e.kind == Kind.UPDATE) Text(e.note, fontSize = 11.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp, top = 2.dp))
                                e.scaleNote?.let { Text(it, fontSize = 11.sp, color = ex.danger, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp, top = 2.dp)) }
                            }
                        }
                        Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
                            IconButton(onClick = { onRemove(e) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.Delete, "Quitar de esta importación", tint = ex.muted, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                    if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                }
                if (shown.size > rows.size) item {
                    TextButton(onClick = onMore, modifier = Modifier.padding(top = 6.dp)) { Text("Ver ${"%,d".format(minOf(PAGE, shown.size - rows.size))} más (quedan ${"%,d".format(shown.size - rows.size)})") }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { tools() }
                if (errors > 0) TextButton(onClick = onExportErrors, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Bajar las filas con error", fontSize = 12.5.sp) }
                Text("Mostrando ${"%,d".format(rows.size)} de ${"%,d".format(shown.size)}", fontSize = 12.sp, color = ex.muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Head(text: String, modifier: Modifier) = Text(text, modifier, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, maxLines = 1)

/**
 * Una celda de la revisión: se escribe encima, Enter baja, Tab pasa a la derecha, las flechas se mueven. [plain]: el
 * nombre y la categoría (texto sin recuadro hasta que se edita). Debajo, "antes 300.00" si cambia algo que ya existe.
 */
@Composable
private fun ReviewCell(
    e: Eval, f: Field, edits: Map<Cell, String>, ctx: ImportReview.Ctx, modifier: Modifier, focus: FocusRequester, plain: Boolean = false,
    big: Boolean = false, suffix: String = "", onMove: (Int, Int) -> Unit = { _, _ -> }, onCommit: (String) -> Unit,
) {
    val ex = AppTheme.extra
    val editable = ImportReview.editable(e, f, ctx)
    val value = if (f == Field.STOCK && e.existing != null && !editable) "—" else ImportReview.text(e, f, ctx)
    val tone = tone(e, f, edits, ctx)
    val before = ImportReview.before(e, f, ctx)
    var focused by remember { mutableStateOf(false) }
    var tfv by remember { mutableStateOf(TextFieldValue(value)) }
    // Lo que cambió desde afuera (Cambiar varios, otra política) se ve; mientras se escribe, no se pisa.
    LaunchedEffect(value) { if (!focused) tfv = TextFieldValue(value) }
    val commit by rememberUpdatedState { if (tfv.text.trim() != value.trim()) onCommit(tfv.text) }
    // Se pone solo al rato de dejar de escribir (si ya se entiende: "-" a medio escribir no avisa nada).
    LaunchedEffect(tfv.text) { if (focused && tfv.text != value && ImportReview.check(f, tfv.text) == null) { delay(900); commit() } }
    val yellowBg = if (ex.isDark) Color(0xFF3A3315) else Color(0xFFFFF4C2)
    val yellowLine = if (ex.isDark) Color(0xFF7A6A2A) else Color(0xFFE5C453)
    val (bg, line, fg) = when (tone) {
        Tone.CHANGED -> Triple(yellowBg, yellowLine, MaterialTheme.colorScheme.onSurface)
        Tone.MISSING -> Triple(ex.warnSoft, ex.warn.copy(alpha = 0.5f), ex.warn)
        Tone.BAD -> Triple(ex.dangerSoft, ex.danger.copy(alpha = 0.45f), ex.danger)
        Tone.PLAIN -> Triple(if (plain) Color.Transparent else MaterialTheme.colorScheme.surface, if (plain) Color.Transparent else ex.line, MaterialTheme.colorScheme.onSurface)
    }
    val shape = RoundedCornerShape(8.dp)
    val number = f == Field.COST || f == Field.PRICE || f == Field.STOCK
    Column(modifier) {
        if (!editable) {
            Text(value.ifBlank { "—" }, Modifier.fillMaxWidth().height(if (big) 44.dp else 34.dp).clip(shape)
                .background(if (tone == Tone.PLAIN) Color.Transparent else bg).padding(horizontal = 9.dp, vertical = if (big) 11.dp else 8.dp),
                fontSize = if (big) 16.sp else 14.sp, fontWeight = if (plain && f == Field.CATEGORY) FontWeight.Normal else FontWeight.Bold,
                color = if (tone == Tone.PLAIN) ex.muted else fg, textAlign = if (number) TextAlign.End else TextAlign.Start, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else BasicTextField(
            tfv, { tfv = it }, singleLine = true,
            textStyle = TextStyle(fontSize = if (big) 16.sp else 14.sp, fontWeight = if (f == Field.CATEGORY) FontWeight.Normal else if (number) FontWeight.ExtraBold else FontWeight.Bold,
                color = fg, textAlign = if (number) TextAlign.End else TextAlign.Start),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().height(if (big) 44.dp else 34.dp).clip(shape).background(if (focused) MaterialTheme.colorScheme.surface else bg)
                .border(if (focused) 2.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else line, shape)
                .focusRequester(focus)
                .onFocusChanged { st ->
                    if (st.isFocused && !focused) tfv = tfv.copy(selection = TextRange(0, tfv.text.length))
                    // Al salir: se pone lo escrito y la celda muestra lo que quedó (lo que no se entiende vuelve atrás).
                    if (!st.isFocused && focused) { commit(); tfv = TextFieldValue(value) }
                    focused = st.isFocused
                }
                .onPreviewKeyEvent { k ->
                    if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val atStart = tfv.selection.collapsed && tfv.selection.start == 0
                    val atEnd = tfv.selection.collapsed && tfv.selection.end == tfv.text.length
                    val all = tfv.selection.length == tfv.text.length
                    when (k.key) {
                        Key.Tab -> { commit(); onMove(0, if (k.isShiftPressed) -1 else 1); true }
                        Key.Enter, Key.NumPadEnter -> { commit(); onMove(if (k.isShiftPressed) -1 else 1, 0); true }
                        Key.DirectionUp -> { commit(); onMove(-1, 0); true }
                        Key.DirectionDown -> { commit(); onMove(1, 0); true }
                        Key.DirectionLeft -> if (atStart || all) { commit(); onMove(0, -1); true } else false
                        Key.DirectionRight -> if (atEnd || all) { commit(); onMove(0, 1); true } else false
                        Key.Escape -> { tfv = TextFieldValue(value, TextRange(0, value.length)); true }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Row(Modifier.padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f, fill = suffix.isEmpty() || focused), contentAlignment = if (number) Alignment.CenterEnd else Alignment.CenterStart) {
                        if (tfv.text.isEmpty()) Text(if (f == Field.PRICE) "— ponlo" else "", fontSize = if (big) 16.sp else 14.sp, color = if (tone == Tone.MISSING) ex.warn else ex.muted,
                            fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = if (number) TextAlign.End else TextAlign.Start)
                        inner()
                    }
                    if (suffix.isNotEmpty() && !focused) Text(" $suffix", fontSize = 11.5.sp, color = ex.muted, maxLines = 1, softWrap = false)
                }
            },
        )
        if (before != null && !big) Text(before, fontSize = 11.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = if (number) TextAlign.End else TextAlign.Start, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
    }
}

// ---------------- Celular: tarjetas ----------------

@Composable
private fun ReviewCards(
    shown: List<Eval>, limit: Int, onMore: () -> Unit, filters: List<Pair<ReviewFilter, Int>>, filter: ReviewFilter, onFilter: (ReviewFilter) -> Unit,
    edits: Map<Cell, String>, ctx: ImportReview.Ctx, tools: @Composable () -> Unit, onPut: (Int, Field, String) -> Unit, onRemove: (Eval) -> Unit,
    onWeigh: (Eval) -> Unit = {},
) {
    val ex = AppTheme.extra
    val rows = shown.take(limit)
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val list = rememberLazyListState()
    val focus = remember { HashMap<Int, FocusRequester>() }
    fun requester(row: Int) = focus.getOrPut(row) { FocusRequester() }
    fun next(row: Int, d: Int) {
        var i = rows.indexOfFirst { it.line.row == row }
        do { i += d } while (i in rows.indices && !ImportReview.editable(rows[i], Field.PRICE, ctx))
        if (i !in rows.indices) return
        val target = i
        scope.launch { list.animateScrollToItem(target + 1); delay(16); runCatching { requester(rows[target].line.row).requestFocus() } }
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        FilterChips(filters, filter, onFilter)
        Spacer(Modifier.height(8.dp))
        Surface(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
            TouchLazyColumn(state = list, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                item { Box(Modifier.padding(vertical = 8.dp)) { tools() } }
                if (rows.isEmpty()) item { Text("Nada en este filtro.", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 14.dp)) }
                itemsIndexed(rows, key = { _, e -> e.line.row }) { i, e ->
                    val row = e.line.row
                    val it = e.item
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(it?.name?.ifBlank { null } ?: "Fila $row · falta el nombre", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val (line, bad) = cardLine(e, ctx)
                            Text(line, fontSize = 12.sp, color = if (bad) ex.danger else ex.muted, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (ImportReview.weighed(e) || ImportReview.hinted(e, ctx)) Box(Modifier.padding(top = 4.dp)) { WeighTag(e, ctx, onWeigh) }
                            e.scaleNote?.let { Text(it, fontSize = 11.5.sp, color = ex.danger, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                        ReviewCell(e, Field.PRICE, edits, ctx, Modifier.width(104.dp), requester(row), big = true, onMove = { dr, _ -> next(row, if (dr < 0) -1 else 1) }) { v -> onPut(row, Field.PRICE, v) }
                        IconButton(onClick = { onRemove(e) }, modifier = Modifier.padding(start = 2.dp).size(38.dp)) {
                            Icon(Icons.Outlined.Delete, "Quitar de esta importación", tint = ex.muted, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                }
                if (shown.size > rows.size) item {
                    TextButton(onClick = onMore) { Text("Ver ${"%,d".format(minOf(PAGE, shown.size - rows.size))} más (quedan ${"%,d".format(shown.size - rows.size)})") }
                }
            }
        }
    }
}

/** "Nuevo · Costo 450.00 · Tengo 10", "Ya existe · antes 300.00 · +12", "Costo 2,100.00 · ¡pierdes 200!". */
private fun cardLine(e: Eval, ctx: ImportReview.Ctx): Pair<String, Boolean> {
    val it = e.item ?: return e.note to true
    val cost = (it.cost ?: e.existing?.cost?.takeIf { ctx.seeCost })
    if (e.belowCost && cost != null) {
        val price = it.price?.takeIf { v -> v > 0 } ?: e.existing?.price ?: 0
        return "Costo ${Money.plain(cost)} · ¡pierdes ${Money.plain(cost - price).removeSuffix(".00")}!" to true
    }
    val stock = ImportReview.text(e, Field.STOCK, ctx).takeIf { s -> s.isNotBlank() && ImportReview.editable(e, Field.STOCK, ctx) }
    return when (e.kind) {
        Kind.ERROR -> e.note to true
        Kind.NO_PRICE -> listOfNotNull(it.code.ifBlank { null }, cost?.let { c -> "Costo ${Money.plain(c)}" }, stock?.let { s -> "Tengo $s" }).joinToString(" · ").ifBlank { "Falta precio" } to false
        Kind.NEW -> listOfNotNull("Nuevo", cost?.let { c -> "Costo ${Money.plain(c)}" }, stock?.let { s -> "Tengo $s" }).joinToString(" · ") to false
        else -> listOfNotNull(if (e.kind == Kind.SAME) e.note else "Ya existe", ImportReview.before(e, Field.PRICE, ctx), stock?.takeIf { e.kind == Kind.UPDATE })
            .joinToString(" · ") to false
    }
}

// ---------------- Cambiar varios ----------------

@Composable
private fun ReviewBulkDialog(shown: List<Eval>, ctx: ImportReview.Ctx, noPrice: Boolean, included: Boolean, onDismiss: () -> Unit, onApply: (Map<Cell, String>) -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val fieldsHere = ImportReview.bulkFields.filter { f -> shown.any { ImportReview.editable(it, f, ctx) } }
    if (fieldsHere.isEmpty()) { LaunchedEffect(Unit) { app.toast("En estas filas no hay nada que cambiar"); onDismiss() }; return }
    var field by remember { mutableStateOf(fieldsHere.first()) }
    var mode by remember { mutableStateOf(if (noPrice && ctx.seeCost) SheetEdit.Mode.MARGIN else SheetEdit.Mode.PERCENT) }
    var amountText by remember { mutableStateOf("") }
    var round by remember { mutableStateOf(true) }
    val money = field != Field.STOCK
    val modes = SheetEdit.Mode.entries.filter { it != SheetEdit.Mode.MARGIN || field == Field.PRICE }
    if (mode !in modes) mode = SheetEdit.Mode.PERCENT
    val amount = SheetEdit.number(amountText)
    val changes = remember(shown, field, mode, amount, round, ctx) {
        amount?.let { ImportReview.bulk(shown, field, mode, it, round && money, ctx, included) }.orEmpty()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints {
            val narrow = maxWidth < 520.dp
            Surface(Modifier.widthIn(max = 600.dp).fillMaxWidth(0.94f), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(22.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text("Cambiar ${"%,d".format(shown.size)} ${if (shown.size == 1) "fila" else "filas"} a la vez", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("Las que se ven en la lista. Queda en amarillo: todavía no se guarda.", fontSize = 13.sp, color = AppTheme.extra.muted)
                        }
                        IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Cerrar") }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        fieldsHere.forEach { f ->
                            val on = f == field
                            Surface(onClick = { field = f }, shape = RoundedCornerShape(10.dp), color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                border = if (on) null else BorderStroke(1.dp, AppTheme.extra.line)) {
                                Text(f.title, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    modes.forEach { m ->
                        val label = when (m) {
                            SheetEdit.Mode.SET -> when (field) { Field.PRICE -> "Poner el mismo precio a todos"; Field.COST -> "Poner el mismo costo a todos"; else -> "Poner la misma cantidad a todos" }
                            SheetEdit.Mode.AMOUNT -> if (money) "Sumar o restar un monto" else "Sumar o restar una cantidad"
                            else -> m.title
                        }
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { mode = m }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(mode == m, { mode = m })
                            Text(label, Modifier.weight(1f), fontSize = 14.sp)
                            if (mode == m) BasicTextField(amountText, { amountText = it }, singleLine = true,
                                textStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.width(96.dp).height(38.dp).clip(RoundedCornerShape(10.dp)).border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)),
                                decorationBox = { inner ->
                                    Row(Modifier.padding(horizontal = 10.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                            if (amountText.isEmpty()) Text(when (m) { SheetEdit.Mode.PERCENT -> "+ 5"; SheetEdit.Mode.MARGIN -> "35"; else -> "" }, color = AppTheme.extra.muted, fontSize = 15.sp)
                                            inner()
                                        }
                                        if (m == SheetEdit.Mode.PERCENT || m == SheetEdit.Mode.MARGIN) Text(" %", fontSize = 14.sp, color = AppTheme.extra.muted)
                                    }
                                })
                        }
                    }
                    if (mode == SheetEdit.Mode.MARGIN && included && s.taxRate > 0) Text("La ganancia es sobre el costo, sin contar el ${s.taxName} (como al entrar mercancía).", fontSize = 12.sp, color = AppTheme.extra.muted)
                    if (mode == SheetEdit.Mode.MARGIN) Text("Las que no traen costo se quedan como están.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    if (money) Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Redondear hacia arriba", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("A peso entero; de 5 en 5 desde RD$100", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Switch(round, { round = it })
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text("Producto", Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                        Text("Ahora", Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.End)
                        Text("Queda", Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.End)
                    }
                    shown.take(6).forEach { e ->
                        Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(e.item?.name.orEmpty().ifBlank { "Fila ${e.line.row}" }, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ImportReview.text(e, field, ctx).ifBlank { "—" }, Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 14.sp, color = AppTheme.extra.muted, textAlign = TextAlign.End, maxLines = 1)
                            val v = changes[Cell(e.line.row, field)]
                            Text(when {
                                !ImportReview.editable(e, field, ctx) -> "no cambia"
                                v == null -> if (mode == SheetEdit.Mode.MARGIN && amount != null) "sin costo" else "—"
                                field == Field.STOCK -> v
                                else -> SheetEdit.number(v)?.let { c -> Money.plain(Math.round(c * 100)) } ?: v
                            }, Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, maxLines = 1,
                                color = if (v == null) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (shown.size > 6) Text("y ${"%,d".format(shown.size - 6)} más", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(10.dp))
                        Button(onClick = { onApply(changes); onDismiss() }, enabled = changes.isNotEmpty(), shape = RoundedCornerShape(12.dp)) {
                            Text("Poner en la lista" + if (changes.isNotEmpty()) " (${"%,d".format(changes.size)})" else "", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
