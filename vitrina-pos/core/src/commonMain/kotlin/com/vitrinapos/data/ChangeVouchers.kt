package com.vitrinapos.data

import kotlinx.serialization.Serializable
import java.security.SecureRandom

/**
 * Cambiar por otro producto (84): el cliente devuelve algo y escoge otra cosa, con o sin cliente en la venta.
 *
 * Lo devuelto no sale de la caja: queda a favor en un **vale de cambio** desde el momento de la devolución (así nunca se
 * pierde, aunque se cierre la app). El vale es una tarjeta de regalo de monto de otro tipo ([KIND]) con su código corto
 * ("VC-7K3P"), que se usa como pago en Vender igual que una tarjeta (no entra a la caja ni al cierre como efectivo):
 * - si lo nuevo cuesta más, se paga solo la diferencia;
 * - si cuesta menos, lo que sobra se devuelve en efectivo ([LEFT_CASH]), queda en el mismo vale para otro día
 *   ([LEFT_VALE]) o pasa al saldo a favor del cliente ([LEFT_SALDO], solo con cliente).
 * Vence a los días de Configuración ([AppSettings.changeVoucherDays]). No se cambia por dinero salvo con
 * "Devolver el dinero" (sale de la caja como una devolución).
 */
object ChangeVouchers {
    /** El tipo del lote (giftBatch.kind) de un vale de cambio. */
    const val KIND = "CHANGE"
    /** La forma de devolver en la devolución ("Cambiar por otro producto"); así queda en la devolución. */
    const val METHOD = "Vale de cambio"
    /** Lo que se hizo con lo que sobra (giftUse.kind). */
    const val LEFT_CASH = "CASH"
    const val LEFT_VALE = "VALE"
    const val LEFT_SALDO = "SALDO"
    /** La marca de los movimientos de caja de un vale devuelto en efectivo (cashMove.ref). */
    const val CASH_REF = "vale"
    const val DEFAULT_DAYS = 30
    const val PREFIX = "VC-"

    // Sin letras que se confunden (0/O, 1/I/L), como las tarjetas de regalo.
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val BODY = 4
    private val random = SecureRandom()

    /** Un código nuevo "VC-7K3P" que no está en [taken] (se revisa también dentro de la transacción). */
    fun newCode(taken: (String) -> Boolean = { false }): String {
        while (true) {
            val code = PREFIX + (1..BODY).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
            if (!taken(code)) return code
        }
    }

    /** Lo que se escribe o se escanea: "vc 7k3p", "VC7K3P" → "VC-7K3P". */
    fun normalize(text: String): String {
        val t = text.trim().uppercase().filter { it.isLetterOrDigit() }
        return if (t.length == 2 + BODY && t.startsWith("VC")) PREFIX + t.drop(2) else text.trim().uppercase()
    }

    fun looksLikeCode(text: String) = Regex("^VC-[$ALPHABET]{$BODY}$").matches(normalize(text))

    /** Hasta cuándo vale: el final del día, [days] días después de hoy (21 dic + 30 → 20 ene). 0 = no vence. */
    fun expiresAt(now: Long, days: Int): Long? =
        if (days <= 0) null else Time.addDays(Time.startOfDay(now), days) + 86_399_000L

    fun expired(expiresAt: Long?, now: Long) = (expiresAt ?: 0) in 1 until now

    /** Lo que se paga con el vale en una venta y lo que falta o sobra. */
    data class Settle(val use: Long, val due: Long, val left: Long)

    /** El vale ([credit]) paga primero: si la venta cuesta más, falta la diferencia; si cuesta menos, sobra. */
    fun settle(total: Long, credit: Long): Settle {
        val t = total.coerceAtLeast(0); val c = credit.coerceAtLeast(0)
        val use = minOf(t, c)
        return Settle(use, t - use, c - use)
    }

    /** Las opciones para lo que sobra: el saldo a favor solo con cliente en la venta. */
    fun leftOptions(hasClient: Boolean): List<String> = listOfNotNull(LEFT_CASH, LEFT_VALE, LEFT_SALDO.takeIf { hasClient })

    /** "Forro Samsung A54 transparente" o "Forro A54 y 2 más". */
    fun itemsLabel(names: List<String>): String {
        val n = names.map { it.trim() }.filter { it.isNotBlank() }
        return when (n.size) { 0 -> ""; 1 -> n[0]; else -> "${n[0]} y ${n.size - 1} más" }
    }

    fun statusLabel(status: String, expired: Boolean): String = when {
        status == GiftCards.ACTIVE && expired -> "Vencido"
        status == GiftCards.ACTIVE -> "Activo"
        status == GiftCards.USED -> "Usado"
        status == GiftCards.VOID -> "Anulado"
        else -> GiftCards.statusLabel(status)
    }

    fun leftLabel(kind: String) = when (kind) {
        LEFT_CASH -> "Devuelto en efectivo"
        LEFT_SALDO -> "Pasó al saldo a favor"
        else -> "Usado en una venta"
    }

    /** Un principal de antes no sabe crear vales (devolvería por el banco) ni devolverlos: hay que actualizarlo. */
    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.ReturnSale -> op.refundMethod == METHOD || op.refunds.any { it.method == METHOD }
        is Op.ChangeVoucherOut -> true
        is Op.RecordSale -> op.giftPays.any { looksLikeCode(it.code) }
        else -> false
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para cambiar por otro producto con vale"
}

/** Un vale con lo que hace falta para mostrarlo, cobrarlo o imprimirlo. */
data class ChangeVoucher(
    val code: String, val amount: Long, val balance: Long, val status: String, val expiresAt: Long?,
    /** El número de la venta de la que salió (#128) y lo que se devolvió. */
    val originNumber: Long?, val items: String, val createdAt: Long, val batchId: Long, val clientId: Long? = null,
    /** Lo devolvió en esta devolución (null si sobró de un cambio). */
    val returnId: Long? = null,
) {
    fun expired(now: Long = Time.now()) = ChangeVouchers.expired(expiresAt, now)
    val usable: Boolean get() = status == GiftCards.ACTIVE && balance > 0 && !expired()
    fun statusLabel(now: Long = Time.now()) = ChangeVouchers.statusLabel(status, expired(now))
    /** "venta #128". */
    val originText: String get() = originNumber?.let { "venta #$it" } ?: "una venta"
}

/** El cambio en el carrito de Vender: el vale que paga primero ([fromReturn] = recién devuelto; si no, escaneado). */
@Serializable
data class VoucherInCart(val code: String, val balance: Long, val originNumber: Long?, val items: String, val fromReturn: Boolean, val clientId: Long? = null)
