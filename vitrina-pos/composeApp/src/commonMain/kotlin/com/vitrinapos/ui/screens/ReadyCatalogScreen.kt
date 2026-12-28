package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BakeryDining
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.ChildFriendly
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Egg
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.FormatPaint
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Liquor
import androidx.compose.material.icons.rounded.LocalDrink
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Plumbing
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RiceBowl
import androidx.compose.material.icons.rounded.SetMeal
import androidx.compose.material.icons.rounded.ShoppingBasket
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Soap
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.featureCtx
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductPhoto
import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.ReadyCatalog
import com.vitrinapos.data.TemplateList
import com.vitrinapos.data.fmtQty
import com.vitrinapos.db.Product
import com.vitrinapos.net.CloudClient
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.components.ImageCache
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.typingField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll

// ================= Catálogo listo (2.ª versión): marcar, completar y pasar =================

/** Las fotos de las listas: se bajan del servidor de Vitrina y se guardan en el equipo (no se vuelven a bajar). */
object ReadyPhotos {
    private val gate = Semaphore(4)
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun dir(app: AppState) = File(app.platform.dataDir, "cache/plantillas-fotos")

    /** El archivo de la foto en el equipo (la baja si hace falta); null si no hay o no se pudo. */
    suspend fun file(app: AppState, photo: String): File? {
        if (photo.isBlank() || !ReadyCatalog.validPhoto(photo) || photo in failed) return null
        val f = File(dir(app), photo)
        if (f.isFile && f.length() > 0) return f
        return gate.withPermit {
            withContext(app.platform.io) {
                if (f.isFile && f.length() > 0) return@withContext f
                runCatching {
                    val bytes = CloudClient.http(app.graph.cloudUrl, "GET", ReadyCatalog.photoPath(photo), null, null, null, null, 15_000)
                    f.parentFile?.mkdirs()
                    val tmp = File(f.parentFile, f.name + ".part")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
                    f
                }.getOrElse { failed += photo; null }
            }
        }
    }

    /** La miniatura (en memoria con [ImageCache]). */
    suspend fun thumb(app: AppState, photo: String, side: Int = 96): ImageBitmap? {
        val key = "tpl:$photo:$side"
        ImageCache.get(key)?.let { return it }
        val f = file(app, photo) ?: return null
        return withContext(app.platform.io) { app.platform.decodeImage(f, side) }?.also { ImageCache.put(key, it) } ?: run { failed += photo; null }
    }

    /**
     * Después de pasar: a cada producto que no tiene foto le pone la de la lista, en segundo plano (pasar mil productos
     * no espera por las fotos). Se guardan como las de "Elegir foto del producto"; una foto que falla se salta.
     */
    fun attach(app: AppState, lines: List<ProductTemplates.Line>) {
        val withPhoto = lines.filter { it.item.photo.isNotBlank() && ReadyCatalog.validPhoto(it.item.photo) }
        if (withPhoto.isEmpty()) return
        app.scope.launch {
            runCatching {
                // Con la nube, los productos nuevos llegan al equipo un momento después: se espera un poco por ellos.
                var owned = ReadyCatalog.owned(withPhoto, app.repo.products.value)
                var tries = 0
                while (owned.size < withPhoto.size && tries++ < 20) { delay(500); owned = ReadyCatalog.owned(withPhoto, app.repo.products.value) }
                val out = java.util.Collections.synchronizedList(ArrayList<ProductPhoto>())
                val jobs = withPhoto.mapNotNull { l ->
                    val p = owned[ReadyCatalog.key(l)]?.takeIf { it.imagePath.isNullOrBlank() } ?: return@mapNotNull null
                    launch {
                        runCatching {
                            val f = file(app, l.item.photo) ?: return@runCatching
                            app.repo.importImage(f)?.let { out += ProductPhoto(p.id, it) }
                        }
                    }
                }
                jobs.forEach { it.join() }
                if (out.isNotEmpty()) app.repo.setProductPhotos(out.toList())
            }
        }
    }
}

/** El icono de una categoría (cuando el producto no tiene foto). */
internal fun categoryIcon(category: String): ImageVector = when (ReadyCatalog.iconKey(category)) {
    "service" -> Icons.Rounded.Build
    "liquor" -> Icons.Rounded.Liquor
    "dairy" -> Icons.Rounded.Egg
    "drink" -> Icons.Rounded.LocalDrink
    "coffee" -> Icons.Rounded.Coffee
    "sweets" -> Icons.Rounded.Cookie
    "phone" -> Icons.Rounded.Smartphone
    "clothes" -> Icons.Rounded.Checkroom
    "bread" -> Icons.Rounded.BakeryDining
    "meat" -> Icons.Rounded.SetMeal
    "produce" -> Icons.Rounded.Eco
    "frozen" -> Icons.Rounded.AcUnit
    "grocery" -> Icons.Rounded.RiceBowl
    "oil" -> Icons.Rounded.WaterDrop
    "cleaning" -> Icons.Rounded.CleaningServices
    "baby" -> Icons.Rounded.ChildFriendly
    "pets" -> Icons.Rounded.Pets
    "pharmacy" -> Icons.Rounded.Medication
    "personal" -> Icons.Rounded.Soap
    "beauty" -> Icons.Rounded.Face
    "paint" -> Icons.Rounded.FormatPaint
    "electric" -> Icons.Rounded.Lightbulb
    "plumbing" -> Icons.Rounded.Plumbing
    "tools" -> Icons.Rounded.Handyman
    "cable" -> Icons.Rounded.Cable
    "school" -> Icons.Rounded.MenuBook
    "gift" -> Icons.Rounded.CardGiftcard
    "vehicle" -> Icons.Rounded.DirectionsCar
    "appliance" -> Icons.Rounded.Kitchen
    "recharge" -> Icons.Rounded.PhoneAndroid
    "home" -> Icons.Rounded.Home
    else -> Icons.Rounded.ShoppingBasket
}

/** La foto del producto de la lista, o un cuadro suave con el icono de su categoría. */
@Composable
private fun TplPhoto(photo: String, category: String, size: Dp, faded: Boolean = false) {
    val app = LocalAppState.current
    val bmp by produceState(ImageCache.get("tpl:$photo:96"), photo) { if (photo.isNotBlank() && value == null) value = ReadyPhotos.thumb(app, photo) }
    val tint = com.vitrinapos.ui.components.colorFor(category.substringBefore(" · "))
    Box(Modifier.size(size).clip(RoundedCornerShape(9.dp)).background(if (AppTheme.extra.isDark) Color(0xFF262A29) else Color(0xFFEEF3F1)).alpha(if (faded) 0.45f else 1f),
        contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(categoryIcon(category), null, tint = tint.copy(alpha = 0.85f), modifier = Modifier.size(size * 0.52f))
    }
}

/** "Colmado y minimarket" → "Colmado" (para el título). */
private fun shortTitle(k: ProductTemplates.Kind) = k.title.substringBefore(" y ").substringBefore(" / ")

/** Lo que se ve en la tabla: el título de una categoría o una fila. */
private sealed interface Entry {
    data class Head(val section: String, val keys: List<String>) : Entry
    data class Item(val line: ProductTemplates.Line, val key: String) : Entry
}

private enum class Tab { PENDING, HAVE, ALL, MARKED }

/** Las casillas de una fila, en el orden en que se recorren con Tab. */
private const val F_CODE = 0
private const val F_COST = 1
private const val F_PRICE = 2
private const val F_STOCK = 3

/**
 * Catálogo listo para tu negocio: la lista de su tipo de negocio (y de sus módulos, más las que sume con "¿Vendes algo
 * más?"). Marca los que vende, les pone código, costo, precio y existencia ahí mismo y los pasa al catálogo listos para
 * vender. Lo que ya tiene sale bloqueado ("Ya lo tienes"). Lo marcado y lo escrito se guardan en el equipo hasta pasarlo.
 * [preset] = una lista más, ya elegida (la de "Abrir en Vitrina" de la página web).
 */
@OptIn(FlowPreview::class)
@Composable
fun LoadTemplateScreen(preset: String? = null) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val sym = app.settings.currencySymbol
    val settings = app.settingsNow
    val products by app.repo.products.collectAsState()
    val costEdit = app.can(Permission.COST_EDIT)
    val costSee = costEdit || app.can(Permission.REPORTS)
    val picks = remember { ProductTemplates.forSettings(settings, app.featureCtx(settings)) }
    val extra = remember { mutableStateListOf<String>().apply { preset?.takeIf { p -> ProductTemplates.kind(p) != null && picks.none { it.id == p } }?.let(::add) } }
    var summaries by remember { mutableStateOf<TemplateList?>(null) }
    var listTried by remember { mutableStateOf(false) }
    val templates = remember { mutableStateMapOf<String, ProductTemplate>() }
    val missing = remember { mutableStateMapOf<String, Boolean>() }
    val failed = remember { mutableStateMapOf<String, String>() }
    val listOff = remember { mutableStateMapOf<String, Boolean>() }
    var attempt by remember { mutableStateOf(0) }
    var picker by remember { mutableStateOf(false) }

    LaunchedEffect(attempt) { if (summaries == null) { summaries = TemplateLoader.list(app); listTried = true } }
    val available = summaries?.templates?.map { it.id }?.toSet()
    val shown = ProductTemplates.onlyAvailable((picks.map { it.id } + extra).distinct(), available) { it }.filter { missing[it] != true }
    val active = shown.filter { listOff[it] != true }
    LaunchedEffect(active, attempt) {
        for (id in active) {
            if (templates[id] != null) continue
            failed.remove(id)
            runCatching { TemplateLoader.get(app, id) }
                .onSuccess { templates[id] = it }
                .onFailure { e ->
                    if (e is com.vitrinapos.net.HttpStatusException && e.code == 404) missing[id] = true
                    else failed[id] = if (e is com.vitrinapos.net.HttpStatusException) (e.message ?: "No se pudo bajar la lista") else "Para bajar la lista de productos hace falta internet. Conéctate y toca Reintentar."
                }
        }
    }
    val ready = active.mapNotNull { templates[it] }
    val loading = ready.size < active.size
    val kindsOn = ready.mapNotNull { ProductTemplates.kind(it.id) }

    // Juntar las listas y ver cuáles ya tiene va aparte: con 3,000 productos o más la pantalla no se traba.
    var lines by remember { mutableStateOf<List<ProductTemplates.Line>>(emptyList()) }
    LaunchedEffect(ready.map { it.id }) { val ts = ready; lines = withContext(Dispatchers.Default) { ProductTemplates.merge(ts) } }
    var owned by remember { mutableStateOf<Map<String, Product>>(emptyMap()) }
    var codeIndex by remember { mutableStateOf<Map<String, Product>>(emptyMap()) }
    LaunchedEffect(lines, products) {
        val l = lines; val ps = products
        val (o, c) = withContext(Dispatchers.Default) { ReadyCatalog.owned(l, ps) to ReadyCatalog.codeIndex(ps) }
        owned = o; codeIndex = c
    }

    // El borrador: lo marcado, lo escrito y cómo se ponen los precios (en el equipo, por negocio; no se sincroniza).
    val marked = remember { mutableStateMapOf<String, Boolean>() }
    val edits = remember { mutableStateMapOf<String, ReadyCatalog.Edit>() }
    var mode by remember { mutableStateOf(ReadyCatalog.PriceMode.SUGGESTED) }
    var pct by remember { mutableStateOf(ReadyCatalog.DEFAULT_PCT) }
    var draftLoaded by remember { mutableStateOf(false) }
    val draftKey = remember { ReadyCatalog.draftKey(app.repo.metaGet("cloud.business").orEmpty()) }
    LaunchedEffect(Unit) {
        val d = withContext(app.platform.io) { ReadyCatalog.decode(app.repo.metaGet(draftKey)) }
        d.marked.forEach { marked[it] = true }
        edits.putAll(d.edits)
        mode = d.priceMode(); pct = d.pct
        draftLoaded = true
    }
    LaunchedEffect(draftLoaded) {
        if (!draftLoaded) return@LaunchedEffect
        snapshotFlow { ReadyCatalog.Draft(marked.keys.sorted(), edits.filterValues { !it.isEmpty() }, mode.name, pct) }
            .drop(1).debounce(400)
            .collect { d -> withContext(app.platform.io) { app.repo.metaPut(draftKey, ReadyCatalog.encode(d)) } }
    }

    var tab by remember { mutableStateOf(Tab.PENDING) }
    var category by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var passing by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var scanAsk by remember { mutableStateOf<Pair<String, ProductTemplates.Line>?>(null) }
    var menu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val cats = remember(lines) { ProductTemplates.sections(lines) }
    val haveCount = owned.size
    val pendingCount = lines.size - haveCount
    val markedCount by remember { derivedStateOf { marked.keys.count { it !in owned } } }
    // Lo que se ve: por pestaña, categoría y búsqueda (en "Marcados" cambia con cada marca).
    val markedKeysForTab = if (tab == Tab.MARKED) marked.keys.toSet() else emptySet()
    val visible = remember(lines, owned, tab, category, query, markedKeysForTab) {
        val found = ReadyCatalog.searchKeys(lines, query, edits)
        lines.filter { l ->
            val k = ReadyCatalog.key(l)
            val have = k in owned
            when (tab) { Tab.PENDING -> !have; Tab.HAVE -> have; Tab.ALL -> true; Tab.MARKED -> !have && k in markedKeysForTab } &&
                (category == null || l.section == category) && (found == null || k in found)
        }
    }
    val entries = remember(visible) {
        val out = ArrayList<Entry>(visible.size + 40)
        visible.groupBy { it.section }.forEach { (sec, ls) ->
            out += Entry.Head(sec, ls.map { ReadyCatalog.key(it) })
            ls.forEach { out += Entry.Item(it, ReadyCatalog.key(it)) }
        }
        out
    }
    val indexOf = remember(entries) { HashMap<String, Int>().apply { entries.forEachIndexed { i, e -> if (e is Entry.Item) put(e.key, i) } } }
    val editable = remember(visible, owned) { visible.map { ReadyCatalog.key(it) }.filter { it !in owned } }
    val markedLines by remember { derivedStateOf { lines.filter { marked[ReadyCatalog.key(it)] == true && ReadyCatalog.key(it) !in owned } } }
    val check by remember { derivedStateOf { ReadyCatalog.check(markedLines, edits, mode, pct, codeIndex, costEdit) } }

    // Ir a una casilla (también si la fila no está a la vista: se baja hasta ella y se pone el cursor).
    var focusTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    fun fields(l: ProductTemplates.Line) = buildList { add(F_CODE); if (costEdit) add(F_COST); add(F_PRICE); if (l.item.unit != "servicio") add(F_STOCK) }
    val lineByKey = remember(lines) { lines.associateBy { ReadyCatalog.key(it) } }
    fun focus(key: String, field: Int) {
        val l = lineByKey[key] ?: return
        val fs = fields(l)
        val f = if (field in fs) field else fs.lastOrNull { it <= field } ?: fs.first()
        indexOf[key]?.let { i ->
            val info = listState.layoutInfo
            val seen = info.visibleItemsInfo.any { it.index == i && it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }
            if (!seen) scope.launch { listState.scrollToItem((i - 2).coerceAtLeast(0)) }
        }
        focusTarget = key to f
    }
    fun moveDown(key: String, field: Int, up: Boolean = false) {
        val i = editable.indexOf(key)
        val next = editable.getOrNull(if (up) i - 1 else i + 1) ?: return
        focus(next, field)
    }
    fun moveRight(key: String, field: Int, back: Boolean = false) {
        val l = lineByKey[key] ?: return
        val fs = fields(l)
        val j = fs.indexOf(field)
        if (!back && j < fs.lastIndex) return focus(key, fs[j + 1])
        if (back && j > 0) return focus(key, fs[j - 1])
        val i = editable.indexOf(key)
        val other = editable.getOrNull(if (back) i - 1 else i + 1) ?: return
        focus(other, if (back) fields(lineByKey[other]!!).last() else F_CODE)
    }
    fun setEdit(key: String, e: ReadyCatalog.Edit) {
        edits[key] = e
        if (!e.isEmpty()) marked[key] = true
    }
    fun toggle(keys: List<String>, on: Boolean) { keys.filter { it !in owned }.forEach { if (on) marked[it] = true else marked.remove(it) } }

    // Escanear en el buscador (o con el lector sin ninguna casilla con el cursor).
    fun scanned(raw: String) {
        val code = raw.trim()
        if (code.length < 6 || !code.all { it.isLetterOrDigit() }) return
        val inList = lines.firstOrNull { it.item.code.equals(code, true) || edits[ReadyCatalog.key(it)]?.code.equals(code, true) }
        if (inList != null) {
            val k = ReadyCatalog.key(inList)
            query = code
            if (k in owned) { tab = Tab.ALL; app.toast("Ya lo tienes: ${inList.item.name}") }
            else { tab = Tab.PENDING; marked[k] = true; focus(k, F_PRICE) }
            return
        }
        codeIndex[code.lowercase()]?.let { p -> query = ""; app.toast("Ya tienes ese código: ${p.name}"); return }
        val target = lines.firstOrNull { l -> val k = ReadyCatalog.key(l); marked[k] == true && k !in owned && ReadyCatalog.code(l.item, edits[k]).isEmpty() }
        if (target == null) { app.toast("El código $code no está en la lista. Marca el producto y escanéalo en su casilla Código."); return }
        scanAsk = code to target
    }
    // En el celular: escanear con la cámara (lo mismo que escribir el código en el buscador).
    val camera = com.vitrinapos.platform.rememberBarcodeScanner { scanned(it) }
    DisposableEffect(lines, owned) {
        val stop = ScanWedge.listen { c -> if (TypingFocus.active) false else { scanned(c); true } }
        onDispose { stop() }
    }

    fun pass() {
        val ms = markedLines
        if (!check.canPass || passing != null || ms.isEmpty()) return
        val items = ReadyCatalog.toImportItems(ms, edits, mode, pct, costEdit)
        val keys = ms.map { ReadyCatalog.key(it) }
        val kept = keys.associateWith { edits[it] }
        passing = 0 to items.size
        scope.launch {
            runCatching { app.repo.importProducts(ReadyCatalog.fileName(kindsOn), ImportPolicy.TEMPLATE, items) { d -> passing = d to items.size } }
                .onSuccess { r ->
                    keys.forEach { marked.remove(it); edits.remove(it) }
                    val n = r.created
                    val msg = (if (n == 1) "1 producto ya está en tu catálogo, listo para vender" else "${countText(n)} productos ya están en tu catálogo, listos para vender") +
                        (if (r.skipped > 0) " (${countText(r.skipped)} ya estaban)" else "")
                    app.toastAction(msg, "Deshacer") {
                        runCatching { app.repo.undoImport(r.batch) }
                            .onSuccess { keys.forEach { k -> marked[k] = true; kept[k]?.let { e -> edits[k] = e } }; app.toast("Se quitaron los productos que pasaste") }
                            .onFailure { app.toast(it.message ?: "No se pudo deshacer") }
                    }
                    ReadyPhotos.attach(app, ms)
                }
                .onFailure { app.toast(it.message ?: "No se pudieron pasar los productos") }
            passing = null
        }
    }
    fun clearDraft() {
        val m = marked.keys.toList(); val e = edits.toMap()
        if (m.isEmpty() && e.isEmpty()) { app.toast("No hay nada marcado"); return }
        marked.clear(); edits.clear()
        app.toastAction("Se limpió lo marcado y lo escrito", "Deshacer") { m.forEach { marked[it] = true }; edits.putAll(e) }
    }
    val markAllKeys = editable
    fun unmarkNoPrice() {
        markedLines.filter { ReadyCatalog.price(it.item, edits[ReadyCatalog.key(it)], mode, pct, costEdit).cents == null }.forEach { marked.remove(ReadyCatalog.key(it)) }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 900.dp
        val title = if (kindsOn.isEmpty()) "Catálogo listo" else "Catálogo listo · " + kindsOn.joinToString(" + ") { shortTitle(it) }
        Column(Modifier.fillMaxSize()) {
            val sub = if (lines.isEmpty()) null
                else "${countText(lines.size)} productos en la lista · ya tienes ${countText(haveCount)} en tu catálogo"
            val menuButton: @Composable () -> Unit = {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Más opciones") }
                    DropdownMenu(menu, { menu = false }) {
                        if (!wide) {
                            Text("Precio de los que no escribas", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                            listOfNotNull(ReadyCatalog.PriceMode.SUGGESTED to "Sugerido", if (costEdit) ReadyCatalog.PriceMode.COST_PLUS to "Desde mi costo + $pct %" else null, ReadyCatalog.PriceMode.MANUAL to "Lo pongo yo").forEach { (m, t) ->
                                DropdownMenuItem({ Text(t, fontWeight = if (mode == m) FontWeight.Bold else null) }, { mode = m; menu = false },
                                    leadingIcon = { if (mode == m) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) else Spacer(Modifier.size(24.dp)) })
                            }
                            HorizontalDivider()
                        }
                        DropdownMenuItem({ Text("Limpiar lo marcado") }, { menu = false; clearDraft() })
                    }
                }
            }
            if (wide) ScreenHeader(title, subtitle = sub, onBack = { if (passing == null) app.back() }) {
                ListChips(shown, kindsOn.map { it.id }.toSet(), listOff, picks, true) { picker = true }
                menuButton()
            } else ScreenHeader("Catálogo listo", subtitle = kindsOn.joinToString(" + ") { shortTitle(it) }.ifEmpty { null }?.let { "$it · ya tienes ${countText(haveCount)}" },
                onBack = { if (passing == null) app.back() }) { menuButton() }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Sin listas para su tipo de negocio (Otro, o todavía no hay): primero "¿Qué vendes?".
                if (shown.isEmpty()) {
                    when {
                        !listTried -> Column(Modifier.padding(16.dp)) { LoadingOrError(null) {} }
                        summaries == null -> Column(Modifier.padding(16.dp)) { LoadingOrError("Para ver las listas hace falta internet. Conéctate y toca Reintentar.") { attempt++ } }
                        else -> Column(Modifier.fillMaxSize().widthIn(max = 1100.dp).align(Alignment.TopCenter).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                            Text("Los productos que se venden ${ProductTemplates.wherePhrase(settings.businessType)}: marcas los que vendes, les pones tu precio y los pasas a tu catálogo.",
                                fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 12.dp))
                            KindPicker("¿Qué vendes?", "Escoge la lista de lo que vendes. Puedes escoger más de una.", emptyList(), available, if (wide) 3 else 2, Modifier.weight(1f), "Ver los productos") { ids -> extra.addAll(ids) }
                        }
                    }
                    return@Box
                }
                Column(Modifier.fillMaxSize().padding(horizontal = if (wide) 20.dp else 14.dp)) {
                    // Buscar y las pestañas.
                    if (wide) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SearchBox(query, { query = it }, "Buscar en la lista o escanear", Modifier.width(320.dp).testTag("buscar-lista"), onSubmit = { scanned(query) })
                            Pill("Por pasar · ${countText(pendingCount)}", tab == Tab.PENDING) { tab = Tab.PENDING }
                            Pill("Ya los tengo · ${countText(haveCount)}", tab == Tab.HAVE) { tab = Tab.HAVE }
                            Pill("Todos · ${countText(lines.size)}", tab == Tab.ALL) { tab = Tab.ALL }
                            Spacer(Modifier.weight(1f))
                            Pill("Marcados · ${countText(markedCount)}", tab == Tab.MARKED, soft = true) { tab = if (tab == Tab.MARKED) Tab.PENDING else Tab.MARKED }
                        }
                        CategoryPills(cats, category, Modifier.padding(top = 10.dp)) { category = it }
                        PriceTools(mode, pct, costEdit, Modifier.padding(top = 10.dp), onMode = { mode = it }, onPct = { pct = it })
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SearchBox(query, { query = it }, "Buscar o escanear", Modifier.weight(1f).testTag("buscar-lista"), onSubmit = { scanned(query) })
                            if (camera != null) IconButton(onClick = camera, modifier = Modifier.padding(start = 4.dp)) {
                                Icon(Icons.Rounded.QrCodeScanner, "Escanear con la cámara", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Row(Modifier.padding(top = 8.dp).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pill("Por pasar", tab == Tab.PENDING) { tab = Tab.PENDING }
                            Pill("Ya los tengo", tab == Tab.HAVE) { tab = Tab.HAVE }
                            Pill("Todos", tab == Tab.ALL) { tab = Tab.ALL }
                            if (markedCount > 0) Pill("Marcados · ${countText(markedCount)}", tab == Tab.MARKED, soft = true) { tab = if (tab == Tab.MARKED) Tab.PENDING else Tab.MARKED }
                            ListChips(shown, kindsOn.map { it.id }.toSet(), listOff, picks, false) { picker = true }
                        }
                    }
                    if (active.isEmpty()) { Text("Toca una lista de arriba para ver sus productos.", color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp)); return@Column }
                    if (loading || !draftLoaded) { LoadingOrError(active.firstNotNullOfOrNull { failed[it] }) { attempt++ }; return@Column }

                    val rowFor: @Composable (Entry.Item) -> Unit = { e ->
                        val k = e.key
                        val l = e.line
                        val have = owned[k]
                        val ed = edits[k] ?: ReadyCatalog.Edit()
                        val on = marked[k] == true && have == null
                        val price = ReadyCatalog.price(l.item, ed, mode, pct, costEdit)
                        val target = focusTarget?.takeIf { it.first == k }?.second
                        val row = RowModel(l, k, have, ed, on, price, if (costEdit) ReadyCatalog.cost(ed) else null, target)
                        val actions = RowActions(
                            onToggle = { if (have == null) { if (on) marked.remove(k) else marked[k] = true } },
                            onEdit = { setEdit(k, it) },
                            onDown = { f, up -> moveDown(k, f, up) },
                            onRight = { f, back -> moveRight(k, f, back) },
                            onFocused = { focusTarget = null },
                        )
                        if (wide) TableRow(row, actions, costEdit, costSee, sym) else PhoneCard(row, actions, costEdit, sym)
                    }
                    if (wide) {
                        Surface(Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                            Column {
                                val shownEditable = editable
                                val allOn = shownEditable.isNotEmpty() && shownEditable.all { marked[it] == true }
                                TableHeader(allOn, shownEditable.isNotEmpty(), costEdit || costSee) { toggle(shownEditable, !allOn) }
                                RowsList(entries, listState, owned, marked, query, wide = true, onGroup = { keys, on -> toggle(keys, on) }, row = rowFor)
                            }
                        }
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
                            RowsList(entries, listState, owned, marked, query, wide = false, onGroup = { keys, on -> toggle(keys, on) }, row = rowFor)
                        }
                    }
                }
            }
            if (shown.isNotEmpty() && !loading && active.isNotEmpty()) BottomBar(check, wide, markAllKeys.size, passing,
                onMarkAll = { toggle(markAllKeys, true) }, onUnmark = { marked.clear() }, onUnmarkNoPrice = ::unmarkNoPrice, onPass = ::pass)
        }
    }
    // "¿Vendes algo más?": las demás listas, con buscador; se pueden sumar una o varias.
    if (picker) androidx.compose.ui.window.Dialog(onDismissRequest = { picker = false }) {
        Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(max = 640.dp), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(18.dp)) {
                KindPicker("¿Vendes algo más?", "Suma otra lista a la de tu negocio. Puedes escoger varias.", shown, available, 2, Modifier, "Agregar", onCancel = { picker = false }) { ids ->
                    ids.forEach { id -> if (id !in extra) extra += id; listOff.remove(id) }
                    picker = false
                }
            }
        }
    }
    // El código escaneado no está en la lista: ¿es del primer marcado que no tiene código?
    scanAsk?.let { (code, l) ->
        com.vitrinapos.ui.components.AppAlertDialog(onDismissRequest = { scanAsk = null },
            title = { Text("Ese código no está en la lista") },
            text = { Text("¿El código $code es de ${l.item.name}? Es el primero que marcaste sin código.") },
            confirmButton = {
                Button(onClick = {
                    val k = ReadyCatalog.key(l)
                    setEdit(k, (edits[k] ?: ReadyCatalog.Edit()).copy(code = code))
                    scanAsk = null; query = ""; tab = Tab.PENDING
                    focus(k, F_COST)
                }) { Text("Sí, ponérselo") }
            },
            dismissButton = { TextButton(onClick = { scanAsk = null; query = "" }) { Text("No") } })
    }
}

/** Las listas en pantalla, como chips: tocar una la quita o la vuelve a poner; "+ Otra lista" abre "¿Vendes algo más?". */
@Composable
private fun ListChips(shown: List<String>, on: Set<String>, listOff: MutableMap<String, Boolean>, picks: List<ProductTemplates.Pick>, wide: Boolean, onMore: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        shown.forEach { id ->
            val k = ProductTemplates.kind(id) ?: return@forEach
            val (img, tint) = tplIcon(k)
            val isOn = listOff[id] != true
            Row(Modifier.clip(RoundedCornerShape(99.dp)).background(if (isOn) tint.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface)
                .border(1.5.dp, if (isOn) tint.copy(alpha = 0.55f) else AppTheme.extra.line, RoundedCornerShape(99.dp))
                .clickable { if (shown.count { listOff[it] != true } > 1 || !isOn) listOff[id] = isOn }
                .padding(start = 8.dp, end = 11.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (isOn) Icons.Rounded.Check else img, null, tint = if (isOn) tint else AppTheme.extra.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (wide) k.title else shortTitle(k), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (isOn) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted, maxLines = 1)
            }
        }
        Row(Modifier.clip(RoundedCornerShape(99.dp)).clickable(onClick = onMore).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Add, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(3.dp))
            Text(if (wide) "¿Vendes algo más?" else "Otra lista", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1)
        }
    }
}

/** Un chip redondo como los de la maqueta: verde lleno el elegido; [soft] = verde claro con borde (Marcados). */
@Composable
private fun Pill(text: String, on: Boolean, soft: Boolean = false, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val bg = when { on && !soft -> primary; soft -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (on) 0.9f else 0.45f); else -> MaterialTheme.colorScheme.surface }
    val fg = when { on && !soft -> MaterialTheme.colorScheme.onPrimary; soft -> primary; else -> MaterialTheme.colorScheme.onSurface }
    Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bg).border(1.5.dp, if (on || soft) primary else AppTheme.extra.line, RoundedCornerShape(99.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
}

/** "Todas" y las categorías con cuántos trae cada una, en una línea; con muchas, "+ N más" las muestra todas. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryPills(cats: List<Pair<String, Int>>, selected: String?, modifier: Modifier, onSelect: (String?) -> Unit) {
    var all by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Lo que cabe en una línea (el ancho de cada chip, aproximado por sus letras), dejando sitio para "+ N más".
        fun w(t: String) = 8.6f * t.length + 31f
        var room = maxWidth.value - w("Todas") - w("+ 99 más")
        val fit = cats.takeWhile { (c, n) -> room -= w("$c $n"); room >= 0 }.size.coerceAtLeast(1)
        val collapsed = !all && cats.size > fit
        val list = if (!collapsed) cats else cats.take(fit).let { t -> if (selected != null && t.none { it.first == selected }) t.dropLast(1) + cats.filter { it.first == selected } else t }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Pill("Todas", selected == null) { onSelect(null) }
            list.forEach { (c, n) -> Pill("$c $n", selected == c) { onSelect(if (selected == c) null else c) } }
            if (cats.size > fit) Pill(if (all) "Menos" else "+ ${cats.size - list.size} más", false) { all = !all }
        }
    }
}

/** Cómo se llena el precio de lo que no escribas: Sugerido, Desde mi costo + % o Lo pongo yo. */
@Composable
private fun PriceTools(mode: ReadyCatalog.PriceMode, pct: Int, costEdit: Boolean, modifier: Modifier, onMode: (ReadyCatalog.PriceMode) -> Unit, onPct: (Int) -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Precio:", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            Pill("Sugerido", mode == ReadyCatalog.PriceMode.SUGGESTED) { onMode(ReadyCatalog.PriceMode.SUGGESTED) }
            if (costEdit) {
                val on = mode == ReadyCatalog.PriceMode.COST_PLUS
                val primary = MaterialTheme.colorScheme.primary
                val fg = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                var text by remember(pct) { mutableStateOf(pct.toString()) }
                Row(Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) primary else MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, if (on) primary else AppTheme.extra.line, RoundedCornerShape(99.dp))
                    .clickable { onMode(ReadyCatalog.PriceMode.COST_PLUS) }.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Desde mi costo + ", color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    BasicTextField(text, { v -> text = v.filter { it.isDigit() }.take(3); text.toIntOrNull()?.let { onPct(it.coerceIn(0, 999)) }; onMode(ReadyCatalog.PriceMode.COST_PLUS) },
                        singleLine = true, textStyle = TextStyle(color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp), cursorBrush = SolidColor(fg),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(30.dp).clip(RoundedCornerShape(6.dp)).background(fg.copy(alpha = 0.12f)).padding(horizontal = 4.dp, vertical = 3.dp).typingField().testTag("porciento"))
                    Text(" %", color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            Pill("Lo pongo yo", mode == ReadyCatalog.PriceMode.MANUAL) { onMode(ReadyCatalog.PriceMode.MANUAL) }
            Spacer(Modifier.weight(1f))
            Text("Lo que escribas en una fila siempre gana.", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------- La tabla (computadora) y las tarjetas (celular) ----------------

private val W_CHECK = 34.dp
private val W_PHOTO = 40.dp
private val W_UNIT = 58.dp
private val W_CODE = 158.dp
private val W_MONEY = 92.dp
private val W_STOCK = 88.dp
private val W_GAIN = 112.dp
private val GAP = 10.dp

private data class RowModel(
    val line: ProductTemplates.Line, val key: String, val have: Product?, val edit: ReadyCatalog.Edit, val on: Boolean,
    val price: ReadyCatalog.Price, val cost: Long?, val focusField: Int?,
)

private class RowActions(
    val onToggle: () -> Unit, val onEdit: (ReadyCatalog.Edit) -> Unit, val onDown: (Int, Boolean) -> Unit, val onRight: (Int, Boolean) -> Unit, val onFocused: () -> Unit,
)

@Composable
private fun TableHeader(allOn: Boolean, enabled: Boolean, showCost: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GAP)) {
        Box(Modifier.width(W_CHECK)) { CheckBox(allOn, locked = false, enabled = enabled, tag = "marcar-todo", onClick = onToggle) }
        Spacer(Modifier.width(W_PHOTO))
        @Composable fun RowScope.h(t: String, w: Dp?) = Text(t, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, maxLines = 1,
            modifier = if (w == null) Modifier.weight(1f) else Modifier.width(w))
        h("Producto", null); h("Unidad", W_UNIT); h("Código (opcional)", W_CODE)
        if (showCost) h("Costo", W_MONEY)
        h("Precio", W_MONEY); h("Existencia", W_STOCK); h("Ganancia", W_GAIN)
    }
    HorizontalDivider(color = AppTheme.extra.line)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowsList(
    entries: List<Entry>, state: LazyListState, owned: Map<String, Product>, marked: Map<String, Boolean>, query: String, wide: Boolean,
    onGroup: (List<String>, Boolean) -> Unit, row: @Composable (Entry.Item) -> Unit,
) {
    if (entries.isEmpty()) {
        Text(if (query.isNotBlank()) "No hay productos con “${query.trim()}” aquí." else "No hay productos aquí.", color = AppTheme.extra.muted, fontSize = 13.5.sp,
            modifier = Modifier.padding(16.dp))
        return
    }
    TouchLazyColumn(state = state, modifier = Modifier.fillMaxSize().testTag("lista-catalogo"), contentPadding = PaddingValues(bottom = if (wide) 8.dp else 12.dp)) {
        entries.forEach { e ->
            when (e) {
                is Entry.Head -> if (wide) stickyHeader(key = "h:${e.section}", contentType = "h") {
                    val markable = e.keys.filter { it !in owned }
                    val n = markable.count { marked[it] == true }
                    Column {
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
                            Box(Modifier.width(W_CHECK)) { CheckBox(markable.isNotEmpty() && n == markable.size, locked = false, enabled = markable.isNotEmpty(), tag = "marcar-grupo:${e.section}") { onGroup(markable, n < markable.size) } }
                            Text(e.section.uppercase() + if (markable.isNotEmpty()) " · $n de ${markable.size} marcados" else " · ya los tienes", fontSize = 12.5.sp,
                                fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, letterSpacing = 0.4.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider(color = AppTheme.extra.line)
                    }
                } else item(key = "h:${e.section}", contentType = "h") {
                    Text(e.section.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, letterSpacing = 0.4.sp,
                        modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 6.dp))
                }
                is Entry.Item -> item(key = "r:${e.key}", contentType = "r") { row(e) }
            }
        }
    }
}

/** La casilla de marcar: verde con ✓, vacía o con un candado (ya lo tienes). */
@Composable
private fun CheckBox(on: Boolean, locked: Boolean, enabled: Boolean = true, tag: String = "", onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Box(Modifier.size(32.dp).testTag(tag).clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled && !locked, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(21.dp).clip(RoundedCornerShape(6.dp)).then(
            when {
                locked -> Modifier.background(AppTheme.extra.line.copy(alpha = 0.6f))
                on -> Modifier.background(primary)
                else -> Modifier.border(2.dp, if (enabled) Color(0xFFB8C4C1) else AppTheme.extra.line, RoundedCornerShape(6.dp))
            }), contentAlignment = Alignment.Center) {
            if (locked) Icon(Icons.Rounded.Lock, "Ya lo tienes", tint = AppTheme.extra.muted, modifier = Modifier.size(13.dp))
            else if (on) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun Tag(text: String, fg: Color, bg: Color) {
    Text(text, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 11.5.sp, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 9.dp, vertical = 3.dp))
}

/** Lo que dice la columna Ganancia (o la esquina de la tarjeta). */
@Composable
private fun GainCell(m: RowModel) {
    val ex = AppTheme.extra
    val gain = ReadyCatalog.gainPct(m.cost, m.price.cents)
    when {
        m.have != null -> Tag("Ya lo tienes", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
        m.on && m.price.cents == null -> Tag("Falta precio", ex.danger, ex.dangerSoft)
        gain != null -> if (gain >= 0) Tag("$gain %", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)) else Tag("$gain %", ex.danger, ex.dangerSoft)
        m.price.cents != null && !m.price.typed -> Text("sugerido", fontSize = 13.sp, color = ex.muted)
        else -> {}
    }
}

/** Una casilla de la fila. Enter baja a la misma casilla de la fila siguiente; Tab va a la de al lado (como Excel). */
@Composable
private fun Cell(
    value: String, onChange: (String) -> Unit, placeholder: String, field: Int, m: RowModel, a: RowActions, modifier: Modifier,
    italic: Boolean = false, error: Boolean = false, number: Boolean = true, wide: Boolean = true, last: Boolean = false, tag: String = "",
) {
    val fr = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(m.focusField) { if (m.focusField == field) { delay(30); runCatching { fr.requestFocus() }; a.onFocused() } }
    val ex = AppTheme.extra
    val border = when { error -> ex.danger; focused -> MaterialTheme.colorScheme.primary; value.isNotBlank() -> Color(0xFF9FD2C5); else -> ex.line }
    Box(modifier.clip(RoundedCornerShape(9.dp)).background(if (error) ex.dangerSoft else MaterialTheme.colorScheme.surface)
        .border(if (focused) 2.dp else 1.5.dp, border, RoundedCornerShape(9.dp)).padding(horizontal = 9.dp, vertical = if (wide) 7.dp else 8.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(placeholder, fontSize = 13.5.sp, lineHeight = 18.sp, color = if (italic) ex.muted else ex.muted.copy(alpha = 0.6f), fontStyle = if (italic) FontStyle.Italic else null, maxLines = 1)
        BasicTextField(value, { v -> onChange(if (number) v.filter { it.isDigit() || it == '.' || it == ',' }.take(12) else v.filter { !it.isISOControl() }.take(40)) },
            singleLine = true, textStyle = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = if (field == F_CODE) FontWeight.Normal else FontWeight.SemiBold),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Ascii, imeAction = if (last) ImeAction.Done else ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { a.onRight(field, false) }, onDone = { a.onDown(F_CODE, false) }),
            modifier = Modifier.fillMaxWidth().focusRequester(fr).typingField().testTag("$tag:${m.line.item.name}")
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.Enter, Key.NumPadEnter -> { a.onDown(field, false); true }
                        Key.Tab -> { a.onRight(field, e.isShiftPressed); true }
                        Key.DirectionDown -> if (field != F_CODE) { a.onDown(field, false); true } else false
                        Key.DirectionUp -> if (field != F_CODE) { a.onDown(field, true); true } else false
                        else -> false
                    }
                })
    }
}

private fun money(cents: Long, sym: String) = tplMoney(cents, sym).replace(" ", "")

@Composable
private fun TableRow(m: RowModel, a: RowActions, costEdit: Boolean, costSee: Boolean, sym: String) {
    val l = m.line
    val have = m.have
    val ex = AppTheme.extra
    Column {
        Row(Modifier.fillMaxWidth().background(if (have != null) MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.5f) else Color.Transparent)
            .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
            Box(Modifier.width(W_CHECK)) { CheckBox(m.on, locked = have != null, tag = "marcar:${l.item.name}", onClick = a.onToggle) }
            TplPhoto(l.item.photo, l.section, W_PHOTO, faded = have != null)
            Column(Modifier.weight(1f)) {
                Text(l.item.name, fontWeight = if (m.on) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (have != null) ex.muted else MaterialTheme.colorScheme.onSurface)
                if (l.item.brand.isNotBlank() && have == null) Text(l.item.brand, fontSize = 11.5.sp, color = ex.muted, maxLines = 1)
            }
            Text(ProductTemplates.appUnit(l.item.unit).let { if (it == "servicio") "serv." else it }, fontSize = 13.5.sp, color = if (have != null) ex.muted else Color.Unspecified, modifier = Modifier.width(W_UNIT))
            if (have != null) {
                @Composable fun t(s: String, w: Dp) = Text(s, fontSize = 13.5.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(w))
                t(have.code, W_CODE)
                if (costEdit || costSee) t(if (have.cost > 0) money(have.cost, sym) else "—", W_MONEY)
                t(if (have.price > 0) money(have.price, sym) else "—", W_MONEY)
                t(if (have.trackStock == 1L) have.stock.fmtQty() else "", W_STOCK)
            } else {
                val e = m.edit
                Cell(e.code, { a.onEdit(e.copy(code = it)) }, l.item.code.ifBlank { "Escanea o escribe" }, F_CODE, m, a, Modifier.width(W_CODE), number = false, tag = "codigo")
                if (costEdit) Cell(e.cost, { a.onEdit(e.copy(cost = it)) }, "—", F_COST, m, a, Modifier.width(W_MONEY), tag = "costo")
                else if (costSee) Text("—", color = ex.muted, modifier = Modifier.width(W_MONEY))
                val auto = m.price.cents?.takeIf { !m.price.typed }
                Cell(e.price, { a.onEdit(e.copy(price = it)) }, auto?.let { Money.toInput(it) } ?: "—", F_PRICE, m, a, Modifier.width(W_MONEY), italic = auto != null,
                    error = m.on && m.price.cents == null, tag = "precio")
                if (l.item.unit != "servicio") Cell(e.stock, { a.onEdit(e.copy(stock = it)) }, "—", F_STOCK, m, a, Modifier.width(W_STOCK), last = true, tag = "existencia")
                else Text("—", color = ex.muted, modifier = Modifier.width(W_STOCK))
            }
            Box(Modifier.width(W_GAIN)) { GainCell(m) }
        }
        HorizontalDivider(color = ex.line)
    }
}

@Composable
private fun PhoneCard(m: RowModel, a: RowActions, costEdit: Boolean, sym: String) {
    val l = m.line
    val have = m.have
    val ex = AppTheme.extra
    Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckBox(m.on, locked = have != null, tag = "marcar:${l.item.name}", onClick = a.onToggle)
                Spacer(Modifier.width(6.dp))
                TplPhoto(l.item.photo, l.section, 40.dp, faded = have != null)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.item.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (have != null) ex.muted else MaterialTheme.colorScheme.onSurface)
                    Text(if (have != null) (if (have.price > 0) money(have.price, sym) + " · en tu catálogo" else "en tu catálogo")
                        else ProductTemplates.appUnit(l.item.unit) + " · " + l.section.substringBefore(" · "), fontSize = 12.5.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(6.dp))
                GainCell(m)
            }
            if (have != null) return@Column
            val e = m.edit
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                @Composable fun lab(t: String, w: Float, content: @Composable (Modifier) -> Unit) = Column(Modifier.weight(w)) {
                    Text(t, fontSize = 11.sp, color = ex.muted, maxLines = 1, modifier = Modifier.padding(start = 2.dp, bottom = 2.dp)); content(Modifier.fillMaxWidth())
                }
                val service = l.item.unit == "servicio"
                lab("Código", 1.6f) { Cell(e.code, { a.onEdit(e.copy(code = it)) }, l.item.code.ifBlank { "Escanear" }, F_CODE, m, a, it, number = false, wide = false, tag = "codigo") }
                if (costEdit) lab("Costo", 1f) { Cell(e.cost, { a.onEdit(e.copy(cost = it)) }, "—", F_COST, m, a, it, wide = false, tag = "costo") }
                val auto = m.price.cents?.takeIf { !m.price.typed }
                lab("Precio", 1f) { Cell(e.price, { a.onEdit(e.copy(price = it)) }, auto?.let { Money.toInput(it) } ?: "—", F_PRICE, m, a, it, italic = auto != null, error = m.on && m.price.cents == null, wide = false, last = service, tag = "precio") }
                if (!service) lab("Existencia", 1f) { Cell(e.stock, { a.onEdit(e.copy(stock = it)) }, "—", F_STOCK, m, a, it, wide = false, last = true, tag = "existencia") }
            }
        }
    }
}

/** La barra de abajo: cuántos van, qué falta y Pasar. */
@Composable
private fun BottomBar(c: ReadyCatalog.Check, wide: Boolean, markable: Int, passing: Pair<Int, Int>?, onMarkAll: () -> Unit, onUnmark: () -> Unit, onUnmarkNoPrice: () -> Unit, onPass: () -> Unit) {
    val ex = AppTheme.extra
    val problem = when {
        c.noPrice > 0 -> if (wide) "Ponles precio o desmárcalos:" else "Ponle precio a ${if (c.noPrice == 1) "el que dice" else "los que dicen"} Falta precio, o desmárcalos."
        else -> c.problems.firstOrNull()
    }
    val passText = passing?.let { (d, n) -> "Pasando ${countText(d)} de ${countText(n)}…" } ?: if (wide) "Pasar estos ${countText(c.marked)} al catálogo" else "Pasar estos ${countText(c.marked)}"
    Surface(color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = if (wide) 20.dp else 16.dp, vertical = 10.dp)) {
            passing?.let { (d, n) -> LinearProgressIndicator(progress = { d.toFloat() / n.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) }
            if (wide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Llevas ${countText(c.marked)} marcados", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                    Counts(c)
                    if (problem != null && c.marked > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(problem, fontSize = 12.5.sp, color = ex.danger, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (c.noPrice > 0) TextButton(onClick = onUnmarkNoPrice) { Text("Desmarcar los que no tienen precio", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                    }
                }
                OutlinedButton(onClick = onMarkAll, enabled = passing == null && markable > 0, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp)) {
                    Text("Marcar todos (${countText(markable)})", fontWeight = FontWeight.Bold, maxLines = 1)
                }
                OutlinedButton(onClick = onUnmark, enabled = passing == null && c.marked > 0, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp)) { Text("Desmarcar", fontWeight = FontWeight.Bold) }
                Button(onClick = onPass, enabled = passing == null && c.canPass, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp).testTag("pasar")) {
                    Text(passText, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Llevas ${countText(c.marked)} marcados", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        if (c.noPrice > 0) Text("${countText(c.noPrice)} sin precio", fontSize = 13.sp, color = ex.danger, fontWeight = FontWeight.SemiBold)
                        else if (c.marked > 0) Text("${countText(c.withPrice)} con precio · ${countText(c.withCode)} con código", fontSize = 12.5.sp, color = ex.muted)
                    }
                    TextButton(onClick = onMarkAll, enabled = passing == null && markable > 0) { Text("Marcar todos", fontWeight = FontWeight.ExtraBold) }
                }
                if (problem != null && c.marked > 0) {
                    Text(problem, fontSize = 12.5.sp, color = ex.danger, lineHeight = 16.sp)
                    if (c.noPrice > 0) Text("Desmarcar los que no tienen precio", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onUnmarkNoPrice).padding(vertical = 6.dp))
                }
                Button(onClick = onPass, enabled = passing == null && c.canPass, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(50.dp).testTag("pasar")) {
                    Text(passText, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Counts(c: ReadyCatalog.Check) {
    val ex = AppTheme.extra
    Row {
        Text("${countText(c.withPrice)} con precio · ", fontSize = 13.sp, color = ex.muted)
        Text("${countText(c.noPrice)} sin precio", fontSize = 13.sp, color = if (c.noPrice > 0) ex.danger else ex.muted, fontWeight = if (c.noPrice > 0) FontWeight.Bold else null)
        Text(" · ${countText(c.withCode)} con código", fontSize = 13.sp, color = ex.muted)
    }
}
