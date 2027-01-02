package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.data.fmtQty
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme

/** Lo que pasa al guardar los IMEI nuevos de la ficha (ver [ImeiPlan.of]). */
internal data class ImeiPlan(val fill: Int, val extra: Int) {
    companion object {
    /** Primero completan las unidades sin IMEI que ya están en existencia; lo que sobre entra como existencia nueva (igual que el núcleo). */
    fun of(stock: Double, tagged: Int, adding: Int): ImeiPlan {
        val missing = (stock - tagged).coerceAtLeast(0.0).toInt()
        val fill = minOf(missing, adding)
        return ImeiPlan(fill, adding - fill)
    }

    /** "15 números": así es un IMEI. El código de barras del modelo casi nunca lo es (EAN-13 = 13, UPC = 12). */
    fun looksLikeImei(code: String): Boolean = code.trim().let { it.length == 15 && it.all(Char::isDigit) }

    /** Separa lo pegado o escaneado junto (espacios, comas, saltos de línea) como lo guarda el núcleo: sin espacios y en mayúsculas. */
    fun split(text: String): List<String> = text.split(Regex("[\\s,;]+")).map { it.trim().uppercase() }.filter { it.isNotEmpty() }
    }
}

private fun plural(n: Int, one: String, many: String) = if (n == 1) one else many

/**
 * Ficha del producto con "Con IMEI" encendido: los IMEI de las unidades se escriben o se escanean ahí mismo y se registran al
 * guardar. [productId] vacío = producto nuevo. [existing]: los IMEI en existencia de este producto (no se quitan desde aquí:
 * eso es Merma, para que quede el motivo). [owners]: los de [pending] que ya están en existencia (en rojo, no deja guardar).
 */
@Composable
internal fun ProductImeiBox(
    productId: Long?,
    stock: Double,
    existing: List<String>,
    pending: SnapshotStateList<String>,
    owners: Map<String, Pair<Long, String>>,
    wide: Boolean,
    onOpenUnits: (() -> Unit)?,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val isNew = productId == null
    fun add(raw: String) {
        val list = ImeiPlan.split(raw)
        if (list.isEmpty()) return
        val problems = mutableListOf<String>()
        list.forEach { sn ->
            when {
                sn.length < 6 -> problems += "Muy corto: $sn"
                sn in pending -> problems += "Ya lo agregaste: $sn"
                sn in existing -> problems += "Ya está registrado en este producto: $sn"
                else -> pending += sn
            }
        }
        error = problems.firstOrNull()
        text = if (problems.isEmpty()) "" else problems.first().substringAfter(": ")
    }
    val scanner = rememberBarcodeScanner { add(it) }
    val tagged = existing.size
    val missing = (stock - tagged).coerceAtLeast(0.0)
    val valid = pending.count { it !in owners }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!isNew && missing > 0) {
            val n = missing.fmtQty()
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AppTheme.extra.warnSoft)
                .border(1.5.dp, AppTheme.extra.warn.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp).testTag("imei-faltan")) {
                Text(if (missing == 1.0) "Falta 1 IMEI por registrar" else "Faltan $n IMEI por registrar", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn, fontSize = 14.sp)
                Text("Hay ${stock.fmtQty()} en existencia y " + (if (tagged == 0) (if (stock == 1.0) "no tiene IMEI" else "ninguna tiene IMEI") else "solo $tagged ${plural(tagged, "tiene", "tienen")} IMEI") +
                    ". Sin IMEI no se puede vender: escríbelo aquí abajo.", fontSize = 12.5.sp, lineHeight = 17.sp)
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().testTag("imei-ficha")) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PhoneAndroid, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(if (isNew) "IMEI de las unidades que tienes" else "IMEI de las unidades", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (valid > 0) Pill(if (isNew) "$valid ${plural(valid, "unidad", "unidades")}" else "$valid ${plural(valid, "nuevo", "nuevos")}",
                        MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                }
                if (isNew) Text("Escríbelo y toca Agregar, o escanéalo. Con el lector de códigos, uno tras otro.", fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextInput(text, { text = it; error = null }, "IMEI o número de serie",
                        Modifier.weight(1f).testTag("imei-ficha-campo").onPreviewKeyEvent { e ->
                            // Enter (o el lector de códigos, que termina con Enter) agrega el IMEI y deja el campo listo para el siguiente.
                            if ((e.key == Key.Enter || e.key == Key.NumPadEnter) && e.type == KeyEventType.KeyDown) { add(text); true }
                            else e.key == Key.Enter || e.key == Key.NumPadEnter
                        },
                        placeholder = if (wide) "Escribe o escanea el IMEI · Enter agrega" else "Escribe o escanea el IMEI", error = error)
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { add(text) }, enabled = text.isNotBlank(), shape = RoundedCornerShape(12.dp), modifier = Modifier.height(48.dp).testTag("imei-ficha-agregar"),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)), contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Text("Agregar", fontWeight = FontWeight.Bold)
                    }
                    if (scanner != null) {
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = scanner, shape = RoundedCornerShape(12.dp), modifier = Modifier.size(48.dp), contentPadding = PaddingValues(0.dp)) {
                            Icon(Icons.Rounded.QrCodeScanner, "Escanear IMEI", Modifier.size(22.dp))
                        }
                    }
                }
                // Los nuevos primero (con su número a continuación de los que ya estaban); luego los que ya estaban.
                data class Item(val serial: String, val n: Int, val new: Boolean)
                val shownExisting = if (existing.size > MAX_EXISTING && pending.isNotEmpty()) existing.take(MAX_EXISTING / 2) else existing.take(MAX_EXISTING)
                val items = pending.mapIndexed { i, sn -> Item(sn, tagged + i + 1, true) } + shownExisting.mapIndexed { i, sn -> Item(sn, i + 1, false) }
                val cell: @Composable (Item, Modifier) -> Unit = { it, m -> ImeiChip(it.serial, it.n, it.new && !isNew, owners[it.serial]?.let { o -> if (o.first == productId) "Ya está registrado en este producto" else "Ya está en existencia en \"${o.second}\"" },
                    onRemove = if (it.new) ({ pending.remove(it.serial) }) else null, modifier = m) }
                // En la computadora: los nuevos uno por fila (llevan NUEVO y la ×: en media fila el IMEI se cortaría); los que ya estaban, de dos en dos.
                if (wide) items.filter { it.new }.forEach { cell(it, Modifier.fillMaxWidth()) }
                if (wide) items.filter { !it.new }.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { cell(it, Modifier.weight(1f)) }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                } else items.forEach { cell(it, Modifier.fillMaxWidth()) }
                val hidden = existing.size - shownExisting.size
                if (hidden > 0) Text("y $hidden más con IMEI", fontSize = 12.sp, color = AppTheme.extra.muted)

                HorizontalDivider(Modifier.padding(top = 2.dp), color = MaterialTheme.colorScheme.outlineVariant)
                val plan = ImeiPlan.of(stock, tagged, valid)
                val (left, right) = when {
                    isNew -> "Hay ahora" to "$valid ${plural(valid, "unidad", "unidades")}"
                    valid == 0 -> "En existencia con IMEI" to "$tagged"
                    plan.extra == 0 -> "En existencia con IMEI" to "$tagged → ${tagged + valid} al guardar"
                    plan.fill > 0 -> "Al guardar: ${plan.fill} ${plural(plan.fill, "completa la que falta", "completan las que faltan")} y ${plan.extra} ${plural(plan.extra, "entra nueva", "entran nuevas")}" to
                        "Hay ahora: ${stock.fmtQty()} → ${(stock + plan.extra).fmtQty()}"
                    else -> "Al guardar ${plural(plan.extra, "entra 1 unidad nueva", "entran ${plan.extra} unidades nuevas")}" to "Hay ahora: ${stock.fmtQty()} → ${(stock + plan.extra).fmtQty()}"
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("imei-ficha-resumen")) {
                    Text(left, Modifier.weight(1f), fontSize = 13.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(right, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                if (onOpenUnits != null) Column {
                    Text("Ver los IMEI de este producto ›", Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpenUnits).padding(vertical = 2.dp).testTag("imei-ficha-ver"),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(if (tagged > 0) "Vendidos, merma y buscar. Los que ya estaban se quitan con Merma desde ahí, para que quede el motivo." else "Vendidos, merma y buscar.",
                        fontSize = 12.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
                }
            }
        }
        if (!isNew && valid > 0 && plan(stock, tagged, valid).fill > 0 && plan(stock, tagged, valid).extra == 0) {
            Text(
                (if (valid == 1) "✓ Al guardar: el IMEI se le pone a la unidad que ya tenías." else "✓ Al guardar: los $valid IMEI se les ponen a las unidades que ya tenías.") +
                    " La existencia sigue en ${stock.fmtQty()} y ya se ${plural(valid, "puede", "pueden")} vender.",
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 12.dp, vertical = 9.dp),
                fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, lineHeight = 17.sp,
            )
        }
        if (isNew) Text("¿Llegan con una compra? Déjalo vacío: los IMEI se escriben al recibir la compra (Más → Inventario).", fontSize = 12.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
    }
}

private fun plan(stock: Double, tagged: Int, adding: Int) = ImeiPlan.of(stock, tagged, adding)

private const val MAX_EXISTING = 8

@Composable
private fun ImeiChip(serial: String, n: Int, isNewTag: Boolean, problem: String?, onRemove: (() -> Unit)?, modifier: Modifier) {
    val bad = problem != null
    val fg = if (bad) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface
    val bg = when { bad -> AppTheme.extra.dangerSoft; isNewTag -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f); else -> MaterialTheme.colorScheme.surface }
    val line = when { bad -> AppTheme.extra.danger.copy(alpha = 0.45f); isNewTag -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f); else -> MaterialTheme.colorScheme.outlineVariant }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(bg).border(1.dp, line, RoundedCornerShape(11.dp))
            .padding(start = 10.dp, end = if (onRemove != null) 0.dp else 10.dp).height(42.dp).testTag("imei-ficha-$serial"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(if (bad) AppTheme.extra.danger.copy(alpha = 0.15f) else MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Text(if (bad) "!" else "$n", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (bad) AppTheme.extra.danger else MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(10.dp))
            Text(serial, Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = fg, maxLines = 1)
            if (isNewTag && !bad) Pill("NUEVO", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
            if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, "Quitar $serial", Modifier.size(18.dp), tint = AppTheme.extra.muted)
            }
        }
        if (problem != null) Text(problem, fontSize = 12.sp, color = AppTheme.extra.danger, modifier = Modifier.padding(start = 42.dp, top = 3.dp))
    }
}

/** "Eso parece un IMEI" debajo de "Código de barras" (solo en productos con IMEI). */
@Composable
internal fun ImeiInCodeWarning(onMove: () -> Unit, onKeep: () -> Unit) {
    val fg = AppTheme.extra.warn
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 14.dp, vertical = 10.dp).testTag("imei-en-codigo"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Eso parece un IMEI (15 números)", fontWeight = FontWeight.Bold, color = fg, fontSize = 14.sp)
        Text("El código de barras es el del modelo, igual para todas las unidades. El IMEI es de cada unidad y se pone en \"IMEI de las unidades\" (Existencias).",
            fontSize = 12.5.sp, lineHeight = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onMove, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.height(38.dp).testTag("imei-pasar")) {
                Text("Pasarlo a IMEI", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            OutlinedButton(onClick = onKeep, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.height(38.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = fg), border = BorderStroke(1.dp, fg.copy(alpha = 0.5f))) {
                Text("Es el código del modelo", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}
