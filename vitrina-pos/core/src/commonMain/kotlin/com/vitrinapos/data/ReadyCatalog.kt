package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Catálogo listo (2.ª versión): el dueño marca los productos de la lista que vende, les pone código, costo, precio y
 * existencia ahí mismo y los pasa al catálogo listos para vender (nada queda pendiente en Poner precios). Los que ya tiene
 * salen bloqueados ("Ya lo tienes"). Aquí están las reglas, sin pantalla: el precio de cada fila, qué ya está en el
 * catálogo, qué falta antes de pasar, cómo quedan las filas de la importación y el borrador que se guarda en el equipo.
 */
object ReadyCatalog {
    /** Cómo se llena el precio de las filas donde el dueño no escribió uno. */
    enum class PriceMode { SUGGESTED, COST_PLUS, MANUAL }

    /** Lo que el dueño escribió en una fila (tal cual, para que el borrador lo devuelva igual). */
    @Serializable
    data class Edit(val code: String = "", val cost: String = "", val price: String = "", val stock: String = "") {
        fun isEmpty() = code.isBlank() && cost.isBlank() && price.isBlank() && stock.isBlank()
    }

    /** El borrador de un negocio: lo marcado, lo escrito y cómo se ponen los precios. Se guarda solo en este equipo. */
    @Serializable
    data class Draft(val marked: List<String> = emptyList(), val edits: Map<String, Edit> = emptyMap(), val mode: String = PriceMode.SUGGESTED.name, val pct: Int = DEFAULT_PCT) {
        fun priceMode() = PriceMode.entries.firstOrNull { it.name == mode } ?: PriceMode.SUGGESTED
    }

    const val DEFAULT_PCT = 25
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    fun encode(d: Draft): String = json.encodeToString(Draft.serializer(), d)
    fun decode(text: String?): Draft = text?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(Draft.serializer(), it) }.getOrNull() } ?: Draft()
    /** Dónde se guarda el borrador (la tabla meta del equipo: no se sincroniza). */
    fun draftKey(business: String) = "catalogoListo.borrador.${business.ifBlank { "local" }}"

    /** La llave de una fila: su lista y su nombre (sin tildes ni mayúsculas). */
    fun key(l: ProductTemplates.Line) = l.kindId + "|" + ProductTemplates.norm(l.item.name)

    /** El precio de una fila: [cents] null = no tiene; [typed] = lo escribió el dueño (si no, sale gris como sugerencia). */
    data class Price(val cents: Long?, val typed: Boolean)

    /**
     * Lo que se escribe en una fila siempre gana. Si no escribió: Sugerido = el de la lista; Desde mi costo = costo + [pct]
     * (redondeado a pesos que se cobran fácil), y sin costo, el de la lista; Lo pongo yo = nada.
     */
    fun price(item: TemplateItem, e: Edit?, mode: PriceMode, pct: Int, costAllowed: Boolean = true): Price {
        Money.parse(e?.price.orEmpty())?.takeIf { it > 0 }?.let { return Price(it, true) }
        val suggested = item.price?.takeIf { it > 0 }
        val auto = when (mode) {
            PriceMode.SUGGESTED -> suggested
            PriceMode.COST_PLUS -> (if (costAllowed) cost(e) else null)?.let { fromCost(it, pct) } ?: suggested
            PriceMode.MANUAL -> null
        }
        return Price(auto, false)
    }

    fun cost(e: Edit?): Long? = Money.parse(e?.cost.orEmpty())?.takeIf { it >= 0 }
    fun stock(e: Edit?): Double? = parseQty(e?.stock.orEmpty())

    /** Costo + %, redondeado hacia arriba: hasta RD$20 al peso, hasta RD$500 de 5 en 5 y de ahí de 10 en 10. */
    fun fromCost(cost: Long, pct: Int): Long? {
        if (cost <= 0) return null
        val raw = Math.round(cost * (100.0 + pct.coerceIn(0, 1000)) / 100.0)
        return roundPesos(raw)
    }

    fun roundPesos(cents: Long): Long {
        val step = when { cents <= 2_000 -> 100L; cents <= 50_000 -> 500L; else -> 1_000L }
        return ((cents + step - 1) / step) * step
    }

    /** La ganancia sobre el costo (como "Desde mi costo + 25 %": 88 → 110 es 25 %). Null si falta el costo o el precio. */
    fun gainPct(cost: Long?, price: Long?): Int? {
        if (cost == null || cost <= 0 || price == null || price <= 0) return null
        return Math.round((price - cost) * 100.0 / cost).toInt()
    }

    /**
     * Las filas que ya están en el catálogo y con qué producto: el mismo nombre (sin tildes, mayúsculas ni espacios de más)
     * o el mismo código de la lista (también los códigos de más del producto). Con miles de filas: se llama fuera de la pantalla.
     */
    fun owned(lines: List<ProductTemplates.Line>, products: List<Product>): Map<String, Product> {
        val (byCode, _) = ProductImport.indexes(products)
        val byName = HashMap<String, Product>()
        for (p in products) if (p.active == 1L) byName.putIfAbsent(ProductTemplates.norm(p.name), p)
        val out = HashMap<String, Product>()
        for (l in lines) {
            val p = byName[ProductTemplates.norm(l.item.name)] ?: l.item.code.takeIf { it.isNotBlank() }?.let { byCode[it.lowercase()] }
            if (p != null) out[key(l)] = p
        }
        return out
    }

    /** "Buscar en la lista o escanear": por nombre, marca o categoría (sin tildes) o por el código (de la lista o escrito). */
    fun searchKeys(lines: List<ProductTemplates.Line>, query: String, edits: Map<String, Edit>): Set<String>? {
        val q = ProductTemplates.norm(query)
        if (q.isEmpty()) return null
        val raw = query.trim()
        return lines.filter { l ->
            ProductTemplates.norm(l.item.name).contains(q) || ProductTemplates.norm(l.item.brand).contains(q) || ProductTemplates.norm(l.section).contains(q) ||
                (raw.length >= 3 && (l.item.code.startsWith(raw) || edits[key(l)]?.code?.trim()?.startsWith(raw) == true))
        }.mapTo(HashSet()) { key(it) }
    }

    /** El código con que entra: el que escribió o, si no, el de la lista (vacío = la app le da el suyo). */
    fun code(item: TemplateItem, e: Edit?) = e?.code?.trim()?.takeIf { it.isNotEmpty() } ?: item.code

    /** Cómo va lo marcado (la barra de abajo) y qué impide pasarlo. */
    data class Check(val marked: Int, val withPrice: Int, val noPrice: Int, val withCode: Int, val problems: List<String>) {
        val canPass get() = marked > 0 && noPrice == 0 && problems.isEmpty()
    }

    /**
     * Revisa lo marcado antes de pasar: que todos tengan precio, que un código no se repita entre las filas ni sea de un
     * producto que ya tienes, y que la existencia sea un número que sirva.
     */
    fun check(marked: List<ProductTemplates.Line>, edits: Map<String, Edit>, mode: PriceMode, pct: Int, products: List<Product>, costAllowed: Boolean = true): Check =
        check(marked, edits, mode, pct, codeIndex(products), costAllowed)

    /** Los códigos del catálogo (también los de más de cada producto), en minúsculas. */
    fun codeIndex(products: List<Product>): Map<String, Product> = ProductImport.indexes(products).first

    fun check(marked: List<ProductTemplates.Line>, edits: Map<String, Edit>, mode: PriceMode, pct: Int, byCode: Map<String, Product>, costAllowed: Boolean = true): Check {
        var withPrice = 0; var noPrice = 0; var withCode = 0
        val problems = ArrayList<String>()
        val codes = HashMap<String, String>()
        for (l in marked) {
            val e = edits[key(l)]
            if (price(l.item, e, mode, pct, costAllowed).cents != null) withPrice++ else noPrice++
            val c = code(l.item, e)
            if (c.isNotEmpty()) {
                withCode++
                val k = c.lowercase()
                byCode[k]?.let { p -> problems += "El código $c ya es de ${p.name}" }
                codes.put(k, l.item.name)?.let { other -> problems += "El código $c está en $other y en ${l.item.name}" }
            }
            val s = e?.stock.orEmpty()
            if (s.isNotBlank()) {
                val q = parseQty(s)
                if (q == null || q < 0) problems += "Revisa la existencia de ${l.item.name}"
            }
            if (costAllowed && e?.cost.orEmpty().isNotBlank() && cost(e) == null) problems += "Revisa el costo de ${l.item.name}"
        }
        return Check(marked.size, withPrice, noPrice, withCode, problems.distinct())
    }

    /** Las filas marcadas como filas de la importación de siempre: con su precio final, costo, existencia y código. */
    fun toImportItems(marked: List<ProductTemplates.Line>, edits: Map<String, Edit>, mode: PriceMode, pct: Int, costAllowed: Boolean = true): List<ImportItem> =
        marked.mapIndexed { i, l ->
            val it = l.item
            val e = edits[key(l)]
            val tax = ProductImport.parseTax(it.tax)
            val service = it.unit == "servicio"
            ImportItem(
                row = i + 1, code = code(it, e), name = it.name, cost = if (costAllowed) cost(e) else null,
                price = price(it, e, mode, pct, costAllowed).cents, stock = if (service) null else stock(e)?.takeIf { s -> s > 0 },
                category = it.category, unit = ProductTemplates.appUnit(it.unit), taxable = tax?.first ?: true, taxRate = tax?.second, service = service,
            )
        }

    /** Así queda anotada la importación. No empieza con "Plantilla:", así Poner precios no la cuenta como pendiente. */
    const val FILE_PREFIX = "Catálogo listo: "
    fun fileName(ks: List<ProductTemplates.Kind>) = FILE_PREFIX + ks.joinToString(" + ") { it.title }
    fun isReadyImport(fileName: String) = fileName.startsWith(FILE_PREFIX)

    // ---------- Fotos ----------

    private val PHOTO = Regex("^[a-z0-9][a-z0-9_-]*/[a-z0-9][a-z0-9._-]*\\.(webp|jpg|png)$")

    /** La foto de la lista ("colmado/leche-rica-entera-1-l.webp"): solo letras, números, guiones y una carpeta. */
    fun validPhoto(photo: String) = PHOTO.matches(photo) && ".." !in photo

    /** Dónde la da el servidor de Vitrina. */
    fun photoPath(photo: String) = "/v1/plantillas/fotos/$photo"

    /** La figura de una categoría cuando no hay foto (la app la dibuja con su icono). */
    fun iconKey(category: String): String {
        val c = ProductTemplates.norm(category)
        val words = c.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        // Una palabra que empieza así ("lacteo" → "Lácteos"); con espacio, el texto tal cual.
        fun has(vararg w: String) = w.any { s -> if (' ' in s) c.contains(s) else words.any { it.startsWith(s) } }
        return when {
            has("servicio") -> "service"
            has("cerveza", "ron", "licor", "vino", "whisky", "romo") -> "liquor"
            has("lacteo", "leche", "queso", "huevo", "yogur") -> "dairy"
            has("refresco", "bebida", "jugo", "agua", "malta", "mixer") -> "drink"
            has("cafe", "desayuno", "cereal") -> "coffee"
            has("galleta", "dulce", "chocolate", "snack", "picadera", "golosina") -> "sweets"
            has("pantalla", "mica", "forro", "cover", "celular", "cargador", "pines", "puerto", "audifono") -> "phone"
            has("pantalon", "ropa", "camis", "falda", "vestido", "calzado", "zapato", "polo", "interior") -> "clothes"
            has("pan", "panes", "panad", "reposter", "harina", "bizcocho") -> "bread"
            has("carne", "pollo", "embutido", "deli", "pescado", "marisco", "aves") -> "meat"
            has("fruta", "vegetal", "verdura") -> "produce"
            has("congelado", "helado") -> "frozen"
            has("viver", "arroz", "grano", "pasta", "sopa", "enlatado", "conserva") -> "grocery"
            has("condimento", "salsa") -> "oil"
            has("limpieza", "lavander", "desechable", "papel higien") -> "cleaning"
            has("bebe", "mama") -> "baby"
            has("mascota", "perro", "gato", "veterinari", "avicola", "ganader") -> "pets"
            has("medic", "dolor", "gripe", "antibiot", "vitamina", "diabetes", "estomago", "presion", "farmacia", "primeros auxilios", "salud", "ojos", "dermo", "ortoped") -> "pharmacy"
            has("cuidado personal", "higiene", "bucal", "champu", "acondicionador", "piel", "desodorante") -> "personal"
            has("unas", "maquillaje", "esmalte", "tinte", "salon", "belleza", "cabello", "cosmet") -> "beauty"
            has("pintura", "brocha") -> "paint"
            has("electric", "bombillo", "iluminacion", "luces", "breaker", "cable y canal") -> "electric"
            has("plomeria", "griferia", "sanitario", "tanque", "bomba") -> "plumbing"
            has("herramienta", "tornill", "clavo", "herraje", "cerrajer", "ferreter", "broca", "cemento", "acero", "madera", "adhesivo", "escalera", "seguridad industrial", "jardiner") -> "tools"
            has("bateria") -> "phone"
            has("cable", "adaptador") -> "cable"
            has("cuaderno", "utiles", "oficina", "papel y cart", "folder", "libro", "manualidad") -> "school"
            has("juguete", "regalo", "fiesta", "cumpleano", "navidad", "temporada", "decoracion", "bisuteria") -> "gift"
            has("motor", "goma", "freno", "bujia", "suspension", "carro", "lubricante", "cadena", "filtro") -> "vehicle"
            has("nevera", "televisor", "abanico", "electrodom", "cocina", "utensilio") -> "appliance"
            has("cigarr", "recarga") -> "recharge"
            has("hogar", "plastico", "organizador") -> "home"
            else -> "generic"
        }
    }
}
