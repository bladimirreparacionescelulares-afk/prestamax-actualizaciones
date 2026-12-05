package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToLong

/**
 * Tasas de la nómina (República Dominicana). Quedan en Configuración para cambiarlas si la ley cambia.
 * Porcentajes; montos en pesos (sin centavos) para la escala del ISR y el salario mínimo cotizable.
 */
@Serializable
data class PayrollRates(
    val afpEmp: Double = 2.87, val afpPat: Double = 7.10,
    val sfsEmp: Double = 3.04, val sfsPat: Double = 7.09,
    val srl: Double = 1.10, val infotep: Double = 1.0,
    /** Salario mínimo cotizable (pesos al mes; 0 = sin topes). */
    val minCotizable: Long = 0,
    val capAfp: Int = 20, val capSfs: Int = 10, val capSrl: Int = 4,
    /** Escala anual del ISR: exento hasta, 15 % hasta, 20 % hasta; 25 % de ahí en adelante (pesos). */
    val isr1: Long = 416_220, val isr2: Long = 624_329, val isr3: Long = 867_123,
    val overtime: Double = 35.0,
) {
    fun encode(): String = Json.encodeToString(this)
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(s: String): PayrollRates = if (s.isBlank()) PayrollRates() else runCatching { json.decodeFromString<PayrollRates>(s) }.getOrDefault(PayrollRates())
    }
}

/** Una línea de la nómina: lo que gana, lo que se le descuenta y el neto (centavos). */
@Serializable
data class PayLine(
    val userId: Long, val name: String, val job: String,
    val salary: Long, val commissions: Long, val overtime: Long, val overtimeMin: Int, val bonus: Long, val bonusNote: String = "",
    val afp: Long, val sfs: Long, val isr: Long, val advances: Long, val deductions: Long, val deductionNote: String = "",
    val afpPat: Long, val sfsPat: Long, val srl: Long, val infotep: Long,
    val absences: Int = 0, val monthlySalary: Long = 0, val salesPct: Double = 0.0, val sold: Long = 0,
    /** Cuotas de avances que se descuentan: id → monto. */
    val advanceParts: Map<Long, Long> = emptyMap(),
    /** Propinas del período (se pagan con la nómina, sin TSS ni ISR). */
    val tips: Long = 0,
) {
    val gross get() = salary + commissions + overtime + bonus + tips
    val net get() = gross - afp - sfs - isr - advances - deductions
    val employer get() = afpPat + sfsPat + srl + infotep
}

object Payroll {
    const val BONUS = "BONUS"
    const val DEDUCT = "DEDUCT"
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeLines(l: List<PayLine>) = json.encodeToString(l)
    fun decodeLines(s: String): List<PayLine> = runCatching { json.decodeFromString<List<PayLine>>(s) }.getOrDefault(emptyList())

    /** Fin (sin incluir) de la quincena que empieza en [from]: del 1 al 16, o del 16 al 1 del mes siguiente. */
    fun periodEnd(from: Long): Long {
        val d = Time.local(from).date
        return if (d.dayOfMonth < 16) Time.startOfDay(LocalDate(d.year, d.monthNumber, 16))
        else Time.startOfDay(LocalDate(d.year, d.monthNumber, 1).plus(DatePeriod(months = 1)))
    }

    /** ISR del año por la escala (pesos → centavos). */
    fun isrAnnual(taxableAnnual: Long, r: PayrollRates): Long {
        val t = taxableAnnual / 100.0
        val v = when {
            t <= r.isr1 -> 0.0
            t <= r.isr2 -> (t - r.isr1) * 0.15
            t <= r.isr3 -> (r.isr2 - r.isr1) * 0.15 + (t - r.isr2) * 0.20
            else -> (r.isr2 - r.isr1) * 0.15 + (r.isr3 - r.isr2) * 0.20 + (t - r.isr3) * 0.25
        }
        return (v * 100).roundToLong()
    }

    /** El salario por hora: mensual ÷ 23.83 días ÷ 8 horas (como lo calcula el Código de Trabajo). */
    fun hourly(monthly: Long) = monthly / 23.83 / 8

    /**
     * Calcula una línea. [fortnights] = cuántas quincenas cubre el período (1 = quincena, 2 = mes),
     * para los topes de cotización y para llevar el ISR al año.
     */
    fun line(
        userId: Long, name: String, job: String, salaryPart: Long, commissions: Long, overtimeMin: Int, monthlySalary: Long,
        bonus: Long, bonusNote: String, deductions: Long, deductionNote: String, advanceParts: Map<Long, Long>, r: PayrollRates,
        absences: Int = 0, salesPct: Double = 0.0, sold: Long = 0, fortnights: Int = 1, tips: Long = 0,
    ): PayLine {
        val overtime = if (monthlySalary > 0 && overtimeMin > 0) (hourly(monthlySalary) * (1 + r.overtime / 100) * overtimeMin / 60.0).roundToLong() else 0L
        val base = salaryPart + commissions + overtime + bonus
        fun cap(n: Int) = if (r.minCotizable > 0) r.minCotizable * 100 * n * fortnights / 2 else Long.MAX_VALUE
        fun pct(x: Long, p: Double) = (x * p / 100).roundToLong()
        val afp = pct(minOf(base, cap(r.capAfp)), r.afpEmp)
        val sfs = pct(minOf(base, cap(r.capSfs)), r.sfsEmp)
        val per = 24 / fortnights
        val isr = (isrAnnual((base - afp - sfs).coerceAtLeast(0) * per, r) / per.toDouble()).roundToLong()
        return PayLine(
            userId, name, job, salaryPart, commissions, overtime, overtimeMin, bonus, bonusNote, afp, sfs, isr,
            advanceParts.values.sum(), deductions, deductionNote,
            pct(minOf(base, cap(r.capAfp)), r.afpPat), pct(minOf(base, cap(r.capSfs)), r.sfsPat), pct(minOf(base, cap(r.capSrl)), r.srl), pct(base, r.infotep),
            absences, monthlySalary, salesPct, sold, advanceParts, tips,
        )
    }

    /** La cuota de un avance que toca esta quincena. */
    fun installment(amount: Long, installments: Long, paidBack: Long): Long {
        val left = amount - paidBack
        if (left <= 0) return 0
        val each = (amount + installments - 1) / installments.coerceAtLeast(1)
        return minOf(each, left)
    }

    // ---------- Vacaciones ----------

    /** Días de vacaciones que le tocan por año trabajado: 14 al cumplir un año y 18 a partir de 5 años. */
    fun vacationDays(hiredAt: Long, now: Long): Int {
        if (hiredAt <= 0) return 0
        val years = yearsWorked(hiredAt, now)
        return when { years >= 5 -> 18; years >= 1 -> 14; else -> 0 }
    }

    fun yearsWorked(hiredAt: Long, now: Long): Int {
        val a = Time.local(hiredAt).date; val b = Time.local(now).date
        var y = b.year - a.year
        if (b.monthNumber < a.monthNumber || (b.monthNumber == a.monthNumber && b.dayOfMonth < a.dayOfMonth)) y--
        return y.coerceAtLeast(0)
    }

    /** El último aniversario de entrada (desde ahí se cuentan las vacaciones tomadas). */
    fun lastAnniversary(hiredAt: Long, now: Long): LocalDate {
        val a = Time.local(hiredAt).date
        return a.plus(DatePeriod(years = yearsWorked(hiredAt, now)))
    }

    /** Días laborables entre dos fechas (los días de su horario; sin horario, de lunes a sábado). */
    fun workDays(from: LocalDate, to: LocalDate, s: WorkSchedule): Int {
        var d = from; var n = 0
        while (d <= to) { if (if (s.days.isNotEmpty()) s.works(d) else d.dayOfWeek.ordinal < 6) n++; d = d.plus(DatePeriod(days = 1)) }
        return n
    }

    fun parseDay(t: String): LocalDate? {
        val m = Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").matchEntire(t.trim()) ?: return null
        val (d, mo, y) = m.destructured
        return runCatching { LocalDate(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull()
    }
}
