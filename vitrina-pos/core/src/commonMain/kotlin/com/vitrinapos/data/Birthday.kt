package com.vitrinapos.data

import kotlinx.datetime.LocalDate

/** Cumpleaños de los clientes: se guarda "MM-DD" (sin el año) y se escribe como en RD, día/mes ("4/12"). */
object Birthday {
    private val months = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

    /** "4/12", "04/12/1990" o "12-04" → "12-04"; "" → ""; null si no es una fecha válida. */
    fun normalize(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return ""
        val (d, m) = when {
            Regex("""\d{2}-\d{2}""").matches(t) -> t.substring(3).toInt() to t.substring(0, 2).toInt()
            else -> {
                val p = t.split('/', '-', '.', ' ').filter { it.isNotEmpty() }
                (p.getOrNull(0)?.toIntOrNull() ?: return null) to (p.getOrNull(1)?.toIntOrNull() ?: return null)
            }
        }
        if (m !in 1..12 || d !in 1..daysIn(m)) return null
        return "${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    }

    private fun daysIn(m: Int) = when (m) { 2 -> 29; 4, 6, 9, 11 -> 30; else -> 31 }

    private fun parts(mmdd: String): Pair<Int, Int>? {
        val m = mmdd.substringBefore('-').toIntOrNull() ?: return null
        val d = mmdd.substringAfter('-', "").toIntOrNull() ?: return null
        return if (m in 1..12 && d in 1..31) m to d else null
    }

    /** "12-04" → "4 dic". */
    fun label(mmdd: String): String = parts(mmdd)?.let { (m, d) -> "$d ${months[m - 1]}" } ?: ""

    /** "12-04" → "4/12" (para escribirlo en el formulario). */
    fun input(mmdd: String): String = parts(mmdd)?.let { (m, d) -> "$d/$m" } ?: ""

    /** Días que faltan para el próximo cumpleaños (0 = hoy). El 29 de febrero se celebra el 28 en los años no bisiestos. */
    fun daysUntil(mmdd: String, now: Long = Time.now()): Int? {
        val (m, d) = parts(mmdd) ?: return null
        val today = Time.local(now).date
        fun on(year: Int): LocalDate = runCatching { LocalDate(year, m, d) }.getOrElse { LocalDate(year, m, d - 1) }
        var next = on(today.year)
        if (next < today) next = on(today.year + 1)
        return (next.toEpochDays() - today.toEpochDays())
    }
}
