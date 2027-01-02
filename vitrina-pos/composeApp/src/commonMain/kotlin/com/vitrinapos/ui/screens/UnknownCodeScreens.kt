package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CodeLink
import com.vitrinapos.data.sellPrice
import com.vitrinapos.data.Money
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.Units
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.Permission
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.SheetTitle
import com.vitrinapos.ui.components.fieldColors
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.typingField
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.TouchLazyColumn

/**
 * El producto elegido en "No conozco este código" entra a la venta como si se hubiera escaneado. Con [save] (y permiso
 * para editar productos) el código queda guardado en él primero, por una operación como todo: la próxima vez entra directo.
 */
fun AppState.sellUnknownCode(code: String, p: Product, save: Boolean) {
    unknownCode = null
    if (!save || !can(Permission.CATALOG_EDIT)) {
        addScanned(p, note = if (can(Permission.CATALOG_EDIT)) null else "Pídele a un administrador que le ponga el código")
        return
    }
    scope.launch {
        val error = runCatching { repo.addProductCode(p.id, code) }.exceptionOrNull()
        if (error == null) addScanned(p, note = "código guardado")
        else { addScanned(p); toast(error.message ?: "No se pudo guardar el código") }
    }
}

/**
 * Lo mismo con una presentación: elegiste "Funda (100)" en "¿Es el código de…?". Con [save] (y permiso) el código queda en
 * esa presentación (cambia el que tenía) y la funda entra completa; la próxima vez el código vende la funda.
 */
fun AppState.sellUnknownPack(code: String, p: Product, k: Pack, save: Boolean) {
    unknownCode = null
    if (!save || !can(Permission.CATALOG_EDIT)) {
        addScannedPack(p, k, note = if (can(Permission.CATALOG_EDIT)) null else "Pídele a un administrador que le ponga el código")
        return
    }
    scope.launch {
        val error = runCatching { repo.addProductCode(p.id, code, k) }.exceptionOrNull()
        if (error == null) addScannedPack(p, k, note = "código guardado")
        else { addScannedPack(p, k); toast(error.message ?: "No se pudo guardar el código") }
    }
}

/**
 * "No conozco este código": se escaneó (o se escribió) un código que no es de ningún producto. Se elige cuál es y queda
 * guardado. Ventana de 460 dp en la computadora; hoja de abajo en el celular. Primero los productos que no tienen código de
 * barras; los que ya tienen otro dicen "ya tiene código" y, al elegirlos, se pregunta antes de agregarle el nuevo.
 * Si el producto tiene presentaciones (la funda de 100), antes se pregunta "¿Es el código de…?": la unidad o la funda.
 * [askFirst]: abre ya en esa pregunta (para las capturas); [whichFirst]: abre ya en "¿Es el código de…?".
 */
@Composable
fun UnknownCodeDialog(code: String, askFirst: Product? = null, whichFirst: Product? = null) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val canSave = app.can(Permission.CATALOG_EDIT)
    val sym = app.settings.currencySymbol
    var q by remember(code) { mutableStateOf("") }
    // El producto que ya tiene otro código: se pregunta antes de agregarle este.
    var ask by remember(code) { mutableStateOf(askFirst) }
    // El producto con presentaciones: ¿el código es de la unidad o de la funda?
    var which by remember(code) { mutableStateOf(whichFirst) }
    // La presentación que ya tiene otro código: se pregunta antes de cambiárselo.
    var askPack by remember(code) { mutableStateOf<Pair<Product, Pack>?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = remember { app.platform.hasHardwareKeyboard() }
    val shown = remember(products, q) { CodeLink.candidates(products) { it.matches(q) } }
    fun close() { app.unknownCode = null }
    fun pickUnit(p: Product) {
        if (canSave && !CodeLink.noBarcode(p)) ask = p else app.sellUnknownCode(code, p, save = canSave)
    }
    fun pick(p: Product) {
        if (p.serialized != 1L && p.packs.isNotEmpty() && Packs.presentations(p).isNotEmpty()) which = p else pickUnit(p)
    }
    fun pickPack(p: Product, k: Pack) {
        if (canSave && k.code.isNotBlank()) askPack = p to k else app.sellUnknownPack(code, p, k, save = canSave)
    }
    AdaptiveSheet(::close, width = 460.dp, maxHeight = 640.dp, tag = "ventana-codigo-desconocido") { phone ->
        val ap = askPack
        if (ap != null) {
            val (p, k) = ap
            val nm = k.name.trim().lowercase().ifBlank { "presentación" }
            SheetTitle("Ya tiene otro código", { askPack = null })
            Spacer(Modifier.height(12.dp))
            ProductLine(p, sym, note = null, label = k.label(), price = k.price)
            Spacer(Modifier.height(12.dp))
            Text("La $nm ya tiene el código ${k.code}. ¿Se lo cambio por el nuevo? El código de antes deja de vender la $nm.",
                fontSize = 14.5.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(6.dp))
            CodePill(code)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { app.sellUnknownPack(code, p, k, save = false) }, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(50.dp).testTag("codigo-solo-vender")) { Text("Solo venderla", fontWeight = FontWeight.Bold, maxLines = 1) }
                Button(onClick = { app.sellUnknownPack(code, p, k, save = true) }, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(50.dp).testTag("codigo-cambiar")) { Text("Cambiar código", fontWeight = FontWeight.ExtraBold, maxLines = 1) }
            }
            return@AdaptiveSheet
        }
        val w = which
        if (w != null && ask == null) {
            SheetTitle("¿Es el código de…?", { which = null })
            CodePill(code, Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(10.dp))
            Text(if (canSave) "${w.fullName} se vende suelto y en presentación. Elige de cuál es el código: así, al escanearlo, se vende eso."
                else "${w.fullName} se vende suelto y en presentación. Elige cuál vas a vender.",
                fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(10.dp))
            val options = listOf<Pack?>(null) + Packs.presentations(w)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).testTag("codigo-de-lista")) {
                options.forEachIndexed { i, k ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                    val note = when {
                        k == null -> if (canSave && !CodeLink.noBarcode(w)) "1 ${Units.label(w.unit).lowercase()} · ya tiene código" else "1 ${Units.label(w.unit).lowercase()}"
                        canSave && k.code.isNotBlank() -> "Trae ${k.qty.fmtQty()} · ya tiene código"
                        else -> "Trae ${k.qty.fmtQty()}"
                    }
                    ProductLine(w, sym, note = note, label = if (k == null) "La unidad" else k.label(), price = k?.price ?: w.price,
                        modifier = Modifier.clickable { if (k == null) pickUnit(w) else pickPack(w, k) }.padding(horizontal = 12.dp, vertical = 9.dp)
                            .testTag("codigo-de-" + (k?.label() ?: "unidad")))
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { which = null }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("← Otro producto", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = ::close, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(46.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
            }
            return@AdaptiveSheet
        }
        val a = ask
        if (a != null) {
            SheetTitle("Ya tiene otro código", { ask = null })
            Spacer(Modifier.height(12.dp))
            ProductLine(a, sym, note = null)
            Spacer(Modifier.height(12.dp))
            Text("Este producto ya tiene el código ${CodeLink.barcodeOf(a) ?: a.code}. ¿Le agrego también el nuevo? Así los dos sirven.",
                fontSize = 14.5.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(6.dp))
            CodePill(code)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { app.sellUnknownCode(code, a, save = false) }, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(50.dp).testTag("codigo-solo-vender")) { Text("Solo venderlo", fontWeight = FontWeight.Bold, maxLines = 1) }
                Button(onClick = { app.sellUnknownCode(code, a, save = true) }, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(50.dp).testTag("codigo-agregar")) { Text("Agregar código", fontWeight = FontWeight.ExtraBold, maxLines = 1) }
            }
            return@AdaptiveSheet
        }
        SheetTitle("No conozco este código", ::close)
        CodePill(code, Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(10.dp))
        Text(if (canSave) "¿Cuál de tus productos es? Lo eliges una vez y queda guardado." else "¿Cuál de tus productos es? Lo vendes ahora; pídele a un administrador que le ponga el código.",
            fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(10.dp))
        LaunchedEffect(Unit) { if (keyboard) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } } }
        fun enter() { if (q.isNotBlank()) shown.firstOrNull()?.let(::pick) }
        OutlinedTextField(
            q, { q = it.take(60) }, singleLine = true, placeholder = { Text("Buscar por nombre") },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = AppTheme.extra.muted) },
            shape = RoundedCornerShape(14.dp), colors = fieldColors(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { enter() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).typingField().testTag("codigo-buscar")
                .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { enter(); true } else false },
        )
        Spacer(Modifier.height(8.dp))
        if (shown.isEmpty()) {
            Text(if (products.isEmpty()) "Aún no tienes productos." else "No hay ninguno con ese nombre.",
                fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 12.dp))
        } else {
            TouchLazyColumn(
                Modifier.fillMaxWidth().then(if (phone) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 320.dp))
                    .clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).testTag("codigo-lista"),
            ) {
                itemsIndexed(shown, key = { _, p -> p.id }) { i, p ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                    ProductLine(p, sym, note = if (!canSave || CodeLink.noBarcode(p)) null else "ya tiene código",
                        modifier = Modifier.clickable { pick(p) }.padding(horizontal = 12.dp, vertical = 9.dp).testTag("codigo-producto-${p.id}"))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (canSave) TextButton(onClick = { close(); app.open(Screen.ProductForm(presetCode = code)) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("+ Crear producto nuevo", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = ::close, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(46.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
        }
    }
}

/** El código en letra de máquina, en su cajita. */
@Composable
private fun CodePill(code: String, modifier: Modifier = Modifier) {
    Text(code, fontFamily = FontFamily.Monospace, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
            .padding(horizontal = 10.dp, vertical = 4.dp).testTag("codigo-desconocido"))
}

/**
 * Un producto de la lista: foto, nombre, precio y, si ya tiene otro código, la nota en gris. [label] y [price]: en
 * "¿Es el código de…?", la unidad o la presentación ("Funda (100)") con su precio.
 */
@Composable
private fun ProductLine(p: Product, sym: String, note: String?, modifier: Modifier = Modifier, label: String = p.fullName, price: Long = p.sellPrice) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ProductImage(p.imagePath, p.name, Modifier.size(38.dp), shape = RoundedCornerShape(10.dp), maxSide = 120, textSize = 13)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Text(if (price > 0) Money.format(price, sym) else "Sin precio", fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
            color = if (price > 0) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted, maxLines = 1)
    }
}

