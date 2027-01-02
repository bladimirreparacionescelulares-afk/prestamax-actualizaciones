package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * Las cuentas del calendario que se abre con el botón 📅 de los campos de fecha (sin pantalla, para probarlas solas): cómo se
 * escribe y se lee cada fecha (21/12/2026, 03/2028 o 4/12), el mes en cuadrícula que empieza en domingo, los atajos (Hoy · Ayer ·
 * Hace 1 semana para lo que ya pasó; Hoy · En 15 días · En 1 mes para lo que viene) y la fecha grande en palabras.
 */
object DatePick {
    /** Cómo se escribe la fecha en el campo. */
    enum class Format(val placeholder: String) {
        /** 21/12/2026 */
        DAY("dd/mm/aaaa"),
        /** 03/2028 (el vencimiento de un lote) */
        MONTH("mm/aaaa"),
        /** 4/12 (un cumpleaños, sin año) */
        DAY_MONTH("día/mes"),
    }

    private val monthsShort = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
    private val monthsLong = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    private val weekdays = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

    /** Las letras de arriba del calendario, empezando en domingo. */
    val weekLetters = listOf("D", "L", "M", "M", "J", "V", "S")

    fun monthShort(m: Int) = monthsShort[m - 1]
    fun monthLong(m: Int) = monthsLong[m - 1]

    /** "21/12/2026", "03/2028" o "4/12". */
    fun format(d: LocalDate, f: Format = Format.DAY): String = when (f) {
        Format.DAY -> "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}/${d.year}"
        Format.MONTH -> "${d.monthNumber.toString().padStart(2, '0')}/${d.year}"
        Format.DAY_MONTH -> "${d.dayOfMonth}/${d.monthNumber}"
    }

    /** Lo escrito como fecha (null si no se entiende). En [Format.DAY_MONTH] el año es [year]; en [Format.MONTH], el día 1. */
    fun parse(t: String, f: Format = Format.DAY, year: Int = 2000): LocalDate? {
        val s = t.trim()
        return when (f) {
            Format.DAY -> Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").matchEntire(s)?.destructured?.let { (d, m, y) -> date(y.toInt(), m.toInt(), d.toInt()) }
            Format.MONTH -> Regex("(\\d{1,2})/(\\d{4})").matchEntire(s)?.destructured?.let { (m, y) -> date(y.toInt(), m.toInt(), 1) }
            Format.DAY_MONTH -> Regex("(\\d{1,2})/(\\d{1,2})").matchEntire(s)?.destructured?.let { (d, m) -> date(year, m.toInt(), d.toInt()) ?: if (m == "2" && d == "29") date(2000, 2, 29) else null }
        }
    }

    private fun date(y: Int, m: Int, d: Int): LocalDate? = runCatching { LocalDate(y, m, d) }.getOrNull()

    /** Lo que se deja escribir en el campo: números y "/", hasta el largo de la fecha. */
    fun typed(t: String, f: Format = Format.DAY): String = t.filter { it.isDigit() || it == '/' }.take(when (f) { Format.DAY -> 10; Format.MONTH -> 7; Format.DAY_MONTH -> 5 })

    /** "lunes 21 dic 2026" (o "marzo 2028", o "4 de diciembre"). */
    fun big(d: LocalDate, f: Format = Format.DAY): String = when (f) {
        Format.DAY -> "${weekdays[d.dayOfWeek.isoDayNumber - 1]} ${d.dayOfMonth} ${monthShort(d.monthNumber)} ${d.year}"
        Format.MONTH -> "${monthLong(d.monthNumber)} ${d.year}"
        Format.DAY_MONTH -> "${d.dayOfMonth} de ${monthLong(d.monthNumber)}"
    }

    /** "vie 27 dic" (la próxima cuota en la lista de Por cobrar). */
    fun dayShort(d: LocalDate): String = "${weekdays[d.dayOfWeek.isoDayNumber - 1].take(3)} ${d.dayOfMonth} ${monthShort(d.monthNumber)}"

    /** "5 ene" (las fechas de las cuotas en el formulario). */
    fun dayMonth(d: LocalDate): String = "${d.dayOfMonth} ${monthShort(d.monthNumber)}"

    /** "diciembre 2026": el título del mes que se ve. */
    fun monthTitle(year: Int, month: Int) = "${monthLong(month)} $year"

    /**
     * Las semanas del mes para la cuadrícula (empieza en domingo): cada semana con 7 casillas; null = casilla vacía antes del 1
     * o después del último día.
     */
    fun weeks(year: Int, month: Int): List<List<LocalDate?>> {
        val first = LocalDate(year, month, 1)
        val days = first.plus(DatePeriod(months = 1)).minus(DatePeriod(days = 1)).dayOfMonth
        val lead = first.dayOfWeek.isoDayNumber % 7 // domingo = 0
        val cells = List(lead) { null } + (1..days).map { LocalDate(year, month, it) }
        return (cells + List((7 - cells.size % 7) % 7) { null }).chunked(7)
    }

    /** El mes de antes o el de después ([delta] = -1 / +1). */
    fun shiftMonth(year: Int, month: Int, delta: Int): Pair<Int, Int> {
        val i = year * 12 + (month - 1) + delta
        return Math.floorDiv(i, 12) to (Math.floorMod(i, 12) + 1)
    }

    /** Dentro de lo permitido (desde [min] hasta [max]). */
    fun allowed(d: LocalDate, min: LocalDate?, max: LocalDate?) = (min == null || d >= min) && (max == null || d <= max)

    /** Los atajos: para lo que ya pasó, Hoy · Ayer · Hace 1 semana; para lo que viene, Hoy · En 15 días · En 1 mes. */
    fun quick(today: LocalDate, future: Boolean, f: Format = Format.DAY): List<Pair<String, LocalDate>> = when {
        f == Format.MONTH -> listOf("En 6 meses" to today.plus(DatePeriod(months = 6)), "En 1 año" to today.plus(DatePeriod(years = 1)), "En 2 años" to today.plus(DatePeriod(years = 2)))
        future -> listOf("Hoy" to today, "En 15 días" to today.plus(DatePeriod(days = 15)), "En 1 mes" to today.plus(DatePeriod(months = 1)))
        else -> listOf("Hoy" to today, "Ayer" to today.minus(DatePeriod(days = 1)), "Hace 1 semana" to today.minus(DatePeriod(days = 7)))
    }

    /** El aviso debajo del campo cuando lo escrito no es una fecha (o se sale de lo permitido); null si está bien o vacío. */
    fun problem(t: String, f: Format, min: LocalDate?, max: LocalDate?, today: LocalDate): String? {
        if (t.isBlank()) return null
        val d = parse(t, f, today.year) ?: return "Escríbela así: ${format(today, f)}"
        if (f == Format.DAY && min != null && d < min) return "Desde el ${format(min)}"
        if (f == Format.DAY && max != null && d > max) return "Hasta el ${format(max)}"
        return null
    }
}
