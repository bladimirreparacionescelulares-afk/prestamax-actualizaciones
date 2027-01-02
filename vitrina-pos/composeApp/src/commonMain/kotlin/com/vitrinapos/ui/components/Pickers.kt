package com.vitrinapos.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.PickSearch
import com.vitrinapos.data.Units
import com.vitrinapos.ui.theme.AppTheme

/**
 * Ventana pequeña al centro en la computadora y hoja que sube desde abajo en el celular (con su rayita para agarrar).
 * [width] y [maxHeight]: el tamaño de la ventana en la computadora. [phoneHeight]: la parte de la pantalla que ocupa la hoja
 * en el celular (null = lo que necesite, hasta el 90 %). Esc o tocar fuera la cierran.
 *
 * En el celular la hoja respeta la barra de estado, la barra de gestos y el teclado ([sheetInsets]): el fondo llega hasta
 * abajo, pero lo de adentro queda encima de la barra, y con el teclado abierto la hoja entera sube por encima de él.
 * Si lo de adentro no cabe, se encoge lo que lleva `Modifier.weight(1f, fill = false)` (con su desplazamiento), y lo que
 * va después (el botón) se ve siempre completo.
 */
@Composable
fun AdaptiveSheet(
    onDismiss: () -> Unit,
    width: Dp = 440.dp,
    maxHeight: Dp = 560.dp,
    phoneHeight: Float? = null,
    tag: String? = null,
    content: @Composable ColumnScope.(phone: Boolean) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = sheetDialogProperties()) {
        val keys = androidx.compose.runtime.remember { DialogKeys() }
        androidx.compose.runtime.CompositionLocalProvider(LocalDialogKeys provides keys) {
        SheetWindowSetup()
        val insets = sheetInsets()
        // Tocar fuera cierra (con un gesto, no un botón: así lo de adentro se lee por separado). Arriba no se mete debajo
        // de la barra de estado y, con el teclado abierto, todo queda encima de él. Esc también cierra.
        BoxWithConstraints(
            Modifier.fillMaxSize().dialogKeys(keys, onDismiss).pointerInput(Unit) { detectTapGestures { onDismiss() } }
                .windowInsetsPadding(insets.top.only(WindowInsetsSides.Top).union(insets.ime.only(WindowInsetsSides.Bottom))),
        ) {
            val phone = maxWidth < 600.dp
            // Tocar dentro no cierra (sin volverlo un botón: lo de adentro se sigue viendo por separado).
            val swallow = Modifier.pointerInput(Unit) { detectTapGestures { } }
            val box = if (phone) {
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .let { m -> phoneHeight?.let { m.height(this.maxHeight * it) } ?: m.heightIn(max = this.maxHeight * 0.9f) }
            } else {
                Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = width).fillMaxWidth()
                    .heightIn(max = minOf(maxHeight, this.maxHeight - 48.dp))
            }
            Surface(
                shape = if (phone) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface, shadowElevation = 12.dp,
                modifier = box.then(swallow).let { m -> tag?.let { m.testTag(it) } ?: m },
            ) {
                Column(
                    // La barra de gestos: el fondo de la hoja pasa por debajo, lo de adentro no (con el teclado abierto ya
                    // se descontó arriba, así que aquí no suma).
                    Modifier.then(if (phone) Modifier.windowInsetsPadding(insets.nav.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)) else Modifier)
                        .padding(start = if (phone) 16.dp else 18.dp, end = if (phone) 16.dp else 18.dp, top = if (phone) 10.dp else 16.dp, bottom = if (phone) SheetBottomGap else 16.dp),
                ) {
                    if (phone) Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp).size(40.dp, 5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
                    content(phone)
                }
            }
        }
        }
    }
}

/**
 * Los botones de abajo de una hoja: en el celular a todo lo ancho (dos iguales o el principal más ancho), con una rayita
 * encima que los separa de lo que se desliza; en la computadora, a la derecha. [primary] recibe el modificador de su tamaño.
 */
@Composable
fun SheetButtons(phone: Boolean, secondary: (@Composable (Modifier) -> Unit)? = null, modifier: Modifier = Modifier, primary: @Composable (Modifier) -> Unit) {
    if (phone) Column(modifier.fillMaxWidth().padding(top = 12.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            secondary?.invoke(Modifier.weight(1f).height(50.dp))
            primary(Modifier.weight(if (secondary != null) 1.35f else 1f).height(50.dp))
        }
    } else Row(modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        secondary?.invoke(Modifier.height(46.dp))
        primary(Modifier.height(46.dp).widthIn(min = 140.dp))
    }
}

/** El título de una ventana pequeña con su ✕ a la derecha. */
@Composable
fun SheetTitle(title: String, onClose: () -> Unit, subtitle: String? = null, subtitleLines: Int = 1) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = subtitleLines, overflow = TextOverflow.Ellipsis) }
        }
        IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, "Cerrar", tint = AppTheme.extra.muted) }
    }
}

/** Un campo que abre una ventana para elegir (se ve como los demás campos, con ▾). */
@Composable
fun SelectField(label: String, shown: String, modifier: Modifier = Modifier.fillMaxWidth(), placeholder: Boolean = false, onClick: () -> Unit) {
    Box(modifier) {
        OutlinedTextField(
            value = shown, onValueChange = {}, readOnly = true, label = { FieldLabel(label) },
            trailingIcon = { Icon(Icons.Rounded.ExpandMore, null) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), colors = fieldColors(),
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(color = Color.Transparent),
        )
        Box(Modifier.matchParentSize().padding(top = 8.dp, start = 16.dp, end = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text(shown, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (placeholder) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface)
        }
        Box(Modifier.matchParentSize().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).testTag("campo-$label"))
    }
}

// ================= Categoría =================

/** Una opción de la lista: [key] la identifica, [count] = cuántos productos tiene (null = no se muestra). */
data class PickItem(val key: String, val name: String, val count: Int? = null)

/**
 * El campo "Categoría" con su ventana: buscar, elegir o crear una nueva escribiendo su nombre.
 * [onCreate] la crea (por el camino de siempre) y la deja elegida.
 */
@Composable
fun CategoryField(
    items: List<PickItem>, selected: String?, onPick: (String?) -> Unit, onCreate: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(), label: String = "Categoría", noneLabel: String = "Sin categoría",
) {
    var open by remember { mutableStateOf(false) }
    val name = items.firstOrNull { it.key == selected }?.name ?: selected?.takeIf { s -> items.none { it.key == s } }
    SelectField(label, name ?: noneLabel, modifier, placeholder = name == null) { open = true }
    if (open) CategoryPickerDialog(items, selected, onPick = { onPick(it); open = false }, onCreate = { onCreate(it); open = false }, onDismiss = { open = false })
}

/**
 * "Categoría": ventana pequeña con buscador (440 dp en la computadora; hoja de abajo en el celular). Cada una con cuántos
 * productos tiene; la elegida en verde con ✓. Si lo escrito no existe, la última fila la crea. Enter elige la primera o crea.
 */
@Composable
fun CategoryPickerDialog(
    items: List<PickItem>, selected: String?, onPick: (String?) -> Unit, onCreate: (String) -> Unit, onDismiss: () -> Unit,
    title: String = "Categoría", noneLabel: String = "Sin categoría", initialQuery: String = "",
) {
    val app = LocalAppState.current
    var q by remember { mutableStateOf(initialQuery) }
    val focus = remember { FocusRequester() }
    val keyboard = remember { app.platform.hasHardwareKeyboard() }
    val shown = remember(items, q) { PickSearch.filter(items, q) { it.name } }
    val create = PickSearch.canCreate(items.map { it.name }, q)
    val typed = q.trim().replace(Regex("\\s+"), " ")
    fun enter() {
        when {
            q.isBlank() -> onDismiss()
            shown.isNotEmpty() -> onPick(shown.first().key)
            create -> onCreate(typed.take(60))
        }
    }
    LaunchedEffect(Unit) { if (keyboard) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } } }
    AdaptiveSheet(onDismiss, width = 440.dp, maxHeight = 560.dp, phoneHeight = 0.7f, tag = "ventana-categoria") { phone ->
        SheetTitle(title, onDismiss)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            q, { q = it.take(60) }, singleLine = true, placeholder = { Text("Buscar o crear") },
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { enter() }),
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), focusedBorderColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("categoria-buscar")
                .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { enter(); true } else false },
        )
        Spacer(Modifier.height(8.dp))
        val rows = shown.size + (if (create) 1 else 0)
        if (rows == 0) {
            Text(if (items.isEmpty()) "Aún no hay categorías. Escribe el nombre de la primera." else "No hay ninguna así.",
                fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 10.dp))
        } else {
            TouchLazyColumn(
                Modifier.fillMaxWidth().then(if (phone) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 300.dp))
                    .clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).testTag("categoria-lista"),
            ) {
                itemsIndexed(shown, key = { _, it -> it.key }) { i, it ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                    val on = it.key == selected
                    Row(
                        Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                            .clickable { onPick(it.key) }.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(it.name, Modifier.weight(1f), fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        val n = it.count?.toString().orEmpty()
                        if (on || n.isNotEmpty()) Text(if (on) "✓ $n".trim() else n, fontSize = 12.5.sp,
                            color = if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.muted, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (create) item(key = "+crear") {
                    if (shown.isNotEmpty()) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
                    Text("+ Crear \"$typed\" como categoría nueva", fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { onCreate(typed.take(60)) }.padding(horizontal = 14.dp, vertical = 11.dp).testTag("categoria-crear"))
                }
            }
        }
        if (q.isNotBlank() && items.isNotEmpty()) Text("Borra lo escrito para ver todas (${items.size}).", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onPick(null) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(noneLabel, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onDismiss, shape = RoundedCornerShape(14.dp), modifier = Modifier.width(150.dp).height(48.dp)) { Text("Listo", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp) }
        }
    }
}

// ================= Unidad: ¿Cómo lo vendes? =================

/** El campo de la unidad: "Unidad", "Libra", "Funda"… y al tocarlo, "¿Cómo lo vendes?". */
@Composable
fun UnitField(unit: String, onPick: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth(), label: String = "¿Cómo lo vendes?") {
    var open by remember { mutableStateOf(false) }
    SelectField(label, Units.label(unit), modifier) { open = true }
    if (open) UnitPickerDialog(unit, onPick = { onPick(it); open = false }, onDismiss = { open = false })
}

/**
 * "¿Cómo lo vendes?": las unidades en grupos (por unidad, por peso, por medida y otros), en chips. "+ Otra unidad" deja
 * escribir una. La que tiene el producto sale marcada (también si es una escrita a mano).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnitPickerDialog(selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val current = Units.code(selected)
    val custom = selected.isNotBlank() && !Units.known(selected)
    var other by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(if (custom) selected.trim() else "") }
    val focus = remember { FocusRequester() }
    fun useText() { text.trim().lowercase().take(12).takeIf { it.isNotEmpty() }?.let { onPick(Units.code(it)) } }
    AdaptiveSheet(onDismiss, width = 470.dp, maxHeight = 680.dp, tag = "ventana-unidad") {
        SheetTitle("¿Cómo lo vendes?", onDismiss)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState())) {
            Units.groups.forEach { g ->
                Text(g.title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, letterSpacing = 0.4.sp,
                    modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    g.options.forEach { o -> UnitChip(o.label, o.code == current && !custom) { onPick(o.code) } }
                    if (g === Units.groups.last()) {
                        if (custom) UnitChip(Units.label(selected), true) { onPick(selected.trim()) }
                        UnitChip("+ Otra unidad", other, dashed = true) { other = !other }
                    }
                }
            }
            if (other) {
                LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(text, { text = it.take(12) }, singleLine = true, placeholder = { Text("Ej.: bulto, cubeta") }, shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { useText() }), colors = fieldColors(),
                        modifier = Modifier.weight(1f).focusRequester(focus).testTag("unidad-otra")
                            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { useText(); true } else false })
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { useText() }, enabled = text.isNotBlank(), shape = RoundedCornerShape(14.dp), modifier = Modifier.height(52.dp)) { Text("Usar", fontWeight = FontWeight.Bold) }
                }
            }
        }
        Text("Por peso: va a la báscula y se cobra con decimales (1.5 lb).", fontSize = 12.sp, color = AppTheme.extra.warn,
            modifier = Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 10.dp, vertical = 7.dp))
    }
}

@Composable
private fun UnitChip(text: String, on: Boolean, dashed: Boolean = false, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val line = AppTheme.extra.line
    val shape = RoundedCornerShape(99.dp)
    Text(
        text,
        Modifier.clip(shape)
            .background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .then(if (dashed && !on) Modifier.drawBehind {
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                drawRoundRect(color = line, style = stroke, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            } else Modifier.border(BorderStroke(1.5.dp, if (on) primary else line), shape))
            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 7.dp),
        fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        color = if (on || dashed) primary else MaterialTheme.colorScheme.onSurface,
    )
}
