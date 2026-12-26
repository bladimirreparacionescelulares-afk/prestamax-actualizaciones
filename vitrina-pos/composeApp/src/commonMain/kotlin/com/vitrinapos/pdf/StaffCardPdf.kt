package com.vitrinapos.pdf

import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.PdfCanvas.TextAlign
import java.io.File

/**
 * El carnet de permisos (87) en PDF, del tamaño de una tarjeta (CR80: 85.6 × 54 mm). Frente: la banda verde con el logo y
 * el nombre del negocio, la foto (o las iniciales), el nombre, el cargo, el QR y abajo el código de barras (Code 128, para
 * los lectores que no leen QR); los dos llevan lo mismo. Reverso: las reglas y "Carnet #3 · impreso el 23 dic 2026".
 * [single]: uno solo (dos páginas: frente y reverso, para impresoras de tarjetas o cartulina). [sheet]: varios en hoja carta,
 * cada frente al lado de su reverso, con líneas para cortar.
 */
object StaffCardPdf {
    const val W = 242.6f
    const val H = 153f

    private const val GREEN = 0xFF0E7C66
    private const val GREEN_SOFT = 0xFFD8EEE8
    private const val INK = 0xFF1B2421
    private const val SOFT = 0xFF6B7471
    private const val HAIR = 0xFFDDE3E1
    private const val PHOTO_BG = 0xFFE3E8EF
    private const val PINK = 0xFFC2185B
    private const val CUT = 0xFFB8C0BD

    data class Card(val name: String, val role: String, val photo: File?, val token: String, val number: Long, val printed: String)

    fun single(c: PdfCanvas, business: String, logo: File?, card: Card) {
        front(c, 0f, 0f, business, logo, card)
        c.newPage()
        back(c, 0f, 0f, business, card)
    }

    fun sheet(c: PdfCanvas, business: String, logo: File?, cards: List<Card>) {
        val left = (c.pageWidth - (W * 2 + 18f)) / 2
        val gap = 16f
        val top = 70f
        val perPage = ((c.pageHeight - top - 30f + gap) / (H + gap)).toInt().coerceAtLeast(1)
        cards.chunked(perPage).forEachIndexed { page, chunk ->
            if (page > 0) c.newPage()
            c.text(left, 40f, "Carnets de permisos · ${business.ifBlank { "Mi negocio" }}", 12f, bold = true, color = INK)
            c.text(left, 55f, "Corta por las líneas y pega cada frente con su reverso (o imprime en cartulina por los dos lados).", 8.5f, color = SOFT)
            chunk.forEachIndexed { i, card ->
                val y = top + i * (H + gap)
                cutMarks(c, left, y)
                cutMarks(c, left + W + 18f, y)
                front(c, left, y, business, logo, card)
                back(c, left + W + 18f, y, business, card)
            }
        }
    }

    /** Una línea punteada alrededor de la tarjeta (por donde se corta). */
    private fun cutMarks(c: PdfCanvas, x: Float, y: Float) {
        val o = 4f
        fun dash(x1: Float, y1: Float, x2: Float, y2: Float) {
            val len = kotlin.math.hypot(x2 - x1, y2 - y1)
            var d = 0f
            while (d < len) {
                val e = (d + 4f).coerceAtMost(len)
                c.line(x1 + (x2 - x1) * d / len, y1 + (y2 - y1) * d / len, x1 + (x2 - x1) * e / len, y1 + (y2 - y1) * e / len, CUT, 0.5f)
                d += 7f
            }
        }
        dash(x - o, y - o, x + W + o, y - o); dash(x - o, y + H + o, x + W + o, y + H + o)
        dash(x - o, y - o, x - o, y + H + o); dash(x + W + o, y - o, x + W + o, y + H + o)
    }

    private fun initials(name: String) = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "VP" }

    /** El texto más grande que cabe en [max] (de [size] para abajo). */
    private fun fit(c: PdfCanvas, text: String, size: Float, max: Float, bold: Boolean, min: Float = 6f): Pair<String, Float> {
        var t = size
        while (t > min && c.textWidth(text, t, bold) > max) t -= 0.25f
        if (c.textWidth(text, t, bold) <= max) return text to t
        var s = text
        while (s.isNotEmpty() && c.textWidth("$s…", t, bold) > max) s = s.dropLast(1)
        return "$s…" to t
    }

    fun front(c: PdfCanvas, x: Float, y: Float, business: String, logo: File?, card: Card) {
        c.rect(x, y, W, H, 0xFFFFFFFF, 10f)
        // La banda verde de arriba (redonda arriba, recta abajo).
        c.rect(x, y, W, 44f, GREEN, 10f)
        c.rect(x, y + 24f, W, 20f, GREEN)
        c.rect(x + 10f, y + 8f, 28f, 28f, 0xFFFFFFFF, 6f)
        if (logo != null && logo.exists()) c.image(logo, x + 12f, y + 10f, 24f, 24f)
        else c.text(x + 24f, y + 26f, initials(business), 10.5f, bold = true, color = PINK, align = TextAlign.Center)
        val (biz, bs) = fit(c, business.ifBlank { "Mi negocio" }, 12f, W - 56f, true, 7f)
        c.text(x + 46f, y + 21f, biz, bs, bold = true, color = 0xFFFFFFFF)
        c.text(x + 46f, y + 34f, "Carnet de permisos", 7.5f, color = GREEN_SOFT)
        // La foto (o las iniciales).
        c.rect(x + 10f, y + 52f, 48f, 52f, PHOTO_BG, 7f)
        if (card.photo != null && card.photo.exists()) c.image(card.photo, x + 10f, y + 52f, 48f, 52f)
        else c.text(x + 34f, y + 84f, initials(card.name), 16f, bold = true, color = GREEN, align = TextAlign.Center)
        // El QR a la derecha.
        val q = 58f
        val qx = x + W - 10f - q
        val qy = y + 50f
        c.rect(qx - 0.7f, qy - 0.7f, q + 1.4f, q + 1.4f, HAIR, 6f)
        c.rect(qx, qy, q, q, 0xFFFFFFFF, 5.5f)
        val mx = com.vitrinapos.ui.components.QrCodes.matrix(card.token)
        val cell = (q - 8f) / mx.width
        for (yy in 0 until mx.height) for (xx in 0 until mx.width) if (mx[xx, yy]) c.rect(qx + 4f + xx * cell, qy + 4f + yy * cell, cell + 0.12f, cell + 0.12f, 0xFF111111)
        // El nombre, el cargo y cómo se usa.
        val textMax = qx - 6f - (x + 66f)
        val (n, ns) = fit(c, card.name, 11.5f, textMax, true, 7.5f)
        c.text(x + 66f, y + 64f, n, ns, bold = true, color = INK)
        val (r, rs) = fit(c, card.role, 8.5f, textMax, true, 6.5f)
        c.text(x + 66f, y + 77f, r, rs, bold = true, color = GREEN)
        c.text(x + 66f, y + 92f, "Pasa este carnet por el", 6.8f, color = SOFT)
        c.text(x + 66f, y + 101f, "lector para autorizar.", 6.8f, color = SOFT)
        // El código de barras abajo, con su margen blanco a los lados (lo pide el lector).
        val bars = com.vitrinapos.ui.components.code128Modules(card.token)
        val bx = x + 14f
        val bw = W - 28f
        val m = bw / bars.size
        var i = 0
        while (i < bars.size) {
            if (bars[i]) {
                var e = i
                while (e < bars.size && bars[e]) e++
                c.rect(bx + i * m, y + 114f, (e - i) * m, 28f, 0xFF111111)
                i = e
            } else i++
        }
    }

    fun back(c: PdfCanvas, x: Float, y: Float, business: String, card: Card) {
        c.rect(x, y, W, H, 0xFFFFFFFF, 10f)
        c.rect(x + 0.4f, y + 0.4f, W - 0.8f, H - 0.8f, 0xFFFFFFFF, 10f)
        c.text(x + 14f, y + 26f, "Carnet de permisos · Vitrina POS", 9.5f, bold = true, color = INK)
        val biz = fit(c, business.ifBlank { "este negocio" }, 7.6f, W - 90f, false, 6f).first
        listOf("• Solo sirve en $biz.", "• Da los mismos permisos que tiene su dueño.", "• No lo prestes ni lo dejes en la caja.", "• Si se pierde, avisa al dueño para anularlo.")
            .forEachIndexed { i, l -> c.text(x + 14f, y + 50f + i * 13f, l, 7.6f, color = INK) }
        c.text(x + 14f, y + 136f, "Carnet #${card.number} · impreso el ${card.printed}", 7.2f, color = SOFT)
    }
}
