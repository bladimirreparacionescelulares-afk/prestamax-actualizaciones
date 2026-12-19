package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AssignmentReturn
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.db.Sale
import com.vitrinapos.data.label
import com.vitrinapos.print.Ticket
import com.vitrinapos.print.TicketImage
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Compartir una venta (2.6): la factura en PDF A4 (se abre en el visor, con el logo a color),
 * el ticket como imagen (igual al impreso) o el texto para WhatsApp. Igual en el celular y en la PC.
 */
@Composable
fun SaleShareDialog(sale: Sale, ticket: Ticket, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    // La ventana se cierra al elegir: el trabajo sigue en el alcance de la app, no en el de la ventana.
    val scope = app.scope
    val measurer = rememberTextMeasurer()
    val logo = rememberTicketLogo(app.settings)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compartir ${sale.label.lowercase()}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ShareOption(Icons.Rounded.PictureAsPdf, Color(0xFFDC2626), "Factura en PDF (A4)", "Con tu logo a color. Se abre para verla, compartirla, imprimirla en hoja o guardarla.", true) {
                    onDismiss()
                    scope.launch {
                        val f = app.salePdf(sale.id)
                        if (f != null) app.openPdf(f, f.nameWithoutExtension) else app.toast("No se pudo crear el PDF")
                    }
                }
                ShareOption(Icons.Rounded.Receipt, MaterialTheme.colorScheme.primary, "Ticket (${app.settings.paperWidthMm} mm) como imagen", "Igual al que sale de la impresora.") {
                    onDismiss()
                    scope.launch {
                        val file = File(app.repo.docsDir, "Ticket ${if (sale.number > 0) Ticket.saleCode(sale.number) else "P${-sale.number}"}.png")
                        val ok = runCatching {
                            val img = TicketImage.render(ticket, logo, measurer)
                            withContext(app.platform.io) { app.platform.writePng(img, file) }
                        }.isSuccess
                        if (ok) app.platform.shareFile(file, "image/png", sale.label) else app.toast("No se pudo crear la imagen")
                        if (ok && app.platform.isDesktop) app.toast("Imagen lista: se abrió la carpeta")
                    }
                }
                ShareOption(Icons.Rounded.Sms, MaterialTheme.colorScheme.primary, "Texto por WhatsApp", "Un mensaje con el detalle de la venta.") {
                    onDismiss()
                    app.platform.shareText(ticket.preview(), sale.label)
                    if (app.platform.isDesktop) app.toast("Texto copiado: pégalo en WhatsApp")
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ShareOption(icon: ImageVector, tint: Color, title: String, detail: String, main: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (main) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(detail, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

/**
 * Botón de la barra de la venta: ícono arriba y nombre abajo, del mismo ancho que los demás,
 * para que Imprimir, Compartir, Devolver y Anular quepan en una sola fila del celular sin partirse.
 */
@Composable
fun SaleActionTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Column(
        modifier.height(58.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}

/** Íconos de la barra de la venta. */
internal val returnIcon: ImageVector get() = Icons.AutoMirrored.Rounded.AssignmentReturn
