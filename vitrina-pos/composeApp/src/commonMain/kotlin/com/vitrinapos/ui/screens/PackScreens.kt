package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import com.vitrinapos.data.Scale
import com.vitrinapos.data.sellPrice
import com.vitrinapos.data.Units
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.SheetTitle
import kotlin.math.abs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.parseQty
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Presentaciones y ofertas por cantidad (2.9a) =================

/**
 * "Cómo se vende" en la ficha del producto: la unidad, las presentaciones (funda, caja…) con su código,
 * y las ofertas por cantidad que el carrito aplica solas. Con el [unitCost] (costo de una unidad) avisa en rojo la
 * presentación u oferta que se vende por debajo del costo (no impide guardar).
 */
@Composable
fun PacksEditor(packs: SnapshotStateList<Pack>, unitPrice: Long?, unit: String, stock: Double?, sym: String, error: String?, unitCost: Long? = null, title: String? = "Cómo se vende") {
    title?.let { SectionTitle(it) }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // La unidad (su precio es el de arriba).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tag("Unidad", MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(10.dp))
                Text(com.vitrinapos.data.Units.count(1.0, unit), color = AppTheme.extra.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(Money.format(unitPrice ?: 0, sym), fontWeight = FontWeight.Bold)
            }
            packs.forEachIndexed { i, k ->
                Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                if (k.deal) DealRow(k, unitPrice, unitCost, sym, { packs[i] = it }) { packs.removeAt(i) }
                else PresentationRow(k, unitPrice, unitCost, sym, { packs[i] = it }) { packs.removeAt(i) }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.5.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { packs.add(Pack(name = "", qty = 12.0, price = 0)) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Presentación", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = {
                    val next = ((packs.filter { it.deal }.maxOfOrNull { it.qty } ?: 1.0) * 2).coerceAtLeast(2.0)
                    packs.add(Pack(qty = next, price = 0, deal = true))
                }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Oferta", maxLines = 1, softWrap = false)
                }
            }
            // Ejemplo con números de verdad para que se entienda.
            val deals = packs.filter { it.deal && it.price > 0 && it.qty >= 2 }
            val p = unitPrice ?: 0
            val lines = buildList {
                if (deals.isNotEmpty() && p > 0) {
                    val n = (deals.maxOf { it.qty } + deals.minOf { it.qty } + 1).toInt()
                    val (split, loose) = Packs.bestSplit(n.toDouble(), p, deals)
                    val parts = split.map { (d, c) -> (if (c > 1) "$c × " else "") + "${d.qty.fmtQty()} por ${Money.format(d.price, sym)}" } +
                        (if (loose > 0) listOf("${loose.fmtQty()} × ${Money.format(p, sym)}") else emptyList())
                    add("Las ofertas se aplican solas: si se venden $n, el carrito cobra ${parts.joinToString(" + ")} = ${Money.format(Packs.bestPrice(n.toDouble(), p, deals), sym)} (siempre lo más barato para el cliente).")
                }
                packs.filter { !it.deal && it.qty >= 2 }.maxByOrNull { it.qty }?.let { big ->
                    val nm = big.name.ifBlank { "presentación" }.lowercase()
                    add("Al escanear el código de la $nm se venden ${big.qty.fmtQty()} de una vez; al comprar una $nm entran ${big.qty.fmtQty()}.")
                    // 100 sueltas se cobran solas al precio de la funda (si sale más barato que sueltas).
                    if (p > 0 && big.price > 0 && big.price < Packs.bestPrice(big.qty, p, deals))
                        add("Si se venden ${big.qty.fmtQty()} sueltas, el carrito cobra solo el precio de la $nm: ${Money.format(big.price, sym)}.")
                }
            }
            lines.forEach { Text(it, fontSize = 12.5.sp, color = AppTheme.extra.muted) }
        }
    }
}

@Composable
private fun Tag(text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp))
}

@Composable
private fun DealRow(k: Pack, unitPrice: Long?, unitCost: Long?, sym: String, onChange: (Pack) -> Unit, onRemove: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("Oferta", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(8.dp))
            Text("Se aplica sola en el carrito", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, "Quitar", tint = AppTheme.extra.muted) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            QtyInput(k.qty, { onChange(k.copy(qty = it ?: 0.0)) }, "Cuántas", Modifier.weight(1f))
            Text("por", color = AppTheme.extra.muted)
            MoneyInput(k.price.takeIf { it > 0 }, { onChange(k.copy(price = it ?: 0)) }, "Precio", Modifier.weight(1.3f))
        }
        saving(k, unitPrice, sym)?.let { Text(it, fontSize = 12.sp, color = AppTheme.extra.ok) }
        Packs.lossText(k, unitCost, sym)?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.danger, modifier = Modifier.testTag("bajo-costo")) }
    }
}

@Composable
private fun PresentationRow(k: Pack, unitPrice: Long?, unitCost: Long?, sym: String, onChange: (Pack) -> Unit, onRemove: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("Presentación", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(8.dp))
            Text("Tiene su precio y su código", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, "Quitar", tint = AppTheme.extra.muted) }
        }
        BoxWithConstraints {
            val wide = maxWidth > 560.dp
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextInput(k.name, { onChange(k.copy(name = it.take(30))) }, "Nombre", Modifier.weight(1.2f), placeholder = "Funda, caja, fardo…")
                QtyInput(k.qty, { onChange(k.copy(qty = it ?: 0.0)) }, "Trae", Modifier.weight(0.8f))
                MoneyInput(k.price.takeIf { it > 0 }, { onChange(k.copy(price = it ?: 0)) }, "Precio", Modifier.weight(1f))
                TextInput(k.code, { onChange(k.copy(code = it.trim().take(40))) }, "Código (opcional)", Modifier.weight(1.4f))
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(k.name, { onChange(k.copy(name = it.take(30))) }, "Nombre", Modifier.weight(1.3f), placeholder = "Funda, caja…")
                    QtyInput(k.qty, { onChange(k.copy(qty = it ?: 0.0)) }, "Trae", Modifier.weight(0.7f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MoneyInput(k.price.takeIf { it > 0 }, { onChange(k.copy(price = it ?: 0)) }, "Precio", Modifier.weight(1f))
                    TextInput(k.code, { onChange(k.copy(code = it.trim().take(40))) }, "Código (opcional)", Modifier.weight(1.2f))
                }
            }
        }
        saving(k, unitPrice, sym)?.let { Text(it, fontSize = 12.sp, color = AppTheme.extra.ok) }
        Packs.lossText(k, unitCost, sym)?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.danger, modifier = Modifier.testTag("bajo-costo")) }
    }
}

/** "Sale a RD$2.50 c/u · ahorra RD$1.00" para ver si la oferta tiene sentido. */
private fun saving(k: Pack, unitPrice: Long?, sym: String): String? {
    val p = unitPrice ?: return null
    if (k.qty < 2 || k.price <= 0 || p <= 0) return null
    val each = k.price / k.qty
    val save = p * k.qty - k.price
    return if (save > 0) "Sale a ${Money.format(Math.round(each), sym)} c/u · ahorra ${Money.format(Math.round(save), sym)}"
    else "Sale a ${Money.format(Math.round(each), sym)} c/u (no es más barato que por unidad)"
}

// ---------- Vender rápido ----------

/**
 * "Vender rápido": cómo se vende (unidad, una oferta o una presentación) y cuántas. Ventana pequeña al centro en la
 * computadora y hoja de abajo en el celular. [initial] = la cantidad con que abre (con "20*" en el buscador).
 */
@Composable
fun PackPickerDialog(productId: Long, initial: Double? = null, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val p = products.firstOrNull { it.id == productId } ?: return onDismiss()
    AdaptiveSheet(onDismiss, width = 460.dp, maxHeight = 680.dp, tag = "ventana-vender-rapido") { phone ->
        PackPickerContent(p, phone, initial, onDismiss)
    }
}

/**
 * Lo que va en la ventana: encabezado, opciones, la cantidad grande con − y +, los atajos, la cuenta y "Agregar".
 * Si no cabe (celular bajito o con el teclado abierto), lo del medio se desplaza; el título y "Agregar" quedan fijos.
 */
@Composable
fun PackPickerContent(p: Product, phone: Boolean = false, initial: Double? = null, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val all = Packs.of(p)
    val deals = all.filter { it.deal }
    val weighed = Scale.isWeight(p.unit)
    // null = por unidad (con las ofertas solas).
    var chosen by remember { mutableStateOf<Pack?>(null) }
    val start = (initial ?: 1.0).fmtQty()
    var count by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val n = parseQty(count.text) ?: 0.0
    // Por unidad, por funda o por oferta se cuenta entero; lo pesado (y las medidas) admite decimales.
    val decimals = chosen == null && (weighed || !Units.isCount(p.unit))
    val whole = decimals || abs(n - Math.round(n)) < 1e-9
    val total = when {
        chosen == null && weighed -> Math.round(n * p.sellPrice)
        chosen == null -> Packs.bestPrice(n, p.sellPrice, all)
        else -> Math.round(chosen!!.price * n)
    }
    val units = n * (chosen?.qty ?: 1.0)
    val left = app.stockLimit(p.id)?.let { (it - app.qtyInCart(p.id)).coerceAtLeast(0.0) }
    val over = left != null && units > left + 1e-9
    val ok = n > 0 && whole && !over
    val focus = remember { FocusRequester() }
    val keyboard = remember { app.platform.hasHardwareKeyboard() }
    LaunchedEffect(Unit) { if (keyboard) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } } }
    fun setN(x: Double) { val t = x.fmtQty(); count = TextFieldValue(t, TextRange(t.length)) }
    fun add() {
        if (!ok) return
        val done = when {
            chosen != null -> app.addPack(p, chosen!!, n)
            // Lo pesado escrito a mano: su propia línea, como al pesar.
            weighed && app.weighsLive(p) -> app.addWeighed(p, n, fromScale = false).also { if (it) { onDismiss(); return } }
            else -> app.addToCart(p, n)
        }
        if (done) { app.added("Agregado: ${n.fmtQty()} × ${p.fullName}"); onDismiss() }
    }
    val unitWord = Units.label(p.unit)
    Column(Modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { add(); true } else false }) {
        SheetTitle(p.fullName, onDismiss, subtitle = if (p.trackStock == 1L) "Hay " + (Packs.stockText(p) ?: Units.count(p.stock, p.unit)) else null)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).testTag("vender-cuerpo")) {
            // Las opciones, en tarjetas de tres en fila.
            val options = listOf<Pack?>(null) + deals + all.filter { !it.deal }
            // En el celular, más apretado (que quepa sin desplazar en casi todos).
            Column(Modifier.padding(top = if (phone) 8.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { k ->
                            val on = chosen == k
                            Surface(onClick = { chosen = k; if (k != null && !whole) setN(Math.max(1.0, Math.floor(n))) }, modifier = Modifier.weight(1f).testTag("opcion-" + (k?.label() ?: "unidad")),
                                shape = RoundedCornerShape(14.dp),
                                color = if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.5.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line)) {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = if (phone) 5.dp else 8.dp)) {
                                    Text(when { k == null -> unitWord; k.deal -> "${k.qty.fmtQty()} por"; else -> "${k.name.ifBlank { "Paquete" }} (${k.qty.fmtQty()})" },
                                        fontSize = if (phone) 11.5.sp else 12.sp, lineHeight = 15.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Money.format(k?.price ?: p.sellPrice, if (phone) "" else sym), fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 14.sp else 15.sp, lineHeight = 18.sp, maxLines = 1)
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            // La cantidad grande con − y +.
            Row(Modifier.fillMaxWidth().padding(top = if (phone) 10.dp else 14.dp, bottom = if (phone) 6.dp else 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                StepButton("–", "Menos", phone) { if (n - 1 > 0) setN(n - 1) else if (decimals && n > 0.5) setN(0.5) }
                Spacer(Modifier.width(14.dp))
                BasicTextField(
                    count, { v -> count = v.copy(text = v.text.filter { c -> c.isDigit() || c == '.' || c == ',' }.replace(',', '.').take(7)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    textStyle = TextStyle(fontSize = if (phone) 30.sp else 34.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.width(110.dp).focusRequester(focus).testTag("vender-cantidad"),
                    decorationBox = { inner ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            inner()
                            Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.primary))
                        }
                    },
                )
                Spacer(Modifier.width(14.dp))
                StepButton("+", "Más", phone) { setN(Math.floor(n + 1e-9) + 1) }
            }
            // Atajos: 5, 10, 20, 50 (y 100 en la computadora); lo pesado, en libras o kilos.
            val quick = if (decimals && weighed) listOf(0.5, 1.0, 2.0, 5.0, 10.0) else listOf(5.0, 10.0, 20.0, 50.0, 100.0)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
                quick.take(if (phone) 4 else 5).forEach { q ->
                    val on = abs(n - q) < 1e-9
                    Text(q.fmtQty(), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 44.dp).clip(RoundedCornerShape(99.dp))
                            .background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                            .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(99.dp))
                            .clickable { setN(q) }.padding(horizontal = 12.dp, vertical = 7.dp).testTag("atajo-${q.fmtQty()}"))
                }
            }
            // La cuenta: "20 con la oferta 3 por RD$5 (18) + 2 sueltas = RD$35.00".
            Text(summary(p, chosen, n, total, sym), fontSize = 13.5.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(top = if (phone) 10.dp else 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 12.dp, vertical = if (phone) 7.dp else 9.dp).testTag("vender-cuenta"))
        }
        val problem = when {
            n > 0 && !whole -> "Se vende por ${unitWord.lowercase()}: sin decimales"
            over -> if ((left ?: 0.0) <= 0) "${p.name}: no hay existencias. ${app.noStockHelp()}" else "Solo quedan ${Units.count(left ?: 0.0, p.unit)}"
            chosen != null && !chosen!!.deal -> "Salen ${Units.count(units, p.unit)} del inventario."
            else -> null
        }
        problem?.let { Text(it, fontSize = 12.5.sp, color = if (over || !whole) AppTheme.extra.danger else AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp)) }
        Button(enabled = ok, onClick = { add() }, shape = RoundedCornerShape(14.dp), modifier = Modifier.padding(top = if (phone) 10.dp else 12.dp).fillMaxWidth().height(52.dp).testTag("vender-agregar")) {
            Text("Agregar ${n.fmtQty()} · ${Money.format(total, sym)}", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1)
        }
    }
}

@Composable
private fun StepButton(text: String, label: String, phone: Boolean = false, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.5.dp, AppTheme.extra.line), color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.size(if (phone) 42.dp else 46.dp).semantics { contentDescription = label }) {
        Box(contentAlignment = Alignment.Center) { Text(text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary) }
    }
}

/** La cuenta de "Vender rápido", con lo que importa en negrita. */
internal fun summary(p: Product, chosen: Pack?, n: Double, total: Long, sym: String): AnnotatedString = buildAnnotatedString {
    fun bold(t: String) = withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(t) }
    val money = Money.format(total, sym)
    when {
        n <= 0 -> append("Escribe cuántas.")
        chosen != null && chosen.deal -> {
            append("${n.fmtQty()} ${if (n == 1.0) "vez" else "veces"} la oferta "); bold("${chosen.qty.fmtQty()} por ${Money.format(chosen.price, sym)}")
            append(" (${Units.count(n * chosen.qty, p.unit)}) = "); bold(money)
        }
        chosen != null -> {
            val nm = chosen.name.ifBlank { "paquete" }.lowercase()
            append("${n.fmtQty()} ${Units.word(nm, n)} (${Units.count(n * chosen.qty, p.unit)}) = "); bold(money)
        }
        else -> {
            // Con la funda dentro (100 sueltas = 1 funda): "103 unidades = 1 funda (RD$145.00) + 1 × (3 por RD$5.00) = RD$150.00".
            Packs.splitParts(p, n, sym)?.let { parts ->
                append(Units.count(n, p.unit) + " = ")
                parts.forEachIndexed { i, t -> if (i > 0) append(" + "); bold(t) }
                if (parts.size > 1) { append(" = "); bold(money) }
                return@buildAnnotatedString
            }
            val (split, loose) = if (Scale.isWeight(p.unit)) emptyList<Pair<Pack, Int>>() to n else Packs.bestSplit(n, p.sellPrice, Packs.deals(p))
            if (split.isEmpty()) { append(Units.count(n, p.unit)); append(" × ${Money.format(p.sellPrice, sym)} = "); bold(money) }
            else {
                // "20 con la oferta 3 por RD$5 (18) + 2 sueltas = RD$35.00": cuántas entran en cada oferta y cuántas
                // quedan al precio normal (lo mismo que reparte el carrito).
                fun short(v: Long) = Money.format(v, sym).removeSuffix(".00")
                append(n.fmtQty())
                append(if (split.size == 1) " con la oferta " else " con las ofertas ")
                split.forEachIndexed { i, (k, c) ->
                    if (i > 0) append(" y ")
                    if (split.size > 1 && c > 1) append("$c × ")
                    bold("${k.qty.fmtQty()} por ${short(k.price)}")
                    val inDeal = k.qty * c
                    if (split.size > 1 || abs(inDeal - n) > 1e-9) append(" (${inDeal.fmtQty()})")
                }
                if (loose > 1e-9) append(" + " + if (Units.isCount(p.unit)) "${loose.fmtQty()} ${if (abs(loose - 1.0) < 1e-9) "suelta" else "sueltas"}" else Units.count(loose, p.unit))
                append(" = "); bold(money)
            }
        }
    }
}
