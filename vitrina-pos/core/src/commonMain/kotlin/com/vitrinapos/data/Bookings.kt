package com.vitrinapos.data

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Reservas en línea: lavadero y masajes. */
object BookingKind {
    const val WASH = "WASH"
    const val SPA = "SPA"
    val all = setOf(WASH, SPA)

    /** "Lavadero" / "Masajes" (el nombre del módulo). */
    fun label(kind: String) = if (kind == WASH) "Lavadero" else "Masajes"
}

/**
 * Ajustes de UNA página de reservas (la del lavadero o la de masajes): cada módulo tiene su enlace, su nombre en la página,
 * su color, su horario y sus reglas, y no ve nada del otro. Se guarda en JSON en [AppSettings.bookingWash] y
 * [AppSettings.bookingSpa]; vacío = se saca de los ajustes de antes (ver [Bookings.conf]).
 * [name] vacío = el nombre del negocio. [hidden]: servicios que no salen en la página. El proveedor del depósito
 * (Cobros en línea) es del negocio; aquí, si esta página lo pide y cuánto.
 * [perPhone]: "Protección", cuántas reservas por teléfono al día en esta página (0 = las del negocio, [AppSettings.bookingPerPhone]).
 * [mapsUrl]: el enlace de Google Maps para "Cómo llegar" de esta página (null = el del negocio, [AppSettings.bookingMapsUrl];
 * vacío = esta página no lo muestra). Ver [Bookings.perPhone] y [Bookings.mapsUrl].
 * [noShowOn], [noShowMin], [noShowDo]: "Clientes que faltan" (94, solo masajes): desde cuántas faltas se aplica la regla y qué
 * pasa en la página (ver [SpaNoShows]). Apagada de entrada: nada cambia hasta encenderla.
 */
@Serializable
data class BookingConf(
    val on: Boolean = false,
    val slug: String = "",
    val name: String = "",
    val color: String = "",
    val days: String = "1,2,3,4,5,6",
    val open: String = "08:00",
    val close: String = "18:00",
    val confirm: Boolean = false,
    val maxDays: Int = 14,
    val step: Int = 30,
    val minHours: Int = 1,
    val hidden: String = "",
    val deposit: Boolean = true,
    val depositPct: Int = 20,
    val depositMin: Long = 0,
    val cancelHours: Int = 24,
    val perPhone: Int = 0,
    val mapsUrl: String? = null,
    val noShowOn: Boolean = false,
    val noShowMin: Int = 2,
    val noShowDo: String = SpaNoShows.DEPOSIT,
) {
    fun hiddenIds(): Set<Long> = hidden.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
}

object BookingStatus {
    /** Recién llegada (si el negocio confirma cada reserva, espera a que la confirmen). */
    const val NEW = "NEW"
    const val CONFIRMED = "CONFIRMED"
    const val CANCELLED = "CANCELLED"
    /** El cliente llegó: en el lavadero ya tiene turno; en masajes, la cita sigue en la agenda. */
    const val ARRIVED = "ARRIVED"
    const val NO_SHOW = "NO_SHOW"
    /** Esperando el pago del depósito: guarda la hora unos minutos; si no paga, se cancela sola. */
    const val HOLD = "HOLD"
    val all = setOf(NEW, CONFIRMED, CANCELLED, ARRIVED, NO_SHOW, HOLD)
    val live = setOf(NEW, CONFIRMED, HOLD)

    fun label(s: String) = when (s) {
        NEW -> "Nueva"; CONFIRMED -> "Confirmada"; CANCELLED -> "Cancelada"; ARRIVED -> "Llegó"; NO_SHOW -> "No vino"; HOLD -> "Esperando pago"; else -> s
    }
}

/** De dónde salió la reserva. */
object BookingSource {
    const val WEB = "WEB"
    const val COUNTER = "COUNTER"
}

/** Una hora que se puede elegir en la página de reservas. */
@Serializable
data class BookingSlot(val startAt: Long, val label: String, val free: Boolean)

object Bookings {
    /** Código de la reserva: "R-7K3P" (sin letras que se confunden). */
    fun newCode(taken: (String) -> Boolean): String {
        val alphabet = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        val r = java.security.SecureRandom()
        while (true) {
            val c = "R-" + (1..4).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
            if (!taken(c)) return c
        }
    }

    /** Clave del enlace del cliente para ver, cambiar o cancelar su reserva. */
    fun newSecret(): String {
        val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"
        val r = java.security.SecureRandom()
        return (1..16).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
    }

    /** Minutos de un masaje según su nombre ("Masaje relajante 60 min"); 60 si no lo dice. */
    fun spaMinutes(name: String): Int = Regex("(\\d{2,3})\\s*min").find(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 15..240 } ?: 60

    fun looksLikeCode(s: String) = Regex("^R-?[0-9A-Z]{4}$").matches(s.trim().uppercase())
    /** "r-7k3p", "R7K3P" o "R-RPP8" → "R-…" (sin quitarle a las 4 letras una R que sea suya). */
    fun normalize(s: String): String {
        val c = s.trim().uppercase()
        return when {
            c.startsWith("R-") -> c
            c.startsWith("R") && c.length == 5 -> "R-" + c.drop(1)
            else -> c
        }
    }

    /** Enlace público: solo letras, números y guiones ("Lavadero Bladí" → "lavadero-bladi"). */
    fun slug(s: String): String = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)

    /** Enlaces que no se pueden usar (rutas de la página). */
    val reservedSlugs = setOf("api", "r", "p", "v1", "admin", "panel", "salud", "reservas", "static", "www", "vitrina")

    /** Días que se reciben reservas: "1,2,3,4,5,6" (1 = lunes … 7 = domingo). */
    fun days(s: String): Set<Int> = s.split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 } }.toSet()

    fun dayNumber(d: DayOfWeek) = d.ordinal + 1

    /** "Lun a Sáb", "Lun, Mié y Vie"… */
    fun daysLabel(days: Set<Int>): String {
        val names = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
        val sorted = days.sorted()
        if (sorted.isEmpty()) return "Ningún día"
        if (sorted.size == 7) return "Todos los días"
        val consecutive = sorted.zipWithNext().all { (a, b) -> b == a + 1 }
        if (consecutive && sorted.size >= 3) return "${names[sorted.first() - 1]} a ${names[sorted.last() - 1]}"
        val n = sorted.map { names[it - 1] }
        return if (n.size == 1) n[0] else n.dropLast(1).joinToString(", ") + " y " + n.last()
    }

    // ---------- Una página por módulo (lavadero y masajes separados) ----------

    /** Un color de la cabecera de la página: lo que se guarda, el nombre y el degradado (de oscuro a claro). */
    data class Swatch(val key: String, val label: String, val main: Long, val dark: String, val light: String)

    /** Los colores que se pueden elegir (de entrada: lavadero azul, masajes rosa). */
    val COLORS = listOf(
        Swatch("azul", "Azul", 0xFF1565C0, "#0d47a1", "#1e88e5"),
        Swatch("verde", "Verde", 0xFF11796A, "#0e5a4f", "#1f9a86"),
        Swatch("rosa", "Rosa", 0xFFA4507F, "#8a3f6b", "#c0689a"),
        Swatch("morado", "Morado", 0xFF6B3FA0, "#4a2873", "#8f66c6"),
        Swatch("naranja", "Naranja", 0xFFD9661B, "#b04f0f", "#f08a3c"),
        Swatch("gris", "Gris oscuro", 0xFF37424D, "#1f262d", "#56626e"),
    )

    fun defaultColor(kind: String) = if (kind == BookingKind.WASH) "azul" else "rosa"
    fun swatch(key: String, kind: String): Swatch = COLORS.firstOrNull { it.key == key } ?: COLORS.first { it.key == defaultColor(kind) }

    private val confJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** La clave del ajuste de cada página. */
    fun settingKey(kind: String) = if (kind == BookingKind.WASH) "bookingWash" else "bookingSpa"

    /** El módulo que se queda con el enlace de antes ([AppSettings.bookingSlug]): el lavadero si está encendido. */
    fun primaryKind(s: AppSettings) = if (s.modCarwash) BookingKind.WASH else BookingKind.SPA

    /** El enlace que se le da al otro módulo al separar: "<enlace>-spa" o "<enlace>-lavado". */
    fun secondSlug(base: String, kind: String) = if (base.isBlank()) "" else slug(base.take(33)) + if (kind == BookingKind.SPA) "-spa" else "-lavado"

    /**
     * Los ajustes de la página de [kind]. Si todavía no se han guardado (negocio de antes de separar las páginas), se sacan
     * de los ajustes compartidos de antes, siempre igual (no se escribe nada): el enlace de antes es del lavadero (si está
     * encendido; si no, de masajes) y el otro módulo recibe "<enlace>-spa" o "<enlace>-lavado". Masajes usa el horario
     * del centro si lo tiene.
     */
    fun conf(s: AppSettings, kind: String): BookingConf {
        val raw = if (kind == BookingKind.WASH) s.bookingWash else s.bookingSpa
        if (raw.isNotBlank()) parse(raw)?.let { return it }
        return legacy(s, kind)
    }

    /** Lo de antes, repartido a cada página (para negocios que no han guardado la página nueva). */
    fun legacy(s: AppSettings, kind: String): BookingConf {
        val spaHours = kind == BookingKind.SPA && Clock.parse(s.spaOpen) != null && Clock.parse(s.spaClose) != null
        return BookingConf(
            on = s.bookingOn,
            slug = if (kind == primaryKind(s)) s.bookingSlug else secondSlug(s.bookingSlug, kind),
            name = "", color = defaultColor(kind), days = s.bookingDays,
            open = if (spaHours) s.spaOpen else s.bookingOpen, close = if (spaHours) s.spaClose else s.bookingClose,
            confirm = s.bookingConfirm, maxDays = s.bookingMaxDays, step = s.bookingStep, minHours = s.bookingMinHours, hidden = s.bookingHidden,
            deposit = true, depositPct = s.payDepositPct, depositMin = s.payDepositMin, cancelHours = s.payCancelHours,
        )
    }

    /** Los ajustes guardados de una página (null = no se entienden). */
    fun parse(text: String): BookingConf? = runCatching { confJson.decodeFromString(BookingConf.serializer(), text) }.getOrNull()

    fun encode(c: BookingConf): String = confJson.encodeToString(BookingConf.serializer(), clean(c))

    fun clean(c: BookingConf): BookingConf = c.copy(
        slug = slug(c.slug), name = c.name.trim().take(60), color = c.color.takeIf { k -> COLORS.any { it.key == k } }.orEmpty(),
        days = days(c.days).sorted().joinToString(","), open = c.open.trim().take(8), close = c.close.trim().take(8),
        maxDays = c.maxDays.coerceIn(1, 90), step = c.step.coerceIn(15, 120), minHours = c.minHours.coerceIn(0, 72),
        hidden = c.hiddenIds().take(2000).joinToString(","), depositPct = c.depositPct.coerceIn(0, 100), depositMin = c.depositMin.coerceAtLeast(0),
        cancelHours = c.cancelHours.coerceIn(0, 720), perPhone = c.perPhone.coerceIn(0, 10), mapsUrl = c.mapsUrl?.trim()?.take(300),
        noShowMin = c.noShowMin.coerceIn(1, 10), noShowDo = c.noShowDo.takeIf { it in SpaNoShows.actions } ?: SpaNoShows.DEPOSIT,
    )

    /** "Protección" de la página de [kind]: cuántas reservas por teléfono al día (la suya o, si no tiene, la del negocio). */
    fun perPhone(s: AppSettings, kind: String): Int = conf(s, kind).perPhone.takeIf { it > 0 } ?: s.bookingPerPhone

    /** El enlace de "Cómo llegar" de la página de [kind] (el suyo o, si nunca se guardó, el del negocio; vacío = no sale). */
    fun mapsUrl(s: AppSettings, kind: String): String = conf(s, kind).mapsUrl ?: s.bookingMapsUrl

    /** Lo que se guarda en cada página desde que tiene su Protección y su Google Maps (un equipo de antes no lo conoce). */
    private val NEW_KEYS = listOf("perPhone", "mapsUrl") + SpaNoShows.CONF_KEYS

    /**
     * Un equipo de antes guarda la página sin [BookingConf.perPhone] ni [BookingConf.mapsUrl] (no los conoce): se quedan los
     * que ya tenía guardados, para que no se borren. [old] = lo guardado; [incoming] = lo que llega. Si nada falta, llega igual.
     */
    fun keepNewFields(old: String, incoming: String): String {
        val json = kotlinx.serialization.json.Json
        val inc = runCatching { json.parseToJsonElement(incoming) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: return incoming
        val missing = NEW_KEYS.filter { it !in inc }
        if (missing.isEmpty() || old.isBlank()) return incoming
        val prev = runCatching { json.parseToJsonElement(old) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: return incoming
        val keep = missing.mapNotNull { k -> prev[k]?.let { k to it } }
        if (keep.isEmpty()) return incoming
        return kotlinx.serialization.json.JsonObject(inc + keep).toString()
    }

    /** El nombre que sale en la página (el del negocio si no se puso otro). */
    fun pageName(s: AppSettings, kind: String) = conf(s, kind).name.ifBlank { s.businessName }

    /** ¿Este módulo está encendido en el negocio? */
    fun moduleOn(s: AppSettings, kind: String) = if (kind == BookingKind.WASH) s.modCarwash else s.modSpa

    /**
     * El enlace de las cosas del lavadero (la pantalla de turnos de la TV, el seguimiento del ticket y el carnet del socio):
     * el de la página del lavadero; sin ella (o sin lavadero), el del negocio ([AppSettings.bookingSlug]). La nube sigue
     * aceptando el enlace del negocio en los que ya se imprimieron o se pusieron en la TV.
     */
    fun washSlug(s: AppSettings): String = conf(s, BookingKind.WASH).slug.takeIf { it.isNotBlank() && s.modCarwash } ?: s.bookingSlug

    /** El módulo cuya página tiene ese enlace (o null). */
    fun kindOfSlug(s: AppSettings, slug: String): String? =
        BookingKind.all.sortedBy { it != BookingKind.WASH }.firstOrNull { moduleOn(s, it) && conf(s, it).slug.isNotBlank() && conf(s, it).slug == slug }

    /**
     * Cobros en línea → "Cambiar" en la fila de una página: el depósito de esa página (se enciende en ella) y nada más. Lo
     * de todo ([AppSettings.payDepositPct]…) no cambia; la otra página queda guardada como se veía si todavía no lo estaba
     * (como al guardar en Reservas en línea), así no cambia nada en ella.
     */
    fun depositForPage(s: AppSettings, kind: String, pct: Int, min: Long, hours: Int): AppSettings {
        val mine = encode(conf(s, kind).copy(deposit = true, depositPct = pct, depositMin = min, cancelHours = hours))
        val other = if (kind == BookingKind.WASH) BookingKind.SPA else BookingKind.WASH
        val otherRaw = (if (other == BookingKind.WASH) s.bookingWash else s.bookingSpa).ifBlank { encode(conf(s, other)) }
        return if (kind == BookingKind.WASH) s.copy(bookingWash = mine, bookingSpa = otherRaw) else s.copy(bookingSpa = mine, bookingWash = otherRaw)
    }

    /** ¿La página de [kind] pide depósito? (el negocio cobra depósitos en Cobros en línea y esta página lo usa). */
    fun depositOn(s: AppSettings, kind: String) = conf(s, kind).deposit && Payments.depositOn(s)

    /** Horario de un tipo de reserva (minutos del día): el de su página. */
    fun hours(s: AppSettings, kind: String): Pair<Int, Int> = hours(conf(s, kind))

    fun hours(c: BookingConf): Pair<Int, Int> {
        val open = Clock.parse(c.open) ?: 8 * 60
        val close = Clock.parse(c.close) ?: 18 * 60
        return open to close.coerceAtLeast(open + 30)
    }

    /** Cuántos vehículos se reciben por hora con reserva (deja una bahía para los que llegan sin reserva). */
    fun perHour(s: AppSettings): Int = if (s.bookingPerHour > 0) s.bookingPerHour else (s.washBays - 1).coerceAtLeast(1)

    /**
     * Las horas de un día para el lavadero: [taken] = cuántas reservas vivas hay en cada hora del día (0..23).
     * Se ocultan las que ya pasaron (o que faltan menos de [AppSettings.bookingMinHours]).
     */
    fun washSlots(s: AppSettings, date: LocalDate, now: Long, taken: Map<Int, Int>): List<BookingSlot> {
        val c = conf(s, BookingKind.WASH)
        if (dayNumber(date.dayOfWeek) !in days(c.days)) return emptyList()
        val (open, close) = hours(c)
        val step = c.step.coerceIn(15, 120)
        val start = Time.startOfDay(date)
        val earliest = now + c.minHours.coerceIn(0, 72) * 3_600_000L
        val cap = perHour(s)
        return generateSequence(open) { it + step }.takeWhile { it + step <= close }.map { m ->
            val at = start + m * 60_000L
            BookingSlot(at, Clock.label(m), at >= earliest && (taken[m / 60] ?: 0) < cap)
        }.toList()
    }

    /** ¿Se puede reservar ese día en la página de [kind]? (los días que recibe y dentro de los días por adelantado). */
    fun dayOpen(s: AppSettings, kind: String, date: LocalDate, now: Long): Boolean = dayOpen(conf(s, kind), date, now)

    fun dayOpen(c: BookingConf, date: LocalDate, now: Long): Boolean {
        val today = Time.local(now).date
        val max = Time.local(Time.addDays(Time.startOfDay(now), c.maxDays.coerceIn(1, 90))).date
        return date >= today && date <= max && dayNumber(date.dayOfWeek) in days(c.days)
    }

    /** Lo que un principal de antes (nivel de red anterior a [com.vitrinapos.net.NET_LEVEL_BOOKING_SPLIT]) perdería. */
    fun needsSplitPrincipal(op: Op): Boolean = (op is Op.SaveProduct && op.draft.bookSpa != null && op.draft.bookSpa != op.was?.bookSpa) ||
        (op is Op.SaveSettings && (op.values.containsKey("bookingWash") || op.values.containsKey("bookingSpa")))

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para guardar las reservas de cada módulo"

    // ---------- Masajes: qué servicios se reservan ----------

    private val SPA_WORDS = listOf("masaje", "facial", "spa", "piedras", "reflexolog", "drenaje", "terapia", "exfoliaci", "aromaterapia",
        "manicur", "pedicur", "depilaci", "tratamiento")

    private fun plain(t: String) = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /**
     * ¿Parece un masaje o tratamiento? (para marcar solos, una vez, los servicios de masajes de un negocio de antes).
     * Nunca uno del lavadero (precios por vehículo), un paquete de sesiones ni una membresía.
     */
    fun looksSpa(name: String, category: String, washPrices: String, sessions: Long, membership: Long): Boolean {
        if (washPrices.isNotBlank() || sessions != 0L || membership != 0L) return false
        val t = plain("$name $category")
        return SPA_WORDS.any { w -> Regex("\\b$w").containsMatchIn(t) }
    }

    private val WASH_WORDS = listOf("lavado", "lavada", "encerado", "aspirado", "pulido", "brillado", "vehiculo", "carwash", "car wash")
    private val REPAIR_WORDS = listOf("revision", "reparaci", "pantalla", "camara", "bateria", "diagnostic", "instalaci", "cambio de", "mantenimiento", "taller")

    /** Pista en la lista de "¿Qué se reserva aquí?": "es del lavadero", "es del taller" o nada. */
    fun notSpaHint(name: String, category: String, washPrices: String): String = when {
        washPrices.isNotBlank() || WASH_WORDS.any { plain("$name $category").contains(it) } -> "es del lavadero"
        REPAIR_WORDS.any { plain("$name $category").contains(it) } -> "es del taller"
        else -> ""
    }
}
