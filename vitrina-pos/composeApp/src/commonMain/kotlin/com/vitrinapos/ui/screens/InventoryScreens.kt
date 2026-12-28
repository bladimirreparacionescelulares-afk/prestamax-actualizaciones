package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BakeryDining
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.SetMeal
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Warehouse
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.RemoveShoppingCart
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.CountLine
import com.vitrinapos.data.LineInput
import com.vitrinapos.data.pointsPaidLeftOfSale
import com.vitrinapos.data.voucherPaidLeftOfSale
import com.vitrinapos.data.changeVoucherOfReturn
import com.vitrinapos.data.LossReason
import com.vitrinapos.data.Money
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import androidx.compose.ui.text.style.TextAlign
import com.vitrinapos.data.UnitStatus
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.ncfProblem
import com.vitrinapos.db.Product
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.PickerDialog
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.QtyStepper
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.StockPill
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong
import com.vitrinapos.ui.components.TouchLazyRow
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

// ================= Inventario (centro) =================

@Composable
fun InventoryScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val allProducts by app.repo.products.collectAsState()
    val scaleSent by app.repo.scaleSent.collectAsState()
    // Áreas del negocio: las existencias son las mismas (es el mismo local); solo se filtra la vista y el valor por área.
    val areas by app.repo.areas.collectAsState()
    val st = app.settings
    val area = app.reportArea(st)
    val products = remember(allProducts, area, areas, st) { app.repo.inArea(allProducts, area, st) }
    val purchases by app.repo.purchases.collectAsState()
    val pendingOrders by app.repo.purchaseOrders.collectAsState()
    var loss by remember { mutableStateOf(false) }
    val monthLosses by produceState(0L, products) {
        val ids = products.map { it.id }.toSet()
        value = app.repo.lossesBetween(Time.startOfMonth(), Long.MAX_VALUE).filter { area == null || it.productId in ids }.sumOf { (-it.qty * it.unitCost).roundToLong() }
    }
    val counts by produceState(emptyList<com.vitrinapos.db.StockCount>(), products) { value = app.repo.counts() }
    val tracked = products.filter { it.trackStock == 1L }
    val low = tracked.filter { it.stock >= 0 && it.stock <= it.minStock }.sortedBy { it.stock }
    val canStock = app.can(Permission.ADJUST_STOCK)
    val canBuy = app.can(Permission.PURCHASES)
    // Recetas y producción (77): con productos por tandas sale "Producción".
    val hasBatch = rememberHasBatchRecipes()

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Inventario", subtitle = "${tracked.size} productos con existencias", onBack = { app.back() })
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = 900.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AreaSelector()
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("Valor a costo", Money.format(tracked.sumOf { (it.stock.coerceAtLeast(0.0) * it.cost).roundToLong() }, sym), Modifier.weight(1f), accent = true)
                StatCard("Valor a precio", Money.format(tracked.sumOf { (it.stock.coerceAtLeast(0.0) * it.price).roundToLong() }, sym), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("Unidades", tracked.sumOf { it.stock.coerceAtLeast(0.0) }.fmtQty(), Modifier.weight(1f))
                StatCard("Mermas del mes", Money.format(monthLosses, sym), Modifier.weight(1f))
            }
            InvActions(buildList {
                if (canBuy) add(Triple(Icons.Rounded.MoveToInbox, "Nueva compra", "Con su NCF; actualiza el costo") to { app.open(Screen.StockEntry()) })
                if (canStock || app.can(Permission.CATALOG_EDIT)) add(Triple(Icons.Rounded.TableChart, "Editar en hoja", "Precios y existencias como en Excel") to { app.open(Screen.ProductSheet) })
                if (canBuy) add(Triple(Icons.Rounded.ReceiptLong, "Compras", "${purchases.count { it.status == SaleStatus.OK }} registradas" +
                    pendingOrders.size.let { if (it > 0) " · $it por recibir" else "" }) to { app.open(Screen.Purchases) })
                if (canStock) add(Triple(Icons.Rounded.Warehouse, "Almacenes", "Qué hay en cada lugar y mover mercancía") to { app.open(Screen.Warehouses()) })
                if (canStock) add(Triple(Icons.Rounded.Checklist, "Conteo físico", if (app.repo.countDraft().isNotEmpty()) "Hay un conteo en curso" else "Cuenta con el escáner") to { app.open(Screen.StockCount) })
                if (canStock) add(Triple(Icons.Rounded.RemoveShoppingCart, "Merma", "Dañado, vencido, pérdida…") to { loss = true })
                if (canStock && hasBatch && app.allows(Screen.Production())) add(Triple(Icons.Rounded.BakeryDining, "Producción", "Producir por tandas: pan, bizcochos…") to { app.open(Screen.Production()) })
                if (app.sees(com.vitrinapos.data.Feature.IMEI, app.settings)) add(Triple(Icons.Rounded.PhoneAndroid, "Buscar IMEI", "En existencia o vendido") to { app.open(Screen.ImeiSearch) })
                if (canStock) add(Triple(Icons.Rounded.History, "Movimientos", "Todo lo que entra y sale") to { app.open(Screen.StockMoves) })
                // Pedido sugerido (todos los negocios): lo que hace falta pedir, por proveedor, listo para mandar.
                // Carnicería: recibir la carne cualquier día (por kilos) y despiezar las piezas, en los negocios que pesan.
                if (app.meatShown()) {
                    val pieces = com.vitrinapos.data.Butcher.pending(allProducts).size
                    if (canBuy) add(Triple(Icons.Rounded.SetMeal, "Recibir carne", "La entrada de carne del día, en kilos") to { app.open(Screen.MeatIntake) })
                    if ((canStock || canBuy) && (pieces > 0 || allProducts.any { it.active == 1L && it.carcass == 1L }))
                        add(Triple(Icons.Rounded.ContentCut, "Despiezar", if (pieces > 0) com.vitrinapos.data.Butcher.pendingText(pieces) else "Cortes, costo y merma") to { app.open(Screen.MeatPieces) })
                }
                if (canBuy && app.allows(Screen.Reorder)) add(Triple(Icons.Rounded.PlaylistAdd, "Pedido sugerido", "Por proveedor, listo para mandar") to { app.open(Screen.Reorder) })
                // Báscula (1.90): en los negocios que pesan (colmado, súper, ferretería) o que ya la usan, y si el panel la activó como
                // módulo extra. Abre lo mismo que Configuración → Etiquetas de báscula: los productos por peso y "Enviar a la báscula"
                // (sin el módulo en el plan, el envío sale con su candado adentro).
                // Quien solo imprime etiquetas (sin permiso de catálogo) va directo a enviar, si ya hay productos por peso.
                val weighed = allProducts.any { it.active == 1L && com.vitrinapos.data.Scale.isWeight(it.unit) }
                val scaleTarget = when {
                    !app.scaleShown() -> null
                    app.allows(Screen.ScaleLabels) -> Screen.ScaleLabels
                    weighed && app.allows(Screen.ScaleSend) -> Screen.ScaleSend
                    else -> null
                }
                if (scaleTarget != null) {
                    val sentList = scaleSent.associateBy { it.productId }
                    val changed = com.vitrinapos.data.ScaleSend.priceChanged(allProducts, sentList).size
                    add(Triple(Icons.Rounded.Scale, "Báscula", if (changed > 0) "$changed ${if (changed == 1) "precio cambió" else "precios cambiaron"}: enviar a la báscula" else "Productos por peso y enviar a la báscula") to { app.open(scaleTarget) })
                }
                if (canStock) {
                    val pending = app.repo.transfers.value.count { it.status == com.vitrinapos.data.TransferStatus.IN_TRANSIT && it.toBranch == app.repo.branchId }
                    add(Triple(Icons.Rounded.LocalShipping, "Transferencias", if (pending > 0) "$pending por recibir aquí" else "Pasar mercancía a otra sucursal") to { app.open(Screen.Transfers) })
                }
            })
            val negative = tracked.filter { it.stock < 0 }
            if (negative.isNotEmpty()) {
                SectionTitle("Revisar · ${negative.size} en negativo")
                AppCard(color = AppTheme.extra.dangerSoft, padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    Text("Se vendió más de lo que el sistema tenía (por ejemplo, ventas hechas sin conexión). Corrígelo con una compra, un conteo o un ajuste.",
                        fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
                    negative.forEach { p ->
                        Divider()
                        Row(Modifier.fillMaxWidth().clickable { app.open(Screen.Kardex(p.id)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(p.fullName, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(p.stock.fmtQty(), color = AppTheme.extra.danger, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            if (low.isNotEmpty()) {
                SectionTitle("Stock bajo · ${low.size}")
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    low.take(12).forEachIndexed { i, p ->
                        if (i > 0) Divider()
                        Row(
                            Modifier.fillMaxWidth().clickable { app.open(Screen.ProductForm(p.id)) }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(p.fullName, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${p.stock.fmtQty()} / mín. ${p.minStock.fmtQty()}", color = if (p.stock <= 0) AppTheme.extra.danger else AppTheme.extra.warn, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
            if (counts.isNotEmpty() && canStock) {
                SectionTitle("Conteos anteriores")
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    counts.take(5).forEachIndexed { i, c ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().clickable { app.open(Screen.StockCountDetail(c.id)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Conteo #${c.number} · ${c.products} productos", fontWeight = FontWeight.SemiBold)
                                Text(Time.dateTime(c.createdAt) + (if (c.userName.isNotBlank()) " · ${c.userName}" else ""), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            DiffText(c.diffValue, sym)
                        }
                    }
                }
            }
        }
    }
    if (loss) StockLossDialog(null, null) { loss = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InvActions(items: List<Pair<Triple<ImageVector, String, String>, () -> Unit>>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
        items.forEach { (t, onClick) ->
            AppCard(Modifier.weight(1f), onClick = onClick, padding = PaddingValues(14.dp)) {
                Icon(t.first, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(6.dp))
                Text(t.second, fontWeight = FontWeight.Bold)
                Text(t.third, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
            }
        }
    }
}

@Composable
private fun DiffText(value: Long, sym: String) {
    Text(
        (if (value > 0) "+" else if (value < 0) "−" else "") + Money.format(abs(value), sym), fontWeight = FontWeight.Bold,
        color = when { value > 0 -> AppTheme.extra.ok; value < 0 -> AppTheme.extra.danger; else -> AppTheme.extra.muted },
    )
}

// ================= Compras =================

/** Una línea de la compra. [pack]: en qué se compra (la funda de 300); null = por unidad. Cantidad y costo van en esa presentación. */
/** Un lote de lo que entra (farmacia): el primero lleva lo que no tengan los demás. */
private data class LotDraft(val lot: String = "", val month: String = "", val qty: Double? = null)

private data class PurchaseDraftLine(val product: Product, val qty: Double?, val cost: Long?, val serials: List<String> = emptyList(), val pack: com.vitrinapos.data.Pack? = null,
    val lots: List<LotDraft> = listOf(LotDraft())) {
    val units: Double get() = (qty ?: 0.0) * (pack?.qty ?: 1.0)
    val unitCost: Long get() = Math.round((cost ?: 0) / (pack?.qty ?: 1.0))
}

/** Los lotes de una línea de compra: el primero lleva lo que no tengan los demás. */
private fun lotsOf(l: PurchaseDraftLine, units: Double): List<com.vitrinapos.data.LotIn> {
    val filled = l.lots.filter { it.lot.isNotBlank() }
    if (filled.isEmpty()) return emptyList()
    val others = l.lots.drop(1).filter { it.lot.isNotBlank() }.sumOf { (it.qty ?: 0.0) * (l.pack?.qty ?: 1.0) }
    return l.lots.mapIndexedNotNull { i, d ->
        val exp = com.vitrinapos.data.Lots.parseMonth(d.month) ?: return@mapIndexedNotNull null
        if (d.lot.isBlank()) return@mapIndexedNotNull null
        val q = if (i == 0) units - others else (d.qty ?: 0.0) * (l.pack?.qty ?: 1.0)
        if (q <= 0) null else com.vitrinapos.data.LotIn(d.lot.trim().uppercase(), exp, q)
    }
}

@Composable
private fun PurchaseLots(lots: List<LotDraft>, onChange: (List<LotDraft>) -> Unit) {
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lots.forEachIndexed { i, d ->
            val exp = com.vitrinapos.data.Lots.parseMonth(d.month)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(d.lot, { v -> onChange(lots.toMutableList().also { it[i] = d.copy(lot = v.uppercase().take(30)) }) }, if (i == 0) "Lote" else "Otro lote", Modifier.weight(1f))
                com.vitrinapos.ui.components.DatePickerField(d.month, { v -> onChange(lots.toMutableList().also { it[i] = d.copy(month = v) }) }, "Vence (mes/año)", Modifier.weight(1f),
                    future = true, format = com.vitrinapos.data.DatePick.Format.MONTH, placeholder = "03/2028", error = if (d.month.isNotBlank() && exp == null) "Ej. 03/2028" else null, tag = "lote-vence-$i")
                if (i > 0) QtyInput(d.qty, { v -> onChange(lots.toMutableList().also { it[i] = d.copy(qty = v) }) }, "Und", Modifier.width(90.dp))
            }
            if (exp != null) {
                val days = com.vitrinapos.data.Lots.daysLeft(exp)
                if (days < 0) Text("⚠ Ese lote ya está vencido.", fontSize = 12.5.sp, color = AppTheme.extra.danger)
                else if (days < com.vitrinapos.data.Lots.SHORT_DAYS) Text("⚠ Vence en menos de 3 meses. ¿Seguro que la recibes?", fontSize = 12.5.sp, color = AppTheme.extra.danger)
            }
        }
        if (lots.firstOrNull()?.lot?.isNotBlank() == true) Text("＋ Otro lote de este producto", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { onChange(lots + LotDraft()) }.padding(vertical = 4.dp))
    }
}

private fun parseDate(t: String): Long? {
    val m = Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").matchEntire(t.trim()) ?: return null
    val (d, mo, y) = m.destructured
    return runCatching { Time.startOfDay(kotlinx.datetime.LocalDate(y.toInt(), mo.toInt(), d.toInt())) }.getOrNull()
}

private fun dateText(ms: Long): String {
    val d = Time.local(ms).date
    return "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}/${d.year}"
}

@Composable
fun PurchaseFormScreen(supplierId: Long?, prefill: Screen.StockEntry? = null) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val suppliers by app.repo.suppliers.collectAsState()
    val products by app.repo.products.collectAsState()
    // Desde una factura recibida (2.4b): el proveedor se busca por su RNC.
    val prefillRnc = prefill?.rnc?.filter(Char::isDigit).orEmpty()
    var supplier by remember {
        mutableStateOf(suppliers.firstOrNull { it.id == supplierId } ?: prefillRnc.takeIf { it.isNotEmpty() }?.let { r -> suppliers.firstOrNull { it.docId.filter(Char::isDigit) == r } })
    }
    var rnc by remember { mutableStateOf(supplier?.docId ?: prefillRnc) }
    var ncf by remember { mutableStateOf(prefill?.ncf.orEmpty()) }
    var date by remember { mutableStateOf(dateText(prefill?.date ?: Time.now())) }
    var payment by remember { mutableStateOf("Contado") }
    var creditDays by remember { mutableStateOf(30) }
    val places = app.repo.branches.collectAsState().value.filter { it.active == 1L }
    var target by remember { mutableStateOf(app.repo.branchId) }
    var tax by remember { mutableStateOf<Long?>(prefill?.tax ?: 0) }
    var note by remember { mutableStateOf(prefill?.note?.ifBlank { null } ?: prefill?.orderNote.orEmpty()) }
    // Pedido por recibir (63): la compra sale de él; al registrarla, el pedido se quita.
    val orderId = prefill?.orderId
    var tried by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val lines = remember {
        // Desde el pedido sugerido: ya vienen los productos con lo que se pidió.
        mutableStateListOf<PurchaseDraftLine>().also { l ->
            prefill?.items?.forEach { (id, q) -> products.firstOrNull { it.id == id }?.let { p -> l += PurchaseDraftLine(p, q, p.cost) } }
            // Un pedido por recibir: con su presentación ("2 fundas") y el último costo.
            prefill?.orderLines?.forEach { o ->
                val p = products.firstOrNull { it.id == o.productId } ?: return@forEach
                val pack = if (!o.hasPack || p.serialized == 1L) null
                    else com.vitrinapos.data.Packs.presentations(p).firstOrNull { it.qty == o.packQty } ?: com.vitrinapos.data.Pack(o.packName, o.packQty, 0)
                l += PurchaseDraftLine(p, o.qty, o.cost.takeIf { it > 0 } ?: Math.round(p.cost * (pack?.qty ?: 1.0)), pack = pack)
            }
        }
    }
    var picking by remember { mutableStateOf(false) }
    var imeiFor by remember { mutableStateOf<Int?>(null) }
    fun add(p: Product) {
        val i = lines.indexOfFirst { it.product.id == p.id }
        if (i >= 0) { if (p.serialized != 1L) lines[i] = lines[i].copy(qty = (lines[i].qty ?: 0.0) + 1) }
        else lines += PurchaseDraftLine(p, if (p.serialized == 1L) 0.0 else 1.0, p.cost)
        if (p.serialized == 1L) imeiFor = lines.indexOfFirst { it.product.id == p.id }
    }
    fun addPack(p: Product, k: com.vitrinapos.data.Pack) {
        val i = lines.indexOfFirst { it.product.id == p.id && it.pack == k }
        if (i >= 0) lines[i] = lines[i].copy(qty = (lines[i].qty ?: 0.0) + 1)
        else lines += PurchaseDraftLine(p, 1.0, Math.round(p.cost * k.qty), pack = k)
    }
    val scanner = rememberBarcodeScanner { code ->
        // El código de la funda: entra la funda completa.
        app.repo.packForCode(code, products)?.let { (p, k) -> addPack(p, k) }
            ?: app.repo.productForCode(code, products)?.let { add(it) } ?: app.toast("No hay producto con el código $code")
    }
    val pickable = products.filter { it.isService == 0L }.let { list -> supplier?.let { sp -> list.sortedByDescending { it.supplierId == sp.id } } ?: list }
    val subtotal = lines.sumOf { ((it.qty ?: 0.0) * (it.cost ?: 0)).roundToLong() }
    val ncfError = ncfProblem(ncf)
    val docDate = parseDate(date)
    val missingImei = lines.firstOrNull { it.product.serialized == 1L && it.serials.isEmpty() }
    // Un pedido por recibir ya está guardado: salir no pierde nada.
    com.vitrinapos.ui.components.TrackUnsaved(orderId == null && (lines.isNotEmpty() || ncf.isNotBlank() || note.isNotBlank()))
    fun orderLines() = lines.mapNotNull { l ->
        val q = l.qty ?: 0.0
        if (q <= 0) null else com.vitrinapos.data.OrderLine(l.product.id, q, l.cost ?: 0, l.pack?.name.orEmpty(), l.pack?.qty ?: 0.0)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Nueva compra", subtitle = "Suma existencias y recalcula el costo promedio", onBack = { app.back() })
        TouchLazyColumn(
            Modifier.weight(1f).widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (orderId != null) item {
                AppCard(color = AppTheme.extra.okSoft, padding = PaddingValues(12.dp)) {
                    Text("Pedido por recibir" + (prefill.orderAt?.let { " · del ${Time.date(it)}" } ?: ""), fontWeight = FontWeight.Bold, color = AppTheme.extra.ok)
                    Text("Todavía no entra al inventario. Cuando llegue la mercancía, revisa las cantidades y el costo, escribe el NCF y toca Registrar compra.",
                        fontSize = 13.sp)
                }
            }
            item {
                DropdownField("Proveedor", supplier, suppliers, { it.name }, { supplier = it; if (it != null && it.docId.isNotBlank()) rnc = it.docId }, noneLabel = "Sin proveedor")
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(rnc, { rnc = it.filter { c -> c.isDigit() || c == '-' }.take(13) }, "RNC o cédula", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                    TextInput(ncf, { ncf = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(13) }, "NCF de la factura", Modifier.weight(1f),
                        error = if (ncf.isNotBlank()) ncfError else null, placeholder = "B0100000123")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.vitrinapos.ui.components.DatePickerField(date, { date = it }, "Fecha de la factura", Modifier.weight(1f), error = if (docDate == null) "Usa día/mes/año" else null)
                    DropdownField("Pago", payment, listOf("Contado", "Crédito", "Transferencia", "Tarjeta"), { it }, { payment = it ?: "Contado" }, Modifier.weight(1f), noneLabel = null)
                }
            }
            // Almacenes: la mercancía entra al lugar que se elija.
            if (places.size > 1) item {
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Entra a", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    places.forEach { b ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = target == b.id, onClick = { target = b.id },
                            label = { Text(b.name + if (b.warehouse == 1L) " (almacén)" else "") }, shape = RoundedCornerShape(10.dp))
                    }
                }
            }
            // A crédito: queda en Cuentas por pagar con su vencimiento.
            if (payment == PaymentMethods.CREDIT) item {
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Vence en", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    listOf(15, 30, 45, 60, 90).forEach { d ->
                        com.vitrinapos.ui.components.FlatFilterChip(selected = creditDays == d, onClick = { creditDays = d }, label = { Text("$d días") }, shape = RoundedCornerShape(10.dp))
                    }
                }
            }
            itemsIndexed(lines, key = { _, l -> "${l.product.id}:${l.pack?.qty ?: 1.0}" }) { i, l ->
                AppCard(padding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProductImage(l.product.imagePath, l.product.name, Modifier.size(48.dp), textSize = 14)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.product.fullName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Stock ${l.product.stock.fmtQty()} · costo actual ${Money.format(l.product.cost, s.currencySymbol)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        IconButton(onClick = { lines.removeAt(i) }) { Icon(Icons.Rounded.Delete, "Quitar", tint = AppTheme.extra.muted) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (l.product.serialized == 1L) {
                            OutlinedButton(onClick = { imeiFor = i }, modifier = Modifier.weight(1f).height(56.dp), shape = RoundedCornerShape(14.dp)) {
                                Text(if (l.serials.isEmpty()) "Agregar IMEI" else "${l.serials.size} IMEI")
                            }
                        } else QtyInput(l.qty, { lines[i] = l.copy(qty = it) }, if (l.pack != null) "Cuántas ${if (l.pack.name.isBlank()) "presentaciones" else com.vitrinapos.data.Packs.nameOf(l.pack, 2.0)}" else "Cantidad", Modifier.weight(1f))
                        MoneyInput(l.cost, { lines[i] = l.copy(cost = it) }, if (l.pack != null) "Costo por ${l.pack.name.lowercase()} sin ${s.taxName}" else "Costo unitario sin ${s.taxName}", Modifier.weight(1f))
                    }
                    // Farmacia: lote y vencimiento de lo que entra (uno o varios lotes).
                    if (app.pharmaOn(s) && l.product.serialized != 1L && l.product.trackStock == 1L) PurchaseLots(l.lots) { lines[i] = l.copy(lots = it) }
                    // Se compra por unidad o en una de sus presentaciones (al comprar fundas entran 300 cada una).
                    val pres = if (l.product.serialized == 1L) emptyList() else com.vitrinapos.data.Packs.presentations(l.product)
                    if (pres.isNotEmpty()) {
                        Row(Modifier.padding(top = 8.dp).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Se compra por", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                            (listOf<com.vitrinapos.data.Pack?>(null) + pres).forEach { k ->
                                com.vitrinapos.ui.components.FlatFilterChip(selected = l.pack == k, onClick = {
                                    // Al cambiar, el costo se pasa a la nueva presentación.
                                    val unit = l.unitCost
                                    lines[i] = l.copy(pack = k, cost = Math.round(unit * (k?.qty ?: 1.0)))
                                }, label = { Text(k?.let { "${it.name} (${it.qty.fmtQty()})" } ?: "Unidad") }, shape = RoundedCornerShape(10.dp))
                            }
                        }
                        if (l.pack != null && (l.qty ?: 0.0) > 0) Text("Entran ${com.vitrinapos.data.Units.count(l.units, l.product.unit)} · ${Money.format(l.unitCost, s.currencySymbol)} c/u",
                            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
                    }
                    val q = l.units; val c = l.unitCost
                    if (q > 0 && c != l.product.cost && l.product.stock > 0) {
                        // Sin costo escrito (0) no se promedia: queda el de la compra (como al registrarla).
                        val avg = com.vitrinapos.data.Costs.average(l.product.stock, l.product.cost, q, c)
                        Text((if (l.product.cost <= 0) "Costo nuevo: " else "Costo promedio nuevo: ") + Money.format(avg, s.currencySymbol), fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (app.pharmaOn(s) && lines.isNotEmpty()) item {
                Text("Los productos que no son medicamentos (crema, pañales…) no necesitan lote: déjalo vacío.", fontSize = 12.5.sp, color = Color(0xFF1E63C6),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E63C6).copy(alpha = 0.10f)).padding(10.dp))
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("Agregar producto")
                    }
                    if (scanner != null) OutlinedButton(onClick = scanner, modifier = Modifier.height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Rounded.QrCodeScanner, "Escanear")
                    }
                }
            }
            item {
                AppCard {
                    KeyValue("Subtotal", Money.format(subtotal, s.currencySymbol))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MoneyInput(tax, { tax = it }, "${s.taxName} de la factura", Modifier.weight(1f))
                        // Cada producto con su tasa (18 %, 16 % o exento).
                        val rates = lines.map { com.vitrinapos.data.Itbis.lineRate(it.product.taxable == 1L, it.product.taxRate, s.taxRate) }.filter { it > 0 }.toSet()
                        TextButton(onClick = {
                            tax = lines.sumOf { ((it.qty ?: 0.0) * (it.cost ?: 0) * com.vitrinapos.data.Itbis.lineRate(it.product.taxable == 1L, it.product.taxRate, s.taxRate) / 100.0).roundToLong() }
                        }) { Text("Calcular " + (rates.singleOrNull() ?: s.taxRate).let { if (rates.size > 1) "${s.taxName}" else "${it.fmtQty()} %" }) }
                    }
                    Divider()
                    KeyValue("Total de la factura", Money.format(subtotal + (tax ?: 0), s.currencySymbol), strong = true)
                }
            }
            item { TextInput(note, { note = it }, "Nota (opcional)") }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally)) {
                if (tried && missingImei != null) Text("${missingImei.product.fullName}: agrega los IMEI de lo que entra.", color = AppTheme.extra.danger, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                // Pedido por recibir: guardar lo cambiado para después (todavía no llegó).
                if (orderId != null) OutlinedButton(
                    onClick = {
                        if (saving) return@OutlinedButton
                        saving = true
                        scope.launch {
                            runCatching { app.repo.savePurchaseOrder(orderId, supplier?.id, supplier?.name ?: "", orderLines(), note) }
                                .onSuccess { app.toast("Pedido guardado"); app.back() }
                                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                            saving = false
                        }
                    },
                    enabled = orderLines().isNotEmpty() && !saving,
                    modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(16.dp),
                ) { Text("Guardar pedido", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 16.sp) }
                Button(
                    onClick = {
                        tried = true
                        if (missingImei != null || docDate == null || (ncf.isNotBlank() && ncfError != null) || saving) return@Button
                        lines.firstOrNull { l -> l.lots.any { it.lot.isNotBlank() && com.vitrinapos.data.Lots.parseMonth(it.month) == null } }?.let {
                            app.toast("${it.product.fullName}: escribe el vencimiento como mes/año (03/2028)"); return@Button
                        }
                        saving = true
                        scope.launch {
                            runCatching {
                                app.repo.savePurchase(
                                    supplier, supplier?.name ?: "", rnc, ncf, docDate,
                                    lines.mapNotNull { l ->
                                        val q = if (l.product.serialized == 1L) l.serials.size.toDouble() else l.units
                                        if (q <= 0) null else PurchaseLine(l.product.id, q, if (l.pack != null) l.unitCost else l.cost ?: 0, l.serials, lotsOf(l, q))
                                    },
                                    tax ?: 0, payment, note,
                                    dueAt = if (payment == PaymentMethods.CREDIT) Time.addDays(Time.startOfDay(docDate), creditDays) + 86_399_000L else null,
                                    branchId = target.takeIf { it != app.repo.branchId },
                                    orderId = orderId,
                                )
                            }.onSuccess { id -> app.toast("Compra registrada"); app.replace(Screen.PurchaseDetail(id)) }
                                .onFailure { app.toast(it.message ?: "No se pudo guardar"); saving = false }
                        }
                    },
                    enabled = lines.any { (it.qty ?: 0.0) > 0 || it.serials.isNotEmpty() } && !saving,
                    modifier = Modifier.weight(if (orderId != null) 1.7f else 1f).height(54.dp), shape = RoundedCornerShape(16.dp),
                ) { Text("Registrar compra · ${Money.format(subtotal + (tax ?: 0), s.currencySymbol)}", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 16.sp) }
                }
            }
        }
    }
    if (picking) ProductPickerDialog(pickable, onPick = { add(it); picking = false }, onDismiss = { picking = false })
    imeiFor?.let { i ->
        val l = lines.getOrNull(i)
        if (l == null) imeiFor = null
        else ImeiEntryDialog("IMEI que entran · ${l.product.fullName}", l.serials, onDismiss = { imeiFor = null }) { list ->
            lines[i] = l.copy(serials = list, qty = list.size.toDouble()); imeiFor = null
        }
    }
}

/** Escribir o escanear varios IMEI (uno por línea). */
@Composable
fun ImeiEntryDialog(title: String, initial: List<String>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var text by remember { mutableStateOf(initial.joinToString("\n")) }
    val scanner = rememberBarcodeScanner { code -> text = (text.trimEnd() + "\n" + code.trim()).trim() }
    val list = text.lines().map { it.trim().uppercase() }.filter { it.isNotEmpty() }
    val dup = list.groupBy { it }.filter { it.value.size > 1 }.keys
    val short = list.filter { it.length < 6 }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Uno por línea. Con el lector de códigos, escanea uno tras otro.", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextInput(text, { text = it }, "IMEI o número de serie", singleLine = false, minLines = 5,
                    error = when { dup.isNotEmpty() -> "Repetido: ${dup.first()}"; short.isNotEmpty() -> "Muy corto: ${short.first()}"; else -> null })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${list.size} unidades", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    if (scanner != null) TextButton(onClick = scanner) { Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(4.dp)); Text("Escanear") }
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(enabled = dup.isEmpty() && short.isEmpty(), onClick = { onSave(list) }) { Text("Listo") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun PurchasesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val purchases by app.repo.purchases.collectAsState()
    val orders by app.repo.purchaseOrders.collectAsState()
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var removing by remember { mutableStateOf<com.vitrinapos.db.PurchaseOrder?>(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Compras", subtitle = "${purchases.size} registradas" + (if (orders.isNotEmpty()) " · ${orders.size} por recibir" else ""), onBack = { app.back() }) {
            SquareIconButton(Icons.Rounded.Add, "Nueva compra", primary = true) { app.open(Screen.StockEntry()) }
        }
        // Recibir mercancía con el escáner sin pedido (74): cada producto que llegó se escanea y entra como compra.
        OutlinedButton(onClick = { app.open(Screen.ReceiveGoods()) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 4.dp).height(46.dp),
            shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(6.dp)); Text("Recibir mercancía con el escáner", fontWeight = FontWeight.Bold, maxLines = 1)
        }
        // Carnicería: la carne que llega cualquier día se recibe por kilos (y las piezas quedan para despiezar).
        if (app.meatShown()) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { app.open(Screen.MeatIntake) }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Rounded.SetMeal, null); Spacer(Modifier.width(6.dp)); Text("Recibir carne", fontWeight = FontWeight.Bold, maxLines = 1)
            }
            val pieces = com.vitrinapos.data.Butcher.pending(app.repo.products.collectAsState().value).size
            if (pieces > 0) OutlinedButton(onClick = { app.open(Screen.MeatPieces) }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Despiezar · $pieces", fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        if (purchases.isEmpty() && orders.isEmpty()) EmptyState(Icons.Rounded.MoveToInbox, "Sin compras", "Registra la mercancía que te llega con su factura (NCF) y el costo se actualiza solo.") {
            Button(onClick = { app.open(Screen.StockEntry()) }) { Text("Nueva compra") }
        }
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Pedidos por recibir (63): lo que se pidió desde el pedido sugerido y todavía no ha llegado.
            if (orders.isNotEmpty()) item {
                Text("Pedidos por recibir", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
            }
            items(orders, key = { "pedido-${it.id}" }) { o ->
                val ls = com.vitrinapos.data.SupplierOrders.parse(o.lines)
                // Recibir mercancía (74): se abre para escanear lo que llegó (o seguir lo que se guardó, aquí o en otro equipo).
                val receiving = com.vitrinapos.data.Receiving.parse(o.receiving)
                AppCard(onClick = { app.open(Screen.ReceiveGoods(o.id)) }, padding = PaddingValues(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), color = AppTheme.extra.okSoft) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text((if (ls.isEmpty()) "Sin pedido" else "Pedido #${o.id}") + " · ${o.supplierName.ifBlank { com.vitrinapos.data.SupplierOrders.NO_SUPPLIER }}",
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOf(if (ls.isEmpty()) "" else "${ls.size} ${if (ls.size == 1) "producto" else "productos"}", if (ls.isEmpty()) "" else "≈ ${Money.format(ls.sumOf { Math.round(it.qty * it.cost) }, sym)}",
                                "del ${Time.date(o.createdAt)}", o.note, o.byUser.takeIf { receiving == null }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.5.sp, color = AppTheme.extra.muted)
                            Text(receiving?.let { com.vitrinapos.data.Receiving.progressText(it) } ?: "Toca para recibirlo cuando llegue", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                                color = if (receiving != null) AppTheme.extra.warn else AppTheme.extra.ok)
                        }
                        IconButton(onClick = { removing = o }) { Icon(Icons.Rounded.Delete, "Quitar pedido", tint = AppTheme.extra.muted) }
                    }
                }
            }
            if (orders.isNotEmpty() && purchases.isNotEmpty()) item {
                Text("Compras registradas", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
            }
            items(purchases, key = { it.id }) { p ->
                AppCard(onClick = { app.open(Screen.PurchaseDetail(p.id)) }, padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Compra #${p.number} · ${p.supplierName.ifBlank { "Sin proveedor" }}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOf(Time.date(p.docDate), p.ncf.ifBlank { "Sin NCF" }, p.paymentMethod).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Money.format(p.total, sym), fontWeight = FontWeight.Bold)
                            if (p.status != SaleStatus.OK) Pill("Anulada", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                        }
                    }
                }
            }
        }
    }
    removing?.let { o ->
        com.vitrinapos.ui.components.ConfirmDialog(
            "¿Quitar el pedido?", "El pedido a ${o.supplierName.ifBlank { "este proveedor" }} se quita. No cambia nada del inventario.", "Quitar",
            onConfirm = { removing = null; scope.launch { runCatching { app.repo.deletePurchaseOrder(o.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } },
            onDismiss = { removing = null },
        )
    }
}

/** Abrir un pedido por recibir: la compra ya llena con su proveedor y sus líneas. */
fun purchaseOrderEntry(o: com.vitrinapos.db.PurchaseOrder): Screen.StockEntry =
    Screen.StockEntry(supplierId = o.supplierId, orderId = o.id, orderLines = com.vitrinapos.data.SupplierOrders.parse(o.lines), orderNote = o.note, orderAt = o.createdAt)

@Composable
fun PurchaseDetailScreen(id: Long) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var refresh by remember { mutableIntStateOf(0) }
    val data by produceState<Pair<com.vitrinapos.db.Purchase, List<com.vitrinapos.db.PurchaseItem>>?>(null, id, refresh) {
        value = app.repo.purchaseById(id)?.let { it to app.repo.purchaseItems(id) }
    }
    var voiding by remember { mutableStateOf(false) }
    var undoing by remember { mutableStateOf(false) }
    // Entrar mercancía desde la factura (61): la factura del suplidor con la que entró.
    val received by app.repo.ecfReceived.collectAsState()
    val fromEcf = received.firstOrNull { it.purchaseId == id }
    val (p, items) = data ?: run { Column { ScreenHeader("Compra", onBack = { app.back() }) }; return }
    val sameDay = Time.startOfDay(p.createdAt) == Time.startOfDay(Time.now())
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Compra #${p.number}", subtitle = Time.dateTime(p.createdAt) + (if (p.userName.isNotBlank()) " · ${p.userName}" else ""), onBack = { app.back() })
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (p.status != SaleStatus.OK) Pill("Compra anulada: la mercancía salió del inventario", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
            if (fromEcf != null && p.status == SaleStatus.OK) AppCard(color = AppTheme.extra.okSoft, onClick = { app.open(Screen.FiscalReceivedDetail(fromEcf.id)) }) {
                Text("Entró desde la factura electrónica ${fromEcf.encf}", fontWeight = FontWeight.SemiBold, color = AppTheme.extra.ok)
                Text(if (sameDay) "Si te equivocaste, puedes deshacerla hoy." else "Toca para ver la factura del suplidor.", fontSize = 13.sp)
            }
            AppCard {
                KeyValue("Proveedor", p.supplierName.ifBlank { "Sin proveedor" })
                if (p.supplierRnc.isNotBlank()) KeyValue("RNC", p.supplierRnc)
                KeyValue("NCF", p.ncf.ifBlank { "—" })
                KeyValue("Fecha de la factura", Time.date(p.docDate))
                KeyValue("Pago", p.paymentMethod)
                if (p.note.isNotBlank() && fromEcf == null) KeyValue("Nota", p.note)
            }
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                items.forEachIndexed { i, it ->
                    if (i > 0) Divider()
                    Column(Modifier.padding(vertical = 9.dp)) {
                        Row {
                            Text(it.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text(Money.format(if (it.buyQty > 0) (it.buyQty * it.buyCost).roundToLong() else (it.qty * it.unitCost).roundToLong(), sym), fontWeight = FontWeight.Bold)
                        }
                        // Carnicería: cómo se compró (10 kg × RD$420) y lo que entró (22.05 lb).
                        val unit = app.repo.products.value.firstOrNull { p -> p.id == it.productId }?.unit?.let(com.vitrinapos.data.Scale::norm).orEmpty()
                        Text(if (it.buyQty > 0) "${kg2(it.buyQty)} ${it.buyUnit} × ${Money.format(it.buyCost, sym)}" + (if (it.buyUnit != unit && unit.isNotBlank()) " · entraron ${kg2(it.qty)} $unit" else "")
                            else "${it.qty.fmtQty()} × ${Money.format(it.unitCost, sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                        if (it.serials.isNotBlank()) Text("IMEI " + it.serials.replace(",", ", "), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            AppCard {
                KeyValue("Subtotal", Money.format(p.subtotal, sym))
                KeyValue(app.settings.taxName, Money.format(p.tax, sym))
                Divider()
                KeyValue("Total", Money.format(p.total, sym), strong = true)
            }
        }
        if (p.status == SaleStatus.OK && app.can(Permission.PURCHASES)) Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            if (fromEcf != null && sameDay) OutlinedButton(onClick = { undoing = true }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Deshacer la entrada (solo hoy)", color = MaterialTheme.colorScheme.error)
            }
            else OutlinedButton(onClick = { voiding = true }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Anular compra", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (undoing && fromEcf != null) com.vitrinapos.ui.components.ConfirmDialog(
        "Deshacer la entrada",
        "La mercancía sale del inventario, el costo vuelve al de antes y la cuenta por pagar se anula. La factura ${fromEcf.encf} vuelve a quedar sin entrar. Los productos nuevos y los precios se quedan como están.",
        "Deshacer", onConfirm = {
            undoing = false
            scope.launch { runCatching { app.repo.undoEcfGoods(fromEcf.id) }.onSuccess { refresh++; app.toast("Listo: la entrada se deshizo") }.onFailure { app.toast(it.message ?: "No se pudo deshacer") } }
        }, onDismiss = { undoing = false }, destructive = true,
    )
    if (voiding) ReasonDialog("Anular compra #${p.number}", "La mercancía sale del inventario y el costo vuelve al de antes. Solo se puede si todavía está en existencia.", "Anular",
        onDismiss = { voiding = false }) { reason ->
        voiding = false
        scope.launch {
            runCatching { app.repo.voidPurchase(id, reason) }.onSuccess { refresh++; app.toast("Compra anulada") }.onFailure { app.toast(it.message ?: "No se pudo anular") }
        }
    }
}

@Composable
private fun ReasonDialog(title: String, message: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var reason by remember { mutableStateOf("") }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(message); TextInput(reason, { reason = it }, "Motivo *") } },
        confirmButton = { TextButton(enabled = reason.isNotBlank(), onClick = { onConfirm(reason.trim()) }) { Text(confirm, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ================= Mermas =================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StockLossDialog(productId: Long?, serial: String?, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val units by app.repo.availableUnits.collectAsState()
    var product by remember { mutableStateOf(products.firstOrNull { it.id == productId }) }
    var picking by remember { mutableStateOf(product == null) }
    var qty by remember { mutableStateOf<Double?>(1.0) }
    var reason by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<String>().apply { serial?.let { add(it) } } }
    val p = product
    if (picking || p == null) {
        ProductPickerDialog(products.filter { it.trackStock == 1L && it.stock > 0 }, onPick = { product = it; picking = false }, onDismiss = { if (product == null) onDone() else picking = false }, title = "¿Qué producto?")
        return
    }
    val serialized = p.serialized == 1L
    val mine = units.filter { it.productId == p.id }
    val n = if (serialized) chosen.size.toDouble() else qty ?: 0.0
    var needAuth by remember { mutableStateOf(false) }
    if (needAuth) {
        com.vitrinapos.ui.components.AdminAuthDialog(
            "Merma grande", "${n.fmtQty()} ${p.fullName}: ${Money.format((n * p.cost).roundToLong(), app.settings.currencySymbol)} a costo.",
            com.vitrinapos.data.AuthAction.STOCK_LOSS, "${n.fmtQty()} ${p.fullName}",
            onAuthorized = { name ->
                needAuth = false
                scope.launch {
                    runCatching { app.repo.stockLoss(p.id, n, reason ?: "", note, chosen.toList(), name) }
                        .onSuccess { app.toast("Merma registrada"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            },
            onDismiss = { needAuth = false },
        )
        return
    }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Registrar merma") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = productId == null) { picking = true }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProductImage(p.imagePath, p.name, Modifier.size(40.dp), textSize = 12)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.fullName, fontWeight = FontWeight.SemiBold, maxLines = 2)
                        Text("Hay ${p.stock.fmtQty()} · costo ${Money.format(p.cost, app.settings.currencySymbol)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                }
                if (serialized) {
                    Text("¿Cuál unidad?", fontWeight = FontWeight.SemiBold)
                    if (mine.isEmpty()) Text("No hay IMEI registrados en existencia.", color = AppTheme.extra.muted)
                    mine.forEach { u ->
                        Row(Modifier.fillMaxWidth().clickable { if (u.serial in chosen) chosen.remove(u.serial) else chosen.add(u.serial) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(u.serial in chosen, { if (it) chosen.add(u.serial) else chosen.remove(u.serial) })
                            Text(u.serial, fontFamily = FontFamily.Monospace)
                        }
                    }
                } else QtyInput(qty, { qty = it }, "Cantidad que se pierde")
                Text("Motivo", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LossReason.all.forEach { r -> CategoryChip(r, reason == r) { reason = r } }
                }
                TextInput(note, { note = it }, "Detalle (opcional)")
                if (n > 0) Text("Pérdida: ${Money.format((n * p.cost).roundToLong(), app.settings.currencySymbol)}", color = AppTheme.extra.danger, fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = n > 0 && reason != null, onClick = {
                val r = reason ?: return@EnterTextButton
                val limit = app.settingsNow.approvalAmount
                if (limit > 0 && n * p.cost > limit && app.needsAdminAuth) { needAuth = true; return@EnterTextButton }
                val by = if (limit > 0 && n * p.cost > limit) app.repo.currentUser.value?.name ?: "Administrador" else ""
                scope.launch {
                    runCatching { app.repo.stockLoss(p.id, n, r, note, chosen.toList(), by) }
                        .onSuccess { app.toast("Merma registrada"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            }) { Text("Registrar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

// ================= Conteo físico =================

@Composable
fun StockCountScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val products by app.repo.products.collectAsState()
    // productId → (contado, stock del sistema cuando se contó por primera vez)
    val counted = remember { mutableStateMapOf<Long, Pair<Double, Double>>().apply { putAll(app.repo.countDraft()) } }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Product?>(null) }
    val countable = products.filter { it.trackStock == 1L && it.serialized == 0L }
    fun save() = app.repo.saveCountDraft(counted.toMap())
    fun bump(p: Product, by: Double = 1.0) {
        val cur = counted[p.id]
        counted[p.id] = ((cur?.first ?: 0.0) + by) to (cur?.second ?: p.stock)
        save()
    }
    // Como en Vender: el código de la funda cuenta lo que trae (+100); el de la unidad, 1.
    fun bumpCode(code: String): Boolean {
        val hit = app.repo.unitsForCode(code, countable)
        if (hit == null) {
            app.toast(if (products.any { it.code.equals(code.trim(), true) && it.serialized == 1L }) "Los equipos con IMEI se revisan en su ficha" else "No hay producto con el código $code")
            return false
        }
        val (p, k) = hit
        bump(p, k?.qty ?: 1.0)
        app.toast("${p.fullName}" + (k?.let { " · ${it.label()}: +${it.qty.fmtQty()}" } ?: "") + " · van ${counted[p.id]?.first?.fmtQty()}")
        return true
    }
    val scanner = rememberBarcodeScanner { bumpCode(it) }
    val list = countable.filter { it.matches(query) }.filter { p ->
        when (filter) {
            1 -> p.id in counted
            2 -> counted[p.id]?.let { (c, x) -> abs(c - x) > 1e-9 } == true
            3 -> p.id !in counted
            else -> true
        }
    }
    val diffs = counted.mapNotNull { (id, v) -> products.firstOrNull { it.id == id }?.let { p -> p to (v.first - v.second) } }
    val diffValue = diffs.sumOf { (p, d) -> (d * p.cost).roundToLong() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Conteo físico", subtitle = "${counted.size} de ${countable.size} contados", onBack = { app.back() }) {
            if (counted.isNotEmpty()) IconButton(onClick = { discard = true }) { Icon(Icons.Rounded.Delete, "Descartar conteo", tint = AppTheme.extra.muted) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(query, { query = it }, "Buscar o escanear", Modifier.weight(1f).testTag("conteo-buscar"), onSubmit = { if (bumpCode(query)) query = "" })
            if (scanner != null) { Spacer(Modifier.width(8.dp)); SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear", primary = true, onClick = scanner) }
        }
        TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val names = listOf("Todos", "Contados", "Con diferencia", "Sin contar")
            items(names.size) { i -> CategoryChip(names[i], filter == i) { filter = i } }
        }
        TouchLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            items(list, key = { it.id }) { p ->
                val c = counted[p.id]
                Row(Modifier.fillMaxWidth().clickable { editing = p }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.fullName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Sistema: ${(c?.second ?: p.stock).fmtQty()}" + (if (p.code.isNotBlank()) " · ${p.code}" else ""), fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    if (c != null) {
                        val d = c.first - c.second
                        if (abs(d) > 1e-9) Text((if (d > 0) "+" else "") + d.fmtQty(), color = if (d > 0) AppTheme.extra.ok else AppTheme.extra.danger, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
                        QtyStepper(c.first, { v -> counted[p.id] = v.coerceAtLeast(0.0) to c.second; save() })
                    } else OutlinedButton(onClick = { editing = p }, shape = RoundedCornerShape(12.dp)) { Text("Contar") }
                }
                Divider()
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (counted.isNotEmpty()) Row {
                    Text("${diffs.count { abs(it.second) > 1e-9 }} con diferencia", Modifier.weight(1f), color = AppTheme.extra.muted)
                    DiffText(diffValue, sym)
                }
                Button(onClick = { confirm = true }, enabled = counted.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                    Text("Revisar y aplicar", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    editing?.let { p ->
        var v by remember(p.id) { mutableStateOf(counted[p.id]?.first) }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(p.fullName) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("En el sistema: ${p.stock.fmtQty()} ${p.unit}", color = AppTheme.extra.muted); QtyInput(v, { v = it }, "Cantidad contada") } },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(enabled = v != null, onClick = { counted[p.id] = (v ?: 0.0).coerceAtLeast(0.0) to (counted[p.id]?.second ?: p.stock); save(); editing = null }) { Text("Guardar") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancelar") } },
        )
    }
    if (discard) ConfirmDialog("Descartar el conteo", "Se borra lo contado hasta ahora. El inventario no cambia.", "Descartar",
        onConfirm = { counted.clear(); save() }, onDismiss = { discard = false }, destructive = true)
    if (confirm) {
        var note by remember { mutableStateOf("") }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Aplicar conteo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Se ajustan ${counted.size} productos a lo que contaste. Lo que se vendió mientras contabas se descuenta solo. Los productos sin contar no cambian.")
                    KeyValue("Diferencia en valor", (if (diffValue >= 0) "+" else "−") + Money.format(abs(diffValue), sym), strong = true)
                    TextInput(note, { note = it }, "Nota (opcional)")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch {
                        runCatching { app.repo.applyCount(counted.map { (id, v) -> CountLine(id, v.first, v.second) }, note) }
                            .onSuccess { id -> counted.clear(); save(); app.toast("Conteo aplicado"); app.replace(Screen.StockCountDetail(id)) }
                            .onFailure { app.toast(it.message ?: "No se pudo aplicar") }
                    }
                }) { Text("Aplicar") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Seguir contando") } },
        )
    }
}

@Composable
fun StockCountDetailScreen(id: Long) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val data by produceState<Pair<com.vitrinapos.db.StockCount?, List<com.vitrinapos.db.StockCountItem>>?>(null, id) {
        value = app.repo.counts().firstOrNull { it.id == id } to app.repo.countItems(id)
    }
    val (c, items) = data ?: (null to emptyList())
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(c?.let { "Conteo #${it.number}" } ?: "Conteo", subtitle = c?.let { Time.dateTime(it.createdAt) + (if (it.userName.isNotBlank()) " · ${it.userName}" else "") }, onBack = { app.back() })
        if (c == null) return@Column
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("Productos", c.products.toString(), Modifier.weight(1f))
                    StatCard("Diferencia", (if (c.diffValue >= 0) "+" else "−") + Money.format(abs(c.diffValue), sym), Modifier.weight(1f), accent = true)
                }
            }
            if (c.note.isNotBlank()) item { Text(c.note, color = AppTheme.extra.muted) }
            item {
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    items.sortedByDescending { abs(it.counted - it.expected) }.forEachIndexed { i, it ->
                        if (i > 0) Divider()
                        val d = it.counted - it.expected
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(it.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Sistema ${it.expected.fmtQty()} · contado ${it.counted.fmtQty()}", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(if (abs(d) < 1e-9) "Cuadra" else (if (d > 0) "+" else "") + d.fmtQty(), fontWeight = FontWeight.Bold,
                                    color = when { d > 1e-9 -> AppTheme.extra.ok; d < -1e-9 -> AppTheme.extra.danger; else -> AppTheme.extra.muted })
                                if (abs(d) > 1e-9) Text(Money.format((d * it.cost).roundToLong(), sym), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ================= Kardex =================

@Composable
fun KardexScreen(productId: Long) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val products by app.repo.products.collectAsState()
    val p = products.firstOrNull { it.id == productId }
    var range by remember { mutableIntStateOf(0) }
    val today = Time.startOfDay()
    val from = when (range) { 0 -> Time.startOfMonth(); 1 -> Time.addDays(today, -89); else -> 0L }
    val data by produceState<Pair<Double, List<com.vitrinapos.db.StockMove>>?>(null, productId, range, p?.stock) { value = app.repo.kardex(productId, from, Long.MAX_VALUE) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Kardex", subtitle = p?.fullName, onBack = { app.back() })
        TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val names = listOf("Este mes", "90 días", "Todo")
            items(names.size) { i -> CategoryChip(names[i], range == i) { range = i } }
        }
        val (opening, moves) = data ?: return@Column
        val ins = moves.filter { it.qty > 0 }.sumOf { it.qty }
        val outs = moves.filter { it.qty < 0 }.sumOf { -it.qty }
        TouchLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("Existencia", (p?.stock ?: 0.0).fmtQty(), Modifier.weight(1f), accent = true)
                    StatCard("Costo promedio", Money.format(p?.cost ?: 0, sym), Modifier.weight(1f))
                }
            }
            item {
                AppCard {
                    KeyValue("Saldo al inicio", opening.fmtQty())
                    KeyValue("Entradas", "+" + ins.fmtQty(), valueColor = AppTheme.extra.ok)
                    KeyValue("Salidas", "−" + outs.fmtQty(), valueColor = AppTheme.extra.danger)
                    Divider()
                    KeyValue("Valor en existencia", Money.format(((p?.stock ?: 0.0).coerceAtLeast(0.0) * (p?.cost ?: 0)).roundToLong(), sym), strong = true)
                }
            }
            if (moves.isEmpty()) item { Text("Sin movimientos en este periodo.", color = AppTheme.extra.muted) }
            else item {
                AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Row(Modifier.padding(vertical = 6.dp)) {
                        Text("Fecha y movimiento", Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.extra.muted)
                        Text("Cant.", Modifier.width(56.dp), fontSize = 11.sp, color = AppTheme.extra.muted)
                        Text("Saldo", Modifier.width(56.dp), fontSize = 11.sp, color = AppTheme.extra.muted)
                    }
                    var balance = opening
                    moves.forEach { m ->
                        balance += m.qty
                        Divider()
                        Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(MoveType.label(m.type), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(listOf(Time.dateTime(m.createdAt), m.note, if (m.unitCost > 0) "costo ${Money.format(m.unitCost, sym)}" else "").filter { it.isNotBlank() }.joinToString(" · "),
                                    fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 2)
                            }
                            Text((if (m.qty > 0) "+" else "") + m.qty.fmtQty(), Modifier.width(56.dp), fontWeight = FontWeight.Bold,
                                color = if (m.qty > 0) AppTheme.extra.ok else AppTheme.extra.danger)
                            Text(balance.fmtQty(), Modifier.width(56.dp), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

// ================= IMEI =================

@Composable
fun ImeiSearchScreen() {
    val app = LocalAppState.current
    var q by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf("") }
    val results by produceState(emptyList<com.vitrinapos.db.SearchUnits>(), searched) { value = if (searched.length >= 3) app.repo.searchUnits(searched) else emptyList() }
    val scanner = rememberBarcodeScanner { q = it; searched = it }
    LaunchedEffect(q) { if (q.length >= 4) { kotlinx.coroutines.delay(250); searched = q } }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Buscar IMEI", subtitle = "Dónde está o a quién se vendió", onBack = { app.back() })
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(q, { q = it }, "IMEI o número de serie", Modifier.weight(1f), onSubmit = { searched = q })
            if (scanner != null) { Spacer(Modifier.width(8.dp)); SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear", primary = true, onClick = scanner) }
        }
        if (searched.length >= 3 && results.isEmpty()) EmptyState(Icons.Rounded.Search, "Sin resultados", "No hay ningún equipo con \"$searched\".")
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.id }) { u ->
                AppCard(onClick = { if (u.saleId != null && u.status == UnitStatus.SOLD) app.open(Screen.SaleDetail(u.saleId!!)) else app.open(Screen.ProductUnits(u.productId)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(u.serial, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            Text(u.productName, fontSize = 13.sp)
                            Text(listOf(Time.dateTime(u.updatedAt), u.note).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        UnitStatusPill(u.status)
                    }
                }
            }
        }
    }
}

@Composable
fun UnitStatusPill(status: String) {
    val (fg, bg) = when (status) {
        UnitStatus.AVAILABLE -> AppTheme.extra.ok to AppTheme.extra.okSoft
        UnitStatus.SOLD -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        else -> AppTheme.extra.danger to AppTheme.extra.dangerSoft
    }
    Pill(UnitStatus.label(status), fg, bg)
}

@Composable
fun ProductUnitsScreen(productId: Long) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val p = products.firstOrNull { it.id == productId }
    val units by produceState(emptyList<com.vitrinapos.db.ProductUnit>(), productId, p?.stock, p?.updatedAt) { value = app.repo.unitsOf(productId) }
    var adding by remember { mutableStateOf(false) }
    var loss by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableIntStateOf(0) }
    val available = units.filter { it.status == UnitStatus.AVAILABLE }
    val missing = ((p?.stock ?: 0.0) - available.size).coerceAtLeast(0.0)
    val shown = if (filter == 0) available else units
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("IMEI", subtitle = p?.fullName, onBack = { app.back() }) {
            if (app.can(Permission.ADJUST_STOCK)) SquareIconButton(Icons.Rounded.Add, "Registrar IMEI", primary = true) { adding = true }
        }
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("En existencia", available.size.toString(), Modifier.weight(1f), accent = true)
                    StatCard("Vendidos", units.count { it.status == UnitStatus.SOLD }.toString(), Modifier.weight(1f))
                }
            }
            if (missing > 0) item {
                AppCard(color = AppTheme.extra.warnSoft, onClick = { adding = true }) {
                    Text("Faltan ${missing.fmtQty()} IMEI por registrar", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                    Text("El sistema dice que hay ${(p?.stock ?: 0.0).fmtQty()}, pero solo ${available.size} tienen IMEI. Sin IMEI no se pueden vender.", fontSize = 13.sp)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryChip("En existencia", filter == 0) { filter = 0 }
                    CategoryChip("Todos", filter == 1) { filter = 1 }
                }
            }
            if (shown.isEmpty()) item { Text("No hay IMEI registrados.", color = AppTheme.extra.muted) }
            items(shown, key = { it.id }) { u ->
                AppCard(onClick = { if (u.saleId != null && u.status == UnitStatus.SOLD) app.open(Screen.SaleDetail(u.saleId!!)) }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(u.serial, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            Text(listOf("Costo ${Money.format(u.cost, app.settings.currencySymbol)}", Time.date(u.updatedAt), u.note).filter { it.isNotBlank() }.joinToString(" · "),
                                fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        UnitStatusPill(u.status)
                        if (u.status == UnitStatus.AVAILABLE && app.can(Permission.ADJUST_STOCK))
                            IconButton(onClick = { loss = u.serial }) { Icon(Icons.Rounded.RemoveShoppingCart, "Merma", tint = AppTheme.extra.muted) }
                    }
                }
            }
        }
    }
    if (adding && p != null) ImeiEntryDialog("Registrar IMEI · ${p.fullName}", emptyList(), onDismiss = { adding = false }) { list ->
        adding = false
        if (list.isNotEmpty()) scope.launch {
            runCatching { app.repo.addUnits(productId, list) }
                .onSuccess { app.toast(if (list.size > missing) "IMEI registrados; entraron ${(list.size - missing).fmtQty()} unidades nuevas" else "IMEI registrados") }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    loss?.let { sn -> StockLossDialog(productId, sn) { loss = null } }
}

/** Elegir el IMEI de la unidad que se vende. */
@Composable
fun UnitPickerDialog(productId: Long) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val units by app.repo.availableUnits.collectAsState()
    val p = products.firstOrNull { it.id == productId } ?: run { app.unitPicker = null; return }
    var q by remember { mutableStateOf("") }
    val inCart = app.cart.flatMap { it.serials }.toSet()
    val mine = units.filter { it.productId == productId && it.serial !in inCart && it.serial.contains(q.trim(), ignoreCase = true) }
    val scanner = rememberBarcodeScanner { code -> if (app.addUnit(p, code)) app.unitPicker = null }
    PickerDialog("IMEI · ${p.fullName}", onDismiss = { app.unitPicker = null }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(q, { q = it }, "Buscar o escanear IMEI", Modifier.weight(1f), onSubmit = { if (app.addUnit(p, q)) app.unitPicker = null })
            if (scanner != null) { Spacer(Modifier.width(8.dp)); SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear", primary = true, onClick = scanner) }
        }
        if (mine.isEmpty()) Text(
            if (units.none { it.productId == productId }) "No hay unidades con IMEI en existencia. Regístralas en la ficha del producto o con una compra." else "No hay más unidades disponibles.",
            Modifier.padding(16.dp), color = AppTheme.extra.muted,
        )
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(mine, key = { it.id }) { u ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { if (app.addUnit(p, u.serial)) app.unitPicker = null }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(u.serial, Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                    if (u.note.isNotBlank()) Text(u.note, fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
            }
        }
    }
}

/** Elegir la variante (color, capacidad…) al vender. */
@Composable
fun VariantPickerDialog(group: String) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val list = products.filter { it.variantGroup == group }
    if (list.isEmpty()) { app.variantPicker = null; return }
    PickerDialog(list.first().name, onDismiss = { app.variantPicker = null }) {
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { p ->
                val limit = app.stockLimit(p.id)
                val can = limit == null || app.qtyInCart(p.id) < limit - 1e-9
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = can) {
                        app.variantPicker = null
                        val n = app.takeSellTimes()
                        if (n != null) app.addTimes(p, n) else if (app.addToCart(p)) app.added("Agregado: ${p.fullName}")
                    }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProductImage(p.imagePath, p.fullName, Modifier.size(48.dp), textSize = 14)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.variantName.ifBlank { p.name }, fontWeight = FontWeight.SemiBold)
                        Text(Money.format(p.price, app.settings.currencySymbol), color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    }
                    StockPill(p)
                    val inCart = app.qtyInCart(p.id)
                    if (inCart > 0) Text("  ×${inCart.fmtQty()}", color = AppTheme.extra.cta, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ================= Devoluciones =================

/** Para las capturas: la devolución con lo devuelto, la forma y el motivo ya puestos. */
object ReturnPreview {
    data class Preset(val qtyFirst: Double, val method: String, val reason: String)
    var preset: Preset? = null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SaleReturnScreen(saleId: Long) {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    data class Data(val sale: com.vitrinapos.db.Sale, val items: List<com.vitrinapos.db.SaleItem>, val returned: List<com.vitrinapos.db.SaleReturnItem>, val hasEcf: Boolean,
                    val pays: List<com.vitrinapos.db.SalePay>, val creditLeft: Long, val client: String)
    val data by produceState<Data?>(null, saleId) {
        val sale = app.repo.saleById(saleId) ?: return@produceState
        // Saldo a favor: lo pagado con saldo que todavía no ha vuelto al cliente (vuelve primero a su saldo).
        val restored = app.repo.creditOfSale(saleId).filter { it.kind == com.vitrinapos.data.ClientCredits.RESTORE }.sumOf { it.amount }
        value = Data(sale, app.repo.saleItems(saleId), app.repo.returnItemsBySale(saleId), app.repo.ecfForSale(saleId).any { it.type != 34L }, app.repo.salePays(saleId),
            (sale.creditPaid - restored).coerceAtLeast(0), sale.clientId?.let { app.repo.clientById(it)?.name } ?: sale.clientName)
    }
    val d = data ?: run { Column { ScreenHeader("Devolución", onBack = { app.back() }) }; return }
    val preset = ReturnPreview.preset
    val qty = remember { mutableStateMapOf<Long, Double>().also { m -> preset?.let { p -> d.items.firstOrNull()?.let { m[it.id] = p.qtyFirst } } } }
    val restock = remember { mutableStateMapOf<Long, Boolean>() }
    val serials = remember { mutableStateMapOf<Long, List<String>>() }
    // Pago combinado: se propone devolver por las mismas formas (editable).
    val combined = d.pays.count { it.method != PaymentMethods.CREDIT } > 1
    var method by remember { mutableStateOf(preset?.method ?: if (combined) PaymentMethods.COMBINED else d.sale.paymentMethod) }
    val split = remember { androidx.compose.runtime.mutableStateListOf<com.vitrinapos.data.PayPart>() }
    var splitTouched by remember { mutableStateOf(false) }
    var reason by remember { mutableStateOf(preset?.reason ?: "") }
    var busy by remember { mutableStateOf(false) }
    val gross = d.items.sumOf { LineInput(it.qty, it.price, it.taxable == 1L).amount }
    val ratio = if (gross == 0L) 0.0 else d.sale.total.toDouble() / gross
    fun left(it: com.vitrinapos.db.SaleItem) = it.qty - d.returned.filter { r -> r.saleItemId == it.id }.sumOf { r -> r.qty }
    val amount = d.items.sumOf { (((qty[it.id] ?: 0.0) * it.price * ratio)).roundToLong() }
    val anything = qty.values.any { it > 0 }
    // Lo que se devuelve en dinero: lo de crédito primero baja lo que se debe y lo pagado con saldo a favor vuelve a su saldo.
    val (backToCredit, refundAfterCredit) = com.vitrinapos.data.ClientCredits.returnSplit(d.creditLeft, (amount - minOf(d.sale.balance, amount)).coerceAtLeast(0))
    // Puntos para clientes: lo pagado con puntos vuelve en puntos (después del saldo a favor); el resto, como elijas.
    val pointsLeft by produceState(0L, saleId) { value = app.repo.pointsPaidLeftOfSale(saleId) }
    val (backToPoints, refundAfterPoints) = com.vitrinapos.data.Loyalty.returnSplit(pointsLeft, refundAfterCredit)
    // Vales de cambio: lo pagado con un vale vuelve en un vale nuevo (no en efectivo); el resto, como elijas.
    val voucherLeft by produceState(0L, saleId) { value = app.repo.voucherPaidLeftOfSale(saleId) }
    val (backToVoucher, refundNow) = com.vitrinapos.data.ClientCredits.returnSplit(voucherLeft, refundAfterPoints)
    val hasClient = d.sale.clientId != null
    androidx.compose.runtime.LaunchedEffect(refundNow, method) {
        if (method == PaymentMethods.COMBINED && !splitTouched) { split.clear(); split.addAll(com.vitrinapos.data.Banks.proposeRefund(d.pays, refundNow)) }
    }
    val splitOk = method != PaymentMethods.COMBINED || kotlin.math.abs(split.sumOf { it.amount } - refundNow) <= 100
    val rules = app.settings
    val tooOld = rules.returnMaxDays > 0 && Time.now() - d.sale.createdAt > rules.returnMaxDays * 86_400_000L
    val tooBig = rules.approvalAmount > 0 && amount > rules.approvalAmount
    var needAuth by remember { mutableStateOf(false) }
    fun send(by: String) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                app.repo.returnSale(saleId, d.items.filter { (qty[it.id] ?: 0.0) > 0 }.map {
                    ReturnLine(it.id, qty[it.id] ?: 0.0, restock[it.id] != false, serials[it.id] ?: emptyList())
                }, reason, if (method == PaymentMethods.COMBINED) PaymentMethods.CASH else method, by,
                    refunds = if (method == PaymentMethods.COMBINED) split.filter { it.amount > 0 } else emptyList())
            }.onSuccess { id ->
                // Cambiar por otro producto: Vender con el cambio arriba (corre con la app: esta pantalla se cierra).
                if (method == com.vitrinapos.data.ChangeVouchers.METHOD) app.scope.launch { app.startExchange(id, d.sale.clientId?.let { app.repo.clientById(it) }) }
                else {
                    // Lo pagado con un vale volvió en un vale nuevo: se imprime para dárselo al cliente.
                    if (backToVoucher > 0) app.scope.launch { app.repo.changeVoucherOfReturn(id)?.let { app.printChangeVoucher(it.code, openIfNoPrinter = true) } }
                    app.toast("Devolución registrada"); app.back()
                }
            }.onFailure { busy = false; app.toast(it.message ?: "No se pudo registrar") }
        }
    }
    if (needAuth) com.vitrinapos.ui.components.AdminAuthDialog(
        "Devolución que pide autorización",
        listOfNotNull(if (tooOld) "La venta tiene más de ${rules.returnMaxDays} días." else null, if (tooBig) "Se devuelven ${Money.format(amount, sym)}." else null).joinToString(" "),
        com.vitrinapos.data.AuthAction.RETURN, "Venta #${d.sale.number} · ${Money.format(amount, sym)}",
        onAuthorized = { name -> needAuth = false; send(name) }, onDismiss = { needAuth = false },
    )
    // Cambiar por otro producto (84): lo devuelto queda a favor en un vale y se abre Vender con el cambio (con o sin cliente).
    val exchange = method == com.vitrinapos.data.ChangeVouchers.METHOD
    val (blue, blueSoft) = creditBlue()
    val items: @Composable () -> Unit = {
        Text("Elige qué devuelve el cliente.", color = AppTheme.extra.muted)
        if (tooOld) AppCard(color = AppTheme.extra.warnSoft) { Text("La venta tiene más de ${rules.returnMaxDays} días: la devolución la autoriza un administrador.", fontSize = 13.sp) }
        d.items.forEach { item ->
            val max = left(item)
            val sold = item.serials.split(',').filter { it.isNotBlank() }
            val back = d.returned.filter { it.saleItemId == item.id }.flatMap { it.serials.split(',') }.toSet()
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.SemiBold)
                        Text("Vendido ${item.qty.fmtQty()} × ${Money.format(item.price, sym)}" + (if (max < item.qty) " · ya devuelto ${(item.qty - max).fmtQty()}" else ""),
                            fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    if (sold.isEmpty() && max > 0) QtyStepper(qty[item.id] ?: 0.0, { v -> qty[item.id] = v.coerceIn(0.0, max) })
                }
                if (sold.isNotEmpty()) sold.filter { it !in back }.forEach { sn ->
                    val picked = sn in (serials[item.id] ?: emptyList())
                    Row(Modifier.fillMaxWidth().clickable {
                        val list = (serials[item.id] ?: emptyList()).let { if (picked) it - sn else it + sn }
                        serials[item.id] = list; qty[item.id] = list.size.toDouble()
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(picked, null)
                        Text("IMEI $sn", fontFamily = FontFamily.Monospace)
                    }
                }
                if (max <= 0) Text("Ya se devolvió completo", fontSize = 12.sp, color = AppTheme.extra.muted)
                if ((qty[item.id] ?: 0.0) > 0 && item.productId != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (restock[item.id] != false) "Vuelve al inventario" else "Dañado: no vuelve al inventario", Modifier.weight(1f), fontSize = 13.sp)
                    Switch(restock[item.id] != false, { restock[item.id] = it })
                }
            }
        }
    }
    val refund: @Composable () -> Unit = {
        AppCard {
            Text("Reembolso", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (combined) CategoryChip("Como se pagó", method == PaymentMethods.COMBINED) { method = PaymentMethods.COMBINED }
                PaymentMethods.all.forEach { m -> CategoryChip(m, method == m) { method = m } }
                // Con cliente: en vez de dinero, queda en su saldo a favor (para su próxima compra).
                if (hasClient) CategoryChip("Devolver como saldo a favor", method == PaymentMethods.SALDO) { method = PaymentMethods.SALDO }
                // Con o sin cliente: queda a favor para otro producto (paga la diferencia, o lo que sobra se devuelve o queda en un vale).
                CategoryChip("🔄 Cambiar por otro producto", exchange) { method = com.vitrinapos.data.ChangeVouchers.METHOD }
            }
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (backToCredit > 0) {
                    Text("${Money.format(backToCredit, sym)} vuelven al saldo a favor de ${d.client} (lo pagó con su saldo)." +
                        if (refundNow > 0) " El resto, ${Money.format(refundNow, sym)}, se devuelve como elijas." else "",
                        fontSize = 13.sp, color = blue, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(blueSoft).padding(horizontal = 12.dp, vertical = 9.dp))
                }
                if (backToPoints > 0) Text("${Money.format(backToPoints, sym)} vuelven en puntos a ${d.client} (lo pagó con puntos)." +
                    if (refundNow > 0) " El resto, ${Money.format(refundNow, sym)}, se devuelve como elijas." else "",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.okSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag("devolver-puntos"))
                if (backToVoucher > 0 && !exchange) Text("${Money.format(backToVoucher, sym)} vuelven en un vale de cambio nuevo (se pagó con un vale): no se devuelven en dinero." +
                    if (refundNow > 0) " El resto, ${Money.format(refundNow, sym)}, se devuelve como elijas." else "",
                    fontSize = 13.sp, color = blue, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(blueSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag("devolver-vale"))
                if (exchange) {
                    Text("No sale dinero de la caja. Los ${Money.format(refundNow + backToVoucher, sym)} quedan a favor para el otro producto: si cuesta más, paga solo la diferencia; " +
                        "si cuesta menos, le devuelves lo que sobre o le das un vale.",
                        fontSize = 13.sp, color = blue, fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(blueSoft).padding(horizontal = 12.dp, vertical = 10.dp).testTag("cambio-explica"))
                    Text("Sirve con o sin cliente en la venta.", fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                if (method == PaymentMethods.SALDO) Text("Queda en el saldo a favor de ${d.client} para su próxima compra: no sale dinero de la caja.", fontSize = 12.sp, color = AppTheme.extra.muted)
                if (method == PaymentMethods.COMBINED) Column {
                    Text("Se devuelve por las mismas formas con que pagó. Puedes cambiar los montos.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    split.forEachIndexed { i, p ->
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.method, fontWeight = FontWeight.SemiBold)
                                Text(when (p.method) {
                                    PaymentMethods.CASH -> "Sale de la caja de este equipo"
                                    PaymentMethods.TRANSFER -> "Sale del banco donde entró"
                                    else -> "Sale de tarjetas por depositar"
                                }, fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            MoneyInput(p.amount, { v -> splitTouched = true; split[i] = p.copy(amount = v ?: 0) }, "Monto", Modifier.width(150.dp))
                        }
                    }
                    val diff = refundNow - split.sumOf { it.amount }
                    if (kotlin.math.abs(diff) > 100) Text(if (diff > 0) "Faltan ${Money.format(diff, sym)} por repartir" else "Sobran ${Money.format(-diff, sym)}",
                        fontSize = 12.sp, color = AppTheme.extra.danger, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                }
                if (method == PaymentMethods.CASH) Text("El efectivo sale de la caja abierta de este equipo.", fontSize = 12.sp, color = AppTheme.extra.muted)
                TextInput(reason, { reason = it }, "Motivo de la devolución *")
            }
        }
        if (d.hasEcf) AppCard(color = AppTheme.extra.warnSoft) {
            Text("Esta venta tiene comprobante electrónico: se emite una nota de crédito (E34) por lo devuelto.", fontSize = 13.sp)
        }
    }
    val button: @Composable (Modifier) -> Unit = { m ->
        Button(
            onClick = {
                when {
                    (tooOld || tooBig) && app.needsAdminAuth -> needAuth = true
                    tooOld || tooBig -> send(app.repo.currentUser.value?.name ?: "Administrador")
                    else -> send("")
                }
            },
            enabled = anything && reason.isNotBlank() && splitOk,
            modifier = m.fillMaxWidth().height(54.dp).testTag("devolver-boton"), shape = RoundedCornerShape(16.dp),
        ) { com.vitrinapos.ui.components.SavingLabel(if (exchange) "🔄 Devolver y elegir el otro producto" else "Devolver ${Money.format(amount, sym)}", busy) }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        // En la computadora: lo que devuelve a la izquierda y el reembolso con su botón a la derecha.
        val two = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Devolución", subtitle = "${d.sale.let { if (it.number < 0) "Venta pendiente" else "Venta #${it.number}" }} · ${Time.date(d.sale.createdAt)}", onBack = { app.back() })
            if (two) Row(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).widthIn(max = 1240.dp).align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(12.dp)) { items() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { refund(); button(Modifier) }
            } else {
                Column(
                    Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { items(); refund() }
                Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) { button(Modifier.padding(16.dp)) }
            }
        }
    }
}
