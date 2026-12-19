package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.data.Accessories
import com.vitrinapos.data.Condition
import com.vitrinapos.data.RepairExtras
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= "+ Otro" en Recibir equipo (paso 2) =================
// Lo que el taller escribe a mano sale con borde punteado y una ✕. Se guarda con la orden como los de siempre
// (conditionText y accessories) y, si se marca "Recordar", también en la configuración para los próximos equipos.

/** Borde punteado redondeado (los que escribió el taller). */
fun Modifier.dashedOutline(color: Color, radius: Dp = 10.dp) = this.drawBehind {
    val w = 1.5.dp.toPx()
    drawRoundRect(
        color, topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
        size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))),
    )
}

/** Una ficha del paso 2: el texto, su color y, si la escribió el taller, borde punteado y ✕ para quitarla. */
@Composable
private fun RepairChip(text: String, fg: Color, bg: Color, custom: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)? = null, line: Color? = null, name: String = text) {
    val shape = RoundedCornerShape(10.dp)
    var m = Modifier.clip(shape).background(bg)
    m = if (custom) m.dashedOutline(fg.copy(alpha = 0.6f)) else if (line != null) m.border(1.dp, line, shape) else m
    Row(m.clickable(onClick = onClick).padding(start = 12.dp, end = if (onRemove != null) 4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(vertical = 8.dp).widthIn(max = 260.dp),
        )
        if (onRemove != null) Box(
            Modifier.padding(start = 2.dp).size(28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, "Quitar $name", tint = fg, modifier = Modifier.size(16.dp)) }
    }
}

/** "＋ Otro" (punteado) o, al tocarlo, el campo para escribir con su botón "Agregar" (Enter también agrega). */
@Composable
private fun OtherInput(open: Boolean, onOpen: (Boolean) -> Unit, placeholder: String, onAdd: (String) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    if (!open) {
        Text(
            "＋ Otro", color = primary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).dashedOutline(primary).clickable { onOpen(true) }.padding(horizontal = 14.dp, vertical = 8.dp),
        )
        return
    }
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun add() {
        val t = RepairExtras.clean(text)
        if (t.isEmpty()) { onOpen(false); return }
        onAdd(t); text = ""; onOpen(false)
    }
    Row(
        Modifier.widthIn(min = 220.dp, max = 340.dp).clip(RoundedCornerShape(12.dp)).border(2.dp, primary, RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(placeholder, color = AppTheme.extra.muted, fontSize = 14.sp, maxLines = 1)
            BasicTextField(
                text, { text = it.take(RepairExtras.MAX_LEN) }, singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { add(); true }
                    else if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { onOpen(false); true }
                    else false
                },
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            "Agregar", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(primary).clickable { add() }.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

/** "Recordar los que agregue para los próximos equipos" (encendido de fábrica). */
@Composable
private fun RememberRow(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onChange(!on) }.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onChange)
        Text("Recordar los que agregue para los próximos equipos", fontSize = 13.sp)
    }
}

/** ¿Quitar un "+ Otro" recordado solo de este equipo o también de la lista para los próximos? */
@Composable
fun ForgetDialog(item: String, onThisOnly: () -> Unit, onForget: () -> Unit, onDismiss: () -> Unit) {
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quitar \"$item\"") },
        text = { Text("¿Quitarlo también de la lista para los próximos equipos?") },
        confirmButton = { TextButton(onClick = onForget) { Text("Sí, de la lista también") } },
        dismissButton = { TextButton(onClick = onThisOnly) { Text("Solo de este equipo") } },
    )
}

/**
 * Lo que se ve en "¿Llega con algún daño?": los de siempre, los recordados, los daños que ya tiene la orden y los que
 * se agregaron ahora (sin repetir, sin fijarse en mayúsculas). "✗ Sin humedad" de antes sale como "Mojado".
 */
fun arrivalItems(conditionText: String, remembered: List<String>, added: List<String>): List<String> =
    (Condition.damageItems + remembered + Condition.damaged(conditionText).map { Condition.damageLabel(it) } + added).distinctBy { it.lowercase() }

/** Lo que se ve en "¿Qué funciona?": los de siempre y lo que la orden ya tiene marcado como que funciona. */
fun workingItems(conditionText: String, seen: List<String>): List<String> =
    (Condition.workItems + seen + Condition.working(conditionText)).distinctBy { it.lowercase() }

/**
 * "¿Llega con algún daño?", con "+ Otro": se toca para marcarlo (sale en rojo). [added]: los escritos en esta orden.
 * [onRemember]/[onForget]: guardan o quitan el daño de la lista del negocio.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArrivalChecks(
    conditionText: String, onChange: (String) -> Unit, remembered: List<String>, added: MutableList<String>,
    rememberNew: Boolean, onRememberNew: (Boolean) -> Unit, onRemember: (String) -> Unit, onForget: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<String?>(null) }
    fun drop(item: String) {
        // Solo se quita el daño: si en "¿Qué funciona?" está marcado, se queda.
        if (Condition.isDamaged(conditionText, item)) onChange(Condition.toggleDamage(conditionText, item))
        added.removeAll { it.equals(item, true) }
    }
    val ex = AppTheme.extra
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        arrivalItems(conditionText, remembered, added).forEach { item ->
            val on = Condition.isDamaged(conditionText, item)
            val custom = Condition.damageItems.none { it.equals(item, true) }
            RepairChip(
                if (on) "✓ $item" else item,
                if (on) ex.danger else MaterialTheme.colorScheme.onSurface,
                if (on) ex.dangerSoft else MaterialTheme.colorScheme.surface, custom,
                onClick = { onChange(Condition.toggleDamage(conditionText, item)) },
                onRemove = if (!custom) null else ({ if (remembered.any { it.equals(item, true) }) asking = item else drop(item) }),
                line = if (on) ex.danger.copy(alpha = 0.7f) else ex.line,
                name = item,
            )
        }
        OtherInput(open, { open = it }, "Ej.: Face ID, Huella") { t ->
            val existing = RepairExtras.existing(t, arrivalItems(conditionText, remembered, added))
            val name = existing ?: t
            if (existing == null) {
                added += t
                if (rememberNew) onRemember(t)
            }
            // Lo que se agrega es porque llega así: queda marcado.
            if (!Condition.isDamaged(conditionText, name)) onChange(Condition.toggleDamage(conditionText, name))
        }
    }
    if (open) RememberRow(rememberNew, onRememberNew)
    if (remembered.isNotEmpty() || added.isNotEmpty() || open)
        Text("Los que escribes salen con borde punteado y una ✕ para quitarlos.", fontSize = 12.sp, color = AppTheme.extra.muted)
    asking?.let { item ->
        ForgetDialog(item, onThisOnly = { drop(item); asking = null }, onForget = { drop(item); onForget(item); asking = null }, onDismiss = { asking = null })
    }
}

fun accessoryItems(accessories: String, remembered: List<String>, added: List<String>): List<String> =
    (Accessories.all + remembered + Accessories.parse(accessories) + added).distinctBy { it.lowercase() }

/** "¿Qué funciona?": se toca lo que se probó y funciona (sale en verde). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkingChecks(conditionText: String, onChange: (String) -> Unit) {
    // Lo que la orden traía marcado sigue a la vista aunque se desmarque.
    val seen = remember { mutableStateListOf<String>() }
    val now = Condition.working(conditionText).filter { w -> seen.none { it.equals(w, true) } }
    if (now.isNotEmpty()) SideEffect { now.forEach { w -> if (seen.none { it.equals(w, true) }) seen += w } }
    val ex = AppTheme.extra
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        workingItems(conditionText, seen).forEach { item ->
            val on = Condition.isWorking(conditionText, item)
            RepairChip(
                if (on) "✓ $item" else item,
                if (on) ex.ok else MaterialTheme.colorScheme.onSurface,
                if (on) ex.okSoft else MaterialTheme.colorScheme.surface, false,
                onClick = { onChange(Condition.toggleWorking(conditionText, item)) },
                line = if (on) ex.ok.copy(alpha = 0.7f) else ex.line,
                name = item,
            )
        }
    }
}

/** Accesorios que deja, con "+ Otro": lo que se agrega queda marcado. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccessoryChips(
    accessories: String, onChange: (String) -> Unit, remembered: List<String>, added: MutableList<String>,
    rememberNew: Boolean, onRememberNew: (Boolean) -> Unit, onRemember: (String) -> Unit, onForget: (String) -> Unit,
) {
    val acc = Accessories.parse(accessories)
    var open by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<String?>(null) }
    fun drop(item: String) {
        onChange(Accessories.format(acc.filterNot { it.equals(item, true) }))
        added.removeAll { it.equals(item, true) }
    }
    val primary = MaterialTheme.colorScheme.primary
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        accessoryItems(accessories, remembered, added).forEach { a ->
            val on = acc.any { it.equals(a, true) }
            val custom = Accessories.all.none { it.equals(a, true) }
            RepairChip(
                a, if (on) primary else MaterialTheme.colorScheme.onSurface,
                if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, custom,
                onClick = { onChange(Accessories.format(if (on) acc.filterNot { it.equals(a, true) } else acc + a)) },
                onRemove = if (!custom) null else ({ if (remembered.any { it.equals(a, true) }) asking = a else drop(a) }),
                line = AppTheme.extra.line,
            )
        }
        OtherInput(open, { open = it }, "Ej.: Protector de pantalla") { t ->
            val existing = RepairExtras.existing(t, accessoryItems(accessories, remembered, added))
            val name = existing ?: t
            if (existing == null) {
                added += t
                if (rememberNew) onRemember(t)
            }
            if (acc.none { it.equals(name, true) }) onChange(Accessories.format(acc + name))
        }
    }
    if (open) RememberRow(rememberNew, onRememberNew)
    asking?.let { item ->
        ForgetDialog(item, onThisOnly = { drop(item); asking = null }, onForget = { drop(item); onForget(item); asking = null }, onDismiss = { asking = null })
    }
}

/** Configuración → Taller: los "+ Otro" que se recuerdan, con su ✕ para olvidarlos. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RememberedExtras(checks: String, accessories: String, onChecks: (String) -> Unit, onAccessories: (String) -> Unit) {
    val c = RepairExtras.parse(checks)
    val a = RepairExtras.parse(accessories)
    if (c.isEmpty() && a.isEmpty()) return
    com.vitrinapos.ui.components.AppCard {
        Text("Agregados con \"+ Otro\" en Recibir equipo", fontWeight = FontWeight.SemiBold)
        Text("Salen en cada equipo nuevo junto con los de siempre. Toca la ✕ para que no salgan más.", fontSize = 12.sp, color = AppTheme.extra.muted)
        listOf(Triple("¿Llega con algún daño?", c, onChecks), Triple("Accesorios que deja", a, onAccessories)).forEach { (title, list, set) ->
            if (list.isEmpty()) return@forEach
            Text(title, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { item ->
                    RepairChip(item, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surface, true, onClick = {},
                        onRemove = { set(RepairExtras.format(list.filterNot { it == item })) })
                }
            }
        }
    }
}

// ================= Recibir equipo: avisos de los campos =================

/** El teléfono se ve 809-555-1234 mientras se escribe; se guardan solo los números. */
object PhoneDashes : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val raw = text.text
        val out = com.vitrinapos.data.Phones.format(raw)
        if (out == raw) return androidx.compose.ui.text.input.TransformedText(text, androidx.compose.ui.text.input.OffsetMapping.Identity)
        val n = raw.length
        val map = object : androidx.compose.ui.text.input.OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = offset + (if (n > 3 && offset > 3) 1 else 0) + (if (n > 6 && offset > 6) 1 else 0)
            override fun transformedToOriginal(offset: Int): Int =
                (offset - (if (n > 3 && offset > 3) 1 else 0) - (if (n > 6 && offset > 7) 1 else 0)).coerceIn(0, n)
        }
        return androidx.compose.ui.text.input.TransformedText(androidx.compose.ui.text.AnnotatedString(out), map)
    }
}

/** El color de un aviso: verde, amarillo o rojo. */
@Composable
fun hintColor(tone: com.vitrinapos.data.Hint.Tone): Color = when (tone) {
    com.vitrinapos.data.Hint.Tone.OK -> AppTheme.extra.ok
    com.vitrinapos.data.Hint.Tone.ERROR -> AppTheme.extra.danger
    else -> AppTheme.extra.warn
}

/** Recuadro amarillo suave con un aviso (y, si hay, un enlace a la derecha como "Abrir caja ›"). */
@Composable
fun WarnNote(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    val ex = AppTheme.extra
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft)
            .then(if (onAction != null) Modifier.clickable(onClick = onAction) else Modifier).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(text)
                if (action != null) {
                    append(" ")
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold))
                    append(action)
                    pop()
                }
            },
            color = ex.warn, fontSize = 13.sp, modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Se eligió un cliente y se cambió su nombre: ¿se corrige el nombre de ese cliente o es otra persona?
 * Cerrarla sin elegir deja el nombre como estaba.
 */
@Composable
fun SameClientDialog(before: String, after: String, onFix: () -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Es el mismo cliente?") },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Cambiaste \"$before\" por \"$after\".", color = AppTheme.extra.muted)
                androidx.compose.material3.Button(onClick = onFix, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Text("Corregir su nombre", fontWeight = FontWeight.Bold)
                }
                androidx.compose.material3.OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Text("Es otro cliente (crear nuevo)", fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {},
    )
}

/** Abrir la caja sin salir de Recibir equipo (para cobrar el abono). */
@Composable
fun OpenCashDialog(onDismiss: () -> Unit, onOpened: () -> Unit) {
    val app = com.vitrinapos.LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var amount by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    val allowed = app.can(com.vitrinapos.data.Permission.CASH)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Abrir caja") },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (allowed) {
                    Text("Cuenta el efectivo con el que empiezas el día.", color = AppTheme.extra.muted, fontSize = 13.sp)
                    com.vitrinapos.ui.components.MoneyInput(amount, { amount = it }, "Efectivo inicial")
                } else Text("Pídele a alguien con permiso de Caja que la abra.", fontSize = 14.sp)
            }
        },
        confirmButton = {
            if (allowed) com.vitrinapos.ui.components.EnterTextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.openCashSession(amount ?: 0) }
                        .onSuccess { app.toast("Caja abierta"); onOpened() }
                        .onFailure { app.toast(it.message ?: "No se pudo abrir la caja") }
                    busy = false
                }
            }) { Text("Abrir la caja") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (allowed) "Cancelar" else "Cerrar") } },
    )
}
