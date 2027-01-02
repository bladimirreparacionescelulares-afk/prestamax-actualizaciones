package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AttachMoney
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PlanModules
import com.vitrinapos.data.SheetEdit
import com.vitrinapos.data.SheetEdit.Col
import com.vitrinapos.data.SheetEdit.Mode
import com.vitrinapos.data.SheetEdit.V
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Product
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.TrackUnsaved
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.data.SheetEdit.Key as CellKey
import androidx.compose.ui.input.key.Key as KeyCode
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Editar en hoja (18-B) =================

/** Para las capturas: la hoja abre con estos cambios, marcados, la celda elegida y la ventana que se pida. */
object ProductSheetPreview {
    var pending: Map<CellKey, String> = emptyMap()
    var marked: Set<Long> = emptySet()
    var select: Pair<Long, Col>? = null
    var editText: String? = null
    var bulk = false
    var bulkMode = Mode.PERCENT
    var bulkAmount = ""
    var save = false
    var phoneCol: Col? = null
    fun reset() { pending = emptyMap(); marked = emptySet(); select = null; editText = null; bulk = false; bulkMode = Mode.PERCENT; bulkAmount = ""; save = false; phoneCol = null }
}

/** Cómo se pinta una celda. */
private enum class CellKind { PLAIN, CHANGED, BAD, CALC, LOCKED, NOPERM }

private data class CellView(val text: String, val old: String?, val kind: CellKind, val tip: String?, val negative: Boolean = false)

/**
 * Lo que se está editando: los cambios pendientes (texto por celda), deshacer, los marcados y cómo estaba cada producto
 * al empezar a cambiarlo (para avisar si cambió en otra caja). Lo comparten la computadora y el celular.
 */
@Stable
private class SheetState(val app: AppState, val access: SheetEdit.Access) {
    val pending = mutableStateMapOf<CellKey, String>()
    private val undoStack = mutableStateListOf<List<Pair<CellKey, String?>>>()
    val marked = mutableStateMapOf<Long, Boolean>()
    /** El producto como estaba cuando se empezó a cambiar (o al abrir la hoja). */
    val base = HashMap<Long, Product>()
    var live by mutableStateOf<Map<Long, Product>>(emptyMap())
    var ctx by mutableStateOf(SheetEdit.Ctx(emptyList(), 18.0))
    var owners by mutableStateOf<Map<String, Long>>(emptyMap())
    private var lastMerge: CellKey? = null

    val canUndo get() = undoStack.isNotEmpty()

    /** El producto para comparar (como estaba al empezar a cambiarlo). */
    fun prod(id: Long): Product? = base[id] ?: live[id]

    fun products(): Map<Long, Product> = live + base

    /**
     * Pone varios cambios juntos (un solo "Deshacer"). null = quita el cambio de esa celda. [merge]: escribir en la misma
     * celda otra vez (el celular) se deshace de una vez.
     */
    fun apply(changes: Map<CellKey, String?>, merge: CellKey? = null): Int {
        val before = mutableListOf<Pair<CellKey, String?>>()
        for ((k, raw) in changes) {
            val p = live[k.id] ?: base[k.id] ?: continue
            // La primera vez que se toca un producto, se toma como está ahora (lo que ya se ve en pantalla).
            if (pending.keys.none { it.id == k.id }) base[k.id] = p
            val b = base.getValue(k.id)
            val prev = pending[k]
            val next = if (raw == null) null else SheetEdit.put(emptyMap(), b, k.col, raw, ctx)[k]
            if (prev == next) continue
            before += k to prev
            if (next == null) pending.remove(k) else pending[k] = next
        }
        if (before.isEmpty()) return 0
        if (merge != null && merge == lastMerge && undoStack.isNotEmpty() && undoStack.last().singleOrNull()?.first == merge) {
            // La misma celda otra vez: se queda el "antes" de la primera vez.
        } else undoStack += before
        lastMerge = merge
        return before.size
    }

    fun undo() {
        val last = undoStack.removeLastOrNull() ?: return
        for ((k, prev) in last) if (prev == null) pending.remove(k) else pending[k] = prev
        lastMerge = null
    }

    fun discard() { pending.clear(); undoStack.clear(); base.clear(); lastMerge = null }

    fun saved() { discard(); marked.clear() }

    /** Lo que se ve en la celda. */
    fun cell(p: Product, col: Col, issues: Map<CellKey, SheetEdit.Issue>): CellView {
        val k = CellKey(p.id, col)
        if (col == Col.GAIN) {
            val price = (SheetEdit.current(prod(p.id) ?: p, Col.PRICE, pending, ctx) as V.Money).cents
            val cost = (SheetEdit.current(prod(p.id) ?: p, Col.COST, pending, ctx) as V.Money).cents
            val g = SheetEdit.gainPct(price, cost)
            return CellView(SheetEdit.gainText(price, cost), null, CellKind.CALC, "Se calcula sola con el precio y el costo", g != null && g < 0)
        }
        val raw = pending[k]
        val issue = issues[k]
        if (raw != null) {
            val b = prod(p.id) ?: p
            val v = SheetEdit.parse(col, raw, b, ctx).first
            return CellView(v?.let { SheetEdit.format(it, ctx) } ?: raw, SheetEdit.format(SheetEdit.original(b, col, ctx), ctx),
                if (issue != null) CellKind.BAD else CellKind.CHANGED, issue?.text ?: SheetEdit.hint(p, col))
        }
        val text = SheetEdit.format(SheetEdit.original(p, col, ctx), ctx)
        if (issue != null) return CellView(text, null, CellKind.BAD, issue.text)
        val lock = SheetEdit.lock(p, col, access)
        return when {
            lock == null -> CellView(text, null, CellKind.PLAIN, SheetEdit.hint(p, col))
            col == Col.STOCK && access.stock && access.inventory -> CellView(if (p.trackStock == 1L || p.serialized == 1L) text else "—", null, CellKind.LOCKED, lock)
            else -> CellView(text, null, CellKind.NOPERM, lock)
        }
    }

    fun editable(p: Product, col: Col) = SheetEdit.lock(p, col, access) == null
}

/** Las columnas que se ven en este equipo (se recuerdan): siempre con el nombre. */
private const val COLS_KEY = "ui.hoja.columnas"

@Composable
fun ProductSheetScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val all by app.repo.products.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val suppliers by app.repo.suppliers.collectAsState()
    val access = SheetEdit.Access(
        catalog = app.can(Permission.CATALOG_EDIT), stock = app.can(Permission.ADJUST_STOCK),
        cost = app.can(Permission.REPORTS) || app.can(Permission.COST_EDIT), inventory = app.planHas(PlanModules.INVENTORY),
        costEdit = app.can(Permission.COST_EDIT),
    )
    val st = remember { SheetState(app, access) }
    val products = remember(all) { all.filter { it.active == 1L } }
    st.live = remember(products) { products.associateBy { it.id } }
    st.ctx = remember(categories, s.taxRate) { SheetEdit.Ctx(categories, s.taxRate) }
    st.owners = remember(products) { SheetEdit.codeOwners(products) }
    var saveOpen by remember { mutableStateOf(ProductSheetPreview.save) }
    var bulkIds by remember { mutableStateOf<List<Long>?>(null) }
    var goTo by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        val pv = ProductSheetPreview
        if (pv.pending.isNotEmpty()) st.apply(pv.pending)
        pv.marked.forEach { st.marked[it] = true }
        if (pv.bulk) bulkIds = pv.marked.toList().sortedBy { st.live[it]?.name?.lowercase() }
    }
    TrackUnsaved(st.pending.isNotEmpty())
    val issues by remember { derivedStateOf { SheetEdit.issues(st.products(), st.pending.toMap(), st.ctx, st.owners, access.cost) } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        if (wide) DeskSheet(st, products, categories, suppliers, issues, goTo, onGoneTo = { goTo = null }, onBulk = { bulkIds = it }, onSave = { saveOpen = true })
        else PhoneSheet(st, products, issues, onBulk = { bulkIds = it }, onSave = { saveOpen = true })
    }
    bulkIds?.let { ids -> BulkDialog(st, ids, categories, onDismiss = { bulkIds = null }) }
    if (saveOpen) SaveDialog(st, issues, onDismiss = { saveOpen = false }, onGoTo = { id -> saveOpen = false; goTo = id })
}

// ---------- Encabezado y Excel ----------

private const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** "Bajar a Excel" y "Subir de Excel" (el mismo formato de Exportar e Importar productos). */
private class ExcelActions(val download: () -> Unit, val upload: () -> Unit)

@Composable
private fun rememberExcel(st: SheetState, rows: () -> List<Product>): ExcelActions {
    val app = LocalAppState.current
    val files = rememberFileExchange()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    return ExcelActions(
        download = {
            val list = rows()
            val out = SheetEdit.exportRows(list, st.pending.toMap(), st.ctx, st.access.cost, st.access.inventory)
            val day = Time.date(Time.now()).replace("/", "-")
            files.saveAs("Hoja de productos $day.xlsx", MIME_XLSX, { it.write(Sheets.writeXlsx(listOf("Productos" to out), numeric = setOf(3, 4, 5, 6, 9, 10))) }) { ok ->
                if (ok) app.toast("Se bajaron ${list.size} productos a Excel")
            }
        },
        upload = {
            var bytes: ByteArray? = null
            var name = ""
            files.openNamed(arrayOf(MIME_XLSX, "text/csv", "text/plain", "application/vnd.ms-excel", "*/*"), { n, input -> name = n; bytes = input.readBytes() }) { ok ->
                val b = bytes ?: return@openNamed
                if (!ok) return@openNamed
                scope.launch {
                    val rows = withContext(app.platform.io) { runCatching { Sheets.read(name.ifBlank { "archivo" }, b) } }
                    val got = rows.getOrNull() ?: run { app.toast("No se pudo leer el archivo: ${rows.exceptionOrNull()?.message}"); return@launch }
                    val loaded = withContext(app.platform.io) {
                        SheetEdit.fromFile(got, st.live.values.toList(), st.ctx, st.pending.toMap()) { p, col -> st.editable(p, col) }
                    }
                    val now = st.pending.toMap()
                    val diff = loaded.pending.filter { (k, v) -> now[k] != v }
                    st.apply(diff)
                    val extra = listOfNotNull(
                        loaded.notFound.takeIf { it > 0 }?.let { "$it ${if (it == 1) "fila no se encontró" else "filas no se encontraron"} (la hoja no crea productos: usa Importar)" },
                        loaded.errors.takeIf { it > 0 }?.let { "$it con errores" },
                    ).joinToString(" · ")
                    app.toast(if (diff.isEmpty()) "El archivo no trae cambios" + (if (extra.isNotEmpty()) " · $extra" else "")
                        else "Se cargaron ${diff.size} cambios en ${diff.keys.map { it.id }.toSet().size} productos: quedan en amarillo hasta que guardes" + (if (extra.isNotEmpty()) " · $extra" else ""))
                }
            }
        },
    )
}

@Composable
private fun SheetTitle(compact: Boolean, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = if (compact) 4.dp else 18.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
        Column(Modifier.weight(1f)) {
            Text("Inventario › Productos", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
            Text("Editar en hoja", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            if (!compact) Text("Escribe como en Excel. Nada se guarda hasta que le des \"Guardar\".", fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
private fun PillButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit, tonal: Boolean = false, enabled: Boolean = true) {
    val (blue, blueSoft) = infoColors()
    Surface(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp),
        color = if (tonal) blueSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (tonal) blue.copy(alpha = 0.35f) else AppTheme.extra.line),
    ) {
        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(17.dp), tint = if (enabled) blue else AppTheme.extra.muted); Spacer(Modifier.width(6.dp)) }
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (enabled) blue else AppTheme.extra.muted, maxLines = 1)
        }
    }
}

/** Un filtro como botón ("Categoría: Todas ▾") con su lista. */
@Composable
private fun <T> FilterButton(label: String, value: String, options: List<T>, name: (T) -> String, allLabel: String, onPick: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        val blue = infoColors().first
        Surface(onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
            Row(Modifier.heightIn(min = 40.dp).padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$label: $value", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = blue, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
                Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp), tint = blue)
            }
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 420.dp)) {
            DropdownMenuItem({ Text(allLabel) }, { open = false; onPick(null) })
            options.forEach { o -> DropdownMenuItem({ Text(name(o)) }, { open = false; onPick(o) }) }
        }
    }
}

// ---------- Computadora ----------

private fun colWidth(c: Col): Dp? = when (c) {
    Col.CODE -> 136.dp
    Col.NAME, Col.CATEGORY -> null
    Col.TAX -> 78.dp
    else -> 92.dp
}

private fun colWeight(c: Col) = if (c == Col.NAME) 2.2f else 1f

private fun numeric(c: Col) = c in setOf(Col.COST, Col.PRICE, Col.GAIN, Col.STOCK, Col.MIN)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeskSheet(
    st: SheetState, products: List<Product>, categories: List<com.vitrinapos.db.Category>, suppliers: List<com.vitrinapos.db.Supplier>,
    issues: Map<CellKey, SheetEdit.Issue>, goTo: Long?, onGoneTo: () -> Unit, onBulk: (List<Long>) -> Unit, onSave: () -> Unit,
) {
    val app = LocalAppState.current
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<com.vitrinapos.db.Category?>(null) }
    var supplier by remember { mutableStateOf<com.vitrinapos.db.Supplier?>(null) }
    val allowed = SheetEdit.columns(st.access)
    var hidden by remember { mutableStateOf(app.repo.metaGet(COLS_KEY)?.split(',')?.mapNotNull { n -> Col.entries.firstOrNull { it.name == n } }?.toSet() ?: emptySet()) }
    val cols = allowed.filter { it == Col.NAME || it !in hidden }
    val rows = remember(products, query, category, supplier) {
        products.filter { p -> p.matches(query) && (category == null || p.categoryId == category!!.id) && (supplier == null || p.supplierId == supplier!!.id) }
    }
    val excel = rememberExcel(st) { rows }

    // La celda elegida y la que se edita.
    var selRow by remember { mutableStateOf(0) }
    var selCol by remember { mutableStateOf(cols.firstOrNull { it == Col.PRICE } ?: cols.first()) }
    var editing by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(TextFieldValue("")) }
    var typed by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    // La casilla de escribir ya tiene el foco (antes de eso, lo que se teclea rápido se agrega aquí y no se pierde).
    var fieldFocused by remember { mutableStateOf(false) }
    val gridFocus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val clip = LocalClipboardManager.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()

    LaunchedEffect(Unit) {
        ProductSheetPreview.select?.let { (id, col) ->
            val i = rows.indexOfFirst { it.id == id }
            if (i >= 0) { selRow = i; selCol = col }
            ProductSheetPreview.editText?.let { t -> editing = true; typed = true; edit = TextFieldValue(t, TextRange(t.length)) }
        }
        runCatching { gridFocus.requestFocus() }
    }
    // "Ir a la fila" desde Guardar.
    LaunchedEffect(goTo) {
        val id = goTo ?: return@LaunchedEffect
        if (rows.none { it.id == id }) { query = ""; category = null; supplier = null }
        kotlinx.coroutines.delay(30)
        val i = rows.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: products.indexOfFirst { it.id == id }
        if (i >= 0) { selRow = i; selCol = if (Col.PRICE in cols) Col.PRICE else cols.first(); list.scrollToItem((i - 3).coerceAtLeast(0)) }
        onGoneTo()
        runCatching { gridFocus.requestFocus() }
    }
    if (rows.isNotEmpty() && selRow > rows.lastIndex) selRow = rows.lastIndex
    if (selCol !in cols) selCol = cols.first()

    fun current(): Product? = rows.getOrNull(selRow)
    fun ensureVisible() {
        scope.launch {
            val info = list.layoutInfo
            val vis = info.visibleItemsInfo
            if (vis.isEmpty()) return@launch
            val first = vis.first().index
            val lastFull = vis.lastOrNull { it.offset + it.size <= info.viewportEndOffset }?.index ?: vis.last().index
            if (selRow < first) list.scrollToItem(selRow)
            else if (selRow > lastFull) list.scrollToItem((selRow - (lastFull - first) + 1).coerceAtLeast(0))
        }
    }
    fun move(dr: Int, dc: Int, wrap: Boolean = false) {
        if (rows.isEmpty()) return
        var r = selRow; var c = cols.indexOf(selCol) + dc
        if (wrap && c >= cols.size) { c = 0; r++ } else if (wrap && c < 0) { c = cols.lastIndex; r-- }
        r = (r + dr).coerceIn(0, rows.lastIndex); c = c.coerceIn(0, cols.lastIndex)
        selRow = r; selCol = cols[c]; ensureVisible()
    }
    fun startEdit(text: String?, byTyping: Boolean) {
        val p = current() ?: return
        if (!st.editable(p, selCol)) { app.toast(SheetEdit.lock(p, selCol, st.access) ?: "Esta celda no se cambia"); return }
        val start = text ?: (st.pending[CellKey(p.id, selCol)] ?: SheetEdit.editText(SheetEdit.original(p, selCol, st.ctx), st.ctx))
        edit = TextFieldValue(start, TextRange(start.length)); typed = byTyping; fieldFocused = false; editing = true
    }
    fun commit() {
        val p = current()
        if (editing && p != null) st.apply(mapOf(CellKey(p.id, selCol) to edit.text))
        editing = false
        runCatching { gridFocus.requestFocus() }
    }
    fun cancel() { editing = false; runCatching { gridFocus.requestFocus() } }
    fun paste() {
        val text = clip.getText()?.text ?: return
        val grid = SheetEdit.clipboard(text)
        if (grid.isEmpty()) return
        val (cells, skipped) = SheetEdit.paste(grid, rows.map { it.id }, cols, selRow, cols.indexOf(selCol)) { id, col -> st.live[id]?.let { st.editable(it, col) } == true }
        val n = st.apply(cells)
        app.toast(when {
            n == 0 && skipped > 0 -> "Esas celdas no se pueden cambiar aquí"
            skipped > 0 -> "Se pegaron $n celdas · $skipped no se pueden cambiar"
            else -> "Se pegaron $n celdas"
        })
    }
    fun onKey(e: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val ctrl = e.isCtrlPressed || e.isMetaPressed
        if (editing) return when (e.key) {
            KeyCode.Enter, KeyCode.NumPadEnter -> { commit(); move(if (e.isShiftPressed) -1 else 1, 0); true }
            KeyCode.Tab -> { commit(); move(0, if (e.isShiftPressed) -1 else 1, wrap = true); true }
            KeyCode.Escape -> { cancel(); true }
            KeyCode.DirectionUp -> { commit(); move(-1, 0); true }
            KeyCode.DirectionDown -> { commit(); move(1, 0); true }
            KeyCode.DirectionLeft, KeyCode.DirectionRight -> if (typed) { commit(); move(0, if (e.key == KeyCode.DirectionLeft) -1 else 1); true } else false
            else -> {
                val cp = e.utf16CodePoint
                if (!fieldFocused && !ctrl && cp >= 32 && cp != 127 && !Character.isISOControl(cp)) {
                    val t = edit.text + String(Character.toChars(cp)); edit = TextFieldValue(t, TextRange(t.length)); true
                } else false
            }
        }
        return when {
            ctrl && e.key == KeyCode.Z -> { st.undo(); true }
            ctrl && e.key == KeyCode.V -> { paste(); true }
            ctrl && e.key == KeyCode.C -> { current()?.let { clip.setText(AnnotatedString(st.cell(it, selCol, issues).text)) }; true }
            e.key == KeyCode.DirectionUp -> { move(-1, 0); true }
            e.key == KeyCode.DirectionDown -> { move(1, 0); true }
            e.key == KeyCode.DirectionLeft -> { move(0, -1); true }
            e.key == KeyCode.DirectionRight -> { move(0, 1); true }
            e.key == KeyCode.Enter || e.key == KeyCode.NumPadEnter -> { move(if (e.isShiftPressed) -1 else 1, 0); true }
            e.key == KeyCode.Tab -> { move(0, if (e.isShiftPressed) -1 else 1, wrap = true); true }
            e.key == KeyCode.PageDown -> { move(15, 0); true }
            e.key == KeyCode.PageUp -> { move(-15, 0); true }
            e.key == KeyCode.F2 -> { if (selCol == Col.CATEGORY || selCol == Col.TAX) { if (current()?.let { st.editable(it, selCol) } == true) picker = true } else startEdit(null, false); true }
            e.key == KeyCode.Delete -> { current()?.let { st.apply(mapOf(CellKey(it.id, selCol) to null)) }; true }
            e.key == KeyCode.Backspace -> { startEdit("", true); true }
            ctrl || e.isAltPressed -> false
            else -> {
                val cp = e.utf16CodePoint
                if (cp >= 32 && cp != 127 && !Character.isISOControl(cp)) { startEdit(String(Character.toChars(cp)), true); true } else false
            }
        }
    }

    val summary = SheetEdit.summary(st.pending)
    val marked = rows.filter { st.marked[it.id] == true }.map { it.id }
    Column(Modifier.fillMaxSize()) {
        SheetTitle(compact = false, onBack = { app.back() }) {
            PillButton("Bajar a Excel", Icons.Rounded.Download, excel.download)
            PillButton("Subir de Excel", Icons.Rounded.UploadFile, excel.upload)
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp)) {
            // Buscar, filtros, columnas y "Cambiar los marcados".
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SheetSearch(query, { query = it; selRow = 0 }, "Buscar por nombre o código…", Modifier.weight(1f))
                FilterButton("Categoría", category?.name ?: "Todas", categories, { it.name }, "Todas") { category = it; selRow = 0 }
                FilterButton("Suplidor", supplier?.name ?: "Todos", suppliers, { it.name }, "Todos") { supplier = it; selRow = 0 }
                Box {
                    var open by remember { mutableStateOf(false) }
                    PillButton("Columnas (${cols.size})", Icons.Rounded.ViewColumn, { open = true })
                    DropdownMenu(open, { open = false }) {
                        allowed.filter { it != Col.NAME }.forEach { c ->
                            DropdownMenuItem({ Text(c.title) }, {
                                hidden = if (c in hidden) hidden - c else hidden + c
                                runCatching { app.repo.metaPut(COLS_KEY, hidden.joinToString(",") { it.name }) }
                            }, leadingIcon = { Checkbox(c !in hidden, null) })
                        }
                    }
                }
                PillButton(if (marked.isEmpty()) "Cambiar varios…" else "Cambiar los ${marked.size} marcados…", Icons.Rounded.Edit,
                    { onBulk(marked.ifEmpty { rows.map { it.id } }) }, tonal = true, enabled = rows.isNotEmpty())
            }
            // La hoja.
            Surface(Modifier.weight(1f, fill = false).fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                Column(
                    Modifier.focusRequester(gridFocus).focusable().onPreviewKeyEvent { onKey(it) },
                ) {
                    HeaderRow(cols, allMarked = rows.isNotEmpty() && marked.size == rows.size) {
                        if (marked.size == rows.size) rows.forEach { st.marked.remove(it.id) } else rows.forEach { st.marked[it.id] = true }
                    }
                    if (rows.isEmpty()) {
                        Text(if (products.isEmpty()) "Todavía no tienes productos." else "Ningún producto con esa búsqueda.", Modifier.padding(20.dp), color = AppTheme.extra.muted)
                    }
                    TouchLazyColumn(state = list) {
                        itemsIndexed(rows, key = { _, p -> p.id }) { i, p ->
                            val isMarked = st.marked[p.id] == true
                            Row(Modifier.fillMaxWidth().height(44.dp).background(if (isMarked) infoColors().second.copy(alpha = 0.35f) else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(3.dp).fillMaxHeight().background(if (isMarked) infoColors().first else Color.Transparent))
                                Box(Modifier.width(37.dp), contentAlignment = Alignment.Center) {
                                    Checkbox(isMarked, { if (it) st.marked[p.id] = true else st.marked.remove(p.id) }, Modifier.size(20.dp),
                                        colors = CheckboxDefaults.colors(checkedColor = infoColors().first, uncheckedColor = AppTheme.extra.line.copy(alpha = 1f)))
                                }
                                Text("${i + 1}", Modifier.width(40.dp), fontSize = 11.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center)
                                for (c in cols) {
                                    val selected = i == selRow && c == selCol
                                    val w = colWidth(c)
                                    val m = if (w != null) Modifier.width(w) else Modifier.weight(colWeight(c))
                                    Box(m.fillMaxHeight()) {
                                        val view = st.cell(p, c, issues)
                                        GridCell(view, numeric(c), selected, editing && selected, edit, { edit = it }, onFocus = { fieldFocused = it }, onFocusLost = { if (editing && selected) commit() },
                                            onClick = { if (editing) commit(); selRow = i; selCol = c; runCatching { gridFocus.requestFocus() } },
                                            onDouble = {
                                                selRow = i; selCol = c
                                                if (c == Col.CATEGORY || c == Col.TAX) { if (st.editable(p, c)) picker = true else app.toast(view.tip ?: "") } else startEdit(null, false)
                                            })
                                        if (selected && picker) PickerMenu(c, st, p, categories) { picker = false; runCatching { gridFocus.requestFocus() } }
                                    }
                                }
                            }
                            Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                        }
                    }
                }
            }
            // Teclas, lo que dice la celda elegida y cuántos se ven.
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val selTip = current()?.let { st.cell(it, selCol, issues).tip }
                if (selTip != null && (issues.containsKey(current()?.let { CellKey(it.id, selCol) }) || current()?.let { !st.editable(it, selCol) } == true)) {
                    Text(selTip, Modifier.weight(1f), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else Row(Modifier.weight(1f).touchHorizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    KeyHint("Enter"); HintText(" baja · "); KeyHint("Tab"); HintText(" a la derecha · flechas para moverte · ")
                    KeyHint("Ctrl"); HintText(" + "); KeyHint("V"); HintText(" pega una columna copiada de Excel · ")
                    KeyHint("Ctrl"); HintText(" + "); KeyHint("Z"); HintText(" deshace")
                }
                val shown = list.layoutInfo.visibleItemsInfo.size.coerceAtMost(rows.size)
                Text("Mostrando $shown de ${"%,d".format(rows.size)}" + if (shown < rows.size) " · ▾ sigue bajando" else "", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
            }
            Legend(st, issues, Modifier.padding(bottom = 12.dp))
        }
        BottomBar(st, summary, issues, onUndo = { st.undo() }, onSave = onSave)
    }
}

/** Buscar, del mismo alto que los botones de la barra (como en la maqueta). */
@Composable
private fun SheetSearch(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    BasicTextField(
        value, onChange, modifier.height(42.dp), singleLine = true, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
        decorationBox = { inner ->
            Row(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, ex.line, RoundedCornerShape(12.dp))
                .padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(androidx.compose.material.icons.Icons.Rounded.Search, null, Modifier.size(19.dp), tint = ex.muted)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, fontSize = 14.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                if (value.isNotEmpty()) IconButton(onClick = { onChange("") }, Modifier.size(34.dp)) { Icon(Icons.Rounded.Close, "Borrar", Modifier.size(17.dp)) }
            }
        },
    )
}

@Composable
private fun KeyHint(k: String) {
    Text(k, Modifier.clip(RoundedCornerShape(4.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 5.dp, vertical = 1.dp),
        fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
}

@Composable
private fun HintText(t: String) = Text(t, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)

@Composable
private fun HeaderRow(cols: List<Col>, allMarked: Boolean, onAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(36.dp).background(AppTheme.extra.line.copy(alpha = 0.45f)), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(3.dp))
        Box(Modifier.width(37.dp), contentAlignment = Alignment.Center) {
            Checkbox(allMarked, { onAll() }, Modifier.size(20.dp), colors = CheckboxDefaults.colors(checkedColor = infoColors().first, uncheckedColor = AppTheme.extra.muted.copy(alpha = 0.5f)))
        }
        Text("#", Modifier.width(40.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.Center)
        for (c in cols) {
            val w = colWidth(c)
            val m = if (w != null) Modifier.width(w) else Modifier.weight(colWeight(c))
            Text(c.title, m.padding(horizontal = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis, textAlign = if (numeric(c)) TextAlign.End else TextAlign.Start)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun GridCell(
    v: CellView, numeric: Boolean, selected: Boolean, editing: Boolean, edit: TextFieldValue, onEdit: (TextFieldValue) -> Unit,
    onFocus: (Boolean) -> Unit, onFocusLost: () -> Unit, onClick: () -> Unit, onDouble: () -> Unit,
) {
    val ex = AppTheme.extra
    val (blue, _) = infoColors()
    val bg = when (v.kind) {
        CellKind.CHANGED -> ex.warnSoft
        CellKind.BAD -> ex.dangerSoft
        CellKind.NOPERM -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
        else -> Color.Transparent
    }
    val fg = when {
        v.kind == CellKind.BAD || v.negative -> ex.danger
        v.kind == CellKind.CALC || v.kind == CellKind.LOCKED || v.kind == CellKind.NOPERM -> ex.muted
        else -> MaterialTheme.colorScheme.onSurface
    }
    val align = if (numeric) Alignment.CenterEnd else Alignment.CenterStart
    val content: @Composable () -> Unit = {
        Box(
            Modifier.fillMaxSize().background(bg)
                .then(if (selected) Modifier.border(2.dp, blue, RoundedCornerShape(6.dp)) else Modifier)
                .combinedClickable(onClick = onClick, onDoubleClick = onDouble)
                .padding(horizontal = 8.dp),
            contentAlignment = align,
        ) {
            if (editing) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                var had by remember { mutableStateOf(false) }
                BasicTextField(
                    edit, onEdit, Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { f -> onFocus(f.isFocused); if (f.isFocused) had = true else if (had) onFocusLost() },
                    singleLine = true, cursorBrush = SolidColor(blue),
                    textStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = blue, textAlign = if (numeric) TextAlign.End else TextAlign.Start),
                )
            } else Column(horizontalAlignment = if (numeric) Alignment.End else Alignment.Start) {
                if (v.old != null) Text(v.old, fontSize = 9.sp, lineHeight = 10.sp, color = if (v.kind == CellKind.BAD) ex.danger.copy(alpha = 0.8f) else ex.warn,
                    textDecoration = TextDecoration.LineThrough, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(v.text, fontSize = 13.sp, lineHeight = 15.sp, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (v.kind == CellKind.CHANGED || v.kind == CellKind.BAD) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
    val tip = v.tip
    if (tip != null && !editing && v.kind != CellKind.PLAIN && v.kind != CellKind.CALC) {
        TooltipBox(TooltipDefaults.rememberPlainTooltipPositionProvider(), tooltip = { PlainTooltip { Text(tip) } }, state = rememberTooltipState()) { content() }
    } else content()
}

/** La lista de categorías o de ITBIS al dar doble clic (o F2) en esa celda. */
@Composable
private fun PickerMenu(col: Col, st: SheetState, p: Product, categories: List<com.vitrinapos.db.Category>, onClose: () -> Unit) {
    DropdownMenu(true, onClose, Modifier.heightIn(max = 420.dp)) {
        fun pick(raw: String) { st.apply(mapOf(CellKey(p.id, col) to raw)); onClose() }
        if (col == Col.TAX) Itbis.Choice.entries.forEach { c ->
            DropdownMenuItem({ Text("${c.title} · ${c.hint}") }, { pick(if (c == Itbis.Choice.EXEMPT) "Exento" else Itbis.draftOf(c).second.toInt().toString()) })
        } else {
            DropdownMenuItem({ Text("Sin categoría") }, { pick("") })
            categories.forEach { c -> DropdownMenuItem({ Text(c.name) }, { pick(c.name) }) }
        }
    }
}

@Composable
private fun Legend(st: SheetState, issues: Map<CellKey, SheetEdit.Issue>, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    val (blue, blueSoft) = infoColors()
    val first = issues.entries.minByOrNull { (k, _) -> st.live[k.id]?.name?.lowercase() ?: "" }
    val red = first?.let { (k, i) -> "${st.live[k.id]?.fullName ?: ""}: ${i.text.replaceFirstChar { it.lowercase() }}." }
        ?: "Precio por debajo del costo, un número mal escrito o un código que ya tiene otro producto."
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LegendCard("Amarillo = cambiado", "Debajo, tachado, el valor de antes.", ex.warn, ex.warnSoft, Color(0xFFF2C94C), Modifier.weight(1f))
        LegendCard("Rojo = revisa", red, ex.danger, ex.dangerSoft, ex.danger, Modifier.weight(1f))
        if (st.access.inventory) LegendCard("Existencias", "Los cambios de existencia se guardan como un ajuste de inventario, con motivo.", blue, blueSoft, blue, Modifier.weight(1f), Icons.Rounded.Inventory2)
    }
}

@Composable
private fun LegendCard(title: String, text: String, fg: Color, bg: Color, dot: Color, modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(bg).padding(horizontal = 14.dp, vertical = 10.dp)) {
        if (icon != null) Icon(icon, null, Modifier.padding(top = 2.dp).size(14.dp), tint = fg)
        else Box(Modifier.padding(top = 3.dp).size(12.dp).clip(RoundedCornerShape(3.dp)).background(dot))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg)
            Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = fg.copy(alpha = 0.9f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BottomBar(st: SheetState, summary: SheetEdit.Summary, issues: Map<CellKey, SheetEdit.Issue>, onUndo: () -> Unit, onSave: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val ex = AppTheme.extra
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 0.dp) {
        Column {
            Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val n = summary.total
                Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                    if (n == 0) Text("Sin cambios todavía", fontWeight = FontWeight.Bold, color = ex.muted)
                    else {
                        Text("$n ${if (n == 1) "cambio" else "cambios"} sin guardar", fontWeight = FontWeight.Bold)
                        Text(" en ${summary.products} ${if (summary.products == 1) "producto" else "productos"}" + (if (issues.isNotEmpty()) " · ${issues.size} por revisar" else ""),
                            fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(bottom = 1.dp))
                    }
                }
                OutlinedButton(onClick = onUndo, enabled = st.canUndo, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)); Text("Deshacer", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                OutlinedButton(onClick = { confirm = true }, enabled = n > 0, shape = RoundedCornerShape(12.dp)) { Text("Descartar todo", fontWeight = FontWeight.Bold, color = if (n > 0) ex.danger else ex.muted) }
                Spacer(Modifier.width(10.dp))
                Button(onClick = onSave, enabled = n > 0, shape = RoundedCornerShape(12.dp)) { Text(if (n == 0) "Guardar" else "Guardar $n ${if (n == 1) "cambio" else "cambios"}", fontWeight = FontWeight.Bold) }
            }
        }
    }
    if (confirm) com.vitrinapos.ui.components.ConfirmDialog(
        "Descartar todo", "Se borran los ${summary.total} cambios sin guardar. Los productos se quedan como estaban.", "Descartar todo",
        onConfirm = { st.discard() }, onDismiss = { confirm = false }, destructive = true,
    )
}

// ---------- Celular: una columna a la vez ----------

private val phoneCols = listOf(Col.PRICE, Col.STOCK, Col.COST, Col.MIN, Col.CATEGORY)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneSheet(st: SheetState, products: List<Product>, issues: Map<CellKey, SheetEdit.Issue>, onBulk: (List<Long>) -> Unit, onSave: () -> Unit) {
    val app = LocalAppState.current
    var query by remember { mutableStateOf("") }
    val choices = phoneCols.filter { it in SheetEdit.columns(st.access) }
    var col by remember { mutableStateOf(ProductSheetPreview.phoneCol?.takeIf { it in choices } ?: choices.firstOrNull { c -> products.firstOrNull()?.let { st.editable(it, c) } != false } ?: choices.first()) }
    val rows = remember(products, query) { products.filter { it.matches(query) } }
    val excel = rememberExcel(st) { rows }
    val summary = SheetEdit.summary(st.pending)
    val marked = rows.filter { st.marked[it.id] == true }.map { it.id }
    val sym = app.settings.currencySymbol
    Column(Modifier.fillMaxSize()) {
        SheetTitle(compact = true, onBack = { app.back() }) {
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Más opciones") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Bajar a Excel") }, { menu = false; excel.download() }, leadingIcon = { Icon(Icons.Rounded.Download, null) })
                    DropdownMenuItem({ Text("Subir de Excel") }, { menu = false; excel.upload() }, leadingIcon = { Icon(Icons.Rounded.UploadFile, null) })
                }
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            SearchBox(query, { query = it }, "Buscar…", Modifier.fillMaxWidth())
            Text("¿Qué quieres cambiar?", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEach { c ->
                    val on = c == col
                    Surface(onClick = { col = c }, shape = RoundedCornerShape(20.dp), color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        border = if (on) null else BorderStroke(1.dp, AppTheme.extra.line)) {
                        Text(c.title, Modifier.padding(horizontal = 14.dp, vertical = 7.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Surface(Modifier.weight(1f, fill = false).fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                TouchLazyColumn {
                    itemsIndexed(rows, key = { _, p -> p.id }) { i, p ->
                        if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(AppTheme.extra.line))
                        PhoneRow(st, p, col, issues, sym, marked = st.marked[p.id] == true) { if (st.marked[p.id] == true) st.marked.remove(p.id) else st.marked[p.id] = true }
                    }
                }
            }
            if (marked.isNotEmpty()) Text("${marked.size} marcados (mantén presionado para marcar o quitar)", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onBulk(marked.ifEmpty { rows.map { it.id } }) }, enabled = rows.isNotEmpty(), modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Cambiar varios", fontWeight = FontWeight.Bold, maxLines = 1)
                }
                OutlinedButton(onClick = { st.undo() }, enabled = st.canUndo, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Deshacer", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            val n = summary.total
            Button(onClick = onSave, enabled = n > 0, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Text(if (n == 0) "Guardar" else "Guardar $n ${if (n == 1) "cambio" else "cambios"}", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneRow(st: SheetState, p: Product, col: Col, issues: Map<CellKey, SheetEdit.Issue>, sym: String, marked: Boolean, onMark: () -> Unit) {
    val ex = AppTheme.extra
    val focus = LocalFocusManager.current
    val k = CellKey(p.id, col)
    val b = st.prod(p.id) ?: p
    val v = st.cell(p, col, issues)
    val price = (SheetEdit.current(b, Col.PRICE, st.pending, st.ctx) as V.Money).cents
    val cost = (SheetEdit.current(b, Col.COST, st.pending, st.ctx) as V.Money).cents
    val (line, lineBad) = when (col) {
        Col.PRICE -> if (!st.access.cost) (v.old?.let { "Antes $it" } ?: p.code.ifBlank { "Sin código" }) to false
            else if (cost > 0 && price < cost) "Costo ${Money.plain(cost)} · ¡pierdes ${Money.plain(cost - price)}!" to true
            else if (cost > 0) "Costo ${Money.plain(cost)} · gana ${SheetEdit.gainText(price, cost)}" to false
            else "Sin costo" to false
        Col.COST -> "Precio ${Money.plain(price)} · gana ${SheetEdit.gainText(price, cost)}" to (cost > 0 && price < cost)
        Col.STOCK -> (SheetEdit.stockLock(p) ?: ("Mínimo ${(SheetEdit.current(b, Col.MIN, st.pending, st.ctx) as V.Qty).q.fmtQty()}" + (v.old?.let { " · antes $it" } ?: ""))) to false
        Col.MIN -> "Existencia ${(SheetEdit.current(b, Col.STOCK, st.pending, st.ctx) as V.Qty).q.fmtQty()}" to false
        else -> (v.old?.let { "Antes: $it" } ?: p.code.ifBlank { "Sin código" }) to false
    }
    Row(
        Modifier.fillMaxWidth().background(if (marked) infoColors().second.copy(alpha = 0.5f) else Color.Transparent)
            .combinedClickable(onClick = {}, onLongClick = onMark).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, fontSize = 12.sp, color = if (lineBad) ex.danger else ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        val editable = st.editable(p, col)
        val bg = when (v.kind) { CellKind.CHANGED -> ex.warnSoft; CellKind.BAD -> ex.dangerSoft; else -> if (editable) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHigh }
        val border = when (v.kind) { CellKind.CHANGED -> ex.warn.copy(alpha = 0.45f); CellKind.BAD -> ex.danger.copy(alpha = 0.5f); else -> ex.line }
        val fg = if (v.kind == CellKind.BAD) ex.danger else if (editable) MaterialTheme.colorScheme.onSurface else ex.muted
        if (col == Col.CATEGORY) {
            var open by remember { mutableStateOf(false) }
            Box {
                Surface(onClick = { if (editable) open = true }, shape = RoundedCornerShape(10.dp), color = bg, border = BorderStroke(1.dp, border)) {
                    Text(v.text, Modifier.width(118.dp).padding(horizontal = 10.dp, vertical = 9.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (open) PickerMenu(Col.CATEGORY, st, p, st.app.repo.categories.value) { open = false }
            }
        } else {
            val raw = st.pending[k]
            var text by remember(p.id, col) { mutableStateOf(raw ?: SheetEdit.editText(SheetEdit.original(p, col, st.ctx), st.ctx)) }
            var focused by remember { mutableStateOf(false) }
            // Lo que cambia por fuera (deshacer, cambiar varios, guardar) se ve en la casilla.
            val shown = if (raw != null) SheetEdit.parse(col, raw, b, st.ctx).first?.let { SheetEdit.format(it, st.ctx) } ?: raw else SheetEdit.format(SheetEdit.original(p, col, st.ctx), st.ctx)
            LaunchedEffect(raw, focused) { if (!focused) text = shown }
            BasicTextField(
                text, { t -> text = t; st.apply(mapOf(k to t), merge = k) },
                Modifier.width(96.dp).onFocusChanged { f ->
                    if (f.isFocused && !focused) text = raw ?: SheetEdit.editText(SheetEdit.original(p, col, st.ctx), st.ctx)
                    focused = f.isFocused
                },
                enabled = editable, singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = fg, textAlign = TextAlign.End),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
                decorationBox = { inner ->
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(bg).border(1.dp, border, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 9.dp),
                        contentAlignment = Alignment.CenterEnd) { inner() }
                },
            )
        }
    }
}

// ---------- Cambiar varios a la vez ----------

private fun namesText(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> names[0]
    2, 3 -> names.dropLast(1).joinToString(", ") + " y " + names.last()
    else -> names.take(2).joinToString(", ") + " y ${names.size - 2} más"
}

@Composable
private fun BulkDialog(st: SheetState, ids: List<Long>, categories: List<com.vitrinapos.db.Category>, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val prods = ids.mapNotNull { st.live[it] }
    val fields = SheetEdit.bulkCols.filter { c -> c in SheetEdit.columns(st.access) && prods.any { st.editable(it, c) } }
    if (fields.isEmpty()) { LaunchedEffect(Unit) { app.toast("No puedes cambiar estos productos"); onDismiss() }; return }
    var col by remember { mutableStateOf(fields.first()) }
    var mode by remember { mutableStateOf(ProductSheetPreview.bulkMode) }
    val amounts = remember { mutableStateMapOf<Mode, String>().apply { if (ProductSheetPreview.bulkAmount.isNotBlank()) put(ProductSheetPreview.bulkMode, ProductSheetPreview.bulkAmount) } }
    var round by remember { mutableStateOf(true) }
    var catPick by remember { mutableStateOf<Long?>(null) }
    var catChosen by remember { mutableStateOf(false) }
    var taxPick by remember { mutableStateOf<Itbis.Choice?>(null) }
    val money = col == Col.PRICE || col == Col.COST
    val modes = Mode.entries.filter { it != Mode.MARGIN || (col == Col.PRICE && st.access.cost) }
    if (mode !in modes) mode = Mode.PERCENT
    val amount = amounts[mode]?.let { SheetEdit.number(it) }
    // Lo que queda en cada producto (null = no le aplica).
    val result: List<Pair<Product, V?>> = prods.map { p ->
        p to if (!st.editable(p, col)) null else when (col) {
            Col.CATEGORY -> if (catChosen) V.Cat(catPick) else null
            Col.TAX -> taxPick?.let { V.Tax(if (it == Itbis.Choice.EXEMPT) 0.0 else Itbis.draftOf(it).second) }
            else -> amount?.let { SheetEdit.bulkValue(st.prod(p.id) ?: p, col, mode, it, round && money, st.pending, st.ctx, s.pricesIncludeTax) }
        }
    }
    val changes = result.mapNotNull { (p, v) -> v?.let { CellKey(p.id, col) to SheetEdit.rawOf(it, st.ctx) } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints {
            val narrow = maxWidth < 520.dp
            Surface(Modifier.widthIn(max = 600.dp).fillMaxWidth(0.94f), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(22.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text("Cambiar ${prods.size} ${if (prods.size == 1) "producto" else "productos"} a la vez", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(namesText(prods.map { it.fullName }), fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Cerrar") }
                }
                Spacer(Modifier.height(12.dp))
                Segments(fields.map { it.title }, fields.indexOf(col), wrap = narrow) { col = fields[it] }
                Spacer(Modifier.height(14.dp))
                when (col) {
                    Col.CATEGORY -> Column(Modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).heightIn(max = 280.dp).touchVerticalScroll(rememberScrollState())) {
                        (listOf<Pair<Long?, String>>(null to "Sin categoría") + categories.map { it.id to it.name }).forEach { (id, name) ->
                            Row(Modifier.fillMaxWidth().clickable { catPick = id; catChosen = true }.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(catChosen && catPick == id, { catPick = id; catChosen = true }); Text(name)
                            }
                        }
                    }
                    Col.TAX -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Itbis.Choice.entries.forEach { c -> OptionCard(c.title + " · " + c.hint, taxPick == c, onClick = { taxPick = c }) }
                    }
                    else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        modes.forEach { m ->
                            val label = when (m) {
                                Mode.SET -> when (col) { Col.PRICE -> "Poner el mismo precio a todos"; Col.COST -> "Poner el mismo costo a todos"; Col.STOCK -> "Poner la misma existencia a todos"; else -> "Poner el mismo mínimo a todos" }
                                Mode.AMOUNT -> if (money) "Sumar o restar un monto" else "Sumar o restar una cantidad"
                                else -> m.title
                            }
                            OptionCard(label, mode == m, onClick = { mode = m }) {
                                AmountBox(amounts[m] ?: "", { amounts[m] = it; mode = m }, when (m) { Mode.PERCENT, Mode.MARGIN -> "%"; else -> "" },
                                    placeholder = when (m) { Mode.PERCENT -> "+ 5"; Mode.MARGIN -> "30"; Mode.AMOUNT -> if (money) "+ 10.00" else "+ 5"; Mode.SET -> "—" })
                            }
                        }
                        if (mode == Mode.MARGIN && s.pricesIncludeTax && s.taxRate > 0) Text("La ganancia es sobre el costo, sin contar el ${s.taxName} (como al entrar mercancía).", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                }
                if (money) Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Redondear hacia arriba", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("A peso entero; de 5 en 5 desde RD$100", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Switch(round, { round = it })
                }
                // Producto / Ahora / Queda.
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text("Producto", Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                    Text("Ahora", Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.End)
                    Text("Queda", Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = TextAlign.End)
                }
                result.take(6).forEach { (p, v) ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(p.fullName, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(SheetEdit.format(SheetEdit.current(st.prod(p.id) ?: p, col, st.pending, st.ctx), st.ctx), Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 14.sp, color = AppTheme.extra.muted, textAlign = TextAlign.End, maxLines = 1)
                        Text(when {
                            !st.editable(p, col) -> "no cambia"
                            v == null -> if (mode == Mode.MARGIN && col == Col.PRICE && (amount != null)) "sin costo" else "—"
                            else -> SheetEdit.format(v, st.ctx)
                        }, Modifier.width(if (narrow) 78.dp else 100.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, maxLines = 1,
                            color = if (v == null) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (result.size > 6) Text("y ${result.size - 6} más", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.width(10.dp))
                    Button(onClick = {
                        val n = st.apply(changes.toMap())
                        app.toast(if (n == 0) "No cambió nada" else "$n ${if (n == 1) "producto quedó" else "productos quedaron"} en amarillo en la hoja")
                        onDismiss()
                    }, enabled = changes.isNotEmpty(), shape = RoundedCornerShape(12.dp)) { Text("Poner en la hoja", fontWeight = FontWeight.Bold) }
                }
                Text("Queda en amarillo en la hoja: todavía puedes revisarlo antes de guardar.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 10.dp))
            }
        }
        }
    }
}

/** Botones pegados, uno elegido (Precio · Costo · Existencia…). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Segments(labels: List<String>, selected: Int, wrap: Boolean = false, onPick: (Int) -> Unit) {
    if (wrap) {
        // En el celular: cada opción aparte y en varias filas (todas se ven).
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            labels.forEachIndexed { i, l ->
                val on = i == selected
                Surface(onClick = { onPick(i) }, shape = RoundedCornerShape(10.dp), color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    border = if (on) null else BorderStroke(1.dp, AppTheme.extra.line)) {
                    Text(l, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        return
    }
    Row(Modifier.touchHorizontalScroll(rememberScrollState()).clip(RoundedCornerShape(10.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(10.dp))) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            if (i > 0) Box(Modifier.width(1.dp).height(38.dp).background(AppTheme.extra.line))
            Box(Modifier.heightIn(min = 38.dp).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent).clickable { onPick(i) }.padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                Text(l, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun OptionCard(label: String, on: Boolean, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val p = MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), color = if (on) p.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) p.copy(alpha = 0.6f) else AppTheme.extra.line)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 4.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(on, onClick)
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 14.sp)
            trailing?.invoke()
        }
    }
}

@Composable
private fun AmountBox(text: String, onChange: (String) -> Unit, suffix: String, placeholder: String) {
    BasicTextField(
        text, { t -> onChange(t.filter { it.isDigit() || it in ".,-+" }.take(12)) }, Modifier.width(92.dp), singleLine = true,
        textStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        decorationBox = { inner ->
            Row(Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (text.isEmpty()) Text(placeholder, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                    inner()
                }
                if (suffix.isNotEmpty()) Text(" $suffix", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        },
    )
}

// ---------- Guardar ----------

@Composable
private fun SaveDialog(st: SheetState, issues: Map<CellKey, SheetEdit.Issue>, onDismiss: () -> Unit, onGoTo: (Long) -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val pending = st.pending.toMap()
    val sum = SheetEdit.summary(pending)
    var reason by remember { mutableStateOf(SheetEdit.COUNT) }
    var other by remember { mutableStateOf("") }
    var conflicts by remember { mutableStateOf<List<SheetEdit.Conflict>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    val blocking = issues.filter { it.value.blocks }
    val below = issues.filter { !it.value.blocks }
    fun name(id: Long) = st.live[id]?.fullName ?: st.prod(id)?.fullName ?: ""
    fun short(id: Long) = name(id).split(' ').take(2).joinToString(" ")
    fun save() {
        val now = st.live
        val c = SheetEdit.conflicts(st.base, now, pending, st.ctx)
        if (c.isNotEmpty()) { conflicts = c; return }
        val changes = SheetEdit.changes(st.base, pending, st.ctx)
        saving = true
        // Como estaban antes de guardar: para ver después si a uno por peso le cambió lo que imprime la báscula.
        val before = changes.mapNotNull { c -> (st.base[c.id] ?: st.live[c.id])?.let { c.id to it } }.toMap()
        scope.launch {
            runCatching { app.repo.editProductsBatch(changes, SheetEdit.reason(reason, other)) }
                .onSuccess {
                    val saved = "Listo: se guardaron ${sum.total} ${if (sum.total == 1) "cambio" else "cambios"}"
                    val after = before.keys.mapNotNull { id -> runCatching { app.repo.productById(id) }.getOrNull() }
                    st.saved()
                    // Con productos por peso que cambiaron: "Enviar 3 cambios a la báscula" (o se mandan solos).
                    app.offerScaleSend(com.vitrinapos.data.ScaleSend.changedForScale(before, after), saved)
                    onDismiss()
                }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
            saving = false
        }
    }
    fun resolve(id: Long, keepMine: Boolean) {
        val cs = conflicts.filter { it.id == id }
        val live = st.live[id]
        if (keepMine) { if (live != null) st.base[id] = live }
        else {
            st.apply(cs.associate { CellKey(it.id, it.col) to null })
            if (live != null) st.base[id] = live
        }
        conflicts = conflicts.filter { it.id != id }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints {
            val narrow = maxWidth < 520.dp
            Surface(Modifier.widthIn(max = 540.dp).fillMaxWidth(0.94f), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(22.dp)) {
                Text("¿Guardar ${sum.total} ${if (sum.total == 1) "cambio" else "cambios"}?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                val (blue, blueSoft) = infoColors()
                val rows = buildList<Triple<Pair<String, String>, Color, Pair<androidx.compose.ui.graphics.vector.ImageVector, Color>>> {
                    if (sum.prices > 0) add(Triple("${sum.prices} ${if (sum.prices == 1) "precio" else "precios"}" to "Todas las cajas cobran el precio nuevo al guardar", ex.okSoft, Icons.Rounded.AttachMoney to ex.ok))
                    if (sum.costs > 0) {
                        val costs = pending.keys.filter { it.col == Col.COST }
                        val d = costs.singleOrNull()?.let { k -> st.prod(k.id)?.let { p -> "${short(k.id)}: ${Money.plain(p.cost)} → ${SheetEdit.parse(Col.COST, pending.getValue(k), p, st.ctx).first?.let { SheetEdit.format(it, st.ctx) } ?: ""}" } }
                            ?: "Cambia la ganancia de esos productos"
                        add(Triple("${sum.costs} ${if (sum.costs == 1) "costo" else "costos"}" to d, blueSoft, Icons.Rounded.ReceiptLong to blue))
                    }
                    if (sum.stocks > 0) {
                        val items = pending.entries.filter { it.key.col == Col.STOCK }.sortedBy { name(it.key.id) }
                        val d = items.take(3).joinToString(", ") { (k, raw) -> "${name(k.id).split(' ').first()} ${st.prod(k.id)?.let { p -> SheetEdit.parse(Col.STOCK, raw, p, st.ctx).first?.let { v -> SheetEdit.format(v, st.ctx) } } ?: raw}" } +
                            (if (items.size > 3) " y ${items.size - 3} más" else "") + " · se guarda como ajuste"
                        add(Triple("${sum.stocks} ${if (sum.stocks == 1) "existencia" else "existencias"}" to d, ex.warnSoft, Icons.Rounded.Inventory2 to ex.warn))
                    }
                    if (sum.others > 0) {
                        val kinds = pending.keys.filter { it.col !in setOf(Col.PRICE, Col.COST, Col.STOCK) }.map { it.col.title.lowercase() }.distinct()
                        add(Triple("${sum.others} ${if (sum.others == 1) "cambio más" else "cambios más"}" to kinds.joinToString(", ").replaceFirstChar { it.uppercase() }, MaterialTheme.colorScheme.surfaceContainerHigh, Icons.Rounded.Tune to ex.muted))
                    }
                }
                rows.forEachIndexed { i, (t, bg, ic) ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) { Icon(ic.first, null, Modifier.size(18.dp), tint = ic.second) }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(t.first, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(t.second, fontSize = 12.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (sum.stocks > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text("Motivo del ajuste de existencia", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Segments(SheetEdit.reasons, SheetEdit.reasons.indexOf(reason), wrap = narrow) { reason = SheetEdit.reasons[it] }
                    if (reason == "Otro") com.vitrinapos.ui.components.TextInput(other, { other = it.take(80) }, "Escribe el motivo", Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                if (blocking.isNotEmpty()) WarnBox(
                    "${blocking.size} ${if (blocking.size == 1) "celda no se puede guardar" else "celdas no se pueden guardar"}: corrígelas primero",
                    blocking.entries.sortedBy { name(it.key.id) }.take(3).map { (k, i) -> k.id to "${name(k.id)} · ${k.col.title}: ${i.text}." }, onGoTo,
                )
                if (below.isNotEmpty()) WarnBox(
                    "${below.size} ${if (below.size == 1) "precio por debajo del costo" else "precios por debajo del costo"}",
                    below.entries.sortedBy { name(it.key.id) }.take(3).map { (k, _) ->
                        val p = st.prod(k.id)
                        val price = p?.let { (SheetEdit.current(it, Col.PRICE, pending, st.ctx) as V.Money).cents } ?: 0
                        val cost = p?.let { (SheetEdit.current(it, Col.COST, pending, st.ctx) as V.Money).cents } ?: 0
                        k.id to "${name(k.id)}: vendes a ${Money.plain(price)} y te cuesta ${Money.plain(cost)}."
                    }, onGoTo,
                )
                if (conflicts.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(12.dp)) {
                        Text("Cambió en otra caja mientras editabas", fontWeight = FontWeight.Bold, color = ex.warn)
                        Text("Elige con qué te quedas en cada producto.", fontSize = 12.sp, color = ex.muted)
                        conflicts.groupBy { it.id }.forEach { (id, cs) ->
                            Spacer(Modifier.height(8.dp))
                            Text(cs.first().name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            cs.forEach { c -> Text("${c.col.title}: tú ${c.mine} · en la otra caja ${c.theirs} (antes ${c.was})", fontSize = 12.sp) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                                OutlinedButton(onClick = { resolve(id, true) }, shape = RoundedCornerShape(10.dp)) { Text("Dejar el mío", fontWeight = FontWeight.Bold) }
                                OutlinedButton(onClick = { resolve(id, false) }, shape = RoundedCornerShape(10.dp)) { Text("Tomar el nuevo", fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                val n = SheetEdit.summary(st.pending).total
                val saveBtn: @Composable (Modifier) -> Unit = { m ->
                    Button(onClick = { save() }, enabled = !saving && blocking.isEmpty() && conflicts.isEmpty() && n > 0, modifier = m,
                        shape = RoundedCornerShape(12.dp)) { Text(if (saving) "Guardando…" else "Guardar $n ${if (n == 1) "cambio" else "cambios"}", fontWeight = FontWeight.Bold, maxLines = 1) }
                }
                if (narrow) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    saveBtn(Modifier.fillMaxWidth().height(46.dp))
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("Volver a la hoja", fontWeight = FontWeight.Bold) }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) { Text("Volver a la hoja", fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.width(10.dp))
                    saveBtn(Modifier)
                }
            }
        }
        }
    }
}

@Composable
private fun WarnBox(title: String, lines: List<Pair<Long, String>>, onGoTo: (Long) -> Unit) {
    val ex = AppTheme.extra
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.dangerSoft).padding(12.dp)) {
        Icon(Icons.Rounded.WarningAmber, null, Modifier.size(18.dp), tint = ex.warn)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, fontWeight = FontWeight.Bold, color = ex.danger, fontSize = 14.sp)
            lines.forEach { (id, t) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t, Modifier.weight(1f, fill = false), fontSize = 12.sp, color = ex.danger)
                    Text("Ir a la fila", fontSize = 12.sp, color = ex.danger, textDecoration = TextDecoration.Underline, maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp).clickable { onGoTo(id) })
                }
            }
        }
    }
}
