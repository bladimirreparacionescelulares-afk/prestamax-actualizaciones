package com.vitrinapos.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Hojas de cálculo sin librerías externas (2.9b): lee Excel (.xlsx y el viejo .xls), CSV y TXT, y escribe .xlsx y CSV/TXT.
 * Lo justo para listas de productos: la primera hoja, texto y números.
 */
object Sheets {
    /** Lee el archivo como filas de texto (la primera fila suele ser el encabezado). */
    fun read(fileName: String, bytes: ByteArray): List<List<String>> {
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val rows = when {
            Xls.isOle(bytes) -> Xls.read(bytes)
            isZip || fileName.endsWith(".xlsx", true) -> readXlsx(bytes)
            else -> decode(bytes).let { t -> if (isHtmlTable(t)) readHtml(t) else readText(t) }
        }
        // Sin filas vacías al final y todas del mismo ancho.
        val clean = rows.map { r -> r.map { it.trim() } }.dropLastWhile { r -> r.all { it.isEmpty() } }
        val w = clean.maxOfOrNull { it.size } ?: 0
        return clean.map { if (it.size < w) it + List(w - it.size) { "" } else it }
    }

    /** ¿Qué es el archivo? Para decirlo en pantalla ("Excel (.xls)", "Texto (CSV o TXT)"…). */
    fun kind(bytes: ByteArray): String = when {
        Xls.isOle(bytes) -> "Excel viejo (.xls)"
        bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> "Excel (.xlsx)"
        isPdf(bytes) -> "PDF"
        else -> "Texto (CSV o TXT)"
    }

    fun isPdf(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
        return head.contains("%PDF-")
    }

    // ---------- Tabla HTML (programas que "exportan a Excel" una página web con .xls) ----------

    private fun isHtmlTable(t: String): Boolean {
        val head = t.take(4000).lowercase()
        return (head.trimStart().startsWith("<") || head.contains("<html")) && t.contains("<td", true)
    }

    fun readHtml(t: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        for (tr in Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(t)) {
            val cells = Regex("<t([dh])([^>]*)>(.*?)</t[dh]>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(tr.groupValues[1]).flatMap { m ->
                val text = m.groupValues[3].replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ").replace(Regex("<[^>]+>"), "")
                    .let(::unescape).replace("&nbsp;", " ").replace(Regex("&#(\\d+);")) { it.groupValues[1].toInt().toChar().toString() }.replace(Regex("\\s+"), " ").trim()
                val span = Regex("colspan=\"?(\\d+)", RegexOption.IGNORE_CASE).find(m.groupValues[2])?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 50) ?: 1
                listOf(text) + List(span - 1) { "" }
            }.toList()
            rows += cells
        }
        return rows
    }

    // ---------- Texto (CSV y TXT) ----------

    /** UTF-8 (con o sin BOM); si no es UTF-8 válido, Windows-1252 (Excel en español guarda así los CSV). */
    private fun decode(b: ByteArray): String {
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) return String(b, 3, b.size - 3, Charsets.UTF_8)
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        val dec = Charsets.UTF_8.newDecoder()
        return try { dec.decode(java.nio.ByteBuffer.wrap(b)).toString() } catch (e: java.nio.charset.CharacterCodingException) { String(b, charset("windows-1252")) }
    }

    /** Separador: tabulador, punto y coma o coma (el que más aparezca en las primeras líneas, fuera de comillas). */
    fun guessSeparator(text: String): Char {
        val sample = text.lineSequence().take(20).joinToString("\n")
        fun count(c: Char): Int { var n = 0; var q = false; for (ch in sample) { if (ch == '"') q = !q else if (!q && ch == c) n++ }; return n }
        return listOf('\t', ';', ',', '|').maxByOrNull { count(it) }?.takeIf { count(it) > 0 } ?: ','
    }

    fun readText(text: String, sep: Char = guessSeparator(text)): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
                !quoted && c == sep -> { row += cell.toString(); cell.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row += cell.toString(); cell.clear(); rows += row; row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows
    }

    fun writeText(rows: List<List<String>>, sep: Char): ByteArray {
        val sb = StringBuilder("﻿") // Excel reconoce los acentos con el BOM.
        for (r in rows) {
            sb.append(r.joinToString(sep.toString()) { v ->
                if (v.contains(sep) || v.contains('"') || v.contains('\n')) "\"" + v.replace("\"", "\"\"") + "\"" else v
            }).append("\r\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    // ---------- Excel (.xlsx) ----------

    private fun readXlsx(bytes: ByteArray): List<List<String>> {
        val book = openXlsx(bytes)
        val sheet = book.sheets.firstOrNull()?.second ?: throw IllegalStateException("El archivo de Excel no tiene hojas")
        return parseSheet(sheet, book.shared)
    }

    /** Todas las hojas del libro, en orden, con su nombre (el set de pruebas de la DGII trae varias). */
    fun readXlsxSheets(bytes: ByteArray): List<Pair<String, List<List<String>>>> {
        val book = openXlsx(bytes)
        return book.sheets.map { (name, xml) -> name to parseSheet(xml, book.shared).map { r -> r.map { it.trim() } } }
    }

    /** Lo más que se descomprime de un Excel (todas sus hojas juntas). */
    const val MAX_UNZIPPED = 100L * 1024 * 1024

    private class Book(val shared: List<String>, val sheets: List<Pair<String, String>>)

    private fun openXlsx(bytes: ByteArray): Book {
        val files = HashMap<String, String>()
        // Seguridad: un archivo pequeño puede esconder gigas al descomprimirse ("bomba zip"). Se lee con tope: lo que pase de
        // [MAX_UNZIPPED] en total se rechaza en vez de llenar la memoria.
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val n = e.name.removePrefix("/")
                if (n == "xl/sharedStrings.xml" || n == "xl/workbook.xml" || n == "xl/_rels/workbook.xml.rels" || n.startsWith("xl/worksheets/sheet")) {
                    val part = z.readNBytes((MAX_UNZIPPED - total + 1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
                    total += part.size
                    if (total > MAX_UNZIPPED) throw RuleException("El archivo es demasiado grande para leerlo")
                    files[n] = String(part, Charsets.UTF_8)
                }
            }
        }
        val shared = files["xl/sharedStrings.xml"]?.let { xml ->
            Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { si ->
                Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(si.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) }
            }.toList()
        } ?: emptyList()
        // Las hojas en el orden del libro, por su relación; si falta algo, las que haya.
        val wb = files["xl/workbook.xml"].orEmpty()
        val rels = files["xl/_rels/workbook.xml.rels"].orEmpty()
        val targets = Regex("<Relationship [^>]*>").findAll(rels).mapNotNull { m ->
            val id = Regex("Id=\"([^\"]+)\"").find(m.value)?.groupValues?.get(1)
            val t = Regex("Target=\"([^\"]+)\"").find(m.value)?.groupValues?.get(1)
            if (id == null || t == null) null else id to "xl/" + t.removePrefix("/xl/").removePrefix("xl/")
        }.toMap()
        val named = Regex("<sheet [^>]*>").findAll(wb).mapNotNull { m ->
            val name = Regex("name=\"([^\"]*)\"").find(m.value)?.groupValues?.get(1)?.let { unescape(it) } ?: return@mapNotNull null
            val rid = Regex("r:id=\"([^\"]+)\"").find(m.value)?.groupValues?.get(1) ?: return@mapNotNull null
            targets[rid]?.let { files[it] }?.let { name to it }
        }.toList()
        val sheets = named.ifEmpty {
            files.entries.filter { it.key.startsWith("xl/worksheets/sheet") }.sortedBy { it.key.filter(Char::isDigit).toIntOrNull() ?: 0 }
                .map { it.key.substringAfterLast('/').removeSuffix(".xml") to it.value }
        }
        return Book(shared, sheets)
    }

    private fun parseSheet(sheet: String, shared: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        for (rm in Regex("<row[^>]*?(?:/>|>(.*?)</row>)", RegexOption.DOT_MATCHES_ALL).findAll(sheet)) {
            val body = rm.groupValues[1]
            val cells = sortedMapOf<Int, String>()
            var next = 0
            for (cm in Regex("<c([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(body)) {
                val attrs = cm.groupValues[1]
                val inner = cm.groupValues[2]
                val col = Regex("r=\"([A-Z]+)\\d+\"").find(attrs)?.groupValues?.get(1)?.let { colIndex(it) } ?: next
                next = col + 1
                val type = Regex("t=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
                val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)?.let { unescape(it) }
                cells[col] = when (type) {
                    "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                    "inlineStr" -> Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(inner).joinToString("") { unescape(it.groupValues[1]) }
                    "b" -> if (v == "1") "SI" else "NO"
                    else -> v?.let { number(it) } ?: ""
                }
            }
            val w = (cells.keys.maxOrNull() ?: -1) + 1
            rows += List(w) { cells[it] ?: "" }
        }
        return rows
    }

    /** "1.2E3" → "1200"; "45.0" → "45"; los códigos de barras largos sin notación científica. */
    private fun number(v: String): String {
        val d = v.toDoubleOrNull() ?: return v
        return if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else java.math.BigDecimal(v).stripTrailingZeros().toPlainString()
    }

    private fun colIndex(letters: String): Int = letters.fold(0) { acc, c -> acc * 26 + (c - 'A' + 1) } - 1

    private fun colName(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val r = (n - 1) % 26; sb.insert(0, ('A' + r)); n = (n - 1) / 26 }; return sb.toString() }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\t' || it == '\n' || it >= ' ' }

    /**
     * Un .xlsx con una o varias hojas. Las columnas en [numeric] van como número (precios, cantidades);
     * lo demás como texto (los códigos de barras no se convierten en 7.46E+12).
     */
    fun writeXlsx(sheets: List<Pair<String, List<List<String>>>>, numeric: Set<Int> = emptySet(), widths: List<Int> = emptyList()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
                sheets.indices.joinToString("") { """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } + "</Types>")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""" +
                sheets.withIndex().joinToString("") { (i, s) -> """<sheet name="${escape(s.first.take(31))}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" } + "</sheets></workbook>")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                sheets.indices.joinToString("") { """<Relationship Id="rId${it + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" } +
                """<Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            // Estilo 1: encabezado en negrita con fondo.
            put("xl/styles.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFDCEFE9"/></patternFill></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="2"><xf/><xf fontId="1" fillId="2" applyFont="1" applyFill="1"/></cellXfs></styleSheet>""")
            sheets.forEachIndexed { si, (_, rows) ->
                val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
                if (widths.isNotEmpty()) sb.append("<cols>").append(widths.withIndex().joinToString("") { (i, w) -> """<col min="${i + 1}" max="${i + 1}" width="$w" customWidth="1"/>""" }).append("</cols>")
                sb.append("<sheetData>")
                rows.forEachIndexed { r, row ->
                    sb.append("""<row r="${r + 1}">""")
                    row.forEachIndexed { c, v ->
                        val ref = colName(c) + (r + 1)
                        val num = r > 0 && c in numeric && v.isNotEmpty() && v.toDoubleOrNull() != null
                        when {
                            r == 0 -> sb.append("""<c r="$ref" t="inlineStr" s="1"><is><t>${escape(v)}</t></is></c>""")
                            num -> sb.append("""<c r="$ref"><v>$v</v></c>""")
                            v.isNotEmpty() -> sb.append("""<c r="$ref" t="inlineStr"><is><t xml:space="preserve">${escape(v)}</t></is></c>""")
                        }
                    }
                    sb.append("</row>")
                }
                sb.append("</sheetData></worksheet>")
                put("xl/worksheets/sheet${si + 1}.xml", sb.toString())
            }
        }
        return out.toByteArray()
    }
}
