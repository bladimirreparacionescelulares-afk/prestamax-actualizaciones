package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToLong

/**
 * Pantalla para los clientes (farmacia): lo que ven los clientes en una TV de la tienda. Videos y fotos que se repiten
 * en orden y, al lado, el horario, los seguros que se aceptan, los servicios, el WhatsApp para pedir y la compra que
 * se está cobrando en la caja (sin datos del cliente).
 *
 * Lo que se elige se guarda en la configuración del negocio (claves "tv…"); los videos y fotos se suben a la nube.
 */
object CustomerTv {
    /** Tamaño máximo de cada video y de cada foto, y de todo lo que se sube junto. */
    const val MAX_VIDEO_MB = 60
    const val MAX_PHOTO_MB = 10
    const val MAX_TOTAL_MB = 400
    /** Cuántos videos y fotos como máximo en la lista. */
    const val MAX_ITEMS = 20
    /** Cuántos productos en "Ofertas de la semana". */
    const val MAX_OFFERS = 6

    const val VIDEO = "VIDEO"
    const val PHOTO = "PHOTO"

    /**
     * Plantillas: 1 = columna a la derecha (claro), 2 = video con información a la izquierda y abajo (oscuro),
     * 3 = video con ofertas a la derecha e información abajo (claro), 4 = solo los videos y fotos a pantalla completa.
     */
    val templates = listOf(1 to "Columna a la derecha", 2 to "Video con tarjetas (oscuro)", 3 to "Video con ofertas (claro)", 4 to "Pantalla completa: solo videos y fotos")

    /** Plantilla de solo videos y fotos: sin tarjetas, sin letrero y sin la compra en vivo. */
    const val FULL = 4

    /** Si la TV muestra la compra en vivo y el turno (con la pantalla completa, no: la caja no los manda). */
    fun showsLive(template: Int): Boolean = template != FULL

    /** Segundos que se puede quedar una foto en la pantalla. */
    val photoSeconds = listOf(5, 8, 10, 15, 20, 30, 45, 60)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    // ---------- Videos y fotos ----------

    /** Un video o una foto de la lista. [file] = el nombre con que quedó en la nube. */
    @Serializable
    data class Media(val file: String, val title: String, val kind: String = VIDEO, val seconds: Int = 10, val size: Long = 0)

    fun parseMedia(s: String): List<Media> =
        if (s.isBlank()) emptyList() else runCatching { json.decodeFromString(ListSerializer(Media.serializer()), s) }.getOrDefault(emptyList())
            .filter { FILE.matches(it.file) }.take(MAX_ITEMS)

    fun formatMedia(list: List<Media>): String = if (list.isEmpty()) "" else json.encodeToString(ListSerializer(Media.serializer()), list.take(MAX_ITEMS))

    /** Nombres de archivo que da la nube (sin carpetas ni nada raro). */
    val FILE = Regex("[a-z0-9]{8,40}\\.(mp4|jpg|png|webp)")

    /** Qué es un archivo por sus primeros bytes (no por el nombre): "mp4", "jpg", "png", "webp" o null si no sirve. */
    fun sniff(head: ByteArray): String? {
        fun at(i: Int) = head.getOrNull(i)?.toInt()?.and(0xFF) ?: -1
        fun ascii(from: Int, text: String) = text.indices.all { at(from + it) == text[it].code }
        return when {
            at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> "jpg"
            at(0) == 0x89 && ascii(1, "PNG") -> "png"
            ascii(0, "RIFF") && ascii(8, "WEBP") -> "webp"
            ascii(4, "ftyp") -> "mp4"
            else -> null
        }
    }

    fun kindOf(ext: String) = if (ext == "mp4") VIDEO else PHOTO

    /** Nombre para mostrar a partir del archivo elegido: "Vitamina C oferta.mp4" → "Vitamina C oferta". */
    fun titleFrom(fileName: String, kind: String, n: Int): String =
        fileName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').replace('_', ' ').trim().take(60)
            .ifBlank { (if (kind == VIDEO) "Video " else "Foto ") + n }

    fun sizeText(bytes: Long): String = when {
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0).replace(".0 MB", " MB")
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes bytes"
    }

    // ---------- Horario ----------

    /** Grupos de días que se pueden elegir (1 = lunes … 7 = domingo). */
    val dayGroups = listOf(
        "1234567" to "Todos los días", "123456" to "Lunes a sábado", "12345" to "Lunes a viernes", "67" to "Sábado y domingo",
        "1" to "Lunes", "2" to "Martes", "3" to "Miércoles", "4" to "Jueves", "5" to "Viernes", "6" to "Sábado", "7" to "Domingo",
    )
    private val shortDays = mapOf("1234567" to "Todos los días", "123456" to "Lun – Sáb", "12345" to "Lun – Vie", "67" to "Sáb y dom",
        "1" to "Lunes", "2" to "Martes", "3" to "Miérc.", "4" to "Jueves", "5" to "Viernes", "6" to "Sábado", "7" to "Domingo")

    /** Una línea del horario: unos días, de [open] a [close] (minutos del día; 0 a 1440 = 24 horas). */
    data class Hours(val days: String, val open: Int, val close: Int) {
        val label: String get() = dayGroups.firstOrNull { it.first == days }?.second ?: days
        val short: String get() = shortDays[days] ?: label
        val allDay: Boolean get() = open == 0 && close >= 1440
    }

    /** "123456=08:00-22:00;7=09:00-18:00". */
    fun parseHours(s: String): List<Hours> = s.split(';').mapNotNull { e ->
        val days = e.substringBefore('=').filter { it in '1'..'7' }.toSet().sorted().joinToString("")
        val range = e.substringAfter('=', "").split('-')
        val open = range.getOrNull(0)?.let(Clock::parse) ?: return@mapNotNull null
        val close = range.getOrNull(1)?.let(Clock::parse) ?: return@mapNotNull null
        if (days.isEmpty()) null else Hours(days, open, close)
    }.take(7)

    fun formatHours(list: List<Hours>): String = list.filter { it.days.isNotEmpty() }.joinToString(";") { "${it.days}=${Clock.format(it.open)}-${Clock.format(it.close)}" }

    /** 8:00 a. m., 10:30 p. m., 12:00 m. (mediodía). */
    fun timeText(min: Int, short: Boolean = false): String {
        val m = min.coerceIn(0, 1440) % 1440
        val h = m / 60; val mm = m % 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        val num = if (short && mm == 0) "$h12" else "$h12:${mm.toString().padStart(2, '0')}"
        return "$num ${if (h < 12) "a. m." else "p. m."}"
    }

    fun rangeText(h: Hours, short: Boolean = false): String = if (h.allDay) "24 horas" else "${timeText(h.open, short)} – ${timeText(h.close, short)}"

    /** Si está abierto ahora y hasta cuándo: [day] 1 = lunes … 7 = domingo; [minute] del día. Null si no hay horario. */
    fun openNow(list: List<Hours>, day: Int, minute: Int): Pair<Boolean, String>? {
        if (list.isEmpty()) return null
        val today = list.filter { day.toString() in it.days }
        val now = today.firstOrNull { it.allDay || (if (it.close > it.open) minute in it.open until it.close else minute >= it.open || minute < it.close) }
        // Abierto desde anoche (cierra pasada la medianoche).
        val prev = if (day == 1) 7 else day - 1
        val late = list.firstOrNull { prev.toString() in it.days && it.close < it.open && minute < it.close }
        return when {
            now?.allDay == true -> true to "Abierto las 24 horas"
            now != null -> true to "Abierto · hasta ${timeText(now.close)}"
            late != null -> true to "Abierto · hasta ${timeText(late.close)}"
            else -> {
                val next = today.filter { it.open > minute }.minByOrNull { it.open }
                false to (next?.let { "Cerrado · abre a las ${timeText(it.open)}" } ?: "Cerrado ahora")
            }
        }
    }

    // ---------- Servicios ----------

    /** Un servicio con su precio (centavos; 0 = gratis). */
    data class Service(val name: String, val price: Long)

    /** Un servicio por línea: "Toma de presión=0". */
    fun parseServices(s: String): List<Service> = s.lines().mapNotNull { l ->
        val name = l.substringBeforeLast('=').trim().take(50)
        val price = l.substringAfterLast('=', "0").trim().toLongOrNull()?.coerceAtLeast(0) ?: 0
        if (name.isEmpty()) null else Service(name, price)
    }.take(8)

    fun formatServices(list: List<Service>): String = list.filter { it.name.isNotBlank() }.joinToString("\n") { "${it.name.replace("=", "-").replace("\n", " ").trim()}=${it.price}" }

    /** "RD$ 150", "RD$ 1,221.50" o "Gratis". */
    fun priceText(cents: Long, symbol: String, freeWord: Boolean = true): String {
        if (cents == 0L && freeWord) return "Gratis"
        val text = Money.format(cents, "").let { if (it.endsWith(".00")) it.dropLast(3) else it }
        return "${symbol.trim()} $text".trim()
    }

    /**
     * Precio de un producto en "Ofertas de la semana": si tiene una oferta por cantidad que le conviene al cliente
     * ("2 por RD$ 750"), sale esa con el precio normal de esas unidades tachado; si no, su precio y nada tachado.
     * [unit] y los precios de [deals] (cantidad a precio) ya llevan el ITBIS.
     */
    fun offerPrice(unit: Long, deals: List<Pair<Double, Long>>, symbol: String): Pair<String, String> {
        val deal = deals.filter { (q, p) -> q >= 2 && p > 0 && p < (unit * q).roundToLong() }.minByOrNull { it.first }
            ?: return priceText(unit, symbol, freeWord = false) to ""
        val q = deal.first.let { if (it == kotlin.math.floor(it)) it.toLong().toString() else it.toString() }
        return "$q por ${priceText(deal.second, symbol, freeWord = false)}" to priceText((unit * deal.first).roundToLong(), symbol, freeWord = false)
    }

    /** Mensajes del letrero de abajo: uno por línea. */
    fun tickerLines(s: String): List<String> = s.lines().map { it.trim().take(140) }.filter { it.isNotEmpty() }.take(12)

    // ---------- La compra en vivo (de la caja a la TV) ----------

    const val OPEN = "OPEN"
    const val PAID = "PAID"
    const val EMPTY = "EMPTY"

    /** Una línea de la compra: solo el producto, la cantidad y el importe. */
    @Serializable
    data class LiveLine(val name: String, val qty: Double, val amount: Long)

    /**
     * La compra que se está cobrando. Nunca lleva el cliente, su cédula ni su número de afiliado: solo el nombre de la ARS.
     * [weight]: lo que marca la báscula de la caja ("1.250 lb"), si se eligió mostrarlo en la TV (vacío = no se muestra).
     */
    @Serializable
    data class LiveCart(
        val state: String = OPEN, val lines: List<LiveLine> = emptyList(), val insurer: String = "", val covered: Long = 0,
        val discount: Long = 0, val total: Long = 0, val weight: String = "",
    )

    private val WEIGHT = Regex("""^\d{1,5}\.\d{3} (lb|kg|oz|g)$""")

    /** Lo que manda la caja: la compra y, si se usa, el turno que se está atendiendo. */
    @Serializable
    data class LiveReq(val cart: LiveCart? = null, val turn: Int? = null)

    /** [active]: hay una TV mirando ahora (si no, la caja deja de mandar un rato). */
    @Serializable
    data class LiveReply(val active: Boolean = false)

    /** Código para abrirla en la TV, la dirección donde se escribe y el enlace directo (segundo monitor). */
    @Serializable
    data class Link(val code: String = "", val address: String = "", val url: String = "")

    @Serializable
    data class Uploaded(val file: String, val size: Long, val kind: String)

    /** La compra del carrito para la TV: lo que paga el cliente ya con lo que cubre el seguro. */
    fun cartFrom(lines: List<CartLine>, discount: Long, insurance: SaleInsurance?, total: Long, weight: String = ""): LiveCart {
        val covered = insurance?.covered?.coerceIn(0, total) ?: 0
        val w = weight.takeIf { WEIGHT.matches(it) }.orEmpty()
        return LiveCart(
            if (lines.isEmpty() && w.isEmpty()) EMPTY else OPEN,
            lines.take(40).map { LiveLine(it.name.take(60), it.qty, it.amount) },
            insurance?.insurerName.orEmpty().take(40), covered, discount.coerceAtLeast(0), (total - covered).coerceAtLeast(0), w,
        )
    }

    /** Limpia lo que llega de la caja (por si un equipo viejo o raro manda de más). */
    fun clean(c: LiveCart): LiveCart = LiveCart(
        c.state.takeIf { it in setOf(OPEN, PAID, EMPTY) } ?: EMPTY,
        c.lines.take(40).map { LiveLine(it.name.replace(Regex("[\\r\\n\\t]"), " ").trim().take(60), (it.qty * 1000).roundToLong() / 1000.0, it.amount) },
        c.insurer.trim().take(40), c.covered.coerceAtLeast(0), c.discount.coerceAtLeast(0), c.total.coerceAtLeast(0),
        c.weight.trim().takeIf { WEIGHT.matches(it) }.orEmpty(),
    )
}
