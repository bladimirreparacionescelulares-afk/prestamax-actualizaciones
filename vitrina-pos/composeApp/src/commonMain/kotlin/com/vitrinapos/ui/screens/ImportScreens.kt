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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPolicy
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

// ================= Importar y exportar productos (2.9b) =================

private const val MIMES_SHEET = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** Importar en 3 pasos: el archivo, sus columnas (reconocidas solas) y la revisión antes de guardar. */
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
    var header by remember { mutableStateOf(true) }
    var policy by remember { mutableStateOf(ImportPolicy.PRICES) }
    var step by remember { mutableStateOf(1) }
    var view by remember { mutableStateOf<List<ImportRowView>?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var result by remember { mutableStateOf<com.vitrinapos.data.Repository.ImportResult?>(null) }
    // "Revisar y corregir": lo corregido (fila y campo → texto) y las filas quitadas. Nada se guarda hasta Terminar.
    var edits by remember { mutableStateOf<Map<com.vitrinapos.data.ImportReview.Cell, String>>(emptyMap()) }
    var removed by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val recent by remember { app.repo.recentImports() }.collectAsState(emptyList())

    fun load(bytes: ByteArray) {
        scope.launch {
            val r = withContext(app.platform.io) { runCatching { Sheets.read("archivo", bytes) } }
            r.onFailure { app.toast("No se pudo leer el archivo: ${it.message}") }
            val got = r.getOrNull()?.takeIf { it.isNotEmpty() } ?: run { if (r.isSuccess) app.toast("El archivo está vacío"); return@launch }
            val zip = bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
            fileLabel = if (zip) "Excel (.xlsx)" else "Texto (CSV o TXT)"
            rows = got
            header = ProductImport.hasHeader(got)
            map = if (header) ProductImport.guess(got[0]) else List(got[0].size) { null }
            result = null; view = null; edits = emptyMap(); removed = emptySet()
            // Si todas las columnas con título se reconocieron solas, se pasa directo a revisar.
            val titled = if (header) got[0].count { it.isNotBlank() } else -1
            step = if (header && map.count { it != null } == titled && (ImportField.NAME in map || ImportField.CODE in map)) 3 else 2
        }
    }
    app.pendingImport?.let { bytes -> LaunchedEffect(bytes) { app.pendingImport = null; load(bytes) } }
    // La revisión se calcula fuera de la pantalla (miles de filas sin trabarse).
    LaunchedEffect(rows, map, header, policy, products, step) {
        val r = rows ?: return@LaunchedEffect
        if (step < 3) return@LaunchedEffect
        // Áreas del negocio: la columna "Área" pone cada producto en su área (si el área existe).
        val on = app.areasOn()
        val areaNames = if (on) app.repo.areas.value.map { it.name }.toSet() else null
        view = withContext(app.platform.io) {
            ProductImport.preview(r, map, header, products, policy, sym, app.settingsNow.taxRate, areaNames) { p -> if (on) app.areaOf(p)?.name.orEmpty() else "" }
        }
    }
    val dataCount = rows?.let { (it.size - if (header) 1 else 0).coerceAtLeast(0) } ?: 0
    val recognized = map.count { it != null && it != ImportField.IGNORE }
    val hasName = ImportField.NAME in map || ImportField.CODE in map

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Importar productos", subtitle = "Excel (.xlsx), CSV o TXT · lo que ya existe se reconoce por el código", onBack = { if (step > 1 && progress == null) step-- else app.back() }) {
            // Exportar lo que ya hay (en el mismo formato: se edita en Excel y se vuelve a subir).
            TextButton(onClick = { app.open(com.vitrinapos.Screen.ExportProducts) }) {
                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Exportar", fontWeight = FontWeight.Bold)
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth > 900.dp
            Column(Modifier.fillMaxSize().widthIn(max = 1280.dp).align(Alignment.TopCenter).padding(horizontal = 16.dp)) {
                StepBar(
                    listOf(
                        "Archivo" to (rows?.let { "$fileLabel · ${dataCount} filas" } ?: "Elige el archivo"),
                        "Columnas" to (if (rows != null) "$recognized de ${map.size} reconocidas" else "Se reconocen solas"),
                        (if (wide) "Revisar y corregir" else "Revisar") to "Se corrige aquí · nada se guarda hasta Terminar",
                    ), step, wide,
                ) { s -> if (s == 1 || rows != null) step = s }
                Spacer(Modifier.height(12.dp))
                when (step) {
                    1 -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(onClick = { files.open(arrayOf(MIMES_SHEET, "text/csv", "text/plain", "text/comma-separated-values", "application/vnd.ms-excel", "*/*"),
                            read = { input -> val b = input.readBytes(); scope.launch { load(b) } }, onDone = { ok -> if (!ok) app.toast("No se abrió el archivo") }) },
                            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.UploadFile, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(28.dp))
                                }
                                Text("Elegir el archivo", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                                Text("Excel (.xlsx), CSV o TXT separado por tabulador. La primera fila puede tener los títulos.", fontSize = 13.sp, color = AppTheme.extra.muted)
                            }
                        }
                        Hint("Columnas que se reconocen: código, nombre o descripción, costo, precio, existencia o cantidad, categoría, mínimo, unidad, unidades por paquete, precio y código del paquete, ITBIS. Los nombres pueden variar (\"Descripción\", \"Cant.\", \"PVP\"…).")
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
                    2 -> Column(Modifier.weight(1f)) {
                        val r = rows ?: return@Column
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                            Checkbox(header, { header = it; map = if (it) ProductImport.guess(r[0]) else map })
                            Text("La primera fila son los títulos", modifier = Modifier.weight(1f))
                        }
                        if (!hasName) Text("Elige qué columna es el nombre o el código.", color = AppTheme.extra.warn, fontSize = 13.sp)
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                            items(map.size) { c ->
                                val samples = r.drop(if (header) 1 else 0).take(3).map { it.getOrNull(c).orEmpty() }.filter { it.isNotBlank() }
                                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(if (header) r[0].getOrNull(c).orEmpty().ifBlank { "Columna ${c + 1}" } else "Columna ${c + 1}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(samples.joinToString(" · ").ifBlank { "(vacía)" }, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        DropdownField("Es", map[c], ImportField.entries.filter { f -> f == ImportField.IGNORE || f == map[c] || f !in map }, { it.label },
                                            { f -> map = map.toMutableList().also { it[c] = f } }, Modifier.width(if (wide) 260.dp else 170.dp), noneLabel = "No importar")
                                    }
                                }
                            }
                        }
                        BottomBar {
                            Text("$recognized columnas se van a usar", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Button(enabled = hasName, onClick = { step = 3 }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp)) { Text("Revisar  →", fontWeight = FontWeight.Bold) }
                        }
                    }
                    else -> Column(Modifier.weight(1f)) {
                        val v = view
                        if (result != null) { ImportDone(result!!, wide) { scope.launch { app.repo.undoImport(result!!.batch); app.toast("Importación deshecha"); result = null; step = 1 } }; return@Column }
                        if (v == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Revisando ${dataCount} filas…", color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp)); return@Column }
                        ImportReviewStep(
                            v, policy, onPolicy = { policy = it }, edits, { f -> edits = f(edits) }, removed, { f -> removed = f(removed) }, wide, progress,
                            onExportErrors = { errs -> exportErrors(app, files, errs, rows!!, header) },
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
                            onCancel = { rows = null; view = null; edits = emptyMap(); removed = emptySet(); step = 1 },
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

@Composable
private fun ImportDone(r: com.vitrinapos.data.Repository.ImportResult, wide: Boolean, onUndo: () -> Unit) {
    val app = LocalAppState.current
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(30.dp))
            }
            Text("Importación lista", fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Text("${r.created} productos nuevos · ${r.updated} actualizados" + if (r.skipped > 0) " · ${r.skipped} sin cambios" else "", color = AppTheme.extra.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = onUndo, shape = RoundedCornerShape(14.dp)) { Text("Deshacer") }
                Button(onClick = { app.back() }, shape = RoundedCornerShape(14.dp)) { Text("Ver el catálogo", fontWeight = FontWeight.Bold) }
            }
            Text("Puedes deshacerla desde Importar durante 24 horas.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

private fun exportTemplate(app: com.vitrinapos.AppState, files: com.vitrinapos.platform.FileExchange) {
    val rows = listOf(ProductImport.exportHeader, listOf("7460170303012", "Menta Halls", "Dulces", "0.60", "3.00", "1200", "100", "und", "SI", "300", "250.00", "", "2 por 5; 4 por 10"))
    files.saveAs("Plantilla de productos.xlsx", MIMES_SHEET, { it.write(Sheets.writeXlsx(listOf("Productos" to rows), numeric = setOf(3, 4, 5, 6, 9, 10), widths = templateWidths)) }) { ok -> if (ok) app.toast("Plantilla guardada") }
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
        val rows = listOf(ProductImport.exportHeader(on)) + list.map {
            ProductImport.exportRow(it, catName[it.categoryId].orEmpty(), prices, stock, packs, app.settingsNow.taxRate, area = if (on) app.areaOf(it)?.name.orEmpty() else null)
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
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).widthIn(max = 820.dp).align(Alignment.CenterHorizontally).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
