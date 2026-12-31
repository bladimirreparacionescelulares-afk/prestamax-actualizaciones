package com.vitrinapos.data

import com.vitrinapos.db.Sale
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Los números del Inicio (la maqueta maq-inicio): el gráfico "Cómo va el día / la semana / el mes" contra el periodo
 * anterior, la comparación "a esta hora" con ayer y la curva de la tarjeta de Ventas de hoy. Solo cuentan las ventas
 * válidas, con el mismo monto que "Ventas de hoy" (el total menos lo pagado con tarjetas de regalo).
 */
object HomeStats {
    enum class Mode(val label: String) { DAY("Hoy"), WEEK("Semana"), MONTH("Mes") }

    /** Una barra: lo de ahora y lo del periodo de antes (ayer, la semana pasada o el mes pasado). */
    data class Bar(val label: String, val now: Long, val before: Long)

    /**
     * El gráfico: las barras, dónde va "ahora" (la barra y qué parte de ella ya pasó, de 0 a 1) y la mejor barra de
     * ahora (null si no hay ventas).
     */
    data class Chart(val bars: List<Bar>, val nowIndex: Int, val nowFraction: Float, val best: Int?) {
        val max: Long get() = bars.maxOfOrNull { maxOf(it.now, it.before) } ?: 0L
    }

    private val weekLetters = listOf("L", "M", "M", "J", "V", "S", "D")

    fun amount(s: Sale): Long = s.total - s.giftPaid

    private fun ok(list: List<Sale>) = list.filter { it.status == SaleStatus.OK }

    /** "9a", "12p", "3p". */
    fun hourLabel(h: Int): String = "${if (h % 12 == 0) 12 else h % 12}${if (h < 12) "a" else "p"}"

    /** "3 p. m." */
    fun hourName(h: Int): String = "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "a. m." else "p. m."}"

    private fun best(bars: List<Bar>): Int? = bars.indices.filter { bars[it].now > 0 }.maxByOrNull { bars[it].now }

    /**
     * Hoy por hora contra ayer. Las horas van desde la primera con ventas (hoy o ayer; las 8 si no hay) hasta la hora de
     * ahora o la última con ventas, y al menos 8 horas, para que el gráfico no quede de dos barras.
     */
    fun byHour(sales: List<Sale>, dayStart: Long, now: Long): Chart {
        val yStart = Time.addDays(dayStart, -1)
        val today = HashMap<Int, Long>(); val yest = HashMap<Int, Long>()
        for (s in ok(sales)) {
            if (s.createdAt < yStart || s.createdAt > now) continue
            val h = Time.local(s.createdAt).hour
            val m = if (s.createdAt >= dayStart) today else yest
            m[h] = (m[h] ?: 0L) + amount(s)
        }
        val nowHour = Time.local(now).hour
        val hours = (today.keys + yest.keys).filter { (today[it] ?: 0) != 0L || (yest[it] ?: 0) != 0L }
        var lo = minOf(hours.minOrNull() ?: 8, nowHour)
        var hi = maxOf(hours.maxOrNull() ?: nowHour, nowHour)
        while (hi - lo < 7) { if (hi < 23) hi++ else if (lo > 0) lo-- else break }
        val bars = (lo..hi).map { Bar(hourLabel(it), today[it] ?: 0L, yest[it] ?: 0L) }
        return Chart(bars, nowHour - lo, Time.local(now).minute / 60f, best(bars))
    }

    /** Lo de ayer hasta la misma hora de ahora (para "18 % más que ayer a esta hora"). */
    fun yesterdaySoFar(sales: List<Sale>, dayStart: Long, now: Long): Long {
        val yStart = Time.addDays(dayStart, -1)
        val cut = yStart + (now - dayStart)
        return ok(sales).filter { it.createdAt >= yStart && it.createdAt < minOf(cut, dayStart) }.sumOf { amount(it) }
    }

    /** La curva de hoy: lo vendido sumado hora por hora, de la primera hora con ventas hasta la de ahora. */
    fun runningToday(sales: List<Sale>, dayStart: Long, now: Long): List<Long> {
        val byH = HashMap<Int, Long>()
        for (s in ok(sales)) if (s.createdAt >= dayStart && s.createdAt <= now) {
            val h = Time.local(s.createdAt).hour; byH[h] = (byH[h] ?: 0L) + amount(s)
        }
        if (byH.isEmpty()) return emptyList()
        val first = byH.keys.min(); val last = maxOf(Time.local(now).hour, byH.keys.max())
        var run = 0L
        return listOf(0L) + (first..last).map { run += byH[it] ?: 0L; run }
    }

    /** El lunes de la semana de [dayStart]. */
    fun weekStart(dayStart: Long): Long = Time.addDays(dayStart, -Time.local(dayStart).dayOfWeek.ordinal)

    private fun dayIndex(start: LocalDate, ms: Long): Int = (Time.local(ms).date.toEpochDays() - start.toEpochDays()).toInt()

    /** Esta semana (lunes a domingo) día por día contra la semana pasada. */
    fun byWeekDay(sales: List<Sale>, dayStart: Long, now: Long): Chart {
        val ws = weekStart(dayStart)
        val prev = Time.addDays(ws, -7)
        val cur = LongArray(7); val before = LongArray(7)
        val wsDate = Time.local(ws).date; val prevDate = Time.local(prev).date
        for (s in ok(sales)) {
            if (s.createdAt > now) continue
            if (s.createdAt >= ws) dayIndex(wsDate, s.createdAt).takeIf { it in 0..6 }?.let { cur[it] += amount(s) }
            else if (s.createdAt >= prev) dayIndex(prevDate, s.createdAt).takeIf { it in 0..6 }?.let { before[it] += amount(s) }
        }
        val bars = (0..6).map { Bar(weekLetters[it], cur[it], before[it]) }
        val t = Time.local(now)
        return Chart(bars, t.dayOfWeek.ordinal, t.hour / 24f, best(bars))
    }

    /** Este mes día por día contra el mes pasado (el día 31 de antes, si el mes pasado no lo tuvo, queda en cero). */
    fun byMonthDay(sales: List<Sale>, dayStart: Long, now: Long): Chart {
        val ms = Time.startOfMonth(dayStart)
        val msDate = Time.local(ms).date
        val prevDate = msDate.plus(-1, DateTimeUnit.MONTH)
        val prev = Time.startOfDay(prevDate)
        val days = (msDate.plus(1, DateTimeUnit.MONTH).toEpochDays() - msDate.toEpochDays()).toInt()
        val cur = LongArray(days); val before = LongArray(days)
        for (s in ok(sales)) {
            if (s.createdAt > now) continue
            if (s.createdAt >= ms) dayIndex(msDate, s.createdAt).takeIf { it in 0 until days }?.let { cur[it] += amount(s) }
            else if (s.createdAt >= prev) dayIndex(prevDate, s.createdAt).takeIf { it in 0 until days }?.let { before[it] += amount(s) }
        }
        val bars = (0 until days).map { Bar((it + 1).toString(), cur[it], before[it]) }
        val t = Time.local(now)
        return Chart(bars, t.dayOfMonth - 1, t.hour / 24f, best(bars))
    }

    /** Desde cuándo hay que traer ventas para cada gráfico (incluye el periodo de antes). */
    fun from(mode: Mode, dayStart: Long): Long = when (mode) {
        Mode.DAY -> Time.addDays(dayStart, -1)
        Mode.WEEK -> Time.addDays(weekStart(dayStart), -7)
        Mode.MONTH -> Time.startOfDay(Time.local(Time.startOfMonth(dayStart)).date.plus(-1, DateTimeUnit.MONTH))
    }

    fun chart(mode: Mode, sales: List<Sale>, dayStart: Long, now: Long): Chart = when (mode) {
        Mode.DAY -> byHour(sales, dayStart, now)
        Mode.WEEK -> byWeekDay(sales, dayStart, now)
        Mode.MONTH -> byMonthDay(sales, dayStart, now)
    }

    /** El inicio del mes pasado y hasta dónde llega "a la fecha" (los mismos días que van de este mes). */
    fun lastMonthToDate(now: Long): Pair<Long, Long> {
        val ms = Time.startOfMonth(now)
        val prev = Time.startOfDay(Time.local(ms).date.plus(-1, DateTimeUnit.MONTH))
        return prev to minOf(prev + (now - ms), ms)
    }

    /** Cuánto más (o menos) en porcentaje; null si antes no hubo nada con qué comparar. */
    fun pct(now: Long, before: Long): Int? = if (before <= 0) null else Math.round((now - before) * 100.0 / before).toInt()

    private val monthNames = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

    /** "noviembre": el nombre del mes de [ms]. */
    fun monthName(ms: Long): String = monthNames[Time.local(ms).monthNumber - 1]

    /** Para el eje: 3000 → "3k", 1500 → "1.5k", 800 → "800" (en pesos, sin centavos). */
    fun short(cents: Long): String {
        val v = cents / 100.0
        return when {
            v >= 1_000_000 -> trim(v / 1_000_000) + "M"
            v >= 1_000 -> trim(v / 1_000) + "k"
            else -> Math.round(v).toString()
        }
    }

    private fun trim(x: Double): String { val r = Math.round(x * 10) / 10.0; return if (r % 1.0 == 0.0) r.toLong().toString() else r.toString() }

    /** El tope del eje: un número redondo arriba del máximo (en centavos), para tres rayas parejas. */
    fun niceMax(max: Long): Long {
        if (max <= 0) return 300_00
        val third = max / 100.0 / 3
        var p = 1.0
        while (p * 10 <= third) p *= 10
        val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * p }.first { it >= third }
        return Math.round(step * 3 * 100)
    }
}
