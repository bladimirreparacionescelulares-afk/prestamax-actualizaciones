package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** "Cómo le va a tu catálogo": lo de los últimos días (solo cuentas por día; nunca quién ni desde dónde). */
@Serializable
data class CatalogStats(
    val days: Int = 7,
    val visits: Int = 0,
    val whatsapp: Int = 0,
    val orders: Int = 0,
    val views: Int = 0,
    val top: List<CatalogTop> = emptyList(),
)

/** Un producto de "Lo más visto": su dibujito, su nombre y cuántas veces se abrió su ficha. */
@Serializable
data class CatalogTop(val id: Long, val name: String, val icon: String, val n: Int)

/**
 * Catálogo en línea: una página bonita con los productos del negocio (…/c/<enlace>), para compartir por WhatsApp o con
 * un QR en el mostrador. Solo para ver: sin cuenta y sin carrito; el cliente pregunta por WhatsApp (y, si el negocio tiene
 * Vitrina Pedidos, pide a domicilio desde ahí). Vive en la nube, como la consulta del taller y Vitrina Pedidos.
 *
 * Todo va en un solo ajuste del negocio (`catalogConfig`, JSON), que llega a los equipos como cualquier otro ajuste.
 */
@Serializable
data class OnlineCatalogConfig(
    /** "Mostrar mi catálogo en internet": apagado, la página no existe. */
    val on: Boolean = false,
    /** Se ven los precios (apagado: "Pregunta el precio"). */
    val prices: Boolean = true,
    /** Los agotados salen con "Agotado" (apagado: no salen). */
    val soldOut: Boolean = true,
    /** Las categorías que NO salen (las nuevas salen solas). */
    val hiddenCats: List<Long> = emptyList(),
    /** Las áreas del negocio que NO salen (solo si tiene áreas; un producto sin área siempre sale). */
    val hiddenAreas: List<Long> = emptyList(),
    /** Los productos que el dueño escondió uno por uno (los nuevos salen solos). Las variantes van todas juntas. */
    val hiddenProducts: List<Long> = emptyList(),
    /** Los servicios con precio (o "Consultar") salen en su sección "Servicios". */
    val services: Boolean = true,
    /** "Ofertas de la semana" arriba (las promociones y ofertas que valen ahora). */
    val offers: Boolean = true,
    /** El botón de WhatsApp y su número (vacío = el teléfono del negocio). */
    val whatsapp: Boolean = true,
    val whatsappPhone: String = "",
    /** El botón "Pedir a domicilio" (solo si el negocio tiene Vitrina Pedidos encendido). */
    val delivery: Boolean = true,
    /** El color de la cabecera (uno de [OnlineCatalog.COLORS]). */
    val color: String = OnlineCatalog.DEFAULT_COLOR,
    /** La foto de portada (opcional; vacío = un fondo con el color). Se sube como el logo. */
    val cover: String = "",
)

object OnlineCatalog {
    const val SETTING = "catalogConfig"
    const val DEFAULT_COLOR = "verde"
    /** Cuántos productos escondidos a mano se guardan como mucho (el ajuste viaja con la configuración del negocio). */
    const val MAX_HIDDEN = 4000
    /** "Nuevo" en la tarjeta: los productos creados en los últimos 15 días. */
    const val NEW_DAYS = 15

    /** Un color de la cabecera: el nombre que se guarda, el de la muestra y el degradado (de oscuro a claro). */
    data class Swatch(val key: String, val label: String, val main: Long, val dark: String, val mid: String, val light: String)

    /** Los 5 colores de la maqueta. */
    val COLORS = listOf(
        Swatch("verde", "Verde", 0xFF11796A, "#0e3b33", "#11796a", "#1f9a86"),
        Swatch("azul", "Azul marino", 0xFF1C2A44, "#0f1828", "#1c2a44", "#34507e"),
        Swatch("rojo", "Rojo", 0xFFC2361F, "#5a170d", "#c2361f", "#e0653f"),
        Swatch("morado", "Morado", 0xFF6B3FA0, "#2f1748", "#6b3fa0", "#8f66c6"),
        Swatch("negro", "Negro", 0xFF141A1F, "#07090b", "#141a1f", "#3a444e"),
    )

    fun swatch(key: String): Swatch = COLORS.firstOrNull { it.key == key } ?: COLORS.first()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val IMAGE = Regex("[A-Za-z0-9_.-]{1,80}")

    fun config(s: AppSettings): OnlineCatalogConfig = parse(s.catalogConfig)
    fun parse(text: String): OnlineCatalogConfig =
        if (text.isBlank()) OnlineCatalogConfig() else runCatching { json.decodeFromString(OnlineCatalogConfig.serializer(), text) }.getOrDefault(OnlineCatalogConfig())
    fun encode(c: OnlineCatalogConfig): String = json.encodeToString(OnlineCatalogConfig.serializer(), clean(c))

    fun clean(c: OnlineCatalogConfig): OnlineCatalogConfig = c.copy(
        hiddenCats = c.hiddenCats.distinct().take(500),
        hiddenAreas = c.hiddenAreas.distinct().take(100),
        hiddenProducts = c.hiddenProducts.distinct().take(MAX_HIDDEN),
        whatsappPhone = c.whatsappPhone.filter { it.isDigit() || it in " -+()" }.trim().take(20),
        color = c.color.takeIf { k -> COLORS.any { it.key == k } } ?: DEFAULT_COLOR,
        cover = c.cover.trim().takeIf { IMAGE.matches(it) }.orEmpty(),
    )

    /** El enlace de la página: la misma dirección de Vitrina Pedidos ([Shop.link]) con /c/ en vez de /t/. */
    fun link(bookingBase: String, slug: String): String {
        if (bookingBase.isBlank() || slug.isBlank()) return ""
        return bookingBase.trimEnd('/').removeSuffix("/reservas") + "/c/" + slug
    }

    /** El número de WhatsApp del botón (con el código del país; null = no hay número). */
    fun whatsapp(c: OnlineCatalogConfig, s: AppSettings): String? = whatsappNumber(c.whatsappPhone.ifBlank { s.phone }, s.whatsappCountry)

    // ---------------- Los productos que se ven ----------------
    // Cada negocio muestra solo lo suyo, por sus categorías, y solo lo que el dueño deja desde Vitrina: las categorías, las
    // áreas y los productos que esconde no salen. Ya no se usan las marcas de "Vender en la app" de Vitrina Pedidos: el
    // catálogo tiene su propio control (Configuración → Catálogo en línea → Qué se muestra).

    /**
     * Lo que puede salir como producto: activo, con precio y que se vende como producto (no los servicios, las membresías,
     * los paquetes de sesiones, los de lavadero, los de "precio al vender" ni los de receta o controlados). Los celulares con
     * IMEI sí salen (en Vitrina Pedidos no, porque no se piden a domicilio).
     */
    fun listable(p: Product): Boolean =
        p.active == 1L && p.isService == 0L && p.membership == 0L && p.sessions == 0L && p.washPrices.isBlank() && p.askPrice == 0L &&
            p.rxRequired == 0L && p.controlled.isBlank() && p.price > 0

    /**
     * Lo que puede salir como servicio: activo, un servicio (o uno de lavadero) con precio, con "precio al vender"
     * ("Consultar") o con precios por tamaño ("Desde …"). Nunca las membresías, los paquetes de sesiones, los de receta ni
     * los controlados.
     */
    fun serviceListable(p: Product): Boolean =
        p.active == 1L && (p.isService == 1L || p.washPrices.isNotBlank()) && p.membership == 0L && p.sessions == 0L &&
            p.rxRequired == 0L && p.controlled.isBlank() && (p.price > 0 || p.askPrice == 1L || p.washPrices.isNotBlank())

    fun soldOut(p: Product): Boolean = p.trackStock == 1L && p.stock <= 0.0

    /** El área del producto para el catálogo: la suya o la de su categoría (null = sin área, o el negocio no usa áreas). */
    fun areaOf(p: Product, categoryAreas: Map<Long, Long?>, s: AppSettings): Long? =
        if (!s.areasOn) null else p.areaId ?: p.categoryId?.let { categoryAreas[it] }

    /** El dueño lo escondió: el producto, su categoría o su área ([area] de [areaOf]). */
    fun hidden(p: Product, c: OnlineCatalogConfig, area: Long? = null): Boolean =
        p.id in c.hiddenProducts || (p.categoryId != null && p.categoryId in c.hiddenCats) || (area != null && area in c.hiddenAreas)

    /**
     * Si el producto sale en la página: [listable], no escondido (él, su categoría o su área) y, si está agotado, solo con
     * "Productos agotados" encendido.
     */
    fun shown(p: Product, c: OnlineCatalogConfig, area: Long? = null): Boolean =
        listable(p) && !hidden(p, c, area) && (c.soldOut || !soldOut(p))

    /** Si el servicio sale en "Servicios": con el interruptor encendido, [serviceListable] y no escondido. */
    fun serviceShown(p: Product, c: OnlineCatalogConfig, area: Long? = null): Boolean =
        c.services && serviceListable(p) && !hidden(p, c, area)

    /** Cómo sale el precio de un servicio: el precio, "Desde" el más bajo (lavadero) o "Consultar". */
    enum class SvcPrice { PRICE, FROM, ASK }

    fun servicePrice(p: Product): Pair<SvcPrice, Long> {
        if (p.askPrice == 1L) return SvcPrice.ASK to 0L
        val wash = WashPrices.parse(p.washPrices)?.prices?.values?.filter { it > 0 }.orEmpty()
        if (wash.isNotEmpty()) return (if (wash.distinct().size > 1) SvcPrice.FROM else SvcPrice.PRICE) to wash.min()
        return if (p.price > 0) SvcPrice.PRICE to p.price else SvcPrice.ASK to 0L
    }

    /**
     * "Nuevo": los productos creados en los últimos [NEW_DAYS] días. No sale en un catálogo recién armado (todo sería
     * nuevo: si no hay ningún producto de antes) ni cuando lo nuevo es la mitad o más (una importación de golpe).
     */
    fun newIds(created: Map<Long, Long>, now: Long): Set<Long> {
        val since = now - NEW_DAYS * 86_400_000L
        val fresh = created.filterValues { it >= since }.keys
        if (fresh.isEmpty() || fresh.size == created.size || fresh.size * 2 >= created.size) return emptySet()
        return fresh
    }

    /**
     * Un dibujito para lo que no tiene foto: el del nombre, si no el de su categoría, si no 🛍️. Primero unas palabras del
     * catálogo (repuestos, servicios) y después las de la pantalla para clientes ([CustomerTv.emojiFor]).
     */
    fun icon(name: String, category: String? = null): String =
        catalogEmoji(name) ?: CustomerTv.emojiFor(name).ifEmpty { null } ?: category?.let { catalogEmoji(it) ?: CustomerTv.emojiFor(it).ifEmpty { null } } ?: "🛍️"

    private fun catalogEmoji(name: String): String? {
        val words = norm(name).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        for ((keys, e) in EMOJIS) for (w in words) if (keys.any { k -> w == k || (k.length >= 4 && w.startsWith(k)) }) return e
        return null
    }

    /**
     * Antes que las de la pantalla para clientes (allí "pantal" es un pantalón y "pan" es pan). Por orden: gana la primera.
     * Las de menos de 4 letras tienen que ser la palabra entera ("spa", "usb").
     */
    private val EMOJIS = listOf(
        listOf("protector", "funda", "forro", "estuche", "case") to "🛡️", listOf("bateria", "pila") to "🔋", listOf("pantalla", "display", "tactil") to "📱",
        listOf("mojad") to "💧", listOf("lavad", "brillad", "encerad", "aspirad") to "🧽", listOf("masaje", "spa") to "💆", listOf("corte", "recorte", "barba") to "✂️",
        listOf("unas", "manicur", "pedicur") to "💅", listOf("cejas", "pestan", "maquilla") to "💄", listOf("liberac", "programac", "software", "flasheo") to "💻",
        listOf("repuesto", "reparac", "arreglo", "cambio", "instalac", "mantenim", "diagnost", "servicio", "taller") to "🔧",
        listOf("medicam", "pastilla", "tableta", "jarabe", "vitamina") to "💊", listOf("cosmet", "crema", "shampoo", "champu") to "🧴",
        listOf("juguete", "muneca") to "🧸", listOf("mascota", "perro", "gato") to "🐾", listOf("ropa", "vestido", "falda") to "👗",
        listOf("accesorio", "mochila", "cartera", "bulto") to "🎒", listOf("memoria", "usb", "pendrive") to "💾", listOf("tablet", "ipad") to "📱",
        listOf("laptop", "computad") to "💻", listOf("bocina", "parlante") to "🔊", listOf("lente", "gafa") to "🕶️",
    )

    /** "Precios en RD$ con ITBIS incluido" según el impuesto del negocio. */
    fun taxNote(s: AppSettings): String {
        val sym = s.currencySymbol.trim().ifBlank { "$" }
        val tax = s.taxName.trim().ifBlank { "ITBIS" }
        return when {
            s.taxRate <= 0.0 -> "Precios en $sym"
            s.pricesIncludeTax -> "Precios en $sym con $tax incluido"
            else -> "Precios en $sym más $tax"
        }
    }

    /** "Colmado y Ferretería · Repuestos no sale": lo que se ve y lo que no, para la fila "Áreas". */
    fun areasText(names: List<Pair<String, Boolean>>): String {
        val on = names.filter { it.second }.map { it.first }
        val off = names.filterNot { it.second }.map { it.first }
        fun join(l: List<String>) = if (l.size <= 1) l.joinToString("") else l.dropLast(1).joinToString(", ") + " y " + l.last()
        return when {
            off.isEmpty() -> "Todas: " + join(on)
            on.isEmpty() -> "Ninguna: no sale ningún producto con área"
            else -> join(on) + " · " + join(off) + (if (off.size == 1) " no sale" else " no salen")
        }
    }

    /** Para buscar sin acentos ni mayúsculas ("Audífonos" = "audifonos"). */
    fun norm(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()
}
