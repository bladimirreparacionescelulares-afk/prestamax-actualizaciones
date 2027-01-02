package com.vitrinapos.data

import kotlinx.serialization.Serializable
import java.security.SecureRandom

/** Lo que se paga con una tarjeta de regalo de monto en una venta. */
@Serializable
data class GiftPay(val code: String, val amount: Long)

/**
 * Tarjetas de regalo en lote: cada una con su código único y su QR.
 *
 * - De **monto** ([AMOUNT]): se usa como forma de pago en Vender; lo que sobra queda para la próxima.
 * - De **servicio o paquete** ([PRODUCT]): al canjearla queda como paquete en la ficha del cliente.
 *
 * Las que se venden empiezan [NEW] (sin vender) y se activan al cobrarlas; las de regalo empiezan [ACTIVE].
 */
object GiftCards {
    const val AMOUNT = "AMOUNT"
    const val PRODUCT = "PRODUCT"

    const val NEW = "NEW"
    const val ACTIVE = "ACTIVE"
    const val USED = "USED"
    const val VOID = "VOID"

    const val MAX_BATCH = 500

    fun statusLabel(s: String) = when (s) { NEW -> "Sin vender"; ACTIVE -> "Activa"; USED -> "Usada"; VOID -> "Anulada"; else -> s }

    // Sin letras que se confunden (0/O, 1/I/L).
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private val random = SecureRandom()

    /** Prefijo de 3 letras a partir del nombre del lote ("Navidad 2026" → "NAV"). */
    fun prefix(name: String): String {
        val letters = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).uppercase().filter { it in 'A'..'Z' }
        return letters.take(3).padEnd(3, 'R')
    }

    /** [n] códigos nuevos "NAV-7K3P-9QX2" que no están en [taken]. */
    fun newCodes(name: String, n: Int, taken: Set<String> = emptySet()): List<String> {
        val p = prefix(name)
        val out = LinkedHashSet<String>()
        while (out.size < n) {
            val body = (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
            val code = "$p-${body.take(4)}-${body.drop(4)}"
            if (code !in taken) out += code
        }
        return out.toList()
    }

    /** Lo que se escribe o se escanea: sin espacios y en mayúsculas ("nav 7k3p 9qx2" → "NAV-7K3P-9QX2"). */
    fun normalize(text: String): String {
        val t = text.trim().uppercase().filter { it.isLetterOrDigit() }
        return if (t.length == 11) "${t.take(3)}-${t.substring(3, 7)}-${t.drop(7)}" else text.trim().uppercase()
    }

    fun looksLikeCode(text: String) = Regex("^[A-Z]{3}-[0-9A-Z]{4}-[0-9A-Z]{4}$").matches(normalize(text))
}

/** Una tarjeta con su lote (para mostrarla o canjearla). */
/** Un producto dentro de una tarjeta que regala varios (por ejemplo, 2 fundas y un cargador). */
@kotlinx.serialization.Serializable
data class GiftItem(val productId: Long, val qty: Double = 1.0)

/** Los productos de un lote: guardados como "id:cantidad;id:cantidad". */
object GiftItems {
    fun encode(items: List<GiftItem>): String = items.joinToString(";") { "${it.productId}:${if (it.qty == Math.floor(it.qty)) it.qty.toLong().toString() else it.qty.toString()}" }
    fun parse(s: String): List<GiftItem> = s.split(';').mapNotNull { part ->
        val (id, q) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        GiftItem(id.trim().toLongOrNull() ?: return@mapNotNull null, q.trim().toDoubleOrNull() ?: 1.0)
    }
    /** Los productos que entrega una tarjeta de producto (los de la lista o, en lotes viejos, el único). */
    fun of(b: com.vitrinapos.db.GiftBatch): List<GiftItem> =
        parse(b.items).ifEmpty { listOfNotNull(b.productId?.let { GiftItem(it, 1.0) }) }
    /** Para el frente de la tarjeta (poco espacio): "Cargador USB-C y 2 más". [full] es la descripción completa. */
    fun short(full: String): String {
        val parts = full.split(" + ")
        return if (parts.size <= 1) full else "${parts[0]} y ${parts.size - 1} más"
    }
    /** La descripción completa si la tarjeta lleva varios productos (va atrás de la tarjeta), o null. */
    fun contents(full: String): String? = full.takeIf { it.contains(" + ") }

    /** "Cargador USB-C + 2 × Funda A54". */
    fun describe(items: List<Pair<String, Double>>): String =
        items.joinToString(" + ") { (name, q) -> if (q == 1.0) name else "${q.fmtQty()} × $name" }
}

data class GiftCardInfo(val card: com.vitrinapos.db.GiftCard, val batch: com.vitrinapos.db.GiftBatch) {
    val expired: Boolean get() = (batch.expiresAt ?: 0) in 1 until Time.now()
    fun what(sym: String): String = if (batch.kind == GiftCards.AMOUNT) "Tarjeta de ${Money.format(batch.amount, sym)}" else batch.productName
}

/** Resumen de un lote. */
data class GiftBatchStats(val batch: com.vitrinapos.db.GiftBatch, val made: Int, val sold: Int, val used: Int, val active: Int, val pendingValue: Long)
