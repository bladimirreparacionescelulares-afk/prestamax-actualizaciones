package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BakeryDining
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.RemoveShoppingCart
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.SetMeal
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Warehouse
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.InventoryBoard
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.SuperReports
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.sees
import com.vitrinapos.data.stockForStale
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlin.math.roundToLong

/** Un botón de Inventario: ícono, nombre, la explicación corta y a dónde lleva. */
private class InvTile(val icon: ImageVector, val title: String, val sub: String, val tag: String, val onClick: () -> Unit)

/**
 * Inventario (maqueta aprobada maq-modulos): a lo ancho, arriba cuánto vale lo que tienes (a costo y si lo vendes todo), la
 * ganancia esperada, las unidades, las mermas y las compras del mes; los MISMOS botones de antes en tarjetas; "Para
 * revisar" (bajo mínimo con cuánto pedir, en negativo, no se mueven) y el valor por categoría y los conteos.
 */
@Composable
fun InventoryBoardScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val allProducts by app.repo.products.collectAsState()
    val scaleSent by app.repo.scaleSent.collectAsState()
    val categories by app.repo.categories.collectAsState()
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
    val reorder by produceState(emptyMap<Long, Double>(), products) { value = runCatching { app.repo.reorderSuggestions(30).associate { it.product.id to it.suggested } }.getOrDefault(emptyMap()) }
    val stale by produceState(emptyList<SuperReports.Stale>(), products, area) {
        value = runCatching { SuperReports.stale(app.repo.stockForStale(app.repo.branchId, area), SuperReports.STALE_DEFAULT, Time.now()) }.getOrDefault(emptyList())
    }
    val tracked = remember(products) { products.filter { it.trackStock == 1L && it.active == 1L } }
    val sum = remember(tracked) { InventoryBoard.summary(tracked) }
    val low = remember(tracked) { InventoryBoard.low(tracked) }
    val negative = remember(tracked) { InventoryBoard.negative(tracked) }
    val byCat = remember(tracked, categories) { InventoryBoard.byCategory(tracked, categories) }
    val monthStart = Time.startOfMonth()
    val monthBuys = purchases.count { it.status == SaleStatus.OK && it.docDate >= monthStart }
    val canStock = app.can(Permission.ADJUST_STOCK)
    val canBuy = app.can(Permission.PURCHASES)
    // Recetas y producción (77): con productos por tandas sale "Producción".
    val hasBatch = rememberHasBatchRecipes()
    var review by rememberSaveable { mutableStateOf(InventoryBoard.Review.LOW) }
    val files = rememberFileExchange()
    val suppliers by app.repo.suppliers.collectAsState()
    val supName = remember(suppliers) { suppliers.associate { it.id to it.name } }

    fun export() {
        val head = listOf("Producto", "Código", "Proveedor", "Quedan", "Mínimo", "Costo", "Precio", "Valor a costo", "Valor a precio")
        val rows = tracked.sortedBy { it.fullName.lowercase() }.map { p ->
            listOf(p.fullName, p.code, p.supplierId?.let(supName::get).orEmpty(), p.stock.fmtQty(), p.minStock.fmtQty(), Money.plain(p.cost), Money.plain(p.price),
                Money.plain((p.stock.coerceAtLeast(0.0) * p.cost).roundToLong()), Money.plain((p.stock.coerceAtLeast(0.0) * p.price).roundToLong()))
        }
        files.saveAs("Inventario.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Inventario" to listOf(head) + rows))) }) { ok -> if (ok) app.toast("Inventario exportado") }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        // Los mismos botones de antes. En la computadora, "Nueva compra" va arriba y "Compras" es el cuadrito de compras del mes.
        val tiles = buildList {
            if (canBuy && !wide) add(InvTile(Icons.Rounded.MoveToInbox, "Nueva compra", "Con su NCF; actualiza el costo", "inv-nueva-compra") { app.open(Screen.StockEntry()) })
            if (canStock || app.can(Permission.CATALOG_EDIT)) add(InvTile(Icons.Rounded.TableChart, "Editar en hoja", "Precios y existencias como en Excel", "inv-hoja") { app.open(Screen.ProductSheet) })
            if (canBuy && !wide) add(InvTile(Icons.Rounded.ReceiptLong, "Compras", "${purchases.count { it.status == SaleStatus.OK }} registradas" +
                pendingOrders.size.let { if (it > 0) " · $it por recibir" else "" }, "inv-compras") { app.open(Screen.Purchases) })
            if (canStock) add(InvTile(Icons.Rounded.Checklist, "Conteo físico", if (app.repo.countDraft().isNotEmpty()) "Hay un conteo en curso" else "Cuenta con el escáner", "inv-conteo") { app.open(Screen.StockCount) })
            if (canStock) add(InvTile(Icons.Rounded.History, "Movimientos", "Todo lo que entra y sale", "inv-movimientos") { app.open(Screen.StockMoves) })
            // Pedido sugerido (todos los negocios): lo que hace falta pedir, por proveedor, listo para mandar.
            if (canBuy && app.allows(Screen.Reorder)) add(InvTile(Icons.AutoMirrored.Rounded.PlaylistAdd, "Pedido sugerido", "Por proveedor, listo para mandar", "inv-pedido") { app.open(Screen.Reorder) })
            if (canStock) add(InvTile(Icons.Rounded.Warehouse, "Almacenes", "Qué hay en cada lugar y mover mercancía", "inv-almacenes") { app.open(Screen.Warehouses()) })
            if (canStock) add(InvTile(Icons.Rounded.RemoveShoppingCart, "Merma", "Dañado, vencido, pérdida…", "inv-merma") { loss = true })
            if (canStock && hasBatch && app.allows(Screen.Production())) add(InvTile(Icons.Rounded.BakeryDining, "Producción", "Producir por tandas: pan, bizcochos…", "inv-produccion") { app.open(Screen.Production()) })
            if (app.sees(com.vitrinapos.data.Feature.IMEI, app.settings)) add(InvTile(Icons.Rounded.PhoneAndroid, "Buscar IMEI", "En existencia o vendido", "inv-imei") { app.open(Screen.ImeiSearch) })
            // Carnicería: recibir la carne cualquier día (por kilos) y despiezar las piezas, en los negocios que pesan.
            if (app.meatShown()) {
                val pieces = com.vitrinapos.data.Butcher.pending(allProducts).size
                if (canBuy) add(InvTile(Icons.Rounded.SetMeal, "Recibir carne", "La entrada de carne del día, en kilos", "inv-carne") { app.open(Screen.MeatIntake) })
                if ((canStock || canBuy) && (pieces > 0 || allProducts.any { it.active == 1L && it.carcass == 1L }))
                    add(InvTile(Icons.Rounded.ContentCut, "Despiezar", if (pieces > 0) com.vitrinapos.data.Butcher.pendingText(pieces) else "Cortes, costo y merma", "inv-despiezar") { app.open(Screen.MeatPieces) })
            }
            // Báscula (1.90): en los negocios que pesan o que ya la usan, y si el panel la activó como módulo extra.
            val weighed = allProducts.any { it.active == 1L && com.vitrinapos.data.Scale.isWeight(it.unit) }
            val scaleTarget = when {
                !app.scaleShown() -> null
                app.allows(Screen.ScaleLabels) -> Screen.ScaleLabels
                weighed && app.allows(Screen.ScaleSend) -> Screen.ScaleSend
                else -> null
            }
            if (scaleTarget != null) {
                val changed = com.vitrinapos.data.ScaleSend.priceChanged(allProducts, scaleSent.associateBy { it.productId }).size
                add(InvTile(Icons.Rounded.Scale, "Báscula", if (changed > 0) "$changed ${if (changed == 1) "precio cambió" else "precios cambiaron"}: enviar a la báscula" else "Productos por peso y enviar a la báscula", "inv-bascula") { app.open(scaleTarget) })
            }
            if (canStock) {
                val pending = app.repo.transfers.value.count { it.status == com.vitrinapos.data.TransferStatus.IN_TRANSIT && it.toBranch == app.repo.branchId }
                add(InvTile(Icons.Rounded.LocalShipping, "Transferencias", if (pending > 0) "$pending por recibir aquí" else "Pasar mercancía a otra sucursal", "inv-transferencias") { app.open(Screen.Transfers) })
            }
        }
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Inventario", subtitle = "${tracked.size} productos con existencias", onBack = { app.back() }) {
                if (wide) {
                    BoardTopButton(Icons.Rounded.GridOn, "Excel", "inv-excel") { export() }
                    if (canBuy) { Spacer(Modifier.width(8.dp)); BoardTopButton(Icons.Rounded.Add, "Nueva compra", "inv-nueva", cta = true) { app.open(Screen.StockEntry()) } }
                } else if (tracked.isNotEmpty()) SquareIconButton(Icons.Rounded.GridOn, "Exportar inventario") { export() }
            }
            Column(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                    .widthIn(max = 1500.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AreaSelector()
                InventoryKpis(sum, monthLosses, monthBuys, canBuy, sym, wide)
                TileGrid(tiles, if (wide) 4 else 2, vertical = !wide)
                if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1.75f)) { ReviewBox(review, { review = it }, low, negative, stale, reorder, supName, sym, wide = true) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CategoryBox(byCat, sym)
                        if (counts.isNotEmpty() && canStock) CountsBox(counts, sym)
                    }
                } else {
                    ReviewBox(review, { review = it }, low, negative, stale, reorder, supName, sym, wide = false)
                    CategoryBox(byCat, sym)
                    if (counts.isNotEmpty() && canStock) CountsBox(counts, sym)
                }
            }
        }
    }
    if (loss) StockLossDialog(null, null) { loss = false }
}

@Composable
private fun InventoryKpis(sum: InventoryBoard.Summary, losses: Long, buys: Int, canBuy: Boolean, sym: String, wide: Boolean) {
    val app = LocalAppState.current
    val dark = AppTheme.extra.isDark
    val cards = buildList<@Composable (Modifier) -> Unit> {
        add { m -> ValueHero(sum, sym, m) }
        add { m -> ColorKpi(Icons.AutoMirrored.Rounded.TrendingUp, if (dark) Color(0xFF1F3A32) else Color(0xFFE6F3EF), "Ganancia", Money.whole(sum.profit, sym), if (sum.profit > 0) AppTheme.extra.ok else null,
            sum.pct?.let { "esperada · $it % sobre el costo" } ?: "sin costo anotado", m, tag = "inv-ganancia") }
        add { m -> ColorKpi(Icons.Rounded.Inventory2, HomeColors.blueBg(), "Unidades", sum.units.fmtQty(), null, "en ${sum.products} ${if (sum.products == 1) "producto" else "productos"}", m, tag = "inv-unidades") }
        add { m -> ColorKpi(Icons.Rounded.Delete, if (dark) Color(0xFF3A1E1E) else Color(0xFFFDE8E8), if (wide) "Mermas del mes" else "Mermas", Money.whole(losses, sym), if (losses > 0) AppTheme.extra.danger else null,
            if (losses > 0) "a costo, este mes" else "nada dañado ni perdido", m, tag = "inv-mermas") }
        if (canBuy) add { m -> ColorKpi(Icons.Rounded.ReceiptLong, HomeColors.yellowBg(), "Compras", buys.toString(), null, "este mes · ver todas", m, tag = "inv-compras-mes") { app.open(Screen.Purchases) } }
    }
    BoardKpis(wide, cards, heroFirst = true)
}

/** El cuadro grande verde: cuánto vale el inventario a costo y si lo vendes todo. */
@Composable
private fun ValueHero(sum: InventoryBoard.Summary, sym: String, modifier: Modifier) {
    Surface(modifier.testTag("inv-valor"), shape = RoundedCornerShape(18.dp), color = Color(0xFF14866D)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text("Tu inventario vale (a costo)", color = Color.White.copy(alpha = 0.9f), fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            com.vitrinapos.ui.components.FitText(Money.whole(sum.cost, sym), 30.sp, Modifier.fillMaxWidth().height(42.dp), fontWeight = FontWeight.Black, minSize = 18.sp, color = Color.White)
            Spacer(Modifier.height(2.dp))
            Text("Si lo vendes todo: ${Money.whole(sum.price, sym)}", color = Color.White.copy(alpha = 0.92f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
        }
    }
}

private val tileColors = listOf(
    Color(0xFFE6F3EF) to Color(0xFF1F3A32), Color(0xFFEAF0FD) to Color(0xFF1E2A44), Color(0xFFFFF6E0) to Color(0xFF332A17),
    Color(0xFFF1ECFB) to Color(0xFF2C2440), Color(0xFFFDEDE7) to Color(0xFF3A2418),
)

@Composable
private fun TileGrid(tiles: List<InvTile>, perRow: Int, vertical: Boolean = false) {
    val dark = AppTheme.extra.isDark
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(perRow).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEachIndexed { i, t ->
                    val (light, darkBg) = tileColors[(r * perRow + i) % tileColors.size]
                    BoardSurface(Modifier.weight(1f).fillMaxHeight().testTag(t.tag), onClick = t.onClick, radius = 16) {
                        if (vertical) Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(if (dark) darkBg else light), contentAlignment = Alignment.Center) {
                                com.vitrinapos.ui.theme.AppIcon(t.icon, null, 20.dp)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(t.title, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t.sub, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        } else Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(if (dark) darkBg else light), contentAlignment = Alignment.Center) {
                                com.vitrinapos.ui.theme.AppIcon(t.icon, null, 21.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(t.sub, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** "Para revisar": bajo mínimo (con cuánto pedir), en negativo y los que no se mueven. */
@Composable
private fun ReviewBox(
    review: InventoryBoard.Review, onReview: (InventoryBoard.Review) -> Unit, low: List<com.vitrinapos.db.Product>, negative: List<com.vitrinapos.db.Product>,
    stale: List<SuperReports.Stale>, reorder: Map<Long, Double>, supName: Map<Long, String>, sym: String, wide: Boolean,
) {
    val app = LocalAppState.current
    val max = 15
    BoardSurface(Modifier.fillMaxWidth().testTag("inv-revisar")) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Para revisar", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.padding(horizontal = 16.dp).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoardChip(InventoryBoard.Review.LOW.label, low.size, review == InventoryBoard.Review.LOW, "inv-revisar-bajos") { onReview(InventoryBoard.Review.LOW) }
                BoardChip(InventoryBoard.Review.NEGATIVE.label, negative.size, review == InventoryBoard.Review.NEGATIVE, "inv-revisar-negativo") { onReview(InventoryBoard.Review.NEGATIVE) }
                BoardChip(InventoryBoard.Review.STALE.label, stale.size, review == InventoryBoard.Review.STALE, "inv-revisar-quietos") { onReview(InventoryBoard.Review.STALE) }
            }
            Spacer(Modifier.height(10.dp))
            when (review) {
                InventoryBoard.Review.LOW -> {
                    if (low.isEmpty()) ReviewEmpty("Nada bajo mínimo. 👍")
                    else {
                        if (wide) BoardTableHead { BoardHead("Producto", 2.4f); BoardHead("Proveedor", 1.6f); BoardHead("Quedan", 0.8f, end = true); BoardHead("Mínimo", 0.8f, end = true); BoardHead("Pedir", 1f, end = true) }
                        low.take(max).forEach { p ->
                            val need = reorder[p.id]
                            ReviewRow(wide, "inv-bajo-fila", { app.open(Screen.ProductForm(p.id)) },
                                p.fullName, p.supplierId?.let(supName::get) ?: "—", p.stock.fmtQty(), p.minStock.fmtQty(), need?.let { "${it.fmtQty()} und." } ?: "—",
                                if (p.stock <= 0) AppTheme.extra.danger else AppTheme.extra.warn,
                                phoneSub = (if (p.stock <= 0) "Agotado" else "Quedan ${p.stock.fmtQty()}") + " · mínimo ${p.minStock.fmtQty()}")
                        }
                        if (low.size > max) MoreLine(low.size - max)
                    }
                }
                InventoryBoard.Review.NEGATIVE -> {
                    if (negative.isEmpty()) ReviewEmpty("Ningún producto en negativo.")
                    else {
                        Text("Se vendió más de lo que había (por ejemplo, ventas hechas sin conexión). Corrígelo con una compra, un conteo o un ajuste.",
                            fontSize = 12.5.sp, color = AppTheme.extra.danger, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp))
                        if (wide) BoardTableHead { BoardHead("Producto", 2.4f); BoardHead("Proveedor", 1.6f); BoardHead("Quedan", 0.8f, end = true); BoardHead("Mínimo", 0.8f, end = true); BoardHead("", 1f, end = true) }
                        negative.take(max).forEach { p ->
                            ReviewRow(wide, "inv-negativo-fila", { app.open(Screen.Kardex(p.id)) }, p.fullName, p.supplierId?.let(supName::get) ?: "—", p.stock.fmtQty(), p.minStock.fmtQty(), "Ver kardex ›",
                                AppTheme.extra.danger, phoneSub = "Quedan ${p.stock.fmtQty()} · toca para ver el kardex")
                        }
                        if (negative.size > max) MoreLine(negative.size - max)
                    }
                }
                InventoryBoard.Review.STALE -> {
                    if (stale.isEmpty()) ReviewEmpty("Todo se ha vendido en los últimos ${SuperReports.STALE_DEFAULT} días.")
                    else {
                        if (wide) BoardTableHead { BoardHead("Producto", 2.4f); BoardHead("Sin venderse", 1.6f); BoardHead("Quedan", 0.8f, end = true); BoardHead("", 0.8f, end = true); BoardHead("Dinero parado", 1f, end = true) }
                        stale.take(max).forEach { s ->
                            val days = s.daysSinceSale?.let { "hace $it días" } ?: "nunca se ha vendido"
                            ReviewRow(wide, "inv-quieto-fila", { app.open(Screen.ProductForm(s.item.productId)) }, s.item.name, days, s.item.stock.fmtQty(), "", Money.whole(s.tied, sym),
                                AppTheme.extra.muted, phoneSub = "Quedan ${s.item.stock.fmtQty()} · $days")
                        }
                        if (stale.size > max) MoreLine(stale.size - max)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewEmpty(text: String) = Text(text, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))

@Composable
private fun MoreLine(n: Int) = Text("y $n más", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

@Composable
private fun ReviewRow(wide: Boolean, tag: String, onClick: () -> Unit, name: String, second: String, left: String, min: String, last: String, color: Color, phoneSub: String) {
    if (wide) BoardTableRow(false, tag, onClick) {
        Text(name, Modifier.weight(2.4f), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(second, Modifier.weight(1.6f), fontSize = 13.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(left, Modifier.weight(0.8f), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = color)
        Text(min, Modifier.weight(0.8f), textAlign = TextAlign.End, fontSize = 13.5.sp, color = AppTheme.extra.muted)
        Text(last, Modifier.weight(1f), textAlign = TextAlign.End, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.primary)
    } else Column(Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(tag)) {
        Divider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(phoneSub, fontSize = 12.5.sp, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (last != "—" && !last.endsWith("›")) { Spacer(Modifier.width(8.dp)); ToneTag(if (last.endsWith("und.")) "Pedir ${last.removeSuffix(" und.")}" else last, BoardTone.BLUE) }
        }
    }
}

@Composable
private fun CategoryBox(rows: List<Pair<String, Long>>, sym: String) {
    if (rows.isEmpty()) return
    val top = rows.maxOf { it.second }.coerceAtLeast(1)
    BoardSurface(Modifier.fillMaxWidth().testTag("inv-categorias")) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Por categoría", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp); Spacer(Modifier.width(8.dp))
                Text("valor a costo", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Spacer(Modifier.height(8.dp))
            rows.forEach { (name, v) ->
                Column(Modifier.padding(vertical = 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Money.whole(v, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    MeterBar(v.toFloat() / top, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun CountsBox(counts: List<com.vitrinapos.db.StockCount>, sym: String) {
    val app = LocalAppState.current
    BoardSurface(Modifier.fillMaxWidth().testTag("inv-conteos")) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("Conteos anteriores", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            counts.take(5).forEachIndexed { i, c ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clickable { app.open(Screen.StockCountDetail(c.id)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Conteo #${c.number} · ${c.products} productos", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(Time.dateTime(c.createdAt) + (if (c.userName.isNotBlank()) " · ${c.userName}" else ""), fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    DiffText(c.diffValue, sym)
                }
            }
        }
    }
}
