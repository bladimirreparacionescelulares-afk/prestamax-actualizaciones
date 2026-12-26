package com.vitrinapos.data

/**
 * Caja: el conteo de prueba ("Anotar conteo (sin cerrar)") y cómo se describe cada caja abierta en Caja y bancos.
 *
 * Un conteo de prueba guarda cuánto se contó a esa hora y lo que debía haber; no es dinero que entra ni sale, así que no
 * cuenta en lo que debe haber, ni en reportes, contabilidad, flujo de dinero o el cierre del año.
 */
object CashCounts {
    /** Lo que un equipo principal de la red del local con una versión de antes no entiende. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.CashCount

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para anotar conteos de la caja sin cerrarla"

    /** "cuadraba", "faltaban RD$50.00" o "sobraban RD$20.00" (cómo iba la caja a esa hora). */
    fun status(counted: Long, expected: Long, sym: String): String {
        val d = counted - expected
        return when {
            d == 0L -> "cuadraba"
            d < 0 -> "faltaban ${Money.format(-d, sym)}"
            else -> "sobraban ${Money.format(d, sym)}"
        }
    }

    /** "Conteo de prueba · 11:40 a. m. · contó RD$1,200.00 · cuadraba" (para la actividad y el resumen). */
    fun line(c: com.vitrinapos.db.CashCount, sym: String, blind: Boolean = false): String =
        listOf("Conteo de prueba", Time.time(c.createdAt), "contó ${Money.format(c.counted, sym)}", if (blind) "" else status(c.counted, c.expected, sym))
            .filter { it.isNotBlank() }.joinToString(" · ")

    // ---------------- Cajas abiertas (Caja y bancos) ----------------

    private const val DAY = 86_400_000L
    private val weekdaysLong = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
    private val months = listOf("ene.", "feb.", "mar.", "abr.", "may.", "jun.", "jul.", "ago.", "sep.", "oct.", "nov.", "dic.")

    /** La caja se abrió otro día y sigue abierta: puede que se haya quedado abierta sin querer. */
    fun stale(openedAt: Long, now: Long = Time.now()): Boolean = Time.startOfDay(openedAt) < Time.startOfDay(now)

    /** Días completos entre el día en que se abrió y hoy (0 = hoy). */
    fun daysOpen(openedAt: Long, now: Long = Time.now()): Int =
        ((Time.startOfDay(now) - Time.startOfDay(openedAt) + DAY / 2) / DAY).toInt().coerceAtLeast(0)

    /**
     * La línea debajo del monto: hoy, "Última venta 1:02 p. m." (o "Abierta hoy 10:14 a. m." sin ventas); ayer,
     * "Abierta ayer 9:05 a. m."; esta semana, "Abierta el lunes 14 · hace 5 días"; antes, "Abierta el 10 de dic. · hace 9 días".
     */
    fun openedLine(openedAt: Long, lastSaleAt: Long?, now: Long = Time.now()): String {
        val days = daysOpen(openedAt, now)
        val d = Time.local(openedAt)
        return when {
            days == 0 -> lastSaleAt?.takeIf { it >= openedAt }?.let { "Última venta ${Time.time(it)}" } ?: "Abierta hoy ${Time.time(openedAt)}"
            days == 1 -> "Abierta ayer ${Time.time(openedAt)}"
            days < 7 -> "Abierta el ${weekdaysLong[d.dayOfWeek.ordinal]} ${d.dayOfMonth} · hace $days días"
            else -> "Abierta el ${d.dayOfMonth} de ${months[d.monthNumber - 1]} · hace $days días"
        }
    }
}
