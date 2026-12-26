package com.vitrinapos.pdf

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Money
import com.vitrinapos.data.fmtQty
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.PdfCanvas.TextAlign
import com.vitrinapos.ui.components.QrCodes
import java.io.File

/**
 * Documento A4 compacto (2.6): cotizaciones y facturas con el mismo diseño.
 * Una línea delgada por producto para que quepan muchos por hoja; el encabezado completo solo en la primera hoja
 * y los importes (subtotal, descuento, sin ITBIS, exento, ITBIS y total) una sola vez, al final.
 */
object DocPdf {
    private const val INK = 0xFF1B1F1E
    private const val SOFT = 0xFF6B7471
    private const val HAIR = 0xFFE2E6E4
    private const val BRAND = 0xFF0E7C66
    private const val BRAND_SOFT = 0xFFEFF6F3
    private const val RED = 0xFFB3261E

    private const val M = 36f          // margen izquierdo y derecho
    private const val TOP = 30f
    private const val BOTTOM = 30f
    private const val ROW = 14.5f      // alto de cada producto
    private const val FOOT = 22f       // pie con "Página 1 de 2"

    /** [rate]: tasa de ITBIS de la línea (18, 16) cuando se sabe; con tasas distintas en el documento sale al lado del nombre. */
    /** [unit]: "lb", "kg"… en lo que se vende por peso (la cantidad sale con 3 decimales y la unidad). */
    /** [qtyText]: la cantidad escrita ("2 fundas (200)" en un pedido); vacío = el número. */
    class Row(val code: String, val name: String, val qty: Double, val price: Long, val amount: Long, val exempt: Boolean = false, val rate: Double? = null, val unit: String = "",
        val qtyText: String = "")

    /** Bloque fiscal del e-CF: el QR de consulta de la DGII y sus datos al lado. */
    class Fiscal(val qr: String, val lines: List<String>, val warning: String? = null)

    /** Una línea de los importes del final. [red]: en rojo (el descuento). [gap]: raya fina antes. */
    class Amount(val label: String, val value: String, val red: Boolean = false, val gap: Boolean = false)

    class Doc(
        val title: String,
        val number: String,
        /** Lo que se repite arriba en las demás hojas: "Cotización No. 0042". */
        val shortTitle: String,
        val partyLabel: String,
        val partyName: String,
        val partyLines: List<String>,
        /** Fecha, validez, quién atendió… a la derecha del cliente. El tercer valor: en negrita. */
        val meta: List<Triple<String, String, Boolean>>,
        val rows: List<Row>,
        val amounts: List<Amount>,
        val total: String,
        val notesTitle: String = "",
        val notes: String = "",
        val fiscal: Fiscal? = null,
        val thanks: String = "Gracias por su preferencia.",
        /** Aviso en rojo bajo el título (por ejemplo, "ANULADA"). */
        val notice: String? = null,
        /** Los títulos de las columnas de cantidad y precio, y lo que dice el total (un pedido: "Cantidad", "Último costo", "ESTIMADO"). */
        val qtyHeader: String = "Cant.",
        val priceHeader: String = "Precio",
        val totalLabel: String = "TOTAL",
    )

    /**
     * Desglose de los importes. El exento y el gravado se calculan después del descuento (repartido en proporción)
     * para que sin ITBIS + exento + ITBIS sumen exactamente el total.
     */
    fun amounts(s: AppSettings, gross: Long, discount: Long, tax: Long, total: Long, exemptGross: Long, byRate: Map<Double, Long>? = null): List<Amount> {
        val out = mutableListOf(Amount("Subtotal", Money.plain(gross)))
        if (discount > 0) out += Amount("Descuento", "-" + Money.plain(discount), red = true)
        if (tax > 0 || exemptGross > 0) {
            val exempt = if (gross > 0) Math.round(exemptGross * (gross - discount).toDouble() / gross) else 0L
            val base = total - tax - exempt
            out += Amount("Gravado (sin ${s.taxName})", Money.plain(base), gap = true)
            if (exempt > 0) out += Amount("Exento", Money.plain(exempt))
            val rates = byRate?.filterValues { it != 0L }.orEmpty()
            if (rates.size > 1) {
                // Varias tasas: el ITBIS de cada una (cuadra con el total de la venta).
                val fixed = rates.toMutableMap()
                val diff = tax - fixed.values.sum()
                if (diff != 0L) fixed.maxByOrNull { it.value }?.key?.let { k -> fixed[k] = fixed.getValue(k) + diff }
                fixed.entries.sortedByDescending { it.key }.forEach { (r, v) -> out += Amount("${s.taxName} ${r.fmtQty()} %", Money.plain(v)) }
            } else out += Amount("${s.taxName} ${(rates.keys.singleOrNull() ?: s.taxRate).fmtQty()} %", Money.plain(tax))
        }
        return out
    }

    /** Lo que va al lado del nombre: (E) si es exento y, con tasas distintas en el documento, (18%) o (16%). */
    private fun rateTag(r: Row, mixed: Boolean): String = when {
        r.exempt -> "  (E)"
        mixed && r.rate != null -> "  (${r.rate.fmtQty()}%)"
        else -> ""
    }

    // ---------- Columnas ----------

    private class Cols(c: PdfCanvas, hasCodes: Boolean, qtyWidth: Float = 0f) {
        val right = c.pageWidth - M
        val num = M + 18f                       // # (alineado a la derecha)
        val code = M + 26f
        val desc = if (hasCodes) M + 92f else M + 26f
        val qty = right - 148f                   // cantidades (derecha)
        val price = right - 78f                  // precio (derecha)
        val descMax = qty - maxOf(34f, qtyWidth + 10f) - desc
    }

    fun draw(c: PdfCanvas, s: AppSettings, logo: File?, d: Doc) {
        val hasCodes = d.rows.any { it.code.isNotBlank() }
        val mixedRates = d.rows.filter { !it.exempt }.mapNotNull { it.rate }.toSet().size > 1
        val cols = Cols(c, hasCodes, d.rows.maxOfOrNull { if (it.qtyText.isNotEmpty()) c.textWidth(it.qtyText, 7.8f, false) else 0f } ?: 0f)
        val right = cols.right
        val width = right - M
        val rowsBottom = c.pageHeight - BOTTOM - FOOT

        // Alto de cada parte para saber de antemano cuántas hojas lleva ("Página 1 de 3").
        val headerH = 58f
        val partyH = partyHeight(d)
        val firstTable = TOP + headerH + partyH + 12f
        val otherTable = TOP + 18f
        val tableHead = 15f
        val totalsH = totalsHeight(c, d, width)
        val pages = mutableListOf<List<Row>>()
        run {
            var y = firstTable + tableHead
            var page = mutableListOf<Row>()
            for (r in d.rows) {
                if (y + ROW > rowsBottom) { pages += page; page = mutableListOf(); y = otherTable + tableHead }
                page += r; y += ROW
            }
            pages += page
            // Si los importes no caben debajo del último producto, van en una hoja más.
            if (y + 10f + totalsH > rowsBottom) pages += emptyList<Row>()
        }
        val pageCount = pages.size

        var n = 0
        pages.forEachIndexed { pi, rows ->
            if (pi > 0) c.newPage()
            var y: Float
            if (pi == 0) {
                header(c, s, logo, d, right)
                y = TOP + headerH
                party(c, d, y, right)
                y = firstTable
            } else {
                c.text(M, TOP + 9f, s.businessName.ifBlank { "Mi Tienda" }, 8.5f, true, INK)
                c.text(right, TOP + 9f, ellipsize(c, "${d.shortTitle}  ·  ${d.partyName}", 7.5f, false, width * 0.6f), 7.5f, false, SOFT, TextAlign.Right)
                y = otherTable
            }
            val last = pi == pageCount - 1
            if (rows.isNotEmpty() || !last) {
                // Encabezado de la tabla: en negrita con una raya del color del negocio (sin bloque de color).
                c.text(cols.num, y + 9f, "#", 7f, true, SOFT, TextAlign.Right)
                if (hasCodes) c.text(cols.code, y + 9f, "Código", 7f, true, INK)
                c.text(cols.desc, y + 9f, "Descripción", 7f, true, INK)
                c.text(cols.qty, y + 9f, d.qtyHeader, 7f, true, INK, TextAlign.Right)
                c.text(cols.price, y + 9f, d.priceHeader, 7f, true, INK, TextAlign.Right)
                c.text(right, y + 9f, "Importe", 7f, true, INK, TextAlign.Right)
                c.rect(M, y + 12.5f, width, 1.2f, BRAND)
                y += tableHead
                for (r in rows) {
                    n++
                    val base = y + 10f
                    c.text(cols.num, base, "$n", 7.8f, false, SOFT, TextAlign.Right)
                    if (hasCodes) c.text(cols.code, base, ellipsize(c, r.code, 7.8f, false, cols.desc - cols.code - 6f), 7.8f, false, SOFT)
                    c.text(cols.desc, base, ellipsize(c, r.name + rateTag(r, mixedRates), 7.8f, false, cols.descMax), 7.8f, false, INK)
                    c.text(cols.qty, base, if (r.qtyText.isNotEmpty()) r.qtyText else if (r.unit.isNotEmpty()) com.vitrinapos.data.Scale.fmt3(r.qty) + " " + r.unit else r.qty.fmtQty(), 7.8f, false, INK, TextAlign.Right)
                    c.text(cols.price, base, Money.plain(r.price), 7.8f, false, INK, TextAlign.Right)
                    c.text(right, base, Money.plain(r.amount), 7.8f, false, INK, TextAlign.Right)
                    y += ROW
                    c.line(M, y, right, y, HAIR, 0.5f)
                }
            }
            if (last) totals(c, s, d, y + 10f, width)
            // Pie de la hoja.
            val fy = c.pageHeight - BOTTOM
            c.line(M, fy - 14f, right, fy - 14f, HAIR, 0.5f)
            c.text(M, fy - 4f, if (last) d.thanks else "Continúa en la página siguiente", 7f, false, SOFT)
            c.text(right, fy - 4f, "Página ${pi + 1} de $pageCount", 7f, false, SOFT, TextAlign.Right)
        }
    }

    private fun header(c: PdfCanvas, s: AppSettings, logo: File?, d: Doc, right: Float) {
        val size = 46f
        if (logo != null) c.image(logo, M, TOP, size, size)
        else {
            c.rect(M, TOP, size, size, BRAND, 10f)
            val initials = s.businessName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "VP" }
            c.text(M + size / 2, TOP + 30f, initials, 16f, true, 0xFFFFFFFF, TextAlign.Center)
        }
        // El título se achica si es largo (e-CF: "FACTURA DE CRÉDITO FISCAL ELECTRÓNICA").
        val titleMax = 230f
        var tSize = 15f
        while (tSize > 9f && c.textWidth(d.title, tSize, true) > titleMax) tSize -= 0.5f
        c.text(right, TOP + 16f, d.title, tSize, true, BRAND, TextAlign.Right)
        c.text(right, TOP + 29f, d.number, 9f, true, INK, TextAlign.Right)
        d.notice?.let { c.text(right, TOP + 41f, it, 8.5f, true, RED, TextAlign.Right) }
        val x = M + size + 10f
        val maxW = right - titleMax - 12f - x
        val name = s.businessName.ifBlank { "Mi Tienda" }
        c.text(x, TOP + 15f, ellipsize(c, name, 12.5f, true, maxW), 12.5f, true, INK)
        val id = s.taxId.takeIf { it.isNotBlank() }?.let { "RNC $it" }
        val line1 = listOfNotNull(id, s.address.takeIf { it.isNotBlank() }).joinToString("  ·  ")
        val line2 = listOfNotNull(s.phone.takeIf { it.isNotBlank() }, s.businessTagline.takeIf { it.isNotBlank() }).joinToString("  ·  ")
        var ly = TOP + 27f
        listOf(line1, line2).filter { it.isNotBlank() }.forEach { c.text(x, ly, ellipsize(c, it, 7.5f, false, maxW), 7.5f, false, SOFT); ly += 10.5f }
    }

    private fun partyHeight(d: Doc): Float {
        val left = 10f + 12f + d.partyLines.size * 10.5f
        val rightH = d.meta.size * 11f
        return maxOf(left, rightH) + 16f
    }

    private fun party(c: PdfCanvas, d: Doc, top: Float, right: Float) {
        val h = partyHeight(d)
        val metaW = 170f
        // Recuadro de línea fina con el cliente a la izquierda y la fecha, validez y quién atendió a la derecha.
        c.rect(M, top, right - M, h, HAIR, 4f)
        c.rect(M + 0.6f, top + 0.6f, right - M - 1.2f, h - 1.2f, 0xFFFFFFFF, 3.5f)
        val x = M + 10f
        c.text(x, top + 13f, d.partyLabel, 6.5f, true, SOFT)
        c.text(x, top + 25f, ellipsize(c, d.partyName, 9f, true, right - M - metaW - 30f), 9f, true, INK)
        var y = top + 36f
        d.partyLines.forEach { c.text(x, y, ellipsize(c, it, 7.5f, false, right - M - metaW - 30f), 7.5f, false, SOFT); y += 10.5f }
        val mx = right - metaW
        var my = top + 14f
        d.meta.forEach { (label, value, bold) ->
            c.text(mx, my, label, 7.5f, false, SOFT)
            c.text(mx + 64f, my, ellipsize(c, value, 7.5f, bold, metaW - 74f), 7.5f, bold, INK)
            my += 11f
        }
    }

    // ---------- Importes, condiciones y bloque fiscal ----------

    private const val SUM_W = 210f

    private fun leftWidth(width: Float) = width - SUM_W - 24f

    private fun leftLines(c: PdfCanvas, d: Doc, width: Float): List<String> =
        if (d.notes.isBlank()) emptyList() else wrap(c, d.notes.trim(), 7.5f, leftWidth(width))

    private fun totalsHeight(c: PdfCanvas, d: Doc, width: Float): Float {
        val rightH = d.amounts.size * 12.5f + d.amounts.count { it.gap } * 6f + 34f
        var leftH = 14f
        if (d.notesTitle.isNotBlank() || d.notes.isNotBlank()) leftH += 12f + leftLines(c, d, width).size * 10f
        if (d.fiscal != null) leftH += 86f
        return maxOf(rightH, leftH) + 6f
    }

    private fun totals(c: PdfCanvas, s: AppSettings, d: Doc, top: Float, width: Float) {
        val right = M + width
        // Izquierda: el resumen, las condiciones y, si es e-CF, el QR de la DGII.
        val units = d.rows.sumOf { it.qty }
        var y = top + 9f
        c.text(M, y, "${d.rows.size} ${if (d.rows.size == 1) "producto" else "productos"}  ·  ${units.fmtQty()} ${if (units == 1.0) "unidad" else "unidades"}", 8f, true, INK)
        y += 14f
        if (d.notesTitle.isNotBlank()) { c.text(M, y, d.notesTitle.uppercase(), 6.5f, true, SOFT); y += 10f }
        leftLines(c, d, width).forEach { c.text(M, y, it, 7.5f, false, INK); y += 10f }
        d.fiscal?.let { f ->
            y += 4f
            val q = 74f
            val m = QrCodes.matrix(f.qr)
            val cell = q / m.width
            c.rect(M, y, q, q, 0xFFFFFFFF)
            for (yy in 0 until m.height) for (xx in 0 until m.width) if (m[xx, yy]) c.rect(M + xx * cell, y + yy * cell, cell + 0.15f, cell + 0.15f, 0xFF111111)
            var fy = y + 10f
            f.lines.forEach { c.text(M + q + 10f, fy, ellipsize(c, it, 7.5f, false, leftWidth(width) - q - 10f), 7.5f, false, INK); fy += 10.5f }
            f.warning?.let { c.text(M + q + 10f, fy + 2f, ellipsize(c, it, 7.5f, true, leftWidth(width) - q - 10f), 7.5f, true, RED) }
        }
        // Derecha: los importes una sola vez, alineados, y el total destacado.
        val sx = right - SUM_W
        var sy = top + 9f
        d.amounts.forEach { a ->
            if (a.gap) { c.line(sx, sy - 6f, right, sy - 6f, HAIR, 0.5f); sy += 6f }
            c.text(sx, sy, a.label, 8f, false, SOFT)
            c.text(right, sy, a.value, 8f, false, if (a.red) RED else INK, TextAlign.Right)
            sy += 12.5f
        }
        sy += 2f
        c.rect(sx, sy - 4f, SUM_W, 26f, BRAND_SOFT, 4f)
        c.text(sx + 8f, sy + 13f, d.totalLabel, 10f, true, BRAND)
        c.text(right - 8f, sy + 13.5f, d.total, 13f, true, INK, TextAlign.Right)
    }

    // ---------- Texto ----------

    fun ellipsize(c: PdfCanvas, text: String, size: Float, bold: Boolean, maxW: Float): String {
        if (c.textWidth(text, size, bold) <= maxW) return text
        var t = text
        while (t.isNotEmpty() && c.textWidth("$t…", size, bold) > maxW) t = t.dropLast(1)
        return "${t.trimEnd()}…"
    }

    fun wrap(c: PdfCanvas, text: String, size: Float, maxW: Float): List<String> {
        val out = mutableListOf<String>()
        text.split('\n').forEach { para ->
            var line = ""
            para.split(' ').forEach { word ->
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (c.textWidth(candidate, size) <= maxW || line.isEmpty()) line = candidate
                else { out += line; line = word }
            }
            out += line
        }
        return out
    }
}
