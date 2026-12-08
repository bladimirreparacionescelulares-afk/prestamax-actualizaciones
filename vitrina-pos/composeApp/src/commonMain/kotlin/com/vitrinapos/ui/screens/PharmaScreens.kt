@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.DrugInfo
import com.vitrinapos.data.Lots
import com.vitrinapos.data.Money
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Product
import com.vitrinapos.db.ProductLot
import com.vitrinapos.pdf.DocPdf
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.plain
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Farmacia, fase 2 (1.73): ficha del medicamento, equivalentes por principio activo, lotes con su vencimiento
 * (se vende primero el que vence antes) y la pantalla de Vencimientos.
 */

private val Blue: Color @Composable get() = if (AppTheme.extra.isDark) Color(0xFF8AB4F8) else Color(0xFF1E63C6)
private val Orange: Color @Composable get() = if (AppTheme.extra.isDark) Color(0xFFFFB38A) else Color(0xFFB0440F)

/** "mar 2028" */
internal fun monthYear(ms: Long) = Time.shortDate(ms).substringAfter(' ') + " " + Time.local(ms).year

/** Color según lo que falta: vencido rojo, 30 días naranja, lo demás gris. */
@Composable
internal fun expiryColor(expiresAt: Long): Color {
    val d = Lots.daysLeft(expiresAt)
    return when {
        d < 0 -> AppTheme.extra.danger
        d <= Lots.SOON_DAYS -> AppTheme.extra.warn
        else -> AppTheme.extra.muted
    }
}

/** "vence mar 2028" o, si está cerca, "vence 2 ene 2027 · en 25 días". */
internal fun expiryText(expiresAt: Long): String {
    val d = Lots.daysLeft(expiresAt)
    return when {
        d < 0 -> "venció ${Time.shortDate(expiresAt)} · ${Lots.whenText(expiresAt)}"
        d <= 90 -> "vence ${Time.shortDate(expiresAt)} ${Time.local(expiresAt).year} · ${Lots.whenText(expiresAt)}"
        else -> "vence ${monthYear(expiresAt)}"
    }
}

// ================= Ficha del medicamento =================

@Composable
internal fun DrugFields(info: DrugInfo, onChange: (DrugInfo) -> Unit) {
    SectionTitle("Medicamento")
    TextInput(info.active, { onChange(info.copy(active = it.take(80))) }, "Principio activo", placeholder = "Losartán potásico")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TextInput(info.strength, { onChange(info.copy(strength = it.take(30))) }, "Concentración", Modifier.weight(1f), placeholder = "50 mg")
        TextInput(info.form, { onChange(info.copy(form = it.take(40))) }, "Forma", Modifier.weight(1f), placeholder = "Tabletas")
    }
    TextInput(info.lab, { onChange(info.copy(lab = it.take(60))) }, "Laboratorio")
    AppCard(onClick = { onChange(info.copy(rx = !info.rx)) }, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lleva receta", fontWeight = FontWeight.SemiBold)
                Text("Se avisa al venderlo", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(info.rx, { onChange(info.copy(rx = it)) })
        }
    }
    // Controlado (1.74): pide la receta al venderlo y queda en el libro.
    val on = info.controlled.isNotEmpty()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, if (on) AppTheme.extra.danger.copy(alpha = 0.4f) else AppTheme.extra.line, RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface).clickable { onChange(info.copy(controlled = if (on) "" else com.vitrinapos.data.Controlled.PSICO, rx = info.rx || !on)) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Medicamento controlado", fontWeight = FontWeight.SemiBold)
                Text("Pide los datos de la receta y queda en el libro de controlados", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(on, { onChange(info.copy(controlled = if (it) com.vitrinapos.data.Controlled.PSICO else "", rx = info.rx || it)) })
        }
        if (on) Row(Modifier.padding(top = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.vitrinapos.data.Controlled.all.forEach { c ->
                com.vitrinapos.ui.components.FlatFilterChip(selected = info.controlled == c, onClick = { onChange(info.copy(controlled = c)) },
                    label = { Text(com.vitrinapos.data.Controlled.label(c), fontSize = 12.5.sp) }, shape = RoundedCornerShape(10.dp))
            }
        }
    }
    if (on) Text("Al venderlo, la caja pide paciente, médico con su exequátur y el número de receta. Sin esos datos no deja cobrar.",
        fontSize = 12.5.sp, color = Blue, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Blue.copy(alpha = 0.12f)).padding(10.dp))
}

@Composable
private fun SectionTitle(text: String, action: String? = null, onAction: (() -> Unit)? = null) =
    com.vitrinapos.ui.components.SectionTitle(text, action = action, onAction = onAction)

/** Lotes del producto en esta sucursal, con el que se vende primero marcado. */
@Composable
internal fun ProductLotsSection(product: Product) {
    val app = LocalAppState.current
    val all by remember { app.repo.lotsFlow() }.collectAsState(emptyList())
    val lots = all.filter { it.productId == product.id && it.branchId == app.repo.branchId }
    var edit by remember { mutableStateOf<ProductLot?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<ProductLot?>(null) }
    val canEdit = app.can(com.vitrinapos.data.Permission.ADJUST_STOCK) || app.can(com.vitrinapos.data.Permission.PURCHASES)
    SectionTitle("Lotes y vencimientos", action = if (canEdit) "＋ Lote" else null, onAction = { adding = true })
    val first = lots.firstOrNull { !Lots.expired(it.expiresAt) }
    val loose = (product.stock - lots.sumOf { it.qty }).coerceAtLeast(0.0)
    AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        if (lots.isEmpty()) Text("Sin lotes todavía. Entran con la compra (lote y vencimiento) o tocando “＋ Lote” para la existencia que ya tienes.",
            fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 10.dp))
        lots.forEachIndexed { i, l ->
            if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.fillMaxWidth().clickable(enabled = canEdit) { edit = l }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.lot, fontWeight = FontWeight.Bold)
                    Text(expiryText(l.expiresAt), fontSize = 12.5.sp, color = expiryColor(l.expiresAt))
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("${l.qty.fmtQty()} ${product.unit}", fontWeight = FontWeight.Bold)
                    if (l.id == first?.id && lots.size > 1) Text("se vende primero", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.warn,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(AppTheme.extra.warnSoft).padding(horizontal = 8.dp, vertical = 2.dp))
                    if (Lots.expired(l.expiresAt)) Text("vencido", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.danger)
                }
            }
        }
        if (loose > 1e-9 && lots.isNotEmpty()) {
            HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.padding(vertical = 9.dp)) {
                Text("Sin lote", Modifier.weight(1f), color = AppTheme.extra.muted)
                Text("${loose.fmtQty()} ${product.unit}", color = AppTheme.extra.muted)
            }
        }
        if (lots.isNotEmpty()) {
            HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.padding(vertical = 9.dp)) {
                Text("En existencia", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${product.stock.fmtQty()} ${product.unit}", fontWeight = FontWeight.Black, fontSize = 16.sp)
            }
        }
    }
    Text("Al vender se descuenta primero el lote que vence antes. La existencia total sigue siendo la suma de los lotes.",
        fontSize = 12.5.sp, color = Blue, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Blue.copy(alpha = 0.12f)).padding(10.dp))
    if (adding || edit != null) LotDialog(product, edit, onDismiss = { adding = false; edit = null }, onRemove = { removing = it; edit = null })
    removing?.let { l -> RemoveLotSheet(l, product) { removing = null } }
}

@Composable
private fun LotDialog(product: Product, lot: ProductLot?, onDismiss: () -> Unit, onRemove: (ProductLot) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var code by remember { mutableStateOf(lot?.lot ?: "") }
    var month by remember { mutableStateOf(lot?.let { Lots.monthText(it.expiresAt) } ?: "") }
    var qty by remember { mutableStateOf(lot?.qty?.fmtQty() ?: "") }
    val exp = Lots.parseMonth(month)
    val q = qty.replace(',', '.').toDoubleOrNull()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (lot == null) "Agregar un lote" else "Lote ${lot.lot}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (lot == null) Text("Para la existencia que ya tienes de ${product.fullName}: no cambia cuántas hay, solo de qué lote son.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                TextInput(code, { code = it.uppercase().take(30) }, "Lote")
                TextInput(month, { month = it.filter { c -> c.isDigit() || c == '/' }.take(7) }, "Vence (mes/año)", placeholder = "03/2028",
                    keyboard = androidx.compose.ui.text.input.KeyboardType.Number, error = if (month.isNotBlank() && exp == null) "Usa mes/año, por ejemplo 03/2028" else null)
                TextInput(qty, { qty = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(9) }, "Unidades", keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal)
                if (lot != null && lot.qty > 0) TextButton(onClick = { onRemove(lot) }) { Text("Sacar del inventario…", color = AppTheme.extra.danger) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        runCatching { app.repo.saveLot(lot?.id, product.id, code, exp ?: return@launch, q ?: return@launch) }
                            .onSuccess { app.toast("Lote guardado"); onDismiss() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                    }
                },
                enabled = code.isNotBlank() && exp != null && (q ?: 0.0) > 0,
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Sacar un lote vencido (o por vencer): merma o devolución al proveedor. */
@Composable
internal fun RemoveLotSheet(lot: ProductLot, product: Product?, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var toSupplier by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf(lot.qty.fmtQty()) }
    val q = qty.replace(',', '.').toDoubleOrNull()
    val sym = app.settings.currencySymbol
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { onDismiss() }, contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 600.dp).clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(MaterialTheme.colorScheme.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(44.dp, 5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
                Text("${product?.fullName ?: ""} · lote ${lot.lot}", fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text("${expiryText(lot.expiresAt).replaceFirstChar { it.uppercase() }} · quedan ${lot.qty.fmtQty()} und · ${Money.format(Math.round(lot.qty * (product?.cost ?: 0)), sym)} al costo",
                    fontSize = 13.sp, color = expiryColor(lot.expiresAt))
                OutChoice("🗑", "Sacar del inventario", "Queda como merma por vencimiento (sale en el reporte de mermas)", !toSupplier, AppTheme.extra.danger) { toSupplier = false }
                OutChoice("↩", "Devolver al proveedor", "Sale del inventario y queda anotado como devolución" + (lot.supplierName.takeIf { it.isNotBlank() }?.let { " a $it" } ?: ""), toSupplier, Blue) { toSupplier = true }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(qty, { qty = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(9) }, "Unidades", Modifier.weight(1f),
                        keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal, error = if ((q ?: 0.0) > lot.qty + 1e-9) "Hay ${lot.qty.fmtQty()}" else null)
                    TextInput(note, { note = it.take(100) }, "Nota", Modifier.weight(2f), placeholder = "Retirado del estante")
                }
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { app.repo.removeLot(lot.id, q ?: 0.0, toSupplier, note) }
                                .onSuccess { app.toast(if (toSupplier) "Devuelto al proveedor" else "Sacado del inventario"); onDismiss() }
                                .onFailure { app.toast(it.message ?: "No se pudo") }
                        }
                    },
                    enabled = (q ?: 0.0) > 0 && (q ?: 0.0) <= lot.qty + 1e-9, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
                ) { Text("Confirmar", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun OutChoice(icon: String, title: String, sub: String, selected: Boolean, color: Color, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) color else AppTheme.extra.line),
        color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) { Text(icon, fontSize = 18.sp, color = color) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold)
                Text(sub, fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
        }
    }
}

// ================= Equivalentes =================

/** Mismo principio activo y concentración (sin acentos ni mayúsculas). */
internal fun equivalents(p: Product, all: List<Product>): List<Product> {
    val a = p.activeIngredient.plain().trim()
    if (a.isEmpty()) return emptyList()
    val st = p.strength.plain().replace(" ", "")
    return all.filter { o -> o.active == 1L && o.activeIngredient.plain().trim() == a && (st.isEmpty() || o.strength.plain().replace(" ", "") == st) }
        .sortedWith(compareBy<Product> { it.id != p.id }.thenBy { it.trackStock == 1L && it.stock <= 0 }.thenBy { it.price })
}

@Composable
internal fun EquivalentsSheet(p: Product, all: List<Product>, onAdd: (Product) -> Unit, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val list = equivalents(p, all)
    val inStock = { o: Product -> o.trackStock == 0L || o.stock > 0 }
    val cheaper = list.filter { it.id != p.id && inStock(it) && it.price < p.price }.minByOrNull { it.price }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { onDismiss() }, contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 600.dp).clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(MaterialTheme.colorScheme.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(44.dp, 5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
                Text("Equivalentes de ${p.fullName}", fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text("Mismo principio activo y concentración: ${listOf(p.activeIngredient, p.strength).filter { it.isNotBlank() }.joinToString(" ")}", fontSize = 13.sp, color = AppTheme.extra.muted)
                if (list.size <= 1) Text("No hay otros productos con el mismo principio activo. Escríbelo en la ficha de cada uno para que aparezcan aquí.", fontSize = 13.sp, color = AppTheme.extra.muted)
                list.forEachIndexed { i, o ->
                    if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                    val ok = inStock(o)
                    Row(Modifier.fillMaxWidth().clickable(enabled = ok) { onAdd(o); onDismiss() }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        com.vitrinapos.ui.components.ProductImage(o.imagePath, o.name, Modifier.size(42.dp), textSize = 14)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(o.fullName, fontWeight = FontWeight.Bold, color = if (ok) Color.Unspecified else AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                Spacer(Modifier.width(6.dp))
                                when {
                                    o.id == p.id -> Chip("el que pidió", Blue)
                                    ok && o.price < p.price -> Chip("ahorra ${Money.plain(p.price - o.price).substringBefore('.')}", AppTheme.extra.ok)
                                }
                            }
                            Text(if (!ok) "Agotado" else listOf(o.lab, "${o.stock.fmtQty()} ${o.unit}").filter { it.isNotBlank() }.joinToString(" · "),
                                fontSize = 12.5.sp, color = if (ok) AppTheme.extra.muted else AppTheme.extra.danger)
                        }
                        Text(Money.plain(o.price), fontWeight = FontWeight.Bold, color = if (ok) Color.Unspecified else AppTheme.extra.muted)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = { onAdd(p); onDismiss() }, enabled = inStock(p), modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("Agregar ${p.name.split(' ').first()}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (cheaper != null) Button(onClick = { onAdd(cheaper); onDismiss() }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("Agregar el genérico", fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center, lineHeight = 17.sp)
                    }
                }
                if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) TextButton(onClick = { onDismiss(); app.open(Screen.ProductForm(p.id)) }, Modifier.fillMaxWidth()) { Text("Editar el producto") }
            }
        }
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.13f)).padding(horizontal = 8.dp, vertical = 2.dp))
}

/** En el carrito: de qué lote sale y si lleva receta. Vacío si no aplica. */
@Composable
internal fun CartPharmaNotes(productId: Long?) {
    val app = LocalAppState.current
    if (!app.pharmaOn(app.settings) || productId == null) return
    val products by app.repo.products.collectAsState()
    val all by remember { app.repo.lotsFlow() }.collectAsState(emptyList())
    val p = products.firstOrNull { it.id == productId } ?: return
    val next = all.firstOrNull { it.productId == productId && it.branchId == app.repo.branchId && !Lots.expired(it.expiresAt) }
    if (next != null) {
        val soon = Lots.daysLeft(next.expiresAt) <= 7
        Text(if (soon) "⚠ El lote ${next.lot} ${Lots.whenText(next.expiresAt).removePrefix("en ").let { if (it.startsWith("vence")) it else "vence en $it" }}"
            else "Lote ${next.lot} · vence ${monthYear(next.expiresAt)}", fontSize = 12.sp, color = if (soon) AppTheme.extra.danger else expiryColor(next.expiresAt).let { if (it == AppTheme.extra.muted) AppTheme.extra.muted else AppTheme.extra.warn })
    }
    if (p.rxRequired == 1L) Text("Lleva receta: pídela antes de entregar", fontSize = 12.sp, color = AppTheme.extra.warn, fontWeight = FontWeight.SemiBold)
}

// ================= Vencimientos =================

internal class ExpiryRow(val lot: ProductLot, val product: Product?) {
    val days = Lots.daysLeft(lot.expiresAt)
    val value = Math.round(lot.qty * (product?.cost ?: 0))
}

/** Aviso de Inicio: vencidos y por vencer en 30 días (al costo). */
@Composable
fun ExpiryHomeCard() {
    val app = LocalAppState.current
    if (!app.pharmaOn(app.settings) || !app.allows(Screen.Expiry)) return
    val all by remember { app.repo.lotsFlow() }.collectAsState(emptyList())
    val products by app.repo.products.collectAsState()
    val byId = products.associateBy { it.id }
    val rows = all.filter { it.branchId == app.repo.branchId }.map { ExpiryRow(it, byId[it.productId]) }
    val expired = rows.filter { it.days < 0 }
    val soon = rows.filter { it.days in 0..Lots.SOON_DAYS.toLong() }
    if (expired.isEmpty() && soon.isEmpty()) return
    val sym = app.settings.currencySymbol
    AppCard(onClick = { app.open(Screen.Expiry) }, color = Orange.copy(alpha = 0.10f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("⚠ Vencimientos", fontWeight = FontWeight.Bold, color = Orange, modifier = Modifier.weight(1f))
            Text("Ver ›", fontWeight = FontWeight.Bold, color = Orange, fontSize = 13.sp)
        }
        Text(
            listOfNotNull(
                expired.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "lote ya vencido" else "lotes ya vencidos"}" },
                soon.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "vence" else "vencen"} en ${Lots.SOON_DAYS} días (${Money.format(soon.sumOf { r -> r.value }, sym)} al costo)" },
            ).joinToString(" y ") + ". Sácalos del estante o devuélvelos al proveedor.",
            fontSize = 13.sp,
        )
    }
}

@Composable
fun ExpiryScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    val all by remember { app.repo.lotsFlow() }.collectAsState(emptyList())
    val products by app.repo.products.collectAsState()
    val byId = products.associateBy { it.id }
    val rows = all.filter { it.branchId == app.repo.branchId }.map { ExpiryRow(it, byId[it.productId]) }.filter { it.days <= 90 }
    val sym = app.settings.currencySymbol
    var tab by remember { mutableStateOf(1) }
    val buckets = listOf(
        "Vencidos" to rows.filter { it.days < 0 },
        "30 días" to rows.filter { it.days in 0..30 },
        "60 días" to rows.filter { it.days in 31..60 },
        "90 días" to rows.filter { it.days in 61..90 },
    )
    val shown = buckets[tab].second
    var removing by remember { mutableStateOf<ExpiryRow?>(null) }
    fun export(pdf: Boolean) {
        val list = rows.sortedBy { it.lot.expiresAt }
        if (list.isEmpty()) { app.toast("No hay lotes por vencer"); return }
        if (pdf) scope.launch { runCatching { app.openPdf(expiryPdf(app, list), "Vencimientos") }.onFailure { app.toast(it.message ?: "No se pudo") } }
        else files.saveAs("Vencimientos ${Time.date(Time.now()).replace('/', '-')}.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", {
            it.write(Sheets.writeXlsx(listOf("Vencimientos" to listOf(listOf("Producto", "Principio activo", "Lote", "Vence", "Días", "Proveedor", "Unidades", "Costo")) +
                list.map { r -> listOf(r.product?.fullName ?: "", r.product?.activeIngredient ?: "", r.lot.lot, Time.date(r.lot.expiresAt), r.days.toString(), r.lot.supplierName,
                    r.lot.qty.fmtQty(), Money.plain(r.value).replace(",", "")) }), numeric = setOf(4, 6, 7), widths = listOf(30, 22, 12, 12, 7, 24, 9, 12)))
        }) { ok -> if (ok) app.toast("Excel guardado") }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Vencimientos", "Lo que se vence y lo que ya venció", onBack = { app.back() }) {
                if (wide) {
                    OutlinedButton(onClick = { export(true) }, shape = RoundedCornerShape(12.dp)) { Text("📄 Lista para el proveedor") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { export(false) }, shape = RoundedCornerShape(12.dp)) { Text("📊 Excel") }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    buckets.forEachIndexed { i, (label, list) ->
                        val color = if (i == 0) AppTheme.extra.danger else if (i == 1) Orange else Color.Unspecified
                        AppCard(Modifier.weight(1f), onClick = { tab = i }, color = if (tab == i) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface) {
                            Text(if (i == 0) "Ya vencidos" else "Vencen en $label", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                            Text(Money.format(list.sumOf { it.value }, sym), fontSize = 22.sp, fontWeight = FontWeight.Black, color = color)
                            Text("${list.size} ${if (list.size == 1) "lote" else "lotes"} · ${list.sumOf { it.lot.qty }.fmtQty()} und", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        }
                    }
                } else {
                    val soon = buckets[1].second
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Color(0xFF8A3B12), Color(0xFFC0582A)))).padding(16.dp)) {
                        Text("Vence en los próximos 30 días", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                        Text(Money.format(soon.sumOf { it.value }, sym), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                        Text("al costo · ${soon.size} ${if (soon.size == 1) "lote" else "lotes"}" + buckets[0].second.size.let { if (it > 0) " · y $it ${if (it == 1) "lote ya vencido" else "lotes ya vencidos"}" else "" },
                            color = Color.White.copy(alpha = 0.85f), fontSize = 12.5.sp)
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        buckets.forEachIndexed { i, (label, list) ->
                            Column(Modifier.clickable { tab = i }.padding(top = 4.dp)) {
                                Text("$label · ${list.size}", fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, color = if (tab == i) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
                                Spacer(Modifier.height(6.dp))
                                Box(Modifier.height(3.dp).width(if (tab == i) 40.dp else 0.dp).background(MaterialTheme.colorScheme.primary))
                            }
                        }
                    }
                }
                if (shown.isEmpty()) EmptyState(Icons.Rounded.EventBusy, if (tab == 0) "Nada vencido" else "Nada vence en ese plazo",
                    if (rows.isEmpty()) "Los lotes entran con la compra (lote y vencimiento) o desde la ficha del producto." else "Revisa las otras pestañas.")
                else AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    if (wide) {
                        val cols = listOf("Producto" to 2f, "Principio activo" to 1.6f, "Lote" to 0.9f, "Vence" to 1.4f, "Proveedor" to 1.6f, "Und" to 0.6f, "Costo" to 0.9f, "" to 0.7f)
                        Row(Modifier.padding(vertical = 8.dp)) { cols.forEachIndexed { i, (t, w) -> Text(t, Modifier.weight(w), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (i in 5..7) TextAlign.End else null) } }
                        HorizontalDivider(color = AppTheme.extra.line)
                        shown.forEachIndexed { i, r ->
                            if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                            Row(Modifier.fillMaxWidth().clickable { removing = r }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(r.product?.fullName ?: "", Modifier.weight(2f), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOf(r.product?.activeIngredient ?: "", r.product?.strength ?: "").filter { it.isNotBlank() }.joinToString(" "), Modifier.weight(1.6f), fontSize = 13.sp, maxLines = 1)
                                Text(r.lot.lot, Modifier.weight(0.9f), fontSize = 13.sp)
                                Text("${Time.shortDate(r.lot.expiresAt)} · ${Lots.whenText(r.lot.expiresAt).replace("venció ", "")}", Modifier.weight(1.4f), fontSize = 13.sp, color = if (r.days <= 7) AppTheme.extra.danger else expiryColor(r.lot.expiresAt), maxLines = 1)
                                Text(r.lot.supplierName, Modifier.weight(1.6f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(r.lot.qty.fmtQty(), Modifier.weight(0.6f), fontSize = 13.sp, textAlign = TextAlign.End)
                                Text(Money.plain(r.value), Modifier.weight(0.9f), fontSize = 13.sp, textAlign = TextAlign.End)
                                Text("Sacar ›", Modifier.weight(0.7f), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.End)
                            }
                        }
                    } else shown.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider(color = AppTheme.extra.line, modifier = Modifier.padding(vertical = 0.dp))
                        Row(Modifier.fillMaxWidth().clickable { removing = r }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.product?.fullName ?: "", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Lote ${r.lot.lot} · ${r.lot.qty.fmtQty()} und", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                Text(expiryText(r.lot.expiresAt), fontSize = 12.5.sp, color = if (r.days <= 7) AppTheme.extra.danger else expiryColor(r.lot.expiresAt))
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(Money.plain(r.value), fontWeight = FontWeight.Bold)
                                Text("al costo", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                        }
                    }
                }
                if (!wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { export(true) }, Modifier.weight(1.3f).height(48.dp), shape = RoundedCornerShape(14.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Text("📄 Para el proveedor", maxLines = 1) }
                    OutlinedButton(onClick = { export(false) }, Modifier.weight(0.7f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("📊 Excel", maxLines = 1) }
                }
            }
        }
    }
    removing?.let { r -> RemoveLotSheet(r.lot, r.product) { removing = null } }
}

/** Lista de vencimientos en PDF (para el proveedor o para revisar el estante). */
internal suspend fun expiryPdf(app: AppState, rows: List<ExpiryRow>): java.io.File {
    val s = app.settingsNow
    val doc = DocPdf.Doc(
        title = "LOTES POR VENCER", number = Time.date(Time.now()), shortTitle = "Vencimientos",
        partyLabel = "SUCURSAL", partyName = app.repo.branchById(app.repo.branchId)?.name ?: s.businessName, partyLines = emptyList(),
        meta = listOf(Triple("Lotes", rows.size.toString(), false), Triple("Hasta", "90 días", false)),
        rows = rows.map { r ->
            DocPdf.Row(r.lot.lot, "${r.product?.fullName ?: ""} · vence ${Time.date(r.lot.expiresAt)} (${Lots.whenText(r.lot.expiresAt)})" +
                (r.lot.supplierName.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), r.lot.qty, r.product?.cost ?: 0, r.value, exempt = true)
        },
        amounts = listOf(DocPdf.Amount("Unidades", rows.sumOf { it.lot.qty }.fmtQty())),
        total = Money.format(rows.sumOf { it.value }, s.currencySymbol),
        notesTitle = "Nota", notes = "Montos al costo. Los vencidos se sacan del estante y se devuelven al proveedor o se anotan como merma.",
        thanks = "",
    )
    return withContext(app.platform.io) {
        val file = java.io.File(app.repo.docsDir, "Vencimientos.pdf")
        app.platform.writePdf(file) { c -> DocPdf.draw(c, s, app.repo.imageFile(s.logoPath), doc) }
        file
    }
}
