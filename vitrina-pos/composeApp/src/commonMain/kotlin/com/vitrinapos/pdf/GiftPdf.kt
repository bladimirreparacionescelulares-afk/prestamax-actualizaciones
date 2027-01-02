package com.vitrinapos.pdf

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.db.GiftBatch
import com.vitrinapos.db.GiftCard
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.ui.components.QrCodes
import com.vitrinapos.ui.gift.GiftTemplate
import java.io.File

/**
 * Hoja carta con 10 tarjetas de regalo (3.5 × 2 pulgadas, como el papel precortado para tarjetas de presentación) y
 * marcas de corte. Con [back], después de cada hoja va la de atrás (las columnas al revés, para imprimir por los dos lados).
 */
object GiftPdf {
    const val PAGE_W = 612f
    const val PAGE_H = 792f
    const val CARD_W = 252f
    const val CARD_H = 144f
    private const val LEFT = 54f
    private const val TOP = 36f
    const val PER_PAGE = 10

    private fun Color.long() = toArgb().toLong() and 0xFFFFFFFFL

    fun pages(n: Int) = (n + PER_PAGE - 1) / PER_PAGE

    fun draw(
        c: PdfCanvas, s: AppSettings, batch: GiftBatch, cards: List<GiftCard>, t: GiftTemplate, background: File, logo: File?, back: Boolean,
    ) {
        val sym = s.currencySymbol
        val pages = cards.chunked(PER_PAGE)
        pages.forEachIndexed { p, page ->
            if (p > 0) c.newPage()
            page.forEachIndexed { i, card ->
                val x = LEFT + (i % 2) * CARD_W
                val y = TOP + (i / 2) * CARD_H
                front(c, s, batch, card, t, background, logo, x, y, sym)
            }
            cutMarks(c)
            c.text(PAGE_W / 2, PAGE_H - 14f, "${batch.name} · hoja ${p + 1} de ${pages.size} · corta por las marcas" +
                if (back) " · atrás: mensaje y condiciones" else "", 7f, color = 0xFF8A9590, align = PdfCanvas.TextAlign.Center)
            if (back) {
                c.newPage()
                page.forEachIndexed { i, _ ->
                    // Al voltear la hoja, la columna izquierda queda a la derecha.
                    val x = LEFT + (1 - i % 2) * CARD_W
                    val y = TOP + (i / 2) * CARD_H
                    backSide(c, s, batch, t, x, y)
                }
                cutMarks(c)
            }
        }
    }

    private fun front(c: PdfCanvas, s: AppSettings, b: GiftBatch, card: GiftCard, t: GiftTemplate, bg: File, logo: File?, x: Float, y: Float, sym: String) {
        val k = CARD_W / 336f
        c.image(bg, x, y, CARD_W, CARD_H)
        val left = x + (14f + t.inset) * k
        // Logo y nombre del negocio.
        if (logo != null) {
            c.rect(left, y + 12f * k, 26f * k, 26f * k, Color.White.long(), 5f * k)
            c.image(logo, left + 2f * k, y + 14f * k, 22f * k, 22f * k)
        } else {
            c.rect(left, y + 12f * k, 26f * k, 26f * k, t.logoBg.long(), 6f * k)
            c.text(left + 13f * k, y + 30f * k, initials(s.businessName), 9f, bold = true, color = t.logoFg.long(), align = PdfCanvas.TextAlign.Center)
        }
        c.text(left + 33f * k, y + 30f * k, s.businessName, 9.5f, bold = true, color = t.ink.long())
        // Lo que regala.
        c.text(left, y + 62f * k, b.title.ifBlank { t.title }.uppercase(), 7.5f, bold = true, color = t.accent.long())
        val what = if (b.kind == GiftCards.AMOUNT) Money.format(b.amount, sym) else com.vitrinapos.data.GiftItems.short(b.productName)
        // Al lado del QR (56 pt más su margen); si no cabe en una línea, la letra baja un poco.
        val room = CARD_W - (left - x) - 56f - 18f
        val size = if (c.textWidth(what, 15f, true) <= room) 15f else 13f
        val lines = wrap(c, what, size, room)
        lines.take(2).forEachIndexed { i, l -> c.text(left, y + (84f + i * 19f) * k, l, size, bold = true, color = t.ink.long()) }
        // Para / De.
        val py = y + CARD_H - 34f * k
        c.text(left, py, "Para:", 7f, color = t.ink.long())
        c.line(left + 22f, py + 1f, left + 82f, py + 1f, t.lines.long(), 0.5f)
        c.text(left + 90f, py, "De:", 7f, color = t.ink.long())
        c.line(left + 104f, py + 1f, left + 160f, py + 1f, t.lines.long(), 0.5f)
        // Código y vencimiento.
        c.text(left, y + CARD_H - 12f * k, card.code, 8.5f, bold = true, color = t.ink.long())
        b.expiresAt?.takeIf { it > 0 }?.let { c.text(x + CARD_W - 14f * k, y + CARD_H - 12f * k, "Vence ${Time.date(it)}", 7f, color = t.ink.long(), align = PdfCanvas.TextAlign.Right) }
        // QR.
        val q = 56f
        val qx = x + CARD_W - 14f * k - q
        val qy = y + 44f * k
        c.rect(qx, qy, q, q, Color.White.long(), 4f)
        val m = QrCodes.matrix(card.code)
        val cell = (q - 6f) / m.width
        for (yy in 0 until m.height) for (xx in 0 until m.width) if (m[xx, yy]) c.rect(qx + 3f + xx * cell, qy + 3f + yy * cell, cell + 0.15f, cell + 0.15f, 0xFF111111)
    }

    private fun backSide(c: PdfCanvas, s: AppSettings, b: GiftBatch, t: GiftTemplate, x: Float, y: Float) {
        val accent = if (t.id == "eleg" || t.id == "custom") 0xFF8F7434 else t.accent.long()
        c.rect(x, y, CARD_W, 6f, accent)
        var ty = y + 26f
        c.text(x + CARD_W / 2, ty, s.businessName, 10f, bold = true, align = PdfCanvas.TextAlign.Center)
        ty += 16f
        if (b.message.isNotBlank()) wrap(c, b.message, 9f, CARD_W - 30f).take(2).forEach { c.text(x + CARD_W / 2, ty, it, 9f, align = PdfCanvas.TextAlign.Center); ty += 12f }
        // Varios productos: atrás se dice todo lo que incluye.
        com.vitrinapos.data.GiftItems.contents(b.productName)?.let { all ->
            wrap(c, "Incluye: $all", 8f, CARD_W - 30f).take(2).forEach { c.text(x + CARD_W / 2, ty, it, 8f, bold = true, align = PdfCanvas.TextAlign.Center); ty += 11f }
        }
        ty += 4f
        val terms = listOfNotNull(
            b.expiresAt?.takeIf { it > 0 }?.let { "Válida hasta el ${Time.date(it)}." },
            "No se cambia por efectivo. Preséntela al usarla.",
            if (b.kind == GiftCards.AMOUNT) "Si sobra saldo, queda para la próxima." else null,
        ).joinToString(" ")
        wrap(c, terms, 7f, CARD_W - 30f).take(3).forEach { c.text(x + CARD_W / 2, ty, it, 7f, color = 0xFF6B7873, align = PdfCanvas.TextAlign.Center); ty += 9f }
        val contact = listOf(s.address, s.phone).filter { it.isNotBlank() }.joinToString(" · ")
        if (contact.isNotBlank()) c.text(x + CARD_W / 2, y + CARD_H - 12f, contact.take(70), 7f, color = 0xFF6B7873, align = PdfCanvas.TextAlign.Center)
    }

    /** Marcas de corte en los bordes de la hoja (fuera de las tarjetas). */
    private fun cutMarks(c: PdfCanvas) {
        val gray = 0xFF9AA5A0
        val xs = listOf(LEFT, LEFT + CARD_W, LEFT + 2 * CARD_W)
        val ys = (0..5).map { TOP + it * CARD_H }
        for (x in xs) { c.line(x, 6f, x, TOP - 6f, gray, 0.4f); c.line(x, ys.last() + 6f, x, PAGE_H - 22f, gray, 0.4f) }
        for (y in ys) { c.line(8f, y, LEFT - 6f, y, gray, 0.4f); c.line(LEFT + 2 * CARD_W + 6f, y, PAGE_W - 8f, y, gray, 0.4f) }
    }

    private fun initials(name: String) = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "V" }

    private fun wrap(c: PdfCanvas, text: String, size: Float, width: Float): List<String> {
        val out = mutableListOf<String>()
        var line = ""
        for (w in text.split(' ').filter { it.isNotEmpty() }) {
            val next = if (line.isEmpty()) w else "$line $w"
            if (c.textWidth(next, size, true) > width && line.isNotEmpty()) { out += line; line = w } else line = next
        }
        if (line.isNotEmpty()) out += line
        return out
    }
}
