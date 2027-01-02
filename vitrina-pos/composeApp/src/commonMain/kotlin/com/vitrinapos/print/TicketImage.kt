package com.vitrinapos.print

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.vitrinapos.ui.components.QrCodes
import com.vitrinapos.ui.components.code128Modules
import kotlin.math.roundToInt

/**
 * El ticket como imagen (2.6), igual al que sale de la impresora: letra de ancho fijo, franjas negras,
 * el logo en puntos y los códigos QR y de barras. Sirve para compartirlo por WhatsApp.
 */
object TicketImage {
    private val ink = Color(0xFF111111)

    fun render(t: Ticket, logo: MonoBitmap?, measurer: TextMeasurer): ImageBitmap {
        val fontPx = 34f
        val density = Density(1f)
        fun style(bold: Boolean, big: Boolean) = TextStyle(
            fontFamily = FontFamily.Monospace, fontSize = (if (big) fontPx * 2 else fontPx).sp,
            fontWeight = if (bold || big) FontWeight.Bold else FontWeight.Normal, color = ink,
        )
        // Ancho de una letra: la impresora usa 12 puntos por letra, así que un punto = charW / 12.
        val charW = measurer.measure("0".repeat(t.width), style(false, false), softWrap = false, density = density).size.width.toFloat() / t.width
        val dot = charW / 12f
        val margin = (charW * 2).roundToInt()
        val paperW = charW * t.width
        val lineH = fontPx * 1.35f
        // El QR del mismo tamaño que lo imprime la impresora (módulos x puntos por módulo, con su margen).
        fun qrSide(data: String) = (t.qrModules(data) + 4) * t.qrModuleDots(data) * dot

        // La franja negra lleva negro de más arriba y abajo, como en la impresora.
        val pad = Ticket.BAND_PAD_DOTS * dot
        fun textH(l: Ticket.Line): Float = when (l.style) { Ticket.Style.Big -> fontPx * 2.4f; Ticket.Style.Tall -> lineH * 2; else -> if (l.tight) fontPx * 1.17f else lineH }
        fun heightOf(i: Int): Float {
            val l = t.lines[i]
            val (top, bottom) = t.bandEdges(i)
            return when {
                l.logo -> if (logo != null) logo.height * dot + lineH * 0.5f else 0f
                l.qr != null -> qrSide(l.qr) + lineH * 0.6f
                l.barcode != null -> 64 * dot + lineH * 0.3f
                else -> textH(l) + (if (top) pad else 0f) + (if (bottom) pad else 0f)
            }
        }
        val w = (paperW + margin * 2).roundToInt()
        val h = (t.lines.indices.sumOf { heightOf(it).toDouble() }.toFloat() + margin * 2).roundToInt()
        val img = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(img), Size(w.toFloat(), h.toFloat())) {
            drawRect(Color.White)
            var y = margin.toFloat()
            val left = margin.toFloat()
            for ((i, l) in t.lines.withIndex()) {
                val lh = heightOf(i)
                when {
                    l.logo -> if (logo != null) {
                        val x0 = left + (paperW - logo.width * dot) / 2
                        for (yy in 0 until logo.height) {
                            var x = 0
                            while (x < logo.width) {
                                if (logo[x, yy]) {
                                    var e = x
                                    while (e < logo.width && logo[e, yy]) e++
                                    drawRect(ink, Offset(x0 + x * dot, y + yy * dot), Size((e - x) * dot + 0.3f, dot + 0.3f))
                                    x = e
                                } else x++
                            }
                        }
                    }
                    l.qr != null -> {
                        val m = QrCodes.matrix(l.qr)
                        val side = qrSide(l.qr)
                        val cell = side / (m.width + 4)
                        val x0 = left + (paperW - side) / 2 + cell * 2
                        val y0 = y + cell * 2
                        for (yy in 0 until m.height) for (xx in 0 until m.width) if (m[xx, yy]) drawRect(ink, Offset(x0 + xx * cell, y0 + yy * cell), Size(cell + 0.3f, cell + 0.3f))
                    }
                    l.barcode != null -> {
                        val bars = code128Modules(l.barcode)
                        val module = dot * t.barcodeModuleDots(l.barcode)
                        val x0 = left + (paperW - bars.size * module) / 2
                        bars.forEachIndexed { i, b -> if (b) drawRect(ink, Offset(x0 + i * module, y), Size(module + 0.2f, 64 * dot)) }
                    }
                    else -> {
                        val big = l.style == Ticket.Style.Big
                        val text = t.aligned(l)
                        if (l.inverse) drawRect(ink, Offset(left, y), Size(paperW, lh))
                        val st = style(l.style != Ticket.Style.Normal, big).let { if (l.inverse) it.copy(color = Color.White) else it }
                        val laid = measurer.measure(text, st, softWrap = false, density = density)
                        val top = if (t.bandEdges(i).first) pad else 0f
                        val th = textH(l)
                        if (l.style == Ticket.Style.Tall) {
                            // Doble alto, el mismo ancho: la letra se estira hacia abajo.
                            withTransform({ scale(1f, 2f, Offset(left, y + top)) }) { drawText(laid, topLeft = Offset(left, y + top + (th / 2 - laid.size.height) / 2)) }
                        } else drawText(laid, topLeft = Offset(left, y + top + (th - laid.size.height) / 2))
                    }
                }
                y += lh
            }
        }
        return img
    }
}
