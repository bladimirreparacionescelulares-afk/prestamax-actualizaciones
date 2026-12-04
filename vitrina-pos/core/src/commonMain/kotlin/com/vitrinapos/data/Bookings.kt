package com.vitrinapos.data

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Reservas en línea: lavadero y masajes. */
object BookingKind {
    const val WASH = "WASH"
    const val SPA = "SPA"
    val all = setOf(WASH, SPA)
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

    /** Horario de un tipo de reserva (minutos del día): el de masajes usa el del centro si lo tiene. */
    fun hours(s: AppSettings, kind: String): Pair<Int, Int> {
        val open = (if (kind == BookingKind.SPA) Clock.parse(s.spaOpen) else null) ?: Clock.parse(s.bookingOpen) ?: 8 * 60
        val close = (if (kind == BookingKind.SPA) Clock.parse(s.spaClose) else null) ?: Clock.parse(s.bookingClose) ?: 18 * 60
        return open to close.coerceAtLeast(open + 30)
    }

    /** Cuántos vehículos se reciben por hora con reserva (deja una bahía para los que llegan sin reserva). */
    fun perHour(s: AppSettings): Int = if (s.bookingPerHour > 0) s.bookingPerHour else (s.washBays - 1).coerceAtLeast(1)

    /**
     * Las horas de un día para el lavadero: [taken] = cuántas reservas vivas hay en cada hora del día (0..23).
     * Se ocultan las que ya pasaron (o que faltan menos de [AppSettings.bookingMinHours]).
     */
    fun washSlots(s: AppSettings, date: LocalDate, now: Long, taken: Map<Int, Int>): List<BookingSlot> {
        if (dayNumber(date.dayOfWeek) !in days(s.bookingDays)) return emptyList()
        val (open, close) = hours(s, BookingKind.WASH)
        val step = s.bookingStep.coerceIn(15, 120)
        val start = Time.startOfDay(date)
        val earliest = now + s.bookingMinHours.coerceIn(0, 72) * 3_600_000L
        val cap = perHour(s)
        return generateSequence(open) { it + step }.takeWhile { it + step <= close }.map { m ->
            val at = start + m * 60_000L
            BookingSlot(at, Clock.label(m), at >= earliest && (taken[m / 60] ?: 0) < cap)
        }.toList()
    }

    /** ¿Se puede reservar ese día? (los días que recibe y dentro de los días por adelantado). */
    fun dayOpen(s: AppSettings, date: LocalDate, now: Long): Boolean {
        val today = Time.local(now).date
        val max = Time.local(Time.addDays(Time.startOfDay(now), s.bookingMaxDays.coerceIn(1, 90))).date
        return date >= today && date <= max && dayNumber(date.dayOfWeek) in days(s.bookingDays)
    }
}
