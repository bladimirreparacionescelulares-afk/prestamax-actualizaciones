package com.vitrinapos.data

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * La hoja que va debajo del plástico del teclado de la báscula (Merkato MK-LPS1 = Rongta RLS1000) y la lista de sus
 * productos con su tecla. Todo en milímetros, medido sobre la hoja original escaneada a 300 ppp:
 *
 * - 112 teclas en 8 filas de 14 (la 1 arriba a la izquierda, la 14 arriba a la derecha, la 15 empieza la fila 2…).
 * - Las 12 columnas de adentro miden 14.715 mm y las dos de las orillas 13.74 mm (la hoja original es así); la primera
 *   fila mide 13.55 mm y las otras 7, 14.0 mm. El cuadro queda de 204.06 × 111.55 mm.
 * - La hoja original sobra 2.9 mm por debajo del cuadro y tiene la orejita para sacarla en el centro de ese borde largo:
 *   54.2 mm de ancho en la base, 46 mm arriba y 5.1 mm de alto, con las esquinas redondeadas.
 *
 * En Vitrina la tecla de un producto es su número de báscula (el 7 va en la tecla 7, ver [Rongta.hotkeyPages]).
 */
object ScaleKeyboard {
    const val ROWS = 8
    const val COLS = 14
    const val KEYS = ROWS * COLS

    const val EDGE_COL_MM = 13.74
    const val INNER_COL_MM = 14.715
    const val FIRST_ROW_MM = 13.55
    const val ROW_MM = 14.0

    /** Ancho de cada columna (de izquierda a derecha) y alto de cada fila (de arriba a abajo). */
    val colWidths: List<Double> = List(COLS) { if (it == 0 || it == COLS - 1) EDGE_COL_MM else INNER_COL_MM }
    val rowHeights: List<Double> = List(ROWS) { if (it == 0) FIRST_ROW_MM else ROW_MM }
    val gridW: Double = colWidths.sum()
    val gridH: Double = rowHeights.sum()

    /** Línea de corte: lo que sobra arriba y a los lados del cuadro, y abajo (como la hoja original). */
    const val CUT_SIDE_MM = 1.0
    const val CUT_BOTTOM_MM = 2.9
    const val TAB_BASE_MM = 54.2
    const val TAB_TOP_MM = 46.0
    const val TAB_DEPTH_MM = 5.1
    const val TAB_RADIUS_MM = 1.2

    /** La raya para comprobar que se imprimió a tamaño real. */
    const val RULER_MM = 50.0

    const val PT_PER_MM = 72.0 / 25.4

    /** La tecla de un producto: su número, si está entre 1 y 112 (los demás no tienen tecla en el teclado). */
    fun keyOf(number: Int?): Int? = number?.takeIf { it in 1..KEYS }

    fun rowOf(key: Int): Int = (key - 1) / COLS
    fun colOf(key: Int): Int = (key - 1) % COLS

    /** Borde izquierdo de la columna [col] y borde de arriba de la fila [row], desde la esquina del cuadro (mm). */
    fun colX(col: Int): Double = colWidths.take(col).sum()
    fun rowY(row: Int): Double = rowHeights.take(row).sum()

    /** Una tecla dentro del cuadro: su fila y columna (desde 0) y su caja en mm desde la esquina de arriba a la izquierda. */
    data class Cell(val key: Int, val row: Int, val col: Int, val x: Double, val y: Double, val w: Double, val h: Double)

    fun cell(key: Int): Cell {
        require(key in 1..KEYS) { "La tecla $key no existe (1 a $KEYS)" }
        val r = rowOf(key); val c = colOf(key)
        return Cell(key, r, c, colX(c), rowY(r), colWidths[c], rowHeights[r])
    }

    val cells: List<Cell> by lazy { (1..KEYS).map(::cell) }

    /** Las letras de la hoja original (abajo a la izquierda de cada tecla). Las flechas se dibujan (no están en la letra del PDF). */
    const val ARROW_RIGHT = "→"
    const val ARROW_LEFT = "←"
    private val rowChars = listOf(
        listOf("Esc", "@", "#", "$", "%", "^", "&", "*", "(", ")", "_", "=", "-", "+"),
        listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "[", "]", "{", "}"),
        listOf("A", "S", "D", "F", "G", "H", "J", "K", "L", ";", ",", "Enter", "\\", "|"),
        listOf("Shift", "Z", "X", "C", "V", "B", "N", "M", "`", ".", "/", "<", ">", "?"),
        listOf("\"", "~", "Espacio", "!", ARROW_RIGHT, ARROW_LEFT),
    )

    /** La letra o tecla de computadora de esa tecla (null en las filas 6 a 8 y al final de la 5). */
    fun keyChar(key: Int): String? = rowChars.getOrNull(rowOf(key))?.getOrNull(colOf(key))

    // ---------- La hoja en el papel ----------

    /** Papel acostado (el cuadro mide 204 mm de ancho): carta (279.4 × 215.9) o A4 (297 × 210). */
    enum class Paper(val label: String, val wMm: Double, val hMm: Double) {
        CARTA("Carta", 279.4, 215.9),
        A4("A4", 297.0, 210.0);

        val wPt: Float get() = (wMm * PT_PER_MM).toFloat()
        val hPt: Float get() = (hMm * PT_PER_MM).toFloat()

        companion object {
            fun of(key: String) = entries.firstOrNull { it.name == key } ?: CARTA
        }
    }

    data class Pt(val x: Double, val y: Double)

    /**
     * Dónde va todo en la hoja (mm desde la esquina de arriba a la izquierda del papel): el cuadro centrado a lo ancho,
     * el título arriba, la línea de corte con la orejita, y abajo el pie y la raya de 5 cm.
     */
    class Layout(val paper: Paper) {
        val gridX: Double = (paper.wMm - gridW) / 2
        private val blockH = 8.0 + CUT_SIDE_MM + gridH + CUT_BOTTOM_MM + TAB_DEPTH_MM + 9.0
        val gridY: Double = (paper.hMm - blockH) / 2 + 8.0 + CUT_SIDE_MM
        val titleY: Double = gridY - CUT_SIDE_MM - 4.0
        val cutLeft = gridX - CUT_SIDE_MM
        val cutRight = gridX + gridW + CUT_SIDE_MM
        val cutTop = gridY - CUT_SIDE_MM
        val cutBottom = gridY + gridH + CUT_BOTTOM_MM
        val tabBottom = cutBottom + TAB_DEPTH_MM
        val centerX = gridX + gridW / 2
        /** Línea de base del pie ("Recorta por la línea de puntos…") y de la raya de 5 cm (a la derecha). */
        val footerY: Double = tabBottom + 7.0
        val rulerX1: Double = gridX + gridW - RULER_MM
        val rulerX2: Double = gridX + gridW

        /** La línea de corte, de punta a punta (la orejita con sus esquinas redondeadas). */
        fun cutOutline(): List<Pt> {
            val bh = TAB_BASE_MM / 2; val th = TAB_TOP_MM / 2
            val corners = listOf(
                Pt(cutLeft, cutTop), Pt(cutRight, cutTop), Pt(cutRight, cutBottom),
                Pt(centerX + bh, cutBottom), Pt(centerX + th, tabBottom), Pt(centerX - th, tabBottom), Pt(centerX - bh, cutBottom),
                Pt(cutLeft, cutBottom),
            )
            val radii = listOf(0.0, 0.0, 0.0, TAB_RADIUS_MM, TAB_RADIUS_MM, TAB_RADIUS_MM, TAB_RADIUS_MM, 0.0)
            val out = rounded(corners, radii)
            return out + out.first()
        }

        /** Las rayas del cuadro (mm en el papel): las 15 verticales y las 9 horizontales. */
        fun verticalLines(): List<Double> = (0..COLS).map { gridX + colX(it) }
        fun horizontalLines(): List<Double> = (0..ROWS).map { gridY + rowY(it) }
    }

    /** Un polígono cerrado con las esquinas redondeadas (radio 0 = esquina en punta). */
    fun rounded(points: List<Pt>, radii: List<Double>, steps: Int = 8): List<Pt> {
        val out = ArrayList<Pt>()
        val n = points.size
        for (i in 0 until n) {
            val p = points[i]; val r = radii[i]
            if (r <= 0.0) { out += p; continue }
            val a = points[(i - 1 + n) % n]; val c = points[(i + 1) % n]
            val ul = hypot(a.x - p.x, a.y - p.y); val vl = hypot(c.x - p.x, c.y - p.y)
            val u = Pt((a.x - p.x) / ul, (a.y - p.y) / ul); val v = Pt((c.x - p.x) / vl, (c.y - p.y) / vl)
            val theta = acos((u.x * v.x + u.y * v.y).coerceIn(-1.0, 1.0))
            val t = r / tan(theta / 2)
            val t1 = Pt(p.x + u.x * t, p.y + u.y * t); val t2 = Pt(p.x + v.x * t, p.y + v.y * t)
            val bis = Pt(u.x + v.x, u.y + v.y); val bl = hypot(bis.x, bis.y)
            val d = r / sin(theta / 2)
            val center = Pt(p.x + bis.x / bl * d, p.y + bis.y / bl * d)
            var a1 = atan2(t1.y - center.y, t1.x - center.x)
            var a2 = atan2(t2.y - center.y, t2.x - center.x)
            var sweep = a2 - a1
            while (sweep > PI) sweep -= 2 * PI
            while (sweep < -PI) sweep += 2 * PI
            for (k in 0..steps) {
                val ang = a1 + sweep * k / steps
                out += Pt(center.x + r * cos(ang), center.y + r * sin(ang))
            }
        }
        return out
    }

    /** Trozos de una línea punteada a lo largo de [path] (mm): rayas de [dash] separadas por [gap] (una raya puede doblar una esquina). */
    fun dashes(path: List<Pt>, dash: Double = 1.6, gap: Double = 1.0): List<Pair<Pt, Pt>> {
        val out = ArrayList<Pair<Pt, Pt>>()
        var on = true
        var left = dash
        for (i in 0 until path.size - 1) {
            var a = path[i]; val b = path[i + 1]
            var seg = hypot(b.x - a.x, b.y - a.y)
            if (seg <= 1e-9) continue
            val dx = (b.x - a.x) / seg; val dy = (b.y - a.y) / seg
            while (seg > 1e-9) {
                val step = minOf(seg, left)
                val e = Pt(a.x + dx * step, a.y + dy * step)
                if (on) out += a to e
                seg -= step; left -= step; a = e
                if (left <= 1e-9) { on = !on; left = if (on) dash else gap }
            }
        }
        return out.filter { (p, q) -> hypot(q.x - p.x, q.y - p.y) > 1e-6 }
    }

    // ---------- El nombre dentro de la tecla ----------

    /** Mide el ancho de un texto en puntos: (texto, tamaño, negrita). */
    fun interface Measure { fun width(text: String, size: Float, bold: Boolean): Float }

    const val NAME_MAX = 9f
    const val NAME_MIN = 5f
    /** El precio va del mismo tamaño en todas las teclas (más chico solo si no cabe). */
    const val PRICE_SIZE = 6f
    const val PRICE_MIN = 4.5f
    const val LEAD = 1.12f
    const val MAX_LINES = 3

    /**
     * El nombre y el precio ya acomodados dentro de una caja: [lines] en negrita de [size] puntos y, debajo, [price] de
     * [priceSize] (null si no hay precio). [height]: lo que ocupan de alto (puntos).
     */
    data class Label(val lines: List<String>, val size: Float, val price: String?, val priceSize: Float) {
        val lineH: Float get() = size * LEAD
        val priceGap: Float get() = if (price == null) 0f else priceSize * 1.3f
        val height: Float get() = lines.size * lineH + priceGap
    }

    /**
     * Acomoda el nombre en a lo sumo 3 líneas y el precio debajo dentro de una caja de [boxW] × [boxH] puntos: empieza
     * en 9 puntos y baja la letra hasta que quepa. Nunca se sale de la caja: si ni en 5 puntos cabe, las palabras largas
     * se parten y la tercera línea termina en "…". [prices]: el precio de más largo a más corto ("RD$260.00",
     * "260.00"); va el primero que quepa, en [PRICE_SIZE] puntos (igual en todas las teclas).
     */
    fun fit(name: String, prices: List<String>, boxW: Float, boxH: Float, m: Measure): Label {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val price: Pair<String, Float>? = run {
            var ps = PRICE_SIZE
            while (prices.isNotEmpty()) {
                prices.firstOrNull { m.width(it, ps, false) <= boxW }?.let { return@run it to ps }
                if (ps <= PRICE_MIN) break
                ps = maxOf(PRICE_MIN, ps - 0.25f)
            }
            null
        }
        var size = NAME_MAX
        while (size >= NAME_MIN - 1e-3) {
            if (words.all { m.width(it, size, true) <= boxW }) {
                val lines = wrapWords(words, size, boxW, m)
                val p = price
                val label = Label(lines, size, p?.first, p?.second ?: 0f)
                if (lines.size <= MAX_LINES && label.height <= boxH) return label
            }
            size -= 0.25f
        }
        // Ni en la letra más chica: se parten las palabras y se corta al final con "…".
        size = NAME_MIN
        val p = price
        var maxLines = MAX_LINES
        while (maxLines > 1 && Label(List(maxLines) { "" }, size, p?.first, p?.second ?: 0f).height > boxH) maxLines--
        val broken = words.flatMap { breakWord(it, size, boxW, m) }
        var lines = wrapWords(broken, size, boxW, m)
        if (lines.size > maxLines) {
            lines = lines.take(maxLines)
            var last = lines.last()
            while (last.isNotEmpty() && m.width("$last…", size, true) > boxW) last = last.dropLast(1).trimEnd()
            lines = lines.dropLast(1) + "$last…"
        }
        val withPrice = Label(lines, size, p?.first, p?.second ?: 0f)
        return if (withPrice.height <= boxH) withPrice else Label(lines, size, null, 0f)
    }

    private fun wrapWords(words: List<String>, size: Float, boxW: Float, m: Measure): List<String> {
        val out = ArrayList<String>()
        var line = ""
        for (w in words) {
            val next = if (line.isEmpty()) w else "$line $w"
            if (line.isEmpty() || m.width(next, size, true) <= boxW) line = next
            else { out += line; line = w }
        }
        if (line.isNotEmpty()) out += line
        return out
    }

    private fun breakWord(w: String, size: Float, boxW: Float, m: Measure): List<String> {
        if (m.width(w, size, true) <= boxW) return listOf(w)
        val out = ArrayList<String>()
        var cur = ""
        for (ch in w) {
            if (cur.isNotEmpty() && m.width(cur + ch, size, true) > boxW) { out += cur; cur = "" }
            cur += ch
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    // ---------- Los productos ----------

    /** Un producto de la báscula para la hoja y la lista: su tecla (null si su número pasa de 112), código, nombre y precio por libra. */
    data class Item(val number: Int, val key: Int?, val code: String, val name: String, val price: Long)

    /**
     * Los productos que se pesan y tienen número (los que van a la báscula), por número. [codeLen]: los números del
     * código de la etiqueta (4, 5 o 6; "00004").
     */
    fun items(rows: List<ScaleSend.Row>, codeLen: Int): List<Item> = rows
        .filter { it.weighed && it.problem == null }
        .mapNotNull { r -> r.codeNumber?.let { n -> Item(n, keyOf(n), n.toString().padStart(codeLen.coerceIn(4, 6), '0'), r.product.fullName, r.price) } }
        .sortedWith(compareBy<Item>({ it.number }, { it.name.lowercase() }))

    /** Lo que va en cada tecla de la hoja: el primero de cada número entre 1 y 112. */
    fun byKey(items: List<Item>): Map<Int, Item> = items.filter { it.key != null }.groupBy { it.key!! }.mapValues { it.value.first() }

    /** Los precios (por libra) para la tecla, de más largo a más corto: "RD$260.00" o, si no cabe, "260.00". */
    fun priceTexts(price: Long, symbol: String): List<String> = listOf(Money.format(price, symbol), Money.plain(price)).distinct()

    fun mmToPt(mm: Double): Float = (mm * PT_PER_MM).toFloat()
}
