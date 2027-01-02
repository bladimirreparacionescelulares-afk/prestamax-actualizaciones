package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BakeryDining
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.datetime.plus
import kotlinx.datetime.minus
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.ImportExport
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.offers
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.EntryLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.itbisRate
import com.vitrinapos.db.Category
import com.vitrinapos.db.Product
import com.vitrinapos.db.StockMove
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.StockPill
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.ToggleRow
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.CategoryPalette
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.TouchLazyRow
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyVerticalGrid
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Catálogo =================

@Composable
fun CatalogScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val allProducts by app.repo.products.collectAsState()
    // Áreas del negocio: el catálogo del área elegida (un empleado que ve solo su área, la suya).
    val areas by app.repo.areas.collectAsState()
    val area = app.reportArea(s)
    val products = remember(allProducts, area, areas, s) { app.repo.inArea(allProducts, area, s) }
    val categories by app.repo.categories.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(app.catalogPreset ?: "all") }
    var category by rememberSaveable { mutableStateOf<Long?>(null) }
    var grid by rememberSaveable { mutableStateOf(false) }
    // Elegir varios productos para cambiarles el ITBIS de una vez.
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<Long>() }
    var taxDialog by remember { mutableStateOf(false) }
    var discountDialog by remember { mutableStateOf(false) }
    var wholesaleDialog by remember { mutableStateOf(false) }
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val canEdit = app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)
    // Llegó con un filtro (p. ej. "Stock bajo · Ver todo" en Inicio): se pone aunque el catálogo recuerde otro.
    LaunchedEffect(Unit) { app.catalogPreset?.let { filter = it; category = null }; app.catalogPreset = null }
    val hasBatch = rememberHasBatchRecipes()

    val low = products.count { it.trackStock == 1L && it.stock > 0 && it.stock <= it.minStock }
    val out = products.count { it.trackStock == 1L && it.stock <= 0 }
    val noPhoto = products.count { it.imagePath.isNullOrBlank() }
    val value = products.filter { it.trackStock == 1L && it.stock > 0 }.sumOf { (it.stock * it.cost).toLong() }
    val list = products.filter { p ->
        p.matches(query) && (category == null || p.categoryId == category) && when (filter) {
            "low" -> p.trackStock == 1L && p.stock <= p.minStock
            "out" -> p.trackStock == 1L && p.stock <= 0
            "nophoto" -> p.imagePath.isNullOrBlank()
            // Venta al por mayor (85): desde Configuración → Venta al por mayor ("Ver", "Ver cuáles").
            else -> if (filter.startsWith("w-")) wholesaleFilter(filter, p, app.wholesaleCfg(s)) else true
        }
    }
    val catNames = categories.associate { it.id to it.name }
    // Poner precios: los de plantillas que aún no tienen el precio del dueño y los que están en 0.
    val toPrice by androidx.compose.runtime.produceState(0, allProducts) {
        this.value = com.vitrinapos.ui.screens.pendingPriceProducts(app, allProducts).count { !com.vitrinapos.data.ProductTemplates.hasOwnPrice(it) }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Catálogo", subtitle = "${products.size} productos") {
                if (canEdit && products.isNotEmpty()) SquareIconButton(Icons.Rounded.Checklist, if (selecting) "Terminar de elegir" else "Elegir varios", primary = selecting) {
                    selecting = !selecting; selected.clear()
                }
                SquareIconButton(if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView, "Cambiar vista") { grid = !grid }
                // Editar en hoja: muchos precios y existencias a la vez, como en Excel.
                if (app.platform.isDesktop && products.isNotEmpty() && (canEdit || app.can(com.vitrinapos.data.Permission.ADJUST_STOCK))) SquareIconButton(Icons.Rounded.TableChart, "Editar en hoja") { app.open(Screen.ProductSheet) }
                SquareIconButton(Icons.Rounded.QrCode2, "Etiquetas") { app.open(Screen.Labels) }
                // Recetas y producción (77): con productos que se producen por tandas.
                if (hasBatch && app.allows(Screen.Production())) SquareIconButton(Icons.Rounded.BakeryDining, "Producción") { app.open(Screen.Production()) }
                SquareIconButton(Icons.Rounded.MoveToInbox, "Entrada de mercancía") { app.open(Screen.StockEntry()) }
                // Escanear y crear: en la computadora, a la vista (con el lector se cargan muchos productos seguidos).
                if (canEdit && app.platform.isDesktop && app.planHas(com.vitrinapos.data.PlanModules.SCAN)) SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear y crear") { app.open(Screen.ScanCreate) }
                if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) Box {
                    var menu by remember { mutableStateOf(false) }
                    SquareIconButton(Icons.Rounded.ImportExport, "Importar o exportar") { menu = true }
                    androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
                        // 1.87: escanear y las plantillas son del módulo "escanear" (con candado si el plan no lo trae).
                        val scanLock: @Composable (() -> Unit)? = if (app.planHas(com.vitrinapos.data.PlanModules.SCAN)) null else ({ PlanLockIcon() })
                        androidx.compose.material3.DropdownMenuItem({ Text("Escanear y crear") }, { menu = false; app.open(Screen.ScanCreate) }, trailingIcon = scanLock)
                        if (products.isNotEmpty()) androidx.compose.material3.DropdownMenuItem({ Text("Editar en hoja") }, { menu = false; app.open(Screen.ProductSheet) })
                        androidx.compose.material3.DropdownMenuItem({ Text("Importar productos (Excel, CSV, TXT)") }, { menu = false; app.open(Screen.ImportProducts) })
                        androidx.compose.material3.DropdownMenuItem({ Text("Exportar productos") }, { menu = false; app.open(Screen.ExportProducts) })
                        // Plantillas: una lista de productos comunes de su tipo de negocio, y luego ponerles precio.
                        androidx.compose.material3.DropdownMenuItem({ Text("Catálogo listo") }, { menu = false; app.open(Screen.LoadTemplate()) }, trailingIcon = scanLock)
                        if (toPrice > 0) androidx.compose.material3.DropdownMenuItem({ Text("Poner precios · $toPrice por revisar") }, { menu = false; app.open(Screen.SetPrices) }, trailingIcon = scanLock)
                    }
                }
            }
            // Pestañas: Productos · Promociones · Categorías.
            CatalogTabs(0, Modifier.padding(bottom = 6.dp))
            SearchBox(query, { query = it }, "Buscar por nombre o código", Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            if (app.areasOn(s)) AreaSelector(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            TouchLazyRow(Modifier.testTag("catalogo-categorias"), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (filter.startsWith("w-")) item { CategoryChip("${wholesaleFilterLabel(filter)} · ${list.size}  ✕", true) { filter = "all" } }
                item { CategoryChip("Todos", filter == "all" && category == null) { filter = "all"; category = null } }
                item { CategoryChip("Stock bajo · $low", filter == "low") { filter = if (filter == "low") "all" else "low" } }
                item { CategoryChip("Agotados · $out", filter == "out") { filter = if (filter == "out") "all" else "out" } }
                item { CategoryChip("Sin foto · $noPhoto", filter == "nophoto") { filter = if (filter == "nophoto") "all" else "nophoto" } }
                items(categories, key = { "c${it.id}" }) { c -> CategoryChip(c.name, category == c.id) { category = if (category == c.id) null else c.id } }
                item {
                    Surface(onClick = { app.open(Screen.Categories) }, shape = RoundedCornerShape(12.dp), color = Color.Transparent,
                        border = BorderStroke(1.dp, AppTheme.extra.line)) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Category, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Categorías", fontSize = 14.sp)
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { when {
                products.isEmpty() -> EmptyState(Icons.Rounded.Inventory2, "Tu catálogo está vacío", "Agrega productos con foto, nombre y precio, o empieza con una lista de productos de tu tipo de negocio.") {
                    if (canEdit && app.planHas(com.vitrinapos.data.PlanModules.SCAN)) androidx.compose.material3.OutlinedButton(onClick = { app.open(Screen.LoadTemplate()) }, shape = RoundedCornerShape(14.dp)) { Text("Catálogo listo para tu negocio") }
                }
                list.isEmpty() -> EmptyState(Icons.Rounded.Inventory2, "Sin resultados", "Prueba con otra búsqueda o quita los filtros.")
                grid && !selecting -> TouchLazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(list, key = { it.id }) { p -> ProductTile(p, 0.0, onAdd = { app.open(Screen.ProductForm(p.id)) }, onEdit = { app.open(Screen.ProductForm(p.id)) }) }
                }
                else -> TouchLazyColumn(Modifier.testTag("catalogo-lista"), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list, key = { it.id }) { p ->
                        if (selecting) ProductRow(p, catNames[p.categoryId], checked = p.id in selected) { if (p.id in selected) selected.remove(p.id) else selected.add(p.id) }
                        else ProductRow(p, catNames[p.categoryId]) { app.open(Screen.ProductForm(p.id)) }
                    }
                }
            } }
            if (selecting) SelectionBar(selected.size, allSelected = list.isNotEmpty() && list.all { it.id in selected },
                onAll = { if (list.all { it.id in selected }) selected.removeAll(list.map { it.id }.toSet()) else list.forEach { if (it.id !in selected) selected.add(it.id) } },
                onCancel = { selecting = false; selected.clear() }, onTax = { taxDialog = true }, onDiscount = { discountDialog = true },
                onWholesale = if (s.wholesaleOn) ({ wholesaleDialog = true }) else null)
        }
        if (canEdit && !selecting) ExtendedFloatingActionButton(
            onClick = { app.open(Screen.ProductForm()) },
            containerColor = AppTheme.extra.cta,
            contentColor = AppTheme.extra.onCta,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Rounded.Add, null) },
            text = { Text("Producto", fontWeight = FontWeight.Bold) },
        )
    }
    if (taxDialog) BulkTaxDialog(selected.size, onDismiss = { taxDialog = false }) { choice ->
        taxDialog = false
        val ids = selected.toList()
        scope.launch {
            runCatching { app.repo.setProductsTax(ids, choice) }
                .onSuccess { n ->
                    app.toast(if (n == 1) "1 producto cambiado a ${choice.title}" else "$n productos cambiados a ${choice.title}")
                    selected.clear(); selecting = false
                }
                .onFailure { app.toast(it.message ?: "No se pudo cambiar el ITBIS") }
        }
    }
    if (wholesaleDialog) {
        val chosen = allProducts.filter { it.id in selected.toSet() }
        WholesaleBulkDialog(allProducts, emptyList(), chosen, app.wholesaleCfg(s), onDismiss = { wholesaleDialog = false }) { ids, mode, price, min ->
            wholesaleDialog = false
            scope.launch {
                runCatching { app.repo.setProductsWholesale(ids, mode, price, min) }
                    .onSuccess { r -> app.toast(wholesaleBatchText(r.done, mode, r.skipped)); selected.clear(); selecting = false }
                    .onFailure { app.toast(it.message ?: "No se pudo poner el precio por mayor") }
            }
        }
    }
    if (discountDialog) {
        val chosen = allProducts.filter { it.id in selected.toSet() }
        val cat = chosen.map { it.categoryId }.distinct().singleOrNull()?.let { catNames[it] }
        BulkDiscountDialog(chosen, cat, onDismiss = { discountDialog = false }) { pct, until ->
            discountDialog = false
            scope.launch {
                runCatching { app.repo.setProductsDiscount(chosen.map { it.id }, pct, until) }
                    .onSuccess { r ->
                        val n = if (r.done == 1) "1 producto" else "${r.done} productos"
                        app.toast((if (pct > 0) "Descuento de $pct % puesto a $n" else "Descuento quitado a $n") +
                            (if (r.skipped.isNotEmpty()) ". No se le puso a ${r.skipped.joinToString(", ")} (debajo del costo)" else ""))
                        selected.clear(); selecting = false
                    }
                    .onFailure { app.toast(it.message ?: "No se pudo poner el descuento") }
            }
        }
    }
}

@Composable
private fun ProductRow(p: Product, category: String?, checked: Boolean? = null, onClick: () -> Unit) {
    val app = LocalAppState.current
    val business = app.settings.taxRate
    AppCard(onClick = onClick, padding = PaddingValues(10.dp), color = if (checked == true) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (checked != null) { androidx.compose.material3.Checkbox(checked, { onClick() }); Spacer(Modifier.width(4.dp)) }
            ProductImage(p.imagePath, p.name, Modifier.size(64.dp), textSize = 18)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(p.code.ifBlank { null }, category).joinToString(" · ").ifBlank { "Sin código" },
                    fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                // Con oferta o descuento, al lado del precio su letrero ("−10 %" u "Oferta").
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Money.format(p.price, app.settings.currencySymbol), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                    PriceCutPill(p)
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StockPill(p)
                // ITBIS del producto (18 %, 16 % o exento), solo si el negocio cobra ITBIS.
                if (business > 0) com.vitrinapos.ui.components.ItbisPill(p.itbisRate(business))
            }
        }
    }
}

/** Barra de abajo al elegir varios productos: cuántos, elegir todos, cambiar el ITBIS y poner descuento. */
@Composable
private fun SelectionBar(count: Int, allSelected: Boolean, onAll: () -> Unit, onCancel: () -> Unit, onTax: () -> Unit, onDiscount: () -> Unit, onWholesale: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            val wide = maxWidth >= 640.dp
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (!wide) "$count ${if (count == 1) "elegido" else "elegidos"}" else if (count == 1) "1 producto elegido" else "$count productos elegidos",
                        fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
                    TextButton(onClick = onAll) { Text(if (allSelected) "Quitar todos" else "Elegir todos") }
                    // En el celular, "Cancelar" sube aquí para que quepan los dos botones de abajo.
                    if (!wide) TextButton(onClick = onCancel) { Text("Cancelar") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (wide) OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("Cancelar") }
                    OutlinedButton(onClick = onTax, enabled = count > 0, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)) {
                        Text("Cambiar ITBIS", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Button(onClick = onDiscount, enabled = count > 0, modifier = Modifier.weight(1f).height(48.dp).testTag("poner-descuento"), shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("🏷️ Poner descuento", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                // Venta al por mayor (85): "Poner precio por mayor" a los elegidos.
                if (onWholesale != null) TextButton(onClick = onWholesale, enabled = count > 0, modifier = Modifier.fillMaxWidth().testTag("poner-mayor")) {
                    Text("Poner precio por mayor a los elegidos", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Cambiar el ITBIS de los productos elegidos: 18 %, 16 % o exento. */
@Composable
fun BulkTaxDialog(count: Int, onDismiss: () -> Unit, initial: com.vitrinapos.data.Itbis.Choice? = null, onConfirm: (com.vitrinapos.data.Itbis.Choice) -> Unit) {
    var choice by remember { mutableStateOf(initial) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Cambiar ITBIS de 1 producto" else "Cambiar ITBIS de $count productos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TaxChoiceRow(choice) { choice = it }
                com.vitrinapos.ui.components.InfoNote("Las ventas ya hechas no cambian; solo las nuevas.")
            }
        },
        confirmButton = {
            Button(onClick = { choice?.let(onConfirm) }, enabled = choice != null, shape = RoundedCornerShape(12.dp)) {
                Text(when (choice) {
                    null -> "Elige una opción"
                    com.vitrinapos.data.Itbis.Choice.EXEMPT -> "Cambiar a exento"
                    else -> "Cambiar a ${choice!!.title}"
                })
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ================= ITBIS del producto =================

/** Las tres opciones de ITBIS en fila, con lo que lleva el precio y la guía de cuál le toca. */
@Composable
fun ProductTaxSection(choice: com.vitrinapos.data.Itbis.Choice, onChange: (com.vitrinapos.data.Itbis.Choice) -> Unit, price: Long?) {
    val app = LocalAppState.current
    val s = app.settings
    var help by remember { mutableStateOf(false) }
    // Las tres tasas y la guía solo en los negocios que venden alimentos o medicinas (o si el producto ya no va al 18 %).
    var open by remember { mutableStateOf(false) }
    val rates = open || choice != com.vitrinapos.data.Itbis.Choice.NORMAL ||
        com.vitrinapos.data.Itbis.mixedRates(com.vitrinapos.data.BusinessType.of(s.businessType))
    Text(s.taxName, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
    if (rates) TaxChoiceRow(choice, onChange)
    val (taxable, rate) = com.vitrinapos.data.Itbis.draftOf(choice)
    val r = com.vitrinapos.data.Itbis.lineRate(taxable, rate, s.taxRate)
    val p = price?.takeIf { it > 0 }
    val pct = com.vitrinapos.data.percentText(r)
    val note = when {
        s.taxRate <= 0 -> "Tu negocio está puesto sin ${s.taxName} (Configuración → Impuestos y moneda): no se le cobra a ningún producto."
        r <= 0 -> if (p != null) "Este producto no lleva ${s.taxName}: el cliente paga ${Money.format(p, s.currencySymbol)} y nada más." else "Este producto no lleva ${s.taxName}."
        s.pricesIncludeTax -> if (p != null) {
            val tax = p - Math.round(p / (1 + r / 100.0))
            "El precio ya incluye el ${s.taxName} ($pct): de ${Money.format(p, s.currencySymbol)}, ${Money.format(tax, s.currencySymbol)} son ${s.taxName}."
        } else "El precio ya incluye el ${s.taxName} ($pct)."
        else -> if (p != null) {
            val tax = Math.round(p * r / 100.0)
            "El ${s.taxName} se suma al precio: al cobrar se agregan ${Money.format(tax, s.currencySymbol)} ($pct) y el cliente paga ${Money.format(p + tax, s.currencySymbol)}."
        } else "El ${s.taxName} ($pct) se suma al precio al cobrar."
    }
    // La nota azul lleva al final "¿Cuál le toca? ›": al tocarla se abre debajo la guía de qué productos van con cada tasa.
    val (fg, bg) = com.vitrinapos.ui.components.infoColors()
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            append(note); append(" ")
            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.ExtraBold))
            append(if (!rates) "Cambiar ›" else if (help) "¿Cuál le toca? ▴" else "¿Cuál le toca? ›"); pop()
        },
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg)
            .clickable { if (rates) help = !help else open = true }.testTag(if (rates) "itbis-cual" else "itbis-cambiar")
            .padding(horizontal = 14.dp, vertical = 10.dp),
        color = fg, fontSize = 13.sp, lineHeight = 18.sp,
    )
    if (rates && help) TaxGuideCard()
}

/** Selector de 3 opciones: 18 % Normal, 16 % Tasa reducida, Exento Sin ITBIS. */
@Composable
fun TaxChoiceRow(choice: com.vitrinapos.data.Itbis.Choice?, onChange: (com.vitrinapos.data.Itbis.Choice) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.vitrinapos.data.Itbis.Choice.entries.forEach { c ->
            val on = c == choice
            Surface(
                onClick = { onChange(c) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else com.vitrinapos.ui.components.formLine()),
            ) {
                Column(Modifier.padding(vertical = 10.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(c.title, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1,
                        color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                    Text(c.hint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else AppTheme.extra.muted)
                }
            }
        }
    }
}

/** Guía corta de qué productos llevan cada tasa. */
@Composable
private fun TaxGuideCard() {
    AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
        Text("¿Cuál le toca?", fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        @Composable fun row(rate: Double, text: String) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.width(74.dp)) { com.vitrinapos.ui.components.ItbisPill(rate) }
                Text(text, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
            }
        }
        row(com.vitrinapos.data.Itbis.NORMAL, "Casi todo lo demás.")
        row(com.vitrinapos.data.Itbis.REDUCED, "Yogurt, mantequilla, café, aceites, azúcar, cacao y chocolate.")
        row(0.0, "Arroz, habichuelas, pan, leche, huevos, carnes, víveres, medicinas, libros, servicios de salud y educación.")
        Spacer(Modifier.height(4.dp))
        Text("Si tienes duda, pregunta a tu contador.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

// ================= Formulario de producto =================

@OptIn(ExperimentalLayoutApi::class)
/** "18 de 24 letras caben en la etiqueta" o, si no cabe, en amarillo "En la etiqueta saldrá: Queso de freir blanco". */
@Composable
internal fun ScaleNameFit(fit: com.vitrinapos.data.Txp.NameFit) {
    if (fit.fits) Text("${fit.letters} de ${fit.max} letras caben en la etiqueta", fontSize = 12.sp, color = AppTheme.extra.muted,
        modifier = Modifier.padding(start = 4.dp).testTag("letras-nombre"))
    else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 12.dp, vertical = 8.dp)
        .testTag("nombre-largo")) {
        Text("${fit.letters} letras: en la etiqueta caben ${fit.max}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
        Text("En la etiqueta saldrá: ${fit.shown}", fontSize = 13.sp, color = AppTheme.extra.warn)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ProductFormScreen(id: Long?, presetCode: String?, copyOf: Long? = null, weighed: Boolean = false) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val categories by app.repo.categories.collectAsState()
    val suppliers by app.repo.suppliers.collectAsState()
    val products by app.repo.products.collectAsState()

    var loaded by remember { mutableStateOf(id == null) }
    var original by remember { mutableStateOf<Product?>(null) }
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf(presetCode ?: "") }
    var categoryId by remember { mutableStateOf<Long?>(null) }
    // Áreas del negocio: el área del producto (null = sin área). Uno nuevo toma la del área elegida en Reportes o la de su categoría.
    var areaId by remember { mutableStateOf<Long?>(if (id == null && copyOf == null) app.reportArea() ?: app.visibleAreas()?.singleOrNull() else null) }
    var supplierId by remember { mutableStateOf<Long?>(null) }
    var cost by remember { mutableStateOf<Long?>(null) }
    var price by remember { mutableStateOf<Long?>(null) }
    // Ofertas: precio de oferta (vacío = sin oferta) y el último día ("31/12/2026"; vacío = sin fecha).
    var offerPrice by remember { mutableStateOf<Long?>(null) }
    var offerUntil by remember { mutableStateOf("") }
    // Rebaja del precio: ninguna, oferta (precio fijo) o descuento (por ciento, vacío = sin descuento; hasta "31/12/2026" o siempre).
    var cutMode by remember { mutableStateOf(PriceCut.NONE) }
    var discountText by remember { mutableStateOf("") }
    var discountUntil by remember { mutableStateOf("") }
    // Rebaja debajo del costo: se pregunta antes de guardar (no se impide).
    var belowAsk by remember { mutableStateOf<Boolean?>(null) }
    // Venta al por mayor (85): cómo se vende por mayor (la ventana "Cambiar" lo cambia; se guarda con la ficha).
    var wholesale by remember { mutableStateOf(com.vitrinapos.data.WholesaleInfo()) }
    var wholesaleOpen by remember { mutableStateOf(WholesalePreview.productDialog) }
    var stock by remember { mutableStateOf<Double?>(null) }
    var minStock by remember { mutableStateOf<Double?>(null) }
    // "+ Nuevo producto para la báscula": ya viene por peso (en la unidad de la báscula) con el siguiente número libre.
    val preWeighed = weighed && id == null && copyOf == null
    var unit by remember { mutableStateOf(if (preWeighed) com.vitrinapos.data.Scale.norm(s.scaleUnit).takeIf { com.vitrinapos.data.Scale.isWeight(it) } ?: "lb" else "und") }
    var scaleCode by remember { mutableStateOf(if (preWeighed) com.vitrinapos.data.Scale.nextCode(products.filter { it.active == 1L }, s.scaleCodeLen) else "") }
    var shelfDays by remember { mutableStateOf("") }
    // Venta por peso con la báscula conectada: tara del envase, peso mínimo y "Pesables".
    var weigh by remember { mutableStateOf(com.vitrinapos.data.WeighInfo(quick = preWeighed)) }
    // Carnicería: "La compro por" (vacío = igual que "La vendo por") y si es una pieza para despiezar.
    var buyUnit by remember { mutableStateOf("") }
    var carcass by remember { mutableStateOf(false) }
    // ITBIS del producto: 18 % (normal), 16 % (tasa reducida) o exento.
    var taxChoice by remember { mutableStateOf(com.vitrinapos.data.Itbis.Choice.NORMAL) }
    var trackStock by remember { mutableStateOf(true) }
    var isService by remember { mutableStateOf(false) }
    // Servicios con "Precio y costo al vender" (liberaciones…): al venderlo se pregunta cuánto se cobra y cuánto costó.
    var askPrice by remember { mutableStateOf(false) }
    var askDetail by remember { mutableStateOf("") }
    var serialized by remember { mutableStateOf(false) }
    // Centro de masajes: paquete de sesiones.
    var sessions by remember { mutableStateOf<Double?>(null) }
    var sessionDays by remember { mutableStateOf<Double?>(null) }
    var membership by remember { mutableStateOf(false) }
    var rollover by remember { mutableStateOf(false) }
    // Reservas separadas: "Se reserva en Masajes" (sale en la página de masajes). Nuevo: sigue al nombre hasta que lo toquen.
    var bookSpa by remember { mutableStateOf(false) }
    var bookSpaTouched by remember { mutableStateOf(false) }
    var variantGroup by remember { mutableStateOf("") }
    var variantName by remember { mutableStateOf("") }
    // Los IMEI en existencia de este producto, siempre al día (al volver de registrar IMEI ya no dice "Faltan").
    val liveUnits by app.repo.availableUnits.collectAsState()
    // IMEI escritos en la ficha (maqueta maq-imei-ficha): se registran al guardar. Los que ya están en existencia salen en rojo.
    val newImeis = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var imeiOwners by remember { mutableStateOf<Map<String, Pair<Long, String>>>(emptyMap()) }
    val newImeiList = newImeis.toList()
    LaunchedEffect(newImeiList) { imeiOwners = if (newImeiList.isEmpty()) emptyMap() else runCatching { app.repo.unitOwners(newImeiList) }.getOrDefault(emptyMap()) }
    val packs = remember { androidx.compose.runtime.mutableStateListOf<com.vitrinapos.data.Pack>() }
    // Envases retornables (74): "Lleva envase" (el depósito que se cobra aparte al venderlo).
    val envForm = rememberEnvaseForm(id)
    // Recetas (77): sin receta, por tandas o al venderlo; con receta el costo sale de ella.
    val recipeForm = rememberRecipeForm(id)
    val recipeIngs = rememberRecipeIngs(recipeForm)
    var imagePath by remember { mutableStateOf<String?>(null) }
    var description by remember { mutableStateOf("") }
    // Farmacia: principio activo, concentración, forma, laboratorio y receta (1.73).
    var drug by remember { mutableStateOf(com.vitrinapos.data.DrugInfo()) }
    var showErrors by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var adjust by remember { mutableStateOf(false) }
    var moves by remember { mutableStateOf<List<StockMove>>(emptyList()) }
    val createdImages = remember { mutableStateListOf<String>() }
    // "Por funda o caja" (suelto y en paquete): la unidad sigue siendo la suelta; con esto salen las presentaciones.
    var packMode by remember { mutableStateOf(false) }
    // Lo plegado: se abre solo si ya tiene algo (una oferta, una descripción, otros códigos) para que nada parezca perdido.
    var offerOpen by remember { mutableStateOf(false) }
    var descOpen by remember { mutableStateOf(false) }
    var codesOpen by remember { mutableStateOf(false) }
    var movesOpen by remember { mutableStateOf(false) }
    // Al tocar Guardar con algo que falta: se abre lo plegado y se lleva la pantalla hasta el error.
    val formScroll = rememberScrollState()
    val nameView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val codeView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val priceView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val packsView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val offerView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var errorTry by remember { mutableStateOf(0) }

    LaunchedEffect(id) {
        if (id != null) {
            app.repo.productById(id)?.let { p ->
                original = p
                name = p.name; code = p.code; categoryId = p.categoryId; supplierId = p.supplierId; areaId = p.areaId
                cost = p.cost; price = p.price; stock = p.stock; minStock = p.minStock; unit = p.unit
                offerPrice = p.offerPrice.takeIf { it > 0 }; offerUntil = com.vitrinapos.data.Offers.day(p.offerUntil)?.let { com.vitrinapos.data.Offers.input(it) } ?: ""
                discountText = if (p.discountPct > 0) p.discountPct.toString() else ""
                discountUntil = com.vitrinapos.data.Offers.day(p.discountUntil)?.let { com.vitrinapos.data.Offers.input(it) } ?: ""
                cutMode = when { p.offerPrice > 0 -> PriceCut.OFFER; p.discountPct > 0 -> PriceCut.DISCOUNT; else -> PriceCut.NONE }
                scaleCode = p.scaleCode; shelfDays = if (p.shelfDays > 0) p.shelfDays.toString() else ""
                weigh = com.vitrinapos.data.WeighInfo(p.weighTare, p.weighMin, p.weighQuick == 1L)
                buyUnit = p.buyUnit; carcass = p.carcass == 1L
                wholesale = com.vitrinapos.data.WholesaleInfo(p.wholesaleMode.toInt(), p.wholesalePrice, p.wholesaleMin)
                taxChoice = com.vitrinapos.data.Itbis.choiceOf(p.taxable == 1L, p.taxRate, s.taxRate)
                trackStock = p.trackStock == 1L; isService = p.isService == 1L; imagePath = p.imagePath; description = p.description
                askPrice = p.askPrice == 1L; askDetail = p.askDetail
                bookSpa = p.bookSpa == 1L; bookSpaTouched = true
                serialized = p.serialized == 1L; variantGroup = p.variantGroup; variantName = p.variantName
                sessions = p.sessions.takeIf { it > 0 }?.toDouble(); sessionDays = p.sessionDays.takeIf { it > 0 }?.toDouble(); membership = p.membership == 1L; rollover = p.rollover == 1L
                packs.clear(); packs.addAll(com.vitrinapos.data.Packs.of(p))
                drug = com.vitrinapos.data.DrugInfo(p.activeIngredient, p.strength, p.dosageForm, p.lab, p.rxRequired == 1L, p.controlled)
                packMode = packs.isNotEmpty()
                offerOpen = cutMode != PriceCut.NONE || offerUntil.isNotBlank()
                descOpen = description.isNotBlank()
                codesOpen = p.altCodes.isNotBlank()
            }
            moves = app.repo.movesByProduct(id)
            loaded = true
        } else if (copyOf != null) {
            // Nueva variante: copia los datos del producto y entra en su grupo.
            app.repo.productById(copyOf)?.let { p ->
                name = p.name; categoryId = p.categoryId; supplierId = p.supplierId; cost = p.cost; price = p.price; unit = p.unit; areaId = p.areaId
                taxChoice = com.vitrinapos.data.Itbis.choiceOf(p.taxable == 1L, p.taxRate, s.taxRate)
                trackStock = p.trackStock == 1L; imagePath = p.imagePath; description = p.description
                serialized = p.serialized == 1L; variantGroup = p.variantGroup.ifBlank { "g${p.id}" }
                drug = com.vitrinapos.data.DrugInfo(p.activeIngredient, p.strength, p.dosageForm, p.lab, p.rxRequired == 1L, p.controlled)
                descOpen = description.isNotBlank()
            }
        }
    }
    // Si se sale sin guardar, borra las fotos nuevas que no se usaron.
    DisposableEffect(Unit) {
        onDispose {
            val keep = if (saved) imagePath else original?.imagePath
            createdImages.filter { it != keep }.forEach { app.repo.deleteImage(it) }
        }
    }

    val picker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            val stored = app.repo.importImage(temp)
            temp.delete()
            if (stored != null) { createdImages += stored; imagePath = stored } else app.toast("No se pudo leer la imagen")
        }
    }
    val scanner = rememberBarcodeScanner { code = it }

    val duplicate = code.isNotBlank() && app.repo.productForCode(code, products.filter { it.id != id }) != null
    val nameError = if (showErrors && name.isBlank()) "Escribe el nombre" else null
    val priceError = if (showErrors && price == null) "Escribe el precio" else if (price != null && price!! <= 0) "El precio debe ser mayor que cero" else null
    val codeError = if (duplicate) "Ya existe otro producto con este código" else null

    val offerDay = com.vitrinapos.data.Offers.parseInput(offerUntil)
    val offer = com.vitrinapos.data.OfferInfo(offerPrice ?: 0, offerDay?.toString() ?: "")
    val offerError = when {
        cutMode != PriceCut.OFFER -> null
        (offerPrice ?: 0) > 0 && (price ?: 0) > 0 && offerPrice!! >= price!! -> "Debe ser menor que el precio normal"
        else -> null
    }
    val today = com.vitrinapos.data.Time.local(com.vitrinapos.data.Time.now()).date
    val offerDateError = when {
        cutMode != PriceCut.OFFER -> null
        offerUntil.isNotBlank() && offerDay == null -> "Usa día/mes/año"
        offerDay != null && (offerPrice ?: 0) > 0 && offerDay < today -> "Esa fecha ya pasó"
        else -> null
    }
    // Descuento: de 1 a 90 % (vacío = sin descuento) y la fecha como la de la oferta.
    val discountPct = discountText.toIntOrNull() ?: 0
    val discountDay = com.vitrinapos.data.Offers.parseInput(discountUntil)
    val discountError = if (cutMode == PriceCut.DISCOUNT && discountText.isNotEmpty() && discountPct !in 1..com.vitrinapos.data.Offers.MAX_PCT) "Del 1 al ${com.vitrinapos.data.Offers.MAX_PCT} %" else null
    val discountDateError = when {
        cutMode != PriceCut.DISCOUNT -> null
        discountUntil.isNotBlank() && discountDay == null -> "Usa día/mes/año"
        discountDay != null && discountPct > 0 && discountDay < today -> "Esa fecha ya pasó"
        else -> null
    }
    val cutError = offerError ?: offerDateError ?: discountError ?: discountDateError
    // A cuánto se vendería con la rebaja elegida (null = sin rebaja) y si queda debajo del costo.
    val cutPrice: Long? = when (cutMode) {
        PriceCut.OFFER -> offerPrice?.takeIf { it > 0 && it < (price ?: 0) }
        PriceCut.DISCOUNT -> price?.takeIf { it > 0 && discountPct in 1..com.vitrinapos.data.Offers.MAX_PCT }?.let { com.vitrinapos.data.Offers.discounted(it, discountPct) }
        PriceCut.NONE -> null
    }
    val belowCost = cutPrice != null && com.vitrinapos.data.Offers.belowCost(cutPrice, cost ?: 0)
    val recipeOn = !isService && !serialized && recipeForm.active
    val recipeCost = if (recipeOn) recipeForm.cost(recipeIngs) else null
    val snapshot = listOf(name, code, categoryId, areaId, supplierId, cost, price, stock, minStock, unit, taxChoice, trackStock, isService, imagePath, description, serialized, variantName, packs.toList(), scaleCode, shelfDays, drug, weigh, offerPrice, offerUntil, askPrice, askDetail, buyUnit, carcass, cutMode, discountText, discountUntil, recipeForm.dirty(), wholesale, bookSpa, newImeiList)
    val asks = isService && askPrice && (sessions ?: 0.0) <= 0
    val bookSpaShown = app.sees(com.vitrinapos.data.Feature.SPA, s) && isService && (sessions ?: 0.0) <= 0 && !membership
    val bookSpaNow = if (bookSpaTouched) bookSpa else com.vitrinapos.data.Bookings.looksSpa(name, "", "", 0, 0)
    val sellsByPack = !isService && !serialized
    val packProblem = if (sellsByPack) com.vitrinapos.data.Packs.problem(packs, price ?: 0) else null
    var baseline by remember { mutableStateOf<List<Any?>?>(null) }
    androidx.compose.runtime.SideEffect { if (loaded && baseline == null) baseline = snapshot }
    // Lo que se veía al abrir la ficha: al guardar solo cuenta lo que se cambió (lo que otro equipo cambió mientras tanto se queda).
    var wasDraft by remember { mutableStateOf<ProductDraft?>(null) }
    com.vitrinapos.ui.components.TrackUnsaved(baseline != null && snapshot != baseline && !saved)

    /** El producto como queda con lo que hay en la ficha (al guardar; y al abrirla, lo que se veía). */
    fun draft(): ProductDraft = ProductDraft(
        id = id, name = name, code = code, categoryId = categoryId, supplierId = supplierId,
        cost = recipeCost ?: cost ?: 0, price = price ?: 0, initialStock = if (id == null) (if (serialized && !isService && newImeis.isNotEmpty()) 0.0 else stock ?: 0.0) else 0.0,
        minStock = minStock ?: 0.0, unit = unit, taxable = com.vitrinapos.data.Itbis.draftOf(taxChoice).first,
        taxRate = com.vitrinapos.data.Itbis.draftOf(taxChoice).second, trackStock = (if (recipeOn) recipeForm.trackStock(trackStock) else trackStock) && !isService,
        imagePath = imagePath, description = description, isService = isService,
        serialized = serialized && !isService, variantGroup = if (isService) "" else variantGroup,
        variantName = if (isService) "" else variantName.trim(),
        sessions = if (isService) (sessions ?: 0.0).toInt() else 0, sessionDays = if (isService) (if (membership) 30 else (sessionDays ?: 0.0).toInt()) else 0,
        membership = isService && membership, rollover = isService && membership && rollover,
        packs = if (sellsByPack) packs.toList() else emptyList(),
        scale = com.vitrinapos.data.ScaleInfo(
            if (!isService && com.vitrinapos.data.Scale.isWeight(unit)) scaleCode.trim() else "",
            shelfDays.toIntOrNull() ?: 0,
        ),
        drug = if (app.pharmaOn(s) && !isService) drug else null,
        weigh = if (!isService && com.vitrinapos.data.Scale.isWeight(unit)) weigh else com.vitrinapos.data.WeighInfo(),
        // Con las áreas apagadas no se toca (0 = sin área).
        areaId = if (app.areasOn()) areaId ?: 0 else null,
        // Uno u otro: el que no está elegido se guarda vacío (y en el núcleo, guardar uno borra el otro).
        offer = if (asks || cutMode != PriceCut.OFFER) com.vitrinapos.data.OfferInfo(0, "") else offer,
        discount = if (asks || cutMode != PriceCut.DISCOUNT || discountPct !in 1..com.vitrinapos.data.Offers.MAX_PCT) com.vitrinapos.data.DiscountInfo(0, "")
            else com.vitrinapos.data.DiscountInfo(discountPct, discountDay?.toString() ?: ""),
        askPrice = com.vitrinapos.data.AskPrice(asks, if (asks) askDetail else ""),
        meat = if (!isService && com.vitrinapos.data.Scale.isWeight(unit)) com.vitrinapos.data.MeatInfo(buyUnit, carcass && trackStock) else com.vitrinapos.data.MeatInfo(),
        // Venta al por mayor (85): solo con la venta al por mayor encendida (si no, no se toca).
        wholesale = if (app.settingsNow.wholesaleOn && !asks) wholesale.let { w -> if (w.mode == com.vitrinapos.data.Wholesale.FIXED && w.price >= (price ?: 0)) w.copy(mode = com.vitrinapos.data.Wholesale.GENERAL, price = 0) else w } else null,
        // Solo si cambió (así un equipo principal de antes no recibe nada que no entiende).
        bookSpa = (bookSpaShown && bookSpaNow).takeIf { it != (original?.bookSpa == 1L) },
    )
    androidx.compose.runtime.SideEffect { if (loaded && id != null && wasDraft == null) wasDraft = draft() }

    var saving by remember { mutableStateOf(false) }
    fun save(another: Boolean, belowOk: Boolean = false) {
        showErrors = true
        if (saving) return
        if (name.isBlank() || price == null || (price ?: 0) <= 0 || duplicate || packProblem != null || cutError != null || (recipeOn && recipeForm.problem() != null)) {
            if (cutError != null) offerOpen = true
            errorTry++
            return
        }
        val imeiBoxOn = serialized && !isService && app.can(com.vitrinapos.data.Permission.ADJUST_STOCK)
        if (imeiBoxOn && newImeis.any { it in imeiOwners }) { app.toast("Hay IMEI en rojo que ya están en existencia: quítalos para guardar"); return }
        // Con la rebaja debajo del costo: se avisa y se pregunta (quien no ve el costo no recibe el aviso).
        if (belowCost && !belowOk && (app.can(com.vitrinapos.data.Permission.COST_EDIT) || app.can(com.vitrinapos.data.Permission.REPORTS)) && !asks) { belowAsk = another; return }
        saving = true
        scope.launch {
            val newId = try { app.repo.saveProduct(draft(), wasDraft) } finally { saving = false }
            if (original?.imagePath != null && original?.imagePath != imagePath) app.repo.deleteImage(original?.imagePath)
            if (!isService) envForm.saveIfChanged(app, newId, if (sellsByPack) packs.toList() else emptyList())
            if (!isService) recipeForm.saveIfChanged(app, newId)?.let { app.toast("La receta no se guardó: $it") }
            // Los IMEI de la ficha, ya con el producto guardado (con "Con IMEI" encendido). Si no entran, el producto queda
            // guardado y se abre su pantalla de IMEI para registrarlos ahí (no se vuelve a guardar la ficha: crearía otro).
            val imeis = if (imeiBoxOn) newImeis.toList() else emptyList()
            if (imeis.isNotEmpty()) {
                val err = runCatching { app.repo.addUnits(newId, imeis) }.exceptionOrNull()
                if (err != null) {
                    saved = true; app.unsaved = null
                    app.toast("El producto se guardó, pero los IMEI no: ${err.message ?: "inténtalo otra vez"}")
                    app.replace(Screen.ProductUnits(newId))
                    return@launch
                }
            }
            // Por peso y con algo nuevo para la báscula: "¿Enviarlo a la báscula ahora?" (con IP) o el recordatorio. Se lee
            // antes de salir de la pantalla (al salir, esto se detiene).
            val scaleNext = runCatching { app.repo.productById(newId) }.getOrNull()?.let { app.scaleAfterSave(original, it) }
                ?: com.vitrinapos.data.ScaleSend.AfterSave.NONE
            saved = true
            app.unsaved = null
            app.toast((if (id == null) (if (isService) "Servicio guardado" else "Producto guardado") else "Cambios guardados") +
                (if (imeis.isNotEmpty()) " · ${imeis.size} IMEI ${if (imeis.size == 1) "listo" else "listos"} para vender" else ""))
            if (another) app.replace(Screen.ProductForm(key = newId, weighed = weighed)) else app.back()
            val askLabels = id == null && !another && app.settingsNow.labelAskOnSave
            // "Guardar y crear otro" (entrando varios): sin la pregunta, solo el recordatorio.
            if (another && scaleNext != com.vitrinapos.data.ScaleSend.AfterSave.NONE) app.toast(REMIND_SCALE_TEXT)
            else when (scaleNext) {
                // Ya estaba y cambió (precio, nombre…) con "Enviar solo al cambiar un precio": se manda sin preguntar.
                com.vitrinapos.data.ScaleSend.AfterSave.ASK ->
                    if (original != null && app.settingsNow.scaleAutoSend) app.sendToScaleQuietly(listOf(newId))
                    else app.scaleAsk = com.vitrinapos.AppState.ScaleAsk(newId, thenLabels = askLabels)
                com.vitrinapos.data.ScaleSend.AfterSave.REMIND -> {
                    if (askLabels) app.labelPrompt = newId
                    if (app.current == Screen.ScaleSend) app.toast(REMIND_SCALE_TEXT)
                    else app.toast(REMIND_SCALE_TEXT, "Abrir") { if (app.current != Screen.ScaleSend) app.open(Screen.ScaleSend) }
                }
                else -> if (askLabels) app.labelPrompt = newId
            }
        }
    }

    LaunchedEffect(errorTry) {
        if (errorTry == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(80)
        val target = when {
            name.isBlank() -> nameView
            duplicate -> codeView
            price == null || (price ?: 0) <= 0 -> priceView
            packProblem != null -> packsView
            else -> offerView
        }
        runCatching { target.bringIntoView() }
    }

    // En la computadora (ancha) los dos botones de guardar van arriba a la derecha y no hay barra abajo; en el celular, abajo.
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 900.dp
    Column(Modifier.fillMaxSize()) {
        val title = when { copyOf != null && id == null -> "Nueva variante"; id == null && isService -> "Nuevo servicio"; id == null -> "Nuevo producto"; isService -> "Editar servicio"; else -> "Editar producto" }
        val topIcons: @Composable () -> Unit = {
            if (id != null) IconButton(onClick = { app.openLabelsFor(listOf(com.vitrinapos.AppState.LabelItem(id, original?.suggestedCopies() ?: 1))) }) {
                Icon(Icons.Rounded.QrCode2, "Etiquetas", tint = MaterialTheme.colorScheme.primary)
            }
            if (id != null && app.can(com.vitrinapos.data.Permission.DELETE_RECORDS)) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Eliminar", tint = MaterialTheme.colorScheme.error) }
        }
        if (wide) ScreenHeader(title, onBack = { app.back() }, help = false) {
            topIcons()
            com.vitrinapos.ui.HelpButton()
            Text("Obligatorio: nombre y precio", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
            if (id == null) OutlinedButton(
                onClick = { save(true) }, enabled = !saving, shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary), modifier = Modifier.height(42.dp),
            ) { Text("Guardar y otro", fontWeight = FontWeight.Bold) }
            Button(onClick = { save(false) }, enabled = !saving, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(42.dp)) {
                if (saving) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Icon(Icons.Rounded.Check, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text(if (saving) "Guardando…" else "Guardar", fontWeight = FontWeight.Bold)
            }
        } else ScreenHeader(title, onBack = { app.back() }) {
            topIcons()
            TextButton(onClick = { save(false) }, enabled = !saving) { Text(if (saving) "Guardando…" else "Guardar", fontWeight = FontWeight.Bold) }
        }
        if (!loaded) return@Column
        // El costo: lo cambia quien tiene "Cambiar costos" (el dueño y el administrador siempre); con "Reportes y ganancias"
        // solo se ve; sin ninguno de los dos no sale (ni la ganancia).
        val costEdit = app.can(com.vitrinapos.data.Permission.COST_EDIT)
        val costSee = costEdit || app.can(com.vitrinapos.data.Permission.REPORTS)
        // ③ ¿Cómo lo vendes?: por unidad, por peso, por funda o caja (suelto y en paquete) o por medida.
        val mode = when {
            isService -> null
            com.vitrinapos.data.Scale.isWeight(unit) -> SaleMode.WEIGHT
            com.vitrinapos.data.Units.isMeasure(unit) -> SaleMode.MEASURE
            packMode -> SaleMode.PACK
            else -> SaleMode.UNIT
        }
        val byWeight = mode == SaleMode.WEIGHT
        val unitWord = if (byWeight) com.vitrinapos.data.Scale.unitName(com.vitrinapos.data.Scale.norm(unit)) else com.vitrinapos.data.Units.label(unit).lowercase()
        // Las presentaciones salen con "Por funda o caja" y también si el producto ya tiene alguna (que no parezca perdida).
        val showPacks = sellsByPack && (mode == SaleMode.PACK || packs.isNotEmpty())
        val showOffer = !(isService && (sessions ?: 0.0) > 0) && !asks
        val pharma = app.pharmaOn(s) && !isService
        // Los números de los pasos (el de Medicamento y el de Existencias salen solo cuando aplican).
        val nDrug = if (pharma) 5 else null
        val nStock = if (!isService) (nDrug ?: 4) + 1 else null
        val nMore = (nStock ?: nDrug ?: 4) + 1
        val showCodes = id != null && ((original?.altCodes ?: "").isNotBlank() || app.can(com.vitrinapos.data.Permission.CATALOG_EDIT))
        val showMoves = id != null && moves.isNotEmpty()
        // A la derecha del título del precio: por qué unidad es y dónde se cambia.
        val weightWord = com.vitrinapos.data.Scale.unitName(
            com.vitrinapos.data.Scale.norm(s.liveScaleUnit.takeIf { s.liveScaleOn } ?: s.scaleUnit).takeIf { com.vitrinapos.data.Scale.isWeight(it) } ?: "lb")
        val priceHint = when (mode) {
            null -> null
            SaleMode.WEIGHT, SaleMode.MEASURE -> "Por $unitWord · lo cambias en el paso 3"
            SaleMode.PACK -> (if (unitWord == "unidad") "Por unidad suelta" else "Por $unitWord, la suelta") + " · las fundas, en el paso 3"
            SaleMode.UNIT -> "Por $unitWord · cambia a \"por $weightWord\" si eliges Por peso"
        }

        fun setUnit(u: String) {
            val was = com.vitrinapos.data.Scale.isWeight(unit)
            val now = com.vitrinapos.data.Scale.isWeight(u)
            unit = u
            // Al pasar a libra, kilo u onza queda igual que con "Por peso" (su número de báscula y en "Pesables").
            if (now && !was && !isService) {
                if (scaleCode.isBlank()) scaleCode = com.vitrinapos.data.Scale.nextCode(products.filter { it.id != id }, s.scaleCodeLen)
                weigh = weigh.copy(quick = true)
            }
            if (!now && was) scaleCode = ""
            if (now || com.vitrinapos.data.Units.isMeasure(u)) packMode = false
        }
        fun pickMode(m: SaleMode) {
            when (m) {
                SaleMode.WEIGHT -> if (!com.vitrinapos.data.Scale.isWeight(unit)) setUnit(
                    com.vitrinapos.data.Scale.norm(s.liveScaleUnit.takeIf { s.liveScaleOn } ?: s.scaleUnit).takeIf { com.vitrinapos.data.Scale.isWeight(it) } ?: "lb")
                SaleMode.MEASURE -> if (!com.vitrinapos.data.Units.isMeasure(unit)) setUnit(com.vitrinapos.data.Units.groups[2].options.first().code)
                else -> if (com.vitrinapos.data.Scale.isWeight(unit) || com.vitrinapos.data.Units.isMeasure(unit)) setUnit("und")
            }
            packMode = m == SaleMode.PACK
        }

        // ---------- Producto o servicio ----------
        val kind: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(selected = !isService, onClick = { isService = false; if (unit == "servicio") unit = "und" }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Producto") }
                    SegmentedButton(selected = isService, onClick = { isService = true; trackStock = false; if (unit == "und") unit = "servicio" }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Servicio") }
                }
                Text(
                    if (isService) "Mano de obra, instalación, reparación o cualquier trabajo. No lleva existencias y en la factura electrónica sale como servicio."
                    else "Un artículo físico que se vende y se cuenta en el inventario.",
                    fontSize = 12.sp, color = AppTheme.extra.muted,
                )
            }
        }

        // ---------- ① Foto y nombre ----------
        val photoAndName: @Composable () -> Unit = {
            FormStep(1, "Foto y nombre") {
                if (imagePath != null) {
                    Box(Modifier.fillMaxWidth().height(220.dp)) {
                        ProductImage(imagePath, name.ifBlank { "Producto" }, Modifier.fillMaxSize(), RoundedCornerShape(20.dp), maxSide = 1080)
                        Row(Modifier.align(Alignment.BottomCenter).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (picker.canTakePhoto) PhotoAction(Icons.Rounded.CameraAlt, "Repetir") { picker.takePhoto() }
                            PhotoAction(Icons.Rounded.PhotoLibrary, "Galería") { picker.pickFromGallery() }
                            PhotoAction(Icons.Rounded.Delete, "Quitar") { imagePath = null }
                        }
                    }
                } else {
                    // Sin foto: un recuadro blanco de raya punteada, que no compite con los campos.
                    val dash = if (AppTheme.extra.isDark) Color(0xFF5A635F) else Color(0xFFAAB7B2)
                    Column(
                        Modifier.fillMaxWidth().height(if (picker.canTakePhoto) 124.dp else 104.dp).clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .drawBehind {
                                val w = 1.5.dp.toPx()
                                drawRoundRect(
                                    dash, topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
                                    size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()),
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(w, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))),
                                )
                            }
                            .clickable { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (picker.canTakePhoto) Icons.Rounded.CameraAlt else Icons.Rounded.PhotoLibrary, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (picker.canTakePhoto) "Tomar foto del producto" else "Elegir foto del producto", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        if (picker.canTakePhoto) {
                            TextButton(onClick = { picker.pickFromGallery() }) { Text("o elegir de la galería") }
                        }
                    }
                }
                TextInput(name, { name = it }, if (isService) "Nombre del servicio *" else "Nombre del producto *",
                    Modifier.fillMaxWidth().bringIntoViewRequester(nameView), error = nameError)
                if (!isService && (variantGroup.isNotBlank() || variantName.isNotBlank())) {
                    TextInput(variantName, { variantName = it }, "Variante (color, capacidad…)", placeholder = "Ej.: Azul 128 GB")
                    val siblings = products.filter { variantGroup.isNotBlank() && it.variantGroup == variantGroup && it.id != id }
                    if (siblings.isNotEmpty()) Text("Otras variantes: " + siblings.joinToString(", ") { it.variantName.ifBlank { it.name } }, fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                TextInput(
                    code, { code = it }, "Código de barras o referencia", Modifier.fillMaxWidth().bringIntoViewRequester(codeView), error = codeError,
                    placeholder = "Vacío: se asigna uno para su etiqueta",
                    trailing = {
                        Row {
                            if (scanner != null) IconButton(onClick = scanner) { Icon(Icons.Rounded.QrCodeScanner, "Escanear", tint = MaterialTheme.colorScheme.primary) }
                            IconButton(onClick = { code = com.vitrinapos.labels.Codes.newInternalEan { c -> products.any { it.code == c } } }) { Icon(Icons.Rounded.AutoAwesome, "Generar código", tint = MaterialTheme.colorScheme.primary) }
                        }
                    },
                )
                // Una etiqueta de la báscula guardada como código (pasa al escanearla en "Crear"): cambia con cada peso, no sirve.
                // Avisa si es la etiqueta de este mismo producto (lleva su número de báscula) o si se acaba de escanear la de otro.
                val labelOwner = remember(code, products) {
                    if (!com.vitrinapos.data.Scale.looksLikeLabel(code)) null
                    else com.vitrinapos.data.Scale.labelOwner(code.trim(), products)?.takeIf { o -> o.id == id || products.firstOrNull { it.id == id }?.code != code.trim() }
                }
                if (labelOwner != null) {
                    val fg = AppTheme.extra.warn
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text("Este código es una etiqueta de la báscula", fontWeight = FontWeight.Bold, color = fg, fontSize = 14.sp)
                        Text("Cambia con cada peso, así que no sirve como código del producto. En Vender, la etiqueta se lee por el número de báscula" +
                            (labelOwner?.let { " (es de ${it.name})" } ?: "") + ".", fontSize = 12.5.sp, color = fg)
                        TextButton(onClick = { code = "" }, contentPadding = PaddingValues(0.dp)) { Text("Quitar este código ›", fontWeight = FontWeight.Bold, color = fg) }
                    }
                }
                // Producto con IMEI y 15 números en "Código de barras": casi siempre es el IMEI de una unidad puesto en el lugar equivocado.
                val imeiCodeKey = "${id ?: 0}:${code.trim()}"
                if (serialized && !isService && app.can(com.vitrinapos.data.Permission.ADJUST_STOCK) && ImeiPlan.looksLikeImei(code) && imeiCodeKey !in app.modelCodesOk)
                    ImeiInCodeWarning(
                        onMove = {
                            val c = code.trim().uppercase()
                            if (c !in newImeis && liveUnits.none { it.productId == id && it.serial == c }) newImeis += c
                            code = ""
                        },
                        onKeep = { app.modelCodesOk += imeiCodeKey },
                    )
            }
        }

        // ---------- ③ ¿Cómo lo vendes? (en la computadora, arriba de la derecha) ----------
        val howSold: @Composable () -> Unit = {
            FormStep(3, if (isService) "¿Cómo lo cobras?" else "¿Cómo lo vendes?", first = wide) {
                if (!isService) {
                    // Solo las formas de vender de su negocio (la regla única): "Por peso" donde se pesa, "Por funda o caja" y "Por
                    // medida" donde se usan. La que ya tiene el producto sale siempre.
                    val modes = SaleMode.entries.filter { m ->
                        m == mode || when (m) {
                            SaleMode.UNIT -> true
                            SaleMode.WEIGHT -> app.scaleShown(s)
                            SaleMode.PACK -> app.offers(com.vitrinapos.data.Feature.PACKS, s) || packs.isNotEmpty()
                            SaleMode.MEASURE -> app.offers(com.vitrinapos.data.Feature.MEASURE, s)
                        }
                    }
                    SaleModeCards(mode, modes) { pickMode(it) }
                    // La unidad exacta (Unidad, Funda, Botella… o Metro, Galón…): todas las de "¿Cómo lo vendes?".
                    when (mode) {
                        SaleMode.UNIT -> UnitPickRow("Lo cuentas por", unit) { setUnit(it) }
                        SaleMode.PACK -> UnitPickRow("La suelta se cuenta por", unit) { setUnit(it) }
                        SaleMode.MEASURE -> UnitPickRow("Lo mides por", unit) { setUnit(it) }
                        else -> {}
                    }
                    if (byWeight) RevealBlock("Sale solo con \"Por peso\"", "bloque-peso") {
                        MeatUnitFields(unit, { u -> unit = u; if (com.vitrinapos.data.Scale.norm(buyUnit) == u) buyUnit = "" }, buyUnit, { buyUnit = it }, carcass)
                        ProductScaleFields(unit, scaleCode, { scaleCode = it }, shelfDays, { shelfDays = it }, products.filter { it.id != id }, weigh, { weigh = it }) {
                            // Cuánto del nombre cabe en la etiqueta de la báscula (el nombre con la variante, como va a la báscula).
                            if (name.isNotBlank()) {
                                val full = if (variantName.isBlank()) name else "$name · ${variantName.trim()}"
                                ScaleNameFit(com.vitrinapos.data.Txp.nameFit(full, s.scaleNameMax))
                            }
                        }
                        if (carcass || app.meatShown(s)) MeatCarcassSwitch(unit, buyUnit, carcass) { carcass = it; if (it) { trackStock = true; buyUnit = "" } }
                    }
                    if (mode == SaleMode.PACK && !sellsByPack) Text(if (app.sees(com.vitrinapos.data.Feature.IMEI, s)) "Lo que lleva IMEI o número de serie se vende de uno en uno: no lleva fundas ni cajas." else "Lo que lleva número de serie se vende de uno en uno: no lleva fundas ni cajas.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    if (showPacks) Box(Modifier.bringIntoViewRequester(packsView)) {
                        RevealBlock(if (mode == SaleMode.PACK) "Sale solo con \"Por funda o caja\"" else "Presentaciones y ofertas", "bloque-funda") {
                            PacksEditor(packs, price, unit, original?.stock, s.currencySymbol, if (showErrors) packProblem else null, unitCost = cost, title = null)
                        }
                    }
                    if (!com.vitrinapos.data.Scale.isWeight(unit)) ProductEnvaseSection(envForm, if (sellsByPack) packs.toList() else emptyList())
                } else {
                    // Centro de masajes: un servicio puede ser un paquete de varias sesiones que el cliente va usando.
                    if (app.sees(com.vitrinapos.data.Feature.SPA, s)) AppCard {
                        Text("Paquete de sesiones", fontWeight = FontWeight.Bold)
                        Text("Si lo llenas, al venderlo las sesiones quedan en la ficha del cliente y se van usando con ticket.", fontSize = 12.sp, color = AppTheme.extra.muted)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            com.vitrinapos.ui.components.QtyInput(sessions, { sessions = it }, "Sesiones", Modifier.weight(1f))
                            com.vitrinapos.ui.components.QtyInput(sessionDays, { sessionDays = it }, "Vence en días (0 = no)", Modifier.weight(1f))
                        }
                        (sessions ?: 0.0).toInt().takeIf { it > 0 && (price ?: 0) > 0 }?.let { n ->
                            Text("${Money.format((price ?: 0) / n, s.currencySymbol)} por sesión", fontSize = 12.sp, color = AppTheme.extra.ok)
                        }
                        if ((sessions ?: 0.0) > 0) ToggleRow("Membresía mensual", "Las sesiones son del mes (vence a los 30 días) y en la ficha del cliente sale “Renovar”.",
                            membership, { membership = it; if (it) sessionDays = 30.0 }, Modifier.padding(top = 8.dp))
                        if (membership && (sessions ?: 0.0) > 0) ToggleRow("Las sesiones que sobran pasan al mes siguiente", "Si no, cada mes empieza con las sesiones del plan.",
                            rollover, { rollover = it }, Modifier.padding(top = 8.dp))
                    }
                    // Servicio con precio y costo al vender: lo de la ficha queda como referencia.
                    if ((sessions ?: 0.0) <= 0) AskPriceSwitch(askPrice) { askPrice = it }
                    // Reservas separadas: solo lo marcado sale en la página de masajes (nunca un lavado ni un trabajo del taller).
                    if (bookSpaShown) ToggleRow("Se reserva en Masajes", "Sale en tu página de reservas de masajes.",
                        bookSpaNow, { bookSpa = it; bookSpaTouched = true }, Modifier.padding(top = 8.dp))
                    // Masajes (95): los extras de este servicio (suman precio y, si llevan tiempo, alargan la cita).
                    if (app.sees(com.vitrinapos.data.Feature.SPA, s) && id != null) SpaServiceExtrasCard(id, Modifier.padding(top = 8.dp))
                    if (asks) {
                        TextInput(askDetail, { askDetail = it.take(com.vitrinapos.data.AskPrices.MAX_LABEL) }, "Pedir un detalle (opcional)", placeholder = com.vitrinapos.data.BusinessCopy.askDetailPlaceholder(s, app.sees(com.vitrinapos.data.Feature.IMEI, s)))
                        Text(
                            com.vitrinapos.data.BusinessCopy.askPriceHint(s),
                            color = AppTheme.extra.ok, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.okSoft).padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                    // Un servicio que ya tenía otra unidad (hora, visita…) la sigue mostrando.
                    if (unit != "servicio" && unit != "und") UnitPickRow("Lo cobras por", unit) { setUnit(it) }
                }
            }
        }

        // ---------- ② Precio ----------
        val priceStep: @Composable () -> Unit = {
            FormStep(2, when (mode) { SaleMode.WEIGHT, SaleMode.MEASURE -> "Precio por $unitWord"; else -> "Precio" }, Modifier.bringIntoViewRequester(priceView), hint = priceHint) {
                // Por peso (carnicería, quesos…): el costo por la unidad de compra, el precio por la de venta y el sugerido.
                if (byWeight) MeatPriceFields(unit, buyUnit, carcass, cost, { cost = it }, price, { price = it }, costEdit, costSee, priceError)
                else {
                    val measure = mode == SaleMode.MEASURE
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                        // Recetas (77): con receta, el costo sale de ella (y sigue solo a los ingredientes).
                        if (recipeCost != null) { if (costSee) RecipeCostField(recipeCost, Modifier.weight(1f)) }
                        else if (costEdit) MoneyInput(cost, { cost = it }, if (asks) "Costo de referencia" else if (measure) "Costo por $unitWord" else "Costo", Modifier.weight(1f))
                        else if (costSee) Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(1.dp, com.vitrinapos.ui.components.formLine(), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
                            Text("Costo", fontSize = 12.sp, color = AppTheme.extra.muted)
                            Text(Money.format(cost ?: 0, s.currencySymbol), fontWeight = FontWeight.Bold)
                            Text("Sin permiso para cambiarlo", fontSize = 11.sp, color = AppTheme.extra.muted)
                        }
                        MoneyInput(price, { price = it }, if (asks) "Precio de referencia *" else if (measure) "Precio por $unitWord *" else "Precio de venta *", Modifier.weight(1f), error = priceError)
                    }
                    val c = recipeCost ?: cost; val p = price
                    if (costSee && c != null && p != null && p > 0) {
                        val profit = p - c
                        // Sobre el costo, igual que en Catálogo listo y en Editar en hoja (costo 88, precio 110 = 25 %).
                        val pct = if (c > 0) profit * 100.0 / c else null
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (profit >= 0) AppTheme.extra.okSoft else AppTheme.extra.dangerSoft).padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(if (measure) "Ganancia por $unitWord" else "Ganancia por unidad", Modifier.weight(1f), color = if (profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger, fontWeight = FontWeight.SemiBold)
                            Text(Money.format(profit, s.currencySymbol) + (pct?.let { " · ${it.toInt()} %" } ?: ""), color = if (profit >= 0) AppTheme.extra.ok else AppTheme.extra.danger, fontWeight = FontWeight.Bold)
                        }
                        if (profit < 0) Text("El precio está por debajo del costo: pierdes ${Money.format(-profit, s.currencySymbol)} en cada venta.",
                            fontSize = 12.5.sp, color = AppTheme.extra.danger, modifier = Modifier.padding(start = 2.dp))
                    }
                }
                // Venta al por mayor (85): "Por mayor: RD$45 (10 % menos · ganas RD$7)" con "Cambiar".
                if (s.wholesaleOn && !asks) WholesaleProductLine(price, (recipeCost ?: cost).takeIf { costSee }, wholesale) { wholesaleOpen = true }
                ProductTaxSection(taxChoice, { taxChoice = it }, price)
                if (showOffer) {
                    val hasOffer = cutMode == PriceCut.OFFER && (offerPrice ?: 0) > 0
                    val hasDiscount = cutMode == PriceCut.DISCOUNT && discountPct in 1..com.vitrinapos.data.Offers.MAX_PCT
                    // Rebaja del precio: oferta (precio fijo) o descuento (%), nunca los dos.
                    FoldRow(
                        "Rebaja del precio", offerOpen, { offerOpen = !offerOpen }, "oferta-abrir", Icons.Rounded.LocalOffer,
                        trailing = when {
                            offerOpen -> null
                            hasOffer -> Money.format(offerPrice ?: 0, s.currencySymbol) + (offerDay?.let { " · hasta " + com.vitrinapos.data.Offers.input(it) } ?: "")
                            hasDiscount -> "−$discountPct %" + (price?.let { " · " + Money.format(com.vitrinapos.data.Offers.discounted(it, discountPct), s.currencySymbol) } ?: "") +
                                (discountDay?.let { " · hasta " + com.vitrinapos.data.Offers.input(it) } ?: "")
                            else -> "Agregar"
                        },
                        note = "· opcional",
                        modifier = Modifier.bringIntoViewRequester(offerView),
                    ) {
                        PriceCutChoice(cutMode) { cutMode = it }
                        when (cutMode) {
                            PriceCut.OFFER -> ProductOfferCard(price, offerPrice, { offerPrice = it }, offerUntil, { offerUntil = it }, offerError, offerDateError, framed = false)
                            PriceCut.DISCOUNT -> DiscountFields(price, cost.takeIf { costSee }, discountText, { discountText = it }, discountUntil, { discountUntil = it },
                                discountError, discountDateError)
                            PriceCut.NONE -> Text("Se vende a su precio normal.", fontSize = 13.sp, color = AppTheme.extra.muted)
                        }
                        if (belowCost && costSee && cutPrice != null)
                            BelowCostNote(com.vitrinapos.data.Offers.belowCostText(cutPrice, cost ?: 0, s.currencySymbol, discountPct.takeIf { cutMode == PriceCut.DISCOUNT }) +
                                " Vitrina te pregunta antes de guardar.")
                        PriceCutExplainer()
                    }
                }
            }
        }

        // ---------- ④ Dónde va ----------
        val whereStep: @Composable () -> Unit = {
            FormStep(4, "Dónde va") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProductCategoryField(categoryId, { c -> categoryId = c?.id; if (id == null) c?.areaId?.let { areaId = it } }, Modifier.weight(1f))
                    DropdownField("Proveedor", suppliers.firstOrNull { it.id == supplierId }, suppliers, { it.name }, { supplierId = it?.id }, Modifier.weight(1f))
                }
                if (app.areasOn(s)) ProductAreaChips(areaId) { areaId = it }
            }
        }

        // ---------- Medicamento (farmacias) ----------
        val drugStep: @Composable () -> Unit = {
            if (nDrug != null) FormStep(nDrug, "Medicamento") { DrugFields(drug, { drug = it }, showTitle = false) }
        }

        // ---------- ⑤ Existencias ----------
        val stockStep: @Composable () -> Unit = {
            if (nStock != null) FormStep(nStock, "Existencias") {
                // Apagado se ve en naranja (con su aviso) para que no se quede apagado sin querer.
                // Recetas (77): lo que se prepara al venderlo no tiene existencia propia (se rebaja lo que lleva).
                if (recipeOn && recipeForm.mode == com.vitrinapos.data.Recipes.ON_SALE) {
                    Text("Se prepara al venderlo: no lleva existencia propia. Cada venta rebaja del inventario lo que lleva su receta.",
                        fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.testTag("existencias-receta"))
                    return@FormStep
                }
                if (!serialized && !(recipeOn && recipeForm.mode == com.vitrinapos.data.Recipes.BATCH)) {
                    ToggleRow("Controlar existencias", "Descuenta lo vendido y avisa cuando queda poco", trackStock, { trackStock = it }, tag = "controlar-existencias")
                    if (!trackStock) Text("⚠ Apagado no sabrás cuánto te queda. Enciéndelo para casi todos los productos.",
                        fontSize = 12.5.sp, lineHeight = 16.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 2.dp).testTag("existencias-apagado"))
                }
                if (trackStock || recipeOn) RevealBlock(null, "bloque-existencias") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (id == null && !serialized) {
                            QtyInput(stock, { stock = it }, "Hay ahora", Modifier.weight(1f))
                        } else if (id != null) {
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
                                    .border(1.dp, com.vitrinapos.ui.components.formLine(), RoundedCornerShape(14.dp))
                                    .clickable(enabled = app.can(com.vitrinapos.data.Permission.ADJUST_STOCK)) { if (serialized) app.open(Screen.ProductUnits(id)) else adjust = true }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text("Hay ahora", fontSize = 12.sp, color = AppTheme.extra.muted)
                                Text(com.vitrinapos.data.Units.count(products.firstOrNull { it.id == id }?.stock ?: original?.stock ?: 0.0, unit) + " · " + (if (serialized) "${liveUnits.count { it.productId == id }} con IMEI" else "Ajustar"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                original?.let { o -> com.vitrinapos.data.Packs.stockText(o.copy(packs = com.vitrinapos.data.Packs.encode(packs.toList()))) }?.let {
                                    Text(it, fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                            }
                        }
                        QtyInput(minStock, { minStock = it }, "Avisar cuando queden", Modifier.weight(1f))
                    }
                    if (app.sees(com.vitrinapos.data.Feature.IMEI, s) || serialized) ToggleRow("Con IMEI o número de serie", "Celulares y equipos: cada unidad se registra y se vende por su IMEI",
                        serialized, { serialized = it; if (it) trackStock = true }, tag = "con-imei")
                    val imeiBoxOn = serialized && !isService && app.can(com.vitrinapos.data.Permission.ADJUST_STOCK)
                    if (imeiBoxOn) ProductImeiBox(
                        productId = id, stock = id?.let { pid -> products.firstOrNull { it.id == pid }?.stock ?: original?.stock } ?: 0.0,
                        existing = if (id == null) emptyList() else liveUnits.filter { it.productId == id }.map { it.serial },
                        pending = newImeis, owners = imeiOwners, wide = wide,
                        onOpenUnits = id?.let { pid -> { app.open(Screen.ProductUnits(pid)) } },
                    ) else if (serialized && id != null) {
                        // La existencia al día (registrar IMEI de más la sube) y no la de cuando se abrió la ficha.
                        val stockNow = products.firstOrNull { it.id == id }?.stock ?: original?.stock ?: 0.0
                        val unitsWithImei = liveUnits.count { it.productId == id }
                        val missing = (stockNow - unitsWithImei).coerceAtLeast(0.0)
                        AppCard(onClick = { app.open(Screen.ProductUnits(id)) }, color = if (missing > 0) AppTheme.extra.warnSoft else MaterialTheme.colorScheme.surface) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("$unitsWithImei con IMEI en existencia", fontWeight = FontWeight.SemiBold)
                                    Text(if (missing > 0) "Faltan ${missing.fmtQty()} por registrar: sin IMEI no se pueden vender" else "Toca para ver, agregar o buscar los IMEI",
                                        fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (serialized && id == null && !imeiBoxOn) Text("Las unidades entran con una compra (Más → Inventario) o registrando sus IMEI después de guardar.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    if (app.pharmaOn(s) && id != null && !serialized) original?.let { o -> ProductLotsSection(products.firstOrNull { it.id == o.id } ?: o) }
                }
            }
        }

        // ---------- Receta (77) ----------
        val recipeStep: @Composable () -> Unit = {
            if (!isService && !serialized && app.recipesShown(recipeForm)) ProductRecipeSection(recipeForm, id, price, costSee, showErrors, Modifier.fillMaxWidth())
        }

        // ---------- ⑥ Más opciones ----------
        val moreStep: @Composable () -> Unit = {
            FormStep(nMore, "Más opciones", hint = "Opcional") {
                FoldRow("Descripción", descOpen, { descOpen = !descOpen }, "mas-descripcion",
                    trailing = if (!descOpen && description.isNotBlank()) (description.lines().first().take(28) + (if (description.length > 28) "…" else "")) else null) {
                    TextInput(description, { description = it }, "Descripción (opcional)", singleLine = false, minLines = 2)
                }
                if (showCodes && id != null) FoldRow(if (app.sees(com.vitrinapos.data.Feature.VARIANTS, s) && !isService) "Otros códigos y variantes" else "Otros códigos y repetidos", codesOpen, { codesOpen = !codesOpen }, "mas-codigos") {
                    if ((original?.altCodes ?: "").isNotBlank()) Text("También responde a: ${original?.altCodes?.replace(",", ", ")}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    if (!isService && app.sees(com.vitrinapos.data.Feature.VARIANTS, s) && app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) {
                        OutlinedButton(onClick = { app.open(Screen.ProductForm(copyOf = id)) }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("Crear otra variante")
                        }
                    }
                    if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) {
                        OutlinedButton(onClick = { app.open(Screen.MergeProducts(id)) }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                            Text("Unir con un producto repetido")
                        }
                    }
                }
                if (showMoves && id != null) FoldRow("Últimos movimientos", movesOpen, { movesOpen = !movesOpen }, "mas-movimientos") {
                    if (app.can(com.vitrinapos.data.Permission.ADJUST_STOCK)) Text("Ver el kardex completo ›", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 13.5.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.Kardex(id)) }.padding(vertical = 4.dp))
                    moves.take(8).forEachIndexed { i, m ->
                        if (i > 0) Divider()
                        MoveRow(m.type, m.qty, m.note, m.createdAt, null)
                    }
                }
            }
        }

        // En la computadora (ancha): ① ② a la izquierda y ③ ④ ⑤ ⑥ a la derecha, en dos columnas de unos 540 dp, al centro (no
        // se estira a toda la ventana). En el celular, una sola columna en el mismo orden. Los pasos se separan con una raya
        // suave (sin tarjetas) y los campos son blancos con su borde.
        androidx.compose.runtime.CompositionLocalProvider(com.vitrinapos.ui.components.LocalFormFields provides true) {
            Column(Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(formScroll)) {
                Column(
                    Modifier.padding(horizontal = if (wide) 24.dp else 16.dp).padding(top = 4.dp, bottom = 24.dp)
                        .widthIn(max = if (wide) 1120.dp else 720.dp).align(Alignment.CenterHorizontally),
                ) {
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { kind(); photoAndName(); priceStep() }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { howSold(); recipeStep(); whereStep(); drugStep(); stockStep(); moreStep() }
                    } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        kind(); photoAndName(); priceStep(); howSold(); recipeStep(); whereStep(); drugStep(); stockStep(); moreStep()
                    }
                }
            }
        }
        if (!wide) Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Row(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (id == null) {
                    OutlinedButton(onClick = { save(true) }, enabled = !saving, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(16.dp)) { Text("Guardar y otro") }
                }
                Button(onClick = { save(false) }, enabled = !saving, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(16.dp)) {
                    if (saving) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Icon(Icons.Rounded.Check, null)
                    Spacer(Modifier.width(6.dp)); Text(if (saving) "Guardando…" else if (isService) "Guardar servicio" else "Guardar producto", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    }

    // Rebaja debajo del costo: no se impide, se pregunta (Enter no guarda: hay que tocar el botón).
    if (wholesaleOpen) WholesaleProductDialog(name.ifBlank { "Producto nuevo" }, price,
        (recipeCost ?: cost).takeIf { app.can(com.vitrinapos.data.Permission.COST_EDIT) || app.can(com.vitrinapos.data.Permission.REPORTS) }, if (sellsByPack) packs.toList() else emptyList(), wholesale,
        onDismiss = { wholesaleOpen = false }) { wholesale = it; wholesaleOpen = false }
    belowAsk?.let { another ->
        if (cutPrice != null) ConfirmDialog("¿Guardar debajo del costo?",
            com.vitrinapos.data.Offers.belowCostText(cutPrice, cost ?: 0, s.currencySymbol, discountPct.takeIf { cutMode == PriceCut.DISCOUNT }).removePrefix("⚠ ") +
                " Perderías ${Money.format((cost ?: 0) - cutPrice, s.currencySymbol)} en cada venta.",
            "Sí, guardar", onConfirm = { save(another, belowOk = true) }, onDismiss = { belowAsk = null })
    }
    if (confirmDelete && id != null) {
        ConfirmDialog("Eliminar producto", "\"$name\" dejará de aparecer en el catálogo. Las ventas anteriores se conservan.", "Eliminar",
            onConfirm = { scope.launch { app.repo.deleteProduct(id); saved = true; app.unsaved = null; app.toast("Producto eliminado"); app.back() } },
            onDismiss = { confirmDelete = false }, destructive = true)
    }
    if (adjust && id != null) {
        val seen = original?.stock
        AdjustStockDialog(seen ?: 0.0, onDismiss = { adjust = false }) { qty, note ->
            adjust = false
            scope.launch {
                // Con la existencia que se veía: si otra caja vendió mientras tanto, esa venta no se borra.
                app.repo.adjustStock(id, qty, note, seen)
                original = app.repo.productById(id)
                moves = app.repo.movesByProduct(id)
                app.toast("Stock actualizado")
            }
        }
    }
}

/**
 * El campo "Categoría" de un producto: abre la ventana con buscador. Una categoría nueva se crea por el camino de siempre
 * (con el siguiente color de la paleta) y queda elegida.
 */
@Composable
fun ProductCategoryField(categoryId: Long?, onPick: (Category?) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val categories by app.repo.categories.collectAsState()
    val products by app.repo.products.collectAsState()
    val counts = remember(products) { products.filter { it.active == 1L }.groupingBy { it.categoryId }.eachCount() }
    val items = remember(categories, counts) { categories.map { com.vitrinapos.ui.components.PickItem(it.id.toString(), it.name, counts[it.id] ?: 0) } }
    com.vitrinapos.ui.components.CategoryField(
        items, categoryId?.toString(),
        onPick = { k -> onPick(k?.toLongOrNull()?.let { id -> categories.firstOrNull { it.id == id } }) },
        onCreate = { n ->
            scope.launch {
                val newId = app.repo.saveCategory(null, n, CategoryPalette[categories.size % CategoryPalette.size])
                onPick(app.repo.categories.value.firstOrNull { it.id == newId } ?: Category(newId, n, CategoryPalette.first(), null))
                app.toast("Categoría creada: $n")
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun PhotoAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = Color(0xCC13201C), contentColor = Color.White) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)); Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}


@Composable
private fun AdjustStockDialog(current: Double, onDismiss: () -> Unit, onSave: (Double, String) -> Unit) {
    var qty by remember { mutableStateOf<Double?>(current) }
    var note by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustar stock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Stock actual: ${current.fmtQty()}. Escribe la cantidad real que tienes.", color = AppTheme.extra.muted)
                QtyInput(qty, { qty = it }, "Cantidad real")
                TextInput(note, { note = it }, "Motivo * (conteo, daño, regalo…)", error = if (tried && note.isBlank()) "Escribe el motivo del ajuste" else null)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(onClick = { tried = true; if (note.isNotBlank()) qty?.let { onSave(it, note.trim()) } }, enabled = qty != null) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun MoveRow(type: String, qty: Double, note: String, at: Long, productName: String?) {
    val positive = qty > 0
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(productName ?: MoveType.label(type), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = listOfNotNull(if (productName != null) MoveType.label(type) else null, "${Time.relativeDay(at)} ${Time.time(at)}", note.ifBlank { null }).joinToString(" · ")
            Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
        }
        Text((if (positive) "+" else "") + qty.fmtQty(), fontWeight = FontWeight.Bold, color = if (positive) AppTheme.extra.ok else AppTheme.extra.danger)
    }
}

// ================= Categorías =================

@Composable
fun CategoriesScreen() {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val categories by app.repo.categories.collectAsState()
    val products by app.repo.products.collectAsState()
    var editing by remember { mutableStateOf<Category?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Categorías", subtitle = "${categories.size} categorías", onBack = { app.back() }) {
            SquareIconButton(Icons.Rounded.Add, "Nueva categoría", primary = true) { creating = true }
        }
        if (categories.isEmpty()) {
            EmptyState(Icons.Rounded.Category, "Sin categorías", "Agrupa tus productos para encontrarlos más rápido al vender.") {
                Button(onClick = { creating = true }) { Text("Nueva categoría") }
            }
        }
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(categories, key = { it.id }) { c ->
                AppCard(onClick = { editing = c }, padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(14.dp).clip(CircleShape).background(Color(c.color)))
                        Spacer(Modifier.width(12.dp))
                        Text(c.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${products.count { it.categoryId == c.id }} productos", color = AppTheme.extra.muted, fontSize = 13.sp)
                        IconButton(onClick = { deleting = c }) { Icon(Icons.Rounded.Delete, "Eliminar", tint = AppTheme.extra.muted) }
                    }
                }
            }
        }
    }
    if (creating || editing != null) {
        CategoryDialog(editing, onDismiss = { creating = false; editing = null }) { n, color ->
            val id = editing?.id
            creating = false; editing = null
            scope.launch { app.repo.saveCategory(id, n, color) }
        }
    }
    deleting?.let { c ->
        ConfirmDialog("Eliminar categoría", "Los productos de \"${c.name}\" quedarán sin categoría.", "Eliminar",
            onConfirm = { scope.launch { app.repo.deleteCategory(c.id) } }, onDismiss = { deleting = null }, destructive = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryDialog(existing: Category?, onDismiss: () -> Unit, onSave: (String, Long) -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var color by remember { mutableStateOf(existing?.color ?: CategoryPalette.first()) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Nueva categoría" else "Editar categoría") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextInput(name, { name = it }, "Nombre")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CategoryPalette.forEach { c ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(Color(c)).clickable { color = c },
                            contentAlignment = Alignment.Center,
                        ) { if (c == color) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { onSave(name, color) }, enabled = name.isNotBlank()) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ================= Movimientos =================

@Composable
fun StockMovesScreen() {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val moves by produceState(emptyList<com.vitrinapos.db.SelectRecent>(), products) { value = app.repo.recentMoves(200) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Movimientos de inventario", subtitle = "Ventas, entradas y ajustes", onBack = { app.back() }) {
            SquareIconButton(Icons.Rounded.MoveToInbox, "Entrada de mercancía", primary = true) { app.open(Screen.StockEntry()) }
        }
        if (moves.isEmpty()) EmptyState(Icons.Rounded.History, "Sin movimientos", "Aquí verás cada venta, entrada y ajuste de inventario.")
        TouchLazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            items(moves, key = { it.id }) { m ->
                MoveRow(m.type, m.qty, m.note, m.createdAt, m.productName)
                Divider()
            }
        }
    }
}

@Composable
fun SmallPill(text: String) = Pill(text, AppTheme.extra.muted, MaterialTheme.colorScheme.surfaceContainer)


/**
 * "Precio y oferta" en la ficha: el precio de oferta y hasta cuándo (los dos opcionales). Debajo, en verde, cuánto se
 * ahorra el cliente y cuándo vuelve al precio normal. Mientras vale, se vende a ese precio en todas partes y el de antes
 * sale tachado; al pasar el día vuelve solo al normal.
 */
@Composable
private fun ProductOfferCard(
    price: Long?, offerPrice: Long?, onOffer: (Long?) -> Unit, until: String, onUntil: (String) -> Unit, error: String?, dateError: String?,
    framed: Boolean = true,
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    // [framed] = en su propia tarjeta con título; sin él va dentro de la fila "Precio de oferta" de la ficha.
    val body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        if (framed) Text("Precio y oferta", fontWeight = FontWeight.Bold)
        Text("Opcional. Mientras dure, se vende a este precio y el de antes sale tachado en Vender, en la TV y en el ticket.",
            fontSize = 12.sp, color = ex.muted, lineHeight = 16.sp)
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints {
            val narrow = maxWidth < 420.dp
            val offerField: @Composable (Modifier) -> Unit = { m ->
                MoneyInput(offerPrice, onOffer, "Precio de oferta", m.testTag("oferta-precio"), error = error, accent = if ((offerPrice ?: 0) > 0 && error == null) ex.cta else null)
            }
            val dateField: @Composable (Modifier) -> Unit = { m ->
                com.vitrinapos.ui.components.DatePickerField(until, onUntil, "Oferta hasta (opcional)", m, future = true, error = dateError, tag = "oferta-hasta", title = "¿Hasta cuándo la oferta?")
            }
            if (narrow) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { offerField(Modifier.fillMaxWidth()); dateField(Modifier.fillMaxWidth()) }
            else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { offerField(Modifier.weight(1f)); dateField(Modifier.weight(1f)) }
        }
        // Atajos para la fecha: una semana, quince días o hasta fin de mes.
        if ((offerPrice ?: 0) > 0) {
            val today = com.vitrinapos.data.Time.local(com.vitrinapos.data.Time.now()).date
            val endOfMonth = kotlinx.datetime.LocalDate(today.year, today.monthNumber, 1).plus(1, kotlinx.datetime.DateTimeUnit.MONTH).minus(1, kotlinx.datetime.DateTimeUnit.DAY)
            Row(Modifier.padding(top = 6.dp).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Sin fecha" to null, "1 semana" to today.plus(6, kotlinx.datetime.DateTimeUnit.DAY), "15 días" to today.plus(14, kotlinx.datetime.DateTimeUnit.DAY),
                    "Fin de mes" to endOfMonth).forEach { (label, d) ->
                    val text = d?.let { com.vitrinapos.data.Offers.input(it) } ?: ""
                    com.vitrinapos.ui.components.FlatFilterChip(selected = until == text, onClick = { onUntil(text) }, label = { Text(label) }, shape = RoundedCornerShape(10.dp))
                }
            }
        }
        val summary = price?.let { p -> com.vitrinapos.data.Offers.summary(p, com.vitrinapos.data.OfferInfo(offerPrice ?: 0,
            com.vitrinapos.data.Offers.parseInput(until)?.toString() ?: ""), sym) }
        if (summary != null && error == null && dateError == null) {
            Spacer(Modifier.height(8.dp))
            Text(summary, color = ex.ok, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ex.okSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag("oferta-resumen"))
        }
    }
    if (framed) AppCard(content = body) else Column(content = body)
}

/** "Precio y costo al vender" en la ficha de un servicio (liberaciones, desbloqueos…). */
@Composable
fun AskPriceSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    ToggleRow("Precio y costo al vender", "Cada vez que lo vendas, Vitrina te pregunta cuánto cobras y cuánto te costó", on, onChange, tag = "precio-al-vender-switch")
}


// ================= Piezas de la ficha del producto =================

/** "¿Cómo lo vendes?": las cuatro formas, con su ícono y un ejemplo corto. */
private enum class SaleMode(val title: String, val hint: String, val tag: String) {
    UNIT("Por unidad", "Una botella, un paquete", "unidad"),
    WEIGHT("Por peso", "Libra, kilo u onza · báscula", "peso"),
    PACK("Por funda o caja", "Suelto y en paquete", "funda"),
    MEASURE("Por medida", "Metro, galón, yarda", "medida");

    val icon: androidx.compose.ui.graphics.vector.ImageVector
        get() = when (this) {
            UNIT -> Icons.Rounded.Inventory2
            WEIGHT -> Icons.Rounded.Scale
            PACK -> Icons.Rounded.ShoppingBag
            MEASURE -> Icons.Rounded.Straighten
        }
}

/**
 * Un paso de la ficha: una raya suave arriba (menos en el primero de cada columna), el número en un círculo naranja, el
 * nombre en negrita y, si hay, una nota corta a la derecha ("Por unidad · …", "Opcional"); debajo, lo del paso. Sin tarjeta.
 */
@Composable
private fun FormStep(
    n: Int, title: String, modifier: Modifier = Modifier, hint: String? = null, first: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val ex = AppTheme.extra
    Column(modifier.fillMaxWidth()) {
        if (!first) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
            Spacer(Modifier.height(16.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().testTag("paso-$n"), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(ex.cta), contentAlignment = Alignment.Center) {
                    Text("$n", color = ex.onCta, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
                Spacer(Modifier.width(10.dp))
                Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, maxLines = 1)
                if (hint != null) Text(
                    hint, fontSize = 12.sp, lineHeight = 15.sp, color = ex.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
            }
            content()
        }
    }
}

/** Las cuatro tarjetas de "¿Cómo lo vendes?" en 2 × 2; la elegida, en verde. */
@Composable
private fun SaleModeCards(selected: SaleMode?, modes: List<SaleMode> = SaleMode.entries, onPick: (SaleMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        modes.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { m ->
                    val on = m == selected
                    val shape = RoundedCornerShape(14.dp)
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(shape)
                            .background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface)
                            .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else com.vitrinapos.ui.components.formLine(), shape)
                            .selectable(selected = on, role = androidx.compose.ui.semantics.Role.RadioButton) { onPick(m) }
                            .testTag("vende-${m.tag}")
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(m.icon, null, tint = if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.muted, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.height(4.dp))
                        Text(m.title, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Text(m.hint, fontSize = 12.5.sp, lineHeight = 16.sp, color = AppTheme.extra.muted)
                    }
                }
            }
        }
    }
}

/** Lo que sale al elegir algo (Por peso, las existencias…): con una raya verde a la izquierda y, si hay, su nota. */
@Composable
private fun RevealBlock(caption: String?, tag: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val green = MaterialTheme.colorScheme.primary
    Column(
        Modifier.fillMaxWidth().drawBehind {
            drawRoundRect(green, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        }.padding(start = 14.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (caption != null) Text(caption, color = green, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
        content()
    }
}

/** Una fila plegada ("Descripción ›", "Precio de oferta · Agregar ›") que al tocarla se abre con lo suyo debajo. */
@Composable
private fun FoldRow(
    title: String, open: Boolean, onToggle: () -> Unit, tag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null, trailing: String? = null, modifier: Modifier = Modifier,
    /** Junto al título, en gris ("· opcional"). */
    note: String? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val ex = AppTheme.extra
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, com.vitrinapos.ui.components.formLine()), modifier = modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onToggle).testTag(tag).padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)) }
                if (note == null) Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                else Text(androidx.compose.ui.text.buildAnnotatedString {
                    append(title)
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = ex.muted, fontWeight = FontWeight.Normal, fontSize = 13.5.sp)); append(" $note"); pop()
                }, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(trailing, color = ex.muted, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 200.dp))
                }
                Icon(if (open) Icons.Rounded.ExpandLess else Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = ex.muted)
            }
            if (open) Column(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
            )
        }
    }
}

/** La unidad exacta bajo las tarjetas ("Lo cuentas por: Unidad ▾"); al tocarla, la ventana de "¿Cómo lo vendes?". */
@Composable
private fun UnitPickRow(label: String, unit: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, com.vitrinapos.ui.components.formLine(), RoundedCornerShape(12.dp))
            .clickable { open = true }.testTag("unidad-exacta").padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = AppTheme.extra.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(com.vitrinapos.data.Units.label(unit), fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
        Icon(Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    }
    if (open) com.vitrinapos.ui.components.UnitPickerDialog(unit, onPick = { onPick(it); open = false }, onDismiss = { open = false })
}
