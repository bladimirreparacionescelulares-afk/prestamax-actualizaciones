package com.vitrinapos.data

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus

/**
 * Cuentas por pagar: compras a crédito y facturas electrónicas a crédito que llegan de los suplidores (entran solas),
 * gastos fijos que se repiten cada mes (luz, alquiler…) y otras deudas. Se pagan por partes, con cualquier forma de pago.
 */
object Payables {
    const val PURCHASE = "PURCHASE"
    const val ECF = "ECF"
    const val EXPENSE = "EXPENSE"
    const val OTHER = "OTHER"

    const val OPEN = "OPEN"
    const val PAID = "PAID"
    const val VOID = "VOID"

    const val MONTHLY = "MONTHLY"

    /** Días de crédito cuando la factura no dice cuándo vence. */
    const val DEFAULT_DAYS = 30

    fun kindLabel(k: String) = when (k) { PURCHASE -> "Compra"; ECF -> "e-CF recibido"; EXPENSE -> "Gasto fijo"; Envases.PAYABLE_KIND -> "Depósito de envases"; else -> "Otra cuenta" }

    /** El mismo día del mes siguiente (el 31 pasa al último día del mes). */
    fun nextMonth(ms: Long): Long {
        val d = Time.local(ms).date
        val next = d.plus(1, DateTimeUnit.MONTH)
        val start = next.atStartOfDayIn(kotlinx.datetime.TimeZone.currentSystemDefault()).toEpochMilliseconds()
        return start + (ms - Time.startOfDay(ms))
    }

    /** "dd-MM-yyyy" (como viene en la e-CF) → fin de ese día. */
    fun parseEcfDate(text: String?): Long? {
        val p = text?.trim()?.split('-') ?: return null
        if (p.size != 3) return null
        val (d, m, y) = Triple(p[0].toIntOrNull() ?: return null, p[1].toIntOrNull() ?: return null, p[2].toIntOrNull() ?: return null)
        return runCatching { Time.startOfDay(kotlinx.datetime.LocalDate(y, m, d)) + 86_399_000L }.getOrNull()
    }
}

/** Resumen para la pantalla: lo vencido, lo que vence esta semana y el total. */
data class PayablesSummary(val overdue: Long, val week: Long, val total: Long, val overdueCount: Int, val openCount: Int)

/** Membresías del centro de masajes: el cliente, su plan (un servicio con "Membresía mensual") y hasta cuándo tiene pagado. */
object Memberships {
    const val ACTIVE = "ACTIVE"
    const val PAUSED = "PAUSED"
    const val CANCELLED = "CANCELLED"
    /** Días antes del cobro en que sale "Por cobrar". */
    const val SOON_DAYS = 7
}

/** Una membresía en la lista: con su cliente, su plan y el paquete del mes (sesiones). */
data class MemberRow(
    val m: com.vitrinapos.db.Membership, val client: com.vitrinapos.db.Client, val plan: com.vitrinapos.db.Product?, val pack: com.vitrinapos.db.ClientPackage?,
) {
    fun daysLeft(now: Long = Time.now()) = Math.floorDiv(Time.startOfDay(m.paidUntil) - Time.startOfDay(now), 86_400_000L).toInt()
    val overdue get() = m.status == Memberships.ACTIVE && m.paidUntil < Time.now()
    val due get() = m.status == Memberships.ACTIVE && !overdue && daysLeft() <= Memberships.SOON_DAYS
    val upToDate get() = m.status == Memberships.ACTIVE && !overdue
}
