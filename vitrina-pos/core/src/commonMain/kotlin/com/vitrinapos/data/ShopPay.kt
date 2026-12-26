package com.vitrinapos.data

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Vitrina Pedidos, fase 3 (83): las cuentas sin base de datos del directorio de negocios, de "Tarjeta ahora", de los puntos
 * y del fiao en la app, y del vínculo de la cuenta del cliente con su ficha en el negocio. Lo usan la nube, el núcleo
 * (al pedir y al cobrar el pedido) y las pantallas.
 */
object ShopPay {
    // ---------------- El directorio ----------------

    const val COLMADO = "COLMADO"
    const val SUPER = "SUPER"
    const val HARDWARE = "HARDWARE"
    const val PHARMACY = "PHARMACY"
    const val BAKERY = "BAKERY"
    /** Las categorías del directorio, en el orden de las fichas de Inicio. */
    val categories = listOf(COLMADO, SUPER, HARDWARE, PHARMACY, BAKERY)

    fun categoryLabel(c: String) = when (c) {
        COLMADO -> "Colmados"; SUPER -> "Súper"; HARDWARE -> "Ferreterías"; PHARMACY -> "Farmacias"; BAKERY -> "Panaderías"; else -> ""
    }
    fun categoryEmoji(c: String) = when (c) { COLMADO -> "🏪"; SUPER -> "🛒"; HARDWARE -> "🔩"; PHARMACY -> "💊"; BAKERY -> "🥖"; else -> "🏬" }
    /** El nombre de una sola tienda de la categoría ("Colmado", "Supermercado"…), para la tarjeta. */
    fun kindLabel(c: String) = when (c) {
        COLMADO -> "Colmado"; SUPER -> "Supermercado"; HARDWARE -> "Ferretería"; PHARMACY -> "Farmacia"; BAKERY -> "Panadería"; else -> ""
    }

    /** La categoría del negocio: la que eligió el dueño o la de su tipo de negocio (null = no cae en ninguna ficha). */
    fun category(c: ShopConfig, businessType: String): String? =
        c.category.takeIf { it in categories } ?: when (businessType) {
            "COLMADO" -> COLMADO; "SUPER" -> SUPER; "HARDWARE" -> HARDWARE; "PHARMACY" -> PHARMACY; else -> null
        }

    /** Las fichas donde sale: su categoría y Panaderías si es panadería (lo marcó o tiene recetas). */
    fun categoriesOf(c: ShopConfig, businessType: String, hasRecipes: Boolean): Set<String> =
        setOfNotNull(category(c, businessType), BAKERY.takeIf { c.bakery || hasRecipes })

    /** El texto para comparar: minúsculas, sin acentos ni signos y con un solo espacio ("Los  Minas, Este" → "los minas este"). */
    fun norm(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase()) sb.append(
            when (ch) {
                'á', 'à', 'ä', 'â' -> 'a'; 'é', 'è', 'ë', 'ê' -> 'e'; 'í', 'ì', 'ï', 'î' -> 'i'; 'ó', 'ò', 'ö', 'ô' -> 'o'
                'ú', 'ù', 'ü', 'û' -> 'u'; 'ñ' -> 'n'; else -> if (ch.isLetterOrDigit()) ch else ' '
            },
        )
        return sb.toString().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    /**
     * La zona de entrega del negocio que cubre el sector del cliente (null = no le lleva). Se compara el texto sin acentos:
     * igual, o una contiene a la otra por palabras completas ("Los Mina Norte" entra en "Los Mina").
     */
    fun zoneFor(sector: String, zones: List<String>): String? {
        val s = norm(sector)
        if (s.isEmpty()) return null
        zones.firstOrNull { norm(it) == s }?.let { return it }
        fun within(a: String, b: String) = " $b ".contains(" $a ")
        return zones.firstOrNull { z -> val n = norm(z); n.isNotEmpty() && (within(n, s) || within(s, n)) }
    }

    /** La distancia en metros entre dos puntos (fórmula del haversine). */
    fun meters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }

    /** "a 300 m", "a 1.2 km", "a 12 km". */
    fun distanceText(m: Double): String = when {
        m < 1000 -> "a ${(Math.round(m / 50.0) * 50).coerceAtLeast(50)} m"
        m < 10_000 -> "a ${Math.round(m / 100.0) / 10.0} km".replace(".0 km", " km")
        else -> "a ${Math.round(m / 1000.0)} km"
    }

    /** Un negocio del directorio tal como lo guarda la nube (sin nada de los clientes). */
    data class Listing(
        val businessId: Long, val slug: String, val name: String, val categories: Set<String>, val sector: String, val zones: List<String>,
        val lat: Double?, val lng: Double?,
    )

    /**
     * Si el negocio sale con estos filtros: [category] (vacío = todas), [query] en su nombre, su sector o sus zonas (o
     * [productHit]: uno de sus productos se llama así), [openNow] y [open] (su horario), [sector] del cliente (solo los que le llevan).
     */
    fun matches(l: Listing, category: String, query: String, open: Boolean, openNow: Boolean, sector: String, productHit: Boolean): Boolean {
        if (category.isNotEmpty() && category !in l.categories) return false
        if (openNow && !open) return false
        if (sector.isNotBlank() && zoneFor(sector, l.zones) == null && !(l.zones.isEmpty() && norm(l.sector) == norm(sector))) return false
        val q = norm(query)
        if (q.isNotEmpty() && !productHit && listOf(l.name, l.sector, l.slug.replace('-', ' ')).none { norm(it).contains(q) } && l.zones.none { norm(it).contains(q) }) return false
        return true
    }

    // ---------------- Tarjeta ahora ----------------

    /** Lo que dice la app cuando el carrito lleva algo que se pesa (el total cambia al pesar: se paga al recibir). */
    const val WEIGHED_TEXT = "Tu carrito lleva productos que se pesan: el total cambia al pesarlos, así que se paga al recibir."

    /** Minutos que espera un pedido con "Tarjeta ahora" a que el cliente pague (después se cae y nunca llega al tablero). */
    const val PENDING_MINUTES = 30L

    /** La pasarela con que cobra "Tarjeta ahora" (null = no se ofrece): la elegida o la primera de tarjeta que esté lista. */
    fun cardProvider(c: ShopConfig, s: AppSettings): String? {
        if (!c.cardNow) return null
        val pick = c.cardProvider.takeIf { it in Payments.cardProviders && Payments.ready(s, it) }
        return pick ?: listOf(Payments.AZUL, Payments.CARDNET).firstOrNull { Payments.ready(s, it) } ?: Payments.PRACTICE.takeIf { Payments.ready(s, it) }
    }

    /** Por qué no se puede pagar con "Tarjeta ahora" (null = se puede). */
    fun cardNowProblem(c: ShopConfig, s: AppSettings, weighed: Boolean): String? = when {
        cardProvider(c, s) == null -> "Este negocio no está cobrando con tarjeta en la app ahora"
        weighed -> WEIGHED_TEXT
        else -> null
    }

    // ---------------- Puntos ----------------

    /** Lo que puede usar en la app: lo que tiene menos lo apartado en sus otros pedidos abiertos. */
    fun available(balance: Long, reserved: Long): Long = (balance - reserved).coerceAtLeast(0)

    /**
     * Los puntos que aparta al pedir "Usar mis puntos": todos los que tiene disponibles sin pasar lo que cuesta el pedido
     * ([total]). 0 si los puntos están apagados o no llega al mínimo.
     */
    fun pointsToUse(cfg: Loyalty.Config, available: Long, total: Long): Long {
        if (!cfg.on) return 0
        val pts = Loyalty.maxUsable(cfg, available, total)
        return if (pts < cfg.minRedeem || pts <= 0) 0 else pts
    }

    /** Por qué no puede usar [points] (null = puede). */
    fun pointsProblem(cfg: Loyalty.Config, points: Long, available: Long, total: Long, sym: String): String? = when {
        points <= 0 -> null
        !cfg.on -> "Este negocio no tiene puntos para clientes"
        points > available -> "Solo tienes ${Loyalty.fmt(available)} puntos disponibles"
        points < cfg.minRedeem -> "Los puntos se usan desde ${Loyalty.fmt(cfg.minRedeem)}"
        Loyalty.value(cfg, points) > total -> "Los puntos pagan más que el pedido (${Money.whole(total, sym)})"
        else -> null
    }

    /**
     * "⭐ Ganarás N puntos" en el carrito: lo mismo que gana en la caja (sin las categorías que no dan puntos, sin lo pagado
     * con puntos y el doble en los días dobles). [lines]: (monto, ¿no da puntos?) de los productos; el envío no da puntos.
     */
    fun earnPreview(cfg: Loyalty.Config, productsTotal: Long, lines: List<Pair<Long, Boolean>>, pointsMoney: Long, at: Long): Long {
        if (!cfg.on) return 0
        return Loyalty.earn(cfg, Loyalty.eligible(productsTotal, lines, pointsMoney), at)
    }

    /**
     * Al cobrar el pedido, los puntos apartados que se usan de verdad: los apartados, sin pasar lo que tiene ahora ni lo que
     * cuesta el pedido (pudo bajar al pesar). Si no llega al mínimo, ninguno (el mensajero cobra todo).
     */
    fun pointsAtCharge(cfg: Loyalty.Config, reserved: Long, balance: Long, total: Long): Long {
        if (!cfg.on || reserved <= 0) return 0
        val pts = minOf(reserved, balance, if (cfg.pointValue > 0) total / cfg.pointValue else 0)
        return if (pts < cfg.minRedeem || pts <= 0) 0 else pts
    }

    /** Lo que queda por cobrar en la puerta: el total menos lo pagado con tarjeta en la app y con puntos. */
    data class Split(val total: Long, val prepaid: Long, val pointsMoney: Long) {
        val due: Long get() = (total - prepaid - pointsMoney).coerceAtLeast(0)
        /** Pagó de más con tarjeta (el pedido bajó después de pagar): se devuelve la diferencia. */
        val over: Long get() = (prepaid + pointsMoney - total).coerceAtLeast(0)
    }

    // ---------------- Fiao ----------------

    /** Por qué no puede pedir fiao (null = puede): solo con su cuenta vinculada a un cliente con crédito y dentro del límite. */
    fun creditProblem(linked: Boolean, creditLimit: Long, owed: Long, total: Long, sym: String): String? = when {
        !linked -> "Para pedir fiao tu cuenta tiene que estar vinculada con el negocio. Pídeselo al negocio."
        creditLimit <= 0 -> "Este negocio no te tiene fiao aprobado"
        owed + total > creditLimit -> "Tu fiao disponible es ${Money.whole((creditLimit - owed).coerceAtLeast(0), sym)}: el pedido pasa tu límite"
        else -> null
    }

    // ---------------- El vínculo de la cuenta con el cliente ----------------

    /** Un cliente del negocio para buscar con quién se vincula la cuenta. */
    data class ClientRef(val id: Long, val name: String, val phone: String, val email: String)

    /**
     * El cliente con que la nube vincula la cuenta sola: el único cliente con el mismo correo (confirmado). Por teléfono no
     * (el teléfono de la cuenta no se confirma): ese lo propone y lo confirma el negocio ([suggest]).
     */
    fun autoLink(email: String, emailVerified: Boolean, clients: List<ClientRef>): ClientRef? {
        val e = email.trim().lowercase()
        if (!emailVerified || e.isEmpty()) return null
        return clients.filter { it.email.trim().lowercase() == e }.singleOrNull()
    }

    /** Los clientes que podrían ser esa cuenta (mismo correo o mismo teléfono), para que el negocio confirme el vínculo. */
    fun suggest(email: String, phone: String, clients: List<ClientRef>): List<ClientRef> {
        val e = email.trim().lowercase()
        val k = Shop.phoneKey(phone)
        return clients.filter { (e.isNotEmpty() && it.email.trim().lowercase() == e) || (k.length >= 10 && Shop.phoneKey(it.phone) == k) }.take(5)
    }

    /** "María Pérez · 809-555-0142 · maria@correo.com ✓" (la cuenta vinculada, como la ve el negocio). */
    fun accountText(name: String, phone: String, email: String, verified: Boolean): String =
        listOf(name, phone, email.takeIf { it.isNotBlank() }?.let { if (verified) "$it ✓" else it }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
}
