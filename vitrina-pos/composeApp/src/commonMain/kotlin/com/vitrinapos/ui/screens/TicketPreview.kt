package com.vitrinapos.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.print.MonoBitmap
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.BarcodeImage
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.monoImage
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

/**
 * Vista previa del ticket, igual a como sale impreso: las mismas líneas que recibe la impresora, la letra grande al
 * doble, las franjas negras, el logo en puntos (si se pasa [logo]) y los códigos QR y de barras.
 *
 * El papel se ve siempre completo: si el espacio es más angosto que el papel (un celular, o la letra del teléfono en
 * grande), toda la vista se achica en proporción (letra, logo y QR), nunca se corta. Con [zoomable] se puede acercar
 * con dos dedos o con doble toque; acercado, se desliza de lado. Con [maxScale] > 1 el papel crece hasta ese tanto si
 * sobra espacio (en la computadora, para que se lea mejor).
 */
@Composable
fun TicketPreview(ticket: Ticket, modifier: Modifier = Modifier, logo: MonoBitmap? = null, zoomable: Boolean = false, maxScale: Float = 1f) {
    val base = if (ticket.width > 32) 10f else 12f
    val ink = Color(0xFF1B1B1B)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Ancho de una letra (en píxeles) con la letra [size]: la impresora usa 12 puntos por letra.
    fun charPx(size: Float) = measurer.measure(
        "0".repeat(ticket.width), TextStyle(fontFamily = FontFamily.Monospace, fontSize = size.sp, letterSpacing = 0.sp), softWrap = false,
    ).size.width.toFloat() / ticket.width
    val natural = remember(ticket.width, density) { charPx(base) }
    val logoImg = remember(logo) { logo?.let { monoImage(it.width, it.height) { x, y -> it[x, y] } } }
    var zoom by remember(ticket) { mutableFloatStateOf(1f) }
    val gestures = if (!zoomable) Modifier else Modifier
        .pointerInput(Unit) {
            // Dos dedos: acercar o alejar (entre 1x y 3x). Con un dedo no se toca nada: la ventana sigue deslizando.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } >= 2) {
                        val z = event.calculateZoom()
                        if (z != 1f) zoom = (zoom * z).coerceIn(1f, 3f)
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1.05f) 1f else 2f }) }
    BoxWithConstraints(modifier.then(gestures)) {
        val avail = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else Float.POSITIVE_INFINITY
        val fit = minOf(maxScale.coerceAtLeast(1f), avail / (natural * ticket.width))
        val scale = fit * zoom
        // La letra que cabe: se mide de nuevo a ese tamaño (el redondeo de la letra no siempre es exacto).
        val sized = remember(scale, natural, density) {
            var fs = base * scale
            var cw = charPx(fs)
            val limit = natural * scale
            if (cw > limit) { fs *= limit / cw * 0.995f; cw = charPx(fs) }
            fs to cw
        }
        val fontSize = sized.first
        val charW = with(density) { sized.second.toDp() }
        val dot = charW / 12f
        val paper = @Composable {
            Column(Modifier.width(charW * ticket.width)) {
                ticket.lines.forEachIndexed { i, line ->
                    val big = line.style == Ticket.Style.Big
                    val tall = line.style == Ticket.Style.Tall
                    // La franja negra lleva negro de más arriba y abajo, como en la impresora (Ticket.BAND_PAD_DOTS puntos).
                    val (top, bottom) = ticket.bandEdges(i)
                    when {
                        line.logo -> if (logoImg != null && logo != null) Box(Modifier.fillMaxWidth().padding(bottom = 6.dp * scale), contentAlignment = Alignment.Center) {
                            Image(logoImg, "Logo", Modifier.width(dot * logo.width).height(dot * logo.height), filterQuality = FilterQuality.None)
                        }
                        line.qr != null -> Box(Modifier.fillMaxWidth().padding(vertical = 6.dp * scale), contentAlignment = Alignment.Center) {
                            // Del mismo tamaño que lo imprime la impresora: módulos x puntos por módulo (con su margen blanco).
                            val side = remember(line.qr, ticket.width) { (ticket.qrModules(line.qr) + 4) * ticket.qrModuleDots(line.qr) }
                            QrCodeImage(line.qr, Modifier.size(dot * side))
                        }
                        line.barcode != null -> Box(Modifier.fillMaxWidth().padding(top = 4.dp * scale), contentAlignment = Alignment.Center) {
                            BarcodeImage(line.barcode, dot * ticket.barcodeModuleDots(line.barcode), Modifier.height(dot * 64))
                        }
                        else -> {
                            val size = (if (big) fontSize * 2 else fontSize).sp
                            // Las líneas pegadas (el recuadro del total) sin espacio entre ellas, como en la impresora.
                            val lh = (if (big) fontSize * 2.4f else if (line.tight) fontSize * 1.17f else fontSize * 1.4f).sp
                            val text = @Composable { m: Modifier ->
                                Text(
                                    ticket.aligned(line),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = size,
                                    lineHeight = lh,
                                    fontWeight = if (line.style == Ticket.Style.Normal) FontWeight.Normal else FontWeight.Bold,
                                    // Sin el espaciado extra de la letra de la app: cada letra ocupa lo mismo que en la impresora.
                                    letterSpacing = 0.sp,
                                    color = if (line.inverse) Color.White else ink,
                                    softWrap = false,
                                    maxLines = 1,
                                    overflow = TextOverflow.Clip,
                                    modifier = m,
                                )
                            }
                            val band = if (line.inverse) Modifier.fillMaxWidth().background(ink)
                                .padding(top = if (top) dot * Ticket.BAND_PAD_DOTS else 0.dp, bottom = if (bottom) dot * Ticket.BAND_PAD_DOTS else 0.dp) else Modifier
                            if (tall) {
                                // Doble alto y el ancho de siempre: la letra se estira hacia abajo.
                                val h = with(density) { lh.toDp() }
                                Box(band.height(h * 2)) {
                                    text(Modifier.graphicsLayer { scaleY = 2f; transformOrigin = TransformOrigin(0f, 0f) })
                                }
                            } else text(band)
                        }
                    }
                }
            }
        }
        if (zoom > 1.01f) Box(Modifier.touchHorizontalScroll(rememberScrollState())) { paper() } else paper()
    }
}

/**
 * Ventana con la vista previa de un ticket (comprobante del taller, corte de caja…): casi de lado a lado en el celular,
 * el papel completo del ancho que cabe, se desliza hacia abajo y se puede acercar con dos dedos.
 * Los botones quedan siempre a la vista abajo.
 */
@Composable
fun TicketPreviewDialog(
    title: String, ticket: Ticket, logo: MonoBitmap?, onDismiss: () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        TicketPreviewCard(title, ticket, logo, confirmButton, dismissButton)
    }
}

/** El contenido de [TicketPreviewDialog]: título, el papel que se desliza y los botones. */
@Composable
fun TicketPreviewCard(
    title: String, ticket: Ticket, logo: MonoBitmap?,
    confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit = {}, modifier: Modifier = Modifier,
) {
    // En el celular deja 10 dp a cada lado; en la computadora no pasa de un ancho cómodo.
    Box(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 20.dp), contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 520.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(top = 18.dp, bottom = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 18.dp))
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.weight(1f, fill = false).padding(horizontal = 10.dp).fillMaxWidth()
                        .background(Color.White, RoundedCornerShape(8.dp)).touchVerticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    TicketPreview(ticket, Modifier.padding(horizontal = 8.dp, vertical = 14.dp), logo, zoomable = true, maxScale = 1.3f)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    dismissButton(); Spacer(Modifier.width(4.dp)); confirmButton()
                }
            }
        }
    }
}
