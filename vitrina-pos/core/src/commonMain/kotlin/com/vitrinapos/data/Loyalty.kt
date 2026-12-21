package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus

/**
 * Puntos para clientes (74): el cliente con nombre en la venta gana puntos por lo que compra y los usa para pagar.
 *
 * - Gana: 1 punto por cada [Config.perAmount] de lo que da puntos (el total de la venta sin las categorías que no dan
 *   puntos y sin lo pagado con puntos), redondeado hacia abajo; el doble en los días dobles.
 * - Usa: cada punto vale [Config.pointValue] al pagar, desde [Config.minRedeem] puntos, nunca más de lo que tiene ni del
 *   total. Pagar con puntos es una forma de pago que no entra a la caja (como el saldo a favor o las tarjetas de regalo).
 * - Vencen: si pasan [Config.expireMonths] meses sin comprar, el saldo vence (se anota al volver a usarlo). 0 = nunca.
 * - Devolver o anular la venta: lo que se usó vuelve en puntos y se quita lo ganado en proporción a lo devuelto (nunca
 *   baja de cero).
 *
 * Los sellos del lavadero (WashLoyalty) son otra cosa y no cambian.
 */
object Loyalty {
    /** La forma de pago cuando toda la venta se paga con puntos. */
    const val METHOD = "Puntos"

    const val EARNED = "GANADO"
    const val USED = "USADO"
    const val EXPIRED = "VENCIDO"
    const val ADJUSTED = "AJUSTE"
    /** Los ganados con una venta que se quitan al devolverla o anularla. */
    const val REVERSED = "QUITADO"
    /** Los usados en una venta que vuelven al devolverla o anularla. */
    const val RESTORED = "DEVUELTO"

    fun label(kind: String) = when (kind) {
        EARNED -> "Ganó"
        USED -> "Usó"
        EXPIRED -> "Vencieron"
        ADJUSTED -> "Ajuste"
        REVERSED -> "Se quitaron (devolución)"
        RESTORED -> "Le volvieron (devolución)"
        else -> kind
    }

    /** Motivos rápidos del ajuste a mano. */
    val adjustReasons = listOf("Compensación", "Error en una venta", "Regalo", "Promoción")

    const val OFFLINE_TEXT = "Sin conexión no se pueden usar puntos. Quítalos del cobro o espera a que vuelva el internet."

    /**
     * La configuración (Configuración → Puntos para clientes). Montos en centavos.
     * [doubleDays]: días de la semana con puntos dobles (1 = lunes … 7 = domingo).
     */
    data class Config(
        val on: Boolean = false,
        val perAmount: Long = 10_000,
        val pointValue: Long = 100,
        val minRedeem: Long = 200,
        val expireMonths: Int = 12,
        val excluded: Set<Long> = emptySet(),
        val doubleDays: Set<Int> = emptySet(),
        val whatsapp: Boolean = false,
    )

    /** "on=1;per=10000;val=100;min=200;exp=12;cats=3,5;dbl=3;wa=1". Lo que falta o no se entiende queda como viene. */
    fun parse(text: String): Config {
        val d = Config()
        if (text.isBlank()) return d
        val m = text.split(';').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        fun ids(k: String) = m[k].orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
        return Config(
            on = m["on"] == "1",
            perAmount = m["per"]?.toLongOrNull()?.takeIf { it > 0 } ?: d.perAmount,
            pointValue = m["val"]?.toLongOrNull()?.takeIf { it > 0 } ?: d.pointValue,
            minRedeem = m["min"]?.toLongOrNull()?.coerceAtLeast(0) ?: d.minRedeem,
            expireMonths = m["exp"]?.toIntOrNull()?.coerceIn(0, 120) ?: d.expireMonths,
            excluded = ids("cats"),
            doubleDays = ids("dbl").map { it.toInt() }.filter { it in 1..7 }.toSet(),
            whatsapp = m["wa"] == "1",
        )
    }

    fun encode(c: Config): String = listOf(
        "on=${if (c.on) 1 else 0}", "per=${c.perAmount}", "val=${c.pointValue}", "min=${c.minRedeem}", "exp=${c.expireMonths}",
        "cats=${c.excluded.sorted().joinToString(",")}", "dbl=${c.doubleDays.sorted().joinToString(",")}", "wa=${if (c.whatsapp) 1 else 0}",
    ).joinToString(";")

    fun of(s: AppSettings): Config = parse(s.loyalty)

    /** Revisa la configuración antes de guardarla (null = está bien). */
    fun problem(c: Config): String? = when {
        c.perAmount <= 0 -> "Escribe cada cuánto se gana un punto"
        c.pointValue <= 0 -> "Escribe cuánto vale cada punto"
        c.pointValue > c.perAmount -> "Un punto no puede valer más de lo que hay que comprar para ganarlo"
        c.expireMonths !in 0..120 -> "Los meses para vencer van de 0 (nunca) a 120"
        else -> null
    }

    // ---------------- Ganar ----------------

    /**
     * Lo que da puntos en una venta: el [total] sin la parte de las líneas que no dan puntos (en proporción, así el
     * descuento y el ITBIS se reparten igual) y sin lo pagado con puntos. [lines]: (monto de la línea, ¿no da puntos?).
     */
    fun eligible(total: Long, lines: List<Pair<Long, Boolean>>, pointsPaid: Long = 0): Long {
        val gross = lines.sumOf { it.first }
        if (total <= 0 || gross <= 0) return 0
        val out = lines.filter { it.second }.sumOf { it.first }
        val base = if (out == 0L) total else Math.round(total.toDouble() * (gross - out) / gross)
        return (base - pointsPaid.coerceAtLeast(0)).coerceAtLeast(0)
    }

    /** ¿[at] cae en un día doble? */
    fun isDouble(c: Config, at: Long): Boolean = c.doubleDays.isNotEmpty() && Time.local(at).dayOfWeek.isoDayNumber in c.doubleDays

    /** Los puntos que gana con [eligible] el día [at]: hacia abajo y el doble en los días dobles. */
    fun earn(c: Config, eligible: Long, at: Long): Long {
        if (c.perAmount <= 0 || eligible <= 0) return 0
        return (eligible / c.perAmount) * (if (isDouble(c, at)) 2 else 1)
    }

    // ---------------- Usar ----------------

    /** Lo que valen [points] al pagar (centavos). */
    fun value(c: Config, points: Long): Long = points.coerceAtLeast(0) * c.pointValue

    /** Los puntos que puede usar: lo que tiene, sin pasar lo que falta por pagar ([left], centavos). */
    fun maxUsable(c: Config, balance: Long, left: Long): Long {
        if (c.pointValue <= 0 || balance <= 0 || left <= 0) return 0
        return minOf(balance, left / c.pointValue)
    }

    /** Por qué no se pueden usar [points] (null = se puede). [left]: lo que falta por pagar. */
    fun redeemProblem(c: Config, points: Long, balance: Long, left: Long, sym: String = "RD$"): String? = when {
        points <= 0 -> null
        !c.on -> "Los puntos para clientes están apagados"
        points > balance -> "Solo tiene ${fmt(balance)} puntos"
        points < c.minRedeem -> "Los puntos se usan desde ${fmt(c.minRedeem)}"
        value(c, points) > left -> "Los puntos pagan más que lo que falta (${Money.format(left, sym)})"
        else -> null
    }

    // ---------------- Vencer ----------------

    /** Cuándo vencen los puntos de quien compró por última vez en [lastActivity] (null = no vencen). */
    fun expiresAt(c: Config, lastActivity: Long): Long? {
        if (c.expireMonths <= 0 || lastActivity <= 0) return null
        val local = Time.local(lastActivity)
        return Time.startOfDay(local.date.plus(DatePeriod(months = c.expireMonths))) + (lastActivity - Time.startOfDay(lastActivity))
    }

    /** ¿Se le vencieron los puntos? (tiene, y pasaron los meses sin comprar). */
    fun expired(c: Config, balance: Long, lastActivity: Long, now: Long): Boolean =
        balance > 0 && expiresAt(c, lastActivity)?.let { now >= it } == true

    /** Lo que tiene de verdad ahora: 0 si se le vencieron. */
    fun effective(c: Config, balance: Long, lastActivity: Long, now: Long): Long = if (expired(c, balance, lastActivity, now)) 0 else balance.coerceAtLeast(0)

    // ---------------- Devolver y anular ----------------

    /**
     * Los ganados que se quitan al devolver: en proporción a lo devuelto hasta ahora ([returnedBefore] + [returnedNow] de
     * [saleTotal]), menos lo ya quitado. Devuelta toda la venta, se quita todo lo que quedaba.
     */
    fun reversal(earned: Long, alreadyReversed: Long, saleTotal: Long, returnedBefore: Long, returnedNow: Long): Long {
        val left = earned - alreadyReversed
        if (left <= 0 || returnedNow <= 0) return 0
        if (saleTotal <= 0 || returnedBefore + returnedNow >= saleTotal) return left
        val target = Math.round(earned.toDouble() * (returnedBefore + returnedNow) / saleTotal)
        return (target - alreadyReversed).coerceIn(0, left)
    }

    /**
     * Al devolver una venta pagada (en parte) con puntos: lo pagado con puntos vuelve primero en puntos; solo el resto se
     * devuelve con la forma elegida. Devuelve (dinero que vuelve como puntos, el resto). [paidLeft]: lo pagado con puntos
     * que todavía no ha vuelto.
     */
    fun returnSplit(paidLeft: Long, refund: Long): Pair<Long, Long> {
        val back = minOf(paidLeft.coerceAtLeast(0), refund.coerceAtLeast(0))
        return back to (refund - back)
    }

    /** Los puntos que valen [money] con lo que se usó en la venta ([usedPoints] por [usedMoney]). */
    fun pointsFor(usedPoints: Long, usedMoney: Long, money: Long): Long {
        if (usedMoney <= 0 || usedPoints <= 0 || money <= 0) return 0
        return Math.round(usedPoints.toDouble() * money / usedMoney).coerceIn(0, usedPoints)
    }

    // ---------------- Textos ----------------

    /** 1240 → "1,240". */
    fun fmt(points: Long): String = Money.whole(points * 100, "")

    /** "Así queda: por cada RD$1,000 que compre, el cliente gana 10 puntos = RD$10 (1 %)." */
    fun summary(c: Config, sym: String): String {
        if (c.perAmount <= 0 || c.pointValue <= 0) return ""
        val base = c.perAmount * 10
        val pts = base / c.perAmount
        val worth = value(c, pts)
        val pct = worth * 100.0 / base
        val pctText = if (pct == Math.floor(pct)) pct.toLong().toString() else String.format(java.util.Locale.US, "%.1f", pct)
        return "Así queda: por cada ${Money.whole(base, sym)} que compre, el cliente gana ${fmt(pts)} puntos = ${Money.whole(worth, sym)} ($pctText %)."
    }

    private val dayNames = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábados", "domingos")
    val dayLetters = listOf("L", "M", "Mi", "J", "V", "S", "D")

    /** "Los miércoles se gana el doble de puntos." (o "Los lunes y los viernes …"). Vacío sin días dobles. */
    fun doubleText(days: Set<Int>): String {
        val names = days.filter { it in 1..7 }.sorted().map { "los " + dayNames[it - 1] }
        if (names.isEmpty()) return "Ningún día: siempre se gana igual."
        val list = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " y " + names.last()
        return list.replaceFirstChar { it.uppercase() } + " se gana el doble de puntos."
    }

    /** El WhatsApp después de la venta: "Ganaste 35 puntos en Súper La Esquina. Tienes 1,275 (RD$1,275)." */
    fun whatsappText(c: Config, business: String, earned: Long, used: Long, balance: Long, sym: String): String {
        val parts = mutableListOf<String>()
        if (earned > 0) parts += "Ganaste ${fmt(earned)} puntos en $business."
        if (used > 0) parts += "Usaste ${fmt(used)} puntos" + if (earned > 0) "." else " en $business."
        parts += "Tienes ${fmt(balance)} (${Money.whole(value(c, balance), sym)})."
        return parts.joinToString(" ")
    }

    /** Lo de los puntos en una venta (para el ticket y el WhatsApp). [balance]: lo que le quedó después de la venta. */
    data class SaleInfo(val client: String, val earned: Long, val used: Long, val usedMoney: Long, val balance: Long, val balanceMoney: Long)

    /** Lo que se ve en el ticket debajo del pago. */
    fun ticketLines(p: SaleInfo, sym: String = "RD$"): List<String> = listOfNotNull(
        p.client.takeIf { it.isNotBlank() }?.let { "Cliente: $it" },
        listOfNotNull(if (p.earned > 0) "Ganó ${fmt(p.earned)} puntos" else null, if (p.used > 0) "Usó ${fmt(p.used)}" else null)
            .joinToString(" · ").takeIf { it.isNotBlank() },
        "Tiene ${fmt(p.balance)} puntos (${Money.whole(p.balanceMoney, sym)})",
    )

    // ---------------- Red ----------------

    /** Un principal de antes no conoce los puntos: los ajustes y las ventas pagadas con puntos esperan a que lo actualicen. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.AdjustPoints || (op is Op.RecordSale && op.pointsUsed > 0)

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar los puntos para clientes"
}
