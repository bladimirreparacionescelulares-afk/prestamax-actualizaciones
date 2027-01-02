package com.vitrinapos.net

import kotlinx.serialization.Serializable

/*
 * Cambiar de plan (maqueta aprobada, frame D): lo comparten la app (pantalla "Cambiar de plan") y el servidor (PlanChanges).
 * Precios en centavos. Todo es nuevo: una app de antes no pide estas rutas.
 */

/** Un plan al que puede cambiar el negocio (los de su tipo de negocio), con lo que permite. */
@Serializable data class PlanOffer(
    val id: String, val name: String, val description: String = "", val monthly: Long, val yearly: Long = 0,
    val maxDevices: Int = 1, val maxUsers: Int = 0, val maxBranches: Int = 1, val modules: List<String> = emptyList(),
    /** "El tuyo". */
    val current: Boolean = false,
    /** "Recomendado" (el que marca el panel en su tipo). */
    val recommended: Boolean = false,
)

/**
 * Lo que cuesta cambiar a [plan] por [months] meses. [kind]: "subir" (empieza hoy y se paga, con el descuento de lo que
 * le quedaba), "bajar" (empieza el día que termina lo pagado, sin pagar nada hoy), "prueba" (en la prueba gratis: cambia
 * hoy sin pagar) o "mismo" (es "Pagar el plan" de siempre).
 */
@Serializable data class PlanQuote(
    val plan: String, val planName: String, val months: Int, val kind: String,
    /** Precio del plan nuevo por esos meses (con los módulos extra que no trae el plan). */
    val price: Long,
    /** Descuento por lo que le quedaba pagado del plan de antes ([creditDays] días) y de qué plan era. */
    val credit: Long = 0, val creditDays: Int = 0, val fromPlanName: String = "",
    /** Lo que se paga hoy (0 al bajar, en la prueba o si lo que le quedaba alcanza) y lo mismo en dólares para PayPal. */
    val toPay: Long, val usd: Long = 0,
    /** Desde cuándo tiene el plan nuevo y hasta cuándo queda pagado (null al bajar: lo dice la renovación). */
    val from: Long, val until: Long? = null,
    /** Días de más del plan nuevo cuando lo que le quedaba vale más que el precio. */
    val extraDays: Int = 0,
    /** Avisos antes de cambiar: los equipos, usuarios o sucursales que tendrá que quitar (no se quitan solos). */
    val warnings: List<String> = emptyList(),
)

/** La pantalla "Cambiar de plan": el plan de ahora, los de su tipo con la cotización de cada período y cómo puede pagar. */
@Serializable data class PlanChangeView(
    val plan: String, val planName: String, val state: String, val until: Long? = null,
    val plans: List<PlanOffer> = emptyList(),
    /** Cada plan × 1, 3 y 12 meses (el período de 12 solo si el plan tiene precio anual o mensual). */
    val quotes: List<PlanQuote> = emptyList(),
    /** La bajada programada (vacío si no hay) y el día que empieza. */
    val scheduledPlan: String = "", val scheduledPlanName: String = "", val scheduledFrom: Long? = null,
    /** Formas de pago, cuentas para transferir, tasa de PayPal y quién cobra la tarjeta (como en Pagar el plan). */
    val methods: List<String> = emptyList(), val accounts: String = "", val rate: Long = 0, val cardBy: String = "",
    val autoAvailable: Boolean = false,
    /** Si no puede cambiar (suspendido por otra razón), por qué. */
    val blocked: String = "",
)

/** Cotizar o cambiar: plan, meses y, para cambiar pagando, la forma de pago ("tarjeta", "paypal" o "transferencia" con su foto). */
@Serializable data class PlanChangeRequest(val plan: String, val months: Int = 1, val method: String = "", val reference: String = "", val image: String = "")

/**
 * Cómo quedó el pedido de cambiar: [done] = ya cambió o quedó programado (sin pagar); si hay que pagar, [url] es la página
 * del banco o PayPal (con [paymentId] para esperar la aprobación) o [payment] es el comprobante enviado.
 */
@Serializable data class PlanChangeResult(
    val done: Boolean = false, val message: String = "", val url: String = "", val paymentId: Long = 0,
    val payment: PaymentInfo? = null, val entitlements: Entitlements? = null,
)
