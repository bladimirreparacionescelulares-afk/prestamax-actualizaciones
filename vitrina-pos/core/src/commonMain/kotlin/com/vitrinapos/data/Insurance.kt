package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

/** Farmacia (1.72): lo que cubre el seguro en una venta. La autorización la da la ARS en su portal; aquí se copia. */
@Serializable
data class SaleInsurance(
    val insurerId: Long,
    val insurerName: String,
    val affiliate: String,
    val authCode: String,
    /** Lo que cubre la ARS (centavos). */
    val covered: Long,
    val rx: Boolean = false,
    val doctor: String = "",
    val patient: String = "",
)

/** Lo que la ARS no pagó de una autorización y por qué. */
@Serializable
data class InsuranceGloss(val authId: Long, val amount: Long, val reason: String)

object InsuranceStatus {
    const val OPEN = "OPEN"
    const val CLAIMED = "CLAIMED"
    const val PAID = "PAID"
    const val VOID = "VOID"
}

object Insurance {
    /**
     * Lo que se sugiere que cubra la ARS: su porcentaje de los medicamentos (lo exento de ITBIS) de la venta.
     * La cajera lo corrige con lo que diga la autorización.
     */
    fun suggested(lines: List<CartLine>, discount: Long, pct: Int): Long {
        val gross = lines.sumOf { (it.qty * it.price).roundToLong() }
        val meds = lines.filter { !it.taxable }.sumOf { (it.qty * it.price).roundToLong() }
        // El descuento de la venta se reparte en proporción.
        val medsNet = if (gross > 0) meds - discount * meds / gross else meds
        return (medsNet.coerceAtLeast(0) * pct.coerceIn(0, 100) / 100.0).roundToLong()
    }

    /** Lo que suman los medicamentos (exentos) de la venta, con el descuento repartido. */
    fun medicines(lines: List<CartLine>, discount: Long): Long = suggested(lines, discount, 100)

    /** Iniciales para el ícono de la ARS ("ARS Humano" → "HU"). */
    fun initials(name: String): String {
        val words = name.uppercase().split(' ', '-', '.').filter { it.isNotBlank() && it != "ARS" && it != "SEGURO" && it != "SEGUROS" }
        return when {
            words.isEmpty() -> "AR"
            words.size == 1 -> words[0].take(2)
            else -> "${words[0].first()}${words[1].first()}"
        }
    }
}
