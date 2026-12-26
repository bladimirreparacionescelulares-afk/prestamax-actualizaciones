package com.vitrinapos.data

/**
 * Excel viejo (.xls, Excel 97–2003) sin librerías: el archivo compuesto de Office (OLE2/CFB) y, adentro, el libro en
 * registros BIFF8 (también BIFF5 de Excel 95, lo justo). Lee la primera hoja que tenga datos: texto (SST, LABEL),
 * números (NUMBER, RK, MULRK), el último valor calculado de las fórmulas y los SI/NO (BOOLERR).
 *
 * Muchos programas de punto de venta viejos exportan así su inventario ("Exportar a Excel" → .xls).
 */
object Xls {
    const val PASSWORD = "Este Excel tiene contraseña: ábrelo y guárdalo sin contraseña"
    private const val NOT_EXCEL = "Este archivo no es un Excel que se pueda leer: ábrelo en Excel y guárdalo como .xlsx"

    /** ¿Es un archivo compuesto de Office (D0 CF 11 E0 …)? */
    fun isOle(b: ByteArray): Boolean = b.size >= 8 && b[0] == 0xD0.toByte() && b[1] == 0xCF.toByte() && b[2] == 0x11.toByte() && b[3] == 0xE0.toByte() &&
        b[4] == 0xA1.toByte() && b[5] == 0xB1.toByte() && b[6] == 0x1A.toByte() && b[7] == 0xE1.toByte()

    /** Las filas de la primera hoja con datos. */
    fun read(bytes: ByteArray): List<List<String>> {
        val cfb = Cfb(bytes)
        val stream = cfb.stream("Workbook") ?: cfb.stream("Book")
            ?: throw IllegalStateException(if (cfb.stream("EncryptedPackage") != null) PASSWORD else NOT_EXCEL)
        return Biff(stream).firstSheet()
    }

    // ---------- Archivo compuesto (CFB) ----------

    private class Cfb(private val b: ByteArray) {
        private val shift = u16(b, 0x1E)
        private val sector = 1 shl shift
        private val miniSector = 1 shl u16(b, 0x20)
        private val cutoff = u32(b, 0x38).toInt()
        private val fat: IntArray
        private val miniFat: IntArray
        private val entries = ArrayList<Triple<String, Int, Long>>() // nombre, primer sector, tamaño
        private val miniStream: ByteArray

        init {
            if (!isOle(b) || shift !in 7..16) throw IllegalStateException(NOT_EXCEL)
            // Los sectores de la FAT: 109 en el encabezado y el resto en la cadena DIFAT.
            val fatSectors = ArrayList<Int>()
            for (i in 0 until 109) { val s = u32(b, 0x4C + i * 4).toInt(); if (s >= 0) fatSectors += s }
            var difat = u32(b, 0x44).toInt()
            var guard = 0
            while (difat >= 0 && guard++ < 100_000) {
                val off = offset(difat)
                if (off + sector > b.size) break
                for (i in 0 until sector / 4 - 1) { val s = u32(b, off + i * 4).toInt(); if (s >= 0) fatSectors += s }
                difat = u32(b, off + sector - 4).toInt()
            }
            val per = sector / 4
            fat = IntArray(fatSectors.size * per)
            fatSectors.forEachIndexed { k, s -> val off = offset(s); for (i in 0 until per) fat[k * per + i] = if (off + i * 4 + 4 <= b.size) u32(b, off + i * 4).toInt() else -1 }
            val dir = chain(u32(b, 0x30).toInt(), Long.MAX_VALUE)
            for (i in 0 until dir.size / 128) {
                val o = i * 128
                val nameLen = u16(dir, o + 64)
                val type = dir[o + 66].toInt()
                if (type == 0 || nameLen < 2) { entries += Triple("", -1, 0); continue }
                val name = String(dir, o, (nameLen - 2).coerceAtMost(64), Charsets.UTF_16LE)
                val size = if (sector == 512) u32(dir, o + 0x78) else u32(dir, o + 0x78) or (u32(dir, o + 0x7C) shl 32)
                entries += Triple(name, u32(dir, o + 0x74).toInt(), size)
            }
            val root = entries.firstOrNull() ?: throw IllegalStateException(NOT_EXCEL)
            miniStream = chain(root.second, root.third)
            miniFat = chain(u32(b, 0x3C).toInt(), Long.MAX_VALUE).let { m -> IntArray(m.size / 4) { u32(m, it * 4).toInt() } }
        }

        private fun offset(s: Int) = (s + 1) * sector

        /** Los sectores de una cadena de la FAT, uno detrás del otro. */
        private fun chain(start: Int, size: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var guard = 0
            while (s >= 0 && out.size() < size && guard++ < 10_000_000) {
                val off = offset(s)
                if (off >= b.size) break
                out.write(b, off, minOf(sector, b.size - off))
                s = if (s < fat.size) fat[s] else -2
            }
            val all = out.toByteArray()
            return if (size < all.size) all.copyOf(size.toInt()) else all
        }

        private fun miniChain(start: Int, size: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var guard = 0
            while (s >= 0 && out.size() < size && guard++ < 10_000_000) {
                val off = s * miniSector
                if (off >= miniStream.size) break
                out.write(miniStream, off, minOf(miniSector, miniStream.size - off))
                s = if (s < miniFat.size) miniFat[s] else -2
            }
            val all = out.toByteArray()
            return if (size < all.size) all.copyOf(size.toInt()) else all
        }

        fun stream(name: String): ByteArray? {
            val e = entries.drop(1).firstOrNull { it.first.isNotEmpty() && it.first.equals(name, true) } ?: return null
            return if (e.third < cutoff) miniChain(e.second, e.third) else chain(e.second, e.third)
        }
    }

    // ---------- Registros BIFF ----------

    private class Rec(val type: Int, val data: ByteArray, val pos: Int)

    private class Biff(stream: ByteArray) {
        private val recs = ArrayList<Rec>()
        private var charset: java.nio.charset.Charset = charset("windows-1252")
        private var biff8 = true
        private val sst = ArrayList<String>()

        init {
            var p = 0
            while (p + 4 <= stream.size) {
                val type = u16(stream, p); val len = u16(stream, p + 2)
                val end = minOf(stream.size, p + 4 + len)
                recs += Rec(type, stream.copyOfRange(p + 4, end), p)
                p = end
            }
        }

        private fun indexAt(pos: Int) = recs.indexOfFirst { it.pos == pos }

        fun firstSheet(): List<List<String>> {
            if (recs.isEmpty() || recs[0].type !in setOf(0x0809, 0x0409, 0x0209, 0x0009)) throw IllegalStateException(NOT_EXCEL)
            val bof = recs[0].data
            biff8 = bof.size >= 2 && u16(bof, 0) == 0x0600
            // El libro: código de página, hojas y textos compartidos.
            val sheets = ArrayList<Int>()
            var i = 1
            while (i < recs.size) {
                val r = recs[i]
                when (r.type) {
                    0x000A -> break
                    0x002F -> throw IllegalStateException(PASSWORD)
                    0x0042 -> charset = codePage(u16(r.data, 0))
                    0x0085 -> if (r.data.size >= 6 && (r.data[5].toInt() and 0xFF) == 0) sheets += u32(r.data, 0).toInt()
                    0x00FC -> { i = readSst(i); continue }
                }
                i++
            }
            // La primera hoja con algo escrito.
            var first: List<List<String>>? = null
            for (pos in sheets) {
                val at = indexAt(pos).takeIf { it >= 0 } ?: continue
                val rows = sheet(at)
                if (first == null) first = rows
                if (rows.any { r -> r.any { it.isNotBlank() } }) return rows
            }
            // Sin hojas declaradas (archivos raros): las celdas que vengan después del libro.
            if (sheets.isEmpty()) return sheet(i + 1)
            return first ?: emptyList()
        }

        private fun codePage(cp: Int): java.nio.charset.Charset = when (cp) {
            1200, 0 -> charset("windows-1252")
            367 -> Charsets.US_ASCII
            10000 -> runCatching { charset("x-MacRoman") }.getOrElse { charset("windows-1252") }
            65001 -> Charsets.UTF_8
            else -> runCatching { charset("windows-$cp") }.recoverCatching { charset("cp$cp") }.getOrElse { charset("windows-1252") }
        }

        /** Una hoja, desde su BOF hasta su EOF. */
        private fun sheet(start: Int): List<List<String>> {
            val cells = HashMap<Int, java.util.TreeMap<Int, String>>()
            fun put(row: Int, col: Int, v: String) { if (col in 0..16_383) cells.getOrPut(row) { java.util.TreeMap() }[col] = v }
            var i = if (start < recs.size && recs[start].type in setOf(0x0809, 0x0409, 0x0209, 0x0009)) start + 1 else start
            var pendingFormula: Pair<Int, Int>? = null
            while (i < recs.size) {
                val r = recs[i]; val d = r.data
                when (r.type) {
                    0x000A -> break
                    0x002F -> throw IllegalStateException(PASSWORD)
                    0x00FD -> if (d.size >= 10) put(u16(d, 0), u16(d, 2), sst.getOrElse(u32(d, 6).toInt()) { "" })
                    0x0204, 0x00D6 -> if (d.size >= 8) put(u16(d, 0), u16(d, 2), labelText(d, 6))
                    0x0203 -> if (d.size >= 14) put(u16(d, 0), u16(d, 2), num(java.lang.Double.longBitsToDouble(u64(d, 6))))
                    0x027E -> if (d.size >= 10) put(u16(d, 0), u16(d, 2), num(rk(u32(d, 6).toInt())))
                    0x00BD -> if (d.size >= 6) {
                        val row = u16(d, 0); val c0 = u16(d, 2)
                        val n = (d.size - 6) / 6
                        for (k in 0 until n) put(row, c0 + k, num(rk(u32(d, 4 + k * 6 + 2).toInt())))
                    }
                    0x0006 -> if (d.size >= 14) {
                        val row = u16(d, 0); val col = u16(d, 2)
                        if ((d[12].toInt() and 0xFF) == 0xFF && (d[13].toInt() and 0xFF) == 0xFF) {
                            when (d[6].toInt()) {
                                0 -> pendingFormula = row to col // el texto viene en el registro STRING que sigue
                                1 -> put(row, col, if (d[8].toInt() != 0) "SI" else "NO")
                                else -> put(row, col, "")
                            }
                        } else put(row, col, num(java.lang.Double.longBitsToDouble(u64(d, 6))))
                    }
                    0x0207 -> pendingFormula?.let { (row, col) ->
                        val segs = arrayListOf(d)
                        var j = i + 1
                        while (j < recs.size && recs[j].type == 0x003C) { segs += recs[j].data; j++ }
                        put(row, col, if (biff8) Seg(segs).unicode(2) else byteString(d, 0, 2))
                        pendingFormula = null
                    }
                    0x0205 -> if (d.size >= 8) put(u16(d, 0), u16(d, 2), if (d[7].toInt() != 0) "" else if (d[6].toInt() != 0) "SI" else "NO")
                }
                i++
            }
            if (cells.isEmpty()) return emptyList()
            val last = cells.keys.max()
            return (0..last).map { r ->
                val m = cells[r] ?: return@map emptyList()
                val w = m.lastKey() + 1
                List(w) { m[it] ?: "" }
            }
        }

        private fun labelText(d: ByteArray, at: Int): String = if (biff8) Seg(arrayListOf(d), at).unicode(2) else byteString(d, at, 2)

        private fun byteString(d: ByteArray, at: Int, lenBytes: Int): String {
            val n = if (lenBytes == 2) u16(d, at) else d[at].toInt() and 0xFF
            val start = at + lenBytes
            // Excel 97 también puede guardar LABEL con la bandera de UTF-16 (BIFF8 escrito por otros programas).
            return String(d, start, minOf(n, d.size - start).coerceAtLeast(0), charset)
        }

        /** Los textos compartidos (SST), con sus CONTINUE. Devuelve el índice del primer registro después. */
        private fun readSst(at: Int): Int {
            val segs = arrayListOf(recs[at].data)
            var j = at + 1
            while (j < recs.size && recs[j].type == 0x003C) { segs += recs[j].data; j++ }
            val s = Seg(segs, 8)
            val unique = u32(recs[at].data, 4).toInt()
            for (k in 0 until unique) {
                if (s.done()) break
                val str = runCatching { s.unicode(2) }.getOrNull() ?: break
                sst += str
            }
            return j
        }
    }

    /**
     * Lectura de un registro con sus CONTINUE: el texto que cruza de un registro al otro lleva un byte nuevo de banderas
     * (comprimido o UTF-16) al empezar el siguiente.
     */
    private class Seg(private val segs: List<ByteArray>, start: Int = 0) {
        private var k = 0
        private var p = start

        fun done() = k >= segs.size || (k == segs.size - 1 && p >= segs[k].size)

        private fun ensure() { while (k < segs.size && p >= segs[k].size) { k++; p = 0 }; if (k >= segs.size) throw IllegalStateException("fin") }
        private fun byte(): Int { ensure(); return segs[k][p++].toInt() and 0xFF }
        private fun u16(): Int = byte() or (byte() shl 8)
        private fun u32(): Long = (u16().toLong()) or (u16().toLong() shl 16)
        private fun skip(n: Long) { var left = n; while (left > 0) { ensure(); val take = minOf(left, (segs[k].size - p).toLong()).toInt(); p += take; left -= take } }

        fun unicode(lenBytes: Int): String {
            val cch = if (lenBytes == 2) u16() else byte()
            var flags = byte()
            val runs = if (flags and 0x08 != 0) u16() else 0
            val ext = if (flags and 0x04 != 0) u32() else 0L
            val sb = StringBuilder(cch)
            var left = cch
            while (left > 0) {
                if (k < segs.size && p >= segs[k].size) {
                    // El texto sigue en el CONTINUE: primero su byte de banderas.
                    k++; p = 0
                    if (k >= segs.size) break
                    flags = byte()
                }
                if (k >= segs.size) break
                val wide = flags and 0x01 != 0
                val seg = segs[k]
                while (left > 0 && p + (if (wide) 1 else 0) < seg.size) {
                    if (wide) { sb.append(((seg[p].toInt() and 0xFF) or ((seg[p + 1].toInt() and 0xFF) shl 8)).toChar()); p += 2 }
                    else { sb.append(latin(seg[p].toInt() and 0xFF)); p += 1 }
                    left--
                }
                if (left > 0 && p < seg.size) p = seg.size // medio carácter suelto: no debería pasar
            }
            skip(runs * 4L + ext)
            return sb.toString()
        }
    }

    /** Texto "comprimido" de BIFF8: Latin-1; algunos programas meten ahí Windows-1252 (€, comillas curvas). */
    private val cp1252High: String = String(ByteArray(32) { (0x80 + it).toByte() }, charset("windows-1252"))
    private fun latin(b: Int): Char = if (b in 0x80..0x9F) cp1252High[b - 0x80] else b.toChar()

    /** Número RK: entero de 30 bits o los 34 bits altos de un double, y a veces ÷100. */
    private fun rk(v: Int): Double {
        val d = if (v and 0x02 != 0) (v shr 2).toDouble() else java.lang.Double.longBitsToDouble((v.toLong() and 0xFFFFFFFCL) shl 32)
        return if (v and 0x01 != 0) d / 100 else d
    }

    /** 45.0 → "45"; 7460001000017.0 → "7460001000017" (sin notación científica); 45.5 → "45.5". */
    private fun num(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return ""
        if (d == Math.floor(d) && Math.abs(d) < 1e15) return d.toLong().toString()
        // Lo que Excel muestra: hasta 15 cifras (0.1 + 0.2 → 0.3).
        return java.math.BigDecimal(d).round(java.math.MathContext(15)).stripTrailingZeros().toPlainString()
    }

    private fun u16(b: ByteArray, o: Int): Int = if (o + 1 < b.size) (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) else 0
    private fun u32(b: ByteArray, o: Int): Long = if (o + 3 < b.size) (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16) else 0xFFFFFFFFL
    private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) and 0xFFFFFFFFL) or (u32(b, o + 4) shl 32)
}
