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
    /** La marca (columna opcional "marca"); solo se muestra en la vista previa. */
    val brand: String = "",
    /** La foto (columna opcional "foto"): "colmado/leche-rica-entera-1-l.webp", la da el servidor en /v1/plantillas/fotos/. */
    val photo: String = "",
)

/** Un precio de Poner precios (en centavos). */
@Serializable
data class PriceChange(val id: Long, val price: Long)

/** La foto de un producto (el nombre del archivo ya guardado en las imágenes del negocio). */
@Serializable
data class ProductPhoto(val id: Long, val image: String)

/** Una plantilla completa, como la da el servidor. */
@Serializable
data class ProductTemplate(val id: String, val title: String, val items: List<TemplateItem>)

/** Lo que dice la lista de plantillas: cuántos productos y categorías trae cada una. */
@Serializable
data class TemplateSummary(val id: String, val title: String, val count: Int, val categories: Int, val note: String = "")

@Serializable
data class TemplateList(val templates: List<TemplateSummary>)

/**
 * Plantillas de productos por tipo de negocio (4.10 · Catálogo listo para tu negocio). Los archivos están en el servidor
 * (server/src/main/resources/plantillas/<tipo>.csv) para que el dueño de Vitrina los revise y cambie sin tocar código;
 * aquí está cómo se leen, cuáles le tocan a cada negocio, cómo se juntan dos listas y cómo pasan a la importación de
 * siempre (mismas operaciones, mismo deshacer).
 */
object ProductTemplates {
    /**
     * Una lista. [icon]: la figura de su tarjeta (la app la dibuja; la página web usa [emoji]); [color]: su color (ARGB);
     * [note]: lo que trae, cuando todavía no se sabe cuántos productos.
     */
    data class Kind(val id: String, val title: String, val icon: String, val color: Long, val emoji: String, val note: String)

    val kinds = listOf(
        Kind("colmado", "Colmado y minimarket", "cart", 0xFF11796A, "🛒", "víveres, bebidas, limpieza"),
        Kind("supermercado", "Supermercado", "store", 0xFF2E7D32, "🏬", "víveres, carnes, limpieza, hogar"),
        Kind("ferreteria", "Ferretería", "tools", 0xFFB86E00, "🔩", "plomería, electricidad, pinturas"),
        Kind("farmacia", "Farmacia", "pharma", 0xFF1E63C6, "💊", "por principio activo"),
        Kind("celulares", "Celulares y accesorios", "phone", 0xFF7B3FC4, "📱", "micas y forros por modelo"),
        Kind("taller", "Repuestos de taller", "wrench", 0xFF00838F, "🔧", "pantallas, baterías, herramientas"),
        Kind("licoreria", "Licorería / drink", "drink", 0xFF8E2C48, "🍾", "rones, cervezas, vinos, hielo"),
        Kind("repuestos", "Repuestos de motor", "moto", 0xFF5D4037, "🏍️", "piezas, gomas, aceites"),
        Kind("belleza", "Belleza y salón", "beauty", 0xFFC2185B, "💅", "cabello, uñas, maquillaje"),
        Kind("agropecuaria", "Agropecuaria y mascotas", "agro", 0xFF558B2F, "🐾", "semillas, abonos, alimento animal"),
        Kind("libreria", "Librería y papelería", "book", 0xFF0277BD, "📚", "útiles escolares y de oficina"),
        Kind("ropa", "Ropa y calzado", "shirt", 0xFF3949AB, "👕", "ropa, calzado y accesorios"),
        Kind("panaderia", "Panadería y repostería", "bread", 0xFFA0522D, "🥖", "panes, bizcochos, dulces"),
        Kind("electrodomesticos", "Electrodomésticos", "appliance", 0xFF455A64, "📺", "cocina, hogar, sonido"),
        Kind("bazar", "Bazar y regalos", "gift", 0xFFD84315, "🎁", "regalos, hogar, juguetes"),
        Kind("lavadero", "Productos para vehículos", "car", 0xFF1565C0, "🚗", "ceras, ambientadores, cuidado del vehículo"),
    )

    fun kind(id: String) = kinds.firstOrNull { it.id == id }

    /** La lista de cada tipo de negocio (Otro no tiene: se elige a mano). */
    val byType: Map<BusinessType, String> = mapOf(
        BusinessType.COLMADO to "colmado", BusinessType.SUPER to "supermercado", BusinessType.HARDWARE to "ferreteria",
        BusinessType.PHARMACY to "farmacia", BusinessType.PHONES to "celulares", BusinessType.REPAIR to "taller",
        BusinessType.CLOTHES to "ropa", BusinessType.SPA to "belleza", BusinessType.CARWASH to "lavadero",
    )

    /** La plantilla que corresponde al tipo de negocio (null = ninguna; se elige a mano). */
    fun forBusiness(type: String): Kind? = BusinessType.of(type)?.let { byType[it] }?.let(::kind)

    /** "en un colmado", "en una ferretería"… (para "Los productos que se venden en un colmado"). */
    fun wherePhrase(type: String): String = when (BusinessType.of(type)) {
        BusinessType.COLMADO -> "en un colmado"
        BusinessType.SUPER -> "en un supermercado"
        BusinessType.HARDWARE -> "en una ferretería"
        BusinessType.PHARMACY -> "en una farmacia"
        BusinessType.PHONES -> "en una tienda de celulares"
        BusinessType.REPAIR -> "en un taller de reparación"
        BusinessType.CLOTHES -> "en una tienda de ropa"
        BusinessType.SPA -> "en un salón o spa"
        BusinessType.CARWASH -> "en un lavadero"
        else -> "en tu negocio"
    }

    /** Una lista que le toca al negocio y por qué ("Tu tipo de negocio", "Tienes el taller"…). */
    data class Pick(val id: String, val why: String)

    /**
     * Las listas que le tocan a este negocio: la de su tipo y las de los módulos que tiene encendidos (el taller, la
     * farmacia, el lavadero, el spa), sin repetir. Sin tipo de negocio elegido, ninguna: se escoge a mano ("¿Qué vendes?").
     */
    fun forSettings(s: AppSettings, ctx: FeatureCtx = FeatureCtx(s)): List<Pick> {
        val type = BusinessType.of(s.businessType) ?: return emptyList()
        val out = LinkedHashMap<String, Pick>()
        byType[type]?.let { out[it] = Pick(it, "Tu tipo de negocio") }
        fun module(on: Boolean, id: String, why: String) { if (on && id !in out) out[id] = Pick(id, why) }
        // Lo que ve (la regla única): un interruptor que quedó encendido de otro tipo no sugiere su lista.
        fun sees(f: Feature) = BusinessFeatures.shown(ctx, f)
        module(sees(Feature.TALLER), "taller", "Tienes el taller")
        module(sees(Feature.PHARMA) || sees(Feature.INSURANCE), "farmacia", "Tienes la farmacia")
        module(sees(Feature.CARWASH), "lavadero", "Tienes el lavadero")
        module(sees(Feature.SPA), "belleza", "Tienes el spa")
        return out.values.toList()
    }

    /** Solo las que existen ([available] = las que da el servidor; null = todavía no se sabe y se muestran todas). */
    fun <T> onlyAvailable(list: List<T>, available: Set<String>?, id: (T) -> String): List<T> =
        if (available == null) list else list.filter { id(it) in available }

    /** Las demás listas para "¿Vendes algo más?" (las que no están ya en pantalla), filtradas por lo que se busca. */
    fun others(shown: Collection<String>, available: Set<String>?, query: String = ""): List<Kind> {
        val q = norm(query)
        return onlyAvailable(kinds, available) { it.id }.filter { it.id !in shown && (q.isEmpty() || norm(it.title + " " + it.note).contains(q)) }
    }

    // ---------- Dos o más listas juntas ----------

    /** Un producto de las listas elegidas: [section] es su categoría en "¿Qué vendes?" (con el nombre de la lista si dos listas la repiten). */
    data class Line(val kindId: String, val section: String, val item: TemplateItem)

    /**
     * Junta las listas elegidas en una sola: las categorías que se llaman igual en dos listas llevan el nombre de la lista
     * ("Accesorios · Repuestos de taller"); un producto que está en dos listas sale una sola vez (la primera).
     */
    fun merge(ts: List<ProductTemplate>): List<Line> {
        val owners = HashMap<String, MutableSet<String>>()
        for (t in ts) for (it in t.items) owners.getOrPut(norm(it.category)) { HashSet() } += t.id
        val seen = HashSet<String>()
        val out = ArrayList<Line>(ts.sumOf { it.items.size })
        for (t in ts) {
            val title = kind(t.id)?.title ?: t.title
            for (it in t.items) {
                if (!seen.add(norm(it.name))) continue
                val shared = (owners[norm(it.category)]?.size ?: 0) > 1
                out += Line(t.id, if (shared) "${it.category} · $title" else it.category, it)
            }
        }
        return out
    }

    /** Las categorías de las listas juntas, en su orden, con cuántos productos trae cada una. */
    fun sections(lines: List<Line>): List<Pair<String, Int>> {
        val m = LinkedHashMap<String, Int>()
        for (l in lines) m[l.section] = (m[l.section] ?: 0) + 1
        return m.toList()
    }

    /** "Buscar en la lista": por nombre, marca o categoría, sin importar tildes ni mayúsculas. */
    fun search(lines: List<Line>, query: String): List<Line> {
        val q = norm(query)
        if (q.isEmpty()) return lines
        return lines.filter { norm(it.item.name).contains(q) || norm(it.item.brand).contains(q) || norm(it.section).contains(q) }
    }

    /** Así queda anotada la importación ("Importaciones de las últimas 24 horas" y Poner precios la reconocen). */
    const val FILE_PREFIX = "Plantilla: "
    private const val JOIN = " + "
    fun fileName(k: Kind) = FILE_PREFIX + k.title
    fun fileName(ks: List<Kind>) = FILE_PREFIX + ks.joinToString(JOIN) { it.title }
    fun isTemplateImport(fileName: String) = fileName.startsWith(FILE_PREFIX)
    fun kindOfFile(fileName: String): Kind? = kindsOfFile(fileName).firstOrNull()
    /** Las listas de una importación (una o varias juntas: "Plantilla: Celulares y accesorios + Repuestos de taller"). */
    fun kindsOfFile(fileName: String): List<Kind> = if (!isTemplateImport(fileName)) emptyList()
        else fileName.removePrefix(FILE_PREFIX).split(JOIN).mapNotNull { t -> kinds.firstOrNull { it.title == t.trim() } }

    val TAXES = setOf("18", "16", "exento")
    val UNITS = setOf("und", "libra", "galón", "pie", "yarda", "metro", "servicio")

    /** Las columnas que se entienden (en cualquier orden; los títulos sin importar tildes ni mayúsculas). Solo nombre y categoria son obligatorias. */
    val COLUMNS = listOf("nombre", "categoria", "unidad", "itbis", "precio", "codigo", "marca", "foto")
    private val REQUIRED = listOf("nombre", "categoria")

    /**
     * Lee el CSV de una plantilla (separado por comas, comillas como Excel; las líneas con # son notas). Las columnas se
     * buscan por su título: nombre,categoria,unidad,itbis,precio,codigo y, si están, marca y foto.
     * Las filas que no se entienden se reportan con su número de línea.
     */
    fun parseCsv(id: String, title: String, text: String): Pair<ProductTemplate, List<String>> {
        val problems = mutableListOf<String>()
        val clean = text.removePrefix("\uFEFF")
        val lines = clean.split('\n')
        val data = StringBuilder()
        val lineNo = mutableListOf<Int>()
        lines.forEachIndexed { i, l -> if (!l.trimStart().startsWith("#") && l.isNotBlank()) { data.append(l.trimEnd('\r')).append('\n'); lineNo += i + 1 } }
        val rows = Sheets.readText(data.toString(), ',')
        val items = ArrayList<TemplateItem>(rows.size)
        var col: Map<String, Int> = emptyMap()
        rows.forEachIndexed { r, cells ->
            val n = lineNo.getOrElse(r) { 0 }
            val c = cells.map { it.trim() }
            if (r == 0) {
                val names = c.map(::norm)
                col = names.withIndex().filter { it.value in COLUMNS }.associate { it.value to it.index }
                val missing = REQUIRED.filter { it !in col }
                if (missing.isNotEmpty()) problems += "Línea $n: faltan las columnas ${missing.joinToString(", ")} (los títulos son ${COLUMNS.joinToString(",")})"
                val unknown = c.filterIndexed { i, h -> h.isNotEmpty() && names[i] !in COLUMNS }
                if (unknown.isNotEmpty()) problems += "Línea $n: columnas que no se entienden: ${unknown.joinToString(", ")}"
                return@forEachIndexed
            }
            if (c.all { it.isEmpty() }) return@forEachIndexed
            fun cell(name: String) = col[name]?.let { c.getOrNull(it) }.orEmpty()
            val price = cell("precio").takeIf { it.isNotEmpty() }?.let { p -> ProductImport.parseMoney(p) ?: run { problems += "Línea $n: precio no válido ($p)"; null } }
            items += TemplateItem(
                name = cell("nombre"), category = cell("categoria"), unit = cell("unidad").ifEmpty { "und" },
                tax = cell("itbis").lowercase().ifEmpty { "18" }, price = price, code = cell("codigo"), brand = cell("marca"),
                photo = cell("foto"),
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
            if (it.photo.isNotEmpty() && !ReadyCatalog.validPhoto(it.photo)) add("$who: la foto ${it.photo} no es válida (carpeta/nombre.webp, .jpg o .png)")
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

    private val MARKS = Regex("\\p{M}")
    private val SPACES = Regex("\\s+")
    internal fun norm(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(MARKS, "").replace(SPACES, " ")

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
    fun plan(items: List<TemplateItem>, products: List<Product>): Pair<List<TemplateItem>, List<TemplateItem>> = planBy(items, products) { it }

    /** Lo mismo con las listas juntas ([merge]): las líneas nuevas y las que ya tienes. */
    fun planLines(lines: List<Line>, products: List<Product>): Pair<List<Line>, List<Line>> = planBy(lines, products) { it.item }

    private fun <T> planBy(list: List<T>, products: List<Product>, item: (T) -> TemplateItem): Pair<List<T>, List<T>> {
        val (byCode, byName) = ProductImport.indexes(products)
        val names = products.filter { it.active == 1L }.map { norm(it.name) }.toHashSet()
        return list.partition { x ->
            val it = item(x)
            val n = norm(it.name)
            val existing = if (it.code.isNotBlank()) byCode[it.code.lowercase()] else byName[n]
            existing == null && (it.code.isNotBlank() || n !in names)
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
