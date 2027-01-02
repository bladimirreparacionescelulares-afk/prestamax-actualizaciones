package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportPrep
import com.vitrinapos.data.ImportRowView
import com.vitrinapos.data.ImportStatus
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Importar y exportar productos (2.9b) =================

private const val MIMES_SHEET = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** De dónde vienen las filas: un archivo, lo pegado o un PDF. */
private enum class ImportSource { FILE, PASTE, PDF }

/** Lo que se ve en el paso 1: las formas de traerlos, pegar, el PDF leído o la guía. */
private enum class ImportMode { HOME, PASTE, PDF, GUIDE }

/**
 * Importar en 3 pasos: cómo traerlos (archivo, pegar desde Excel o el PDF del reporte de inventario), "¿Qué es cada
 * columna?" (se adivina sola y se recuerda) y "Revisar y corregir" antes de guardar.
 */
@Composable
fun ImportProductsScreen() {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val files = rememberFileExchange()
    val products by app.repo.products.collectAsState()
    val sym = app.settings.currencySymbol
    var rows by remember { mutableStateOf<List<List<String>>?>(null) }
    var fileLabel by remember { mutableStateOf("") }
    var map by remember { mutableStateOf<List<ImportField?>>(emptyList()) }
    var sure by remember { mutableStateOf<List<Boolean>>(emptyList()) }
    var header by remember { mutableStateOf(true) }
    var opts by remember { mutableStateOf(ImportPrep.Options(app.settingsNow.pricesIncludeTax)) }
    var source by remember { mutableStateOf(ImportSource.FILE) }
    var mode by remember { mutableStateOf(ImportMode.HOME) }
    var extra by remember { mutableStateOf<List<String>>(emptyList()) }
    var pdf by remember { mutableStateOf<PdfState?>(null) }
    var pasteText by remember { mutableStateOf("") }
    var pasted by remember { mutableStateOf<com.vitrinapos.data.PasteTable.Parsed?>(null) }
    var policy by remember { mutableStateOf(ImportPolicy.PRICES) }
    var step by remember { mutableStateOf(1) }
    var view by remember { mutableStateOf<List<ImportRowView>?>(null) }
    var prepared by remember { mutableStateOf<List<List<String>>?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var result by remember { mutableStateOf<com.vitrinapos.data.Repository.ImportResult?>(null) }
    // "Revisar y corregir": lo corregido (fila y campo → texto) y las filas quitadas. Nada se guarda hasta Terminar.
    var edits by remember { mutableStateOf<Map<com.vitrinapos.data.ImportReview.Cell, String>>(emptyMap()) }
    var removed by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val recent by remember { app.repo.recentImports() }.collectAsState(emptyList())

    /** Las columnas: lo recordado de este programa o lo que se adivina. */
    fun guessColumns(got: List<List<String>>, head: Boolean): Boolean {
        val g = ImportPrep.guess(got, head)
        map = g.map { it.field }; sure = g.map { it.sure }
        opts = ImportPrep.Options(app.settingsNow.pricesIncludeTax)
        val key = if (head) ImportPrep.memoryKey(got[0]) else null
        val saved = key?.let { ImportPrep.decode(app.repo.metaGet(it), map.size) } ?: return false
        map = saved.first; sure = saved.first.map { it != null }; opts = saved.second
        return true
    }

    /** Las filas ya leídas pasan a "¿Qué es cada columna?" (o directo a revisar si todo se reconoció). */
    fun accept(got: List<List<String>>, label: String, src: ImportSource, head: Boolean = ImportPrep.detectHeader(got), extraRows: List<String> = emptyList()) {
        fileLabel = label; source = src; rows = got; header = head; extra = extraRows
        result = null; view = null; prepared = null; edits = emptyMap(); removed = emptySet()
        val remembered = guessColumns(got, head)
        // Un archivo con todas las columnas reconocidas por su título (o recordadas) pasa directo a revisar.
        val titled = if (head) got[0].count { it.isNotBlank() } else -1
        val all = head && sure.count { it } == titled && (ImportField.NAME in map || ImportField.CODE in map)
        // Con productos por peso se pregunta antes si se venden por libra o por kilo (lo recordado ya lo sabe).
        val askWeight = !remembered && ImportPrep.needsWeightUnit(got, map, head)
        step = if (src == ImportSource.FILE && (all || remembered) && extraRows.isEmpty() && !askWeight) 3 else 2
    }

    fun load(bytes: ByteArray, name: String = "") {
        scope.launch {
            if (Sheets.isPdf(bytes)) {
                mode = ImportMode.PDF; step = 1
                pdf = PdfState(name.ifBlank { "Reporte en PDF" })
                val r = withContext(app.platform.io) {
                    runCatching { app.platform.pdfText(bytes).let { com.vitrinapos.data.PdfTable.build(it.runs, it.pages) } }
                }
                pdf = r.fold({ PdfState(name.ifBlank { "Reporte en PDF" }, it) }, { PdfState(name.ifBlank { "Reporte en PDF" }, error = it.message ?: "No se pudo leer el PDF") })
                return@launch
            }
            val r = withContext(app.platform.io) { runCatching { Sheets.read(name.ifBlank { "archivo" }, bytes) } }
            r.onFailure { app.toast("No se pudo leer el archivo: ${it.message}") }
            val got = r.getOrNull()?.takeIf { it.isNotEmpty() } ?: run { if (r.isSuccess) app.toast("El archivo está vacío"); return@launch }
            mode = ImportMode.HOME
            accept(got, Sheets.kind(bytes), ImportSource.FILE)
        }
    }
    fun pickFile() = files.openNamed(arrayOf(MIMES_SHEET, "text/csv", "text/plain", "text/comma-separated-values", "application/vnd.ms-excel", "application/pdf", "*/*"),
        read = { name, input -> val b = input.readBytes(); scope.launch { load(b, name) } }, onDone = { ok -> if (!ok) app.toast("No se abrió el archivo") })
    app.pendingImport?.let { bytes -> LaunchedEffect(bytes) { val n = app.pendingImportName; app.pendingImport = null; app.pendingImportName = ""; load(bytes, n) } }
    app.pendingPaste?.let { text -> LaunchedEffect(text) { app.pendingPaste = null; pasteText = text; mode = ImportMode.PASTE; step = 1 } }
    if (app.pendingImportGuide) LaunchedEffect(Unit) { app.pendingImportGuide = false; mode = ImportMode.GUIDE; step = 1 }
    // Lo pegado se cuenta al instante (fuera de la pantalla: miles de filas sin trabarse).
    LaunchedEffect(pasteText) {
        pasted = null
        if (pasteText.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(120)
        pasted = withContext(kotlinx.coroutines.Dispatchers.Default) { com.vitrinapos.data.PasteTable.parse(pasteText) }
    }
    // La revisión se calcula fuera de la pantalla (miles de filas sin trabarse).
    LaunchedEffect(rows, map, header, policy, products, step, opts, extra) {
        val r = rows ?: return@LaunchedEffect
        if (step < 3) return@LaunchedEffect
        // Áreas del negocio: la columna "Área" pone cada producto en su área (si el área existe).
        val on = app.areasOn()
        val areaNames = if (on) app.repo.areas.value.map { it.name }.toSet() else null
        val s = app.settingsNow
        val ready = withContext(app.platform.io) { ImportPrep.prepare(r, map, header, opts, s.pricesIncludeTax, s.taxRate, products, extra) }
        prepared = ready
        view = withContext(app.platform.io) {
            ProductImport.preview(ready, map, header, products, policy, sym, s.taxRate, areaNames, { p -> if (on) app.areaOf(p)?.name.orEmpty() else "" }, opts.weightUnit)
        }
    }
    val dataCount = rows?.let { (it.size - (if (header) 1 else 0)).coerceAtLeast(0) + extra.size } ?: 0
    val recognized = map.count { it != null && it != ImportField.IGNORE }

    fun goBack() {
        when {
            progress != null -> {}
            step == 3 -> step = 2
            step == 2 -> { step = 1; mode = when (source) { ImportSource.PASTE -> ImportMode.PASTE; ImportSource.PDF -> ImportMode.PDF; else -> ImportMode.HOME } }
            mode != ImportMode.HOME -> mode = ImportMode.HOME
            else -> app.back()
        }
    }
    com.vitrinapos.platform.PlatformBackHandler(enabled = step > 1 || mode != ImportMode.HOME) { goBack() }

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val phone = maxWidth < 600.dp
            val (title, sub) = when {
                step > 1 -> "Importar productos" to (if (step == 2) "Paso 2 de 3 · ${fileLabel.ifBlank { "archivo" }} · ${miles(dataCount)} filas" else "Excel, CSV, PDF o pegado · lo que ya existe se reconoce por el código")
                mode == ImportMode.PASTE -> "Pegar desde Excel" to (if (phone) "Copia las filas en el otro programa o en Excel y pégalas aquí" else "Selecciona las filas en el otro programa o en Excel, copia (Ctrl+C) y pega aquí (Ctrl+V)")
                mode == ImportMode.PDF -> (pdf?.name ?: "Reporte en PDF") to "Reporte de inventario en PDF"
                mode == ImportMode.GUIDE -> if (phone) "Saca tus productos" to "De tu programa anterior, paso a paso" else "Saca tus productos de tu programa anterior" to "Los pasos para traerlos a Vitrina"
                else -> "Importar productos" to "Trae tus productos de otro programa o de un Excel"
            }
            ScreenHeader(title, subtitle = sub, onBack = { goBack() }) {
                // Exportar lo que ya hay (en el mismo formato: se edita en Excel y se vuelve a subir).
                if (step == 1 && mode == ImportMode.HOME && !phone) TextButton(onClick = { app.open(com.vitrinapos.Screen.ExportProducts) }) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Exportar", fontWeight = FontWeight.Bold)
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth > 900.dp
            val narrowStep = step == 2 || (step == 1 && mode != ImportMode.HOME)
            Column((if (narrowStep) Modifier.align(Alignment.TopCenter).fillMaxHeight().width(minOf(maxWidth, 860.dp)) else Modifier.fillMaxSize().widthIn(max = 1280.dp).align(Alignment.TopCenter)).padding(horizontal = 16.dp)) {
                if (step == 3) {
                    StepBar(
                        listOf(
                            "Archivo" to (rows?.let { "$fileLabel · ${dataCount} filas" } ?: "Elige el archivo"),
                            "Columnas" to (if (rows != null) "$recognized de ${map.size} reconocidas" else "Se reconocen solas"),
                            (if (wide) "Revisar y corregir" else "Revisar") to "Se corrige aquí · nada se guarda hasta Terminar",
                        ), step, wide,
                    ) { s -> if (s == 1) { step = 1; mode = ImportMode.HOME } else if (rows != null) step = s }
                }
                Spacer(Modifier.height(12.dp))
                when (step) {
                    1 -> Box(Modifier.weight(1f)) {
                        when (mode) {
                            ImportMode.PASTE -> PasteStep(pasteText, { pasteText = it }, pasted, wide) {
                                val p = pasted ?: return@PasteStep
                                accept(p.rows, "Pegado", ImportSource.PASTE, p.header)
                            }
                            ImportMode.PDF -> PdfStep(pdf, onNext = {
                                val t = pdf?.table ?: return@PdfStep
                                accept(t.rows, "PDF", ImportSource.PDF, t.header, t.bad.map { it.text })
                            }, onOther = { pickFile() }, onPaste = { mode = ImportMode.PASTE })
                            ImportMode.GUIDE -> {
                                val support = app.minVersion?.support.orEmpty()
                                ImportGuideStep(support, onFile = { pickFile() }, onPaste = { mode = ImportMode.PASTE },
                                    onWrite = { if (!app.platform.openUrl(support)) app.toast("No se pudo abrir WhatsApp") })
                            }
                            ImportMode.HOME -> ImportHome(
                                wide, onFile = { pickFile() }, onPaste = { mode = ImportMode.PASTE },
                                onScan = { app.open(com.vitrinapos.Screen.ScanCreate) }, onGuide = { mode = ImportMode.GUIDE },
                            ) {
                                Text("Otras opciones", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = if (wide) 0.dp else 4.dp))
                                ChipsRow {
                                    OutlinedButton(onClick = { app.open(com.vitrinapos.Screen.ExportProducts) }, shape = RoundedCornerShape(12.dp)) {
                                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Exportar los productos que ya tengo")
                                    }
                                    OutlinedButton(onClick = { exportTemplate(app, files) }, shape = RoundedCornerShape(12.dp)) {
                                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Bajar plantilla vacía (Excel)")
                                    }
                                    // Plantillas: sin archivo, una lista de productos comunes de su tipo de negocio.
                                    if (app.planHas(com.vitrinapos.data.PlanModules.SCAN)) OutlinedButton(onClick = { app.open(com.vitrinapos.Screen.LoadTemplate()) }, shape = RoundedCornerShape(12.dp)) { Text("Catálogo listo") }
                                }
                                Hint("Vitrina reconoce sola las columnas: código, nombre o descripción, costo, precio, existencia, categoría, mínimo, unidad, ITBIS y las presentaciones" +
                                    (if (app.settings.wholesaleOn) ", y la venta al por mayor (\"Por mayor\": general, fijo o no; \"Precio por mayor\" y \"Por mayor desde\")" else "") +
                                    ". Los nombres pueden variar (\"Descripción\", \"P.Venta\", \"Exist.\", \"Depto\"…).")
                                if (recent.isNotEmpty()) {
                                    Text("Importaciones de las últimas 24 horas", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                                    recent.forEach { r ->
                                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(Modifier.weight(1f)) {
                                                    val tpl = com.vitrinapos.data.ProductTemplates.isTemplateImport(r.fileName.orEmpty()) || com.vitrinapos.data.ReadyCatalog.isReadyImport(r.fileName.orEmpty())
                                                    Text((if (tpl) r.fileName.orEmpty() + " · " else "") + "${r.created ?: 0} nuevos" + if (tpl) "" else " · ${r.updated ?: 0} actualizados", fontWeight = FontWeight.SemiBold)
                                                    Text("${Time.dateTime(r.createdAt ?: 0)} · ${r.userName.orEmpty()}" + if (r.status == "UNDONE") " · se deshizo" else "", fontSize = 12.sp, color = AppTheme.extra.muted)
                                                }
                                                if (r.status == "OK") TextButton(onClick = { scope.launch { app.repo.undoImport(r.batch); app.toast("Importación deshecha") } }) { Text("Deshacer") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    2 -> Box(Modifier.weight(1f)) {
                        val r = rows ?: return@Box
                        val s = app.settingsNow
                        ColumnsStep(
                            r, header, onHeader = { h -> header = h; guessColumns(r, h) }, map, sure,
                            onPick = { c, f ->
                                // Lo mismo no puede ir en dos columnas: la otra queda en "No importar".
                                map = map.mapIndexed { i, old -> if (i == c) f else if (f != null && old == f) null else old }
                                sure = sure.mapIndexed { i, old -> if (i == c) f != null else old }
                            },
                            opts, { opts = it }, showTax = s.taxRate > 0, showUpper = ImportPrep.mostlyUpper(r, map, header), wide = wide,
                            showWeight = ImportPrep.needsWeightUnit(r, map, header),
                        ) {
                            ImportPrep.memoryKey(if (header) r[0] else emptyList())?.let { app.repo.metaPut(it, ImportPrep.encode(map, opts)) }
                            view = null; prepared = null
                            step = 3
                        }
                    }
                    else -> Column(Modifier.weight(1f)) {
                        val v = view
                        if (result != null) { ImportDone(result!!, wide) { scope.launch { app.repo.undoImport(result!!.batch); app.toast("Importación deshecha"); result = null; step = 1; mode = ImportMode.HOME } }; return@Column }
                        if (v == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Revisando ${dataCount} filas…", color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp)); return@Column }
                        ImportReviewStep(
                            v, policy, onPolicy = { policy = it }, edits, { f -> edits = f(edits) }, removed, { f -> removed = f(removed) }, wide, progress,
                            weightUnit = opts.weightUnit,
                            onExportErrors = { errs -> exportErrors(app, files, errs, prepared ?: rows!!, header) },
                            onFinish = { items ->
                                if (progress == null && items.isNotEmpty()) {
                                    progress = 0 to items.size
                                    scope.launch {
                                        // La misma importación de siempre: por partes y con deshacer por 24 horas.
                                        runCatching { app.repo.importProducts(fileLabel, policy, items) { d -> progress = d to items.size } }
                                            .onSuccess { result = it; edits = emptyMap(); removed = emptySet() }.onFailure { app.toast(it.message ?: "No se pudo importar") }
                                        progress = null
                                    }
                                }
                            },
                            onCancel = { rows = null; view = null; prepared = null; edits = emptyMap(); removed = emptySet(); step = 1; mode = ImportMode.HOME },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepBar(steps: List<Pair<String, String>>, current: Int, wide: Boolean, onStep: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { i, (title, sub) ->
            val n = i + 1
            val on = n == current; val done = n < current
            Surface(onClick = { onStep(n) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                color = if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line)) {
                Row(Modifier.padding(horizontal = if (wide) 12.dp else 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(if (wide) 26.dp else 20.dp).clip(CircleShape).background(if (on || done) MaterialTheme.colorScheme.primary else AppTheme.extra.line), contentAlignment = Alignment.Center) {
                        if (done) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
                        else Text("$n", color = if (on) MaterialTheme.colorScheme.onPrimary else AppTheme.extra.muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(if (wide) 8.dp else 6.dp))
                    Column {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = if (wide) 13.5.sp else 12.5.sp, maxLines = 1, softWrap = false)
                        if (wide && current < 3) Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)) {
        Text(text, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.fillMaxWidth().padding(12.dp))
    }
}

@Composable
private fun PolicyChip(label: String, on: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (on) { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer); Spacer(Modifier.width(4.dp)) }
            Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun BottomBar(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

/**
 * Al terminar: cuántos entraron y, si hay productos por peso, cuántos no traían número de báscula, con "Ponerles número"
 * (los siguientes libres, sin chocar con ningún producto), "Enviar a la báscula" y "Ver mi catálogo".
 */
@Composable
private fun ImportDone(r: com.vitrinapos.data.Repository.ImportResult, wide: Boolean, onUndo: () -> Unit) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val ex = AppTheme.extra
    val products by app.repo.products.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val ids = remember(r) { r.weighed.toSet() }
    val weighed = products.filter { it.id in ids && it.active == 1L }
    val noNumber = weighed.filter { it.scaleCode.isBlank() }
    val catName = remember(categories) { categories.associate { it.id to it.name } }
    val plan = remember(noNumber, products) {
        com.vitrinapos.data.ImportWeighed.assignNumbers(noNumber, products, app.settingsNow.scaleCodeLen) { p -> p.categoryId?.let { catName[it] }.orEmpty() }
    }
    var given by remember(r) { mutableStateOf<Map<Long, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun number() {
        if (busy || plan.isEmpty()) return
        busy = true
        val codes = plan
        scope.launch {
            runCatching { app.repo.setScaleCodes(codes) }
                .onSuccess { given = codes; app.toast("Se les puso número de báscula a ${codes.size} ${if (codes.size == 1) "producto" else "productos"}") }
                .onFailure { app.toast(it.message ?: "No se les pudo poner número") }
            busy = false
        }
    }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line),
        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(if (wide) 24.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (r.created > 0) "Entraron ${miles(r.created)} ${if (r.created == 1) "producto" else "productos"}" else "Importación lista",
                    fontWeight = FontWeight.Bold, fontSize = 19.sp)
            }
            Text((if (r.created > 0) "Ya están en tu catálogo, listos para vender. " else "") +
                listOfNotNull(r.updated.takeIf { it > 0 }?.let { "${miles(it)} actualizados" }, r.skipped.takeIf { it > 0 }?.let { "${miles(it)} sin cambios" }).joinToString(" · "),
                color = ex.muted, fontSize = 14.sp)
            if (weighed.isNotEmpty()) {
                val (fg, bg) = (if (ex.isDark) ex.warn else Color(0xFF7A4B00)) to ex.warnSoft
                val strip: @Composable (Modifier) -> Unit = { m ->
                    Text(boldText("**${miles(weighed.size)} se ${if (weighed.size == 1) "vende" else "venden"} por peso** · " + when {
                        noNumber.isNotEmpty() -> "${miles(noNumber.size)} no ${if (noNumber.size == 1) "traía" else "traían"} número de báscula"
                        given != null -> "ya tienen su número de báscula"
                        else -> "todos traen su número de báscula"
                    }), color = fg, fontSize = 14.5.sp, lineHeight = 19.sp, modifier = m)
                }
                val numberButton: @Composable () -> Unit = {
                    if (plan.isNotEmpty()) Button(onClick = ::number, enabled = !busy, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("poner-numero")) {
                        Text("Ponerles número", fontWeight = FontWeight.Bold)
                    }
                }
                val box = Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(bg).padding(horizontal = 16.dp, vertical = 12.dp)
                if (wide) Row(box, verticalAlignment = Alignment.CenterVertically) { strip(Modifier.weight(1f).padding(end = 10.dp)); numberButton() }
                else Column(box, verticalArrangement = Arrangement.spacedBy(10.dp)) { strip(Modifier); numberButton() }
                given?.let { g ->
                    Text(boldText("Listo: se les dieron los números **${com.vitrinapos.data.ImportWeighed.numbersText(g.values, 6)}** (su tecla es su número)."),
                        fontSize = 13.5.sp, color = ex.ok, lineHeight = 18.sp, modifier = Modifier.testTag("numeros-dados"))
                } ?: run {
                    if (plan.isNotEmpty()) Text("Se les dan los siguientes números libres: ${com.vitrinapos.data.ImportWeighed.numbersText(plan.values)} (su tecla es su número).",
                        fontSize = 13.5.sp, color = ex.muted, lineHeight = 18.sp)
                    if (noNumber.size > plan.size) Text("No quedan números libres para ${noNumber.size - plan.size} (van del 1 al 9999).", fontSize = 13.sp, color = ex.danger)
                }
            }
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp)) {
                if (weighed.isNotEmpty()) {
                    Button(onClick = { app.open(com.vitrinapos.Screen.ScaleSend) }, shape = RoundedCornerShape(12.dp)) { Text("Enviar a la báscula", fontWeight = FontWeight.Bold) }
                    OutlinedButton(onClick = { app.back() }, shape = RoundedCornerShape(12.dp)) { Text("Ver mi catálogo", fontWeight = FontWeight.Bold) }
                } else Button(onClick = { app.back() }, shape = RoundedCornerShape(12.dp)) { Text("Ver mi catálogo", fontWeight = FontWeight.Bold) }
                TextButton(onClick = onUndo) { Text("Deshacer") }
            }
            Text("Puedes deshacerla desde Importar durante 24 horas.", fontSize = 12.sp, color = ex.muted)
        }
    }
}

private fun exportTemplate(app: com.vitrinapos.AppState, files: com.vitrinapos.platform.FileExchange) {
    // Venta al por mayor (86): con ella encendida, la plantilla trae también "Por mayor", "Precio por mayor" y "Por mayor desde".
    val w = app.settingsNow.wholesaleOn
    val rows = listOf(ProductImport.exportHeader(false, w), listOf("7460170303012", "Menta Halls", "Dulces", "0.60", "3.00", "1200", "100", "und", "SI", "300", "250.00", "", "2 por 5; 4 por 10") +
        (if (w) listOf("general", "", "100") else emptyList()))
    files.saveAs("Plantilla de productos.xlsx", MIMES_SHEET, { it.write(Sheets.writeXlsx(listOf("Productos" to rows), numeric = setOf(3, 4, 5, 6, 9, 10) + (if (w) setOf(14, 15) else emptySet()),
        widths = templateWidths + (if (w) listOf(11, 16, 15) else emptyList()))) }) { ok -> if (ok) app.toast("Plantilla guardada") }
}

private val templateWidths = listOf(18, 36, 16, 10, 10, 11, 9, 8, 7, 14, 14, 18, 18)

private fun exportErrors(app: com.vitrinapos.AppState, files: com.vitrinapos.platform.FileExchange, errors: List<ImportRowView>, rows: List<List<String>>, header: Boolean) {
    val head = (if (header) rows[0] else List(rows.firstOrNull()?.size ?: 0) { "Columna ${it + 1}" }) + listOf("Fila", "Problema")
    val out = listOf(head) + errors.map { it.cells + listOf("${it.row}", it.note) }
    files.saveAs("Filas con error.xlsx", MIMES_SHEET, { it.write(Sheets.writeXlsx(listOf("Errores" to out))) }) { ok -> if (ok) app.toast("Filas con error guardadas") }
}

// ---------- Exportar ----------

/** Exportar en el mismo formato que se importa: se edita en Excel y se vuelve a subir. */
@Composable
fun ExportProductsScreen() {
    val app = LocalAppState.current
    val files = rememberFileExchange()
    val products by app.repo.products.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val active = products.filter { it.active == 1L && it.isService != 1L }
    var which by remember { mutableStateOf("all") }
    var category by remember { mutableStateOf(categories.firstOrNull()) }
    var format by remember { mutableStateOf("xlsx") }
    var prices by remember { mutableStateOf(true) }
    var stock by remember { mutableStateOf(true) }
    var packs by remember { mutableStateOf(true) }
    var count by remember { mutableStateOf(false) }
    val low = active.filter { it.trackStock == 1L && it.stock <= it.minStock }
    val noCode = active.filter { it.code.isBlank() }
    val list = when (which) { "cat" -> active.filter { it.categoryId == category?.id }; "low" -> low; "nocode" -> noCode; else -> active }
    val catName = categories.associate { it.id to it.name }
    fun export() {
        // Con las áreas encendidas, la última columna es "Área" (se puede volver a importar).
        val on = app.areasOn()
        // Venta al por mayor (86): con ella encendida, al final "Por mayor", "Precio por mayor" y "Por mayor desde" (se vuelven a importar).
        val w = app.settingsNow.wholesaleOn
        val rows = listOf(ProductImport.exportHeader(on, w)) + list.map {
            ProductImport.exportRow(it, catName[it.categoryId].orEmpty(), prices, stock, packs, app.settingsNow.taxRate, area = if (on) app.areaOf(it)?.name.orEmpty() else null) +
                (if (w) ProductImport.exportWholesale(it, prices) else emptyList())
        }
        val day = Time.date(Time.now()).replace("/", "-")
        when (format) {
            "xlsx" -> {
                val sheets = buildList {
                    add("Productos" to rows)
                    if (count) add("Conteo" to (listOf(listOf("Código", "Nombre", "Existencia en el sistema", "Contado", "Diferencia")) +
                        list.filter { it.trackStock == 1L }.map { listOf(it.code, it.name, com.vitrinapos.data.Packs.stockText(it) ?: it.stock.let { s -> if (s == Math.floor(s)) s.toLong().toString() else s.toString() }, "", "") }))
                }
                files.saveAs("Productos $day.xlsx", MIMES_SHEET, { it.write(Sheets.writeXlsx(sheets, numeric = setOf(3, 4, 5, 6, 9, 10), widths = templateWidths)) }) { ok -> if (ok) app.toast("Exportados ${list.size} productos") }
            }
            "csv" -> files.saveAs("Productos $day.csv", "text/csv", { it.write(Sheets.writeText(rows, ';')) }) { ok -> if (ok) app.toast("Exportados ${list.size} productos") }
            else -> files.saveAs("Productos $day.txt", "text/plain", { it.write(Sheets.writeText(rows, '\t')) }) { ok -> if (ok) app.toast("Exportados ${list.size} productos") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Exportar productos", subtitle = "El mismo formato que se importa: lo editas en Excel y lo vuelves a subir", onBack = { app.back() })
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).widthIn(max = 820.dp).align(Alignment.CenterHorizontally).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Section("Qué productos") {
                ChipsRow {
                    PolicyChip("Todos · ${"%,d".format(active.size)}", which == "all") { which = "all" }
                    PolicyChip("Una categoría", which == "cat") { which = "cat" }
                    PolicyChip("Stock bajo · ${low.size}", which == "low") { which = "low" }
                    PolicyChip("Sin código · ${noCode.size}", which == "nocode") { which = "nocode" }
                }
                if (which == "cat") DropdownField("Categoría", category, categories, { it.name }, { category = it }, Modifier.fillMaxWidth().padding(top = 10.dp), noneLabel = null)
            }
            Section("Formato") {
                ChipsRow {
                    PolicyChip("Excel (.xlsx)", format == "xlsx") { format = "xlsx" }
                    PolicyChip("CSV", format == "csv") { format = "csv" }
                    PolicyChip("TXT (separado por tabulador)", format == "txt") { format = "txt" }
                }
            }
            Section("Incluir") {
                CheckRow("Precios y costos", prices) { prices = it }
                CheckRow("Existencia", stock) { stock = it }
                CheckRow("Presentaciones y ofertas", packs) { packs = it }
                CheckRow("Hoja para conteo físico" + if (format != "xlsx") " (solo en Excel)" else "", count && format == "xlsx", enabled = format == "xlsx") { count = it }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
            Box(contentAlignment = Alignment.Center) {
            Row(Modifier.widthIn(max = 820.dp).fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { exportTemplate(app, files) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(52.dp)) { Text("Plantilla vacía") }
                Button(enabled = list.isNotEmpty(), onClick = ::export, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(6.dp)); Text("Exportar ${"%,d".format(list.size)} productos", fontWeight = FontWeight.Bold)
                }
            }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(bottom = 10.dp))
            content()
        }
    }
}

@Composable
private fun ChipsRow(content: @Composable () -> Unit) {
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun CheckRow(label: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onChange, enabled = enabled)
        Text(label, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
    }
}
