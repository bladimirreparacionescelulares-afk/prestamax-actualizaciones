package com.vitrinapos.ui.screens

import com.vitrinapos.data.envaseMovesOfSale
import com.vitrinapos.data.envasesOfClient
import com.vitrinapos.data.mainEcf
import com.vitrinapos.data.pointsOfSale
import com.vitrinapos.data.onOffer
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.percentText
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.data.fullName
import com.vitrinapos.Screen
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Totals
import com.vitrinapos.data.fmtQty
import com.vitrinapos.db.Product
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.data.GiftCards
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.CountBadge
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.QtyStepper
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.StockPill
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlin.math.ceil
import com.vitrinapos.ui.components.TouchLazyRow
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyVerticalGrid
import androidx.compose.runtime.saveable.rememberSaveable

/** Busca por código exacto (lector o escáner) y agrega al carrito. */
fun AppState.addByCode(code: String, products: List<Product>): Boolean {
    var c = code.trim()
    if (c.isEmpty()) return false
    // "20*7501…": la cantidad delante del código (la escribió la persona o el lector). Solo si el código completo no es de un producto.
    if (repo.packForCode(c, products) == null && repo.productForCode(c, products) == null) com.vitrinapos.data.SellTimes.parse(c)?.let { t ->
        if (t.rest.isEmpty()) return false
        if (t.error != null) { platform.scanFeedback(false); toastError(t.error!!); return true }
        sellTimes = t.qty; c = t.rest
    }
    // El código de una presentación (la funda): se vende completa (con "20*", 20 fundas).
    repo.packForCode(c, products)?.let { (owner, k) -> addScannedPack(owner, k); return true }
    val p = repo.productForCode(c, products)
    // ¿Es una etiqueta de báscula (peso variable)? Va antes que el código guardado de un producto por peso: la etiqueta
    // cambia con cada peso, así que se cobra lo que dice (nunca 1 libra por haberla guardado como código).
    if (addScaleCode(c, products, p)) return true
    if (p == null) {
        // ¿Es el IMEI de un equipo en existencia?
        val u = repo.availableUnits.value.firstOrNull { it.serial.equals(c, ignoreCase = true) } ?: return false
        val owner = products.firstOrNull { it.id == u.productId } ?: return false
        if (addUnit(owner, u.serial)) added("Agregado: ${owner.fullName} · IMEI ${u.serial}")
        return true
    }
    addScanned(p)
    return true
}

/**
 * La presentación escaneada (o elegida en "No conozco este código") entra completa: la funda de 100 a su precio; con "20*",
 * 20 fundas. [note] va detrás de "Agregado: …" en el aviso.
 */
fun AppState.addScannedPack(owner: Product, k: com.vitrinapos.data.Pack, note: String? = null): Boolean {
    if (areaBlocked(owner.id)) return false
    val n = takeSellTimes() ?: 1
    if (!addPack(owner, k, n.toDouble())) return false
    // Sin aviso en Vender (el carrito brilla); con [note] (lo de "No conozco este código") sí sale la pastilla de arriba.
    val msg = "Agregado: ${if (n > 1) "$n × " else ""}${owner.fullName} · ${k.label(settingsNow.currencySymbol)}"
    if (note != null) toast("$msg · $note") else added(msg)
    return true
}

/**
 * Un producto escaneado (o elegido en "No conozco este código") entra a la venta: "Cada caja vende solo su área", "20*"
 * (lo pesado y lo que tiene presentaciones u ofertas abre "Vender rápido" con 20), la báscula conectada y las existencias.
 * [note] va detrás de "Agregado: …" en el aviso (fuera de Vender; en Vender no sale aviso). Devuelve true si entró o se abrió la ventana para terminar de agregarlo.
 */
fun AppState.addScanned(p: Product, note: String? = null): Boolean {
    // Áreas del negocio: "Cada caja vende solo su área" (avisa dónde se cobra).
    if (areaBlocked(p.id)) return false
    // "20*" y el código: entran 20 (lo pesado y lo que tiene presentaciones u ofertas abre "Vender rápido" con 20).
    takeSellTimes()?.let { n -> return addTimes(p, n).also { if (it && note != null) toast(note) } }
    // Producto por peso con la báscula conectada: se pesa.
    if (weighsLive(p)) { if (!weighNow(p)) weighing = p.id; note?.let { toast(it) }; return true }
    if (!addToCart(p)) return false
    // En Vender no se avisa que entró, pero la nota sí ("Código guardado"): es de otra cosa.
    if (note != null && current == Screen.Pos) toast(note.replaceFirstChar { it.uppercase() })
    else added("Agregado: ${p.fullName}" + (note?.let { " · $it" } ?: ""))
    return true
}

@Composable
fun PosScreen(wide: Boolean) {
    val app = LocalAppState.current
    val catalog by app.repo.products.collectAsState()
    // Vender y cobrar en caja: lo apartado en los pedidos por cobrar no está disponible (la existencia que se ve baja).
    val openOrders by app.repo.openOrders.collectAsState()
    val products = remember(catalog, openOrders, app.cartOrderId) {
        val held = if (openOrders.isEmpty()) emptyMap() else app.reserved(openOrders)
        if (held.isEmpty()) catalog else catalog.map { p -> held[p.id]?.let { p.copy(stock = p.stock - it) } ?: p }
    }
    val categories by app.repo.categories.collectAsState()
    // "20*" delante: el próximo producto entra 20 veces (si se volvió a Vender con la cantidad puesta, se ve otra vez).
    var query by rememberSaveable { mutableStateOf(app.sellTimes?.let { "$it* " } ?: "") }
    val times = remember(query) { com.vitrinapos.data.SellTimes.parse(query) }
    val search = times?.rest ?: query
    fun setQuery(t: String) { query = t; app.sellTimes = com.vitrinapos.data.SellTimes.parse(t)?.qty }
    // Cuando la cantidad se usa (se tocó o se escaneó el producto), el "20*" sale del buscador y queda lo que se buscaba.
    var seenUsed by rememberSaveable { mutableStateOf(app.sellTimesUsed) }
    androidx.compose.runtime.LaunchedEffect(app.sellTimesUsed) {
        if (app.sellTimesUsed == seenUsed) return@LaunchedEffect
        seenUsed = app.sellTimesUsed
        com.vitrinapos.data.SellTimes.parse(query)?.takeIf { it.qty != null }?.let { query = it.rest }
    }
    var category by rememberSaveable { mutableStateOf<Long?>(null) }
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val s = app.settings
    // Farmacia: al mantener presionado un medicamento salen sus equivalentes (1.73).
    var equiv by remember { mutableStateOf<com.vitrinapos.db.Product?>(null) }
    equiv?.let { e -> EquivalentsSheet(e, products, onAdd = { app.tapProduct(it) }, onDismiss = { equiv = null }) }
    /** Un código leído (cámara o lector USB/Bluetooth): al carrito; la etiqueta de báscula con su peso; si no existe, crearlo. */
    fun onCode(code: String) {
        // Cambiar por otro producto (84): el vale de cambio paga como el cambio (sale arriba del carrito).
        if (com.vitrinapos.data.ChangeVouchers.looksLikeCode(code) && products.none { it.code.equals(code.trim(), true) }) {
            scope.launch { app.useVoucherCode(code) }
        } else if (GiftCards.looksLikeCode(code) && products.none { it.code.equals(code.trim(), true) }) {
            app.open(Screen.GiftRedeem(GiftCards.normalize(code)))
        } else if (app.sees(com.vitrinapos.data.Feature.TALLER) && com.vitrinapos.data.parseRepairCode(code) != null && products.none { it.code.equals(code, true) }) {
            // El recibo del taller (REP-0042 o el QR con el enlace): la tarjeta rápida de la orden; el carrito no se toca.
            scope.launch { app.showRepairByCode(code) }
        } else if (Ticket.parseSaleCode(code) != null && products.none { it.code.equals(code.trim(), true) }) {
            scope.launch { app.openSaleByCode(code) }
        } else if (!app.addByCode(code, products)) {
            val c = (com.vitrinapos.data.SellTimes.parse(code)?.rest?.ifBlank { null } ?: code).trim()
            app.platform.scanFeedback(false)
            // "No conozco este código": se elige cuál de los productos es y queda guardado (ver UnknownCodeDialog).
            if (app.canAskUnknownCode(c)) app.unknownCode = c
            else {
                app.toast("No hay producto con el código $c")
                if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) app.open(Screen.ProductForm(presetCode = c))
            }
        }
    }
    val scanner = rememberBarcodeScanner { code -> onCode(code) }
    // Escanear enseguida: el lector de códigos (escribe como un teclado, rápido y con Enter) se toma en cualquier parte de
    // Vender, sin tocar el buscador. Nunca si la persona está escribiendo en otro campo (la nota, el nombre del cliente…).
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    // El cursor va al buscador solo con teclado de verdad: en el celular no sale el teclado de la pantalla.
    val autoFocus = remember { app.platform.hasHardwareKeyboard() }
    fun focusSearch() { if (autoFocus && !com.vitrinapos.ui.TypingFocus.active) runCatching { searchFocus.requestFocus() } }
    val onWedge by androidx.compose.runtime.rememberUpdatedState<(String) -> Boolean> { code ->
        val c = code.trim()
        val mine = products.any { it.code.equals(c, true) }
        when {
            com.vitrinapos.ui.TypingFocus.active -> false
            // "No conozco este código" abierta: lo que lea el lector va a su buscador (o se ignora), no a la venta.
            app.unknownCode != null -> false
            // Carnet de permisos (87): solo sirve en la ventana que pide permiso; aquí no se busca ni se agrega nada.
            com.vitrinapos.data.StaffCards.looksLike(c) -> { app.platform.scanFeedback(false); app.toast("El carnet solo sirve cuando la app pide permiso"); true }
            // Los tickets del lavadero y las reservas son de su pantalla.
            !mine && (com.vitrinapos.data.Washes.looksLikeCode(c) || com.vitrinapos.data.Bookings.looksLikeCode(c) || com.vitrinapos.data.WashMembers.codeIn(c) != null) -> false
            else -> {
                app.wedgeSeen = true
                // "20*" escrito en el buscador y luego el lector: entran 20. Con una cantidad que no vale, se avisa y no entra nada.
                val typed = com.vitrinapos.data.SellTimes.parse(query)
                val own = com.vitrinapos.data.SellTimes.parse(c)
                // Si el cursor estaba en el buscador, lo que escribió el lector no se queda ahí.
                query = ""
                if (own == null && typed?.error != null) {
                    app.sellTimes = null
                    app.platform.scanFeedback(false); app.toastError(typed.error!!)
                } else {
                    if (own == null && typed?.qty != null) app.sellTimes = typed.qty
                    onCode(c)
                }
                true
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val stop = com.vitrinapos.ui.ScanWedge.listen { code -> onWedge(code) }
        onDispose { stop() }
    }
    // Al abrir Vender (o volver), después de agregar algo y al cerrar las ventanas: el cursor en el buscador.
    val dialogOpen = app.scaleProblem != null || app.scaleDup != null || app.scaleNoStock != null || app.weighing != null || app.packPicker != null ||
        app.unitPicker != null || app.askPricePicker != null || app.variantPicker != null || app.typingWeight || equiv != null || app.unknownCode != null || app.holdAsk || app.heldResume != null ||
        app.scannedRepair != null
    // Ventas en espera: "Poner en espera" (botón o F8) y, al retomar una con precios que cambiaron, qué precio queda.
    if (app.holdAsk) { if (app.cart.isEmpty()) app.holdAsk = false else HoldDialog(app) }
    HeldResumeDialog(app)
    // El recibo del taller escaneado: la tarjeta rápida de la orden (entregar y cobrar, verla o enviarle una novedad).
    RepairScanCardHost()
    // Cambiar por otro producto: "¿No va a escoger ahora?" (la ✕ del aviso o al salir de Vender con el cambio sin usar).
    VoucherAskDialog()
    androidx.compose.runtime.LaunchedEffect(app.cart.size, dialogOpen) {
        if (dialogOpen) return@LaunchedEffect
        kotlinx.coroutines.delay(60)
        focusSearch()
    }
    // Báscula conectada: la franja del peso arriba (con Tara y Cero) y los "Pesables". Mientras se ve, la báscula queda abierta.
    val bar = app.scaleBarOn(s)
    androidx.compose.runtime.DisposableEffect(bar) {
        if (bar) app.liveScale.acquire(app.settingsNow)
        onDispose { if (bar) app.liveScale.release() }
    }
    // Teclas de la computadora: F9 Tara, F10 Cero, F7 Escribir peso, F8 En espera y F12 Cobrar.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val stop = com.vitrinapos.ui.FunctionKeys.listen { n ->
            when (n) {
                12 -> { if (app.cart.isNotEmpty() && app.weighing == null) app.open(if (app.onlySendsOrders()) Screen.OrderNew else Screen.Checkout); app.cart.isNotEmpty() }
                8 -> { if (app.cart.isNotEmpty() && app.weighing == null && app.heldResume == null) app.holdAsk = true; app.cart.isNotEmpty() }
                else -> app.scaleKey(n)
            }
        }
        onDispose { stop() }
    }
    // Lo que escribió la báscula de teclado no se queda en el buscador.
    androidx.compose.runtime.LaunchedEffect(app.scaleTyped) {
        val t = app.scaleTyped?.first ?: return@LaunchedEffect
        if (query.endsWith(t)) query = query.removeSuffix(t).trimEnd()
    }
    val listView = app.settings.posView == "LIST"
    // Áreas del negocio: un equipo de un área ve solo sus productos; el de las dos áreas elige arriba "Todo · Colmado · Ferretería".
    // Lo que se escanea se busca en todo el catálogo: si es de otra área y "Cada caja vende solo su área", se avisa dónde se cobra.
    val areas by app.repo.areas.collectAsState()
    val visible = remember(areas, s, app.user) { app.visibleAreas(s) }
    var posArea by rememberSaveable { mutableStateOf<Long?>(null) }
    val areaChoices = remember(areas, visible) { if (!app.areasOn(s)) emptyList() else app.activeAreas().filter { visible == null || it.id in visible } }
    val shownProducts = remember(products, visible, posArea, areas) {
        if (!app.areasOn(s)) products
        else products.filter { p -> val a = app.repo.areaOf(p, s); (visible == null || a in visible) && (posArea == null || a == posArea) }
    }
    // Se calcula solo cuando cambian los productos, la búsqueda o la categoría (no en cada toque del carrito).
    val list = remember(shownProducts, search, category) {
        val matching = shownProducts.filter { (category == null || it.categoryId == category) && it.matches(search) }
        // Las variantes de un mismo producto salen en una sola tarjeta (al buscar, cada una por separado).
        if (search.isNotBlank()) matching else {
            val seen = HashSet<String>()
            matching.filter { p -> p.variantGroup.isBlank() || seen.add(p.variantGroup) }
        }
    }

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (bar) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                ScaleStrip(wide)
                Spacer(Modifier.height(12.dp))
                PesablesSection(wide, products)
                if (wide) Text("Todos los productos", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 12.dp))
            }
            // Turnos en la TV: "Turno 12 · Llamar siguiente" (solo si la TV del negocio tiene turnos).
            // Envases retornables (74): "🍺 Devolver envases" (el cliente trae envases sin comprar), solo si el negocio tiene envases.
            val envCat = rememberEnvaseCatalog()
            if (app.turnCallOn(s) || envCat.active.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (wide) Alignment.End else Alignment.Start), verticalAlignment = Alignment.CenterVertically) {
                DevolverEnvasesButton(envCat)
                if (app.turnCallOn(s)) TurnCallChip()
            }
            // Cambiar por otro producto: en el celular el cambio sale arriba (en la computadora, arriba del carrito).
            if (!wide) ChangeBanner(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                // En el celular, el texto corto: así caben el escáner, la vista y la ayuda (?) sin apretar el buscador.
                SearchBox(
                    query, ::setQuery,
                    when {
                        app.pharmaOn(s) -> if (wide) "Nombre, código o principio activo" else "Nombre, código o activo"
                        scanner != null -> if (wide) "Buscar por nombre o código" else "Nombre o código"
                        else -> if (wide) "Buscar o escanear código (lector USB)" else "Buscar o escanear"
                    },
                    Modifier.weight(1f).focusRequester(searchFocus).testTag("vender-buscar"),
                    scanField = true,
                    trailingExtra = times?.let { t -> { SellTimesBadge(t) } },
                    visual = SellTimesVisual,
                    onSubmit = {
                        if (times?.error != null) app.toast(times.error!!)
                        else if (times != null && search.isBlank()) app.toast("Ahora escanea o toca el producto: entra ${times.qty} veces")
                        else if (times != null) { app.sellTimes = times.qty; if (app.addByCode(search, products)) query = "" }
                        else if (com.vitrinapos.data.ChangeVouchers.looksLikeCode(query) && products.none { it.code.equals(query.trim(), true) }) {
                            val q = query; query = ""
                            scope.launch { app.useVoucherCode(q) }
                        } else if (GiftCards.looksLikeCode(query) && products.none { it.code.equals(query.trim(), true) }) {
                            val q = query; query = ""
                            app.open(Screen.GiftRedeem(GiftCards.normalize(q)))
                        } else if (app.sees(com.vitrinapos.data.Feature.TALLER) && com.vitrinapos.data.parseRepairCode(query) != null && products.none { it.code.equals(query.trim(), true) }) {
                            val q = query; query = ""
                            scope.launch { app.showRepairByCode(q) }
                        } else if (Ticket.parseSaleCode(query) != null && products.none { it.code.equals(query.trim(), true) }) {
                            val q = query; query = ""
                            scope.launch { app.openSaleByCode(q) }
                        } else if (app.addByCode(query, products)) query = ""
                        // Un código escrito a mano que no es de ningún producto (y no hay nombres así): "No conozco este código".
                        else if (list.isEmpty() && com.vitrinapos.data.CodeLink.looksLikeCode(query) && app.canAskUnknownCode(query.trim())) {
                            app.platform.scanFeedback(false)
                            app.unknownCode = query.trim(); query = ""
                        }
                    },
                )
                if (scanner != null) {
                    Spacer(Modifier.width(8.dp))
                    SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear códigos", primary = true) { app.open(Screen.Scanner(ScanMode.SALE)) }
                }
                Spacer(Modifier.width(8.dp))
                PosViewToggle(listView) { list -> scope.launch { app.repo.updateSettings { it.copy(posView = if (list) "LIST" else "GRID") } } }
                // Vender no tiene título arriba: la ayuda (?) va al final del buscador.
                Spacer(Modifier.width(2.dp))
                com.vitrinapos.ui.HelpButton("2.1")
            }
            // "Listo para escanear": el lector se toma aquí aunque el cursor no esté en el buscador.
            if (times != null) SellTimesHint(times, wide, Modifier.padding(start = 20.dp, end = 16.dp, bottom = 4.dp))
            else if (!com.vitrinapos.ui.TypingFocus.active && (autoFocus || app.wedgeSeen)) ScanReadyHint(wide, Modifier.padding(start = 20.dp, end = 16.dp, bottom = 4.dp))
            if (app.areasOn(s)) PosAreaBar(areaChoices, visible, posArea) { posArea = it }
            // Solo las categorías que tienen productos a la vista: sin las vacías y, con áreas, la caja de la ferretería no ve "Víveres".
            val shownCats = remember(categories, shownProducts) { com.vitrinapos.data.Categories.withProducts(categories, shownProducts) }
            if (shownCats.isNotEmpty()) {
                TouchLazyRow(Modifier.testTag("vender-categorias"), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { CategoryChip("Todos", category == null) { category = null } }
                    items(shownCats, key = { it.id }) { c -> CategoryChip(c.name, category == c.id) { category = if (category == c.id) null else c.id } }
                }
            }
            Box(Modifier.weight(1f)) {
                when {
                    visible != null && visible.isEmpty() -> EmptyState(
                        Icons.Rounded.ShoppingCart, "No tienes productos en este equipo",
                        "Este equipo vende ${com.vitrinapos.data.Areas.listLabel(areas, com.vitrinapos.data.Areas.deviceAreas(s, app.repo.deviceId))} y tú trabajas en " +
                            com.vitrinapos.data.Areas.listLabel(areas, com.vitrinapos.data.Areas.userAreas(app.repo.currentUser.value)) + ". Pide que te cambien el área en Configuración → Áreas del negocio.",
                    )
                    products.isEmpty() -> EmptyState(
                        Icons.Rounded.ShoppingCart, "Aún no hay productos",
                        "Registra tus productos con foto y precio para empezar a vender.",
                    ) { if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) Button(onClick = { app.open(Screen.ProductForm()) }) { Text("Nuevo producto") } }
                    list.isEmpty() -> EmptyState(Icons.Rounded.SearchOff, "Sin resultados", "No hay productos que coincidan con \"$search\".") {
                        if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) OutlinedButton(onClick = { app.open(Screen.ProductForm(presetCode = search.takeIf { q -> q.none { it == ' ' } })) }) { Text("Crear producto") }
                    }
                    listView -> TouchLazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = (if (!wide && app.cart.isNotEmpty()) 96.dp else 16.dp) + if (!wide && app.heldSales.isNotEmpty()) 46.dp else 0.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (bar && !wide && app.cart.isNotEmpty()) item(key = "pesado") { ScaleCartPreview() }
                        items(list, key = { it.id }) { p ->
                            val group = if (query.isBlank() && p.variantGroup.isNotBlank()) products.filter { it.variantGroup == p.variantGroup } else emptyList()
                            if (group.size > 1) ProductListRow(p, group.sumOf { app.qtyInCart(it.id) }, variants = group.size, onAdd = { app.variantPicker = p.variantGroup }, onEdit = {})
                            else ProductListRow(
                                p, app.qtyInCart(p.id), onAdd = { app.tapProduct(p) },
                                onEdit = { if (app.pharmaOn(s) && p.activeIngredient.isNotBlank()) equiv = p else if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) app.open(Screen.ProductForm(p.id)) },
                                onRemove = { app.removeOne(p.id) },
                            )
                        }
                    }
                    else -> TouchLazyVerticalGrid(
                        columns = GridCells.Adaptive(if (wide) 170.dp else 150.dp),
                        modifier = Modifier.testTag("vender-productos"),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = (if (!wide && app.cart.isNotEmpty()) 96.dp else 16.dp) + if (!wide && app.heldSales.isNotEmpty()) 46.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (bar && !wide && app.cart.isNotEmpty()) item(key = "pesado", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { ScaleCartPreview() }
                        items(list, key = { it.id }) { p ->
                            val group = if (query.isBlank() && p.variantGroup.isNotBlank()) products.filter { it.variantGroup == p.variantGroup } else emptyList()
                            if (group.size > 1) VariantTile(p, group, group.sumOf { app.qtyInCart(it.id) }) { app.variantPicker = p.variantGroup }
                            else ProductTile(
                                p, app.qtyInCart(p.id), onAdd = { app.tapProduct(p) },
                                onEdit = { if (app.pharmaOn(s) && p.activeIngredient.isNotBlank()) equiv = p else if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) app.open(Screen.ProductForm(p.id)) },
                                onRemove = { app.removeOne(p.id) },
                            )
                        }
                    }
                }
                // Celular: las ventas en espera en una fila arriba de la barra del carrito (se ven aunque el carrito esté vacío).
                if (!wide && (app.cart.isNotEmpty() || app.heldSales.isNotEmpty())) Column(Modifier.align(Alignment.BottomCenter)) {
                    if (app.heldSales.isNotEmpty()) HeldChips(app, Modifier.padding(top = 4.dp, bottom = if (app.cart.isEmpty()) 12.dp else 0.dp))
                    if (app.cart.isNotEmpty()) CartBar(app, Modifier.padding(12.dp))
                }
            }
        }
        if (wide) {
            Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.width(360.dp).fillMaxHeight()) {
                CartPanel(app)
            }
        }
    }
}

/** "× 20" al final del buscador de Vender (en rojo si la cantidad no vale). */
@Composable
private fun SellTimesBadge(t: com.vitrinapos.data.SellTimes.Parsed) {
    val ok = t.qty != null
    Text(if (ok) "× ${t.qty}" else "1 a ${com.vitrinapos.data.SellTimes.MAX}", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1,
        modifier = Modifier.padding(start = 4.dp).clip(RoundedCornerShape(99.dp)).background(if (ok) MaterialTheme.colorScheme.primary else AppTheme.extra.danger)
            .padding(horizontal = 10.dp, vertical = 3.dp).testTag("multiplicador"))
}

/** El "20*" del buscador en negrita. */
private object SellTimesVisual : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val end = com.vitrinapos.data.SellTimes.parse(text.text)?.prefix?.trimEnd()?.length ?: 0
        if (end == 0) return androidx.compose.ui.text.input.TransformedText(text, androidx.compose.ui.text.input.OffsetMapping.Identity)
        val b = androidx.compose.ui.text.AnnotatedString.Builder(text)
        b.addStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.ExtraBold), 0, end)
        return androidx.compose.ui.text.input.TransformedText(b.toAnnotatedString(), androidx.compose.ui.text.input.OffsetMapping.Identity)
    }
}

/** Debajo del buscador con "20*": qué va a pasar (o por qué la cantidad no vale). */
@Composable
private fun SellTimesHint(t: com.vitrinapos.data.SellTimes.Parsed, wide: Boolean, modifier: Modifier = Modifier) {
    if (t.qty == null) {
        Text("${t.error}. Escribe, por ejemplo, 20* y luego el producto.", fontSize = 12.5.sp, color = AppTheme.extra.danger, maxLines = 2, modifier = modifier)
        return
    }
    val times = "${t.qty} ${if (t.qty == 1) "vez" else "veces"}"
    Text(if (wide) "El próximo producto que escanees o toques entra $times. Sirve con el lector." else "El próximo producto entra $times.",
        fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** "● Listo para escanear": pasa el lector de códigos y el producto entra al carrito, sin tocar el buscador. */
@Composable
private fun ScanReadyHint(wide: Boolean, modifier: Modifier = Modifier) {
    val ok = AppTheme.extra.ok
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(ok))
        Spacer(Modifier.width(6.dp))
        Text("Listo para escanear", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = ok, maxLines = 1)
        Text(if (wide) " · pasa el lector y el producto entra al carrito" else " · pasa el lector", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Vender con áreas: en un equipo de las dos áreas, "Todo · Colmado · Ferretería"; en uno de un área, solo su nombre. A la
 * derecha, este equipo y sus áreas ("Celular · las dos áreas").
 */
@Composable
private fun PosAreaBar(choices: List<com.vitrinapos.db.Area>, visible: List<Long>?, selected: Long?, onSelect: (Long?) -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val dev = com.vitrinapos.data.Areas.deviceName(s, app.repo.deviceId).ifBlank { app.repo.localDeviceName }
    val what = when {
        choices.size > 1 && choices.size == app.activeAreas().size -> if (choices.size == 2) "las dos áreas" else "todas las áreas"
        else -> choices.joinToString(" y ") { it.name }
    }
    val chips: @Composable (Modifier) -> Unit = { m ->
        Row(m.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (choices.size > 1) {
                AreaChip(null, "Todo", selected == null) { onSelect(null) }
                choices.forEach { a -> AreaChip(a, a.name, selected == a.id) { onSelect(if (selected == a.id) null else a.id) } }
            } else choices.firstOrNull()?.let { a -> AreaChip(a, a.name, true) {} }
        }
    }
    val tag: @Composable (Modifier) -> Unit = { m ->
        if (what.isNotBlank()) Text("$dev · $what", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = m.widthIn(max = 260.dp)
                .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 8.dp, vertical = 3.dp))
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
        // En el celular, el equipo va arriba a la derecha y los chips debajo, a lo ancho (así no se cortan).
        if (maxWidth < 600.dp) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tag(Modifier.align(Alignment.End)); chips(Modifier.fillMaxWidth())
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            chips(Modifier.weight(1f)); tag(Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    com.vitrinapos.ui.components.FlatFilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.onBackground,
            selectedLabelColor = MaterialTheme.colorScheme.background,
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProductTile(p: Product, inCart: Double, onAdd: () -> Unit, onEdit: () -> Unit, onRemove: (() -> Unit)? = null) {
    val app = LocalAppState.current
    val limit = app.stockLimit(p.id)
    val canAdd = limit == null || inCart < limit - 1e-9
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(if (inCart > 0) 2.dp else 1.dp, if (inCart > 0) AppTheme.extra.cta else AppTheme.extra.line),
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onAdd, onLongClick = onEdit),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box {
                ProductImage(p.imagePath, p.name, Modifier.fillMaxWidth().aspectRatio(1.15f), RoundedCornerShape(13.dp), textSize = 28)
                StockPill(p, Modifier.align(Alignment.TopStart).padding(6.dp))
                if (inCart > 0) CountBadge(inCart.fmtQty())
                if (p.onOffer) OfferBadge(p, Modifier.align(Alignment.BottomStart).padding(6.dp))
            }
            Text(p.fullName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp, modifier = Modifier.height(34.dp))
            // El precio va solo en su línea (completo aunque aparezcan los botones de quitar y agregar). En oferta, el de antes tachado.
            // Mientras la venta va por mayor, al lado: "· mayor RD$45".
            ProductPrice(p, 16.sp)
            WholesaleTileHint(app, p, 12.5.sp, own = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.code, fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                // Si ya está en el carrito, se puede quitar uno sin ir al cobro.
                if (inCart > 0 && onRemove != null) {
                    Box(
                        Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Remove, "Quitar uno", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(6.dp))
                }
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(11.dp))
                        // En oscuro (2.5) el botón va gris con la cruz verde, para no encandilar.
                        .background(if (canAdd && !AppTheme.extra.isDark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest).clickable(onClick = onAdd),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Add, "Agregar", modifier = Modifier.size(20.dp),
                        tint = if (!canAdd) AppTheme.extra.muted else if (AppTheme.extra.isDark) MaterialTheme.colorScheme.primary else Color.White)
                }
            }
            if (inCart > 0 && !canAdd && limit != null) Text("Máximo: ${limit.fmtQty()} en stock", fontSize = 11.sp, color = AppTheme.extra.warn)
        }
    }
}

/**
 * El precio de un producto en Vender. En oferta: el precio de antes tachado y el de la oferta en naranja; con descuento,
 * el rebajado en rojo. El rebajado nunca se corta (si no cabe, se acorta el de antes).
 */
@Composable
fun ProductPrice(p: Product, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) {
    val sym = LocalAppState.current.settings.currencySymbol
    if (!p.onOffer) {
        Text(Money.format(p.price, sym), fontWeight = FontWeight.Bold, fontSize = size, color = MaterialTheme.colorScheme.secondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
        return
    }
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(Money.format(p.price, sym), fontSize = size * 0.75f, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = androidx.compose.ui.text.TextStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough),
            modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(5.dp))
        Text(com.vitrinapos.data.Money.whole(com.vitrinapos.data.Offers.effectivePrice(p), sym), fontWeight = FontWeight.ExtraBold, fontSize = size,
            color = if (com.vitrinapos.data.Offers.discountActive(p)) AppTheme.extra.danger else AppTheme.extra.cta, maxLines = 1, softWrap = false)
    }
}

/** El letrero de un producto rebajado: naranja "Oferta −17 %" con oferta, rojo "−10 %" con descuento. */
@Composable
fun OfferBadge(p: Product, modifier: Modifier = Modifier) {
    val discount = com.vitrinapos.data.Offers.discountActive(p)
    Text(com.vitrinapos.data.Offers.badge(p), color = Color.White, fontSize = if (discount) 12.sp else 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(50)).background(if (discount) AppTheme.extra.danger else AppTheme.extra.cta).padding(horizontal = 8.dp, vertical = 2.dp))
}

/** Botón para ver los productos de Vender en cuadrícula (con fotos) o en lista (más a la vista). Se guarda en este equipo. */
@Composable
fun PosViewToggle(list: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(3.dp)) {
        listOf(Triple(androidx.compose.material.icons.Icons.Rounded.GridView, "Ver en cuadrícula", false), Triple(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ViewList, "Ver en lista", true)).forEach { (icon, label, value) ->
            val on = list == value
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(9.dp)).background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable(onClickLabel = label) { onChange(value) },
                contentAlignment = Alignment.Center,
            ) { Icon(icon, label, tint = if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.muted) }
        }
    }
}

/** Un producto en la vista de lista de Vender: foto o iniciales, nombre, código y existencia, precio y el botón para agregar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProductListRow(p: Product, inCart: Double, onAdd: () -> Unit, onEdit: () -> Unit, onRemove: (() -> Unit)? = null, variants: Int = 0) {
    val app = LocalAppState.current
    val limit = if (variants > 0) null else app.stockLimit(p.id)
    val canAdd = limit == null || inCart < limit - 1e-9
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
            .border(if (inCart > 0) 2.dp else 1.dp, if (inCart > 0) AppTheme.extra.cta else AppTheme.extra.line, RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onAdd, onLongClick = onEdit).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // La cantidad va entre − y + (no encima de la foto, que tapaba las iniciales).
        ProductImage(p.imagePath, p.name, Modifier.size(44.dp), RoundedCornerShape(10.dp), textSize = 15)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(if (variants > 0) p.name else p.fullName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 17.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = when {
                variants > 0 -> "$variants opciones"
                // Farmacia: el principio activo y el laboratorio, para reconocer el genérico.
                app.pharmaOn(app.settings) && p.activeIngredient.isNotBlank() -> listOfNotNull(listOf(p.activeIngredient, p.strength).filter { it.isNotBlank() }.joinToString(" "),
                    p.lab.takeIf { it.isNotBlank() }, if (p.trackStock == 1L) "${p.stock.fmtQty()} und" else null).joinToString(" · ")
                else -> listOfNotNull(p.code.takeIf { it.isNotBlank() }, if (p.trackStock == 1L) "${p.stock.fmtQty()} ${if (p.stock == 1.0) "unidad" else "und"}" else null).joinToString(" · ")
            }
            // El precio bajo el nombre: así el nombre usa todo el ancho aunque aparezcan − cantidad +. En oferta, el de antes tachado y el letrero.
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProductPrice(p, 14.5.sp, Modifier.weight(1f, fill = false))
                WholesaleTileHint(app, p)
                if (p.onOffer) { Spacer(Modifier.width(6.dp)); OfferBadge(p) }
            }
            if (detail.isNotBlank()) Text(detail, fontSize = 12.sp, color = if (p.trackStock == 1L && p.stock <= 0 && variants == 0) AppTheme.extra.danger else AppTheme.extra.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (inCart > 0 && onRemove != null) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onRemove),
                contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Remove, "Quitar uno", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp)) }
            Text(inCart.fmtQty(), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = AppTheme.extra.cta, maxLines = 1,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.widthIn(min = 28.dp).padding(horizontal = 2.dp))
        } else if (inCart > 0) {
            Text(inCart.fmtQty(), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = AppTheme.extra.cta, modifier = Modifier.padding(end = 6.dp))
        }
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (canAdd && !AppTheme.extra.isDark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest).clickable(onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (variants > 0) androidx.compose.material.icons.Icons.Rounded.UnfoldMore else Icons.Rounded.Add, "Agregar", modifier = Modifier.size(20.dp),
                tint = if (!canAdd) AppTheme.extra.muted else if (AppTheme.extra.isDark) MaterialTheme.colorScheme.primary else Color.White)
        }
    }
}

/**
 * Brilla un momento (0.6 s) cuando sube la cantidad del carrito y el celular vibra suave: así se sabe que entró, sin
 * aviso que tape nada. 1 = recién agregado, 0 = quieto.
 */
@Composable
private fun cartPulse(app: AppState): Float {
    val count = app.cartCount
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pulse = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(count) {
        val grew = count > app.cartSeenCount + 1e-9
        app.cartSeenCount = count
        if (grew) {
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            pulse.snapTo(1f)
            pulse.animateTo(0f, androidx.compose.animation.core.tween(600))
        }
    }
    return pulse.value
}

@Composable
private fun CartBar(app: AppState, modifier: Modifier) {
    app.promoCart.observe()
    // Promociones: el total con lo que la caja rebaja sola.
    val totals = app.repo.totalsFor(app.promoCart.lines(), app.cartDiscount, app.settings)
    // Envases retornables: lo que se cobra lleva el depósito (no es venta).
    val envCat = rememberEnvaseCatalog()
    val envNet = com.vitrinapos.data.Envases.net(app.cartEnvases(envCat))
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) com.vitrinapos.ui.components.ConfirmDialog(
        "Vaciar el carrito", "Se quitan los ${app.cartCount.fmtQty()} artículos de esta venta.", "Vaciar",
        onConfirm = { app.clearCart() }, onDismiss = { confirmClear = false }, destructive = true,
    )
    // Vender y cobrar en caja: el equipo que no cobra arma el pedido y lo envía a la caja. Con la configuración que se ve
    // (app.settings): si cambian lo que hace este equipo, la barra cambia al momento.
    val sends = app.onlySendsOrders(app.settings)
    val pulse = cartPulse(app)
    // Temporada (Navidad, Día de las Madres…): la barra es el talón del ticket, con el serrucho arriba y su adorno.
    val season = app.cartSeason(app.settings)
    val look = season?.let { rememberSeasonLook(it) }
    val ink = if (look != null) Color.White else MaterialTheme.colorScheme.inverseOnSurface
    val holdColor = if (look != null) Color.White.copy(alpha = 0.9f) else Color(0xFF5FD3B5)
    Surface(
        onClick = { app.open(if (sends) Screen.OrderNew else Screen.Checkout) },
        shape = if (look != null) remember { ZigzagShape(bottom = false, tooth = 14.dp, depth = 7.dp, corner = 20.dp) } else RoundedCornerShape(20.dp),
        color = if (look != null) look.talon2 else MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 10.dp,
        border = if (pulse > 0.01f) BorderStroke((3 * pulse).dp, MaterialTheme.colorScheme.primary.copy(alpha = pulse)) else null,
        modifier = modifier.fillMaxWidth().graphicsLayer { val k = 1f + 0.025f * pulse; scaleX = k; scaleY = k }.testTag("barra-carrito"),
    ) {
      Box(if (look != null) Modifier.background(look.talonBrush).testTag("carrito-temporada") else Modifier) {
        if (look != null) SeasonParticles(look, Modifier.matchParentSize(), count = 8)
        Row(Modifier.padding(start = 6.dp, end = 16.dp, top = if (look != null) 16.dp else 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { confirmClear = true }) {
                Icon(Icons.Rounded.DeleteOutline, "Vaciar carrito", tint = if (look != null) Color.White else androidx.compose.ui.graphics.Color(0xFFFF5C5C), modifier = Modifier.size(26.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${app.cartCount.fmtQty()} artículos", color = ink.copy(alpha = if (look != null) 0.85f else 0.7f), fontSize = 12.sp)
                    // El adorno pequeño va al lado de "5 artículos" (no le quita espacio al total).
                    if (look != null) { Spacer(Modifier.width(8.dp)); SeasonMiniOrnament(look) }
                }
                Text(Money.format(totals.total + envNet, app.settings.currencySymbol), color = ink, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1, softWrap = false)
            }
            // En espera: guarda esta venta y deja el carrito listo para el siguiente cliente.
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).border(1.5.dp, holdColor, RoundedCornerShape(12.dp))
                    .clickable(onClickLabel = "Poner en espera") { app.holdAsk = true }.testTag("espera-boton-cel"),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Pause, "Poner en espera", tint = holdColor, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(8.dp))
            // Con temporada el botón va blanco con la letra del color de la temporada (se lee sobre el talón).
            val ctaBg = if (look != null) Color.White else AppTheme.extra.cta
            val ctaInk = if (look != null) androidx.compose.ui.graphics.lerp(look.frame, Color.Black, 0.2f) else AppTheme.extra.onCta
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(ctaBg).padding(horizontal = 18.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (sends) "Enviar a caja" else "Cobrar", color = ctaInk, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = ctaInk, modifier = Modifier.size(18.dp))
                }
                if (look?.info?.bow == true) SeasonBow(Modifier.align(Alignment.TopCenter).offset(y = (-13).dp).size(24.dp, 18.dp))
            }
        }
      }
    }
}

/** Carrito lateral en pantallas grandes (Windows y tabletas). */
@Composable
private fun CartPanel(app: AppState) {
    val s = app.settings
    var pickClient by remember { mutableStateOf(false) }
    val clients by app.repo.clients.collectAsState()
    app.promoCart.observe()
    val totals = app.repo.totalsFor(app.promoCart.lines(), app.cartDiscount, s)
    // Envases retornables: debajo de cada producto con envase, su depósito (se agrega y se quita con el producto).
    val envCat = rememberEnvaseCatalog()
    val envLines = app.cartEnvaseLines(envCat)
    val envNet = com.vitrinapos.data.Envases.net(com.vitrinapos.data.Envases.forSale(envLines, app.cartEnvBack, envCat.byId))
    // Temporada (opción B): marco fino del color, fondo apenas teñido, los productos en papel de ticket y el total en un
    // talón. Solo en las fechas que programa Vitrina POS (y si el negocio no lo apagó); si no, el carrito de siempre.
    val season = app.cartSeason(s)
    val look = season?.let { rememberSeasonLook(it) }
    Box(Modifier.fillMaxSize().then(if (look != null) Modifier.background(look.background).border(3.dp, look.frame).testTag("carrito-temporada") else Modifier)) {
    if (look != null) SeasonCorner(app, look)
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Ventas en espera: pestañas arriba del carrito ("Actual · 2", "Juan · 3 · 4 min", "+ Nueva").
        if (app.heldSales.isNotEmpty()) { HeldTabs(app); Divider() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (look != null) Arrangement.SpaceBetween else Arrangement.Start,
            modifier = if (season != null) Modifier.fillMaxWidth().padding(end = seasonCornerSpace(season)) else Modifier) {
            // Con temporada, "Venta actual" se ve completo y el cliente se acorta ("Consumidor fi…") si no cabe junto al adorno.
            Text("Venta actual", style = MaterialTheme.typography.titleMedium, modifier = if (look != null) Modifier else Modifier.weight(1f),
                color = look?.title ?: Color.Unspecified, fontWeight = if (look != null) FontWeight.Bold else null, maxLines = if (look != null) 1 else Int.MAX_VALUE, softWrap = look == null)
            TextButton(onClick = { pickClient = true }, modifier = if (look != null) Modifier.weight(1f, fill = false) else Modifier) {
                Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                Text(app.cartClient?.name ?: "Consumidor final", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp),
                    fontWeight = if (look != null) FontWeight.Bold else null)
            }
        }
        // Venta al por mayor (85): el cliente por mayor y el botón "Por mayor".
        WholesaleCartHeader(app)
        CartClientPoints(app)
        ChangeBanner()
        if (app.cart.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Toca un producto para agregarlo", color = AppTheme.extra.muted)
            }
        } else if (look != null) {
            // El ticket crece con los productos y, si son muchos, se desliza adentro (el talón queda abajo).
            Box(Modifier.weight(1f).fillMaxWidth()) {
                SeasonPaper(look, Modifier.fillMaxWidth()) {
                    TouchLazyColumn {
                        itemsIndexed(app.cart) { i, line ->
                            CartLineRow(app, i, line, compact = true, ticket = look)
                            envLines.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let { EnvaseChildRows(it, s.currencySymbol, hint = envLines.indexOfFirst { e -> e.isNotEmpty() } == i) }
                        }
                    }
                }
            }
        } else {
            TouchLazyColumn(Modifier.weight(1f)) {
                itemsIndexed(app.cart) { i, line ->
                    CartLineRow(app, i, line, compact = true)
                    envLines.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let { EnvaseChildRows(it, s.currencySymbol, hint = envLines.indexOfFirst { e -> e.isNotEmpty() } == i) }
                }
            }
        }
        WholesaleSavingBar(app)
        // Promociones: "Le falta 1 Malta…" y el cupón.
        PromoCartBlock(app, app.promoCart.result, app.promoCart.any)
        if (look != null) {
            SeasonTalon(look, Modifier.fillMaxWidth()) { SeasonTotals(totals, s.currencySymbol, s.taxName, envNet) }
        } else {
            Divider()
            TotalsBlock(totals, s.currencySymbol, s.taxName)
            EnvaseTotalRows(totals.total, envNet, s.currencySymbol)
        }
        PointsEarnLine(app, totals.total)
        PromoSaved(app, app.promoCart.result.saved)
        // Vender y cobrar en caja: la nota para la caja y "Enviar a caja" (en lugar de Cobrar si este equipo no cobra).
        val prepares = app.preparesOrders(s)
        val sends = app.onlySendsOrders(s)
        var nameError by remember { mutableStateOf(false) }
        if (prepares && app.cartOrderId == null) {
            // En el panel no va la explicación: deja espacio a los productos del carrito.
            CallNameField(app.cartCallName, { app.setCartCallName(it); nameError = false }, nameError, hint = false)
            com.vitrinapos.ui.components.TextInput(app.cartNote, { app.cartNote = it.take(200) }, "Nota para caja")
            if (s.orderReserve) Text("La mercancía queda apartada mientras el cliente paga", fontSize = 11.sp, color = AppTheme.extra.muted)
        }
        val scope = com.vitrinapos.ui.components.rememberSafeScope()
        var sending by remember { mutableStateOf(false) }
        if (prepares && app.cartOrderId == null) {
            val send: () -> Unit = { if (app.cartCallName.isBlank()) nameError = true else if (!sending) { sending = true; scope.launch { app.sendToCaja(if (s.fiscalEnabled && app.cartClient?.docId?.filter { it.isDigit() }?.length in listOf(9, 11)) 31 else 0); sending = false } } }
            if (sends) Button(
                onClick = send, enabled = app.cart.isNotEmpty() && !sending, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFF0E7C66), contentColor = androidx.compose.ui.graphics.Color.White),
            ) { Text(if (sending) "Enviando…" else "🧾 Enviar a caja" + if (app.platform.isDesktop) " (F12)" else "", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            else OutlinedButton(onClick = send, enabled = app.cart.isNotEmpty() && !sending, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
                Text(if (sending) "Enviando…" else "🧾 Enviar a caja", fontWeight = FontWeight.Bold)
            }
        }
        val pulse = cartPulse(app)
        val holdButton: @Composable (Modifier) -> Unit = { m ->
            OutlinedButton(
                onClick = { app.holdAsk = true }, enabled = app.cart.isNotEmpty(), modifier = m.height(54.dp).testTag("espera-boton"), shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(Icons.Rounded.Pause, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                Text("En espera" + if (app.platform.isDesktop) " (F8)" else "", fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 16.sp)
            }
        }
        if (sends && app.cartOrderId == null) {
            holdButton(Modifier.fillMaxWidth())
            Text("Este equipo no cobra: solo prepara pedidos", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.align(Alignment.CenterHorizontally))
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            holdButton(Modifier.weight(0.42f))
            val enabled = app.cart.isNotEmpty()
            val cobrar = @Composable { m: Modifier ->
                Button(
                    onClick = { app.open(Screen.Checkout) },
                    enabled = enabled,
                    // Brilla un momento al agregar (en lugar del aviso).
                    modifier = m.height(54.dp).graphicsLayer { val k = 1f + 0.03f * pulse; scaleX = k; scaleY = k }.testTag("cobrar-panel")
                        .then(if (look != null) Modifier.clip(RoundedCornerShape(16.dp)).background(if (enabled) look.buttonBrush else androidx.compose.ui.graphics.SolidColor(look.frame.copy(alpha = 0.35f))) else Modifier),
                    shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = if (look != null) ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = look.buttonInk, disabledContainerColor = Color.Transparent, disabledContentColor = look.buttonInk.copy(alpha = 0.7f))
                    else ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
                    // Con temporada el color va detrás (recortado a la forma) y el botón es transparente: la sombra que el botón
                    // levanta con el mouse encima se veía por dentro, como un rectángulo oscuro (Mac). Sin sombra: con el mouse
                    // encima solo se aclara parejo, siguiendo la forma.
                    elevation = if (look != null) ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp) else ButtonDefaults.buttonElevation(),
                ) { Text("Cobrar ${Money.format(totals.total + envNet, s.currencySymbol)}" + if (app.platform.isDesktop) " (F12)" else "", fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 17.sp) }
            }
            if (look != null) SeasonButtonBackground(look, enabled, Modifier.weight(0.58f)) { cobrar(Modifier.fillMaxWidth()) }
            else cobrar(Modifier.weight(0.58f))
        }
        if (app.cart.isNotEmpty()) TextButton(onClick = { app.clearCart() }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Vaciar carrito", color = look?.title ?: Color.Unspecified) }
    }
    }
    if (pickClient) {
        ClientPickerDialog(clients, onPick = { app.cartClient = it; pickClient = false }, onNew = { pickClient = false; app.open(Screen.ClientForm()) }, onDismiss = { pickClient = false })
    }
    WholesaleAuthDialog(app)
}

/** Tarjeta de un producto con variantes (color, capacidad…): al tocarla se elige cuál. */
@Composable
fun VariantTile(p: Product, group: List<Product>, inCart: Double, onClick: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    Surface(
        onClick = onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(if (inCart > 0) 2.dp else 1.dp, if (inCart > 0) AppTheme.extra.cta else AppTheme.extra.line),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box {
                ProductImage(p.imagePath, p.name, Modifier.fillMaxWidth().aspectRatio(1.15f), RoundedCornerShape(13.dp), textSize = 28)
                com.vitrinapos.ui.components.Pill("${group.size} opciones", Color.White, MaterialTheme.colorScheme.primary, Modifier.align(Alignment.TopStart).padding(6.dp))
                if (inCart > 0) CountBadge(inCart.fmtQty())
            }
            Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp, modifier = Modifier.height(34.dp))
            val min = group.minOf { it.price }; val max = group.maxOf { it.price }
            Text(if (min == max) Money.format(min, sym) else "Desde " + Money.format(min, sym), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.secondary, maxLines = 1)
            Text(group.joinToString(" · ") { it.variantName.ifBlank { "Base" } }, fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun CartLineRow(app: AppState, index: Int, line: CartLine, compact: Boolean = false, ticket: SeasonLook? = null) {
    var edit by remember { mutableStateOf(false) }
    val s = app.settings
    val scale = line.scale.isNotEmpty()
    Row(Modifier.fillMaxWidth().clickable(enabled = !scale) { edit = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        // El color y las iniciales son los del producto (la funda y las ofertas se ven iguales a la unidad).
        // En el ticket de temporada no va la foto (como un ticket de verdad): así cabe el monto con sus puntitos.
        if (ticket == null) {
            ProductImage(line.imagePath, line.name.substringBefore(" · "), Modifier.size(if (compact) 44.dp else 52.dp), textSize = 14)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            // Áreas del negocio: cada línea con el punto de color de su área (una venta puede llevar de las dos).
            val lineArea = if (app.areasOn(s) && app.activeAreas().size > 1) app.areaOf(app.repo.products.value.firstOrNull { it.id == line.productId }) else null
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (lineArea != null) { AreaDot(lineArea, 9.dp); Spacer(Modifier.width(6.dp)) }
                Text(line.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
            }
            // Con productos de distinta tasa (18 %, 16 %, exento) cada línea dice la suya.
            val rateTag = if (Itbis.mixed(app.cart.map { it.rate(s.taxRate) })) line.rate(s.taxRate) else null
            if (scale) Text(scaleLineText(app, line), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            else if (line.offerSaving > 0) Text(
                // En oferta: el precio de antes tachado y el de la oferta en naranja.
                androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough)) { append(Money.format(line.listPrice, s.currencySymbol)) }
                    append(" ")
                    // Con descuento del producto, en rojo con su por ciento.
                    if (line.listPct > 0) withStyle(androidx.compose.ui.text.SpanStyle(color = AppTheme.extra.danger, fontWeight = FontWeight.Bold)) { append(Money.format(line.price, s.currencySymbol) + " −${line.listPct} %") }
                    else withStyle(androidx.compose.ui.text.SpanStyle(color = AppTheme.extra.cta, fontWeight = FontWeight.Bold)) { append(Money.format(line.price, s.currencySymbol) + " oferta") }
                    append(" · ${Money.format(line.amount, s.currencySymbol)}")
                },
                fontSize = 12.sp, color = AppTheme.extra.muted,
            )
            // Temporada: como en un ticket, el precio, los puntitos y el monto.
            else if (ticket != null) TicketLine(
                // Con 1 solo el monto; con más, el precio de cada uno ("245.00 c/u", sin la moneda para que quepa).
                { Text(if (line.qty == 1.0) "" else Money.format(line.price, "") + " c/u", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                { Text(Money.format(line.amount, s.currencySymbol), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) },
                ticket.dots, Modifier.fillMaxWidth().padding(top = 1.dp),
            )
            else Text(
                "${Money.format(line.price, s.currencySymbol)} · ${Money.format(line.amount, s.currencySymbol)}",
                fontSize = 12.sp, color = AppTheme.extra.muted,
            )
            // Venta al por mayor: "Por mayor" o "Precio fijo" con el precio de detalle tachado, o "No se vende por mayor".
            WholesaleLineTag(app, line)
            if (rateTag != null) com.vitrinapos.ui.components.ItbisPill(rateTag, Modifier.padding(top = 2.dp))
            // 100 sueltas al precio de la funda: "100 unidades = 1 funda (RD$145.00)".
            if (line.deal && line.packQty > 1.0) app.repo.products.value.firstOrNull { it.id == line.productId }
                ?.let { com.vitrinapos.data.Packs.autoNote(line, it, s.currencySymbol) }
                ?.let { Text(it, fontSize = 12.sp, color = AppTheme.extra.ok, maxLines = 2, modifier = Modifier.testTag("carrito-funda-sola")) }
            if (line.serials.isNotEmpty()) Text("IMEI " + line.serials.joinToString(", "), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, maxLines = 3)
            // Servicio con precio y costo al vender: lo que se escribió ("Samsung A15 · 356789…").
            if (line.detail.isNotBlank()) Text(line.detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // Promociones: "🏷️ Lleva 3, paga 2 · −RD$45.00" o "🥪 Combo desayuno".
            PromoLineNote(app, index)
            CartPharmaNotes(line.productId)
            PointsLineHint(line.productId)
        }
        if (scale) Text(Money.format(line.amount, s.currencySymbol), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        else QtyStepper(line.qty, { app.setLineQty(index, it) })
        // Zafacón rojo: quita el producto del carrito de una vez.
        Spacer(Modifier.width(if (compact) 4.dp else 8.dp))
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.dangerSoft).clickable(onClickLabel = "Quitar del carrito") { app.removeLine(index) },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Delete, "Quitar del carrito", tint = AppTheme.extra.danger, modifier = Modifier.size(20.dp)) }
    }
    var pendingPrice by remember { mutableStateOf<Pair<Double, Long>?>(null) }
    fun apply(qty: Double, price: Long) {
        if (qty <= 0) { app.setLineQty(index, 0.0); return }
        // Con otro precio, la oferta o la funda que puso el carrito queda fija (ya no se vuelve a repartir).
        // Un precio puesto a mano ya no es "la oferta": el ticket no dice "Antes".
        if (index in app.cart.indices) { app.cart[index] = line.copy(price = price, deal = line.deal && price == line.price, listPrice = if (price == line.price) line.listPrice else 0, listPct = if (price == line.price) line.listPct else 0); app.setLineQty(index, qty) }
    }
    // Vender y cobrar en caja: los precios del pedido los cambia la caja según la regla (Sí, Con PIN o No).
    val orderRule = if (app.cartOrderId != null) s.orderPrices else null
    var orderPrice by remember { mutableStateOf<Pair<Double, Long>?>(null) }
    val canChange = when (orderRule) {
        // Un servicio con precio y costo al vender: el precio se escribe cada vez (no pide el permiso).
        null -> app.can(com.vitrinapos.data.Permission.CHANGE_PRICES) ||
            app.repo.products.value.firstOrNull { it.id == line.productId }?.let { it.askPrice == 1L && it.isService == 1L } == true
        com.vitrinapos.data.Orders.PRICES_NO -> false
        else -> true
    }
    if (edit) LineEditDialog(line, canChangePrice = canChange, onDismiss = { edit = false }, onSave = { qty, price ->
        edit = false
        when {
            price != line.price && orderRule == com.vitrinapos.data.Orders.PRICES_PIN && app.cartPriceAuth.isBlank() -> orderPrice = qty to price
            // Por debajo del costo hace falta un administrador.
            price != line.price && price < line.cost && app.needsAdminAuth -> pendingPrice = qty to price
            else -> apply(qty, price)
        }
    })
    orderPrice?.let { (q, p) ->
        com.vitrinapos.ui.components.AdminAuthDialog(
            "Cambiar el precio del pedido",
            "${line.name}: ${Money.format(line.price, s.currencySymbol)} → ${Money.format(p, s.currencySymbol)}.",
            com.vitrinapos.data.AuthAction.PRICE, "${line.name}: ${Money.format(line.price, s.currencySymbol)} → ${Money.format(p, s.currencySymbol)}",
            onAuthorized = { who -> orderPrice = null; app.cartPriceAuth = who.ifBlank { "Administrador" }; apply(q, p) }, onDismiss = { orderPrice = null },
        )
    }
    pendingPrice?.let { (q, p) ->
        com.vitrinapos.ui.components.AdminAuthDialog(
            "Precio por debajo del costo",
            "${line.name} cuesta ${Money.format(line.cost, s.currencySymbol)} y lo quieres vender a ${Money.format(p, s.currencySymbol)}.",
            com.vitrinapos.data.AuthAction.BELOW_COST, "${line.name} a ${Money.format(p, s.currencySymbol)}",
            onAuthorized = { pendingPrice = null; apply(q, p) }, onDismiss = { pendingPrice = null },
        )
    }
}

@Composable
fun LineEditDialog(line: CartLine, canChangePrice: Boolean = true, onDismiss: () -> Unit, onSave: (Double, Long) -> Unit) {
    var qty by remember { mutableStateOf<Double?>(line.qty) }
    var price by remember { mutableStateOf<Long?>(line.price) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(line.name, maxLines = 2) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                QtyInput(qty, { qty = it }, "Cantidad")
                if (canChangePrice) MoneyInput(price, { price = it }, "Precio unitario", error = if ((price ?: 1) <= 0) "El precio debe ser mayor que cero" else null)
                else Text("Precio ${Money.format(line.price, LocalAppState.current.settings.currencySymbol)} · cambiarlo requiere el permiso \"Cambiar precios al vender\"", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { onSave(qty ?: 0.0, price ?: line.price) }, enabled = qty != null && price != null && (price ?: 0) > 0) { Text("Guardar") } },
        dismissButton = {
            Row {
                TextButton(onClick = { onSave(0.0, line.price) }) {
                    Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Quitar", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

@Composable
fun TotalsBlock(t: Totals, symbol: String, taxName: String) {
    Column {
        if (t.mixed) {
            // Varias tasas (18 %, 16 % o exento): lo que cuesta sin ITBIS y el ITBIS de cada tasa.
            if (t.discount > 0) KeyValue("Descuento", "-" + Money.format(t.discount, symbol), valueColor = AppTheme.extra.cta)
            KeyValue("Subtotal (sin $taxName)", Money.format(t.beforeTax, symbol))
            if (t.exempt > 0) Text("De eso, exento ${Money.format(t.exempt, symbol)}", fontSize = 12.sp, color = AppTheme.extra.muted,
                modifier = Modifier.padding(bottom = 2.dp))
            t.byRate.entries.sortedByDescending { it.key }.forEach { (rate, tax) -> KeyValue("$taxName ${percentText(rate)}", Money.format(tax, symbol)) }
        } else {
            KeyValue("Subtotal", Money.format(t.gross, symbol))
            if (t.discount > 0) KeyValue("Descuento", "-" + Money.format(t.discount, symbol), valueColor = AppTheme.extra.cta)
            if (t.tax > 0) KeyValue(if (t.taxIncluded) "$taxName incluido" else taxName, Money.format(t.tax, symbol))
        }
        KeyValue("Total", Money.format(t.total, symbol), strong = true)
    }
}

@Composable
fun CheckoutScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val clients by app.repo.clients.collectAsState()
    var method by remember { mutableStateOf(app.cartPayMethod?.takeIf { it != PaymentMethods.CREDIT || app.can(com.vitrinapos.data.Permission.SELL_CREDIT) } ?: PaymentMethods.CASH) }
    var received by remember { mutableStateOf<Long?>(null) }
    var pickClient by remember { mutableStateOf(false) }
    var discountDialog by remember { mutableStateOf(false) }
    var pendingDiscount by remember { mutableStateOf<Long?>(null) }
    var openAmount by remember { mutableStateOf<Long?>(null) }
    val openCash by app.repo.openCash.collectAsState()
    val cashBlocked = s.requireCash && openCash == null
    var busy by remember { mutableStateOf(false) }
    var confirmEmpty by remember { mutableStateOf(false) }
    // Versión mínima obligatoria: no se cobró porque esta versión es vieja (el carrito se queda).
    var mustUpdate by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(app.versionGate) { if (app.versionGate != com.vitrinapos.data.MinVersion.Gate.BLOCKED) mustUpdate = false }
    // Facturación electrónica: tipo de comprobante y datos del comprador.
    // Un pedido de la caja abre con el comprobante que pidió el vendedor.
    var ecfType by remember { mutableStateOf(app.cartEcfType?.let { com.vitrinapos.fiscal.EcfType.of(it) } ?: com.vitrinapos.fiscal.EcfType.CONSUMO) }
    var buyerId by remember(app.cartClient) { mutableStateOf(app.cartClient?.docId ?: "") }
    var buyerName by remember(app.cartClient) { mutableStateOf(app.cartClient?.name ?: "") }
    val buyerCheck = com.vitrinapos.fiscal.TaxId.check(buyerId)
    val needsRnc = s.fiscalEnabled && ecfType != com.vitrinapos.fiscal.EcfType.CONSUMO
    app.promoCart.observe()
    val totals = app.repo.totalsFor(app.promoCart.lines(), app.cartDiscount, s)
    // Envases retornables (74): el depósito de los envases y los que trajo el cliente (no es venta: va aparte del total).
    val envCat = rememberEnvaseCatalog()
    val envLines = app.cartEnvaseLines(envCat)
    val envItems = com.vitrinapos.data.Envases.forSale(envLines, app.cartEnvBack, envCat.byId)
    val envNet = com.vitrinapos.data.Envases.net(envItems)
    // Cambiar por otro producto (84): el cambio (un vale) paga primero; si lo nuevo cuesta menos, sobra (efectivo, vale o saldo).
    val voucher = app.cartVoucher
    val vSettle = voucher?.let { com.vitrinapos.data.ChangeVouchers.settle(totals.total, it.balance) }
    var leftChoice by remember(voucher?.code) { mutableStateOf(if (openCash != null) com.vitrinapos.data.ChangeVouchers.LEFT_CASH else com.vitrinapos.data.ChangeVouchers.LEFT_VALE) }
    val voucherOk = vSettle == null || vSettle.left == 0L || when (leftChoice) { com.vitrinapos.data.ChangeVouchers.LEFT_CASH -> openCash != null; com.vitrinapos.data.ChangeVouchers.LEFT_SALDO -> app.cartClient != null; else -> true }
    // Tarjetas de regalo de monto: pagan parte (o todo); el resto se cobra con la forma de pago.
    val giftTotal = ((vSettle?.use ?: 0L) + app.cartGiftPays.sumOf { it.amount }).coerceAtMost(totals.total)
    // Depósitos pagados en línea (reservas): se descuentan y van en la misma factura como pago con tarjeta.
    val unapplied by remember { app.repo.unappliedPaymentsFlow() }.collectAsState(emptyList())
    androidx.compose.runtime.LaunchedEffect(app.cartQuoteId, unapplied.size) {
        // El adelanto de una cotización pagado con enlace se descuenta al venderla.
        val q = app.cartQuoteId ?: return@LaunchedEffect
        unapplied.filter { p -> p.linkId?.let { app.repo.db.payLinkQueries.byId(it).executeAsOneOrNull()?.quoteId } == q }
            .forEach { if (it.id !in app.cartPrepaid) app.cartPrepaid.add(it.id) }
    }
    androidx.compose.runtime.LaunchedEffect(app.cartWashId, unapplied.size) {
        val wash = app.cartWashId ?: return@LaunchedEffect
        unapplied.filter { p -> p.bookingId?.let { app.repo.db.bookingQueries.byId(it).executeAsOneOrNull()?.washTicketId } == wash }
            .forEach { if (it.id !in app.cartPrepaid) app.cartPrepaid.add(it.id) }
    }
    val prepaidList = unapplied.filter { it.id in app.cartPrepaid }
    val prepaidTotal = prepaidList.sumOf { it.amount }
    val prepaidOver = prepaidTotal > totals.total - giftTotal
    // Farmacia: lo que cubre el seguro (ARS) no lo paga el cliente (1.72).
    val insured = app.cartInsurance?.covered?.coerceIn(0, totals.total) ?: 0L
    // Saldo a favor del cliente: con "Usar" paga lo que alcance (como una forma de pago más; el resto se cobra con otra).
    val balances by app.repo.creditBalances.collectAsState()
    val creditHas = app.cartClient?.id?.let { balances[it] } ?: 0L
    var useCredit by remember(app.cartClient?.id) { mutableStateOf(false) }
    val creditTotal = if (useCredit) minOf(creditHas, totals.total - giftTotal - prepaidTotal - insured).coerceAtLeast(0) else 0L
    // Saldo a favor: el cambio del efectivo se queda como saldo del cliente.
    var keepChange by remember(app.cartClient?.id) { mutableStateOf(false) }
    // Puntos para clientes: "Usar puntos de María" paga lo que se elija (no entra a la caja).
    val points = rememberPointsPay(app.cartClient?.id, (totals.total - giftTotal - creditTotal - prepaidTotal - insured).coerceAtLeast(0))
    val due = (totals.total - giftTotal - creditTotal - points.pay - prepaidTotal - insured + envNet).coerceAtLeast(0)
    // Los envases que trajo no pueden pasar lo que compra (para eso está "Devolver envases").
    val envOk = totals.total - giftTotal - creditTotal - points.pay - prepaidTotal - insured + envNet >= 0
    val payMethod = if (due == 0L && prepaidTotal > 0) PaymentMethods.CARD else if (points.pay > 0 && due == 0L) com.vitrinapos.data.Loyalty.METHOD
        else if (creditTotal > 0 && due == 0L) PaymentMethods.SALDO
        else if (giftTotal > 0 && due == 0L) PaymentMethods.GIFT else method
    // Caja y bancos: pago combinado (varias formas) y el banco de una transferencia.
    val combo = remember { androidx.compose.runtime.mutableStateListOf<com.vitrinapos.data.PayPart>().also { it.addAll(app.cartPays) } }
    val combined = payMethod == PaymentMethods.COMBINED
    val comboParts = combo.filter { it.amount > 0 }
    var transferAcc by remember { mutableStateOf(app.repo.transferAccountFor()?.id) }
    val change = (received ?: due) - due
    val bigConsumo = s.fiscalEnabled && ecfType == com.vitrinapos.fiscal.EcfType.CONSUMO && totals.total >= com.vitrinapos.fiscal.Ecf.RFCE_LIMIT
    val fiscalOk = !s.fiscalEnabled || ((!needsRnc && !bigConsumo) || (buyerCheck.valid && buyerName.isNotBlank()))
    // Venta a crédito: cliente con límite, abono inicial opcional y plazo.
    val credit = method == PaymentMethods.CREDIT
    var downPayment by remember { mutableStateOf<Long?>(null) }
    var downMethod by remember { mutableStateOf(PaymentMethods.CASH) }
    var creditDays by remember { mutableStateOf(s.creditDays) }
    var giveCredit by remember { mutableStateOf(false) }
    val creditClient = app.cartClient?.let { c -> clients.firstOrNull { it.id == c.id } ?: c }
    val owedNow by produceState(0L, creditClient?.id, credit, combined) { value = creditClient?.let { app.repo.clientBalance(it.id) } ?: 0L }
    val down = (downPayment ?: 0L).coerceAtLeast(0)
    val creditLeft = totals.total + envNet - down
    val overLimit = creditClient != null && owedNow + creditLeft > creditClient.creditLimit
    val creditOk = !credit || (creditClient != null && creditClient.creditLimit > 0 && down < totals.total + envNet && !overLimit && giftTotal == 0L && prepaidTotal == 0L && points.pay == 0L)
    // Centro de masajes: un paquete queda en la ficha del cliente, o de quien lo recibe si es un regalo.
    val allProducts by app.repo.products.collectAsState()
    val hasPackage = app.sees(com.vitrinapos.data.Feature.SPA, s) && app.cart.any { l -> (allProducts.firstOrNull { it.id == l.productId }?.sessions ?: 0L) > 0L }
    var gift by remember { mutableStateOf(false) }
    var giftTo by remember { mutableStateOf<com.vitrinapos.db.Client?>(null) }
    var giftFrom by remember(app.cartClient) { mutableStateOf(app.cartClient?.name ?: "") }
    var pickGift by remember { mutableStateOf(false) }
    val packageOk = !hasPackage || (if (gift) giftTo != null else app.cartClient != null)
    // Un plan del lavadero necesita su cliente (la membresía queda a su nombre).
    val washPlanOk = app.cartWashPlan == null || app.cartClient != null
    val insuranceOk = insured == 0L || (giftTotal == 0L && prepaidTotal == 0L && !credit)
    // Farmacia: un controlado no se cobra sin los datos de su receta (1.74).
    val rxOk = app.cart.none { l -> allProducts.firstOrNull { it.id == l.productId }?.controlled?.isNotEmpty() == true } || com.vitrinapos.data.Controlled.missing(app.cartRx) == null
    // Pago combinado: la suma exacta y, si deja una parte a crédito, con cliente y dentro de su límite.
    val comboCredit = comboParts.filter { it.method == PaymentMethods.CREDIT }.sumOf { it.amount }
    val comboOk = !combined || (com.vitrinapos.data.Banks.problem(comboParts, due, s.currencySymbol) == null &&
        (comboCredit == 0L || (creditClient != null && creditClient.creditLimit > 0 && owedNow + comboCredit <= creditClient.creditLimit)))
    val canPay = app.cart.isNotEmpty() && !busy && !prepaidOver && fiscalOk && !cashBlocked && creditOk && packageOk && washPlanOk && insuranceOk && rxOk && comboOk && envOk && points.ok && voucherOk &&
        (payMethod != PaymentMethods.CASH || (received ?: due) >= due)

    var noCopy by remember { mutableStateOf(false) }
    if (noCopy) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { noCopy = false },
        title = { Text("Sin internet no se puede facturar") },
        text = { Text("Este equipo no tiene copia del certificado: el administrador no activó “Firmar sin internet”. La venta queda en el carrito; cóbrala cuando vuelva la red.") },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { noCopy = false }) { Text("Entendido") } },
    )

    fun pay(print: Boolean) {
        if (busy) return
        busy = true
        // La venta se guarda aunque se salga de esta pantalla a mitad (si se cortara, podría quedar cobrada dos veces):
        // corre con la app, no con la pantalla. Lleva la marca del toque para que un toque repetido no la repita.
        val tap = scope.coroutineContext[com.vitrinapos.data.UiTap] ?: com.vitrinapos.data.UiTap()
        app.scope.launch(tap + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> app.toast(e.message ?: "Ocurrió un error") }) {
            val saleId = runCatching {
                val fiscal = if (s.fiscalEnabled) com.vitrinapos.data.FiscalChoice(
                    ecfType.code, if (buyerCheck.valid) buyerCheck.digits else "", if (buyerCheck.valid) buyerName.trim() else "",
                ) else null
                // Combinado con una sola forma con monto: se cobra como esa forma.
                val single = comboParts.singleOrNull()?.takeIf { combined }
                val method = single?.method ?: payMethod
                val pays = when {
                    combined && single == null -> comboParts
                    single?.method == PaymentMethods.TRANSFER -> listOf(single)
                    !combined && payMethod == PaymentMethods.TRANSFER && transferAcc != null -> listOf(com.vitrinapos.data.PayPart(PaymentMethods.TRANSFER, due, accountId = transferAcc))
                    else -> emptyList()
                }
                app.repo.recordSale(
                    // Promociones: las líneas con lo rebajado (iguales al carrito si no hay).
                    app.promoCart.lines(), app.cartClient, app.cartDiscount, method,
                    when { single != null -> single.received.coerceAtLeast(single.amount); combined -> 0; credit -> down; else -> received ?: due }, app.cartQuoteId, fiscal,
                    allowNoStock = app.canSellNoStock,
                    dueAt = if (credit) com.vitrinapos.data.Time.addDays(com.vitrinapos.data.Time.startOfDay(), creditDays) + 86_399_000L else null,
                    downMethod = if (credit && down > 0) downMethod else "",
                    giftClientId = if (hasPackage && gift) giftTo?.id else null, giftFrom = if (hasPackage && gift) giftFrom.trim() else "",
                    giftPays = listOfNotNull(voucher?.takeIf { (vSettle?.use ?: 0L) > 0 }?.let { com.vitrinapos.data.GiftPay(it.code, vSettle!!.use) }) + app.cartGiftPays.toList(),
                    washTicketId = app.cartWashId,
                    prepaid = prepaidList.map { it.id },
                    washPlan = app.cartWashPlan?.takeIf { wp -> app.cart.any { it.productId == wp.productId } },
                    insurance = app.cartInsurance,
                    rx = app.cartRx,
                    pays = pays,
                    orderId = app.cartOrderId,
                    priceAuthBy = app.cartPriceAuth,
                    creditPay = creditTotal,
                    keepChange = keepChange && app.cartClient != null && !combined && method == PaymentMethods.CASH && change > 0,
                    envases = envItems,
                    pointsUsed = if (points.pay > 0) points.used else 0, pointsPay = points.pay,
                    // Venta al por mayor (85): toda la venta por mayor y quién lo dejó (el cliente, el encargado o su permiso).
                    wholesale = app.cartWholesale && app.wholesaleOn(), wholesaleBy = app.cartWholesaleBy,
                )
            }.getOrElse {
                // En la nube, sin internet y sin copia del certificado: se explica y la venta queda en el carrito.
                when {
                    it is com.vitrinapos.data.MustUpdateException -> mustUpdate = true
                    it.message == com.vitrinapos.data.Fiscal.NO_COPY -> noCopy = true
                    else -> app.toast("No se pudo guardar la venta: ${it.message}")
                }
                busy = false; return@launch
            }
            val wasGift = hasPackage && gift
            val washId = app.cartWashId
            // Envases: el bloque del ticket con lo que le queda al cliente (se arma aquí: también sirve sin internet).
            val envTicket = if (envItems.isEmpty()) null else runCatching {
                val before = app.cartClient?.id?.let { app.repo.envasesOfClient(it) }
                // La venta ya está en el libro (con internet): lo que tiene ahora ya la cuenta.
                val left = when { before == null -> emptyMap(); app.repo.envaseMovesOfSale(saleId).isNotEmpty() -> before; else -> com.vitrinapos.data.Envases.leftAfter(before, envItems) }
                com.vitrinapos.data.envaseTicket(envItems, envCat.byId, left, s.currencySymbol)
            }.getOrNull()
            val soldTo = app.cartClient
            // La TV de los clientes dice "Gracias" con el total.
            app.tvLive.paid()
            app.clearCart()
            // Cambiar por otro producto: lo que sobró del cambio (efectivo, el mismo vale impreso o el saldo) y sus líneas del ticket.
            val changeNote = if (voucher != null) app.settleVoucherLeft(saleId, voucher, vSettle?.left ?: 0L, leftChoice, soldTo?.id) else ""
            // Lavadero: si el vehículo ya estaba listo, al cobrarlo se entrega.
            if (washId != null) runCatching {
                if (app.repo.washById(washId)?.status == com.vitrinapos.data.WashStatus.READY) app.repo.setWashStatus(washId, com.vitrinapos.data.WashStatus.DELIVERED)
            }
            if (print) {
                val sale = app.repo.saleById(saleId)
                val ecf = app.repo.ecfForSale(saleId).mainEcf()
                if (sale != null) app.repo.saleItems(saleId).let { items -> app.print(Ticket.forSale(app.settingsNow, sale, items, ecf = ecf, branch = app.repo.branchById(sale.branchId), insurance = app.repo.insuranceForSale(saleId),
                    pays = app.repo.salePays(saleId), units = app.weightUnits(), area = app.repo.ticketArea(sale, items), station = app.repo.ticketStation(sale),
                    credits = app.repo.creditOfSale(saleId), envases = envTicket, points = app.repo.pointsOfSale(saleId), changes = if (voucher != null) app.saleChangeLines(saleId, changeNote) else emptyList())) }
            }
            // Puntos: con "Decirle los puntos por WhatsApp", se le abre el mensaje con lo que ganó y lo que tiene.
            runCatching { sendPointsWhatsapp(app, saleId, soldTo) }
            busy = false
            if (app.current != Screen.Checkout) { app.toast("Venta guardada"); return@launch }
            app.replace(Screen.SaleDetail(saleId))
            if (wasGift) app.repo.packagesOfSale(saleId).firstOrNull { it.giftFrom.isNotBlank() }?.let { app.open(Screen.GiftCard(it.id)) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Mientras se guarda la venta no se sale de aquí (ni con el botón atrás del teléfono).
        com.vitrinapos.platform.PlatformBackHandler(enabled = busy) { app.toast("Guardando la venta…") }
        val order = app.cartOrderId?.let { id -> app.repo.openOrders.collectAsState().value.firstOrNull { it.id == id } }
        val orderNo = order?.number
        ScreenHeader(if (orderNo != null) "Cobrar pedido $orderNo" else "Cobrar venta",
            subtitle = order?.let { com.vitrinapos.data.Orders.callName(it) }?.takeIf { it.isNotBlank() }, onBack = { if (busy) app.toast("Guardando la venta…") else app.back() }) {
            // Vender y cobrar en caja: en vez de cobrar aquí, mandar el carrito a la caja.
            if (app.cartOrderId == null && app.preparesOrders() && app.cart.isNotEmpty()) TextButton(onClick = { app.replace(Screen.OrderNew) }) { Text("Enviar a caja") }
            TextButton(onClick = { pickClient = true }) {
                Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                Text(app.cartClient?.name ?: "Consumidor final", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
            }
        }
        if (app.cart.isEmpty()) {
            EmptyState(Icons.Rounded.ShoppingCart, "El carrito está vacío", "Agrega productos desde Vender.") {
                Button(onClick = { app.selectTab(Screen.Pos) }) { Text("Ir a Vender") }
            }
            return@Column
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (cashBlocked) AppCard(color = AppTheme.extra.warnSoft) {
                Text("La caja está cerrada", fontWeight = FontWeight.Bold)
                Text("Para cobrar hay que abrir la caja de este equipo y contar el efectivo inicial.", fontSize = 13.sp)
                if (app.can(com.vitrinapos.data.Permission.CASH)) {
                    Spacer(Modifier.height(8.dp))
                    MoneyInput(openAmount, { openAmount = it }, "Efectivo inicial")
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        scope.launch { runCatching { app.repo.openCashSession(openAmount ?: 0) }.onSuccess { app.toast("Caja abierta") }.onFailure { app.toast(it.message ?: "No se pudo abrir") } }
                    }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("Abrir caja") }
                } else Text("Pídele a alguien con permiso de Caja que la abra.", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            ChangeBanner()
            CheckoutClientPoints(app.cartClient)
            if (app.wholesaleOn(s)) AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) { WholesaleCartHeader(app) }
            AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                val firstEnv = envLines.indexOfFirst { it.isNotEmpty() }
                app.cart.forEachIndexed { i, line ->
                    if (i > 0) Divider()
                    CartLineRow(app, i, line)
                    envLines.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let { EnvaseChildRows(it, s.currencySymbol, hint = i == firstEnv); Spacer(Modifier.height(6.dp)) }
                }
                if (envItems.any { it.back > 0 }) { EnvaseBroughtRow(envItems, envCat, s.currencySymbol); Spacer(Modifier.height(6.dp)) }
            }
            WholesaleSavingBar(app)
            PromoCartBlock(app, app.promoCart.result, app.promoCart.any)
            AppCard {
                TotalsBlock(totals, s.currencySymbol, s.taxName)
                EnvaseTotalRows(totals.total, envNet, s.currencySymbol)
                if (!envOk) Text("Los envases que trajo pasan lo que compra: dale el dinero con \"Devolver envases\".", fontSize = 12.5.sp, color = AppTheme.extra.danger)
                PointsEarnLine(app, totals.total, points.pay)
                PromoSaved(app, app.promoCart.result.saved)
                TextButton(onClick = { discountDialog = true }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (app.cartDiscount > 0) "Cambiar descuento" else "+ Agregar descuento")
                }
            }
            if (voucher != null) CheckoutVoucherCard(totals.total, leftChoice, openCash != null) { leftChoice = it }
            TrajoEnvasesCard(app, envCat)
            if (s.fiscalEnabled) {
                Text("Comprobante", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.vitrinapos.fiscal.EcfType.forSale.forEach { t ->
                        val label = if (t == com.vitrinapos.fiscal.EcfType.GUBERNAMENTAL) "Gobierno" else t.short
                        com.vitrinapos.ui.components.FlatFilterChip(selected = ecfType == t, onClick = { ecfType = t }, label = { Text("$label ${t.prefix}", fontSize = 12.sp, maxLines = 1) }, shape = RoundedCornerShape(10.dp))
                    }
                }
                if (needsRnc || bigConsumo || buyerId.isNotBlank()) {
                    com.vitrinapos.ui.components.TextInput(
                        buyerId, { buyerId = it }, if (needsRnc) "RNC o cédula del cliente *" else "RNC o cédula del cliente",
                        keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
                        error = if (buyerId.isNotBlank() && !buyerCheck.valid) buyerCheck.message else null,
                    )
                    com.vitrinapos.ui.components.TextInput(buyerName, { buyerName = it }, if (needsRnc) "Razón social o nombre *" else "Nombre del cliente")
                }
                if (bigConsumo) Text("Una factura de consumo de RD$250,000 o más necesita la identificación del cliente.", fontSize = 12.sp, color = AppTheme.extra.warn)
                else if (!needsRnc && buyerId.isBlank()) Text("Factura de consumo electrónica a consumidor final.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (hasPackage) AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("¿Es un regalo?", fontWeight = FontWeight.Bold)
                        Text(if (gift) "El paquete queda en la ficha de quien lo recibe y se imprime su tarjeta de regalo."
                            else "El paquete queda en la ficha del cliente de esta venta.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    androidx.compose.material3.Switch(gift, { gift = it })
                }
                if (gift) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { pickGift = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(giftTo?.let { "Para: ${it.name}" } ?: "¿Para quién es?")
                    }
                    com.vitrinapos.ui.components.TextInput(giftFrom, { giftFrom = it }, "De parte de")
                } else if (app.cartClient == null) Text("Elige el cliente (arriba) para que el paquete quede en su ficha.", fontSize = 12.sp, color = AppTheme.extra.warn)
            }
            // Si hay un controlado en el carrito, la receta se pide siempre (también si la farmacia se apagó): si no, no deja cobrar.
            if (app.pharmaOn(s) || !rxOk) CheckoutControlled()
            if (app.insuranceOn(s)) CheckoutInsurance(totals.total, blocked = giftTotal > 0 || prepaidTotal > 0)
            if (creditHas > 0 && app.cartClient != null) CheckoutClientCredit(app.cartClient!!.name, creditHas, creditTotal, useCredit, app.repo.offlineNow) { useCredit = it }
            CheckoutPointsCard(points, app.cartClient, due)
            if (insured == 0L) CheckoutGiftCards(due)
            if (unapplied.isNotEmpty()) CheckoutPrepaid(unapplied, prepaidOver, s.currencySymbol)
            if (due == 0L && prepaidTotal > 0) Text("Toda la venta ya está pagada en línea.", fontSize = 13.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
            else if (payMethod == PaymentMethods.GIFT) Text(if (voucher != null && app.cartGiftPays.isEmpty()) "Toda la venta se paga con el cambio." else "Toda la venta se paga con tarjetas de regalo.", fontSize = 13.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
            else if (payMethod == PaymentMethods.SALDO) Text("Toda la venta se paga con el saldo a favor.", fontSize = 13.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
            else if (payMethod == com.vitrinapos.data.Loyalty.METHOD) Text("Toda la venta se paga con puntos.", fontSize = 13.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
            else Text(if (insured > 0) "El cliente paga ${Money.format(due, s.currencySymbol)} con" else "Forma de pago" + if (giftTotal > 0 || prepaidTotal > 0 || creditTotal > 0 || points.pay > 0) " de lo que falta · ${Money.format(due, s.currencySymbol)}" else "", style = MaterialTheme.typography.titleSmall)
            if (payMethod != PaymentMethods.GIFT && payMethod != PaymentMethods.SALDO && payMethod != com.vitrinapos.data.Loyalty.METHOD) {
            val canCredit = app.can(com.vitrinapos.data.Permission.SELL_CREDIT) && insured == 0L
            // Combinado: varias formas en un mismo cobro (no con tarjetas de regalo ni pagos en línea que ya cubran todo).
            val methods = (if (canCredit) PaymentMethods.all + PaymentMethods.CREDIT else PaymentMethods.all) + PaymentMethods.COMBINED
            if (insured > 0 && method == PaymentMethods.CREDIT) method = PaymentMethods.CASH
            // Las formas de pago lado a lado (con poco relleno, para que quepan las cinco en el celular).
            val line = AppTheme.extra.line
            Row(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, line, RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)) {
                methods.forEachIndexed { i, m ->
                    if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(line))
                    val on = method == m
                    Box(Modifier.weight(if (m == PaymentMethods.COMBINED && methods.size > 4) 1.35f else 1f).fillMaxHeight().background(if (on) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { method = m }.padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                        Text(if (m == PaymentMethods.TRANSFER && methods.size > 3) "Transfer." else m, maxLines = 1, softWrap = false,
                            fontSize = if (methods.size > 4) 12.sp else 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            if (method == PaymentMethods.TRANSFER) com.vitrinapos.ui.screens.TransferAccountRow(transferAcc) { transferAcc = it }
            if (combined) com.vitrinapos.ui.screens.CombinedPayCard(combo, due, creditClient, owedNow, canCredit, onPickClient = { pickClient = true })
            if (credit) CheckoutCreditCard(
                creditClient, owedNow, totals.total, downPayment, { downPayment = it }, downMethod, { downMethod = it }, creditDays, { creditDays = it },
                onPickClient = { pickClient = true }, onGiveCredit = { giveCredit = true },
            )
            if (method == PaymentMethods.CASH) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    MoneyInput(received, { received = it }, "Recibido", Modifier.weight(1f))
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (change >= 0) AppTheme.extra.okSoft else AppTheme.extra.dangerSoft)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(if (change > 0 && keepChange && app.cartClient != null) "Cambio · queda de saldo" else if (change >= 0) "Cambio" else "Falta", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                        Text(Money.format(kotlin.math.abs(change), s.currencySymbol), fontWeight = FontWeight.Bold, fontSize = 20.sp,
                            color = if (change >= 0) AppTheme.extra.ok else AppTheme.extra.danger)
                    }
                }
                // Saldo a favor: con cliente elegido y cambio, el cambio se puede quedar como saldo (se cobra igual; el cambio no sale).
                val client = app.cartClient
                if (client != null && change > 0) CheckoutKeepChange(client.name, creditHas - creditTotal + change, keepChange, app.repo.offlineNow) { keepChange = it }
                TouchLazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(quickAmounts(due)) { amount ->
                        com.vitrinapos.ui.components.FlatFilterChip(
                            selected = received == amount,
                            onClick = { received = amount },
                            label = { Text(if (amount == due) "Exacto" else Money.format(amount, s.currencySymbol)) },
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                }
            }
            }
            if (insured > 0) CheckoutInsurance(totals.total, blocked = false, part = 1)
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val hasPrinter = s.printerId.isNotBlank()
                if (mustUpdate) {
                    NotChargedCard()
                    UpdateNowCta(app)
                } else Button(
                    onClick = { pay(print = hasPrinter && s.autoPrint) },
                    enabled = canPay,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
                ) {
                    if (hasPrinter && s.autoPrint) { Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(8.dp)) }
                    Text(
                        if (vSettle != null && vSettle.left > 0) voucherPayLabel(leftChoice, vSettle.left, s.currencySymbol)
                        else (if (credit) "Vender a crédito · " else if (hasPrinter && s.autoPrint) "Cobrar e imprimir · " else "Cobrar · ") + Money.format(if (credit) totals.total + envNet else due, s.currencySymbol),
                        fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    )
                }
                // Debajo del cobro: vaciar el carrito y (si imprime solo) cobrar sin imprimir, lado a lado.
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { confirmEmpty = true }, enabled = !busy && app.cart.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Vaciar carrito", color = MaterialTheme.colorScheme.error, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 16.sp)
                    }
                    if (hasPrinter && s.autoPrint && !mustUpdate) OutlinedButton(
                        onClick = { pay(print = false) }, enabled = canPay,
                        modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("Cobrar sin imprimir", fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 16.sp) }
                }
            }
        }
    }
    if (confirmEmpty) {
        com.vitrinapos.ui.components.ConfirmDialog(
            "Vaciar el carrito", "Se quitan los ${app.cartCount.fmtQty()} artículos, el cliente y el descuento de esta venta.", "Vaciar",
            onConfirm = { app.clearCart(); app.back() }, onDismiss = { confirmEmpty = false }, destructive = true,
        )
    }

    if (giveCredit && creditClient != null) CreditLimitDialog(creditClient) { giveCredit = false }
    VoucherAskDialog()
    WholesaleAuthDialog(app)
    if (pickGift) ClientPickerDialog(clients, onPick = { giftTo = it; pickGift = false }, onNew = { pickGift = false; app.open(Screen.ClientForm()) }, onDismiss = { pickGift = false })
    if (pickClient) {
        ClientPickerDialog(clients, onPick = { app.cartClient = it; pickClient = false }, onNew = { pickClient = false; app.open(Screen.ClientForm()) }, onDismiss = { pickClient = false })
    }
    pendingDiscount?.let { amount ->
        com.vitrinapos.ui.components.AdminAuthDialog(
            "Autorizar descuento", "Descuento de ${Money.format(amount, s.currencySymbol)} sobre ${Money.format(totals.gross, s.currencySymbol)}.",
            com.vitrinapos.data.AuthAction.DISCOUNT, "Descuento de ${Money.format(amount, s.currencySymbol)}",
            onAuthorized = { app.cartDiscount = amount; pendingDiscount = null }, onDismiss = { pendingDiscount = null },
        )
    }
    if (discountDialog) {
        val maxFree = when {
            !app.needsAdminAuth -> totals.gross
            app.can(com.vitrinapos.data.Permission.DISCOUNTS) -> totals.gross * s.maxDiscountPct / 100
            else -> 0L
        }
        DiscountDialog(totals.gross, app.cartDiscount, s.currencySymbol, maxFree, onDismiss = { discountDialog = false }) { amount ->
            discountDialog = false
            if (amount > maxFree) pendingDiscount = amount else app.cartDiscount = amount
        }
    }
}

/** El azul del saldo a favor (en oscuro, más claro sobre un fondo oscuro). */
@Composable
internal fun creditBlue(): Pair<Color, Color> = if (AppTheme.extra.isDark) Color(0xFF8DB8F2) to Color(0xFF1B2A3D) else Color(0xFF1E5BB8) to Color(0xFFE6F0FC)

/** Cobrar: "Saldo a favor · RD$165.00 disponibles" con "Usar" (o "Quitar"); usado, cuánto paga. */
@Composable
private fun CheckoutClientCredit(client: String, has: Long, used: Long, on: Boolean, offline: Boolean, onChange: (Boolean) -> Unit) {
    val sym = LocalAppState.current.settings.currencySymbol
    val (blue, soft) = creditBlue()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(soft).padding(horizontal = 14.dp, vertical = 10.dp).testTag("cobro-saldo")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Saldo a favor", fontWeight = FontWeight.Bold, color = blue, fontSize = 16.sp)
                Text("${Money.format(has, sym)} disponibles · $client", color = blue, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { onChange(!on) }, shape = RoundedCornerShape(50), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, AppTheme.extra.ok)) {
                Text(if (on) "Quitar" else "Usar", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok)
            }
        }
        if (on && used > 0) {
            Spacer(Modifier.height(6.dp))
            Row { Text("Paga con saldo a favor", Modifier.weight(1f), fontSize = 13.sp); Text("−" + Money.format(used, sym), fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            if (has > used) Text("Le quedan ${Money.format(has - used, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
            // Sin internet se usa hasta lo que este equipo sabe que tiene; la nube lo confirma al llegar la venta.
            if (offline) Text(com.vitrinapos.data.OfflineQueue.CONFIRM_TEXT, fontSize = 12.sp, color = AppTheme.extra.warn, modifier = Modifier.testTag("saldo-sin-internet"))
        }
    }
}

/** Cobrar en efectivo con cambio: "Dejar el cambio como saldo a favor · María Gómez tendrá RD$165.00". */
@Composable
private fun CheckoutKeepChange(client: String, after: Long, on: Boolean, offline: Boolean, onChange: (Boolean) -> Unit) {
    val sym = LocalAppState.current.settings.currencySymbol
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
        .clickable { onChange(!on) }.padding(horizontal = 14.dp, vertical = 8.dp).testTag("cobro-dejar-cambio"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Dejar el cambio como saldo a favor", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("$client tendrá ${Money.format(after, sym)}", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Sin internet el cambio queda en el saldo de este equipo; la nube lo confirma al llegar la venta.
            if (on && offline) Text(com.vitrinapos.data.OfflineQueue.CONFIRM_TEXT, fontSize = 12.sp, color = AppTheme.extra.warn, modifier = Modifier.testTag("cambio-sin-internet"))
        }
        androidx.compose.material3.Switch(on, onChange)
    }
}

/** Cobro a crédito: cliente, lo que ya debe y su límite, abono inicial y plazo. */
@Composable
private fun CheckoutCreditCard(
    client: com.vitrinapos.db.Client?, owed: Long, total: Long,
    down: Long?, onDown: (Long?) -> Unit, downMethod: String, onDownMethod: (String) -> Unit, days: Int, onDays: (Int) -> Unit,
    onPickClient: () -> Unit, onGiveCredit: () -> Unit,
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    if (client == null) {
        AppCard(color = AppTheme.extra.warnSoft) {
            Text("¿A quién le vendes a crédito?", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
            Text("La venta queda en la cuenta del cliente hasta que la pague.", fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onPickClient, shape = RoundedCornerShape(12.dp)) { Icon(Icons.Rounded.Person, null); Spacer(Modifier.width(6.dp)); Text("Elegir cliente") }
        }
        return
    }
    if (client.creditLimit <= 0) {
        AppCard(color = AppTheme.extra.warnSoft) {
            Text("${client.name} no tiene crédito aprobado", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
            Text("Ponle un límite: lo máximo que te puede deber.", fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (app.can(com.vitrinapos.data.Permission.CLIENTS)) Button(onClick = onGiveCredit, shape = RoundedCornerShape(12.dp)) { Text("Darle crédito") }
                OutlinedButton(onClick = onPickClient, shape = RoundedCornerShape(12.dp)) { Text("Otro cliente") }
            }
        }
        return
    }
    val d = (down ?: 0).coerceAtLeast(0)
    val after = owed + total - d
    val over = after > client.creditLimit
    AppCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val figures = listOf("Ya debe" to owed, "Límite" to client.creditLimit, "Disponible" to (client.creditLimit - owed).coerceAtLeast(0))
            figures.forEach { (l, v) ->
                Column(Modifier.weight(1f)) {
                    Text(l, fontSize = 12.sp, color = AppTheme.extra.muted)
                    // En el celular las tres cifras caben completas: la letra se achica un poco si hace falta.
                    com.vitrinapos.ui.components.FitText(Money.format(v, sym), 15.sp, fontWeight = FontWeight.Bold, minSize = 11.sp, group = figures.map { Money.format(it.second, sym) },
                        color = if (l == "Disponible") AppTheme.extra.ok else if (l == "Ya debe" && v > 0) AppTheme.extra.warn else androidx.compose.ui.graphics.Color.Unspecified)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        MoneyInput(down, onDown, "Abono inicial (opcional)", error = if (d >= total) "Si paga todo, cóbrala de contado" else null)
        if (d > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            PaymentMethods.all.forEach { m ->
                com.vitrinapos.ui.components.FlatFilterChip(selected = downMethod == m, onClick = { onDownMethod(m) }, label = { Text(m, fontSize = 12.sp) }, shape = RoundedCornerShape(10.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Plazo para pagar", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(7, 15, 30, 45, 60, 90).forEach { n ->
                com.vitrinapos.ui.components.FlatFilterChip(selected = days == n, onClick = { onDays(n) }, label = { Text("$n días", fontSize = 12.sp) }, shape = RoundedCornerShape(10.dp))
            }
        }
        Text("Vence el ${com.vitrinapos.data.Time.date(com.vitrinapos.data.Time.addDays(com.vitrinapos.data.Time.startOfDay(), days))}", fontSize = 12.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(8.dp)); Divider(); Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Queda a crédito", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(Money.format((total - d).coerceAtLeast(0), sym), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        if (over) Text("Pasa su límite por ${Money.format(after - client.creditLimit, sym)}. Pide un abono inicial mayor o súbele el límite.",
            fontSize = 12.sp, color = AppTheme.extra.danger)
    }
}

fun quickAmounts(total: Long): List<Long> {
    val out = linkedSetOf(total)
    listOf(10000L, 50000L, 100000L, 200000L).forEach { step ->
        val v = (ceil(total.toDouble() / step) * step).toLong()
        if (v > total) out += v
    }
    return out.take(5)
}

@Composable
fun DiscountDialog(gross: Long, current: Long, symbol: String, maxFree: Long = gross, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    var amount by remember { mutableStateOf<Long?>(current.takeIf { it > 0 }) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Descuento") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MoneyInput(amount, { amount = it }, "Monto a descontar")
                Text("O un porcentaje:", style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 20).forEach { pct ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = false, onClick = { amount = gross * pct / 100 }, label = { Text("$pct %") })
                    }
                }
                if ((amount ?: 0) > gross) Text("El descuento no puede ser mayor que ${Money.format(gross, symbol)}", color = MaterialTheme.colorScheme.error)
                else if ((amount ?: 0) > maxFree) Text(
                    if (maxFree == 0L) "Para dar descuentos hace falta la autorización de un administrador."
                    else "Tu límite es ${Money.format(maxFree, symbol)}. Más que eso pide el PIN de un administrador.",
                    color = AppTheme.extra.warn, fontSize = 13.sp,
                )
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { onSave((amount ?: 0).coerceIn(0, gross)) }) { Text("Aplicar") } },
        dismissButton = {
            Row {
                if (current > 0) TextButton(onClick = { onSave(0) }) { Text("Quitar") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}


/** Depósitos pagados en línea: el de la reserva que se cobra sale marcado; se pueden usar otros (del mismo cliente). */
@Composable
private fun CheckoutPrepaid(list: List<com.vitrinapos.db.Payment>, over: Boolean, currency: String) {
    val app = LocalAppState.current
    var all by remember { mutableStateOf(false) }
    val chosen = list.filter { it.id in app.cartPrepaid }
    val shown = if (all || chosen.isEmpty() && list.size <= 3) list else chosen
    AppCard(color = AppTheme.extra.okSoft) {
        Text("Pagado en línea", fontWeight = FontWeight.Bold)
        Text("Depósitos de reservas pagados con tarjeta. Marca el de este cliente: se descuenta del total.", fontSize = 12.sp, color = AppTheme.extra.muted)
        shown.forEach { p ->
            val on = p.id in app.cartPrepaid
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { if (on) app.cartPrepaid.remove(p.id) else app.cartPrepaid.add(p.id) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(on, { if (on) app.cartPrepaid.remove(p.id) else app.cartPrepaid.add(p.id) })
                Column(Modifier.weight(1f)) {
                    Text(p.clientName.ifBlank { "Cliente" }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(listOf(p.concept, p.card, com.vitrinapos.data.Payments.providerName(p.provider)).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
                Text(Money.format(p.amount, currency), fontWeight = FontWeight.Bold)
            }
        }
        if (!all && shown.size < list.size) TextButton(onClick = { all = true }) { Text("Usar otro depósito (${list.size - shown.size})") }
        if (over) Text("Lo pagado en línea es más que el total: quita un depósito o agrega lo que falta.", fontSize = 12.sp, color = AppTheme.extra.danger)
    }
}
