package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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

    /**
     * Lo que puede salir en el catálogo: activo, con precio y que se vende como producto (no los servicios, las membresías,
     * los paquetes de sesiones, los de lavadero, los de "precio al vender" ni los de receta o controlados). Los celulares con
     * IMEI sí salen (en Vitrina Pedidos no, porque no se piden a domicilio).
     */
    fun listable(p: Product): Boolean =
        p.active == 1L && p.isService == 0L && p.membership == 0L && p.sessions == 0L && p.washPrices.isBlank() && p.askPrice == 0L &&
            p.rxRequired == 0L && p.controlled.isBlank() && p.price > 0

    fun soldOut(p: Product): Boolean = p.trackStock == 1L && p.stock <= 0.0

    /**
     * Si el producto sale en la página: [listable], no escondido a mano en "Vender en la app" ([marked] = false), de una
     * categoría que se ve y, si está agotado, solo con "Productos agotados" encendido.
     */
    fun shown(p: Product, c: OnlineCatalogConfig, marked: Boolean?): Boolean {
        if (!listable(p) || marked == false) return false
        if (p.categoryId != null && p.categoryId in c.hiddenCats) return false
        return c.soldOut || !soldOut(p)
    }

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

    /** Para buscar sin acentos ni mayúsculas ("Audífonos" = "audifonos"). */
    fun norm(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()
}
