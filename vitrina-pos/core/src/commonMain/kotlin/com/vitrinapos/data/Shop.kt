package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Vitrina Pedidos, fase 1 (81): los clientes piden por el enlace del negocio (https://…/t/<enlace>) y el pedido entra
 * como un pedido a domicilio más ("📱 Vitrina Pedidos" en la columna Nuevos). Lo de la tienda (cobrar, mensajero, cuadre)
 * no cambia: es el mismo pedido.
 *
 * Todo lo de "Vender en la app" va en un solo ajuste (`shopConfig`, JSON) para no tocar más la configuración.
 */
@Serializable
data class ShopConfig(
    /** "Mi negocio aparece en Vitrina Pedidos": el enlace recibe pedidos. */
    val on: Boolean = false,
    /** "Aparecer en el directorio" (fase 3): los clientes nuevos lo encuentran en Inicio y Buscar de la app. Apagado, solo con el enlace. */
    val directory: Boolean = false,
    /** El horario de cada día, de lunes a domingo: "07:00-21:00" (vacío = cerrado ese día). */
    val hours: List<String> = Shop.DEFAULT_HOURS,
    /** "Aceptar pedidos solo (sin tocar)": entran aceptados (Preparando) con el tiempo de la zona. */
    val autoAccept: Boolean = false,
    /** "Estoy lleno ahora": suma [Shop.BUSY_MINUTES] al tiempo y lo dice en la página. */
    val busy: Boolean = false,
    /** "Solo los que yo marque" (si no: todos los que tienen existencia). */
    val onlyMarked: Boolean = false,
    /** "Esconder los que no tienen foto". */
    val hideNoPhoto: Boolean = false,
    /** El tiempo de entrega de siempre ("40-60", en minutos) y el de cada zona ("Alma Rosa" → "60-80"). */
    val eta: String = "40-60",
    val zoneTimes: Map<String, String> = emptyMap(),
    /** Pedido mínimo y "envío gratis desde" (centavos; 0 = no hay). Se cuentan los productos (sin el envío). */
    val minimum: Long = 0,
    val freeFrom: Long = 0,
    /** Formas de pago de la fase 1: efectivo al recibir (con cambio), tarjeta al recibir y transferencia (con la foto). */
    val cash: Boolean = true,
    val card: Boolean = true,
    val transfer: Boolean = false,
    /** A dónde transferir (banco, cuenta y a nombre de quién): sale en la página al elegir transferencia. */
    val transferInfo: String = "",
    /** Un teléfono nuevo (que nunca ha recibido un pedido) puede tener hasta esta cantidad de pedidos abiertos que paga al recibir (0 = sin límite). */
    val newPhoneOpen: Int = 1,
    /**
     * Fase 2: "Pedir sin cuenta". Encendido (lo normal), cualquiera pide con su nombre y teléfono; apagado, el cliente entra
     * con su cuenta de Vitrina Pedidos (correo confirmado) para pedir.
     */
    val guest: Boolean = true,
    // ---------- Fase 3: el directorio y los pagos en la app (ver ShopPay) ----------
    /** La categoría del directorio (COLMADO, SUPER, HARDWARE, PHARMACY o BAKERY); vacío = según el tipo de negocio. */
    val category: String = "",
    /** "También soy panadería": sale en Panaderías (además de su categoría). */
    val bakery: Boolean = false,
    /** El sector del negocio y una descripción corta para su tarjeta del directorio. */
    val sector: String = "",
    val blurb: String = "",
    /** El enlace de Google Maps del negocio (opcional): de ahí se sacan las coordenadas para "a 900 m". */
    val mapLink: String = "",
    /** "Tarjeta en la app": el cliente paga al pedir en la pasarela del negocio ([cardProvider]: AZUL, CARDNET o PRACTICE; vacío = la que esté lista). */
    val cardNow: Boolean = false,
    val cardProvider: String = "",
    /** "Puntos": el cliente con su cuenta vinculada ve sus puntos y los usa al pedir (si los puntos para clientes están encendidos). */
    val points: Boolean = true,
    /** "Fiao (clientes aprobados)": el cliente vinculado con crédito pide a su cuenta, dentro de su límite. */
    val credit: Boolean = false,
    /**
     * "Oferta destacada" (opcional): sale arriba en Inicio de Vitrina Pedidos y en la página del negocio, por ejemplo
     * "Envío gratis" con "En pedidos desde RD$1,000". Vacío = no hay.
     */
    val featuredTitle: String = "",
    val featuredText: String = "",
)

/**
 * Lo que pide el cliente de un producto (la cantidad; lo que se pesa, en su unidad: "4" lb) y su nota para la tienda
 * ("Picado en presas, sin pellejo"; vacía = sin nota). La nota se limpia con [Shop.cleanNote].
 */
@Serializable
data class ShopItemReq(val productId: Long, val qty: Double, val note: String = "")

/** Una línea del carrito ya calculada (lo que ve el cliente). */
@Serializable
data class ShopQuoteLine(
    val productId: Long, val name: String, val qty: Double, val unit: String, val weighed: Boolean,
    /** Lo que paga por unidad (con oferta, descuento o promoción) y lo normal. */
    val price: Long, val regular: Long,
    /** Lo que paga la línea, lo que costaría sin rebajas y lo que se ahorra. */
    val amount: Long, val regularAmount: Long, val saving: Long,
    /** "Oferta · ahorras RD$65", "Lleva 3, paga 2 · −RD$45" (vacío = sin rebaja). */
    val label: String = "",
    /** La nota del cliente para la tienda (ya limpia). */
    val note: String = "",
)

/** El carrito calculado como lo cobraría la tienda. */
data class ShopQuote(
    val lines: List<ShopQuoteLine>,
    /** Las líneas del pedido tal como las cobra la tienda (con las promociones repartidas) y las que se pesan al preparar. */
    val saleLines: List<CartLine>,
    val weigh: List<Int>,
    /** Los productos a su precio normal, lo que se ahorra, el envío, el ITBIS que se suma (si los precios no lo incluyen) y el total. */
    val products: Long,
    val savings: Long,
    val fee: Long,
    val freeShipping: Boolean,
    val taxAdded: Long,
    val total: Long,
    /** Lleva algo que se pesa: el total es aproximado. */
    val approx: Boolean,
    /** Los productos que ya no se pueden pedir (sin existencia, escondidos o que no existen). */
    val missing: List<String>,
    /** Lo que se pide como mínimo (productos sin el envío): 0 si ya llega. */
    val shortOfMinimum: Long,
) {
    /** Los productos con sus rebajas (sin el envío): lo que se compara con el mínimo y con "envío gratis desde". */
    val net: Long get() = products - savings
}

object Shop {
    const val SETTING = "shopConfig"
    /** Por dónde llega el pedido (delivery.origin). */
    const val ORIGIN = DeliveryOrigin.APP
    /** Quien "toma" el pedido (sale en la actividad y en el pedido). */
    const val BY = "Vitrina Pedidos"
    const val DEVICE = "vitrina-pedidos"
    const val BUSY_MINUTES = 20

    /** Lunes a sábado de 7:00 a. m. a 9:00 p. m. y el domingo de 8:00 a. m. a 1:00 p. m. */
    val DEFAULT_HOURS = List(6) { "07:00-21:00" } + "08:00-13:00"

    /** "Si algo no hay…". */
    const val SWAP = "CAMBIAR"
    const val CALL = "LLAMAR"
    const val DROP = "QUITAR"
    val ifMissingAll = listOf(SWAP, CALL, DROP)
    fun ifMissingLabel(v: String) = when (v) { SWAP -> "Cambiar por uno parecido"; CALL -> "Llamarlo"; DROP -> "Quitarlo"; else -> "" }

    /** Cómo paga en la página (fase 1). */
    const val PAY_CASH = "EFECTIVO"
    const val PAY_CARD = "TARJETA"
    const val PAY_TRANSFER = "TRANSFERENCIA"
    /** Fase 3: "Tarjeta ahora" (paga al pedir en la pasarela del negocio) y "Fiao" (a la cuenta del cliente vinculado). */
    const val PAY_CARD_NOW = "TARJETA_APP"
    const val PAY_CREDIT = "FIAO"
    fun payLabel(p: String) = when (p) {
        PAY_CASH -> "Efectivo al recibir"; PAY_CARD -> "Tarjeta al recibir"; PAY_TRANSFER -> "Transferencia"
        PAY_CARD_NOW -> "Pagado · tarjeta (en la app)"; PAY_CREDIT -> "Fiao (a su cuenta)"; else -> p
    }
    /** La forma de pago del pedido a domicilio (la transferencia queda "ya pagó", por confirmar en Caja y bancos). */
    fun deliveryPay(p: String) = when (p) {
        PAY_CARD -> DeliveryPay.CARD; PAY_TRANSFER -> DeliveryPay.PAID; PAY_CARD_NOW -> DeliveryPay.ONLINE; PAY_CREDIT -> DeliveryPay.CREDIT; else -> DeliveryPay.CASH
    }
    /** Las formas de pago que el negocio encendió. "Tarjeta ahora" y "Fiao" salen solo si se pueden usar (ver ShopPay). */
    fun methods(c: ShopConfig) = listOfNotNull(PAY_CASH.takeIf { c.cash }, PAY_CARD.takeIf { c.card }, PAY_TRANSFER.takeIf { c.transfer },
        PAY_CARD_NOW.takeIf { c.cardNow }, PAY_CREDIT.takeIf { c.credit })
    fun methodsText(c: ShopConfig) = listOfNotNull("Efectivo".takeIf { c.cash }, "tarjeta".takeIf { c.card || c.cardNow }, "transferencia".takeIf { c.transfer })
        .joinToString(", ").replaceFirstChar { it.uppercase() }

    // ---------------- El ajuste ----------------

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun config(s: AppSettings): ShopConfig = parse(s.shopConfig)
    fun parse(text: String): ShopConfig = if (text.isBlank()) ShopConfig() else runCatching { json.decodeFromString(ShopConfig.serializer(), text) }.getOrDefault(ShopConfig())
    fun encode(c: ShopConfig): String = json.encodeToString(ShopConfig.serializer(), clean(c))

    fun clean(c: ShopConfig): ShopConfig = c.copy(
        hours = List(7) { i -> c.hours.getOrNull(i)?.let { h -> range(h)?.let { (a, b) -> "${Clock.format(a)}-${Clock.format(b)}" } }.orEmpty() },
        eta = etaRange(c.eta)?.let { (a, b) -> "$a-$b" } ?: "40-60",
        zoneTimes = c.zoneTimes.mapNotNull { (k, v) -> etaRange(v)?.let { (a, b) -> k.trim() to "$a-$b" } }.filter { it.first.isNotEmpty() }.toMap(),
        minimum = c.minimum.coerceAtLeast(0), freeFrom = c.freeFrom.coerceAtLeast(0), transferInfo = c.transferInfo.trim().take(300),
        newPhoneOpen = c.newPhoneOpen.coerceIn(0, 10),
        category = c.category.takeIf { it in ShopPay.categories }.orEmpty(), sector = c.sector.trim().take(60), blurb = c.blurb.trim().take(120),
        mapLink = c.mapLink.trim().take(400), cardProvider = c.cardProvider.takeIf { it in Payments.cardProviders }.orEmpty(),
        featuredTitle = c.featuredTitle.trim().take(FEATURED_TITLE_MAX), featuredText = c.featuredText.trim().take(FEATURED_TEXT_MAX),
    )

    /** Lo largo de la oferta destacada (cabe en el cartel de Inicio). */
    const val FEATURED_TITLE_MAX = 40
    const val FEATURED_TEXT_MAX = 80

    /** Lo que impide guardar (null = se puede). */
    fun problem(c: ShopConfig): String? = when {
        c.hours.size != 7 -> "Revisa el horario"
        c.hours.any { it.isNotBlank() && range(it) == null } -> "Revisa el horario: escribe la hora en que abres y la hora en que cierras (ej.: 7:00 am a 9:00 pm)"
        c.on && c.hours.all { it.isBlank() } -> "Pon por lo menos un día con horario"
        etaRange(c.eta) == null -> "Revisa el tiempo de entrega (ej.: 40-60)"
        c.on && !c.cash && !c.card && !c.transfer && !c.cardNow -> "Elige por lo menos una forma de pago"
        c.directory && c.on && c.sector.isBlank() -> "Escribe el sector de tu negocio para el directorio (ej.: Los Mina)"
        c.transfer && c.transferInfo.isBlank() -> "Escribe a qué cuenta transfieren (banco, número y a nombre de quién)"
        else -> null
    }

    /** "07:00-21:00" → (420, 1260). */
    fun range(text: String): Pair<Int, Int>? {
        // "9:00 p. m." y "9 pm" se leen igual (como se muestran en la app).
        val norm = text.lowercase().replace(Regex("([ap])\\.?\\s*m\\.?"), "$1m").replace(" a ", "-")
        val parts = norm.split('-', '–').map { it.trim() }
        if (parts.size != 2) return null
        val a = Clock.parse(parts[0]) ?: return null
        val b = Clock.parse(parts[1]) ?: return null
        return if (b > a) a to b else null
    }

    /** "40-60" → (40, 60); "45" → (45, 45). */
    fun etaRange(text: String): Pair<Int, Int>? {
        val nums = Regex("\\d+").findAll(text).map { it.value.toInt() }.toList()
        val a = nums.getOrNull(0) ?: return null
        val b = nums.getOrNull(1) ?: a
        return if (a in 1..600 && b in a..600) a to b else null
    }

    // ---------------- Horario y tiempo ----------------

    /** El horario de hoy (lunes = 0). */
    private fun dayIndex(now: Long) = Time.local(now).date.dayOfWeek.ordinal

    fun openNow(c: ShopConfig, now: Long): Boolean {
        val t = Time.local(now)
        val (a, b) = c.hours.getOrNull(dayIndex(now))?.let(::range) ?: return false
        return t.hour * 60 + t.minute in a until b
    }

    /** "Abierto hasta 9:00 p. m." o "Cerrado · abre mañana 7:00 a. m." */
    fun openText(c: ShopConfig, now: Long): String {
        val t = Time.local(now)
        val m = t.hour * 60 + t.minute
        val today = dayIndex(now)
        c.hours.getOrNull(today)?.let(::range)?.let { (a, b) ->
            if (m in a until b) return "Abierto hasta ${label(b)}"
            if (m < a) return "Cerrado · abre hoy ${label(a)}"
        }
        for (k in 1..7) {
            val i = (today + k) % 7
            val (a, _) = c.hours.getOrNull(i)?.let(::range) ?: continue
            val day = if (k == 1) "mañana" else "el ${dayNames[i]}"
            return "Cerrado · abre $day ${label(a)}"
        }
        return "Cerrado"
    }

    private val dayNames = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

    /** 21:00 → "9:00 p. m." (como el resto de la app). */
    fun label(min: Int): String {
        if (min >= 24 * 60) return "medianoche"
        val h = (min / 60) % 24; val mm = min % 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "$h12:${mm.toString().padStart(2, '0')} ${if (h < 12) "a. m." else "p. m."}"
    }

    /** "Lunes a sábado" · "Domingo" para los dos campos de la pantalla. */
    fun hoursSummary(c: ShopConfig): String {
        val groups = ArrayList<Pair<IntRange, String>>()
        var i = 0
        while (i < 7) {
            val h = c.hours.getOrNull(i).orEmpty()
            var j = i
            while (j + 1 < 7 && c.hours.getOrNull(j + 1).orEmpty() == h) j++
            if (h.isNotBlank()) groups += (i..j) to h
            i = j + 1
        }
        val names = dayNames
        return groups.joinToString(" · ") { (r, h) ->
            val (a, b) = range(h)!!
            val days = if (r.first == r.last) names[r.first] else "${names[r.first]} a ${names[r.last]}"
            "${days.replaceFirstChar { it.uppercase() }} ${label(a)} – ${label(b)}"
        }
    }

    /** El tiempo de entrega a esa zona, con lo que suma "Estoy lleno ahora": "40–60 min". */
    fun eta(c: ShopConfig, zone: String): String {
        val base = c.zoneTimes.entries.firstOrNull { it.key.equals(zone.trim(), true) }?.value ?: c.eta
        val (a, b) = etaRange(base) ?: (40 to 60)
        val extra = if (c.busy) BUSY_MINUTES else 0
        return "${a + extra}–${b + extra} min"
    }

    // ---------------- Los productos que se ven ----------------

    /** Lo que no se puede pedir por la app (servicios, membresías, con IMEI, de receta…). */
    fun sellable(p: Product): Boolean =
        p.active == 1L && p.isService == 0L && p.serialized == 0L && p.membership == 0L && p.sessions == 0L && p.washPrices.isBlank() &&
            p.askPrice == 0L && p.rxRequired == 0L && p.controlled.isBlank() && p.price > 0

    fun weighed(p: Product) = Scale.isWeight(p.unit)

    /**
     * Si el producto sale en la página: vendible, con existencia (o sin control de existencia), con foto si se pide y,
     * con "Solo los que yo marque", marcado ([marked]: el producto con su marca; null = sin marca).
     */
    fun shown(p: Product, c: ShopConfig, marked: Boolean?): Boolean {
        if (!sellable(p)) return false
        if (c.onlyMarked && marked != true) return false
        if (!c.onlyMarked && marked == false) return false
        if (c.hideNoPhoto && p.imagePath.isNullOrBlank()) return false
        if (p.trackStock == 1L && p.stock <= 0.0) return false
        return true
    }

    /** Cuánto se puede pedir de una vez de un producto. */
    fun maxQty(p: Product): Double = if (weighed(p)) 30.0 else 50.0

    // ---------------- El carrito ----------------

    /** Para que lo que se pesa no reciba "lleva X paga Y" ni se parta en dos líneas (ver Promotions.saleLines). */
    private const val NUDGE = 0.0001

    /**
     * Calcula el carrito como lo cobraría la tienda: el precio de ahora (oferta o descuento), las promociones activas
     * (el mismo cálculo de la caja), el envío de la zona (gratis desde lo configurado) y el ITBIS del negocio.
     * [marks]: la marca de cada producto ("en la app" sí/no).
     */
    fun quote(
        items: List<ShopItemReq>, products: Map<Long, Product>, marks: Map<Long, Boolean>, promos: List<Promotions.Promo>,
        s: AppSettings, zone: String, now: Long,
    ): ShopQuote {
        val c = config(s)
        val sym = s.currencySymbol
        val missing = ArrayList<String>()
        // Un producto una sola vez (si viene repetido, se suma y sus notas se juntan).
        val merged = LinkedHashMap<Long, Double>()
        val notes = HashMap<Long, String>()
        items.forEach { i ->
            if (i.qty > 0 && !i.qty.isNaN()) {
                merged[i.productId] = (merged[i.productId] ?: 0.0) + i.qty
                val n = cleanNote(i.note)
                if (n.isNotEmpty()) notes[i.productId] = cleanNote(listOfNotNull(notes[i.productId], n).distinct().joinToString(", "))
            }
        }
        val cart = ArrayList<CartLine>()
        val weighedIds = HashSet<Long>()
        for ((id, q0) in merged) {
            val p = products[id]
            if (p == null || !shown(p, c, marks[id])) { missing += p?.fullName ?: "Un producto"; continue }
            val w = weighed(p)
            var q = if (w) Math.round(q0 * 2) / 2.0 else Math.round(q0).toDouble()
            q = q.coerceIn(if (w) 0.5 else 1.0, maxQty(p))
            if (p.trackStock == 1L && !w && q > p.stock) q = Math.floor(p.stock).coerceAtLeast(1.0)
            if (w) weighedIds += id
            cart += CartLine.of(p, if (w) q + NUDGE else q, now = now)
        }
        val r = Promotions.apply(cart.mapIndexed { i, l -> Promotions.itemOf(i, l, l.productId?.let(products::get)) }, promos, now)
        val sale0 = Promotions.saleLines(cart, r).map { if (it.productId in weighedIds) it.copy(qty = Math.round((it.qty - NUDGE) * 1000) / 1000.0) else it }
        // La nota va en la primera línea de cada producto (si la promoción lo partió en dos, no se repite en el papel).
        val noted = HashSet<Long>()
        val sale = sale0.map { l -> val n = l.productId?.let(notes::get); if (n != null && noted.add(l.productId)) l.copy(note = n) else l }
        val weigh = sale.indices.filter { sale[it].productId in weighedIds }
        // Lo que ve el cliente: una línea por producto (las partes de una misma línea se juntan).
        val lines = cart.map { base ->
            val pid = base.productId!!
            val p = products.getValue(pid)
            val parts = sale.filter { it.productId == pid }
            val qty = parts.sumOf { it.qty }
            val amount = parts.sumOf { Math.round(it.qty * it.price) }
            val regular = p.price
            val regularAmount = Math.round(qty * regular)
            val saving = (regularAmount - amount).coerceAtLeast(0)
            val promo = parts.firstNotNullOfOrNull { it.promo }?.let { r.applied.filter { a -> a.cuts.keys.any { k -> cart.getOrNull(k)?.productId == pid } } }
            val label = when {
                saving <= 0 -> ""
                !promo.isNullOrEmpty() -> promo.joinToString(" + ") { Promotions.label(it.promo.d) } + " · −${Money.whole(saving, sym)}"
                Offers.discountActive(p, now) -> "Descuento ${p.discountPct} % · ahorras ${Money.whole(saving, sym)}"
                else -> "Oferta · ahorras ${Money.whole(saving, sym)}"
            }
            ShopQuoteLine(pid, p.fullName, qty, p.unit, pid in weighedIds, if (qty > 0) Math.round(amount / qty) else base.price, regular, amount, regularAmount, saving, label,
                notes[pid].orEmpty())
        }
        val products0 = lines.sumOf { it.regularAmount }
        val savings = lines.sumOf { it.saving }
        val net = products0 - savings
        val free = c.freeFrom > 0 && net >= c.freeFrom
        val fee = if (free || sale.isEmpty()) 0 else Delivery.feeFor(zone, s)
        val total = if (sale.isEmpty()) 0 else Delivery.total(sale, fee, zone, s)
        val taxAdded = (total - net - fee).coerceAtLeast(0)
        return ShopQuote(lines, sale, weigh, products0, savings, fee, free, taxAdded, total, weigh.isNotEmpty(), missing,
            if (c.minimum > 0 && net < c.minimum) c.minimum - net else 0)
    }

    // ---------------- La nota de cada producto ----------------

    /** Lo largo de la nota de un producto ("Picado en presas, sin pellejo"). */
    const val NOTE_MAX = 120

    /**
     * La nota del cliente para un producto, limpia: sin saltos de línea ni caracteres de control (ni invisibles), sin
     * espacios de más y hasta [NOTE_MAX] letras. Lo que pase de ahí se corta.
     */
    fun cleanNote(text: String): String {
        val t = text.replace(Regex("[\\p{Cc}\\u2028\\u2029]+"), " ").replace(Regex("[\\p{Cf}&&[^\\u200D]]+"), "").replace(Regex("\\s{2,}"), " ").trim().take(NOTE_MAX)
        return (if (t.isNotEmpty() && t.last().isHighSurrogate()) t.dropLast(1) else t).trim()
    }

    // ---------------- Teléfonos y reglas contra abusos ----------------

    /** El teléfono para comparar: solo los últimos 10 dígitos ("+1 (809) 555-0142" → "8095550142"). */
    fun phoneKey(phone: String): String = phone.filter(Char::isDigit).takeLast(10)

    /** "K7Q2M9XA3B": la clave del enlace de seguimiento (no se puede adivinar; el cliente ve el número del pedido, #58). */
    fun newCode(random: (Int) -> Int): String {
        val abc = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..10).map { abc[random(abc.length)] }.joinToString("")
    }

    fun validCode(code: String) = code.length == 10 && code.all { it in 'A'..'Z' || it in '2'..'9' }

    /** Solo el primer nombre (lo único personal que sale en la página de seguimiento). */
    fun firstName(name: String) = name.trim().split(' ').firstOrNull { it.isNotBlank() }.orEmpty().take(30)

    // ---------------- Cuentas de los clientes (fase 2) ----------------

    /** Lo que dice la página y la nube cuando el negocio apagó "Pedir sin cuenta". */
    const val ACCOUNT_NEEDED = "Este negocio pide que entres con tu cuenta de Vitrina Pedidos para hacer el pedido"

    /** Un pedido de antes de ese teléfono o de esa cuenta (el pedido a domicilio, su estado y cómo paga). */
    data class Past(val id: Long, val status: String, val pay: String)

    /** Lo que ve la tienda del cliente: cuántos pedidos ha hecho por la app, si ya recibió alguno y si es verificado. */
    data class Who(val orders: Int, val known: Boolean, val verified: Boolean)

    /**
     * Si el cliente ya no es "nuevo": el teléfono ya recibió un pedido (por la app o de otra forma) o, con la cuenta y el
     * correo confirmado, la cuenta ya recibió un pedido en este negocio (aunque fuera con otro número).
     */
    fun knownCustomer(byPhone: List<Past>, byAccount: List<Past>, verified: Boolean, phoneDelivered: Boolean): Boolean =
        phoneDelivered || byPhone.any { it.status == DeliveryStatus.DONE } || (verified && byAccount.any { it.status == DeliveryStatus.DONE })

    /** Los pedidos abiertos que paga al recibir, del teléfono y de la cuenta (cada pedido una vez). */
    fun openUnpaid(byPhone: List<Past>, byAccount: List<Past>): Int =
        (byPhone + byAccount).distinctBy { it.id }.count { it.status in DeliveryStatus.open && !DeliveryPay.prepaid(it.pay) }

    /** "María Pérez · 809-555-0142 · 3er pedido · cliente verificado ✓" (lo que sale arriba del pedido en la tienda). */
    fun whoText(name: String, phone: String, w: Who): String = listOfNotNull(name, phone.ifBlank { null }, if (w.orders > 0) nth(w.orders) else null,
        when { w.verified -> "cliente verificado ✓"; w.known -> "ya ha recibido pedidos ✓"; else -> "cliente nuevo" }).joinToString(" · ")

    /** "3er pedido", "1er pedido" (cuántos ha hecho por la app ese teléfono). */
    fun nth(n: Int): String = "$n${when (n) { 1, 3 -> "er"; 2 -> "do"; 4, 5, 6 -> "to"; 7, 10 -> "mo"; 8 -> "vo"; 9 -> "no"; else -> "°" }} pedido"

    /** El enlace del negocio: https://…/t/<enlace> (en el mismo dominio de las reservas). */
    fun link(bookingBase: String, slug: String): String {
        if (bookingBase.isBlank() || slug.isBlank()) return ""
        val base = bookingBase.trimEnd('/').removeSuffix("/reservas")
        return "$base/t/$slug"
    }

    /** Motivos comunes de "Rechazar…" (los ve el cliente). */
    val rejectReasons = listOf("Estamos cerrando", "No tenemos varios productos", "No llegamos a esa zona", "Estamos llenos, intenta más tarde")

    /** Lo de Vitrina Pedidos: el principal de la red del local debe entenderlo. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.ShopOp

    /** Fase 3: vincular la cuenta con un cliente (un principal de antes no conoce shopLink). */
    fun needsShopPayPrincipal(op: Op): Boolean = op is Op.LinkShopCustomer

    /** Bloquear también la cuenta del cliente (fase 2): un principal de antes no lo guardaría. */
    fun needsCustomersPrincipal(op: Op): Boolean = op is Op.BlockShopPhone && op.customerId != null

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar Vitrina Pedidos"
}
