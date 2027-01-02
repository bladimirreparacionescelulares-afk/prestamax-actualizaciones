package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AppSettings
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.SheetDialog
import com.vitrinapos.ui.components.SheetTitle
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.touchVerticalScroll

/**
 * "Diseño del ticket" en Configuración → Impresora y ticket: el nombre del elegido y "Cambiar diseño", que abre la
 * galería con los 15 diseños. [d]: el borrador de la configuración (lo elegido se guarda con "Guardar cambios").
 */
@Composable
fun TicketDesignRow(d: AppSettings, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val design = Ticket.Design.of(d.ticketDesign)
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Diseño del ticket", fontSize = 12.sp, color = AppTheme.extra.muted)
                Text("${design.number}. ${design.title}", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.testTag("diseno-elegido"))
                Text(design.detail, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(10.dp))
            OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("cambiar-diseno")) {
                Text("Cambiar diseño", fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (open) TicketDesignGallery(d, onUse = { onPick(it); open = false }, onDismiss = { open = false })
}

/**
 * La galería de diseños del ticket: los 15 en miniatura (5 por fila en la computadora, 2 en el celular), cada uno con su
 * número, nombre y para qué sirve; el elegido con "✓ Elegido". Los nuevos (11 al 15, sin franjas negras) van aparte, con
 * su título "Nuevos · gastan poca energía". Al tocar uno se ve en grande con los datos y el logo del
 * negocio, en 80 o 58 mm, con "Imprimir prueba" y "Usar este diseño".
 */
@Composable
fun TicketDesignGallery(s: AppSettings, onUse: (String) -> Unit, onDismiss: () -> Unit, start: Ticket.Design? = null) {
    val app = LocalAppState.current
    var open by remember { mutableStateOf(start) }
    var paper by remember { mutableStateOf(if (s.paperWidthMm <= 58) 58 else 80) }
    val logo = rememberTicketLogo(s)
    val current = Ticket.Design.of(s.ticketDesign)
    val samples = remember(s) { Ticket.Design.entries.associateWith { Ticket.sample(s.copy(ticketDesign = it.name)) } }
    SheetDialog(
        onDismiss = onDismiss, centerWhenWide = true, wideWidth = 1180.dp, wideHeight = 0.94f, phoneHeight = 0.96f, spacing = 12.dp,
        // Viendo uno en grande, el título y el papel quedan fijos arriba y solo se desliza el ticket (empieza desde arriba).
        scroll = open == null, tag = "galeria-diseno",
        footer = {
            val shown = open
            if (shown == null) {
                Text("Toca uno para verlo en grande con tus datos. Puedes imprimir una prueba antes de elegirlo.", fontSize = 13.sp, color = AppTheme.extra.muted)
            } else {
                val chosen = s.copy(ticketDesign = shown.name, paperWidthMm = paper)
                val print = @Composable { m: Modifier ->
                    OutlinedButton(
                        onClick = { app.print(Ticket.test(chosen), chosen) }, enabled = s.printerId.isNotBlank(),
                        shape = RoundedCornerShape(14.dp), modifier = m.height(50.dp),
                    ) { Icon(Icons.Rounded.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Imprimir prueba", maxLines = 1) }
                }
                val use = @Composable { m: Modifier ->
                    Button(onClick = { onUse(shown.name) }, shape = RoundedCornerShape(14.dp), modifier = m.height(50.dp).testTag("usar-diseno")) {
                        Text("Usar este diseño", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // En el celular, uno debajo del otro (a lo ancho); en la computadora, a la derecha.
                    if (maxWidth < 480.dp) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { print(Modifier.fillMaxWidth()); use(Modifier.fillMaxWidth()) }
                    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        print(Modifier.widthIn(min = 200.dp)); use(Modifier.widthIn(min = 240.dp))
                    }
                }
                if (s.printerId.isBlank()) Text("Para imprimir una prueba, primero elige la impresora.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
    ) { phone ->
        val shown = open
        if (shown == null) {
            SheetTitle("Elige el diseño del ticket", onDismiss, subtitle = "Todos sirven en papel de 58 y de 80 mm")
            val cols = if (phone) 2 else 5
            val (light, classic) = Ticket.Design.entries.partition { it.lowEnergy }
            @Composable
            fun grid(list: List<Ticket.Design>) = list.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 14.dp)) {
                    row.forEach { design ->
                        DesignThumb(design, samples.getValue(design), design == current, if (phone) 190 else 250, Modifier.weight(1f)) { open = design }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            grid(classic)
            Column(Modifier.padding(top = 6.dp).testTag("disenos-poca-energia")) {
                Text("Nuevos · gastan poca energía", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Sin franjas negras: buenos si tu impresora corta el ticket o se reinicia en el total.", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            grid(light)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { open = null }, modifier = Modifier.testTag("ver-todos")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Todos los diseños")
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, "Cerrar", tint = AppTheme.extra.muted) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${shown.number}. ${shown.title}", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        if (shown == current) { Spacer(Modifier.width(8.dp)); ChosenChip() }
                    }
                    Text(shown.detail, fontSize = 13.sp, color = AppTheme.extra.muted)
                }
            }
            SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 320.dp).fillMaxWidth()) {
                listOf(80, 58).forEachIndexed { i, w ->
                    SegmentedButton(selected = paper == w, onClick = { paper = w }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text("Papel $w mm") }
                }
            }
            val big = remember(s, shown, paper) { Ticket.sample(s.copy(ticketDesign = shown.name, paperWidthMm = paper)) }
            Box(
                Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(14.dp)).background(AppTheme.extra.line)
                    .touchVerticalScroll(rememberScrollState()).padding(vertical = 14.dp, horizontal = 8.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.widthIn(max = if (paper == 80) 460.dp else 340.dp).fillMaxWidth().background(Color.White, RoundedCornerShape(4.dp)).testTag("muestra-grande")) {
                    TicketPreview(big, Modifier.padding(horizontal = 10.dp, vertical = 14.dp), logo, zoomable = true, maxScale = 1.3f)
                }
            }
        }
    }
}

/** "✓ Elegido": el diseño que tiene el negocio ahora. */
@Composable
private fun ChosenChip() {
    Text(
        "✓ Elegido", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

/** Una miniatura de la galería: el comienzo del ticket (con los datos del negocio), el número, el nombre y para qué sirve. */
@Composable
private fun DesignThumb(
    design: Ticket.Design, ticket: Ticket, chosen: Boolean, height: Int, modifier: Modifier, onClick: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (chosen) primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerLow)
            .border(if (chosen) 2.dp else 1.dp, if (chosen) primary else AppTheme.extra.line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(8.dp).testTag("diseno-${design.number}"),
    ) {
        Box(Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(8.dp)).background(Color.White)) {
            // El papel completo a lo ancho, sin el logo (para que se vea más del diseño); lo de abajo se corta (es una miniatura).
            Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).padding(horizontal = 6.dp, vertical = 8.dp)) {
                TicketPreview(ticket, Modifier.fillMaxWidth(), null)
            }
            if (chosen) Box(Modifier.align(Alignment.BottomEnd).padding(6.dp)) { ChosenChip() }
        }
        Spacer(Modifier.height(8.dp))
        Text("${design.number}. ${design.title}", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(design.detail, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
    }
}
