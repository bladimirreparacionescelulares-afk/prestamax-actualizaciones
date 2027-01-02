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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.LocalPharmacy
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BakeryDining
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.Liquor
import androidx.compose.material.icons.rounded.LocalCarWash
import androidx.compose.material.icons.rounded.LocalGroceryStore
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.TwoWheeler
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.drawBehind
import kotlinx.coroutines.Dispatchers
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.Money
import com.vitrinapos.data.PriceChange
import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.Repository
import com.vitrinapos.data.TemplateItem
import com.vitrinapos.data.TemplateList
import com.vitrinapos.db.Product
import com.vitrinapos.net.CloudClient
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

// ================= Catálogo listo para tu negocio (plantillas) y Poner precios =================

/** Baja las plantillas del servidor de Vitrina (hace falta internet) y guarda en el equipo la última de cada tipo. */
object TemplateLoader {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun list(app: AppState): TemplateList? = withContext(app.platform.io) {
        runCatching { json.decodeFromString(TemplateList.serializer(), String(CloudClient.http(app.graph.cloudUrl, "GET", "/v1/plantillas", null, null, null, null, 15_000))) }.getOrNull()
    }

    /** La plantilla del servidor; si no hay internet, lanza la excepción (la pantalla dice que hace falta internet). */
    suspend fun get(app: AppState, id: String): ProductTemplate = withContext(app.platform.io) {
        val text = String(CloudClient.http(app.graph.cloudUrl, "GET", "/v1/plantillas/$id", null, null, null, null, 30_000))
        json.decodeFromString(ProductTemplate.serializer(), text).also { app.repo.metaPut("plantilla.$id", text) }
    }

    fun cached(app: AppState, id: String): ProductTemplate? =
        app.repo.metaGet("plantilla.$id")?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(ProductTemplate.serializer(), it) }.getOrNull() }
}

internal fun tplIcon(k: ProductTemplates.Kind): Pair<ImageVector, Color> = when (k.icon) {
    "store" -> Icons.Rounded.LocalGroceryStore
    "tools" -> Icons.Rounded.Handyman
    "pharma" -> Icons.Rounded.LocalPharmacy
    "phone" -> Icons.Rounded.Smartphone
    "wrench" -> Icons.Rounded.Build
    "drink" -> Icons.Rounded.Liquor
    "moto" -> Icons.Rounded.TwoWheeler
    "beauty" -> Icons.Rounded.ContentCut
    "agro" -> Icons.Rounded.Pets
    "book" -> Icons.Rounded.MenuBook
    "shirt" -> Icons.Rounded.Checkroom
    "bread" -> Icons.Rounded.BakeryDining
    "appliance" -> Icons.Rounded.Kitchen
    "gift" -> Icons.Rounded.CardGiftcard
    "car" -> Icons.Rounded.LocalCarWash
    else -> Icons.Rounded.ShoppingCart
} to Color(k.color.toInt())

/** "RD$ 285" (sin centavos si no hay). */
internal fun tplMoney(cents: Long, sym: String) = "$sym ${Money.plain(cents).removeSuffix(".00")}"

/** Las iniciales del producto sin lo que va entre paréntesis ("Arroz (libra)" → AR, no "A("). */
internal fun avatarName(name: String) = name.replace(Regex("\\(.*?\\)"), " ").trim().ifEmpty { name }

internal fun countText(n: Int) = "%,d".format(n)

/** Escoger listas: buscador y una tarjeta por cada lista que no está ya en pantalla ([exclude]). */
@Composable
internal fun KindPicker(title: String, sub: String, exclude: List<String>, available: Set<String>?, cols: Int, modifier: Modifier, action: String, onCancel: (() -> Unit)? = null, onDone: (List<String>) -> Unit) {
    var query by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<String>() }
    val options = ProductTemplates.others(exclude, available, query)
    Column(modifier) {
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        SearchBox(query, { query = it }, "Buscar: licorería, ropa, panadería…", Modifier.fillMaxWidth())
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (options.isEmpty()) Text(if (query.isBlank()) "Ya tienes todas las listas en pantalla." else "No hay una lista con “${query.trim()}”. Usa Escanear y crear para tus productos.", color = AppTheme.extra.muted, fontSize = 13.5.sp, modifier = Modifier.padding(vertical = 8.dp))
            options.chunked(cols).forEach { row ->
                Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { k -> TypeCard(k, k.note, k.id in chosen, false, Modifier.weight(1f).fillMaxHeight()) { if (k.id in chosen) chosen -= k.id else chosen += k.id } }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancelar") }
            Button(onClick = { onDone(chosen.toList()) }, enabled = chosen.isNotEmpty(), shape = RoundedCornerShape(14.dp), modifier = Modifier.height(46.dp)) {
                Text(if (chosen.size > 1) "$action (${chosen.size} listas)" else action, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun TypeCard(k: ProductTemplates.Kind, sub: String, on: Boolean, wide: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (img, tint) = tplIcon(k)
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(2.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line)) {
        Row(Modifier.fillMaxSize().padding(if (wide) 14.dp else 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(if (wide) 50.dp else 40.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
                Icon(img, null, tint = tint, modifier = Modifier.size(if (wide) 28.dp else 22.dp))
            }
            Spacer(Modifier.width(if (wide) 12.dp else 9.dp))
            Column(Modifier.weight(1f)) {
                Text(k.title, fontWeight = FontWeight.Bold, fontSize = if (wide) 15.sp else 13.5.sp, lineHeight = if (wide) 19.sp else 17.sp)
                Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted, lineHeight = 15.sp)
            }
        }
    }
}

@Composable
internal fun LoadingOrError(failed: String?, onRetry: () -> Unit) {
    if (failed == null) {
        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Bajando la lista de productos…", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        return
    }
    Surface(shape = RoundedCornerShape(16.dp), color = AppTheme.extra.warnSoft) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudOff, null, tint = AppTheme.extra.warn)
            Spacer(Modifier.width(10.dp))
            Text(failed, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text("Reintentar", fontWeight = FontWeight.Bold) }
        }
    }
}

// ---------------- Poner precios ----------------

/** Los productos que faltan por poner precio: los de las plantillas cargadas y los que están en 0. */
suspend fun pendingPriceProducts(app: AppState, products: List<Product>): List<Product> {
    val ids = app.repo.templateProductIds()
    return products.filter { it.active == 1L && (it.id in ids || it.price <= 0) }
}

/** Poner precios (cuadro 4): por categoría, con el sugerido al lado; Enter/Siguiente salta al próximo y se guarda solo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetPricesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val products by app.repo.products.collectAsState()
    val categories by app.repo.categories.collectAsState()
    var ids by remember { mutableStateOf<Set<Long>?>(null) }
    // Los que faltaban al abrir: van primero (y no saltan de lugar mientras se escriben).
    var firstMissing by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var suggestions by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val typed = remember { mutableStateMapOf<Long, Long>() }
    val pending = remember { mutableStateMapOf<Long, Long>() }
    val removed = remember { mutableStateMapOf<Long, Boolean>() }
    var filter by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    var showFilter by remember { mutableStateOf(false) }
    val canDelete = app.can(com.vitrinapos.data.Permission.DELETE_RECORDS)

    LaunchedEffect(Unit) {
        // La lista queda fija mientras se ponen precios (los que se van poniendo no desaparecen).
        val start = pendingPriceProducts(app, app.repo.products.value)
        firstMissing = start.filter { !ProductTemplates.hasOwnPrice(it) }.map { it.id }.toSet()
        ids = start.map { it.id }.toSet()
        val logs = withContext(app.platform.io) { app.repo.db.importLogQueries.templates().executeAsList() }
        val kinds = logs.flatMap { ProductTemplates.kindsOfFile(it.fileName) }.distinct()
        val ts = kinds.mapNotNull { k -> TemplateLoader.cached(app, k.id) ?: runCatching { TemplateLoader.get(app, k.id) }.getOrNull() }
        suggestions = ProductTemplates.suggestions(ts)
    }
    // Se guarda solo: los precios escritos van juntos un momento después (un envío por tanda, también sin internet).
    fun flush() {
        if (pending.isEmpty()) return
        val list = pending.map { (id, p) -> PriceChange(id, p) }
        pending.clear()
        app.scope.launch { runCatching { app.repo.setPrices(list) }.onFailure { app.toast(it.message ?: "No se pudieron guardar los precios") } }
    }
    LaunchedEffect(pending.size) { if (pending.isNotEmpty()) { delay(if (pending.size >= 25) 0 else 1_500); flush() } }
    DisposableEffect(Unit) { onDispose { flush() } }

    val set = ids
    val catName = categories.associate { it.id to it.name }
    val list = remember(products, set, removed.size) {
        products.filter { set != null && it.id in set && it.active == 1L && removed[it.id] != true }
    }
    fun has(p: Product) = typed[p.id] != null || ProductTemplates.hasOwnPrice(p)
    val done = list.count(::has)
    val shown = list.filter { p ->
        (query.isBlank() || p.name.contains(query.trim(), true)) && when (filter) { "missing" -> !has(p); "done" -> has(p); else -> true }
    }
    val groups = shown.sortedWith(compareBy<Product>({ it.id !in firstMissing }, { it.name.lowercase() }))
        .groupBy { catName[it.categoryId] ?: "Sin categoría" }.toList()
        .sortedBy { (_, items) -> if (items.any { it.id in firstMissing }) 0 else 1 }
    val order = groups.flatMap { it.second }.map { it.id }
    val focus = remember { HashMap<Long, FocusRequester>() }
    val listState = rememberLazyListState()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()

    fun save(p: Product, cents: Long?) {
        if (cents == null || cents <= 0) return
        if (cents == p.price && ProductTemplates.hasOwnPrice(p)) return
        typed[p.id] = cents; pending[p.id] = cents
    }
    fun next(p: Product) {
        val i = order.indexOf(p.id)
        val nextId = order.getOrNull(i + 1) ?: return
        val group = groups.indexOfFirst { g -> g.second.any { it.id == nextId } }
        scope.launch {
            runCatching { focus[nextId]?.requestFocus() }.onFailure {
                listState.animateScrollToItem(group * 2 + 1)
                delay(60); runCatching { focus[nextId]?.requestFocus() }
            }
        }
    }
    fun prev(p: Product) { order.getOrNull(order.indexOf(p.id) - 1)?.let { id -> runCatching { focus[id]?.requestFocus() } } }
    fun acceptCategory(items: List<Product>) {
        var n = 0
        items.filter { !has(it) }.forEach { p -> ProductTemplates.suggested(p, suggestions)?.let { s -> typed[p.id] = s; pending[p.id] = s; n++ } }
        app.toast(if (n == 0) "No hay sugeridos que aceptar en esta categoría" else "Se aceptaron $n precios sugeridos")
    }
    fun remove(p: Product) {
        removed[p.id] = true; pending.remove(p.id)
        app.scope.launch {
            app.snackbar.currentSnackbarData?.dismiss()
            val r = app.snackbar.showSnackbar("Se quitó ${p.name}", actionLabel = "Deshacer", duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) removed.remove(p.id)
            else runCatching { app.repo.deleteProduct(p.id) }.onFailure { removed.remove(p.id); app.toast(it.message ?: "No se pudo quitar") }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth > 900.dp
    Column(Modifier.fillMaxSize()) {
        val sub: String? = null
        if (wide) ScreenHeader("Poner precios", subtitle = sub, onBack = { app.back() })
        else ScreenHeader("Poner precios", subtitle = sub, onBack = { app.back() }) {
            TextButton(onClick = { showFilter = !showFilter }) { Text(if (showFilter) "Listo" else "Filtrar", fontWeight = FontWeight.Bold) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().widthIn(max = 1100.dp).align(Alignment.TopCenter).padding(horizontal = 16.dp)) {
                if (set == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
                val chips: @Composable (Modifier) -> Unit = { m ->
                    Row(m.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("all" to "Todos · ${list.size}", "missing" to "Faltan · ${list.size - done}", "done" to "Con tu precio · $done").forEach { (k, l) ->
                            com.vitrinapos.ui.components.FlatFilterChip(filter == k, { filter = k }, { Text(l) })
                        }
                    }
                }
                if (wide) {
                    // En la computadora: el avance a la izquierda; buscar y filtrar a la derecha, siempre a mano.
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ProgressCard(done, list.size, true, canDelete, Modifier.weight(1f))
                        Column(Modifier.width(480.dp)) {
                            SearchBox(query, { query = it }, "Buscar producto", Modifier.fillMaxWidth())
                            chips(Modifier.padding(top = 8.dp))
                        }
                    }
                } else {
                    ProgressCard(done, list.size, false, canDelete)
                    if (showFilter) SearchBox(query, { query = it }, "Buscar producto", Modifier.fillMaxWidth().padding(top = 10.dp))
                    if (showFilter) chips(Modifier.padding(top = 8.dp))
                }
                if (list.isEmpty()) {
                    com.vitrinapos.ui.components.EmptyState(Icons.Rounded.Check, "No hay productos por poner precio", "Aquí salen los productos que cargaste de una plantilla y los que tienen el precio en 0.")
                    return@Column
                }
                TouchLazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
                    groups.forEach { (cat, items) ->
                        item(key = "h:$cat") {
                            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(cat.uppercase(), fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                                if (wide) TextButton(onClick = { acceptCategory(items) }) { Text("Aceptar los sugeridos de esta categoría", fontWeight = FontWeight.Bold) }
                            }
                        }
                        item(key = "c:$cat") {
                            Column {
                                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                                    Column(Modifier.padding(horizontal = if (wide) 0.dp else 12.dp, vertical = 4.dp)) {
                                        if (wide) GridHeader()
                                        items.forEachIndexed { i, p ->
                                            key(p.id) {
                                                val fr = focus.getOrPut(p.id) { FocusRequester() }
                                                val row: @Composable () -> Unit = {
                                                    PriceRow(p, ProductTemplates.suggested(p, suggestions), typed[p.id], has(p), sym, wide, i > 0, fr,
                                                        onSave = { save(p, it) }, onNext = { next(p) }, onPrev = { prev(p) }, onRemove = if (canDelete) ({ remove(p) }) else null)
                                                }
                                                if (!wide && canDelete) SwipeRow(onRemove = { remove(p) }) { row() } else row()
                                            }
                                        }
                                    }
                                }
                                if (!wide && items.any { !has(it) && ProductTemplates.suggested(it, suggestions) != null }) OutlinedButton(onClick = { acceptCategory(items) }, shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 46.dp)) { Text("Aceptar los sugeridos de esta categoría", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
                            }
                        }
                    }
                    item(key = "tip") {
                        Text(if (wide) "Muévete con las flechas o Enter, como en Excel · se guarda solo" else "Escribe el precio y pulsa Siguiente en el teclado: salta al próximo.",
                            fontSize = 12.5.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 14.dp))
                    }
                }
            }
        }
    }
}
}

@Composable
private fun ProgressCard(done: Int, total: Int, wide: Boolean, canDelete: Boolean, modifier: Modifier = Modifier) {
    val pct = if (total == 0) 0 else (done * 100 / total)
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${countText(done)} de ${countText(total)} con tu precio", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text("$pct %", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(AppTheme.extra.line)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(if (total == 0) 0f else done.toFloat() / total).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.primary))
            }
            if (canDelete) Text(if (wide) "Los que no vendes, quítalos con el zafacón de su fila." else "Los que no vendes, desliza a la izquierda para quitarlos.",
                fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun GridHeader() {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun h(t: String, m: Modifier, end: Boolean = false) = Text(t, m, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (end) TextAlign.End else TextAlign.Start)
        Spacer(Modifier.width(44.dp)); h("Producto", Modifier.weight(1f)); h("Unidad", Modifier.width(70.dp)); h("Sugerido", Modifier.width(110.dp), true)
        Spacer(Modifier.width(16.dp)); h("Tu precio", Modifier.width(130.dp)); Spacer(Modifier.width(48.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(onRemove: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v -> if (v == SwipeToDismissBoxValue.EndToStart) { onRemove(); true } else false })
    SwipeToDismissBox(state, enableDismissFromStartToEnd = false, backgroundContent = {
        Row(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.dangerSoft).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            Text("Quitar", color = AppTheme.extra.danger, fontWeight = FontWeight.Bold); Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.DeleteOutline, null, tint = AppTheme.extra.danger)
        }
    }) { Box(Modifier.background(MaterialTheme.colorScheme.surface)) { content() } }
}

/** Una fila: el producto, su sugerido y la casilla del precio (Enter/Siguiente guarda y salta; flechas arriba y abajo en la computadora). */
@Composable
private fun PriceRow(
    p: Product, suggested: Long?, typed: Long?, has: Boolean, sym: String, wide: Boolean, divider: Boolean, fr: FocusRequester,
    onSave: (Long?) -> Unit, onNext: () -> Unit, onPrev: () -> Unit, onRemove: (() -> Unit)?,
) {
    var text by remember(p.id) { mutableStateOf((typed ?: p.price.takeIf { has && it > 0 })?.let { Money.toInput(it) } ?: "") }
    var focused by remember { mutableStateOf(false) }
    val placeholder = suggested?.let { Money.toInput(it) }.orEmpty()
    fun commit() { onSave(Money.parse(text)) }
    val field: @Composable (Modifier) -> Unit = { m ->
        Box(m.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
            .border(if (focused) 2.dp else 1.5.dp, if (focused) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = if (wide) 7.dp else 9.dp)) {
            if (text.isEmpty()) Text(placeholder, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted.copy(alpha = 0.75f))
            BasicTextField(text, { v -> text = v.filter { it.isDigit() || it == '.' || it == ',' }.take(10) }, singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { commit(); onNext() }, onDone = { commit(); onNext() }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr)
                    .onFocusChanged { f -> if (focused && !f.isFocused) commit(); focused = f.isFocused }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.Enter, Key.NumPadEnter, Key.DirectionDown -> { commit(); onNext(); true }
                            Key.DirectionUp -> { commit(); onPrev(); true }
                            else -> false
                        }
                    })
        }
    }
    Column {
        if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = if (wide) 14.dp else 0.dp).height(1.dp).background(AppTheme.extra.line))
        Row(Modifier.fillMaxWidth().background(if (wide && focused) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent)
            .padding(horizontal = if (wide) 14.dp else 0.dp, vertical = if (wide) 4.dp else 9.dp), verticalAlignment = Alignment.CenterVertically) {
            ProductImage(p.imagePath, avatarName(p.name), Modifier.size(if (wide) 34.dp else 40.dp), RoundedCornerShape(10.dp), textSize = 13)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(p.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp)
                if (!wide) Text(suggested?.let { "sugerido ${tplMoney(it, sym)}" } ?: "sin sugerido", fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
            }
            if (wide) {
                Text(com.vitrinapos.data.Scale.unitName(p.unit), fontSize = 13.5.sp, modifier = Modifier.width(70.dp))
                Text(suggested?.let { tplMoney(it, sym) } ?: "—", fontSize = 13.5.sp, color = AppTheme.extra.muted, textAlign = TextAlign.End, modifier = Modifier.width(110.dp))
                Spacer(Modifier.width(16.dp))
                field(Modifier.width(130.dp))
                if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.width(48.dp)) { Icon(Icons.Rounded.DeleteOutline, "Quitar (no lo vendo)", tint = AppTheme.extra.muted) }
                else Spacer(Modifier.width(48.dp))
            } else field(Modifier.width(100.dp))
        }
    }
}
