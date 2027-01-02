package com.vitrinapos.data

import com.vitrinapos.db.SaleOrder
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Estados de un pedido de "Vender y cobrar en caja". */
object OrderStatus {
    const val OPEN = "OPEN"
    const val PAID = "PAID"
    const val DELIVERED = "DELIVERED"
    const val VOID = "VOID"
    const val EXPIRED = "EXPIRED"

    fun label(s: String) = when (s) {
        OPEN -> "Esperando pago"; PAID -> "Pagado"; DELIVERED -> "Entregado"; VOID -> "Anulado"; EXPIRED -> "Vencido"; else -> s
    }

    /** El estado del pedido como se dice: un pedido cobrado cuya venta se anuló es "Anulado (se anuló su venta)". */
    fun label(o: SaleOrder) = if (saleVoided(o)) "Anulado (se anuló su venta)" else label(o.status)

    /**
     * Se anuló la venta con que se cobró: queda VOID con su venta puesta (los equipos viejos lo ven "Anulado", con el
     * motivo [Orders.SALE_VOIDED]).
     */
    fun saleVoided(o: SaleOrder) = o.status == VOID && o.saleId != null

    /** "Anulado (se anuló su venta) · 10 dic 3:40 p. m. · Ana": el estado con la fecha y quién (si se sabe). */
    fun detail(o: SaleOrder): String = listOfNotNull(
        label(o),
        o.voidedAt?.takeIf { o.status == VOID }?.let { Time.dateTime(it) },
        o.voidedBy.takeIf { o.status == VOID && it.isNotBlank() },
    ).joinToString(" · ")
}

/** Lo que hace cada equipo con los pedidos (Configuración → Cobrar en caja). */
@Serializable
data class OrderStation(
    val id: String,
    val name: String,
    /** "Computadora", "Celular", "Tableta" o lo que se escriba (es solo para reconocerlo). */
    val kind: String = "",
    val sells: Boolean = true,
    val charges: Boolean = true,
    val delivers: Boolean = false,
)

/**
 * Vender y cobrar en caja: el vendedor arma el pedido y lo envía a la caja; el cliente pasa a pagar con su número.
 *
 * **Números de pedido.** La nube (o el equipo principal de la red) da "P-0001", "P-0002"… y vuelve a empezar cada día:
 * cortos para decirlos en voz alta y únicos en el día aunque vendan varios equipos, porque los da uno solo.
 * Un equipo sin conexión no puede pedir el siguiente: usa su propio número con el código de 2 letras del equipo,
 * "P-K7-01", "P-K7-02"… (sale de su identificador: dos equipos no chocan entre sí ni con los de la nube, que no llevan
 * letras). Ese número ya está impreso en el papelito, así que se queda igual cuando el pedido llega a la nube.
 * Lo que identifica al pedido para conciliarlo es su [SaleOrder.uid] (va en el QR): si llega dos veces (la cola del
 * vendedor y la caja que lo escaneó) es el mismo pedido.
 *
 * **Nombre para llamarlo** (ver [callName]): el cliente dice en la caja su número y su nombre ("P-0157, Juan Méndez"),
 * porque a veces hay dos personas con el mismo nombre o el número se confunde. En la TV sale abreviado (ver [tvName]).
 *
 * **QR sin internet** (ver [qr] y [fromQr]): el papelito y la pantalla del pedido llevan el pedido entero, comprimido.
 */
object Orders {
    /** El pedido lo creó la caja leyendo el QR del papelito. */
    const val SOURCE_QR = "qr"

    /** "Anulado (…)" → "anulado (…)", para decirlo dentro de una frase. */
    fun lowerFirst(text: String) = text.replaceFirstChar { it.lowercase() }

    /** Motivo del pedido cuando se anula la venta con que se cobró. */
    const val SALE_VOIDED = "Se anuló su venta"

    // ---------- Red del local: el equipo principal ----------

    /**
     * Lo que el equipo principal de la red tiene que entender para que funcione Cobrar en caja (los pedidos y anotar
     * los equipos). Un principal con una versión vieja no los conoce: el equipo los guarda en la cola hasta que lo
     * actualicen (el pedido queda como sin conexión, con su QR).
     */
    fun needsNewPrincipal(op: Op) = op is Op.CreateOrder || op is Op.VoidOrder || op is Op.DeliverOrder || op is Op.CallOrder ||
        op is Op.ExpireOrders || op is Op.RegisterStation

    /** El aviso cuando el principal tiene una versión vieja. */
    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar Cobrar en caja"

    // ---------- Llamar el pedido en la TV ----------

    /** Por qué no se puede llamar el pedido en la TV: la pantalla se abre por internet, desde la nube. */
    const val TV_NEEDS_CLOUD = "La pantalla en la TV necesita la cuenta en la nube"

    /**
     * Llamar el pedido en la TV solo funciona con la cuenta en la nube: un negocio que trabaja solo en la red del local
     * (o en un solo equipo) no tiene la TV. [role]: el modo de red de este equipo (NetRole).
     */
    fun tvCallAvailable(role: String) = role == NetRole.CLOUD

    /** Lo más que lleva el QR (líneas de productos): con más no cabe legible en un papelito de 58 mm. */
    const val QR_MAX_LINES = 40

    /** Opciones de "El pedido vence en" (minutos; 0 = nunca; -1 = al cerrar el día). */
    val expiryOptions = listOf(30, 60, 120, 240, -1, 0)

    fun expiryLabel(m: Int) = when (m) {
        0 -> "Nunca"; -1 -> "Al cerrar el día"; 30 -> "30 minutos"; 60 -> "1 hora"; else -> if (m % 60 == 0) "${m / 60} horas" else "$m minutos"
    }

    /** Si la caja puede cambiar precios del pedido: sí, con el PIN de un administrador o no. */
    const val PRICES_YES = "YES"
    const val PRICES_PIN = "PIN"
    const val PRICES_NO = "NO"
    fun pricesLabel(p: String) = when (p) { PRICES_YES -> "Sí"; PRICES_NO -> "No"; else -> "Con PIN" }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val lines = ListSerializer(CartLine.serializer())

    fun encodeItems(l: List<CartLine>): String = json.encodeToString(lines, l)
    fun items(o: SaleOrder): List<CartLine> = runCatching { json.decodeFromString(lines, o.items) }.getOrDefault(emptyList())

    /** Cuántos artículos lleva (lo pesado cuenta como uno, como el carrito). */
    fun count(l: List<CartLine>): Double = l.sumOf { if (it.scale.isNotBlank() || it.qty % 1.0 != 0.0) 1.0 else it.qty }

    fun day(ms: Long) = Time.local(ms).date.toString()

    // ---------- Nombre para llamarlo ----------

    /** Lo más largo que se guarda del nombre para llamarlo (es para decirlo en voz alta: corto). */
    const val CALL_NAME_MAX = 40

    const val WALK_IN = "Consumidor final"

    /** Lo que se le dice al vendedor si envía el pedido de un consumidor final sin nombre. */
    const val CALL_NAME_MISSING = "Escribe a nombre de quién es el pedido: el cliente lo dice en la caja con su número"

    /** El nombre con que se llama por defecto: el del cliente (vacío si es consumidor final). */
    fun defaultCallName(clientName: String?): String =
        clientName.orEmpty().trim().takeIf { it.isNotEmpty() && !it.equals(WALK_IN, ignoreCase = true) }.orEmpty().take(CALL_NAME_MAX)

    /** El nombre para llamar al cliente del pedido (los pedidos de antes no lo tienen: el de su cliente). */
    fun callName(o: SaleOrder): String = callName(o.callName, o.clientName)
    fun callName(callName: String, clientName: String): String = callName.trim().ifBlank { defaultCallName(clientName) }

    private val particles = setOf("de", "del", "la", "las", "los", "y", "da", "do", "dos", "van", "von")

    /**
     * El nombre como sale en la TV (una pantalla que ve todo el mundo): el primer nombre y la inicial del apellido,
     * "Juan Méndez" → "Juan M.". Así el cliente se reconoce sin que el local entero lea su nombre completo; si dos que
     * esperan se llaman igual, los distingue el número, que sale grande encima.
     * El apellido es la última palabra si son 2 o 3 ("Juan Carlos Méndez" → "Juan M."), la tercera si son 4 o más
     * ("María José Pérez Gómez" → "María P."); "de", "del", "la"… no cuentan ("Ana de la Cruz" → "Ana C."). Un solo
     * nombre sale igual ("Pedro").
     */
    fun tvName(name: String): String {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return ""
        val first = words.first().take(16).replaceFirstChar { it.uppercaseChar() }
        val rest = words.drop(1).filter { it.lowercase() !in particles && it.first().isLetter() }
        if (rest.isEmpty()) return first
        val last = if (words.size >= 4 && rest.size >= 2) rest[1] else rest.last()
        return "$first ${last.first().uppercaseChar()}."
    }

    /** La búsqueda de la caja: por número, nombre para llamarlo, cliente o vendedor. */
    fun matches(o: SaleOrder, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val code = normalize(q)
        if (code != null && barcode(o.number) == code) return true
        val f = fold(q)
        return listOf(o.number, callName(o), o.clientName, o.sellerName).any { fold(it).contains(f) }
    }

    /** Sin acentos y en minúscula: "Méndez" se encuentra escribiendo "mendez". */
    private fun fold(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    fun online(seq: Long) = "P-" + seq.toString().padStart(4, '0')

    /** Código corto del equipo (una letra y un número) para los pedidos que hace sin conexión. */
    fun deviceCode(deviceId: String): String {
        val letters = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val h = deviceId.hashCode().toLong() and 0x7fffffff
        return "${letters[(h % letters.length).toInt()]}${(h / letters.length) % 10}"
    }

    fun offline(deviceId: String, seq: Long) = "P-${deviceCode(deviceId)}-" + seq.toString().padStart(2, '0')

    /** El número sin guiones (el del código de barras del papelito): "P0157", "PK703". */
    fun barcode(number: String) = number.replace("-", "").uppercase()

    /** Lo escaneado o escrito ("p-157", "P0157", "157") como lo guarda [barcode]; null si no parece un pedido. */
    fun normalize(text: String): String? {
        val t = text.trim().uppercase().replace(" ", "").replace("-", "")
        Regex("^P?0*(\\d{1,6})$").find(t)?.let { return "P" + it.groupValues[1].padStart(4, '0') }
        Regex("^P([A-Z]\\d)(\\d{1,4})$").find(t)?.let { return "P" + it.groupValues[1] + it.groupValues[2].padStart(2, '0') }
        return null
    }

    fun looksLikeCode(text: String) = text.trim().startsWith(QR_PREFIX) || Regex("^[Pp]-?(\\d{1,6}|[A-Za-z]\\d-?\\d{1,4})$").matches(text.trim())

    /** Cuándo vence un pedido hecho a [at] según la configuración (null = no vence). */
    fun expiresAt(at: Long, minutes: Int): Long? = when {
        minutes == 0 -> null
        minutes < 0 -> Time.addDays(Time.startOfDay(at), 1) - 1
        else -> at + minutes * 60_000L
    }

    /** "hace 9 min" y su color: verde (menos de 5), amarillo (menos de 20) y rojo. */
    fun waited(createdAt: Long, now: Long = Time.now()): Pair<String, Int> {
        val m = ((now - createdAt) / 60_000).coerceAtLeast(0)
        val text = when {
            m < 1 -> "ahora"
            m < 60 -> "hace $m min"
            else -> "hace ${m / 60} h ${m % 60} min"
        }
        return text to when { m < 5 -> 0; m < 20 -> 1; else -> 2 }
    }

    /** "vence en 5 min" cuando faltan 10 minutos o menos (null si falta más o no vence). */
    fun dueSoon(o: SaleOrder, now: Long = Time.now()): String? {
        val e = o.expiresAt ?: return null
        val m = (e - now) / 60_000
        return if (m in 0..10) "vence en ${m.coerceAtLeast(1)} min" else null
    }

    // ---------- Lo que hace cada equipo ----------

    private val stationList = ListSerializer(OrderStation.serializer())
    fun stations(s: AppSettings): List<OrderStation> = runCatching { json.decodeFromString(stationList, s.orderStations) }.getOrDefault(emptyList())
    fun encodeStations(l: List<OrderStation>) = Json.encodeToString(stationList, l)

    /** Lo que hace este equipo; si todavía no está en la lista: la computadora vende y cobra, el celular solo vende. */
    fun station(s: AppSettings, deviceId: String, name: String, desktop: Boolean): OrderStation =
        stations(s).firstOrNull { it.id == deviceId } ?: OrderStation(deviceId, name, if (desktop) "Computadora" else "Celular", sells = true, charges = desktop)

    // ---------- QR del pedido (sin internet) ----------

    const val QR_PREFIX = "VPP1:"

    /** Lo que lleva el QR (y lo que la caja crea al leerlo). */
    data class QrOrder(
        val uid: String, val number: String, val createdAt: Long, val sellerId: Long?, val sellerName: String,
        val clientId: Long?, val clientName: String, val ecfType: Int, val note: String, val lines: List<QrLine>,
        /** El nombre para llamarlo (vacío en un QR de antes). */
        val callName: String = "",
    )
    data class QrLine(val productId: Long?, val code: String, val qty: Double, val price: Long, val packQty: Double)

    private fun clean(s: String, max: Int) = s.replace('|', '/').replace('\n', ' ').trim().take(max)
    private fun n36(v: Long?) = v?.toString(36).orEmpty()
    private fun qty(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()

    /**
     * El pedido en el QR. Antes de comprimir es una línea de texto con "|" entre los campos:
     *
     *   VP1|uid|número|creado (minutos, base 36)|id del vendedor|nombre del vendedor|id del cliente|nombre del cliente|tipo de e-CF|nota|líneas|nombre para llamarlo
     *
     * y las líneas separadas por ",": `id*cantidad*precio` (id y precio en centavos, en base 36), con `*unidades` al final
     * si es una presentación (una funda de 300). Un producto creado sin internet (su id todavía es provisional) va por su
     * código: `c:CÓDIGO*cantidad*precio`. Se comprime (deflate) y va en Base64 con "VPP1:" adelante.
     *
     * El "nombre para llamarlo" se agregó después, al final: una caja vieja lee los primeros 11 campos y no lo ve (el
     * pedido le sirve igual), y un QR viejo sin ese campo se lee con el nombre vacío (se usa el del cliente). Un campo
     * nuevo siempre va al final, sin cambiar "VP1".
     * Null si tiene más de [QR_MAX_LINES] líneas (no cabría): ese pedido se busca por su número.
     */
    fun qr(o: SaleOrder): String? = qr(QrOrder(
        o.uid, o.number, o.createdAt, o.sellerId, o.sellerName, o.clientId, o.clientName, o.ecfType.toInt(), o.note,
        items(o).map { QrLine(it.productId, it.code, it.qty, it.price, it.packQty) }, callName(o),
    ))

    fun qr(q: QrOrder): String? {
        if (q.lines.size > QR_MAX_LINES || q.lines.isEmpty()) return null
        val items = q.lines.joinToString(",") { l ->
            val id = if (l.productId != null && !OfflineQueue.isProvisional(l.productId)) n36(l.productId) else "c:" + clean(l.code, 20).replace(",", "").replace("*", "")
            "$id*${qty(l.qty)}*${n36(l.price)}" + if (l.packQty != 1.0) "*${qty(l.packQty)}" else ""
        }
        val text = listOf(
            "VP1", clean(q.uid, 40), clean(q.number, 12), n36(q.createdAt / 60_000), n36(q.sellerId), clean(q.sellerName, 30),
            n36(q.clientId), clean(q.clientName, 40), q.ecfType.toString(), clean(q.note, 80), items, clean(q.callName, CALL_NAME_MAX),
        ).joinToString("|")
        val d = Deflater(Deflater.BEST_COMPRESSION)
        d.setInput(text.toByteArray(Charsets.UTF_8)); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return QR_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** Lee el QR del papelito (null si no es de un pedido o está dañado). */
    fun fromQr(text: String): QrOrder? = runCatching {
        val t = text.trim()
        if (!t.startsWith(QR_PREFIX)) return null
        val raw = Base64.getUrlDecoder().decode(t.removePrefix(QR_PREFIX))
        val inf = Inflater(); inf.setInput(raw)
        val out = ByteArrayOutputStream(); val buf = ByteArray(1024)
        while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break; out.write(buf, 0, n) }
        inf.end()
        val f = out.toString(Charsets.UTF_8).split('|')
        if (f.size < 11 || f[0] != "VP1") return null
        fun l36(s: String) = s.takeIf { it.isNotBlank() }?.toLong(36)
        val lines = f[10].split(',').filter { it.isNotBlank() }.map { e ->
            val p = e.split('*')
            val byCode = p[0].startsWith("c:")
            QrLine(if (byCode) null else p[0].toLong(36), if (byCode) p[0].removePrefix("c:") else "", p[1].toDouble(), p[2].toLong(36), p.getOrNull(3)?.toDouble() ?: 1.0)
        }
        QrOrder(f[1], f[2], (l36(f[3]) ?: 0) * 60_000, l36(f[4]), f[5], l36(f[6]), f[7], f[8].toIntOrNull() ?: 0, f[9], lines, f.getOrNull(11).orEmpty())
    }.getOrNull()
}
