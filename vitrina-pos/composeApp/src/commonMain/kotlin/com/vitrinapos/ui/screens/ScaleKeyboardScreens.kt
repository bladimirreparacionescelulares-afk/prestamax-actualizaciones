package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.ScaleKeyboard
import com.vitrinapos.data.Time
import com.vitrinapos.pdf.ScaleKeyboardPdf
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Hoja del teclado de la báscula y lista de sus productos (menú ⋮ de "Enviar a la báscula") =================

/** Lo último que se escogió (mientras la app está abierta): el papel y si van los números y letras. */
object ScaleSheetChoice {
    var paper: ScaleKeyboard.Paper = ScaleKeyboard.Paper.CARTA
    var showKeys: Boolean = false
}

/** Hace el PDF de la hoja del teclado a tamaño real. */
suspend fun AppState.scaleKeyboardPdf(o: ScaleKeyboardPdf.Options, items: List<ScaleKeyboard.Item>, now: Long = Time.now()): File {
    val s = settingsNow
    val file = File(repo.docsDir, "hoja-teclado-${Time.now()}.pdf")
    withContext(platform.io) {
        platform.writePdf(file, o.paper.wPt, o.paper.hPt) { c ->
            ScaleKeyboardPdf.drawSheet(c, o, ScaleKeyboard.byKey(items), s.currencySymbol, s.businessName, Time.date(now))
        }
    }
    return file
}

/** Hace el PDF de la lista de productos de la báscula (de pie, carta o A4). */
suspend fun AppState.scaleListPdf(paper: ScaleKeyboard.Paper, items: List<ScaleKeyboard.Item>, now: Long = Time.now()): File {
    val s = settingsNow
    val file = File(repo.docsDir, "lista-bascula-${Time.now()}.pdf")
    val (w, h) = ScaleKeyboardPdf.listSize(paper)
    withContext(platform.io) {
        platform.writePdf(file, w, h) { c -> ScaleKeyboardPdf.drawList(c, paper, items, s.currencySymbol, s.businessName, Time.dateTime(now)) }
    }
    return file
}

@Composable
private fun ChoiceCard(title: String, sub: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) primary.copy(alpha = 0.10f) else Color.Transparent)
            .border(BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) primary else AppTheme.extra.line), RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = primary); Spacer(Modifier.width(6.dp)) }
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
        }
        Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
    }
}

@Composable
private fun PaperChips(paper: ScaleKeyboard.Paper, onPick: (ScaleKeyboard.Paper) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ScaleKeyboard.Paper.entries.forEach { p ->
            val on = p == paper
            val primary = MaterialTheme.colorScheme.primary
            Text(p.label, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = if (on) primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) primary.copy(alpha = 0.10f) else Color.Transparent)
                    .border(BorderStroke(if (on) 1.5.dp else 1.dp, if (on) primary else AppTheme.extra.line), RoundedCornerShape(50))
                    .clickable { onPick(p) }.padding(horizontal = 18.dp, vertical = 7.dp))
        }
    }
}

/**
 * "Hoja del teclado": con mis productos (cada uno en su tecla) o vacía, con o sin los números y letras (si el plástico
 * de la báscula ya los trae, salen repetidos), en carta o A4. El PDF sale a tamaño real y se abre en el visor de la
 * app (imprimir, guardar o compartir).
 */
@Composable
fun ScaleKeyboardDialog(items: List<ScaleKeyboard.Item>, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val onKeys = ScaleKeyboard.byKey(items).size
    val noKey = items.count { it.key == null }
    var withProducts by remember { mutableStateOf(onKeys > 0) }
    var showKeys by remember { mutableStateOf(ScaleSheetChoice.showKeys) }
    var paper by remember { mutableStateOf(ScaleSheetChoice.paper) }
    var busy by remember { mutableStateOf(false) }

    fun make() {
        if (busy) return
        busy = true
        ScaleSheetChoice.showKeys = showKeys; ScaleSheetChoice.paper = paper
        scope.launch {
            try {
                val f = app.scaleKeyboardPdf(ScaleKeyboardPdf.Options(withProducts, showKeys, paper), items)
                onDismiss()
                app.openPdf(f, "Hoja del teclado de la báscula")
            } finally { busy = false }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.padding(16.dp).widthIn(max = 480.dp)) {
            Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column {
                    Text("Hoja del teclado de la báscula", fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Para recortar y poner debajo del plástico de las teclas.", fontSize = 14.sp, color = AppTheme.extra.muted)
                }
                ChoiceCard("Con mis productos",
                    if (onKeys == 0) "Todavía no hay productos por peso con número del 1 al 112"
                    else "Cada producto en su tecla ($onKeys de ${ScaleKeyboard.KEYS})" + if (noKey > 0) ". $noKey sin tecla (número mayor de 112)" else "",
                    selected = withProducts, enabled = onKeys > 0) { withProducts = true }
                ChoiceCard("Vacía", if (showKeys) "Solo los números y letras, para escribir a mano" else "Solo el cuadro y el marco, para escribir a mano",
                    selected = !withProducts) { withProducts = false }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(BorderStroke(1.dp, AppTheme.extra.line), RoundedCornerShape(14.dp))
                    .clickable { showKeys = !showKeys }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Imprimir números y letras", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Apágalo si el plástico de tu báscula ya los trae (así no salen repetidos)", fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(showKeys, { showKeys = it })
                }
                Text("Papel", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = AppTheme.extra.muted)
                PaperChips(paper) { paper = it }
                Text(buildAnnotatedString {
                    append("Al imprimir, elige ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("tamaño real (100 %)") }
                    append(", no \"ajustar a la página\". Para comprobar: la raya de 5 cm debe medir 5 cm.")
                }, fontSize = 13.5.sp, color = AppTheme.extra.warn, lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(12.dp))
                Button(onClick = ::make, enabled = !busy, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Icon(Icons.Rounded.Print, null, Modifier.size(19.dp)); Spacer(Modifier.width(8.dp))
                    Text(if (busy) "Preparando…" else "Imprimir o guardar PDF", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Cancelar") }
            }
        }
    }
}

/**
 * "Imprimir lista": los productos de la báscula con su tecla y su código (para que el vendedor sepa dónde está cada
 * uno), en la impresora de tickets o en hoja (PDF, carta o A4).
 */
@Composable
fun ScaleListDialog(items: List<ScaleKeyboard.Item>, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    var paper by remember { mutableStateOf(ScaleSheetChoice.paper) }
    var busy by remember { mutableStateOf(false) }

    fun ticket() {
        onDismiss()
        app.print(Ticket.forScaleList(app.settingsNow, items)) { app.open(com.vitrinapos.Screen.Settings) }
    }

    fun pdf() {
        if (busy) return
        busy = true
        ScaleSheetChoice.paper = paper
        scope.launch {
            try {
                val f = app.scaleListPdf(paper, items)
                onDismiss()
                app.openPdf(f, "Productos de la báscula")
            } finally { busy = false }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.padding(16.dp).widthIn(max = 480.dp)) {
            Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column {
                    Text("Lista de la báscula", fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        when (items.size) {
                            0 -> "Todavía no hay productos por peso con número de báscula."
                            1 -> "1 producto con su tecla y su código, para que el vendedor sepa dónde está."
                            else -> "${items.size} productos con su tecla y su código, para que el vendedor sepa dónde está cada uno."
                        }, fontSize = 14.sp, color = AppTheme.extra.muted, lineHeight = 19.sp)
                }
                ListOption(Icons.Rounded.Receipt, "En la impresora de tickets",
                    if (s.printerId.isBlank()) "Elige una impresora en Configuración" else "${s.printerName.ifBlank { "Impresora" }} · ${s.paperWidthMm} mm",
                    enabled = items.isNotEmpty() && !busy, onClick = ::ticket)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(BorderStroke(1.dp, AppTheme.extra.line), RoundedCornerShape(14.dp)).padding(bottom = 12.dp)) {
                    ListOption(Icons.Rounded.Description, "En hoja (PDF)", "Para pegarla junto a la báscula o compartirla. Ordenada por tecla.",
                        enabled = items.isNotEmpty() && !busy, border = false, onClick = ::pdf)
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Papel", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = AppTheme.extra.muted)
                        Spacer(Modifier.width(12.dp))
                        PaperChips(paper) { paper = it }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(if (busy) "Preparando…" else "Cancelar") }
            }
        }
    }
}

@Composable
private fun ListOption(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, enabled: Boolean, border: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).then(if (border) Modifier.border(BorderStroke(1.dp, AppTheme.extra.line), shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = if (enabled) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
            Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
        }
        Text("›", fontSize = 22.sp, color = AppTheme.extra.muted)
    }
}
