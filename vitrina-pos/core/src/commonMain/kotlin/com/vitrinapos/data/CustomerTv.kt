package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToLong

/**
 * Pantalla para los clientes: lo que ven los clientes en una TV de la tienda. Videos y fotos que se repiten en orden y,
 * al lado, tarjetas con información (en la farmacia: horario, seguros, servicios, WhatsApp; en los demás negocios que
 * venden productos, las tarjetas de su tipo: ofertas, cómo pagar, recargas, reparaciones…) y la compra que se está
 * cobrando en la caja (sin datos del cliente).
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
     * Plantillas: 1 = la columna con la marca, la hora y las ofertas a la izquierda, el video y tres tarjetas abajo (oscura),
     * 2 = barra arriba, el video grande y la columna de tarjetas a la derecha (clara), 3 = el video con la marca y las
     * ofertas a la derecha y una fila de 4 tarjetas abajo (clara), 4 = solo los videos y fotos a pantalla completa,
     * 5 = "Precios a la vista": el menú de precios por categoría, en columnas (oscuro).
     */
    val templates = listOf(1 to "Columna y video (oscura)", 2 to "Video y columna (clara)", 3 to "Video, ofertas y fila de abajo (clara)",
        4 to "Solo video", 5 to "Precios a la vista (menú de precios)")

    /** Plantilla de solo videos y fotos: sin tarjetas, sin letrero y sin la compra en vivo. */
    const val FULL = 4
    /** Plantilla de los precios en grande (sin video ni compra en vivo). */
    const val PRICES = 5

    /** Si la TV muestra la compra en vivo y el turno (con la pantalla completa o los precios, no: la caja no los manda). */
    fun showsLive(template: Int): Boolean = template != FULL && template != PRICES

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
            now != null -> true to "Abierto · cierra ${timeText(now.close)}"
            late != null -> true to "Abierto · cierra ${timeText(late.close)}"
            else -> {
                val next = today.filter { it.open > minute }.minByOrNull { it.open }
                if (next != null) return false to "Cerrado · abre a las ${timeText(next.open)}"
                // El próximo día que abre: "mañana" o "el lunes".
                for (k in 1..7) {
                    val d = (day - 1 + k) % 7 + 1
                    val h = list.filter { d.toString() in it.days }.minByOrNull { it.open } ?: continue
                    val cuando = if (k == 1) "mañana" else "el " + dayNames[d - 1]
                    return false to "Cerrado · abre $cuando ${timeText(h.open)}"
                }
                false to "Cerrado ahora"
            }
        }
    }

    private val dayNames = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

    /** Los días que no abre ("7" = domingo), juntos si tienen nombre ("Sábado y domingo") o uno por uno. */
    fun closedDays(list: List<Hours>): List<Hours> {
        if (list.isEmpty()) return emptyList()
        val off = (1..7).map { it.toString() }.filter { d -> list.none { d in it.days } }.joinToString("")
        if (off.isEmpty()) return emptyList()
        return if (dayGroups.any { it.first == off }) listOf(Hours(off, 0, 0)) else off.map { Hours(it.toString(), 0, 0) }
    }

    // ---------- Servicios ----------

    /** Un servicio con su precio (centavos; 0 = gratis). */
    data class Service(val name: String, val price: Long)

    /** Un servicio por línea: "Toma de presión=0". */
    fun parseServices(s: String): List<Service> = s.lines().mapNotNull { l ->
        val name = l.substringBeforeLast('=').trim().take(50)
        val price = l.substringAfterLast('=', "0").trim().removeSuffix("+").trim().toLongOrNull()?.coerceAtLeast(0) ?: 0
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

    // ---------- Tipos de negocio y tarjetas (todos los negocios que venden productos) ----------

    const val PHARMACY = "FARMACIA"
    const val COLMADO = "COLMADO"
    const val HARDWARE = "FERRETERIA"
    const val PHONES = "CELULARES"
    const val STORE = "TIENDA"

    /** Un tipo de negocio para la TV: decide qué tarjetas se sugieren y en qué orden. */
    data class Kind(val key: String, val title: String, val emoji: String)

    val kinds = listOf(Kind(PHARMACY, "Farmacia", "💊"), Kind(COLMADO, "Colmado", "🛒"), Kind(HARDWARE, "Ferretería", "🔧"),
        Kind(PHONES, "Celulares", "📱"), Kind(STORE, "Tienda", "👕"))

    fun kindTitle(key: String): String = kinds.firstOrNull { it.key == key }?.title ?: "Tienda"

    /**
     * El tipo de la TV según el tipo de negocio: colmado y supermercado → colmado; ferretería → ferretería; celulares y
     * taller → celulares; farmacia (o con el módulo de farmacia) → farmacia; ropa, "otro" y los demás → tienda.
     */
    fun kindFor(businessType: String, modPharma: Boolean = false): String = when (businessType) {
        "PHARMACY" -> PHARMACY
        "COLMADO", "SUPER" -> COLMADO
        "HARDWARE" -> HARDWARE
        "PHONES", "REPAIR" -> PHONES
        else -> if (modPharma) PHARMACY else STORE
    }

    /** El tipo que usa la TV: el que eligió el dueño en la pantalla o, si no eligió, el del negocio. */
    fun kindOf(s: AppSettings): String = s.tvKind.takeIf { k -> kinds.any { it.key == k } } ?: kindFor(s.businessType, s.modPharma)

    /** Lavadero y masajes no venden productos en la caja: tienen su propia pantalla de turnos (o ninguna). */
    fun sellsProducts(s: AppSettings): Boolean = s.modPharma || s.businessType !in setOf("SPA", "CARWASH")

    /**
     * Las tarjetas que se pueden poner. [css]: la clase del color en la TV (cada tipo de tarjeta tiene siempre el mismo
     * color), [color]: el mismo color para la app. [hint]: lo que se ve debajo del nombre en la app si todavía no tiene nada.
     */
    enum class Card(val title: String, val css: String, val color: Long, val hint: String) {
        OFFERS("Ofertas", "co", 0xFFC0336B, "Elige los productos: salen con foto y precio"),
        HIGHLIGHTS("Productos destacados", "cr", 0xFFC62828, "Elige los productos: salen con foto y precio"),
        STAR("Producto estrella", "cf", 0xFF0B7F95, "Sale en grande en el video si no hay video"),
        LIVE("Su compra en vivo", "cf", 0xFF0B7F95, "Lo que se cobra en la caja"),
        SCALE("Peso de la báscula", "cw", 0xFF5F6B68, "Al pesar salami, queso…"),
        HOURS("Horario", "ch", 0xFF0E7C66, "Los días y horas en que abres"),
        DELIVERY("Delivery por WhatsApp (QR)", "cd", 0xFFD9702A, "Pide por WhatsApp"),
        QUOTE("Cotiza por WhatsApp (QR)", "cd", 0xFFD9702A, "Envía tu lista y te la tenemos lista"),
        PAY("Paga como quieras", "cg", 0xFF2E7D32, "Sale de tus formas de pago"),
        RECHARGE("Recargas y pagos", "cy", 0xFFC88A04, "Escribe lo que ofreces"),
        SERVICES("Servicios con precio", "cv", 0xFF7A4FD1, "Escribe tus servicios y su precio"),
        BRANDS("Marcas que vendemos", "cs", 0xFF2563C9, "Sale de tus productos o escríbelas"),
        CREDIT("Crédito a maestros", "cg", 0xFF2E7D32, "Texto corto"),
        REPAIRS("Reparamos tu equipo", "ci", 0xFF3949AB, "Tus reparaciones con su precio"),
        REPAIR_STATUS("¿Cómo va tu equipo?", "cf", 0xFF0B7F95, "QR para ver el estado de su reparación"),
        WARRANTY("Garantía", "cg", 0xFF2E7D32, "Texto corto"),
        TICKER("Letrero de abajo", "ck", 0xFF1D2A27, "Mensajes que pasan abajo, uno por línea"),
        TURNS("Turnos", "cf", 0xFF0B7F95, "\"Ahora atendemos: Turno 12\". Se llama desde Vender"),
        ;
        companion object { fun of(key: String) = entries.firstOrNull { it.name == key } }
    }

    /** Tarjetas sugeridas por tipo de negocio, en orden ("-" = sugerida pero apagada). */
    private val suggested = mapOf(
        COLMADO to "OFFERS,PAY,RECHARGE,SERVICES,DELIVERY,LIVE,-SCALE,HOURS,TICKER",
        HARDWARE to "SERVICES,OFFERS,BRANDS,CREDIT,QUOTE,-STAR,LIVE,-SCALE,HOURS,TICKER",
        PHONES to "REPAIRS,REPAIR_STATUS,OFFERS,WARRANTY,LIVE,HOURS,-DELIVERY,TICKER",
        STORE to "OFFERS,HIGHLIGHTS,PAY,HOURS,DELIVERY,LIVE,TICKER",
    )

    /** Las tarjetas sugeridas para un tipo (la farmacia usa sus opciones de siempre: ninguna de estas). */
    fun suggestedCards(kind: String): List<Pair<Card, Boolean>> = parseCardList(suggested[kind] ?: suggested.getValue(STORE))

    private fun parseCardList(text: String): List<Pair<Card, Boolean>> = text.split(',').mapNotNull { t ->
        val k = t.trim()
        Card.of(k.removePrefix("-"))?.let { it to !k.startsWith("-") }
    }.distinctBy { it.first }

    /** Las tarjetas guardadas (o las sugeridas si no hay nada) y, al final, apagadas, las que faltan. */
    fun cards(s: AppSettings, kind: String = kindOf(s)): List<Pair<Card, Boolean>> {
        val base = parseCardList(s.tvCards).takeIf { it.isNotEmpty() } ?: suggestedCards(kind)
        return base + Card.entries.filter { c -> base.none { it.first == c } }.map { it to false }
    }

    /**
     * Sube ([by] = -1) o baja (1) la tarjeta [c] entre las que se ven en la lista ([shown], en orden): cambia de lugar con
     * la de al lado y las demás quedan donde estaban. La TV las muestra en ese orden.
     */
    fun moveCard(list: List<Pair<Card, Boolean>>, shown: List<Card>, c: Card, by: Int): List<Pair<Card, Boolean>> {
        val i = shown.indexOf(c); val j = i + by
        if (i < 0 || j !in shown.indices) return list
        val a = list.indexOfFirst { it.first == c }; val b = list.indexOfFirst { it.first == shown[j] }
        if (a < 0 || b < 0) return list
        return list.toMutableList().also { val t = it[a]; it[a] = it[b]; it[b] = t }
    }

    fun formatCards(list: List<Pair<Card, Boolean>>): String = list.joinToString(",") { (c, on) -> (if (on) "" else "-") + c.name }

    /** Las tarjetas encendidas, en orden. */
    fun cardsOn(s: AppSettings): List<Card> = if (kindOf(s) == PHARMACY) emptyList() else cards(s).filter { it.second }.map { it.first }

    /** Si la TV muestra el turno ("Ahora atendemos: Turno 12"): la farmacia con su opción de siempre; los demás, con la tarjeta Turnos. */
    fun turnsOn(s: AppSettings): Boolean = if (kindOf(s) == PHARMACY) s.tvTurns else Card.TURNS in cardsOn(s)

    /** Cómo se ve la tarjeta del turno: farmacia (cruz verde), masajes (lavanda), lavadero (azul, carro) o la de siempre. */
    fun turnStyle(s: AppSettings): String = when {
        s.businessType == "SPA" -> "SPA"
        s.businessType == "CARWASH" -> "CARWASH"
        kindOf(s) == PHARMACY -> PHARMACY
        else -> ""
    }

    /** Cuántos productos en "Precios a la vista" y en "Productos destacados". */
    const val MAX_PRICES = 16
    const val MAX_HIGHLIGHTS = 6

    /** Lo que se escribe en las tarjetas y los productos de "Precios a la vista" (se guarda en tvExtra). */
    @Serializable
    data class Extra(
        /** Título de las ofertas: "Ofertas de hoy", "Ofertas de la semana" u "Ofertas" (vacío = el del tipo). */
        val offersTitle: String = "",
        /** Formas de pago que salen en "Paga como quieras" (vacío = todas) y una nota ("Fiamos a clientes de la casa"). */
        val pay: List<String> = emptyList(),
        val payNote: String = "",
        /** Una por línea. */
        val recharges: String = "",
        val brands: String = "",
        val credit: String = "",
        val warranty: String = "",
        /** "Delivery gratis" y "desde RD$ 500". */
        val deliveryTitle: String = "",
        val deliveryNote: String = "",
        /** Cotiza por WhatsApp: el texto y otro número (vacío = el del negocio). */
        val quoteNote: String = "",
        val quotePhone: String = "",
        /** Reparaciones con precio (como los servicios; "+" al final = "desde"). */
        val repairs: String = "",
        val star: Long = 0,
        val starNote: String = "",
        val highlights: List<Long> = emptyList(),
        val prices: List<Long> = emptyList(),
        /** Nota corta por producto en "Precios a la vista" ("bien fría"); vacía = la unidad y la oferta por cantidad. */
        val priceNotes: Map<String, String> = emptyMap(),
    )

    fun parseExtra(s: String): Extra = if (s.isBlank()) Extra() else runCatching { json.decodeFromString(Extra.serializer(), s) }.getOrDefault(Extra())

    fun formatExtra(e: Extra): String = if (e == Extra()) "" else json.encodeToString(Extra.serializer(), e.copy(
        recharges = lines(e.recharges, 8).joinToString("\n"), brands = lines(e.brands, 16).joinToString("\n"),
        credit = e.credit.trim().take(160), warranty = e.warranty.trim().take(120), payNote = e.payNote.trim().take(80),
        deliveryTitle = e.deliveryTitle.trim().take(40), deliveryNote = e.deliveryNote.trim().take(60), quoteNote = e.quoteNote.trim().take(80),
        quotePhone = e.quotePhone.trim().take(20), starNote = e.starNote.trim().take(60),
        highlights = e.highlights.distinct().take(MAX_HIGHLIGHTS), prices = e.prices.distinct().take(MAX_PRICES),
        priceNotes = e.priceNotes.filter { (k, v) -> v.isNotBlank() && k.toLongOrNull() in e.prices }.mapValues { it.value.trim().take(30) },
    ))

    /** Líneas de texto sin vacías ni repetidas. */
    fun lines(s: String, max: Int): List<String> = s.lines().map { it.trim().take(60) }.filter { it.isNotEmpty() }.distinct().take(max)

    /** Título de las ofertas según lo elegido o el tipo de negocio. */
    fun offersTitle(e: Extra, kind: String): String = e.offersTitle.trim().ifBlank {
        when (kind) { COLMADO -> "Ofertas de hoy"; PHONES -> "Ofertas"; else -> "Ofertas de la semana" }
    }
    val offersTitles = listOf("Ofertas de hoy", "Ofertas de la semana", "Ofertas")

    /** "Efectivo", "Tarjeta", "Transferencia" con su dibujito. */
    val payIcons = mapOf(PaymentMethods.CASH to "💵", PaymentMethods.CARD to "💳", PaymentMethods.TRANSFER to "🏦")

    /** Ejemplos para escribir, según el tipo de negocio. */
    fun servicesHint(kind: String) = when (kind) {
        COLMADO -> "Hielo, gas, agua…"
        HARDWARE -> "Copias de llaves, mezcla de pintura, cortes"
        PHONES -> "Liberación, programación, instalación…"
        else -> "Arreglos, envoltura de regalo…"
    }

    /** Reparación con "desde": "Cambio de pantalla=250000+". */
    data class Priced(val name: String, val price: Long, val from: Boolean)

    fun parsePriced(s: String): List<Priced> = s.lines().mapNotNull { l ->
        val name = l.substringBeforeLast('=').trim().take(50)
        val raw = l.substringAfterLast('=', "0").trim()
        val price = raw.removeSuffix("+").trim().toLongOrNull()?.coerceAtLeast(0) ?: 0
        if (name.isEmpty()) null else Priced(name, price, raw.endsWith("+") && price > 0)
    }.take(8)

    fun formatPriced(list: List<Priced>): String = list.filter { it.name.isNotBlank() }
        .joinToString("\n") { "${it.name.replace("=", "-").replace("\n", " ").trim()}=${it.price}${if (it.from && it.price > 0) "+" else ""}" }

    /** "desde 2,500", "RD$ 800" o "Gratis". */
    fun pricedText(p: Priced, symbol: String): String =
        if (p.from && p.price > 0) "desde " + priceText(p.price, "", freeWord = false) else priceText(p.price, symbol)

    /** Lo que va debajo del precio en "Precios a la vista": la unidad ("la libra") y la oferta por cantidad ("30 por 250"). */
    fun unitNote(unit: String, deal: Pair<Double, Long>?): String {
        val u = when (Scale.norm(unit)) {
            "lb" -> "la libra"; "kg" -> "el kilo"; "oz" -> "la onza"
            "und", "", "u", "unidad" -> "la unidad"
            else -> unit.trim().lowercase().take(14)
        }
        val d = deal?.let { (q, p) -> "${if (q == kotlin.math.floor(q)) q.toLong().toString() else q.toString()} por ${priceText(p, "", freeWord = false)}" }
        return listOfNotNull(u.takeIf { it.isNotBlank() }, d).joinToString(" · ")
    }

    /** Un dibujito para el producto, si no tiene foto (por la primera palabra que se reconoce del nombre). */
    fun emojiFor(name: String): String {
        val words = plain(name).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        for (w in words) for ((keys, e) in EMOJIS) if (keys.any { w.startsWith(it) }) return e
        return ""
    }

    private fun plain(s: String) = s.lowercase().map { when (it) { 'á' -> 'a'; 'é' -> 'e'; 'í' -> 'i'; 'ó' -> 'o'; 'ú', 'ü' -> 'u'; 'ñ' -> 'n'; else -> it } }.joinToString("")

    private val EMOJIS = listOf(
        listOf("pantal", "jean") to "👖", listOf("camis", "polo", "blusa") to "👕", listOf("zapat", "tenis", "chancl") to "👟",
        listOf("pan", "pancito", "baguet") to "🍞", listOf("huevo") to "🥚", listOf("queso") to "🧀",
        listOf("salami", "jamon", "longaniz", "chuleta", "carne", "res", "cerdo", "chicharr") to "🍖", listOf("pollo", "muslo", "pechuga") to "🍗",
        listOf("cafe") to "☕", listOf("refresco", "soda", "coca", "pepsi", "jugo", "country", "malta") to "🥤", listOf("hielo") to "🧊",
        listOf("cerveza", "presidente", "bohemia", "corona") to "🍺", listOf("ron", "vino", "whisky", "brugal", "barcelo") to "🍷",
        listOf("arroz") to "🍚", listOf("leche") to "🥛", listOf("aceite") to "🫒", listOf("fab", "detergen", "jabon", "cloro", "suavizan") to "🧴",
        listOf("agua") to "💧", listOf("platano", "guineo", "banana") to "🍌", listOf("papa") to "🥔", listOf("cebolla") to "🧅", listOf("tomate") to "🍅",
        listOf("azucar", "dulce", "caramelo") to "🍬", listOf("habichuel", "frijol") to "🫘", listOf("espaguet", "pasta", "fideo") to "🍝",
        listOf("galleta") to "🍪", listOf("pizza") to "🍕", listOf("helado") to "🍦", listOf("gas") to "🔥",
        listOf("pintura", "brocha") to "🎨", listOf("cemento", "block", "arena") to "🧱", listOf("taladro", "martillo", "herramient", "segueta") to "🛠️",
        listOf("tornillo", "clavo", "tuerca") to "🔩", listOf("tubo", "llave", "codo") to "🔧", listOf("cable", "cargador", "enchufe") to "🔌",
        listOf("bombillo", "foco", "lampara") to "💡", listOf("audifono", "bocina") to "🎧", listOf("celular", "telefono", "iphone", "samsung", "forro", "protector") to "📱",
        listOf("reloj") to "⌚", listOf("perfume", "colonia") to "🌸", listOf("cuaderno", "libreta", "lapiz") to "📒",
    )

    /**
     * Lo que ve el cliente en "¿Cómo va tu equipo?": el negocio, el código, el estado y cuándo cambió. Nada más: ni su
     * nombre, ni su teléfono, ni el equipo. [step]: 1 = en proceso, 2 = listo (o no se pudo), 3 = entregado.
     */
    @Serializable
    data class RepairOut(
        val business: String, val code: String, val status: String, val step: Int, val kind: String, val updated: String,
        /** Nombre del paso "En proceso" con el estado de ahora ("En reparación"…); vacío = "En proceso". */
        val stepLabel: String = "",
        /** Los cambios de estado, del más nuevo al más viejo (solo el nombre y la hora). */
        val history: List<RepairHistoryItem> = emptyList(),
    )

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

    /**
     * Lo que manda la caja: la compra y, si se usa, el turno que se está atendiendo. [area]: con áreas del negocio, el área
     * de la caja (o la de los productos de la compra): la TV de esa área muestra solo esa compra. null = sin área.
     */
    @Serializable
    data class LiveReq(val cart: LiveCart? = null, val turn: Int? = null, val area: Long? = null)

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
