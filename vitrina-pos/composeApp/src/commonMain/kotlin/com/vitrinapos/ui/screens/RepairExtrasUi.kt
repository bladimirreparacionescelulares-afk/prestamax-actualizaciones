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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quitar \"$item\"") },
        text = { Text("¿Quitarlo también de la lista para los próximos equipos?") },
        confirmButton = { TextButton(onClick = onForget) { Text("Sí, de la lista también") } },
        dismissButton = { TextButton(onClick = onThisOnly) { Text("Solo de este equipo") } },
    )
}

/**
 * Lo que se ve en "Cómo llega el equipo": los de siempre, los recordados, los que ya tiene la orden y los que se
 * agregaron ahora (sin repetir, sin fijarse en mayúsculas).
 */
fun arrivalItems(conditionText: String, remembered: List<String>, added: List<String>): List<String> =
    (Condition.items + remembered + Condition.parse(conditionText).keys + added).distinctBy { it.lowercase() }

fun accessoryItems(accessories: String, remembered: List<String>, added: List<String>): List<String> =
    (Accessories.all + remembered + Accessories.parse(accessories) + added).distinctBy { it.lowercase() }

/**
 * Cómo llega el equipo, con "+ Otro". [added]: los escritos en esta orden (se ven aunque sigan "sin revisar").
 * [onRemember]/[onForget]: guardan o quitan el punto de la lista del negocio.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArrivalChecks(
    conditionText: String, onChange: (String) -> Unit, remembered: List<String>, added: MutableList<String>,
    rememberNew: Boolean, onRememberNew: (Boolean) -> Unit, onRemember: (String) -> Unit, onForget: (String) -> Unit,
) {
    val cond = Condition.parse(conditionText)
    var open by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<String?>(null) }
    fun drop(item: String) {
        onChange(Condition.format(cond.filterKeys { !it.equals(item, true) }))
        added.removeAll { it.equals(item, true) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        arrivalItems(conditionText, remembered, added).forEach { item ->
            // Sin fijarse en mayúsculas: "Face ID" guardado como "face id" en una orden vieja se ve marcado igual.
            val v = cond.entries.firstOrNull { it.key.equals(item, true) }?.value ?: Condition.UNKNOWN
            val (fg, bg) = when (v) {
                Condition.OK -> AppTheme.extra.ok to AppTheme.extra.okSoft
                Condition.BAD -> AppTheme.extra.danger to AppTheme.extra.dangerSoft
                else -> AppTheme.extra.muted to MaterialTheme.colorScheme.surfaceContainer
            }
            val custom = Condition.items.none { it.equals(item, true) }
            RepairChip(
                "${when (v) { Condition.OK -> "✓"; Condition.BAD -> "✗"; else -> "?" }} $item", fg, bg, custom,
                onClick = {
                    val nextV = when (v) { Condition.UNKNOWN -> Condition.OK; Condition.OK -> Condition.BAD; else -> Condition.UNKNOWN }
                    onChange(Condition.format(cond.filterKeys { !it.equals(item, true) } + (item to nextV)))
                },
                onRemove = if (!custom) null else ({ if (remembered.any { it.equals(item, true) }) asking = item else drop(item) }),
                name = item,
            )
        }
        OtherInput(open, { open = it }, "Ej.: Face ID, Huella") { t ->
            val existing = RepairExtras.existing(t, arrivalItems(conditionText, remembered, added))
            if (existing == null) {
                added += t
                if (rememberNew) onRemember(t)
            }
        }
    }
    if (open) RememberRow(rememberNew, onRememberNew)
    if (remembered.isNotEmpty() || added.isNotEmpty() || open)
        Text("Los que escribes salen con borde punteado y una ✕ para quitarlos. Se tocan igual: ✓ ✗ ?", fontSize = 12.sp, color = AppTheme.extra.muted)
    asking?.let { item ->
        ForgetDialog(item, onThisOnly = { drop(item); asking = null }, onForget = { drop(item); onForget(item); asking = null }, onDismiss = { asking = null })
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
        listOf(Triple("Cómo llega el equipo", c, onChecks), Triple("Accesorios que deja", a, onAccessories)).forEach { (title, list, set) ->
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
