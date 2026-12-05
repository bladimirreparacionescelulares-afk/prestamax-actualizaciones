package com.vitrinapos.data

import com.vitrinapos.db.TimeClock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** Horario de un empleado: días (1 = lunes … 7 = domingo), entrada y salida (minutos del día), almuerzo y tolerancia (minutos). */
data class WorkSchedule(val days: Set<Int> = emptySet(), val start: Int? = null, val end: Int? = null, val lunch: Int = 60, val grace: Int = 10) {
    val isSet get() = days.isNotEmpty() && start != null && end != null
    fun works(d: LocalDate) = d.dayOfWeek.ordinal + 1 in days

    /** "123456|08:00|17:00|60|10" */
    fun format(): String = if (days.isEmpty()) "" else
        days.sorted().joinToString("") + "|" + (start?.let { Clock.format(it, ':') } ?: "") + "|" + (end?.let { Clock.format(it, ':') } ?: "") + "|$lunch|$grace"

    companion object {
        fun parse(s: String): WorkSchedule {
            val p = s.split('|')
            if (p.size < 3) return WorkSchedule()
            return WorkSchedule(
                p[0].mapNotNull { it.digitToIntOrNull() }.filter { it in 1..7 }.toSet(),
                Clock.parse(p[1]), Clock.parse(p[2]),
                p.getOrNull(3)?.toIntOrNull()?.coerceIn(0, 240) ?: 60, p.getOrNull(4)?.toIntOrNull()?.coerceIn(0, 120) ?: 10,
            )
        }
    }
}

object Attendance {
    const val IN = "IN"
    const val LUNCH = "LUNCH"
    const val BACK = "BACK"
    const val OUT = "OUT"

    fun dayOf(ms: Long): String = Time.local(ms).date.toString()
    fun minuteOf(ms: Long): Int = Time.local(ms).let { it.hour * 60 + it.minute }

    /** Lo que se puede marcar ahora según lo último que marcó (null = nada todavía o ya salió). */
    fun nextKinds(last: TimeClock?, now: Long): List<String> {
        // Lo de hace más de 20 horas ya no cuenta como turno abierto (olvidó ponchar la salida).
        val l = last?.takeIf { now - it.at < 20 * 3_600_000L }
        return when (l?.kind) {
            IN, BACK -> listOf(LUNCH, OUT)
            LUNCH -> listOf(BACK, OUT)
            else -> listOf(IN)
        }
    }

    fun label(kind: String) = when (kind) { IN -> "Entrar a trabajar"; LUNCH -> "Salir a almorzar"; BACK -> "Volver del almuerzo"; OUT -> "Salir"; else -> kind }

    /** Un día del empleado: horas, tardanza, extra y si faltó. */
    data class Day(
        val date: LocalDate, val scheduled: Boolean, val first: Long?, val last: Long?, val worked: Int, val late: Int, val extra: Int,
        val absent: Boolean, val missingOut: Boolean, val fixedBy: String, val note: String, val entries: List<TimeClock>,
        val vacation: Boolean = false,
    )

    data class Summary(val days: Int, val worked: Int, val lates: Int, val lateMin: Int, val absences: Int, val extra: Int, val missingOuts: Int)

    /** Días de [from] a [to] (incluidos) con las marcas del empleado. */
    fun days(entries: List<TimeClock>, s: WorkSchedule, from: LocalDate, to: LocalDate, now: Long, vacation: Set<String> = emptySet()): List<Day> {
        val today = Time.local(now).date
        val byDay = entries.filter { it.voided == 0L }.groupBy { it.day }
        val out = mutableListOf<Day>()
        var d = from
        while (d <= to) {
            val list = byDay[d.toString()].orEmpty().sortedWith(compareBy({ it.at }, { it.id }))
            val scheduled = s.isSet && s.works(d)
            var worked = 0L
            var since: Long? = null
            for (e in list) when (e.kind) {
                IN, BACK -> if (since == null) since = e.at
                LUNCH, OUT -> since?.let { worked += e.at - it; since = null }
            }
            val open = since
            val missingOut = open != null && d < today
            if (open != null && d == today) worked += (now - open).coerceAtLeast(0)
            val first = list.firstOrNull { it.kind == IN }?.at
            val last = list.lastOrNull { it.kind == OUT }?.at
            val late = if (scheduled && first != null && s.start != null) (minuteOf(first) - s.start).let { if (it > s.grace) it else 0 } else 0
            // Extra = lo trabajado de más sobre su jornada (no por llegar tarde y salir tarde); en su día libre, todo.
            // Si no ponchó el almuerzo, se da por hecho que lo tomó dentro del horario.
            val workedMin = (worked / 60_000).toInt()
            val extra = when {
                list.isEmpty() || open != null -> 0
                scheduled && s.start != null && s.end != null ->
                    (workedMin - ((s.end - s.start) - if (list.any { it.kind == LUNCH }) s.lunch else 0)).coerceAtLeast(0)
                s.isSet -> workedMin
                else -> 0
            }
            val pastEnd = d < today || (d == today && s.end != null && minuteOf(now) > s.end)
            val fixed = list.firstOrNull { it.byUser.isNotBlank() }
            out += Day(d, scheduled, first, last, (worked / 60_000).toInt(), late, extra, scheduled && list.isEmpty() && pastEnd && fixed == null && d.toString() !in vacation,
                missingOut, fixed?.byUser.orEmpty(), fixed?.note.orEmpty(), list, d.toString() in vacation)
            d = d.plus(DatePeriod(days = 1))
        }
        return out
    }

    fun summary(days: List<Day>) = Summary(
        days.count { it.first != null }, days.sumOf { it.worked }, days.count { it.late > 0 }, days.sumOf { it.late },
        days.count { it.absent }, days.sumOf { it.extra }, days.count { it.missingOut },
    )

    /** Cómo está hoy: dentro, almorzando, salió, libre, no ha llegado o todavía no le toca. */
    enum class Kind { IN, LUNCH, OUT, FREE, NOT_YET, MISSING }
    data class Status(val kind: Kind, val since: Long?, val late: Int, val text: String)

    fun status(today: List<TimeClock>, s: WorkSchedule, now: Long): Status {
        val list = today.filter { it.voided == 0L }.sortedBy { it.at }
        val d = Time.local(now).date
        val scheduled = s.isSet && s.works(d)
        val last = list.lastOrNull()
        val firstIn = list.firstOrNull { it.kind == IN }
        val late = if (scheduled && firstIn != null && s.start != null) (minuteOf(firstIn.at) - s.start).let { if (it > s.grace) it else 0 } else 0
        return when (last?.kind) {
            IN, BACK -> Status(Kind.IN, firstIn?.at ?: last.at, late, "Desde ${Time.time(firstIn?.at ?: last.at)}")
            LUNCH -> Status(Kind.LUNCH, last.at, late, "Almuerzo desde ${Time.time(last.at)}")
            OUT -> Status(Kind.OUT, last.at, late, "Salió ${Time.time(last.at)}")
            else -> when {
                !scheduled -> Status(Kind.FREE, null, 0, "Hoy libre")
                s.start != null && minuteOf(now) > s.start + s.grace -> Status(Kind.MISSING, null, minuteOf(now) - s.start, "Entra a las ${Clock.label(s.start)}")
                else -> Status(Kind.NOT_YET, null, 0, "Entra a las ${s.start?.let { Clock.label(it) } ?: "—"}")
            }
        }
    }

    /** 8 h 05 */
    fun hours(min: Int): String = "${min / 60} h ${(min % 60).toString().padStart(2, '0')}"

    /** Quincena que contiene [ms]: del 1 al 15 o del 16 al último día. */
    fun fortnight(ms: Long): Pair<LocalDate, LocalDate> {
        val d = Time.local(ms).date
        return if (d.dayOfMonth <= 15) LocalDate(d.year, d.monthNumber, 1) to LocalDate(d.year, d.monthNumber, 15)
        else LocalDate(d.year, d.monthNumber, 16) to LocalDate(d.year, d.monthNumber, 1).plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
    }
}

/** Lo que se le paga a un empleado en un período: comisión por ventas, por servicios (lavados o sesiones) y propinas. */
data class CommissionRow(
    val userId: Long?, val name: String, val job: String, val salesPct: Double, val sold: Long, val salesCommission: Long,
    val services: Int, val serviceLabel: String, val serviceValue: Long, val servicePct: Int, val serviceCommission: Long, val tips: Long,
    val paidAt: Long?,
) {
    val total get() = salesCommission + serviceCommission + tips
}
