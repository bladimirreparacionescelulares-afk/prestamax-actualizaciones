package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.periodUntil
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
    /** Recursos Humanos (59): cómo se llama cada cuota en el volante ("Préstamo (cuota 2 de 6)" o "Avance"). */
    val partLabels: Map<Long, String> = emptyMap(),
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
        /** Nómina semanal (Recursos Humanos, 59): el período es una semana (52 al año). */
        weekly: Boolean = false, partLabels: Map<Long, String> = emptyMap(),
    ): PayLine {
        val overtime = if (monthlySalary > 0 && overtimeMin > 0) (hourly(monthlySalary) * (1 + r.overtime / 100) * overtimeMin / 60.0).roundToLong() else 0L
        val base = salaryPart + commissions + overtime + bonus
        // Topes: los del mes, en la parte del mes que cubre el período (media quincena, un mes o 12/52 de mes en una semana).
        fun cap(n: Int) = if (r.minCotizable <= 0) Long.MAX_VALUE else if (weekly) (r.minCotizable * 100.0 * n * 12 / 52).roundToLong() else r.minCotizable * 100 * n * fortnights / 2
        fun pct(x: Long, p: Double) = (x * p / 100).roundToLong()
        val afp = pct(minOf(base, cap(r.capAfp)), r.afpEmp)
        val sfs = pct(minOf(base, cap(r.capSfs)), r.sfsEmp)
        val per = if (weekly) 52 else 24 / fortnights
        val isr = (isrAnnual((base - afp - sfs).coerceAtLeast(0) * per, r) / per.toDouble()).roundToLong()
        return PayLine(
            userId, name, job, salaryPart, commissions, overtime, overtimeMin, bonus, bonusNote, afp, sfs, isr,
            advanceParts.values.sum(), deductions, deductionNote,
            pct(minOf(base, cap(r.capAfp)), r.afpPat), pct(minOf(base, cap(r.capSfs)), r.sfsPat), pct(minOf(base, cap(r.capSrl)), r.srl), pct(base, r.infotep),
            absences, monthlySalary, salesPct, sold, advanceParts, tips, partLabels,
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

// ---------- Lo que se le paga a la TSS, al INFOTEP y a la DGII (IR-3) ----------

object Gov {
    const val TSS = "TSS"
    const val INFOTEP = "INFOTEP"
    const val IR3 = "IR3"
    const val CASH = "CASH"
    const val BANK = "BANK"
    const val OTHER = "OTHER"
    /** Ya estaba pagado antes de anotarlo en Vitrina: rebaja lo que se debe sin mover caja ni el libro diario. */
    const val PRIOR = "PRIOR"
    val kinds = listOf(TSS, INFOTEP, IR3)

    fun label(k: String) = when (k) { TSS -> "TSS"; INFOTEP -> "INFOTEP"; IR3 -> "ISR retenido · IR-3"; else -> k }
    fun short(k: String) = if (k == IR3) "IR-3" else k
    fun sourceLabel(s: String) = when (s) { CASH -> "Caja"; BANK -> "Banco"; PRIOR -> "Ya pagado"; else -> "Otro" }

    /** "2026-11" */
    fun period(ms: Long): String = Time.local(ms).date.let { "${it.year}-${it.monthNumber.toString().padStart(2, '0')}" }
    fun parse(p: String): Pair<Int, Int>? = Regex("(\\d{4})-(\\d{2})").matchEntire(p)?.destructured?.let { (y, m) -> (y.toInt() to m.toInt()).takeIf { m.toInt() in 1..12 } }
    fun periodName(p: String): String = parse(p)?.let { (y, m) -> Accounting.monthName(y, m) } ?: p

    /** Vence en el mes siguiente: la TSS y el INFOTEP el día 3; el IR-3 el día 10. */
    fun due(p: String, kind: String): LocalDate {
        val (y, m) = parse(p) ?: return LocalDate(2000, 1, 1)
        val n = LocalDate(y, m, 1).plus(DatePeriod(months = 1))
        return LocalDate(n.year, n.monthNumber, if (kind == IR3) 10 else 3)
    }

    /** Lo que deja una línea de nómina: TSS (empleado + patrono), INFOTEP e ISR retenido. */
    fun owed(l: PayLine): Map<String, Long> = mapOf(TSS to l.afp + l.sfs + l.afpPat + l.sfsPat + l.srl, INFOTEP to l.infotep, IR3 to l.isr)
    fun owed(s: Severance): Map<String, Long> = mapOf(TSS to s.afp + s.sfs + s.afpPat + s.sfsPat + s.srl, INFOTEP to s.infotep, IR3 to s.isr)
}

/** Lo que se debe de un mes a la TSS, al INFOTEP o a la DGII, con lo ya pagado. [employee]: lo retenido a los empleados. */
data class GovDue(val period: String, val kind: String, val owed: Long, val employee: Long, val payments: List<com.vitrinapos.db.GovPayment>) {
    val paid get() = payments.filter { it.voided == 0L }.sumOf { it.amount }
    val left get() = (owed - paid).coerceAtLeast(0)
    val employer get() = owed - employee
}

// ---------- Liquidación (prestaciones laborales) ----------

/** El cálculo de la liquidación de un empleado (centavos). */
@Serializable
data class Severance(
    val userId: Long, val name: String, val cedula: String = "", val job: String = "",
    val reason: String, val hiredAt: Long, val lastDay: String, val noticeWorked: Boolean = false,
    val years: Int = 0, val months: Int = 0, val days: Int = 0,
    /** Salario promedio del último año (salario + comisiones) y salario mensual actual. */
    val monthly: Long, val monthlySalary: Long, val daily: Long,
    val noticeDays: Int = 0, val notice: Long = 0,
    val cesantiaDays: Int = 0, val cesantiaText: String = "", val cesantia: Long = 0,
    val vacPending: Int = 0, val vacProp: Int = 0, val vacTaken: Int = 0, val vacation: Long = 0,
    val bonus: Long = 0, val bonusText: String = "",
    val salaryFrom: String = "", val salaryDays: Int = 0, val salary: Long = 0, val commissions: Long = 0,
    val afp: Long = 0, val sfs: Long = 0, val isr: Long = 0, val afpPat: Long = 0, val sfsPat: Long = 0, val srl: Long = 0, val infotep: Long = 0,
    val advances: Long = 0, val advanceParts: Map<Long, Long> = emptyMap(), val advanceLeft: Long = 0,
    /** Propinas pendientes (no pagan TSS ni ISR). */
    val tips: Long = 0,
    /** Desde qué día se le pagó lo pendiente (salario, comisiones y propinas). */
    val pendingFrom: String = "",
) {
    val gross get() = notice + cesantia + vacation + bonus + salary + commissions + tips
    val net get() = gross - afp - sfs - isr - advances
    val employer get() = afpPat + sfsPat + srl + infotep
    fun encode(): String = sevJson.encodeToString(this)

    companion object {
        private val sevJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(s: String): Severance? = runCatching { sevJson.decodeFromString<Severance>(s) }.getOrNull()
    }
}

object Severances {
    const val RESIGN = "RESIGN"
    const val FIRED = "FIRED"
    const val DISMISS = "DISMISS"
    val reasons = listOf(RESIGN, FIRED, DISMISS)

    fun label(r: String) = when (r) { RESIGN -> "Renuncia"; FIRED -> "Despido con causa justificada"; DISMISS -> "Desahucio"; else -> r }
    fun short(r: String) = when (r) { FIRED -> "Despido con causa"; else -> label(r) }
    fun help(r: String) = when (r) {
        DISMISS -> "El negocio termina el contrato sin causa: además, preaviso y cesantía"
        FIRED -> "Igual que la renuncia (sin preaviso ni cesantía)"
        else -> "Se le paga: vacaciones, regalía y lo trabajado"
    }

    /** Preaviso (Código de Trabajo, art. 76): 7 días de 3 a 6 meses, 14 de 6 meses a un año y 28 de ahí en adelante. */
    fun noticeDays(totalMonths: Int) = when { totalMonths < 3 -> 0; totalMonths < 6 -> 7; totalMonths < 12 -> 14; else -> 28 }

    /**
     * Cesantía (art. 80): 6 días de 3 a 6 meses; 13 de 6 meses a un año; 21 por año de 1 a 5 años y 23 por año desde 5.
     * Los meses de más se cuentan con la escala de menos de un año.
     */
    fun cesantia(years: Int, months: Int): Pair<Int, String> {
        val total = years * 12 + months
        return when {
            total < 3 -> 0 to "Menos de 3 meses: no le toca"
            total < 6 -> 6 to "De 3 a 6 meses: 6 días"
            total < 12 -> 13 to "De 6 meses a un año: 13 días"
            else -> {
                val per = if (years >= 5) 23 else 21
                val extra = when { months >= 6 -> 13; months >= 3 -> 6; else -> 0 }
                val n = years * per + extra
                n to ("$per días × $years año${if (years > 1) "s" else ""}" + (if (extra > 0) " + $extra días por los $months meses" else "") + " = $n días")
            }
        }
    }

    /** Vacaciones por la fracción de año (art. 180): desde 5 meses, 6 días y uno más por mes, hasta 12 a los 11 meses. */
    fun vacProportional(months: Int) = if (months < 5) 0 else (months + 1).coerceAtMost(12)

    /**
     * Calcula la liquidación. [bonusEarned]: salario ganado en el año para la regalía (null si ya se le pagó).
     * [salaryFrom]: desde qué día se le debe salario (null = nada). [advances]: id → lo que le falta por pagar de cada avance.
     */
    fun compute(
        userId: Long, name: String, cedula: String, job: String, reason: String, hiredAt: Long, lastDay: LocalDate, noticeWorked: Boolean,
        monthlyAvg: Long, monthlySalary: Long, vacTaken: Int, bonusEarned: Long?, bonusText: String,
        salaryFrom: LocalDate?, commissions: Long, advances: List<Pair<Long, Long>>, r: PayrollRates,
        tips: Long = 0, pendingFrom: LocalDate? = null,
    ): Severance {
        val hired = Time.local(hiredAt).date
        val p = hired.periodUntil(lastDay.plus(DatePeriod(days = 1)))
        val years = p.years.coerceAtLeast(0); val months = p.months.coerceAtLeast(0)
        val total = years * 12 + months
        val daily = (monthlyAvg / 23.83).roundToLong()
        val nDays = if (reason == DISMISS && !noticeWorked) noticeDays(total) else 0
        val (cDays, cText) = if (reason == DISMISS) cesantia(years, months) else (0 to "")
        val entitled = Payroll.vacationDays(hiredAt, Time.startOfDay(lastDay))
        val (pending, prop) = if (years >= 1) (entitled - vacTaken).coerceAtLeast(0) to vacProportional(months)
            else 0 to (vacProportional(total) - vacTaken).coerceAtLeast(0)
        val vacation = daily * (pending + prop)
        val bonus = bonusEarned?.let { (it / 12.0).roundToLong() } ?: 0L
        val sDays = if (salaryFrom != null && salaryFrom <= lastDay) (salaryFrom.daysUntil(lastDay) + 1).coerceIn(0, 62) else 0
        val salary = (monthlySalary / 30.0 * sDays).roundToLong()
        // TSS e ISR solo sobre el salario, las vacaciones y las comisiones; el preaviso, la cesantía y la regalía no pagan.
        // Se calcula como un pago del mes (no de una quincena), para que las vacaciones juntas no suban el ISR de más.
        val l = Payroll.line(userId, name, job, salary + vacation, commissions, 0, monthlySalary, 0, "", 0, "", emptyMap(), r, fortnights = 2)
        val gross = daily * nDays + daily * cDays + vacation + bonus + salary + commissions + tips
        var avail = gross - l.afp - l.sfs - l.isr
        val parts = LinkedHashMap<Long, Long>()
        for ((id, left) in advances) {
            val take = minOf(left, avail.coerceAtLeast(0))
            if (take > 0) { parts[id] = take; avail -= take }
        }
        return Severance(
            userId, name, cedula, job, reason, hiredAt, lastDay.toString(), noticeWorked, years, months, p.days.coerceAtLeast(0),
            monthlyAvg, monthlySalary, daily, nDays, daily * nDays, cDays, cText, daily * cDays,
            pending, prop, vacTaken, vacation, bonus, bonusText,
            salaryFrom?.toString().orEmpty(), sDays, salary, commissions,
            l.afp, l.sfs, l.isr, l.afpPat, l.sfsPat, l.srl, l.infotep,
            parts.values.sum(), parts, advances.sumOf { it.second } - parts.values.sum(),
            tips, (pendingFrom ?: salaryFrom)?.toString().orEmpty(),
        )
    }
}
