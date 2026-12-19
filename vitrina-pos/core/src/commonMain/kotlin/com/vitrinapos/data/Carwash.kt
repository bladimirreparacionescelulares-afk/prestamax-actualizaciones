package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Lavadero de vehículos (módulo extra): tipos de vehículo, precios por tamaño y las etapas de un turno. */
enum class VehicleType(val label: String, val icon: String) {
    MOTO("Motor", "🏍️"),
    CARRO("Carro", "🚗"),
    YIPETA("Yipeta", "🚙"),
    CAMIONETA("Camioneta", "🛻"),
    CAMION("Camión", "🚚");

    companion object {
        fun of(name: String) = entries.firstOrNull { it.name == name } ?: CARRO
    }
}

/** Etapas de un turno: en cola → lavando → detalles → listo → entregado (o cancelado). */
object WashStatus {
    const val QUEUE = "QUEUE"
    const val WASHING = "WASHING"
    const val DETAIL = "DETAIL"
    const val READY = "READY"
    const val DELIVERED = "DELIVERED"
    const val CANCELLED = "CANCELLED"

    val flow = listOf(QUEUE, WASHING, DETAIL, READY, DELIVERED)
    val open = setOf(QUEUE, WASHING, DETAIL, READY)

    fun label(s: String) = when (s) {
        QUEUE -> "En cola"; WASHING -> "Lavando"; DETAIL -> "Secado y detalles"; READY -> "Listo para entregar"
        DELIVERED -> "Entregado"; CANCELLED -> "Cancelado"; else -> s
    }

    /** La etapa que sigue (para el botón "Pasar a…"). */
    fun next(s: String): String? = flow.getOrNull(flow.indexOf(s) + 1)?.takeIf { s in open }
}

/** Insumo que gasta un servicio en cada lavado (shampoo, cera…): el producto y cuánto. */
@Serializable
data class WashSupply(val productId: Long, val qty: Double)

/** Precio de un servicio de lavado según el tamaño del vehículo, cuánto tarda (minutos) y los insumos que gasta. */
@Serializable
data class WashPrices(val prices: Map<String, Long> = emptyMap(), val minutes: Int = 0, val supplies: List<WashSupply> = emptyList()) {
    /** El precio para este tipo de vehículo (o el del producto si no tiene uno propio). */
    fun priceFor(type: VehicleType, base: Long): Long = prices[type.name]?.takeIf { it > 0 } ?: base

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun parse(s: String): WashPrices? = if (s.isBlank()) null else runCatching { json.decodeFromString(serializer(), s) }.getOrNull()
        fun encode(w: WashPrices): String = json.encodeToString(serializer(), w)
    }
}

/** Un servicio dentro de un turno (con el precio que tenía al tomar el turno). */
@Serializable
data class WashItem(
    val productId: Long? = null, val name: String, val price: Long, val minutes: Int = 0, val qty: Double = 1.0,
    /** Precio normal cuando sale gratis (membresía o sellos): la comisión del lavador se calcula con este. */
    val listPrice: Long? = null,
)

/**
 * Plan del lavadero que se vende por adelantado (va en el producto): membresía mensual o paquete de lavados.
 * [washes]: lavados al mes (o del paquete); 0 = ilimitados. [services]: los servicios que cubre. [sizes]: tamaños (vacío = todos).
 * [plates]: placas por socio. [perDay]: máximo por día (0 = sin máximo). [rollover]: lo que sobra pasa al otro mes. [days]: vigencia del paquete.
 */
@Serializable
data class WashPlan(
    val monthly: Boolean = true, val washes: Int = 4, val services: List<Long> = emptyList(), val sizes: List<String> = emptyList(),
    val plates: Int = 1, val perDay: Int = 1, val rollover: Boolean = false, val days: Int = 180,
) {
    fun covers(type: VehicleType) = sizes.isEmpty() || type.name in sizes

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun parse(s: String): WashPlan? = if (s.isBlank()) null else runCatching { json.decodeFromString(serializer(), s) }.getOrNull()
        fun encode(p: WashPlan): String = json.encodeToString(serializer(), p)
    }
}

/** Venta de un plan: para qué placas, y si renueva a un socio que ya existe. */
@Serializable
data class WashPlanSale(val productId: Long, val plates: List<String>, val memberId: Long? = null)

object WashMembers {
    /** Código del carnet: "S-7K3P" (sin letras que se confunden). */
    fun newCode(taken: (String) -> Boolean): String {
        val alphabet = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        val r = java.security.SecureRandom()
        while (true) {
            val c = "S-" + (1..4).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
            if (!taken(c)) return c
        }
    }

    private val codeRe = Regex("(?i)\\bS-?([2-9A-HJ-NP-Z]{4})\\b")

    /** El código de carnet dentro de lo escaneado: "S-7K3P" solo o dentro del enlace del carnet. */
    fun codeIn(text: String): String? = codeRe.find(text.substringBefore('?'))?.groupValues?.get(1)?.uppercase()?.let { "S-$it" }

    /** Mensaje de renovación con sus datos ({nombre}, {plan}, {negocio}, {placa}, {fecha}, {precio}, {enlace}). */
    fun renewMessage(template: String, name: String, plan: String, business: String, plate: String, date: String, price: String, link: String): String =
        template.ifBlank { DEFAULT_RENEW }.replace("{nombre}", name).replace("{plan}", plan).replace("{negocio}", business).replace("{placa}", plate)
            .replace("{fecha}", date).replace("{precio}", price).replace("{enlace}", link).replace(Regex("\\n{3,}"), "\n\n").trim()

    const val DEFAULT_RENEW = "Hola {nombre} 👋, tu membresía {plan} de {negocio} para el vehículo {placa} vence el {fecha}.\n\n" +
        "Renuévala por {precio} y sigue disfrutando tus lavados. ¡Te esperamos! 🚗✨\n\n{enlace}"

    const val ACTIVE = "ACTIVE"
    const val CANCELLED = "CANCELLED"

    /** "OK" al día, "SOON" renueva en 3 días o menos, "EXPIRED" vencida, "CANCELLED". */
    fun state(m: com.vitrinapos.db.WashMember, now: Long): String = when {
        m.status == CANCELLED -> CANCELLED
        m.paidUntil < now -> "EXPIRED"
        m.monthly == 1L && m.paidUntil - now <= 3 * 86_400_000L -> "SOON"
        m.monthly == 0L && m.washes > 0 && m.used >= m.washes -> "EXPIRED"
        else -> "OK"
    }

    /** Lavados que le quedan (null = ilimitados). */
    fun left(m: com.vitrinapos.db.WashMember): Int? = if (m.washes <= 0) null else (m.washes - m.used).toInt().coerceAtLeast(0)

    fun platesOf(m: com.vitrinapos.db.WashMember) = m.plates.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

object WashItems {
    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(WashItem.serializer())
    fun parse(s: String): List<WashItem> = if (s.isBlank()) emptyList() else runCatching { json.decodeFromString(list, s) }.getOrDefault(emptyList())
    fun encode(items: List<WashItem>): String = json.encodeToString(list, items)
}

/** Lo de un lavador en un período: para pagarle su comisión y sus propinas. */
data class WasherPay(
    val name: String, val pct: Int, val washes: Int, val services: Long, val commission: Long, val tips: Long, val avgMinutes: Int,
    val tickets: List<com.vitrinapos.db.WashTicket>,
) {
    val toPay get() = commission + tips
}

object Washes {
    /** "L-034" para el ticket y la pantalla. */
    fun turn(number: Long) = "L-" + number.toString().padStart(3, '0')

    /** Código del ticket para el código de barras: "L034-7K3P" (el turno y 4 letras al azar, sin letras que se confunden). */
    fun newCode(number: Long, taken: (String) -> Boolean): String {
        val alphabet = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        val r = java.security.SecureRandom()
        while (true) {
            val c = "L" + number.toString().padStart(3, '0') + "-" + (1..4).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
            if (!taken(c)) return c
        }
    }

    /** Placa limpia: mayúsculas, sin espacios ni guiones ("a 123-456" → "A123456"). */
    fun plate(s: String) = s.uppercase().filter { it.isLetterOrDigit() }.take(12)

    /** ¿Lo que se escaneó o escribió parece el código de un ticket de lavadero? */
    fun looksLikeCode(s: String) = Regex("^L\\d{3,}-[0-9A-Z]{4}$").matches(s.trim().uppercase())

    /** Día del turno (los números empiezan de nuevo cada día). */
    fun day(ms: Long) = Time.local(ms).date.toString()

    /** Minutos que le faltan a un vehículo que se está lavando (0 si ya pasó el tiempo calculado). */
    fun remaining(minutes: Long, startedAt: Long?, now: Long): Int =
        if (startedAt == null) minutes.toInt() else (minutes - (now - startedAt) / 60_000).coerceAtLeast(0).toInt()

    /**
     * Espera aproximada (minutos) de cada turno en cola, en orden, y la de uno nuevo al final:
     * lo que les falta a los que se están lavando más los de la cola, repartido entre las bahías.
     * [open]: (estado, minutos, empezó) de los turnos abiertos en el orden en que llegaron.
     */
    fun waits(open: List<Triple<String, Long, Long?>>, bays: Int, now: Long): Pair<List<Int>, Int> {
        val b = bays.coerceAtLeast(1)
        val busy = open.filter { it.first == WashStatus.WASHING || it.first == WashStatus.DETAIL }
            .sumOf { remaining(it.second.coerceAtLeast(10), it.third, now) }
        var acc = busy
        val list = open.filter { it.first == WashStatus.QUEUE }.map { q ->
            val w = acc / b
            acc += q.second.toInt().coerceAtLeast(10)
            w
        }
        return list to acc / b
    }

    /**
     * Sellos de fidelidad de una placa: [history] son sus turnos (cualquier orden). Cuenta los lavados terminados después
     * del último que salió gratis. Con [every] = 10, al tener 9 el próximo es gratis.
     */
    fun stamps(history: List<com.vitrinapos.db.WashTicket>, every: Int): Int {
        if (every <= 0) return 0
        val sorted = history.sortedBy { it.createdAt }
        val lastReward = sorted.indexOfLast { it.reward == 1L }
        return sorted.drop(lastReward + 1).count { it.status == WashStatus.READY || it.status == WashStatus.DELIVERED }
    }

    fun rewardDue(history: List<com.vitrinapos.db.WashTicket>, every: Int) = every > 0 && stamps(history, every) >= every - 1

    /** La placa para la pantalla de la TV: solo el principio y el final ("A123456" → "A12•••6"). */
    fun maskPlate(p: String): String = if (p.length <= 4) p else p.take(3) + "•••" + p.takeLast(1)

    /** Clave nueva para el enlace de la pantalla de turnos. */
    fun newScreenKey(): String {
        val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"
        val r = java.security.SecureRandom()
        return (1..20).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
    }

    /** Colores para elegir rápido (nombre y color en pantalla). */
    val colors = listOf(
        "Blanco" to 0xFFFFFFFF, "Negro" to 0xFF111111, "Gris" to 0xFF9AA3A8, "Plateado" to 0xFFC9CED2, "Rojo" to 0xFFC62828,
        "Azul" to 0xFF1E4FA8, "Verde" to 0xFF2E7D32, "Beige" to 0xFFC9A66B, "Amarillo" to 0xFFF2C21B, "Vino" to 0xFF6D1A2B,
    )
}

/** Reporte de membresías del lavadero. */
data class WashMembersReport(
    val income: Long,
    val plans: List<Plan>,
    val active: Int,
    val newMembers: Int,
    val renewed: Int,
    val notRenewed: List<com.vitrinapos.db.WashMember>,
    val washesUsed: Int,
    /** Lo que habrían costado los lavados cubiertos a precio normal. */
    val coveredValue: Long,
    /** Lavados que les quedan a los socios al día. */
    val pending: Int,
) {
    data class Plan(val name: String, val count: Int, val amount: Long)
}
