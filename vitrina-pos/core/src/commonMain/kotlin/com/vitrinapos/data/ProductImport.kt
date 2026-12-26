package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable

/** Qué es cada columna del archivo al importar productos (2.9b). */
enum class ImportField(val label: String, val keys: List<String>) {
    CODE("Código", listOf("codigo", "código", "cod", "code", "barcode", "codigo de barras", "código de barras", "ean", "upc", "sku", "referencia", "ref", "barra", "barras", "cod. barra", "cod barra", "cod. barras", "codigo barra", "cod. de barra", "codigo interno", "cod. interno", "clave")),
    NAME("Nombre", listOf("nombre", "descripcion", "descripción", "producto", "articulo", "artículo", "name", "description", "detalle", "nombre del producto", "descripcion del producto", "desc", "desc.")),
    COST("Costo", listOf("costo", "coste", "cost", "precio de compra", "costo unitario", "p. compra", "compra", "costo prom", "costo prom.", "costo promedio", "ult. costo", "ultimo costo", "último costo", "pcompra", "costo1")),
    PRICE("Precio", listOf("precio", "precio de venta", "pvp", "venta", "price", "p. venta", "precio venta", "precio unitario", "pventa", "p.venta", "precio1", "precio 1", "precio detalle", "precio al detalle", "precio publico", "precio público", "pv")),
    STOCK("Existencia", listOf("existencia", "existencias", "cantidad", "cant", "cant.", "stock", "inventario", "qty", "unidades", "exist", "exist.", "cant. disp", "cant disp", "cant. disp.", "cantidad disponible", "disponible", "existencia actual", "en existencia")),
    CATEGORY("Categoría", listOf("categoria", "categoría", "departamento", "familia", "grupo", "category", "linea", "línea", "depto", "depto.", "dpto", "dpto.", "departamento")),
    MIN_STOCK("Mínimo", listOf("minimo", "mínimo", "stock minimo", "stock mínimo", "existencia minima", "min", "reorden")),
    UNIT("Unidad", listOf("unidad", "unidad de medida", "um", "u/m", "medida")),
    PACK_QTY("Unid. por paquete", listOf("unidades por paquete", "unid. por paquete", "unid por paquete", "pqte", "paquete", "por paquete", "caja", "fardo", "funda", "bulto", "presentacion", "presentación")),
    PACK_PRICE("Precio del paquete", listOf("precio paquete", "precio del paquete", "precio caja", "precio fardo", "precio funda", "precio bulto")),
    PACK_CODE("Código del paquete", listOf("codigo paquete", "código paquete", "codigo del paquete", "código del paquete", "codigo caja", "código caja")),
    TAXABLE("ITBIS", listOf("itbis", "impuesto", "iva", "tax", "gravado", "itbis %", "itbis%", "% itbis", "gravado s/n", "gravado (s/n)", "itbis s/n", "tasa itbis", "lleva itbis")),
    /** Áreas del negocio: el área del producto (Colmado, Ferretería…). Opcional. */
    AREA("Área", listOf("area", "área", "seccion", "sección", "division", "división")),
    /**
     * El número del producto en la báscula de etiquetas (PLU y tecla). Va antes de [WEIGHED]: así "PLU Balanza" o "Cod.
     * Balanza" son el número y no "se vende por peso".
     */
    SCALE_CODE("Número de báscula", listOf("plu", "cod. balanza", "cod balanza", "código balanza", "codigo balanza", "codigo de balanza", "código de balanza",
        "tecla", "n° balanza", "no. balanza", "num balanza", "num bascula", "num. bascula", "código báscula", "codigo bascula", "código de báscula", "codigo de bascula",
        "numero de bascula", "número de báscula", "numero bascula", "nro bascula", "nro. balanza", "plu balanza", "plu bascula", "plu báscula", "codigo plu", "código plu",
        "cod plu", "cod. plu", "tecla balanza", "tecla bascula", "plu / tecla", "plu/tecla")),
    /** Se vende por peso (pesable, a granel): "S"/"N", "Sí"/"No", "X", 1/0. */
    WEIGHED("Se vende por peso", listOf("pesable", "granel", "a granel", "balanza", "por peso", "peso", "pesado", "vende por peso", "se vende por peso", "es pesable",
        "pesable s/n", "pesable (s/n)", "es pesado", "usa balanza", "usa bascula")),
    /** Venta al por mayor (86): el precio fijo por mayor. Va antes de "Por mayor" ("Precio por mayor" es el precio, no cómo se vende). */
    WHOLESALE_PRICE("Precio por mayor", listOf("precio por mayor", "precio mayor", "precio al por mayor", "precio mayorista", "p. mayor", "p mayor", "precio fijo por mayor")),
    /** Venta al por mayor: "Por mayor desde N unidades". */
    WHOLESALE_MIN("Por mayor desde", listOf("por mayor desde", "mayor desde", "desde (por mayor)", "cantidad por mayor", "minimo por mayor", "mínimo por mayor", "desde cuantas por mayor")),
    /** Venta al por mayor: cómo se vende por mayor ("general", "fijo" o "no"). */
    WHOLESALE_MODE("Por mayor", listOf("por mayor", "venta por mayor", "se vende por mayor", "tipo por mayor", "modo por mayor")),
    IGNORE("No importar", emptyList());
}

/** Qué hacer con un producto que ya existe (se reconoce por su código). */
object ImportPolicy {
    const val PRICES = "PRICES"
    const val ADD_STOCK = "ADD_STOCK"
    const val SET_STOCK = "SET_STOCK"
    const val SKIP = "SKIP"
    /** Plantillas de productos: lo que ya existe no se toca y lo nuevo puede entrar sin precio (se pone después en Poner precios). */
    const val TEMPLATE = "TEMPLATE"

    /** Lo que ya existe se deja como está. */
    fun keepsExisting(policy: String) = policy == SKIP || policy == TEMPLATE
}

/** Una fila del archivo, ya leída. Los campos vacíos (null o "") no cambian lo que había. */
@Serializable
data class ImportItem(
    val row: Int,
    val code: String = "",
    val name: String = "",
    val cost: Long? = null,
    val price: Long? = null,
    val stock: Double? = null,
    val category: String = "",
    val minStock: Double? = null,
    val unit: String = "",
    val packQty: Double? = null,
    val packPrice: Long? = null,
    val packCode: String = "",
    val taxable: Boolean? = null,
    /** ITBIS: 16 = tasa reducida, 18 = normal; null con [taxable] = true es la tasa normal ("sí"). */
    val taxRate: Double? = null,
    /** Áreas del negocio: el nombre del área ("" = no se cambia). */
    val area: String = "",
    /** Un servicio (no lleva existencia). Lo usan las plantillas ("Cambio de pantalla"). */
    val service: Boolean = false,
    /** Su número en la báscula de etiquetas (1 a 9999; "" = no trae). Solo entra si se vende por peso (su unidad es lb, kg u oz). */
    val scaleCode: String = "",
    /** Venta al por mayor (86): cómo se vende por mayor ([Wholesale.GENERAL], FIXED o NONE; null = no se cambia), el precio fijo y "desde N". */
    val wholesaleMode: Int? = null,
    val wholesalePrice: Long? = null,
    val wholesaleMin: Double? = null,
)

enum class ImportStatus { NEW, UPDATE, SAME, ERROR }

/** Cómo queda cada fila en la revisión antes de importar. */
data class ImportRowView(val row: Int, val cells: List<String>, val item: ImportItem?, val status: ImportStatus, val note: String)

/** Lo que se guarda para poder deshacer una importación. */
@Serializable
data class ImportUndo(
    val id: Long, val created: Boolean, val name: String = "", val cost: Long = 0, val price: Long = 0,
    val categoryId: Long? = null, val minStock: Double = 0.0, val stockDelta: Double = 0.0, val packs: String? = null,
    /** ITBIS de antes (null = la importación no lo cambió). */
    val taxable: Long? = null, val taxRate: Double? = null,
    /** Áreas: el área de antes, si la importación la cambió. */
    val areaChanged: Boolean = false, val areaId: Long? = null,
    /** Por peso: la unidad, el número de báscula y "Mostrar en Pesables" de antes (null = la importación no los cambió). */
    val unit: String? = null, val scaleCode: String? = null, val weighQuick: Long? = null,
    /** Venta al por mayor (86): cómo se vendía por mayor antes (null = la importación no lo cambió). */
    val wholesaleMode: Long? = null, val wholesalePrice: Long = 0, val wholesaleMin: Double = 0.0,
)

object ProductImport {
    /** Hasta 24 horas después se puede deshacer. */
    const val UNDO_MS = 24 * 3_600_000L
    /** Filas por envío a la nube (miles de productos van en varios envíos). */
    const val CHUNK = 400
    /** Problemas que se corrigen en "Revisar y corregir" (sin volver a cargar el archivo). */
    const val NO_PRICE = "Falta el precio"
    const val NO_NAME = "Falta el nombre"

    private fun norm(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ")

    private fun compact(s: String) = s.replace(Regex("[^a-z0-9%]"), "")

    /** La columna que mejor corresponde a cada encabezado (null = no se reconoció). */
    fun guess(header: List<String>): List<ImportField?> {
        val used = HashSet<ImportField>()
        return header.map { h ->
            val n = norm(h).trim(' ', ':', '.')
            if (n.isEmpty()) return@map null
            // Exacto primero; luego "contiene" (para "Precio de venta RD$").
            // Sin puntos ni espacios: "P.Venta", "PVenta" y "P. Venta" son lo mismo.
            val cn = compact(n)
            val f = ImportField.entries.firstOrNull { f -> f !in used && f.keys.any { norm(it) == n } }
                ?: ImportField.entries.firstOrNull { f -> f !in used && cn.isNotEmpty() && f.keys.any { compact(norm(it)) == cn } }
                ?: ImportField.entries.firstOrNull { f -> f !in used && f != ImportField.IGNORE && f.keys.any { k -> norm(k).length >= 4 && n.contains(norm(k)) } }
            f?.also { used += it }
        }
    }

    /** ¿La primera fila es de títulos? (casi todo texto y se reconocen al menos dos columnas). */
    fun hasHeader(rows: List<List<String>>): Boolean {
        val first = rows.firstOrNull() ?: return false
        return guess(first).count { it != null } >= 2 && first.count { it.isNotBlank() && parseNumber(it) == null } >= first.count { it.isNotBlank() } / 2
    }

    /** Número escrito como sea: "RD$ 1,200.50", "1.200,50", "45", "12 und". Null si no es número. */
    fun parseNumber(raw: String): Double? {
        var s = raw.trim().replace(Regex("[^0-9,.\\-]"), "")
        if (s.isEmpty() || s == "-" || s.none { it.isDigit() }) return null
        val lastComma = s.lastIndexOf(','); val lastDot = s.lastIndexOf('.')
        s = when {
            lastComma >= 0 && lastDot >= 0 -> if (lastComma > lastDot) s.replace(".", "").replace(',', '.') else s.replace(",", "")
            lastComma >= 0 -> if (s.length - lastComma - 1 in 1..2 && s.count { it == ',' } == 1) s.replace(',', '.') else s.replace(",", "")
            lastDot >= 0 && s.count { it == '.' } > 1 -> s.replace(".", "")
            // "1.200" como en español (miles); "0.250" sigue siendo decimal.
            lastDot >= 0 && s.length - lastDot - 1 == 3 && s.substring(0, lastDot).trimStart('-').let { it.isNotEmpty() && it != "0" } -> s.replace(".", "")
            else -> s
        }
        return s.toDoubleOrNull()
    }

    fun parseMoney(raw: String): Long? = parseNumber(raw)?.let { Math.round(it * 100) }

    /**
     * La columna ITBIS: "18", "18%" (normal), "16", "16%" (tasa reducida), "exento", "no", "0" (sin ITBIS)
     * o "sí", "si", "1" (la tasa normal). Devuelve si lleva ITBIS y la tasa (null = la normal), o null si no se entiende.
     */
    fun parseTax(raw: String): Pair<Boolean, Double?>? = when (norm(raw).replace(" ", "").removeSuffix("%")) {
        "si", "s", "yes", "y", "1", "x", "true", "verdadero", "gravado", "normal" -> true to null
        "18", "18.0", "18,0", "0.18", "0,18" -> true to Itbis.NORMAL
        "16", "16.0", "16,0", "0.16", "0,16", "reducido", "reducida" -> true to Itbis.REDUCED
        "no", "n", "0", "0.0", "false", "falso", "exento", "exenta", "e" -> false to null
        else -> null
    }

    /** Las filas del archivo como productos, con el problema de cada una si no se puede leer. */
    fun items(rows: List<List<String>>, map: List<ImportField?>, header: Boolean, weightUnit: String = "lb"): List<Pair<ImportItem?, String?>> =
        rows.drop(if (header) 1 else 0).mapIndexedNotNull { i, r ->
            if (r.all { it.isBlank() }) return@mapIndexedNotNull null
            val n = i + (if (header) 2 else 1)
            fun cell(f: ImportField) = map.indexOf(f).takeIf { it >= 0 }?.let { r.getOrNull(it)?.trim() }.orEmpty()
            fun money(f: ImportField): Pair<Long?, String?> { val c = cell(f); if (c.isEmpty()) return null to null; val v = parseMoney(c); return v to (if (v == null || v < 0) "${f.label} no válido: $c" else null) }
            fun qty(f: ImportField): Pair<Double?, String?> { val c = cell(f); if (c.isEmpty()) return null to null; val v = parseNumber(c); return v to (if (v == null || v < 0) "${f.label} no válido: $c" else null) }
            val (cost, e1) = money(ImportField.COST); val (price, e2) = money(ImportField.PRICE); val (packPrice, e3) = money(ImportField.PACK_PRICE)
            val (stock, e4) = qty(ImportField.STOCK); val (min, e5) = qty(ImportField.MIN_STOCK); val (pq, e6) = qty(ImportField.PACK_QTY)
            val taxCell = cell(ImportField.TAXABLE)
            val tax = taxCell.takeIf { it.isNotEmpty() }?.let(::parseTax)
            val e7 = if (taxCell.isNotEmpty() && tax == null) "ITBIS no válido: $taxCell (usa 18, 16 o exento)" else null
            // Venta al por mayor: "general" / "fijo" / "no"; con precio por mayor y sin decir cómo, es precio fijo.
            val (wPrice, e8) = money(ImportField.WHOLESALE_PRICE); val (wMin, e9) = qty(ImportField.WHOLESALE_MIN)
            val modeCell = cell(ImportField.WHOLESALE_MODE)
            val mode = parseWholesaleMode(modeCell) ?: if (modeCell.isEmpty() && (wPrice ?: 0) > 0) Wholesale.FIXED else null
            val e10 = when {
                modeCell.isNotEmpty() && parseWholesaleMode(modeCell) == null -> "Por mayor no válido: $modeCell (usa general, fijo o no)"
                mode == Wholesale.FIXED && (wPrice ?: 0) <= 0 -> "Falta el precio por mayor (precio fijo)"
                else -> null
            }
            val err = listOfNotNull(e1, e2, e3, e4, e5, e6, e7, e8, e9, e10).firstOrNull()
            // Por peso: "LIBRA", "Lbs" → lb; marcado pesable sin unidad de peso → la unidad elegida; con lb, kg u oz ya es por peso.
            val weighedCell = cell(ImportField.WEIGHED)
            val unit = ImportWeighed.unitFor(cell(ImportField.UNIT), ImportWeighed.parseYes(weighedCell), weighedCell, weightUnit)
            ImportItem(
                row = n, code = cell(ImportField.CODE).removeSuffix(".0"), name = cell(ImportField.NAME).take(120), cost = cost, price = price, stock = stock,
                category = cell(ImportField.CATEGORY).take(60), minStock = min, unit = unit.take(12), packQty = pq?.takeIf { it > 1 },
                packPrice = packPrice, packCode = cell(ImportField.PACK_CODE).removeSuffix(".0"),
                taxable = tax?.first, taxRate = tax?.second, area = cell(ImportField.AREA).take(40),
                scaleCode = ImportWeighed.scaleNumber(cell(ImportField.SCALE_CODE))?.toString().orEmpty(),
                wholesaleMode = mode, wholesalePrice = wPrice?.takeIf { mode == Wholesale.FIXED }, wholesaleMin = wMin,
            ) to err
        }

    /** El producto que ya existe para esta fila: por código (o código alterno); sin código, por el nombre exacto. */
    fun match(it: ImportItem, products: List<Product>, byCode: Map<String, Product>, byName: Map<String, Product>): Product? =
        if (it.code.isNotBlank()) byCode[it.code.lowercase()] else byName[norm(it.name)]

    fun indexes(products: List<Product>): Pair<Map<String, Product>, Map<String, Product>> {
        val active = products.filter { it.active == 1L }
        val byCode = HashMap<String, Product>()
        for (p in active) {
            p.altCodes.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { byCode.putIfAbsent(it.lowercase(), p) }
        }
        for (p in active) if (p.code.isNotBlank()) byCode[p.code.lowercase()] = p
        val byName = active.groupBy { norm(it.name) }.filterValues { it.size == 1 }.mapValues { it.value.first() }
        return byCode to byName
    }

    /** La revisión: qué pasa con cada fila (nuevo, se actualiza, sin cambios, error) sin guardar nada. */
    fun preview(rows: List<List<String>>, map: List<ImportField?>, header: Boolean, products: List<Product>, policy: String, sym: String,
                business: Double = Itbis.NORMAL,
                /** Áreas del negocio: las que existen (null = no se revisa) y el área de cada producto, por su nombre. */
                areaNames: Set<String>? = null, areaOf: (Product) -> String = { "" },
                /** Los marcados "se vende por peso" que no dicen la unidad: lb o kg. */
                weightUnit: String = "lb"): List<ImportRowView> {
        val (byCode, byName) = indexes(products)
        val packCodes = HashMap<String, Product>()
        products.filter { it.active == 1L && it.packs.isNotEmpty() }.forEach { p -> Packs.presentations(p).filter { it.code.isNotBlank() }.forEach { packCodes[it.code.lowercase()] = p } }
        val seen = HashMap<String, Int>()
        val dataRows = rows.drop(if (header) 1 else 0)
        val parsed = items(rows, map, header, weightUnit)
        var k = 0
        return dataRows.mapIndexedNotNull { i, cells ->
            if (cells.all { it.isBlank() }) return@mapIndexedNotNull null
            val (it, err) = parsed[k++]
            val n = i + (if (header) 2 else 1)
            fun bad(msg: String) = ImportRowView(n, cells, it, ImportStatus.ERROR, msg)
            if (it == null || err != null) return@mapIndexedNotNull bad(err ?: "No se pudo leer")
            val key = it.code.ifBlank { "#" + norm(it.name) }.lowercase()
            seen[key]?.let { first -> return@mapIndexedNotNull bad(if (it.code.isNotBlank()) "Código repetido (fila $first)" else "Nombre repetido (fila $first)") }
            seen[key] = n
            if (it.code.isNotBlank()) packCodes[it.code.lowercase()]?.let { return@mapIndexedNotNull bad("Es el código de una presentación de ${it.fullName}") }
            if (it.packQty != null && it.packQty != Math.floor(it.packQty)) return@mapIndexedNotNull bad("Unidades por paquete deben ser enteras")
            if (it.area.isNotBlank() && areaNames != null && areaNames.none { a -> a.equals(it.area.trim(), true) })
                return@mapIndexedNotNull bad("El área ${it.area.trim()} no existe: créala en Configuración → Áreas del negocio")
            val p = match(it, products, byCode, byName)
            // Venta al por mayor (86): el precio fijo por mayor tiene que quedar debajo del precio.
            if (it.wholesaleMode == Wholesale.FIXED) Wholesale.problem(it.price?.takeIf { v -> v > 0 } ?: p?.price ?: 0, WholesaleInfo(Wholesale.FIXED, it.wholesalePrice ?: 0))
                ?.let { return@mapIndexedNotNull bad(it) }
            if (p == null) {
                if (it.name.isBlank()) return@mapIndexedNotNull bad(NO_NAME)
                if ((it.price ?: 0) <= 0 && policy != ImportPolicy.TEMPLATE) return@mapIndexedNotNull bad(NO_PRICE)
                return@mapIndexedNotNull ImportRowView(n, cells, it, ImportStatus.NEW, "Nuevo")
            }
            if (ImportPolicy.keepsExisting(policy)) return@mapIndexedNotNull ImportRowView(n, cells, it, ImportStatus.SAME, "Ya existe: no se toca")
            if (p.serialized == 1L && it.stock != null && policy != ImportPolicy.PRICES) return@mapIndexedNotNull bad("${p.fullName} se controla por IMEI: su existencia no se importa")
            val changes = changes(p, it, policy, sym, business) +
                (if (it.area.isNotBlank() && !it.area.trim().equals(areaOf(p), true)) listOf("Área ${areaOf(p).ifBlank { "sin área" }} → ${it.area.trim()}") else emptyList())
            ImportRowView(n, cells, it, if (changes.isEmpty()) ImportStatus.SAME else ImportStatus.UPDATE, changes.ifEmpty { listOf("Sin cambios") }.joinToString(" · "))
        }
    }

    /** "Precio 40 → 45 · Existencia +96". */
    fun changes(p: Product, it: ImportItem, policy: String, sym: String, business: Double = Itbis.NORMAL): List<String> = buildList {
        fun m(v: Long) = Money.plain(v).removeSuffix(".00")
        if (it.name.isNotBlank() && it.code.isNotBlank() && it.name != p.name) add("Nombre")
        it.price?.takeIf { v -> v > 0 && v != p.price }?.let { v -> add("Precio ${m(p.price)} → ${m(v)}") }
        it.cost?.takeIf { v -> v != p.cost }?.let { v -> add("Costo ${m(p.cost)} → ${m(v)}") }
        if (it.stock != null && p.trackStock == 1L) when (policy) {
            ImportPolicy.ADD_STOCK -> if (it.stock != 0.0) add("Existencia +${it.stock.fmtQty()}")
            ImportPolicy.SET_STOCK -> if (it.stock != p.stock) add("Existencia ${p.stock.fmtQty()} → ${it.stock.fmtQty()}")
        }
        it.minStock?.takeIf { v -> v != p.minStock }?.let { add("Mínimo") }
        if (it.packQty != null && Packs.presentations(p).none { k -> k.qty == it.packQty }) add("Paquete de ${it.packQty.fmtQty()}")
        taxChange(p, it, business)?.let { (a, b) -> add("ITBIS ${Itbis.label(a)} → ${Itbis.label(b)}") }
        unitChange(p, it)?.let { (a, b) -> add("Unidad $a → $b") }
        scaleChange(p, it)?.let { (a, b) -> add("Báscula ${a.ifBlank { "sin número" }} → $b") }
        wholesaleChange(p, it)?.let { add("Por mayor: ${wholesaleLabel(it.mode, it.price, it.min, sym)}") }
    }

    /** Venta al por mayor (86): "general", "fijo" o "no" (también "%", "sí", "precio fijo", "no se vende"). Null si no se entiende o está vacío. */
    fun parseWholesaleMode(raw: String): Int? = when (norm(raw).replace(Regex("[^a-z%]"), "")) {
        "general", "%", "%general", "usarel%general", "si", "s", "x", "1", "porcentaje", "normal" -> Wholesale.GENERAL
        "fijo", "preciofijo", "fija", "f" -> Wholesale.FIXED
        "no", "n", "0", "nosevende", "nosevendepormayor", "ninguno" -> Wholesale.NONE
        else -> null
    }

    /** Lo que sale en el archivo exportado: "general", "fijo" o "no". */
    fun exportWholesaleMode(p: Product): String = when (p.wholesaleMode.toInt()) { Wholesale.FIXED -> "fijo"; Wholesale.NONE -> "no"; else -> "general" }

    /** Cómo queda por mayor si la fila lo cambia (null = la fila no trae nada de por mayor o es igual). */
    fun wholesaleChange(p: Product, it: ImportItem): WholesaleInfo? {
        if (it.wholesaleMode == null && it.wholesaleMin == null) return null
        val mode = it.wholesaleMode ?: p.wholesaleMode.toInt()
        val price = if (mode == Wholesale.FIXED) it.wholesalePrice ?: p.wholesalePrice else 0
        val min = if (mode == Wholesale.NONE) 0.0 else it.wholesaleMin ?: p.wholesaleMin
        val now = WholesaleInfo(mode, price, min)
        return now.takeIf { now != WholesaleInfo(p.wholesaleMode.toInt(), if (p.wholesaleMode.toInt() == Wholesale.FIXED) p.wholesalePrice else 0, p.wholesaleMin) }
    }

    private fun wholesaleLabel(mode: Int, price: Long, min: Double, sym: String): String = when (mode) {
        Wholesale.FIXED -> "precio fijo ${Money.plain(price).removeSuffix(".00")}"
        Wholesale.NONE -> "no se vende"
        else -> "% general"
    } + (if (mode != Wholesale.NONE && min > 0) " desde ${min.fmtQty()}" else "")

    /** La unidad de antes y la nueva, si la fila la cambia ("und" → "lb"). Se compara ya normalizada: "Libras" y "lb" son lo mismo. */
    fun unitChange(p: Product, it: ImportItem): Pair<String, String>? {
        if (it.unit.isBlank() || p.isService == 1L) return null
        val old = Units.code(p.unit); val new = Units.code(it.unit)
        return if (old != new) old to new else null
    }

    /** El número de báscula de antes y el nuevo, si la fila trae uno distinto (solo por peso). */
    fun scaleChange(p: Product, it: ImportItem): Pair<String, String>? {
        val n = it.scaleCode.toIntOrNull() ?: return null
        if (!Scale.isWeight(it.unit.ifBlank { p.unit }) || p.isService == 1L) return null
        return if (p.scaleCode.trim().toIntOrNull() != n) p.scaleCode.trim().trimStart('0') to n.toString() else null
    }

    /** El ITBIS de antes y el nuevo, si la fila lo cambia (0 = exento). */
    fun taxChange(p: Product, it: ImportItem, business: Double): Pair<Double, Double>? {
        val t = it.taxable ?: return null
        val old = Itbis.lineRate(p.taxable == 1L, p.taxRate, business)
        val new = Itbis.lineRate(t, it.taxRate, business)
        return if (old != new || (p.taxable == 1L) != t) old to new else null
    }

    /** "18", "16" o "EXENTO". */
    fun exportTax(p: Product, business: Double = Itbis.NORMAL): String =
        if (p.taxable != 1L) "EXENTO" else (p.taxRate?.takeIf { it > 0 } ?: business.takeIf { it > 0 } ?: Itbis.NORMAL).fmtQty()

    // ---------- Exportar ----------

    /** Columnas del archivo que se exporta (las mismas que se reconocen al importar). */
    val exportHeader = listOf("Código", "Nombre", "Categoría", "Costo", "Precio", "Existencia", "Mínimo", "Unidad", "ITBIS",
        "Unid. por paquete", "Precio del paquete", "Código del paquete", "Ofertas")

    /** Con las áreas encendidas, el archivo lleva también la columna "Área". */
    fun exportHeader(areas: Boolean) = if (areas) exportHeader + "Área" else exportHeader

    /** Venta al por mayor (86): las columnas de por mayor, al final (solo con la venta al por mayor encendida). */
    val wholesaleHeader = listOf("Por mayor", "Precio por mayor", "Por mayor desde")

    fun exportHeader(areas: Boolean, wholesale: Boolean) = exportHeader(areas) + if (wholesale) wholesaleHeader else emptyList()

    /** Las celdas de por mayor de un producto: "general" / "fijo" / "no", el precio fijo y "desde N" (vacío = no). */
    fun exportWholesale(p: Product, prices: Boolean): List<String> = listOf(
        exportWholesaleMode(p),
        if (prices && p.wholesaleMode.toInt() == Wholesale.FIXED && p.wholesalePrice > 0) Money.plain(p.wholesalePrice).replace(",", "") else "",
        if (p.wholesaleMode.toInt() != Wholesale.NONE && p.wholesaleMin > 0) p.wholesaleMin.fmtQty() else "",
    )

    fun exportRow(p: Product, category: String, prices: Boolean, stock: Boolean, packs: Boolean, business: Double = Itbis.NORMAL, area: String? = null): List<String> {
        fun m(v: Long) = Money.plain(v).replace(",", "")
        val big = Packs.presentations(p).maxByOrNull { it.qty }
        val deals = Packs.deals(p).joinToString("; ") { "${it.qty.fmtQty()} por ${m(it.price)}" }
        return listOf(
            p.code, p.fullName, category, if (prices) m(p.cost) else "", if (prices) m(p.price) else "",
            if (stock && p.trackStock == 1L) p.stock.fmtQty() else "", if (stock) p.minStock.fmtQty() else "", p.unit, exportTax(p, business),
            if (packs) big?.qty?.fmtQty().orEmpty() else "", if (packs && big != null) m(big.price) else "", if (packs) big?.code.orEmpty() else "", if (packs) deals else "",
        ) + listOfNotNull(area)
    }
}
