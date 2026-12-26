package com.vitrinapos.print

import kotlin.math.roundToInt

/** Imagen de un bit por punto: true = punto negro (lo que quema la impresora térmica). */
class MonoBitmap(val width: Int, val height: Int, val dots: BooleanArray) {
    operator fun get(x: Int, y: Int) = dots[y * width + x]
}

/**
 * Logo para el ticket térmico (2.6): la impresora solo imprime puntos negros, así que el logo a color
 * se pasa a escala de grises, se le estira el contraste y se trama (Floyd–Steinberg) para que los degradados
 * se vean como sombras y no como manchas.
 */
object LogoRaster {
    /** Puntos de ancho del papel: 58 mm = 384, 80 mm = 576 (impresoras de 203 ppp). */
    fun paperDots(paperMm: Int) = if (paperMm <= 58) 384 else 576

    /** Ancho del logo en el ticket: un poco más de la mitad del papel, como en los recibos de tienda. */
    fun logoDots(paperMm: Int) = if (paperMm <= 58) 224 else 300

    /**
     * [pixels] en ARGB (como los da una imagen), [w] x [h]. El fondo transparente queda blanco.
     * El resultado cabe en [maxWidth] x [maxHeight] puntos sin deformarse; el ancho es múltiplo de 8.
     */
    fun fromArgb(pixels: IntArray, w: Int, h: Int, maxWidth: Int, maxHeight: Int = maxWidth): MonoBitmap {
        require(w > 0 && h > 0 && pixels.size >= w * h) { "Imagen vacía" }
        // Se agranda o se achica para ocupar el espacio del logo sin deformarse.
        val scale = minOf(maxWidth.toDouble() / w, maxHeight.toDouble() / h)
        val tw = ((w * scale).roundToInt().coerceIn(8, maxWidth) + 7) / 8 * 8
        val th = (h * scale).roundToInt().coerceIn(1, maxHeight)
        // Escala de grises por promedio del área que cubre cada punto (sobre fondo blanco).
        val gray = FloatArray(tw * th)
        for (y in 0 until th) for (x in 0 until tw) {
            val x0 = x * w / tw; val x1 = maxOf(x0 + 1, (x + 1) * w / tw)
            val y0 = y * h / th; val y1 = maxOf(y0 + 1, (y + 1) * h / th)
            var sum = 0f; var n = 0
            for (yy in y0 until minOf(y1, h)) for (xx in x0 until minOf(x1, w)) {
                val p = pixels[yy * w + xx]
                val a = (p ushr 24 and 0xFF) / 255f
                val lum = 0.299f * (p shr 16 and 0xFF) + 0.587f * (p shr 8 and 0xFF) + 0.114f * (p and 0xFF)
                sum += a * lum + (1 - a) * 255f; n++
            }
            gray[y * tw + x] = if (n == 0) 255f else sum / n
        }
        // Contraste: se estira el tono del logo (sin contar el blanco del fondo).
        // Un logo de letras o líneas queda negro y nítido; uno con zonas grandes de color (un círculo, un fondo)
        // las deja en gris tramado: así no sale una mancha negra que tapa el dibujo y gasta el papel térmico.
        val inked = gray.filter { it < 250f }
        if (inked.isNotEmpty()) {
            val lo = inked.min(); val hi = maxOf(inked.max(), lo + 1f)
            val darkShare = inked.count { it < lo + (hi - lo) * 0.35f }.toFloat() / gray.size
            val floor = if (darkShare > 0.25f) 95f else 0f
            for (i in gray.indices) if (gray[i] < 250f) gray[i] = (floor + (gray[i] - lo) / (hi - lo) * (240f - floor)).coerceIn(0f, 255f)
        }
        // Tramado Floyd–Steinberg.
        val dots = BooleanArray(tw * th)
        for (y in 0 until th) for (x in 0 until tw) {
            val i = y * tw + x
            val old = gray[i]
            val black = old < 128f
            dots[i] = black
            val err = old - (if (black) 0f else 255f)
            if (x + 1 < tw) gray[i + 1] += err * 7 / 16
            if (y + 1 < th) {
                if (x > 0) gray[i + tw - 1] += err * 3 / 16
                gray[i + tw] += err * 5 / 16
                if (x + 1 < tw) gray[i + tw + 1] += err * 1 / 16
            }
        }
        return MonoBitmap(tw, th, dots)
    }

    /** Filas de puntos de cada tira del logo (cada tira es su propio GS v 0). */
    const val STRIP_ROWS = 24

    /**
     * Comando ESC/POS para imprimir el logo centrado (GS v 0, imagen de puntos), en tiras de [STRIP_ROWS] filas.
     * Una sola imagen grande (unos 7 KB) la rechazan algunas impresoras de tickets cuando les llega por partes (la cola
     * de la Mac la manda así): imprimen los puntos como letras raras y pueden quedar trabadas el resto del ticket.
     * En tiras pequeñas cada orden llega entera y, si una fallara, solo se pierde esa tira.
     */
    fun escPos(m: MonoBitmap): ByteArray {
        val bytesPerRow = m.width / 8
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B, 0x61, 0x01))                                    // centrado
        var y0 = 0
        while (y0 < m.height) {
            val rows = minOf(STRIP_ROWS, m.height - y0)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00,
                (bytesPerRow and 0xFF).toByte(), (bytesPerRow shr 8 and 0xFF).toByte(),
                (rows and 0xFF).toByte(), (rows shr 8 and 0xFF).toByte()))
            for (y in y0 until y0 + rows) for (bx in 0 until bytesPerRow) {
                var b = 0
                for (bit in 0 until 8) if (m[bx * 8 + bit, y]) b = b or (0x80 ushr bit)
                out.write(b)
            }
            y0 += rows
        }
        out.write(byteArrayOf(0x1B, 0x61, 0x00))                                    // vuelve a la izquierda
        return out.toByteArray()
    }
}
