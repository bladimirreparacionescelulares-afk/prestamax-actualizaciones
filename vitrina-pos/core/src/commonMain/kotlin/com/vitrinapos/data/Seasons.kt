package com.vitrinapos.data

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable

/**
 * Temporadas: diseños especiales que el dueño de Vitrina POS programa en su panel para fechas especiales (Navidad, Día
 * de las Madres…). Cada una tiene su fecha de inicio y de fin, y se quita sola al terminar el día de fin (hora de RD).
 * Aquí están las plantillas (colores y adornos), el calendario de fechas de RD y la regla de "está activa": lo usan el
 * servidor, la app (la caja de Vender) y Vitrina Pedidos (`tienda/app.js` repite la regla de "está puesta" en el navegador).
 */
object Seasons {
    /** Hora de República Dominicana (sin horario de verano: UTC−4). */
    val RD: TimeZone = runCatching { TimeZone.of("America/Santo_Domingo") }.getOrElse { UtcOffset(hours = -4).asTimeZone() }

    /** La plantilla propia ("Crear la mía"): dos colores, un adorno (emoji o imagen), el mensaje y las fechas. */
    const val CUSTOM = "mia"

    /** Lo más largo del mensaje corto. */
    const val MESSAGE_MAX = 60

    /** Lo más pesada que puede ser la imagen del adorno propio (PNG). */
    const val IMAGE_MAX = 300 * 1024

    /** Las partículas que salen suaves en el fondo del total. */
    object Particles { const val SNOW = "snow"; const val SPARKS = "sparks"; const val HEARTS = "hearts"; const val NONE = "" }

    /** El adorno de la esquina del carrito. */
    object Corners { const val BRANCH = "branch"; const val EMOJI = "emoji"; const val FLAG = "flag"; const val BADGE = "badge"; const val IMAGE = "image" }

    /**
     * Una plantilla. [bg1]→[bg2]: el degradado del total (talón); [btn1]→[btn2]: el del botón Cobrar; [border]: el borde
     * fino de las vistas pequeñas. Los colores van como "#RRGGBB".
     */
    data class Template(
        val key: String, val name: String, val icon: String,
        val bg1: String, val bg2: String, val border: String, val btn1: String, val btn2: String,
        val particle: String, val particleColor: String, val corner: String, val emoji: String, val message: String,
        /** El lacito dorado sobre el botón Cobrar (Navidad). */
        val bow: Boolean = false,
        /** Colores propios del carrito de la caja (si no, salen del botón y del degradado). */
        val frame: String? = null, val talon1: String? = null, val talon2: String? = null, val button1: String? = null, val button2: String? = null,
    )

    val TEMPLATES: List<Template> = listOf(
        Template("navidad", "Navidad", "🎄", "#0B4F3F", "#0E7C6B", "#E9C46A", "#8E1B1B", "#B3261E", Particles.SNOW, "#FFFFFF", Corners.BRANCH, "🎄", "¡Felices fiestas!",
            bow = true, frame = "#C62828", talon1 = "#B3261E", talon2 = "#8E1B1B", button1 = "#C62828", button2 = "#C62828"),
        Template("nuevo", "Año Nuevo", "✨", "#0F1729", "#26324F", "#E9C46A", "#B8892B", "#E2B54E", Particles.SPARKS, "#F3D27A", Corners.EMOJI, "✨", "¡Feliz Año Nuevo!"),
        Template("valentin", "San Valentín", "💝", "#B83B5E", "#E26D8C", "#FFD1DC", "#9E2A4E", "#C8456C", Particles.HEARTS, "#FFFFFF", Corners.EMOJI, "💝", "Feliz Día del Amor y la Amistad"),
        Template("independencia", "Independencia", "🇩🇴", "#002D62", "#0A4A8F", "#FFFFFF", "#A50E22", "#CE1126", Particles.SPARKS, "#FFFFFF", Corners.FLAG, "🇩🇴", "¡Feliz Día de la Independencia!"),
        Template("santa", "Semana Santa", "🌿", "#4B3B6B", "#6E5A93", "#E5D3A1", "#5B4683", "#7B66A6", Particles.SPARKS, "#F1E3B8", Corners.EMOJI, "🌿", "Bendecida Semana Santa"),
        Template("madres", "Día de las Madres", "🌷", "#C2547A", "#EB8AA4", "#FFE0EA", "#B0436B", "#D4668D", Particles.HEARTS, "#FFFFFF", Corners.EMOJI, "🌷", "¡Feliz Día de las Madres!"),
        Template("padres", "Día de los Padres", "👔", "#1F3A5F", "#2F5A8A", "#C9D6E8", "#1B3150", "#2E4F7A", Particles.SPARKS, "#FFFFFF", Corners.EMOJI, "👔", "¡Feliz Día de los Padres!"),
        Template("black", "Black Friday", "🏷️", "#0B0B0B", "#262626", "#E2B54E", "#B8892B", "#E2B54E", Particles.NONE, "#FFFFFF", Corners.BADGE, "🏷️", "Black Friday · ofertas especiales"),
    )

    fun template(key: String?): Template? = TEMPLATES.firstOrNull { it.key == key }

    fun validKey(key: String?): Boolean = key == CUSTOM || template(key) != null

    // ---------- Calendario de RD ----------

    /** Domingo de Resurrección (algoritmo gregoriano anónimo). 2027 → 28 de marzo. */
    fun easter(year: Int): LocalDate {
        val a = year % 19; val b = year / 100; val c = year % 100
        val d = b / 4; val e = b % 4; val f = (b + 8) / 25; val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate(year, month, day)
    }

    /** El último [dow] del mes. */
    fun lastWeekday(year: Int, month: Int, dow: DayOfWeek): LocalDate {
        var d = LocalDate(year, month, 1).plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
        while (d.dayOfWeek != dow) d = d.minus(1, DateTimeUnit.DAY)
        return d
    }

    /** Black Friday: el día después del cuarto jueves de noviembre (Acción de Gracias en EE. UU.). */
    fun blackFriday(year: Int): LocalDate {
        var d = LocalDate(year, 11, 1)
        while (d.dayOfWeek != DayOfWeek.THURSDAY) d = d.plus(1, DateTimeUnit.DAY)
        return d.plus(22, DateTimeUnit.DAY)
    }

    /** Las fechas sugeridas de una plantilla que empieza en el año [year] (Navidad y Año Nuevo terminan en el siguiente). */
    fun suggested(key: String, year: Int): Pair<LocalDate, LocalDate>? = when (key) {
        "navidad" -> LocalDate(year, 12, 1) to LocalDate(year + 1, 1, 6)
        "nuevo" -> LocalDate(year, 12, 26) to LocalDate(year + 1, 1, 2)
        "valentin" -> LocalDate(year, 2, 7) to LocalDate(year, 2, 14)
        "independencia" -> LocalDate(year, 2, 20) to LocalDate(year, 2, 27)
        // Domingo de Ramos → Domingo de Resurrección.
        "santa" -> easter(year).let { it.minus(7, DateTimeUnit.DAY) to it }
        // RD: el último domingo de mayo (la semana antes, hasta ese domingo).
        "madres" -> lastWeekday(year, 5, DayOfWeek.SUNDAY).let { it.minus(6, DateTimeUnit.DAY) to it }
        // RD: el último domingo de julio.
        "padres" -> lastWeekday(year, 7, DayOfWeek.SUNDAY).let { it.minus(6, DateTimeUnit.DAY) to it }
        // Del viernes al lunes (Cyber Monday).
        "black" -> blackFriday(year).let { it to it.plus(3, DateTimeUnit.DAY) }
        else -> null
    }

    /** Las próximas fechas de cada plantilla que todavía no terminan (la de este año o la del siguiente). */
    fun nextOccurrence(key: String, today: LocalDate): Pair<LocalDate, LocalDate>? =
        (today.year - 1..today.year + 1).mapNotNull { suggested(key, it) }.firstOrNull { it.second >= today }

    /** Las sugerencias del calendario, de la más cercana a la más lejana. */
    fun upcoming(today: LocalDate): List<Pair<Template, Pair<LocalDate, LocalDate>>> =
        TEMPLATES.mapNotNull { t -> nextOccurrence(t.key, today)?.let { t to it } }.sortedBy { it.second.first }

    // ---------- Cuándo está puesta ----------

    /** Desde la medianoche de RD del día de inicio. */
    fun startMillis(day: LocalDate): Long = day.atStartOfDayIn(RD).toEpochMilliseconds()

    /** Hasta las 11:59:59 p. m. de RD del día de fin: devuelve la medianoche siguiente (sin incluirla). */
    fun endMillis(day: LocalDate): Long = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(RD).toEpochMilliseconds()

    /** El día de hoy en RD. */
    fun today(now: Long = Time.now()): LocalDate = Instant.fromEpochMilliseconds(now).toLocalDateTime(RD).date

    fun isActive(s: SeasonInfo, now: Long = Time.now()): Boolean = now >= s.start && now < s.end

    /** La temporada puesta ahora en la caja (la primera si por error hubiera dos). */
    fun activeForPos(list: List<SeasonInfo>, now: Long = Time.now()): SeasonInfo? = list.firstOrNull { it.pos && isActive(it, now) }

    /** La temporada puesta ahora en Vitrina Pedidos. */
    fun activeForPedidos(list: List<SeasonInfo>, now: Long = Time.now()): SeasonInfo? = list.firstOrNull { it.pedidos && isActive(it, now) }

    /** Días que faltan para que se quite sola (0 = se quita esta noche). */
    fun daysLeft(s: SeasonInfo, now: Long = Time.now()): Int {
        val end = LocalDate.parse(s.endsOn)
        return (end.toEpochDays() - today(now).toEpochDays()).coerceAtLeast(0)
    }

    // ---------- Colores ----------

    private val HEX = Regex("#[0-9A-Fa-f]{6}")
    fun validColor(c: String?): Boolean = c != null && HEX.matches(c)

    /** "#C62828" → 0xFFC62828. */
    fun argb(hex: String): Long = 0xFF000000L or (hex.removePrefix("#").toLongOrNull(16) ?: 0L)

    private fun rgb(hex: String): Triple<Int, Int, Int> { val v = argb(hex); return Triple(((v shr 16) and 0xFF).toInt(), ((v shr 8) and 0xFF).toInt(), (v and 0xFF).toInt()) }
    private fun hex(r: Int, g: Int, b: Int) = "#" + listOf(r, g, b).joinToString("") { it.coerceIn(0, 255).toString(16).padStart(2, '0').uppercase() }

    /** Mezcla [a] con [b] ([t] = 0 → a, 1 → b). */
    fun mix(a: String, b: String, t: Double): String {
        val (r1, g1, b1) = rgb(a); val (r2, g2, b2) = rgb(b)
        return hex((r1 + (r2 - r1) * t).toInt(), (g1 + (g2 - g1) * t).toInt(), (b1 + (b2 - b1) * t).toInt())
    }

    /** Luminancia relativa (0 = negro, 1 = blanco). */
    fun luminance(hex: String): Double {
        fun ch(c: Int): Double { val s = c / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        val (r, g, b) = rgb(hex)
        return 0.2126 * ch(r) + 0.7152 * ch(g) + 0.0722 * ch(b)
    }

    /** Contraste de [hex] con el blanco (21 = negro). */
    fun contrastWithWhite(hex: String): Double = 1.05 / (luminance(hex) + 0.05)

    /** Oscurece el color hasta que la letra blanca se lea encima (contraste 3 o más): "Vitrina cuida que el texto se lea". */
    fun readableUnderWhite(hex: String): String {
        var c = hex
        var i = 0
        while (contrastWithWhite(c) < 3.0 && i < 20) { c = mix(c, "#000000", 0.08); i++ }
        return c
    }

    /** La letra que va sobre un botón de ese color: blanca, u oscura sobre los dorados y los claros. */
    fun inkOn(hex: String): String = if (luminance(hex) > 0.36) "#1F1A10" else "#FFFFFF"

    /**
     * La temporada lista para mostrar: los colores de la plantilla (o los propios, cuidando que se lea) y los del carrito.
     * En el carrito: el marco y el botón son del color del botón de la plantilla, y el talón del total es su degradado.
     */
    fun resolve(
        id: Long, key: String, startsOn: LocalDate, endsOn: LocalDate, message: String = "", pos: Boolean = true, pedidos: Boolean = true,
        color1: String = "", color2: String = "", emoji: String = "", image: String = "", imageKey: String = "", name: String = "",
    ): SeasonInfo {
        val t = template(key)
        val msg = message.trim().take(MESSAGE_MAX)
        val start = startMillis(startsOn); val end = endMillis(endsOn)
        if (t == null) {
            // La mía: dos colores (el segundo se aclara hacia el final del degradado) y su adorno.
            val c1 = readableUnderWhite(if (validColor(color1)) color1.uppercase() else "#0E7C6B")
            val c2 = readableUnderWhite(if (validColor(color2)) color2.uppercase() else mix(c1, "#FFFFFF", 0.25))
            val btn1 = mix(c1, "#000000", 0.18)
            val hasImage = image.isNotBlank()
            return SeasonInfo(
                id = id, template = CUSTOM, name = name.trim().ifBlank { "Temporada especial" }, icon = emoji.trim().ifBlank { "⭐" },
                bg1 = c1, bg2 = c2, border = mix(c2, "#FFFFFF", 0.55), btn1 = btn1, btn2 = c1,
                frame = c1, talon1 = c1, talon2 = c2, button1 = btn1, button2 = c1, buttonInk = inkOn(c1),
                particle = Particles.SPARKS, particleColor = "#FFFFFF",
                corner = if (hasImage) Corners.IMAGE else Corners.EMOJI, emoji = emoji.trim().take(16), image = image, imageKey = imageKey,
                message = msg, startsOn = startsOn.toString(), endsOn = endsOn.toString(), start = start, end = end, pos = pos, pedidos = pedidos,
            )
        }
        val button2 = t.button2 ?: t.btn2
        return SeasonInfo(
            id = id, template = t.key, name = t.name, icon = t.icon,
            bg1 = t.bg1, bg2 = t.bg2, border = t.border, btn1 = t.btn1, btn2 = t.btn2,
            frame = t.frame ?: t.btn2, talon1 = t.talon1 ?: t.bg1, talon2 = t.talon2 ?: t.bg2,
            button1 = t.button1 ?: t.btn1, button2 = button2, buttonInk = inkOn(button2),
            particle = t.particle, particleColor = t.particleColor, corner = t.corner, emoji = t.emoji, bow = t.bow,
            message = msg.ifBlank { t.message }, startsOn = startsOn.toString(), endsOn = endsOn.toString(), start = start, end = end, pos = pos, pedidos = pedidos,
        )
    }
}

/**
 * Una temporada como la da la nube (GET /v1/temporadas) y como la guarda la app. Todos los campos tienen valor por
 * defecto: una app que no conoce uno nuevo lo ignora. Los colores van como "#RRGGBB"; [start] y [end] en milisegundos
 * ([end] = la medianoche de RD después del último día, sin incluirla).
 */
@Serializable
data class SeasonInfo(
    val id: Long = 0,
    /** La plantilla ("navidad", "madres"…, o "mia"). */
    val template: String = "",
    val name: String = "",
    val icon: String = "",
    // Colores de la plantilla (las vistas pequeñas y Vitrina Pedidos).
    val bg1: String = "#0E7C6B", val bg2: String = "#0E7C6B", val border: String = "#FFFFFF", val btn1: String = "#0E7C6B", val btn2: String = "#0E7C6B",
    // El carrito de la caja: el marco, el talón del total (degradado), el botón Cobrar y su letra.
    val frame: String = "#0E7C6B", val talon1: String = "#0E7C6B", val talon2: String = "#0E7C6B",
    val button1: String = "#0E7C6B", val button2: String = "#0E7C6B", val buttonInk: String = "#FFFFFF",
    /** Lo que sale suave en el talón: "snow", "sparks", "hearts" o "". */
    val particle: String = "",
    val particleColor: String = "#FFFFFF",
    /** El adorno de la esquina: "branch" (Navidad), "emoji", "flag", "badge" o "image". */
    val corner: String = "",
    val emoji: String = "",
    /** El lacito sobre el botón Cobrar. */
    val bow: Boolean = false,
    /** La imagen del adorno propio (ruta en la nube, "" = sin imagen) y su huella (cambia si se cambia la imagen). */
    val image: String = "",
    val imageKey: String = "",
    val message: String = "",
    /** "2026-12-01" y "2027-01-06" (días de RD, el último incluido). */
    val startsOn: String = "",
    val endsOn: String = "",
    val start: Long = 0,
    val end: Long = 0,
    /** Dónde se ve: la caja de Vitrina POS (el carrito) y Vitrina Pedidos. */
    val pos: Boolean = true,
    val pedidos: Boolean = true,
)

/** Lo que responde GET /v1/temporadas: las puestas ahora y las de los próximos días. */
@Serializable
data class SeasonsResponse(val now: Long = 0, val seasons: List<SeasonInfo> = emptyList())

/**
 * Las temporadas guardadas en el equipo (no se comparten por la red: cada equipo le pregunta a la nube). Con internet
 * se pregunta al abrir y cada hora; sin internet vale lo guardado, así la temporada se pone y se quita sola a
 * su hora aunque no haya conexión. Un equipo que nunca preguntó no tiene ninguna.
 */
object LocalSeasons {
    const val META = "temporadas.local"
    const val META_AT = "temporadas.localAt"
    /** Cada cuánto se vuelve a preguntar con la app abierta (al abrirla se pregunta siempre). */
    const val EVERY_MS = 3_600_000L

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun cached(repo: Repository): List<SeasonInfo> =
        repo.metaGet(META)?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(SeasonsResponse.serializer(), it).seasons }.getOrNull() }.orEmpty()

    fun save(repo: Repository, list: List<SeasonInfo>, now: Long = Time.now()) {
        repo.metaPut(META, json.encodeToString(SeasonsResponse.serializer(), SeasonsResponse(now, list)))
        repo.metaPut(META_AT, now.toString())
    }

    fun due(repo: Repository, now: Long = Time.now()): Boolean {
        val last = repo.metaGet(META_AT)?.toLongOrNull() ?: return true
        return now - last >= EVERY_MS || now < last
    }

    /** Pregunta con [fetch] y guarda; sin internet queda lo guardado. Las que ya terminaron no se guardan. */
    fun refresh(repo: Repository, now: Long = Time.now(), fetch: () -> SeasonsResponse): List<SeasonInfo> {
        val got = runCatching(fetch).getOrNull() ?: return cached(repo)
        val keep = got.seasons.filter { it.end > now }
        save(repo, keep, now)
        return keep
    }

    /** El archivo de la imagen del adorno propio en el equipo (se baja una vez por huella). */
    fun imageFile(dir: java.io.File, s: SeasonInfo): java.io.File? =
        if (s.image.isBlank()) null else java.io.File(dir, "t${s.id}-${s.imageKey.filter { it.isLetterOrDigit() }.take(16)}.png")
}
