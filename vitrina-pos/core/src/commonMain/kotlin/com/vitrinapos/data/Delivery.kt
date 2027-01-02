package com.vitrinapos.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** Estados de un pedido a domicilio. */
object DeliveryStatus {
    const val NEW = "NUEVO"
    const val PREP = "PREPARANDO"
    const val OUT = "EN_CAMINO"
    const val DONE = "ENTREGADO"
    /** No lo recibió: volvió a la tienda (se puede volver a enviar o anular). */
    const val BACK = "DEVUELTO"
    const val VOID = "ANULADO"

    /** Los que siguen abiertos (en el tablero). */
    val open = setOf(NEW, PREP, OUT, BACK)

    fun label(s: String) = when (s) {
        NEW -> "Nuevo"; PREP -> "Preparando"; OUT -> "En camino"; DONE -> "Entregado"; BACK -> "No lo recibió"; VOID -> "Anulado"; else -> s
    }

    /** Si se puede pasar de [from] a [to] con "Empezar a preparar", "Salió", "Volver a enviar" o "Anular". */
    fun canMove(from: String, to: String): Boolean = when (to) {
        PREP -> from == NEW
        OUT -> from == NEW || from == PREP
        NEW -> from == BACK
        VOID -> from == NEW || from == PREP || from == BACK
        else -> false
    }

    /** Si todavía se puede cambiar el pedido (productos, dirección, cómo paga): mientras no ha salido. */
    fun editable(s: String) = s == NEW || s == PREP || s == BACK
}

/** Cómo va a pagar el cliente (se elige al tomar el pedido). */
object DeliveryPay {
    const val CASH = "EFECTIVO"
    const val CARD = "TARJETA"
    /** Ya pagó por transferencia (antes de salir). */
    const val PAID = "PAGADO"
    /** Fiao: a la cuenta del cliente (solo con crédito aprobado y dentro de su límite). */
    const val CREDIT = "FIAO"
    /**
     * Vitrina Pedidos, fase 3 (83): ya pagó con tarjeta en la app ("Tarjeta ahora", en la pasarela del negocio). No se elige al
     * tomar un pedido (no está en [all]); al entregarlo la venta lleva ese cobro en línea como pago con tarjeta.
     */
    const val ONLINE = "EN_LINEA"
    val all = listOf(CASH, CARD, PAID, CREDIT)
    /** Lo que puede tener un pedido (lo de [all] y lo que solo pone la app). */
    val valid = all + ONLINE

    fun label(p: String) = when (p) {
        CASH -> "Al recibir · efectivo"; CARD -> "Al recibir · tarjeta"; PAID -> "Ya pagó por transferencia"; CREDIT -> "Fiao (a crédito)"
        ONLINE -> "Pagado · tarjeta (en la app)"; else -> p
    }

    /** La forma de pago de la venta que corresponde. */
    fun method(p: String) = when (p) {
        CARD, ONLINE -> PaymentMethods.CARD; PAID -> PaymentMethods.TRANSFER; CREDIT -> PaymentMethods.CREDIT; else -> PaymentMethods.CASH
    }

    /** Ya está pagado antes de salir (transferencia o tarjeta en la app): el mensajero no cobra. */
    fun prepaid(p: String) = p == PAID || p == ONLINE
}

/** Por dónde llegó el pedido. */
object DeliveryOrigin {
    const val WHATSAPP = "WHATSAPP"
    const val CALL = "LLAMADA"
    const val STORE = "TIENDA"
    /** Vitrina Pedidos (81): lo pidió el cliente por el enlace del negocio (no se elige al tomar un pedido). */
    const val APP = "APP"
    val all = listOf(WHATSAPP, CALL, STORE)
    /** Lo que puede traer un pedido guardado (también los de la app). */
    val valid = all + APP
    fun label(o: String) = when (o) { WHATSAPP -> "💬 por WhatsApp"; CALL -> "📞 por llamada"; STORE -> "🏪 en tienda"; APP -> "📱 Vitrina Pedidos"; else -> "" }
    fun short(o: String) = when (o) { WHATSAPP -> "WhatsApp"; CALL -> "Llamada"; STORE -> "En tienda"; APP -> "Vitrina Pedidos"; else -> o }
}

/** Lo que puede hacer un mensajero (su ficha de usuario). */
data class CourierRules(val fee: Long = 0, val byZone: Boolean = false, val canCard: Boolean = true, val canCredit: Boolean = false, val shareLocation: Boolean = false)

/** Una zona de envío con lo que se cobra ("Los Mina" · RD$100). */
data class DeliveryZone(val name: String, val fee: Long)

/** Una dirección guardada del cliente (de sus pedidos de antes). */
data class SavedAddress(val address: String, val reference: String, val mapLink: String, val zone: String)

/** El cuadre del mensajero (Mi cuadre y la tarjeta de la tienda). */
data class CourierDay(
    val count: Int, val cash: Long, val card: Long, val transfer: Long, val transferPending: Int, val credit: Long, val fees: Long,
    /** El efectivo cobrado que todavía no entregó en la caja (de cualquier día): "Efectivo en tu mano" / "Debe entregar en caja". */
    val inHand: Long,
    /** Los pedidos de ese efectivo (los que se reciben con "Recibir"). */
    val pendingIds: List<Long>,
)

/** Cómo se ve la etiqueta de pago de un pedido. */
enum class PayTone { WARN, OK, DANGER, INFO }

/**
 * Pedidos a domicilio (80): el pedido llega por WhatsApp, por llamada o en la tienda; se prepara, sale con el mensajero y
 * se cobra en la puerta.
 *
 * **El dinero.** El pedido no es un sistema de dinero aparte: al entregarlo y cobrarlo se registra la venta (con el ITBIS,
 * el e-CF y los reportes de siempre) y el envío va como una línea más de servicio (con ITBIS si "El envío lleva ITBIS"
 * está encendido, como cualquier servicio). La venta queda en el "equipo" del mensajero ([saleDevice]), no en una caja: el
 * efectivo que cobra está en su mano hasta que lo entrega. En la tienda, "Recibir RD$…" lo entra a la caja abierta como
 * una entrada (con la referencia [CASH_REF]); así la caja cuadra: lo que se espera es lo de siempre más lo recibido.
 * Tarjeta y transferencia entran como en Vender (la transferencia queda "por confirmar" en Caja y bancos); el fiao queda en
 * la cuenta del cliente.
 *
 * **La existencia** baja cuando se registra la venta (al entregar); si no lo recibió, vuelve a la tienda sin tocarla.
 *
 * **La ubicación (opción A, sin mapa dentro de Vitrina).** Solo si el mensajero tiene "Ver su ubicación en el mapa" y el
 * pedido va en camino, su celular manda dónde está cada minuto; la tienda lo abre en Google Maps ([whereUrl]).
 */
object Delivery {
    /** La caja: el efectivo que entrega el mensajero entra con esta marca. */
    const val CASH_REF = "delivery"

    /** Lo que se cobra de envío si no se ha configurado (RD$100). */
    const val DEFAULT_FEE = 10_000L

    /** El "equipo" de las ventas del mensajero: ninguna caja lo cuenta hasta que entrega el efectivo. */
    fun saleDevice(courierId: Long?) = "delivery:${courierId ?: 0}"

    fun isSaleDevice(deviceId: String) = deviceId.startsWith("delivery:")

    /** Motivos comunes de "No lo recibió". */
    val returnReasons = listOf("No estaba en la casa", "No contestó", "Dirección equivocada", "No lo quiso", "No tenía con qué pagar")

    // ---------------- Líneas y totales ----------------

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val lineList = ListSerializer(CartLine.serializer())

    fun encodeItems(l: List<CartLine>): String = json.encodeToString(lineList, l)
    fun items(text: String): List<CartLine> = runCatching { json.decodeFromString(lineList, text) }.getOrDefault(emptyList())

    fun parseWeigh(s: String): List<Int> = s.split(',').mapNotNull { it.trim().toIntOrNull() }.distinct().sorted()
    fun encodeWeigh(l: Collection<Int>): String = l.distinct().sorted().joinToString(",")

    /** La línea del envío: un servicio aparte ("Envío Los Mina"), con ITBIS según la configuración. */
    fun feeLine(fee: Long, zone: String, taxable: Boolean) = CartLine(
        productId = null, name = "Envío" + zone.trim().takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty(), code = "", qty = 1.0, price = fee,
        cost = 0, taxable = taxable, imagePath = null, trackStock = false, service = true,
    )

    /** Las líneas de la venta: los productos y el envío (si se cobra). */
    fun saleLines(lines: List<CartLine>, fee: Long, zone: String, feeTaxable: Boolean): List<CartLine> =
        if (fee > 0) lines + feeLine(fee, zone, feeTaxable) else lines

    /**
     * Vitrina Pedidos: al registrar la venta del pedido, la nota de cada producto ("Picado en presas") pasa al detalle de la
     * línea de la venta (sale debajo del producto en el ticket y en la venta; el e-CF lleva solo el nombre del producto). Una
     * línea que ya trae detalle lo conserva y le suma la nota.
     */
    fun withNotes(lines: List<CartLine>): List<CartLine> = lines.map { l ->
        val n = Shop.cleanNote(l.note)
        if (n.isEmpty()) l.copy(note = "")
        else l.copy(detail = SaleDetail.clean(listOf(l.detail.trim(), n).filter { it.isNotEmpty() }.joinToString(" · ")), note = "")
    }

    /** Lo que se cobra (productos + envío) con el ITBIS del negocio. */
    fun total(lines: List<CartLine>, fee: Long, zone: String, s: AppSettings): Long =
        Totals.compute(saleLines(lines, fee, zone, s.deliveryFeeTaxable).map { it.input }, 0, s.taxRate, s.pricesIncludeTax).total

    /** Cuántos artículos (lo pesado cuenta como uno). */
    fun count(lines: List<CartLine>): Int = lines.sumOf { if (it.qty % 1.0 != 0.0) 1 else it.qty.toInt().coerceAtLeast(1) }

    // ---------------- Zonas ----------------

    /** "Los Mina:10000;Villa Duarte:15000" (centavos). */
    fun zones(s: String): List<DeliveryZone> = s.split(';').mapNotNull { e ->
        val name = e.substringBeforeLast(':').trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        DeliveryZone(name, e.substringAfterLast(':', "").trim().toLongOrNull()?.coerceAtLeast(0) ?: 0)
    }
    fun encodeZones(l: List<DeliveryZone>) = l.filter { it.name.isNotBlank() }.joinToString(";") { "${it.name.replace(";", ",").replace(":", " ").trim()}:${it.fee}" }

    /** Lo que se cobra de envío a esa zona (el de la zona o el de siempre). */
    fun feeFor(zone: String, s: AppSettings): Long = zones(s.deliveryZones).firstOrNull { it.name.equals(zone.trim(), true) }?.fee ?: s.deliveryFee

    // ---------------- Lo que se ve en las tarjetas ----------------

    /** La etiqueta de pago en el tablero de la tienda. */
    fun pill(status: String, pay: String, method: String, total: Long, sym: String): Pair<String, PayTone> = when {
        status == DeliveryStatus.DONE && method == PaymentMethods.CREDIT -> "Fiao ✓" to PayTone.INFO
        status == DeliveryStatus.DONE -> "Cobrado ✓" to PayTone.OK
        pay == DeliveryPay.PAID -> (if (status == DeliveryStatus.OUT) "Pagado" else "Pagado · transferencia") to PayTone.OK
        pay == DeliveryPay.ONLINE -> (if (status == DeliveryStatus.OUT) "Pagado" else "Pagado · tarjeta") to PayTone.OK
        pay == DeliveryPay.CREDIT -> "Fiao (a crédito)" to PayTone.INFO
        status == DeliveryStatus.OUT -> "Cobrar ${Money.whole(total, sym)}" to PayTone.DANGER
        pay == DeliveryPay.CARD -> "Paga al recibir · tarjeta" to PayTone.WARN
        else -> "Paga al recibir · efectivo" to PayTone.WARN
    }

    /** La etiqueta de pago en Mis entregas (lo que el mensajero tiene que hacer allá). */
    fun courierPill(pay: String): Pair<String, PayTone> = when (pay) {
        DeliveryPay.PAID, DeliveryPay.ONLINE -> "Ya pagó" to PayTone.OK
        DeliveryPay.CREDIT -> "Fiao (a crédito)" to PayTone.INFO
        DeliveryPay.CARD -> "Cobrar · tarjeta" to PayTone.DANGER
        else -> "Cobrar · efectivo" to PayTone.DANGER
    }

    /** "lleva cambio de RD$3,000" (lo que dijo el cliente que paga). */
    fun changeNote(changeFor: Long, total: Long, sym: String): String? =
        if (changeFor > total && total > 0) "lleva cambio de ${Money.whole(changeFor, sym)}" else null

    /** "(lleva RD$645)": el cambio que tiene que llevar el mensajero. */
    fun changeToCarry(changeFor: Long, total: Long): Long = (changeFor - total).coerceAtLeast(0)

    /** El mensaje de WhatsApp al salir: "Tu pedido #58 va en camino con Junior. Total RD$2,355." */
    fun outMessage(number: Long, courier: String, total: Long, approx: Boolean, sym: String): String =
        "Tu pedido #$number va en camino" + (courier.trim().substringBefore(' ').takeIf { it.isNotEmpty() }?.let { " con $it" } ?: "") +
            ". Total${if (approx) " aprox." else ""} ${Money.whole(total, sym)}."

    /** "hace 3 min" (cuándo llegó el pedido o la última ubicación). */
    fun ago(at: Long, now: Long): String {
        val m = ((now - at) / 60_000).coerceAtLeast(0)
        return when {
            m < 1 -> "ahora"
            m < 60 -> "hace $m min"
            m < 24 * 60 -> "hace ${m / 60} h"
            else -> "hace ${m / (24 * 60)} días"
        }
    }

    // ---------------- Mapas (sin llave de Google: solo enlaces) ----------------

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** "Mapa" del mensajero: la ubicación que mandó el cliente (si es un enlace) o la dirección en Google Maps. */
    fun mapUrl(address: String, reference: String, mapLink: String): String {
        val link = mapLink.trim()
        if (link.startsWith("http://") || link.startsWith("https://") || link.startsWith("geo:")) return link
        coordsIn(link)?.let { (la, lo) -> return whereUrl(la, lo) }
        val q = listOf(address.trim(), reference.trim()).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { link }
        return "https://www.google.com/maps/search/?api=1&query=" + enc(q)
    }

    /** "📍 Ver dónde va": el punto del mensajero en Google Maps. */
    fun whereUrl(lat: Double, lng: Double) = "https://www.google.com/maps/search/?api=1&query=${fmt(lat)},${fmt(lng)}"

    private fun fmt(d: Double) = String.format(java.util.Locale.US, "%.6f", d)

    /** Las coordenadas que trae un enlace o un texto ("18.4861,-69.9312", "…/@18.48,-69.93,17z", "geo:18.48,-69.93"). */
    fun coordsIn(text: String): Pair<Double, Double>? {
        val m = Regex("""(-?\d{1,2}\.\d{3,})\s*,\s*(-?\d{1,3}\.\d{3,})""").find(text) ?: return null
        val la = m.groupValues[1].toDoubleOrNull() ?: return null
        val lo = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (la in -90.0..90.0 && lo in -180.0..180.0) la to lo else null
    }

    /** Distancia en metros entre dos puntos. */
    fun meters(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.first - a.first); val dLng = Math.toRadians(b.second - a.second)
        val h = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(a.first)) * Math.cos(Math.toRadians(b.first)) * Math.sin(dLng / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(h))
    }

    /** "a 600 m del cliente" / "a 2.4 km del cliente" (si el cliente mandó su ubicación). */
    fun distanceText(lat: Double, lng: Double, mapLink: String): String? {
        val c = coordsIn(mapLink) ?: return null
        val m = meters(lat to lng, c)
        return if (m < 1000) "a ${(Math.round(m / 50.0) * 50).coerceAtLeast(50)} m del cliente" else "a ${String.format(java.util.Locale.US, "%.1f", m / 1000)} km del cliente"
    }

    /** El teléfono para "Llamar". */
    fun telUrl(phone: String): String? = phone.filter { it.isDigit() || it == '+' }.takeIf { it.count(Char::isDigit) >= 7 }?.let { "tel:$it" }

    /** Solo se manda la ubicación con el permiso encendido y mientras el pedido va en camino (se para al entregarlo). */
    fun sendsLocation(share: Boolean, status: String) = share && status == DeliveryStatus.OUT

    // ---------------- Reglas del cobro ----------------

    /**
     * Lo que impide cobrar así (null = se puede). [courier]: las reglas del mensajero si quien cobra es un mensajero.
     * [creditLimit] y [owed]: el límite de crédito del cliente y lo que ya debe (para el fiao).
     */
    fun chargeProblem(
        method: String, total: Long, received: Long, courier: CourierRules?, clientId: Long?, clientName: String, creditLimit: Long, owed: Long, sym: String,
    ): String? = when (method) {
        PaymentMethods.CASH -> if (received in 1 until total) "Lo que recibiste no alcanza: faltan ${Money.format(total - received, sym)}" else null
        PaymentMethods.CARD -> if (courier != null && !courier.canCard) "No tienes permiso para cobrar con tarjeta: pídele al cliente efectivo o transferencia" else null
        PaymentMethods.TRANSFER -> null
        PaymentMethods.CREDIT -> creditProblem(total, courier, clientId, clientName, creditLimit, owed, sym)
        else -> "Elige cómo pagó"
    }

    /** El fiao: el mensajero con permiso, un cliente con crédito aprobado y sin pasar su límite. */
    fun creditProblem(total: Long, courier: CourierRules?, clientId: Long?, clientName: String, creditLimit: Long, owed: Long, sym: String): String? = when {
        courier != null && !courier.canCredit -> "No tienes permiso para dar fiao: cobra en efectivo, tarjeta o transferencia"
        clientId == null -> "Para dar fiao el pedido debe ser de un cliente con crédito"
        creditLimit <= 0 -> "$clientName no tiene crédito aprobado. Ponle un límite de crédito en su ficha."
        owed + total > creditLimit -> "Pasa el límite de crédito de $clientName: debe ${Money.format(owed, sym)} y su límite es ${Money.format(creditLimit, sym)}"
        else -> null
    }

    /** "Devuelve: RD$550.00" (efectivo). */
    fun change(total: Long, received: Long): Long = (received - total).coerceAtLeast(0)

    // ---------------- Cuadre del mensajero ----------------

    /**
     * El cuadre: [delivered] son sus pedidos entregados del día; [pending], los cobrados en efectivo que no ha entregado en
     * la caja (de cualquier día); [pendingTransfers], cuántas transferencias de esos pedidos faltan por confirmar.
     * Los envíos ganados: lo que cobra por envío por cada entrega o, por zona, lo que se cobró de envío en cada pedido.
     */
    fun cuadre(delivered: List<DeliveryRow>, pending: List<DeliveryRow>, rules: CourierRules, pendingTransfers: Int = 0): CourierDay {
        fun sum(m: String) = delivered.filter { it.method == m }.sumOf { it.paid }
        return CourierDay(
            count = delivered.size, cash = sum(PaymentMethods.CASH), card = sum(PaymentMethods.CARD), transfer = sum(PaymentMethods.TRANSFER),
            transferPending = pendingTransfers, credit = sum(PaymentMethods.CREDIT),
            fees = if (rules.byZone) delivered.sumOf { it.fee } else delivered.size * rules.fee,
            inHand = pending.sumOf { it.paid }, pendingIds = pending.map { it.id },
        )
    }

    /** Lo que el cuadre necesita de cada pedido. */
    data class DeliveryRow(val id: Long, val method: String, val paid: Long, val fee: Long)

    fun row(d: com.vitrinapos.db.Delivery) = DeliveryRow(d.id, d.method, d.paid, d.fee)

    // ---------------- Permisos y red ----------------

    fun permissionFor(op: Op.DeliveryOp): List<Permission> = when (op) {
        // Tomar y preparar el pedido: quien vende (o prepara pedidos para la caja).
        is Op.SaveDelivery, is Op.WeighDelivery -> listOf(Permission.SELL, Permission.ORDER_PREPARE)
        // Cambiar el estado: la tienda o el mensajero ("Salir con este").
        is Op.MoveDelivery -> listOf(Permission.SELL, Permission.ORDER_PREPARE, Permission.DELIVER)
        // Cobrar en la puerta y devolverlo: el mensajero (o la tienda si lo entrega en el mostrador).
        is Op.ChargeDelivery, is Op.ReturnDelivery -> listOf(Permission.DELIVER, Permission.SELL)
        // Recibir el efectivo del mensajero: quien maneja la caja.
        is Op.HandoverDelivery -> listOf(Permission.CASH)
        is Op.DeliveryLocation -> listOf(Permission.DELIVER)
        is Op.SaveCourier -> listOf(Permission.USERS)
    }

    /**
     * Lo que se revisa además del permiso: dar fiao desde la tienda pide "Vender a crédito" (el mensajero, su permiso
     * "Puede dar fiao", que se revisa con su ficha al aplicarla); el mensajero solo sale, cobra o devuelve.
     */
    fun deny(op: Op.DeliveryOp, role: String, can: (Permission) -> Boolean): String? {
        if (role == Roles.COURIER) {
            if (op is Op.SaveDelivery || op is Op.WeighDelivery || op is Op.HandoverDelivery || op is Op.SaveCourier) return "El mensajero solo ve sus entregas"
            if (op is Op.MoveDelivery && op.status != DeliveryStatus.OUT) return "El mensajero solo puede salir con el pedido"
            return null
        }
        if (op is Op.ChargeDelivery && op.method == PaymentMethods.CREDIT && !can(Permission.SELL_CREDIT)) return "No tienes permiso para vender a crédito"
        return null
    }

    /** Lo de los pedidos a domicilio: el principal de la red del local debe entenderlo. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.DeliveryOp

    /**
     * Vitrina Pedidos (red del local nivel 42): las notas de los productos dentro del pedido y la factura con RNC elegida al
     * cobrar. Un principal de antes las perdería (las líneas sin la nota, la venta con consumo).
     */
    fun needsNotesPrincipal(op: Op): Boolean = (op is Op.SaveDelivery && op.lines.any { it.note.isNotBlank() }) || (op is Op.ChargeDelivery && op.fiscal != null)

    fun oldNotesPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para las notas de los productos y la factura con RNC de los pedidos"

    // ---------------- Vitrina Pedidos: la factura con RNC al cobrar ----------------

    /** Cómo queda el comprobante de un pedido que pidió factura con RNC (lo que dice el cartel azul de Cobrar). */
    enum class RncState { READY, NO_NUMBERS, BAD_RNC, NO_FISCAL }

    /**
     * El comprobante que se elige solo al cobrar un pedido con "factura con RNC": crédito fiscal (E31) con su RNC y su nombre
     * si la facturación electrónica está encendida, el RNC es válido (como en Cobrar) y quedan números E31; si no, consumo.
     */
    data class RncPlan(val rnc: String, val name: String, val state: RncState) {
        /** Crédito fiscal ya elegido. */
        val credit: Boolean get() = state == RncState.READY
        /** "Colmado Méndez SRL · RNC 131-45678-2". */
        val who: String get() = listOf(name.trim(), "RNC " + com.vitrinapos.fiscal.TaxId.format(rnc)).filter { it.isNotBlank() }.joinToString(" · ")
    }

    fun rncPlan(rnc: String, name: String, fiscalEnabled: Boolean, hasCreditNumbers: Boolean): RncPlan {
        val d = com.vitrinapos.fiscal.TaxId.digits(rnc)
        val state = when {
            !fiscalEnabled -> RncState.NO_FISCAL
            !com.vitrinapos.fiscal.TaxId.check(d).valid -> RncState.BAD_RNC
            !hasCreditNumbers -> RncState.NO_NUMBERS
            else -> RncState.READY
        }
        return RncPlan(d, name.trim().take(120), state)
    }

    /** La línea del comprobante en el cartel azul. */
    fun rncText(state: RncState, consumo: Boolean = false): String = when {
        state == RncState.NO_FISCAL -> "La facturación electrónica no está encendida: si le das la factura con RNC, hazla aparte."
        state == RncState.NO_NUMBERS -> "No tienes comprobantes de crédito fiscal disponibles: se cobra con consumo"
        state == RncState.BAD_RNC -> "El RNC no es válido: corrígelo para el crédito fiscal o se cobra con consumo"
        consumo -> "Comprobante: Consumo (E32) — lo cambiaste. Puedes volver al crédito fiscal."
        else -> "Comprobante: Crédito fiscal (E31) — ya elegido. Puedes cambiarlo."
    }

    /**
     * El comprobante que llega con "Entregado y cobrado" (dentro de la transacción): solo con la facturación electrónica,
     * crédito fiscal con un RNC o cédula válida y un nombre; consumo sin datos. Lo demás no se acepta.
     */
    fun fiscalFor(choice: FiscalChoice?, fiscalEnabled: Boolean): FiscalChoice? {
        if (choice == null || !fiscalEnabled) return null
        return when (choice.type) {
            com.vitrinapos.fiscal.EcfType.CREDITO_FISCAL.code -> {
                val chk = com.vitrinapos.fiscal.TaxId.check(choice.rnc)
                if (!chk.valid) throw RuleException(chk.message.ifBlank { "Escribe el RNC del cliente para el crédito fiscal" })
                val name = choice.name.trim().take(120).ifBlank { throw RuleException("Escribe la razón social o el nombre del cliente para el crédito fiscal") }
                FiscalChoice(choice.type, chk.digits, name)
            }
            com.vitrinapos.fiscal.EcfType.CONSUMO.code -> null
            else -> throw RuleException("Elige crédito fiscal o consumo")
        }
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar los pedidos a domicilio"

    /** El usuario (y el equipo) que pone quien recibe la operación. */
    fun stamp(op: Op.DeliveryOp, name: String, id: Long?, deviceId: String): Op = when (op) {
        is Op.SaveDelivery -> op.copy(userId = id, user = name, deviceId = deviceId)
        is Op.WeighDelivery -> op.copy(userId = id, user = name)
        is Op.MoveDelivery -> op.copy(userId = id, user = name)
        is Op.ChargeDelivery -> op.copy(userId = id, user = name, deviceId = deviceId)
        is Op.ReturnDelivery -> op.copy(userId = id, user = name)
        is Op.HandoverDelivery -> op.copy(userId = id, user = name, deviceId = deviceId)
        is Op.DeliveryLocation -> op.copy(userId = id, user = name)
        is Op.SaveCourier -> op.copy(userId = id, user = name)
    }

    internal fun apply(r: Repository, op: Op.DeliveryOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.SaveDelivery -> JsonPrimitive(saveDeliveryLocal(op, deviceTime(op.at, now)))
            is Op.WeighDelivery -> { weighDeliveryLocal(op, now); JsonNull }
            is Op.MoveDelivery -> { moveDeliveryLocal(op, deviceTime(op.at, now)); JsonNull }
            is Op.ChargeDelivery -> JsonPrimitive(chargeDeliveryLocal(op, deviceTime(op.at, now)))
            is Op.ReturnDelivery -> { returnDeliveryLocal(op, deviceTime(op.at, now)); JsonNull }
            is Op.HandoverDelivery -> JsonPrimitive(handoverDeliveryLocal(op, deviceTime(op.at, now)))
            is Op.DeliveryLocation -> { deliveryLocationLocal(op, now); JsonNull }
            is Op.SaveCourier -> { saveCourierLocal(op, now); JsonNull }
        }
    }

    /** Lo que sale en la actividad (la ubicación de cada minuto no se anota). */
    internal fun describe(r: Repository, op: Op.DeliveryOp): Pair<String, String>? = with(r) {
        val sym = currentSettings().currencySymbol
        fun num(id: Long) = db.deliveryQueries.byId(id).executeAsOneOrNull()?.let { "#${it.number} · ${it.clientName}" } ?: "pedido"
        when (op) {
            is Op.SaveDelivery -> (if (op.id == null) "Tomó un pedido a domicilio" else "Cambió un pedido a domicilio") to listOf(op.clientName.trim(), op.address.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
            is Op.WeighDelivery -> "Pesó un pedido a domicilio" to num(op.id)
            is Op.MoveDelivery -> "Pedido a domicilio: ${DeliveryStatus.label(op.status).lowercase()}" to (num(op.id) + if (op.reason.isNotBlank()) " · ${op.reason.trim()}" else "")
            is Op.ChargeDelivery -> "Entregó y cobró un pedido a domicilio" to "${num(op.id)} · ${op.method}"
            is Op.ReturnDelivery -> "Pedido a domicilio: no lo recibió" to "${num(op.id)} · ${op.reason.trim()}"
            is Op.HandoverDelivery -> "Recibió el efectivo de un mensajero" to "${db.appUserQueries.selectById(op.courierId).executeAsOneOrNull()?.name ?: "Mensajero"} · ${Money.format(op.amount, sym)}"
            is Op.DeliveryLocation -> null
            is Op.SaveCourier -> "Cambió lo del mensajero" to (db.appUserQueries.selectById(op.courierUserId).executeAsOneOrNull()?.name ?: "")
        }
    }
}
