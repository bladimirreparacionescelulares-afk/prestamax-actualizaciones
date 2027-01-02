package com.vitrinapos.pdf

import com.vitrinapos.data.Money
import com.vitrinapos.data.ScaleKeyboard
import com.vitrinapos.data.ScaleKeyboard.Paper
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.PdfCanvas.TextAlign

/**
 * La hoja del teclado de la báscula a tamaño real (para recortarla y ponerla debajo del plástico) y la lista de sus
 * productos en hoja. Las medidas salen de [ScaleKeyboard]; aquí todo va en puntos (1 mm = 72 / 25.4 puntos), sin escalar.
 */
object ScaleKeyboardPdf {
    private const val INK = 0xFF111111
    private const val KEYS = 0xFF333333
    private const val SOFT = 0xFF6B7471
    private const val CUT = 0xFF555555
    private const val HAIR = 0xFFE2E6E4
    private const val WHITE = 0xFFFFFFFF

    const val GRID_LINE = 0.7f      // las rayas de adentro (0.25 mm, como la hoja original)
    const val BORDER_LINE = 1.2f    // el borde del cuadro
    const val KEY_TEXT = 5.5f       // número y letra de cada tecla

    /** Qué lleva la hoja: [withProducts] (cada producto en su tecla) o vacía; [showKeys]: el número y la letra de cada tecla. */
    data class Options(val withProducts: Boolean, val showKeys: Boolean, val paper: Paper)

    private fun mm(v: Double): Float = ScaleKeyboard.mmToPt(v)

    /** La caja (mm desde la esquina de la tecla) donde va el nombre y el precio: con números y letras deja libre arriba y abajo. */
    fun labelBox(cell: ScaleKeyboard.Cell, showKeys: Boolean): DoubleArray {
        val side = 0.9
        val v = if (showKeys) 2.7 else 1.0
        return doubleArrayOf(cell.x + side, cell.y + v, cell.w - 2 * side, cell.h - 2 * v)
    }

    /** El nombre y el precio de una tecla acomodados en su caja (en puntos). */
    fun labelFor(cell: ScaleKeyboard.Cell, item: ScaleKeyboard.Item, symbol: String, showKeys: Boolean, m: ScaleKeyboard.Measure): ScaleKeyboard.Label {
        val b = labelBox(cell, showKeys)
        return ScaleKeyboard.fit(item.name, ScaleKeyboard.priceTexts(item.price, symbol), mm(b[2]), mm(b[3]), m)
    }

    fun drawSheet(c: PdfCanvas, o: Options, items: Map<Int, ScaleKeyboard.Item>, symbol: String, business: String, date: String) {
        val l = ScaleKeyboard.Layout(o.paper)
        val m = ScaleKeyboard.Measure { t, s, b -> c.textWidth(t, s, b) }

        // Arriba: qué es y cómo imprimirla (fuera de lo que se recorta).
        c.text(mm(l.cutLeft), mm(l.titleY), "Hoja del teclado · báscula Merkato MK-LPS1 (Rongta RLS1000)", 8f, bold = true, color = SOFT)
        c.text(mm(l.cutRight), mm(l.titleY), "Imprime a tamaño real (100 %)", 8f, color = SOFT, align = TextAlign.Right)

        // La línea de corte con la orejita.
        for ((a, b) in ScaleKeyboard.dashes(l.cutOutline())) c.line(mm(a.x), mm(a.y), mm(b.x), mm(b.y), CUT, 0.6f)

        // El cuadro: las rayas de adentro y el borde.
        val x0 = l.gridX; val y0 = l.gridY; val x1 = l.gridX + ScaleKeyboard.gridW; val y1 = l.gridY + ScaleKeyboard.gridH
        l.verticalLines().drop(1).dropLast(1).forEach { x -> c.line(mm(x), mm(y0), mm(x), mm(y1), INK, GRID_LINE) }
        l.horizontalLines().drop(1).dropLast(1).forEach { y -> c.line(mm(x0), mm(y), mm(x1), mm(y), INK, GRID_LINE) }
        val half = BORDER_LINE / 2
        c.line(mm(x0) - half, mm(y0), mm(x1) + half, mm(y0), INK, BORDER_LINE)
        c.line(mm(x0) - half, mm(y1), mm(x1) + half, mm(y1), INK, BORDER_LINE)
        c.line(mm(x0), mm(y0), mm(x0), mm(y1), INK, BORDER_LINE)
        c.line(mm(x1), mm(y0), mm(x1), mm(y1), INK, BORDER_LINE)

        for (cell in ScaleKeyboard.cells) {
            val cx = x0 + cell.x; val cy = y0 + cell.y
            if (o.showKeys) {
                c.text(mm(cx + 0.8), mm(cy + 0.7) + KEY_TEXT * 0.75f, cell.key.toString(), KEY_TEXT, color = KEYS)
                when (val ch = ScaleKeyboard.keyChar(cell.key)) {
                    null -> {}
                    ScaleKeyboard.ARROW_RIGHT, ScaleKeyboard.ARROW_LEFT -> arrow(c, cx + 0.8, cy + cell.h - 1.5, ch == ScaleKeyboard.ARROW_RIGHT)
                    else -> c.text(mm(cx + 0.8), mm(cy + cell.h - 0.9), ch, KEY_TEXT, color = KEYS)
                }
            }
            val item = if (o.withProducts) items[cell.key] else null
            if (item != null) {
                val label = labelFor(cell, item, symbol, o.showKeys, m)
                val b = labelBox(cell, o.showKeys)
                val centerX = mm(x0 + b[0] + b[2] / 2)
                val top = mm(y0 + b[1]) + (mm(b[3]) - label.height) / 2
                label.lines.forEachIndexed { i, line ->
                    c.text(centerX, top + i * label.lineH + label.size * 0.86f, line, label.size, bold = true, color = INK, align = TextAlign.Center)
                }
                label.price?.let { p ->
                    c.text(centerX, top + label.lines.size * label.lineH + label.priceSize * 1.05f, p, label.priceSize, color = KEYS, align = TextAlign.Center)
                }
            }
        }

        // Abajo: las tijeras con "Recorta por la línea de puntos…" y la raya de 5 cm.
        scissors(c, l.cutLeft, l.footerY)
        val textX = mm(l.cutLeft + 5.5)
        val room = mm(l.rulerX1 - 6.0) - textX
        var footer = "Recorta por la línea de puntos · ${business.ifBlank { "Hoja del teclado" }} · $date"
        var fs = 8f
        while (fs > 6f && c.textWidth(footer, fs) > room) fs -= 0.5f
        while (footer.length > 10 && c.textWidth(footer, fs) > room) footer = footer.dropLast(2).trimEnd() + "…"
        c.text(textX, mm(l.footerY), footer, fs, color = SOFT)
        ruler(c, l.rulerX1, l.rulerX2, l.footerY)
    }

    /** La raya de 5 cm: de punta a punta mide exactamente [ScaleKeyboard.RULER_MM] mm, con una marca en cada centímetro. */
    private fun ruler(c: PdfCanvas, x1: Double, x2: Double, y: Double) {
        c.line(mm(x1), mm(y), mm(x2), mm(y), INK, 1f)
        var x = x1
        var i = 0
        while (x <= x2 + 1e-6) {
            val h = if (i == 0 || i == 5) 1.8 else 0.9
            c.line(mm(x), mm(y), mm(x), mm(y - h), INK, 0.6f)
            x += 10.0; i++
        }
        c.text(mm((x1 + x2) / 2), mm(y - 1.6), "5 cm", 7f, color = INK, align = TextAlign.Center)
    }

    /** Las flechas de las teclas 61 y 62 (la letra del PDF no las trae): 3.6 mm de largo. */
    private fun arrow(c: PdfCanvas, x: Double, y: Double, right: Boolean) {
        val len = 3.6
        c.line(mm(x), mm(y), mm(x + len), mm(y), KEYS, 0.6f)
        val tip = if (right) x + len else x
        val back = if (right) tip - 0.9 else tip + 0.9
        c.line(mm(tip), mm(y), mm(back), mm(y - 0.6), KEYS, 0.6f)
        c.line(mm(tip), mm(y), mm(back), mm(y + 0.6), KEYS, 0.6f)
    }

    /** Unas tijeras pequeñas (dos anillos y dos hojas cruzadas) con la base en [y]. */
    private fun scissors(c: PdfCanvas, x: Double, y: Double) {
        fun ring(cx: Double, cy: Double) {
            c.rect(mm(cx - 0.75), mm(cy - 0.75), mm(1.5), mm(1.5), SOFT, mm(0.75))
            c.rect(mm(cx - 0.42), mm(cy - 0.42), mm(0.84), mm(0.84), WHITE, mm(0.42))
        }
        ring(x + 0.8, y - 2.4)
        ring(x + 0.8, y - 0.3)
        c.line(mm(x + 1.4), mm(y - 2.1), mm(x + 4.2), mm(y - 0.5), SOFT, 0.7f)
        c.line(mm(x + 1.4), mm(y - 0.6), mm(x + 4.2), mm(y - 2.2), SOFT, 0.7f)
    }

    // ---------- La lista en hoja ----------

    private const val LM = 46f
    private const val ROW = 21f

    /** Tamaño de la hoja de la lista: de pie (carta 612 × 792 o A4 595 × 842 puntos). */
    fun listSize(paper: Paper): Pair<Float, Float> = paper.hPt to paper.wPt

    /** Cuántos productos caben en cada hoja de la lista (la primera lleva el título). */
    fun listPages(paper: Paper, count: Int): List<IntRange> {
        val (_, h) = listSize(paper)
        val first = ((h - LM - 94f - 60f) / ROW).toInt()
        val other = ((h - LM - 46f - 60f) / ROW).toInt()
        val out = ArrayList<IntRange>()
        var i = 0
        if (count == 0) return listOf(IntRange.EMPTY)
        while (i < count) {
            val n = if (out.isEmpty()) first else other
            out += i until minOf(count, i + n)
            i += n
        }
        return out
    }

    fun drawList(c: PdfCanvas, paper: Paper, items: List<ScaleKeyboard.Item>, symbol: String, business: String, updated: String) {
        val w = c.pageWidth
        val right = w - LM
        val xKey = LM; val xCode = LM + 58f; val xName = LM + 136f
        val nameMax = right - 80f - xName
        val pages = listPages(paper, items.size)
        pages.forEachIndexed { p, range ->
            if (p > 0) c.newPage()
            var y: Float
            if (p == 0) {
                c.text(LM, LM + 18f, "Productos de la báscula", 18f, bold = true, color = INK)
                c.text(LM, LM + 36f, "${business.ifBlank { "Mi Tienda" }} · actualizada $updated", 10f, color = SOFT)
                y = LM + 72f
            } else {
                c.text(LM, LM + 12f, "Productos de la báscula (sigue)", 11f, bold = true, color = SOFT)
                y = LM + 34f
            }
            c.text(xKey, y, "Tecla", 10f, bold = true, color = SOFT)
            c.text(xCode, y, "Código", 10f, bold = true, color = SOFT)
            c.text(xName, y, "Producto", 10f, bold = true, color = SOFT)
            c.text(right, y, "Precio/lb", 10f, bold = true, color = SOFT, align = TextAlign.Right)
            y += 6f
            c.line(LM, y, right, y, INK, 1.2f)
            for (i in range) {
                val it = items[i]
                c.text(xKey, y + 14.5f, it.key?.toString() ?: "—", 11f, bold = true, color = INK)
                c.text(xCode, y + 14.5f, it.code, 11f, color = INK)
                var name = it.name
                if (c.textWidth(name, 11f) > nameMax) {
                    while (name.length > 1 && c.textWidth("$name…", 11f) > nameMax) name = name.dropLast(1)
                    name = name.trimEnd() + "…"
                }
                c.text(xName, y + 14.5f, name, 11f, color = INK)
                c.text(right, y + 14.5f, Money.format(it.price, symbol), 11f, color = INK, align = TextAlign.Right)
                y += ROW
                c.line(LM, y, right, y, HAIR, 0.6f)
            }
            if (p == pages.lastIndex) {
                val n = items.size
                y += 18f
                c.text(LM, y, if (n == 0) "No hay productos por peso con número de báscula." else if (n == 1) "1 producto" else "$n productos", 10.5f, bold = true, color = INK)
                if (items.any { it.key == null }) c.text(LM, y + 14f, "— : sin tecla en el teclado (su número pasa de 112): se llama en la báscula por su código.", 9f, color = SOFT)
            }
            c.text(right, c.pageHeight - 28f, "Página ${p + 1} de ${pages.size}", 8f, color = SOFT, align = TextAlign.Right)
        }
    }
}
