package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToLong

/** Venta por peso de un producto: tara del envase, peso mínimo para vender y si sale en "Pesables" (en su unidad). */
@Serializable
data class WeighInfo(val tare: Double = 0.0, val min: Double = 0.0, val quick: Boolean = false)

/**
 * Reglas de la venta por peso con la báscula conectada:
 *  - Nunca se agrega con el peso moviéndose, en cero o bajo cero.
 *  - Cada producto puede pedir un peso mínimo.
 *  - La tara: la que se marcó con el botón Tara manda; si no, la del envase del producto; si no, la de la caja.
 *  - El peso se redondea a 3 decimales y el precio es round(peso × precio por unidad).
 *  - Si la báscula pesa en otra unidad (kilos y el producto en libras), se convierte sola.
 */
object Weigh {
    enum class TareFrom { NONE, MANUAL, PRODUCT, DEFAULT }

    /**
     * Lo que se va a cobrar de un producto. [gross] = lo que hay en la báscula (en la unidad del producto),
     * [tare] lo que se le quita y [net] lo que se cobra. [state] dice si está quieto.
     */
    data class Calc(val gross: Double, val tare: Double, val tareFrom: TareFrom, val net: Double, val unit: String, val state: LiveScale.State)

    sealed interface Verdict {
        data class Ok(val weight: Double) : Verdict
        data object Moving : Verdict
        data object Empty : Verdict
        data object Over : Verdict
        data class BelowMin(val weight: Double, val min: Double) : Verdict
    }

    /** El peso que dice la báscula menos el cero que se marcó con "Cero" (en la unidad de la báscula). */
    fun zeroed(r: LiveScale.Reading, zero: Double): LiveScale.Reading {
        if (zero == 0.0 || r.state == LiveScale.State.OVER) return r
        val w = Scale.round3(r.weight - zero)
        val state = when {
            r.state == LiveScale.State.MOTION -> LiveScale.State.MOTION
            w < -0.0005 -> LiveScale.State.UNDER
            abs(w) <= 0.0005 -> LiveScale.State.ZERO
            else -> LiveScale.State.STABLE
        }
        return r.copy(weight = if (abs(w) <= 0.0005) 0.0 else w, state = state)
    }

    /**
     * Cuánto se cobra de un producto vendido en [productUnit] con lo que dice la báscula [r] (ya sin el cero).
     * [manualTare] está en la unidad de la báscula; [productTare] en la del producto; [defaultTare] en [defaultTareUnit].
     */
    fun calc(
        r: LiveScale.Reading, productUnit: String, manualTare: Double = 0.0, productTare: Double = 0.0,
        defaultTare: Double = 0.0, defaultTareUnit: String = "lb",
    ): Calc {
        val unit = Scale.norm(productUnit)
        val gross = LiveScale.inUnit(r, unit)
        val (tare, from) = when {
            manualTare > 0 -> LiveScale.inUnit(r.copy(weight = manualTare), unit) to TareFrom.MANUAL
            productTare > 0 -> Scale.round3(productTare) to TareFrom.PRODUCT
            defaultTare > 0 -> Scale.round3(Scale.convert(defaultTare, defaultTareUnit, unit)) to TareFrom.DEFAULT
            else -> 0.0 to TareFrom.NONE
        }
        return Calc(gross, tare, from, Scale.round3(gross - tare), unit, r.state)
    }

    /** ¿Se puede agregar? [min] = peso mínimo del producto (en su unidad; 0 = sin mínimo). */
    fun verdict(c: Calc, min: Double = 0.0): Verdict = when {
        c.state == LiveScale.State.OVER -> Verdict.Over
        c.state == LiveScale.State.MOTION -> Verdict.Moving
        c.net <= 0.0005 || c.state == LiveScale.State.ZERO || c.state == LiveScale.State.UNDER -> Verdict.Empty
        min > 0 && c.net + 1e-9 < Scale.round3(min) -> Verdict.BelowMin(c.net, Scale.round3(min))
        else -> Verdict.Ok(c.net)
    }

    /** Lo que se cobra: peso (3 decimales) × precio por unidad, redondeado al centavo. */
    fun price(weight: Double, pricePerUnit: Long): Long = (Scale.round3(weight) * pricePerUnit).roundToLong()

    /** Un peso escrito a mano ("1.25", "0,875"): 3 decimales; null si no es un número mayor que cero. */
    fun typed(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.let { Scale.round3(it) }?.takeIf { it > 0 && it < 100_000 }
}
