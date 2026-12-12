package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable

/** Un producto de una plantilla (lista de productos comunes de un tipo de negocio). [price] en centavos, null = sin precio sugerido. */
@Serializable
data class TemplateItem(
    val name: String,
    val category: String,
    /** Como se escribe en la lista: und, libra, galón, pie, yarda, metro, servicio. */
    val unit: String = "und",
    /** "18", "16" o "exento". */
    val tax: String = "18",
    val price: Long? = null,
    /** Código de barras solo si se conoce de verdad (vacío = la app le da su código interno). */
    val code: String = "",
)

/** Un precio de Poner precios (en centavos). */
@Serializable
data class PriceChange(val id: Long, val price: Long)

/** Una plantilla completa, como la da el servidor. */
@Serializable
data class ProductTemplate(val id: String, val title: String, val items: List<TemplateItem>)

/** Lo que dice la lista de plantillas: cuántos productos y categorías trae cada una. */
@Serializable
data class TemplateSummary(val id: String, val title: String, val count: Int, val categories: Int, val note: String = "")

@Serializable
data class TemplateList(val templates: List<TemplateSummary>)

/**
 * Plantillas de productos por tipo de negocio (3.x · Cargar productos de ejemplo). Los archivos están en el servidor
 * (server/src/main/resources/plantillas/<tipo>.csv) para que el dueño de Vitrina los revise y cambie sin tocar código;
 * aquí está cómo se leen, cómo se revisan y cómo pasan a la importación de siempre (mismas operaciones, mismo deshacer).
 */
object ProductTemplates {
    /** [icon]: la figura de su tarjeta; [types]: los tipos de negocio que la eligen solos. */
    data class Kind(val id: String, val title: String, val icon: String, val note: String, val types: Set<BusinessType>)

    val kinds = listOf(
        Kind("colmado", "Colmado y minimarket", "cart", "víveres, bebidas, limpieza", setOf(BusinessType.COLMADO, BusinessType.SUPER)),
        Kind("ferreteria", "Ferretería", "tools", "plomería, electricidad, pinturas", setOf(BusinessType.HARDWARE)),
        Kind("farmacia", "Farmacia", "pharma", "por principio activo", setOf(BusinessType.PHARMACY)),
        Kind("celulares", "Celulares y accesorios", "phone", "micas y forros por modelo", setOf(BusinessType.PHONES, BusinessType.REPAIR)),
    )

    fun kind(id: String) = kinds.firstOrNull { it.id == id }

    /** La plantilla que corresponde al tipo de negocio (null = ninguna; se elige a mano). */
    fun forBusiness(type: String): Kind? = BusinessType.of(type)?.let { t -> kinds.firstOrNull { t in it.types } }

    /** Así queda anotada la importación ("Importaciones de las últimas 24 horas" y Poner precios la reconocen). */
    const val FILE_PREFIX = "Plantilla: "
    fun fileName(k: Kind) = FILE_PREFIX + k.title
    fun isTemplateImport(fileName: String) = fileName.startsWith(FILE_PREFIX)
    fun kindOfFile(fileName: String): Kind? = if (!isTemplateImport(fileName)) null else kinds.firstOrNull { it.title == fileName.removePrefix(FILE_PREFIX).trim() }

    val TAXES = setOf("18", "16", "exento")
    val UNITS = setOf("und", "libra", "galón", "pie", "yarda", "metro", "servicio")

    private val HEADER = listOf("nombre", "categoria", "unidad", "itbis", "precio", "codigo")

    /**
     * Lee el CSV de una plantilla (separado por comas, comillas como Excel; las líneas con # son notas).
     * Las filas que no se entienden se reportan con su número de línea.
     */
    fun parseCsv(id: String, title: String, text: String): Pair<ProductTemplate, List<String>> {
        val problems = mutableListOf<String>()
        val clean = text.removePrefix("﻿")
        val lines = clean.split('\n')
        val data = StringBuilder()
        val lineNo = mutableListOf<Int>()
        lines.forEachIndexed { i, l -> if (!l.trimStart().startsWith("#") && l.isNotBlank()) { data.append(l.trimEnd('\r')).append('\n'); lineNo += i + 1 } }
        val rows = Sheets.readText(data.toString(), ',')
        val items = mutableListOf<TemplateItem>()
        rows.forEachIndexed { r, cells ->
            val n = lineNo.getOrElse(r) { 0 }
            val c = cells.map { it.trim() }
            if (r == 0) {
                if (c.take(HEADER.size).map { it.lowercase() } != HEADER) problems += "Línea $n: los títulos deben ser ${HEADER.joinToString(",")}"
                return@forEachIndexed
            }
            if (c.all { it.isEmpty() }) return@forEachIndexed
            val price = c.getOrNull(4).orEmpty().takeIf { it.isNotEmpty() }?.let { p -> ProductImport.parseMoney(p) ?: run { problems += "Línea $n: precio no válido ($p)"; null } }
            items += TemplateItem(
                name = c.getOrNull(0).orEmpty(), category = c.getOrNull(1).orEmpty(), unit = c.getOrNull(2).orEmpty().ifEmpty { "und" },
                tax = c.getOrNull(3).orEmpty().lowercase().ifEmpty { "18" }, price = price, code = c.getOrNull(5).orEmpty(),
            )
        }
        val t = ProductTemplate(id, title, items)
        return t to (problems + problems(t))
    }

    /** Lo que está mal en una plantilla (vacío = está bien): nombres repetidos, sin categoría, ITBIS o unidad raros, precios negativos, códigos malos. */
    fun problems(t: ProductTemplate): List<String> = buildList {
        if (t.items.isEmpty()) add("La plantilla ${t.id} no tiene productos")
        val seen = HashSet<String>()
        val codes = HashSet<String>()
        for (it in t.items) {
            val who = it.name.ifBlank { "(sin nombre)" }
            if (it.name.isBlank()) add("Un producto sin nombre")
            else if (!seen.add(norm(it.name))) add("Nombre repetido: ${it.name}")
            if (it.category.isBlank()) add("$who: sin categoría")
            if (it.tax !in TAXES) add("$who: ITBIS no válido (${it.tax}); usa 18, 16 o exento")
            if (it.unit !in UNITS) add("$who: unidad no válida (${it.unit})")
            if ((it.price ?: 0) < 0) add("$who: precio negativo")
            if (it.code.isNotEmpty()) {
                if (!validBarcode(it.code)) add("$who: el código ${it.code} no es un código de barras válido")
                else if (!codes.add(it.code)) add("$who: código repetido ${it.code}")
            }
        }
    }

    /** EAN-13, EAN-8, UPC-A (12) o GTIN-14 con su dígito de control correcto. */
    fun validBarcode(code: String): Boolean {
        if (code.length !in setOf(8, 12, 13, 14) || !code.all { it.isDigit() }) return false
        val body = code.dropLast(1)
        val sum = body.reversed().mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 3 else 1 }.sum()
        return (10 - sum % 10) % 10 == code.last() - '0'
    }

    private fun norm(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ")

    fun summary(t: ProductTemplate) = TemplateSummary(t.id, t.title, t.items.size, t.items.map { it.category }.distinct().size, kind(t.id)?.note.orEmpty())

    /** Las categorías en el orden de la lista, con cuántos productos trae cada una. */
    fun categories(t: ProductTemplate): List<Pair<String, Int>> = t.items.groupBy { it.category }.map { it.key to it.value.size }

    /** La unidad como la guarda la app (libra → lb, metro → m; las demás igual). */
    fun appUnit(unit: String): String = when (unit) { "libra" -> "lb"; "metro" -> "m"; else -> unit }

    /** "18 %", "16 %" o "Exento". */
    fun taxLabel(tax: String) = if (tax == "exento") "Exento" else "$tax %"

    /** Pasa los productos elegidos a filas de la importación de siempre. Sin precio sugerido (o [withPrices] = false) entran en 0. */
    fun toImportItems(items: List<TemplateItem>, withPrices: Boolean): List<ImportItem> = items.mapIndexed { i, it ->
        val tax = ProductImport.parseTax(it.tax)
        ImportItem(
            row = i + 1, code = it.code, name = it.name, price = if (withPrices) it.price?.takeIf { p -> p > 0 } else null, category = it.category,
            unit = appUnit(it.unit), taxable = tax?.first ?: true, taxRate = tax?.second, service = it.unit == "servicio",
        )
    }

    /** Qué pasa con cada producto al cargar: nuevo, o ya lo tienes (mismo código o, sin código, el mismo nombre) y no se toca. */
    fun plan(items: List<TemplateItem>, products: List<Product>): Pair<List<TemplateItem>, List<TemplateItem>> {
        val (byCode, byName) = ProductImport.indexes(products)
        val names = products.filter { it.active == 1L }.map { norm(it.name) }.toHashSet()
        return items.partition { it ->
            val existing = if (it.code.isNotBlank()) byCode[it.code.lowercase()] else byName[norm(it.name)]
            existing == null && (it.code.isNotBlank() || norm(it.name) !in names)
        }
    }

    // ---------- Poner precios ----------

    /** Precios por envío (a la nube o al equipo principal). */
    const val PRICES_CHUNK = 200

    /** ¿Ya tiene el precio del dueño? (lo escribió o aceptó el sugerido después de cargarlo: se tocó después de crearlo). */
    fun hasOwnPrice(p: Product) = p.price > 0 && p.updatedAt > p.createdAt

    /** "312 de 486 con tu precio". */
    fun progress(products: List<Product>): Pair<Int, Int> = products.count(::hasOwnPrice) to products.size

    /** El precio sugerido de cada producto, por su nombre, de las plantillas que se tengan. */
    fun suggestions(templates: List<ProductTemplate>): Map<String, Long> =
        templates.flatMap { it.items }.filter { (it.price ?: 0) > 0 }.associate { norm(it.name) to it.price!! }

    fun suggested(p: Product, byName: Map<String, Long>): Long? = byName[norm(p.name)] ?: p.price.takeIf { it > 0 && !hasOwnPrice(p) }

    /** La tabla de una plantilla para bajarla (Excel o CSV) con las columnas que reconoce Importar productos. */
    fun sheet(t: ProductTemplate): List<List<String>> =
        listOf(listOf("Código", "Nombre", "Categoría", "Unidad", "ITBIS", "Precio")) +
            t.items.map { listOf(it.code, it.name, it.category, appUnit(it.unit), if (it.tax == "exento") "EXENTO" else it.tax, it.price?.let { p -> Money.plain(p).replace(",", "") }.orEmpty()) }
}
