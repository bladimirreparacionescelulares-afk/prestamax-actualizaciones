package com.vitrinapos.data

import com.vitrinapos.db.AppUser
import com.vitrinapos.db.CommissionPay
import kotlinx.datetime.LocalDate
import kotlin.math.roundToLong

/**
 * Regalía pascual (salario de Navidad, Código de Trabajo arts. 219 al 222): la doceava parte del salario ordinario
 * del año calendario, proporcional si entró durante el año, sin pasar de 5 salarios mínimos y sin descuentos de ley.
 * Se paga a más tardar el 20 de diciembre.
 */
object Bonus {
    const val FORTNIGHTLY = "QUINCENAL"
    const val MONTHLY = "MENSUAL"
    const val NOTE = "REGALIA:"
    const val DEADLINE_DAY = 20

    fun note(year: Int) = "$NOTE$year"
    fun yearRange(year: Int) = Time.startOfDay(LocalDate(year, 1, 1)) to Time.startOfDay(LocalDate(year + 1, 1, 1))

    data class Row(
        val userId: Long, val name: String, val job: String, val hiredAt: Long, val salary: Long,
        /** Meses trabajados en el año (con un decimal, como se muestra). */
        val months: Double, val yearSalary: Long, val commissions: Long, val amount: Long, val capped: Boolean,
        val paidAt: Long?, val paidAmount: Long,
    ) {
        val missingSalary get() = salary <= 0 && commissions <= 0
        val due get() = if (paidAt != null) 0 else amount
    }

    /** Meses trabajados en [year]: desde que entró (o el 1 de enero) hasta el 31 de diciembre, con un decimal. */
    fun months(hiredAt: Long, year: Int): Double {
        val start = if (hiredAt > 0) Time.local(hiredAt).date else LocalDate(year, 1, 1)
        if (start.year > year) return 0.0
        val from = if (start.year < year) LocalDate(year, 1, 1) else start
        val days = LocalDate(year, 12, 31).toEpochDays() - from.toEpochDays() + 1
        val inYear = LocalDate(year, 12, 31).toEpochDays() - LocalDate(year, 1, 1).toEpochDays() + 1
        return Math.round(days * 120.0 / inYear) / 10.0
    }

    /** La regalía: salario del año (+ comisiones si se cuentan) ÷ 12, con el tope de 5 salarios mínimos. */
    fun amount(yearSalary: Long, commissions: Long, minWage: Long): Pair<Long, Boolean> {
        val raw = ((yearSalary + commissions) / 12.0).roundToLong()
        val cap = if (minWage > 0) minWage * 5 else Long.MAX_VALUE
        return if (raw > cap) cap to true else raw to false
    }

    fun row(u: AppUser, year: Int, minWage: Long, commissions: Long, paid: CommissionPay?): Row {
        val m = months(u.hiredAt, year)
        val ys = (u.salary * m).roundToLong()
        val (amt, capped) = amount(ys, commissions, minWage)
        return Row(u.id, u.name, u.jobTitle.ifBlank { Roles.label(u.role) }, u.hiredAt, u.salary, m, ys, commissions, amt, capped,
            paid?.paidAt, paid?.amount ?: 0)
    }

    /** Días que faltan para el 20 de diciembre (negativo si ya pasó). */
    fun daysLeft(now: Long): Int {
        val d = Time.local(now).date
        return (LocalDate(d.year, 12, DEADLINE_DAY).toEpochDays() - d.toEpochDays()).toInt()
    }
}
