package com.vitrinapos.data

import kotlinx.datetime.LocalDate
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/** Farmacia (1.73): ficha del medicamento. */
@Serializable
data class DrugInfo(val active: String = "", val strength: String = "", val form: String = "", val lab: String = "", val rx: Boolean = false)

/** Un lote que entra con una compra: su código, cuándo vence y cuántas unidades. */
@Serializable
data class LotIn(val lot: String, val expiresAt: Long, val qty: Double)

object Lots {
    /** Días para los avisos: lo que vence en este plazo sale en Inicio y en Vencimientos. */
    const val SOON_DAYS = 30
    /** Al recibir mercancía: si vence antes de esto, se pregunta. */
    const val SHORT_DAYS = 90

    /** Último día del mes (los medicamentos vencen por mes: "03/2028" = hasta el 31 de marzo). */
    fun endOfMonth(month: Int, year: Int): Long {
        val first = LocalDate(year, month, 1)
        val last = first.plus(1, DateTimeUnit.MONTH).plus(-1, DateTimeUnit.DAY)
        return Time.startOfDay(last)
    }

    /** "03/2028", "3/28" o "03-2028" → fin de ese mes; null si no se entiende. */
    fun parseMonth(text: String): Long? {
        val m = Regex("^\\s*(\\d{1,2})\\s*[/\\-. ]\\s*(\\d{2}|\\d{4})\\s*$").matchEntire(text) ?: return null
        val month = m.groupValues[1].toInt()
        val y = m.groupValues[2].toInt().let { if (it < 100) 2000 + it else it }
        if (month !in 1..12 || y !in 2000..2100) return null
        return endOfMonth(month, y)
    }

    /** "03/2028" */
    fun monthText(ms: Long): String = Time.local(ms).let { "${it.monthNumber.toString().padStart(2, '0')}/${it.year}" }

    /** Días que faltan para que venza (negativo: ya venció). */
    fun daysLeft(expiresAt: Long, now: Long = Time.now()): Long = Math.floorDiv(expiresAt - Time.startOfDay(now), 86_400_000L)

    fun expired(expiresAt: Long, now: Long = Time.now()) = daysLeft(expiresAt, now) < 0

    /** "vencido hace 8 días", "vence hoy", "en 25 días". */
    fun whenText(expiresAt: Long, now: Long = Time.now()): String {
        val d = daysLeft(expiresAt, now)
        return when {
            d < -1 -> "venció hace ${-d} días"
            d == -1L -> "venció ayer"
            d == 0L -> "vence hoy"
            d == 1L -> "vence mañana"
            else -> "en $d días"
        }
    }
}
