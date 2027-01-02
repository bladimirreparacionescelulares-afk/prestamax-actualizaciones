package com.vitrinapos.data

import com.vitrinapos.db.Product

/**
 * Importar productos de otro programa, paso 2 "¿Qué es cada columna?" (igual para archivo, pegado o PDF): adivinar
 * cada columna por su título o, si no tiene, por lo que trae; recordar lo elegido para el próximo archivo del mismo
 * programa; y dejar las filas listas para "Revisar y corregir" (precios con o sin ITBIS, nombres en MAYÚSCULAS).
 */
object ImportPrep {
    /** Lo que se adivinó de una columna. [sure] = por su título (verde); si no, por lo que trae (amarillo, "¿ITBIS?"). */
    data class Guess(val field: ImportField?, val sure: Boolean)

    /**
     * Las opciones del paso. [pricesIncludeTax]: cómo vienen los precios en el archivo. [weightUnit]: los marcados
     * "se vende por peso" que no dicen la unidad se venden por libra ("lb") o por kilo ("kg").
     */
    data class Options(val pricesIncludeTax: Boolean, val normalNames: Boolean = false, val weightUnit: String = "lb")

    private fun norm(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** ¿La primera fila son títulos? Reconoce dos columnas, o es todo texto encima de columnas de números. */
    fun detectHeader(rows: List<List<String>>): Boolean {
        val first = rows.firstOrNull() ?: return false
        if (rows.size < 2) return ProductImport.guess(first).count { it != null } >= 2
        if (ProductImport.hasHeader(rows)) return true
        fun numeric(s: String) = s.isNotBlank() && s.none { it.isLetter() } && ProductImport.parseNumber(s) != null
        if (first.any { numeric(it) } || first.count { it.isNotBlank() } < 2) return false
        val body = rows.drop(1).take(30)
        // Una columna con título de texto y números debajo.
        return first.indices.any { c -> first[c].isNotBlank() && body.count { numeric(it.getOrElse(c) { "" }) } >= maxOf(1, body.size * 7 / 10) }
    }

    /** Lo que se adivina de cada columna: primero por el título y luego, a las que faltan, por lo que traen. */
    fun guess(rows: List<List<String>>, header: Boolean): List<Guess> {
        val width = rows.maxOfOrNull { it.size } ?: 0
        val titles = if (header) rows[0] else List(width) { "" }
        val byTitle = if (header) ProductImport.guess(titles) else List(width) { null }
        val map = MutableList(width) { byTitle.getOrNull(it) }
        val sure = MutableList(width) { map[it] != null }
        val data = rows.drop(if (header) 1 else 0).take(300)
        fun samples(c: Int) = data.mapNotNull { it.getOrNull(c)?.trim()?.takeIf { v -> v.isNotEmpty() } }
        fun free(f: ImportField) = f !in map
        // Con título que no se reconoció ("Usuario", "Ubicación"): solo lo que no deja dudas (ITBIS S/N, unidad, código de barras).
        fun generic(c: Int) = !header || titles.getOrElse(c) { "" }.let { t -> t.isBlank() || Regex("(?i)^(col(umna)?\\.?\\s*\\d+|[a-z])$").matches(t.trim()) }
        val open = (0 until width).filter { map[it] == null }
        val info = open.associateWith { c -> Col(samples(c)) }
        fun take(c: Int, f: ImportField) { map[c] = f; sure[c] = false }
        for (c in open) { val i = info.getValue(c); if (i.n > 0 && i.tax && free(ImportField.TAXABLE)) take(c, ImportField.TAXABLE) }
        for (c in open) { val i = info.getValue(c); if (map[c] == null && i.n > 0 && i.unit && free(ImportField.UNIT)) take(c, ImportField.UNIT) }
        for (c in open) { val i = info.getValue(c); if (map[c] == null && i.n > 0 && i.barcode && free(ImportField.CODE)) take(c, ImportField.CODE) }
        val g = open.filter { map[it] == null && generic(it) && info.getValue(it).n > 0 }
        if (free(ImportField.CODE)) g.firstOrNull { map[it] == null && info.getValue(it).code }?.let { take(it, ImportField.CODE) }
        if (free(ImportField.NAME)) g.filter { map[it] == null && info.getValue(it).texty }.maxByOrNull { info.getValue(it).avgLen }?.let { take(it, ImportField.NAME) }
        val money = g.filter { map[it] == null && info.getValue(it).money }
        when {
            free(ImportField.PRICE) && free(ImportField.COST) && money.size >= 2 -> {
                val (a, b) = money.take(2).sortedByDescending { info.getValue(it).avg }
                take(a, ImportField.PRICE); take(b, ImportField.COST)
            }
            free(ImportField.PRICE) && money.isNotEmpty() -> take(money.first(), ImportField.PRICE)
            free(ImportField.COST) && money.isNotEmpty() -> take(money.first(), ImportField.COST)
        }
        if (free(ImportField.STOCK)) g.firstOrNull { map[it] == null && info.getValue(it).integer }?.let { take(it, ImportField.STOCK) }
        if (free(ImportField.CATEGORY)) g.firstOrNull { map[it] == null && info.getValue(it).category }?.let { take(it, ImportField.CATEGORY) }
        return map.indices.map { Guess(map[it], sure[it] && map[it] != null) }
    }

    private val units = setOf("und", "unid", "unidad", "u", "lb", "lbs", "libra", "oz", "kg", "gr", "g", "l", "lt", "litro", "ml", "gal", "galon", "caja", "paq", "pqt",
        "paquete", "docena", "doc", "m", "mt", "metro", "pie", "yarda", "par", "juego", "rollo", "funda", "saco", "botella", "lata", "pza", "pieza", "c/u")
    private val taxWords = setOf("s", "n", "si", "no", "e", "g", "exento", "exenta", "gravado", "gravada", "x")

    /** Cómo es lo que trae una columna. */
    private class Col(val s: List<String>) {
        val n = s.size
        private fun num(v: String) = v.none { it.isLetter() && it != 'R' && it != 'D' } && ProductImport.parseNumber(v) != null
        private val nums = s.filter { num(it.replace("RD$", "", true)) }
        private val allNum = n > 0 && nums.size >= n * 9 / 10
        val tax = n > 0 && s.all { norm(it).removeSuffix("%").let { v -> v in taxWords || v in setOf("18", "16", "0") } } && s.any { norm(it) in taxWords || it.endsWith("%") }
        val unit = n > 0 && s.all { norm(it).trimEnd('.') in units }
        val barcode = allNum && s.all { it.all(Char::isDigit) && it.length in 8..14 }
        val code = n > 0 && s.all { !it.contains(' ') && it.length <= 20 && it.any(Char::isDigit) } && s.toSet().size >= n * 9 / 10
        val texty = n > 0 && s.count { v -> v.count(Char::isLetter) >= 3 } >= n * 8 / 10
        val avgLen = if (n == 0) 0.0 else s.sumOf { it.length }.toDouble() / n
        val money = allNum && !barcode && s.any { Regex("[.,]\\d{2}$").containsMatchIn(it) || it.contains('$') }
        val integer = allNum && !barcode && !money
        val avg = if (nums.isEmpty()) 0.0 else nums.sumOf { ProductImport.parseNumber(it) ?: 0.0 } / nums.size
        val category = texty && n >= 4 && s.toSet().size <= maxOf(2, n * 4 / 10)
    }

    // ---------- Recordar las columnas ----------

    /** La "firma" de los títulos: el mismo programa exporta siempre los mismos. Vacía sin títulos. */
    fun signature(titles: List<String>): String =
        titles.joinToString("|") { norm(it).replace(Regex("[^a-z0-9%]"), "") }.takeIf { titles.any { it.isNotBlank() } }.orEmpty()

    fun memoryKey(titles: List<String>): String? = signature(titles).takeIf { it.isNotEmpty() }?.let { "import.cols." + Integer.toHexString(it.hashCode()) + "." + it.length }

    /** "CODE,NAME,-,PRICE;itbis=1;normal=0" (lo que se guarda en el equipo). */
    fun encode(map: List<ImportField?>, opts: Options): String =
        map.joinToString(",") { it?.name ?: "-" } + ";itbis=" + (if (opts.pricesIncludeTax) 1 else 0) + ";normal=" + (if (opts.normalNames) 1 else 0) +
            ";peso=" + (if (opts.weightUnit == "kg") "kg" else "lb")

    /** Lo recordado, si es del mismo ancho. */
    fun decode(s: String?, width: Int): Pair<List<ImportField?>, Options>? {
        if (s.isNullOrBlank()) return null
        val parts = s.split(';')
        val map = parts[0].split(',').map { n -> ImportField.entries.firstOrNull { it.name == n } }
        if (map.size != width) return null
        val kv = parts.drop(1).associate { it.substringBefore('=') to it.substringAfter('=') }
        return map to Options(kv["itbis"] != "0", kv["normal"] == "1", if (kv["peso"] == "kg") "kg" else "lb")
    }

    /**
     * ¿Se pregunta "Los pesables se venden por: Libra · Kilo"? Cuando la columna "Se vende por peso" está elegida, o cuando
     * hay nombres que parecen por peso sin unidad de peso (en "Revisar y corregir" se pueden marcar con esa unidad).
     */
    fun needsWeightUnit(rows: List<List<String>>, map: List<ImportField?>, header: Boolean): Boolean {
        if (ImportField.WEIGHED in map) return true
        val name = map.indexOf(ImportField.NAME).takeIf { it >= 0 } ?: return false
        val unit = map.indexOf(ImportField.UNIT).takeIf { it >= 0 }
        return rows.drop(if (header) 1 else 0).take(2000).any { r ->
            ImportWeighed.nameHint(r.getOrNull(name).orEmpty()) && !Scale.isWeight(unit?.let { r.getOrNull(it) }.orEmpty())
        }
    }

    // ---------- Dejar las filas listas ----------

    /** ¿Los nombres vienen casi todos en MAYÚSCULAS? */
    fun mostlyUpper(rows: List<List<String>>, map: List<ImportField?>, header: Boolean): Boolean {
        val c = map.indexOf(ImportField.NAME).takeIf { it >= 0 } ?: return false
        val names = rows.drop(if (header) 1 else 0).take(200).mapNotNull { it.getOrNull(c)?.takeIf { v -> v.count(Char::isLetter) >= 3 } }
        return names.isNotEmpty() && names.count { NameCase.isUpper(it) } >= names.size * 7 / 10
    }

    /**
     * Las filas como deben entrar: nombres y categorías en letra normal (si se pidió) y los precios convertidos a como
     * los guarda el negocio ([businessIncludes]: sus precios llevan el ITBIS adentro). [extra]: líneas que no se
     * entendieron (del PDF): van al final con todo el texto en el nombre, para corregirlas en "Revisar y corregir".
     */
    fun prepare(
        rows: List<List<String>>, map: List<ImportField?>, header: Boolean, opts: Options,
        businessIncludes: Boolean, businessRate: Double, products: List<Product> = emptyList(), extra: List<String> = emptyList(),
    ): List<List<String>> {
        val width = maxOf(map.size, rows.maxOfOrNull { it.size } ?: 0)
        fun col(f: ImportField) = map.indexOf(f).takeIf { it >= 0 }
        val name = col(ImportField.NAME); val cat = col(ImportField.CATEGORY)
        val price = col(ImportField.PRICE); val pack = col(ImportField.PACK_PRICE)
        val tax = col(ImportField.TAXABLE); val code = col(ImportField.CODE)
        val convert = opts.pricesIncludeTax != businessIncludes && businessRate > 0 && (price != null || pack != null)
        val byCode = if (convert && code != null) ProductImport.indexes(products).first else emptyMap()
        val out = rows.mapIndexed { i, r0 ->
            if (header && i == 0) return@mapIndexed r0
            if (r0.all { it.isBlank() }) return@mapIndexed r0
            val r = r0.toMutableList()
            while (r.size < width) r += ""
            if (opts.normalNames) {
                name?.let { r[it] = NameCase.normal(r[it]) }
                cat?.let { r[it] = NameCase.normal(r[it]) }
            }
            if (convert) {
                // El ITBIS de la fila: su columna; si no, el del producto que ya existe; si no, el del negocio.
                val t = tax?.let { r[it].trim().takeIf { v -> v.isNotEmpty() }?.let(ProductImport::parseTax) }
                val p = code?.let { byCode[r[it].trim().removeSuffix(".0").lowercase()] }
                val rate = when {
                    t != null -> Itbis.lineRate(t.first, t.second, businessRate)
                    p != null -> Itbis.lineRate(p.taxable == 1L, p.taxRate, businessRate)
                    else -> businessRate
                }
                if (rate > 0) for (c in listOfNotNull(price, pack)) {
                    val v = ProductImport.parseNumber(r[c]) ?: continue
                    val nv = if (opts.pricesIncludeTax) v / (1 + rate / 100) else v * (1 + rate / 100)
                    r[c] = String.format(java.util.Locale.US, "%.2f", Math.round(nv * 100) / 100.0)
                }
            }
            r
        }
        val target = name ?: code ?: 0
        return out + extra.map { t -> List(width) { if (it == target) t else "" } }
    }
}

/**
 * "ARROZ SELECTO 5LB" → "Arroz Selecto 5 lb": nombres en MAYÚSCULAS a letra normal, en español. Deja las unidades
 * (lb, oz, ml, kg, L) y separa el número ("16OZ" → "16 oz"); las siglas sin vocales (JBL, USB) y los códigos con números
 * (A54, X1) quedan como estaban. Un nombre que ya viene en letra normal no se toca.
 */
object NameCase {
    private val units = mapOf(
        "LB" to "lb", "LBS" to "lbs", "OZ" to "oz", "ML" to "ml", "KG" to "kg", "KGS" to "kg", "G" to "g", "GR" to "gr", "GRS" to "gr", "MG" to "mg",
        "L" to "L", "LT" to "L", "LTS" to "L", "LTR" to "L", "GAL" to "gal", "CC" to "cc", "CM" to "cm", "MM" to "mm", "MTS" to "m", "UND" to "und",
        "UNDS" to "und", "UDS" to "und", "PZ" to "pz", "PZA" to "pza", "PZS" to "pzs", "GB" to "GB", "MB" to "MB", "TB" to "TB", "W" to "W", "V" to "V",
        "MAH" to "mAh", "HP" to "HP",
    )
    private val small = setOf("de", "del", "la", "las", "el", "los", "y", "e", "o", "u", "con", "sin", "para", "por", "en", "a", "al", "c/u")

    fun isUpper(s: String): Boolean {
        val letters = s.filter { it.isLetter() }
        return letters.length >= 2 && letters.count { it.isUpperCase() } >= letters.length * 0.85
    }

    fun normal(s: String): String {
        if (!isUpper(s)) return s
        var first = true
        return s.trim().split(Regex("\\s+")).joinToString(" ") { w ->
            word(w, first).also { first = false }
        }
    }

    private fun word(w: String, first: Boolean): String {
        if (w.isEmpty()) return w
        // "16OZ", "2.5LB", "500ML" → "16 oz".
        Regex("^(\\d+(?:[.,]\\d+)?)([A-Za-z]+)$").find(w)?.let { m ->
            units[m.groupValues[2].uppercase()]?.let { return m.groupValues[1] + " " + it }
        }
        units[w.uppercase()]?.let { if (!first) return it }
        // Partes unidas con guion o barra: "COCA-COLA" → "Coca-Cola".
        if (w.contains('-') || (w.contains('/') && w.lowercase() != "c/u")) {
            val sep = if (w.contains('-')) '-' else '/'
            return w.split(sep).mapIndexed { i, p -> if (p.isEmpty()) p else word(p, first && i == 0) }.joinToString(sep.toString())
        }
        val lower = w.lowercase()
        if (!first && lower in small) return lower
        val letters = w.filter { it.isLetter() }
        // Códigos con números ("A54", "X1", "4K") y siglas sin vocales ("JBL", "USB", "TV"): como estaban.
        if (w.any { it.isDigit() } && letters.isNotEmpty()) return w
        if (letters.length in 2..4 && letters.none { it.lowercaseChar() in "aeiouáéíóúü" } && letters == w.filter { it.isLetterOrDigit() }) return w
        val i = lower.indexOfFirst { it.isLetter() }
        if (i < 0) return w
        return lower.substring(0, i) + lower[i].uppercaseChar() + lower.substring(i + 1)
    }
}

/**
 * "Pegar desde Excel": lo copiado de Excel o de otro programa. Separado por tabulador (Excel), por punto y coma o coma
 * (CSV) o, si no, por espacios de 2 o más (reportes en letra de máquina, columnas alineadas).
 */
object PasteTable {
    class Parsed(val rows: List<List<String>>, val header: Boolean) {
        val columns: Int get() = rows.maxOfOrNull { r -> r.indexOfLast { it.isNotBlank() } + 1 } ?: 0
        val dataRows: Int get() = rows.size - if (header) 1 else 0
    }

    fun parse(text: String): Parsed {
        val t = text.replace("\r\n", "\n").replace('\r', '\n').trim('\n')
        if (t.isBlank()) return Parsed(emptyList(), false)
        val lines = t.split('\n').filter { it.isNotBlank() }
        val raw: List<List<String>> = when {
            lines.count { it.contains('\t') } >= (lines.size + 1) / 2 -> Sheets.readText(t, '\t')
            consistent(lines, ';') -> Sheets.readText(t, ';')
            consistent(lines, ',') -> Sheets.readText(t, ',')
            else -> spaced(lines)
        }
        val clean = raw.map { r -> r.map { it.trim() } }.filter { r -> r.any { it.isNotEmpty() } }
        val w = clean.maxOfOrNull { r -> r.indexOfLast { it.isNotEmpty() } + 1 } ?: 0
        val rows = clean.map { r -> List(w) { r.getOrElse(it) { "" } } }
        return Parsed(rows, ImportPrep.detectHeader(rows))
    }

    /** ¿Casi todas las líneas tienen el mismo número de separadores (fuera de comillas)? */
    private fun consistent(lines: List<String>, sep: Char): Boolean {
        val counts = lines.take(200).map { l -> var q = false; var n = 0; for (c in l) { if (c == '"') q = !q else if (!q && c == sep) n++ }; n }
        val mode = counts.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return false
        return mode.key >= 1 && mode.value >= counts.size * 8 / 10
    }

    /** Columnas por espacios: las mismas columnas para todas las filas, por su posición (como en el PDF). */
    private fun spaced(lines: List<String>): List<List<String>> {
        val split = lines.map { l -> l.trim().split(Regex("\\s{2,}|\\t")) }
        if (split.map { it.size }.toSet().size == 1) return split
        val runs = lines.flatMapIndexed { i, l ->
            Regex("\\S+(?: \\S+)*").findAll(l).map { m -> PdfTable.Run(1, m.range.first.toFloat(), i * 10f, (m.range.last + 1).toFloat(), 1.6f, m.value, 1f) }.toList()
        }
        val table = PdfTable.build(runs, 1)
        if (table.rows.isEmpty()) return split
        return table.rows + table.bad.map { listOf(it.text) }
    }
}
