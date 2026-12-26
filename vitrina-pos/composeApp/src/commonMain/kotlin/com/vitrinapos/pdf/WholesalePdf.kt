package com.vitrinapos.pdf

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Money
import com.vitrinapos.data.Wholesale
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.PdfCanvas.TextAlign
import java.io.File

/**
 * Lista de precios por mayor (85), en A4: el nombre y el logo del negocio, la fecha, y por categoría cada producto con
 * "desde N", el precio normal tachado y el de por mayor en negrita. Para compartir por WhatsApp, guardar o imprimir.
 */
object WholesalePdf {
    private const val INK = 0xFF1B1F1E
    private const val SOFT = 0xFF6B7471
    private const val HAIR = 0xFFE2E6E4
    private const val PINK = 0xFFF9DCE6
    private const val PINK_INK = 0xFFC2185B

    private const val M = 44f
    private const val TOP = 40f
    private const val BOTTOM = 36f
    private const val ROW = 22f
    private const val CAT = 26f

    fun draw(c: PdfCanvas, s: AppSettings, logo: File?, groups: List<Wholesale.PriceGroup>, date: String) {
        val right = c.pageWidth - M
        val priceX = right
        val normalX = right - 96f
        val fromX = right - 190f
        val nameMax = fromX - 70f - M
        val name = s.businessName.ifBlank { "Mi Tienda" }
        val sym = s.currencySymbol
        val bottom = c.pageHeight - BOTTOM - 24f
        var page = 1

        fun header(first: Boolean): Float {
            if (!first) {
                c.text(M, TOP + 10f, name, 10f, true, INK)
                c.text(right, TOP + 10f, "Lista de precios por mayor · $date", 8.5f, false, SOFT, TextAlign.Right)
                c.line(M, TOP + 18f, right, TOP + 18f, HAIR, 0.6f)
                return TOP + 34f
            }
            val size = 52f
            if (logo != null) c.image(logo, right - size, TOP, size, size)
            else {
                c.rect(right - size, TOP, size, size, PINK, 10f)
                val initials = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "VP" }
                c.text(right - size / 2, TOP + 32f, initials, 15f, true, PINK_INK, TextAlign.Center)
            }
            var t = 22f
            while (t > 12f && c.textWidth(name, t, true) > right - size - 16f - M) t -= 0.5f
            c.text(M, TOP + 22f, name, t, true, INK)
            c.text(M, TOP + 40f, "Lista de precios por mayor · $date", 11f, false, SOFT)
            c.text(M, TOP + 72f, "Por mayor desde la cantidad indicada, o para clientes por mayor.", 10f, false, SOFT)
            return TOP + 92f
        }

        fun footer() {
            val fy = c.pageHeight - BOTTOM
            c.text(c.pageWidth / 2, fy, (if (s.pricesIncludeTax || s.taxRate <= 0) "Precios con ${s.taxName} incluido" else "Precios sin ${s.taxName}") + " · Página $page", 8.5f, false, SOFT, TextAlign.Center)
        }

        var y = header(true)
        if (groups.isEmpty()) c.text(M, y + 14f, "No hay productos con precio por mayor.", 11f, false, SOFT)
        for (g in groups) {
            if (y + CAT + ROW > bottom) { footer(); c.newPage(); page++; y = header(false) }
            c.text(M, y + 14f, g.category.uppercase(), 9f, true, SOFT)
            y += CAT
            for (r in g.rows) {
                if (y + ROW > bottom) { footer(); c.newPage(); page++; y = header(false); c.text(M, y + 14f, g.category.uppercase() + " (sigue)", 9f, true, SOFT); y += CAT }
                val base = y + 13f
                c.text(M, base, ellipsize(c, r.name, 11f, nameMax), 11f, false, INK)
                r.from?.let { c.text(fromX, base, "desde $it", 10f, false, SOFT) }
                val normal = Money.whole(r.normal, sym).let { if (r.normal % 100 != 0L) Money.format(r.normal, sym) else it }
                c.text(normalX, base, normal, 10f, false, SOFT, TextAlign.Right)
                val w = c.textWidth(normal, 10f)
                c.line(normalX - w, base - 3.4f, normalX, base - 3.4f, SOFT, 0.8f)
                val price = Money.whole(r.wholesale, sym).let { if (r.wholesale % 100 != 0L) Money.format(r.wholesale, sym) else it }
                c.text(priceX, base, price, 11.5f, true, INK, TextAlign.Right)
                y += ROW
                c.line(M, y - 3f, right, y - 3f, HAIR, 0.6f)
            }
            y += 8f
        }
        footer()
    }

    private fun ellipsize(c: PdfCanvas, text: String, size: Float, max: Float): String {
        if (c.textWidth(text, size) <= max) return text
        var t = text
        while (t.isNotEmpty() && c.textWidth("$t…", size) > max) t = t.dropLast(1)
        return "$t…"
    }
}
