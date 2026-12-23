package com.vitrinapos.data

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Un producto del combo y cuántos lleva ("2 panes"). */
@Serializable
data class ComboItem(val productId: Long, val qty: Int = 1)

/**
 * Una promoción tal como se escribe en "Nueva promoción" (y como viaja en la operación). [id] null = nueva.
 * Montos en centavos; [pct] en por ciento entero. Las fechas "2026-12-31" (vacío = sin fecha); [days] los días de la
 * semana (bit 0 = lunes … bit 6 = domingo; 0 = todos); [fromMin]/[toMin] el horario en minutos del día (-1 = todo el día).
 */
@Serializable
data class PromoDraft(
    val id: Long? = null,
    val name: String,
    val kind: String,
    /** Lleva X paga Y, la segunda a % y por horario: los productos que cuentan (cualquier mezcla). */
    val productIds: List<Long> = emptyList(),
    /** Combo: los productos con cuántos lleva cada uno. */
    val items: List<ComboItem> = emptyList(),
    /** % a una categoría, por horario o cupón de una categoría (null = toda la venta, en el cupón). */
    val categoryId: Long? = null,
    val buy: Int = 0,
    val pay: Int = 0,
    val pct: Int = 0,
    /** Combo: el precio del combo. Cupón: lo que rebaja en RD$ (si no es por ciento). */
    val amount: Long = 0,
    val code: String = "",
    val oncePerClient: Boolean = false,
    /** Cupón: cuántas veces se puede usar en total (0 = sin límite). */
    val maxUses: Int = 0,
    /** Cuántas veces por cliente (ventas con nombre; 0 = sin límite). */
    val maxPerClient: Int = 0,
    /** Cuántas veces en una misma venta (grupos, combos, pares o unidades; 0 = sin límite). */
    val maxPerSale: Int = 0,
    val startOn: String = "",
    val endOn: String = "",
    val days: Int = 0,
    val fromMin: Int = -1,
    val toMin: Int = -1,
)

/** Lo que una promoción le rebajó a una línea de la venta (va en la línea al cobrar). */
@Serializable
data class PromoCut(val id: Long, val cut: Long)

/**
 * Promociones en la línea de la venta: el letrero del ticket ("Promo lleva 3 paga 2", "Combo desayuno", "Cupón
 * BIENVENIDO") y lo que rebajó cada promoción. La línea ya trae el precio rebajado y el normal en listPrice.
 */
@Serializable
data class PromoTag(val label: String, val cuts: List<PromoCut> = emptyList())

/**
 * Promociones de supermercado (74): lleva X paga Y, combo a precio fijo, % a una categoría, la segunda a %, cupón y por
 * horario. La caja las aplica sola mientras se agregan productos; todo el cálculo está aquí (sin base de datos ni pantallas).
 *
 * Reglas (las mismas en la guía, 4.15):
 * - Cada unidad recibe a lo sumo UNA promoción automática (no se suman dos en la misma unidad). Si varias se pueden
 *   aplicar, se aplica primero la que más le ahorra al cliente, después la siguiente con lo que quede, y así.
 * - Oferta o descuento del producto (Offers): una promoción por ciento (categoría, horario, la segunda) se calcula sobre el
 *   precio normal y solo se usa si deja la unidad más barata que la oferta; si no, se queda la oferta. En "lleva X paga Y"
 *   y en el combo se cuenta lo que se cobra ahora (con la oferta): las gratis son las más baratas y el combo solo vale si
 *   sale más barato que lo que se cobraría.
 * - El cupón va después de las promociones, encima de lo que quede (es lo único que se suma). Uno por venta.
 * - No entran: las fundas, cajas y ofertas por cantidad (ya tienen su precio), las tarjetas de regalo, las líneas con el
 *   precio cambiado a mano y las de precio cero. Lo que se vende por peso solo recibe las promociones por ciento y el cupón.
 * - Lo rebajado en un grupo (lleva X paga Y, combo, la segunda) se reparte entre sus unidades según su precio, al centavo:
 *   el ITBIS, el e-CF, los reportes y las devoluciones ven el precio que de verdad pagó cada unidad.
 */
object Promotions {
    const val XY = "XY"
    const val COMBO = "COMBO"
    const val CATEGORY = "CATEGORIA"
    const val SECOND = "SEGUNDA"
    const val COUPON = "CUPON"
    const val HOURS = "HORARIO"
    val kinds = listOf(XY, COMBO, CATEGORY, SECOND, COUPON, HOURS)

    const val ACTIVE = "ACTIVA"
    const val DELETED = "BORRADA"

    const val MAX_PCT = 90
    /** Más unidades que esto en una línea se cuentan como una sola (solo por ciento). */
    private const val MAX_UNITS = 500
    const val ALL_DAYS = 127

    fun title(kind: String) = when (kind) {
        XY -> "Lleva X, paga Y"; COMBO -> "Combo a precio fijo"; CATEGORY -> "% a una categoría"; SECOND -> "La segunda a %"
        COUPON -> "Cupón"; HOURS -> "Por horario"; else -> kind
    }

    /** Lo de debajo del título en "¿Qué tipo?". */
    fun hint(kind: String) = when (kind) {
        XY -> "3x2, 2x1…"; COMBO -> "Varios productos a un precio"; CATEGORY -> "Lácteos −10 %"; SECOND -> "2da a mitad de precio"
        COUPON -> "Un código que dice el cliente"; HOURS -> "Solo ciertas horas"; else -> ""
    }

    fun icon(kind: String, name: String = ""): String = when (kind) {
        XY -> "🛒"; COMBO -> "🥪"; COUPON -> "🎟️"
        else -> CustomerTv.emojiFor(name).ifEmpty { if (kind == HOURS) "⏰" else "🏷️" }
    }

    // ---------------- Días y horas ----------------

    private val dayLetters = listOf("L", "M", "X", "J", "V", "S", "D")
    val dayNames = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábados", "domingos")
    fun dayLetter(i: Int) = dayLetters[i]
    fun dayBit(d: DayOfWeek): Int = 1 shl (d.ordinal) // MONDAY = 0
    fun allDays(days: Int) = days and ALL_DAYS == 0 || days and ALL_DAYS == ALL_DAYS

    /** "Todos", "miércoles", "lunes a viernes", "sábados y domingos" o "L, M, V". */
    fun daysText(days: Int): String {
        if (allDays(days)) return "Todos"
        val on = (0..6).filter { days and (1 shl it) != 0 }
        if (on.size == 1) return dayNames[on[0]]
        if (on == (0..4).toList()) return "lunes a viernes"
        if (on == listOf(5, 6)) return "sábados y domingos"
        if (on.size == 2) return "${dayNames[on[0]]} y ${dayNames[on[1]]}"
        return on.joinToString(", ") { dayLetters[it] }
    }

    fun hhmm(min: Int): String {
        val h = min / 60; val m = min % 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "$h12:${m.toString().padStart(2, '0')} " + if (h < 12) "a. m." else "p. m."
    }

    /** "3:00 p. m. a 7:00 p. m."; vacío sin horario. */
    fun hoursText(from: Int, to: Int): String = if (from < 0 || to < 0) "" else "${hhmm(from)} a ${hhmm(to)}"

    /** "15:30" o "3:30 pm" → minutos del día; null si no se entiende. */
    fun parseTime(text: String): Int? {
        val t = text.trim().lowercase().replace(".", "").replace(" ", "")
        if (t.isEmpty()) return null
        val pm = t.endsWith("pm") || t.endsWith("p")
        val am = t.endsWith("am") || t.endsWith("a")
        val core = t.removeSuffix("pm").removeSuffix("am").removeSuffix("p").removeSuffix("a")
        val parts = core.split(':', 'h')
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        if (m !in 0..59) return null
        val hour = when {
            pm && h in 1..11 -> h + 12
            am && h == 12 -> 0
            (pm || am) && h !in 1..12 -> return null
            else -> h
        }
        if (hour !in 0..23) return null
        return hour * 60 + m
    }

    private fun inHours(from: Int, to: Int, minute: Int): Boolean = when {
        from < 0 || to < 0 || from == to -> true
        from < to -> minute in from until to
        else -> minute >= from || minute < to // cruza la medianoche (10 p. m. a 2 a. m.)
    }

    // ---------------- La promoción guardada ----------------

    /** Una promoción con lo que hace falta para aplicarla (de la base de datos o de una prueba). */
    data class Promo(
        val id: Long,
        val d: PromoDraft,
        val paused: Boolean = false,
        val status: String = ACTIVE,
        val uses: Int = 0,
        val createdAt: Long = 0,
    ) {
        val name get() = d.name
        val kind get() = d.kind
    }

    /** Estado para la lista: Activa, Hoy no, Terminó, Pausada o Empieza el… */
    enum class State(val label: String) { ACTIVE("Activa"), NOT_TODAY("Hoy no"), ENDED("Terminó"), PAUSED("Pausada"), LATER("Todavía no") }

    fun state(p: Promo, now: Long): State {
        if (p.paused) return State.PAUSED
        val today = Time.local(now).date
        Offers.day(p.d.endOn)?.let { if (today > it) return State.ENDED }
        if (p.d.kind == COUPON && p.d.maxUses > 0 && p.uses >= p.d.maxUses) return State.ENDED
        Offers.day(p.d.startOn)?.let { if (today < it) return State.LATER }
        if (!allDays(p.d.days) && p.d.days and dayBit(today.dayOfWeek) == 0) return State.NOT_TODAY
        return State.ACTIVE
    }

    /** ¿Vale en este momento (día, fecha y hora)? */
    fun activeNow(p: Promo, now: Long): Boolean {
        if (p.status != ACTIVE || state(p, now) != State.ACTIVE) return false
        val t = Time.local(now)
        return inHours(p.d.fromMin, p.d.toMin, t.hour * 60 + t.minute)
    }

    /** "Lleva 3, paga 2" · "Combo a precio fijo RD$350" · "% a una categoría · miércoles" · "Cupón · 1 vez por cliente"… */
    fun summary(p: Promo, sym: String, categoryName: (Long) -> String? = { null }, now: Long = Time.now()): String {
        val d = p.d
        val what = when (d.kind) {
            COMBO -> "Combo a precio fijo ${Money.whole(d.amount, sym)}"
            COUPON -> "Cupón" + (if (d.oncePerClient) " · 1 vez por cliente" else "") + (if (d.maxUses > 0) " · hasta ${d.maxUses} usos" else "")
            else -> title(d.kind)
        }
        val days = if (allDays(d.days)) (if (d.kind == HOURS) "todos los días" else "") else daysText(d.days)
        val hours = hoursText(d.fromMin, d.toMin).let { if (it.isNotEmpty() && d.kind == HOURS) "de $it" else it }
        val st = state(p, now)
        val end = Offers.day(d.endOn)?.let { if (st == State.ENDED) "terminó el ${Offers.dayText(it, year = false)}" else "hasta el ${Offers.dayText(it, year = false)}" }
        val start = Offers.day(d.startOn)?.takeIf { st == State.LATER }?.let { "empieza el ${Offers.dayText(it, year = false)}" }
        return listOf(what, days, hours, start, end).filter { !it.isNullOrBlank() }.joinToString(" · ")
    }

    /** Lo que sale debajo de la línea en el carrito: "Lleva 3, paga 2", "Combo desayuno", "Lácteos −10 %", "La 2da a 50 %"… */
    fun label(p: PromoDraft): String = when (p.kind) {
        XY -> "Lleva ${p.buy}, paga ${p.pay}"
        COMBO -> shortName(p.name).ifBlank { "Combo" }
        SECOND -> when (p.pct) { 50 -> "La 2da a mitad de precio"; 100 -> "La 2da gratis"; else -> "La 2da con −${p.pct} %" }
        COUPON -> "Cupón ${p.code.uppercase()}"
        else -> shortName(p.name).ifBlank { "Promo −${p.pct} %" }
    }

    /** El letrero en el ticket: "Promo lleva 3 paga 2", "Combo desayuno", "Promo −10 %", "Cupón BIENVENIDO". */
    fun ticketLabel(p: PromoDraft): String = when (p.kind) {
        XY -> "Promo lleva ${p.buy} paga ${p.pay}"
        COMBO -> shortName(p.name).ifBlank { "Combo" }
        SECOND -> "Promo 2da −${p.pct} %"
        COUPON -> "Cupón ${p.code.uppercase()}"
        else -> "Promo −${p.pct} %"
    }

    /** "Combo desayuno: pan + salami" → "Combo desayuno". */
    fun shortName(name: String) = name.substringBefore(":").trim().take(40)

    fun cleanCode(code: String) = code.trim().uppercase().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(20)

    // ---------------- Lo que se revisa al guardar ----------------

    /** El problema de la promoción (o null si se puede guardar). */
    fun problem(d: PromoDraft): String? {
        if (d.kind !in kinds) return "Elige el tipo de promoción"
        if (d.name.isBlank()) return "Escribe el nombre de la promoción"
        val start = d.startOn.takeIf { it.isNotBlank() }?.let { Offers.day(it) ?: return "Revisa la fecha de inicio" }
        val end = d.endOn.takeIf { it.isNotBlank() }?.let { Offers.day(it) ?: return "Revisa la fecha en que termina" }
        if (start != null && end != null && end < start) return "La promoción termina antes de empezar"
        if ((d.fromMin < 0) != (d.toMin < 0) || d.fromMin !in -1..1439 || d.toMin !in -1..1439) return "Revisa el horario"
        if (d.fromMin >= 0 && d.fromMin == d.toMin) return "La hora de inicio y la de fin son iguales"
        if (d.maxPerClient < 0 || d.maxPerSale < 0 || d.maxUses < 0) return "Revisa los máximos"
        return when (d.kind) {
            XY -> when {
                d.productIds.isEmpty() -> "Elige los productos de la promoción"
                d.buy < 2 || d.buy > 50 -> "\"Lleva\" va de 2 a 50"
                d.pay < 1 || d.pay >= d.buy -> "\"Paga\" tiene que ser menos que \"Lleva\" (3x2, 2x1…)"
                else -> null
            }
            COMBO -> when {
                d.items.size < 2 && (d.items.firstOrNull()?.qty ?: 0) < 2 -> "Un combo lleva por lo menos dos productos"
                d.items.any { it.qty !in 1..50 } -> "Revisa cuántos lleva de cada producto"
                d.items.map { it.productId }.distinct().size != d.items.size -> "Un producto está dos veces en el combo"
                d.amount <= 0 -> "Escribe el precio del combo"
                else -> null
            }
            CATEGORY -> when {
                d.categoryId == null -> "Elige la categoría"
                d.pct !in 1..MAX_PCT -> "El descuento va de 1 a $MAX_PCT %"
                else -> null
            }
            SECOND -> when {
                d.productIds.isEmpty() -> "Elige los productos de la promoción"
                d.pct !in 1..100 -> "El descuento de la segunda va de 1 a 100 %"
                else -> null
            }
            HOURS -> when {
                d.productIds.isEmpty() && d.categoryId == null -> "Elige los productos o la categoría"
                d.pct !in 1..MAX_PCT -> "El descuento va de 1 a $MAX_PCT %"
                d.fromMin < 0 -> "Escribe el horario (desde y hasta qué hora)"
                else -> null
            }
            COUPON -> when {
                cleanCode(d.code).length < 3 -> "El código del cupón lleva por lo menos 3 letras o números"
                (d.pct > 0) == (d.amount > 0) -> "Elige cuánto rebaja el cupón: por ciento o RD$"
                d.pct !in 0..MAX_PCT -> "El descuento va de 1 a $MAX_PCT %"
                else -> null
            }
            else -> null
        }
    }

    /** Lo que se guarda: sin espacios de más, el código en mayúsculas y sin lo que no es de su tipo. */
    fun clean(d: PromoDraft): PromoDraft {
        val byProducts = d.kind == XY || d.kind == SECOND || d.kind == HOURS
        return d.copy(
            name = d.name.trim().take(80),
            productIds = if (byProducts) d.productIds.distinct().take(200) else emptyList(),
            items = if (d.kind == COMBO) d.items.take(20) else emptyList(),
            categoryId = if (d.kind == CATEGORY || d.kind == COUPON || (d.kind == HOURS && d.productIds.isEmpty())) d.categoryId else null,
            buy = if (d.kind == XY) d.buy else 0, pay = if (d.kind == XY) d.pay else 0,
            pct = if (d.kind == XY || d.kind == COMBO) 0 else d.pct,
            amount = if (d.kind == COMBO || (d.kind == COUPON && d.pct == 0)) d.amount else 0,
            code = if (d.kind == COUPON) cleanCode(d.code) else "",
            oncePerClient = d.kind == COUPON && d.oncePerClient,
            maxUses = if (d.kind == COUPON) d.maxUses else 0,
            days = d.days and ALL_DAYS,
        )
    }

    // ---------------- Lo que dice el aviso de "Nueva promoción" ----------------

    /** El producto como lo ve el aviso (precio normal y costo; 0 = sin costo anotado). */
    data class Priced(val id: Long, val name: String, val price: Long, val cost: Long, val categoryId: Long?)

    /** La nota verde (o naranja si queda debajo del costo) de "Nueva promoción". */
    data class Preview(val text: String, val belowCost: Boolean)

    fun preview(d: PromoDraft, products: List<Priced>, sym: String): Preview? {
        fun m(v: Long) = Money.whole(v, sym)
        fun short(n: String) = n.trim().split(' ').first()
        fun profitText(profit: Long, per: String, hasCost: Boolean): Pair<String, Boolean> = when {
            !hasCost -> "" to false
            profit >= 0 -> " Ganancia con la promo: ${m(profit)} $per (sigue por encima del costo ✓)." to false
            else -> " ⚠ Ojo: con la promo pierdes ${m(-profit)} $per: queda debajo del costo." to true
        }
        val byId = products.associateBy { it.id }
        return when (d.kind) {
            XY -> {
                val ps = d.productIds.mapNotNull(byId::get).takeIf { it.isNotEmpty() } ?: return null
                if (d.buy < 2 || d.pay !in 1 until d.buy) return null
                val p = ps.maxByOrNull { it.price }!!
                // Lo peor: todas las unidades del más barato (las gratis salen de las más baratas).
                val cheap = ps.minByOrNull { it.price }!!
                val nth = when (d.buy) { 2 -> "2da"; 3 -> "3ra"; else -> "${d.buy}ta" }
                val free = d.buy - d.pay
                val profit = d.pay * cheap.price - d.buy * cheap.cost
                val (t, below) = profitText(profit, "por cada ${d.buy}", ps.all { it.cost > 0 })
                Preview("La caja la aplica sola: al pasar la $nth ${short(p.name)}, " + (if (free == 1) "la más barata sale gratis." else "las $free más baratas salen gratis.") + t, below)
            }
            COMBO -> {
                val ls = d.items.mapNotNull { i -> byId[i.productId]?.let { it to i.qty } }.takeIf { it.isNotEmpty() } ?: return null
                val before = ls.sumOf { (p, q) -> p.price * q }
                if (d.amount <= 0) return null
                val profit = d.amount - ls.sumOf { (p, q) -> p.cost * q }
                val (t, below) = profitText(profit, "por combo", ls.all { it.first.cost > 0 })
                val cheaper = if (d.amount < before) "el cliente ahorra ${m(before - d.amount)} (antes ${m(before)})." else "⚠ el combo no sale más barato que por separado (${m(before)})."
                Preview("La caja la aplica sola cuando están todos: $cheaper$t", below || d.amount >= before)
            }
            CATEGORY, HOURS -> {
                if (d.pct !in 1..MAX_PCT) return null
                val ps = (if (d.kind == HOURS && d.productIds.isNotEmpty()) d.productIds.mapNotNull(byId::get) else products.filter { it.categoryId != null && it.categoryId == d.categoryId })
                    .filter { it.price > 0 }
                val when_ = if (d.kind == HOURS && d.fromMin >= 0) " de ${hoursText(d.fromMin, d.toMin)}" else ""
                val worst = ps.filter { it.cost > 0 }.minByOrNull { Offers.discounted(it.price, d.pct) - it.cost }
                val base = "La caja la aplica sola$when_: ${d.pct} % menos" + (if (ps.isNotEmpty()) " en ${ps.size} ${if (ps.size == 1) "producto" else "productos"}." else ".")
                if (worst == null) Preview(base, false) else {
                    val profit = Offers.discounted(worst.price, d.pct) - worst.cost
                    val below = ps.count { it.cost > 0 && Offers.discounted(it.price, d.pct) < it.cost }
                    if (below > 0) Preview("$base ⚠ Ojo: $below ${if (below == 1) "queda" else "quedan"} debajo del costo (${short(worst.name)} se vendería a ${m(Offers.discounted(worst.price, d.pct))}, cuesta ${m(worst.cost)}).", true)
                    else Preview("$base La ganancia más baja: ${m(profit)} (${short(worst.name)}; sigue por encima del costo ✓).", false)
                }
            }
            SECOND -> {
                val ps = d.productIds.mapNotNull(byId::get).takeIf { it.isNotEmpty() } ?: return null
                if (d.pct !in 1..100) return null
                val p = ps.minByOrNull { it.price }!!
                val profit = 2 * p.price - Offers.cut(p.price, d.pct) - 2 * p.cost
                val (t, below) = profitText(profit, "por cada 2", ps.all { it.cost > 0 })
                Preview("La caja la aplica sola: de cada 2, la más barata sale con ${d.pct} % menos.$t", below)
            }
            COUPON -> {
                val v = if (d.pct > 0) "${d.pct} %" else if (d.amount > 0) m(d.amount) else return null
                val target = if (d.categoryId != null) "de esa categoría" else "de la venta"
                Preview("Cuando el cliente diga el código ${cleanCode(d.code).ifBlank { "…" }}, la caja rebaja $v $target" +
                    (if (d.oncePerClient) " (una sola vez por cliente: hay que elegir el cliente)." else "."), false)
            }
            else -> null
        }
    }

    // ---------------- El cálculo en la venta ----------------

    /**
     * Una línea del carrito para el cálculo. [price]: lo que se cobra ahora por unidad (con la oferta o el descuento del
     * producto); [regular]: el precio normal. [eligible]: puede recibir promociones automáticas; [couponOk]: el cupón.
     */
    data class Item(
        val index: Int,
        val productId: Long?,
        val categoryId: Long?,
        val name: String,
        val qty: Double,
        val price: Long,
        val regular: Long = price,
        val eligible: Boolean = true,
        val couponOk: Boolean = eligible,
    ) {
        val whole: Boolean get() = qty > 0 && qty == Math.round(qty).toDouble() && qty <= MAX_UNITS
    }

    /** Cuántas veces se ha usado cada promoción (ventas) y, del cliente de la venta, cuántas veces la usó él. */
    data class Usage(val uses: Map<Long, Int> = emptyMap(), val clientUses: Map<Long, Int> = emptyMap())

    /** Una promoción aplicada en la venta: cuánto rebajó a cada línea, lo que paga el cliente por esas unidades y lo de antes. */
    data class Applied(val promo: Promo, val cuts: Map<Int, Long>, val times: Int, val before: Long, val paid: Long) {
        val saved: Long get() = cuts.values.sum()
    }

    /** El cupón escrito: aplicado (con lo que rebajó) o por qué no. */
    data class CouponState(val code: String, val promo: Promo?, val saved: Long, val problem: String?)

    data class Result(
        val applied: List<Applied> = emptyList(),
        val coupon: CouponState? = null,
        /** "Le falta 1 Malta para otra promo 3x2". */
        val hints: List<String> = emptyList(),
        /** Las líneas con una promoción que hoy no vale (para avisar en gris: "Lácteos −10 % (hoy no)"). */
        val notToday: Map<Int, String> = emptyMap(),
        /** El cupón aplicado, con lo que rebajó a cada línea (null si no hay cupón o no vale). */
        val couponApplied: Applied? = null,
    ) {
        private val all: List<Applied> get() = applied + listOfNotNull(couponApplied)
        /** Lo rebajado a cada línea (promociones y cupón). */
        val cuts: Map<Int, Long> by lazy {
            val m = HashMap<Int, Long>()
            all.forEach { a -> a.cuts.forEach { (i, c) -> m[i] = (m[i] ?: 0) + c } }
            m
        }
        val saved: Long get() = cuts.values.sum()
        /** Lo ahorrado con las promociones automáticas (sin el cupón). */
        val promoSaved: Long get() = applied.sumOf { it.saved }
        fun on(index: Int): List<Applied> = all.filter { (it.cuts[index] ?: 0) > 0 }
    }

    /** Una unidad (o, por peso, la línea entera) que se puede llevar una promoción. */
    private class U(val line: Int, val c: Long, val r: Long, val w: Double, val whole: Boolean, val pid: Long?, val cat: Long?, val order: Int) {
        var used = false
        /** Lo rebajado: en centavos de la unidad (entera) o por unidad de medida (por peso). */
        var cut = 0L
    }

    private class Plan(val promo: Promo, val cuts: List<Pair<U, Long>>, val times: Int, val before: Long, val paid: Long) {
        val saved: Long get() = cuts.sumOf { (u, c) -> if (u.whole) c else Math.round(c * u.w) }
    }

    /** Reparte [total] según [weights] al centavo (los restos, a los primeros con más fracción). */
    fun spread(total: Long, weights: List<Long>): List<Long> {
        val sum = weights.sum()
        if (sum <= 0 || total <= 0) return weights.map { 0L }
        val base = weights.map { total * it / sum }
        var left = total - base.sum()
        val order = weights.indices.sortedWith(compareByDescending<Int> { (total * weights[it]) % sum }.thenBy { it })
        val out = base.toMutableList()
        for (i in order) { if (left <= 0) break; out[i] += 1; left-- }
        return out
    }

    private fun limitOf(p: Promo, ctx: Usage, clientId: Long?): Int {
        val perSale = p.d.maxPerSale.takeIf { it > 0 } ?: Int.MAX_VALUE
        if (p.d.maxPerClient > 0 && clientId != null && (ctx.clientUses[p.id] ?: 0) >= p.d.maxPerClient) return 0
        return perSale
    }

    private fun plan(p: Promo, free: List<U>, limit: Int): Plan? {
        val d = p.d
        if (limit <= 0) return null
        val ids = d.productIds.toSet()
        fun sortDesc(us: List<U>) = us.sortedWith(compareByDescending<U> { it.c }.thenBy { it.order })
        return when (d.kind) {
            XY -> {
                val us = sortDesc(free.filter { it.whole && it.pid in ids })
                val groups = us.chunked(d.buy).filter { it.size == d.buy }.take(limit)
                if (groups.isEmpty()) return null
                val cuts = ArrayList<Pair<U, Long>>()
                var before = 0L
                for (g in groups) {
                    val cut = g.takeLast(d.buy - d.pay).sumOf { it.c }
                    before += g.sumOf { it.c }
                    spread(cut, g.map { it.c }).forEachIndexed { k, c -> cuts += g[k] to c }
                }
                Plan(p, cuts, groups.size, before, before - cuts.sumOf { it.second })
            }
            SECOND -> {
                val us = sortDesc(free.filter { it.whole && it.pid in ids })
                val cuts = ArrayList<Pair<U, Long>>()
                var times = 0; var before = 0L
                for (pair in us.chunked(2)) {
                    if (pair.size < 2 || times >= limit) break
                    val b = pair[1]
                    val cut = b.c - (b.r - Offers.cut(b.r, d.pct))
                    if (cut <= 0) continue
                    times++
                    before += pair.sumOf { it.c }
                    spread(cut, pair.map { it.c }).forEachIndexed { k, c -> cuts += pair[k] to c }
                }
                if (times == 0) null else Plan(p, cuts, times, before, before - cuts.sumOf { it.second })
            }
            COMBO -> {
                val pools = d.items.associate { i -> i.productId to sortDesc(free.filter { it.whole && it.pid == i.productId }).toMutableList() }
                val cuts = ArrayList<Pair<U, Long>>()
                var times = 0; var before = 0L
                while (times < limit && d.items.all { (pools[it.productId]?.size ?: 0) >= it.qty }) {
                    val units = d.items.flatMap { i -> List(i.qty) { pools.getValue(i.productId).removeAt(0) } }
                    val sum = units.sumOf { it.c }
                    if (d.amount >= sum) break
                    times++
                    before += sum
                    spread(sum - d.amount, units.map { it.c }).forEachIndexed { k, c -> cuts += units[k] to c }
                }
                if (times == 0) null else Plan(p, cuts, times, before, before - cuts.sumOf { it.second })
            }
            CATEGORY, HOURS -> {
                val byCat = d.kind == CATEGORY || d.productIds.isEmpty()
                val us = free.filter { if (byCat) it.cat != null && it.cat == d.categoryId else it.pid in ids }
                val cuts = ArrayList<Pair<U, Long>>()
                var before = 0L
                for (u in us.sortedBy { it.order }) {
                    if (cuts.size >= limit) break
                    val cut = u.c - (u.r - Offers.cut(u.r, d.pct))
                    if (cut <= 0) continue
                    cuts += u to cut
                    before += if (u.whole) u.c else Math.round(u.c * u.w)
                }
                if (cuts.isEmpty()) null else Plan(p, cuts, cuts.size, before, before - cuts.sumOf { (u, c) -> if (u.whole) c else Math.round(c * u.w) })
            }
            else -> null
        }
    }

    /**
     * Aplica las promociones a las líneas: devuelve lo que rebaja cada una, el cupón y los avisos. Siempre da lo mismo con
     * lo mismo (sin azar ni orden de llegada). [promos]: todas (las que no valen ahora se saltan solas).
     */
    fun apply(items: List<Item>, promos: List<Promo>, now: Long, clientId: Long? = null, coupon: String = "", usage: Usage = Usage()): Result {
        val units = ArrayList<U>()
        var order = 0
        for (it in items) {
            if (!it.eligible || it.price <= 0 || it.qty <= 0) continue
            if (it.whole) repeat(Math.round(it.qty).toInt()) { _ -> units += U(it.index, it.price, maxOf(it.regular, it.price), 1.0, true, it.productId, it.categoryId, order++) }
            else units += U(it.index, it.price, maxOf(it.regular, it.price), it.qty, false, it.productId, it.categoryId, order++)
        }
        val live = promos.filter { it.status == ACTIVE && it.kind != COUPON && activeNow(it, now) }.sortedBy { it.id }
        val left = live.toMutableList()
        val applied = ArrayList<Applied>()
        while (left.isNotEmpty()) {
            val free = units.filter { !it.used }
            val plans = left.mapNotNull { p -> plan(p, free, limitOf(p, usage, clientId)) }.filter { it.saved > 0 }
            if (plans.isEmpty()) break
            // La que más le ahorra al cliente; si empatan, la más vieja.
            val best = plans.maxWith(compareBy<Plan> { it.saved }.thenByDescending { it.promo.id })
            left.remove(best.promo)
            val cuts = HashMap<Int, Long>()
            for ((u, c) in best.cuts) {
                u.used = true; u.cut = c
                cuts[u.line] = (cuts[u.line] ?: 0) + if (u.whole) c else Math.round(c * u.w)
            }
            applied += Applied(best.promo, cuts, best.times, best.before, best.paid)
        }
        // Avisos: a cuántas le falta para otra promoción (con lo que quedó sin promoción).
        val hints = ArrayList<String>()
        val free = units.filter { !it.used && it.whole }
        for (p in live) {
            val ids = p.d.productIds.toSet()
            val mine = free.filter { it.pid in ids }
            val done = applied.any { it.promo.id == p.id }
            val name = items.firstOrNull { i -> mine.any { it.line == i.index } }?.name?.trim()?.split(' ')?.first().orEmpty()
            if (mine.isEmpty() || limitOf(p, usage, clientId) <= (applied.firstOrNull { it.promo.id == p.id }?.times ?: 0)) continue
            when (p.kind) {
                XY -> {
                    val rem = mine.size % p.d.buy
                    val missing = p.d.buy - rem
                    if (rem > 0 && missing <= 2) hints += "💡 Le ${if (missing == 1) "falta" else "faltan"} $missing $name para ${if (done) "otra" else "la"} promo ${p.d.buy}x${p.d.pay}. Díselo al cliente."
                }
                SECOND -> if (mine.size % 2 == 1) hints += "💡 Si lleva otra $name, la segunda sale con ${p.d.pct} % menos. Díselo al cliente."
            }
        }
        // Las que hoy no valen (para avisar en gris debajo de la línea).
        val notToday = HashMap<Int, String>()
        val cutLines = applied.flatMap { it.cuts.keys }.toSet()
        for (p in promos.filter { it.status == ACTIVE && !it.paused && it.kind != COUPON && it.kind != COMBO }) {
            val st = state(p, now)
            if (st != State.NOT_TODAY && !(st == State.ACTIVE && !activeNow(p, now))) continue
            val ids = p.d.productIds.toSet()
            val byCat = p.kind == CATEGORY || (p.kind == HOURS && ids.isEmpty())
            val text = if (st == State.NOT_TODAY) "${p.name} (hoy no)" else "${p.name} (${hoursText(p.d.fromMin, p.d.toMin)})"
            for (it in items) if (it.eligible && it.index !in cutLines && it.index !in notToday &&
                (if (byCat) it.categoryId != null && it.categoryId == p.d.categoryId else it.productId in ids)) notToday[it.index] = text
        }
        val result = Result(applied, null, hints, notToday)
        return if (coupon.isBlank()) result else withCoupon(result, items, promos, now, clientId, coupon, usage)
    }

    private fun withCoupon(r: Result, items: List<Item>, promos: List<Promo>, now: Long, clientId: Long?, typed: String, usage: Usage): Result {
        val code = cleanCode(typed)
        val p = promos.firstOrNull { it.kind == COUPON && it.status == ACTIVE && it.d.code.equals(code, ignoreCase = true) }
        fun fail(why: String) = r.copy(coupon = CouponState(code, p, 0, why))
        if (p == null) return fail("Ese cupón no existe")
        when (state(p, now)) {
            State.PAUSED -> return fail("Ese cupón está pausado")
            State.ENDED -> return fail(if (p.d.maxUses > 0 && (usage.uses[p.id] ?: p.uses) >= p.d.maxUses) "Ese cupón ya se usó las ${p.d.maxUses} veces" else "Ese cupón ya terminó")
            State.LATER -> return fail("Ese cupón todavía no vale")
            State.NOT_TODAY -> return fail("Ese cupón no vale hoy (${daysText(p.d.days)})")
            State.ACTIVE -> if (!activeNow(p, now)) return fail("Ese cupón vale de ${hoursText(p.d.fromMin, p.d.toMin)}")
        }
        if (p.d.maxUses > 0 && (usage.uses[p.id] ?: 0) >= p.d.maxUses) return fail("Ese cupón ya se usó las ${p.d.maxUses} veces")
        if (p.d.oncePerClient && clientId == null) return fail("Elige el cliente: este cupón es de 1 vez por cliente")
        val perClient = maxOf(if (p.d.oncePerClient) 1 else 0, p.d.maxPerClient)
        if (clientId != null && perClient > 0 && (usage.clientUses[p.id] ?: 0) >= perClient) return fail("Este cliente ya usó el cupón ${p.d.code.uppercase()}")
        val promoCuts = HashMap<Int, Long>()
        r.applied.forEach { a -> a.cuts.forEach { (i, c) -> promoCuts[i] = (promoCuts[i] ?: 0) + c } }
        val targets = items.filter { it.couponOk && it.price > 0 && it.qty > 0 && (p.d.categoryId == null || it.categoryId == p.d.categoryId) }
        // Lo que queda por cobrar de cada línea (después de las promociones), dejando por lo menos un centavo por unidad.
        val room = targets.map { t ->
            val amount = Math.round(t.qty * t.price) - (promoCuts[t.index] ?: 0)
            val keep = if (t.whole) Math.round(t.qty) else 1L
            t to (amount - keep).coerceAtLeast(0)
        }.filter { it.second > 0 }
        if (room.isEmpty()) return fail(if (p.d.categoryId != null) "El cupón es de otra categoría: no aplica a nada de esta venta" else "El cupón no aplica a nada de esta venta")
        val cuts = HashMap<Int, Long>()
        if (p.d.pct > 0) room.forEach { (t, max) ->
            val amount = Math.round(t.qty * t.price) - (promoCuts[t.index] ?: 0)
            cuts[t.index] = Offers.cut(amount, p.d.pct).coerceAtMost(max)
        } else {
            val total = minOf(p.d.amount, room.sumOf { it.second })
            spread(total, room.map { it.second }).forEachIndexed { k, c -> cuts[room[k].first.index] = minOf(c, room[k].second) }
        }
        val before = room.sumOf { (t, _) -> Math.round(t.qty * t.price) - (promoCuts[t.index] ?: 0) }
        val a = Applied(p, cuts.filterValues { it > 0 }, 1, before, before - cuts.values.sum())
        return r.copy(coupon = CouponState(code, p, a.saved, null), couponApplied = a)
    }

    // ---------------- Las líneas que se cobran ----------------

    /**
     * Las líneas de la venta con las promociones: cada línea con su precio rebajado (lo que de verdad paga cada unidad),
     * el precio normal en listPrice y el letrero en [CartLine.promo]. Si lo rebajado no da un precio exacto al centavo
     * (RD$90.01 entre 3), la línea se parte en dos (2 a 30.00 y 1 a 30.01) para que el total sea exacto.
     */
    fun saleLines(cart: List<CartLine>, r: Result): List<CartLine> {
        if (r.saved <= 0) return cart
        val out = ArrayList<CartLine>()
        cart.forEachIndexed { i, l ->
            val cut = r.cuts[i] ?: 0
            if (cut <= 0) { out += l; return@forEachIndexed }
            val on = r.on(i)
            val label = on.joinToString(" + ") { ticketLabel(it.promo.d) }.take(80)
            val tag = PromoTag(label, on.map { PromoCut(it.promo.id, it.cuts[i] ?: 0) })
            val list = maxOf(l.listPrice, l.price)
            val whole = l.qty > 0 && l.qty == Math.round(l.qty).toDouble()
            if (!whole) {
                // Por peso: el precio por unidad de medida baja lo rebajado (repartido entre lo que pesa).
                val unitCut = Math.round(cut / l.qty)
                out += l.copy(price = (l.price - unitCut).coerceAtLeast(1), listPrice = list, listPct = 0, promo = tag)
                return@forEachIndexed
            }
            val q = Math.round(l.qty)
            val total = l.amount - cut
            val base = total / q
            val extra = total - base * q
            if (extra == 0L) out += l.copy(price = base, listPrice = list, listPct = 0, promo = tag)
            else {
                val k = extra.toInt()
                // El IMEI va con cada unidad: las primeras k van en la primera parte.
                out += l.copy(qty = extra.toDouble(), price = base + 1, listPrice = list, listPct = 0, promo = tag, serials = l.serials.take(k))
                out += l.copy(qty = (q - extra).toDouble(), price = base, listPrice = list, listPct = 0, promo = tag.copy(cuts = emptyList()), serials = l.serials.drop(k))
            }
        }
        return out
    }

    /** Lo rebajado por cada promoción en unas líneas ya cobradas (para anotar cuántas veces se usó cada una). */
    fun usesOf(lines: List<CartLine>): Map<Long, Long> {
        val m = LinkedHashMap<Long, Long>()
        lines.forEach { l -> l.promo?.cuts?.forEach { m[it.id] = (m[it.id] ?: 0) + it.cut } }
        return m
    }

    /** La línea del carrito para el cálculo, con su producto ([regular] = precio normal del producto). */
    fun itemOf(index: Int, l: CartLine, p: com.vitrinapos.db.Product?): Item {
        val regular = if (l.listPrice > l.price) l.listPrice else l.price
        // Precio cambiado a mano: ni la oferta ni el precio normal del producto (no recibe promociones automáticas).
        val manual = p != null && l.listPrice <= 0 && l.price != p.price && l.price != Offers.effectivePrice(p)
        // Venta al por mayor (85): una línea por mayor no recibe promociones ni cupones (no se suman rebajas).
        val base = l.productId != null && p != null && l.giftCode.isBlank() && l.price > 0 && l.wholesale == 0
        val eligible = base && !manual && l.packQty == 1.0 && !l.deal
        return Item(index, l.productId, p?.categoryId, p?.fullName ?: l.name, l.qty, l.price, regular, eligible, couponOk = base)
    }

    // ---------------- Red del local ----------------

    fun needsNewPrincipal(op: Op): Boolean = op is Op.PromoOp

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar las promociones"

    /** "Hoy" en la fecha de inicio: el día de hoy en texto ("2026-12-21"). */
    fun today(now: Long = Time.now()): LocalDate = Time.local(now).date
}
