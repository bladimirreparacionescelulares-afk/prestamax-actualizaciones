package com.vitrinapos.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

object QrCodes {
    /** Matriz del QR (sin margen); true = módulo negro. */
    fun matrix(text: String, level: ErrorCorrectionLevel = ErrorCorrectionLevel.M): BitMatrix =
        QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to level, EncodeHintType.CHARACTER_SET to "UTF-8"),
        )
}

/** Dibuja un código QR nítido, con fondo blanco y margen. */
@Composable
fun QrCodeImage(text: String, modifier: Modifier = Modifier, dark: Color = Color(0xFF111111)) {
    val m = remember(text) { QrCodes.matrix(text) }
    Canvas(modifier) {
        val quiet = 2
        val n = m.width + quiet * 2
        val cell = minOf(size.width, size.height) / n
        drawRect(Color.White, size = size)
        for (y in 0 until m.height) for (x in 0 until m.width) {
            if (m[x, y]) drawRect(dark, Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

/** Barras del Code 128 (sin margen): true = barra negra, una por módulo. */
fun code128Modules(text: String): BooleanArray {
    val m = com.google.zxing.oned.Code128Writer().encode(text, BarcodeFormat.CODE_128, 0, 1, mapOf(EncodeHintType.MARGIN to 0))
    return BooleanArray(m.width) { m[it, 0] }
}

/** Código de barras Code 128 como lo imprime la térmica: cada módulo mide [module] de ancho. */
@Composable
fun BarcodeImage(text: String, module: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val bars = remember(text) { code128Modules(text) }
    Canvas(modifier.width(module * bars.size)) {
        val w = size.width / bars.size
        var x = 0
        while (x < bars.size) {
            if (bars[x]) {
                var e = x
                while (e < bars.size && bars[e]) e++
                drawRect(Color(0xFF111111), Offset(x * w, 0f), Size((e - x) * w, size.height))
                x = e
            } else x++
        }
    }
}

/** Imagen en blanco y negro a partir de puntos (logo del ticket): [black](x, y) = punto negro. */
fun monoImage(width: Int, height: Int, black: (Int, Int) -> Boolean): androidx.compose.ui.graphics.ImageBitmap {
    val img = androidx.compose.ui.graphics.ImageBitmap(width, height)
    val canvas = androidx.compose.ui.graphics.Canvas(img)
    val white = androidx.compose.ui.graphics.Paint().apply { color = Color.White }
    val ink = androidx.compose.ui.graphics.Paint().apply { color = Color(0xFF111111) }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), white)
    for (y in 0 until height) {
        var x = 0
        while (x < width) {
            if (black(x, y)) {
                var e = x
                while (e < width && black(e, y)) e++
                canvas.drawRect(x.toFloat(), y.toFloat(), e.toFloat(), y + 1f, ink)
                x = e
            } else x++
        }
    }
    return img
}
