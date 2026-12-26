package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.CatalogItem
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.LookupGap
import com.vitrinapos.data.Money
import com.vitrinapos.data.ScanCreate
import com.vitrinapos.data.ScanEntry
import com.vitrinapos.data.ScanResult
import com.vitrinapos.data.ScanStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.VitrinaCatalog
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.parseQty
import com.vitrinapos.platform.ContinuousScanner
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.platform.scannerUsesCamera
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

// ================= Escanear y crear =================

/** Lo que se está escribiendo del último código (precio, costo, "Tengo" y, si es nuevo, nombre, categoría…). */
private class ScanForm {
    var base by mutableStateOf<ScanEntry?>(null)
    var name by mutableStateOf("")
    var category by mutableStateOf("")
    var unit by mutableStateOf("und")
    var itbis by mutableStateOf(Itbis.NORMAL)
    var price by mutableStateOf("")
    var cost by mutableStateOf("")
    var stock by mutableStateOf("")
    var photo by mutableStateOf<String?>(null)

    fun load(e: ScanEntry?) {
        base = e
        name = e?.name.orEmpty(); category = e?.category.orEmpty(); unit = e?.unit ?: "und"; itbis = e?.itbis ?: Itbis.NORMAL
        price = e?.price?.let(::moneyText).orEmpty(); cost = e?.cost?.let(::moneyText).orEmpty()
        stock = e?.stock?.fmtQty().orEmpty(); photo = e?.photo
    }

    fun toEntry(): ScanEntry? = base?.let { b ->
        b.copy(name = name, category = category, unit = unit, itbis = itbis, price = Money.parse(price), cost = Money.parse(cost),
            stock = parseQty(stock) ?: b.stock, photo = photo ?: b.photo)
    }

    fun dirty(): Boolean = base != null && toEntry() != base

    /** El lector escribe como teclado: si el código cayó en un campo, se quita (el Enter ya lo tomó el lector). */
    fun strip(code: String) {
        if (price.endsWith(code)) price = price.removeSuffix(code)
        if (cost.endsWith(code)) cost = cost.removeSuffix(code)
        if (stock.endsWith(code)) stock = stock.removeSuffix(code)
        if (name.endsWith(code)) name = name.removeSuffix(code)
        if (category.endsWith(code)) category = category.removeSuffix(code)
    }
}

private fun moneyText(c: Long): String = if (c % 100 == 0L) (c / 100).toString() else Money.plain(c).replace(",", "")

/** El código en grupos, como sale debajo de las barras ("7 46 1234 56789 0"). */
private fun spaced(code: String): String = if (code.length == 13 && code.all { it.isDigit() })
    "${code[0]} ${code.substring(1, 3)} ${code.substring(3, 7)} ${code.substring(7, 12)} ${code[12]}" else code

private val blue = Color(0xFF1E63C6)
private val blueSoft = Color(0xFFE6EFFC)

@Composable
private fun chipColors(s: ScanStatus): Pair<Color, Color> {
    val ex = AppTheme.extra
    return when (s) {
        ScanStatus.READY -> ex.ok to ex.okSoft
        ScanStatus.NEW -> if (ex.isDark) Color(0xFF8FB4F0) to Color(0xFF1C2A40) else blue to blueSoft
        ScanStatus.NO_PRICE -> ex.warn to ex.warnSoft
        ScanStatus.NO_NAME -> ex.danger to ex.dangerSoft
    }
}

@Composable
private fun Chip(text: String, color: Color, background: Color, modifier: Modifier = Modifier, size: Int = 11) {
    Text(text, modifier.clip(RoundedCornerShape(99.dp)).background(background).padding(horizontal = 8.dp, vertical = 3.dp),
        color = color, fontSize = size.sp, lineHeight = (size + 3).sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
}

@Composable
private fun StatusChip(e: ScanEntry, modifier: Modifier = Modifier) {
    val s = ScanCreate.status(e)
    val (c, b) = chipColors(s)
    Chip(s.label, c, b, modifier)
}

/** "Víveres · ITBIS exento · und". */
private fun detailOf(e: ScanEntry, business: Double): String = listOfNotNull(
    e.category.ifBlank { null },
    if (business <= 0) null else if (e.itbis <= 0) "ITBIS exento" else Itbis.label(e.itbis),
    e.unit,
).joinToString(" · ")

@Composable
fun ScanCreateScreen() {
    val app = LocalAppState.current
    val sc = app.scanCreate
    val entries by sc.entries.collectAsState()
    val quick by sc.quick.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val form = remember { ScanForm() }
    var current by remember { mutableStateOf<String?>(null) }
    var item by remember { mutableStateOf<CatalogItem?>(null) }
    var gap by remember { mutableStateOf(LookupGap.NONE) }
    var editingNew by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var wedgeCode by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var lastCam by remember { mutableStateOf("") }
    var lastCamAt by remember { mutableLongStateOf(0L) }
    var finishAsk by remember { mutableStateOf(false) }
    val priceFocus = remember { FocusRequester() }
    val nameFocus = remember { FocusRequester() }
    var focusTick by remember { mutableStateOf(0 to "") }
    // Si el código de la pantalla ya no está en la sesión (se terminó), se limpia.
    LaunchedEffect(entries) { if (current != null && entries.none { it.code == current }) { current = null; form.load(null); editingNew = false } }

    /** Guarda lo escrito del código que está a la vista. */
    suspend fun saveForm(): ScanEntry? {
        val e = form.toEntry() ?: return null
        if (!form.dirty() && !editingNew) return form.base
        return try {
            val saved = sc.save(e)
            val created = saved.productId != null && form.base?.productId == null
            form.load(saved)
            when {
                created -> app.toast("Guardado: ${saved.name}")
                saved.productId == null && saved.name.isBlank() -> app.toast("Queda en la lista: falta el nombre")
                saved.productId == null -> app.toast("Queda en la lista: falta el precio")
            }
            saved
        } catch (t: Throwable) {
            app.toast(t.message ?: "No se pudo guardar"); null
        }
    }

    // Los códigos se atienden uno a uno y en orden: con el lector se pasan muchos seguidos y ninguno se pierde.
    val queue = remember { kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED) }
    fun handle(code: String) { queue.trySend(code) }
    LaunchedEffect(Unit) {
        for (code in queue) {
            if (form.dirty()) saveForm()
            busy = code
            val r = try { sc.scan(code) } catch (t: Throwable) { app.toast(t.message ?: "No se pudo"); busy = null; continue }
            busy = null
            val quickNow = sc.quick.value
            when (r) {
                is ScanResult.Again -> {
                    app.platform.scanFeedback(true)
                    app.toast("Otra más: ${r.entry.name.ifBlank { r.entry.code }} · tienes ${r.entry.stock.fmtQty()}")
                    // Lo que se estaba escribiendo en "Tengo" también sube 1 (la existencia ya se guardó).
                    if (r.entry.code == current) { val typed = parseQty(form.stock) ?: (r.entry.stock - 1); form.base = r.entry; form.stock = (typed + 1).fmtQty() }
                    continue
                }
                is ScanResult.Mine -> { item = null; gap = LookupGap.NONE; editingNew = false }
                is ScanResult.FromCatalog -> {
                    item = r.item; gap = LookupGap.NONE; editingNew = false
                    if (r.item.photo.isNotBlank()) launch {
                        val name = runCatching { sc.fetchPhoto(r.entry.code, r.item.photo) }.getOrNull()
                        if (name != null && current == r.entry.code && form.photo == null) form.photo = name
                    }
                }
                is ScanResult.NotFound -> { item = null; gap = r.gap; editingNew = !quickNow }
            }
            app.platform.scanFeedback(r !is ScanResult.NotFound)
            current = r.entry.code
            form.load(r.entry)
            if (!quickNow) focusTick = (focusTick.first + 1) to (if (r is ScanResult.NotFound) "name" else "price")
        }
    }

    // El lector de códigos (USB o Bluetooth): en cualquier momento, aunque haya un campo escrito.
    val onWedge by rememberUpdatedState<(String) -> Unit> { code ->
        app.wedgeSeen = true
        form.strip(code)
        wedgeCode = code to Time.now()
        handle(code)
    }
    DisposableEffect(Unit) {
        val stop = ScanWedge.listen { code -> onWedge(code); true }
        onDispose { stop() }
    }
    // La cámara ve el mismo código muchas veces: cuenta otra vez solo si se retiró y se volvió a pasar.
    fun onCamera(code: String) {
        val now = Time.now()
        if (code == lastCam && now - lastCamAt < 1_500) { lastCamAt = now; return }
        lastCam = code; lastCamAt = now
        handle(code)
    }
    LaunchedEffect(focusTick) {
        if (focusTick.second.isEmpty()) return@LaunchedEffect
        // La tarjeta o el formulario recién aparecen: se prueba unas veces hasta que el campo esté.
        repeat(5) {
            delay(80)
            if (runCatching { if (focusTick.second == "name") nameFocus.requestFocus() else priceFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    fun save() { scope.launch { if (saveForm() != null && editingNew) { editingNew = false } } }
    /** [focusForm]: el cursor va al precio (o al nombre). En la lista de la computadora se queda en la fila (Supr la quita). */
    fun open(e: ScanEntry, focusForm: Boolean = true) {
        scope.launch {
            if (form.dirty()) saveForm()
            current = e.code; item = null; gap = LookupGap.NONE
            form.load(e)
            editingNew = e.productId == null && e.origin == ScanCreate.NEW
            if (focusForm || editingNew || e.name.isBlank()) focusTick = (focusTick.first + 1) to (if (editingNew || e.name.isBlank()) "name" else "price")
        }
    }
    /** El zafacón: quita el código de la lista y deshace lo que la sesión hizo con él; "Deshacer" lo devuelve. */
    fun remove(e: ScanEntry) {
        scope.launch {
            // Lo que se estaba escribiendo de otro código se guarda; lo del que se quita, no.
            if (form.dirty() && current != e.code) saveForm()
            val r = try {
                sc.removeEntry(e.code) { app.can(it) }
            } catch (t: kotlinx.coroutines.CancellationException) { throw t } catch (t: Throwable) {
                app.toast(t.message ?: "No se pudo quitar"); return@launch
            }
            if (current == e.code) { current = null; form.load(null); editingNew = false; item = null; gap = LookupGap.NONE }
            app.toastAction(r.message, "Deshacer") {
                try {
                    val back = sc.undo(r)
                    app.toast("«${back.name.ifBlank { back.code }}» volvió a la lista")
                } catch (t: kotlinx.coroutines.CancellationException) { throw t } catch (t: Throwable) { app.toast(t.message ?: "No se pudo deshacer") }
            }
        }
    }
    fun finish() {
        val n = entries.size
        sc.finish()
        current = null; form.load(null)
        app.toast(if (n == 1) "Sesión terminada: 1 producto" else "Sesión terminada: $n productos")
        app.back()
    }
    if (finishAsk) {
        val missing = ScanCreate.counts(entries).noPrice
        ConfirmDialog("Terminar la sesión",
            "Hay $missing sin precio: no entran a tu catálogo hasta que les pongas precio. Si terminas, se quitan de la lista.",
            "Terminar igual", onConfirm = { finish() }, onDismiss = { finishAsk = false }, destructive = true)
    }
    val askFinish = { if (ScanCreate.counts(entries).noPrice > 0) finishAsk = true else finish() }

    val state = ScanUi(entries, quick, current?.let { c -> entries.firstOrNull { it.code == c } }, item, gap, editingNew, busy, app.wedgeSeen, wedgeCode,
        categories.map { it.name }, form, priceFocus, nameFocus, onRemove = { remove(it) })
    LaunchedEffect(Unit) { app.scanOpen?.let { c -> sc.entry(c)?.let { open(it) } }; app.scanOpen = null }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 840.dp) ScanDesktop(state, onQuick = { sc.setQuick(it) }, onSave = ::save, onOpen = { e, f -> open(e, f) }, onFinish = askFinish, onCode = { handle(it) },
            onGrid = { e -> scope.launch { runCatching { sc.save(e) }.onSuccess { s -> if (s.code == current) form.load(s) }.onFailure { app.toast(it.message ?: "No se pudo guardar") } } })
        else ScanPhone(state, onQuick = { sc.setQuick(it) }, onSave = ::save, onOpen = { open(it) }, onFinish = askFinish, onCamera = ::onCamera)
    }
}

/** Todo lo que se pinta (para el celular y la computadora). */
private class ScanUi(
    val entries: List<ScanEntry>, val quick: Boolean, val current: ScanEntry?, val item: CatalogItem?, val gap: LookupGap, val editingNew: Boolean,
    val busy: String?, val wedgeSeen: Boolean, val wedgeCode: Pair<String, Long>?, val categories: List<String>, val form: ScanForm,
    val priceFocus: FocusRequester, val nameFocus: FocusRequester,
    /** Quitar de la lista (el zafacón). */
    val onRemove: (ScanEntry) -> Unit = {},
)

// ---------------- Celular ----------------

@Composable
private fun ScanPhone(u: ScanUi, onQuick: (Boolean) -> Unit, onSave: () -> Unit, onOpen: (ScanEntry) -> Unit, onFinish: () -> Unit, onCamera: (String) -> Unit) {
    val counts = ScanCreate.counts(u.entries)
    var all by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        val app = LocalAppState.current
        ScreenHeader("Escanear y crear", onBack = { app.back() }) {
            if (counts.today > 0 && !u.editingNew) Chip("${counts.today} hoy", MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft, size = 12)
        }
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            if (u.editingNew && u.current != null) {
                NewProductForm(u, onSave, compact = false)
                return@Column
            }
            CameraBox(u, onQuick, onCamera)
            Spacer(Modifier.height(12.dp))
            CurrentCard(u, onSave, desktop = false)
            if (u.entries.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("En esta sesión", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (u.entries.size > 3) Text(if (all) "Ver menos" else "Ver todos", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { all = !all }.padding(horizontal = 4.dp, vertical = 4.dp))
                }
                val shown = u.entries.filter { it.code != u.current?.code || u.entries.size == 1 }.let { if (all) it else it.take(3) }
                shown.forEachIndexed { i, e ->
                    SessionRow(e, onClick = { onOpen(e) }, onRemove = { u.onRemove(e) })
                    if (i < shown.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                }
                if (all) TextButton(onClick = onFinish, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)) { Text("Terminar la sesión") }
            }
        }
    }
}

/** La cámara (en Android) con el recuadro y la línea roja; en la computadora, el aviso del lector. */
@Composable
private fun CameraBox(u: ScanUi, onQuick: (Boolean) -> Unit, onCamera: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().height(216.dp).clip(RoundedCornerShape(20.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF26302D), Color(0xFF0E1412))))) {
        if (scannerUsesCamera) ContinuousScanner(onCamera, Modifier.fillMaxSize())
        else u.current?.code?.let {
            Text(spaced(it), Modifier.align(Alignment.TopCenter).padding(top = 56.dp), color = Color.White.copy(alpha = 0.55f),
                fontFamily = FontFamily.Monospace, fontSize = 13.sp, letterSpacing = 2.sp)
        }
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width * 0.68f; val h = size.height * 0.48f
            val l = (size.width - w) / 2; val t = size.height * 0.26f
            drawRoundRect(Color.White, Offset(l, t), Size(w, h), CornerRadius(14.dp.toPx()), style = Stroke(3.dp.toPx()))
            drawLine(Color(0xFFFF3B30), Offset(l + 10.dp.toPx(), t + h / 2), Offset(l + w - 10.dp.toPx(), t + h / 2), 2.dp.toPx())
        }
        Text("Apunta al código · o usa el lector", Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), color = Color.White,
            fontWeight = FontWeight.Bold, fontSize = 13.sp)
        // Modo rápido: arriba a la izquierda (arriba a la derecha va la linterna).
        Row(Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(99.dp)).background(Color(0x66000000))
            .clickable { onQuick(!u.quick) }.padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Modo rápido", color = Color.White, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            MiniToggle(u.quick)
        }
    }
}

/** Un interruptor chico (para encima de la cámara). */
@Composable
private fun MiniToggle(on: Boolean) {
    Box(Modifier.padding(vertical = 4.dp).size(34.dp, 20.dp).clip(RoundedCornerShape(99.dp))
        .background(if (on) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.35f)),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.padding(2.dp).size(16.dp).clip(CircleShape).background(Color.White))
    }
}

/** Una fila de "En esta sesión" (celular). */
@Composable
private fun SessionRow(e: ScanEntry, onClick: () -> Unit, onRemove: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        ProductImage(e.photo, e.name.ifBlank { "?" }, Modifier.size(40.dp), shape = RoundedCornerShape(11.dp), textSize = 13)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name.ifBlank { e.code }, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val qty = "${e.stock.fmtQty()} ${e.unit}"
            val price = e.price?.takeIf { it > 0 }?.let { Money.format(it, "$sym ").replace(".00", "") }
            Text(when (ScanCreate.status(e)) {
                ScanStatus.NEW -> "nuevo · ${price.orEmpty()}"
                ScanStatus.READY -> "${price.orEmpty()} · $qty"
                ScanStatus.NO_NAME -> "falta el nombre · $qty"
                ScanStatus.NO_PRICE -> "sin precio · $qty"
            }, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        StatusChip(e)
        IconButton(onClick = onRemove, modifier = Modifier.padding(start = 2.dp).size(38.dp)) {
            Icon(Icons.Outlined.Delete, "Quitar de la lista", tint = AppTheme.extra.muted, modifier = Modifier.size(21.dp))
        }
    }
}

// ---------------- El último escaneado ----------------

/** La tarjeta del último código: de dónde salió, el nombre y Precio / Costo / Tengo. */
@Composable
private fun CurrentCard(u: ScanUi, onSave: () -> Unit, desktop: Boolean) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val e = u.current
    val busy = u.busy
    if (busy != null) {
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Buscando ${spaced(busy)} en el catálogo Vitrina…", color = ex.muted, fontSize = 13.5.sp)
            }
        }
        return
    }
    if (e == null) {
        if (!desktop) Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
            Text("Pasa el primer producto por la cámara o el lector: si otro negocio ya lo tiene, sale con nombre y foto.",
                Modifier.padding(16.dp), color = ex.muted, fontSize = 13.5.sp, lineHeight = 19.sp)
        }
        return
    }
    val content: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProductImage(u.form.photo ?: e.photo, e.name.ifBlank { "?" }, Modifier.size(if (desktop) 62.dp else 66.dp), shape = RoundedCornerShape(16.dp), textSize = 20)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                OriginChip(e, desktop)
                Spacer(Modifier.height(5.dp))
                Text(e.name.ifBlank { "Falta el nombre" }, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (e.name.isBlank()) ex.danger else MaterialTheme.colorScheme.onSurface)
                Text(detailOf(u.form.toEntry() ?: e, app.settings.taxRate), fontSize = 12.5.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.origin == ScanCreate.OFF) Text(VitrinaCatalog.OFF_CREDIT, fontSize = 10.5.sp, color = ex.muted)
            }
            RemoveButton(Modifier.align(Alignment.Top)) { u.onRemove(e) }
        }
        Spacer(Modifier.height(12.dp))
        PriceFields(u, onSave)
        if (!desktop) {
            Spacer(Modifier.height(12.dp))
            SaveButton(onSave)
        }
    }
    if (desktop) Column { content() }
    else Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary)) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

/** "🗑 Quitar": saca el código de la lista y deshace lo que la sesión hizo con él. */
@Composable
private fun RemoveButton(modifier: Modifier = Modifier, label: String = "Quitar", onClick: () -> Unit) {
    val ex = AppTheme.extra
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 34.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
        Icon(Icons.Outlined.Delete, null, tint = ex.muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = ex.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun OriginChip(e: ScanEntry, desktop: Boolean) {
    val ex = AppTheme.extra
    when (e.origin) {
        ScanCreate.CATALOG -> Chip(if (desktop) "✓ Del catálogo" else "✓ Del catálogo Vitrina", MaterialTheme.colorScheme.primary, ex.okSoft)
        ScanCreate.OFF -> Chip("✓ Open Food Facts", MaterialTheme.colorScheme.primary, ex.okSoft)
        ScanCreate.MINE -> Chip("Ya está en tu catálogo", ex.muted, ex.line)
        else -> StatusChip(e)
    }
}

@Composable
private fun PriceFields(u: ScanUi, onSave: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val f = u.form
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxField("Precio", f.price, { f.price = it }, Modifier.weight(1f), prefix = sym, focus = u.priceFocus, onEnter = onSave, wedge = u.wedgeCode)
        BoxField("Costo", f.cost, { f.cost = it }, Modifier.weight(1f), prefix = sym, onEnter = onSave, wedge = u.wedgeCode)
        BoxField("Tengo", f.stock, { f.stock = it }, Modifier.weight(1f), suffix = f.unit.takeIf { it != "und" }.orEmpty(), onEnter = onSave, wedge = u.wedgeCode)
    }
}

@Composable
private fun SaveButton(onSave: () -> Unit) {
    Button(onClick = onSave, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
        Text("Guardar y escanear otro", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
    }
}

/**
 * Un campo como los de la maqueta: el nombre arriba, chico, y el valor grande. Al entrar se selecciona todo (se escribe
 * encima). Enter guarda.
 */
@Composable
private fun BoxField(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, prefix: String = "", suffix: String = "",
    focus: FocusRequester? = null, onEnter: (() -> Unit)? = null, keyboard: KeyboardType = KeyboardType.Decimal, placeholder: String = "",
    wedge: Pair<String, Long>? = null, big: Boolean = true,
) {
    val ex = AppTheme.extra
    var focused by remember { mutableStateOf(false) }
    var tfv by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (tfv.text != value) tfv = TextFieldValue(value, TextRange(value.length))
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.clip(shape).background(MaterialTheme.colorScheme.surface)
        .border(if (focused) 2.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else ex.line, shape)
        .clickable { runCatching { focus?.requestFocus() } }.padding(horizontal = 12.dp, vertical = 7.dp)) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.heightIn(min = if (big) 26.dp else 23.dp), verticalAlignment = Alignment.CenterVertically) {
            val size = if (big) 17.sp else 15.sp
            if (prefix.isNotEmpty()) Text("$prefix ", fontSize = size, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false,
                color = if (value.isEmpty()) ex.muted else MaterialTheme.colorScheme.onSurface)
            BasicTextField(
                tfv, { tfv = it; onChange(it.text) }, singleLine = true,
                textStyle = TextStyle(fontSize = size, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onEnter?.invoke() }),
                visualTransformation = if (suffix.isEmpty() || tfv.text.isEmpty()) androidx.compose.ui.text.input.VisualTransformation.None else SuffixText(" $suffix"),
                modifier = Modifier.weight(1f)
                    .let { m -> if (focus != null) m.focusRequester(focus) else m }
                    .onFocusChanged { st ->
                        if (st.isFocused && !focused) tfv = tfv.copy(selection = TextRange(0, tfv.text.length))
                        focused = st.isFocused
                    }
                    .onPreviewKeyEvent { k ->
                        if (onEnter != null && k.type == KeyEventType.KeyDown && (k.key == Key.Enter || k.key == Key.NumPadEnter)) { onEnter(); true } else false
                    },
                decorationBox = { inner ->
                    Box {
                        if (tfv.text.isEmpty()) Text(placeholder.ifEmpty { if (prefix.isNotEmpty()) "—" else "" }, fontSize = size, color = ex.muted, maxLines = 1)
                        inner()
                    }
                },
            )
        }
    }
}

/** "12" se ve "12 lb" (la unidad no se escribe ni se borra). */
private class SuffixText(val suffix: String) : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val n = text.length
        return androidx.compose.ui.text.input.TransformedText(text + androidx.compose.ui.text.AnnotatedString(suffix),
            object : androidx.compose.ui.text.input.OffsetMapping {
                override fun originalToTransformed(offset: Int) = offset
                override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(n)
            })
    }
}

// ---------------- No está en el catálogo ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewProductForm(u: ScanUi, onSave: () -> Unit, compact: Boolean) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sc = app.scanCreate
    val f = u.form
    val e = u.current ?: return
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val business = app.settings.taxRate
    // Aviso: no está, sin internet o sin la cuenta en la nube.
    Surface(shape = RoundedCornerShape(16.dp), color = ex.warnSoft, border = BorderStroke(1.dp, ex.warn.copy(alpha = 0.3f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(when (u.gap) {
                LookupGap.OFFLINE -> "Sin internet: escribe el nombre"
                LookupGap.NO_ACCOUNT -> "Escribe el nombre"
                LookupGap.NONE -> if (e.origin == ScanCreate.NEW) "No está en el catálogo" else "Completa el producto"
            }, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = if (ex.isDark) ex.warn else Color(0xFF6B4300))
            Text(when (u.gap) {
                LookupGap.NO_ACCOUNT -> "Código ${spaced(e.code)} · el catálogo Vitrina se usa con la cuenta en la nube"
                else -> "Código ${spaced(e.code)} · escríbelo una vez y queda guardado"
            }, fontSize = 12.5.sp, lineHeight = 17.sp, color = if (ex.isDark) ex.warn else Color(0xFF6B4300), modifier = Modifier.padding(top = 3.dp))
        }
    }
    Spacer(Modifier.height(10.dp))
    BoxField("Nombre", f.name, { f.name = it }, Modifier.fillMaxWidth(), keyboard = KeyboardType.Text, focus = u.nameFocus,
        placeholder = "Por ejemplo: Salami Induveca", wedge = u.wedgeCode)
    // Sugerencias del catálogo Vitrina mientras se escribe.
    var hints by remember(e.code) { mutableStateOf<List<CatalogItem>>(emptyList()) }
    var picked by remember(e.code) { mutableStateOf("") }
    LaunchedEffect(f.name, u.gap) {
        if (u.gap != LookupGap.NONE || f.name.trim().length < 3 || f.name == picked) { hints = emptyList(); return@LaunchedEffect }
        delay(350)
        hints = sc.suggestions(f.name).filter { !it.name.equals(f.name.trim(), true) }.take(2)
    }
    if (hints.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                hints.forEachIndexed { i, h ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(h.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(when {
                                h.source == VitrinaCatalog.OFF -> VitrinaCatalog.OFF_CREDIT
                                h.confirmed >= 2 -> "sugerido por otros negocios"
                                else -> "sugerido"
                            }, fontSize = 11.5.sp, color = ex.muted)
                        }
                        Text("Usar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                picked = h.name; f.name = h.name
                                if (h.category.isNotBlank() && f.category.isBlank()) f.category = h.category
                                if (h.unit.isNotBlank()) f.unit = VitrinaCatalog.cleanUnit(h.unit)
                                VitrinaCatalog.cleanItbis(h.itbis)?.let { if (business > 0) f.itbis = it }
                                hints = emptyList()
                            }.padding(horizontal = 8.dp, vertical = 6.dp))
                    }
                }
            }
        }
    }
    // Categoría: las del negocio y "+ Otra" (abre la ventana con buscador: elegir otra o escribir una nueva, que se crea al guardar).
    Text("Categoría", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    var other by remember(e.code) { mutableStateOf(false) }
    val cats = (listOfNotNull(f.category.trim().ifBlank { null }) + u.categories).distinctBy { it.lowercase() }.take(if (compact) 6 else 7)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cats.forEach { c ->
            val on = c.equals(f.category.trim(), true)
            CatChip(c, on) { f.category = if (on) "" else c }
        }
        CatChip("+ Otra", false) { other = true }
    }
    if (other) {
        val products by app.repo.products.collectAsState()
        val counts = remember(products, u.categories) {
            val ids = app.repo.categories.value.associate { it.id to it.name.lowercase() }
            products.filter { it.active == 1L }.mapNotNull { p -> p.categoryId?.let { ids[it] } }.groupingBy { it }.eachCount()
        }
        val items = (u.categories + listOfNotNull(f.category.trim().ifBlank { null })).distinctBy { it.lowercase() }
            .map { com.vitrinapos.ui.components.PickItem(it.lowercase(), it, counts[it.lowercase()] ?: 0) }
        com.vitrinapos.ui.components.CategoryPickerDialog(items, f.category.trim().lowercase().ifBlank { null },
            onPick = { k -> f.category = items.firstOrNull { it.key == k }?.name.orEmpty(); other = false },
            onCreate = { n -> f.category = n; other = false }, onDismiss = { other = false })
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        UnitPickField("Se vende por", f.unit, Modifier.weight(1f)) { f.unit = it }
        if (business > 0) PickField("ITBIS", if (f.itbis <= 0) "Exento" else Itbis.label(f.itbis),
            listOf(Itbis.NORMAL.toString() to "18 %", Itbis.REDUCED.toString() to "16 %", "0.0" to "Exento"), Modifier.weight(1f)) { f.itbis = it.toDouble() }
        else PickField("ITBIS", "No cobras", emptyList(), Modifier.weight(1f)) {}
    }
    Spacer(Modifier.height(8.dp))
    val sym = app.settings.currencySymbol
    val per = if (f.unit == "und") "" else " (${unitWord(f.unit)})"
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxField("Precio$per", f.price, { f.price = it }, Modifier.weight(1f), prefix = sym, onEnter = onSave, wedge = u.wedgeCode)
        if (compact) BoxField("Costo", f.cost, { f.cost = it }, Modifier.weight(1f), prefix = sym, onEnter = onSave, wedge = u.wedgeCode)
        BoxField("Tengo", f.stock, { f.stock = it }, Modifier.weight(1f), suffix = f.unit.takeIf { it != "und" }.orEmpty(), onEnter = onSave, wedge = u.wedgeCode)
    }
    // Foto opcional (ayuda a otros negocios).
    val picker = rememberImagePicker { file -> if (file != null) scope.launch { app.repo.importImage(file)?.let { f.photo = it } } }
    Spacer(Modifier.height(12.dp))
    Surface(onClick = { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() }, shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (f.photo != null) ProductImage(f.photo, f.name.ifBlank { "?" }, Modifier.size(52.dp), shape = RoundedCornerShape(12.dp))
            else Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.CameraAlt, null, tint = ex.muted, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(if (f.photo != null) "Foto lista. Toca para cambiarla." else "Tómale una foto (opcional). Ayuda a otros negocios a encontrarlo.",
                fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(12.dp))
    SaveButton(onSave)
    Text(if (app.settings.shareCatalog) "Al catálogo Vitrina solo va el código, el nombre y la foto. Nunca tus precios."
        else "No compartes tus productos con el catálogo Vitrina (Configuración → Productos y catálogo).",
        fontSize = 12.sp, lineHeight = 16.sp, color = ex.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
    Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
        RemoveButton(label = "Quitar de la lista") { u.onRemove(e) }
    }
}

private fun unitWord(u: String) = com.vitrinapos.data.Units.label(u).lowercase()

@Composable
private fun CatChip(text: String, on: Boolean, onClick: () -> Unit) {
    val ex = AppTheme.extra
    Text(text, Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
        .border(1.dp, if (on) MaterialTheme.colorScheme.primary else ex.line, RoundedCornerShape(99.dp)).clickable(onClick = onClick)
        .padding(horizontal = 11.dp, vertical = 5.dp),
        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

/** "Se vende por": abre "¿Cómo lo vendes?" (unidad, funda, libra, galón…). */
@Composable
private fun UnitPickField(label: String, unit: String, modifier: Modifier, onPick: (String) -> Unit) {
    val ex = AppTheme.extra
    var open by remember { mutableStateOf(false) }
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
        .border(1.dp, ex.line, RoundedCornerShape(12.dp)).clickable { open = true }.padding(horizontal = 12.dp, vertical = 7.dp)) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ex.muted, maxLines = 1)
        Text("${com.vitrinapos.data.Units.label(unit)} ▾", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (open) com.vitrinapos.ui.components.UnitPickerDialog(unit, onPick = { onPick(it); open = false }, onDismiss = { open = false })
}

/** Un campo que se elige de una lista ("Libra ▾"). */
@Composable
private fun PickField(label: String, value: String, options: List<Pair<String, String>>, modifier: Modifier, onPick: (String) -> Unit) {
    val ex = AppTheme.extra
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ex.line, RoundedCornerShape(12.dp)).clickable(enabled = options.isNotEmpty()) { open = true }.padding(horizontal = 12.dp, vertical = 7.dp)) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ex.muted, maxLines = 1)
            Text(if (options.isEmpty()) value else "$value ▾", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (options.isEmpty()) ex.muted else MaterialTheme.colorScheme.onSurface)
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (k, v) -> DropdownMenuItem({ Text(v) }, { open = false; onPick(k) }) }
        }
    }
}

// ---------------- Computadora ----------------

@Composable
private fun ScanDesktop(
    u: ScanUi, onQuick: (Boolean) -> Unit, onSave: () -> Unit, onOpen: (ScanEntry, Boolean) -> Unit, onFinish: () -> Unit, onCode: (String) -> Unit,
    onGrid: (ScanEntry) -> Unit,
) {
    val ex = AppTheme.extra
    val counts = ScanCreate.counts(u.entries)
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Escanear y crear", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            if (u.wedgeSeen) Chip("● Lector conectado", MaterialTheme.colorScheme.primary, ex.okSoft, size = 13)
            Spacer(Modifier.width(10.dp))
            com.vitrinapos.ui.HelpButton()
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = onFinish, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.5.dp, ex.line)) {
                Text("Terminar", fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            StatCard("Escaneados", counts.scanned.toString(), "", Modifier.weight(1f))
            StatCard("Del catálogo Vitrina", counts.catalog.toString(), "salieron solos", Modifier.weight(1f), tone = 1)
            StatCard("Nuevos", counts.fresh.toString(), "escritos una vez", Modifier.weight(1f))
            StatCard("Falta precio", counts.noPrice.toString(), "ponlos abajo", Modifier.weight(1f), tone = 2)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Surface(Modifier.width(430.dp).fillMaxHeight(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
                Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Último escaneado", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.weight(1f))
                        Text("Modo rápido", fontSize = 12.5.sp, color = ex.muted)
                        Spacer(Modifier.width(8.dp))
                        Switch(u.quick, onQuick, Modifier.height(24.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    if (u.editingNew && u.current != null && u.busy == null) NewProductForm(u, onSave, compact = true)
                    else {
                        CurrentCard(u, onSave, desktop = true)
                        if (u.current == null && u.busy == null) WaitingForCode(onCode)
                        Text(buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Enter") }
                            append(" guarda y espera el siguiente código. Con el ")
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("modo rápido") }
                            append(" solo escaneas: los precios los pones después en la lista.")
                        }, fontSize = 12.5.sp, color = ex.muted, lineHeight = 19.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
            SessionGrid(u, onOpen, onGrid, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/** Sin nada escaneado todavía: qué hacer y, sin lector, escribir el código. */
@Composable
private fun WaitingForCode(onCode: (String) -> Unit) {
    val ex = AppTheme.extra
    var code by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(62.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.QrCodeScanner, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Pasa un producto por el lector", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            Text("Si otro negocio ya lo tiene, sale con nombre y foto.", fontSize = 12.5.sp, color = ex.muted)
        }
    }
    Spacer(Modifier.height(12.dp))
    BoxField("¿Sin lector? Escribe el código", code, { code = it.filter { c -> c.isLetterOrDigit() || c == '-' } }, Modifier.fillMaxWidth(),
        keyboard = KeyboardType.Number, big = false, placeholder = "7460000000000", onEnter = { code.trim().takeIf { it.isNotEmpty() }?.let(onCode); code = "" })
}

@Composable
private fun StatCard(label: String, value: String, sub: String, modifier: Modifier, tone: Int = 0) {
    val ex = AppTheme.extra
    val (bg, border, fg) = when (tone) {
        1 -> Triple(if (ex.isDark) Color(0xFF1C2A40) else blueSoft, if (ex.isDark) Color(0xFF2A3D5C) else Color(0xFFCDDCF5), if (ex.isDark) Color(0xFF8FB4F0) else blue)
        2 -> Triple(ex.warnSoft, ex.warn.copy(alpha = 0.25f), ex.warn)
        else -> Triple(MaterialTheme.colorScheme.surface, ex.line, MaterialTheme.colorScheme.onSurface)
    }
    Surface(modifier.fillMaxHeight(), shape = RoundedCornerShape(16.dp), color = bg, border = BorderStroke(1.dp, border)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp).heightIn(min = 58.dp)) {
            Text(label, fontSize = 12.5.sp, color = ex.muted, maxLines = 1)
            Text(value, fontSize = 26.sp, fontWeight = FontWeight.Black, color = fg)
            if (sub.isNotEmpty()) Text(sub, fontSize = 12.sp, color = ex.muted, maxLines = 1)
        }
    }
}

/**
 * "Esta sesión" en la computadora: como Excel, con Costo, Precio y Tengo que se escriben ahí mismo y se guardan solos. Al
 * final de cada fila, el zafacón; con la fila elegida (un clic), la tecla Supr (o delete en la Mac) hace lo mismo.
 */
@Composable
private fun SessionGrid(u: ScanUi, onOpen: (ScanEntry, Boolean) -> Unit, onSave: (ScanEntry) -> Unit, modifier: Modifier) {
    val ex = AppTheme.extra
    var filter by remember { mutableStateOf(0) }
    val counts = ScanCreate.counts(u.entries)
    val rows = when (filter) {
        1 -> u.entries.filter { it.productId == null }
        2 -> u.entries.filter { it.origin == ScanCreate.NEW }
        else -> u.entries
    }
    val list = rememberLazyListState()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val focus = remember { HashMap<Pair<String, Int>, FocusRequester>() }
    fun requester(code: String, col: Int) = focus.getOrPut(code to col) { FocusRequester() }
    fun move(code: String, col: Int, dRow: Int, dCol: Int) {
        val i = rows.indexOfFirst { it.code == code }
        if (i < 0) return
        val r = (i + dRow).coerceIn(0, rows.lastIndex)
        val c = (col + dCol).coerceIn(0, 2)
        scope.launch {
            if (r < list.firstVisibleItemIndex || r > list.firstVisibleItemIndex + list.layoutInfo.visibleItemsInfo.size - 2) list.scrollToItem(r)
            delay(16)
            runCatching { requester(rows[r].code, c).requestFocus() }
        }
    }
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Esta sesión", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.weight(1f))
                Segments(listOf("Todos", "Falta precio · ${counts.noPrice}", "Nuevos · ${counts.fresh}"), filter) { filter = it }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(36.dp))
                GridHead("Producto", Modifier.weight(1f))
                GridHead("Código", Modifier.width(132.dp))
                GridHead("Costo", Modifier.width(100.dp).padding(start = 6.dp))
                GridHead("Precio", Modifier.width(100.dp).padding(start = 6.dp))
                GridHead("Tengo", Modifier.width(74.dp).padding(start = 6.dp))
                Spacer(Modifier.width(42.dp))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
            if (rows.isEmpty()) Text(if (u.entries.isEmpty()) "Lo que escanees sale aquí. Los precios se ponen aquí mismo." else "Nada en este filtro.",
                color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 18.dp))
            TouchLazyColumn(Modifier.weight(1f), state = list) {
                itemsIndexed(rows, key = { _, e -> e.code }) { i, e ->
                    val cur = e.code == u.current?.code
                    val rowFocus = requester(e.code, -1)
                    var picked by remember { mutableStateOf(false) }
                    val rowShape = RoundedCornerShape(10.dp)
                    Row(Modifier.fillMaxWidth().clip(rowShape).background(if (cur) ex.okSoft else Color.Transparent)
                        .then(if (picked) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, rowShape) else Modifier)
                        .focusRequester(rowFocus).onFocusChanged { picked = it.isFocused }
                        .onKeyEvent { k ->
                            // Supr (o "delete" en la Mac) con la fila elegida: la quita, igual que el zafacón.
                            // Solo con la fila misma elegida: en una celda, Supr y borrar son de la celda.
                            if (picked && k.type == KeyEventType.KeyDown && (k.key == Key.Delete || k.key == Key.Backspace)) { u.onRemove(e); true } else false
                        }
                        .clickable {
                            // Uno al que le falta el nombre se escribe a la izquierda; los demás se quedan elegidos en la lista.
                            val form = e.productId == null && (e.origin == ScanCreate.NEW || e.name.isBlank())
                            onOpen(e, form)
                            if (!form) runCatching { rowFocus.requestFocus() }
                        }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                            ProductImage(e.photo, e.name.ifBlank { "?" }, Modifier.size(26.dp), shape = RoundedCornerShape(7.dp), textSize = 10)
                        }
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(Modifier.weight(1f).padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(e.name.ifBlank { "Falta el nombre" }, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = if (e.name.isBlank()) ex.muted else MaterialTheme.colorScheme.onSurface, modifier = Modifier.align(Alignment.CenterVertically))
                            if (ScanCreate.status(e) != ScanStatus.READY) StatusChip(e, Modifier.align(Alignment.CenterVertically))
                        }
                        Text(e.code, Modifier.width(132.dp), fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        GridCell(e.cost?.let(::moneyText).orEmpty(), Modifier.width(100.dp).padding(start = 6.dp), requester(e.code, 0), u.wedgeCode,
                            onMove = { dr, dc -> move(e.code, 0, dr, dc) }) { t -> Money.parse(t).let { v -> if (v != e.cost) onSave(e.copy(cost = v)) } }
                        GridCell(e.price?.takeIf { it > 0 }?.let(::moneyText).orEmpty(), Modifier.width(100.dp).padding(start = 6.dp), requester(e.code, 1), u.wedgeCode,
                            placeholder = "—", onMove = { dr, dc -> move(e.code, 1, dr, dc) }) { t ->
                            val v = Money.parse(t)
                            if (v != null && v > 0 && v != e.price) onSave(e.copy(price = v))
                        }
                        GridCell(e.stock.fmtQty(), Modifier.width(74.dp).padding(start = 6.dp), requester(e.code, 2), u.wedgeCode,
                            onMove = { dr, dc -> move(e.code, 2, dr, dc) }) { t -> parseQty(t)?.takeIf { it >= 0 && it != e.stock }?.let { onSave(e.copy(stock = it)) } }
                        Box(Modifier.width(42.dp), contentAlignment = Alignment.CenterEnd) {
                            IconButton(onClick = { u.onRemove(e) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.Delete, "Quitar de la lista", tint = ex.muted, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                    if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                }
            }
            val offRows = rows.any { it.origin == ScanCreate.OFF }
            Text("Muévete con las flechas como en Excel · se guarda solo · el zafacón (o Supr) quita de la lista" + if (offRows) " · ${VitrinaCatalog.OFF_CREDIT}" else "",
                fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun GridHead(text: String, modifier: Modifier) =
    Text(text, modifier, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, maxLines = 1)

@Composable
private fun Segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val ex = AppTheme.extra
    Row(Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, ex.line, RoundedCornerShape(10.dp))) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Text(l, Modifier.background(if (on) ex.okSoft else Color.Transparent).clickable { onSelect(i) }.padding(horizontal = 12.dp, vertical = 6.dp),
                fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            if (i < labels.lastIndex) Box(Modifier.width(1.dp).height(28.dp).background(ex.line))
        }
    }
}

/** Una celda de la lista: se escribe encima, Enter o las flechas pasan a otra y se guarda sola. */
@Composable
private fun GridCell(
    value: String, modifier: Modifier, focus: FocusRequester, wedge: Pair<String, Long>?, placeholder: String = "",
    onMove: (Int, Int) -> Unit, onCommit: (String) -> Unit,
) {
    val ex = AppTheme.extra
    var tfv by remember(value) { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var focused by remember { mutableStateOf(false) }
    val commit by rememberUpdatedState { if (tfv.text != value) onCommit(tfv.text) }
    // El lector escribió en esta celda: se quita lo que escribió.
    LaunchedEffect(wedge) { val c = wedge?.first ?: return@LaunchedEffect; if (tfv.text.endsWith(c)) tfv = TextFieldValue(tfv.text.removeSuffix(c)) }
    // Se guarda solo al rato de dejar de escribir.
    LaunchedEffect(tfv.text) { if (focused && tfv.text != value) { delay(1_200); commit() } }
    val shape = RoundedCornerShape(8.dp)
    BasicTextField(
        tfv, { tfv = it }, singleLine = true,
        textStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        modifier = modifier.height(34.dp).clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(if (focused) 2.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else ex.line, shape)
            .focusRequester(focus)
            .onFocusChanged { st ->
                if (st.isFocused && !focused) tfv = tfv.copy(selection = TextRange(0, tfv.text.length))
                if (!st.isFocused && focused) commit()
                focused = st.isFocused
            }
            .onPreviewKeyEvent { k ->
                if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val atStart = tfv.selection.collapsed && tfv.selection.start == 0
                val atEnd = tfv.selection.collapsed && tfv.selection.end == tfv.text.length
                when (k.key) {
                    Key.DirectionUp -> { commit(); onMove(-1, 0); true }
                    Key.DirectionDown, Key.Enter, Key.NumPadEnter -> { commit(); onMove(1, 0); true }
                    Key.DirectionLeft -> if (atStart || tfv.selection.length == tfv.text.length) { commit(); onMove(0, -1); true } else false
                    Key.DirectionRight -> if (atEnd || tfv.selection.length == tfv.text.length) { commit(); onMove(0, 1); true } else false
                    else -> false
                }
            },
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 9.dp), contentAlignment = Alignment.CenterStart) {
                if (tfv.text.isEmpty()) Text(placeholder, fontSize = 14.sp, color = ex.muted)
                inner()
            }
        },
    )
}
