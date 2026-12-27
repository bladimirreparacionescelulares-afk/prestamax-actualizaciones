package com.vitrinapos.server

import io.ktor.http.HttpStatusCode
import java.sql.Connection

/**
 * Negocio suspendido (panel → Suspender, con la razón). Por falta de pago ([PAY]): la app muestra la tarjeta roja con
 * "Pagar y reactivar", el dueño paga como siempre (tarjeta, PayPal o transferencia; también el cobro automático) y, en cuanto
 * el pago queda aprobado, el negocio se reactiva solo y queda en el registro del panel ("Reactivado al pagar").
 * Por otra razón ([OTHER]): no se puede pagar para reactivarlo; solo Vitrina POS lo reactiva desde el panel.
 */
object Suspension {
    const val PAY = "pago"
    const val OTHER = "otra"

    /** Lo que queda en el registro del panel cuando un pago reactiva el negocio ("negocio 5 · pago 12"). */
    const val LOG = "Reactivado al pagar"

    /** Se le suma a la nota del pago que reactivó el negocio (la página de vuelta del pago lo dice). */
    const val PAID_NOTE = "Reactivó el negocio"

    /** La razón guardada: "pago" o, cualquier otra cosa, "otra". */
    fun reason(r: String): String = if (r.trim() == PAY) PAY else OTHER

    /** "falta de pago" / "otra razón" (panel). */
    fun label(r: String): String = if (r == PAY) "falta de pago" else "otra razón"

    /** Iniciar un pago del plan (en línea o transferencia): un negocio suspendido por otra razón no puede. */
    fun checkCanPay(control: ControlStore, business: Long) {
        val b = control.business(business) ?: return
        if (b.suspended && b.suspendedReason != PAY)
            throw ApiError(HttpStatusCode.Forbidden, "Este negocio fue suspendido por Vitrina POS. Escríbenos para saber cómo reactivarlo.")
    }

    /** ¿El cobro automático le toca? A un negocio suspendido por otra razón no se le cobra nada. */
    fun mayCharge(b: Business): Boolean = !b.suspended || b.suspendedReason == PAY

    /**
     * Dentro de la transacción que aprueba el pago [paymentId]: si el negocio estaba suspendido por falta de pago, se le quita
     * la suspensión, se anota en la nota del pago y en el registro del panel. Devuelve si se reactivó.
     */
    internal fun reactivateOnPay(c: Connection, business: Long, paymentId: Long): Boolean {
        if (c.u("UPDATE negocio SET suspendido = FALSE, suspendido_razon = '', suspendido_desde = NULL WHERE id = ? AND suspendido AND suspendido_razon = ?",
                business, PAY) != 1) return false
        c.u("UPDATE pago SET nota = LEFT(CASE WHEN nota = '' THEN ? ELSE nota || ' · ' || ? END, 300) WHERE id = ?", PAID_NOTE, PAID_NOTE, paymentId)
        c.u("INSERT INTO admin_actividad(accion, detalle) VALUES (?, ?)", LOG, "negocio $business · pago $paymentId")
        return true
    }

    /** ¿Este pago aprobado reactivó el negocio? (para "Tu negocio se reactivó…"). */
    fun reactivated(note: String): Boolean = PAID_NOTE in note
}
