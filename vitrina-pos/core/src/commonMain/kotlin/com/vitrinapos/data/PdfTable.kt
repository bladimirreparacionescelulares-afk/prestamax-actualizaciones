package com.vitrinapos.data

/**
 * La tabla de un reporte de inventario en PDF (el que imprime el programa viejo): el texto con su posición en la página
 * se junta en líneas (por la altura), cada línea en celdas (por los espacios grandes) y las celdas en columnas, las
 * mismas para todas las filas y todas las páginas. Las líneas dentro de la tabla que no encajan se avisan: van a
 * "Revisar y corregir" marcadas.
 *
 * El texto lo saca [PdfText] (celular y computadora) o PDFBox (computadora): aquí solo se arma la tabla.
 */
object PdfTable {
    /**
     * Un pedazo de texto en la página: [x]..[endX] de izquierda a derecha y [y] de arriba hacia abajo (la línea base),
     * en puntos. [size]: el tamaño de la letra; [spaceW]: lo que ocupa un espacio con esa letra.
     */
    data class Run(val page: Int, val x: Float, val y: Float, val endX: Float, val size: Float, val text: String, val spaceW: Float = 0f)

    /** Una línea que está dentro de la tabla pero no se entendió. */
    data class Bad(val page: Int, val text: String)

    /**
     * [rows]: la tabla (con la fila de títulos primero si el reporte la trae; [header] lo dice). [pages]: páginas del
     * PDF; [tablePages]: páginas donde está la tabla. [textChars]: letras encontradas (0 = el PDF es una imagen).
     */
    class Result(val rows: List<List<String>>, val header: Boolean, val pages: Int, val tablePages: Int, val bad: List<Bad>, val textChars: Int) {
        val dataRows: Int get() = rows.size - if (header) 1 else 0
        /** Las páginas con filas que no se entendieron, sin repetir. */
        val badPages: List<Int> get() = bad.map { it.page }.distinct().sorted()
    }

    private class Cell(var x: Float, var endX: Float, val text: StringBuilder, val size: Float, val spaceW: Float)
    private class Line(val page: Int, val y: Float, val cells: List<Cell>)

    fun build(runs: List<Run>, pages: Int): Result {
        val pieces = runs.flatMap(::split)
        val chars = pieces.sumOf { r -> r.text.count { !it.isWhitespace() } }
        val lines = pieces.groupBy { it.page }.toSortedMap().flatMap { (page, rs) -> lines(page, rs) }
        val counts = lines.map { it.cells.size }.filter { it >= 2 }
        if (counts.isEmpty()) return Result(emptyList(), false, pages, 0, emptyList(), chars)
        // Cuántas columnas tiene la tabla: lo que más se repite (con empate, la de más columnas).
        val k = counts.groupingBy { it }.eachCount().entries.maxWith(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).key
        val good = lines.filter { it.cells.size == k }
        val cols = (0 until k).map { j ->
            val l = good.map { it.cells[j].x }.sorted(); val r = good.map { it.cells[j].endX }.sorted()
            pct(l, 0.05) to pct(r, 0.95)
        }
        val minCells = maxOf(2, (k + 1) / 2)

        /** Las celdas de la línea en sus columnas (null si no encaja). */
        fun fit(line: Line): List<String>? {
            val out = Array(k) { StringBuilder() }
            var spans = false
            for (c in line.cells) {
                val over = cols.map { (a, b) -> (minOf(b, c.endX) - maxOf(a, c.x)).coerceAtLeast(0f) }
                val j = over.indices.maxByOrNull { over[it] }?.takeIf { over[it] > 0f }
                    ?: cols.indices.minBy { i -> Math.abs((cols[i].first + cols[i].second) / 2 - (c.x + c.endX) / 2) }
                // Una celda que se mete bien adentro de otra columna (dos datos pegados): no se entiende.
                if (cols.indices.count { i -> over[i] > 0.3f * (cols[i].second - cols[i].first).coerceAtLeast(1f) && over[i] > 0.5f * c.size } > 1) spans = true
                if (out[j].isNotEmpty()) out[j].append(' ')
                out[j].append(c.text)
            }
            val filled = out.count { it.isNotEmpty() }
            return if (spans || filled < minCells) null else out.map { it.toString().trim() }
        }

        fun numeric(v: String) = v.any(Char::isDigit) && v.none(Char::isLetter) && ProductImport.parseNumber(v) != null ||
            Regex("(?i)^rd\\$\\s*[0-9.,]+$").matches(v.trim())
        /** Una fila de producto trae al menos un número (código, precio o existencia). */
        fun dataLike(f: List<String>) = f.any { numeric(it) }
        /** Los títulos: casi todas las columnas, todo texto. */
        fun headerLike(f: List<String>) = f.count { it.isNotEmpty() } >= maxOf(2, k - 1) && f.none { numeric(it) }
        fun totals(f: List<String>) = f.firstOrNull { it.isNotBlank() }.orEmpty().lowercase().let { it.startsWith("total") || it.startsWith("página") || it.startsWith("pagina") }

        val byPage = lines.groupBy { it.page }.toSortedMap()
        val fitted = byPage.mapValues { (_, pl) -> pl.map(::fit) }
        // Los títulos de la tabla: los que van justo antes de la primera fila de datos.
        var header: List<String>? = null
        run {
            for ((_, fs) in fitted) for (f in fs) {
                if (f == null) continue
                if (dataLike(f)) return@run
                if (headerLike(f)) header = f
            }
        }
        val rows = ArrayList<List<String>>()
        header?.let { rows += it }
        val bad = ArrayList<Bad>()
        val tablePages = HashSet<Int>()
        for ((page, pl) in byPage) {
            val fits = fitted.getValue(page)
            val head = fits.indexOfFirst { it != null && it == header }
            val firstData = fits.indexOfFirst { it != null && dataLike(it) && !totals(it) }
            var last = fits.indexOfLast { it != null && dataLike(it) && !totals(it) }
            if (firstData < 0) continue
            var first = if (head in 0 until firstData) head else firstData
            // Las filas pegadas a la tabla (arriba o abajo) que empiezan en la primera columna con un número también
            // son productos aunque no se entiendan: no se pierden, se avisan.
            val gaps = (firstData until last).map { pl[it + 1].y - pl[it].y }.filter { it > 0 }.sorted()
            val step = gaps.getOrNull(gaps.size / 2) ?: (pl[firstData].cells.first().size * 1.5f)
            val (a0, b0) = cols[0]
            fun rowish(i: Int): Boolean {
                val c = pl[i].cells.first()
                val t = pl[i].cells.joinToString(" ") { it.text.toString() }
                return c.x >= a0 - c.size && c.x <= b0 + c.size && c.text.any(Char::isDigit) && fits[i]?.let(::totals) != true &&
                    !t.lowercase().let { it.startsWith("total") || it.startsWith("página") || it.startsWith("pagina") }
            }
            while (last + 1 < pl.size && pl[last + 1].y - pl[last].y <= step * 1.6f && rowish(last + 1)) last++
            if (first == firstData) while (first - 1 >= 0 && pl[first].y - pl[first - 1].y <= step * 1.6f && rowish(first - 1)) first--
            for (i in first..last) {
                val f = fits[i]
                val line = pl[i]
                val text = line.cells.joinToString("  ") { it.text.toString() }.trim()
                if (f != null && f == header) continue // los títulos repetidos en cada página
                if (f != null && totals(f)) continue
                if (f == null || !dataLike(f)) {
                    // Un título suelto (departamento, una nota) no es un producto; lo que tiene números o varias partes sí.
                    if (line.cells.size >= 2 || text.any { it.isDigit() }) bad += Bad(page, text)
                    continue
                }
                rows += f
                tablePages += page
            }
        }
        // Sin una sola fila de datos no hay tabla.
        if (rows.size - (if (header != null) 1 else 0) <= 0) return Result(emptyList(), false, pages, 0, bad, chars)
        return Result(rows, header != null, pages, tablePages.size, bad, chars)
    }

    /** Lo que mide un espacio (si no se sabe, el de una letra normal; el doble en letra de máquina). */
    private fun spaceOf(size: Float, spaceW: Float) = if (spaceW > 0.05f * size && spaceW < 1.2f * size) spaceW else 0.28f * size

    /** Los pedazos que traen 2 o más espacios adentro (reportes en letra de máquina) se parten ahí. */
    private fun split(r: Run): List<Run> {
        val t = r.text
        if (t.isBlank()) return emptyList()
        val n = t.length
        val per = if (n > 0) (r.endX - r.x) / n else 0f
        val out = ArrayList<Run>()
        Regex("\\S+(?: \\S+)*").findAll(t).forEach { m ->
            out += r.copy(x = r.x + per * m.range.first, endX = r.x + per * (m.range.last + 1), text = m.value)
        }
        return out
    }

    private fun lines(page: Int, rs: List<Run>): List<Line> {
        val sorted = rs.sortedWith(compareBy<Run> { it.y }.thenBy { it.x })
        val groups = ArrayList<MutableList<Run>>()
        for (r in sorted) {
            val g = groups.lastOrNull()
            val tol = 0.45f * maxOf(r.size, g?.maxOf { it.size } ?: 0f, 1f)
            if (g != null && Math.abs(r.y - g.first().y) <= tol) g += r else groups += mutableListOf(r)
        }
        return groups.map { g ->
            val cells = ArrayList<Cell>()
            for (r in g.sortedBy { it.x }) {
                val c = cells.lastOrNull()
                val sp = maxOf(spaceOf(r.size, r.spaceW), c?.let { spaceOf(it.size, it.spaceW) } ?: 0f)
                val gap = if (c == null) 0f else r.x - c.endX
                when {
                    c == null -> cells += Cell(r.x, r.endX, StringBuilder(r.text), r.size, r.spaceW)
                    // El mismo texto pintado dos veces encima (letra "negrita" a mano): se deja uno.
                    gap < -0.5f * (r.endX - r.x) && c.text.endsWith(r.text) -> {}
                    gap < 0.3f * sp -> { c.text.append(r.text); c.endX = maxOf(c.endX, r.endX) }
                    gap < 1.6f * sp -> { c.text.append(' ').append(r.text); c.endX = maxOf(c.endX, r.endX) }
                    else -> cells += Cell(r.x, r.endX, StringBuilder(r.text), r.size, r.spaceW)
                }
            }
            Line(page, g.first().y, cells)
        }
    }

    private fun pct(sorted: List<Float>, p: Double): Float = if (sorted.isEmpty()) 0f else sorted[((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)]
}
