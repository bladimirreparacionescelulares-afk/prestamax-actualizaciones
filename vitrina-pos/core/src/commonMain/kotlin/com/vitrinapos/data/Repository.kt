package com.vitrinapos.data

import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.daysUntil

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.Area
import com.vitrinapos.db.Branch
import com.vitrinapos.db.BranchStock
import com.vitrinapos.db.CashSession
import com.vitrinapos.db.Category
import com.vitrinapos.db.Client
import com.vitrinapos.db.WashTicket
import com.vitrinapos.db.Product
import com.vitrinapos.db.Quote
import com.vitrinapos.db.QuoteItem
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import com.vitrinapos.db.SaleOrder
import com.vitrinapos.db.StockMove
import com.vitrinapos.db.Supplier
import com.vitrinapos.db.VitrinaDb
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.RowCodec
import com.vitrinapos.platform.CorePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToLong

/** Una línea del carrito o de una cotización. */
@Serializable
data class CartLine(
    val productId: Long?,
    val name: String,
    val code: String,
    val qty: Double,
    val price: Long,
    val cost: Long,
    val taxable: Boolean,
    val imagePath: String?,
    val trackStock: Boolean,
    val service: Boolean = false,
    /** IMEI o números de serie de las unidades vendidas (productos con IMEI). */
    val serials: List<String> = emptyList(),
    /** Tarjeta de regalo que se vende en esta línea (su código). */
    val giftCode: String = "",
    /** Unidades que saca del inventario cada una de esta línea (una funda = 300). 1 = por unidad. */
    val packQty: Double = 1.0,
    /**
     * La puso el carrito solo al repartir las sueltas en la forma más barata: una oferta ("3 por 5") o una presentación
     * al precio de la funda (100 sueltas = 1 funda). Se vuelve a repartir cuando cambian las sueltas. La presentación que
     * se eligió o se escaneó va con false.
     */
    val deal: Boolean = false,
    /** Vino de una etiqueta de báscula (su código de barras): el peso no se cambia a mano. */
    val scale: String = "",
    /** Tasa de ITBIS del producto (16 = reducida); null = la del negocio. Exento es [taxable] = false. */
    val taxRate: Double? = null,
    /**
     * Áreas del negocio: el área del producto al venderlo. null = sin área o equipo anterior a las áreas (la venta toma el
     * área del producto al guardarse).
     */
    val areaId: Long? = null,
    /**
     * Ofertas y descuentos: el precio normal del producto cuando la línea se vende rebajada (0 = sin rebaja). Sale tachado
     * en el carrito y en el ticket con lo rebajado ("Oferta" o "Descuento 10 %").
     */
    val listPrice: Long = 0,
    /**
     * Servicios con "Precio y costo al vender" (65): lo que se escribió al venderlo ("Samsung A15 · 356789…"). Sale debajo
     * de la línea en el carrito y en el ticket. Una línea así nunca se junta con otra.
     */
    val detail: String = "",
    /** Descuento del producto (72): el por ciento con que se rebajó la línea (0 = oferta o sin rebaja; vale con [listPrice]). */
    val listPct: Int = 0,
    /** Promociones (74): la puso la caja al cobrar (el precio ya va rebajado; ver Promotions.saleLines). Null en el carrito. */
    val promo: PromoTag? = null,
    /**
     * Venta al por mayor (85): 0 = precio de detalle, [Wholesale.GENERAL_LINE] = por mayor con el % general,
     * [Wholesale.FIXED_LINE] = precio fijo por mayor. Lo pone el carrito solo (ver [Wholesale.reprice]).
     */
    val wholesale: Int = 0,
    /** Venta al por mayor: el precio de detalle de la línea (sale tachado y da "Ahorra"); 0 si no va por mayor. */
    val retailPrice: Long = 0,
    /**
     * Vitrina Pedidos: la nota del cliente para este producto ("Picado en presas, sin pellejo"). Va con la línea del pedido
     * a domicilio (en el pedido, el papel para preparar y el mensajero); al cobrarlo pasa al detalle de la línea de la venta
     * (ver [Delivery.withNotes]). Vacía en Vender.
     */
    val note: String = "",
) {
    /** El precio de detalle de la línea (el de siempre si no va por mayor): con él el carrito junta las líneas del mismo producto. */
    val basePrice: Long get() = if (wholesale > 0 && retailPrice > 0) retailPrice else price

    /** Lo que el cliente se ahorra por comprar al por mayor en esta línea. */
    val wholesaleSaving: Long get() = if (wholesale > 0 && retailPrice > price) Math.round((retailPrice - price) * qty) else 0

    /** Lo que el cliente se ahorra con la oferta o el descuento en esta línea (0 si no está rebajada o le cambiaron el precio). */
    val offerSaving: Long get() = if (listPrice > price && price > 0) Math.round((listPrice - price) * qty) else 0

    /** Unidades del inventario que lleva la línea. */
    val units: Double get() = qty * packQty

    val amount: Long get() = LineInput(qty, price, taxable).amount

    /** La línea para calcular los totales. */
    val input: LineInput get() = LineInput(qty, price, taxable, taxRate)

    /** Tasa de ITBIS que paga (0 = exenta). */
    fun rate(business: Double): Double = Itbis.lineRate(taxable, taxRate, business)

    companion object {
        /** Una línea del producto al precio de venta de ahora (el de la oferta mientras vale, con el normal en [listPrice]). */
        fun of(p: Product, qty: Double = 1.0, serials: List<String> = emptyList(), now: Long = Time.now()) = CartLine(
            productId = p.id, name = p.fullName, code = p.code, qty = qty, price = Offers.effectivePrice(p, now), cost = p.cost,
            taxable = p.taxable == 1L, imagePath = p.imagePath, trackStock = p.trackStock == 1L, service = p.isService == 1L,
            serials = serials, taxRate = p.taxRate, listPrice = Offers.listPrice(p, now), listPct = Offers.discountPctNow(p, now),
        )

        /**
         * [count] de una presentación u oferta del producto: precio y costo de la presentación completa. [auto]: la puso el
         * carrito al repartir las sueltas (ver [deal]).
         */
        fun ofPack(p: Product, k: Pack, count: Double = 1.0, sym: String = "", auto: Boolean = k.deal) = CartLine(
            productId = p.id, name = "${p.fullName} · ${k.label(sym)}", code = k.code.ifBlank { p.code }, qty = count, price = k.price,
            cost = Math.round(p.cost * k.qty), taxable = p.taxable == 1L, imagePath = p.imagePath, trackStock = p.trackStock == 1L,
            packQty = k.qty, deal = auto, taxRate = p.taxRate,
        )
    }
}

/** Nombre con la variante: "iPhone 13 · Azul 128 GB". */
val Product.fullName: String get() = if (variantName.isBlank()) name else "$name · $variantName"
val Product.isSerialized: Boolean get() = serialized == 1L

@Serializable
data class PurchaseLine(
    val productId: Long, val qty: Double, val unitCost: Long, val serials: List<String> = emptyList(), val lots: List<LotIn> = emptyList(),
    /**
     * Carnicería (66): cuánto, en qué unidad y a cuánto se compró (10 kg a RD$420 el kilo); [qty] y [unitCost] van en la
     * unidad de venta (22.046 lb a RD$190.51). Con [buyQty] > 0, la línea cuesta exactamente [buyQty] × [buyCost].
     */
    val buyQty: Double = 0.0, val buyUnit: String = "", val buyCost: Long = 0,
) {
    /** Lo que cuesta la línea en la factura (centavos). */
    val total: Long get() = if (buyQty > 0) Math.round(buyQty * buyCost) else Math.round(qty * unitCost)
}

@Serializable
data class CountLine(val productId: Long, val counted: Double, val expected: Double)

/** Un artículo de una transferencia entre sucursales (con sus IMEI si se controlan por unidad). */
@Serializable
data class TransferLine(val productId: Long, val qty: Double, val serials: List<String> = emptyList())

/** Estado de una transferencia entre sucursales. */
object TransferStatus {
    const val IN_TRANSIT = "EN_CAMINO"
    const val RECEIVED = "RECIBIDA"
    const val DIFFERENT = "DIFERENTE"
    const val CANCELLED = "CANCELADA"
    fun label(s: String) = when (s) {
        IN_TRANSIT -> "En camino"; RECEIVED -> "Recibida"; DIFFERENT -> "Llegó diferente"; CANCELLED -> "Cancelada"; else -> s
    }
}

@Serializable
data class ReturnLine(val saleItemId: Long, val qty: Double, val restock: Boolean = true, val serials: List<String> = emptyList())

/** Estados de una unidad con IMEI. */
object UnitStatus {
    const val AVAILABLE = "DISPONIBLE"
    const val SOLD = "VENDIDO"
    const val LOST = "MERMA"
    const val RETURNED = "DEVUELTO_PROVEEDOR"
    const val IN_TRANSIT = "EN_CAMINO"
    fun label(s: String) = when (s) {
        AVAILABLE -> "En existencia"; SOLD -> "Vendido"; LOST -> "Merma"; RETURNED -> "Devuelto al proveedor"; IN_TRANSIT -> "En camino a otra sucursal"; else -> s
    }
}

/** Motivos de merma. */
object LossReason {
    val all = listOf("Dañado", "Vencido", "Robo o pérdida", "Uso interno", "Regalo o muestra", "Garantía del proveedor")
}

/** Comprobantes fiscales de compra: NCF (B01, B11…) o e-NCF (E31…). Devuelve null si es válido, o el problema. */
fun ncfProblem(ncf: String): String? {
    val t = ncf.trim().uppercase()
    if (t.isEmpty()) return null
    return when {
        Regex("B(01|02|03|04|11|12|13|14|15|16|17)\\d{8}").matches(t) -> null
        Regex("E(31|32|33|34|41|43|44|45|46|47)\\d{10}").matches(t) -> null
        t.startsWith("B") -> "Un NCF tiene 11 caracteres: B01 y 8 números"
        t.startsWith("E") -> "Un e-NCF tiene 13 caracteres: E31 y 10 números"
        else -> "El NCF empieza por B o E (por ejemplo B0100000123)"
    }
}

@Serializable
data class ProductDraft(
    val id: Long?,
    val name: String,
    val code: String,
    val categoryId: Long?,
    val supplierId: Long?,
    val cost: Long,
    val price: Long,
    val initialStock: Double,
    val minStock: Double,
    val unit: String,
    val taxable: Boolean,
    val trackStock: Boolean,
    val imagePath: String?,
    val description: String,
    /** Servicio (mano de obra, instalación…): no lleva existencias y en el e-CF va como servicio. */
    val isService: Boolean = false,
    /** Cada unidad lleva su IMEI o número de serie. */
    val serialized: Boolean = false,
    /** Productos que son variantes del mismo (color, capacidad…) comparten el grupo. */
    val variantGroup: String = "",
    val variantName: String = "",
    /** Centro de masajes: paquete de sesiones (0 = no es paquete) y días que dura (0 = no vence). */
    val sessions: Int = 0,
    val sessionDays: Int = 0,
    /** Membresía mensual: las sesiones se renuevan cada mes (se vende otra vez al renovar). */
    val membership: Boolean = false,
    /** Membresía: las sesiones que sobran pasan al mes siguiente. */
    val rollover: Boolean = false,
    /** Presentaciones y ofertas. null = no se tocan (pantallas que no las manejan). */
    val packs: List<Pack>? = null,
    /** Lavadero: precios por tamaño de vehículo y minutos. null = no se tocan. */
    val washPrices: WashPrices? = null,
    /** Lavadero: membresía o paquete de lavados que se vende. null = no se toca. */
    val washPlan: WashPlan? = null,
    /** Báscula: código de báscula y días que dura. null = no se tocan. */
    val scale: ScaleInfo? = null,
    /** Venta por peso con la báscula conectada: tara, peso mínimo y "Pesables". null = no se tocan (equipos anteriores). */
    val weigh: WeighInfo? = null,
    /** Farmacia: principio activo, concentración, forma, laboratorio y receta. null = no se tocan. */
    val drug: DrugInfo? = null,
    /**
     * Tasa de ITBIS: 18 (normal) o 16 (reducida). null = no se toca (pantallas y equipos anteriores).
     * Exento es [taxable] = false (con 0 aquí).
     */
    val taxRate: Double? = null,
    /** Áreas del negocio: el área del producto. null = no se toca (pantallas y equipos anteriores); 0 = sin área. */
    val areaId: Long? = null,
    /** Ofertas: precio de oferta y hasta qué día. null = no se toca (pantallas y equipos anteriores). */
    val offer: OfferInfo? = null,
    /**
     * Descuento (72): el por ciento y hasta qué día. null = no se toca (pantallas y equipos anteriores). Uno u otro: si se
     * guarda una oferta, el descuento se borra, y al revés.
     */
    val discount: DiscountInfo? = null,
    /** Servicios: "Precio y costo al vender" y el detalle que se pide. null = no se toca (pantallas y equipos anteriores). */
    val askPrice: AskPrice? = null,
    /** Carnicería: "La compro por" y si es una pieza para despiezar. null = no se toca (pantallas y equipos anteriores). */
    val meat: MeatInfo? = null,
    /** Venta al por mayor (85): cómo se vende por mayor y desde cuántas unidades. null = no se toca (pantallas y equipos anteriores). */
    val wholesale: WholesaleInfo? = null,
    /**
     * Reservas separadas: "Se reserva en Masajes" (sale en la página de masajes). null = no se toca (pantallas y equipos
     * anteriores, y la ficha cuando no se cambió: así un principal de antes no la pierde).
     */
    val bookSpa: Boolean? = null,
)

/** Lo que pasó al poner descuento a varios: cuántos cambiaron, a cuántos se les quitó la oferta y los que no (debajo del costo). */
data class DiscountBatch(val done: Int, val replaced: Int, val skipped: List<String>)

@Serializable
data class EntryLine(val productId: Long, val qty: Double, val newCost: Long?)

/**
 * El primer recibo de una venta a crédito: lo que el cliente dejó al comprar. No es una deuda cobrada (se pagó en el momento
 * de la venta), así que "Cobrado este mes" de Por cobrar no lo cuenta.
 */
const val INITIAL_PAYMENT_NOTE = "Abono inicial"

fun com.vitrinapos.db.CreditPayment.isInitial(): Boolean = note == INITIAL_PAYMENT_NOTE

object PaymentMethods {
    const val CASH = "Efectivo"
    const val CARD = "Tarjeta"
    const val TRANSFER = "Transferencia"
    /** Venta a crédito: el cliente paga después (con abonos). */
    const val CREDIT = "Crédito"
    /** Toda la venta se pagó con tarjetas de regalo. */
    const val GIFT = "Tarjeta de regalo"
    /** Pago combinado: varias formas en un mismo cobro (cada una con su monto en salePay). */
    const val COMBINED = "Combinado"
    /** Toda la venta se pagó con el saldo a favor del cliente (o una devolución que va a su saldo). */
    const val SALDO = "Saldo a favor"
    /**
     * Taller: el abono que el cliente dejó en efectivo y se guardó en la caja sin registrarlo ("Ya está en la caja"). Ese
     * dinero ya se contó al abrir la caja: entra a la orden y a Ventas, pero no se suma otra vez al efectivo de la caja.
     */
    const val IN_DRAWER = "Efectivo · ya estaba en la caja"
    val all = listOf(CASH, CARD, TRANSFER)
}

object QuoteStatus {
    const val DRAFT = "BORRADOR"
    const val SENT = "ENVIADA"
    const val ACCEPTED = "ACEPTADA"
    const val SOLD = "VENDIDA"
    val all = listOf(DRAFT, SENT, ACCEPTED, SOLD)
    fun label(s: String) = when (s) {
        DRAFT -> "Borrador"; SENT -> "Enviada"; ACCEPTED -> "Aceptada"; SOLD -> "Vendida"; else -> s
    }
}

/** Estados de una cita del centro de masajes. */
object AppointmentStatus {
    const val PENDING = "PENDING"
    const val CONFIRMED = "CONFIRMED"
    const val ARRIVED = "ARRIVED"
    const val IN_ROOM = "IN_ROOM"
    const val DONE = "DONE"
    const val NO_SHOW = "NO_SHOW"
    const val CANCELLED = "CANCELLED"
    val all = listOf(PENDING, CONFIRMED, ARRIVED, IN_ROOM, DONE, NO_SHOW, CANCELLED)
    fun label(s: String) = when (s) {
        PENDING -> "Por confirmar"; CONFIRMED -> "Confirmada"; ARRIVED -> "Llegó"; IN_ROOM -> "En cabina"; DONE -> "Terminada"
        NO_SHOW -> "No vino"; CANCELLED -> "Cancelada"; else -> s
    }
}

/** Resumen del centro de masajes (fase C). */
data class SpaReport(
    val sessions: Int, val sessionsValue: Long, val packagesSold: Int, val packagesValue: Long, val gifts: Int,
    val appointmentsDone: Int, val noShows: Int, val prepaidSessions: Long, val prepaidValue: Long,
    val expiring: List<Pair<com.vitrinapos.db.ClientPackage, Client?>>, val toRenew: List<Pair<Client, Long>>,
)

/**
 * Terapeuta, su comisión (en %), su horario y su almuerzo (minutos del día; null = sin límite). El almuerzo dura una hora.
 * [userId]: su ficha de empleado (Recursos Humanos, 92): sus vacaciones y permisos aprobados tapan la agenda.
 */
data class Therapist(val name: String, val pct: Int, val start: Int? = null, val end: Int? = null, val lunch: Int? = null, val userId: Long? = null) {
    /** El terapeuta no trabaja en [from, to) (minutos del día): fuera de su horario o en el almuerzo. */
    fun offDuring(from: Int, to: Int): String? {
        if (start != null && from < start) return "entra a las ${Clock.label(start)}"
        if (end != null && to > end) return "sale a las ${Clock.label(end)}"
        if (lunch != null && from < lunch + LUNCH && to > lunch) return "almuerza de ${Clock.label(lunch)} a ${Clock.label(lunch + LUNCH)}"
        return null
    }
    companion object { const val LUNCH = 60 }
}

/** Lo que hizo un terapeuta en un período: sesiones, su valor, la comisión y las propinas. */
data class TherapistReport(val name: String, val sessions: Int, val value: Long, val pct: Int, val commission: Long, val tips: Long = 0)

/** Servicio sugerido en "Prepara tu centro". */
data class SpaPreset(
    val name: String, val detail: String, val price: Long, val minutes: Int = 60,
    val sessions: Int = 0, val days: Int = 0, val membership: Boolean = false,
) {
    companion object {
        /** Los más comunes en RD (precios en centavos). */
        val defaults = listOf(
            SpaPreset("Masaje relajante 60 min", "Sesión suelta", 180_000),
            SpaPreset("Masaje descontracturante 60 min", "Sesión suelta", 220_000),
            SpaPreset("Piedras calientes 90 min", "Sesión suelta", 280_000, minutes = 90),
            SpaPreset("Paquete relajante · 10 sesiones", "Vence en 6 meses · ahorra 2 sesiones", 1_440_000, sessions = 10, days = 180),
            SpaPreset("Membresía mensual · 4 sesiones", "Se renueva cada mes", 600_000, sessions = 4, days = 30, membership = true),
            SpaPreset("Limpieza facial 45 min", "Sesión suelta", 150_000, minutes = 45),
        )
    }
}

/** Resumen del día del centro de masajes (panel de la agenda y el inicio). */
data class SpaToday(
    val appointments: Int, val roomsFree: Int, val rooms: Int, val toConfirmTomorrow: Int,
    val birthdays: List<Pair<Client, Long>>, val toRenew: List<Pair<Client, Long>>,
)

/** Estado de un paquete de sesiones o de una sesión usada (centro de masajes). */
object SpaStatus {
    const val OK = "OK"
    const val VOID = "ANULADO"
}

/** Estado de un abono a crédito. */
object CreditStatus {
    const val OK = "OK"
    const val VOID = "ANULADO"
}

object SaleStatus {
    const val OK = "OK"
    const val VOID = "ANULADA"
}

object MoveType {
    const val SALE = "VENTA"
    const val ENTRY = "ENTRADA"
    const val ADJUST = "AJUSTE"
    const val VOID = "ANULACION"
    const val INITIAL = "INICIAL"
    const val PURCHASE = "COMPRA"
    const val PURCHASE_VOID = "COMPRA_ANULADA"
    const val LOSS = "MERMA"
    const val COUNT = "CONTEO"
    const val RETURN = "DEVOLUCION"
    const val TRANSFER_OUT = "TRASLADO_SALIDA"
    const val TRANSFER_IN = "TRASLADO_ENTRADA"
    const val GIFT = "CANJE_REGALO"
    /** Piezas del taller (65): salen al agregarlas a una orden y vuelven si no se usaron. */
    const val WORKSHOP = "TALLER"
    /** Carnicería (66): sale la pieza (cerdo entero) y entran sus cortes. */
    const val BREAKDOWN = "DESPIECE"
    fun label(t: String) = when (t) {
        // Recetas y producción (77): lo que entra al producir y lo que se usa de cada ingrediente.
        Recipes.MOVE_IN -> "Producción"; Recipes.MOVE_USE -> "Usado en producción"
        WORKSHOP -> "Taller"
        BREAKDOWN -> "Despiece"
        GIFT -> "Entregado por tarjeta de regalo"
        TRANSFER_OUT -> "Enviado a otra sucursal"; TRANSFER_IN -> "Recibido de otra sucursal"
        SALE -> "Venta"; ENTRY -> "Entrada"; ADJUST -> "Ajuste"; VOID -> "Anulación"; INITIAL -> "Stock inicial"
        PURCHASE -> "Compra"; PURCHASE_VOID -> "Compra anulada"; LOSS -> "Merma"; COUNT -> "Conteo físico"; RETURN -> "Devolución"
        else -> t
    }
}

/** Número visible de una venta. Las ventas sin conexión llevan número provisional: P1, P2… */
fun saleNumberText(n: Long): String = if (n < 0) "P${-n}" else n.toString().padStart(4, '0')
val Sale.label: String get() = if (number < 0) "Venta pendiente P${-number}" else "Venta #$number"

/** Cómo trabaja este equipo en la red. */
object NetRole {
    const val SOLO = "solo"
    const val SERVER = "server"
    const val CLIENT = "client"
    /** Conectado a la nube de Vitrina POS. */
    const val CLOUD = "cloud"
}

/** Lo implementa el cliente de red: envía operaciones e imágenes al equipo principal. */
interface RemoteGateway {
    /** Lanza IOException si no hay conexión con el principal. */
    suspend fun execute(op: Op, opId: String): JsonElement
    /** Hay cambios guardados sin conexión en la cola: que se envíen ya si hay red (no espera). */
    fun sendPending() {}
    /** A nombre de otra persona que puso su PIN en este equipo (en la nube pide su sesión; en la red local es igual). */
    suspend fun executeAs(userId: Long, pin: String, op: Op, opId: String): JsonElement = execute(op, opId)
    suspend fun uploadImage(name: String, file: File)
    /** Recursos Humanos: un archivo guardado en la nube o el principal (los documentos se bajan solo al verlos). */
    suspend fun downloadImage(name: String): ByteArray? = null
    /** Ya se sabe que no hay conexión (la última vez falló la red): cobrar no espera, guarda la venta aquí (2.7e). */
    val knownOffline: Boolean get() = false
    /** Ventas viejas que este equipo no guarda: se piden a la nube o al principal (2.7f). */
    suspend fun history(q: com.vitrinapos.net.HistoryQuery): List<com.vitrinapos.net.Change> = emptyList()

    /** Nómina y cédulas en un equipo compartido: pide ya lo de Recursos Humanos que le falta a este equipo (renueva la sesión si venció). */
    fun refreshHr() {}
}

/** Una página de cambios para un equipo: los cambios, hasta dónde llega y si hay más. */
data class ChangesPage(val changes: List<com.vitrinapos.net.Change>, val last: Long, val more: Boolean)

/** Un cambio hecho sin conexión que la nube no aceptó al enviarlo (se deshizo en el equipo). */
@Serializable
data class OfflineNotice(val at: Long, val what: String, val why: String)

/**
 * Respuestas de la nube que dicen "así no se puede" (no se arreglan esperando): el cambio de la cola se deshace.
 * El 426 (versión vieja: hay que actualizar la app) NUNCA va aquí: la venta hecha sin internet espera en la cola
 * y se envía al actualizar. No se deshace.
 */
private val REJECTED = setOf(400, 403, 404, 409, 410, 422)

/**
 * Un cambio de la cola que todavía no se puede enviar (por ejemplo, un pedido y el principal de la red tiene una versión
 * vieja): se queda en la cola y los demás siguen.
 */
class KeepInQueue(message: String) : Exception(message)

/** Sin conexión. [maybeApplied]: la petición salió y se cortó la respuesta; pudo haberse aplicado (2.7b). */
class OfflineException(message: String, val maybeApplied: Boolean = false, val revoked: Boolean = false) : IOException(message)

/** Marca el trabajo que sale de un toque en pantalla (cada toque, el suyo): ver Repository.once. */
class UiTap : kotlin.coroutines.AbstractCoroutineContextElement(UiTap) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<UiTap>
}

/** Un toque repetido del mismo botón: se detiene sin hacer nada (como una cancelación, no muestra error). */
class RepeatedTap : kotlinx.coroutines.CancellationException("")

/** Ventana en la que la misma operación, ya hecha, se toma como toque repetido. */
const val REPEAT_MS = 2_500L

/** Una regla del negocio impide la operación (caja cerrada, sin stock…). El mensaje se muestra tal cual. */
open class RuleException(message: String) : IllegalStateException(message)

/** Esta versión de la app ya no puede cobrar ni guardar cambios: hay que actualizarla (versión mínima obligatoria). */
class MustUpdateException(message: String) : RuleException(message)

/** La sucursal Principal: a ella pasa todo lo que había antes de las sucursales. */
const val MAIN_BRANCH = 1L

/** Problema con el nombre de un usuario (null si está bien). Debe tener letras: así no se confunde con un PIN. */
/** Revisa la ficha del empleado: lo que no cuadra se dice en palabras sencillas. */
fun userProfileProblem(p: Op.SetUserProfile): String? {
    fun digits(x: String) = x.count { it.isDigit() }
    return when {
        p.phone.isNotBlank() && digits(p.phone) !in 7..15 -> "Revisa el teléfono"
        p.emergencyPhone.isNotBlank() && digits(p.emergencyPhone) !in 7..15 -> "Revisa el teléfono de emergencia"
        p.cedula.isNotBlank() && digits(p.cedula) != 11 -> "La cédula tiene 11 números"
        p.hiredAt < 0 || p.hiredAt > Time.now() + 366L * 24 * 3600 * 1000 -> "Revisa la fecha de entrada"
        p.photo.length > 80 || p.photo.any { !(it.isLetterOrDigit() || it in "_.-") } -> "La foto no es válida"
        else -> null
    }
}

/** Cédula dominicana con guiones: 001-1234567-8. */
fun formatCedula(x: String): String {
    val d = x.filter { it.isDigit() }
    return if (d.length == 11) "${d.take(3)}-${d.substring(3, 10)}-${d.last()}" else x.trim()
}

fun userNameProblem(name: String): String? = when {
    name.isBlank() -> "Escribe el nombre de la persona"
    name.none { it.isLetter() } -> "Escribe el nombre de la persona, no números"
    else -> null
}

/** Tipos de movimiento de efectivo en la caja. */
object CashMoveType {
    const val IN = "ENTRADA"
    const val OUT = "SALIDA"
    const val EXPENSE = "GASTO"
    const val REFUND = "DEVOLUCION"
    /** Depósito al banco (Caja y bancos): sale de la caja y entra a una cuenta. */
    const val DEPOSIT = "DEPOSITO"
    fun label(t: String) = when (t) { IN -> "Entrada"; OUT -> "Retiro"; EXPENSE -> "Gasto"; REFUND -> "Devolución"; DEPOSIT -> "Depósito al banco"; else -> t }
    fun sign(t: String) = if (t == IN) 1 else -1
}

/**
 * Datos de un negocio. [keepLists]: listas completas en memoria para las pantallas (productos, clientes…).
 * La nube no tiene pantallas: con false no las carga y cada negocio abierto ocupa poca memoria (2.7a).
 */
class Repository(val platform: CorePlatform, private val keepLists: Boolean = true) {
    /** Lista para las pantallas; en la nube queda vacía (ver [keepLists]). */
    private fun <T> screenList(make: () -> StateFlow<List<T>>): StateFlow<List<T>> = if (keepLists) make() else MutableStateFlow(emptyList())

    private val scope = CoroutineScope(SupervisorJob() + platform.io)
    /**
     * Antes de abrir la base (y de poner al día su esquema) se revisa que no la haya abierto una versión más nueva de la
     * app: si fue así, no se toca y la app muestra "Esta computadora ya usaba una versión más nueva" (ver DataGuard).
     */
    val driver: SqlDriver = run { DataGuard.check(platform); platform.createDriver() }
    val db = VitrinaDb(driver)

    init {
        RowCodec.installTriggers(driver)
    }
    val imagesDir: File = File(platform.dataDir, "images").apply { mkdirs() }
    val docsDir: File = File(platform.dataDir, "documentos").apply { mkdirs() }
    internal val io get() = platform.io

    /** Todas las escrituras pasan por aquí, una a la vez. */
    val writeLock = Any()

    /**
     * Escritura con el candado y, si SQLite responde "ocupado" (otra conexión escribió justo entre la lectura y la escritura
     * de la transacción), se reintenta: la transacción ya se deshizo, así que repetirla es seguro (2.7a).
     */
    private inline fun <T> locked(block: () -> T): T {
        var wait = 15L
        repeat(6) {
            try {
                return synchronized(writeLock) { block() }
            } catch (e: Exception) {
                if (!isBusy(e)) throw e
                Thread.sleep(wait); wait *= 2
            }
        }
        return synchronized(writeLock) { block() }
    }

    private fun isBusy(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.any { c -> (c.message ?: "").let { it.contains("SQLITE_BUSY") || it.contains("database is locked") } }

    // ---------- Datos propios de este equipo ----------

    val meta: StateFlow<Map<String, String>> = db.syncQueries.metaAll().asFlow().mapToList(io)
        .map { rows -> rows.associate { it.key to it.content } }
        .stateIn(scope, SharingStarted.Eagerly, db.syncQueries.metaAll().executeAsList().associate { it.key to it.content })

    /**
     * Ya se cerró (al cambiar de negocio, cerrar la sesión de la cuenta o restaurar una copia la base se cierra y se
     * borra del equipo). Una pantalla que todavía lea de este negocio en ese instante recibe "nada" en vez de un error.
     */
    @Volatile var closed = false
        private set

    fun metaGet(key: String): String? =
        if (closed) null else db.syncQueries.metaAll().executeAsList().firstOrNull { it.key == key }?.content

    /** Toda escritura va con el candado: en WAL, dos conexiones escribiendo a la vez dan "database is locked". */
    fun metaPut(key: String, value: String) { if (!closed) synchronized(writeLock) { db.syncQueries.metaPut(key, value) } }

    val deviceId: String = metaGet("deviceId") ?: UUID.randomUUID().toString().also { metaPut("deviceId", it) }

    init {
        // Esta versión abrió la base: queda anotado para que una versión más vieja instalada encima no la abra.
        if (platform.guardsAppVersion) DataGuard.stamp(this)
    }

    val role: String get() = meta.value["role"] ?: metaGet("role") ?: NetRole.SOLO

    /** Sucursal en la que está este equipo (2.2). Sin elegir, la Principal. */
    val branchId: Long get() = metaGet("branchId")?.toLongOrNull() ?: MAIN_BRANCH

    /** Sucursal de la operación que se está aplicando: la del equipo que la hizo. */
    @Volatile private var opBranch: Long = MAIN_BRANCH

    init {
        // Cajas abiertas antes de que existiera el trabajo en red pertenecen a este equipo.
        if (role != NetRole.CLIENT) db.cashSessionQueries.claimOrphans(deviceId)
        // Toda base que guarda los datos (sola, principal o la de la nube) tiene la sucursal Principal.
        if (role != NetRole.CLIENT && role != NetRole.CLOUD && db.branchQueries.selectById(MAIN_BRANCH).executeAsOneOrNull() == null)
            synchronized(writeLock) {
                driver.execute(null, "INSERT OR IGNORE INTO branch(id, name, address, phone, active, createdAt) VALUES ($MAIN_BRANCH, 'Principal', '', '', 1, 0)", 0)
            }
    }

    init {
        // Caja y bancos: lo que se movió desde las tarjetas en la Fase 1 deja de salir como cobros por depositar.
        runCatching { markOldCardMoves() }
    }

    /** Se asigna cuando este equipo está conectado a un principal. */
    @Volatile var remote: RemoteGateway? = null

    /**
     * Versión mínima obligatoria: ya pasó la fecha y esta versión es vieja. Con el mensaje puesto, no se cobra ni se guarda
     * nada (tampoco sin internet); se puede ver todo. Lo pone la app; null = trabaja normal.
     */
    @Volatile var mustUpdate: String? = null

    /** Lanza [MustUpdateException] si esta versión ya no puede guardar cambios (anotar en la actividad sí se puede). */
    private fun checkVersion(op: Op) {
        val msg = mustUpdate ?: return
        if (op !is Op.LogEvent) throw MustUpdateException(msg)
    }

    /** Facturación electrónica de este equipo. */
    val fiscal: Fiscal by lazy { Fiscal(this) }

    /** Usuario que está usando la app (null si no hay usuarios configurados). */
    val currentUser = MutableStateFlow<AppUser?>(null)
    internal val userName: String get() = currentUser.value?.name ?: ""

    /** Sube cada vez que cambian los datos; el principal lo usa para avisar a los demás. */
    val changeSignal = MutableStateFlow(db.syncQueries.maxSeq().executeAsOne())

    // ---------- Datos compartidos ----------

    // Solo la parte de "meta" que importa: el cursor de sincronización cambia a cada rato y no debe rearmar la configuración ni el catálogo.
    val settings: StateFlow<AppSettings> = combine(db.settingQueries.selectAll().asFlow().mapToList(io), meta.map { localSettings(it) }.distinctUntilChanged()) { rows, local ->
        AppSettings.fromMap(rows.associate { it.key to it.content } + local).also { RepairStatus.configure(it.repairStatuses) }
    }.conflate().stateIn(
        scope, SharingStarted.Eagerly,
        AppSettings.fromMap(db.settingQueries.selectAll().executeAsList().associate { it.key to it.content } + localSettings(meta.value))
            .also { RepairStatus.configure(it.repairStatuses) },
    )

    /** Lee la configuración directamente de la base (sin esperar al flujo), para hacer cumplir reglas. */
    fun currentSettings(): AppSettings {
        // Se lee siempre la tabla (así es exacta aun dentro de una transacción), pero solo se vuelve a armar si cambió algo (2.7e).
        // Los de este equipo también de la tabla: el flujo [meta] se pone al día un instante después de guardar, y leído justo
        // después devolvía el valor de antes (una prueba del ponchador lo pescó en GitHub).
        val map = db.settingQueries.selectAll().executeAsList().associate { it.key to it.content } +
            localSettings(db.syncQueries.metaAll().executeAsList().associate { it.key to it.content })
        settingsCache?.let { (m, s) -> if (m == map) return s }
        return AppSettings.fromMap(map).also { settingsCache = map to it }
    }
    @Volatile private var settingsCache: Pair<Map<String, String>, AppSettings>? = null

    private fun localSettings(m: Map<String, String>) =
        m.filterKeys { it.startsWith("s.") }.mapKeys { it.key.removePrefix("s.") }

    /** Productos con la existencia de la sucursal de este equipo (en product.stock está el total del negocio). */
    private val catalog = Catalog(db)
    private val catalogTick = MutableStateFlow(0L)

    // Se pone al día por partes: una venta ya no vuelve a leer todo el catálogo (2.7e, ver Catalog).
    val products: StateFlow<List<Product>> = screenList {
        driver.addListener("product", "branchStock", listener = { catalogTick.value++ })
        combine(catalogTick, meta.map { branchOf(it) }.distinctUntilChanged()) { _, branch -> branch }
            .conflate()
            .map { branch -> catalog.refresh(branch) }
            .stateIn(scope, SharingStarted.Eagerly, catalog.refresh(branchId))
    }

    /** Veces que se leyó todo el catálogo (para las pruebas). */
    fun catalogFullLoads(): Int = catalog.fullLoads

    /** Vacía el registro de cambios; el catálogo recibe los productos que estaban en él cuando se confirme la transacción. */
    private fun clearChangeLog() {
        val keys = if (keepLists) catalog.keysToClear() else null
        db.syncQueries.clearChangeLog()
        if (keepLists) afterCommit { catalog.cleared(keys); catalogTick.value++ }
    }

    /** Corre [block] cuando se confirme la transacción en curso (o enseguida, si no hay ninguna). */
    private fun afterCommit(block: () -> Unit) {
        val t = driver.currentTransaction()
        if (t == null) block() else t.afterCommit(block)
    }

    /** Sucursales del negocio. */
    val branches: StateFlow<List<Branch>> = db.branchQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.branchQueries.selectAll().executeAsList())

    private fun branchOf(m: Map<String, String>) = m["branchId"]?.toLongOrNull() ?: MAIN_BRANCH

    /** Áreas del negocio (también las desactivadas), en su orden. */
    val areas: StateFlow<List<Area>> = db.areaQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.areaQueries.selectAll().executeAsList())

    /** La existencia de cada producto en la sucursal (sin filas de sucursal, todo es de la Principal). */
    private fun atBranch(ps: List<Product>, rows: List<BranchStock>, branch: Long): List<Product> {
        val withRows = rows.mapTo(HashSet()) { it.productId }
        val here = rows.filter { it.branchId == branch }.associate { it.productId to it.qty }
        return ps.map { p ->
            val q = here[p.id] ?: if (branch == MAIN_BRANCH && p.id !in withRows) p.stock else 0.0
            if (q == p.stock) p else p.copy(stock = q)
        }
    }

    /** Existencia de un producto en cada sucursal (para la ficha del producto). */
    suspend fun stockByBranch(productId: Long): Map<Long, Double> = withContext(io) {
        val rows = db.branchQueries.rowsOfProduct(productId).executeAsList()
        if (rows.isEmpty()) mapOf(MAIN_BRANCH to (db.productQueries.selectById(productId).executeAsOneOrNull()?.stock ?: 0.0))
        else rows.associate { it.branchId to it.qty }
    }

    /** Existencia del producto en una sucursal (dentro de una transacción). */
    fun stockAt(productId: Long, branch: Long = opBranch): Double {
        db.branchQueries.stockOf(productId, branch).executeAsOneOrNull()?.let { return it }
        if (branch != MAIN_BRANCH || db.branchQueries.rowsOfProduct(productId).executeAsList().isNotEmpty()) return 0.0
        return db.productQueries.selectById(productId).executeAsOneOrNull()?.stock ?: 0.0
    }

    /** Crea la fila de la sucursal; si el producto no tenía ninguna, lo que había queda en la Principal. */
    private fun ensureBranchRow(productId: Long, branch: Long) {
        if (db.branchQueries.rowsOfProduct(productId).executeAsList().isEmpty()) {
            val legacy = db.productQueries.selectById(productId).executeAsOneOrNull()?.stock ?: 0.0
            db.branchQueries.ensureRow("$productId:$MAIN_BRANCH", productId, MAIN_BRANCH, legacy)
        }
        db.branchQueries.ensureRow("$productId:$branch", productId, branch, 0.0)
    }

    /** Suma (o resta) existencias en una sucursal y en el total del producto. Todo cambio de stock pasa por aquí. */
    internal fun addStockAt(productId: Long, delta: Double, now: Long, branch: Long = opBranch) {
        ensureBranchRow(productId, branch)
        db.branchQueries.addQty(delta, "$productId:$branch")
        db.productQueries.addStock(delta, now, productId)
        if (delta < 0) fitLots(productId, branch, now)
    }

    /**
     * La hora en que pasó algo en el equipo (sin internet llega más tarde a la nube). Nunca en el futuro ni más de 3 días
     * atrás, por si el reloj del equipo está mal.
     */
    internal fun deviceTime(at: Long?, now: Long): Long = at?.coerceIn(now - 3 * 86_400_000L, now) ?: now

    // ---------- Farmacia: lotes y vencimientos (1.73) ----------

    /** Los lotes nunca suman más que la existencia: si bajó por otro motivo (ajuste, merma, conteo), salen los que vencen antes. */
    private fun fitLots(productId: Long, branch: Long, now: Long) {
        val lots = db.lotQueries.lotsOf(productId, branch).executeAsList()
        if (lots.isEmpty()) return
        var extra = lots.sumOf { it.qty } - stockAt(productId, branch).coerceAtLeast(0.0)
        for (l in lots) {
            if (extra <= 1e-9) break
            val take = minOf(extra, l.qty)
            db.lotQueries.setLotQty(l.qty - take, now, l.id)
            extra -= take
        }
    }

    /**
     * Al vender: se descuenta primero el lote que vence antes (sin los vencidos); lo que falte sale de lo que no tiene lote
     * y, si aun así falta, de los vencidos. Queda anotado de qué lote salió cada venta.
     */
    private fun consumeLots(productId: Long, units: Double, saleId: Long?, branch: Long, now: Long) {
        val lots = db.lotQueries.lotsOf(productId, branch).executeAsList()
        if (lots.isEmpty() || units <= 0) return
        val loose = (stockAt(productId, branch) - lots.sumOf { it.qty }).coerceAtLeast(0.0)
        var left = units
        fun take(l: com.vitrinapos.db.ProductLot, max: Double) {
            val q = minOf(max, l.qty)
            if (q <= 0) return
            db.lotQueries.setLotQty(l.qty - q, now, l.id)
            // Sin conexión no se anota de qué lote salió (lo anota la nube al recibir la venta y lo manda de vuelta).
            if (saleId != null) db.lotQueries.insertSaleLot(saleId, l.id, productId, q)
            left -= q
        }
        lots.filter { !Lots.expired(it.expiresAt, now) }.forEach { if (left > 1e-9) take(it, left) }
        left = (left - loose).coerceAtLeast(0.0)
        lots.filter { Lots.expired(it.expiresAt, now) }.forEach { if (left > 1e-9) take(db.lotQueries.lotById(it.id).executeAsOne(), left) }
    }

    /** Lo de una venta que vuelve (anulación o devolución) regresa a sus lotes, empezando por el que vence más tarde. */
    private fun restoreLots(saleId: Long, productId: Long?, units: Double?, now: Long) {
        var left = units ?: Double.MAX_VALUE
        val rows = db.lotQueries.saleLots(saleId).executeAsList().filter { productId == null || it.productId == productId }
            .sortedByDescending { r -> db.lotQueries.lotById(r.lotId).executeAsOneOrNull()?.expiresAt ?: 0 }
        for (r in rows) {
            if (left <= 1e-9) break
            val q = minOf(left, r.qty)
            db.lotQueries.lotById(r.lotId).executeAsOneOrNull()?.let { db.lotQueries.setLotQty(it.qty + q, now, it.id) }
            if (q >= r.qty - 1e-9) db.lotQueries.deleteSaleLot(r.id) else db.lotQueries.setSaleLotQty(r.qty - q, r.id)
            left -= q
        }
    }

    /** Entra un lote (o se suma al mismo lote con el mismo vencimiento). */
    private fun addLot(productId: Long, branch: Long, lot: LotIn, supplier: String, now: Long) {
        val code = lot.lot.trim().uppercase().take(30)
        if (code.isEmpty() || lot.qty <= 0) return
        val same = db.lotQueries.lotFind(productId, branch, code, lot.expiresAt).executeAsOneOrNull()
        if (same != null) db.lotQueries.setLotQty(same.qty + lot.qty, now, same.id)
        else {
            db.lotQueries.insertLot(productId, branch, code, lot.expiresAt, lot.qty, supplier.trim().take(80), now, now)
            tagBranch("productLot", db.lotQueries.lastId().executeAsOne(), branch)
        }
    }

    private fun saveLotLocal(op: Op.SaveLot, now: Long): Long {
        val code = op.lot.trim().uppercase().take(30)
        if (code.isEmpty()) throw RuleException("Escribe el número de lote")
        if (op.qty <= 0) throw RuleException("Escribe cuántas unidades tiene el lote")
        val p = db.productQueries.selectById(op.productId).executeAsOneOrNull() ?: throw RuleException("El producto no existe")
        val lots = db.lotQueries.lotsOf(p.id, opBranch).executeAsList()
        val others = lots.filter { it.id != op.id }.sumOf { it.qty }
        val here = stockAt(p.id)
        if (others + op.qty > here + 1e-9) throw RuleException("${p.fullName} tiene ${here.fmtQty()} en existencia y ${others.fmtQty()} ya están en otros lotes: este lote puede tener hasta ${(here - others).coerceAtLeast(0.0).fmtQty()}")
        return if (op.id == null) {
            val same = db.lotQueries.lotFind(p.id, opBranch, code, op.expiresAt).executeAsOneOrNull()
            if (same != null) { db.lotQueries.setLotQty(same.qty + op.qty, now, same.id); same.id }
            else {
                db.lotQueries.insertLot(p.id, opBranch, code, op.expiresAt, op.qty, "", now, now)
                db.lotQueries.lastId().executeAsOne().also { tagBranch("productLot", it) }
            }
        } else {
            db.lotQueries.lotById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese lote no existe")
            db.lotQueries.editLot(code, op.expiresAt, op.qty, now, op.id)
            op.id
        }
    }

    private fun removeLotLocal(op: Op.RemoveLot, now: Long) {
        val l = db.lotQueries.lotById(op.lotId).executeAsOneOrNull() ?: throw RuleException("Ese lote no existe")
        if (op.qty <= 0 || op.qty > l.qty + 1e-9) throw RuleException("El lote ${l.lot} tiene ${l.qty.fmtQty()} unidades")
        val p = db.productQueries.selectById(l.productId).executeAsOneOrNull() ?: throw RuleException("El producto no existe")
        val why = if (op.toSupplier) "Devuelto al proveedor${l.supplierName.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""}" else "Vencido"
        val note = listOf("Lote ${l.lot} · vence ${Lots.monthText(l.expiresAt)}", why, op.note.trim()).filter { it.isNotBlank() }.joinToString(" · ")
        // Primero el lote (así no se descuenta de otro al bajar la existencia).
        db.lotQueries.setLotQty(l.qty - op.qty, now, l.id)
        addStockAt(p.id, -op.qty, now, l.branchId)
        logMove(p.id, MoveType.LOSS, -op.qty, note, now, op.user, p.cost, branch = l.branchId)
    }

    private fun setStockAt(productId: Long, qty: Double, now: Long, branch: Long = opBranch) =
        addStockAt(productId, qty - stockAt(productId, branch), now, branch)

    /** Anota la sucursal en una fila recién creada (venta, caja, compra, IMEI…). */
    internal fun tagBranch(table: String, id: Long, branch: Long = opBranch) =
        driver.execute(null, "UPDATE $table SET branchId = ? WHERE id = ?", 2) { bindLong(0, branch); bindLong(1, id) }

    internal fun lastRowId(): Long = db.branchQueries.lastId().executeAsOne()

    val categories: StateFlow<List<Category>> = db.categoryQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.categoryQueries.selectAll().executeAsList())

    val clients: StateFlow<List<Client>> = screenList {
        db.clientQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.clientQueries.selectAll().executeAsList())
    }

    /** Saldo a favor de cada cliente que tiene (cliente → saldo). La suma es lo que el negocio les debe. */
    val creditBalances: StateFlow<Map<Long, Long>> = if (!keepLists) MutableStateFlow(emptyMap()) else
        db.clientCreditQueries.balances().asFlow().mapToList(io).map { l -> l.associate { it.clientId to (it.balance ?: 0L) } }
            .stateIn(scope, SharingStarted.Eagerly, db.clientCreditQueries.balances().executeAsList().associate { it.clientId to (it.balance ?: 0L) })

    /** El historial del saldo a favor de un cliente (lo más nuevo primero). */
    fun clientCreditFlow(clientId: Long) = db.clientCreditQueries.byClient(clientId).asFlow().mapToList(io)

    /** Los movimientos del saldo a favor de una venta (lo usado, el cambio guardado y lo que volvió), para el ticket. */
    suspend fun creditOfSale(saleId: Long) = withContext(io) { db.clientCreditQueries.bySale(saleId).executeAsList() }

    /** El saldo a favor de un cliente ahora. */
    suspend fun clientCreditBalance(clientId: Long): Long = withContext(io) { creditBalanceSync(clientId) }

    /** "Dar saldo" a un cliente (con su motivo). */
    suspend fun giveClientCredit(clientId: Long, amount: Long, note: String) {
        run(Op.GiveClientCredit(clientId, amount, note.trim(), userName, deviceId, at = Time.now()))
    }

    /** "Quitar saldo" a favor de un cliente (con su motivo): no toca la caja. */
    suspend fun removeClientCredit(clientId: Long, amount: Long, note: String) {
        run(Op.RemoveClientCredit(clientId, amount, note.trim(), userName, deviceId, at = Time.now()))
    }

    // ---------- Bajas (67): archivar clientes y desactivar o eliminar usuarios ----------

    /** Archivar (o recuperar) un cliente. */
    suspend fun setClientArchived(clientId: Long, archived: Boolean) { run(Op.SetClientArchived(clientId, archived)) }

    /** Saldo a favor y deuda de un cliente: con alguno de los dos no se archiva ni se elimina. */
    suspend fun clientBlock(clientId: Long): Bajas.ClientBlock = withContext(io) { clientBlockSync(clientId) }

    /** Lo que el cliente ya tiene en Vitrina (vacío = se puede eliminar). */
    suspend fun clientHistory(clientId: Long): List<String> = withContext(io) { clientHistorySync(clientId) }

    /** Lo que el usuario ya hizo en Vitrina (vacío = se puede eliminar). */
    suspend fun userHistory(userId: Long): List<String> = withContext(io) {
        db.appUserQueries.selectById(userId).executeAsOneOrNull()?.let { userHistorySync(it) } ?: emptyList()
    }

    /** Desactivar o reactivar un usuario (su historial se queda). */
    suspend fun setUserActive(userId: Long, active: Boolean) {
        run(Op.SetUserActive(userId, active, userName, currentUser.value?.id))
    }

    /** Eliminar un usuario que nunca hizo nada en Vitrina. */
    suspend fun deleteUser(userId: Long) { run(Op.DeleteUser(userId, currentUser.value?.id)) }

    /** "Devolver en efectivo" el saldo de un cliente: sale de la caja abierta de este equipo. */
    suspend fun cashOutClientCredit(clientId: Long, amount: Long, note: String = "") {
        run(Op.CashOutClientCredit(clientId, amount, note.trim(), deviceId, userName, at = Time.now()))
    }

    val suppliers: StateFlow<List<Supplier>> = screenList {
        db.supplierQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.supplierQueries.selectAll().executeAsList())
    }

    val users: StateFlow<List<AppUser>> = db.appUserQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.appUserQueries.selectAll().executeAsList())

    val quotes: StateFlow<List<Quote>> = screenList {
        db.quoteQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    val recentSales: StateFlow<List<Sale>> = screenList {
        db.saleQueries.selectRecent(200).asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    val openCash: StateFlow<CashSession?> = db.cashSessionQueries.selectOpen(deviceId).asFlow().mapToOneOrNull(io)
        .stateIn(scope, SharingStarted.Eagerly, null)

    val pendingSales: StateFlow<Long> = db.syncQueries.outboxCount().asFlow().mapToOne(io)
        .stateIn(scope, SharingStarted.Eagerly, 0)

    /** Empieza a enviar a la DGII en segundo plano (y, en una caja, a pedir números para trabajar sin conexión). */
    fun startFiscal() = fiscal.startWorker(scope)

    /** Comprobantes firmados que todavía no se envían a la DGII. */
    fun unsentFiscalDocs(): Long = db.fiscalQueries.pendingDocsOf(fiscal.env.name).executeAsList().count { it.status == EcfStatus.SIGNED }.toLong()

    fun close() {
        if (closed) return
        closed = true
        fiscal.stopWorker()
        scope.cancel()
        // Lo que estaba leyendo o guardando en ese momento termina antes de cerrar la base (como mucho 3 s).
        val job = scope.coroutineContext[kotlinx.coroutines.Job]
        val until = System.currentTimeMillis() + 3_000
        while (job != null && !job.isCompleted && System.currentTimeMillis() < until) Thread.sleep(20)
        synchronized(writeLock) { driver.close() }
    }

    // ================= Ejecutar operaciones =================

    /** Recursos Humanos (HrBook) ejecuta sus operaciones por aquí. */
    internal suspend fun runOp(op: Op, key: Any = op): JsonElement = run(op, key)

    /**
     * Una operación a nombre de otra persona que puso su PIN aquí (encender o apagar el ponchador con el PIN de quien
     * maneja Recursos Humanos): la nube o el principal revisan ese PIN. Trabajando solo, se aplica aquí.
     */
    internal suspend fun runOpAs(op: Op, userId: Long, pin: String): JsonElement {
        val r = remote ?: return run(op)
        return once(op) { remoteWork { r.executeAs(userId, pin, op, UUID.randomUUID().toString()) } }
    }

    private suspend fun run(op: Op, key: Any = op): JsonElement = once(key) {
        checkVersion(op)
        val r = remote
        if (r == null) withContext(io) { applyLocal(op) }
        else {
            // Nómina y cédulas en un equipo compartido: si a este equipo todavía le falta lo de Recursos Humanos (se está
            // bajando), una ficha o una nómina hecha con lo escondido borraría en la nube el salario, la cédula o la cuenta.
            HrPrivacy.needs(op)?.let { need ->
                if (withContext(io) { com.vitrinapos.net.HrSync.missing(this@Repository, need) }) {
                    r.refreshHr(); throw RuleException(if (role == NetRole.CLIENT) HrPrivacy.WAIT_TEXT_LOCAL else HrPrivacy.WAIT_TEXT)
                }
            }
            // Si se cortó la conexión mientras se guardaba y la persona lo intenta otra vez igual, se manda con el mismo
            // identificador: si la primera vez sí llegó, la nube no lo hace dos veces.
            val opId = synchronized(running) { uncertain.remove(key) } ?: UUID.randomUUID().toString()
            val canWait = OfflineQueue.allowed(op)
            if (!canWait && OfflineQueue.mentionsProvisional(Op.json.encodeToJsonElement(Op.serializer(), op)))
                throw RuleException("Esto se creó sin internet y todavía se está enviando a la nube. Espera unos segundos e inténtalo otra vez.")
            // Un lote que entró con una compra hecha sin internet tiene su número de la nube solo cuando la compra llega.
            val lotId = (op as? Op.SaveLot)?.id ?: (op as? Op.RemoveLot)?.lotId
            if (lotId != null && OfflineQueue.isProvisional(lotId))
                throw RuleException("Ese lote entró sin internet y todavía se está enviando a la nube. Espera unos segundos e inténtalo otra vez.")
            // Una reclamación toma las ventas con seguro que hay en la nube: si quedan ventas sin enviar, se espera a que lleguen.
            if (op is Op.CreateInsuranceClaim && withContext(io) { db.syncQueries.outboxCount().executeAsOne() } > 0) {
                r.sendPending()
                throw RuleException("Hay ventas hechas sin internet que todavía se están enviando a la nube. Espera unos segundos y crea la reclamación otra vez para que entren todas.")
            }
            // El principal de la red tiene una versión vieja y no entiende los pedidos: el pedido queda en este equipo
            // como sin conexión (con su QR) y se envía solo cuando lo actualicen.
            oldPrincipal.value?.let { name ->
                if (Orders.needsNewPrincipal(op)) {
                    if (canWait) return@once withContext(io) { applyOffline(op, opId) }
                    throw RuleException(Orders.oldPrincipalText(name))
                }
            }
            // Sin red (o con cambios esperando en la cola, para que lleguen en orden) se guarda aquí sin esperar (1.71).
            if (canWait && (r.knownOffline || withContext(io) { db.syncQueries.outboxCount().executeAsOne() } > 0)) {
                return@once withContext(io) { applyOffline(op, opId) }.also { r.sendPending() }
            }
            try {
                remoteWork { r.execute(op, opId) }
            } catch (e: OfflineException) {
                // Con el mismo identificador: si la nube sí lo había recibido, al enviarlo otra vez no se repite.
                // Un equipo al que le quitaron el acceso no guarda nada para después: nunca se enviaría.
                if (canWait && !e.revoked) return@once withContext(io) { applyOffline(op, opId) }
                if (e.maybeApplied) synchronized(running) { uncertain[key] = opId }
                throw e
            }
        }
    }

    /**
     * Red del local: el equipo principal tiene una versión que no entiende Cobrar en caja (los pedidos). Su nombre, o null
     * si lo entiende (o este equipo no está en una red del local). Lo pone el cliente de la red (SyncClient) con la versión
     * que dice el principal en cada respuesta, o cuando el principal no puede leer un pedido.
     */
    val oldPrincipal = MutableStateFlow<String?>(null)

    /** Ya se sabe que no hay conexión con la nube o el principal (para las notitas "Sin internet" de las pantallas). */
    val offlineNow: Boolean get() = remote?.knownOffline == true

    /** Operaciones que pudieron llegar a la nube cuando se cortó la red: su identificador, para reintentarlas sin duplicar. */
    private val uncertain = HashMap<Any, String>()

    /**
     * Un toque repetido no repite lo que hace el botón (doble clic, equipo o internet lentos). Solo cuenta para lo que
     * sale de un toque en pantalla ([UiTap]): la misma operación pedida por otro toque mientras se guarda, o en los
     * [keepMs] siguientes a que salió bien, no se ejecuta otra vez. Ese toque repetido se detiene en silencio
     * ([RepeatedTap]): sin mensajes ni pantallas de más; la pantalla del primero sigue normal.
     * Lo que la app hace por sí sola (o un mismo toque que repite algo a propósito) no se toca.
     */
    private suspend fun <T> once(key: Any, keepMs: Long = REPEAT_MS, block: suspend () -> T): T {
        val tap = kotlin.coroutines.coroutineContext[UiTap] ?: return block()
        val repeated = synchronized(running) {
            val now = System.currentTimeMillis()
            done.entries.removeIf { now - it.value.second > REPEAT_MS }
            val other = running[key]?.let { it != tap } == true || done[key]?.let { it.first != tap } == true
            if (!other) running[key] = tap
            other
        }
        if (repeated) throw RepeatedTap()
        var ok = false
        // La pantalla muestra "Guardando…" desde el toque (no solo mientras se habla con la nube): así nadie toca otra vez
        // creyendo que no pasó nada.
        working.update { it + 1 }
        try {
            return block().also { ok = true }
        } finally {
            working.update { it - 1 }
            synchronized(running) {
                if (running[key] == tap) running.remove(key)
                if (ok && keepMs > 0) done[key] = tap to System.currentTimeMillis()
            }
        }
    }

    private val running = HashMap<Any, UiTap>()
    private val done = HashMap<Any, Pair<UiTap, Long>>()

    /** Cuántas cosas se están guardando en la nube ahora mismo (la pantalla muestra que está trabajando). */
    val working = MutableStateFlow(0)

    private suspend fun <T> remoteWork(block: suspend () -> T): T {
        working.update { it + 1 }
        try { return block() } finally { working.update { it - 1 } }
    }

    private fun JsonElement.asId(): Long = jsonPrimitive.long

    /** Nombre de este equipo (para la actividad). */
    val localDeviceName: String get() = meta.value["deviceName"] ?: metaGet("deviceName") ?: platform.defaultDeviceName

    /**
     * Aplica una operación en la base de datos de este equipo (solo o principal).
     * [actor] y [device]: quién la hizo y desde qué equipo (por defecto, el usuario y el equipo de aquí).
     */
    fun applyLocal(op: Op, actor: String? = null, device: String? = null, branch: Long = branchId, opId: String = ""): JsonElement =
        applyLocalOnce(op, actor, device, branch, opId).first

    /** Como [applyLocal]; además dice si la operación ya se había aplicado antes (un reenvío con el mismo [opId]). */
    fun applyLocalOnce(incoming: Op, actor: String? = null, device: String? = null, branch: Long = branchId, opId: String = ""): Pair<JsonElement, Boolean> {
        var repeated = false
        val result = locked {
            opBranch = branch
            val now = Time.now()
            db.transactionWithResult<JsonElement> {
                // Una operación reenviada (corte de red, reintento) que ya se aplicó devuelve el mismo resultado sin aplicarse otra vez.
                // Se revisa y se anota dentro del mismo candado y la misma transacción: dos envíos iguales a la vez no pasan los dos (2.7a).
                if (opId.isNotBlank()) db.syncQueries.appliedGet(opId).executeAsOneOrNull()?.let { repeated = true; return@transactionWithResult Json.parseToJsonElement(it) }
                // Dos equipos cambiando el mismo producto o cliente: solo se guarda lo que cambió quien guarda (lo demás queda como
                // está ahora); si los dos cambiaron el mismo dato, queda este y se anota en la actividad.
                val (op, clash) = mergeEdits(incoming)
                // Se describe antes de aplicar, para ver los valores anteriores (precio viejo, nombre de lo que se borra…).
                val audit = runCatching { describe(op) }.getOrNull()
                // Cierre del año: lo de un año cerrado no se cambia.
                yearLock(op, now)
                val r = when (op) {
                    is Op.SaveSettings -> {
                        // Cambio de ambiente de la DGII: no con comprobantes sin enviar, y lo de antes queda en su ambiente.
                        op.values["fiscalEnv"]?.let { fiscal.beforeEnvChange(it) }
                        // Las páginas de reservas guardadas desde un equipo de antes no borran su Protección ni su Google Maps,
                        // y los terapeutas guardados desde uno de antes no pierden su ficha de empleado.
                        val pages = if (op.values.keys.any { it == "bookingWash" || it == "bookingSpa" || it == "spaTherapists" }) currentSettings() else null
                        op.values.forEach { (k, v) ->
                            val keep = when {
                                pages == null -> v
                                k == "bookingWash" -> Bookings.keepNewFields(pages.bookingWash, v)
                                k == "bookingSpa" -> Bookings.keepNewFields(pages.bookingSpa, v)
                                k == "spaTherapists" -> Therapists.keepFichas(pages.spaTherapists, v)
                                else -> v
                            }
                            db.settingQueries.upsert(k, keep)
                        }; JsonNull
                    }
                    is Op.FitModulesToType -> { TypeFit.apply(this@Repository, op); JsonNull }
                    is Op.SaveCategory -> JsonPrimitive(saveCategoryLocal(op))
                    is Op.DeleteCategory -> { deleteCategoryLocal(op); JsonNull }
                    is Op.SaveProduct -> JsonPrimitive(saveProductLocal(op, now))
                    is Op.DeleteProduct -> { if (op.unusedOnly) deleteUnusedLocal(op, now) else db.productQueries.deactivate(now, op.id); JsonNull }
                    is Op.SetProductPrices -> {
                        // Poner precios: solo el precio. La hora del cambio queda después de la de creación (así se sabe que ya tiene el precio del dueño).
                        var n = 0
                        for (c in op.prices.distinctBy { it.id }) {
                            if (c.price <= 0) continue
                            val p = db.productQueries.selectById(c.id).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: continue
                            db.productQueries.update(p.name, p.code, p.categoryId, p.supplierId, p.cost, c.price, p.minStock, p.unit, p.taxable, p.trackStock,
                                p.imagePath, p.description, maxOf(now, p.createdAt + 1), p.id)
                            n++
                        }
                        JsonPrimitive(n)
                    }
                    is Op.SetProductPhotos -> {
                        // Catálogo listo: solo a los que no tienen foto; la hora de cambio no se toca (no es un cambio del dueño).
                        var n = 0
                        for (ph in op.photos.distinctBy { it.id }) {
                            val image = java.io.File(ph.image).name.takeIf { it.isNotBlank() } ?: continue
                            val p = db.productQueries.selectById(ph.id).executeAsOneOrNull()?.takeIf { it.active == 1L && it.imagePath.isNullOrBlank() } ?: continue
                            db.productQueries.update(p.name, p.code, p.categoryId, p.supplierId, p.cost, p.price, p.minStock, p.unit, p.taxable, p.trackStock,
                                image, p.description, p.updatedAt, p.id)
                            n++
                        }
                        JsonPrimitive(n)
                    }
                    is Op.SetProductsTax -> {
                        val rate = if (op.taxable) Itbis.stored(op.rate, settings.value.taxRate) else null
                        var n = 0
                        for (pid in op.ids.distinct()) {
                            if (db.productQueries.selectById(pid).executeAsOneOrNull() == null) continue
                            db.productQueries.setTax(if (op.taxable) 1 else 0, rate, now, pid); n++
                        }
                        JsonPrimitive(n)
                    }
                    is Op.SetProductsDiscount -> productsDiscountLocal(op)
                    is Op.SetProductsWholesale -> productsWholesaleLocal(op)
                    is Op.SetProductsNoReorder -> noReorderLocal(op)
                    is Op.EditProductsBatch -> JsonPrimitive(editSheetLocal(op, now))
                    is Op.AddProductCode -> JsonPrimitive(addCodeLocal(op))
                    is Op.EnsureCodes -> {
                        val out = LinkedHashMap<String, JsonElement>()
                        for (id in op.ids) {
                            val p = db.productQueries.selectById(id).executeAsOneOrNull() ?: continue
                            val code = p.code.ifBlank {
                                newCode().also {
                                    db.productQueries.update(
                                        p.name, it, p.categoryId, p.supplierId, p.cost, p.price, p.minStock, p.unit, p.taxable, p.trackStock,
                                        p.imagePath, p.description, now, p.id,
                                    )
                                }
                            }
                            out[id.toString()] = JsonPrimitive(code)
                        }
                        JsonObject(out)
                    }
                    is Op.AdjustStock -> {
                        if (op.newStock < 0) throw RuleException("El stock no puede quedar en negativo")
                        if (op.note.isBlank()) throw RuleException("Escribe el motivo del ajuste")
                        val p = db.productQueries.selectById(op.productId).executeAsOneOrNull()
                        if (p?.serialized == 1L) throw RuleException("Este producto se controla por IMEI: registra los IMEI o usa una merma")
                        val here = stockAt(op.productId)
                        // Con la existencia que se veía, se aplica la diferencia (como en el conteo): lo que otras cajas vendieron
                        // mientras tanto no se borra. Equipos viejos no la mandan: queda el valor que se escribió.
                        val target = op.expected?.let { (op.newStock + (here - it)).coerceAtLeast(0.0) } ?: op.newStock
                        if (p != null && kotlin.math.abs(target - here) > 1e-9) {
                            setStockAt(op.productId, target, now)
                            logMove(op.productId, MoveType.ADJUST, target - here, op.note, now, op.user)
                        }
                        JsonNull
                    }
                    is Op.RegisterEntry -> {
                        val text = listOfNotNull(op.supplierName?.let { "Proveedor: $it" }, op.note.takeIf { it.isNotBlank() }).joinToString(" · ")
                        if (op.lines.any { it.qty < 0 }) throw RuleException("Las cantidades de una entrada deben ser positivas. Para sacar mercancía usa un ajuste con su motivo.")
                        for (l in op.lines) {
                            if (l.qty == 0.0) continue
                            if (db.productQueries.selectById(l.productId).executeAsOneOrNull()?.serialized == 1L)
                                throw RuleException("Los productos con IMEI entran con una compra")
                            addStockAt(l.productId, l.qty, now)
                            if (l.newCost != null) db.productQueries.setCost(l.newCost, now, l.productId)
                            logMove(l.productId, MoveType.ENTRY, l.qty, text, now, op.user)
                        }
                        JsonNull
                    }
                    is Op.SaveClient -> JsonPrimitive(
                        if (op.id == null) {
                            db.clientQueries.insert(op.name.trim(), op.phone.trim(), op.email.trim(), op.docId.trim(), op.address.trim(), op.notes.trim(), now)
                            db.clientQueries.lastId().executeAsOne()
                        } else {
                            db.clientQueries.update(op.name.trim(), op.phone.trim(), op.email.trim(), op.docId.trim(), op.address.trim(), op.notes.trim(), op.id); op.id
                        }.also { id ->
                            op.creditLimit?.let { db.clientQueries.setCreditLimit(it.coerceAtLeast(0), id) }
                            op.healthNotes?.let { db.clientQueries.setHealthNotes(it.trim(), id) }
                            op.birthday?.let { db.clientQueries.setBirthday(Birthday.normalize(it) ?: throw RuleException("El cumpleaños no es válido: escríbelo como 4/12"), id) }
                            op.consentNotes?.let { db.clientQueries.setConsent(op.consentAt ?: now, it.trim(), id) }
                            op.wholesale?.let { db.clientQueries.setWholesale(if (it) 1 else 0, id) }
                            op.waOptIn?.let { setClientWaOpt(id, it, now) }
                        },
                    )
                    // Eliminar solo a quien nunca compró nada (sin saldo ni deuda); lo demás se archiva (Bajas, 67).
                    is Op.DeleteClient -> { deleteClientLocal(op); JsonNull }
                    is Op.SetClientArchived -> { setClientArchivedLocal(op); JsonNull }
                    is Op.SaveSupplier -> JsonPrimitive(
                        if (op.id == null) {
                            db.supplierQueries.insert(op.name.trim(), op.contact.trim(), op.phone.trim(), op.email.trim(), op.docId.trim(), op.address.trim(), op.notes.trim(), now)
                            db.supplierQueries.lastId().executeAsOne()
                        } else {
                            db.supplierQueries.update(op.name.trim(), op.contact.trim(), op.phone.trim(), op.email.trim(), op.docId.trim(), op.address.trim(), op.notes.trim(), op.id); op.id
                        },
                    )
                    is Op.DeleteSupplier -> { db.supplierQueries.clearFromProducts(op.id); db.supplierQueries.delete(op.id); JsonNull }
                    is Op.RecordSale -> JsonPrimitive(insertSale(op, number = db.saleQueries.nextNumber().executeAsOne()))
                    is Op.CreateOrder -> JsonPrimitive(createOrderLocal(op, now))
                    is Op.VoidOrder -> { voidOrderLocal(op, now); JsonNull }
                    is Op.DeliverOrder -> { deliverOrderLocal(op, now); JsonNull }
                    is Op.CallOrder -> {
                        val o = db.saleOrderQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese pedido no existe")
                        if (o.status != OrderStatus.OPEN) throw RuleException("El pedido ${o.number} ya está ${OrderStatus.label(o.status).lowercase()}")
                        db.saleOrderQueries.setCalled(now, op.station.trim().take(40), now, op.id); JsonNull
                    }
                    is Op.ExpireOrders -> JsonPrimitive(expireOrdersLocal(op.before, now, actor ?: "Sistema", device ?: localDeviceName))
                    is Op.RegisterStation -> JsonPrimitive(registerStationLocal(op.station))
                    is Op.SaveAppointment -> JsonPrimitive(saveAppointmentLocal(op, now))
                    is Op.SetAppointmentStatus -> JsonPrimitive(setAppointmentStatusLocal(op, now))
                    is Op.MarkReminded -> { db.agendaQueries.setReminded(now, now, op.id); JsonNull }
                    is Op.SetAppointmentWa -> { setAppointmentWaLocal(op, now); JsonNull }
                    is Op.SaveSpaBlock -> JsonPrimitive(SpaAgenda.saveBlock(this@Repository, op, now))
                    is Op.RemoveSpaBlock -> { SpaAgenda.removeBlock(this@Repository, op, now); JsonNull }
                    is Op.ForgiveNoShows -> { SpaNoShows.forgive(this@Repository, op, now); JsonNull }
                    is Op.SaveSpaExtra -> JsonPrimitive(SpaExtras.save(this@Repository, op))
                    is Op.SaveSpaNote -> JsonPrimitive(SpaNotes.save(this@Repository, op, now))
                    is Op.UseSession -> JsonPrimitive(useSessionLocal(op, now))
                    is Op.CreateGiftBatch -> JsonPrimitive(createGiftBatchLocal(op, now))
                    is Op.UpdateGiftBatch -> {
                        db.giftQueries.batchById(op.id).executeAsOneOrNull() ?: throw RuleException("El lote no existe")
                        db.giftQueries.updateDesign(op.name.trim().ifBlank { throw RuleException("Ponle nombre al lote") }, op.template, op.title.trim(), op.message.trim(), op.background, op.id)
                        JsonNull
                    }
                    is Op.RedeemGiftCard -> JsonPrimitive(redeemGiftLocal(op, now))
                    is Op.SetMembership -> { setMembershipLocal(op, now); JsonNull }
                    is Op.VoidGiftCard -> {
                        if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
                        val c = db.giftQueries.cardByCode(GiftCards.normalize(op.code)).executeAsOneOrNull() ?: throw RuleException("Esa tarjeta no existe")
                        val b = db.giftQueries.batchById(c.batchId).executeAsOneOrNull() ?: throw RuleException("El lote no existe")
                        if (c.status == GiftCards.USED || c.status == GiftCards.VOID || (b.kind == GiftCards.AMOUNT && c.status == GiftCards.ACTIVE && c.balance < b.amount))
                            throw RuleException("Esa tarjeta ya se usó o está anulada")
                        db.giftQueries.setCardState(GiftCards.VOID, 0, now, now, c.id)
                        JsonNull
                    }
                    is Op.VoidSessionUse -> { voidSessionUseLocal(op); JsonNull }
                    is Op.ReceiveCreditPayment -> JsonPrimitive(receivePaymentLocal(op, now))
                    is Op.GiveClientCredit -> JsonPrimitive(giveCreditLocal(op, now))
                    is Op.CashOutClientCredit -> JsonPrimitive(cashOutCreditLocal(op, deviceTime(op.at, now)))
                    is Op.ChangeVoucherOut -> JsonPrimitive(changeVoucherOutLocal(op, deviceTime(op.at, now)))
                    is Op.RemoveClientCredit -> JsonPrimitive(removeCreditLocal(op, now))
                    is Op.AdjustPoints -> JsonPrimitive(adjustPointsLocal(op, now))
                    is Op.SetUserActive -> { setUserActiveLocal(op, now); JsonNull }
                    is Op.DeleteUser -> { deleteUserLocal(op); JsonNull }
                    is Op.VoidCreditPayment -> { voidPaymentLocal(op, now); JsonNull }
                    is Op.VoidSale -> {
                        val sale = db.saleQueries.selectById(op.saleId).executeAsOneOrNull()
                        if (sale != null && sale.status != SaleStatus.VOID) {
                            fiadoGuard(op.saleId)?.let { throw RuleException(it) }
                            fiadoAfterSaleVoid(op.saleId, now)
                            voidSaleInsurance(op.saleId, now)
                            if (db.inventoryQueries.returnsBySale(op.saleId).executeAsList().isNotEmpty())
                                throw RuleException("Esta venta ya tiene devoluciones. Devuelve lo que falta desde Devolución.")
                            // Una venta con e-CF solo se anula con una nota de crédito E34 firmada.
                            val docs = db.fiscalQueries.docBySale(op.saleId).executeAsList()
                            val original = docs.mainEcf()
                            if (original != null && docs.none { it.type == 34L }) {
                                val note = fiscal.issueCreditNote(sale, db.saleQueries.itemsBySale(op.saleId).executeAsList(), original, op.reason, now)
                                fiscal.store(note, op.saleId, deviceId, now)
                            }
                            // Si la venta era de otro turno y se pagó en efectivo, el dinero sale de la caja de hoy (solo la parte en efectivo).
                            val session = op.deviceId.takeIf { it.isNotBlank() }?.let { db.cashSessionQueries.selectOpen(it).executeAsOneOrNull() }
                            val pays = db.bankQueries.paysBySale(op.saleId).executeAsList()
                            val cashBack = cashPart(sale, pays)
                            if (session != null && sale.createdAt < session.openedAt && cashBack > 0)
                                db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, cashBack, "Anulación ${sale.number.let { "venta #$it" }}", op.user, now)
                            // Un abono del taller que "ya estaba en la caja" se contó al abrirla: si se anula, ese dinero sale de la caja de hoy.
                            val inDrawer = pays.filter { it.method == PaymentMethods.IN_DRAWER }.sumOf { it.amount }
                                .let { if (it == 0L && pays.isEmpty() && sale.paymentMethod == PaymentMethods.IN_DRAWER) sale.total else it }
                            if (session != null && inDrawer > 0)
                                db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, inDrawer, "Anulación venta #${sale.number} (abono que ya estaba en la caja)", op.user, now)
                            // Lo que entró a los bancos y a las tarjetas con esta venta ya no cuenta.
                            db.bankQueries.voidBySale(op.saleId)
                            voidSaleGiftCards(op.saleId, now); db.paymentQueries.releaseSale(now, op.saleId)
                            // Saldo a favor: lo que se pagó con saldo vuelve al saldo del cliente (no a la caja). El cambio que se
                            // guardó como saldo sigue siendo del cliente.
                            restoreSaleCredit(sale, "Anulación venta #${sale.number}", op.user, op.deviceId, now)
                            // Puntos: lo usado vuelve a sus puntos y se quita lo que ganó con esta venta.
                            voidSalePoints(sale, "Anulación venta #${sale.number}", op.user, op.deviceId, now)
                            // Paquetes de sesiones: si ya se usaron, no se anula; si no, quedan anulados.
                            val packs = db.spaQueries.packagesOfSale(op.saleId).executeAsList().filter { it.status == SpaStatus.OK }
                            packs.firstOrNull { it.used > 0 }?.let { throw RuleException("${it.name}: el cliente ya usó ${it.used} sesiones. No se puede anular la venta.") }
                            packs.forEach { db.spaQueries.setPackageStatus(SpaStatus.VOID, it.id) }
                            // Membresía: lo pagado vuelve a donde estaba (sin otro pago, queda cancelada).
                            packs.filter { it.membership == 1L && it.productId != null }.forEach { pk ->
                                val m = db.membershipQueries.of(pk.clientId, pk.productId!!).executeAsOneOrNull() ?: return@forEach
                                val left = db.spaQueries.membershipPackages(pk.clientId, pk.productId).executeAsList().mapNotNull { it.expiresAt }.maxOrNull()
                                if (left == null) db.membershipQueries.setStatus(Memberships.CANCELLED, null, m.paidUntil, "Se anuló el pago", now, m.id)
                                else db.membershipQueries.setPaid(left, if (m.status == Memberships.CANCELLED) Memberships.ACTIVE else m.status, now, m.id)
                            }
                            // Venta a crédito (o con una parte a crédito, o con una transferencia que no llegó): se anulan sus abonos
                            // (el efectivo de otros turnos sale de la caja de hoy) y ya no se debe nada.
                            val paidRows = db.creditQueries.bySale(op.saleId).executeAsList().filter { it.status == CreditStatus.OK }
                            if (sale.paymentMethod == PaymentMethods.CREDIT || sale.balance > 0 || paidRows.isNotEmpty()) {
                                refundCashPayments(paidRows, op.deviceId, "Anulación venta #${sale.number}", op.user, now)
                                paidRows.map { it.number }.distinct().filter { n -> db.creditQueries.byNumber(n).executeAsList().all { it.saleId == op.saleId } }
                                    .forEach { db.bankQueries.voidByCredit(it) }
                                db.creditQueries.setStatusBySale(CreditStatus.VOID, op.saleId)
                                db.saleQueries.setBalance(0, op.saleId)
                            }
                            db.saleQueries.setStatus(SaleStatus.VOID, op.saleId)
                            // Envases retornables: los de la venta dejan de contar (su depósito sale de la caja con la venta).
                            voidSaleEnvases(op.saleId, now)
                            // Vender y cobrar en caja: el pedido de esta venta queda "Anulado (se anuló su venta)" y sale de "Por entregar".
                            orderSaleVoided(sale, op.user, now)
                            // Lavadero: el turno vuelve a quedar sin cobrar.
                            db.washQueries.clearSale(now, op.saleId)
                            // Membresía del lavadero: la venta nueva se cancela; la renovación vuelve a como estaba.
                            for (m in db.washMemberQueries.bySale(op.saleId).executeAsList()) {
                                if (m.prevPaidUntil == null) db.washMemberQueries.setStatus(WashMembers.CANCELLED, now, m.id)
                                else db.washMemberQueries.restore(now, m.id)
                            }
                            for (u in db.inventoryQueries.unitsBySale(op.saleId).executeAsList())
                                db.inventoryQueries.setUnitStatus(UnitStatus.AVAILABLE, null, "Anulación venta #${sale.number}", now, u.id)
                            for (item in db.saleQueries.itemsBySale(op.saleId).executeAsList()) {
                                val pid = item.productId ?: continue
                                val p = db.productQueries.selectById(pid).executeAsOneOrNull() ?: continue
                                if (p.trackStock == 1L) {
                                    addStockAt(pid, item.qty * item.packQty, now, sale.branchId)
                                    restoreLots(op.saleId, pid, item.qty * item.packQty, now)
                                    logMove(pid, MoveType.VOID, item.qty * item.packQty, "Anulación venta #${sale.number}", now, op.user, branch = sale.branchId)
                                }
                            }
                            // Recetas (77): vuelve lo que se rebajó de lo que se preparó al venderlo.
                            recipeSaleVoided(op.saleId, sale.number, now, op.user)
                        }
                        JsonNull
                    }
                    is Op.SaveQuote -> {
                        val totals = totalsFor(op.lines, op.discount)
                        val quoteId = if (op.id == null) {
                            val number = db.quoteQueries.nextNumber().executeAsOne()
                            db.quoteQueries.insert(
                                number, op.clientId, op.clientName, totals.gross, totals.discount, totals.tax, totals.total,
                                if (totals.taxIncluded) 1 else 0, op.validDays.toLong(), op.notes, op.status, now, now, op.user,
                            )
                            db.quoteQueries.lastId().executeAsOne()
                        } else {
                            db.quoteQueries.update(
                                op.clientId, op.clientName, totals.gross, totals.discount, totals.tax, totals.total,
                                if (totals.taxIncluded) 1 else 0, op.validDays.toLong(), op.notes, op.status, now, op.id,
                            )
                            db.quoteQueries.deleteItems(op.id)
                            op.id
                        }
                        for (l in op.lines) {
                            // Venta al por mayor (86): la línea dice si bajó a por mayor y su precio de detalle.
                            val w = l.wholesale.takeIf { it in Wholesale.GENERAL_LINE..Wholesale.FIXED_LINE } ?: 0
                            db.quoteQueries.insertItem(quoteId, l.productId, l.name, l.code, l.qty, l.price, if (l.taxable) 1 else 0, l.imagePath, Itbis.used(l.taxable, l.taxRate, settings.value.taxRate),
                                w.toLong(), if (w > 0) l.retailPrice.coerceAtLeast(l.price) else 0)
                        }
                        db.quoteQueries.setWholesale(if (op.wholesale) 1 else 0, if (op.wholesale) op.wholesaleBy.trim().take(60) else "", quoteId)
                        JsonPrimitive(quoteId)
                    }
                    is Op.SetQuoteStatus -> {
                        db.quoteQueries.selectById(op.id).executeAsOneOrNull()?.let { db.quoteQueries.setStatus(op.status, it.saleId, now, op.id) }
                        JsonNull
                    }
                    is Op.DeleteQuote -> { db.quoteQueries.deleteItems(op.id); db.quoteQueries.delete(op.id); JsonNull }
                    is Op.OpenCash -> {
                        if (op.amount < 0) throw RuleException("El efectivo inicial no puede ser negativo")
                        // Devuelve la caja (la nueva o la que ya estaba abierta): si se abrió sin internet, su cierre la encuentra.
                        val open = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
                        if (open != null) JsonPrimitive(open.id) else {
                            db.cashSessionQueries.open(deviceTime(op.at, now), op.amount, op.deviceId, op.user)
                            val id = lastRowId()
                            tagBranch("cashSession", id)
                            // Áreas: la caja de un equipo de una sola área es de esa área (su cierre también).
                            cashAreaOf(op.deviceId)?.let { db.areaQueries.setCashArea(it, id) }
                            JsonPrimitive(id)
                        }
                    }
                    is Op.CashMove -> {
                        if (op.amount <= 0) throw RuleException("El monto debe ser mayor que cero")
                        if (op.note.isBlank()) throw RuleException("Escribe el motivo")
                        val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
                            ?: throw RuleException("La caja de este equipo está cerrada")
                        if (op.kind != CashMoveType.IN && op.amount > expectedCashSync(session))
                            throw RuleException("No hay tanto efectivo en la caja")
                        db.cashSessionQueries.insertMove(session.id, op.kind, op.amount, op.note.trim(), op.user, deviceTime(op.at, now))
                        if (op.category.isNotBlank() && op.kind == CashMoveType.EXPENSE) db.cashSessionQueries.setLastMove(op.category.trim().take(40), "")
                        // Gasto con comprobante de gasto menor (E43).
                        if (op.ecf43 && op.kind == CashMoveType.EXPENSE) {
                            if (!fiscal.active) throw RuleException("Activa la facturación electrónica para emitir el comprobante de gasto menor")
                            val e = fiscal.issueMinorExpense(op.note, op.amount, now)
                            fiscal.store(e, null, op.deviceId, now)
                            JsonPrimitive(e.encf)
                        } else JsonNull
                    }
                    // Conteo de prueba: guarda lo contado y lo que debía haber a esa hora; no mueve dinero.
                    is Op.CashCount -> {
                        if (op.counted < 0) throw RuleException("El efectivo contado no puede ser negativo")
                        val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
                            ?: throw RuleException("La caja de este equipo está cerrada")
                        db.cashSessionQueries.insertCount(session.id, op.counted, expectedCashSync(session), op.note.trim().take(200), op.user, op.deviceId,
                            deviceTime(op.at, now).coerceAtLeast(session.openedAt))
                        JsonPrimitive(lastRowId())
                    }
                    is Op.CloseCash -> {
                        val s = db.cashSessionQueries.selectById(op.sessionId).executeAsOneOrNull()
                        if (s != null && s.closedAt == null) {
                            if (op.counted < 0) throw RuleException("El efectivo contado no puede ser negativo")
                            val expected = expectedCashSync(s)
                            val diff = op.counted - expected
                            // Una diferencia grande solo se cierra con un administrador y con nota.
                            if (kotlin.math.abs(diff) > currentSettings().cashDiffLimit) {
                                if (op.authorizedBy.isBlank()) throw RuleException("La diferencia es grande: hace falta un administrador")
                                if (op.notes.isBlank()) throw RuleException("Escribe por qué no cuadra la caja")
                            }
                            val notes = listOf(op.notes.trim(), op.authorizedBy.takeIf { it.isNotBlank() && it != op.user }?.let { "Autorizó: $it" } ?: "")
                                .filter { it.isNotBlank() }.joinToString(" · ")
                            db.cashSessionQueries.close(deviceTime(op.at, now).coerceAtLeast(s.openedAt), expected, op.counted, notes, s.id)
                        }
                        JsonNull
                    }
                    is Op.SaveRepair -> JsonPrimitive(saveRepairLocal(op, now))
                    is Op.AddRepairDeposit -> JsonPrimitive(addRepairDepositLocal(op, now))
                    is Op.SetRepairNote -> { setRepairNoteLocal(op); JsonNull }
                    is Op.SetRepairPhotos -> { setRepairPhotosLocal(op, now); JsonNull }
                    is Op.SetRepairDiagnosis -> { setRepairDiagnosisLocal(op, now); JsonNull }
                    is Op.SetRepairApproval -> { setRepairApprovalLocal(op, now); JsonNull }
                    is Op.SendRepairNews -> { sendRepairNewsLocal(op, now); JsonNull }
                    is Op.SetRepairStatus -> {
                        val r = db.repairQueries.selectById(op.id).executeAsOneOrNull()
                        if (r != null && r.status != op.status) {
                            db.repairQueries.setStatus(op.status, now, op.id)
                            db.repairQueries.insertEvent(op.id, op.status, op.note.trim(), op.user, now)
                        } else if (r != null && op.note.isNotBlank()) {
                            db.repairQueries.insertEvent(op.id, op.status, op.note.trim(), op.user, now)
                        }
                        JsonNull
                    }
                    is Op.DeliverRepair -> JsonPrimitive(deliverRepairLocal(op, now))
                    is Op.DeliverRepairs -> JsonPrimitive(deliverRepairsLocal(op, now))
                    is Op.AddRepairLine -> JsonPrimitive(addRepairLineLocal(op, now))
                    is Op.RemoveRepairLine -> { removeRepairLineLocal(op, now); JsonNull }
                    is Op.SetRepairLabor -> {
                        val r = db.repairQueries.selectById(op.repairId).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
                        if (RepairStatus.isClosed(r.status)) throw RuleException("La orden ${r.code} ya fue entregada")
                        if ((op.amount ?: 0) < 0) throw RuleException("La mano de obra no puede ser negativa")
                        db.repairQueries.setLabor(op.amount, now, op.repairId); JsonNull
                    }
                    is Op.ReserveFiscalBlock -> {
                        val id = fiscal.reserveLocal(op.ecfType, op.deviceId, op.size.coerceIn(10, 1000), now)
                            ?: throw FiscalException("No quedan números e-NCF E${op.ecfType} autorizados en el equipo principal.")
                        JsonPrimitive(id)
                    }
                    is Op.SaveFiscalRange -> {
                        require(op.fromNo in 1..op.toNo && op.toNo <= 9_999_999_999L) { "El rango no es válido" }
                        val env = fiscal.env.name
                        val overlap = db.fiscalQueries.ranges().executeAsList().any { it.inEnv(env) && it.type == op.ecfType.toLong() && op.fromNo <= it.toNo && op.toNo >= it.fromNo }
                        if (overlap) throw FiscalException("Ese rango se cruza con otro ya registrado")
                        db.fiscalQueries.insertSequence(op.ecfType.toLong(), op.fromNo, op.toNo, op.expiresAt, "", null, now, env)
                        JsonPrimitive(db.fiscalQueries.lastSequenceId().executeAsOne())
                    }
                    is Op.AnswerReceivedEcf -> { if (op.acceptUnverified) fiscal.acceptUnverified(op, now) else fiscal.answerReceived(op, now); JsonNull }
                    is Op.ReissueEcf -> JsonPrimitive(fiscal.reissue(op, now))
                    is Op.ReleaseFiscalBlocks -> JsonPrimitive(fiscal.releaseDevice(op.deviceId, now))
                    is Op.RetryEcfVoid -> { db.fiscalQueries.setVoidStatus(EcfVoidStatus.PENDING, "", 0, now - 86_400_000L, op.id); JsonNull }
                    is Op.DeleteFiscalRange -> {
                        if (db.fiscalQueries.blocksOfRange(op.id).executeAsList().isNotEmpty()) throw FiscalException("Ese rango ya se empezó a usar y no se puede borrar")
                        db.fiscalQueries.deleteSequence(op.id)
                        JsonNull
                    }
                    is Op.SavePurchase -> JsonPrimitive(savePurchaseLocal(op, now))
                    is Op.SavePurchaseOrder -> JsonPrimitive(savePurchaseOrderLocal(op, now))
                    is Op.DeletePurchaseOrder -> { db.purchaseOrderQueries.remove(op.id); JsonNull }
                    is Op.SaveReceiving -> JsonPrimitive(saveReceivingLocal(op, now))
                    is Op.ReceiveGoods -> JsonPrimitive(receiveGoodsLocal(op, now))
                    is Op.VoidPurchase -> { voidPurchaseLocal(op, now); JsonNull }
                    is Op.EnterEcfGoods -> JsonPrimitive(enterEcfGoodsLocal(op, now))
                    is Op.UndoEcfGoods -> { undoEcfGoodsLocal(op, now); JsonNull }
                    is Op.MarkEcfExpense -> { markEcfExpenseLocal(op, now); JsonNull }
                    is Op.MarkScaleSent -> JsonPrimitive(markScaleSentLocal(op, now))
                    is Op.ImportScaleItems -> importScaleLocal(op, now)
                    is Op.SetScaleCodes -> JsonPrimitive(setScaleCodesLocal(op, now))
                    is Op.MoveStock -> JsonPrimitive(moveStockLocal(op, now))
                    is Op.SavePayable -> JsonPrimitive(savePayableLocal(op, now))
                    is Op.IssuePurchaseEcf -> JsonPrimitive(issuePurchaseLocal(op, now))
                    is Op.IssueDebitNote -> JsonPrimitive(debitNoteLocal(op, now))
                    is Op.PayPayable -> JsonPrimitive(payPayableLocal(op, now))
                    is Op.VoidPayablePayment -> { voidPayablePaymentLocal(op, now); JsonNull }
                    is Op.VoidPayable -> { voidPayableLocal(op, now); JsonNull }
                    is Op.StockLoss -> { stockLossLocal(op, now); JsonNull }
                    is Op.BreakDown -> JsonPrimitive(breakDownLocal(op, now))
                    is Op.ApplyCount -> JsonPrimitive(applyCountLocal(op, now))
                    is Op.ReturnSale -> JsonPrimitive(returnSaleLocal(op, now))
                    is Op.SaveBankAccount -> JsonPrimitive(saveBankAccountLocal(op, now))
                    is Op.DepositCash -> JsonPrimitive(depositLocal(op, now))
                    is Op.MoveMoney -> JsonPrimitive(moveMoneyLocal(op, now))
                    is Op.CheckTransfer -> { checkTransferLocal(op, now); JsonNull }
                    is Op.BankEntry -> JsonPrimitive(bankEntryLocal(op, now))
                    is Op.CashFromBank -> JsonPrimitive(cashFromBankLocal(op, now))
                    is Op.SettleCards -> JsonPrimitive(settleCardsLocal(op, now))
                    is Op.FinishRecon -> JsonPrimitive(finishReconLocal(op, now))
                    is Op.AddUnits -> { addUnitsLocal(op, now); JsonNull }
                    is Op.MergeProducts -> { mergeLocal(op, now); JsonNull }
                    is Op.ImportProducts -> importLocal(op, now)
                    is Op.SaveWashTicket -> JsonPrimitive(saveWashLocal(op, now))
                    is Op.SetWashStatus -> { setWashStatusLocal(op, now); JsonNull }
                    is Op.SetWashTip -> { setWashTipLocal(op, now); JsonNull }
                    is Op.SetWashPhotos -> { setWashPhotosLocal(op, now); JsonNull }
                    is Op.CancelWashMember -> {
                        db.washMemberQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Esa membresía no existe")
                        db.washMemberQueries.setStatus(WashMembers.CANCELLED, now, op.id); JsonNull
                    }
                    is Op.SetWashMemberPlates -> { setMemberPlatesLocal(op, now); JsonNull }
                    is Op.WashMemberCard -> JsonPrimitive(memberCardLocal(op.id, now))
                    is Op.MarkWashReminded -> {
                        db.washMemberQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Esa membresía no existe")
                        db.washMemberQueries.setReminded(now, now, op.id); JsonNull
                    }
                    is Op.CreateBooking -> JsonPrimitive(createBookingLocal(op, now))
                    is Op.SetBookingStatus -> { setBookingStatusLocal(op, now); JsonNull }
                    is Op.MoveBooking -> { moveBookingLocal(op, now); JsonNull }
                    is Op.ArriveBooking -> JsonPrimitive(arriveBookingLocal(op, now))
                    is Op.UndoImport -> { undoImportLocal(op, now); JsonNull }
                    is Op.StartPayment -> JsonPrimitive(startPaymentLocal(op, now))
                    is Op.SetPaymentResult -> { paymentResultLocal(op, now); JsonNull }
                    is Op.ExpirePayments -> { expirePaymentsLocal(op.before, now); JsonNull }
                    is Op.RefundPayment -> { refundPaymentLocal(op, now); JsonNull }
                    is Op.SetAutoPay -> { setAutoPayLocal(op, now); JsonNull }
                    is Op.AutoPayLink -> JsonPrimitive(autoPayLinkLocal(op, now))
                    is Op.AutoPayCard -> { autoPayCardLocal(op, now); JsonNull }
                    is Op.AutoPayRemove -> { db.autoPayQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cobro automático no existe"); db.autoPayQueries.clearCard(now, op.id); JsonNull }
                    is Op.AutoPayCharge -> autoPayChargeLocal(op, now)?.let { JsonPrimitive(it) } ?: JsonNull
                    is Op.AutoPayResult -> JsonPrimitive(autoPayResultLocal(op, now))
                    is Op.AutoPayRenew -> JsonPrimitive(autoPayRenewLocal(op, now))
                    is Op.AutoPayState -> {
                        val a = db.autoPayQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cobro automático no existe")
                        db.autoPayQueries.setState(if (op.active ?: (a.active == 1L)) 1 else 0, op.state, op.reason.take(160), a.attempts, a.dueAt, a.nextTryAt, now, a.id)
                        JsonNull
                    }
                    is Op.CreatePayLink -> JsonPrimitive(createPayLinkLocal(op, now))
                    is Op.CancelPayLink -> {
                        val l = db.payLinkQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese enlace no existe")
                        if (l.status != Payments.LINK_OPEN) throw RuleException("Ese enlace ya ${if (l.status == Payments.LINK_PAID) "se pagó" else "se anuló"}")
                        db.payLinkQueries.setStatus(Payments.LINK_CANCELLED, null, now, l.id); JsonNull
                    }
                    is Op.PayLinkOpened -> { db.payLinkQueries.opened(now, now, op.id); JsonNull }
                    is Op.LogEvent -> JsonNull
                    is Op.SetUserPermissions -> { db.appUserQueries.setPermissions(op.permissions, op.id); JsonNull }
                    is Op.SetUserProfile -> { setUserProfileLocal(op); JsonNull }
                    is Op.SaveInsurer -> JsonPrimitive(saveInsurerLocal(op, now))
                    is Op.SaveLot -> JsonPrimitive(saveLotLocal(op, now))
                    is Op.RemoveLot -> { removeLotLocal(op, now); JsonNull }
                    is Op.SaveAsset -> JsonPrimitive(saveAssetLocal(op, now))
                    is Op.DeleteAsset -> {
                        db.yearEndQueries.assetById(op.id).executeAsOneOrNull()?.takeIf { it.deleted == 0L } ?: throw RuleException("Ese equipo no existe")
                        db.yearEndQueries.assetDelete(now, op.id); JsonNull
                    }
                    is Op.SaveLoan -> JsonPrimitive(saveLoanLocal(op, now))
                    is Op.DeleteLoan -> {
                        db.yearEndQueries.loanById(op.id).executeAsOneOrNull()?.takeIf { it.deleted == 0L } ?: throw RuleException("Ese préstamo no existe")
                        if (db.yearEndQueries.loanPays(op.id).executeAsList().any { it.status == Banks.OK }) throw RuleException("Ese préstamo tiene cuotas pagadas: anúlalas primero")
                        db.yearEndQueries.loanDelete(now, op.id); JsonNull
                    }
                    is Op.PayLoan -> JsonPrimitive(payLoanLocal(op, now))
                    is Op.VoidLoanPayment -> { voidLoanPayLocal(op, now); JsonNull }
                    is Op.AddOwnerDraw -> JsonPrimitive(addDrawLocal(op, now))
                    is Op.VoidOwnerDraw -> { voidDrawLocal(op, now); JsonNull }
                    is Op.CloseYear -> { closeYearLocal(op, now); JsonNull }
                    is Op.ReopenYear -> { reopenYearLocal(op, now); JsonNull }
                    is Op.SetInsuranceRx -> { db.insuranceQueries.setAuthRx(if (op.rx) 1 else 0, op.doctor.trim().take(80), now, op.authId); JsonNull }
                    is Op.CreateInsuranceClaim -> JsonPrimitive(createClaimLocal(op, now))
                    is Op.PayInsuranceClaim -> { payClaimLocal(op, now); JsonNull }
                    is Op.VoidInsuranceClaim -> { voidClaimLocal(op, now); JsonNull }
                    is Op.ClockPunch -> { clockLocal(op, now); JsonNull }
                    is Op.KioskPunch -> JsonPrimitive(Ponchador.punchLocal(this@Repository, op, now))
                    is Op.HrOp -> HrBook.apply(this@Repository, op, now)
                    is Op.DebtOp -> Debts.apply(this@Repository, op, now)
                    is Op.EnvaseOp -> Envases.apply(this@Repository, op, now)
                    is Op.FiadoOp -> applyFiado(op, now)
                    is Op.PromoOp -> PromoOps.apply(this@Repository, op, now)
                    is Op.RecipeOp -> Recipes.apply(this@Repository, op, now)
                    is Op.DeliveryOp -> Delivery.apply(this@Repository, op, now)
                    is Op.ShopOp -> ShopOps.apply(this@Repository, op, now)
                    is Op.StaffCardOp -> StaffCards.apply(this@Repository, op, now)
                    is Op.PayPayroll -> { payPayrollLocal(op, now); JsonNull }
                    is Op.PayGovernment -> { payGovLocal(op, now); JsonNull }
                    is Op.VoidGovPayment -> {
                        val g = db.payrollQueries.govById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese pago no existe")
                        if (g.voided == 1L) throw RuleException("Ese pago ya está anulado")
                        db.bankQueries.voidByLink("gov:${g.id}")
                        if (g.source == Gov.CASH) {
                            val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
                                ?: throw RuleException("Ese pago salió de la caja: abre la caja para devolver el efectivo")
                            db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, g.amount + g.surcharge, "Anulación del pago ${Gov.short(g.kind)} de ${Gov.periodName(g.period)}", op.by.ifBlank { userName }, Time.now())
                        }
                        db.payrollQueries.govVoid(op.id)
                        JsonNull
                    }
                    is Op.PaySeverance -> { paySeveranceLocal(op, now); JsonNull }
                    is Op.SignSeverance -> {
                        db.payrollQueries.severanceById(op.id).executeAsOneOrNull() ?: throw RuleException("Esa liquidación no existe")
                        if (op.strokes.length > Signature.MAX) throw RuleException("La firma es muy grande: bórrala y fírmala otra vez")
                        if (!Signature.valid(op.strokes)) throw RuleException("Firma sobre la línea antes de guardar")
                        when (op.who) {
                            Signature.EMPLOYEE -> db.payrollQueries.severanceSignEmp(op.strokes, now, op.id)
                            Signature.BUSINESS -> db.payrollQueries.severanceSignBiz(op.strokes, now, op.signer.trim().take(80).ifBlank { op.by.ifBlank { userName } }, op.id)
                            else -> throw RuleException("¿Quién firma?")
                        }
                        JsonNull
                    }
                    is Op.SetPayrollAdjust -> {
                        if (db.payrollQueries.payrollOf(op.from, op.to ?: Payroll.periodEnd(op.from)).executeAsOneOrNull() != null) throw RuleException("Esa nómina ya se pagó")
                        if (op.kind != Payroll.BONUS && op.kind != Payroll.DEDUCT) throw RuleException("Ajuste no válido")
                        if (op.amount !in 0..50_000_000L) throw RuleException("Revisa el monto")
                        db.payrollQueries.adjustDelete(op.userId, op.from, op.kind)
                        if (op.amount > 0) db.payrollQueries.adjustInsert(op.userId, op.from, op.kind, op.amount, op.note.trim().take(80))
                        JsonNull
                    }
                    is Op.GiveAdvance -> {
                        val u = db.appUserQueries.selectById(op.userId).executeAsOneOrNull() ?: throw RuleException("Ese empleado no existe")
                        if (op.amount <= 0 || op.amount > 50_000_000L) throw RuleException("Escribe el monto del avance")
                        if (op.installments !in 1..48) throw RuleException("Las cuotas van de 1 a 48")
                        if (op.fromCash && op.bank != null) throw RuleException("Elige de dónde sale: de la caja o del banco")
                        if (op.fromCash) cashOut(op.deviceId, op.amount, (if (op.loan) "Préstamo a " else "Avance a ") + u.name, op.by, "advance")
                        db.payrollQueries.advanceInsertKind(u.id, u.name, op.amount, op.installments.toLong(), op.note.trim().take(120), op.by.ifBlank { userName }, now, if (op.loan) Hr.LOAN else Hr.ADVANCE)
                        val advanceId = lastRowId()
                        if (op.bank != null) bankOut(op.bank, op.amount, Banks.PAYROLL, "advance:$advanceId", (if (op.loan) "Préstamo a " else "Avance a ") + u.name, op.deviceId, op.by, now)
                        if (op.loan) HrBook.event(this@Repository, u.id, Hr.EV_LOAN, "Préstamo de ${Money.format(op.amount, currentSettings().currencySymbol)}",
                            "${op.installments} cuotas de ${Money.format(Hr.installmentOf(op.amount, op.installments.toLong()), currentSettings().currencySymbol)}" + op.note.trim().takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), op.amount, now, op.by)
                        JsonNull
                    }
                    is Op.SaveVacation -> {
                        if (op.voidId != null) db.payrollQueries.vacationVoid(op.voidId)
                        else {
                            db.appUserQueries.selectById(op.userId).executeAsOneOrNull() ?: throw RuleException("Ese empleado no existe")
                            val a = runCatching { kotlinx.datetime.LocalDate.parse(op.fromDay) }.getOrNull()
                            val b = runCatching { kotlinx.datetime.LocalDate.parse(op.toDay) }.getOrNull()
                            if (a == null || b == null || b < a) throw RuleException("Revisa las fechas de las vacaciones")
                            if (op.days !in 1..60) throw RuleException("Revisa los días de vacaciones")
                            db.payrollQueries.vacationInsert(op.userId, op.fromDay, op.toDay, op.days.toLong(), op.note.trim().take(120), now)
                        }
                        JsonNull
                    }
                    is Op.SetExpenseCategory -> {
                        val c = op.category.trim().take(40)
                        when (op.source) {
                            "cash" -> db.cashSessionQueries.setMoveCategory(c, op.id)
                            "payable" -> db.payableQueries.setCategory(c, op.id)
                            Accounting.ECF -> db.ecfReceivedQueries.setExpenseCategory(c, op.id)
                            Accounting.BANK -> db.bankQueries.setMoveCategory(c, op.id)
                            Accounting.SETTLE -> db.bankQueries.setSettleCategory(c, op.id)
                            else -> throw RuleException("Gasto no válido")
                        }
                        JsonNull
                    }
                    is Op.ClockFix -> { clockFixLocal(op, now); JsonNull }
                    is Op.SetUserWork -> {
                        db.appUserQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
                        if (op.salesPct !in 0.0..50.0) throw RuleException("La comisión por ventas va de 0 a 50 %")
                        val s = WorkSchedule.parse(op.schedule)
                        if (op.schedule.isNotBlank() && !s.isSet) throw RuleException("Revisa el horario: los días, la hora de entrada y la de salida")
                        if (s.isSet && s.end!! <= s.start!!) throw RuleException("La hora de salida va después de la de entrada")
                        if (op.clockRequired && !s.isSet) throw RuleException("Para que ponchar sea obligatorio, ponle su horario")
                        db.timeClockQueries.setWork(s.format(), if (op.clockRequired) 1 else 0, Math.round(op.salesPct * 100) / 100.0, op.id)
                        if (op.salary != null) {
                            if (op.salary !in 0..100_000_000L) throw RuleException("Revisa el salario")
                            db.timeClockQueries.setSalary(op.salary, if (op.payFreq == Bonus.MONTHLY || op.payFreq == Hr.WEEKLY) op.payFreq else Bonus.FORTNIGHTLY, op.id)
                        }
                        JsonNull
                    }
                    is Op.MarkCommissionPaid -> {
                        if (op.amount < 0 || op.to <= op.from) throw RuleException("Revisa el período y el monto")
                        val bonus = op.note.startsWith(Bonus.NOTE)
                        // Lo mismo no se paga dos veces (otro equipo, una pantalla vieja o un reintento).
                        val dup = db.timeClockQueries.paysFor(op.from, op.to).executeAsList().any { p ->
                            p.note.startsWith(Bonus.NOTE) == bonus && (if (op.userId != null) p.userId == op.userId else p.userId == null && p.name == op.name.trim())
                        }
                        if (dup) throw RuleException(if (bonus) "La regalía de ${op.name} ya se pagó" else "La comisión de ${op.name} ya se pagó")
                        if (!bonus && op.userId != null) db.payrollQueries.payrollOf(op.from, op.to).executeAsOneOrNull()?.let { p ->
                            if (Payroll.decodeLines(p.lines).any { it.userId == op.userId && it.commissions + it.tips > 0 }) throw RuleException("La comisión de ${op.name} ya se pagó en la nómina")
                        }
                        if (op.fromCash && op.bank != null) throw RuleException("Elige de dónde sale: de la caja o del banco")
                        if (op.fromCash && op.amount > 0) cashOut(op.deviceId, op.amount, (if (bonus) "Regalía pascual" else "Comisión") + " · ${op.name}", op.by, "commission")
                        db.timeClockQueries.payInsert(op.userId, op.name.trim(), op.from, op.to, op.amount, op.note.take(200), op.by, now)
                        if (op.bank != null && op.amount > 0) bankOut(op.bank, op.amount, Banks.PAYROLL, "commissionPay:${lastRowId()}", (if (bonus) "Regalía pascual" else "Comisión") + " · ${op.name}", op.deviceId, op.by, now)
                        JsonNull
                    }
                    is Op.SaveBranch -> JsonPrimitive(saveBranchLocal(op, now))
                    is Op.SaveArea -> JsonPrimitive(saveAreaLocal(op, now))
                    is Op.SetProductsArea -> {
                        val area = checkArea(op.areaId)
                        var n = 0
                        for (pid in op.ids.distinct()) {
                            val p = db.productQueries.selectById(pid).executeAsOneOrNull() ?: continue
                            if (p.areaId != area) { db.areaQueries.setProductArea(area, now, pid); n++ }
                        }
                        JsonPrimitive(n)
                    }
                    is Op.SetCategoryArea -> {
                        val area = checkArea(op.areaId)
                        db.categoryQueries.selectAll().executeAsList().firstOrNull { it.id == op.categoryId } ?: throw RuleException("Esa categoría no existe")
                        db.areaQueries.setCategoryArea(area, op.categoryId)
                        db.areaQueries.setAreaOfCategoryProducts(area, now, op.categoryId)
                        JsonPrimitive(db.productQueries.selectActive().executeAsList().count { it.categoryId == op.categoryId })
                    }
                    is Op.SetDeviceAreas -> { setDeviceAreasLocal(op.device, onlyNew = false); JsonNull }
                    is Op.RegisterAreaDevice -> JsonPrimitive(setDeviceAreasLocal(op.device, onlyNew = true))
                    is Op.SetUserAreas -> {
                        db.appUserQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
                        val ids = op.areas.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct()
                        ids.forEach { checkArea(it) }
                        db.areaQueries.setUserAreas(Areas.encodeUser(ids), op.id)
                        JsonNull
                    }
                    is Op.SendTransfer -> JsonPrimitive(sendTransferLocal(op, now))
                    is Op.ReceiveTransfer -> { receiveTransferLocal(op, now); JsonNull }
                    is Op.CancelTransfer -> { cancelTransferLocal(op, now); JsonNull }
                    is Op.SetUserBranches -> {
                        val ids = op.branches.split(',').mapNotNull { it.trim().toLongOrNull() }.distinct()
                        driver.execute(null, "UPDATE appUser SET branches = ? WHERE id = ?", 2) { bindString(0, ids.joinToString(",")); bindLong(1, op.id) }
                        JsonNull
                    }
                    is Op.SaveUser -> JsonPrimitive(
                        run {
                            // El nombre es de la persona: sin letras parece un PIN y se mostraría en pantalla.
                            val oldName = op.id?.let { db.appUserQueries.selectById(it).executeAsOneOrNull()?.name }
                            if (op.name.trim() != oldName) userNameProblem(op.name)?.let { throw RuleException(it) }
                            // Dos usuarios con el mismo nombre se confunden al elegir quién entra.
                            db.appUserQueries.selectAll().executeAsList()
                                .firstOrNull { it.id != op.id && it.active == 1L && it.name.trim().equals(op.name.trim(), ignoreCase = true) }
                                ?.let { throw RuleException("Ya hay un usuario llamado ${it.name}. Usa otro nombre (por ejemplo, con el apellido).") }
                        }.let {
                        if (op.id == null) {
                            db.appUserQueries.insert(op.name.trim(), op.pinHash ?: "", op.role, if (op.active) 1 else 0, now)
                            db.appUserQueries.lastId().executeAsOne()
                        } else {
                            // No se puede dejar el negocio sin un administrador que entre.
                            val old = db.appUserQueries.selectById(op.id).executeAsOneOrNull()
                            if (old != null && old.role == Roles.ADMIN && Hr.canEnter(old) && (!op.active || op.role != Roles.ADMIN) &&
                                db.appUserQueries.selectAll().executeAsList().none { it.id != old.id && Hr.canEnter(it) && it.role == Roles.ADMIN })
                                throw RuleException("${old.name} es el único administrador: crea otro antes de quitarle el rol o desactivarlo")
                            db.appUserQueries.update(op.name.trim(), op.role, if (op.active) 1 else 0, op.id)
                            if (op.pinHash != null) db.appUserQueries.setPin(op.pinHash, op.id)
                            op.id
                        }
                        },
                    )
                }
                // Recetas (77): el costo de lo que tiene receta sigue al de sus ingredientes.
                if (Recipes.followsCost(op)) followRecipeCosts(now)
                if (audit != null) db.auditQueries.insert(audit.first, audit.second.take(400), actor ?: userName, device ?: localDeviceName, now)
                if (clash != null) db.auditQueries.insert(EditMerge.AUDIT_TITLE, clash.take(400), actor ?: userName, device ?: localDeviceName, now)
                if (opId.isNotBlank()) db.syncQueries.appliedPut(opId, r.toString(), now)
                r
            }
        }
        changeSignal.value = db.syncQueries.maxSeq().executeAsOne()
        return result to repeated
    }

    /**
     * e-NCF que un equipo firmó sin conexión para una venta que ya estaba aplicada con otro comprobante (2.7b):
     * ese número no se usó. Vacío si no aplica.
     */
    fun orphanEcf(op: Op): String = OfflineQueue.ecfOf(op)?.let { e -> e.encf.takeIf { db.fiscalQueries.docByEncfIn(it, e.env.ifEmpty { fiscal.env.name }).executeAsOneOrNull() == null } }.orEmpty()

    /** Como [orphanEcf]; además lo deja anotado para anularlo ante la DGII (lo hace quien envía: el principal o la nube, 2.7c). */
    fun voidOrphan(op: Op): String {
        val encf = orphanEcf(op)
        val e = OfflineQueue.ecfOf(op)
        if (encf.isNotBlank() && e != null) {
            val n = encf.takeLast(10).toLongOrNull() ?: return encf
            locked { db.transaction { fiscal.queueVoid(e.type, n, n, EcfVoidReason.ORPHAN, Time.now(), e.env.ifEmpty { fiscal.env.name }) } }
            driver.notifyListeners("ecfVoid")
        }
        return encf
    }

    // ---------- Ventas por confirmar y e-NCF sin uso (2.7b) ----------

    /** Venta guardada sin conexión después de un corte a mitad del cobro: falta confirmar con el principal o la nube. */
    fun isUncertainSale(saleId: Long): Boolean = saleId < 0 && meta.value["dudosa.$saleId"] == "1"

    /** e-NCF firmados sin conexión que no se usaron (la venta ya tenía otro comprobante). Se anulan ante la DGII. */
    val unusedEcfs: List<Pair<String, Long>>
        get() = (meta.value["ecf.sinUso"] ?: "").split(';').filter { it.isNotBlank() }.mapNotNull { e ->
            e.split('|').takeIf { it.size >= 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 0L) }
        }

    private fun addUnusedEcf(encf: String) {
        val list = unusedEcfs.filter { it.first != encf } + (encf to Time.now())
        metaPut("ecf.sinUso", list.joinToString(";") { "${it.first}|${it.second}" })
    }

    /** Anota un movimiento en el kardex con el saldo y el costo después del cambio (dentro de una transacción). */
    internal fun logMove(productId: Long, type: String, qty: Double, note: String, at: Long, user: String, unitCost: Long? = null, branch: Long = opBranch) {
        val p = db.productQueries.selectById(productId).executeAsOneOrNull()
        // El saldo del kardex es el de la sucursal donde pasó el movimiento.
        db.stockMoveQueries.insert(productId, type, qty, note, at, user, unitCost ?: p?.cost ?: 0, stockAt(productId, branch))
        tagBranch("stockMove", lastRowId(), branch)
    }

    /** Mueve mercancía entre almacenes o sucursales, al momento: queda como traslado recibido y en el kárdex de los dos. */
    private fun moveStockLocal(op: Op.MoveStock, now: Long): Long {
        if (op.fromBranch == op.toBranch) throw RuleException("Elige a dónde va la mercancía")
        val from = db.branchQueries.selectById(op.fromBranch).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("El origen no existe o está desactivado")
        val to = db.branchQueries.selectById(op.toBranch).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("El destino no existe o está desactivado")
        val lines = op.lines.filter { it.qty > 0 }
        if (lines.isEmpty()) throw RuleException("Agrega lo que vas a mover")
        val products = lines.groupBy { it.productId }.map { (pid, ls) ->
            val p = db.productQueries.selectById(pid).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Un producto ya no existe")
            if (p.trackStock != 1L) throw RuleException("${p.fullName} no lleva existencias")
            val here = stockAt(pid, from.id)
            if (ls.sumOf { it.qty } > here + 1e-9) throw RuleException("De ${p.fullName} solo hay ${here.fmtQty()} en ${from.name}")
            if (p.serialized == 1L) ls.forEach { l ->
                val sn = cleanSerials(l.serials)
                if (sn.size.toDouble() != l.qty) throw RuleException("${p.fullName}: elige el IMEI de cada unidad")
                sn.forEach { x ->
                    val u = db.inventoryQueries.availableUnit(x).executeAsOneOrNull()
                    if (u == null || u.productId != pid || u.branchId != from.id) throw RuleException("El IMEI $x no está en ${from.name}")
                }
            }
            pid to p
        }.toMap()
        val number = db.transferQueries.nextNumber().executeAsOne()
        db.transferQueries.insert(number, from.id, to.id, TransferStatus.RECEIVED, op.note.trim(), op.user, now)
        val id = db.transferQueries.lastId().executeAsOne()
        for (l in lines) {
            val p = products.getValue(l.productId)
            val sn = if (p.serialized == 1L) cleanSerials(l.serials) else emptyList()
            db.transferQueries.insertItem(id, p.id, p.fullName, l.qty, sn.joinToString(","), p.cost)
            addStockAt(p.id, -l.qty, now, from.id)
            logMove(p.id, MoveType.TRANSFER_OUT, -l.qty, "Traslado #$number a ${to.name}", now, op.user, branch = from.id)
            addStockAt(p.id, l.qty, now, to.id)
            logMove(p.id, MoveType.TRANSFER_IN, l.qty, "Traslado #$number de ${from.name}", now, op.user, branch = to.id)
            sn.forEach { x ->
                db.inventoryQueries.availableUnit(x).executeAsOneOrNull()?.let { u ->
                    db.inventoryQueries.setUnitStatus(UnitStatus.AVAILABLE, null, "Traslado #$number", now, u.id)
                    driver.execute(null, "UPDATE productUnit SET branchId = ? WHERE id = ?", 2) { bindLong(0, to.id); bindLong(1, u.id) }
                }
            }
        }
        driver.execute(null, "UPDATE transfer SET receivedAt = ?, receivedBy = ? WHERE id = ?", 3) { bindLong(0, now); bindString(1, op.user); bindLong(2, id) }
        driver.execute(null, "UPDATE transferItem SET received = qty WHERE transferId = ?", 1) { bindLong(0, id) }
        return id
    }

    private fun branchName(id: Long) = db.branchQueries.selectById(id).executeAsOneOrNull()?.name ?: "otra sucursal"

    /** Envía mercancía a otra sucursal: sale de esta ahora y queda "En camino" (dentro de una transacción). */
    private fun sendTransferLocal(op: Op.SendTransfer, now: Long): Long {
        if (op.toBranch == opBranch) throw RuleException("Elige otra sucursal: la mercancía ya está en esta")
        val dest = db.branchQueries.selectById(op.toBranch).executeAsOneOrNull()?.takeIf { it.active == 1L }
            ?: throw RuleException("La sucursal de destino no existe o está desactivada")
        val lines = op.lines.filter { it.qty > 0 }
        if (lines.isEmpty()) throw RuleException("Agrega lo que vas a enviar")
        val seen = HashSet<String>()
        val products = lines.groupBy { it.productId }.map { (pid, ls) ->
            val p = db.productQueries.selectById(pid).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Un producto de la transferencia ya no existe")
            if (p.trackStock != 1L) throw RuleException("${p.fullName} no lleva existencias")
            val want = ls.sumOf { it.qty }
            val here = stockAt(pid)
            if (want > here + 1e-9) throw RuleException("De ${p.fullName} solo hay ${here.fmtQty()} en esta sucursal")
            if (p.serialized == 1L) ls.forEach { l ->
                val sn = cleanSerials(l.serials)
                if (sn.size.toDouble() != l.qty) throw RuleException("${p.fullName}: elige el IMEI de cada unidad")
                sn.forEach { x ->
                    if (!seen.add(x)) throw RuleException("El IMEI $x está repetido")
                    val u = db.inventoryQueries.availableUnit(x).executeAsOneOrNull()
                    if (u == null || u.productId != pid || u.branchId != opBranch) throw RuleException("El IMEI $x no está en existencia en esta sucursal")
                }
            }
            pid to p
        }.toMap()
        val number = db.transferQueries.nextNumber().executeAsOne()
        db.transferQueries.insert(number, opBranch, op.toBranch, TransferStatus.IN_TRANSIT, op.note.trim(), op.user, now)
        val id = db.transferQueries.lastId().executeAsOne()
        val text = "Transferencia #$number a ${dest.name}"
        for (l in lines) {
            val p = products.getValue(l.productId)
            val sn = if (p.serialized == 1L) cleanSerials(l.serials) else emptyList()
            db.transferQueries.insertItem(id, p.id, p.fullName, l.qty, sn.joinToString(","), p.cost)
            addStockAt(p.id, -l.qty, now)
            logMove(p.id, MoveType.TRANSFER_OUT, -l.qty, text, now, op.user)
            sn.forEach { x -> db.inventoryQueries.availableUnit(x).executeAsOneOrNull()?.let { u ->
                db.inventoryQueries.setUnitStatus(UnitStatus.IN_TRANSIT, null, text, now, u.id)
            } }
        }
        return id
    }

    /** Recibe una transferencia en la sucursal de destino; lo que no llegó queda anotado (dentro de una transacción). */
    private fun receiveTransferLocal(op: Op.ReceiveTransfer, now: Long) {
        val t = db.transferQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("La transferencia no existe")
        if (t.status != TransferStatus.IN_TRANSIT) throw RuleException("Esta transferencia ya está ${TransferStatus.label(t.status).lowercase()}")
        if (t.toBranch != opBranch) throw RuleException("Esta transferencia se recibe en ${branchName(t.toBranch)}")
        val items = db.transferQueries.items(op.id).executeAsList()
        var different = false
        for (it in items) {
            val got = (op.received[it.id] ?: it.qty)
            if (got < 0 || got > it.qty + 1e-9) throw RuleException("${it.name}: lo recibido debe estar entre 0 y ${it.qty.fmtQty()}")
            if (got + 1e-9 < it.qty) different = true
        }
        if (different && op.note.isBlank()) throw RuleException("Escribe qué pasó con lo que no llegó")
        val text = "Transferencia #${t.number} de ${branchName(t.fromBranch)}"
        for (it in items) {
            val got = op.received[it.id] ?: it.qty
            db.transferQueries.setItemReceived(got, it.id)
            if (got > 0) {
                addStockAt(it.productId, got, now)
                logMove(it.productId, MoveType.TRANSFER_IN, got, text, now, op.user, it.cost)
            }
            // IMEI: los que llegaron quedan en existencia aquí; los que no, como pérdida.
            it.serials.split(',').filter { x -> x.isNotBlank() }.forEachIndexed { i, x ->
                db.inventoryQueries.unitBySerial(x).executeAsList().firstOrNull { u -> u.status == UnitStatus.IN_TRANSIT }?.let { u ->
                    if (i < got.toInt()) {
                        db.inventoryQueries.setUnitStatus(UnitStatus.AVAILABLE, null, text, now, u.id)
                        tagBranch("productUnit", u.id)
                    } else db.inventoryQueries.setUnitStatus(UnitStatus.LOST, null, "No llegó: $text", now, u.id)
                }
            }
        }
        db.transferQueries.setReceived(if (different) TransferStatus.DIFFERENT else TransferStatus.RECEIVED, now, op.user, op.note.trim(), op.id)
    }

    /** Cancela una transferencia en camino: la mercancía vuelve a la sucursal de origen (dentro de una transacción). */
    private fun cancelTransferLocal(op: Op.CancelTransfer, now: Long) {
        val t = db.transferQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("La transferencia no existe")
        if (t.status != TransferStatus.IN_TRANSIT) throw RuleException("Solo se cancela una transferencia que todavía no se recibe")
        if (t.fromBranch != opBranch) throw RuleException("La cancela la sucursal que la envió (${branchName(t.fromBranch)})")
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
        val text = "Transferencia #${t.number} cancelada · ${op.reason.trim()}"
        for (it in db.transferQueries.items(op.id).executeAsList()) {
            addStockAt(it.productId, it.qty, now, t.fromBranch)
            logMove(it.productId, MoveType.TRANSFER_IN, it.qty, text, now, op.user, it.cost, branch = t.fromBranch)
            it.serials.split(',').filter { x -> x.isNotBlank() }.forEach { x ->
                db.inventoryQueries.unitBySerial(x).executeAsList().firstOrNull { u -> u.status == UnitStatus.IN_TRANSIT }?.let { u ->
                    db.inventoryQueries.setUnitStatus(UnitStatus.AVAILABLE, null, text, now, u.id)
                }
            }
        }
        db.transferQueries.setStatus(TransferStatus.CANCELLED, op.id)
    }

    /** Crea o cambia una sucursal (dentro de una transacción). */
    private fun saveBranchLocal(op: Op.SaveBranch, now: Long): Long {
        val name = op.name.trim()
        if (name.isBlank()) throw RuleException("Escribe el nombre de la sucursal")
        val all = db.branchQueries.selectAll().executeAsList()
        if (all.any { it.id != op.id && it.name.equals(name, true) }) throw RuleException("Ya hay una sucursal que se llama $name")
        if (op.warehouse == true && op.id == MAIN_BRANCH) throw RuleException("La sucursal Principal vende: no puede ser un almacén")
        if (op.id == null) {
            db.branchQueries.insert(name, op.address.trim(), op.phone.trim(), 1, now)
            return lastRowId().also { id -> if (op.warehouse == true) db.branchQueries.setWarehouse(1, id) }
        }
        op.warehouse?.let { db.branchQueries.setWarehouse(if (it) 1 else 0, op.id) }
        if (!op.active && op.id == MAIN_BRANCH) throw RuleException("La sucursal Principal no se puede desactivar")
        if (!op.active && db.branchQueries.stockAll().executeAsList().any { it.branchId == op.id && it.qty > 1e-9 })
            throw RuleException("Esa sucursal todavía tiene mercancía. Pásala a otra sucursal antes de desactivarla.")
        db.branchQueries.update(name, op.address.trim(), op.phone.trim(), if (op.active) 1 else 0, op.id)
        return op.id
    }

    // ---------- Áreas del negocio ----------

    private fun saveAreaLocal(op: Op.SaveArea, now: Long): Long {
        val name = op.name.trim().take(40)
        if (name.isBlank()) throw RuleException("Escribe el nombre del área (por ejemplo, Colmado)")
        val all = db.areaQueries.selectAll().executeAsList()
        if (all.any { it.id != op.id && it.name.equals(name, true) }) throw RuleException("Ya hay un área que se llama $name")
        val icon = op.icon.takeIf { it in Areas.icons } ?: Areas.iconFor(name)
        if (op.id == null) {
            db.areaQueries.insert(name, op.color, icon, db.areaQueries.maxSort().executeAsOne() + 1, 1, now)
            return db.areaQueries.lastId().executeAsOne()
        }
        all.firstOrNull { it.id == op.id } ?: throw RuleException("Esa área no existe")
        if (!op.active && all.count { it.active == 1L && it.id != op.id } == 0) throw RuleException("Tiene que quedar por lo menos un área. Para no usarlas, apaga \"Áreas del negocio\".")
        db.areaQueries.update(name, op.color, icon, if (op.active) 1 else 0, op.id)
        return op.id
    }

    /** El área que se va a poner: 0 o null = sin área; si no existe, se avisa. */
    private fun checkArea(id: Long?): Long? {
        val a = id?.takeIf { it > 0 } ?: return null
        db.areaQueries.selectById(a).executeAsOneOrNull() ?: throw RuleException("Esa área no existe")
        return a
    }

    /** Anota o cambia el área de un equipo. Con [onlyNew], solo si no estaba (nunca cambia uno que ya está). */
    private fun setDeviceAreasLocal(d: AreaDevice, onlyNew: Boolean): Boolean {
        val id = d.id.trim()
        if (id.isEmpty()) throw RuleException("El equipo no tiene identificador")
        val s = currentSettings()
        val list = Areas.devices(s)
        val old = list.firstOrNull { it.id == id }
        if (onlyNew && old != null) return false
        // Al anotarse usa todas las áreas: cuál usa lo decide quien tiene el permiso de Configuración.
        val areas = if (onlyNew) emptyList() else d.areas.distinct().filter { a -> db.areaQueries.selectById(a).executeAsOneOrNull() != null }
        val clean = AreaDevice(id.take(80), d.name.trim().ifBlank { old?.name ?: "Equipo" }.take(40), d.kind.trim().ifBlank { old?.kind.orEmpty() }.take(40), areas)
        val next = if (old == null) list + clean else list.map { if (it.id == id) clean else it }
        db.settingQueries.upsert("areaDevices", Areas.encodeDevices(next))
        return true
    }

    /** El área de la caja de un equipo: la suya si usa una sola (con las áreas encendidas). */
    private fun cashAreaOf(deviceId: String): Long? {
        val s = currentSettings()
        if (!s.areasOn) return null
        return Areas.deviceAreas(s, deviceId).singleOrNull()
    }

    /** El área de un producto ahora mismo (dentro de una transacción). null con las áreas apagadas. */
    private fun productAreaNow(productId: Long?, s: AppSettings = currentSettings()): Long? {
        if (!s.areasOn) return null
        val areas = db.areaQueries.selectAll().executeAsList()
        if (areas.isEmpty()) return null
        val p = productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
        return Areas.of(p, db.categoryQueries.selectAll().executeAsList(), s, areas)
    }

    /**
     * El área de cada línea de una venta (o pedido): la que trae la línea (el área del producto cuando se vendió en el
     * equipo) o, si no la trae (equipo anterior a las áreas), la del producto ahora. Una línea sin producto (mano de obra)
     * es del área del equipo si usa una sola; si no, de "Productos sin área van a". Con las áreas apagadas, ninguna.
     */
    private fun lineAreas(lines: List<CartLine>, deviceId: String, s: AppSettings = currentSettings()): List<Long?> {
        if (!s.areasOn) return lines.map { null }
        val areas = db.areaQueries.selectAll().executeAsList()
        if (areas.isEmpty()) return lines.map { null }
        val cats = db.categoryQueries.selectAll().executeAsList()
        val dev = Areas.deviceAreas(s, deviceId).singleOrNull()
        return lines.map { l ->
            l.areaId?.takeIf { a -> areas.any { it.id == a } }
                ?: if (l.productId == null) dev ?: Areas.fallback(s, areas)
                else Areas.of(db.productQueries.selectById(l.productId).executeAsOneOrNull(), cats, s, areas)
        }
    }

    /**
     * "Cada caja vende solo su área": en un equipo de un área (o de algunas) no se cobran productos de otra. No aplica a
     * lo que se vendió sin conexión (ya se cobró) ni con las áreas apagadas.
     */
    private fun checkDeviceArea(lines: List<CartLine>, areasOfLines: List<Long?>, deviceId: String, s: AppSettings) {
        if (!s.areasOn || !s.areaDeviceOnly) return
        val mine = Areas.deviceAreas(s, deviceId)
        if (mine.isEmpty()) return
        lines.forEachIndexed { i, l ->
            val a = areasOfLines.getOrNull(i) ?: return@forEachIndexed
            if (l.productId != null && a !in mine)
                throw RuleException(Areas.otherAreaText(s, db.areaQueries.selectAll().executeAsList(), a, deviceId) + " (${l.name.substringBefore(" · ")})")
        }
    }

    /** IMEI y variante del producto. Al crear una variante de otro producto, este entra al grupo. */
    private fun saveExtras(d: ProductDraft, id: Long) {
        d.askPrice?.let { a ->
            val on = a.on && d.isService && d.sessions <= 0
            db.productQueries.setAskPrice(if (on) 1 else 0, if (on) AskPrices.cleanLabel(a.detail) else "", id)
        }
        d.meat?.let { m ->
            val byWeight = Scale.isWeight(d.unit) && !d.isService
            // La pieza para despiezar se guarda en la unidad en que se compra (kilos): no lleva "La compro por".
            val carcass = m.carcass && byWeight && d.trackStock && !d.serialized
            val buy = Scale.norm(m.buyUnit).takeIf { byWeight && !carcass && Scale.isWeight(it) && it != Scale.norm(d.unit) } ?: ""
            db.productQueries.setMeat(buy, if (carcass) 1 else 0, id)
        }
        // Rebaja del precio: oferta o descuento, nunca los dos (guardar uno borra el otro).
        val offerOn = (d.offer?.price ?: 0) > 0
        val discountOn = (d.discount?.pct ?: 0) > 0
        if (offerOn && discountOn) throw RuleException("Pon una oferta o un descuento, no los dos")
        d.offer?.let { o ->
            Offers.problem(d.price, o)?.let { throw RuleException(it) }
            db.productQueries.setOffer(o.price.coerceAtLeast(0), if (o.price > 0) o.until.trim() else "", id)
        }
        d.discount?.let { k ->
            Offers.discountProblem(d.price, k)?.let { throw RuleException(it) }
            db.productQueries.setDiscount(k.pct.coerceAtLeast(0).toLong(), if (k.pct > 0) k.until.trim() else "", id)
        }
        if (offerOn) db.productQueries.setDiscount(0, "", id)
        if (discountOn) db.productQueries.setOffer(0, "", id)
        // Venta al por mayor (85): cómo se vende por mayor y desde cuántas unidades.
        d.wholesale?.let { w ->
            Wholesale.problem(d.price, w)?.let { throw RuleException(it) }
            db.productQueries.setWholesale(w.mode.toLong(), if (w.mode == Wholesale.FIXED) w.price else 0, w.min.coerceAtLeast(0.0), id)
        }
        d.taxRate?.let { r -> db.productQueries.setTaxRate(if (d.taxable) Itbis.stored(r, settings.value.taxRate) else null, id) }
        d.drug?.let { g ->
            val c = g.controlled.takeIf { it in Controlled.all } ?: ""
            db.productQueries.setDrug(g.active.trim().take(80), g.strength.trim().take(30), g.form.trim().take(40), g.lab.trim().take(60), if (g.rx || c.isNotEmpty()) 1 else 0, c, id)
        }
        db.productQueries.setExtras(if (d.serialized) 1 else 0, d.variantGroup.trim(), d.variantName.trim(), id)
        db.productQueries.setSessions(d.sessions.coerceIn(0, 1000).toLong(), d.sessionDays.coerceIn(0, 3650).toLong(), id)
        db.productQueries.setMembership(if (d.membership && d.sessions > 0) 1 else 0, if (d.membership && d.rollover) 1 else 0, id)
        d.packs?.let { packs ->
            val clean = if (d.isService || d.serialized) emptyList() else packs.map { it.copy(name = it.name.trim(), code = it.code.trim()) }
            Packs.problem(clean, d.price)?.let { throw RuleException(it) }
            // El código de una presentación no puede ser el de otro producto (ni el de otra presentación).
            for (k in clean.filter { it.code.isNotEmpty() }) {
                if (k.code.equals(d.code.trim(), true)) throw RuleException("${k.name}: su código es el mismo del producto")
                (db.productQueries.selectByCode(k.code).executeAsList() + db.productQueries.selectByAltCode(k.code).executeAsList())
                    .firstOrNull { it.active == 1L && it.id != id }?.let { throw RuleException("El código ${k.code} ya lo tiene \"${it.name}\"") }
                db.productQueries.selectActive().executeAsList().firstOrNull { o -> o.id != id && Packs.of(o).any { it.code.equals(k.code, true) } }
                    ?.let { throw RuleException("El código ${k.code} ya lo tiene una presentación de \"${it.name}\"") }
            }
            db.productQueries.setPacks(Packs.encode(clean), id)
        }
        d.scale?.let { sc ->
            val c = sc.code.trim()
            if (c.isNotEmpty()) {
                if (c.any { !it.isDigit() } || c.length > 6) throw RuleException("El código de báscula lleva solo números (hasta 6)")
                if (c.toInt() == 0) throw RuleException("El código de báscula no puede ser 0")
                if (!Scale.isWeight(d.unit)) throw RuleException("Para usar la báscula, el producto se vende por libra, kilo u onza")
                db.productQueries.selectActive().executeAsList().firstOrNull { it.id != id && it.scaleCode.isNotBlank() && it.scaleCode.toIntOrNull() == c.toInt() }
                    ?.let { throw RuleException("El código de báscula $c ya lo tiene \"${it.name}\"") }
            }
            db.productQueries.setScale(c, sc.days.coerceIn(0, 365).toLong(), id)
        }
        d.weigh?.let { w ->
            val byWeight = Scale.isWeight(d.unit) && !d.isService
            if (w.tare < 0 || w.min < 0) throw RuleException("La tara y el peso mínimo no pueden ser negativos")
            db.productQueries.setWeigh(
                if (byWeight) Scale.round3(w.tare.coerceAtMost(1000.0)) else 0.0,
                if (byWeight) Scale.round3(w.min.coerceAtMost(100_000.0)) else 0.0,
                if (byWeight && w.quick) 1 else 0, id,
            )
        }
        d.washPrices?.let { w ->
            if (w.prices.values.any { it < 0 }) throw RuleException("Los precios no pueden ser negativos")
            db.productQueries.setWashPrices(if (w.prices.isEmpty() && w.minutes == 0) "" else WashPrices.encode(w.copy(minutes = w.minutes.coerceIn(0, 600))), id)
        }
        d.washPlan?.let { p ->
            if (p.washes < 0 || p.plates !in 1..5 || p.perDay < 0) throw RuleException("Revisa los datos del plan")
            if (p.services.isEmpty()) throw RuleException("Elige los servicios que cubre el plan")
            db.productQueries.setWashPlan(WashPlan.encode(p.copy(days = p.days.coerceIn(1, 3650))), id)
        }
        // Reservas separadas: se reserva en la página de masajes (nunca uno con precios por vehículo).
        d.bookSpa?.let { on ->
            val wash = db.productQueries.selectById(id).executeAsOneOrNull()?.washPrices.orEmpty()
            db.productQueries.setBookSpa(if (on && d.isService && wash.isBlank()) 1 else 0, id)
        }
        val owner = d.variantGroup.removePrefix("g").toLongOrNull()
        if (d.variantGroup.startsWith("g") && owner != null && owner != id) db.productQueries.joinGroup(d.variantGroup, owner)
    }

    /**
     * Cambiar un producto o un cliente con lo que se veía al abrir su ficha ([Op.SaveProduct.was], [Op.SaveClient.was]):
     * la operación con solo lo que cambió quien guarda (lo demás, como está ahora) y el texto para la actividad si los dos
     * equipos cambiaron el mismo dato (null si no). Lo demás pasa igual.
     */
    private fun mergeEdits(op: Op): Pair<Op, String?> {
        if (op is Op.SaveProduct && op.was != null) {
            val p = op.draft.id?.let { db.productQueries.selectById(it).executeAsOneOrNull() } ?: return op.copy(was = null) to null
            val sym = currentSettings().currencySymbol
            val cats by lazy { db.categoryQueries.selectAll().executeAsList().associate { it.id to it.name } }
            val sups by lazy { db.supplierQueries.selectAll().executeAsList().associate { it.id to it.name } }
            val names = EditMerge.Names(
                money = { Money.format(it, sym) },
                category = { id -> id?.let { cats[it] ?: "otra categoría" } ?: "sin categoría" },
                supplier = { id -> id?.let { sups[it] ?: "otro proveedor" } ?: "sin proveedor" },
            )
            val (d, clashes) = EditMerge.product(op.draft, op.was, EditMerge.productNow(p, settings.value.taxRate), names)
            return op.copy(draft = d, was = null) to clashes.takeIf { it.isNotEmpty() }?.let { EditMerge.auditText(p.fullName, it) }
        }
        if (op is Op.SaveClient && op.was != null) {
            val c = op.id?.let { db.clientQueries.selectById(it).executeAsOneOrNull() } ?: return op.copy(was = null) to null
            val (merged, clashes) = EditMerge.client(op, c)
            return merged to clashes.takeIf { it.isNotEmpty() }?.let { EditMerge.auditText(c.name, it) }
        }
        return op to null
    }

    /** Crea o cambia un producto (dentro de la transacción). Devuelve su id. */
    private fun saveProductLocal(op: Op.SaveProduct, now: Long): Long {
        // Todo producto lleva código: si no lo escribieron, se le asigna uno para su etiqueta.
        var d = if (op.draft.code.isBlank()) op.draft.copy(code = newCode()) else op.draft
        if (d.serialized) d = d.copy(trackStock = true, isService = false)
        if (d.sessions > 0) d = d.copy(trackStock = false, isService = true, serialized = false)
        if (d.price <= 0) throw RuleException("El precio de venta debe ser mayor que cero")
        if (d.cost < 0) throw RuleException("El costo no puede ser negativo")
        (db.productQueries.selectByCode(d.code.trim()).executeAsList() + db.productQueries.selectByAltCode(d.code.trim()).executeAsList())
            .firstOrNull { it.active == 1L && it.id != d.id }
            ?.let { throw RuleException("El código ${d.code.trim()} ya lo tiene \"${it.name}\"") }
        db.productQueries.selectActive().executeAsList()
            .firstOrNull { o -> o.id != d.id && o.packs.isNotEmpty() && Packs.presentations(o).any { it.code.equals(d.code.trim(), true) } }
            ?.let { throw RuleException("El código ${d.code.trim()} es de una presentación de \"${it.name}\"") }
        return if (d.id == null) {
            db.productQueries.insert(
                d.name.trim(), d.code.trim(), d.categoryId, d.supplierId, d.cost, d.price, d.initialStock, d.minStock,
                d.unit.ifBlank { "und" }, if (d.taxable) 1 else 0, if (d.trackStock) 1 else 0, d.imagePath, d.description.trim(), now, now,
            )
            val id = db.productQueries.lastId().executeAsOne()
            db.branchQueries.ensureRow("$id:$opBranch", id, opBranch, d.initialStock)
            db.productQueries.setService(if (d.isService) 1 else 0, id)
            saveExtras(d, id)
            // Áreas: la que eligieron o, si no, la de su categoría.
            (if (d.areaId != null) checkArea(d.areaId) else d.categoryId?.let { c -> db.categoryQueries.selectAll().executeAsList().firstOrNull { it.id == c }?.areaId })
                ?.let { db.areaQueries.setProductArea(it, now, id) }
            if (d.initialStock != 0.0) logMove(id, MoveType.INITIAL, d.initialStock, "", now, op.user)
            id
        } else {
            // Cambiar el costo de un producto pide "Cambiar costos" (el dueño y el administrador siempre lo tienen). Se revisa
            // aquí, donde se sabe el costo de antes, para que valga igual en el equipo, en la red local y en la nube.
            db.productQueries.selectById(d.id).executeAsOneOrNull()?.let { before ->
                if (before.cost != d.cost) {
                    val who = db.appUserQueries.selectAll().executeAsList().firstOrNull { it.name == op.user && it.active == 1L }
                    if (who != null && !OpRules.can(who, Permission.COST_EDIT)) throw RuleException("No tienes permiso para cambiar el costo (${Permission.COST_EDIT.title})")
                }
            }
            db.productQueries.update(
                d.name.trim(), d.code.trim(), d.categoryId, d.supplierId, d.cost, d.price, d.minStock,
                d.unit.ifBlank { "und" }, if (d.taxable) 1 else 0, if (d.trackStock) 1 else 0, d.imagePath, d.description.trim(), now, d.id,
            )
            db.productQueries.setService(if (d.isService) 1 else 0, d.id)
            saveExtras(d, d.id)
            if (d.areaId != null) db.areaQueries.setProductArea(checkArea(d.areaId), now, d.id)
            d.id
        }
    }

    /**
     * Editar en hoja (dentro de la transacción): todo o nada. Revisa primero todos los productos (que existan, que no
     * hayan cambiado en otra caja, códigos, precios) y después guarda; las existencias quedan como ajuste con su motivo.
     */
    private fun editSheetLocal(op: Op.EditProductsBatch, now: Long): Int {
        val items = op.items.filter { it != SheetChange(it.id, was = it.was) }
        if (items.isEmpty()) throw RuleException("No hay cambios que guardar")
        if (items.size > 5_000) throw RuleException("Son demasiados productos para guardar de una vez (máximo 5,000)")
        if (items.map { it.id }.toSet().size != items.size) throw RuleException("Un producto viene dos veces en la hoja")
        val business = settings.value.taxRate
        val stockChanges = items.any { it.stock != null }
        if (stockChanges && op.reason.isBlank()) throw RuleException("Elige el motivo del ajuste de existencia")
        val note = SheetEdit.moveNote(op.reason)
        val cats = db.categoryQueries.selectAll().executeAsList().map { it.id }.toSet()
        val products = items.associate { c ->
            val p = db.productQueries.selectById(c.id).executeAsOneOrNull()?.takeIf { it.active == 1L }
                ?: throw RuleException("Un producto de la hoja ya no existe (lo borraron en otra caja)")
            c.id to p
        }
        // Lo que cambió en otra caja desde que se cargó la hoja: no se pisa (lo que esperó sin internet sí se guarda).
        if (!op.offline) {
            val changed = items.mapNotNull { c -> SheetEdit.serverConflicts(c, products.getValue(c.id), business).takeIf { it.isNotEmpty() }?.let { "${products.getValue(c.id).fullName} (${it.joinToString(", ")})" } }
            if (changed.isNotEmpty()) throw RuleException("Cambió en otra caja mientras editabas: ${changed.take(5).joinToString("; ")}${if (changed.size > 5) " y ${changed.size - 5} más" else ""}. Vuelve a guardar para revisarlo.")
        }
        // Códigos: ni de otro producto ni repetidos en la hoja.
        val newCodes = items.mapNotNull { c -> c.code?.trim()?.let { c.id to it } }
        newCodes.groupBy { it.second.lowercase() }.values.firstOrNull { it.size > 1 }?.let { throw RuleException("El código ${it.first().second} está repetido en la hoja") }
        if (newCodes.isNotEmpty()) {
            val moving = newCodes.map { it.first }.toSet()
            val owners = SheetEdit.codeOwners(db.productQueries.selectActive().executeAsList().filter { it.id !in moving } +
                products.values.filter { it.id in moving }.map { it.copy(code = "") })
            for ((id, code) in newCodes) {
                if (code.isEmpty()) throw RuleException("${products.getValue(id).fullName}: el código no puede quedar vacío")
                owners[code.lowercase()]?.takeIf { it != id }?.let { o ->
                    throw RuleException("El código $code ya lo tiene \"${db.productQueries.selectById(o).executeAsOneOrNull()?.fullName ?: "otro producto"}\"")
                }
            }
        }
        for (c in items) {
            val p = products.getValue(c.id)
            c.name?.let { if (it.isBlank()) throw RuleException("El nombre no puede quedar vacío") }
            c.price?.let { if (it <= 0) throw RuleException("${p.fullName}: el precio de venta debe ser mayor que cero") }
            c.cost?.let { if (it < 0) throw RuleException("${p.fullName}: el costo no puede ser negativo") }
            c.minStock?.let { if (it < 0) throw RuleException("${p.fullName}: el mínimo no puede ser negativo") }
            c.categoryId?.let { if (it != 0L && it !in cats) throw RuleException("Una categoría de la hoja ya no existe") }
            c.taxRate?.let { if (it < 0 || it > 100) throw RuleException("El ITBIS no es válido") }
            c.stock?.let { s ->
                if (s < 0) throw RuleException("${p.fullName}: la existencia no puede quedar en negativo")
                SheetEdit.stockLock(p)?.let { throw RuleException("${p.fullName}: $it") }
            }
        }
        for (c in items) {
            val p = products.getValue(c.id)
            val taxable = c.taxRate?.let { if (it > 0) 1L else 0L } ?: p.taxable
            val catalog = c.name != null || c.code != null || c.categoryId != null || c.cost != null || c.price != null || c.minStock != null || c.taxRate != null
            if (catalog) {
                db.productQueries.update(
                    c.name?.trim() ?: p.name, c.code?.trim() ?: p.code, c.categoryId?.let { if (it == 0L) null else it } ?: p.categoryId, p.supplierId,
                    c.cost ?: p.cost, c.price ?: p.price, c.minStock ?: p.minStock, p.unit, taxable, p.trackStock, p.imagePath, p.description, now, p.id,
                )
                c.taxRate?.let { db.productQueries.setTaxRate(if (it > 0) Itbis.stored(it, business) else null, p.id) }
            }
            c.stock?.let { s ->
                val here = stockAt(p.id)
                // Con la existencia que se veía, se aplica la diferencia (como el conteo): lo vendido mientras tanto no se borra.
                val target = c.was?.stock?.let { (s + (here - it)).coerceAtLeast(0.0) } ?: s
                if (kotlin.math.abs(target - here) > 1e-9) {
                    setStockAt(p.id, target, now)
                    logMove(p.id, MoveType.ADJUST, target - here, note, now, op.user)
                }
            }
        }
        return items.size
    }

    private fun cleanSerials(list: List<String>): List<String> = list.map { it.trim().uppercase() }.filter { it.isNotEmpty() }

    /**
     * Compra (dentro de una transacción). Devuelve su id. [docSubtotal]: el subtotal de la factura (desde una e-CF recibida:
     * así la compra y el 606 dicen lo mismo que la factura, aunque algo no entre al inventario o haya centavos de redondeo).
     */
    internal fun savePurchaseLocal(op: Op.SavePurchase, now: Long, docSubtotal: Long? = null): Long {
        val lines = op.lines.filter { it.qty != 0.0 }
        if (lines.isEmpty()) throw RuleException("La compra no tiene productos")
        lines.forEach {
            if (it.qty < 0) throw RuleException("Las cantidades de una compra deben ser positivas")
            if (it.unitCost < 0) throw RuleException("El costo no puede ser negativo")
            if (it.lots.any { lt -> lt.qty <= 0 || lt.lot.isBlank() }) throw RuleException("Cada lote lleva su número y sus unidades")
            if (it.lots.sumOf { lt -> lt.qty } > it.qty + 1e-9) throw RuleException("Los lotes suman más de lo que entra")
            if (it.buyQty < 0 || it.buyCost < 0) throw RuleException("Las cantidades y los costos de una compra deben ser positivos")
        }
        if (op.tax < 0) throw RuleException("El ITBIS no puede ser negativo")
        val target = op.branchId ?: opBranch
        if (target != opBranch) db.branchQueries.selectById(target).executeAsOneOrNull()?.takeIf { it.active == 1L }
            ?: throw RuleException("El almacén de la compra no existe o está desactivado")
        val ncf = op.ncf.trim().uppercase()
        ncfProblem(ncf)?.let { throw RuleException(it) }
        val rnc = op.supplierRnc.filter(Char::isDigit)
        if (ncf.isNotEmpty() && db.inventoryQueries.purchaseByNcf(ncf, rnc).executeAsOneOrNull() != null)
            throw RuleException("Ya registraste una compra con el NCF $ncf de este proveedor")
        val seen = HashSet<String>()
        val products = lines.associate { l ->
            val p = db.productQueries.selectById(l.productId).executeAsOneOrNull() ?: throw RuleException("Un producto de la compra ya no existe")
            if (p.serialized == 1L) {
                val sn = cleanSerials(l.serials)
                if (sn.size.toDouble() != l.qty) throw RuleException("${p.fullName}: escribe o escanea un IMEI por cada unidad (${l.qty.fmtQty()})")
                sn.forEach { if (!seen.add(it) || db.inventoryQueries.availableUnit(it).executeAsOneOrNull() != null) throw RuleException("El IMEI $it ya está en existencia") }
            }
            l.productId to p
        }
        val subtotal = docSubtotal ?: lines.sumOf { it.total }
        val number = db.inventoryQueries.nextPurchaseNumber().executeAsOne()
        db.inventoryQueries.insertPurchase(
            number, op.supplierId, op.supplierName.trim(), rnc, ncf, op.docDate, subtotal, op.tax, subtotal + op.tax,
            op.paymentMethod, op.note.trim(), op.user, now,
        )
        val id = db.inventoryQueries.lastId().executeAsOne()
        tagBranch("purchase", id, target)
        val text = listOf("Compra #$number", op.supplierName.trim(), ncf).filter { it.isNotBlank() }.joinToString(" · ")
        for (l in lines) {
            val p = db.productQueries.selectById(l.productId).executeAsOne()
            val sn = if (products.getValue(l.productId).serialized == 1L) cleanSerials(l.serials) else emptyList()
            db.inventoryQueries.insertPurchaseItem(id, p.id, p.fullName, l.qty, l.unitCost, sn.joinToString(","))
            // Carnicería: cómo se compró (10 kg a RD$420 el kilo), para la próxima entrada y el aviso de que subió.
            if (l.buyQty > 0) db.inventoryQueries.setPurchaseItemBuy(l.buyQty, Scale.norm(l.buyUnit), l.buyCost, lastRowId())
            db.productQueries.setCost(Costs.average(p.stock, p.cost, l.qty, l.unitCost), now, p.id)
            if (p.trackStock == 1L) {
                addStockAt(p.id, l.qty, now, target)
                logMove(p.id, MoveType.PURCHASE, l.qty, text, now, op.user, l.unitCost, branch = target)
                l.lots.forEach { addLot(p.id, target, it, op.supplierName, now) }
            }
            sn.forEach { db.inventoryQueries.insertUnit(p.id, it, UnitStatus.AVAILABLE, l.unitCost, id, "", now, now); tagBranch("productUnit", lastRowId(), target) }
        }
        // A crédito: queda en cuentas por pagar (si ya llegó su e-CF a crédito, se une con esa cuenta).
        if (op.paymentMethod == PaymentMethods.CREDIT) {
            val fromEcf = ncf.takeIf { it.isNotEmpty() }?.let { db.payableQueries.byDoc(it).executeAsList().firstOrNull() }
            if (fromEcf != null) db.payableQueries.setPurchase(id, now, fromEcf.id)
            else {
                db.payableQueries.insert(Payables.PURCHASE, op.supplierId, op.supplierName.trim().ifBlank { "Suplidor" }, "Compra #$number", ncf, id, null,
                    subtotal + op.tax, subtotal + op.tax, op.dueAt ?: (Time.startOfDay(now) + Payables.DEFAULT_DAYS * 86_400_000L + 86_399_000L), "", "", op.user, now, now)
                tagBranch("payable", db.payableQueries.lastId().executeAsOne())
            }
        }
        // Llegó lo del pedido por recibir: el pedido se quita.
        op.orderId?.let { db.purchaseOrderQueries.remove(it) }
        return id
    }

    /** Guarda (o cambia) un pedido por recibir: no toca la existencia ni el costo. */
    private fun savePurchaseOrderLocal(op: Op.SavePurchaseOrder, now: Long): Long {
        val lines = SupplierOrders.check(op.lines)
        lines.forEach { l -> db.productQueries.selectById(l.productId).executeAsOneOrNull() ?: throw RuleException("Un producto del pedido ya no existe") }
        val supplier = op.supplierId?.let { db.supplierQueries.selectById(it).executeAsOneOrNull() }
        val name = supplier?.name ?: op.supplierName.trim()
        val text = SupplierOrders.encode(lines)
        if (op.id != null) {
            db.purchaseOrderQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese pedido ya se recibió o se quitó")
            db.purchaseOrderQueries.update(supplier?.id, name, text, op.note.trim(), op.user, now, op.id)
            return op.id
        }
        db.purchaseOrderQueries.insert(supplier?.id, name, text, op.note.trim(), opBranch, op.user, now, now)
        return db.purchaseOrderQueries.lastId().executeAsOne()
    }

    // ================= Entrar mercancía desde la factura del suplidor (61) =================

    /** La compra con la que entró una factura recibida (la unida, o una compra de antes con su mismo e-NCF). */
    private fun ecfPurchaseOf(r: com.vitrinapos.db.EcfReceived): com.vitrinapos.db.Purchase? =
        (r.purchaseId?.let { db.inventoryQueries.purchaseById(it).executeAsOneOrNull() }
            ?: db.inventoryQueries.purchaseByNcf(r.encf, com.vitrinapos.fiscal.TaxId.digits(r.issuerRnc)).executeAsOneOrNull())
            ?.takeIf { it.status == SaleStatus.OK }

    /** El suplidor de la factura por su RNC; si no estaba, se crea con el nombre que trae la factura. */
    private fun supplierForEcf(r: com.vitrinapos.db.EcfReceived, now: Long): com.vitrinapos.db.Supplier {
        val rnc = com.vitrinapos.fiscal.TaxId.digits(r.issuerRnc)
        db.supplierQueries.selectAll().executeAsList().firstOrNull { com.vitrinapos.fiscal.TaxId.digits(it.docId) == rnc }?.let { return it }
        db.supplierQueries.insert(r.issuerName.trim().ifBlank { "RNC ${com.vitrinapos.fiscal.TaxId.format(rnc)}" }.take(120), "", "", "",
            com.vitrinapos.fiscal.TaxId.format(rnc), "", "Se creó solo con su factura electrónica ${r.encf}", now)
        return db.supplierQueries.selectById(db.supplierQueries.lastId().executeAsOne()).executeAsOne()
    }

    /** Entra la mercancía de una factura recibida: suplidor, productos nuevos, precios, lo que se recuerda y la compra. */
    private fun enterEcfGoodsLocal(op: Op.EnterEcfGoods, now: Long): Long {
        val r = db.ecfReceivedQueries.byId(op.ecfId).executeAsOneOrNull() ?: throw RuleException("Esa factura recibida ya no está")
        ecfPurchaseOf(r)?.let { throw RuleException("Esta factura ya entró al inventario con la compra #${it.number}") }
        if (r.inventory == EcfEntry.EXPENSE) throw RuleException("Esta factura está marcada como gasto. Quítale la marca para entrarla como mercancía.")
        if (r.status == "REJECTED") throw RuleException("Rechazaste esta factura: no se puede entrar al inventario")
        if (r.type !in EcfEntry.GOODS_TYPES) throw RuleException("Una nota de crédito o de débito no trae mercancía")
        if (op.paymentMethod != PaymentMethods.CASH && op.paymentMethod != PaymentMethods.CREDIT) throw RuleException("Elige si se pagó al contado o a crédito")
        val inLines = op.lines.filter { !it.skip }
        if (inLines.isEmpty()) throw RuleException("Ninguna línea entra al inventario. Si no es mercancía, márcala como gasto.")
        val s = currentSettings()
        val supplier = supplierForEcf(r, now)
        val rnc = com.vitrinapos.fiscal.TaxId.digits(r.issuerRnc)
        val purchaseLines = ArrayList<PurchaseLine>()
        for (l in inLines) {
            if (l.units <= 0) throw RuleException("${l.label.ifBlank { "Una línea" }}: escribe cuántas unidades trae")
            if (l.unitCost < 0) throw RuleException("El costo no puede ser negativo")
            val pid = if (l.productId != null) {
                val p = db.productQueries.selectById(l.productId).executeAsOneOrNull()?.takeIf { it.active == 1L }
                    ?: throw RuleException("${l.label.ifBlank { "Un producto" }}: el producto que elegiste ya no existe")
                if (p.serialized == 1L) throw RuleException("${p.fullName} lleva IMEI: entra esa línea con Nueva compra")
                // Precio nuevo (el que gana lo mismo con el costo nuevo, o el que escribió el dueño).
                if (l.price != null && l.price > 0 && l.price != p.price) db.productQueries.update(
                    p.name, p.code, p.categoryId, p.supplierId, p.cost, l.price, p.minStock, p.unit, p.taxable, p.trackStock, p.imagePath, p.description,
                    maxOf(now, p.createdAt + 1), p.id,
                )
                if (p.supplierId == null) db.productQueries.selectById(p.id).executeAsOne().let { q ->
                    db.productQueries.update(q.name, q.code, q.categoryId, supplier.id, q.cost, q.price, q.minStock, q.unit, q.taxable, q.trackStock, q.imagePath, q.description, maxOf(now, q.updatedAt), q.id)
                }
                p.id
            } else {
                val n = l.newProduct ?: throw RuleException("${l.label.ifBlank { "Una línea" }}: elige el producto o créalo")
                if (n.name.isBlank()) throw RuleException("Ponle nombre al producto nuevo")
                // Nunca se repite un producto sin querer: si ya hay uno con ese nombre (o ese código), se elige ese.
                val norm = EcfEntry.normalized(n.name)
                db.productQueries.selectActive().executeAsList().firstOrNull { EcfEntry.normalized(it.fullName) == norm }
                    ?.let { throw RuleException("Ya tienes \"${it.fullName}\": elígelo en vez de crear otro") }
                saveProductLocal(Op.SaveProduct(ProductDraft(
                    null, n.name.trim(), n.code.trim(), n.categoryId, supplier.id, l.unitCost, n.price, 0.0, 0.0, n.unit.ifBlank { "und" },
                    n.taxable, true, null, "", taxRate = if (n.taxable) (n.rate ?: s.taxRate) else 0.0,
                ), op.user), now)
            }
            purchaseLines += PurchaseLine(pid, l.units, l.unitCost)
            // Lo que se recuerda para la próxima factura de este suplidor.
            if (l.remember && l.itemKey.isNotBlank() && rnc.isNotEmpty()) {
                val key = EcfEntry.mapKey(rnc, l.itemKey)
                val old = db.supplierItemQueries.byKey(key).executeAsOneOrNull()
                db.supplierItemQueries.upsert(key, rnc, l.itemKey, l.label.take(120), pid, l.packQty.takeIf { it > 0 } ?: 1.0, l.packName.take(30),
                    if (old != null && old.productId == pid) old.uses + 1 else 1, op.user, now)
            }
        }
        val docDate = EcfEntry.issuedAt(r.issuedOn) ?: r.receivedAt
        val purchaseId = savePurchaseLocal(
            Op.SavePurchase(supplier.id, supplier.name, rnc, r.encf, docDate, purchaseLines, r.tax, op.paymentMethod,
                "Desde la factura electrónica ${r.encf}", op.user, dueAt = op.dueAt, branchId = op.branchId),
            now, docSubtotal = r.total - r.tax,
        )
        // Si la factura ya estaba en Por pagar (llegó a crédito), esa cuenta es la de la compra: no se cuenta dos veces.
        db.payableQueries.byReceived(r.id).executeAsList().filter { it.purchaseId == null }.forEach { db.payableQueries.setPurchase(purchaseId, now, it.id) }
        db.ecfReceivedQueries.setInventory(purchaseId, EcfEntry.PURCHASE, "", now, op.user, r.id)
        return purchaseId
    }

    /** "Deshacer" el mismo día: se anula la compra (existencias, costo y Por pagar) y la factura vuelve a quedar sin entrar. */
    private fun undoEcfGoodsLocal(op: Op.UndoEcfGoods, now: Long) {
        val r = db.ecfReceivedQueries.byId(op.ecfId).executeAsOneOrNull() ?: throw RuleException("Esa factura recibida ya no está")
        val pu = r.purchaseId?.let { db.inventoryQueries.purchaseById(it).executeAsOneOrNull() }?.takeIf { it.status == SaleStatus.OK }
            ?: run { db.ecfReceivedQueries.setInventory(null, "", "", null, "", r.id); return }
        if (Time.startOfDay(pu.createdAt) != Time.startOfDay(now))
            throw RuleException("Solo se puede deshacer el mismo día. Para corregirla, anula la compra #${pu.number} en Inventario → Compras.")
        voidPurchaseLocal(Op.VoidPurchase(pu.id, "Deshecha desde la factura ${r.encf}", op.user), now)
        db.ecfReceivedQueries.setInventory(null, "", "", null, "", r.id)
    }

    /** "Es un gasto, no mercancía": cuenta como gasto con su categoría (y su cuenta por pagar, si llegó a crédito, también). */
    private fun markEcfExpenseLocal(op: Op.MarkEcfExpense, now: Long) {
        val r = db.ecfReceivedQueries.byId(op.ecfId).executeAsOneOrNull() ?: throw RuleException("Esa factura recibida ya no está")
        if (op.undo) {
            if (r.inventory == EcfEntry.EXPENSE) db.ecfReceivedQueries.setInventory(null, "", "", null, "", r.id)
            return
        }
        ecfPurchaseOf(r)?.let { throw RuleException("Esta factura ya entró al inventario con la compra #${it.number}") }
        val cat = op.category.trim().take(40)
        if (cat.isEmpty()) throw RuleException("Elige de qué es el gasto")
        db.ecfReceivedQueries.setInventory(null, EcfEntry.EXPENSE, cat, now, op.user, r.id)
        db.payableQueries.byReceived(r.id).executeAsList().forEach { db.payableQueries.setCategory(cat, it.id) }
    }

    // ================= Cuentas por pagar =================

    private fun savePayableLocal(op: Op.SavePayable, now: Long): Long {
        val concept = op.concept.trim().ifBlank { throw RuleException("Escribe qué se paga (luz, alquiler…)") }
        if (op.amount <= 0) throw RuleException("Escribe el monto")
        if (op.kind != Payables.EXPENSE && op.kind != Payables.OTHER) throw RuleException("Tipo de cuenta no válido")
        val recurring = if (op.recurring == Payables.MONTHLY) Payables.MONTHLY else ""
        if (op.id == null) {
            db.payableQueries.insert(op.kind, op.supplierId, op.supplierName.trim(), concept, op.docNumber.trim(), null, null, op.amount, op.amount, op.dueAt,
                recurring, op.note.trim(), op.user, now, now)
            return db.payableQueries.lastId().executeAsOne().also { tagBranch("payable", it); op.areaId?.let { a -> db.areaQueries.setPayableArea(checkArea(a), it) } }
        }
        val p = db.payableQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La cuenta no existe")
        if (p.status != Payables.OPEN) throw RuleException("Esta cuenta ya está ${if (p.status == Payables.PAID) "pagada" else "anulada"}")
        val paid = p.amount - p.balance
        if (op.amount < paid) throw RuleException("Ya se pagó ${Money.format(paid, currentSettings().currencySymbol)}: el monto no puede ser menor")
        val auto = p.kind == Payables.PURCHASE || p.kind == Payables.ECF
        db.payableQueries.update(op.supplierId ?: p.supplierId, op.supplierName.trim().ifBlank { p.supplierName }, if (auto) p.concept else concept,
            if (auto) p.docNumber else op.docNumber.trim(), if (auto) p.amount else op.amount, if (auto) p.balance else op.amount - paid, op.dueAt,
            if (auto) "" else recurring, op.note.trim(), now, op.id)
        op.areaId?.let { a -> db.areaQueries.setPayableArea(checkArea(a), op.id) }
        return op.id
    }

    /** Comprobante de compras (E41): se emite, queda la cuenta por pagar al suplidor y la de las retenciones a la DGII. */
    private fun issuePurchaseLocal(op: Op.IssuePurchaseEcf, now: Long): String {
        if (!fiscal.active) throw RuleException("Activa la facturación electrónica para emitir comprobantes de compras")
        if (op.payMethod.isNotBlank() && (op.payMethod !in PaymentMethods.all || op.payMethod == PaymentMethods.CREDIT)) throw RuleException("Forma de pago no válida")
        val e = fiscal.issuePurchase(op, now)
        fiscal.store(e, null, op.deviceId.ifBlank { deviceId }, now)
        val lines = fiscal.purchaseLines(op.lines, currentSettings().taxRate, op.itbisRetPct, op.isrRetPct)
        val itbisRet = lines.sumOf { it.itbisRet }
        val isrRet = lines.sumOf { it.isrRet }
        val sym = currentSettings().currencySymbol
        val toPay = e.total - itbisRet - isrRet
        val note = listOfNotNull(
            "ITBIS retenido ${Money.format(itbisRet, sym)}".takeIf { itbisRet > 0 }, "ISR retenido ${Money.format(isrRet, sym)}".takeIf { isrRet > 0 },
        ).joinToString(" · ")
        db.payableQueries.insert(Payables.OTHER, op.supplierId, op.name.trim(), "Compra sin comprobante (${e.encf})", e.encf, null, null, toPay, toPay, now,
            "", note, op.user, now, now)
        val payableId = db.payableQueries.lastId().executeAsOne().also { tagBranch("payable", it) }
        // Lo retenido se le paga a la DGII en la declaración del mes siguiente (IR-17 el ISR, IT-1 el ITBIS).
        if (itbisRet + isrRet > 0) {
            val due = Time.addDays(Time.startOfMonth(Time.addDays(Time.startOfMonth(now), 32)), 9)
            db.payableQueries.insert(Payables.OTHER, null, "DGII", "Retenciones del ${e.encf} (IR-17 / IT-1)", e.encf, null, null, itbisRet + isrRet, itbisRet + isrRet,
                due, "", note, op.user, now, now)
            tagBranch("payable", db.payableQueries.lastId().executeAsOne())
        }
        if (op.payMethod.isNotBlank() && toPay > 0) payPayableLocal(Op.PayPayable(payableId, toPay, op.payMethod, "", op.deviceId, op.user), now)
        return e.encf
    }

    /** Nota de débito (E33) sobre una venta facturada; lo cobrado en efectivo entra a la caja. */
    private fun debitNoteLocal(op: Op.IssueDebitNote, now: Long): String {
        if (!fiscal.active) throw RuleException("Activa la facturación electrónica para emitir notas de débito")
        val sale = db.saleQueries.selectById(op.saleId).executeAsOneOrNull() ?: throw RuleException("La venta no existe")
        if (sale.status == SaleStatus.VOID) throw RuleException("La venta está anulada")
        val original = db.fiscalQueries.docBySale(op.saleId).executeAsList().mainEcf() ?: throw RuleException("Esta venta no tiene comprobante electrónico")
        if (op.concept.isBlank()) throw RuleException("Escribe el motivo del cargo")
        if (op.amount <= 0) throw RuleException("Escribe el monto")
        if (op.method !in listOf(PaymentMethods.CASH, PaymentMethods.CARD, PaymentMethods.TRANSFER)) throw RuleException("Forma de pago no válida")
        val session = if (op.method == PaymentMethods.CASH) db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() else null
        if (op.method == PaymentMethods.CASH && session == null && currentSettings().requireCash) throw RuleException("La caja de este equipo está cerrada. Ábrela para cobrar en efectivo.")
        val e = fiscal.issueDebitNote(original, op.concept, op.amount, op.taxable, op.method, now)
        fiscal.store(e, op.saleId, op.deviceId.ifBlank { deviceId }, now)
        if (session != null) db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, e.total, "Nota de débito ${e.encf} · ${op.concept.trim()}", op.user, now)
        return e.encf
    }

    private fun payPayableLocal(op: Op.PayPayable, now: Long): Long {
        val p = db.payableQueries.byId(op.payableId).executeAsOneOrNull() ?: throw RuleException("La cuenta no existe")
        if (op.offline && p.status != Payables.OPEN && op.amount > 0 && op.method in PaymentMethods.all) return payPayableExtra(op, p, now)
        if (p.status != Payables.OPEN) throw RuleException("Esta cuenta ya está ${if (p.status == Payables.PAID) "pagada" else "anulada"}")
        val sym = currentSettings().currencySymbol
        if (op.amount <= 0) throw RuleException("Escribe cuánto pagas")
        if (op.method !in PaymentMethods.all) throw RuleException("Forma de pago no válida")
        // Pagado sin internet: el dinero ya salió. Si mientras tanto otra caja pagó lo mismo, se aplica lo que se debía y lo
        // demás queda anotado para reclamarlo al suplidor (no se rechaza: se perdería de vista).
        if (op.offline && op.amount > p.balance) return payPayableExtra(op, p, now)
        if (op.amount > p.balance) throw RuleException("Se deben ${Money.format(p.balance, sym)}: no puedes pagar más")
        if (op.bank != null && op.method == PaymentMethods.CASH) throw RuleException("Desde un banco no se paga en efectivo")
        // En efectivo, el dinero sale de la caja abierta de este equipo.
        if (op.method == PaymentMethods.CASH) {
            val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
            if (session == null && currentSettings().requireCash) throw RuleException("La caja de este equipo está cerrada. Ábrela para pagar en efectivo.")
            if (session != null) {
                db.cashSessionQueries.insertMove(session.id, CashMoveType.EXPENSE, op.amount,
                    "Pago a ${p.supplierName.ifBlank { p.concept }}" + if (p.supplierName.isNotBlank()) " · ${p.concept}" else "", op.user, now)
                // Contabilidad: ya cuenta como gasto (o compra) en la cuenta por pagar; aquí solo es la salida del efectivo.
                db.cashSessionQueries.setLastMove(p.category, "payable:${p.id}")
            }
        }
        db.payableQueries.insertPayment(p.id, op.amount, op.method, op.note.trim(), op.user, op.deviceId, now)
        val payId = db.payableQueries.lastId().executeAsOne()
        tagBranch("payablePayment", payId)
        // Caja y bancos (Fase 2): el dinero sale del banco elegido.
        op.bank?.let { bankOut(it, op.amount, Banks.PAY, "payablePay:$payId", "Pago a ${p.supplierName.ifBlank { p.concept }}" +
            if (p.supplierName.isNotBlank()) " · ${p.concept}" else "", op.deviceId, op.user, now) }
        val left = p.balance - op.amount
        db.payableQueries.setBalance(left, if (left == 0L) Payables.PAID else Payables.OPEN, now, p.id)
        // Gasto fijo: al pagarlo completo queda el del mes que viene.
        if (left == 0L && p.recurring == Payables.MONTHLY) {
            val due = Payables.nextMonth(p.dueAt ?: now)
            db.payableQueries.insert(p.kind, p.supplierId, p.supplierName, p.concept, "", null, null, p.amount, p.amount, due, Payables.MONTHLY, p.note, op.user, now, now)
            tagBranch("payable", db.payableQueries.lastId().executeAsOne())
        }
        return payId
    }

    /**
     * Pago hecho sin internet a una cuenta que ya se debía menos (o ya estaba pagada o anulada): se paga lo que quedaba
     * y lo demás queda anotado en la actividad para reclamarlo; el efectivo que salió de la caja sale completo.
     */
    private fun payPayableExtra(op: Op.PayPayable, p: com.vitrinapos.db.Payable, now: Long): Long {
        val sym = currentSettings().currencySymbol
        val owed = if (p.status == Payables.OPEN) p.balance.coerceAtLeast(0) else 0L
        val extra = op.amount - owed
        val who = p.supplierName.ifBlank { p.concept }
        db.auditQueries.insert("Pago de más para revisar",
            "Se pagaron ${Money.format(extra, sym)} de más a $who (pagado sin internet, ya se debía menos). Reclámalo o anótalo a favor.".take(400),
            op.user, localDeviceName, now)
        var payId = 0L
        if (owed > 0) payId = payPayableLocal(op.copy(amount = owed), now)
        // El efectivo de más también salió de la caja (o del banco).
        if (op.method == PaymentMethods.CASH && op.bank == null) db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()?.let {
            db.cashSessionQueries.insertMove(it.id, CashMoveType.EXPENSE, extra, "Pago de más a $who (por revisar)".take(200), op.user, now)
        }
        if (op.bank != null && extra > 0) bankOut(op.bank, extra, Banks.PAY, "payableExtra:${p.id}", "Pago de más a $who (por revisar)", op.deviceId, op.user, now)
        return payId
    }

    private fun voidPayablePaymentLocal(op: Op.VoidPayablePayment, now: Long) {
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
        val pay = db.payableQueries.paymentById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese pago no existe")
        if (pay.status != CreditStatus.OK) throw RuleException("Ese pago ya está anulado")
        val p = db.payableQueries.byId(pay.payableId).executeAsOneOrNull() ?: throw RuleException("La cuenta no existe")
        if (p.status == Payables.VOID) throw RuleException("La cuenta está anulada")
        db.payableQueries.setPaymentStatus(CreditStatus.VOID, pay.id)
        db.payableQueries.setBalance(p.balance + pay.amount, Payables.OPEN, now, p.id)
        // Si salió de un banco, ese dinero vuelve a contar en el banco.
        db.bankQueries.voidByLink("payablePay:${pay.id}")
        if (pay.method == PaymentMethods.CASH) db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()?.let {
            db.cashSessionQueries.insertMove(it.id, CashMoveType.IN, pay.amount, "Anulación de pago a ${p.supplierName.ifBlank { p.concept }}", op.user, now)
        }
    }

    private fun voidPayableLocal(op: Op.VoidPayable, now: Long) {
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
        val p = db.payableQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La cuenta no existe")
        if (p.status == Payables.VOID) return
        if (db.payableQueries.paymentsOf(p.id).executeAsList().any { it.status == CreditStatus.OK }) throw RuleException("Esta cuenta tiene pagos: anúlalos primero")
        if (p.kind == Payables.PURCHASE) throw RuleException("Es de una compra: anula la compra")
        db.payableQueries.setStatus(Payables.VOID, now, p.id)
    }

    private fun voidPurchaseLocal(op: Op.VoidPurchase, now: Long) {
        val pu = db.inventoryQueries.purchaseById(op.id).executeAsOneOrNull() ?: throw RuleException("La compra no existe")
        if (pu.status != SaleStatus.OK) return
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
        // Su cuenta por pagar: con pagos no se anula; sin pagos, se anula con la compra (la de una e-CF solo se separa).
        for (p in db.payableQueries.byPurchase(op.id).executeAsList()) {
            if (p.kind == Payables.PURCHASE && db.payableQueries.paymentsOf(p.id).executeAsList().any { it.status == CreditStatus.OK })
                throw RuleException("La compra tiene pagos a crédito: anúlalos primero en Cuentas por pagar")
            if (p.kind == Payables.PURCHASE) db.payableQueries.setStatus(Payables.VOID, now, p.id) else db.payableQueries.setPurchase(null, now, p.id)
        }
        val items = db.inventoryQueries.purchaseItems(op.id).executeAsList()
        // Primero se revisa que todo siga en existencia.
        for (it in items) {
            val p = db.productQueries.selectById(it.productId).executeAsOneOrNull() ?: continue
            val here = stockAt(p.id, pu.branchId)
            if (p.trackStock == 1L && here + 1e-9 < it.qty) throw RuleException("No se puede anular: de ${p.fullName} solo quedan ${here.fmtQty()} en la sucursal de la compra")
            it.serials.split(',').filter { s -> s.isNotBlank() }.forEach { sn ->
                if (db.inventoryQueries.availableUnit(sn).executeAsOneOrNull()?.takeIf { u -> u.branchId == pu.branchId } == null)
                    throw RuleException("No se puede anular: el IMEI $sn ya no está en existencia")
            }
        }
        for (it in items) {
            val p = db.productQueries.selectById(it.productId).executeAsOneOrNull() ?: continue
            val left = p.stock - it.qty
            if (left > 0) db.productQueries.setCost(((p.stock * p.cost - it.qty * it.unitCost) / left).roundToLong().coerceAtLeast(0), now, p.id)
            if (p.trackStock == 1L) {
                addStockAt(p.id, -it.qty, now, pu.branchId)
                logMove(p.id, MoveType.PURCHASE_VOID, -it.qty, "Compra #${pu.number} anulada · ${op.reason.trim()}", now, op.user, it.unitCost, branch = pu.branchId)
            }
            it.serials.split(',').filter { s -> s.isNotBlank() }.forEach { sn ->
                db.inventoryQueries.availableUnit(sn).executeAsOneOrNull()?.let { u ->
                    db.inventoryQueries.setUnitStatus(UnitStatus.RETURNED, null, "Compra #${pu.number} anulada", now, u.id)
                }
            }
        }
        db.inventoryQueries.setPurchaseStatus(SaleStatus.VOID, op.id)
        // Si entró desde la factura de un suplidor, la factura vuelve a quedar sin entrar (se puede entrar otra vez).
        db.ecfReceivedQueries.byPurchase(op.id).executeAsList().forEach { db.ecfReceivedQueries.setInventory(null, "", "", null, "", it.id) }
    }

    private fun stockLossLocal(op: Op.StockLoss, now: Long) {
        if (op.qty <= 0) throw RuleException("La cantidad debe ser mayor que cero")
        if (op.reason.isBlank()) throw RuleException("Elige el motivo de la merma")
        val p = db.productQueries.selectById(op.productId).executeAsOneOrNull() ?: throw RuleException("El producto no existe")
        if (p.trackStock != 1L) throw RuleException("Este producto no lleva existencias")
        val here = stockAt(p.id)
        if (op.qty > here + 1e-9) throw RuleException("De ${p.fullName} solo hay ${here.fmtQty()} en esta sucursal")
        val limit = currentSettings().approvalAmount
        if (limit > 0 && op.qty * p.cost > limit && op.authorizedBy.isBlank())
            throw RuleException("Una merma de ${Money.format((op.qty * p.cost).roundToLong(), currentSettings().currencySymbol)} necesita un administrador")
        val text = listOf(op.reason.trim(), op.note.trim()).filter { it.isNotBlank() }.joinToString(" · ")
        if (p.serialized == 1L) {
            val sn = cleanSerials(op.serials)
            if (sn.size.toDouble() != op.qty) throw RuleException("Elige el IMEI de cada unidad")
            sn.forEach { s ->
                val u = db.inventoryQueries.availableUnit(s).executeAsOneOrNull()
                if (u == null || u.productId != p.id || u.branchId != opBranch) throw RuleException("El IMEI $s no está en existencia en esta sucursal")
                db.inventoryQueries.setUnitStatus(UnitStatus.LOST, null, text, now, u.id)
            }
        }
        addStockAt(p.id, -op.qty, now)
        logMove(p.id, MoveType.LOSS, -op.qty, text, now, op.user)
    }

    /**
     * Carnicería: despiezar (dentro de la transacción). Sale la pieza, entra cada corte con el costo que le toca según lo
     * que vale ([Butcher.plan]: los centavos cuadran con lo que costó la pieza), el hueso y la grasa quedan como merma
     * (sin costo: ya se repartió en los cortes) y se guarda el despiece para "Como la última vez". Devuelve su id.
     */
    private fun breakDownLocal(op: Op.BreakDown, now: Long): Long {
        val piece = db.productQueries.selectById(op.pieceId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("La pieza ya no existe")
        if (piece.trackStock != 1L || !Scale.isWeight(piece.unit)) throw RuleException("${piece.fullName} no se pesa: no se puede despiezar")
        val unit = Scale.norm(piece.unit)
        if (op.weight <= 0) throw RuleException("Escribe cuánto pesa lo que vas a despiezar")
        val here = stockAt(piece.id)
        if (op.weight > here + 0.0005) throw RuleException("De ${piece.fullName} solo hay ${Scale.round3(here).fmtQty()} $unit")
        val lines = op.cuts.filter { it.qty > 0 }
        if (lines.isEmpty()) throw RuleException("Escribe lo que salió de cada corte")
        if (lines.any { it.price < 0 }) throw RuleException("El precio no puede ser negativo")
        if (lines.map { it.productId }.toSet().size != lines.size) throw RuleException("Un corte está dos veces")
        val cuts = lines.map { l ->
            if (l.productId == piece.id) throw RuleException("La pieza no puede ser uno de sus cortes")
            val c = db.productQueries.selectById(l.productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Un corte ya no existe")
            if (c.trackStock != 1L || c.isService == 1L || !Scale.isWeight(c.unit)) throw RuleException("${c.fullName} no se vende por peso: no puede ser un corte")
            val price = if (l.price > 0) l.price else c.price
            if (price <= 0) throw RuleException("${c.fullName}: ponle el precio de venta")
            c to Butcher.CutInput(c.id, c.fullName, l.qty, Scale.norm(c.unit), price)
        }
        val pieceCost = Math.round(op.weight * piece.cost)
        val plan = Butcher.plan(pieceCost, op.weight, unit, cuts.map { it.second })
        if (plan.over) throw RuleException("Los cortes pesan más que la pieza (${Scale.round3(plan.pieceShown).fmtQty()} ${plan.show}): revisa los pesos")
        val names = cuts.joinToString(", ") { it.first.fullName }
        val out = op.weight - plan.loss
        if (out > 1e-9) {
            addStockAt(piece.id, -out, now)
            logMove(piece.id, MoveType.BREAKDOWN, -out, "Despiece: ${piece.fullName} → $names", now, op.user, piece.cost)
        }
        if (plan.loss > 1e-9) {
            addStockAt(piece.id, -plan.loss, now)
            logMove(piece.id, MoveType.LOSS, -plan.loss, "Hueso y grasa · Despiece de ${piece.fullName}", now, op.user, 0)
        }
        val saved = ArrayList<BreakdownCut>()
        for ((i, pair) in cuts.withIndex()) {
            val c = db.productQueries.selectById(pair.first.id).executeAsOne()
            val cc = plan.cuts[i]
            if (cc.cut.price != c.price) db.productQueries.setPrice(cc.cut.price, now, c.id)
            db.productQueries.setCost(Butcher.averageTotal(c.stock, c.cost, cc.cut.qty, cc.cost), now, c.id)
            addStockAt(c.id, cc.cut.qty, now)
            logMove(c.id, MoveType.BREAKDOWN, cc.cut.qty, "Despiece: ${piece.fullName} → ${c.fullName}", now, op.user, cc.unitCost)
            saved += BreakdownCut(c.id, c.fullName, cc.cut.qty, cc.cut.unit, cc.cut.price, cc.cost, cc.unitCost)
        }
        db.breakdownQueries.insert(piece.id, piece.fullName, op.weight, unit, pieceCost, Butcher.encodeCuts(saved), plan.loss.coerceAtLeast(0.0), plan.value, op.user, now)
        val id = db.breakdownQueries.lastId().executeAsOne()
        tagBranch("breakdown", id)
        return id
    }

    /** Conteo físico. Devuelve el id del conteo. */
    private fun applyCountLocal(op: Op.ApplyCount, now: Long): Long {
        if (op.lines.isEmpty()) throw RuleException("No contaste ningún producto")
        data class Row(val p: Product, val line: CountLine, val real: Double, val here: Double)
        val rows = op.lines.mapNotNull { l ->
            if (l.counted < 0) throw RuleException("Las cantidades contadas no pueden ser negativas")
            val p = db.productQueries.selectById(l.productId).executeAsOneOrNull() ?: return@mapNotNull null
            if (p.trackStock != 1L || p.serialized == 1L) return@mapNotNull null
            // Lo que se vendió o entró mientras se contaba se descuenta de lo contado.
            val here = stockAt(p.id)
            Row(p, l, (l.counted + (here - l.expected)).coerceAtLeast(0.0), here)
        }
        if (rows.isEmpty()) throw RuleException("Ninguno de los productos contados lleva existencias (los de IMEI se revisan en su ficha)")
        val number = db.inventoryQueries.nextCountNumber().executeAsOne()
        val diffQty = rows.sumOf { it.real - it.here }
        val diffValue = rows.sumOf { ((it.real - it.here) * it.p.cost).roundToLong() }
        db.inventoryQueries.insertCount(number, op.note.trim(), rows.size.toLong(), diffQty, diffValue, op.user, now)
        val id = db.inventoryQueries.lastId().executeAsOne()
        tagBranch("stockCount", id)
        val text = listOf("Conteo #$number", op.note.trim()).filter { it.isNotBlank() }.joinToString(" · ")
        for (r in rows) {
            db.inventoryQueries.insertCountItem(id, r.p.id, r.p.fullName, r.line.expected, r.line.counted, r.p.cost)
            val diff = r.real - r.here
            if (kotlin.math.abs(diff) > 1e-9) {
                setStockAt(r.p.id, r.real, now)
                logMove(r.p.id, MoveType.COUNT, diff, text, now, op.user)
            }
        }
        return id
    }

    /** Devolución de una venta (todo o parte). Devuelve el id de la devolución. */
    private fun returnSaleLocal(op: Op.ReturnSale, now: Long): Long {
        val sale = db.saleQueries.selectById(op.saleId).executeAsOneOrNull() ?: throw RuleException("La venta no existe")
        if (sale.status == SaleStatus.VOID) throw RuleException("Esta venta está anulada")
        if (!fiadoReturnOn) fiadoGuard(sale.id)?.let { throw RuleException(it) }
        if (sale.insured > 0) throw RuleException("Una venta con seguro no se devuelve por partes: anúlala completa y, si hace falta, véndela otra vez.")
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo de la devolución")
        val rules = currentSettings()
        if (rules.returnMaxDays > 0 && op.authorizedBy.isBlank() && now - sale.createdAt > rules.returnMaxDays * 86_400_000L)
            throw RuleException("La venta tiene más de ${rules.returnMaxDays} días: hace falta un administrador")
        val lines = op.lines.filter { it.qty > 0 }
        if (lines.isEmpty()) throw RuleException("Elige qué se devuelve")
        val items = db.saleQueries.itemsBySale(op.saleId).executeAsList()
        val prior = db.inventoryQueries.returnItemsBySale(op.saleId).executeAsList()
        val gross = items.sumOf { LineInput(it.qty, it.price, it.taxable == 1L).amount }
        val ratio = if (gross == 0L) 0.0 else sale.total.toDouble() / gross
        data class R(val item: SaleItem, val line: ReturnLine, val serials: List<String>, val amount: Long)
        val rows = lines.map { l ->
            val item = items.firstOrNull { it.id == l.saleItemId } ?: throw RuleException("Ese artículo no es de esta venta")
            val left = item.qty - prior.filter { it.saleItemId == item.id }.sumOf { it.qty }
            if (l.qty > left + 1e-9) throw RuleException("${item.name}: solo quedan ${left.fmtQty()} por devolver")
            val sold = item.serials.split(',').filter { it.isNotBlank() }
            val sn = cleanSerials(l.serials)
            if (sold.isNotEmpty()) {
                val back = prior.filter { it.saleItemId == item.id }.flatMap { it.serials.split(',') }.toSet()
                if (sn.size.toDouble() != l.qty) throw RuleException("${item.name}: elige el IMEI de cada unidad que se devuelve")
                sn.forEach { if (it !in sold || it in back) throw RuleException("El IMEI $it no se puede devolver en esta venta") }
            }
            R(item, l, sn, (l.qty * item.price * ratio).roundToLong())
        }
        // Paquetes de sesiones: se quitan las sesiones devueltas, si no se han usado.
        for (r in rows) {
            val p = r.item.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }?.takeIf { it.sessions > 0 } ?: continue
            val pack = db.spaQueries.packagesOfSale(op.saleId).executeAsList().firstOrNull { it.productId == p.id && it.status == SpaStatus.OK } ?: continue
            val left = pack.sessions - p.sessions * Math.round(r.line.qty)
            if (left < pack.used) throw RuleException("${p.name}: el cliente ya usó ${pack.used} sesiones. Solo se pueden devolver las que no usó.")
            db.spaQueries.setPackageSessions(left.coerceAtLeast(0), if (left <= 0) SpaStatus.VOID else SpaStatus.OK, pack.id)
        }
        val already = db.inventoryQueries.returnsBySale(op.saleId).executeAsList().sumOf { it.total }
        val estimate = rows.sumOf { it.amount }.coerceAtMost(sale.total - already)
        if (rules.approvalAmount > 0 && estimate > rules.approvalAmount && op.authorizedBy.isBlank())
            throw RuleException("Una devolución de ${Money.format(estimate, rules.currencySymbol)} necesita un administrador")
        // Nota de crédito (E34) cuando la venta tiene comprobante electrónico.
        val original = db.fiscalQueries.docBySale(op.saleId).executeAsList().mainEcf()
        // Fiados (90): lo que se queda el negocio por el uso no se devuelve ni sale en la nota de crédito.
        val keepCap = if (fiadoKeep >= 0) (sale.total - already - fiadoKeep).coerceAtLeast(0) else Long.MAX_VALUE
        var total = rows.sumOf { it.amount }
        if (original != null) {
            val base = (sale.total - already).coerceAtLeast(1)
            // Con lo que se queda el negocio, cada línea va en la nota por su parte (todo menos lo que se queda).
            val factor = if (fiadoKeep > 0) keepCap.toDouble() / base else 1.0
            val retItems = rows.map { it.item.copy(qty = it.line.qty, price = if (factor < 1.0) Math.round(it.item.price * factor) else it.item.price) }
            val retGross = retItems.sumOf { LineInput(it.qty, it.price, it.taxable == 1L).amount }
            val disc = if (gross == 0L) 0 else (sale.discount * retGross.toDouble() / gross).roundToLong()
            val whole = rows.sumOf { it.line.qty } + prior.sumOf { it.qty } >= items.sumOf { it.qty } - 1e-9
            val note = fiscal.issueCreditNote(sale, retItems, original, op.reason.trim(), now, discount = disc, code = if (whole && already == 0L && factor >= 1.0) 1 else 3)
            fiscal.store(note, op.saleId, deviceId, now)
            total = note.total
        }
        total = total.coerceAtMost(sale.total - already).coerceAtLeast(0)
        // Fiados de equipos: lo que se queda el negocio (todo lo pagado o una parte) no se devuelve.
        if (fiadoKeep >= 0) total = minOf(total, keepCap)
        if (rules.approvalAmount > 0 && total > rules.approvalAmount && op.authorizedBy.isBlank())
            throw RuleException("Una devolución de ${Money.format(total, rules.currencySymbol)} necesita un administrador")
        val tax = if (sale.total == 0L) 0 else (sale.tax * total.toDouble() / sale.total).roundToLong()
        val cost = rows.sumOf { (it.line.qty * it.item.cost).roundToLong() }
        // Venta a crédito: lo devuelto baja primero lo que se debe; solo lo ya pagado se reembolsa.
        val owedOff = minOf(sale.balance, total).coerceAtLeast(0)
        if (owedOff > 0) db.saleQueries.setBalance(sale.balance - owedOff, sale.id)
        // Saldo a favor: lo que se pagó con saldo vuelve primero al saldo del cliente; solo el resto se devuelve con la forma elegida.
        val (backToCredit, refundLeft) = ClientCredits.returnSplit(sale.creditPaid - creditRestored(sale.id), total - owedOff)
        // Puntos: lo pagado con puntos vuelve en puntos (después del saldo a favor); solo el resto se devuelve.
        val (backToPoints, refundAfterPoints) = pointsReturnSplit(sale, refundLeft)
        // Vales de cambio: lo pagado con un vale vuelve en un vale (nunca en efectivo); solo el resto se devuelve como se elija.
        val (backToVoucher, refund) = ClientCredits.returnSplit(voucherPaidLeft(sale.id), refundAfterPoints)
        // Reembolso repartido (venta con pago combinado): cada forma con su monto, y la suma es lo que se devuelve.
        var parts = if (op.refunds.isEmpty()) listOf(PayPart(op.refundMethod, refund)) else op.refunds.filter { it.amount > 0 }
        // La pantalla calcula lo devuelto antes de la nota de crédito: unos centavos de redondeo van a la primera forma.
        val cents = refund - parts.sumOf { it.amount }
        if (op.refunds.isNotEmpty() && cents != 0L && kotlin.math.abs(cents) <= 100 && parts.isNotEmpty() && parts[0].amount + cents > 0)
            parts = parts.toMutableList().also { it[0] = it[0].copy(amount = it[0].amount + cents) }
        if (op.refunds.isNotEmpty()) {
            if (parts.any { it.method !in PaymentMethods.all && it.method != PaymentMethods.SALDO && it.method != ChangeVouchers.METHOD }) throw RuleException("Se devuelve en efectivo, tarjeta, transferencia o como saldo a favor")
            if (parts.sumOf { it.amount } != refund) throw RuleException("Lo que se devuelve suma ${Money.format(parts.sumOf { it.amount }, rules.currencySymbol)} y deben ser ${Money.format(refund, rules.currencySymbol)}")
        }
        // "Devolver como saldo a favor": va al saldo del cliente de la venta (no sale dinero).
        val toCredit = parts.filter { it.method == PaymentMethods.SALDO }.sumOf { it.amount }
        if ((toCredit > 0 || backToCredit > 0) && sale.clientId == null) throw RuleException("Para devolver como saldo a favor, la venta debe tener cliente")
        if (backToCredit > 0) addClientCredit(sale.clientId!!, backToCredit, ClientCredits.RESTORE, sale.id, sale.number, "Devolución venta #${sale.number}", op.user, op.deviceId, now)
        if (toCredit > 0 && refund > 0) addClientCredit(sale.clientId!!, toCredit, ClientCredits.RETURN, sale.id, sale.number, op.reason.trim(), op.user, op.deviceId, now)
        applyReturnPoints(sale, backToPoints, already, total, "Devolución venta #${sale.number}", op.user, op.deviceId, now)
        // Cambiar por otro producto (84): lo que se devuelve queda a favor en un vale de cambio (no sale dinero de la caja).
        val toVoucher = (if (refund > 0) parts.filter { it.method == ChangeVouchers.METHOD }.sumOf { it.amount } else 0L) + backToVoucher
        parts = parts.filter { it.method != PaymentMethods.SALDO && it.method != ChangeVouchers.METHOD }
        // Reembolso en efectivo: sale de la caja abierta de este equipo.
        val cashBack = parts.filter { it.method == PaymentMethods.CASH }.sumOf { it.amount }
        if (cashBack > 0 && refund > 0) {
            val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
                ?: throw RuleException("Para devolver en efectivo abre la caja de este equipo")
            if (cashBack > expectedCashSync(session)) throw RuleException("No hay suficiente efectivo en la caja para devolver")
            db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, cashBack, "Venta #${sale.number} · ${op.reason.trim()}", op.user, now)
        }
        // Por transferencia o tarjeta: sale de la cuenta a donde había entrado.
        if (refund > 0) bankRefunds(sale, parts.filter { it.method != PaymentMethods.CASH }, op.reason.trim(), op.deviceId, op.user, now)
        val credited = listOfNotNull(PayPart(PaymentMethods.SALDO, backToCredit + toCredit).takeIf { it.amount > 0 },
            PayPart(Loyalty.METHOD, backToPoints).takeIf { it.amount > 0 }, PayPart(ChangeVouchers.METHOD, toVoucher).takeIf { it.amount > 0 })
        val method = when {
            op.refunds.isEmpty() && backToCredit == 0L && backToPoints == 0L && backToVoucher == 0L -> op.refundMethod
            else -> Banks.methodOf((parts + credited).filter { it.amount > 0 }.ifEmpty { listOf(PayPart(op.refundMethod, 0)) })
        }
        db.inventoryQueries.insertReturn(op.saleId, total, tax, cost, method, op.reason.trim(), op.deviceId, op.user, now, owedOff)
        val id = db.inventoryQueries.lastId().executeAsOne()
        tagBranch("saleReturn", id)
        if (toVoucher > 0) createChangeVoucherLocal(toVoucher, sale, id, ChangeVouchers.itemsLabel(rows.map { it.item.name }), op.user, now)
        for (r in rows) {
            db.inventoryQueries.insertReturnItem(id, r.item.id, r.item.productId, r.item.name, r.line.qty, r.amount, if (r.line.restock) 1 else 0, r.serials.joinToString(","))
            val pid = r.item.productId ?: continue
            val p = db.productQueries.selectById(pid).executeAsOneOrNull() ?: continue
            // Recetas (77): si vuelve al inventario, vuelve también lo que se rebajó de lo que se preparó al venderlo.
            if (r.line.restock) recipeSaleReturned(sale.id, r.item.id, r.line.qty * r.item.packQty, sale.number, op.reason.trim(), now, op.user)
            // Lo devuelto vuelve a la sucursal de la venta (como al anularla), aunque la devolución se haga en otra: así la
            // existencia y los lotes de los que salió quedan en el mismo sitio.
            if (r.line.restock && p.trackStock == 1L) {
                addStockAt(pid, r.line.qty * r.item.packQty, now, sale.branchId)
                restoreLots(sale.id, pid, r.line.qty * r.item.packQty, now)
                logMove(pid, MoveType.RETURN, r.line.qty * r.item.packQty, "Devolución venta #${sale.number} · ${op.reason.trim()}", now, op.user, Math.round(r.item.cost / r.item.packQty), branch = sale.branchId)
            }
            r.serials.forEach { sn ->
                db.inventoryQueries.unitBySerial(sn).executeAsList().firstOrNull { it.saleId == sale.id }?.let { u ->
                    db.inventoryQueries.setUnitStatus(
                        if (r.line.restock) UnitStatus.AVAILABLE else UnitStatus.LOST, null,
                        "Devuelto de la venta #${sale.number}" + if (r.line.restock) "" else " (dañado)", now, u.id,
                    )
                    tagBranch("productUnit", u.id, sale.branchId)
                }
            }
        }
        return id
    }

    /** Une productos repetidos (por ejemplo, el mismo artículo creado una vez por proveedor). */
    /**
     * Importa una parte de un archivo de productos (dentro de una transacción). Los que ya existen se reconocen por el
     * código (o por el nombre si la fila no trae código). Guarda lo que había antes para poder deshacerlo.
     * Devuelve {"created": n, "updated": n, "skipped": n}.
     */
    private fun importLocal(op: Op.ImportProducts, now: Long): JsonElement {
        if (op.items.size > 2_000) throw RuleException("Demasiadas filas en un solo envío")
        db.importLogQueries.byBatch(op.batch).executeAsList().firstOrNull()?.let { if (it.status != "OK") throw RuleException("Esa importación se deshizo") }
        val products = db.productQueries.selectActive().executeAsList()
        val (byCode, byName) = ProductImport.indexes(products)
        // Por el nombre sin mayúsculas, tildes ni espacios de más: "Víveres" y "viveres" son la misma categoría.
        val cats = Categories.byKey(db.categoryQueries.selectAll().executeAsList())
        fun category(name: String): Long? {
            val n = name.trim().ifBlank { return null }
            return cats[Categories.key(n)]?.id ?: run {
                db.categoryQueries.insert(n, 0xFF607D8B); val id = db.categoryQueries.lastId().executeAsOne()
                cats[Categories.key(n)] = db.categoryQueries.selectAll().executeAsList().first { it.id == id }; id
            }
        }
        val undo = mutableListOf<ImportUndo>()
        val business = settings.value.taxRate
        // Áreas: la columna "Área" pone el producto en esa área (por su nombre; un área que no existe no se toca).
        val areaByName = db.areaQueries.selectAll().executeAsList().associate { it.name.trim().lowercase() to it.id }
        fun areaOf(name: String): Long? = name.trim().lowercase().takeIf { it.isNotEmpty() }?.let { areaByName[it] }
        var created = 0; var updated = 0; var skipped = 0
        val note = "Importación ${op.fileName}".trim()
        // Por peso: los que quedan vendiéndose por libra, kilo u onza (para "Ponerles número" al terminar).
        val weighed = mutableListOf<Long>()
        val scaleLen = currentSettings().scaleCodeLen.coerceIn(4, 6)
        val scaleUsed = HashMap<Int, Long>()
        for (x in products) x.scaleCode.trim().toIntOrNull()?.takeIf { n -> n > 0 }?.let { n -> scaleUsed.putIfAbsent(n, x.id) }
        /** El número de báscula de la fila, si ningún otro producto lo tiene (si lo tiene, entra sin número). */
        fun freeScale(it: ImportItem, id: Long?): String? {
            val n = it.scaleCode.trim().toIntOrNull()?.takeIf { v -> v in ImportWeighed.MIN_NUMBER..ImportWeighed.MAX_NUMBER } ?: return null
            val owner = scaleUsed[n]
            return if (owner == null || owner == id) n.toString().padStart(scaleLen, '0') else null
        }
        for (it in op.items) {
            val p = ProductImport.match(it, products, byCode, byName)
            if (p == null) {
                // Plantillas: un producto nuevo puede entrar sin precio (lo pone el dueño en Poner precios).
                if (it.name.isBlank() || ((it.price ?: 0) <= 0 && op.policy != ImportPolicy.TEMPLATE)) { skipped++; continue }
                val code = it.code.ifBlank { newCode() }
                if (db.productQueries.selectByCode(code).executeAsOneOrNull() != null) { skipped++; continue }
                val stock = if (it.service) 0.0 else it.stock ?: 0.0
                val unit = it.unit.trim().ifBlank { "und" }.let { u -> if (Scale.isWeight(u)) Scale.norm(u) else u }
                db.productQueries.insert(it.name.trim(), code, category(it.category), null, it.cost ?: 0, (it.price ?: 0).coerceAtLeast(0), stock, it.minStock ?: 0.0,
                    unit, if (it.taxable == false) 0 else 1, if (it.service) 0 else 1, null, "", now, now)
                val id = db.productQueries.lastId().executeAsOne()
                // Igual que uno creado a mano con "Se vende por peso": sale en "Pesables" y, si trae número libre, lo lleva.
                if (Scale.isWeight(unit) && !it.service) {
                    db.productQueries.setWeigh(0.0, 0.0, 1, id)
                    freeScale(it, id)?.let { c -> db.productQueries.setScale(c, 0, id); scaleUsed[c.toInt()] = id }
                    weighed += id
                }
                if (it.service) db.productQueries.setService(1, id)
                if (it.taxable == true) Itbis.stored(it.taxRate, business)?.let { r -> db.productQueries.setTaxRate(r, id) }
                db.branchQueries.ensureRow("$id:$opBranch", id, opBranch, stock)
                if (stock != 0.0) logMove(id, MoveType.INITIAL, stock, note, now, op.user)
                if (it.packQty != null && it.packQty >= 2) db.productQueries.setPacks(Packs.encode(listOf(packOf(it, it.price ?: 0))), id)
                // Venta al por mayor (86): las columnas "Por mayor", "Precio por mayor" y "Por mayor desde".
                if (it.wholesaleMode != null || it.wholesaleMin != null) {
                    val w = WholesaleInfo(it.wholesaleMode ?: Wholesale.GENERAL, if (it.wholesaleMode == Wholesale.FIXED) it.wholesalePrice ?: 0 else 0,
                        if (it.wholesaleMode == Wholesale.NONE) 0.0 else it.wholesaleMin ?: 0.0)
                    if (Wholesale.problem(it.price ?: 0, w) == null) db.productQueries.setWholesale(w.mode.toLong(), w.price, w.min, id)
                }
                (areaOf(it.area) ?: category(it.category)?.let { c -> db.categoryQueries.selectAll().executeAsList().firstOrNull { x -> x.id == c }?.areaId })
                    ?.let { a -> db.areaQueries.setProductArea(a, now, id) }
                undo += ImportUndo(id, created = true)
                created++
                continue
            }
            if (ImportPolicy.keepsExisting(op.policy)) { skipped++; continue }
            val price = it.price?.takeIf { v -> v > 0 } ?: p.price
            val cost = it.cost ?: p.cost
            val name = if (it.name.isNotBlank() && it.code.isNotBlank()) it.name.trim() else p.name
            val cat = if (it.category.isNotBlank()) category(it.category) else p.categoryId
            val min = it.minStock ?: p.minStock
            val taxable = it.taxable?.let { t -> if (t) 1L else 0L } ?: p.taxable
            val newRate = if (ProductImport.taxChange(p, it, business) != null) (if (it.taxable == true) Itbis.stored(it.taxRate ?: business, business) else null) else p.taxRate
            val newPacks = if (it.packQty != null && it.packQty >= 2 && Packs.presentations(p).none { k -> k.qty == it.packQty })
                Packs.encode(Packs.of(p) + packOf(it, price)) else null
            var delta = 0.0
            if (it.stock != null && p.trackStock == 1L && p.serialized != 1L) {
                val here = stockAt(p.id)
                delta = when (op.policy) { ImportPolicy.ADD_STOCK -> it.stock; ImportPolicy.SET_STOCK -> it.stock - here; else -> 0.0 }
            }
            val newArea = areaOf(it.area)?.takeIf { a -> a != p.areaId }
            // Por peso: la unidad nueva ("LIBRA" → lb) y el número de báscula que trae (si está libre).
            val unit = ProductImport.unitChange(p, it)?.second ?: p.unit
            val nowWeighed = Scale.isWeight(unit) && p.isService != 1L
            val becameWeighed = nowWeighed && !Scale.isWeight(p.unit)
            val newScale = if (nowWeighed && ProductImport.scaleChange(p, it) != null) freeScale(it, p.id) else null
            // Deja de venderse por peso: se le quita el número (como en su ficha).
            val dropScale = !nowWeighed && Scale.isWeight(p.unit) && p.scaleCode.isNotBlank()
            // Venta al por mayor (86): cómo se vende por mayor, si la fila lo trae (y es válido con el precio que queda).
            val newWholesale = ProductImport.wholesaleChange(p, it)?.takeIf { w -> Wholesale.problem(price, w) == null }
            val changed = newWholesale != null || name != p.name || price != p.price || cost != p.cost || cat != p.categoryId || min != p.minStock || taxable != p.taxable || newRate != p.taxRate || newPacks != null || delta != 0.0 || newArea != null ||
                unit != p.unit || newScale != null
            if (!changed) { if (nowWeighed) weighed += p.id; skipped++; continue }
            val taxChanged = taxable != p.taxable || newRate != p.taxRate
            undo += ImportUndo(p.id, created = false, name = p.name, cost = p.cost, price = p.price, categoryId = p.categoryId, minStock = p.minStock, stockDelta = delta,
                packs = newPacks?.let { p.packs }, taxable = if (taxChanged) p.taxable else null, taxRate = if (taxChanged) p.taxRate else null,
                areaChanged = newArea != null, areaId = p.areaId,
                unit = p.unit.takeIf { unit != p.unit }, scaleCode = p.scaleCode.takeIf { newScale != null || dropScale }, weighQuick = p.weighQuick.takeIf { becameWeighed },
                wholesaleMode = p.wholesaleMode.takeIf { newWholesale != null }, wholesalePrice = p.wholesalePrice, wholesaleMin = p.wholesaleMin)
            newWholesale?.let { w -> db.productQueries.setWholesale(w.mode.toLong(), w.price, w.min, p.id) }
            newArea?.let { a -> db.areaQueries.setProductArea(a, now, p.id) }
            db.productQueries.update(name, p.code, cat, p.supplierId, cost, price, min, unit, taxable, p.trackStock, p.imagePath, p.description, now, p.id)
            if (becameWeighed) db.productQueries.setWeigh(p.weighTare, p.weighMin, 1, p.id)
            newScale?.let { c -> p.scaleCode.trim().toIntOrNull()?.let { o -> if (scaleUsed[o] == p.id) scaleUsed.remove(o) }; db.productQueries.setScale(c, p.shelfDays, p.id); scaleUsed[c.toInt()] = p.id }
            if (dropScale) db.productQueries.setScale("", p.shelfDays, p.id)
            if (nowWeighed) weighed += p.id
            newPacks?.let { v -> db.productQueries.setPacks(v, p.id) }
            if (newRate != p.taxRate) db.productQueries.setTaxRate(newRate, p.id)
            if (delta != 0.0) { addStockAt(p.id, delta, now); logMove(p.id, MoveType.ADJUST, delta, note, now, op.user) }
            updated++
        }
        db.importLogQueries.insert(op.batch, op.fileName.take(120), created.toLong(), updated.toLong(),
            Op.json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ImportUndo.serializer()), undo), op.user, now)
        return JsonObject(mapOf("created" to JsonPrimitive(created), "updated" to JsonPrimitive(updated), "skipped" to JsonPrimitive(skipped),
            "weighed" to kotlinx.serialization.json.JsonArray(weighed.distinct().map { JsonPrimitive(it) })))
    }

    /**
     * "Ponerles número": el número de báscula de varios productos por peso a la vez (todo o nada), con las reglas de su
     * ficha: solo números (1 a 9999), por libra, kilo u onza y sin repetir el de otro producto. Devuelve cuántos.
     */
    private fun setScaleCodesLocal(op: Op.SetScaleCodes, now: Long): Int {
        if (op.items.isEmpty()) throw RuleException("Elige por lo menos un producto")
        val len = currentSettings().scaleCodeLen.coerceIn(4, 6)
        val active = db.productQueries.selectActive().executeAsList()
        val owners = HashMap<Int, Long>()
        for (x in active) x.scaleCode.trim().toIntOrNull()?.takeIf { it > 0 }?.let { owners.putIfAbsent(it, x.id) }
        val ids = op.items.map { it.productId }.toSet()
        // Los que cambian de número sueltan el suyo (dos productos pueden cambiarse los números en el mismo envío).
        owners.entries.removeAll { it.value in ids }
        var n = 0
        for (i in op.items.distinctBy { it.productId }) {
            val p = db.productQueries.selectById(i.productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Ese producto ya no existe")
            val c = i.code.trim()
            if (c.isEmpty() || c.any { !it.isDigit() } || c.length > 6) throw RuleException("${p.name}: el número de báscula lleva solo números")
            val num = c.toInt()
            if (num !in ImportWeighed.MIN_NUMBER..ImportWeighed.MAX_NUMBER) throw RuleException("${p.name}: el número de báscula va de 1 a 9999")
            if (!Scale.isWeight(p.unit) || p.isService == 1L) throw RuleException("Para usar la báscula, ${p.name} se vende por libra, kilo u onza")
            owners[num]?.let { o -> throw RuleException("El número de báscula $num ya lo tiene \"${active.firstOrNull { it.id == o }?.name ?: "otro producto"}\"") }
            owners[num] = p.id
            db.productQueries.setScale(num.toString().padStart(len, '0'), p.shelfDays, p.id)
            n++
        }
        return n
    }

    private fun packOf(it: ImportItem, unitPrice: Long) = Pack(name = "Paquete", qty = it.packQty!!, price = it.packPrice?.takeIf { v -> v > 0 } ?: Math.round(unitPrice * it.packQty),
        code = it.packCode.takeIf { c -> c.isNotBlank() && db.productQueries.selectByCode(c).executeAsOneOrNull() == null }.orEmpty())

    /** Lavadero: guarda un turno (dentro de la transacción). El número es el siguiente del día en esta sucursal. */
    private fun saveWashLocal(op: Op.SaveWashTicket, now: Long): Long {
        var items = op.items.filter { it.name.isNotBlank() && it.price >= 0 }
        if (items.isEmpty()) throw RuleException("Elige al menos un servicio")
        val plate = Washes.plate(op.plate)
        val type = VehicleType.of(op.vehicleType).name
        val total = items.sumOf { Math.round(it.price * it.qty) }
        val minutes = items.sumOf { it.minutes }.toLong()
        val bays = currentSettings().washBays
        if (op.bay !in 0..bays) throw RuleException("Esa bahía no existe")
        if (op.id != null) {
            val t = db.washQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese turno no existe")
            if (t.status !in WashStatus.open) throw RuleException("Ese turno ya se ${if (t.status == WashStatus.CANCELLED) "canceló" else "entregó"}")
            if (t.saleId != null && WashItems.encode(items) != t.items) throw RuleException("Ese turno ya se cobró: sus servicios no se pueden cambiar")
            db.washQueries.update(plate, type, op.color.trim().take(30), op.model.trim().take(60), op.clientId, op.clientName.trim().take(80), op.phone.trim().take(30),
                WashItems.encode(items), total, minutes, op.bay.toLong(), op.washer.trim().take(40), op.note.trim().take(300), now, op.id)
            return op.id
        }
        // Sellos: el lavado más caro (de los de lavado) sale gratis, hasta el tope si hay uno.
        if (op.reward) {
            val s = currentSettings()
            if (plate.isBlank() || !Washes.rewardDue(db.washQueries.byPlate(plate, 500).executeAsList(), s.washStampsEvery))
                throw RuleException("Este vehículo todavía no tiene los sellos para un lavado gratis")
            val i = items.indices.filter { idx -> items[idx].productId?.let { db.productQueries.selectById(it).executeAsOneOrNull()?.washPrices?.isNotBlank() } == true }
                .maxByOrNull { items[it].price } ?: throw RuleException("Elige un servicio de lavado para el lavado gratis")
            val free = if (s.washStampCap > 0) minOf(items[i].price, s.washStampCap) else items[i].price
            items = items.toMutableList().also { it[i] = it[i].copy(name = it[i].name + " (gratis por sellos)", price = it[i].price - free, listPrice = it[i].price) }
        }
        // Membresía: los servicios que cubre el plan salen en 0 (lo demás se cobra) y se le descuenta un lavado.
        val member = op.memberId?.let { mid ->
            if (op.reward) throw RuleException("Usa la membresía o los sellos, no los dos")
            val m = db.washMemberQueries.byId(mid).executeAsOneOrNull() ?: throw RuleException("Esa membresía no existe")
            if (m.status != WashMembers.ACTIVE) throw RuleException("La membresía de ${m.clientName} está cancelada")
            if (m.paidUntil < now) throw RuleException("La membresía de ${m.clientName} venció el ${Time.date(m.paidUntil)}: renuévala o cobra el lavado normal")
            if (plate !in WashMembers.platesOf(m)) throw RuleException("La placa $plate no está en la membresía de ${m.clientName}")
            val plan = db.productQueries.selectById(m.productId).executeAsOneOrNull()?.let { WashPlan.parse(it.washPlan) }
                ?: throw RuleException("El plan de esta membresía ya no existe")
            if (!plan.covers(VehicleType.of(type))) throw RuleException("El plan ${m.planName} no cubre ${VehicleType.of(type).label.lowercase()}")
            if (m.washes > 0 && m.used >= m.washes) throw RuleException("${m.clientName} ya usó sus ${m.washes} lavados" + if (m.monthly == 1L) " de este mes" else " del paquete")
            if (plan.perDay > 0 && db.washQueries.memberDay(m.id, Washes.day(now)).executeAsOne() >= plan.perDay)
                throw RuleException("Ya usó hoy su membresía (máximo ${plan.perDay} por día)")
            var any = false
            items = items.map { i ->
                if (i.productId != null && i.productId in plan.services && i.price > 0) { any = true; i.copy(name = "${i.name} (${m.planName})", price = 0, listPrice = i.price) } else i
            }
            if (!any) throw RuleException("Elige un servicio que cubra el plan ${m.planName}")
            m
        }
        val day = Washes.day(now)
        val number = db.washQueries.maxNumber(day, opBranch).executeAsOne() + 1
        val code = Washes.newCode(number) { db.washQueries.byCode(it).executeAsOneOrNull() != null }
        db.washQueries.insert(day, number, code, plate, type, op.color.trim().take(30), op.model.trim().take(60), op.clientId, op.clientName.trim().take(80),
            op.phone.trim().take(30), WashItems.encode(items), items.sumOf { Math.round(it.price * it.qty) }, minutes, op.bay.toLong(), op.washer.trim().take(40),
            op.note.trim().take(300), op.reservation.trim().take(20), op.user, now, now)
        val id = db.washQueries.lastId().executeAsOne()
        if (op.reward) db.washQueries.setReward(1, now, id)
        if (member != null) {
            db.washQueries.setMember(member.id, now, id)
            db.washMemberQueries.setUsed(member.used + 1, now, member.id)
        }
        tagBranch("washTicket", id)
        return id
    }

    /** Lavadero: pasa el turno de etapa. Anota la hora de cada paso (para los tiempos de lavado). */
    private fun setWashStatusLocal(op: Op.SetWashStatus, now: Long) {
        val t = db.washQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese turno no existe")
        if (op.status !in WashStatus.flow && op.status != WashStatus.CANCELLED) throw RuleException("Etapa no válida")
        if (t.status == WashStatus.CANCELLED || t.status == WashStatus.DELIVERED) throw RuleException("Ese turno ya se ${if (t.status == WashStatus.CANCELLED) "canceló" else "entregó"}")
        if (op.status == WashStatus.CANCELLED && t.saleId != null) throw RuleException("Ese turno ya se cobró: anula la venta primero")
        if (op.bay !in 0..currentSettings().washBays) throw RuleException("Esa bahía no existe")
        val started = t.startedAt ?: if (op.status in setOf(WashStatus.WASHING, WashStatus.DETAIL, WashStatus.READY, WashStatus.DELIVERED)) now else null
        val ready = t.readyAt ?: if (op.status == WashStatus.READY || op.status == WashStatus.DELIVERED) now else null
        val delivered = if (op.status == WashStatus.DELIVERED) now else null
        // Al volver atrás (por error), se quitan las horas que ya no aplican.
        val back = WashStatus.flow.indexOf(op.status).let { it >= 0 && it < WashStatus.flow.indexOf(t.status) }
        val washer = op.washer.trim().ifBlank { t.washer }
        // Si se cancela un turno de un socio, el lavado vuelve a su membresía.
        if (op.status == WashStatus.CANCELLED) t.memberId?.let { mid ->
            db.washMemberQueries.byId(mid).executeAsOneOrNull()?.let { m -> db.washMemberQueries.setUsed((m.used - 1).coerceAtLeast(0), now, m.id) }
        }
        // La comisión que tenía el lavador al lavarlo: si después se le cambia, lo ya lavado no cambia.
        val pct = when {
            washer.isBlank() -> -1L
            washer == t.washer && t.washerPct >= 0 -> t.washerPct
            else -> (Therapists.parse(currentSettings().washers).firstOrNull { it.name == washer }?.pct ?: 0).toLong()
        }
        db.washQueries.setStatus(op.status, (if (op.bay > 0) op.bay else t.bay.toInt()).toLong(), washer, pct,
            if (op.status == WashStatus.QUEUE) null else started, if (back && op.status != WashStatus.READY) null else ready, delivered, now, op.id)
        // Al terminar el lavado se descuentan los insumos que gasta cada servicio (una sola vez por turno).
        if ((op.status == WashStatus.READY || op.status == WashStatus.DELIVERED) && t.suppliesUsed == 0L) {
            for (i in WashItems.parse(t.items)) {
                val service = i.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() } ?: continue
                for (sup in WashPrices.parse(service.washPrices)?.supplies.orEmpty()) {
                    val p = db.productQueries.selectById(sup.productId).executeAsOneOrNull()?.takeIf { it.trackStock == 1L } ?: continue
                    val qty = sup.qty * i.qty
                    if (qty <= 0) continue
                    addStockAt(p.id, -qty, now)
                    logMove(p.id, MoveType.LOSS, -qty, "Insumo del lavado ${Washes.turn(t.number)} (${service.name})", now, op.user)
                }
            }
            db.washQueries.setSuppliesUsed(1, now, t.id)
        }
    }

    /** Las placas de un socio: las que permite su plan y ninguna que ya tenga otro socio activo. */
    private fun cleanMemberPlates(plates: List<String>, plan: WashPlan, exceptMember: Long): String {
        val list = plates.map { Washes.plate(it) }.filter { it.length >= 3 }.distinct()
        if (list.isEmpty()) throw RuleException("Escribe la placa del vehículo")
        if (list.size > plan.plates) throw RuleException("Este plan es para ${plan.plates} ${if (plan.plates == 1) "placa" else "placas"}")
        for (other in db.washMemberQueries.active().executeAsList()) {
            if (other.id == exceptMember) continue
            list.firstOrNull { it in WashMembers.platesOf(other) }?.let { throw RuleException("La placa $it ya está en la membresía de ${other.clientName}") }
        }
        return list.joinToString(",")
    }

    private fun setMemberPlatesLocal(op: Op.SetWashMemberPlates, now: Long) {
        val m = db.washMemberQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Esa membresía no existe")
        val plan = db.productQueries.selectById(m.productId).executeAsOneOrNull()?.let { WashPlan.parse(it.washPlan) } ?: throw RuleException("El plan ya no existe")
        db.washMemberQueries.setPlates(cleanMemberPlates(op.plates, plan, m.id), now, m.id)
    }

    /** Venta de un plan del lavadero (dentro de la venta): socio nuevo o renovación. */
    private fun sellWashPlan(op: Op.RecordSale, wp: WashPlanSale, saleId: Long) {
        val now = op.createdAt
        val p = db.productQueries.selectById(wp.productId).executeAsOneOrNull() ?: throw RuleException("Ese plan no existe")
        val plan = WashPlan.parse(p.washPlan) ?: throw RuleException("${p.name} no es un plan del lavadero")
        val line = op.lines.firstOrNull { it.productId == p.id } ?: throw RuleException("El plan ${p.name} no está en la venta")
        val qty = Math.round(line.qty).toInt().coerceAtLeast(1)
        val clientId = op.clientId ?: throw RuleException("Para vender ${p.name} elige el cliente")
        val client = db.clientQueries.selectById(clientId).executeAsOneOrNull() ?: throw RuleException("El cliente no existe")
        fun until(from: Long): Long = if (plan.monthly) { var u = from; repeat(qty) { u = Payables.nextMonth(u) }; u } else from + plan.days.toLong() * qty * 86_400_000L
        val m = wp.memberId?.let { db.washMemberQueries.byId(it).executeAsOneOrNull() ?: throw RuleException("Esa membresía no existe") }
        if (m != null) {
            if (m.productId != p.id) throw RuleException("Esa membresía es de otro plan")
            val plates = if (wp.plates.isEmpty()) m.plates else cleanMemberPlates(wp.plates, plan, m.id)
            val live = m.status == WashMembers.ACTIVE && m.paidUntil > now
            val start = if (live) m.paidUntil else now
            val left = if (live && m.washes > 0) (m.washes - m.used).coerceAtLeast(0) else 0
            val washes = when {
                plan.washes == 0 -> 0L
                plan.monthly -> plan.washes.toLong() + if (plan.rollover) left else 0
                else -> left + plan.washes.toLong() * qty
            }
            db.washMemberQueries.renew(washes, 0, until(start), saleId, m.paidUntil, m.used, m.washes, now, m.id)
            if (plates != m.plates) db.washMemberQueries.setPlates(plates, now, m.id)
        } else {
            val plates = cleanMemberPlates(wp.plates, plan, -1)
            db.washMemberQueries.insert(clientId, client.name, client.phone, p.id, p.name, if (plan.monthly) 1 else 0, plates,
                if (plan.washes == 0) 0 else plan.washes.toLong() * (if (plan.monthly) 1 else qty), until(now), saleId, now, now)
            val id = db.washMemberQueries.lastId().executeAsOne()
            tagBranch("washMember", id)
            memberCardLocal(id, now)
        }
    }

    /** Carnet del socio: código ("S-7K3P") y clave del enlace; se crean la primera vez. Devuelve "código|clave". */
    private fun memberCardLocal(id: Long, now: Long): String {
        val m = db.washMemberQueries.byId(id).executeAsOneOrNull() ?: throw RuleException("Esa membresía no existe")
        if (m.code.isNotBlank() && m.secret.isNotBlank()) return "${m.code}|${m.secret}"
        val code = WashMembers.newCode { db.washMemberQueries.byCode(it).executeAsOneOrNull() != null }
        val secret = Bookings.newSecret()
        db.washMemberQueries.setCard(code, secret, now, id)
        return "$code|$secret"
    }

    /** Saca efectivo de la caja abierta del equipo (nómina, avances). */
    internal fun cashOut(device: String, amount: Long, note: String, by: String, ref: String = "") {
        val session = db.cashSessionQueries.selectOpen(device).executeAsOneOrNull() ?: throw RuleException("La caja de este equipo está cerrada: ábrela o paga sin sacar de la caja")
        if (amount > expectedCashSync(session)) throw RuleException("No hay tanto efectivo en la caja")
        db.cashSessionQueries.insertMove(session.id, CashMoveType.OUT, amount, note, by.ifBlank { userName }, Time.now())
        // De qué es (nómina, avance, comisión…): así el flujo de dinero lo pone en su lugar.
        if (ref.isNotBlank()) db.cashSessionQueries.setLastMove("", ref)
    }

    private fun payPayrollLocal(op: Op.PayPayroll, now: Long) {
        if (db.payrollQueries.payrollOf(op.from, op.to).executeAsOneOrNull() != null) throw RuleException("Esta nómina ya se pagó")
        val lines = Payroll.decodeLines(op.lines)
        if (lines.isEmpty()) throw RuleException("La nómina está vacía")
        if (lines.any { it.net < 0 }) throw RuleException("${lines.first { it.net < 0 }.name} queda con el neto en negativo: revisa sus descuentos")
        // Cada parte de un avance: positiva, del mismo empleado y sin pasar de lo que falta (sumando si el avance se repite).
        val taken = HashMap<Long, Long>()
        for (l in lines) for ((id, part) in l.advanceParts) {
            val a = db.payrollQueries.advanceById(id).executeAsOneOrNull() ?: throw RuleException("Un avance de ${l.name} ya no existe")
            if (part <= 0 || a.userId != l.userId) throw RuleException("Revisa los avances de ${l.name}")
            val total = (taken[id] ?: 0L) + part
            if (total > a.amount - a.paidBack) throw RuleException("El avance de ${l.name} ya se descontó")
            taken[id] = total
        }
        // Una comisión ya pagada aparte (Empleados → Comisiones) no se vuelve a pagar en la nómina.
        val paidApart = db.timeClockQueries.paysFor(op.from, op.to).executeAsList().filter { !it.note.startsWith(Bonus.NOTE) }.mapNotNull { it.userId }.toSet()
        lines.firstOrNull { it.commissions + it.tips > 0 && it.userId in paidApart }?.let { throw RuleException("La comisión de ${it.name} ya se pagó aparte: vuelve a abrir la nómina") }
        val net = lines.sumOf { it.net }
        if (op.fromCash && op.bank != null) throw RuleException("Elige de dónde sale: de la caja o del banco")
        if (op.fromCash) cashOut(op.deviceId, net, "Nómina ${Time.date(op.from)} al ${Time.date(op.to - 1)}", op.by, "payroll")
        for (l in lines) for ((id, part) in l.advanceParts) db.payrollQueries.advancePay(part, id)
        db.payrollQueries.payrollInsert(op.from, op.to, lines.sumOf { it.gross }, net, lines.sumOf { it.employer }, op.lines, if (op.fromCash) 1 else 0, op.by.ifBlank { userName }, now)
        if (op.bank != null && net > 0) bankOut(op.bank, net, Banks.PAYROLL, "payroll:${lastRowId()}", "Nómina ${Time.date(op.from)} al ${Time.date(op.to - 1)}", op.deviceId, op.by, now)
    }

    // ================= Cierre del año (68) =================

    /** Los años cerrados (sin reabrir). */
    internal fun closedYearsSync(): Set<Int> = db.yearEndQueries.closedYears().executeAsList().map { it.toInt() }.toSet()

    /**
     * Lo de un año cerrado no se cambia: ventas, compras, gastos, caja, bancos, nómina, equipos, préstamos y retiros con
     * fecha de ese año (lo nuevo, por la fecha que lleva; lo que se anula o se cambia, por la fecha que tenía). Se revisa
     * aquí, en un solo lugar, al aplicar cada operación (también en la nube y en el principal de la red).
     */
    private fun yearLock(op: Op, now: Long) {
        val closed = closedYearsSync()
        if (closed.isEmpty()) return
        fun at(t: Long?) { val y = Time.local(t ?: now).date.year; if (y in closed) throw RuleException(YearEnd.lockedText(y)) }
        fun day(iso: String?) { iso?.let(YearEnd::yearOf)?.takeIf { it in closed }?.let { throw RuleException(YearEnd.lockedText(it)) } }
        when (op) {
            is Op.RecordSale -> at(op.createdAt.takeIf { it > 0 })
            is Op.VoidSale -> at(db.saleQueries.selectById(op.saleId).executeAsOneOrNull()?.createdAt)
            is Op.ReturnSale, is Op.ChangeVoucherOut, is Op.ReceiveCreditPayment, is Op.PayPayable, is Op.PayPayroll, is Op.GiveAdvance, is Op.MarkCommissionPaid,
            is Op.PaySeverance, is Op.IssueDebitNote, is Op.IssuePurchaseEcf, is Op.ApplyCount -> at(now)
            is Op.VoidCreditPayment -> at(db.creditQueries.byNumber(op.number).executeAsList().firstOrNull()?.createdAt)
            is Op.SaveFiado, is Op.CollectFiado, is Op.CancelFiado, is Op.DecideFiadoProof, is Op.RecoverFiado, is Op.RefundFiadoOverpay -> at(now)
            is Op.CashMove -> at(deviceTime(op.at, now))
            is Op.SavePurchase -> at(op.docDate.takeIf { it > 0 })
            is Op.ReceiveGoods -> at(op.docDate.takeIf { it > 0 })
            is Op.VoidPurchase -> at(db.inventoryQueries.purchaseById(op.id).executeAsOneOrNull()?.docDate)
            is Op.SavePayable -> { at(now); op.id?.let { id -> at(db.payableQueries.byId(id).executeAsOneOrNull()?.createdAt) } }
            is Op.VoidPayable -> at(db.payableQueries.byId(op.id).executeAsOneOrNull()?.createdAt)
            is Op.VoidPayablePayment -> at(db.payableQueries.paymentById(op.id).executeAsOneOrNull()?.createdAt)
            is Op.BankEntry -> at(op.at)
            is Op.CashFromBank -> at(op.at)
            is Op.DepositCash -> at(op.at)
            is Op.MoveMoney -> at(op.at)
            is Op.SettleCards -> at(op.at)
            is Op.PayGovernment -> at(op.paidAt.takeIf { it > 0 })
            is Op.VoidGovPayment -> at(db.payrollQueries.govById(op.id).executeAsOneOrNull()?.paidAt)
            is Op.SetExpenseCategory -> at(when (op.source) {
                "cash" -> db.yearEndQueries.cashMoveAt(op.id).executeAsOneOrNull()
                "payable" -> db.payableQueries.byId(op.id).executeAsOneOrNull()?.createdAt
                Accounting.BANK -> db.bankQueries.moveById(op.id).executeAsOneOrNull()?.createdAt
                else -> null
            })
            is Op.SaveAsset -> {
                day(op.boughtOn); day(op.disposedOn)
                op.id?.let { db.yearEndQueries.assetById(it).executeAsOneOrNull() }?.let { day(it.boughtOn); day(it.disposedOn) }
            }
            is Op.DeleteAsset -> db.yearEndQueries.assetById(op.id).executeAsOneOrNull()?.let { day(it.boughtOn) }
            is Op.SaveLoan -> { day(op.startOn); op.id?.let { db.yearEndQueries.loanById(it).executeAsOneOrNull() }?.let { day(it.startOn) } }
            is Op.DeleteLoan -> db.yearEndQueries.loanById(op.id).executeAsOneOrNull()?.let { day(it.startOn) }
            is Op.PayLoan -> at(op.paidAt.takeIf { it > 0 })
            is Op.VoidLoanPayment -> at(db.yearEndQueries.loanPayById(op.id).executeAsOneOrNull()?.paidAt)
            is Op.AddOwnerDraw -> at(op.at)
            is Op.VoidOwnerDraw -> at(db.yearEndQueries.drawById(op.id).executeAsOneOrNull()?.drawnAt)
            // Taller: el abono entra hoy; el que "ya estaba en la caja" es también del día en que el cliente lo dejó.
            is Op.SaveRepair -> if (op.draft.id == null && op.draft.deposit > 0) { at(now); if (op.depositMethod == PaymentMethods.IN_DRAWER) day(op.depositLeftOn) }
            is Op.AddRepairDeposit -> { at(now); if (op.method == PaymentMethods.IN_DRAWER) day(op.leftOn) }
            // Deudas sin venta: las del negocio (las personales no son de la contabilidad). La de antes, por la fecha que lleva;
            // un préstamo, un abono, perdonar o borrar, por hoy; anular un abono, por el día del abono.
            is Op.DebtOp -> if (!op.personal) when (op) {
                is Op.SaveDebt -> if (op.kind == Debts.OLD) day(op.sinceOn) else at(now)
                is Op.PayDebt, is Op.ForgiveDebt -> at(now)
                is Op.VoidDebtPayment -> at(db.debtQueries.payById(op.id).executeAsOneOrNull()?.createdAt)
                is Op.DeleteDebt -> db.debtQueries.byId(op.debtId).executeAsOneOrNull()?.let { if (it.kind == Debts.OLD) day(it.sinceOn) else at(it.createdAt) }
                else -> Unit
            }
            else -> Unit
        }
    }

    private fun saveAssetLocal(op: Op.SaveAsset, now: Long): Long {
        val name = op.name.trim().take(80).ifBlank { throw RuleException("Escribe el nombre del equipo") }
        val k = YearEnd.kinds.firstOrNull { it.key == op.kind } ?: throw RuleException("Elige el tipo de equipo")
        val bought = runCatching { LocalDate.parse(op.boughtOn) }.getOrNull() ?: throw RuleException("Revisa la fecha de compra")
        if (bought > Time.local(now).date.plus(kotlinx.datetime.DatePeriod(days = 1))) throw RuleException("La fecha de compra no puede ser después de hoy")
        if (op.cost <= 0 || op.cost > 100_000_000_000L) throw RuleException("Escribe lo que costó (sin ITBIS)")
        val disposed = op.disposedOn?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw RuleException("Revisa la fecha en que salió") }
        if (disposed != null && disposed < bought) throw RuleException("Salió antes de comprarlo: revisa las fechas")
        val by = op.user.ifBlank { userName }
        return if (op.id == null) {
            if (op.fromCash) cashOut(op.deviceId, op.cost, "Equipo: $name", by, "asset")
            db.yearEndQueries.assetInsert(name, k.category.toLong(), k.key, bought.toString(), op.cost, disposed?.toString(), op.note.trim().take(200), by, now, now)
            lastRowId()
        } else {
            val a = db.yearEndQueries.assetById(op.id).executeAsOneOrNull()?.takeIf { it.deleted == 0L } ?: throw RuleException("Ese equipo no existe")
            db.yearEndQueries.assetUpdate(name, k.category.toLong(), k.key, bought.toString(), op.cost, disposed?.toString(), op.note.trim().take(200), now, a.id)
            a.id
        }
    }

    private fun saveLoanLocal(op: Op.SaveLoan, now: Long): Long {
        val lender = op.lender.trim().take(80).ifBlank { throw RuleException("Escribe a quién le debes (el banco o la persona)") }
        if (op.principal <= 0 || op.principal > 100_000_000_000L) throw RuleException("Escribe cuánto debías")
        if (op.rate !in 0.0..200.0) throw RuleException("Revisa la tasa de interés")
        if (op.installment < 0 || op.installment > op.principal * 2) throw RuleException("Revisa la cuota")
        if (op.dueDay !in 0..31) throw RuleException("Revisa el día de pago")
        val start = runCatching { LocalDate.parse(op.startOn) }.getOrNull() ?: throw RuleException("Revisa la fecha del préstamo")
        return if (op.id == null) {
            db.yearEndQueries.loanInsert(lender, op.principal, op.rate, op.installment, op.dueDay.toLong(), start.toString(), op.note.trim().take(200), op.user.ifBlank { userName }, now, now)
            lastRowId()
        } else {
            val l = db.yearEndQueries.loanById(op.id).executeAsOneOrNull()?.takeIf { it.deleted == 0L } ?: throw RuleException("Ese préstamo no existe")
            val paid = db.yearEndQueries.loanPays(l.id).executeAsList().filter { it.status == Banks.OK }.sumOf { it.capital }
            if (op.principal < paid) throw RuleException("Ya pagaste ${Money.format(paid, currentSettings().currencySymbol)} de capital: lo que debías no puede ser menos")
            db.yearEndQueries.loanUpdate(lender, op.principal, op.rate, op.installment, op.dueDay.toLong(), start.toString(), op.note.trim().take(200), now, l.id)
            l.id
        }
    }

    /** Lo que se debe hoy de un préstamo: lo que se debía menos el capital de las cuotas pagadas. */
    internal fun loanBalanceSync(id: Long, until: Long = Long.MAX_VALUE): Long {
        val l = db.yearEndQueries.loanById(id).executeAsOneOrNull() ?: return 0
        return l.principal - db.yearEndQueries.loanPays(id).executeAsList().filter { it.status == Banks.OK && it.paidAt < until }.sumOf { it.capital }
    }

    private fun payLoanLocal(op: Op.PayLoan, now: Long): Long {
        val l = db.yearEndQueries.loanById(op.loanId).executeAsOneOrNull()?.takeIf { it.deleted == 0L } ?: throw RuleException("Ese préstamo no existe")
        if (op.interest < 0 || op.capital < 0 || op.interest + op.capital <= 0) throw RuleException("Escribe el interés y el capital de la cuota")
        val left = loanBalanceSync(l.id)
        if (op.capital > left) throw RuleException("El capital es más de lo que debes (${Money.format(left, currentSettings().currencySymbol)})")
        if (op.source !in listOf(YearEnd.CASH, YearEnd.BANK, YearEnd.OTHER)) throw RuleException("Elige de dónde salió el dinero")
        if (op.bank != null && op.source != YearEnd.BANK) throw RuleException("Elige de dónde sale: de la caja o del banco")
        if (op.source == YearEnd.BANK && op.bank == null) throw RuleException("Elige el banco de donde salió")
        val total = op.interest + op.capital
        val at = if (op.paidAt in 1..(now + 86_400_000L)) op.paidAt else now
        val text = "Cuota del préstamo · ${l.lender}"
        if (op.source == YearEnd.CASH) cashOut(op.deviceId, total, text, op.user, "loan")
        db.yearEndQueries.loanPayInsert(l.id, at, op.interest, op.capital, op.source, op.bank?.accountId, op.note.trim().take(200), op.user.ifBlank { userName }, op.deviceId, now, now)
        val id = lastRowId()
        if (op.bank != null) bankOut(op.bank, total, Banks.LOAN, "loanPay:$id", text, op.deviceId, op.user, at)
        return id
    }

    private fun voidLoanPayLocal(op: Op.VoidLoanPayment, now: Long) {
        val p = db.yearEndQueries.loanPayById(op.id).executeAsOneOrNull() ?: throw RuleException("Esa cuota no existe")
        if (p.status != Banks.OK) throw RuleException("Esa cuota ya está anulada")
        db.bankQueries.voidByLink("loanPay:${p.id}")
        if (p.source == YearEnd.CASH) {
            val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
                ?: throw RuleException("Esa cuota salió de la caja: abre la caja para devolver el efectivo")
            db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, p.interest + p.capital, "Anulación de una cuota del préstamo", op.user.ifBlank { userName }, now)
            db.cashSessionQueries.setLastMove("", "loan")
        }
        db.yearEndQueries.loanPayVoid(now, p.id)
    }

    private fun addDrawLocal(op: Op.AddOwnerDraw, now: Long): Long {
        if (op.amount <= 0 || op.amount > 100_000_000_000L) throw RuleException("Escribe cuánto sacaste")
        if (op.source != YearEnd.CASH && op.source != YearEnd.BANK) throw RuleException("Elige de dónde salió: de la caja o del banco")
        if (op.source == YearEnd.BANK && op.bank == null) throw RuleException("Elige el banco de donde salió")
        if (op.bank != null && op.source != YearEnd.BANK) throw RuleException("Elige de dónde sale: de la caja o del banco")
        val at = deviceTime(op.at, now)
        val note = op.note.trim().take(120)
        val text = "Retiro del dueño" + if (note.isNotBlank()) " · $note" else ""
        var cashMoveId: Long? = null
        if (op.source == YearEnd.CASH) {
            val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() ?: throw RuleException("La caja de este equipo está cerrada")
            if (op.amount > expectedCashSync(session)) throw RuleException("No hay tanto efectivo en la caja")
            db.cashSessionQueries.insertMove(session.id, CashMoveType.OUT, op.amount, text, op.user.ifBlank { userName }, at)
            cashMoveId = lastRowId()
            db.cashSessionQueries.setLastMove("", "draw")
        }
        db.yearEndQueries.drawInsert(at, op.amount, op.source, op.bank?.accountId, cashMoveId, null, note, op.user.ifBlank { userName }, op.deviceId, now, now)
        val id = lastRowId()
        if (op.bank != null) bankOut(op.bank, op.amount, Banks.DRAW, "draw:$id", text, op.deviceId, op.user, at)
        return id
    }

    private fun voidDrawLocal(op: Op.VoidOwnerDraw, now: Long) {
        val d = db.yearEndQueries.drawById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese retiro no existe")
        if (d.status != Banks.OK) throw RuleException("Ese retiro ya está anulado")
        db.bankQueries.voidByLink("draw:${d.id}")
        if (d.source == YearEnd.CASH) {
            val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
                ?: throw RuleException("Ese retiro salió de la caja: abre la caja para devolver el efectivo")
            db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, d.amount, "Anulación de un retiro del dueño", op.user.ifBlank { userName }, now)
            db.cashSessionQueries.setLastMove("", "draw")
        }
        db.yearEndQueries.drawVoid(now, d.id)
    }

    private fun closeYearLocal(op: Op.CloseYear, now: Long) {
        val today = Time.local(now).date
        if (op.year < 2000 || op.year > today.year) throw RuleException("Ese año todavía no ha empezado")
        val c = db.yearEndQueries.closeGet(op.year.toLong()).executeAsOneOrNull()
        if (c != null && c.closedAt != null && c.reopenedAt == null) throw RuleException("El año ${op.year} ya está cerrado")
        val by = op.user.ifBlank { userName }
        if (c == null) db.yearEndQueries.closeInsert(op.year.toLong(), now, by, op.note.trim().take(200), now, now)
        else db.yearEndQueries.closeSet(now, by, now, op.year.toLong())
    }

    private fun reopenYearLocal(op: Op.ReopenYear, now: Long) {
        val c = db.yearEndQueries.closeGet(op.year.toLong()).executeAsOneOrNull()
        if (c == null || c.closedAt == null || c.reopenedAt != null) throw RuleException("El año ${op.year} no está cerrado")
        db.yearEndQueries.reopen(now, op.user.ifBlank { userName }, now, op.year.toLong())
    }

    suspend fun saveAsset(id: Long?, name: String, kind: String, boughtOn: LocalDate, cost: Long, disposedOn: LocalDate? = null, note: String = "", fromCash: Boolean = false): Long =
        (run(Op.SaveAsset(id, name, kind, boughtOn.toString(), cost, disposedOn?.toString(), note, fromCash, deviceId, userName)) as JsonPrimitive).long
    suspend fun deleteAsset(id: Long) { run(Op.DeleteAsset(id, userName)) }
    suspend fun saveLoan(id: Long?, lender: String, principal: Long, rate: Double, installment: Long, dueDay: Int, startOn: LocalDate, note: String = ""): Long =
        (run(Op.SaveLoan(id, lender, principal, rate, installment, dueDay, startOn.toString(), note, userName)) as JsonPrimitive).long
    suspend fun deleteLoan(id: Long) { run(Op.DeleteLoan(id, userName)) }
    suspend fun payLoan(loanId: Long, interest: Long, capital: Long, source: String, bank: PayFrom? = null, paidAt: Long = Time.now(), note: String = ""): Long =
        (run(Op.PayLoan(loanId, interest, capital, source, bank, paidAt, note, deviceId, userName)) as JsonPrimitive).long
    suspend fun voidLoanPayment(id: Long) { run(Op.VoidLoanPayment(id, deviceId, userName)) }
    suspend fun addOwnerDraw(amount: Long, source: String, bank: PayFrom? = null, note: String = "", at: Long = Time.now()): Long =
        (run(Op.AddOwnerDraw(amount, source, bank, note, at, deviceId, userName)) as JsonPrimitive).long
    suspend fun voidOwnerDraw(id: Long) { run(Op.VoidOwnerDraw(id, deviceId, userName)) }
    suspend fun closeYear(year: Int, note: String = "") { run(Op.CloseYear(year, note, userName)) }
    suspend fun reopenYear(year: Int, reason: String = "") { run(Op.ReopenYear(year, reason, userName)) }

    // ================= Deudas sin venta (69) =================

    /** Cambia cada vez que se agrega, se abona o se cierra una deuda (para que las pantallas se actualicen). */
    /** Fiados de equipos (88): el interruptor del módulo y su configuración (van aparte de [AppSettings]). */
    val fiadoConf: StateFlow<Fiados.Conf> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> Fiados.conf(rows.filter { it.key == Fiados.MOD_KEY || it.key == Fiados.CFG_KEY }.associate { it.key to it.content }) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, fiadoConfNow())

    /** WhatsApp automático (89): lo público de la conexión (lo escribe solo la nube). */
    val waConf: StateFlow<WhatsAppAuto.Public> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> WhatsAppAuto.parse(rows.firstOrNull { it.key == WhatsAppAuto.SETTING }?.content) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, waConfNow())

    fun waConfNow(): WhatsAppAuto.Public = WhatsAppAuto.parse(db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == WhatsAppAuto.SETTING }?.content)

    /** Regla única de qué ve cada tipo de negocio: de qué ya tiene datos (lo que tiene datos no se esconde; ver [TypeFit]). */
    val usedFeatures: StateFlow<Set<Feature>> = if (!keepLists) MutableStateFlow(TypeFit.used(this)) else
        db.usedQueries.usedSummary().asFlow().mapToOne(io).map(TypeFit::of).distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, TypeFit.used(this))

    /** Fiados de equipos (88): cambia con cada fiado, cobro o comprobante (las pantallas se vuelven a leer). */
    val fiadosVersion: StateFlow<Long> = db.fiadoQueries.version().asFlow().mapToOne(io).stateIn(scope, SharingStarted.Eagerly, db.fiadoQueries.version().executeAsOne())

    /** Mensajes de clientes por WhatsApp (90): cambia cuando llega uno o se marca como visto o respondido. */
    val clientMsgVersion: StateFlow<Long> = db.fiadoQueries.msgVersion().asFlow().mapToOne(io).stateIn(scope, SharingStarted.Eagerly, db.fiadoQueries.msgVersion().executeAsOne())

    val debtsVersion: StateFlow<Long> = db.debtQueries.version().asFlow().mapToOne(io).stateIn(scope, SharingStarted.Eagerly, db.debtQueries.version().executeAsOne())

    /** Promociones (74): cambia cada vez que se crea, cambia o usa una promoción (ver PromotionsRepo). */
    val promosVersion: StateFlow<Long> = db.promoQueries.version().asFlow().mapToOne(io).map { it ?: 0L }.stateIn(scope, SharingStarted.Eagerly, db.promoQueries.version().executeAsOne() ?: 0L)

    /** Agrega una deuda; devuelve su id. [first]: la primera cuota (o la fecha, con "Todo en una fecha"). */
    suspend fun saveDebt(
        kind: String, clientId: Long?, clientName: String, principal: Long, since: LocalDate, clientPhone: String = "", reason: String = "",
        rate: Double = 0.0, rateMode: String = Debts.NONE, plan: String = Debts.FREE, count: Int = 1, freq: String = Debts.MONTHLY, first: LocalDate? = null,
        installment: Long? = null, guarantee: String = "", guaranteePhoto: String = "", note: String = "", source: String = "", bank: PayFrom? = null,
    ): Long = run(Op.SaveDebt(kind, clientId, clientName, clientPhone, reason, principal, rate, rateMode, plan, count, freq, first?.toString().orEmpty(), installment,
        since.toString(), guarantee, guaranteePhoto, note, source, bank, deviceId, userName)).asId()
    suspend fun payDebt(debtId: Long, personal: Boolean, amount: Long, method: String, accountId: Long? = null, note: String = ""): Long =
        run(Op.PayDebt(debtId, personal, amount, method, accountId, note, deviceId, userName)).asId()
    suspend fun voidDebtPayment(id: Long, personal: Boolean, reason: String) { run(Op.VoidDebtPayment(id, personal, reason, deviceId, userName)) }
    suspend fun rescheduleDebt(debtId: Long, personal: Boolean, plan: String, count: Int, freq: String, first: LocalDate?, installment: Long? = null) {
        run(Op.RescheduleDebt(debtId, personal, plan, count, freq, first?.toString().orEmpty(), installment, userName))
    }
    suspend fun forgiveDebt(debtId: Long, personal: Boolean, reason: String) { run(Op.ForgiveDebt(debtId, personal, reason, userName)) }
    suspend fun deleteDebt(debtId: Long, personal: Boolean) { run(Op.DeleteDebt(debtId, personal, deviceId, userName)) }
    suspend fun signDebt(debtId: Long, personal: Boolean, strokes: String) { run(Op.SignDebt(debtId, personal, strokes, userName)) }
    /** "Ya lo saqué": devuelve lo que salió de la caja. */
    suspend fun takeOwnerCash(): Long = run(Op.TakeOwnerCash(deviceId, userName)).asId()

    /** Envases retornables (74): las operaciones (las arman las funciones de EnvasesRepo). */
    suspend fun envaseOp(op: Op.EnvaseOp): JsonElement = run(op)

    /** Recetas y producción (79): las operaciones (las arman las funciones de RecipesRepo). */
    suspend fun recipeOp(op: Op.RecipeOp): JsonElement = run(op)
    /** Pedidos a domicilio (80): las operaciones (las arman las funciones de DeliveryRepo). */
    suspend fun deliveryOp(op: Op.DeliveryOp): JsonElement = run(op)
    /** Vitrina Pedidos (81): las operaciones (las arman las funciones de ShopRepo). */
    suspend fun shopOp(op: Op.ShopOp): JsonElement = run(op)

    /** Pedidos a domicilio (80): la venta del pedido entregado (dentro de la transacción; ver DeliveryRepo). */
    internal fun insertDeliverySale(op: Op.RecordSale): Long = insertSale(op, number = db.saleQueries.nextNumber().executeAsOne())

    private fun payGovLocal(op: Op.PayGovernment, now: Long) {
        if (op.kind !in Gov.kinds) throw RuleException("Pago no válido")
        val (y, m) = Gov.parse(op.period) ?: throw RuleException("Revisa el mes")
        if (op.amount < 0 || op.surcharge < 0 || op.amount + op.surcharge <= 0 || op.amount > 1_000_000_000L || op.surcharge > 100_000_000L) throw RuleException("Escribe el monto pagado")
        if (op.source !in listOf(Gov.CASH, Gov.BANK, Gov.OTHER, Gov.PRIOR)) throw RuleException("Elige de dónde salió el dinero")
        val due = govDuesSync().firstOrNull { it.period == op.period && it.kind == op.kind }
        val left = due?.left ?: 0L
        // Puede diferir un poco de lo calculado (redondeos de la TSS); mucho más de lo que se debe, no.
        if (op.amount > left + left / 10 + 100_000L) throw RuleException("Es más de lo que debes de ${Gov.short(op.kind)} de ${Accounting.monthName(y, m)} (${Money.format(left, currentSettings().currencySymbol)})")
        val total = op.amount + op.surcharge
        if (op.bank != null && op.source != Gov.BANK) throw RuleException("Elige de dónde sale: de la caja o del banco")
        if (op.source == Gov.CASH) cashOut(op.deviceId, total, "Pago ${Gov.short(op.kind)} de ${Accounting.monthName(y, m)}", op.by, "gov")
        val at = if (op.paidAt in 1..(now + 86_400_000L)) op.paidAt else now
        db.payrollQueries.govInsert(op.period, op.kind, op.amount, op.surcharge, op.source, op.ref.trim().take(60).ifBlank { op.bank?.ref?.trim()?.take(60).orEmpty() }, op.by.ifBlank { userName }, at, now)
        if (op.bank != null) bankOut(op.bank, total, Banks.PAYROLL, "gov:${lastRowId()}", "Pago ${Gov.short(op.kind)} de ${Accounting.monthName(y, m)}", op.deviceId, op.by, now)
    }

    private fun paySeveranceLocal(op: Op.PaySeverance, now: Long) {
        val u = db.appUserQueries.selectById(op.userId).executeAsOneOrNull() ?: throw RuleException("Ese empleado no existe")
        val sv = Severance.decode(op.detail) ?: throw RuleException("Revisa la liquidación")
        if (sv.userId != u.id) throw RuleException("Revisa la liquidación")
        if (u.active == 0L) throw RuleException("${u.name} ya está desactivado")
        if (severanceNow(u.id) != null) throw RuleException("${u.name} ya se liquidó (si lo volviste a contratar, cambia su fecha de entrada en su ficha)")
        if (u.role == Roles.ADMIN && Hr.canEnter(u) && db.appUserQueries.selectAll().executeAsList().count { Hr.canEnter(it) && it.role == Roles.ADMIN } <= 1)
            throw RuleException("Es el único administrador: crea otro antes de liquidarlo")
        if (sv.reason !in Severances.reasons) throw RuleException("Elige por qué sale")
        if (runCatching { kotlinx.datetime.LocalDate.parse(sv.lastDay) }.isFailure) throw RuleException("Revisa el último día de trabajo")
        if (sv.net < 0 || sv.gross <= 0) throw RuleException("Revisa los montos de la liquidación")
        for ((id, part) in sv.advanceParts) {
            val a = db.payrollQueries.advanceById(id).executeAsOneOrNull() ?: throw RuleException("Un avance de ${u.name} ya no existe")
            if (part <= 0 || a.userId != u.id || part > a.amount - a.paidBack) throw RuleException("Revisa los avances de ${u.name}")
        }
        if (op.bank != null && op.source != Gov.BANK) throw RuleException("Elige de dónde sale: de la caja o del banco")
        if (op.source == Gov.CASH) cashOut(op.deviceId, sv.net, "Liquidación de ${u.name}", op.by, "severance")
        for ((id, part) in sv.advanceParts) db.payrollQueries.advancePay(part, id)
        db.payrollQueries.severanceInsert(u.id, u.name, sv.reason, sv.lastDay, sv.gross, sv.net, sv.employer, op.detail,
            if (op.source in listOf(Gov.CASH, Gov.BANK, Gov.OTHER)) op.source else Gov.OTHER, op.by.ifBlank { userName }, now)
        if (op.bank != null && sv.net > 0) bankOut(op.bank, sv.net, Banks.PAYROLL, "severance:${lastRowId()}", "Liquidación de ${u.name}", op.deviceId, op.by, now)
        db.appUserQueries.update(u.name, u.role, 0, u.id)
    }

    /** Lo que deja cada nómina pagada y cada liquidación para la TSS, el INFOTEP y la DGII, mes por mes (los más nuevos primero). */
    fun govDuesSync(): List<GovDue> {
        data class K(val p: String, val k: String)
        val owed = HashMap<K, Long>(); val emp = HashMap<K, Long>()
        fun add(p: String, k: String, v: Long, e: Long) { if (v != 0L) { owed.merge(K(p, k), v, Long::plus); emp.merge(K(p, k), e, Long::plus) } }
        for (pr in db.payrollQueries.payrollsAll().executeAsList()) {
            val p = Gov.period(pr.fromAt)
            for (l in Payroll.decodeLines(pr.lines)) Gov.owed(l).forEach { (k, v) -> add(p, k, v, when (k) { Gov.TSS -> l.afp + l.sfs; Gov.IR3 -> l.isr; else -> 0 }) }
        }
        for (sv in db.payrollQueries.severances().executeAsList()) {
            val d = Severance.decode(sv.detail) ?: continue
            val p = sv.lastDay.take(7)
            Gov.owed(d).forEach { (k, v) -> add(p, k, v, when (k) { Gov.TSS -> d.afp + d.sfs; Gov.IR3 -> d.isr; else -> 0 }) }
        }
        val pays = db.payrollQueries.govPayments().executeAsList().groupBy { K(it.period, it.kind) }
        return (owed.keys + pays.keys).distinct().map { GovDue(it.p, it.k, owed[it] ?: 0L, emp[it] ?: 0L, pays[it].orEmpty()) }
            .sortedWith(compareByDescending<GovDue> { it.period }.thenBy { Gov.kinds.indexOf(it.kind) })
    }

    private fun clockLocal(op: Op.ClockPunch, now: Long) {
        val u = db.appUserQueries.selectById(op.userId).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
        if (u.active == 0L) throw RuleException("${u.name} está inactivo")
        if (op.at > now + 10 * 60_000L) throw RuleException("La hora del equipo está adelantada: revísala para poder ponchar")
        val last = db.timeClockQueries.lastOf(op.userId).executeAsOneOrNull()
        if (last != null && last.kind == op.kind && op.at - last.at in 0..60_000L) throw RuleException("Ya ponchaste hace un momento")
        if (last != null && op.at < last.at) throw RuleException("La hora del equipo está atrasada: revísala para poder ponchar")
        if (op.kind !in Attendance.nextKinds(last, op.at)) throw RuleException(
            when (op.kind) {
                Attendance.IN -> "${u.name} ya está trabajando"
                Attendance.BACK -> "${u.name} no salió a almorzar"
                else -> "${u.name} no ha ponchado la entrada"
            },
        )
        // Lo que cierra un turno abierto (salida después de medianoche) cuenta en el día en que entró.
        val day = if (op.kind != Attendance.IN && last != null) last.day else Attendance.dayOf(op.at)
        db.timeClockQueries.insert(op.userId, u.name, op.kind, op.at, day, "", "", op.device.take(60), now)
    }

    private fun clockFixLocal(op: Op.ClockFix, now: Long) {
        val u = db.appUserQueries.selectById(op.userId).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo de la corrección")
        val inAt = op.inAt
        val outAt = op.outAt
        if (inAt != null && Attendance.dayOf(inAt) != op.day) throw RuleException("La entrada no es de ese día")
        if (inAt != null && outAt != null && outAt <= inAt) throw RuleException("La salida va después de la entrada")
        if (inAt != null && outAt != null && op.lunchMin * 60_000L >= outAt - inAt) throw RuleException("El almuerzo es más largo que el día")
        db.timeClockQueries.voidDay(op.userId, op.day)
        fun put(kind: String, at: Long) = db.timeClockQueries.insert(op.userId, u.name, kind, at, op.day, op.reason.trim().take(200), op.by.ifBlank { userName }, "", now)
        if (inAt == null) {
            // "No trabajó": queda una marca vacía para que no salga como falta sin explicación.
            put("FIX", Time.startOfDay(kotlinx.datetime.LocalDate.parse(op.day)))
            return
        }
        put(Attendance.IN, inAt)
        if (outAt != null) {
            if (op.lunchMin > 0) {
                val mid = inAt + (outAt - inAt - op.lunchMin * 60_000L) / 2
                put(Attendance.LUNCH, mid); put(Attendance.BACK, mid + op.lunchMin * 60_000L)
            }
            put(Attendance.OUT, outAt)
        }
    }

    private fun setUserProfileLocal(op: Op.SetUserProfile) {
        db.appUserQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
        userProfileProblem(op)?.let { throw RuleException(it) }
        db.appUserQueries.setProfile(
            op.photo.trim(), op.phone.trim().take(20), formatCedula(op.cedula).take(20), op.jobTitle.trim().take(40), op.hiredAt,
            op.address.trim().take(120), op.emergencyName.trim().take(60), op.emergencyPhone.trim().take(20), op.notes.trim().take(300), op.id,
        )
    }

    private fun setWashPhotosLocal(op: Op.SetWashPhotos, now: Long) {
        val t = db.washQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese turno no existe")
        val list = op.photos.split(',').map { it.trim() }.filter { it.isNotBlank() }
        if (list.size > 12) throw RuleException("Se pueden guardar hasta 12 fotos por turno")
        db.washQueries.setPhotos(list.joinToString(","), now, t.id)
    }

    /** Lavadero: la propina del turno (para el lavador). */
    private fun setWashTipLocal(op: Op.SetWashTip, now: Long) {
        val t = db.washQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese turno no existe")
        if (t.status == WashStatus.CANCELLED) throw RuleException("Ese turno se canceló")
        if (op.tip !in 0..10_000_000) throw RuleException("Revisa el monto de la propina")
        if (t.washer.isBlank()) throw RuleException("Ese turno no tiene lavador")
        db.washQueries.setTip(op.tip, now, t.id)
    }

    // ================= Reservas en línea =================

    /**
     * Servicios que se pueden reservar: los del lavadero (con precios por tamaño) o los masajes (los que el negocio marcó
     * "Se reserva en Masajes"; nunca uno del lavadero, del taller ni otro servicio cualquiera). [web]: en la página no salen
     * los que esa página esconde.
     */
    private fun bookable(kind: String, all: List<Product>, s: AppSettings, web: Boolean): List<Product> {
        val hidden = if (web) Bookings.conf(s, kind).hiddenIds() else emptySet()
        return all.filter { p ->
            p.active == 1L && p.isService == 1L && p.id !in hidden && when (kind) {
                BookingKind.WASH -> p.washPrices.isNotBlank()
                else -> p.bookSpa == 1L && p.washPrices.isBlank() && p.sessions == 0L && p.membership == 0L
            }
        }.sortedBy { it.name.lowercase() }
    }

    /**
     * Masajes: el terapeuta y la cabina libres para esa hora (respetando su horario, almuerzo y el tiempo entre citas),
     * o null si no hay. [wanted]: un terapeuta en particular ("" = cualquiera).
     */
    private fun spaAssign(startAt: Long, minutes: Int, wanted: String, ignoreId: Long = -1): Pair<String, String>? {
        val s = currentSettings()
        val t = Time.local(startAt)
        val from = t.hour * 60 + t.minute
        val to = from + minutes
        val (open, close) = Bookings.hours(s, BookingKind.SPA)
        if (from < open || to > close) return null
        val gap = s.spaBuffer.coerceIn(0, 60) * 60_000L
        val end = startAt + minutes * 60_000L
        val busy = db.agendaQueries.overlapping(end + gap, startAt - gap, ignoreId).executeAsList()
        val all = Therapists.parse(s.spaTherapists)
        val people: List<Therapist?> = if (wanted.isNotBlank()) all.filter { it.name == wanted }.ifEmpty { return null } else all.ifEmpty { listOf(null) }
        val rooms = s.spaRooms.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        // Masajes (92): las horas bloqueadas y las vacaciones o permisos aprobados tampoco se ofrecen.
        val off = SpaAgenda.offBetween(this, startAt, end, all).map { it.therapist }.toSet()
        for (p in people) {
            if (p != null && (p.offDuring(from, to) != null || busy.any { it.therapist == p.name } || p.name in off)) continue
            if (p == null && rooms.isEmpty() && busy.isNotEmpty()) continue
            val room = if (rooms.isEmpty()) "" else rooms.firstOrNull { r -> busy.none { it.room == r } } ?: continue
            return (p?.name ?: "") to room
        }
        return null
    }

    private fun bookingItems(kind: String, ids: List<Long>, type: VehicleType, web: Boolean): List<WashItem> {
        val s = currentSettings()
        val list = bookable(kind, db.productQueries.selectActive().executeAsList(), s, web)
        val chosen = ids.distinct().map { id -> list.firstOrNull { it.id == id } ?: throw RuleException("Ese servicio ya no se puede reservar") }
        if (chosen.isEmpty()) throw RuleException(if (kind == BookingKind.WASH) "Elige al menos un servicio" else "Elige el masaje")
        if (kind == BookingKind.SPA && chosen.size > 1) throw RuleException("Elige un solo masaje por reserva")
        return chosen.map { p ->
            if (kind == BookingKind.WASH) {
                val w = WashPrices.parse(p.washPrices) ?: WashPrices()
                WashItem(p.id, p.name, w.priceFor(type, p.price), w.minutes)
            } else WashItem(p.id, p.name, p.price, Bookings.spaMinutes(p.name))
        }
    }

    /** ¿Hay lugar en esa hora? (lavadero: cuántas reservas caben por hora). */
    private fun washRoom(startAt: Long, ignoreId: Long = -1): Boolean {
        val t = Time.local(startAt)
        val hourStart = Time.startOfDay(startAt) + t.hour * 3_600_000L
        val taken = db.bookingQueries.active(BookingKind.WASH, hourStart, hourStart + 3_600_000L).executeAsList().count { it.id != ignoreId }
        return taken < Bookings.perHour(currentSettings())
    }

    /** La hora pedida desde la página: un día que se recibe, dentro del horario y de los días por adelantado, y que sea una de las horas que se ofrecen. */
    private fun checkWebTime(kind: String, startAt: Long, minutes: Int, now: Long) {
        val c = Bookings.conf(currentSettings(), kind)
        val date = Time.local(startAt).date
        if (!Bookings.dayOpen(c, date, now)) throw RuleException("Ese día no se reciben reservas")
        if (startAt < now + c.minHours.coerceIn(0, 72) * 3_600_000L) throw RuleException("Esa hora ya no está disponible: elige otra")
        val (open, close) = Bookings.hours(c)
        val t = Time.local(startAt)
        val m = t.hour * 60 + t.minute
        val step = c.step.coerceIn(15, 120)
        if (m < open || m + (if (kind == BookingKind.SPA) minutes else step) > close || (m - open) % step != 0) throw RuleException("Esa hora no está en el horario")
    }

    private fun createBookingLocal(op: Op.CreateBooking, now: Long): Long {
        val s = currentSettings()
        if (op.kind !in BookingKind.all) throw RuleException("Tipo de reserva no válido")
        val web = op.source == BookingSource.WEB
        val conf = Bookings.conf(s, op.kind)
        if (web && !conf.on) throw RuleException("Este negocio no está recibiendo reservas por internet")
        if (op.kind == BookingKind.WASH && !s.modCarwash || op.kind == BookingKind.SPA && !s.modSpa) throw RuleException("Este negocio no tiene ese servicio")
        val name = op.clientName.trim().take(80)
        if (name.length < 2) throw RuleException("Escribe tu nombre")
        val phone = op.phone.filter { it.isDigit() }
        if (phone.length !in 10..15) throw RuleException("Escribe un teléfono válido (con el código de área)")
        val type = VehicleType.of(op.vehicleType)
        // Masajes (95): los extras que eligió suman precio y minutos (y van con la cita).
        val chosen = bookingItems(op.kind, op.productIds, type, web)
        val extras = SpaExtras.forBooking(this, op.kind, chosen, op.extras)
        val items = chosen + extras.map(SpaExtras::item)
        val minutes = items.sumOf { it.minutes }.coerceAtLeast(if (op.kind == BookingKind.SPA) 15 else 0)
        if (web) {
            checkWebTime(op.kind, op.startAt, minutes, now)
            val day = Time.startOfDay(op.startAt)
            // "Protección" de esta página: se cuentan solo las reservas de esta página (el lavadero no le quita lugar a masajes).
            val perPhone = Bookings.perPhone(s, op.kind)
            if (db.bookingQueries.ofPhone(phone, op.kind, day, Time.addDays(day, 1)).executeAsOne() >= perPhone)
                throw RuleException("Ya tienes $perPhone ${if (perPhone == 1) "reserva" else "reservas"} ese día. Si necesitas otra, escríbenos.")
        } else if (op.startAt < now - 3_600_000L) throw RuleException("Esa hora ya pasó")
        val code = Bookings.newCode { db.bookingQueries.byCode(it).executeAsOneOrNull() != null }
        val total = items.sumOf { Math.round(it.price * it.qty) }
        // Clientes que faltan (94): la regla de la página de masajes (no dejarlo reservar en línea, o pedirle depósito siempre).
        val forced = web && SpaNoShows.webRule(this, op.kind, phone, op.withDeposit, now)
        val deposit = if (web && op.withDeposit && (conf.deposit || forced)) Payments.deposit(total, conf.depositPct, conf.depositMin) else 0L
        val status = if (deposit > 0) BookingStatus.HOLD else if (web && conf.confirm) BookingStatus.NEW else BookingStatus.CONFIRMED
        var appointmentId: Long? = null
        var therapist = ""
        when (op.kind) {
            BookingKind.WASH -> if (web && !washRoom(op.startAt)) throw RuleException("Esa hora se llenó: elige otra")
            BookingKind.SPA -> {
                val (who, room) = spaAssign(op.startAt, minutes, op.therapist.trim())
                    ?: throw RuleException(if (op.therapist.isNotBlank()) "${op.therapist.trim()} no tiene espacio a esa hora: elige otra" else "Esa hora se llenó: elige otra")
                therapist = who
                val item = items.first()
                appointmentId = saveAppointmentLocal(Op.SaveAppointment(null, null, name, phone, item.productId, item.name, null, who, room, op.startAt, minutes,
                    "Reserva $code" + (if (web) " por internet" else "") + (if (op.note.isNotBlank()) " · ${op.note.trim()}" else ""), op.user, extras), now)
                if (status == BookingStatus.CONFIRMED) db.agendaQueries.setStatus(AppointmentStatus.CONFIRMED, now, appointmentId)
            }
        }
        db.bookingQueries.insert(code, Bookings.newSecret(), op.kind, op.startAt, minutes.toLong(), name, phone, Washes.plate(op.plate),
            if (op.kind == BookingKind.WASH) type.name else "", WashItems.encode(items), items.sumOf { Math.round(it.price * it.qty) }, therapist,
            op.note.trim().take(300), status, if (web) BookingSource.WEB else BookingSource.COUNTER, appointmentId, now, now)
        val id = db.bookingQueries.lastId().executeAsOne()
        if (deposit > 0) db.bookingQueries.setDeposit(deposit, now, id)
        tagBranch("booking", id)
        return id
    }

    // ---------- Cobros en línea ----------

    private fun startPaymentLocal(op: Op.StartPayment, now: Long): Long {
        if (op.amount <= 0) throw RuleException("El monto tiene que ser mayor que cero")
        if (op.provider !in Payments.providers) throw RuleException("Proveedor de cobros no válido")
        db.paymentQueries.insert(op.kind, op.provider, op.env, op.orderNumber, op.bookingId, op.memberId, op.clientName.take(80), op.phone.take(30),
            op.concept.take(120), op.amount, now, now, op.linkId, op.usd.coerceAtLeast(0))
        val id = db.paymentQueries.lastId().executeAsOne()
        tagBranch("payment", id)
        op.autoPayId?.let { db.paymentQueries.setAutoPay(it, now, id) }
        return id
    }

    private fun paymentResultLocal(op: Op.SetPaymentResult, now: Long) {
        val p = db.paymentQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cobro no existe")
        // El banco puede avisar dos veces: lo primero que llegó manda.
        // (Si el banco aprueba tarde, después de que el cobro venció o se dio por rechazado, igual se anota: el dinero ya se cobró.
        // La nube solo manda una aprobación comprobada: firma del banco o consulta. La práctica no cobra: un rechazo suyo no revive.)
        val late = op.status == Payments.APPROVED && (p.status == Payments.EXPIRED || (p.status == Payments.DECLINED && p.provider != Payments.PRACTICE))
        if (p.status != Payments.PENDING && !late) return
        if (op.status !in setOf(Payments.APPROVED, Payments.DECLINED, Payments.EXPIRED)) throw RuleException("Estado no válido")
        db.paymentQueries.setResult(op.status, op.authCode.take(20), op.card.take(30), op.ref.take(60), op.message.take(160), now, p.id)
        // Cobro con tarjeta aprobado (no de práctica): el banco lo deposita en 1 o 2 días.
        if (op.status == Payments.APPROVED && p.provider != Payments.PRACTICE)
            addBankMove(cardsAccount(now).id, p.amount, Banks.ONLINE, Banks.OK, null, null, null, op.authCode.take(20),
                listOf("Cobro en línea", p.clientName, p.concept).filter { it.isNotBlank() }.joinToString(" · ").take(160), "", "", now)
        if (op.status == Payments.APPROVED) p.linkId?.let { linkPaid(it, p, op, now) }
        val b = p.bookingId?.let { db.bookingQueries.byId(it).executeAsOneOrNull() } ?: return
        when (op.status) {
            Payments.APPROVED -> {
                if (b.deposit > 0 && b.paid >= b.deposit) {
                    // Ya estaba pagada (pagó dos veces en dos pestañas): este segundo pago se devuelve.
                    db.paymentQueries.setStatus(Payments.TO_REFUND, "Pago repetido: la reserva ya estaba pagada", now, p.id)
                    return
                }
                db.bookingQueries.setPaid(b.paid + p.amount, now, b.id)
                if (b.status == BookingStatus.HOLD) {
                    val st = if (Bookings.conf(currentSettings(), b.kind).confirm) BookingStatus.NEW else BookingStatus.CONFIRMED
                    db.bookingQueries.setStatus(st, "", now, b.id)
                    if (st == BookingStatus.CONFIRMED) b.appointmentId?.let { db.agendaQueries.setStatus(AppointmentStatus.CONFIRMED, now, it) }
                } else if (b.status == BookingStatus.CANCELLED) {
                    // Pagó cuando la hora ya se había soltado: se le devuelve.
                    db.paymentQueries.setStatus(Payments.TO_REFUND, "Pagó después de que la reserva se canceló", now, p.id)
                }
            }
            // Rechazada: la reserva sigue guardando su hora para que pruebe con otra tarjeta. Vencida: se suelta.
            Payments.EXPIRED -> if (b.status == BookingStatus.HOLD) releaseHold(b.id, b.appointmentId, now)
        }
    }

    private fun createPayLinkLocal(op: Op.CreatePayLink, now: Long): String {
        if (op.amount <= 0) throw RuleException("El monto tiene que ser mayor que cero")
        if (op.target !in setOf(Payments.TO_RECEIVABLE, Payments.TO_QUOTE, Payments.TO_SALE, Payments.TO_FIADO)) throw RuleException("Cobro no válido")
        if (op.target == Payments.TO_FIADO) {
            val f = db.fiadoQueries.byId(op.fiadoId ?: throw RuleException("Elige el fiado")).executeAsOneOrNull()?.takeIf { it.status == Fiados.ACTIVE } ?: throw RuleException("Ese fiado ya no tiene nada pendiente")
            // Lo que debe: las cuotas y el recargo de hasta hoy (en línea se paga la cuota con su recargo).
            val owed = fiadoRowSync(f, Time.local(now).date, full = false).owed
            if (op.amount > owed) throw RuleException("El monto pasa lo que debe (${Money.format(owed, currentSettings().currencySymbol)})")
        }
        if (op.days !in 1..30) throw RuleException("El enlace vence entre 1 y 30 días")
        if (op.clientName.isBlank()) throw RuleException("Escribe el nombre del cliente")
        if (op.target == Payments.TO_RECEIVABLE) {
            val owed = db.saleQueries.openByClient(op.clientId ?: throw RuleException("Elige el cliente")).executeAsList().sumOf { it.balance }
            if (op.amount > owed) throw RuleException("El monto pasa lo que debe (${Money.format(owed, currentSettings().currencySymbol)})")
        }
        if (op.target == Payments.TO_QUOTE) db.quoteQueries.selectById(op.quoteId ?: throw RuleException("Elige la cotización")).executeAsOneOrNull()
            ?: throw RuleException("Esa cotización no existe")
        db.payLinkQueries.insert(op.code, op.target, op.clientId, op.quoteId, op.clientName.trim().take(80), op.phone.filter { it.isDigit() || it == '+' }.take(20),
            op.concept.trim().take(120), op.detail.take(2000), op.amount, op.provider, now + op.days * 86_400_000L, op.user.take(60), now, now)
        val linkId = db.payLinkQueries.lastId().executeAsOne()
        tagBranch("payLink", linkId)
        if (op.target == Payments.TO_FIADO) db.payLinkQueries.setFiado(op.fiadoId, linkId)
        return op.code
    }

    /** Se pagó un enlace: queda pagado y, si era de una cuenta por cobrar, se anota el abono solo. */
    private fun linkPaid(linkId: Long, p: com.vitrinapos.db.Payment, op: Op.SetPaymentResult, now: Long) {
        val l = db.payLinkQueries.byId(linkId).executeAsOneOrNull() ?: return
        if (l.status == Payments.LINK_PAID) {
            db.paymentQueries.setStatus(Payments.TO_REFUND, "Pago repetido: el enlace ya estaba pagado", now, p.id); return
        }
        db.payLinkQueries.setStatus(Payments.LINK_PAID, p.id, now, l.id)
        if (l.target == Payments.TO_FIADO) { fiadoLinkPaid(l, p, op.card, now); return }
        if (l.target != Payments.TO_RECEIVABLE || l.clientId == null) return
        val owed = db.saleQueries.openByClient(l.clientId).executeAsList().sumOf { it.balance }
        val sym = currentSettings().currencySymbol
        if (owed <= 0) { db.paymentQueries.setStatus(Payments.TO_REFUND, "Ya no debía nada cuando pagó: devuélvelo", now, p.id); return }
        val abono = minOf(owed, p.amount)
        // El cobro en línea ya entró a "Tarjetas por depositar" al aprobarse: el abono no lo cuenta otra vez.
        val number = receivePaymentLocal(Op.ReceiveCreditPayment(l.clientId, null, abono, PaymentMethods.CARD,
            "Enlace de pago" + (if (op.card.isNotBlank()) " · ${op.card}" else ""), "", "Enlace de pago"), now, bank = false)
        db.paymentQueries.setCredit(number, if (abono < p.amount) "Abono #$number · pagó ${Money.format(p.amount - abono, sym)} de más: devuélvele la diferencia"
            else "Abono #$number anotado", now, p.id)
    }

    // ---------- Membresías que se cobran solas (Cobros 2 · Parte B) ----------

    /** La membresía de un cobro automático: cliente, plan (producto) y hasta cuándo está pagada. null = ya no existe o está cancelada. */
    data class AutoMember(val clientId: Long, val clientName: String, val phone: String, val productId: Long, val planName: String, val paidUntil: Long, val live: Boolean)

    fun autoMember(kind: String, memberId: Long): AutoMember? = when (kind) {
        Payments.AUTO_WASH -> db.washMemberQueries.byId(memberId).executeAsOneOrNull()?.let { m ->
            AutoMember(m.clientId, m.clientName, m.phone, m.productId, m.planName, m.paidUntil, m.status == WashMembers.ACTIVE && m.monthly == 1L)
        }
        Payments.AUTO_SPA -> db.membershipQueries.byId(memberId).executeAsOneOrNull()?.let { m ->
            val c = db.clientQueries.selectById(m.clientId).executeAsOneOrNull()
            val p = db.productQueries.selectById(m.productId).executeAsOneOrNull()
            AutoMember(m.clientId, c?.name.orEmpty(), c?.phone.orEmpty(), m.productId, p?.name.orEmpty(), m.paidUntil, m.status == Memberships.ACTIVE)
        }
        else -> null
    }

    private fun setAutoPayLocal(op: Op.SetAutoPay, now: Long) {
        val a = db.autoPayQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cobro automático no existe")
        if (op.on) {
            if (a.last4.isBlank() && a.brand.isBlank()) throw RuleException("Primero el cliente tiene que guardar su tarjeta: envíale el enlace")
            val m = autoMember(a.kind, a.memberId)
            if (m?.live != true) throw RuleException("Esa membresía no está activa")
            if (Payments.cardExpired(a.expires, maxOf(now, m.paidUntil))) throw RuleException("La tarjeta guardada vence antes del próximo cobro: envíale el enlace para cambiarla")
            db.autoPayQueries.setActive(1, Payments.AUTO_OK, "", 0, now, a.id)
        } else db.autoPayQueries.setActive(0, Payments.AUTO_OFF, "Lo apagó ${op.user.ifBlank { "el negocio" }}", a.attempts, now, a.id)
    }

    private fun autoPayLinkLocal(op: Op.AutoPayLink, now: Long): Long {
        val m = autoMember(op.kind, op.memberId) ?: throw RuleException("Esa membresía no existe")
        if (!m.live) throw RuleException("Esa membresía no está activa")
        if (op.days !in 1..30) throw RuleException("El enlace vence entre 1 y 30 días")
        val a = db.autoPayQueries.byMember(op.kind, op.memberId).executeAsOneOrNull()
        val id = a?.id ?: run {
            db.autoPayQueries.insert(op.kind, op.memberId, m.clientId, m.clientName, now, now)
            db.autoPayQueries.lastId().executeAsOne().also { tagBranch("autoPay", it) }
        }
        db.autoPayQueries.setLink(op.code, now + op.days * 86_400_000L, m.clientId, m.clientName, now, id)
        return id
    }

    private fun autoPayCardLocal(op: Op.AutoPayCard, now: Long) {
        val a = db.autoPayQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cobro automático no existe")
        // El enlace ya se usó: se cierra (para otra tarjeta, se manda otro).
        db.autoPayQueries.setCard(op.provider, op.brand.take(20), op.last4.take(40), op.expires.take(6), if (Payments.cardExpired(op.expires, now)) 0 else 1,
            op.consentAt, now, now, a.id)
    }

    /** Aparta el intento y crea su cobro (RENEWAL). null = ese intento ya estaba apartado. */
    private fun autoPayChargeLocal(op: Op.AutoPayCharge, now: Long): Long? {
        val a = db.autoPayQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cobro automático no existe")
        val m = autoMember(a.kind, a.memberId) ?: throw RuleException("Esa membresía no existe")
        db.autoPayQueries.claim(a.id, op.dueAt, op.attempt.toLong(), op.orderNumber, op.provider, op.amount, now, now)
        if (db.autoPayQueries.changes().executeAsOne() == 0L) return null
        val chargeId = db.autoPayQueries.chargeByTry(a.id, op.dueAt, op.attempt.toLong()).executeAsOne().id
        val pid = startPaymentLocal(Op.StartPayment(Payments.RENEWAL, op.provider, op.env, op.orderNumber, null, a.memberId, m.clientName, m.phone,
            "Membresía ${m.planName} · cobro automático", op.amount, usd = op.usd, autoPayId = a.id), now)
        db.autoPayQueries.setChargePayment(pid, now, chargeId)
        db.autoPayQueries.setState(a.active, Payments.AUTO_UNSURE, "Cobrando…", a.attempts, op.dueAt, null, now, a.id)
        return chargeId
    }

    /**
     * Anota lo que dijo el banco de un intento. Un intento solo se cierra una vez (aunque dos revisiones lleguen a la vez);
     * una aprobación que llega tarde (después de darlo por fallido) igual vale: el dinero se cobró. Devuelve cómo quedó.
     */
    private fun autoPayResultLocal(op: Op.AutoPayResult, now: Long): String {
        val c = db.autoPayQueries.chargeById(op.chargeId).executeAsOneOrNull() ?: throw RuleException("Ese intento no existe")
        val a = db.autoPayQueries.byId(c.autoPayId).executeAsOneOrNull() ?: throw RuleException("Ese cobro automático no existe")
        val open = c.state == "enviando" || c.state == "sin_respuesta"
        if (op.unsure) {
            if (!open) return c.state
            db.autoPayQueries.setChargeState("sin_respuesta", op.message.ifBlank { "El banco no respondió: se le pregunta antes de volver a cobrar" }.take(160), now, c.id)
            db.autoPayQueries.setState(a.active, Payments.AUTO_UNSURE, "El banco no respondió: se le está preguntando", a.attempts, c.dueAt, null, now, a.id)
            return "sin_respuesta"
        }
        if (op.status == Payments.APPROVED && c.provider == Payments.PRACTICE) {
            // Práctica: no se cobró nada. Queda anotado como práctica, sin venta ni factura, y la membresía no cambia.
            if (!open) return c.state
            db.autoPayQueries.setChargeState("practica", Payments.AUTO_PRACTICE_NOTE, now, c.id)
            c.paymentId?.let {
                paymentResultLocal(Op.SetPaymentResult(it, Payments.APPROVED, op.authCode, op.card, Payments.AUTO_PRACTICE_NOTE, op.ref), now)
                db.paymentQueries.byId(it).executeAsOneOrNull()?.let { p -> autoPayPracticeLocal(p, a, now) }
            }
            return "practica"
        }
        if (op.status == Payments.APPROVED) {
            if (!open && c.state != "fallo") return c.state
            db.autoPayQueries.setChargeState("cobrado", "", now, c.id)
            c.paymentId?.let { paymentResultLocal(Op.SetPaymentResult(it, Payments.APPROVED, op.authCode, op.card, "", op.ref), now) }
            db.autoPayQueries.setState(a.active, Payments.AUTO_PENDING_SALE, "Cobrado: registrando la renovación", 0, c.dueAt, null, now, a.id)
            return "cobrado"
        }
        if (!open) return c.state
        val reason = op.message.ifBlank { "El banco no aprobó el pago" }.take(140)
        db.autoPayQueries.setChargeState("fallo", reason, now, c.id)
        c.paymentId?.let { paymentResultLocal(Op.SetPaymentResult(it, Payments.DECLINED, op.authCode, op.card, reason, op.ref), now) }
        val tries = c.attempt.toInt()
        val due = Time.startOfDay(c.dueAt)
        val next = Payments.AUTO_RETRY_DAYS.getOrNull(tries)?.let { Time.addDays(due, it) }
        if (next == null) db.autoPayQueries.setState(0, Payments.AUTO_OFF, "No se pudo cobrar ${Payments.AUTO_RETRY_DAYS.size} veces: $reason", tries.toLong(), c.dueAt, null, now, a.id)
        else db.autoPayQueries.setState(a.active, Payments.AUTO_FAILED, reason, tries.toLong(), c.dueAt, next, now, a.id)
        return "fallo"
    }

    /**
     * La renovación de un cobro en línea aprobado: la misma venta que hace la caja con el plan (lavadero: con la membresía;
     * masajes: el plan con el cliente), pagada con ese cobro, con su comprobante si el negocio factura. No pasa por la caja
     * (el dinero entró a la cuenta del banco o de PayPal). Si ya se registró, devuelve la misma venta.
     * Un cobro de práctica no registra nada: queda anotado como práctica y devuelve 0 (sin venta).
     */
    private fun autoPayRenewLocal(op: Op.AutoPayRenew, now: Long): Long {
        val p = db.paymentQueries.byId(op.paymentId).executeAsOneOrNull() ?: throw RuleException("Ese cobro no existe")
        p.saleId?.let { return it }
        if (p.status != Payments.APPROVED) throw RuleException("Ese cobro no está aprobado")
        val a = p.autoPayId?.let { db.autoPayQueries.byId(it).executeAsOneOrNull() } ?: throw RuleException("Ese cobro no es de una membresía")
        if (p.provider == Payments.PRACTICE) {
            if (p.message != Payments.AUTO_PRACTICE_NOTE) {
                db.paymentQueries.setStatus(Payments.APPROVED, Payments.AUTO_PRACTICE_NOTE, now, p.id)
                autoPayPracticeLocal(p, a, now)
            }
            return 0
        }
        val m = autoMember(a.kind, a.memberId) ?: throw RuleException("Esa membresía ya no existe")
        val plan = db.productQueries.selectById(m.productId).executeAsOneOrNull() ?: throw RuleException("El plan de la membresía ya no existe")
        val base = autoLine(a.kind, plan)
        // Lo cobrado es el total de la venta (con su ITBIS). Si el precio del plan cambió después del cobro, se busca el precio
        // que da justo lo cobrado; si no hay, la venta se registra en la caja con ese cobro en línea.
        val s0 = currentSettings()
        val rate = (plan.taxRate ?: s0.taxRate)
        val line = listOf(base.price, p.amount, Math.round(p.amount / (1 + rate / 100.0)), Math.round(p.amount / (1 + rate / 100.0)) + 1, Math.round(p.amount / (1 + rate / 100.0)) - 1)
            .map { base.copy(price = it) }.firstOrNull { totalsFor(listOf(it), 0, s0).total == p.amount }
            ?: throw RuleException("El precio del plan cambió después del cobro: registra la renovación en la caja con el cobro en línea")
        val sale = Op.RecordSale(
            lines = listOf(line), clientId = m.clientId, clientName = m.clientName, discount = 0, paymentMethod = PaymentMethods.CARD, received = 0,
            quoteId = null, deviceId = Payments.CLOUD_DEVICE, userId = null, userName = "Cobro automático", createdAt = now, allowNoStock = true,
            washPlan = if (a.kind == Payments.AUTO_WASH) WashPlanSale(plan.id, emptyList(), a.memberId) else null, prepaid = listOf(p.id),
        )
        val saleId = withoutCashCheck { insertSale(sale, db.saleQueries.nextNumber().executeAsOne()) }
        db.autoPayQueries.chargeByPayment(p.id).executeAsOneOrNull()?.let { if (it.state != "cobrado") db.autoPayQueries.setChargeState("cobrado", "", now, it.id) }
        db.autoPayQueries.setCharged(now, now, a.id)
        db.saleQueries.selectById(saleId).executeAsOneOrNull()?.let { s ->
            db.auditQueries.insert("Membresía renovada sola", "${m.clientName} · ${m.planName} · ${Money.format(s.total, currentSettings().currencySymbol)} · ${p.card.ifBlank { Payments.providerName(p.provider) }} · venta #${s.number}".take(400),
                "Cobro automático", "Nube", now)
        }
        return saleId
    }

    /**
     * Un cobro de práctica aprobado (solo o en la página del enlace): la membresía dice que fue de práctica y queda en la actividad.
     * No hay venta, ni comprobante, ni dinero, y la membresía no se extiende (igual que la práctica del plan de Vitrina POS).
     */
    private fun autoPayPracticeLocal(p: com.vitrinapos.db.Payment, a: com.vitrinapos.db.AutoPay, now: Long) {
        val m = autoMember(a.kind, a.memberId)
        db.autoPayQueries.setState(a.active, Payments.AUTO_PRACTICE, Payments.AUTO_PRACTICE_NOTE + " · la membresía no cambió", 0, m?.paidUntil ?: a.dueAt, null, now, a.id)
        db.auditQueries.insert("Cobro de práctica de una membresía", listOfNotNull(m?.clientName ?: a.clientName, m?.planName,
            Money.format(p.amount, currentSettings().currencySymbol), p.card.ifBlank { null }, "no se registró venta ni factura").filter { it.isNotBlank() }.joinToString(" · ").take(400),
            "Cobro automático", "Nube", now)
    }

    /** La línea del plan como la pone la caja al renovar. */
    private fun autoLine(kind: String, plan: com.vitrinapos.db.Product) =
        CartLine.of(plan).let { if (kind == Payments.AUTO_WASH) it.copy(trackStock = false, service = true) else it }

    /** Lo que se cobra al renovar una membresía: el total del plan hoy (con su ITBIS), como en la caja. null = el plan ya no existe. */
    fun autoAmount(kind: String, productId: Long): Long? {
        val plan = db.productQueries.selectById(productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: return null
        return totalsFor(listOf(autoLine(kind, plan)), 0, currentSettings()).total
    }

    /** Las ventas que registra la nube sola (renovaciones pagadas en línea) no pasan por la caja: no se pide caja abierta. */
    private var skipCashCheck = false
    private fun <T> withoutCashCheck(block: () -> T): T { skipCashCheck = true; try { return block() } finally { skipCashCheck = false } }

    private fun releaseHold(bookingId: Long, appointmentId: Long?, now: Long) {
        db.bookingQueries.setStatus(BookingStatus.CANCELLED, "Sin pago", now, bookingId)
        appointmentId?.let { db.agendaQueries.setStatus(AppointmentStatus.CANCELLED, now, it) }
    }

    private fun expirePaymentsLocal(before: Long, now: Long) {
        db.paymentQueries.stale(before).executeAsList().forEach { p ->
            db.paymentQueries.setStatus(Payments.EXPIRED, "El cliente no terminó de pagar", now, p.id)
            p.bookingId?.let { db.bookingQueries.byId(it).executeAsOneOrNull() }?.takeIf { it.status == BookingStatus.HOLD }?.let { b ->
                // Si otro intento de la misma reserva sigue abierto, la hora no se suelta todavía.
                val open = db.paymentQueries.byBooking(b.id).executeAsList().any { it.id != p.id && it.status == Payments.PENDING && it.createdAt >= before }
                if (!open) releaseHold(b.id, b.appointmentId, now)
            }
        }
    }

    private fun refundPaymentLocal(op: Op.RefundPayment, now: Long) {
        val p = db.paymentQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cobro no existe")
        if (p.status !in setOf(Payments.APPROVED, Payments.TO_REFUND)) throw RuleException("Ese cobro no se puede devolver")
        if (p.saleId != null) throw RuleException("Ese depósito ya se usó en una venta: anula la venta primero")
        p.creditNumber?.let { n -> if (db.creditQueries.byNumber(n).executeAsList().any { it.status == CreditStatus.OK }) throw RuleException("Ese pago se anotó como el abono #$n: anula el recibo primero") }
        db.paymentQueries.setRefunded(now, op.note.trim().take(160).ifBlank { "Devuelto" }, now, p.id)
        if (p.provider != Payments.PRACTICE) addBankMove(cardsAccount(now).id, -p.amount, Banks.REFUND, Banks.OK, null, null, null, "",
            listOf("Devolución de cobro en línea", p.clientName).filter { it.isNotBlank() }.joinToString(" · ").take(160), "", op.user, now)
        p.bookingId?.let { db.bookingQueries.byId(it).executeAsOneOrNull() }?.let { db.bookingQueries.setPaid((it.paid - p.amount).coerceAtLeast(0), now, it.id) }
    }

    /** Al cancelar una reserva pagada: si fue a tiempo (o la canceló el negocio) el depósito queda por devolver. */
    private fun depositOnCancel(b: com.vitrinapos.db.Booking, byClient: Boolean, now: Long) {
        val onTime = !byClient || b.startAt - now >= Bookings.conf(currentSettings(), b.kind).cancelHours * 3_600_000L
        db.paymentQueries.byBooking(b.id).executeAsList().filter { it.status == Payments.APPROVED && it.saleId == null }.forEach { p ->
            if (onTime) db.paymentQueries.setStatus(Payments.TO_REFUND, if (byClient) "Canceló a tiempo" else "El negocio canceló la reserva", now, p.id)
            else db.paymentQueries.setStatus(Payments.APPROVED, "Canceló tarde: el depósito no se devuelve", now, p.id)
        }
    }

    private fun setBookingStatusLocal(op: Op.SetBookingStatus, now: Long) {
        val b = db.bookingQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La reserva no existe")
        if (op.status !in setOf(BookingStatus.CONFIRMED, BookingStatus.CANCELLED, BookingStatus.NO_SHOW)) throw RuleException("Estado no válido")
        if (b.status !in BookingStatus.live && !(op.status == BookingStatus.NO_SHOW && b.status == BookingStatus.NO_SHOW))
            throw RuleException("Esa reserva ya ${when (b.status) { BookingStatus.CANCELLED -> "se canceló"; BookingStatus.ARRIVED -> "llegó"; else -> "se cerró" }}")
        if (b.status == BookingStatus.HOLD && op.status == BookingStatus.CONFIRMED && op.by == "Cliente") throw RuleException("Esa reserva está esperando el pago")
        db.bookingQueries.setStatus(op.status, if (op.status == BookingStatus.CANCELLED) op.by.ifBlank { op.user }.take(40) else "", now, b.id)
        if (op.status == BookingStatus.CANCELLED) {
            depositOnCancel(b, op.by == "Cliente", now)
            // Un pago que estaba a medias ya no sirve.
            db.paymentQueries.byBooking(b.id).executeAsList().filter { it.status == Payments.PENDING }
                .forEach { db.paymentQueries.setStatus(Payments.EXPIRED, "La reserva se canceló", now, it.id) }
        }
        b.appointmentId?.let { a ->
            val st = when (op.status) { BookingStatus.CONFIRMED -> AppointmentStatus.CONFIRMED; BookingStatus.CANCELLED -> AppointmentStatus.CANCELLED; else -> AppointmentStatus.NO_SHOW }
            db.agendaQueries.byId(a).executeAsOneOrNull()?.takeIf { it.status != AppointmentStatus.DONE }?.let { db.agendaQueries.setStatus(st, now, a) }
        }
    }

    private fun moveBookingLocal(op: Op.MoveBooking, now: Long) {
        val b = db.bookingQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La reserva no existe")
        if (b.status !in BookingStatus.live) throw RuleException("Esa reserva ya no se puede cambiar")
        if (op.byClient) {
            checkWebTime(b.kind, op.startAt, b.minutes.toInt(), now)
            if (b.startAt < now) throw RuleException("La hora de la reserva ya pasó")
        }
        if (b.kind == BookingKind.WASH && op.byClient && !washRoom(op.startAt, b.id)) throw RuleException("Esa hora se llenó: elige otra")
        b.appointmentId?.let { a ->
            val ap = db.agendaQueries.byId(a).executeAsOneOrNull() ?: return@let
            val (who, room) = spaAssign(op.startAt, b.minutes.toInt(), if (op.byClient) b.therapist else ap.therapist, a)
                ?: spaAssign(op.startAt, b.minutes.toInt(), "", a) ?: throw RuleException("Esa hora se llenó: elige otra")
            db.agendaQueries.update(ap.clientId, ap.clientName, ap.phone, ap.productId, ap.service, ap.packageId, who, room, op.startAt, ap.minutes, ap.note, ap.price, now, a)
        }
        // Si el cliente la cambia y el negocio confirma cada reserva, vuelve a esperar la confirmación.
        val status = if (op.byClient && Bookings.conf(currentSettings(), b.kind).confirm) BookingStatus.NEW else b.status
        db.bookingQueries.move(op.startAt, status, now, b.id)
    }

    private fun arriveBookingLocal(op: Op.ArriveBooking, now: Long): Long {
        val b = db.bookingQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La reserva no existe")
        if (b.status == BookingStatus.ARRIVED) return b.washTicketId ?: b.appointmentId ?: 0
        if (b.status !in BookingStatus.live) throw RuleException("Esa reserva ${if (b.status == BookingStatus.CANCELLED) "se canceló" else "ya se cerró"}")
        return if (b.kind == BookingKind.WASH) {
            val items = WashItems.parse(b.items)
            val id = saveWashLocal(Op.SaveWashTicket(null, b.plate, b.vehicleType.ifBlank { VehicleType.CARRO.name }, "", "", null, b.clientName, b.phone, items,
                b.note, reservation = b.code, user = op.user), now)
            db.bookingQueries.setTicket(id, now, b.id)
            id
        } else {
            b.appointmentId?.let { a -> db.agendaQueries.byId(a).executeAsOneOrNull()?.takeIf { it.status in setOf(AppointmentStatus.PENDING, AppointmentStatus.CONFIRMED) }
                ?.let { db.agendaQueries.setStatus(AppointmentStatus.ARRIVED, now, a) } }
            db.bookingQueries.setStatus(BookingStatus.ARRIVED, "", now, b.id)
            b.appointmentId ?: 0
        }
    }

    /**
     * Para qué se usó ya un producto: ventas, compras, cotizaciones, traslados, conteos, IMEI, lotes o movimientos del
     * kardex (null = para nada). La existencia inicial y lo que entró o se ajustó en Escanear y crear no cuentan.
     */
    fun productUse(id: Long): String? {
        fun any(sql: String): Boolean = driver.executeQuery(null, sql, { c -> QueryResult.Value(c.next().value) }, 1) { bindLong(0, id) }.value
        if (any("SELECT 1 FROM saleItem WHERE productId = ? LIMIT 1")) return "Ya tiene ventas"
        if (any("SELECT 1 FROM purchaseItem WHERE productId = ? LIMIT 1")) return "Ya está en una compra"
        if (any("SELECT 1 FROM quoteItem WHERE productId = ? LIMIT 1")) return "Ya está en una cotización"
        for (t in listOf("saleReturnItem", "transferItem", "stockCountItem", "productUnit", "productLot"))
            if (any("SELECT 1 FROM $t WHERE productId = ? LIMIT 1")) return "Ya tiene movimientos"
        if (any("SELECT 1 FROM stockMove WHERE productId = ? AND type <> '${MoveType.INITIAL}' AND note NOT LIKE '${ScanCreate.NOTE}%' LIMIT 1")) return "Ya tiene movimientos"
        return null
    }

    /** Quita un producto recién creado que no se usó: su existencia sale con un ajuste (el kardex cuadra) y se borra. */
    private fun deleteUnusedLocal(op: Op.DeleteProduct, now: Long) {
        val p = db.productQueries.selectById(op.id).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: return
        productUse(p.id)?.let { throw RuleException("$it: no se puede borrar") }
        if (p.trackStock == 1L) {
            val rows = db.branchQueries.rowsOfProduct(p.id).executeAsList()
            val here = if (rows.isEmpty()) listOf(MAIN_BRANCH to p.stock) else rows.map { it.branchId to it.qty }
            for ((b, q) in here) if (q != 0.0) { addStockAt(p.id, -q, now, b); logMove(p.id, MoveType.ADJUST, -q, ScanCreate.REMOVED, now, op.user, branch = b) }
        }
        db.productQueries.deactivate(now, p.id)
    }

    /** Deshace una importación: los productos nuevos se quitan y los cambiados vuelven a como estaban (la existencia, restando lo que se sumó). */
    /**
     * Crear o cambiar una categoría. Una nueva con el nombre de una que ya existe (sin mirar mayúsculas, tildes ni espacios)
     * no se repite: devuelve la que hay (así no quedan dos "Bebidas" por tocar Guardar dos veces o crearla otra vez).
     * Cambiarle el nombre a uno que ya tiene otra no se permite.
     */
    private fun saveCategoryLocal(op: Op.SaveCategory): Long {
        val name = op.name.trim()
        val same = Categories.findSame(db.categoryQueries.selectAll().executeAsList(), name, exceptId = op.id)
        if (op.id == null) {
            if (same != null) return same.id
            db.categoryQueries.insert(name, op.color)
            return db.categoryQueries.lastId().executeAsOne()
        }
        if (same != null) throw RuleException("Ya hay una categoría que se llama ${same.name}")
        db.categoryQueries.update(name, op.color, op.id)
        return op.id
    }

    private fun deleteCategoryLocal(op: Op.DeleteCategory) {
        if (op.onlyIfEmpty) {
            // Limpieza de repetidas: se revisa otra vez aquí (otro equipo pudo ponerle productos mientras tanto).
            val all = db.categoryQueries.selectAll().executeAsList()
            val c = all.firstOrNull { it.id == op.id } ?: return
            if (all.none { it.id != c.id && Categories.key(it.name) == Categories.key(c.name) }) return
            if (db.productQueries.selectActive().executeAsList().any { it.categoryId == c.id }) return
        }
        db.categoryQueries.clearFromProducts(op.id)
        db.categoryQueries.delete(op.id)
    }

    private fun undoImportLocal(op: Op.UndoImport, now: Long) {
        val parts = db.importLogQueries.byBatch(op.batch).executeAsList()
        val first = parts.firstOrNull() ?: throw RuleException("Esa importación no existe")
        if (first.status != "OK") throw RuleException("Esa importación ya se deshizo")
        if (now - first.createdAt > ProductImport.UNDO_MS) throw RuleException("Ya pasaron 24 horas: esa importación no se puede deshacer")
        val note = "Se deshizo la importación ${first.fileName}".trim()
        for (part in parts.reversed()) {
            val list = runCatching { Op.json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(ImportUndo.serializer()), part.undo) }.getOrDefault(emptyList())
            for (u in list.reversed()) {
                val p = db.productQueries.selectById(u.id).executeAsOneOrNull() ?: continue
                if (u.created) {
                    val here = stockAt(p.id)
                    if (here != 0.0 && p.trackStock == 1L) { addStockAt(p.id, -here, now); logMove(p.id, MoveType.ADJUST, -here, note, now, op.user) }
                    db.productQueries.deactivate(now, p.id)
                } else {
                    db.productQueries.update(u.name, p.code, u.categoryId, p.supplierId, u.cost, u.price, u.minStock, u.unit ?: p.unit, p.taxable, p.trackStock, p.imagePath, p.description, now, p.id)
                    u.scaleCode?.let { c -> db.productQueries.setScale(c, p.shelfDays, p.id) }
                    // Vuelve a venderse por unidad: sin número de báscula (como en su ficha), aunque se le haya puesto después.
                    if (u.scaleCode == null && u.unit != null && !Scale.isWeight(u.unit) && p.scaleCode.isNotBlank()) db.productQueries.setScale("", p.shelfDays, p.id)
                    u.weighQuick?.let { q -> db.productQueries.setWeigh(p.weighTare, p.weighMin, q, p.id) }
                    u.wholesaleMode?.let { m -> db.productQueries.setWholesale(m, u.wholesalePrice, u.wholesaleMin, p.id) }
                    u.packs?.let { v -> db.productQueries.setPacks(v, p.id) }
                    u.taxable?.let { t -> db.productQueries.setTax(t, u.taxRate, now, p.id) }
                    if (u.areaChanged) db.areaQueries.setProductArea(u.areaId, now, p.id)
                    if (u.stockDelta != 0.0) { addStockAt(p.id, -u.stockDelta, now); logMove(p.id, MoveType.ADJUST, -u.stockDelta, note, now, op.user) }
                }
            }
        }
        db.importLogQueries.setStatus("UNDONE", op.batch)
    }

    private fun mergeLocal(op: Op.MergeProducts, now: Long) {
        val keep = db.productQueries.selectById(op.keepId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("El producto no existe")
        val others = op.mergeIds.distinct().filter { it != keep.id }.mapNotNull { db.productQueries.selectById(it).executeAsOneOrNull()?.takeIf { p -> p.active == 1L } }
        if (others.isEmpty()) throw RuleException("Elige qué productos se unen")
        if (others.any { it.serialized != keep.serialized }) throw RuleException("No se puede unir un producto con IMEI con uno sin IMEI")
        val all = listOf(keep) + others
        val units = all.sumOf { it.stock.coerceAtLeast(0.0) }
        val cost = if (units > 0) (all.sumOf { it.stock.coerceAtLeast(0.0) * it.cost } / units).roundToLong() else keep.cost
        // Existencias por sucursal: las de los que se unen pasan al que queda.
        val byBranch = HashMap<Long, Double>()
        for (x in all) {
            val rows = db.branchQueries.rowsOfProduct(x.id).executeAsList()
            if (rows.isEmpty()) byBranch.merge(MAIN_BRANCH, x.stock, Double::plus) else rows.forEach { byBranch.merge(it.branchId, it.qty, Double::plus) }
        }
        all.forEach { db.branchQueries.deleteOfProduct(it.id) }
        byBranch.forEach { (b, q) -> db.branchQueries.ensureRow("${keep.id}:$b", keep.id, b, q) }
        for (o in others) {
            for (t in listOf("saleItem", "stockMove", "purchaseItem", "productUnit", "quoteItem", "stockCountItem", "saleReturnItem")) {
                driver.execute(null, "UPDATE $t SET productId = ? WHERE productId = ?", 2) { bindLong(0, keep.id); bindLong(1, o.id) }
            }
            // Carnicería: los despieces de la pieza que se une pasan al que queda ("Como la última vez").
            driver.execute(null, "UPDATE breakdown SET pieceId = ? WHERE pieceId = ?", 2) { bindLong(0, keep.id); bindLong(1, o.id) }
            // Lo que se recordaba de los suplidores (61) pasa al que queda.
            db.supplierItemQueries.moveProduct(keep.id, o.id)
            db.productQueries.deactivate(now, o.id)
        }
        val codes = (keep.altCodes.split(',') + others.flatMap { it.altCodes.split(',') + it.code })
            .map { it.trim() }.filter { it.isNotBlank() && !it.equals(keep.code, true) }.distinct()
        db.productQueries.setAltCodes(codes.joinToString(","), keep.id)
        db.productQueries.setStock(all.sumOf { it.stock }, now, keep.id)
        db.productQueries.setCost(cost, now, keep.id)
        if (keep.trackStock == 0L && others.any { it.trackStock == 1L })
            driver.execute(null, "UPDATE product SET trackStock = 1 WHERE id = ?", 1) { bindLong(0, keep.id) }
        op.name.trim().takeIf { it.isNotBlank() && it != keep.name }?.let { n ->
            driver.execute(null, "UPDATE product SET name = ? WHERE id = ?", 2) { bindString(0, n); bindLong(1, keep.id) }
        }
        // El kardex queda con el saldo acumulado de todos los movimientos unidos.
        val bal = HashMap<Long, Double>()
        db.stockMoveQueries.kardex(keep.id, 0, Long.MAX_VALUE).executeAsList().forEach { m ->
            val b = bal.merge(m.branchId, m.qty, Double::plus)!!
            driver.execute(null, "UPDATE stockMove SET balance = ? WHERE id = ?", 2) { bindDouble(0, b); bindLong(1, m.id) }
        }
        logMove(keep.id, MoveType.ADJUST, 0.0, "Unido con " + others.joinToString(", ") { it.fullName }, now, "")
    }

    /** Qué se anota en la actividad para cada operación (null = nada). Se llama antes de aplicarla. */
    private fun describe(op: Op): Pair<String, String>? {
        val sym = currentSettings().currencySymbol
        fun m(c: Long) = Money.format(c, sym)
        fun prod(id: Long) = db.productQueries.selectById(id).executeAsOneOrNull()
        fun join(vararg p: String?) = p.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
        return when (op) {
            is Op.SaveProduct -> {
                val d = op.draft
                val old = d.id?.let { prod(it) }
                when {
                    old == null -> "Creó un producto" to join(d.name.trim(), m(d.price), d.offer?.takeIf { it.price > 0 }?.let { "oferta ${m(it.price)}" },
                        d.discount?.takeIf { it.pct > 0 }?.let { "descuento ${it.pct} %" })
                    old.price != d.price && old.cost != d.cost -> "Cambió precio y costo" to "${old.fullName}: precio ${m(old.price)} → ${m(d.price)}, costo ${m(old.cost)} → ${m(d.cost)}"
                    old.price != d.price -> "Cambió el precio" to "${old.fullName}: ${m(old.price)} → ${m(d.price)}"
                    old.cost != d.cost -> "Cambió el costo" to "${old.fullName}: ${m(old.cost)} → ${m(d.cost)}"
                    old.name != d.name.trim() -> "Cambió el nombre" to "${old.name} → ${d.name.trim()}"
                    d.offer != null && (d.offer.price != old.offerPrice || (d.offer.price > 0 && d.offer.until.trim() != old.offerUntil)) ->
                        if (d.offer.price > 0) "Puso una oferta" to join(old.fullName, "${m(old.price)} → ${m(d.offer.price)}",
                            Offers.day(d.offer.until)?.let { "hasta el ${Offers.dayText(it)}" } ?: "sin fecha")
                        else if ((d.discount?.pct ?: 0) > 0) "Puso un descuento" to join(old.fullName, "${d.discount!!.pct} %: ${m(old.price)} → ${m(Offers.discounted(d.price, d.discount.pct))}",
                            Offers.day(d.discount.until)?.let { "hasta el ${Offers.dayText(it)}" } ?: "sin fecha", "quitó la oferta")
                        else "Quitó la oferta" to old.fullName
                    d.discount != null && (d.discount.pct.toLong() != old.discountPct || (d.discount.pct > 0 && d.discount.until.trim() != old.discountUntil)) ->
                        if (d.discount.pct > 0) "Puso un descuento" to join(old.fullName, "${d.discount.pct} %: ${m(old.price)} → ${m(Offers.discounted(d.price, d.discount.pct))}",
                            Offers.day(d.discount.until)?.let { "hasta el ${Offers.dayText(it)}" } ?: "sin fecha")
                        else "Quitó el descuento" to old.fullName
                    d.wholesale != null && (d.wholesale.mode.toLong() != old.wholesaleMode || (d.wholesale.mode == Wholesale.FIXED && d.wholesale.price != old.wholesalePrice) ||
                        d.wholesale.min != old.wholesaleMin) -> "Cambió el precio por mayor" to join(old.fullName, when (d.wholesale.mode) {
                            Wholesale.FIXED -> "precio fijo ${m(d.wholesale.price)}"; Wholesale.NONE -> "no se vende por mayor"; else -> "con el % general"
                        }, d.wholesale.min.takeIf { it > 0 }?.let { "desde ${it.fmtQty()}" })
                    else -> null
                }
            }
            is Op.SetProductsWholesale -> {
                val n = op.ids.distinct().size
                "Puso precio por mayor" to join("$n ${if (n == 1) "producto" else "productos"}", when (op.mode) {
                    Wholesale.FIXED -> "precio fijo ${m(op.price)}"; Wholesale.NONE -> "no se venden por mayor"; else -> "con el % general"
                }, op.min?.let { if (it > 0) "desde ${it.fmtQty()}" else "sin cantidad mínima" })
            }
            is Op.DeleteProduct -> prod(op.id)?.let { "Borró un producto" to it.fullName }
            is Op.AddProductCode -> prod(op.productId)?.let { "Le puso un código" to "${it.fullName}${if (op.packQty > 0) " · ${op.packName.trim()} (${op.packQty.fmtQty()})" else ""}: ${op.code.trim()}" }
            is Op.MarkScaleSent -> (if (op.replace) "Reemplazó todo en la báscula" else "Envió productos a la báscula") to "${op.items.size} ${if (op.items.size == 1) "producto" else "productos"}" +
                (op.items.singleOrNull()?.let { ": ${it.name} ${m(it.price)}" } ?: "")
            is Op.ImportScaleItems -> "Trajo productos de la báscula" to join(
                op.items.count { it.productId == null }.takeIf { it > 0 }?.let { "$it ${if (it == 1) "nuevo" else "nuevos"}" },
                op.items.count { it.setName }.takeIf { it > 0 }?.let { "$it ${if (it == 1) "nombre" else "nombres"}" },
                op.items.count { it.setPrice }.takeIf { it > 0 }?.let { "$it ${if (it == 1) "precio" else "precios"}" },
                op.items.count { it.setDays }.takeIf { it > 0 }?.let { "$it con otros días" },
                op.items.count { it.setCode }.takeIf { it > 0 }?.let { "$it ${if (it == 1) "unido" else "unidos"} con otro número" },
            ).ifBlank { "${op.items.size} productos" }
            is Op.SetScaleCodes -> "Les puso número de báscula" to "${op.items.size} ${if (op.items.size == 1) "producto" else "productos"}: " +
                ImportWeighed.numbersText(op.items.map { it.code })
            is Op.SetProductPhotos -> "Puso fotos" to "${op.photos.size} ${if (op.photos.size == 1) "producto" else "productos"} (Catálogo listo)"
            is Op.SetProductPrices -> "Puso precios" to "${op.prices.size} ${if (op.prices.size == 1) "producto" else "productos"}" + (op.prices.singleOrNull()?.let { c -> prod(c.id)?.let { ": ${it.fullName} ${m(it.price)} → ${m(c.price)}" } } ?: "")
            is Op.EditProductsBatch -> {
                val n = op.items.size
                fun c(k: Int, one: String, many: String) = if (k == 0) null else "$k ${if (k == 1) one else many}"
                "Editó en hoja" to join("$n ${if (n == 1) "producto" else "productos"}",
                    listOfNotNull(c(op.items.count { it.price != null }, "precio", "precios"), c(op.items.count { it.cost != null }, "costo", "costos"),
                        c(op.items.count { it.stock != null }, "existencia", "existencias")).joinToString(", ").ifBlank { null },
                    op.items.singleOrNull()?.let { ch -> prod(ch.id)?.let { p -> ch.price?.let { "${p.fullName}: ${m(p.price)} → ${m(it)}" } ?: p.fullName } },
                    if (op.items.any { it.stock != null }) "motivo: ${op.reason}" else null)
            }
            is Op.SetProductsDiscount -> {
                val plan = Offers.plan(op.ids.distinct().mapNotNull { prod(it)?.takeIf { p -> p.active == 1L } }, op.pct)
                fun n(k: Int) = "$k ${if (k == 1) "producto" else "productos"}"
                if (op.pct > 0) "Puso descuento" to join("${op.pct} % a ${n(plan.apply.size)}", Offers.day(op.until)?.let { "hasta el ${Offers.dayText(it)}" } ?: "sin fecha",
                    plan.withOffer.size.takeIf { it > 0 }?.let { "quitó $it ${if (it == 1) "oferta" else "ofertas"}" },
                    plan.belowCost.takeIf { it.isNotEmpty() }?.let { b -> "no a ${b.joinToString(", ") { it.fullName }} (debajo del costo)" })
                else "Quitó el descuento" to n(plan.apply.size)
            }
            is Op.SetProductsNoReorder -> SuperReports.describe(op) { prod(it)?.fullName }
            is Op.SetProductsTax -> "Cambió el ITBIS" to "${op.ids.size} productos a ${if (op.taxable) Itbis.label(op.rate ?: currentSettings().taxRate) else "Exento"}"
            is Op.AdjustStock -> prod(op.productId)?.let { "Ajustó existencias" to join("${it.fullName}: ${it.stock.fmtQty()} → ${op.newStock.fmtQty()}", op.note) }
            is Op.VoidSale -> db.saleQueries.selectById(op.saleId).executeAsOneOrNull()?.let { sale ->
                val order = (sale.orderId?.let { db.saleOrderQueries.byId(it).executeAsOneOrNull() } ?: db.saleOrderQueries.bySale(sale.id).executeAsOneOrNull())
                    ?.takeIf { (it.saleId == null || it.saleId == sale.id) && (it.status == OrderStatus.PAID || it.status == OrderStatus.DELIVERED) }
                "Anuló la venta #${sale.number}" to join(m(sale.total), op.reason, order?.let { "pedido ${it.number} anulado" })
            }
            is Op.ReturnSale -> db.saleQueries.selectById(op.saleId).executeAsOneOrNull()?.let {
                "Devolución de la venta #${it.number}" to join(op.refundMethod, op.reason, op.authorizedBy.takeIf { a -> a.isNotBlank() && a != op.user }?.let { a -> "autorizó $a" })
            }
            // Taller (65): la pieza sale del inventario con la orden; si vuelve o se daña, también queda.
            is Op.AddRepairLine -> prod(op.productId)?.let { p ->
                val code = db.repairQueries.selectById(op.repairId).executeAsOneOrNull()?.code
                (if (p.isService == 1L) "Agregó un servicio a una orden" else "Usó una pieza en el taller") to
                    join(code, "${op.qty.fmtQty()} ${p.fullName}", if (op.free) "sin cobrar" else m(Math.round(op.qty * op.price)))
            }
            is Op.RemoveRepairLine -> db.repairQueries.lineById(op.id).executeAsOneOrNull()?.let { l ->
                val code = db.repairQueries.selectById(l.repairId).executeAsOneOrNull()?.code
                when {
                    l.kind != RepairLines.PART -> "Quitó un servicio de una orden" to join(code, l.name)
                    op.back -> "Devolvió una pieza del taller al inventario" to join(code, "${l.qty.fmtQty()} ${l.name}")
                    else -> "Pieza dañada en el taller (merma)" to join(code, "${l.qty.fmtQty()} ${l.name}", m(Math.round(l.qty * l.cost)))
                }
            }
            // Taller: el abono que ya estaba en la caja queda en la actividad (quién y qué día lo dejó el cliente).
            is Op.AddRepairDeposit -> db.repairQueries.selectById(op.repairId).executeAsOneOrNull()?.let { r ->
                "Registró un abono del taller" to join(r.code, m(op.amount), if (op.method == PaymentMethods.IN_DRAWER) "ya estaba en la caja" + (op.leftOn?.let { d -> runCatching { ", lo dejó el ${RepairDeposits.dmy(LocalDate.parse(d))}" }.getOrNull() } ?: "") else op.method)
            }
            is Op.SaveRepair -> if (op.draft.id == null && op.draft.deposit > 0 && op.depositMethod == PaymentMethods.IN_DRAWER)
                "Recibió un equipo con un abono que ya estaba en la caja" to join(op.draft.clientName.trim(), m(op.draft.deposit),
                    op.depositLeftOn?.let { d -> runCatching { "lo dejó el ${RepairDeposits.dmy(LocalDate.parse(d))}" }.getOrNull() })
            else null
            is Op.StockLoss -> prod(op.productId)?.let {
                "Registró una merma" to join("${op.qty.fmtQty()} ${it.fullName}", op.reason, m((op.qty * it.cost).roundToLong()), op.authorizedBy.takeIf { a -> a.isNotBlank() && a != op.user }?.let { a -> "autorizó $a" })
            }
            is Op.ApplyCount -> "Aplicó un conteo físico" to "${op.lines.size} productos"
            is Op.BreakDown -> prod(op.pieceId)?.let { "Despiezó ${it.fullName}" to join("${Scale.round3(op.weight).fmtQty()} ${Scale.norm(it.unit)}", "${op.cuts.count { c -> c.qty > 0 }} cortes") }
            is Op.SavePurchase -> "Registró una compra" to join(op.supplierName, op.ncf, "${op.lines.size} productos")
            is Op.SavePurchaseOrder -> (if (op.id == null) "Guardó un pedido por recibir" else "Cambió un pedido por recibir") to
                join(op.supplierName.ifBlank { SupplierOrders.NO_SUPPLIER }, "${op.lines.size} ${if (op.lines.size == 1) "producto" else "productos"}")
            is Op.DeletePurchaseOrder -> db.purchaseOrderQueries.byId(op.id).executeAsOneOrNull()?.let { "Quitó un pedido por recibir" to it.supplierName.ifBlank { SupplierOrders.NO_SUPPLIER } }
            is Op.SaveReceiving, is Op.ReceiveGoods -> describeReceiving(op)
            is Op.VoidPurchase -> db.inventoryQueries.purchaseById(op.id).executeAsOneOrNull()?.let { "Anuló la compra #${it.number}" to join(m(it.total), op.reason) }
            is Op.EnterEcfGoods -> db.ecfReceivedQueries.byId(op.ecfId).executeAsOneOrNull()?.let { r ->
                "Entró mercancía desde una factura" to join(r.issuerName.ifBlank { r.issuerRnc }, r.encf, "${op.lines.count { !it.skip }} productos",
                    "${op.lines.count { it.newProduct != null }} nuevos".takeIf { op.lines.any { it.newProduct != null } })
            }
            is Op.UndoEcfGoods -> db.ecfReceivedQueries.byId(op.ecfId).executeAsOneOrNull()?.let { "Deshizo la mercancía de una factura" to join(it.issuerName, it.encf) }
            is Op.MarkEcfExpense -> db.ecfReceivedQueries.byId(op.ecfId).executeAsOneOrNull()?.let {
                (if (op.undo) "Quitó la marca de gasto de una factura" else "Marcó una factura como gasto") to join(it.issuerName, it.encf, op.category.takeIf { !op.undo })
            }
            is Op.OpenCash -> "Abrió la caja" to m(op.amount)
            is Op.CloseCash -> db.cashSessionQueries.selectById(op.sessionId).executeAsOneOrNull()?.let {
                val diff = op.counted - expectedCashSync(it)
                "Cerró la caja" to join("contado ${m(op.counted)}", if (diff == 0L) "cuadra" else if (diff > 0) "sobran ${m(diff)}" else "faltan ${m(-diff)}",
                    op.authorizedBy.takeIf { a -> a.isNotBlank() && a != op.user }?.let { a -> "autorizó $a" })
            }
            is Op.CashMove -> "${CashMoveType.label(op.kind)} de caja" to join(m(op.amount), op.note, if (op.ecf43) "con E43" else "")
            // Conteo de prueba: no mueve dinero; queda en la actividad cómo iba la caja a esa hora.
            is Op.CashCount -> db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()?.let {
                val diff = op.counted - expectedCashSync(it)
                "Anotó un conteo de la caja (sin cerrar)" to join("contó ${m(op.counted)}", if (diff == 0L) "cuadraba" else if (diff > 0) "sobraban ${m(diff)}" else "faltaban ${m(-diff)}", op.note)
            }
            is Op.WashMemberCard -> "Carnet de socio" to ""
            is Op.MarkWashReminded -> "Aviso de renovación" to ""
            is Op.IssuePurchaseEcf -> "Comprobante de compras (E41)" to join(op.name, m(op.lines.sumOf { it.amount }))
            is Op.IssueDebitNote -> "Nota de débito" to join(op.concept, m(op.amount))
            is Op.SetUserPermissions -> db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.let { "Cambió permisos" to it.name }
            is Op.ClockPunch -> db.appUserQueries.selectById(op.userId).executeAsOneOrNull()?.let { "Ponchó: ${Attendance.label(op.kind).lowercase()}" to it.name }
            is Op.KioskPunch -> Ponchador.describe(this, op)
            is Op.SetExpenseCategory -> null
            is Op.PayGovernment -> "Pagó ${Gov.short(op.kind)}" to "${Gov.periodName(op.period)} · " + Money.format(op.amount + op.surcharge, currentSettings().currencySymbol)
            is Op.VoidGovPayment -> "Anuló un pago a la TSS o la DGII" to "#${op.id}"
            is Op.SignSeverance -> db.payrollQueries.severanceById(op.id).executeAsOneOrNull()?.let {
                val again = if (op.who == Signature.EMPLOYEE) (it.empSignAt ?: 0L) > 0 else (it.bizSignAt ?: 0L) > 0
                (if (again) "Cambió una firma del recibo de descargo" else "Firmó el recibo de descargo") to "${it.userName} · " + (if (op.who == Signature.EMPLOYEE) "el empleado" else "por el negocio: ${op.signer.ifBlank { op.by }}")
            }
            is Op.PaySeverance -> Severance.decode(op.detail)?.let { "Liquidó a un empleado" to "${it.name} · ${Severances.label(it.reason)} · " + Money.format(it.net, currentSettings().currencySymbol) }
            is Op.PayPayroll -> "Pagó la nómina" to "${Time.date(op.from)} al ${Time.date(op.to - 1)} · " + Money.format(Payroll.decodeLines(op.lines).sumOf { it.net }, currentSettings().currencySymbol)
            is Op.SetPayrollAdjust -> db.appUserQueries.selectById(op.userId).executeAsOneOrNull()?.let { (if (op.kind == Payroll.BONUS) "Bono en la nómina" else "Descuento en la nómina") to "${it.name} · ${Money.format(op.amount, currentSettings().currencySymbol)}" }
            is Op.GiveAdvance -> db.appUserQueries.selectById(op.userId).executeAsOneOrNull()?.let { (if (op.loan) "Dio un préstamo" else "Dio un avance") to "${it.name} · ${Money.format(op.amount, currentSettings().currencySymbol)} en ${op.installments} cuotas" }
            is Op.SaveVacation -> if (op.voidId != null) "Anuló vacaciones" to "#${op.voidId}" else db.appUserQueries.selectById(op.userId).executeAsOneOrNull()?.let { "Vacaciones" to "${it.name} · ${op.fromDay} al ${op.toDay} (${op.days} días)" }
            is Op.ClockFix -> db.appUserQueries.selectById(op.userId).executeAsOneOrNull()?.let { "Corrigió la asistencia" to "${it.name} · ${op.day} · ${op.reason}" }
            is Op.SetUserWork -> db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.let { "Cambió el horario o la comisión" to it.name }
            is Op.MarkCommissionPaid -> "Pagó comisión" to "${op.name} · ${Money.format(op.amount, currentSettings().currencySymbol)}"
            // Sin los datos personales en la actividad: solo quién.
            is Op.SetUserProfile -> db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.let { "Cambió la ficha de un usuario" to it.name }
            is Op.HrOp -> HrBook.describe(this, op)
            is Op.DebtOp -> Debts.describe(this, op)
            is Op.EnvaseOp -> Envases.describe(this, op)
            is Op.FiadoOp -> describeFiado(op)
            is Op.PromoOp -> PromoOps.describe(this, op)
            is Op.RecipeOp -> Recipes.describe(this, op)
            is Op.DeliveryOp -> Delivery.describe(this, op)
            is Op.ShopOp -> ShopOps.describe(this, op)
            is Op.StaffCardOp -> StaffCards.describe(this, op)
            is Op.SaveInsurer -> (if (op.id == null) "Agregó una ARS" else "Cambió una ARS") to "${op.name.trim()} · cubre ${op.coveragePct} %"
            is Op.SaveLot -> db.productQueries.selectById(op.productId).executeAsOneOrNull()?.let { (if (op.id == null) "Agregó un lote" else "Corrigió un lote") to "${it.fullName} · ${op.lot.trim()} · vence ${Lots.monthText(op.expiresAt)} · ${op.qty.fmtQty()} und" }
            is Op.RemoveLot -> db.lotQueries.lotById(op.lotId).executeAsOneOrNull()?.let { l ->
                (if (op.toSupplier) "Devolvió un lote al proveedor" else "Sacó un lote vencido") to "${db.productQueries.selectById(l.productId).executeAsOneOrNull()?.fullName ?: ""} · ${l.lot} · ${op.qty.fmtQty()} und"
            }
            is Op.CreateInsuranceClaim -> db.insuranceQueries.insurerById(op.insurerId).executeAsOneOrNull()?.let { "Armó una reclamación" to "${it.name} · ${Time.date(op.from)} al ${Time.date(op.to)}" }
            is Op.PayInsuranceClaim -> db.insuranceQueries.claimById(op.claimId).executeAsOneOrNull()?.let {
                "Anotó el pago de una ARS" to join("${it.insurerName} · reclamación #${it.number}", m(op.paid), if (op.glosses.isEmpty()) "" else "glosas ${m(op.glosses.sumOf { g -> g.amount })}")
            }
            is Op.VoidInsuranceClaim -> db.insuranceQueries.claimById(op.claimId).executeAsOneOrNull()?.let { "Deshizo una reclamación" to "${it.insurerName} · #${it.number}" }
            is Op.SaveBranch -> if (op.id == null) "Creó una sucursal" to op.name.trim()
                else db.branchQueries.selectById(op.id).executeAsOneOrNull()?.let { old ->
                    when {
                        old.active == 1L && !op.active -> "Desactivó una sucursal" to old.name
                        old.active == 0L && op.active -> "Activó una sucursal" to old.name
                        else -> "Cambió una sucursal" to op.name.trim()
                    }
                }
            is Op.SendTransfer -> "Envió una transferencia" to join("a ${branchName(op.toBranch)}", "${op.lines.sumOf { it.qty }.fmtQty()} und", op.note)
            is Op.ReceiveTransfer -> db.transferQueries.selectById(op.id).executeAsOneOrNull()?.let { t ->
                val items = db.transferQueries.items(op.id).executeAsList()
                val diff = items.any { (op.received[it.id] ?: it.qty) + 1e-9 < it.qty }
                (if (diff) "Recibió una transferencia con diferencia" else "Recibió una transferencia") to join("#${t.number} de ${branchName(t.fromBranch)}", op.note)
            }
            is Op.CancelTransfer -> db.transferQueries.selectById(op.id).executeAsOneOrNull()?.let { "Canceló una transferencia" to join("#${it.number}", op.reason) }
            is Op.SaveArea -> if (op.id == null) "Creó un área del negocio" to op.name.trim()
                else db.areaQueries.selectById(op.id).executeAsOneOrNull()?.let { old ->
                    when {
                        old.active == 1L && !op.active -> "Desactivó un área del negocio" to old.name
                        old.active == 0L && op.active -> "Activó un área del negocio" to old.name
                        else -> "Cambió un área del negocio" to (if (old.name != op.name.trim()) "${old.name} → ${op.name.trim()}" else old.name)
                    }
                }
            is Op.SetProductsArea -> "Cambió el área de productos" to join("${op.ids.size} ${if (op.ids.size == 1) "producto" else "productos"}",
                op.areaId?.takeIf { it > 0 }?.let { db.areaQueries.selectById(it).executeAsOneOrNull()?.name } ?: "sin área")
            is Op.SetCategoryArea -> db.categoryQueries.selectAll().executeAsList().firstOrNull { it.id == op.categoryId }?.let { c ->
                "Cambió el área de una categoría" to join(c.name, op.areaId?.takeIf { it > 0 }?.let { db.areaQueries.selectById(it).executeAsOneOrNull()?.name } ?: "sin área")
            }
            is Op.SetDeviceAreas -> "Cambió el área de un equipo" to join(op.device.name,
                op.device.areas.mapNotNull { db.areaQueries.selectById(it).executeAsOneOrNull()?.name }.ifEmpty { listOf("todas") }.joinToString(", "))
            is Op.SetUserAreas -> db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.let { u ->
                val names = op.areas.split(',').mapNotNull { it.trim().toLongOrNull() }.mapNotNull { db.areaQueries.selectById(it).executeAsOneOrNull()?.name }
                "Cambió las áreas de un empleado" to "${u.name}: " + names.ifEmpty { listOf("todas") }.joinToString(", ")
            }
            is Op.SetUserBranches -> db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.let { u ->
                val names = op.branches.split(',').mapNotNull { it.trim().toLongOrNull() }.mapNotNull { db.branchQueries.selectById(it).executeAsOneOrNull()?.name }
                "Cambió las sucursales de un usuario" to "${u.name}: " + names.ifEmpty { listOf("todas") }.joinToString(", ")
            }
            is Op.SaveUser -> {
                val old = op.id?.let { db.appUserQueries.selectById(it).executeAsOneOrNull() }
                when {
                    old == null -> "Creó un usuario" to join(op.name.trim(), Roles.label(op.role))
                    old.role != op.role -> "Cambió el rol" to "${old.name}: ${Roles.label(old.role)} → ${Roles.label(op.role)}"
                    (old.active == 1L) != op.active -> (if (op.active) "Activó un usuario" else "Desactivó un usuario") to old.name
                    old.name != op.name.trim() -> "Cambió el nombre de un usuario" to "${old.name} → ${op.name.trim()}"
                    op.pinHash != null && !Crypto.isLegacyPin(old.pinHash) -> "Cambió el PIN" to old.name
                    else -> null
                }
            }
            is Op.SaveSettings -> {
                val keys = op.values.keys - setOf("lastBackupAt", "fiscalSteps", "onboarded")
                if (keys.isEmpty()) null else "Cambió la configuración" to keys.map { settingLabel(it) }.distinct().joinToString(", ")
            }
            is Op.DeleteClient -> db.clientQueries.selectById(op.id).executeAsOneOrNull()?.let { "Borró un cliente" to it.name }
            is Op.SetClientArchived -> db.clientQueries.selectById(op.id).executeAsOneOrNull()?.takeIf { (it.archived == 1L) != op.archived }
                ?.let { (if (op.archived) "Archivó un cliente" else "Recuperó un cliente") to it.name }
            is Op.RemoveClientCredit -> db.clientQueries.selectById(op.clientId).executeAsOneOrNull()?.let { "Quitó saldo a favor" to join(it.name, m(op.amount), op.note.trim()) }
            is Op.AdjustPoints -> db.clientQueries.selectById(op.clientId).executeAsOneOrNull()?.let {
                (if (op.points > 0) "Dio puntos" else "Quitó puntos") to join(it.name, "${Loyalty.fmt(kotlin.math.abs(op.points))} puntos", op.note.trim())
            }
            // Cierre del año (68).
            is Op.SaveAsset -> (if (op.id == null) "Anotó un equipo del negocio" else "Cambió un equipo del negocio") to join(op.name.trim(), m(op.cost), "de la caja".takeIf { op.fromCash })
            is Op.DeleteAsset -> db.yearEndQueries.assetById(op.id).executeAsOneOrNull()?.let { "Quitó un equipo del negocio" to join(it.name, m(it.cost)) }
            is Op.SaveLoan -> (if (op.id == null) "Anotó un préstamo" else "Cambió un préstamo") to join(op.lender.trim(), m(op.principal))
            is Op.DeleteLoan -> db.yearEndQueries.loanById(op.id).executeAsOneOrNull()?.let { "Quitó un préstamo" to join(it.lender, m(it.principal)) }
            is Op.PayLoan -> db.yearEndQueries.loanById(op.loanId).executeAsOneOrNull()?.let { "Pagó una cuota del préstamo" to join(it.lender, m(op.interest + op.capital), "interés ${m(op.interest)}", YearEnd.sourceLabel(op.source)) }
            is Op.VoidLoanPayment -> db.yearEndQueries.loanPayById(op.id).executeAsOneOrNull()?.let { "Anuló una cuota del préstamo" to m(it.interest + it.capital) }
            is Op.AddOwnerDraw -> "Anotó un retiro del dueño" to join(m(op.amount), YearEnd.sourceLabel(op.source), op.note.trim())
            is Op.VoidOwnerDraw -> db.yearEndQueries.drawById(op.id).executeAsOneOrNull()?.let { "Anuló un retiro del dueño" to m(it.amount) }
            is Op.CloseYear -> "Cerró el año ${op.year}" to join("Ventas, compras, gastos y caja de ${op.year} quedan bloqueados", op.note.trim())
            is Op.ReopenYear -> "Reabrió el año ${op.year}" to op.reason.trim().ifBlank { "Lo de ${op.year} se puede cambiar otra vez" }
            is Op.SetUserActive -> db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.takeIf { (it.active == 1L) != op.active }
                ?.let { (if (op.active) "Reactivó un usuario" else "Desactivó un usuario") to join(it.name, Roles.label(it.role)) }
            is Op.DeleteUser -> db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.let { "Eliminó un usuario" to join(it.name, Roles.label(it.role)) }
            is Op.UseSession -> db.spaQueries.packageById(op.packageId).executeAsOneOrNull()?.let { p ->
                "Usó una sesión" to "${p.name} · ${db.clientQueries.selectById(p.clientId).executeAsOneOrNull()?.name ?: ""} · ${p.used + 1} de ${p.sessions}"
            }
            is Op.VoidSessionUse -> "Anuló el uso de una sesión" to op.reason.trim()
            is Op.MarkReminded -> null
            is Op.SetAppointmentWa -> db.agendaQueries.byId(op.id).executeAsOneOrNull()?.let {
                ApptReminders.auditTitle(op.kind) to "${it.clientName} · ${it.service} · ${Time.dateTime(it.startAt)}"
            }
            is Op.SaveSpaBlock -> "Bloqueó horas en la agenda" to join(op.therapist.trim(), "${Time.dateTime(op.startAt)} a ${Time.time(op.endAt)}", op.reason.trim())
            is Op.RemoveSpaBlock -> db.spaBlockQueries.byId(op.id).executeAsOneOrNull()?.let { "Quitó horas bloqueadas" to join(it.therapist, Time.dateTime(it.startAt)) }
            is Op.ForgiveNoShows -> SpaNoShows.describe(this, op)
            is Op.FitModulesToType -> TypeFit.describe(this, op)
            is Op.SaveSpaNote -> SpaNotes.describe(this, op)
            is Op.SaveAppointment -> (if (op.id == null) "Agendó una cita" else "Cambió una cita") to "${op.clientName.trim()} · ${op.service} · ${Time.dateTime(op.startAt)}"
            is Op.SetAppointmentStatus -> db.agendaQueries.byId(op.id).executeAsOneOrNull()?.let { "Cita: ${AppointmentStatus.label(op.status)}" to "${it.clientName} · ${it.service}" }
            is Op.GiveClientCredit -> db.clientQueries.selectById(op.clientId).executeAsOneOrNull()?.let { "Dio saldo a favor" to join(it.name, m(op.amount), op.note.trim()) }
            is Op.CashOutClientCredit -> db.clientQueries.selectById(op.clientId).executeAsOneOrNull()?.let { "Devolvió saldo a favor en efectivo" to join(it.name, m(op.amount), op.note.trim()) }
            is Op.ChangeVoucherOut -> describeVoucherOut(op)
            is Op.ReceiveCreditPayment -> "Recibió un abono" to Money.format(op.amount, currentSettings().currencySymbol) + " · " + op.method
            is Op.VoidCreditPayment -> "Anuló un recibo de abono" to "#${op.number} · ${op.reason.trim()}"
            is Op.DeleteSupplier -> db.supplierQueries.selectById(op.id).executeAsOneOrNull()?.let { "Borró un proveedor" to it.name }
            is Op.DeleteCategory -> (if (op.onlyIfEmpty) "Quitó una categoría repetida vacía" else "Borró una categoría") to (categories.value.firstOrNull { it.id == op.id }?.name ?: "")
            is Op.DeleteQuote -> db.quoteQueries.selectById(op.id).executeAsOneOrNull()?.let { "Borró una cotización" to "#${it.number} · ${it.clientName}" }
            is Op.SaveFiscalRange -> "Registró números e-NCF" to "E${op.ecfType}: ${op.fromNo} a ${op.toNo}"
            is Op.AnswerReceivedEcf -> db.ecfReceivedQueries.byId(op.id).executeAsOneOrNull()?.let { r ->
                if (op.acceptUnverified) "Aceptó una factura recibida sin confirmar con la DGII" to "${r.encf} · ${r.issuerName.ifBlank { r.issuerRnc }}" else
                (if (op.approve) "Aprobó la factura de un suplidor" else "Rechazó la factura de un suplidor") to
                    "${r.encf} · ${r.issuerName.ifBlank { r.issuerRnc }}" + (if (!op.approve && op.reason.isNotBlank()) " · ${op.reason.trim()}" else "")
            }
            is Op.DeleteFiscalRange -> "Borró un rango de e-NCF" to ""
            is Op.ReissueEcf -> db.fiscalQueries.docById(op.docId).executeAsOneOrNull()?.let { "Volvió a emitir un comprobante" to "${it.encf} · ${op.name.ifBlank { op.rnc }}" }
            is Op.ReleaseFiscalBlocks -> null
            is Op.RetryEcfVoid -> "Reintentó una anulación de e-NCF" to ""
            is Op.AddUnits -> prod(op.productId)?.let { "Registró IMEI" to "${op.serials.size} · ${it.fullName}" }
            is Op.ImportProducts -> "Importó productos" to "${op.fileName} · ${op.items.size} filas"
            is Op.UndoImport -> "Deshizo una importación de productos" to ""
            is Op.MergeProducts -> "Unió productos" to (listOf(op.keepId) + op.mergeIds).mapNotNull { prod(it)?.fullName }.joinToString(" + ")
            is Op.RefundPayment -> db.paymentQueries.byId(op.id).executeAsOneOrNull()?.let {
                "Devolvió un cobro en línea" to "${it.clientName} · ${Money.format(it.amount, currentSettings().currencySymbol)}" + (if (op.note.isNotBlank()) " · ${op.note.trim()}" else "")
            }
            is Op.SetAutoPay -> db.autoPayQueries.byId(op.id).executeAsOneOrNull()?.let {
                (if (op.on) "Encendió el cobro automático de una membresía" else "Apagó el cobro automático de una membresía") to join(it.clientName, Payments.cardLabel(it.brand, it.last4))
            }
            is Op.AutoPayLink -> autoMember(op.kind, op.memberId)?.let { "Envió el enlace para guardar la tarjeta" to join(it.clientName, it.planName) }
            is Op.AutoPayCard -> db.autoPayQueries.byId(op.id).executeAsOneOrNull()?.let {
                "El cliente guardó su tarjeta para renovar solo" to join(it.clientName, Payments.cardLabel(op.brand, op.last4), "vence ${Payments.expiresText(op.expires)}".takeIf { op.expires.length == 6 })
            }
            is Op.AutoPayRemove -> db.autoPayQueries.byId(op.id).executeAsOneOrNull()?.let { "Quitó la tarjeta guardada de una membresía" to join(it.clientName, Payments.cardLabel(it.brand, it.last4)) }
            is Op.AutoPayResult -> if (op.unsure || op.status == Payments.APPROVED) null else db.autoPayQueries.chargeById(op.chargeId).executeAsOneOrNull()?.let { c ->
                db.autoPayQueries.byId(c.autoPayId).executeAsOneOrNull()?.let { "No se pudo cobrar sola una membresía" to join(it.clientName, m(c.amount), op.message, "intento ${c.attempt} de ${Payments.AUTO_RETRY_DAYS.size}") }
            }
            is Op.AutoPayState -> if (op.state != Payments.AUTO_EXPIRED_CARD) null else db.autoPayQueries.byId(op.id).executeAsOneOrNull()?.let {
                "No se cobró una membresía: tarjeta vencida" to join(it.clientName, Payments.cardLabel(it.brand, it.last4))
            }
            is Op.SaveBankAccount -> (if (op.id == null) "Creó una cuenta en Caja y bancos" else if (!op.active) "Desactivó una cuenta de Caja y bancos" else "Cambió una cuenta de Caja y bancos") to
                join(Banks.short(op.name.trim(), Banks.cleanLast4(op.last4)), op.accountType)
            is Op.DepositCash -> db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.let { "Depositó efectivo en el banco" to join(m(op.amount), Banks.short(it), op.doc.trim().takeIf { d -> d.isNotBlank() }?.let { d -> "boleta $d" }) }
            is Op.MoveMoney -> "Movió dinero entre cuentas" to join(m(op.amount),
                db.bankQueries.accountById(op.fromId).executeAsOneOrNull()?.let { Banks.short(it) }?.let { "de $it" },
                db.bankQueries.accountById(op.toId).executeAsOneOrNull()?.let { Banks.short(it) }?.let { "a $it" })
            is Op.CheckTransfer -> if (op.status == Banks.CONFIRMED) db.bankQueries.moveById(op.moveId).executeAsOneOrNull()?.let { "Confirmó una transferencia" to join(m(it.amount), it.note) } else null
            is Op.BankEntry -> db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.let {
                (if (op.income) "Anotó una entrada al banco" else "Pagó un gasto desde el banco") to join(m(op.amount), Banks.short(it), op.note, op.category)
            }
            is Op.CashFromBank -> db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.let { "Sacó efectivo del banco para la caja" to join(m(op.amount), Banks.short(it)) }
            is Op.SettleCards -> "Registró el depósito de las tarjetas" to join("cobrado ${m(op.gross)}", "llegó ${m(op.net)}", "comisión ${m(op.fee + op.feeTax + op.retention)}")
            is Op.FinishRecon -> db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.let {
                "Cuadró el banco con el estado de cuenta" to join(Banks.short(it), "saldo del banco ${m(op.bankBalance)}", "diferencia ${m(op.bankBalance - op.appBalance)}")
            }
            is Op.LogEvent -> op.action to op.detail
            is Op.VoidOrder -> db.saleOrderQueries.byId(op.id).executeAsOneOrNull()?.let { "Anuló el pedido ${it.number}" to join(Orders.callName(it).ifBlank { it.clientName }, m(it.total), op.reason.trim()) }
            is Op.DeliverOrder -> db.saleOrderQueries.byId(op.id).executeAsOneOrNull()?.let { "Entregó el pedido ${it.number}" to join(Orders.callName(it).ifBlank { it.clientName }, it.saleNumber?.let { n -> "venta #$n" }) }
            is Op.RegisterStation -> Orders.stations(currentSettings()).takeIf { l -> l.none { it.id == op.station.id } }
                ?.let { "Se anotó el equipo ${op.station.name.trim()} en Cobrar en caja" to join(op.station.kind, if (op.station.charges) "vende y cobra" else "vende") }
            else -> null
        }
    }

    private fun settingLabel(k: String) = when (k) {
        "businessName" -> "nombre del negocio"; "taxRate" -> "ITBIS"; "pricesIncludeTax" -> "precios con ITBIS"; "currencySymbol" -> "moneda"
        "requireCash" -> "exigir caja"; "maxDiscountPct" -> "descuento máximo"; "adminNoStock" -> "vender sin existencias"
        "modTaller" -> "módulo Taller"; "modImei" -> "módulo IMEI"; "modVariants" -> "módulo Variantes"; "modQuotes" -> "módulo Cotizaciones"
        "modLabels" -> "módulo Etiquetas"; "businessType" -> "tipo de negocio"; "lockMinutes" -> "bloqueo por inactividad"
        "modDelivery" -> "módulo Pedidos a domicilio"; "modEnvases" -> "módulo Envases"; "modPromos" -> "módulo Promociones"; "modRecipes" -> "módulo Recetas"
        "modFiados" -> "módulo Fiados de equipos"; "fiados" -> "ajustes de Fiados de equipos"; "waCloud" -> "WhatsApp automático"
        TasaDolar.AUTO_KEY -> "tasa del dólar sola cada día"; TasaDolar.CLOUD_KEY, "payPaypalRate" -> "tasa del dólar de PayPal"
        "extraModsSet" -> "tipo de negocio"; "loyalty" -> "puntos para clientes"
        "blindClose" -> "cierre a ciegas"; "cashDiffLimit" -> "tope de diferencia de caja"; "returnMaxDays" -> "días para devolver"; "changeVoucherDays" -> "días del vale de cambio"
        "approvalAmount" -> "tope de devolución o merma"; "fiscalEnabled" -> "facturación electrónica"; "fiscalEnv" -> "ambiente DGII"
        "fiscalCertOnClients" -> "firmar sin internet en los equipos"; "fiscalCloudCert" -> "certificado digital en la nube"
        "fiscalCertCopies" -> "copias del certificado en los equipos"
        "payAutoMembers" -> "cobrar membresías solas"
        "shareCatalog" -> "compartir productos con el catálogo Vitrina"
        "seasonDesigns" -> "diseños de temporada en la caja"
        "ticketDesign" -> "diseño del ticket"; "ticketQrLink" -> "enlace del QR del ticket"; "ticketLogo" -> "logo en el ticket"; "ticketBarcode" -> "código de barras en el ticket"
        "ordersOn" -> "vender y cobrar en caja"; "orderReserve" -> "apartar la mercancía del pedido"; "orderExpiry" -> "vencimiento de los pedidos"
        "orderPrices" -> "la caja puede cambiar precios"; "orderDispatch" -> "despacho de pedidos"; "orderTvCall" -> "llamar el pedido en la TV"
        "orderStations" -> "lo que hace cada equipo con los pedidos"
        "areasOn" -> "áreas del negocio"; "areaTicket" -> "nombre del área en el ticket"; "areaDeviceOnly" -> "cada caja vende solo su área"
        "areaUserOnly" -> "cada empleado ve solo su área"; "areaDefault" -> "productos sin área van a"; "areaDevices" -> "el área de cada equipo"
        "tvArea" -> "el área de la pantalla para clientes"
        "scaleAlertOn" -> "aviso de precios de báscula"; "scaleIp" -> "IP de la báscula"
        else -> if (k.startsWith("scale")) "etiquetas de báscula" else if (k.startsWith("tv")) "pantalla para clientes" else k
    }

    private fun addUnitsLocal(op: Op.AddUnits, now: Long) {
        val p = db.productQueries.selectById(op.productId).executeAsOneOrNull() ?: throw RuleException("El producto no existe")
        if (p.serialized != 1L) throw RuleException("Este producto no se controla por IMEI")
        val sn = cleanSerials(op.serials)
        if (sn.isEmpty()) throw RuleException("Escribe o escanea al menos un IMEI")
        if (sn.toSet().size != sn.size) throw RuleException("Hay IMEI repetidos")
        sn.forEach { if (db.inventoryQueries.availableUnit(it).executeAsOneOrNull() != null) throw RuleException("El IMEI $it ya está en existencia") }
        // Primero se le pone IMEI a lo que ya está en existencia; lo que sobre entra como existencia nueva.
        val tagged = db.inventoryQueries.unitsByProduct(p.id).executeAsList().count { it.status == UnitStatus.AVAILABLE && it.branchId == opBranch }
        val untagged = (stockAt(p.id) - tagged).coerceAtLeast(0.0).toInt()
        sn.forEach { db.inventoryQueries.insertUnit(p.id, it, UnitStatus.AVAILABLE, p.cost, null, "Registrado en existencia", now, now); tagBranch("productUnit", lastRowId()) }
        val extra = sn.size - untagged
        if (extra > 0) {
            addStockAt(p.id, extra.toDouble(), now)
            logMove(p.id, MoveType.ENTRY, extra.toDouble(), "Alta por IMEI", now, op.user)
        }
    }

    /** "No conozco este código": el código escaneado queda en el producto (ver [CodeLink]). Nunca uno que ya es de otro. */
    private fun addCodeLocal(op: Op.AddProductCode): String {
        val c = op.code.trim()
        if (!CodeLink.valid(c)) throw RuleException("Ese código no sirve")
        val p = db.productQueries.selectById(op.productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Ese producto ya no está")
        (db.productQueries.selectByCode(c).executeAsList() + db.productQueries.selectByAltCode(c).executeAsList())
            .firstOrNull { it.active == 1L && it.id != p.id }
            ?.let { throw RuleException("El código $c ya lo tiene \"${it.name}\"") }
        val target = if (op.packQty > 0) Packs.presentations(p).firstOrNull { it.qty == op.packQty && it.name.trim().equals(op.packName.trim(), true) }
            ?: throw RuleException("${p.name} ya no tiene la presentación ${op.packName.trim()} (${op.packQty.fmtQty()})") else null
        if (target != null) {
            if (target.code.trim().equals(c, true)) return "same"
            if (CodeLink.has(p, c)) throw RuleException("El código $c ya es de la unidad de \"${p.name}\"")
        }
        db.productQueries.selectActive().executeAsList()
            .firstOrNull { o -> o.packs.isNotEmpty() && Packs.presentations(o).any { it.code.equals(c, true) } }
            ?.let { throw RuleException("El código $c es de una presentación de \"${it.name}\"") }
        if (target != null) {
            // El código de la funda: se pone (o se cambia) en esa presentación; la unidad queda como estaba.
            val all = Packs.of(p)
            val at = all.indexOfFirst { !it.deal && it == target }
            val packs = all.mapIndexed { i, k -> if (i == at) k.copy(code = c) else k }
            db.productQueries.setPacks(Packs.encode(packs), p.id)
            return "pack"
        }
        val r = CodeLink.add(p.code, p.altCodes, c)
        if (!r.changed) return "same"
        if (r.code != p.code) db.productQueries.setCode(r.code, p.id)
        if (r.altCodes != p.altCodes) db.productQueries.setAltCodes(r.altCodes, p.id)
        return if (r.asExtra) "extra" else "main"
    }

    internal fun newCode(): String = com.vitrinapos.labels.Codes.newInternalEan { db.productQueries.selectByCode(it).executeAsOneOrNull() != null }

    /** Guarda la orden (dentro de una transacción). Devuelve su id. */
    private fun saveRepairLocal(op: Op.SaveRepair, now: Long): Long {
        val d = op.draft
        // Cliente nuevo: se registra para que aparezca en Clientes y en su historial.
        val clientId = d.clientId ?: d.clientName.trim().takeIf { it.isNotEmpty() }?.let {
            db.clientQueries.insert(it, d.clientPhone.trim(), d.clientEmail.trim(), "", "", "", now)
            db.clientQueries.lastId().executeAsOne()
        }
        if (d.id != null) {
            val before = db.repairQueries.selectById(d.id).executeAsOneOrNull()
            db.repairQueries.update(
                clientId, d.clientName.trim(), d.clientPhone.trim(), d.clientEmail.trim(), d.deviceType, d.brand.trim(), d.model.trim(), d.serial.trim(),
                d.color.trim(), d.unlockType, d.unlockCode, d.problem.trim(), d.conditionText, d.accessories, d.photos, d.estimate, d.diagnosisFee,
                d.estimatedAt, d.technician.trim(), d.notes.trim(), d.warrantyDays.toLong(), now, d.id,
            )
            // La nota de la orden: cada cambio queda en el historial.
            if (before != null) logRepairNote(before, d.notes.trim(), op.userName, now)
            return d.id
        }
        val leftOn = if (d.deposit > 0) depositLeftOn(op.depositMethod, op.depositLeftOn, now) else null
        // Reingreso (70): la orden de la que volvió (si ya no existe, queda como un equipo nuevo) y, por garantía, sin costo.
        val prev = d.prevId?.let { db.repairQueries.selectById(it).executeAsOneOrNull() }
        val ret = if (prev != null || d.returnKind.isNotBlank()) RepairReturns.applyRules(d) else d.copy(returnKind = "")
        val number = db.repairQueries.nextNumber().executeAsOne()
        db.repairQueries.insert(
            number, clientId, d.clientName.trim(), d.clientPhone.trim(), d.clientEmail.trim(), d.deviceType, d.brand.trim(), d.model.trim(),
            d.serial.trim(), d.color.trim(), d.unlockType, d.unlockCode, d.problem.trim(), d.conditionText, d.accessories, d.photos,
            ret.estimate, d.deposit, ret.diagnosisFee, d.estimatedAt, d.technician.trim(), RepairStatus.RECEIVED, d.notes.trim(), op.userName,
            d.warrantyDays.toLong(), now, now, prev?.id, ret.returnKind,
        )
        val id = db.repairQueries.lastId().executeAsOne()
        tagBranch("repairOrder", id)
        val received = listOfNotNull(
            RepairReturns.eventText(prev, ret.returnKind).takeIf { prev != null || ret.returnKind.isNotBlank() },
            if (d.deposit > 0) RepairDeposits.eventText(d.deposit, op.depositMethod, leftOn, settings.value.currencySymbol) else null,
        ).joinToString(" · ")
        db.repairQueries.insertEvent(id, RepairStatus.RECEIVED, received, op.userName, now)
        if (d.deposit > 0) insertRepairDeposit(number, clientId, d.clientName.trim(), d.deposit, op.depositMethod, leftOn, op.deviceId, op.userId, op.userName, now)
        return id
    }

    /**
     * El abono es un cobro: entra en Ventas y en Reportes (y en la caja si es en efectivo). Se factura aparte (con su ITBIS
     * incluido cuando los precios lo incluyen). "Ya está en la caja" ([PaymentMethods.IN_DRAWER]): ese dinero ya se contó al
     * abrir la caja, así que no pide la caja abierta ni se suma a su efectivo; el día en que lo dejó queda en el detalle.
     */
    private fun insertRepairDeposit(number: Long, clientId: Long?, clientName: String, amount: Long, method: String, leftOn: LocalDate?,
                                    deviceId: String, userId: Long?, userName: String, now: Long): Long {
        val taxable = settings.value.pricesIncludeTax && settings.value.taxRate > 0
        val code = repairCode(number)
        val line = CartLine(null, RepairDeposits.LINE_PREFIX + code, code, 1.0, amount, 0, taxable, null, false,
            detail = leftOn?.let { RepairDeposits.detail(it) } ?: "")
        val sale = Op.RecordSale(listOf(line), clientId, clientName, 0, method, amount, null, deviceId, userId, userName, now)
        val no = db.saleQueries.nextNumber().executeAsOne()
        return if (method == PaymentMethods.IN_DRAWER) withoutCashCheck { insertSale(sale, number = no) } else insertSale(sale, number = no)
    }

    /** El día en que dejó el abono que "ya estaba en la caja" (hoy si no se dijo; nunca después de hoy). Null con otra forma de pago. */
    private fun depositLeftOn(method: String, iso: String?, now: Long): LocalDate? {
        if (method != PaymentMethods.IN_DRAWER) return null
        val today = Time.local(now).date
        val day = iso?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw RuleException("Revisa el día en que dejó el abono") } ?: today
        if (day > today) throw RuleException("El día en que dejó el abono no puede ser después de hoy")
        return day
    }

    /** "+ Abono" en una orden que sigue en el taller (dentro de una transacción). Devuelve el id de la venta del abono. */
    private fun addRepairDepositLocal(op: Op.AddRepairDeposit, now: Long): Long {
        val r = db.repairQueries.selectById(op.repairId).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        if (RepairStatus.isClosed(r.status)) throw RuleException("La orden ${r.code} ya fue entregada")
        if (op.amount <= 0) throw RuleException("Escribe el monto del abono")
        if (op.method != PaymentMethods.IN_DRAWER && op.method !in PaymentMethods.all) throw RuleException("Elige cómo pagó el abono")
        val leftOn = depositLeftOn(op.method, op.leftOn, now)
        val saleId = insertRepairDeposit(r.number, r.clientId, r.clientName, op.amount, op.method, leftOn, op.deviceId, op.userId, op.userName, now)
        db.repairQueries.addDeposit(op.amount, now, r.id)
        db.repairQueries.insertEvent(r.id, r.status, RepairDeposits.eventText(op.amount, op.method, leftOn, settings.value.currencySymbol), op.userName, now)
        return saleId
    }

    /** La nota de la orden se puede cambiar siempre (también entregada). No mueve la fecha de la orden ("listo hace 3 días"). */
    private fun setRepairNoteLocal(op: Op.SetRepairNote) {
        val r = db.repairQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        val note = op.note.trim().take(RepairDeposits.NOTE_MAX)
        if (note == r.notes.trim()) return
        db.repairQueries.setNotes(note, r.id)
        logRepairNote(r, note, op.user, Time.now())
    }

    /**
     * Las fotos de la orden (73): se agregan o quitan siempre, también entregada. No mueven la fecha de la orden.
     * En el historial: "📷 2 fotos agregadas" o "📷 Foto quitada".
     */
    private fun setRepairPhotosLocal(op: Op.SetRepairPhotos, now: Long) {
        val r = db.repairQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        val list = RepairInfo.photos(op.photos)
        if (list.size > RepairInfo.MAX_PHOTOS) throw RuleException("Se pueden guardar hasta ${RepairInfo.MAX_PHOTOS} fotos por orden")
        val old = RepairInfo.photos(r.photos)
        if (list == old) return
        db.repairQueries.setPhotos(list.joinToString(","), r.id)
        val added = list.count { it !in old }
        val removed = old.count { it !in list }
        if (added > 0) db.repairQueries.insertEvent(r.id, RepairInfo.PHOTOS_ADDED, RepairInfo.photosAddedText(added), op.user, now)
        if (removed > 0) db.repairQueries.insertEvent(r.id, RepairInfo.PHOTO_REMOVED, RepairInfo.photosRemovedText(removed), op.user, now)
    }

    /** Diagnóstico del técnico (73): solo lo ve el taller. No mueve la fecha de la orden; cada cambio queda en el historial. */
    private fun setRepairDiagnosisLocal(op: Op.SetRepairDiagnosis, now: Long) {
        val r = db.repairQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        val text = op.text.trim().take(RepairInfo.DIAGNOSIS_MAX)
        if (text == r.diagnosis.trim()) return
        db.repairQueries.setDiagnosis(text, r.id)
        db.repairQueries.insertEvent(r.id, RepairInfo.DIAGNOSIS, if (text.isBlank()) "Diagnóstico quitado" else text, op.user, now)
    }

    /** Presupuesto aprobado (73): por dónde y cuándo. Vacío lo quita. No mueve la fecha de la orden. */
    private fun setRepairApprovalLocal(op: Op.SetRepairApproval, now: Long) {
        val r = db.repairQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        if (op.via.isBlank()) {
            if (r.approvedAt == null && r.approvedVia.isBlank()) return
            db.repairQueries.setApproval(null, "", r.id)
            db.repairQueries.insertEvent(r.id, RepairInfo.APPROVED, RepairInfo.UNAPPROVED_TEXT, op.user, now)
            return
        }
        val via = RepairInfo.channel(op.via) ?: throw RuleException("Elige por dónde aprobó el presupuesto")
        val at = deviceTime(op.at, now)
        if (r.approvedVia == via && r.approvedAt == at) return
        db.repairQueries.setApproval(at, via, r.id)
        db.repairQueries.insertEvent(r.id, RepairInfo.APPROVED, RepairInfo.approvedText(via), op.user, now)
    }

    /**
     * Novedad al cliente: queda en el historial de la orden con quién la mandó (el cliente la ve en su página). Con la
     * entrega estimada nueva, se cambia como al editar la orden. Solo mientras el equipo sigue en el taller.
     */
    private fun sendRepairNewsLocal(op: Op.SendRepairNews, now: Long) {
        val r = db.repairQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        if (RepairStatus.isClosed(r.status)) throw RuleException("La orden ${r.code} ya fue entregada")
        val text = RepairNews.clean(op.text)
        if (text.isEmpty()) throw RuleException("Escribe el mensaje para el cliente")
        if (op.estimatedAt != null && op.estimatedAt != r.estimatedAt) db.repairQueries.setEstimated(op.estimatedAt, now, r.id)
        db.repairQueries.insertEvent(r.id, RepairNews.EVENT, text, op.user, now)
    }

    /** "Nota agregada", "Nota cambiada" o "Nota quitada" en el historial de la orden (con el texto). */
    private fun logRepairNote(r: com.vitrinapos.db.RepairOrder, note: String, user: String, now: Long) {
        val kind = RepairDeposits.noteEvent(r.notes.trim(), note) ?: return
        db.repairQueries.insertEvent(r.id, kind, if (kind == RepairDeposits.NOTE_REMOVED) r.notes.trim() else note, user, now)
    }

    /**
     * Reglas que el principal revisa en toda venta (cobro, abono, entrega del taller):
     * cantidades y precios válidos, caja abierta en el equipo que vende y stock suficiente.
     * Las ventas hechas sin conexión se aceptan siempre para no trabar la cola; la caja ya lo revisó.
     */
    private fun checkSaleRules(op: Op.RecordSale) {
        if (op.lines.isEmpty()) throw RuleException("La venta no tiene artículos")
        op.lines.forEach { l ->
            if (l.qty <= 0) throw RuleException("${l.name}: la cantidad debe ser mayor que cero")
            if (l.price < 0) throw RuleException("${l.name}: el precio no puede ser negativo")
        }
        if (op.discount < 0) throw RuleException("El descuento no puede ser negativo")
        op.lines.forEach { l ->
            val p = l.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() } ?: return@forEach
            if (p.sessions > 0) {
                if (op.clientId == null && op.giftClientId == null) throw RuleException("Para vender el paquete ${p.name} elige el cliente")
                if (l.qty != Math.round(l.qty).toDouble()) throw RuleException("${p.name}: el paquete se vende por unidades completas")
            }
        }
        if (op.offline) return
        // Productos con IMEI: una unidad disponible por cada una que se vende, sin repetir.
        val seen = HashSet<String>()
        op.lines.filter { it.productId != null }.forEach { l ->
            val p = db.productQueries.selectById(l.productId!!).executeAsOneOrNull() ?: return@forEach
            if (p.serialized != 1L) return@forEach
            if (l.serials.size.toDouble() != l.qty) throw RuleException("${l.name}: elige el IMEI de cada unidad")
            l.serials.forEach { sn ->
                if (!seen.add(sn)) throw RuleException("El IMEI $sn está repetido en la venta")
                val u = db.inventoryQueries.availableUnit(sn).executeAsOneOrNull()
                if (u == null || u.productId != p.id) throw RuleException("El IMEI $sn no está disponible para ${p.fullName}")
                if (u.branchId != opBranch) throw RuleException("El IMEI $sn está en otra sucursal")
            }
        }
        if (!skipCashCheck && currentSettings().requireCash && db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() == null)
            throw RuleException("La caja de este equipo está cerrada. Ábrela para poder cobrar.")
        if (!op.allowNoStock) {
            op.lines.filter { it.productId != null && it.trackStock }.groupBy { it.productId!! }.forEach { (pid, ls) ->
                val p = db.productQueries.selectById(pid).executeAsOneOrNull() ?: return@forEach
                val want = ls.sumOf { it.units }
                // Lo apartado en los pedidos por cobrar no se vende dos veces (lo del pedido que se cobra, sí).
                val held = reservedAt(pid, opBranch, op.orderId)
                val here = stockAt(pid) - held
                if (p.trackStock == 1L && want > here + 1e-9)
                    throw RuleException(when {
                        held > 0 -> "${p.name}: solo hay ${here.coerceAtLeast(0.0).fmtQty()} disponibles (${held.fmtQty()} apartados en pedidos por cobrar)"
                        here <= 0 -> "${p.name}: no hay existencias en esta sucursal"
                        else -> "${p.name}: solo quedan ${here.fmtQty()}"
                    })
            }
        }
    }

    /** Entrega (dentro de una transacción): crea la venta del saldo y cierra la orden. Devuelve el id de la venta. */
    private fun deliverRepairLocal(op: Op.DeliverRepair, now: Long): Long {
        // Entregado sin internet: con la hora del equipo (ya se cobró).
        val t = if (op.offline) deviceTime(op.at, now) else now
        // Sin internet, otro equipo ya la entregó mientras tanto: el dinero entró igual, la venta queda "para revisar".
        if (op.offline && repairClosed(op.id))
            return deliverRepeated(listOf(RepairHandoff(op.id, op.lines, op.repaired, op.fates)), op.paymentMethod, op.received, op.ecf, op.deviceId, op.userId, op.userName, t)
        val h = handoffOf(RepairHandoff(op.id, op.lines, op.repaired, op.fates), op.userName, t)
        // Nada que cobrar al entregar: el abono ya pagó todo (su venta es la factura del cliente) o es sin costo
        // (garantía). No se hace una venta vacía ("La venta no tiene artículos"): la orden queda con la venta del
        // último abono, si lo hay, para "Ver la venta" y el comprobante.
        val saleId: Long? = if (h.lines.isEmpty()) repairDepositsSync(h.r.code).lastOrNull()?.saleId
        else insertSale(
            Op.RecordSale(h.lines, h.r.clientId, h.r.clientName, h.leftover, op.paymentMethod, op.received, null, op.deviceId, op.userId, op.userName, t,
                ecf = op.ecf, offline = op.offline),
            number = newSaleNumber(),
        )
        closeDelivered(h, saleId, op.note, op.userName, t)
        return saleId ?: 0L
    }

    private fun repairClosed(id: Long): Boolean = db.repairQueries.selectById(id).executeAsOneOrNull()?.let { RepairStatus.isClosed(it.status) } == true

    /**
     * Entrega hecha sin internet de órdenes que otro equipo ya entregó (dentro de una transacción): el dinero ya entró, así que
     * la venta se guarda (con su e-CF si lo firmó el equipo) para que la caja cuadre, pero las órdenes no se tocan ni se mueve
     * el inventario otra vez. Queda en la actividad "para revisar" (devolver el dinero o anular la venta). Devuelve el id de la venta.
     */
    private fun deliverRepeated(orders: List<RepairHandoff>, method: String, received: Long, ecf: com.vitrinapos.fiscal.EcfIssued?,
                                device: String, userId: Long?, user: String, t: Long): Long {
        val parts = orders.map { handoffOf(it, user, t, together = orders.size > 1, repeated = true) }
        val first = parts.first().r
        val lines = parts.flatMap { it.lines }
        val sym = currentSettings().currencySymbol
        val codes = parts.joinToString(", ") { it.r.code }
        var saleId = 0L
        var detail = "$codes ya estaba${if (parts.size > 1) "n" else ""} entregada${if (parts.size > 1) "s" else ""} en otro equipo (entregada otra vez sin internet)"
        if (lines.isNotEmpty()) {
            val number = newSaleNumber()
            saleId = insertSale(Op.RecordSale(lines, first.clientId, first.clientName, parts.sumOf { it.leftover }, method, received, null, device, userId, user, t,
                ecf = ecf, offline = true), number = number)
            val total = db.saleQueries.selectById(saleId).executeAsOneOrNull()?.total ?: 0L
            detail += ": se cobraron ${Money.format(total, sym)} (venta #$number). Revisa si hay que devolver el dinero o anular la venta."
            if (orders.any { o -> o.lines.any { it.productId != null } })
                detail += " Lo que se agregó al entregar no se rebajó del inventario otra vez: revísalo."
        }
        db.auditQueries.insert("Entrega del taller para revisar", "${first.clientName} · $detail".take(400), user.ifBlank { userName }, localDeviceName, t)
        return saleId
    }

    /**
     * Cobrar juntos varios equipos del mismo cliente (85), dentro de una transacción: cada orden se prepara como en una
     * entrega sola (sus piezas, el destino de las piezas sin reparar y su abono descontado de lo suyo) y todas van en UNA
     * venta. Cada orden queda entregada con esa venta, su garantía y su historial. Si una falla, no se entrega ninguna.
     */
    private fun deliverRepairsLocal(op: Op.DeliverRepairs, now: Long): Long {
        if (op.orders.isEmpty()) throw RuleException("Elige los equipos que se entregan")
        if (op.orders.map { it.id }.distinct().size != op.orders.size) throw RuleException("Un equipo está dos veces en la entrega")
        val first = db.repairQueries.selectById(op.orders.first().id).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        op.orders.drop(1).forEach { o ->
            val r = db.repairQueries.selectById(o.id).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
            if (!RepairsTogether.sameClient(first, r)) throw RuleException("Solo se cobran juntos los equipos del mismo cliente (${r.code} es de ${r.clientName})")
        }
        val t = if (op.offline) deviceTime(op.at, now) else now
        // Sin internet, otro equipo ya entregó alguna mientras tanto: todo queda en una venta (el dinero entró), las que ya
        // estaban entregadas no se tocan ni mueven el inventario otra vez, y queda "para revisar".
        if (op.offline && op.orders.any { repairClosed(it.id) }) {
            val (closed, open) = op.orders.partition { repairClosed(it.id) }
            val openParts = open.map { handoffOf(it, op.userName, t, together = true) }
            val repeated = closed.map { handoffOf(it, op.userName, t, together = true, repeated = true) }
            val lines = (openParts + repeated).flatMap { it.lines }
            val number = if (lines.isEmpty()) 0L else newSaleNumber()
            val saleId: Long? = if (lines.isEmpty()) null else insertSale(
                Op.RecordSale(lines, first.clientId, first.clientName, (openParts + repeated).sumOf { it.leftover }, op.paymentMethod, op.received, null,
                    op.deviceId, op.userId, op.userName, t, ecf = op.ecf, offline = true),
                number = number,
            )
            openParts.forEach { h -> closeDelivered(h, saleId ?: repairDepositsSync(h.r.code).lastOrNull()?.saleId, op.note, op.userName, t) }
            val sym = currentSettings().currencySymbol
            val charged = repeated.sumOf { it.charged - it.r.deposit }.coerceAtLeast(0)
            db.auditQueries.insert("Entrega del taller para revisar",
                ("${first.clientName} · ${repeated.joinToString(", ") { it.r.code }} ya estaba${if (repeated.size > 1) "n" else ""} entregada${if (repeated.size > 1) "s" else ""} " +
                    "en otro equipo (entregada otra vez sin internet)" + (if (saleId != null) ": van ${Money.format(charged, sym)} de más en la venta #$number. Revisa si hay que devolver el dinero." else ".")).take(400),
                op.userName.ifBlank { userName }, localDeviceName, t)
            return saleId ?: 0L
        }
        val parts = op.orders.map { handoffOf(it, op.userName, t, together = true) }
        val lines = parts.flatMap { it.lines }
        // Sin nada que cobrar (los abonos pagaron todo): cada orden queda con la venta de su último abono, como sola.
        val saleId: Long? = if (lines.isEmpty()) null else insertSale(
            Op.RecordSale(lines, first.clientId, first.clientName, parts.sumOf { it.leftover }, op.paymentMethod, op.received, null, op.deviceId, op.userId, op.userName, t,
                ecf = op.ecf, offline = op.offline),
            number = newSaleNumber(),
        )
        parts.forEach { h -> closeDelivered(h, saleId ?: repairDepositsSync(h.r.code).lastOrNull()?.saleId, op.note, op.userName, t) }
        return saleId ?: 0L
    }

    /** Lo de una orden en la venta de entrega: sus líneas (con el abono ya descontado), lo que sobró del abono y el total. */
    private class Handoff(val r: com.vitrinapos.db.RepairOrder, val repaired: Boolean, val lines: List<CartLine>, val leftover: Long, val charged: Long)

    /**
     * Prepara la entrega de una orden (dentro de una transacción). Sin reparar, cada pieza vuelve al inventario o va a
     * mermas. [together]: va con otras en la misma venta; la línea de la orden (mano de obra o diagnóstico, con su código
     * REP-…) va primero aunque quede en cero, para que el ticket sepa de qué equipo es cada línea.
     */
    private fun handoffOf(h: RepairHandoff, user: String, now: Long, together: Boolean = false, repeated: Boolean = false): Handoff {
        val r = db.repairQueries.selectById(h.id).executeAsOneOrNull() ?: throw IllegalStateException("La orden no existe")
        // [repeated]: entregada sin internet cuando otro equipo ya la había entregado: solo se arma lo que se cobró (sin tocar
        // la orden, sin devolver piezas y sin mover el inventario otra vez).
        if (RepairStatus.isClosed(r.status) && !repeated) throw IllegalStateException("La orden ${r.code} ya fue entregada")
        val code = r.code
        // Piezas y servicios de la orden (65): las piezas ya salieron del inventario; en la venta no se descuentan otra vez.
        // Sin reparar no se cobran: cada pieza vuelve al inventario o va a mermas (lo que se eligió al entregar).
        val orderLines = db.repairQueries.linesOf(h.id).executeAsList()
        val fromOrder = if (h.repaired) orderLines.map { RepairLines.cartLine(it) } else {
            val back = h.fates.associate { it.lineId to it.back }
            if (!repeated) orderLines.forEach { l -> releaseRepairLine(l, r, back[l.id] ?: true, user, now) }
            emptyList()
        }
        val given = if (!repeated) h.lines else h.lines.map { if (it.productId != null) it.copy(trackStock = false, serials = emptyList()) else it }
        // Junto con otras: la línea de la orden lleva su código y va primero (si no vino, una en cero que la nombra).
        val mine = if (!together) given else {
            val own = h.lines.filter { it.productId == null }.map { it.copy(code = code) }
            val marker = own.ifEmpty {
                listOf(CartLine(null, "${if (h.repaired) "Reparación" else "Diagnóstico"} ${r.deviceName} ($code)", code, 1.0, 0, 0, false, null, false))
            }
            marker + given.filter { it.productId != null }
        }
        val all = mine + fromOrder
        val charged = totalsFor(all, 0).total
        if (r.deposit > charged && !repeated) throw IllegalStateException(if (together) "${r.code}: el abono es mayor que el total a cobrar" else "El abono es mayor que el total a cobrar")
        // El abono ya se facturó al recibir: se descuenta del servicio (y lo que sobre, como descuento),
        // sin líneas negativas, para que la factura de entrega sea válida como e-CF.
        var left = r.deposit
        val cut = all.map { l ->
            if (left > 0 && l.productId == null && l.qty == 1.0 && l.price > 0) {
                val c = minOf(left, l.price)
                left -= c
                l.copy(name = "${l.name} · menos abono $code", price = l.price - c)
            } else l
        }
        val kept = cut.filterIndexed { i, l -> l.price > 0 || l.productId != null || (together && i == 0 && cut.size > 1 && l.code == code) }
        // Junto con otras, una orden sin nada que cobrar no deja su línea sola en cero.
        val lines = if (together && kept.size == 1 && kept[0].productId == null && kept[0].price == 0L) emptyList() else kept
        return Handoff(r, h.repaired, lines, left, charged)
    }

    /** Cierra la orden como entregada con su venta, su garantía (reparado) y su línea en el historial. */
    private fun closeDelivered(h: Handoff, saleId: Long?, note: String, user: String, now: Long) {
        val warranty = if (h.repaired) h.r.warrantyDays else 0
        db.repairQueries.deliver(RepairStatus.DELIVERED, now, h.charged, saleId, warranty, now, h.r.id)
        val text = listOf(
            if (h.repaired) "Reparado" else "Sin reparar",
            "Total ${Money.format(h.charged, settings.value.currencySymbol)}",
            if (warranty > 0) "garantía $warranty días" else "",
            note.trim(),
        ).filter { it.isNotBlank() }.joinToString(" · ")
        db.repairQueries.insertEvent(h.r.id, RepairStatus.DELIVERED, text, user, now)
    }

    /** "+ Pieza del inventario" o "+ Servicio" en la orden (dentro de una transacción). Devuelve el id de la línea. */
    private fun addRepairLineLocal(op: Op.AddRepairLine, now: Long): Long {
        val r = db.repairQueries.selectById(op.repairId).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        if (RepairStatus.isClosed(r.status)) throw RuleException("La orden ${r.code} ya fue entregada")
        val p = db.productQueries.selectById(op.productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Ese producto ya no existe")
        if (op.qty <= 0) throw RuleException("La cantidad debe ser mayor que cero")
        if (op.price < 0) throw RuleException("El precio no puede ser negativo")
        if ((op.cost ?: 0) < 0) throw RuleException("El costo no puede ser negativo")
        val service = p.isService == 1L
        if (!service && p.serialized == 1L) throw RuleException("${p.fullName} lleva IMEI: se agrega al entregar el equipo")
        if (!service && p.trackStock == 1L) {
            val here = stockAt(p.id)
            if (op.qty > here + 1e-9) throw RuleException(if (here <= 0) "${p.fullName}: no hay existencias en esta sucursal" else "${p.fullName}: solo quedan ${here.fmtQty()}")
            // La pieza sale del inventario ahora, con la orden en el kárdex ("Taller REP-0142").
            consumeLots(p.id, op.qty, null, opBranch, now)
            addStockAt(p.id, -op.qty, now)
            logMove(p.id, MoveType.WORKSHOP, -op.qty, "Taller ${r.code}", now, op.user)
        }
        val cost = if (service) (op.cost ?: p.cost) else p.cost
        val free = op.free && !service
        db.repairQueries.insertLine(
            r.id, p.id, if (service) RepairLines.SERVICE else RepairLines.PART, p.fullName, p.code, op.qty, if (free) 0 else op.price, cost,
            if (free) 1 else 0, SaleDetail.clean(op.detail), p.taxable, p.taxRate, opBranch, op.user, now,
        )
        val id = lastRowId()
        tagBranch("repairLine", id)
        db.repairQueries.setStatus(r.status, now, r.id)
        db.repairQueries.insertEvent(r.id, r.status, (if (service) "Servicio: " else "Pieza: ") + "${op.qty.fmtQty()} × ${p.fullName}" + (if (free) " (sin cobrar)" else ""), op.user, now)
        return id
    }

    /** Quitar una pieza o un servicio de la orden (dentro de una transacción). */
    private fun removeRepairLineLocal(op: Op.RemoveRepairLine, now: Long) {
        val l = db.repairQueries.lineById(op.id).executeAsOneOrNull() ?: throw RuleException("Eso ya no está en la orden")
        val r = db.repairQueries.selectById(l.repairId).executeAsOneOrNull() ?: throw RuleException("La orden no existe")
        if (RepairStatus.isClosed(r.status)) throw RuleException("La orden ${r.code} ya fue entregada")
        releaseRepairLine(l, r, op.back, op.user, now)
        db.repairQueries.setStatus(r.status, now, r.id)
    }

    /**
     * Saca una línea de la orden. Una pieza [back] vuelve al inventario ("no se usó"); si no, se dañó: vuelve y sale otra
     * vez como merma (así está en el reporte de mermas a su costo). En el kárdex, con la orden.
     */
    private fun releaseRepairLine(l: com.vitrinapos.db.RepairLine, r: com.vitrinapos.db.RepairOrder, back: Boolean, user: String, now: Long) {
        val p = l.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
        val part = l.kind == RepairLines.PART
        if (part && p != null && p.trackStock == 1L && p.serialized != 1L) {
            val branch = l.branchId
            addStockAt(p.id, l.qty, now, branch)
            logMove(p.id, MoveType.WORKSHOP, l.qty, "Taller ${r.code} · no se usó", now, user, l.cost, branch)
            if (!back) {
                addStockAt(p.id, -l.qty, now, branch)
                logMove(p.id, MoveType.LOSS, -l.qty, "Se dañó en el taller · ${r.code}", now, user, l.cost, branch)
            }
        }
        db.repairQueries.deleteLine(l.id)
        val what = if (part) (if (back) "vuelve al inventario" else "se dañó, va a mermas") else "quitado"
        db.repairQueries.insertEvent(r.id, r.status, "${if (part) "Pieza" else "Servicio"}: ${l.name} · $what", user, now)
    }

    /** Inserta la venta (dentro de una transacción). Devuelve su id. */
    /** Vencimiento de una venta a crédito: el que se eligió o el plazo de Configuración. */
    fun creditDue(op: Op.RecordSale): Long = op.dueAt ?: (op.createdAt + currentSettings().creditDays.coerceAtLeast(1) * 86_400_000L)

    /** Reglas de una venta a crédito: con cliente, sin cubrirla toda con el abono y dentro del límite del cliente. */
    private fun checkCredit(op: Op.RecordSale, total: Long) {
        val clientId = op.clientId ?: throw RuleException("Para vender a crédito elige el cliente")
        if (op.received < 0) throw RuleException("El abono inicial no puede ser negativo")
        if (op.received >= total) throw RuleException("El abono cubre toda la venta: cóbrala de contado")
        // Fiados de equipos: el fiado es su propia aprobación (con contrato y cuotas), no usa el límite de crédito del cliente.
        if (op.offline || fiadoSaleOn) return
        val c = db.clientQueries.selectById(clientId).executeAsOneOrNull() ?: throw RuleException("El cliente no existe")
        if (c.creditLimit <= 0) throw RuleException("${c.name} no tiene crédito aprobado. Ponle un límite de crédito en su ficha.")
        val owed = db.saleQueries.balanceOfClient(clientId).executeAsOne()
        val sym = currentSettings().currencySymbol
        if (owed + total - op.received > c.creditLimit)
            throw RuleException("Pasa el límite de crédito de ${c.name}: debe ${Money.format(owed, sym)} y su límite es ${Money.format(c.creditLimit, sym)}")
    }

    /** Pago combinado con una parte a crédito: con cliente, con crédito aprobado y sin pasar su límite (solo cuenta esa parte). */
    private fun checkCreditPart(op: Op.RecordSale, amount: Long, insured: Long) {
        val clientId = op.clientId ?: throw RuleException("Para dejar una parte a crédito elige el cliente")
        if (insured > 0) throw RuleException("El copago de una venta con seguro se cobra en efectivo, tarjeta o transferencia")
        if (op.offline) return
        val c = db.clientQueries.selectById(clientId).executeAsOneOrNull() ?: throw RuleException("El cliente no existe")
        if (c.creditLimit <= 0) throw RuleException("${c.name} no tiene crédito aprobado. Ponle un límite de crédito en su ficha.")
        val owed = db.saleQueries.balanceOfClient(clientId).executeAsOne()
        val sym = currentSettings().currencySymbol
        if (owed + amount > c.creditLimit)
            throw RuleException("Pasa el límite de crédito de ${c.name}: debe ${Money.format(owed, sym)} y su límite es ${Money.format(c.creditLimit, sym)}")
    }

    /** Guarda una cita (dentro de la transacción): sin cruces de terapeuta ni de cabina. Devuelve su id. */
    private fun saveAppointmentLocal(op: Op.SaveAppointment, now: Long): Long {
        if (op.clientName.isBlank()) throw RuleException("Escribe el nombre del cliente")
        if (op.service.isBlank()) throw RuleException("Elige el servicio o el paquete")
        if (op.minutes !in 5..600) throw RuleException("La duración no es válida")
        val old = op.id?.let { db.agendaQueries.byId(it).executeAsOneOrNull() }
        // El horario solo se revisa si la cita es nueva o cambia de hora o de terapeuta (las viejas se pueden editar).
        if (old == null || old.startAt != op.startAt || old.minutes != op.minutes.toLong() || old.therapist != op.therapist.trim()) {
            spaHoursProblem(op.startAt, op.minutes, op.therapist.trim())?.let { throw RuleException(it) }
        }
        spaOverlapProblem(op.startAt, op.minutes, op.therapist, op.room, op.id ?: -1)?.let { throw RuleException(it) }
        // Valor de la sesión para las comisiones: el precio del servicio, o el del paquete entre sus sesiones.
        val product = op.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
        val price = product?.let { if (it.sessions > 0) it.price / it.sessions else it.price } ?: 0L
        return (if (op.id == null) {
            db.agendaQueries.insert(op.clientId, op.clientName.trim(), op.phone.trim(), op.productId, op.service.trim(), op.packageId, op.therapist.trim(), op.room.trim(),
                op.startAt, op.minutes.toLong(), AppointmentStatus.PENDING, op.note.trim(), price, op.user, now, now)
            db.agendaQueries.lastId().executeAsOne().also { tagBranch("appointment", it) }
        } else {
            old ?: throw RuleException("La cita no existe")
            if (old.status == AppointmentStatus.DONE) throw RuleException("Esta cita ya se terminó")
            db.agendaQueries.update(op.clientId, op.clientName.trim(), op.phone.trim(), op.productId, op.service.trim(), op.packageId, op.therapist.trim(), op.room.trim(),
                op.startAt, op.minutes.toLong(), op.note.trim(), price, now, op.id)
            // Recordatorio por WhatsApp (93): si pidió cambiarla y se movió de hora o de terapeuta, el aviso de la agenda se quita.
            if (old.waChangeAt != null && (old.startAt != op.startAt || old.therapist != op.therapist.trim())) db.agendaQueries.setWaChange(null, now, op.id)
            op.id
        }).also { SpaExtras.afterSave(this, op, it, now) }
    }

    /** Lo que respondió el cliente al recordatorio por WhatsApp (o el negocio quita el aviso de "quiere cambiarla"). */
    private fun setAppointmentWaLocal(op: Op.SetAppointmentWa, now: Long) {
        val a = db.agendaQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La cita no existe")
        val at = op.at.takeIf { it > 0 } ?: now
        when (op.kind) {
            Op.SetAppointmentWa.CONFIRM -> db.agendaQueries.setWaConfirmed(at, now, a.id)
            Op.SetAppointmentWa.CHANGE -> db.agendaQueries.setWaChange(at, now, a.id)
            Op.SetAppointmentWa.CLEAR -> if (a.waChangeAt != null) db.agendaQueries.setWaChange(null, now, a.id)
            else -> throw RuleException("Respuesta no válida")
        }
    }

    /**
     * Por qué una cita no puede ir a esa hora por el horario (null = sí puede): el del centro, el del terapeuta y su almuerzo,
     * sus horas bloqueadas y sus vacaciones o permisos aprobados en Recursos Humanos (92).
     */
    internal fun spaHoursProblem(startAt: Long, minutes: Int, therapist: String): String? {
        val s = currentSettings()
        val t = Time.local(startAt)
        val from = t.hour * 60 + t.minute
        val to = from + minutes
        val open = Clock.parse(s.spaOpen); val close = Clock.parse(s.spaClose)
        if (open != null && from < open) return "El centro abre a las ${Clock.label(open)}"
        if (close != null && to > close) return "El centro cierra a las ${Clock.label(close)}: la cita terminaría a las ${Clock.label(to)}"
        val staff = Therapists.parse(s.spaTherapists)
        staff.firstOrNull { it.name == therapist }?.offDuring(from, to)?.let { return "$therapist $it" }
        if (therapist.isNotBlank()) SpaAgenda.offFor(this, therapist, startAt, startAt + minutes * 60_000L, staff)?.let { return SpaAgenda.ruleText(it) }
        return null
    }

    /** Si el terapeuta o la cabina ya tienen otra cita (con los minutos para preparar la cabina entre una y otra). */
    internal fun spaOverlapProblem(startAt: Long, minutes: Int, therapist: String, room: String, ignoreId: Long): String? {
        val end = startAt + minutes * 60_000L
        val s = currentSettings()
        // Entre una cita y otra quedan [spaBuffer] minutos para preparar la cabina.
        val gap = s.spaBuffer.coerceIn(0, 60) * 60_000L
        for (o in db.agendaQueries.overlapping(end + gap, startAt - gap, ignoreId).executeAsList()) {
            val range = "${Time.time(o.startAt)} a ${Time.time(o.startAt + o.minutes * 60_000L)}"
            val tight = o.startAt < end && o.startAt + o.minutes * 60_000L > startAt
            val why = if (tight) "" else " y hacen falta ${s.spaBuffer} min entre citas"
            if (therapist.isNotBlank() && o.therapist == therapist) return "$therapist ya tiene una cita de $range (${o.clientName})$why"
            if (room.isNotBlank() && o.room == room) return "$room está ocupada de $range (${o.clientName})$why"
        }
        return null
    }

    /** Lo que impide una cita nueva a esa hora (horario, bloqueos, permisos y cruces); null = se puede. */
    internal fun spaSlotProblem(startAt: Long, minutes: Int, therapist: String, room: String): String? =
        spaHoursProblem(startAt, minutes, therapist.trim()) ?: spaOverlapProblem(startAt, minutes, therapist, room, -1)

    /** Lo corto de por qué no se puede a esa hora, para "a las 10:00 a. m. Ana ya tiene cita" (null = otra razón). */
    internal fun spaBusyWord(startAt: Long, minutes: Int, therapist: String, room: String): String? {
        val end = startAt + minutes * 60_000L
        val gap = currentSettings().spaBuffer.coerceIn(0, 60) * 60_000L
        val busy = db.agendaQueries.overlapping(end + gap, startAt - gap, -1).executeAsList()
        return when {
            therapist.isNotBlank() && busy.any { it.therapist == therapist } -> "$therapist ya tiene cita"
            room.isNotBlank() && busy.any { it.room == room } -> "$room está ocupada"
            therapist.isNotBlank() -> SpaAgenda.offFor(this, therapist, startAt, end)?.let { if (it.isLeave) "$therapist no está disponible" else "$therapist tiene bloqueado" }
            else -> null
        }
    }

    /** Cambia el estado de una cita. Al terminarla con paquete, usa la sesión y devuelve el id del uso (0 si no). */
    private fun setAppointmentStatusLocal(op: Op.SetAppointmentStatus, now: Long): Long {
        if (op.status !in AppointmentStatus.all) throw RuleException("Estado no válido")
        val a = db.agendaQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La cita no existe")
        if (a.status == AppointmentStatus.DONE && op.status != AppointmentStatus.DONE) throw RuleException("Esta cita ya se terminó")
        if (op.status == AppointmentStatus.DONE && a.status != AppointmentStatus.DONE && a.packageId != null) {
            val useId = useSessionLocal(Op.UseSession(a.packageId, a.therapist, a.room, a.note, op.deviceId, op.user, tip = op.tip), now)
            db.agendaQueries.setUse(useId, AppointmentStatus.DONE, now, a.id)
            return useId
        }
        db.agendaQueries.setStatus(op.status, now, a.id)
        if (op.status == AppointmentStatus.DONE && op.tip > 0) db.agendaQueries.setTip(op.tip, now, a.id)
        return a.useId ?: 0
    }

    // ================= Membresías =================

    /** Pausar congela lo pagado; al reanudar se corre la fecha (y la del paquete del mes) por los días de pausa. Cancelar la saca de la lista. */
    private fun setMembershipLocal(op: Op.SetMembership, now: Long) {
        val m = db.membershipQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("La membresía no existe")
        when (op.status) {
            Memberships.PAUSED -> {
                if (m.status != Memberships.ACTIVE) throw RuleException("Solo se pausa una membresía activa")
                db.membershipQueries.setStatus(Memberships.PAUSED, now, m.paidUntil, op.note.trim(), now, m.id)
            }
            Memberships.ACTIVE -> {
                if (m.status != Memberships.PAUSED) throw RuleException("Esta membresía no está pausada")
                val paused = (now - (m.pausedAt ?: now)).coerceAtLeast(0)
                val until = if (m.paidUntil > (m.pausedAt ?: now)) m.paidUntil + paused else m.paidUntil
                db.spaQueries.membershipPackages(m.clientId, m.productId).executeAsList().firstOrNull()?.let { pk ->
                    pk.expiresAt?.takeIf { it > (m.pausedAt ?: now) }?.let { db.spaQueries.setExpires(it + paused, pk.id) }
                }
                db.membershipQueries.setStatus(Memberships.ACTIVE, null, until, op.note.trim().ifBlank { m.note }, now, m.id)
            }
            Memberships.CANCELLED -> db.membershipQueries.setStatus(Memberships.CANCELLED, null, m.paidUntil, op.note.trim(), now, m.id)
            else -> throw RuleException("Estado no válido")
        }
    }

    // ================= Tarjetas de regalo =================

    private fun giftInfo(code: String): GiftCardInfo? {
        val c = db.giftQueries.cardByCode(GiftCards.normalize(code)).executeAsOneOrNull() ?: return null
        val b = db.giftQueries.batchById(c.batchId).executeAsOneOrNull() ?: return null
        return GiftCardInfo(c, b)
    }

    private fun createGiftBatchLocal(op: Op.CreateGiftBatch, now: Long): Long {
        val name = op.name.trim().ifBlank { throw RuleException("Ponle nombre al lote") }
        if (op.codes.isEmpty() || op.codes.size > GiftCards.MAX_BATCH) throw RuleException("Se pueden hacer de 1 a ${GiftCards.MAX_BATCH} tarjetas por lote")
        if (op.codes.toSet().size != op.codes.size) throw RuleException("Hay códigos repetidos")
        if (op.sold && op.price <= 0) throw RuleException("Ponle el precio de venta")
        val product = when (op.kind) {
            GiftCards.AMOUNT -> { if (op.amount <= 0) throw RuleException("Escribe el monto de la tarjeta"); null }
            GiftCards.PRODUCT -> (op.productId ?: op.items.firstOrNull()?.productId)?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
                ?: throw RuleException("Elige el producto, el servicio o el paquete")
            else -> throw RuleException("Tipo de tarjeta no válido")
        }
        if (product != null && product.active != 1L) throw RuleException("Ese producto está desactivado")
        op.expiresAt?.let { if (it in 1..now) throw RuleException("La fecha de vencimiento ya pasó") }
        // Varios productos en una tarjeta: todos deben existir, estar activos y ser artículos (no servicios).
        val items = if (op.kind == GiftCards.PRODUCT) op.items.filter { it.qty > 0 }.groupBy { it.productId }.map { (id, l) -> GiftItem(id, l.sumOf { it.qty }) } else emptyList()
        val listed = items.map { i ->
            val p = db.productQueries.selectById(i.productId).executeAsOneOrNull() ?: throw RuleException("Uno de los productos ya no existe")
            if (p.active != 1L) throw RuleException("${p.fullName} está desactivado")
            if (items.size > 1 && p.isService == 1L) throw RuleException("${p.fullName} es un servicio: una tarjeta con varios productos solo lleva artículos")
            p to i.qty
        }
        val multi = listed.size > 1 || listed.singleOrNull()?.second?.let { it != 1.0 } == true
        val first = listed.firstOrNull()?.first ?: product
        val label = if (multi) GiftItems.describe(listed.map { it.first.fullName to it.second }) else first?.fullName ?: ""
        db.giftQueries.insertBatch(name, op.kind, if (first == null) op.amount else 0, first?.id, label, if (op.sold) op.price else 0,
            if (op.sold) 1 else 0, op.codes.size.toLong(), op.expiresAt, op.template, op.title.trim(), op.message.trim(), op.background, op.user, now)
        val id = db.giftQueries.lastId().executeAsOne()
        tagBranch("giftBatch", id)
        if (multi) db.giftQueries.setItems(GiftItems.encode(items), id)
        val status = if (op.sold) GiftCards.NEW else GiftCards.ACTIVE
        for (code in op.codes) {
            if (db.giftQueries.cardByCode(code).executeAsOneOrNull() != null) throw RuleException("El código $code ya existe")
            db.giftQueries.insertCard(code, id, status, if (!op.sold && product == null) op.amount else 0, now, now)
        }
        return id
    }

    /** Revisa los depósitos pagados en línea que se descuentan de la venta (dentro de la transacción) y devuelve cuánto cubren. */
    private fun checkPrepaid(op: Op.RecordSale, left: Long): Long {
        if (op.prepaid.isEmpty()) return 0
        if (op.prepaid.toSet().size != op.prepaid.size) throw RuleException("Un depósito está dos veces")
        var sum = 0L
        for (id in op.prepaid) {
            val p = db.paymentQueries.byId(id).executeAsOneOrNull() ?: throw RuleException("Ese pago en línea no existe")
            if (p.status != Payments.APPROVED) throw RuleException("El pago en línea de ${p.clientName} está ${Payments.statusName(p.status).lowercase()}")
            if (p.saleId != null) throw RuleException("El depósito de ${p.clientName} ya se usó en otra venta")
            if (p.provider == Payments.PRACTICE && p.autoPayId != null) throw RuleException("El cobro de ${p.clientName} fue de práctica: no se cobró nada")
            sum += p.amount
        }
        if (sum > left) throw RuleException("Lo pagado en línea es más que el total de la venta")
        return sum
    }

    /** Revisa el saldo a favor con que se paga (dentro de la transacción) y devuelve cuánto cubre. [left]: lo que falta de la venta. */
    private fun checkCreditPay(op: Op.RecordSale, left: Long): Long {
        val sym = currentSettings().currencySymbol
        if (op.creditPay <= 0) {
            if (op.paymentMethod == PaymentMethods.SALDO) throw RuleException("Elige cuánto se paga con el saldo a favor")
            return 0
        }
        val client = op.clientId ?: throw RuleException("Para pagar con saldo a favor elige el cliente")
        val has = creditBalanceSync(client)
        // Sin internet ya se cobró con el saldo que el equipo conocía: no se rechaza (ver [useClientCredit]).
        if (op.creditPay > has && !op.offline) throw RuleException("El cliente solo tiene ${Money.format(has, sym)} de saldo a favor")
        if (op.creditPay > left) throw RuleException("El saldo a favor paga más que el total")
        if (op.creditPay == left && op.paymentMethod != PaymentMethods.SALDO && op.insurance == null && op.prepaid.isEmpty())
            throw RuleException("Toda la venta se paga con el saldo a favor: la forma de pago es Saldo a favor")
        if (op.creditPay < left && op.paymentMethod == PaymentMethods.SALDO) throw RuleException("Falta cobrar ${Money.format(left - op.creditPay, sym)}")
        return op.creditPay
    }

    /**
     * Lo pagado con saldo a favor sale del saldo del cliente (dentro de la transacción). Sin internet el equipo cobró con el
     * saldo que conocía: si otra caja gastó parte mientras tanto, la venta queda como se cobró, el saldo baja hasta cero
     * (nunca queda negativo) y lo de más queda en la actividad "por revisar", como un pago de más a un suplidor.
     */
    private fun useClientCredit(op: Op.RecordSale, paid: Long, saleId: Long, number: Long) {
        val client = op.clientId!!
        val take = if (op.offline) minOf(paid, creditBalanceSync(client).coerceAtLeast(0)) else paid
        if (take > 0) addClientCredit(client, -take, ClientCredits.USED, saleId, number, "", op.userName, op.deviceId, op.createdAt)
        if (take < paid) {
            val sym = currentSettings().currencySymbol
            val who = db.clientQueries.selectById(client).executeAsOneOrNull()?.name ?: op.clientName
            db.auditQueries.insert("Saldo a favor por revisar",
                ("$who usó ${Money.format(paid, sym)} de saldo sin internet pero solo tenía ${Money.format(take, sym)}: " +
                    "${Money.format(paid - take, sym)} por revisar (venta #$number).").take(400), op.userName.ifBlank { userName }, localDeviceName, op.createdAt)
        }
    }

    /** Revisa las tarjetas con que se paga (dentro de la transacción) y devuelve cuánto cubren. */
    private fun checkGiftPays(op: Op.RecordSale, total: Long, now: Long): Long {
        if (op.giftPays.isEmpty()) return 0
        if (op.giftPays.map { GiftCards.normalize(it.code) }.toSet().size != op.giftPays.size) throw RuleException("Una tarjeta de regalo está dos veces")
        var sum = 0L
        for (p in op.giftPays) {
            val g = giftInfo(p.code) ?: throw RuleException("La tarjeta ${p.code} no existe")
            // Cambiar por otro producto (84): un vale de cambio paga como una tarjeta de monto.
            val vale = g.batch.kind == ChangeVouchers.KIND
            if (g.batch.kind != GiftCards.AMOUNT && !vale) throw RuleException("La tarjeta ${g.card.code} es de un servicio: se canjea en Tarjetas de regalo")
            if (g.card.status != GiftCards.ACTIVE) throw RuleException((if (vale) "El vale ${g.card.code} está " else "La tarjeta ${g.card.code} está ") +
                (if (vale) ChangeVouchers.statusLabel(g.card.status, false) else GiftCards.statusLabel(g.card.status)).lowercase())
            g.batch.expiresAt?.takeIf { it in 1 until now }?.let { throw RuleException((if (vale) "El vale " else "La tarjeta ") + "${g.card.code} venció el ${Time.date(it)}") }
            if (p.amount <= 0 || p.amount > g.card.balance) throw RuleException("A la tarjeta ${g.card.code} le quedan ${Money.format(g.card.balance, currentSettings().currencySymbol)}")
            sum += p.amount
        }
        if (sum > total) throw RuleException("Las tarjetas de regalo pagan más que el total")
        if (sum == total && op.paymentMethod != PaymentMethods.GIFT) throw RuleException("Toda la venta se paga con tarjetas: la forma de pago es Tarjeta de regalo")
        if (sum < total && op.paymentMethod == PaymentMethods.GIFT) throw RuleException("Falta cobrar ${Money.format(total - sum, currentSettings().currencySymbol)}")
        return sum
    }

    /** Activa las tarjetas vendidas y descuenta las usadas para pagar (dentro de la transacción). */
    private fun applyGiftCards(op: Op.RecordSale, lines: List<CartLine>, saleId: Long) {
        val now = op.createdAt
        for (l in lines.filter { it.giftCode.isNotBlank() }) {
            val g = giftInfo(l.giftCode) ?: throw RuleException("La tarjeta ${l.giftCode} no existe")
            if (g.batch.sold != 1L) throw RuleException("La tarjeta ${g.card.code} es de regalo: no se vende")
            if (g.card.status != GiftCards.NEW) throw RuleException("La tarjeta ${g.card.code} ya se vendió")
            if (l.qty != 1.0) throw RuleException("Cada tarjeta de regalo se vende una vez")
            if (g.expired) throw RuleException("La tarjeta ${g.card.code} ya venció")
            db.giftQueries.sellCard(GiftCards.ACTIVE, if (g.batch.kind == GiftCards.AMOUNT) g.batch.amount else 0, saleId, now,
                if (op.giftClientId != null) op.clientName else "", op.giftFrom.trim(), now, g.card.id)
        }
        for (p in op.giftPays) {
            val g = giftInfo(p.code) ?: continue
            val left = g.card.balance - p.amount
            db.giftQueries.setCardState(if (left <= 0) GiftCards.USED else GiftCards.ACTIVE, left.coerceAtLeast(0), if (left <= 0) now else null, now, g.card.id)
            db.giftQueries.insertUse(g.card.id, saleId, p.amount, op.userName, now)
        }
    }

    /** Lo pagado con saldo a favor en una venta que ya volvió al saldo del cliente (por devoluciones o la anulación). */
    private fun creditRestored(saleId: Long): Long =
        db.clientCreditQueries.bySale(saleId).executeAsList().filter { it.kind == ClientCredits.RESTORE }.sumOf { it.amount }

    /** Al anular una venta: lo que se pagó con saldo a favor (y no ha vuelto con una devolución) vuelve al saldo del cliente. */
    private fun restoreSaleCredit(sale: Sale, note: String, user: String, device: String, now: Long) {
        val left = sale.creditPaid - creditRestored(sale.id)
        if (left > 0 && sale.clientId != null) addClientCredit(sale.clientId, left, ClientCredits.RESTORE, sale.id, sale.number, note, user, device, now)
    }

    /** Al anular una venta: las tarjetas que se vendieron vuelven a quedar sin vender y lo pagado con tarjetas vuelve a ellas. */
    private fun voidSaleGiftCards(saleId: Long, now: Long) {
        for (c in db.giftQueries.cardsOfSale(saleId).executeAsList()) {
            val b = db.giftQueries.batchById(c.batchId).executeAsOneOrNull() ?: continue
            if (c.status == GiftCards.USED || (b.kind == GiftCards.AMOUNT && c.balance < b.amount) || c.packageId != null)
                throw RuleException("La tarjeta ${c.code} ya se usó: no se puede anular la venta")
            db.giftQueries.unsellCard(if (c.status == GiftCards.VOID) GiftCards.VOID else GiftCards.NEW, 0, now, c.id)
        }
        // Lo que sobró de un vale de cambio y se devolvió en efectivo o pasó al saldo ya salió: solo vuelve lo que pagó la venta.
        for (u in db.giftQueries.usesOfSale(saleId).executeAsList().filter { it.kind.isBlank() }) {
            val c = db.giftQueries.cardById(u.cardId).executeAsOneOrNull() ?: continue
            db.giftQueries.setCardState(GiftCards.ACTIVE, c.balance + u.amount, null, now, c.id)
            db.giftQueries.setUseStatus(SpaStatus.VOID, u.id)
        }
    }

    /** Canjea una tarjeta de servicio o paquete: en el centro de masajes queda como paquete en la ficha del cliente. */
    private fun redeemGiftLocal(op: Op.RedeemGiftCard, now: Long): Long {
        val g = giftInfo(op.code) ?: throw RuleException("Esa tarjeta no existe")
        if (g.batch.kind != GiftCards.PRODUCT) throw RuleException("Esta tarjeta es de monto: se usa como pago en Vender")
        when (g.card.status) {
            GiftCards.NEW -> throw RuleException("Esta tarjeta no se ha vendido: cóbrala primero en Vender")
            GiftCards.USED -> throw RuleException("Esta tarjeta ya se canjeó el ${Time.date(g.card.usedAt ?: g.card.updatedAt)}")
            GiftCards.VOID -> throw RuleException("Esta tarjeta está anulada")
        }
        if (g.expired) throw RuleException("Esta tarjeta venció el ${Time.date(g.batch.expiresAt ?: 0)}")
        val product = g.batch.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
        var packId = 0L
        // Productos: se entregan y salen del inventario (quedan en el kárdex). Primero se revisa que haya de todos.
        if (product != null && product.isService != 1L) {
            val deliver = GiftItems.of(g.batch).mapNotNull { i -> db.productQueries.selectById(i.productId).executeAsOneOrNull()?.let { it to i.qty } }
            for ((p, q) in deliver) if (p.trackStock == 1L && stockAt(p.id) < q - 1e-9)
                throw RuleException("No hay suficiente ${p.fullName} en existencia para entregar (hacen falta ${q.fmtQty()})")
            for ((p, q) in deliver) if (p.trackStock == 1L) {
                addStockAt(p.id, -q, now)
                logMove(p.id, MoveType.GIFT, -q, "Tarjeta de regalo ${g.card.code}", now, op.user)
            }
        } else if (currentSettings().modSpa && product != null) {
            val clientId = op.clientId ?: throw RuleException("Elige el cliente que usa la tarjeta")
            val sessions = product.sessions.coerceAtLeast(1)
            val expires = listOfNotNull(g.batch.expiresAt?.takeIf { it > 0 }, product.sessionDays.takeIf { it > 0 }?.let { now + it * 86_400_000L }).maxOrNull()
            db.spaQueries.insertPackage(clientId, product.id, null, product.fullName, sessions, expires, now)
            packId = db.spaQueries.lastId().executeAsOne()
            tagBranch("clientPackage", packId)
            if (product.membership == 1L) db.spaQueries.setMembership(1, packId)
            db.spaQueries.setGiftFrom(g.card.fromName.ifBlank { "Tarjeta ${g.card.code}" }, packId)
        }
        db.giftQueries.setCardRedeemed(GiftCards.USED, op.clientId, packId.takeIf { it > 0 }, now, now, g.card.id)
        return packId
    }

    /** Usa una sesión de un paquete (dentro de la transacción). Devuelve el id del uso. */
    private fun useSessionLocal(op: Op.UseSession, now: Long): Long {
        val p = db.spaQueries.packageById(op.packageId).executeAsOneOrNull() ?: throw RuleException("El paquete no existe")
        if (p.status != SpaStatus.OK) throw RuleException("Este paquete está anulado")
        if (p.used >= p.sessions) throw RuleException("Al paquete ${p.name} no le quedan sesiones")
        p.expiresAt?.takeIf { it > 0 && it < now }?.let { throw RuleException("El paquete ${p.name} venció el ${Time.date(it)}") }
        db.spaQueries.insertUse(p.id, p.clientId, p.used + 1, op.therapist.trim(), op.room.trim(), op.note.trim(), op.user, op.deviceId, now)
        val id = db.spaQueries.lastId().executeAsOne()
        tagBranch("sessionUse", id)
        db.spaQueries.setUsed(p.used + 1, p.id)
        if (op.tip > 0) db.spaQueries.setUseTip(op.tip, id)
        return id
    }

    private fun voidSessionUseLocal(op: Op.VoidSessionUse) {
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
        val u = db.spaQueries.useById(op.id).executeAsOneOrNull() ?: throw RuleException("Esa sesión no existe")
        if (u.status != SpaStatus.OK) throw RuleException("Esa sesión ya está anulada")
        val p = db.spaQueries.packageById(u.packageId).executeAsOneOrNull() ?: throw RuleException("El paquete no existe")
        db.spaQueries.setUseStatus(SpaStatus.VOID, u.id)
        db.spaQueries.setUsed((p.used - 1).coerceAtLeast(0), p.id)
    }

    /** Recibe un abono (dentro de la transacción). Devuelve el número del recibo. */
    // ---------- Fiados de equipos (88): lo que usa FiadosRepo de la venta a crédito ----------

    /** La venta a crédito del equipo de un fiado (o la del recargo): sin el límite de crédito del cliente. */
    private var fiadoSaleOn = false
    /** La devolución de la venta de un fiado se hace al anular el fiado (desde Ventas no se puede). */
    private var fiadoReturnOn = false
    /** Al anular el fiado, lo que se queda el negocio por el uso (-1 = se devuelve todo lo que se devuelva). */
    private var fiadoKeep = -1L

    /** El recargo pagado en línea (Pagar mi cuota): ya entró a "Tarjetas por depositar" al aprobarse el cobro. */
    private var fiadoOnline = false

    /**
     * [online]: la venta del recargo que el cliente pagó en la página (con tarjeta): no pide la caja abierta y la tarjeta no
     * entra otra vez a "Tarjetas por depositar" (el cobro en línea ya entró completo al aprobarse).
     */
    internal fun fiadoSale(op: Op.RecordSale, online: Boolean = false): Long {
        fiadoSaleOn = true; fiadoOnline = online
        try {
            return if (online) withoutCashCheck { insertSale(op, number = newSaleNumber()) }
                else insertSale(op, number = newSaleNumber())
        } finally { fiadoSaleOn = false; fiadoOnline = false }
    }

    /**
     * Fiados · saldar antes: el descuento baja lo que debe la venta del fiado con una devolución de parte de la línea del
     * interés ("Financiamiento"), como cualquier devolución de una venta a crédito: rebaja Cuentas por cobrar (no sale dinero
     * de la caja) y, si la venta tiene comprobante electrónico, lleva su nota de crédito (E34) por ese monto. Devuelve lo rebajado.
     */
    /**
     * Fiados (90): baja lo que debe la venta del fiado en [amount] sin que entre ni salga dinero (equipo recuperado y lo que se
     * perdona), como una devolución de la venta a crédito: primero de la línea del interés, después del equipo y de lo demás.
     * Con comprobante electrónico lleva su nota de crédito (E34) por ese monto. Devuelve lo rebajado.
     */
    internal fun fiadoWriteDown(saleId: Long, amount: Long, reason: String, deviceId: String, user: String, now: Long, deviceFirst: Boolean = false): Long {
        val sym = currentSettings().currencySymbol
        val sale = db.saleQueries.selectById(saleId).executeAsOneOrNull()?.takeIf { it.status == SaleStatus.OK } ?: throw RuleException("La venta del fiado no existe")
        if (amount <= 0) return 0
        if (amount > sale.balance) throw RuleException("Pasa lo que debe (${Money.format(sale.balance, sym)})")
        val items = db.saleQueries.itemsBySale(saleId).executeAsList()
        val gross = items.sumOf { LineInput(it.qty, it.price, it.taxable == 1L).amount }
        val ratio = if (gross == 0L) 0.0 else sale.total.toDouble() / gross
        val prior = db.inventoryQueries.returnItemsBySale(saleId).executeAsList()
        fun isFin(i: SaleItem) = i.productId == null && i.name.startsWith("Financiamiento")
        val ordered = items.sortedBy { if (deviceFirst) (if (isFin(it)) 1 else 0) else (if (isFin(it)) 0 else 1) }
        // Cuánto le toca a cada línea (lo que le queda de su valor, en orden).
        var left = amount
        val parts = ordered.mapNotNull { i ->
            if (left <= 0) return@mapNotNull null
            val value = Math.round(LineInput(i.qty, i.price, i.taxable == 1L).amount * ratio) - prior.filter { it.saleItemId == i.id }.sumOf { it.amount }
            val take = minOf(left, value.coerceAtLeast(0))
            if (take <= 0) return@mapNotNull null
            left -= take
            Triple(i, take, value + prior.filter { it.saleItemId == i.id }.sumOf { it.amount })
        }
        if (left > 0) throw RuleException("No queda tanto por rebajar en la venta del fiado")
        var total = amount
        val original = db.fiscalQueries.docBySale(saleId).executeAsList().mainEcf()
        if (original != null) {
            val note = fiscal.issueCreditNote(sale, parts.map { (i, take, full) -> i.copy(price = if (full > 0) Math.round(i.price * take.toDouble() / full) else 0) },
                original, reason, now, discount = 0, code = 3)
            fiscal.store(note, saleId, deviceId, now)
            total = note.total.coerceIn(0, sale.balance)
        }
        db.saleQueries.setBalance(sale.balance - total, sale.id)
        db.inventoryQueries.insertReturn(saleId, total, 0, 0, PaymentMethods.CREDIT, reason.take(200), deviceId, user, now, total)
        val id = db.inventoryQueries.lastId().executeAsOne()
        tagBranch("saleReturn", id)
        var rest = total
        parts.forEachIndexed { k, (i, take, _) ->
            val a = if (k == parts.lastIndex) rest else minOf(rest, take)
            rest -= a
            db.inventoryQueries.insertReturnItem(id, i.id, null, i.name, 0.0, a, 0, "")
        }
        return total
    }

    internal fun fiadoDiscount(saleId: Long, amount: Long, reason: String, deviceId: String, user: String, now: Long): Long {
        val sym = currentSettings().currencySymbol
        val sale = db.saleQueries.selectById(saleId).executeAsOneOrNull()?.takeIf { it.status == SaleStatus.OK } ?: throw RuleException("La venta del fiado no existe")
        if (amount <= 0) return 0
        if (amount > sale.balance) throw RuleException("El descuento pasa lo que debe (${Money.format(sale.balance, sym)})")
        val item = db.saleQueries.itemsBySale(saleId).executeAsList().firstOrNull { it.productId == null && it.name.startsWith("Financiamiento") }
            ?: throw RuleException("Este fiado no tiene interés que rebajar")
        val returned = db.inventoryQueries.returnItemsBySale(saleId).executeAsList().filter { it.saleItemId == item.id }.sumOf { it.amount }
        val lineTotal = Math.round(item.qty * item.price)
        if (amount > lineTotal - returned) throw RuleException("El descuento pasa el interés que queda (${Money.format(lineTotal - returned, sym)})")
        var total = amount
        val original = db.fiscalQueries.docBySale(saleId).executeAsList().mainEcf()
        if (original != null) {
            // La nota de crédito por el monto rebajado, sobre la línea del interés (exenta).
            val note = fiscal.issueCreditNote(sale, listOf(item.copy(qty = 1.0, price = amount)), original, reason, now, discount = 0, code = 3)
            fiscal.store(note, saleId, deviceId, now)
            total = note.total.coerceIn(0, sale.balance)
        }
        db.saleQueries.setBalance(sale.balance - total, sale.id)
        db.inventoryQueries.insertReturn(saleId, total, 0, 0, PaymentMethods.CREDIT, reason.take(200), deviceId, user, now, total)
        val id = db.inventoryQueries.lastId().executeAsOne()
        tagBranch("saleReturn", id)
        db.inventoryQueries.insertReturnItem(id, item.id, null, item.name, if (item.price > 0) total.toDouble() / item.price else 0.0, total, 0, "")
        return total
    }

    internal fun fiadoCredit(op: Op.ReceiveCreditPayment, now: Long, bank: Boolean = true): Long = receivePaymentLocal(op, now, bank)

    /** [keep]: lo que se queda el negocio de lo pagado (null = nada). */
    internal fun fiadoReturn(op: Op.ReturnSale, now: Long, keep: Long?): Long {
        fiadoReturnOn = true; fiadoKeep = keep ?: -1L
        try { return returnSaleLocal(op, now) } finally { fiadoReturnOn = false; fiadoKeep = -1L }
    }

    private fun receivePaymentLocal(op: Op.ReceiveCreditPayment, now: Long, bank: Boolean = true): Long {
        if (op.amount <= 0) throw RuleException("Escribe el monto del abono")
        if (op.method !in PaymentMethods.all) throw RuleException("Elige cómo paga")
        val sales = if (op.saleId != null) listOfNotNull(db.saleQueries.selectById(op.saleId).executeAsOneOrNull()?.takeIf { it.status == SaleStatus.OK && it.balance > 0 })
            else db.saleQueries.openByClient(op.clientId ?: throw RuleException("Elige el cliente")).executeAsList()
        val owed = sales.sumOf { it.balance }
        val sym = currentSettings().currencySymbol
        // Cobrado sin internet: el dinero ya se recibió. Si mientras tanto otra caja cobró lo mismo, no se rechaza (se
        // perdería de vista): se aplica lo que se debe y lo demás queda anotado, y el efectivo de más entra a la caja.
        val extra = if (op.offline) (op.amount - owed.coerceAtLeast(0)).coerceAtLeast(0) else 0L
        if (!op.offline && owed <= 0) throw RuleException("No hay nada pendiente por cobrar")
        if (!op.offline && op.amount > owed) throw RuleException("El abono pasa lo que debe (${Money.format(owed, sym)})")
        if (op.method == PaymentMethods.CASH && currentSettings().requireCash && db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() == null)
            throw RuleException("Para cobrar en efectivo abre la caja de este equipo")
        val number = db.creditQueries.nextNumber().executeAsOne()
        if (extra > 0) {
            val who = op.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull()?.name }
                ?: sales.firstOrNull()?.clientName ?: op.saleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull()?.clientName } ?: "el cliente"
            val text = "$who pagó ${Money.format(extra, sym)} de más (cobrado sin internet, ya se debía menos). Devuélveselo o anótalo a su favor."
            db.auditQueries.insert("Abono de más para revisar", text.take(400), op.user, localDeviceName, now)
            if (op.method == PaymentMethods.CASH) db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()?.let {
                db.cashSessionQueries.insertMove(it.id, CashMoveType.IN, extra, "Abono de más de $who (por revisar)".take(200), op.user, now)
            }
        }
        var left = op.amount - extra
        for (sale in sales) {
            if (left <= 0) break
            val a = minOf(left, sale.balance)
            db.creditQueries.insert(number, sale.clientId, sale.id, a, op.method, op.note.trim(), op.user, op.deviceId, now)
            tagBranch("creditPayment", db.creditQueries.lastId().executeAsOne())
            db.saleQueries.setBalance(sale.balance - a, sale.id)
            left -= a
            // Fiados de equipos: si era la venta de un fiado y ya no debe nada, queda saldado.
            fiadoAfterCredit(sale.id, now)
        }
        // Por transferencia: entra al banco por confirmar; con tarjeta, a "Tarjetas por depositar".
        if (bank) bankForCredit(number, op.method, op.amount, op.accountId,
            sales.firstOrNull()?.clientName ?: op.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull()?.name } ?: "", op.deviceId, op.user, now)
        return number
    }

    /** Anula un recibo de abono: lo abonado vuelve a deberse. Si fue en efectivo en otro turno, el dinero sale de la caja de hoy. */
    private fun voidPaymentLocal(op: Op.VoidCreditPayment, now: Long) {
        if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
        val rows = db.creditQueries.byNumber(op.number).executeAsList().filter { it.status == CreditStatus.OK }
        if (rows.isEmpty()) throw RuleException("Ese recibo no existe o ya está anulado")
        for (r in rows) {
            val sale = db.saleQueries.selectById(r.saleId).executeAsOneOrNull() ?: continue
            if (sale.status == SaleStatus.OK) db.saleQueries.setBalance(sale.balance + r.amount, sale.id)
        }
        refundCashPayments(rows, op.deviceId, "Anulación del recibo #${op.number} · ${op.reason.trim()}", op.user, now)
        db.bankQueries.voidByCredit(op.number)
        db.creditQueries.setStatusByNumber(CreditStatus.VOID, op.number)
        fiadoAfterCreditVoid(op.number, now)
    }

    /** Abonos en efectivo de turnos anteriores que se devuelven: salen de la caja abierta de hoy. */
    private fun refundCashPayments(rows: List<com.vitrinapos.db.CreditPayment>, device: String, note: String, user: String, now: Long) {
        val session = device.takeIf { it.isNotBlank() }?.let { db.cashSessionQueries.selectOpen(it).executeAsOneOrNull() } ?: return
        val amount = rows.filter { it.method == PaymentMethods.CASH && it.createdAt < session.openedAt }.sumOf { it.amount }
        if (amount > 0) db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, amount, note, user, now)
    }

    // ---------- Caja y bancos (Fase 1): pago combinado, cuentas y movimientos ----------

    /** Cómo queda un cobro con varias formas: el texto de la forma, cada parte, lo recibido, el vuelto y lo que queda a crédito. */
    private class PayPlan(val method: String, val parts: List<PayPart>, val received: Long, val change: Long, val credit: Long)

    private fun payPlan(op: Op.RecordSale, due: Long): PayPlan {
        var parts = op.pays.filter { it.amount != 0L }
        // Sin conexión ya se cobró: si el total cambió por centavos al llegar, la diferencia va al efectivo (o a la primera forma).
        if (op.offline && parts.isNotEmpty()) {
            val diff = due - parts.sumOf { it.amount }
            val i = parts.indexOfFirst { it.method == PaymentMethods.CASH }.takeIf { it >= 0 } ?: 0
            if (diff != 0L && parts[i].amount + diff > 0) parts = parts.toMutableList().also { it[i] = it[i].copy(amount = it[i].amount + diff) }
        }
        Banks.problem(parts, due, currentSettings().currencySymbol)?.let { throw RuleException(it) }
        val cashPart = parts.firstOrNull { it.method == PaymentMethods.CASH }
        val cashIn = cashPart?.let { if (it.received > 0) it.received else it.amount } ?: 0L
        return PayPlan(
            Banks.methodOf(parts), parts.map { if (it.method == PaymentMethods.CASH) it.copy(received = cashIn) else it },
            received = parts.filter { it.method != PaymentMethods.CREDIT && it.method != PaymentMethods.CASH }.sumOf { it.amount } + cashIn,
            change = cashPart?.let { cashIn - it.amount } ?: 0L,
            credit = parts.filter { it.method == PaymentMethods.CREDIT }.sumOf { it.amount },
        )
    }

    /** La fila de una venta de una sola forma (como se cobraba antes): la forma con lo que faltaba por cobrar. */
    private fun singlePart(op: Op.RecordSale, due: Long, received: Long): List<PayPart> {
        if (due <= 0 || op.paymentMethod == PaymentMethods.GIFT) return emptyList()
        val one = op.pays.singleOrNull()
        return listOf(when (op.paymentMethod) {
            PaymentMethods.CASH -> PayPart(PaymentMethods.CASH, due, received.coerceAtLeast(due))
            else -> PayPart(op.paymentMethod, due, accountId = one?.accountId, ref = one?.ref ?: "")
        })
    }

    /** Guarda cada forma de pago de la venta; la transferencia entra por confirmar a su banco y la tarjeta, a "Tarjetas por depositar". */
    private fun savePays(op: Op.RecordSale, saleId: Long, parts: List<PayPart>, number: Long) {
        for (p in parts) {
            if (p.amount <= 0) continue
            val ref = p.ref.trim().take(40)
            val acc = when (p.method) {
                PaymentMethods.TRANSFER -> transferAccount(p.accountId)
                // El recargo de un fiado pagado en línea: la tarjeta ya entró a "Tarjetas por depositar" con el cobro.
                PaymentMethods.CARD -> if (fiadoOnline) null else cardsAccount(op.createdAt)
                else -> null
            }
            val status = if (p.method == PaymentMethods.TRANSFER && acc != null) Banks.PENDING else Banks.OK
            db.bankQueries.insertPay(saleId, p.method, p.amount, if (p.method == PaymentMethods.CASH) p.received.coerceAtLeast(p.amount) else 0, acc?.id, ref, status, op.createdAt)
            val payId = db.bankQueries.lastId().executeAsOne()
            tagBranch("salePay", payId)
            if (acc != null) addBankMove(acc.id, p.amount, Banks.SALE, status, saleId, payId, null, ref, "Venta #$number · ${p.method}", op.deviceId, op.userName, op.createdAt)
        }
    }

    /** Un abono por transferencia entra por confirmar a su banco; con tarjeta, a "Tarjetas por depositar". */
    private fun bankForCredit(number: Long, method: String, amount: Long, accountId: Long?, who: String, device: String, user: String, at: Long) {
        if (amount <= 0) return
        val acc = when (method) {
            PaymentMethods.TRANSFER -> transferAccount(accountId) ?: return
            PaymentMethods.CARD -> cardsAccount(at)
            else -> return
        }
        val status = if (method == PaymentMethods.TRANSFER) Banks.PENDING else Banks.OK
        addBankMove(acc.id, amount, Banks.CREDIT, status, null, null, number, "", listOf("Abono #$number", who).filter { it.isNotBlank() }.joinToString(" · "), device, user, at)
    }

    /** Reembolso por transferencia o tarjeta: sale de la cuenta a donde entró la venta (o de la predeterminada). */
    private fun bankRefunds(sale: Sale, parts: List<PayPart>, reason: String, device: String, user: String, now: Long) {
        val pays = db.bankQueries.paysBySale(sale.id).executeAsList()
        for (p in parts) {
            if (p.amount <= 0) continue
            val acc = when (p.method) {
                PaymentMethods.TRANSFER -> transferAccount(p.accountId ?: pays.firstOrNull { it.method == PaymentMethods.TRANSFER }?.accountId)
                PaymentMethods.CARD -> cardsAccount(now)
                else -> null
            } ?: continue
            addBankMove(acc.id, -p.amount, Banks.REFUND, Banks.OK, sale.id, null, null, "", "Devolución venta #${sale.number} · $reason".take(160), device, user, now)
        }
    }

    internal fun addBankMove(accountId: Long, amount: Long, kind: String, status: String, saleId: Long?, payId: Long?, creditNumber: Long?,
                            doc: String, note: String, device: String, user: String, at: Long,
                            method: String = "", link: String = "", category: String = ""): Long {
        db.bankQueries.insertMove(accountId, amount, kind, status, saleId, payId, creditNumber, doc, note.take(200), device, user, at, method, link, category)
        return db.bankQueries.lastId().executeAsOne().also { tagBranch("bankMove", it) }
    }

    /** La cuenta para una transferencia: la elegida (si es un banco activo) o la predeterminada. Null si no hay bancos. */
    internal fun transferAccount(id: Long?): com.vitrinapos.db.BankAccount? {
        val all = db.bankQueries.accounts().executeAsList().filter { it.kind == Banks.BANK && it.active == 1L }
        return all.firstOrNull { it.id == id } ?: all.firstOrNull { it.isDefault == 1L } ?: all.firstOrNull()
    }

    /** "Tarjetas por depositar": la crea la primera vez que hace falta. */
    internal fun cardsAccount(now: Long): com.vitrinapos.db.BankAccount {
        db.bankQueries.accounts().executeAsList().firstOrNull { it.kind == Banks.CARDS && it.active == 1L }?.let { return it }
        db.bankQueries.insertAccount(Banks.CARDS, "Tarjetas por depositar", "", "", 0, 1, 0, "", now, now)
        val id = db.bankQueries.lastId().executeAsOne()
        tagBranch("bankAccount", id)
        return db.bankQueries.accountById(id).executeAsOne()
    }

    private fun accountBalance(a: com.vitrinapos.db.BankAccount): Long =
        a.opening + (db.bankQueries.balances().executeAsList().firstOrNull { it.accountId == a.id }?.amount ?: 0L)

    private fun saveBankAccountLocal(op: Op.SaveBankAccount, now: Long): Long {
        if (op.kind != Banks.BANK && op.kind != Banks.CARDS) throw RuleException("Tipo de cuenta no válido")
        val name = op.name.trim().take(60).ifBlank { if (op.kind == Banks.CARDS) "Tarjetas por depositar" else throw RuleException("Escribe el nombre del banco") }
        val last4 = Banks.cleanLast4(op.last4)
        val type = if (op.kind == Banks.BANK) op.accountType.takeIf { it == Banks.CHECKING || it == Banks.SAVINGS } ?: Banks.CHECKING else ""
        val all = db.bankQueries.accounts().executeAsList()
        all.firstOrNull { it.id != op.id && it.active == 1L && it.kind == op.kind && it.name.equals(name, true) && it.last4 == last4 }
            ?.let { throw RuleException("Ya tienes la cuenta ${Banks.short(it)}") }
        if (op.kind == Banks.CARDS && op.active && all.any { it.id != op.id && it.kind == Banks.CARDS && it.active == 1L })
            throw RuleException("Ya tienes la cuenta de tarjetas por depositar")
        val id = if (op.id == null) {
            db.bankQueries.insertAccount(op.kind, name, type, last4, op.opening, if (op.active) 1 else 0, 0, op.note.trim().take(200), now, now)
            db.bankQueries.lastId().executeAsOne().also { tagBranch("bankAccount", it) }
        } else {
            val old = db.bankQueries.accountById(op.id).executeAsOneOrNull() ?: throw RuleException("Esa cuenta no existe")
            if (old.kind != op.kind) throw RuleException("No se puede cambiar el tipo de una cuenta")
            db.bankQueries.updateAccount(name, type, last4, op.opening, if (op.active) 1 else 0, op.note.trim().take(200), now, op.id)
            op.id
        }
        // Un solo banco predeterminado para las transferencias: el que se marcó, o el primero que se crea.
        if (op.kind == Banks.BANK) {
            val banks = db.bankQueries.accounts().executeAsList().filter { it.kind == Banks.BANK && it.active == 1L }
            val want = when {
                op.active && op.isDefault -> id
                banks.any { it.isDefault == 1L && it.id != id } -> banks.first { it.isDefault == 1L && it.id != id }.id
                op.active -> id
                else -> banks.firstOrNull()?.id
            }
            db.bankQueries.accounts().executeAsList().filter { it.kind == Banks.BANK }.forEach { a ->
                val d = if (a.id == want) 1L else 0L
                if (a.isDefault != d) db.bankQueries.setDefault(d, now, a.id)
            }
            // Con el primer banco aparece también "Tarjetas por depositar".
            cardsAccount(now)
        }
        return id
    }

    private fun depositLocal(op: Op.DepositCash, now: Long): Long {
        if (op.amount <= 0) throw RuleException("Escribe el monto a depositar")
        val acc = db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.takeIf { it.kind == Banks.BANK && it.active == 1L }
            ?: throw RuleException("Elige el banco donde se deposita")
        val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() ?: throw RuleException("La caja de este equipo está cerrada")
        val inCash = expectedCashSync(session)
        if (op.amount > inCash) throw RuleException("En la caja solo hay ${Money.format(inCash, currentSettings().currencySymbol)}")
        val at = deviceTime(op.at, now)
        val doc = op.doc.trim().take(30)
        val moveId = addBankMove(acc.id, op.amount, Banks.DEPOSIT, Banks.OK, null, null, null, doc,
            listOf("Depósito de caja", op.note.trim()).filter { it.isNotBlank() }.joinToString(" · "), op.deviceId, op.user, at)
        db.cashSessionQueries.insertMove(session.id, CashMoveType.DEPOSIT, op.amount,
            listOf("A ${Banks.short(acc)}", if (doc.isNotBlank()) "boleta $doc" else "").filter { it.isNotBlank() }.joinToString(" · "), op.user, at)
        db.cashSessionQueries.setLastMove("", "bank:$moveId")
        return moveId
    }

    private fun moveMoneyLocal(op: Op.MoveMoney, now: Long): Long {
        if (op.amount <= 0) throw RuleException("Escribe el monto")
        if (op.fromId == op.toId) throw RuleException("Elige dos cuentas distintas")
        val from = db.bankQueries.accountById(op.fromId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Elige de qué cuenta sale")
        val to = db.bankQueries.accountById(op.toId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Elige a qué cuenta entra")
        val have = accountBalance(from)
        if (op.amount > have) throw RuleException("En ${Banks.short(from)} solo hay ${Money.format(have, currentSettings().currencySymbol)}")
        val at = deviceTime(op.at, now)
        val note = op.note.trim()
        val out = addBankMove(from.id, -op.amount, Banks.MOVE, Banks.OK, null, null, null, "", listOf("A ${Banks.short(to)}", note).filter { it.isNotBlank() }.joinToString(" · "), "", op.user, at)
        val inId = addBankMove(to.id, op.amount, Banks.MOVE, Banks.OK, null, null, null, "", listOf("De ${Banks.short(from)}", note).filter { it.isNotBlank() }.joinToString(" · "), "", op.user, at)
        if (from.kind == Banks.CARDS) markMovedCards(db.bankQueries.moveById(out).executeAsOne(), to.id)
        return inId
    }

    /**
     * Dinero que se pasó desde "Tarjetas por depositar" con "Mover entre cuentas": los cobros más viejos (de antes del
     * movimiento) que cubre ese monto quedan como depositados, para que no vuelvan a salir en "Registrar depósito". El
     * último entra si el monto cubre al menos la mitad (así se marca también cuando se movió lo que llegó, ya sin la
     * comisión). Queda un depósito "movido" sin comisión ni gasto, y el movimiento queda enlazado para no repetirlo.
     * No cambia ningún monto. Devuelve cuántos cobros se marcaron.
     */
    private fun markMovedCards(out: com.vitrinapos.db.BankMove, bankId: Long): Int {
        val amount = -out.amount
        val picked = mutableListOf<com.vitrinapos.db.BankMove>()
        var covered = 0L
        for (m in db.bankQueries.unsettled(out.accountId).executeAsList()) {
            if (m.createdAt > out.createdAt || covered >= amount) break
            val left = amount - covered
            if (m.amount <= left) { picked += m; covered += m.amount; continue }
            if (left * 2 >= m.amount) { picked += m; covered += m.amount }
            break
        }
        if (picked.isEmpty()) { db.bankQueries.setMoveLink("settle:0", out.id); return 0 }
        db.bankQueries.insertSettle(out.accountId, bankId, "", covered, 0.0, 0, 0, 0, amount, picked.size.toLong(),
            picked.minOf { it.createdAt }, picked.maxOf { it.createdAt }, "", "", out.userName, out.createdAt)
        val id = db.bankQueries.lastId().executeAsOne().also { tagBranch("cardSettle", it, out.branchId) }
        db.bankQueries.setSettleStatus(Banks.MOVED, id)
        picked.forEach { db.bankQueries.setSettle(id, it.id) }
        db.bankQueries.setMoveLink("settle:$id", out.id)
        return picked.size
    }

    /**
     * Arreglo al abrir: lo que se movió desde las tarjetas antes de que existiera [markMovedCards] (Fase 1) marca ahora sus
     * cobros, del movimiento más viejo al más nuevo. Solo la base que guarda los datos (sola, principal o la nube; los
     * equipos conectados lo reciben con los cambios); no cambia montos y no se repite.
     */
    fun markOldCardMoves(): Int {
        if (closed || role == NetRole.CLIENT || role == NetRole.CLOUD) return 0
        return locked {
            db.transactionWithResult {
                db.bankQueries.cardMovesToMark().executeAsList().sumOf { out ->
                    // Su pareja (la entrada al banco) se guardó justo después.
                    val pair = db.bankQueries.moveById(out.id + 1).executeAsOneOrNull()?.takeIf { it.kind == Banks.MOVE && it.amount == -out.amount }
                    markMovedCards(out, pair?.accountId ?: 0L)
                }
            }
        }
    }

    /**
     * Revisión de una transferencia. Llegó: queda confirmada (con quién y cuándo). No llegó: deja de contar en el banco, la
     * venta queda en rojo y, si tiene cliente, el monto pasa a lo que debe (cuenta por cobrar); a consumidor final queda en
     * "Transferencias que no llegaron" hasta que alguien la resuelva a mano. Un abono que no llegó se anula (vuelve a deberse).
     */
    private fun checkTransferLocal(op: Op.CheckTransfer, now: Long) {
        val m = db.bankQueries.moveById(op.moveId).executeAsOneOrNull() ?: throw RuleException("Ese movimiento no existe")
        val at = deviceTime(op.at, now)
        val pay = m.payId?.let { db.bankQueries.payById(it).executeAsOneOrNull() }
        val sale = (m.saleId ?: pay?.saleId)?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }
        val sym = currentSettings().currencySymbol
        val what = listOfNotNull(sale?.let { "Venta #${it.number}" }, m.creditNumber?.let { "Abono #$it" }, sale?.clientName, Money.format(m.amount, sym)).joinToString(" · ")
        when (op.status) {
            Banks.CONFIRMED -> {
                if (m.status != Banks.PENDING && m.status != Banks.MISSING) throw RuleException("Esa transferencia ya se revisó")
                if (m.status == Banks.MISSING && m.creditNumber != null) throw RuleException("Ese abono se anuló cuando se dijo que no llegó: cóbralo otra vez en Por cobrar")
                if (m.status == Banks.MISSING && m.link.startsWith("debtPay:")) throw RuleException("Ese abono se anuló cuando se dijo que no llegó: cóbralo otra vez en Por cobrar")
                // Llegó después de marcarla "No llegó": lo que se le pasó al cliente como deuda se quita.
                if (m.status == Banks.MISSING && sale != null && sale.clientId != null && sale.status == SaleStatus.OK)
                    db.saleQueries.setBalance((sale.balance - m.amount).coerceAtLeast(0), sale.id)
                db.bankQueries.setMoveStatus(Banks.OK, op.user, at, m.id)
                pay?.let { db.bankQueries.setPayStatus(Banks.CONFIRMED, op.user, at, it.id) }
            }
            Banks.MISSING -> {
                if (m.status != Banks.PENDING) throw RuleException("Esa transferencia ya se revisó")
                db.bankQueries.setMoveStatus(Banks.MISSING, op.user, at, m.id)
                pay?.let { db.bankQueries.setPayStatus(Banks.MISSING, op.user, at, it.id) }
                val note = op.note.trim()
                when {
                    // Deudas sin venta: el abono que no llegó se anula (vuelve a deberse).
                    m.link.startsWith("debtPay:") -> {
                        m.link.removePrefix("debtPay:").toLongOrNull()?.let { db.debtQueries.payById(it).executeAsOneOrNull() }?.takeIf { it.status == Banks.OK }?.let { p ->
                            voidDebtPayLocal(Op.VoidDebtPayment(p.id, p.personal == 1L, "La transferencia no llegó", op.deviceId, op.user), now)
                        }
                        db.auditQueries.insert("Transferencia no recibida", "$what · el abono de la deuda se anuló y vuelve a deberse" + if (note.isNotBlank()) " · $note" else "", op.user, localDeviceName, now)
                    }
                    m.creditNumber != null -> {
                        if (db.creditQueries.byNumber(m.creditNumber).executeAsList().any { it.status == CreditStatus.OK })
                            voidPaymentLocal(Op.VoidCreditPayment(m.creditNumber, "La transferencia no llegó", op.deviceId, op.user), now)
                        db.auditQueries.insert("Transferencia no recibida", "$what · el abono se anuló y vuelve a deberse" + if (note.isNotBlank()) " · $note" else "", op.user, localDeviceName, now)
                    }
                    sale != null && sale.clientId != null && sale.status == SaleStatus.OK -> {
                        db.saleQueries.setCredit(sale.balance + m.amount, sale.dueAt ?: now, sale.id)
                        db.auditQueries.insert("Transferencia no recibida", "$what · pasa a lo que debe el cliente" + if (note.isNotBlank()) " · $note" else "", op.user, localDeviceName, now)
                    }
                    else -> db.auditQueries.insert("Transferencia no recibida", "$what · consumidor final: resuélvela en Caja y bancos" + if (note.isNotBlank()) " · $note" else "", op.user, localDeviceName, now)
                }
            }
            Banks.RESOLVED -> {
                if (m.status != Banks.MISSING) throw RuleException("Solo se resuelve a mano una transferencia que no llegó")
                if (op.note.isBlank()) throw RuleException("Escribe cómo se resolvió")
                db.bankQueries.setMoveStatus(Banks.RESOLVED, op.user, at, m.id)
                pay?.let { db.bankQueries.setPayStatus(Banks.RESOLVED, op.user, at, it.id) }
                db.auditQueries.insert("Transferencia resuelta a mano", "$what · ${op.note.trim()}".take(400), op.user, localDeviceName, now)
            }
            else -> throw RuleException("Estado no válido")
        }
    }

    // ---------- Caja y bancos (Fase 2): pagar desde un banco, tarjetas, efectivo para la caja y cuadre ----------

    /**
     * Un pago que sale de un banco, con su forma y su referencia. Si según Vitrina el banco no alcanza, se paga igual:
     * el saldo de Vitrina puede estar atrasado (transferencias por confirmar, cargos que todavía no se anotan) y el
     * pago ya se hizo en el banco. La pantalla avisa antes y el cuadre con el estado de cuenta lo pone al día.
     */
    internal fun bankOut(from: PayFrom, amount: Long, kind: String, link: String, note: String, device: String, user: String, at: Long, category: String = ""): Long {
        if (amount <= 0) throw RuleException("El monto debe ser mayor que cero")
        val acc = db.bankQueries.accountById(from.accountId).executeAsOneOrNull()?.takeIf { it.kind == Banks.BANK && it.active == 1L }
            ?: throw RuleException("Elige el banco de donde sale el dinero")
        val method = from.method.takeIf { it in Banks.forms } ?: Banks.FORM_TRANSFER
        return addBankMove(acc.id, -amount, kind, Banks.OK, null, null, null, from.ref.trim().take(40), note, device, user.ifBlank { userName }, at, method, link, category.trim().take(40))
    }

    /** La fecha que dice el banco (al cuadrar puede ser de semanas atrás): hasta un año atrás y no en el futuro. */
    private fun bankDate(at: Long?, now: Long): Long = at?.coerceIn(now - 400L * 86_400_000L, now + 86_400_000L) ?: now

    private fun bankEntryLocal(op: Op.BankEntry, now: Long): Long {
        if (op.amount <= 0) throw RuleException("Escribe el monto")
        val note = op.note.trim().take(160).ifBlank { throw RuleException(if (op.income) "Escribe de qué es la entrada" else "Escribe qué se pagó") }
        val at = bankDate(op.at, now)
        if (!op.income) return bankOut(PayFrom(op.accountId, op.method, op.ref), op.amount, Banks.EXPENSE, "", note, "", op.user, at, op.category)
        val acc = db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.takeIf { it.kind == Banks.BANK && it.active == 1L }
            ?: throw RuleException("Elige el banco")
        return addBankMove(acc.id, op.amount, Banks.INCOME, Banks.OK, null, null, null, op.ref.trim().take(40), note, "", op.user, at, op.method.takeIf { it in Banks.forms } ?: "", "", op.category.trim().take(40))
    }

    /** Sacar efectivo del banco: sale del banco y entra a la caja abierta del equipo (cuenta en el cierre como una entrada). */
    private fun cashFromBankLocal(op: Op.CashFromBank, now: Long): Long {
        if (op.amount <= 0) throw RuleException("Escribe cuánto sacas")
        val acc = db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.takeIf { it.kind == Banks.BANK && it.active == 1L }
            ?: throw RuleException("Elige el banco de donde sale el efectivo")
        val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()
            ?: throw RuleException("La caja de este equipo está cerrada: ábrela para recibir el efectivo")
        val at = deviceTime(op.at, now)
        val note = op.note.trim().take(120)
        val id = addBankMove(acc.id, -op.amount, Banks.WITHDRAW, Banks.OK, null, null, null, op.ref.trim().take(40),
            listOf("Efectivo para la caja", note).filter { it.isNotBlank() }.joinToString(" · "), op.deviceId, op.user, at, link = "cash:${session.id}")
        db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, op.amount, listOf("Del banco ${Banks.short(acc)}", note).filter { it.isNotBlank() }.joinToString(" · "), op.user, at)
        db.cashSessionQueries.setLastMove("", "bank:$id")
        return id
    }

    /**
     * Llegó el depósito de las tarjetas. De "Tarjetas por depositar" sale lo cobrado (bruto) en dos partes: lo que llegó al
     * banco (pasa al banco, no es gasto) y lo que se quedó el procesador (comisión, su ITBIS y la retención: gasto
     * "Comisiones de tarjetas"). Cada cobro queda marcado para que no se vuelva a depositar.
     */
    private fun settleCardsLocal(op: Op.SettleCards, now: Long): Long {
        val sym = currentSettings().currencySymbol
        val cards = db.bankQueries.accountById(op.cardsId).executeAsOneOrNull()?.takeIf { it.kind == Banks.CARDS } ?: throw RuleException("Esa cuenta de tarjetas no existe")
        val bank = db.bankQueries.accountById(op.bankId).executeAsOneOrNull()?.takeIf { it.kind == Banks.BANK && it.active == 1L }
            ?: throw RuleException("Elige el banco donde llegó el depósito")
        val ids = op.moveIds.distinct()
        if (ids.isEmpty()) throw RuleException("Marca los cobros que llegaron")
        val moves = ids.map { db.bankQueries.moveById(it).executeAsOneOrNull() ?: throw RuleException("Uno de esos cobros ya no existe: vuelve a abrir la pantalla") }
        moves.forEach { m ->
            if (m.accountId != cards.id) throw RuleException("Uno de esos cobros no es de ${cards.name}")
            if (m.settleId != null) throw RuleException("Uno de esos cobros ya se depositó (lo registró otro equipo): vuelve a abrir la pantalla")
            if (m.status != Banks.OK) throw RuleException("Uno de esos cobros se anuló: vuelve a abrir la pantalla")
        }
        val gross = moves.sumOf { it.amount }
        if (gross <= 0) throw RuleException("Los cobros marcados no suman nada")
        if (gross != op.gross) throw RuleException("Los cobros marcados suman ${Money.format(gross, sym)}: revisa el depósito")
        if (op.fee < 0 || op.feeTax < 0 || op.retention < 0) throw RuleException("Lo que llegó al banco es más de lo cobrado: revisa el monto")
        if (op.net <= 0) throw RuleException("Escribe cuánto llegó al banco")
        if (op.fee + op.feeTax + op.retention + op.net != gross) throw RuleException("La comisión, su ITBIS, la retención y lo que llegó deben sumar ${Money.format(gross, sym)}")
        if (op.feePct !in 0.0..20.0) throw RuleException("La comisión va de 0 a 20 %")
        val at = deviceTime(op.at, now)
        val processor = op.processor.trim().take(30)
        val doc = op.doc.trim().take(40)
        db.bankQueries.insertSettle(cards.id, bank.id, processor, gross, op.feePct, op.fee, op.feeTax, op.retention, op.net, moves.size.toLong(),
            moves.minOf { it.createdAt }, moves.maxOf { it.createdAt }, doc, Banks.CARD_FEES, op.user, at)
        val id = db.bankQueries.lastId().executeAsOne().also { tagBranch("cardSettle", it) }
        moves.forEach { db.bankQueries.setSettle(id, it.id) }
        val who = processor.ifBlank { "las tarjetas" }
        addBankMove(cards.id, -op.net, Banks.SETTLE, Banks.OK, null, null, null, doc, "Depósito de $who a ${Banks.short(bank)}", "", op.user, at, link = "settle:$id")
        val costs = op.fee + op.feeTax + op.retention
        if (costs > 0) addBankMove(cards.id, -costs, Banks.FEE, Banks.OK, null, null, null, doc,
            listOf("Comisión de $who", "ITBIS ${Money.format(op.feeTax, sym)}".takeIf { op.feeTax > 0 }, "retención ${Money.format(op.retention, sym)}".takeIf { op.retention > 0 })
                .filterNotNull().joinToString(" · "), "", op.user, at, link = "settle:$id", category = Banks.CARD_FEES)
        addBankMove(bank.id, op.net, Banks.SETTLE, Banks.OK, null, null, null, doc, "Depósito de $who (${moves.size} cobros)", "", op.user, at, link = "settle:$id")
        // La comisión y el procesador quedan guardados en la cuenta de tarjetas para la próxima vez.
        db.bankQueries.setCardFee(op.feePct, processor.ifBlank { cards.processor }, now, cards.id)
        return id
    }

    /**
     * Termina el cuadre: guarda las filas del estado de cuenta (no el archivo), el saldo del banco y la diferencia, y las
     * transferencias por confirmar que salieron en el banco quedan confirmadas.
     */
    private fun finishReconLocal(op: Op.FinishRecon, now: Long): Long {
        val acc = db.bankQueries.accountById(op.accountId).executeAsOneOrNull()?.takeIf { it.kind == Banks.BANK } ?: throw RuleException("Elige el banco que cuadras")
        if (op.rows.isEmpty()) throw RuleException("El estado de cuenta no tiene movimientos")
        if (op.toAt < op.fromAt) throw RuleException("Revisa las fechas del estado de cuenta")
        val rows = op.rows.take(5000)
        db.bankQueries.insertRecon(acc.id, op.fromAt, op.toAt, op.bankBalance, op.appBalance,
            rows.count { it.status == BankReconcile.MATCH }.toLong(), rows.count { it.status == BankReconcile.ONLY_BANK }.toLong(),
            rows.count { it.status == BankReconcile.ONLY_APP }.toLong(), Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ReconRow.serializer()), rows),
            op.fileName.trim().take(80), op.user, now)
        val id = db.bankQueries.lastId().executeAsOne().also { tagBranch("bankRecon", it) }
        var confirmed = 0
        for (mid in op.matched.distinct()) {
            val m = db.bankQueries.moveById(mid).executeAsOneOrNull() ?: continue
            if (m.accountId != acc.id) continue
            if (m.status == Banks.PENDING) {
                checkTransferLocal(Op.CheckTransfer(m.id, Banks.CONFIRMED, "Salió en el estado de cuenta", op.deviceId, op.user, now), now)
                confirmed++
            }
            if (m.status == Banks.OK || m.status == Banks.PENDING) db.bankQueries.setRecon(id, m.id)
        }
        val sym = currentSettings().currencySymbol
        db.auditQueries.insert("Cuadre del banco", "${Banks.short(acc)} · saldo del banco ${Money.format(op.bankBalance, sym)} · en Vitrina ${Money.format(op.appBalance, sym)}" +
            (if (confirmed > 0) " · $confirmed transferencias confirmadas" else ""), op.user, localDeviceName, now)
        return id
    }

    // Lo que piden las pantallas.

    /** Gasto pagado desde un banco ([income] = una entrada que no es venta). [at] = la fecha del banco. */
    suspend fun bankEntry(accountId: Long, amount: Long, note: String, category: String = "", method: String = Banks.FORM_TRANSFER, ref: String = "",
                          income: Boolean = false, at: Long? = null): Long =
        run(Op.BankEntry(accountId, amount, note, category, method, ref, income, userName, at ?: Time.now())).asId()

    /** Saca efectivo del banco para la caja abierta de este equipo. */
    suspend fun cashFromBank(accountId: Long, amount: Long, note: String = "", ref: String = ""): Long =
        run(Op.CashFromBank(accountId, amount, deviceId, note, ref, userName, Time.now())).asId()

    /** Los cobros con tarjeta que el procesador todavía no ha depositado (los más viejos primero). */
    suspend fun unsettledCards(cardsId: Long): List<com.vitrinapos.db.BankMove> = withContext(io) { db.bankQueries.unsettled(cardsId).executeAsList() }

    suspend fun recentSettles(cardsId: Long, limit: Long = 10) = withContext(io) { db.bankQueries.recentSettles(cardsId, limit).executeAsList() }

    suspend fun settleCards(cardsId: Long, bankId: Long, moves: List<com.vitrinapos.db.BankMove>, feePct: Double, s: Settle, processor: String, doc: String = ""): Long =
        run(Op.SettleCards(cardsId, bankId, moves.map { it.id }, s.gross, feePct, s.fee, s.feeTax, s.retention, s.net, processor, doc, userName, Time.now())).asId()

    /** El saldo de una cuenta al final del día [day] (saldo inicial y lo que cuenta hasta ese día). */
    suspend fun balanceAt(accountId: Long, until: Long): Long = withContext(io) {
        val a = db.bankQueries.accountById(accountId).executeAsOneOrNull() ?: return@withContext 0L
        a.opening + db.bankQueries.balanceUntil(accountId, until).executeAsOne()
    }

    /** Los movimientos de Vitrina que se pueden emparejar con el estado de cuenta (sin los que ya se cuadraron). */
    suspend fun reconMoves(accountId: Long, from: Long, to: Long): List<com.vitrinapos.db.BankMove> = withContext(io) {
        db.bankQueries.accountMovesBetween(accountId, from - BankReconcile.DAYS * 86_400_000L, to + (BankReconcile.DAYS + 1) * 86_400_000L).executeAsList()
            .filter { (it.status == Banks.OK || it.status == Banks.PENDING) && it.reconId == null }
    }

    /** La referencia de un movimiento: la boleta o referencia, o la de la transferencia de la venta. */
    fun moveRef(m: com.vitrinapos.db.BankMove): String = m.doc.ifBlank { m.payId?.let { db.bankQueries.payById(it).executeAsOneOrNull()?.ref }.orEmpty() }

    suspend fun finishRecon(accountId: Long, st: Statement, list: List<ReconMatch>, bankBalance: Long, appBalance: Long, fileName: String): Long =
        run(Op.FinishRecon(accountId, st.from ?: 0, (st.to ?: 0) + 86_399_999L, bankBalance, appBalance,
            list.filter { it.status == BankReconcile.MATCH }.mapNotNull { it.move?.id }, BankReconcile.rows(list), fileName, userName, deviceId)).asId()

    suspend fun recons(accountId: Long, limit: Long = 12) = withContext(io) { db.bankQueries.reconsOf(accountId, limit).executeAsList() }

    // ---------- Farmacia: seguros (ARS), 1.72 ----------

    /** Revisa la parte del seguro de una venta y devuelve cuánto cubre (0 si no lleva seguro). */
    private fun checkInsurance(op: Op.RecordSale, total: Long, otherPaid: Long): Long {
        val ins = op.insurance ?: return 0
        // Venta hecha sin conexión: ya se cobró y el equipo la revisó al hacerla. Llega como vino (lo que cubre, sin pasar del
        // total) para no trancar el envío de lo demás; si su ARS ya no existe, entra sin seguro y queda en la actividad.
        if (op.offline) {
            if (db.insuranceQueries.insurerById(ins.insurerId).executeAsOneOrNull() == null) {
                db.auditQueries.insert("Venta con seguro para revisar", "Venta sin conexión con ${ins.insurerName.ifBlank { "una ARS" }} (aut. ${ins.authCode}): esa ARS ya no existe, entró sin seguro. Revísala.".take(400),
                    op.userName, localDeviceName, op.createdAt)
                return 0
            }
            return ins.covered.coerceIn(0, total)
        }
        val insurer = db.insuranceQueries.insurerById(ins.insurerId).executeAsOneOrNull()
        if (insurer == null || insurer.active != 1L) throw RuleException("Esa ARS no está activa en Configuración → Seguros (ARS)")
        if (ins.authCode.isBlank()) throw RuleException("Escribe el número de autorización que dio ${insurer.name}")
        if (ins.affiliate.isBlank()) throw RuleException("Escribe el número de afiliado del cliente")
        if (ins.covered <= 0) throw RuleException("Escribe cuánto cubre ${insurer.name}")
        if (ins.covered > total) throw RuleException("Lo que cubre la ARS no puede pasar del total de la venta")
        if (otherPaid > 0) throw RuleException("Una venta con seguro no se combina con tarjetas de regalo ni pagos en línea")
        if (op.paymentMethod == PaymentMethods.CREDIT || op.paymentMethod == PaymentMethods.GIFT) throw RuleException("El copago de una venta con seguro se cobra en efectivo, tarjeta o transferencia")
        if (insurer.requireRx == 1L && !ins.rx && !op.offline) throw RuleException("${insurer.name} pide la receta: márcala como recibida para cobrar")
        // La misma autorización no se cobra dos veces (una venta hecha sin conexión entra igual y queda a la vista).
        if (!op.offline && db.insuranceQueries.authByCode(ins.insurerId, ins.authCode).executeAsList().isNotEmpty())
            throw RuleException("La autorización ${ins.authCode.trim()} de ${insurer.name} ya se usó en otra venta")
        return ins.covered
    }

    /** Al anular una venta con seguro: su autorización se anula; si ya está en una reclamación, primero hay que deshacerla. */
    private fun voidSaleInsurance(saleId: Long, now: Long) {
        val a = db.insuranceQueries.authBySale(saleId).executeAsOneOrNull() ?: return
        if (a.status == InsuranceStatus.VOID) return
        if (a.status != InsuranceStatus.OPEN) {
            val n = a.claimId?.let { db.insuranceQueries.claimById(it).executeAsOneOrNull()?.number }
            throw RuleException("Esta venta está en la reclamación #${n ?: ""} de ${a.insurerName}. Deshaz la reclamación antes de anularla.")
        }
        db.insuranceQueries.setAuthStatus(InsuranceStatus.VOID, now, a.id)
    }

    private fun saveInsurerLocal(op: Op.SaveInsurer, now: Long): Long {
        val name = op.name.trim()
        if (name.isBlank()) throw RuleException("Escribe el nombre de la ARS")
        if (op.coveragePct !in 0..100) throw RuleException("La cobertura va de 0 a 100 %")
        val rnc = op.rnc.filter { it.isDigit() || it == '-' }.trim()
        db.insuranceQueries.insurers().executeAsList().firstOrNull { it.id != op.id && it.name.trim().equals(name, ignoreCase = true) }
            ?.let { throw RuleException("Ya tienes una ARS llamada ${it.name}") }
        return if (op.id == null) {
            db.insuranceQueries.insertInsurer(name, rnc, op.coveragePct.toLong(), op.payDays.coerceIn(0, 365).toLong(), op.pharmacyCode.trim(), op.portalUrl.trim(),
                if (op.requireRx) 1 else 0, if (op.active) 1 else 0, now, now)
            db.insuranceQueries.lastId().executeAsOne()
        } else {
            db.insuranceQueries.updateInsurer(name, rnc, op.coveragePct.toLong(), op.payDays.coerceIn(0, 365).toLong(), op.pharmacyCode.trim(), op.portalUrl.trim(),
                if (op.requireRx) 1 else 0, if (op.active) 1 else 0, now, op.id)
            op.id
        }
    }

    private fun createClaimLocal(op: Op.CreateInsuranceClaim, now: Long): Long {
        val insurer = db.insuranceQueries.insurerById(op.insurerId).executeAsOneOrNull() ?: throw RuleException("Esa ARS no existe")
        if (op.to < op.from) throw RuleException("La fecha final va después de la inicial")
        val auths = db.insuranceQueries.authsOpen(op.insurerId, op.from, op.to).executeAsList()
        if (auths.isEmpty()) throw RuleException("${insurer.name} no tiene ventas por reclamar en esas fechas")
        val total = auths.sumOf { it.covered }
        db.insuranceQueries.insertClaim(db.insuranceQueries.nextClaimNumber().executeAsOne(), insurer.id, insurer.name, op.from, op.to, total, auths.size.toLong(), op.user, now, now)
        val id = db.insuranceQueries.lastId().executeAsOne()
        tagBranch("insuranceClaim", id)
        auths.forEach { db.insuranceQueries.setAuthClaim(id, InsuranceStatus.CLAIMED, now, it.id) }
        return id
    }

    private fun payClaimLocal(op: Op.PayInsuranceClaim, now: Long) {
        val c = db.insuranceQueries.claimById(op.claimId).executeAsOneOrNull() ?: throw RuleException("Esa reclamación no existe")
        if (c.status == InsuranceStatus.VOID) throw RuleException("Esa reclamación está deshecha")
        if (op.paid < 0 || op.glosses.any { it.amount <= 0 }) throw RuleException("Revisa los montos")
        val auths = db.insuranceQueries.authsOfClaim(c.id).executeAsList().associateBy { it.id }
        op.glosses.forEach { g ->
            val a = auths[g.authId] ?: throw RuleException("Esa autorización no es de esta reclamación")
            if (g.amount + a.gloss > a.covered) throw RuleException("La glosa de ${a.authCode} pasa de lo que cubría (${Money.format(a.covered, currentSettings().currencySymbol)})")
            if (g.reason.isBlank()) throw RuleException("Escribe el motivo de la glosa de ${a.authCode}")
        }
        val gloss = c.gloss + op.glosses.sumOf { it.amount }
        val paid = c.paid + op.paid
        if (op.paid == 0L && op.glosses.isEmpty()) throw RuleException("Escribe lo que pagó la ARS")
        if (paid + gloss > c.total) throw RuleException("Lo pagado más lo glosado (${Money.format(paid + gloss, currentSettings().currencySymbol)}) pasa de lo reclamado (${Money.format(c.total, currentSettings().currencySymbol)})")
        op.glosses.forEach { g -> val a = auths.getValue(g.authId); db.insuranceQueries.setAuthGloss(a.gloss + g.amount, g.reason.trim().take(120), now, a.id) }
        val done = paid + gloss >= c.total
        db.insuranceQueries.setClaimPaid(paid, gloss, now, op.method, if (done) InsuranceStatus.PAID else InsuranceStatus.CLAIMED, now, c.id)
        if (done) auths.values.forEach { db.insuranceQueries.setAuthStatus(InsuranceStatus.PAID, now, it.id) }
    }

    private fun voidClaimLocal(op: Op.VoidInsuranceClaim, now: Long) {
        val c = db.insuranceQueries.claimById(op.claimId).executeAsOneOrNull() ?: throw RuleException("Esa reclamación no existe")
        if (c.paid > 0 || c.gloss > 0) throw RuleException("Esa reclamación ya tiene pagos anotados: no se puede deshacer")
        db.insuranceQueries.authsOfClaim(c.id).executeAsList().forEach { db.insuranceQueries.setAuthClaim(null, InsuranceStatus.OPEN, now, it.id) }
        db.insuranceQueries.setClaimStatus(InsuranceStatus.VOID, now, c.id)
    }

    /**
     * Totales de una venta y la tasa de ITBIS con que se calculan. En línea: con la configuración leída aquí mismo, dentro de
     * la transacción (no la copia en memoria, que puede ir atrasada). Sin conexión o con el e-CF ya firmado: como los calculó
     * el equipo al cobrar (es lo que se cobró, se imprimió y se firmó). La tasa que manda el equipo se acota; si el equipo es
     * viejo y no la manda, se busca la forma que da el mismo total que su e-CF firmado.
     */
    private fun saleTotals(op: Op.RecordSale, lines: List<CartLine>, s: AppSettings): Pair<Totals, Double> {
        if (!op.offline && op.ecf == null) return totalsFor(lines, op.discount, s) to s.taxRate
        val rate = op.taxRate?.takeIf { it.isFinite() }?.coerceIn(0.0, 30.0) ?: s.taxRate
        val included = op.pricesIncludeTax ?: s.pricesIncludeTax
        fun calc(r: Double, inc: Boolean) = Totals.compute(lines.map { it.input }, op.discount, r, inc)
        val sent = calc(rate, included)
        val signed = op.ecf?.total ?: return sent to rate
        if (sent.total == signed) return sent to rate
        for ((r, inc) in listOf(rate to !included, s.taxRate to s.pricesIncludeTax, s.taxRate to !s.pricesIncludeTax)) {
            val t = calc(r, inc)
            if (t.total == signed) return t to r
        }
        return sent to rate
    }

    private fun insertSale(op: Op.RecordSale, number: Long): Long {
        if (db.branchQueries.selectById(opBranch).executeAsOneOrNull()?.warehouse == 1L)
            throw RuleException("Este equipo está en un almacén: los almacenes guardan mercancía pero no venden. Cámbialo a una sucursal en Trabajo en red.")
        checkSaleRules(op)
        // Promociones: el cupón se revisa otra vez aquí (una vez por cliente y el máximo de usos).
        PromoOps.checkSale(this, op)
        // Vender y cobrar en caja: el pedido que se cobra (que siga por cobrar y que se respete la regla de los precios).
        val order = orderForSale(op)
        // Con IMEI, el costo es el de cada unidad (identificación específica).
        val lines = op.lines.map { l ->
            if (l.serials.isEmpty()) return@map l
            val costs = l.serials.mapNotNull { db.inventoryQueries.availableUnit(it).executeAsOneOrNull()?.cost }
            if (costs.size == l.serials.size && costs.isNotEmpty()) l.copy(cost = costs.sum() / costs.size) else l
        }
        val (totals, rate) = saleTotals(op, lines, currentSettings())
        // Áreas del negocio: cada línea con su área (la del producto al venderlo) y la regla "Cada caja vende solo su área".
        val areasOfLines = lineAreas(lines, op.deviceId)
        if (!op.offline) checkDeviceArea(lines, areasOfLines, op.deviceId, currentSettings())
        val cost = lines.sumOf { (it.qty * it.cost).roundToLong() }
        // Lo que se paga con tarjetas de regalo no entra a la caja: el resto es lo que se cobra.
        val giftPaid = checkGiftPays(op, totals.total, op.createdAt)
        // Lo que se paga con el saldo a favor del cliente tampoco entra a la caja.
        val creditPaid = checkCreditPay(op, totals.total - giftPaid)
        // Puntos para clientes: lo que se paga con puntos tampoco entra a la caja.
        val pointsPaid = checkPointsPay(op, totals.total - giftPaid - creditPaid)
        // Lo pagado en línea (depósito de la reserva) tampoco entra a la caja.
        val prepaid = checkPrepaid(op, totals.total - giftPaid - creditPaid - pointsPaid)
        // Farmacia: lo que cubre la ARS no entra a la caja; el cliente paga el resto (copago).
        val insured = checkInsurance(op, totals.total, giftPaid + creditPaid + pointsPaid + prepaid)
        // Farmacia: un controlado no se vende sin los datos de su receta (quedan en el libro de controlados).
        val controlled = lines.mapNotNull { l -> l.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() } }.filter { it.controlled.isNotEmpty() }
        // Sin conexión el equipo ya pidió la receta al cobrar: no se rechaza al llegar (se anota lo que vino).
        if (controlled.isNotEmpty() && !op.offline) Controlled.missing(op.rx)?.let { throw RuleException("${controlled.first().fullName} es controlado: $it") }
        // Envases retornables (74): el depósito se cobra con la venta (y lo que trajo el cliente se le descuenta), pero no es venta.
        val envNet = envaseNetForSale(op)
        val due = totals.total - giftPaid - creditPaid - pointsPaid - prepaid - insured + envNet
        if (envNet < 0 && due < 0) throw RuleException("Los envases que trajo pasan lo que compra: dale el dinero con \"Devolver envases\"")
        if (envNet > 0 && op.paymentMethod == PaymentMethods.GIFT) throw RuleException("El depósito de los envases se cobra con otra forma de pago")
        // Pago combinado: varias formas, cada una con su monto (Caja y bancos).
        val plan = if (op.pays.size > 1) payPlan(op, due) else null
        val cash = op.paymentMethod == PaymentMethods.CASH && plan == null
        val credit = op.paymentMethod == PaymentMethods.CREDIT && plan == null
        if (credit) checkCredit(op, due)
        plan?.takeIf { it.credit > 0 }?.let { checkCreditPart(op, it.credit, insured) }
        val fullChange = plan?.change ?: if (cash) (op.received - due).coerceAtLeast(0) else 0
        // Saldo a favor: el cambio se queda como saldo del cliente (entra a la caja como "Saldo a favor recibido").
        val kept = if (op.keepChange && fullChange > 0) {
            if (op.clientId == null) throw RuleException("Para dejar el cambio como saldo a favor elige el cliente")
            fullChange
        } else 0L
        val change = fullChange - kept
        val paid = plan?.received ?: if (cash) op.received else if (credit) op.received.coerceIn(0, due) else due
        db.saleQueries.insert(
            number, op.clientId, op.clientName, totals.gross, totals.discount, totals.tax, totals.total, cost,
            if (totals.taxIncluded) 1 else 0, plan?.method ?: op.paymentMethod, paid, change, op.quoteId, op.createdAt,
            op.deviceId, op.userId, op.userName,
        )
        val saleId = db.saleQueries.lastId().executeAsOne()
        tagBranch("sale", saleId)
        Areas.saleArea(areasOfLines)?.let { db.areaQueries.setSaleArea(it, saleId) }
        // Venta al por mayor (85): toda la venta fue por mayor (cliente por mayor o el botón).
        if (op.wholesale) db.saleQueries.setSaleWholesale(1, saleId)
        // Lo que queda a crédito en un pago combinado es lo único que debe el cliente.
        if (plan != null && plan.credit > 0) db.saleQueries.setCredit(plan.credit, creditDue(op), saleId)
        // Cada forma de pago queda con su monto (y cada transferencia o tarjeta, en su cuenta).
        savePays(op, saleId, plan?.parts ?: singlePart(op, due, paid), number)
        if (giftPaid > 0) db.saleQueries.setGiftPaid(giftPaid, saleId)
        // Saldo a favor: lo usado sale del saldo del cliente; el cambio guardado entra a su saldo y a la caja.
        if (creditPaid > 0) {
            db.saleQueries.setCreditPaid(creditPaid, saleId)
            useClientCredit(op, creditPaid, saleId, number)
        }
        if (kept > 0) {
            // Sin internet el cambio ya se quedó en la caja (nivel 45). Si al llegar el cliente ya no existe (lo eliminaron en
            // otro equipo), la venta no se rechaza: el dinero se cuenta en la caja igual y el cambio queda "por revisar".
            if (op.offline && db.clientQueries.selectById(op.clientId!!).executeAsOneOrNull() == null) {
                val sym = currentSettings().currencySymbol
                creditCashIn(op.deviceId, kept, "Cambio de ${op.clientName} (el cliente ya no existe) · venta #$number", op.userName, op.createdAt)
                db.auditQueries.insert("Saldo a favor por revisar",
                    ("${op.clientName} dejó ${Money.format(kept, sym)} de cambio como saldo sin internet, pero el cliente ya no existe: " +
                        "el dinero está en la caja, ${Money.format(kept, sym)} por revisar (venta #$number).").take(400), op.userName.ifBlank { userName }, localDeviceName, op.createdAt)
            } else {
                addClientCredit(op.clientId!!, kept, ClientCredits.CHANGE, saleId, number, "", op.userName, op.deviceId, op.createdAt)
                creditCashIn(op.deviceId, kept, "Saldo a favor de ${op.clientName} · venta #$number", op.userName, op.createdAt)
            }
        }
        if (controlled.isNotEmpty()) op.rx?.let { rx ->
            db.controlledQueries.insertRx(saleId, rx.patient.trim().take(80), rx.cedula.trim().take(20), rx.doctor.trim().take(80), rx.exequatur.trim().take(20),
                rx.number.trim().take(30), rx.date, if (rx.kept) 1 else 0, op.createdAt)
            tagBranch("controlledRx", db.controlledQueries.lastId().executeAsOne())
        }
        if (insured > 0) op.insurance?.let { ins ->
            db.saleQueries.setInsured(insured, saleId)
            db.insuranceQueries.insertAuth(saleId, ins.insurerId, ins.insurerName.trim(), ins.affiliate.trim().take(40), ins.patient.trim().ifBlank { op.clientName }.take(80),
                ins.authCode.trim().take(40), insured, totals.total, totals.total - insured, if (ins.rx) 1 else 0, ins.doctor.trim().take(80), op.userName, op.createdAt, op.createdAt)
            tagBranch("insuranceAuth", db.insuranceQueries.lastId().executeAsOne())
        }
        applyGiftCards(op, lines, saleId)
        if (op.envases.isNotEmpty()) recordSaleEnvases(op, saleId, number)
        // Puntos para clientes: lo usado sale de sus puntos y gana los de esta compra.
        applySalePoints(op, lines, saleId, number, totals.total, pointsPaid)
        op.prepaid.forEach { db.paymentQueries.setSale(saleId, op.createdAt, it) }
        // Venta a crédito: queda el saldo con su vencimiento; el abono inicial es el primer recibo.
        if (credit) {
            db.saleQueries.setCredit(due - paid, creditDue(op), saleId)
            if (paid > 0) {
                val n = db.creditQueries.nextNumber().executeAsOne()
                db.creditQueries.insert(n, op.clientId, saleId, paid, op.downMethod.ifBlank { PaymentMethods.CASH },
                    INITIAL_PAYMENT_NOTE, op.userName, op.deviceId, op.createdAt)
                tagBranch("creditPayment", db.creditQueries.lastId().executeAsOne())
                bankForCredit(n, op.downMethod.ifBlank { PaymentMethods.CASH }, paid, op.pays.singleOrNull()?.accountId, op.clientName, op.deviceId, op.userName, op.createdAt)
            }
        }
        for ((li, l) in lines.withIndex()) {
            db.saleQueries.insertItem(saleId, l.productId, l.name, l.code, l.qty, l.price, l.cost, if (l.taxable) 1 else 0, l.serials.joinToString(","), l.packQty,
                Itbis.used(l.taxable, l.taxRate, rate))
            val itemId = lastRowId()
            areasOfLines[li]?.let { db.areaQueries.setItemArea(it, itemId) }
            // Ofertas y descuentos: el precio normal queda en la línea (y el por ciento del descuento) para reimprimir el ticket.
            if (l.listPrice > l.price && l.price > 0) {
                db.saleQueries.setItemListPrice(l.listPrice, itemId)
                if (l.listPct in 1..Offers.MAX_PCT) db.saleQueries.setItemListPct(l.listPct.toLong(), itemId)
            }
            // Servicios con precio y costo al vender: el detalle que se escribió ("Samsung A15 · 356789…").
            SaleDetail.clean(l.detail).takeIf { it.isNotEmpty() }?.let { db.saleQueries.setItemDetail(it, itemId) }
            // Venta al por mayor (85): la línea dice que fue por mayor y su precio de detalle (ticket, "Ahorró" y reportes).
            if (l.wholesale in Wholesale.GENERAL_LINE..Wholesale.FIXED_LINE) db.saleQueries.setItemWholesale(l.wholesale.toLong(), l.retailPrice.coerceAtLeast(l.price), itemId)
            // Promociones: el letrero del ticket ("Promo lleva 3 paga 2").
            PromoOps.saveItem(this, l, itemId)
            // Recetas (79): lo que se prepara al venderlo rebaja lo que lleva.
            if (l.productId != null) recipeOnSale(l.productId, l.units, saleId, itemId, number, op.createdAt, op.userName, op.deviceId)
            if (l.productId != null && l.trackStock) {
                consumeLots(l.productId, l.units, saleId, opBranch, op.createdAt)
                addStockAt(l.productId, -l.units, op.createdAt)
                logMove(l.productId, MoveType.SALE, -l.units, "Venta #$number", op.createdAt, op.userName, Math.round(l.cost / l.packQty))
            }
            for (sn in l.serials) {
                val u = db.inventoryQueries.availableUnit(sn).executeAsOneOrNull() ?: continue
                db.inventoryQueries.setUnitStatus(UnitStatus.SOLD, saleId, "", op.createdAt, u.id)
            }
        }
        // Promociones: cuántas veces se usó cada una (y con qué cliente).
        PromoOps.saveUses(this, op, lines, saleId)
        // Centro de masajes: cada paquete vendido queda en la ficha del cliente con sus sesiones.
        for (l in lines) {
            val p = l.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() } ?: continue
            if (p.sessions <= 0) continue
            // De regalo: el paquete queda en la ficha de quien lo recibe.
            val clientId = op.giftClientId ?: op.clientId ?: throw RuleException("Para vender el paquete ${p.name} elige el cliente")
            var sessions = p.sessions * Math.round(l.qty)
            var expires = p.sessionDays.takeIf { it > 0 }?.let { op.createdAt + it * 86_400_000L }
            // Membresía: el mes empieza donde terminó lo pagado (o hoy) y queda en el módulo de membresías.
            if (p.membership == 1L) {
                val m = db.membershipQueries.of(clientId, p.id).executeAsOneOrNull()?.takeIf { it.status != Memberships.CANCELLED }
                val start = if (m != null && m.paidUntil > op.createdAt) m.paidUntil else op.createdAt
                var until = start
                repeat(Math.round(l.qty).toInt().coerceAtLeast(1)) { until = Payables.nextMonth(until) }
                expires = until
                if (p.rollover == 1L && m != null) for (old in db.spaQueries.membershipPackages(clientId, p.id).executeAsList()) {
                    val live = (old.expiresAt ?: Long.MAX_VALUE) > op.createdAt && old.used < old.sessions
                    if (live) { sessions += old.sessions - old.used; db.spaQueries.setExpires(op.createdAt, old.id) }
                }
                if (m == null) {
                    db.membershipQueries.insert(clientId, p.id, op.createdAt, until, op.createdAt, op.createdAt)
                    tagBranch("membership", db.membershipQueries.lastId().executeAsOne())
                } else db.membershipQueries.setPaid(until, Memberships.ACTIVE, op.createdAt, m.id)
            }
            db.spaQueries.insertPackage(clientId, p.id, saleId, p.name, sessions, expires, op.createdAt)
            val packId = db.spaQueries.lastId().executeAsOne()
            tagBranch("clientPackage", packId)
            if (p.membership == 1L) db.spaQueries.setMembership(1, packId)
            if (op.giftClientId != null) db.spaQueries.setGiftFrom(op.giftFrom.trim().ifBlank { op.clientName }.ifBlank { "Un amigo" }, packId)
        }
        if (op.quoteId != null) db.quoteQueries.setStatus(QuoteStatus.SOLD, saleId, op.createdAt, op.quoteId)
        // Lavadero: el turno queda cobrado con esta venta (una sola vez).
        op.washTicketId?.let { tid ->
            val t = db.washQueries.byId(tid).executeAsOneOrNull() ?: throw RuleException("Ese turno del lavadero no existe")
            if (t.saleId != null && t.saleId > 0) throw RuleException("El turno ${Washes.turn(t.number)} ya se cobró")
            if (t.status == WashStatus.CANCELLED) throw RuleException("El turno ${Washes.turn(t.number)} está cancelado")
            db.washQueries.setSale(saleId, op.createdAt, tid)
        }
        // Lavadero: membresía o paquete de lavados (nuevo socio o renovación).
        op.washPlan?.let { wp -> sellWashPlan(op, wp, saleId) }
        // Un plan del lavadero vendido sin su cliente y su placa no serviría para nada: se vende desde Membresías.
        for (l in op.lines) {
            val pid = l.productId ?: continue
            if (pid == op.washPlan?.productId) continue
            val p = db.productQueries.selectById(pid).executeAsOneOrNull() ?: continue
            if (p.washPlan.isNotBlank()) throw RuleException("${p.name} se vende desde Lavadero → Membresías → Vender plan (para anotar el cliente y la placa)")
        }
        // Vender y cobrar en caja: la venta es de quien preparó el pedido (su comisión) y el pedido queda cobrado.
        if (order != null) orderPaid(op, order, saleId, number)
        // Facturación electrónica: el e-CF ya viene firmado (caja sin conexión) o se firma aquí.
        // Los depósitos de los envases no van en el e-CF: las formas de pago se dejan en el total de la venta.
        if (op.ecf != null) fiscal.store(op.ecf, saleId, op.deviceId, op.createdAt)
        else if (fiscal.active && totals.total > 0) {
            val e = fiscal.issueForSale(op.copy(pays = Envases.fiscalPays(op.pays, envNet)), totals.total, op.createdAt)
            // Guardando sin conexión: el e-CF firmado aquí va con la operación (la nube no firma otro).
            if (offlineMode) offlineEcfs += e
            fiscal.store(e, saleId, deviceId, op.createdAt)
        }
        return saleId
    }

    /**
     * Venta hecha sin conexión con el principal: se guarda aquí con número provisional (P1, P2…)
     * y queda en la cola para enviarse cuando vuelva la red.
     */
    private fun recordSaleOffline(original: Op.RecordSale, opId: String, uncertain: Boolean = false): Long {
        // Sin conexión, la caja revisa la caja abierta con su copia local.
        if (currentSettings().requireCash && db.cashSessionQueries.selectOpen(original.deviceId).executeAsOneOrNull() == null)
            throw RuleException("La caja de este equipo está cerrada. Ábrela para poder cobrar.")
        var op = original.copy(offline = true)
        var pid = 0L
        locked {
            // La configuración con que se cobra va con la venta: la nube calcula los mismos totales aunque la cambien mientras tanto.
            val rules = currentSettings()
            op = op.copy(taxRate = op.taxRate ?: rules.taxRate, pricesIncludeTax = op.pricesIncludeTax ?: rules.pricesIncludeTax)
            pid = -(System.currentTimeMillis() * 10 + (0..9).random())
            val number = -nextPendingNumber()
            val totals = totalsFor(op.lines, op.discount, rules)
            // Envases retornables (74): el depósito se cobra con la venta (no es venta: no va en los totales ni en el e-CF).
            val envNet = Envases.net(op.envases)
            if (envNet < 0 && totals.total - (op.insurance?.covered ?: 0L).coerceIn(0, totals.total) + envNet < 0) throw RuleException("Los envases que trajo pasan lo que compra: dale el dinero con \"Devolver envases\"")
            // Saldo a favor y puntos sin internet: hasta lo que este equipo sabe que tiene el cliente. Lo que ya se gastó aquí
            // sin internet está restado (sus filas provisionales); se revisa igual que en la nube.
            val creditPaid = checkCreditPay(op.copy(offline = false), totals.total)
            val creditBefore = op.clientId?.takeIf { creditPaid > 0 }?.let { creditBalanceSync(it) } ?: 0L
            val pointsPaid = checkPointsPay(op.copy(offline = false), totals.total - creditPaid, local = true)
            val pointsBefore = op.clientId?.takeIf { pointsPaid > 0 }?.let { pointsBalanceSync(it) } ?: 0L
            val otherPaid = creditPaid + pointsPaid
            // Farmacia: lo mismo que revisa la nube se revisa aquí al cobrar, para que la venta no llegue con algo que falte.
            op.insurance?.let { ins ->
                op = op.copy(insurance = ins.copy(covered = ins.covered.coerceIn(0, totals.total)))
                checkInsurance(op.copy(offline = false, insurance = op.insurance?.copy(rx = true)), totals.total, otherPaid)
            }
            val controlled = op.lines.mapNotNull { l -> l.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() } }.filter { it.controlled.isNotEmpty() }
            if (controlled.isNotEmpty()) Controlled.missing(op.rx)?.let { throw RuleException("${controlled.first().fullName} es controlado: $it") }
            val insured = op.insurance?.covered ?: 0L
            // Pago combinado sin conexión: se revisa aquí igual que en la nube (la suma exacta) y queda cada forma con su monto.
            val prepaidHere = op.prepaid.sumOf { id -> db.paymentQueries.byId(id).executeAsOneOrNull()?.amount ?: 0L }
            val plan = if (op.pays.size > 1) payPlan(op.copy(offline = false), (totals.total - otherPaid - insured - prepaidHere + envNet).coerceAtLeast(0)) else null
            plan?.takeIf { it.credit > 0 }?.let { if (op.clientId == null) throw RuleException("Para dejar una parte a crédito elige el cliente") }
            val cash = op.paymentMethod == PaymentMethods.CASH && plan == null
            val credit = op.paymentMethod == PaymentMethods.CREDIT && plan == null
            val fullChange = plan?.change ?: if (cash) (op.received - (totals.total - otherPaid - insured + envNet)).coerceAtLeast(0) else 0
            // Dejar el cambio como saldo a favor sin internet (nivel 45): entra aquí al saldo y a la caja con la venta pendiente.
            val kept = if (op.keepChange && fullChange > 0) {
                if (op.clientId == null) throw RuleException("Para dejar el cambio como saldo a favor elige el cliente")
                fullChange
            } else 0L
            // Áreas: cada línea va a la cola con su área (la que tiene el producto ahora en este equipo), y así queda en la nube.
            val offAreas = lineAreas(op.lines, op.deviceId, rules)
            checkDeviceArea(op.lines, offAreas, op.deviceId, rules)
            op = op.copy(lines = op.lines.mapIndexed { i, l -> if (l.areaId == null && offAreas[i] != null) l.copy(areaId = offAreas[i]) else l })
            db.transaction {
                // Sin conexión la caja firma con su propio bloque de números y su copia del certificado.
                val ecf = if (fiscal.active && op.ecf == null && totals.total > 0) fiscal.issueForSale(op.copy(pays = Envases.fiscalPays(op.pays, envNet)), totals.total, op.createdAt) else op.ecf
                if (ecf != null) {
                    op = op.copy(ecf = ecf)
                    RowCodec.upsert(driver, "ecfDoc", JsonObject(mapOf(
                        "id" to JsonPrimitive(pid), "saleId" to JsonPrimitive(pid), "type" to JsonPrimitive(ecf.type), "encf" to JsonPrimitive(ecf.encf),
                        "status" to JsonPrimitive(EcfStatus.SIGNED), "xml" to JsonPrimitive(ecf.xml), "summaryXml" to JsonPrimitive(""),
                        "securityCode" to JsonPrimitive(ecf.securityCode), "signedAt" to JsonPrimitive(ecf.signedAt), "total" to JsonPrimitive(ecf.total),
                        "buyerRnc" to JsonPrimitive(ecf.buyerRnc), "buyerName" to JsonPrimitive(ecf.buyerName), "refEncf" to JsonPrimitive(""),
                        "trackId" to JsonPrimitive(""), "message" to JsonPrimitive("Firmado sin conexión"), "attempts" to JsonPrimitive(0), "sentAt" to JsonNull,
                        "deviceId" to JsonPrimitive(deviceId), "env" to JsonPrimitive(settings.value.fiscalEnv),
                        "createdAt" to JsonPrimitive(op.createdAt), "updatedAt" to JsonPrimitive(op.createdAt),
                    )))
                }
                RowCodec.upsert(driver, "sale", JsonObject(mapOf(
                    "id" to JsonPrimitive(pid), "number" to JsonPrimitive(number), "clientId" to (op.clientId?.let { JsonPrimitive(it) } ?: JsonNull),
                    "clientName" to JsonPrimitive(op.clientName), "gross" to JsonPrimitive(totals.gross), "discount" to JsonPrimitive(totals.discount),
                    "tax" to JsonPrimitive(totals.tax), "total" to JsonPrimitive(totals.total),
                    "costTotal" to JsonPrimitive(op.lines.sumOf { (it.qty * it.cost).roundToLong() }),
                    "taxIncluded" to JsonPrimitive(if (totals.taxIncluded) 1 else 0), "paymentMethod" to JsonPrimitive(plan?.method ?: op.paymentMethod),
                    "received" to JsonPrimitive(plan?.received ?: if (cash || credit) op.received else (totals.total - otherPaid - insured + envNet).coerceAtLeast(0)),
                    "balance" to JsonPrimitive(plan?.credit ?: if (credit) (totals.total - otherPaid + envNet - op.received).coerceAtLeast(0) else 0),
                    "dueAt" to (if (credit || (plan?.credit ?: 0) > 0) JsonPrimitive(creditDue(op)) else JsonNull),
                    "changeDue" to JsonPrimitive(fullChange - kept),
                    "insured" to JsonPrimitive(insured), "creditPaid" to JsonPrimitive(creditPaid),
                    "status" to JsonPrimitive(SaleStatus.OK), "quoteId" to (op.quoteId?.let { JsonPrimitive(it) } ?: JsonNull),
                    "createdAt" to JsonPrimitive(op.createdAt), "deviceId" to JsonPrimitive(op.deviceId),
                    "userId" to (op.userId?.let { JsonPrimitive(it) } ?: JsonNull), "userName" to JsonPrimitive(op.userName),
                    "branchId" to JsonPrimitive(branchId), "areaId" to (Areas.saleArea(offAreas)?.let { JsonPrimitive(it) } ?: JsonNull),
                    "wholesale" to JsonPrimitive(if (op.wholesale) 1 else 0),
                )))
                // Las formas de pago quedan aquí con la venta pendiente (para la caja y el ticket) hasta que llegue la de la nube.
                (plan?.parts ?: singlePart(op, (totals.total - otherPaid - insured - prepaidHere + envNet).coerceAtLeast(0), op.received)).filter { it.amount > 0 }.forEachIndexed { i, p ->
                    RowCodec.upsert(driver, "salePay", JsonObject(mapOf(
                        "id" to JsonPrimitive(pid * 1000 - 700 - i), "saleId" to JsonPrimitive(pid), "method" to JsonPrimitive(p.method),
                        "amount" to JsonPrimitive(p.amount), "received" to JsonPrimitive(if (p.method == PaymentMethods.CASH) p.received.coerceAtLeast(p.amount) else 0),
                        "accountId" to (p.accountId?.let { JsonPrimitive(it) } ?: JsonNull), "ref" to JsonPrimitive(p.ref.trim().take(40)),
                        "status" to JsonPrimitive(Banks.OK), "checkedBy" to JsonPrimitive(""), "checkedAt" to JsonNull,
                        "branchId" to JsonPrimitive(branchId), "createdAt" to JsonPrimitive(op.createdAt),
                    )))
                }
                var recipeMoves = 0
                op.lines.forEachIndexed { i, l ->
                    RowCodec.upsert(driver, "saleItem", JsonObject(mapOf(
                        "id" to JsonPrimitive(pid * 1000 - i), "saleId" to JsonPrimitive(pid), "productId" to (l.productId?.let { JsonPrimitive(it) } ?: JsonNull),
                        "name" to JsonPrimitive(l.name), "code" to JsonPrimitive(l.code), "qty" to JsonPrimitive(l.qty), "price" to JsonPrimitive(l.price),
                        "cost" to JsonPrimitive(l.cost), "taxable" to JsonPrimitive(if (l.taxable) 1 else 0),
                        "serials" to JsonPrimitive(l.serials.joinToString(",")), "packQty" to JsonPrimitive(l.packQty),
                        "taxRate" to JsonPrimitive(Itbis.used(l.taxable, l.taxRate, rules.taxRate)),
                        "areaId" to (offAreas[i]?.let { JsonPrimitive(it) } ?: JsonNull),
                        "listPrice" to JsonPrimitive(if (l.listPrice > l.price && l.price > 0) l.listPrice else 0),
                        "detail" to JsonPrimitive(SaleDetail.clean(l.detail)),
                        "listPct" to JsonPrimitive(if (l.listPrice > l.price && l.price > 0 && l.listPct in 1..Offers.MAX_PCT) l.listPct else 0),
                        "promo" to JsonPrimitive(l.promo?.label.orEmpty().take(80)),
                        "wholesale" to JsonPrimitive(if (l.wholesale in Wholesale.GENERAL_LINE..Wholesale.FIXED_LINE) l.wholesale else 0),
                        "retailPrice" to JsonPrimitive(if (l.wholesale in Wholesale.GENERAL_LINE..Wholesale.FIXED_LINE) l.retailPrice.coerceAtLeast(l.price) else 0),
                    )))
                    if (l.productId != null && l.trackStock) {
                        // Los lotes bajan como en la nube: primero el que vence antes, sin los vencidos.
                        consumeLots(l.productId, l.units, null, branchId, op.createdAt)
                        addStockAt(l.productId, -l.units, op.createdAt, branchId)
                        RowCodec.upsert(driver, "stockMove", JsonObject(mapOf(
                            "id" to JsonPrimitive(pid * 1000 - 500 - i), "productId" to JsonPrimitive(l.productId), "type" to JsonPrimitive(MoveType.SALE),
                            "qty" to JsonPrimitive(-l.units), "note" to JsonPrimitive("Venta pendiente P${-number}"), "createdAt" to JsonPrimitive(op.createdAt),
                            "userName" to JsonPrimitive(op.userName), "branchId" to JsonPrimitive(branchId),
                        )))
                    }
                    // Recetas (77): lo que se prepara al venderlo rebaja aquí lo que lleva hasta que llegue la venta de la nube.
                    if (l.productId != null) recipeOnSaleOffline(l.productId, l.units, -number, op.createdAt, op.userName, branchId) { pid * 1000 - 100 - recipeMoves++ }
                }
                // Lo pagado con saldo a favor y con puntos sale aquí del cliente con la venta pendiente (así este equipo no lo
                // gasta dos veces y el ticket lo muestra) hasta que llegue lo de la nube.
                if (creditPaid > 0) RowCodec.upsert(driver, "clientCredit", JsonObject(mapOf(
                    "id" to JsonPrimitive(pid * 1000 - 800), "clientId" to JsonPrimitive(op.clientId!!), "amount" to JsonPrimitive(-creditPaid),
                    "kind" to JsonPrimitive(ClientCredits.USED), "saleId" to JsonPrimitive(pid), "saleNumber" to JsonPrimitive(number), "note" to JsonPrimitive(""),
                    "balance" to JsonPrimitive(creditBefore - creditPaid), "userName" to JsonPrimitive(op.userName), "deviceId" to JsonPrimitive(op.deviceId),
                    "createdAt" to JsonPrimitive(op.createdAt),
                )))
                // El cambio que se deja como saldo: entra aquí al saldo del cliente y a la caja ("Saldo a favor recibido", como con
                // internet, así la caja cuadra igual) hasta que llegue lo de la nube.
                if (kept > 0) {
                    RowCodec.upsert(driver, "clientCredit", JsonObject(mapOf(
                        "id" to JsonPrimitive(pid * 1000 - 810), "clientId" to JsonPrimitive(op.clientId!!), "amount" to JsonPrimitive(kept),
                        "kind" to JsonPrimitive(ClientCredits.CHANGE), "saleId" to JsonPrimitive(pid), "saleNumber" to JsonPrimitive(number), "note" to JsonPrimitive(""),
                        "balance" to JsonPrimitive(creditBalanceSync(op.clientId!!) + kept), "userName" to JsonPrimitive(op.userName), "deviceId" to JsonPrimitive(op.deviceId),
                        "createdAt" to JsonPrimitive(op.createdAt),
                    )))
                    db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull()?.let { session ->
                        RowCodec.upsert(driver, "cashMove", JsonObject(mapOf(
                            "id" to JsonPrimitive(keptCashMoveId(pid)), "sessionId" to JsonPrimitive(session.id), "type" to JsonPrimitive(CashMoveType.IN),
                            "amount" to JsonPrimitive(kept), "note" to JsonPrimitive("Saldo a favor de ${op.clientName} · venta pendiente P${-number}".take(200)),
                            "userName" to JsonPrimitive(op.userName), "createdAt" to JsonPrimitive(op.createdAt), "category" to JsonPrimitive(""),
                            "ref" to JsonPrimitive(ClientCredits.CASH_REF),
                        )))
                    }
                }
                if (pointsPaid > 0) RowCodec.upsert(driver, "pointMove", JsonObject(mapOf(
                    "id" to JsonPrimitive(pid * 1000 - 850), "clientId" to JsonPrimitive(op.clientId!!), "points" to JsonPrimitive(-op.pointsUsed),
                    "kind" to JsonPrimitive(Loyalty.USED), "amount" to JsonPrimitive(pointsPaid), "saleId" to JsonPrimitive(pid), "saleNumber" to JsonPrimitive(number),
                    "note" to JsonPrimitive(""), "balance" to JsonPrimitive(pointsBefore - op.pointsUsed), "userName" to JsonPrimitive(op.userName),
                    "deviceId" to JsonPrimitive(op.deviceId), "createdAt" to JsonPrimitive(op.createdAt),
                )))
                // El seguro y la receta quedan aquí con la venta pendiente (para el ticket y el libro) hasta que llegue la de la nube.
                op.insurance?.takeIf { insured > 0 }?.let { ins ->
                    RowCodec.upsert(driver, "insuranceAuth", JsonObject(mapOf(
                        "id" to JsonPrimitive(pid * 1000 - 900), "saleId" to JsonPrimitive(pid), "insurerId" to JsonPrimitive(ins.insurerId),
                        "insurerName" to JsonPrimitive(ins.insurerName.trim()), "affiliate" to JsonPrimitive(ins.affiliate.trim().take(40)),
                        "patient" to JsonPrimitive(ins.patient.trim().ifBlank { op.clientName }.take(80)), "authCode" to JsonPrimitive(ins.authCode.trim().take(40)),
                        "covered" to JsonPrimitive(insured), "saleTotal" to JsonPrimitive(totals.total), "copay" to JsonPrimitive(totals.total - insured),
                        "rx" to JsonPrimitive(if (ins.rx) 1 else 0), "doctor" to JsonPrimitive(ins.doctor.trim().take(80)), "claimId" to JsonNull,
                        "status" to JsonPrimitive(InsuranceStatus.OPEN), "gloss" to JsonPrimitive(0), "glossReason" to JsonPrimitive(""),
                        "branchId" to JsonPrimitive(branchId), "userName" to JsonPrimitive(op.userName),
                        "createdAt" to JsonPrimitive(op.createdAt), "updatedAt" to JsonPrimitive(op.createdAt),
                    )))
                }
                if (controlled.isNotEmpty()) op.rx?.let { rx ->
                    RowCodec.upsert(driver, "controlledRx", JsonObject(mapOf(
                        "id" to JsonPrimitive(pid * 1000 - 950), "saleId" to JsonPrimitive(pid), "patient" to JsonPrimitive(rx.patient.trim().take(80)),
                        "cedula" to JsonPrimitive(rx.cedula.trim().take(20)), "doctor" to JsonPrimitive(rx.doctor.trim().take(80)),
                        "exequatur" to JsonPrimitive(rx.exequatur.trim().take(20)), "rxNumber" to JsonPrimitive(rx.number.trim().take(30)),
                        "rxDate" to (rx.date?.let { JsonPrimitive(it) } ?: JsonNull), "kept" to JsonPrimitive(if (rx.kept) 1 else 0),
                        "branchId" to JsonPrimitive(branchId), "createdAt" to JsonPrimitive(op.createdAt),
                    )))
                }
                // El pedido cobrado sin conexión sale de "Por cobrar" en este equipo (la nube lo marca al recibir la venta).
                op.orderId?.let { oid ->
                    driver.execute(null, "UPDATE saleOrder SET status = ?, paidAt = ?, cashierName = ?, updatedAt = ? WHERE id = ? AND status IN ('OPEN', 'EXPIRED')", 5) {
                        bindString(0, if (rules.orderDispatch) OrderStatus.PAID else OrderStatus.DELIVERED); bindLong(1, op.createdAt)
                        bindString(2, op.userName); bindLong(3, op.createdAt); bindLong(4, oid)
                    }
                }
                db.syncQueries.outboxAdd(opId, Op.json.encodeToString(Op.serializer(), op), pid, Time.now())
            }
            clearChangeLog()
        }
        // El cobro se cortó a mitad: queda "por confirmar" hasta que el principal o la nube respondan.
        if (uncertain) metaPut("dudosa.$pid", "1")
        driver.notifyListeners("sale", "saleItem", "salePay", "product", "stockMove", "outbox", "ecfDoc", "saleOrder", "clientCredit", "pointMove", "cashMove")
        return pid
    }

    /** La entrada de la caja del cambio que se dejó como saldo en una venta pendiente [pid] (se quita al llegar la de la nube). */
    private fun keptCashMoveId(pid: Long) = pid * 1000 - 870

    /**
     * Número de la próxima venta pendiente (P1, P2…). No se repite: sigue contando aunque la cola se vacíe, y nunca queda
     * por debajo de una venta pendiente que siga en este equipo (por ejemplo, una que la nube no aceptó y quedó aparte).
     */
    private fun nextPendingNumber(): Long {
        val counted = metaGet("pendingSaleNo")?.toLongOrNull() ?: 0L
        val kept = driver.executeQuery(null, "SELECT COALESCE(-MIN(number), 0) FROM sale WHERE number < 0", { c ->
            QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L)
        }, 0).value
        val n = maxOf(counted, kept) + 1
        db.syncQueries.metaPut("pendingSaleNo", n.toString())
        return n
    }

    /** Copia en este equipo los cambios que llegan del principal. */
    fun applyRemoteChanges(changes: List<Triple<String, String, JsonObject?>>) {
        if (changes.isEmpty()) return
        locked {
            db.transaction {
                for ((table, key, row) in changes) {
                    if (table == "ecfDoc" && row != null) {
                        // Una copia provisional (firmada sin conexión) se reemplaza por la del principal.
                        val encf = (row["encf"] as? JsonPrimitive)?.content
                        if (encf != null) driver.execute(null, "DELETE FROM ecfDoc WHERE encf = ? AND id != ?", 2) { bindString(0, encf); bindLong(1, key.toLong()) }
                    }
                    if (row == null) RowCodec.delete(driver, table, key) else RowCodec.upsert(driver, table, row)
                }
            }
            clearChangeLog()
        }
        driver.notifyListeners(*changes.map { it.first }.distinct().toTypedArray())
    }

    /**
     * Nómina y cédulas en un equipo compartido ([HrPrivacy]): deja la copia de este equipo como la ve [level] (salió quien
     * podía verla). Las tablas de Recursos Humanos fila por fila; las notas de la caja y la actividad, de una vez. Los archivos
     * de los documentos de los empleados que ya no se ven se borran de este equipo (no los que falta subir). Devuelve cuántas filas cambió.
     */
    fun redactHr(level: Int): Int {
        if (level >= HrPrivacy.FULL) return 0
        var n = 0
        val files = ArrayList<String>()
        locked {
            db.transaction {
                for (t in HrPrivacy.TABLES) for (k in RowCodec.keys(driver, t)) {
                    val row = RowCodec.read(driver, t, k) ?: continue
                    val r = HrPrivacy.redact(t, row, level)
                    if (r == row) continue
                    if (r == null) {
                        if (t == "hrDoc") (row["file"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { files += it }
                        RowCodec.delete(driver, t, k)
                    } else RowCodec.upsert(driver, t, r)
                    n++
                }
                fun anyPrefix(col: String, count: Int) = List(count) { "instr($col, ?) = 1" }.joinToString(" OR ", "(", ")")
                n += driver.execute(null, "UPDATE cashMove SET note = ? WHERE note != ? AND ${anyPrefix("note", HrPrivacy.HR_NOTES.size)}", 2 + HrPrivacy.HR_NOTES.size) {
                    bindString(0, HrPrivacy.CASH_NOTE); bindString(1, HrPrivacy.CASH_NOTE)
                    HrPrivacy.HR_NOTES.forEachIndexed { i, p -> bindString(2 + i, p) }
                }.value.toInt()
                n += driver.execute(null, "UPDATE auditLog SET detail = '' WHERE detail != '' AND ${anyPrefix("action", HrPrivacy.HR_ACTIONS.size)}", HrPrivacy.HR_ACTIONS.size) {
                    HrPrivacy.HR_ACTIONS.forEachIndexed { i, p -> bindString(i, p) }
                }.value.toInt()
                clearChangeLog()
            }
        }
        val pending = pendingPhotos()
        files.filter { it !in pending }.forEach { imageFile(it)?.delete() }
        if (n > 0) driver.notifyListeners(*(HrPrivacy.TABLES + HrPrivacy.ONE_WAY).toTypedArray())
        return n
    }

    /** Borra los datos compartidos de este equipo (al conectarse a un principal se reemplazan por los suyos). */
    fun clearSharedData() {
        locked {
            db.transaction {
                RowCodec.clearAll(driver)
                clearChangeLog()
                if (keepLists) afterCommit { catalog.invalidate(); catalogTick.value++ }
            }
        }
        driver.notifyListeners(*RowCodec.tables.keys.toTypedArray())
    }

    /** Ventas pendientes, en orden, para enviarlas al principal. */
    fun outbox() = db.syncQueries.outboxAll().executeAsList()

    /**
     * La venta pendiente ya llegó al principal: se quita la copia provisional. [result]: el número que le dio la nube;
     * lo que sigue en la cola y nombraba la venta pendiente (un abono a una venta a crédito hecha sin internet) pasa a usarlo.
     */
    fun outboxDone(opId: String, provisionalSaleId: Long?, orphanEncf: String = "", result: JsonElement = JsonNull) {
        // La venta ya estaba con otro comprobante: el e-NCF firmado aquí sin conexión no se usó (se anula ante la DGII).
        if (orphanEncf.isNotBlank()) addUnusedEcf(orphanEncf)
        if (provisionalSaleId != null) locked { db.syncQueries.metaPut("dudosa.$provisionalSaleId", "") }
        locked {
            db.transaction {
                db.syncQueries.outboxRemove(opId)
                val real = (result as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                if (provisionalSaleId != null && real != null && real != provisionalSaleId) remapOutbox(provisionalSaleId, real)
                if (provisionalSaleId != null) {
                    RowCodec.delete(driver, "sale", provisionalSaleId.toString())
                    driver.execute(null, "DELETE FROM saleItem WHERE saleId = ?", 1) { bindLong(0, provisionalSaleId) }
                    driver.execute(null, "DELETE FROM salePay WHERE saleId = ?", 1) { bindLong(0, provisionalSaleId) }
                    // Lo de farmacia de la venta pendiente: la nube manda el suyo con la venta.
                    driver.execute(null, "DELETE FROM insuranceAuth WHERE saleId = ?", 1) { bindLong(0, provisionalSaleId) }
                    driver.execute(null, "DELETE FROM controlledRx WHERE saleId = ?", 1) { bindLong(0, provisionalSaleId) }
                    // El saldo a favor y los puntos que se usaron sin internet: la nube manda los suyos con la venta.
                    driver.execute(null, "DELETE FROM clientCredit WHERE saleId = ?", 1) { bindLong(0, provisionalSaleId) }
                    driver.execute(null, "DELETE FROM pointMove WHERE saleId = ?", 1) { bindLong(0, provisionalSaleId) }
                    // La entrada de la caja del cambio que se dejó como saldo: la nube manda la suya con la venta.
                    RowCodec.delete(driver, "cashMove", keptCashMoveId(provisionalSaleId).toString())
                    db.fiscalQueries.deleteDocsOfSale(provisionalSaleId)
                }
                if (db.syncQueries.outboxCount().executeAsOne() == 0L) db.stockMoveQueries.deleteProvisional()
            }
            clearChangeLog()
        }
        driver.notifyListeners("sale", "saleItem", "salePay", "stockMove", "outbox", "insuranceAuth", "controlledRx", "clientCredit", "pointMove", "cashMove")
    }

    // ---------- Cambios guardados sin conexión (1.71) ----------

    /**
     * Guarda en este equipo un cambio que no pudo llegar a la nube (o al principal) y lo deja en la cola.
     * Se anota cómo estaban antes las filas que toca: si la nube lo rechaza al enviarlo, se dejan como estaban.
     */
    fun applyOffline(original: Op, opId: String): JsonElement {
        // Un producto nuevo lleva su código desde aquí: la etiqueta que se imprima sin internet vale también en la nube.
        val op = if (original is Op.SaveProduct && original.draft.id == null && original.draft.code.isBlank())
            original.copy(draft = original.draft.copy(code = newCode()))
        // Un pedido hecho sin conexión lleva desde aquí su número con el código del equipo ("P-K7-03"): es el que sale
        // impreso en el papelito y el que queda en la nube.
        else if (original is Op.CreateOrder && original.number.isBlank() && db.saleOrderQueries.byUid(original.uid).executeAsOneOrNull() == null)
            original.copy(number = locked { nextOfflineOrderNumber(original.createdAt.takeIf { it > 0 } ?: Time.now()) })
        else original
        var touched: List<Pair<String, String>> = emptyList()
        val result = locked {
            // Primero se prueba (y se deshace) para saber qué filas toca; después se aplica de verdad con su "antes".
            touched = db.transactionWithResult {
                provisionalIds()
                val mark = db.syncQueries.maxSeq().executeAsOne()
                offlineApply { applyLocal(op) }
                rollback(db.syncQueries.changesSince(mark, 1_000_000).executeAsList().map { it.tbl to it.rowKey })
            }
            db.transactionWithResult {
                provisionalIds()
                val before = touched.map { (t, k) -> Triple(t, k, RowCodec.read(driver, t, k)) }
                // La venta que hace (entregar en el taller, el recargo de un fiado) queda con número provisional y su e-CF
                // firmado aquí viaja con la operación: la nube lo guarda en vez de firmar otro.
                var signed: List<com.vitrinapos.fiscal.EcfIssued> = emptyList()
                val r = offlineApply { applyLocal(op).also { signed = offlineEcfs.toList() } }
                db.syncQueries.outboxAdd(opId, Op.json.encodeToString(Op.serializer(), queued(op, signed.firstOrNull())), null, Time.now())
                val undo = JsonObject(mapOf(
                    "result" to r,
                    // Hasta dónde había bajado los cambios de la nube (si se rechaza, se vuelve a pedir desde aquí).
                    "seq" to JsonPrimitive(metaGet("lastSeq")?.toLongOrNull() ?: 0),
                    "rows" to kotlinx.serialization.json.JsonArray(before.map { (t, k, row) ->
                        JsonObject(mapOf("t" to JsonPrimitive(t), "k" to JsonPrimitive(k), "before" to (row ?: JsonNull)))
                    }),
                ))
                db.syncQueries.metaPut("ob.$opId", undo.toString())
                clearChangeLog()
                r
            }
        }
        driver.notifyListeners("outbox", *touched.map { it.first }.distinct().toTypedArray())
        return result
    }

    /**
     * Guardando sin conexión ([applyOffline]): la venta que hace una operación (entregar en el taller, el recargo de un fiado)
     * toma número provisional ("Venta pendiente P3", como una venta hecha sin internet) y el e-CF que se firma aquí se guarda
     * en [offlineEcfs] para mandarlo con la operación.
     */
    private var offlineMode = false
    private val offlineEcfs = mutableListOf<com.vitrinapos.fiscal.EcfIssued>()

    private fun <T> offlineApply(block: () -> T): T {
        offlineMode = true; offlineEcfs.clear()
        try { return block() } finally { offlineMode = false }
    }

    /** El número de una venta nueva: el siguiente de la nube, o uno provisional si se está guardando sin conexión. */
    private fun newSaleNumber(): Long = if (offlineMode) -nextPendingNumber() else db.saleQueries.nextNumber().executeAsOne()

    /**
     * Cómo va a la cola: los cobros y pagos ya movieron dinero, la nube no los rechaza por un saldo que cambió mientras tanto.
     * [ecf]: el comprobante que se firmó aquí para la venta de la operación.
     */
    private fun queued(op: Op, ecf: com.vitrinapos.fiscal.EcfIssued? = null): Op = when (op) {
        is Op.ReceiveCreditPayment -> op.copy(offline = true)
        is Op.PayPayable -> op.copy(offline = true)
        is Op.CollectFiado -> op.copy(offline = true, feeEcf = ecf)
        // Entregar en el taller sin internet: ya se cobró; la hora es la de aquí.
        is Op.DeliverRepair -> op.copy(offline = true, ecf = ecf, at = op.at ?: Time.now())
        is Op.DeliverRepairs -> op.copy(offline = true, ecf = ecf, at = op.at ?: Time.now())
        // Editar en hoja sin internet: lo que otra caja cambió mientras tanto no lo frena (se guarda como un cambio normal).
        is Op.EditProductsBatch -> op.copy(offline = true)
        else -> op
    }

    /** Lo que se crea sin conexión toma números provisionales, muy por encima de los de la nube. */
    private fun provisionalIds() {
        val base = OfflineQueue.PROVISIONAL
        driver.execute(null, "UPDATE sqlite_sequence SET seq = $base WHERE seq < $base", 0)
        for (t in RowCodec.tables.values) {
            if (t.keyIsText) continue
            driver.execute(null, "INSERT INTO sqlite_sequence(name, seq) SELECT ?, $base WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = ?)", 2) {
                bindString(0, t.name); bindString(1, t.name)
            }
        }
    }

    private fun undoOf(opId: String): Pair<JsonElement, List<Triple<String, String, JsonObject?>>>? {
        val text = metaGet("ob.$opId")?.takeIf { it.isNotBlank() } ?: return null
        val o = Json.parseToJsonElement(text) as JsonObject
        val rows = (o["rows"] as kotlinx.serialization.json.JsonArray).map { e ->
            val r = e as JsonObject
            Triple(r["t"]!!.jsonPrimitive.content, r["k"]!!.jsonPrimitive.content, r["before"] as? JsonObject)
        }
        return (o["result"] ?: JsonNull) to rows
    }

    private fun undoSeq(opId: String): Long? = metaGet("ob.$opId")?.takeIf { it.isNotBlank() }?.let {
        ((Json.parseToJsonElement(it) as JsonObject)["seq"] as? JsonPrimitive)?.longOrNull
    }

    private fun forgetUndo(opId: String) = driver.execute(null, "DELETE FROM meta WHERE key = ?", 1) { bindString(0, "ob.$opId") }

    /**
     * La nube aplicó un cambio de la cola: se quitan las copias provisionales (llegan las suyas con sus números)
     * y los cambios que siguen en la cola pasan a usar el número que le dio la nube.
     */
    fun outboxApplied(opId: String, result: JsonElement, orphanEncf: String = "") {
        val tables = mutableSetOf("outbox")
        // Ya estaba aplicada con otro comprobante (se cortó la red a mitad): el e-NCF firmado aquí no se usó.
        if (orphanEncf.isNotBlank()) addUnusedEcf(orphanEncf)
        locked {
            db.transaction {
                val undo = undoOf(opId)
                val local = (undo?.first as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                val real = (result as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
                if (local != null && real != null && OfflineQueue.isProvisional(local) && local != real) remapOutbox(local, real, skip = opId)
                undo?.second?.forEach { (t, k, _) -> if (OfflineQueue.isProvisionalKey(k)) { RowCodec.delete(driver, t, k); tables += t } }
                db.syncQueries.outboxRemove(opId)
                forgetUndo(opId)
                clearChangeLog()
            }
        }
        driver.notifyListeners(*tables.toTypedArray())
    }

    /** Los cambios que siguen en la cola y nombraban el número provisional [local] pasan a usar el de la nube [real] (dentro de la transacción). */
    private fun remapOutbox(local: Long, real: Long, skip: String? = null) {
        for (row in db.syncQueries.outboxAll().executeAsList()) {
            if (row.opId == skip) continue
            val before = Json.parseToJsonElement(row.payload)
            val after = OfflineQueue.remap(before, local, real)
            if (after != before) driver.execute(null, "UPDATE outbox SET payload = ? WHERE opId = ?", 2) { bindString(0, after.toString()); bindString(1, row.opId) }
        }
    }

    /**
     * Venta hecha sin internet que la nube no aceptó (por ejemplo, el turno ya se cobró en otra caja): sale de la cola para no
     * trancar lo demás, se guarda entera en este equipo y queda el aviso para revisarla. El dinero cobrado no se pierde de vista.
     */
    fun outboxSetAside(opId: String, provisionalSaleId: Long, payload: String, why: String) {
        var label = "Venta pendiente"
        locked {
            db.transaction {
                db.saleQueries.selectById(provisionalSaleId).executeAsOneOrNull()?.let { label = it.label }
                db.syncQueries.metaPut("revisar.$opId", payload)
                db.syncQueries.outboxRemove(opId)
            }
            clearChangeLog()
        }
        driver.notifyListeners("outbox", "sale")
        addOfflineNotice(OfflineNotice(Time.now(), "$label: no entró a la nube".take(160),
            ("$why. Quedó guardada en este equipo: revísala en Ventas y, si hace falta, vuelve a cobrarla o anúlala.").take(240)))
    }

    /** La nube no aceptó un cambio de la cola: se deja todo como estaba antes de ese cambio y se avisa por qué. */
    fun outboxRejected(opId: String, why: String) {
        val tables = mutableSetOf("outbox")
        var what = "Un cambio"
        locked {
            db.transaction {
                db.syncQueries.outboxAll().executeAsList().firstOrNull { it.opId == opId }?.let { row ->
                    val queuedOp = runCatching { Op.json.decodeFromString(Op.serializer(), row.payload) }.getOrNull()
                    queuedOp?.let { o -> runCatching { describe(o) }.getOrNull() }?.let { (a, d) -> what = if (d.isBlank()) a else "$a: $d" }
                    // Una entrega del taller o un recargo cobrados sin internet que la nube no aceptó: su e-NCF firmado aquí no se usó.
                    queuedOp?.let { OfflineQueue.ecfOf(it) }?.let { addUnusedEcf(it.encf) }
                }
                undoOf(opId)?.second?.asReversed()?.forEach { (t, k, before) ->
                    // Una fila provisional de antes ya fue reemplazada por la de la nube: no se trae de vuelta (quedaría repetida).
                    if (before != null && OfflineQueue.isProvisionalKey(k)) return@forEach
                    // Lo mismo con la copia de una venta pendiente (número negativo) que ya llegó a la nube y se quitó de aquí.
                    if (before != null && k.split(':').any { (it.toLongOrNull() ?: 0) < 0 } && RowCodec.read(driver, t, k) == null) return@forEach
                    if (before == null) RowCodec.delete(driver, t, k) else RowCodec.upsert(driver, t, before)
                    tables += t
                }
                // Lo que se dejó como estaba puede ser más viejo que lo que ya bajó de la nube (otra caja lo cambió mientras
                // tanto): se vuelve a pedir a la nube todo lo que cambió desde que se hizo este cambio, para quedar al día.
                undoSeq(opId)?.let { from -> if (from > 0 && from < (metaGet("lastSeq")?.toLongOrNull() ?: 0)) db.syncQueries.metaPut("lastSeq", from.toString()) }
                db.syncQueries.outboxRemove(opId)
                forgetUndo(opId)
                clearChangeLog()
            }
        }
        driver.notifyListeners(*tables.toTypedArray())
        addOfflineNotice(OfflineNotice(Time.now(), what.take(160), why.take(240)))
    }

    private val noticeList = kotlinx.serialization.builtins.ListSerializer(OfflineNotice.serializer())

    /** Cambios hechos sin conexión que la nube no aceptó (se muestran hasta que la persona los lee). */
    val offlineNotices = MutableStateFlow(
        runCatching { Json.decodeFromString(noticeList, metaGet("ob.notices").orEmpty().ifBlank { "[]" }) }.getOrDefault(emptyList())
    )

    private fun addOfflineNotice(n: OfflineNotice) {
        val list = (offlineNotices.value + n).takeLast(30)
        metaPut("ob.notices", Json.encodeToString(noticeList, list))
        offlineNotices.value = list
    }

    fun clearOfflineNotices() { metaPut("ob.notices", "[]"); offlineNotices.value = emptyList() }

    /**
     * Envía la cola en orden (ventas y demás cambios hechos sin conexión). [send] manda uno y devuelve lo que
     * respondió la nube (o el principal) y el e-NCF que quedó sin usar. Un cambio que la nube no acepta por sus
     * reglas se deshace aquí y se avisa; los demás siguen. Sin red (o sin sesión) se detiene y sigue después.
     */
    suspend fun sendOutbox(send: suspend (opId: String, op: Op) -> Pair<JsonElement, String>) {
        val skipped = mutableSetOf<String>()
        while (true) {
            val row = withContext(io) { outbox() }.firstOrNull { it.opId !in skipped } ?: return
            val sale = row.provisionalSaleId != null
            // Dependía de algo creado sin conexión que la nube no aceptó: tampoco puede entrar.
            if (!sale && OfflineQueue.mentionsProvisional(Json.parseToJsonElement(row.payload))) {
                withContext(io) { outboxRejected(row.opId, "Dependía de otro cambio hecho sin internet que la nube no aceptó.") }
                continue
            }
            val op = Op.json.decodeFromString(Op.serializer(), row.payload)
            val resp = try {
                send(row.opId, op)
            } catch (e: KeepInQueue) {
                // No se puede enviar todavía (el principal tiene una versión vieja): se queda en la cola y lo demás sigue.
                skipped += row.opId; continue
            } catch (e: com.vitrinapos.net.HttpStatusException) {
                if (!sale && e.code in REJECTED) { withContext(io) { outboxRejected(row.opId, e.message ?: "La nube no lo aceptó") }; continue }
                // Una venta nunca se borra: si la nube no la acepta por una regla, queda aparte para revisarla y la cola sigue.
                if (sale && e.code in REJECTED) { withContext(io) { outboxSetAside(row.opId, row.provisionalSaleId!!, row.payload, e.message ?: "La nube no la aceptó") }; continue }
                throw e
            }
            withContext(io) { if (sale) outboxDone(row.opId, row.provisionalSaleId, resp.second, resp.first) else outboxApplied(row.opId, resp.first, resp.second) }
        }
    }

    // ---------- Para el principal ----------

    fun maxSeq(): Long = db.syncQueries.maxSeq().executeAsOne()

    fun changesSince(since: Long, limit: Long) = db.syncQueries.changesSince(since, limit).executeAsList()

    /**
     * Una página de cambios para un equipo. [recent]: es su primera descarga y no lleva el historial viejo (2.7f · B3);
     * esas filas se saltan, pero el cursor avanza igual.
     */
    fun changesPage(since: Long, limit: Long, recent: Boolean, tables: Collection<String>? = null): ChangesPage {
        // [tables]: solo esas tablas (un equipo que se actualizó vuelve a pedir lo que su versión anterior no guardaba).
        // Las que no son tablas compartidas no se buscan; ninguna conocida: página vacía.
        val only = tables?.filter { it in RowCodec.tables }?.distinct()
        if (only != null && only.isEmpty()) return ChangesPage(emptyList(), since, false)
        val rows = if (only == null) changesSince(since, limit).map { Triple(it.tbl, it.rowKey, it.seq ?: since) }
        else db.syncQueries.changesSinceIn(since, only, limit).executeAsList().map { Triple(it.tbl, it.rowKey, it.seq) }
        val filter = if (recent) History.Filter(db) else null
        val list = rows.mapNotNull { (tbl, key, _) ->
            val row = readRow(tbl, key)
            if (filter != null && filter.skip(tbl, row)) null else com.vitrinapos.net.Change(tbl, key, row)
        }
        return ChangesPage(list, rows.maxOfOrNull { it.third } ?: since, rows.size.toLong() == limit)
    }

    /**
     * Compacta el registro de cambios (2.7f · B2): de cada registro queda solo su último cambio, que es lo único que piden
     * los equipos. Por tramos, para no detener las ventas. El catálogo en memoria no se afecta: el último cambio de cada
     * producto queda (ver Catalog). Devuelve cuántas filas quitó.
     */
    fun compactChangeLog(chunk: Long = 50_000): Long {
        val max = maxSeq()
        val before = db.syncQueries.changeLogCount().executeAsOne()
        var from = 0L
        while (from <= max) {
            val to = from + chunk
            locked { db.syncQueries.compactChangeLog(from, to) }
            from = to
        }
        return before - db.syncQueries.changeLogCount().executeAsOne()
    }

    /**
     * Mantenimiento de cada día (2.7f), en segundo plano y una vez cada 20 horas:
     * un equipo conectado borra su historial de más de 90 días; el que guarda los datos (solo o principal) compacta su registro de cambios.
     */
    fun startMaintenance(firstDelayMs: Long = 60_000) {
        scope.launch {
            kotlinx.coroutines.delay(firstDelayMs)
            while (true) {
                runCatching {
                    val last = metaGet("maint.at")?.toLongOrNull() ?: 0L
                    if (Time.now() - last > 20 * 3_600_000L) {
                        if (role == NetRole.CLIENT || role == NetRole.CLOUD) pruneOldHistory() else compactChangeLog()
                        metaPut("maint.at", Time.now().toString())
                    }
                }
                kotlinx.coroutines.delay(3_600_000L)
            }
        }
    }

    /** Ventas viejas para un equipo que las pide (en la nube o el principal). */
    fun historyRows(q: com.vitrinapos.net.HistoryQuery) = History.rows(db, driver, q)

    /** En un equipo conectado: borra el historial que pasó de los 90 días. Devuelve cuántas ventas quitó (2.7f). */
    fun pruneOldHistory(cutoff: Long = History.cutoff()): Long {
        // Solo un equipo conectado (a la nube o a un principal): la nube, el principal o un equipo solo guardan todo.
        if (remote == null || (role != NetRole.CLIENT && role != NetRole.CLOUD)) return 0
        val n = locked { db.transactionWithResult { History.prune(driver, cutoff).also { clearChangeLog() } } }
        driver.notifyListeners("sale", "saleItem", "ecfDoc", "saleReturn", "saleReturnItem", "stockMove", "auditLog")
        return n
    }

    /** Ventas anteriores a [before] traídas de la nube: cuántas llegaron y la fecha de la más vieja (para pedir las siguientes). */
    suspend fun fetchOlderSales(before: Long, limit: Int = 200): Pair<Int, Long?> {
        val r = remote ?: return 0 to null
        val changes = r.history(com.vitrinapos.net.HistoryQuery(before = before, limit = limit))
        if (changes.isEmpty()) return 0 to null
        withContext(io) { applyRemoteChanges(changes.map { Triple(it.t, it.k, it.row) }) }
        val sales = changes.filter { it.t == "sale" }
        return sales.size to sales.mapNotNull { it.row?.get("createdAt")?.jsonPrimitive?.longOrNull }.minOrNull()
    }

    /** Este equipo guarda solo lo reciente (conectado a la nube o a un principal). */
    val keepsRecentOnly: Boolean get() = remote != null && (role == NetRole.CLIENT || role == NetRole.CLOUD)

    /** Trae de la nube (o del principal) ventas que este equipo ya no guarda y las deja aquí. Devuelve cuántas ventas llegaron. */
    suspend fun fetchHistory(q: com.vitrinapos.net.HistoryQuery): Int {
        val r = remote ?: return 0
        val changes = r.history(q)
        if (changes.isEmpty()) return 0
        withContext(io) { applyRemoteChanges(changes.map { Triple(it.t, it.k, it.row) }) }
        return changes.count { it.t == "sale" }
    }

    fun readRow(table: String, key: String): JsonObject? = RowCodec.read(driver, table, key)

    fun appliedResult(opId: String): String? = db.syncQueries.appliedGet(opId).executeAsOneOrNull()


    // ================= Configuración =================

    suspend fun saveSettings(s: AppSettings) {
        // Con la tasa del dólar sola cada día, la tasa de PayPal la pone la nube: una pantalla abierta desde antes (con la
        // tasa de ayer) no la devuelve al guardar otra cosa. Para escribirla a mano se apaga primero "Sola cada día".
        val keepRate = withContext(io) { TasaDolar.parseAuto(settingNow(TasaDolar.AUTO_KEY)).on }
        val base = settings.value
        saveSettings(if (keepRate) s.copy(payPaypalRate = base.payPaypalRate) else s, base)
    }

    /** Guarda lo que cambió de [s] respecto de [base] (la configuración de la que se partió). */
    private suspend fun saveSettings(s: AppSettings, base: AppSettings) {
        val all = s.toMap()
        val local = all.filterKeys { it in AppSettings.LOCAL_KEYS }
        withContext(io) { synchronized(writeLock) { db.transaction { local.forEach { (k, v) -> db.syncQueries.metaPut("s.$k", v) } } } }
        val shared = all.filterKeys { it !in AppSettings.LOCAL_KEYS }
        val current = base.toMap()
        val changed = shared.filter { (k, v) -> current[k] != v }
            // Al terapeuta al que se le quitó la ficha se le marca, para que no parezca un guardado de un equipo de antes.
            .mapValues { (k, v) -> if (k == "spaTherapists") Therapists.markUnlinked(current[k].orEmpty(), v) else v }
        if (changed.isNotEmpty()) run(Op.SaveSettings(changed))
    }

    // Se parte de lo guardado (no del flujo de la pantalla, que se pone al día un instante después): dos cambios seguidos no se pisan.
    suspend fun updateSettings(change: (AppSettings) -> AppSettings) {
        // Se compara con la misma configuración leída de la base: el flujo [settings] puede ir unos milisegundos atrasado
        // y un cambio que vuelve al valor de antes no se guardaría.
        val base = withContext(platform.io) { currentSettings() }
        saveSettings(change(base), base)
    }

    // ================= Imágenes =================

    /** Archivo de una imagen guardada (se guarda solo el nombre para que los respaldos sirvan en cualquier equipo). */
    fun imageFile(name: String?): File? {
        if (name.isNullOrBlank()) return null
        val f = File(imagesDir, File(name).name)
        return if (f.exists()) f else null
    }

    /** Comprime la foto elegida, la guarda y, si este equipo está conectado, la envía al principal. */
    suspend fun importImage(temp: File, prefix: String = "p"): String? {
        val name = "${prefix}_${Time.now()}_${(1000..9999).random()}.jpg"
        val dest = File(imagesDir, name)
        val ok = withContext(io) { platform.saveCompressedJpeg(temp, dest) }
        if (!ok) return null
        // Sin internet la foto se queda aquí y se sube sola cuando vuelva la conexión.
        // Si ya se sabe que no hay red, ni se intenta: no se hace esperar a nadie (1.71).
        val r = remote
        if (r != null && r.knownOffline) queuePhoto(name)
        else try { r?.uploadImage(name, dest) } catch (e: IOException) { if (e is com.vitrinapos.net.HttpStatusException) throw e; queuePhoto(name) }
        return name
    }

    private val photoKey = "photos.pending"
    internal fun queuePhoto(name: String) = synchronized(photoKey) { metaPut(photoKey, (pendingPhotos() + name).distinct().joinToString(",")) }
    /** Fotos que todavía no llegan a la nube (se eligieron sin conexión). */
    fun pendingPhotos(): List<String> = metaGet(photoKey).orEmpty().split(',').filter { it.isNotBlank() }
    fun photoSent(name: String) = synchronized(photoKey) { metaPut(photoKey, (pendingPhotos() - name).joinToString(",")) }

    fun deleteImage(name: String?) {
        if (remote != null) return // las imágenes compartidas las administra el principal
        imageFile(name)?.delete()
    }

    // ================= Categorías, productos e inventario =================

    suspend fun saveCategory(id: Long?, name: String, color: Long): Long = run(Op.SaveCategory(id, name, color)).asId()

    suspend fun deleteCategory(id: Long) { run(Op.DeleteCategory(id)) }

    /**
     * Quita las categorías repetidas que están vacías (mismo nombre que otra y sin productos; ver [Categories.emptyDuplicates]).
     * Cada una se borra con su operación de siempre, que vuelve a revisar al aplicarse que siga vacía. Devuelve cuántas se quitaron.
     */
    suspend fun removeEmptyDuplicateCategories(): Int {
        val ids = Categories.emptyDuplicates(categories.value, products.value)
        var n = 0
        for (id in ids) if (runCatching { run(Op.DeleteCategory(id, onlyIfEmpty = true)) }.isSuccess) n++
        return n
    }

    /** El producto con la existencia de la sucursal de este equipo. */
    suspend fun productById(id: Long): Product? = withContext(io) {
        db.productQueries.selectById(id).executeAsOneOrNull()?.let { p -> atBranch(listOf(p), db.branchQueries.rowsOfProduct(id).executeAsList(), branchId).first() }
    }

    suspend fun productByCode(code: String): Product? = withContext(io) { db.productQueries.selectByCode(code.trim()).executeAsOneOrNull() }

    /** [was]: el producto como se veía al abrir su ficha (al cambiar uno): solo se guarda lo que se cambió ([EditMerge]). */
    suspend fun saveProduct(d: ProductDraft, was: ProductDraft? = null): Long = run(Op.SaveProduct(d, userName, was?.takeIf { d.id != null })).asId()

    /**
     * Masajes → Reservas en línea, "¿Qué se reserva aquí?": marca o desmarca "Se reserva en Masajes" en un servicio. Va
     * como su ficha (con lo que se veía), así otro equipo que cambia el mismo producto no pierde lo suyo.
     */
    suspend fun setBookSpa(id: Long, on: Boolean) {
        val p = withContext(io) { db.productQueries.selectById(id).executeAsOneOrNull() } ?: throw RuleException("Ese servicio ya no existe")
        val now = EditMerge.productNow(p, currentSettings().taxRate)
        saveProduct(now.copy(bookSpa = on), now)
    }

    /** [unusedOnly]: solo si no se ha usado, y lo que entró sale con un ajuste (Escanear y crear, ver [productUse]). */
    suspend fun deleteProduct(id: Long, unusedOnly: Boolean = false) { run(Op.DeleteProduct(id, unusedOnly, userName)) }

    /** Poner precios: guarda los precios en envíos de [ProductTemplates.PRICES_CHUNK] (cada envío espera en la cola si no hay internet). */
    suspend fun setPrices(prices: List<PriceChange>): Int {
        var n = 0
        for (part in prices.filter { it.price > 0 }.chunked(ProductTemplates.PRICES_CHUNK)) n += (run(Op.SetProductPrices(part, userName)) as? JsonPrimitive)?.intOrNull ?: part.size
        return n
    }

    /** Catálogo listo: la foto de la lista a cada producto pasado (en envíos de 200; solo a los que no tienen foto). */
    suspend fun setProductPhotos(photos: List<ProductPhoto>): Int {
        var n = 0
        for (part in photos.chunked(200)) n += (run(Op.SetProductPhotos(part, userName)) as? JsonPrimitive)?.intOrNull ?: part.size
        return n
    }

    /** Los productos que entraron con plantillas (importaciones "Plantilla: …" que no se deshicieron). */
    suspend fun templateProductIds(): Set<Long> = withContext(io) {
        db.importLogQueries.templates().executeAsList().flatMap { r ->
            runCatching { Op.json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(ImportUndo.serializer()), r.undo) }.getOrDefault(emptyList())
                .filter { it.created }.map { it.id }
        }.toSet()
    }

    /**
     * Poner descuento a varios productos: [pct] por ciento (0 = quitar el descuento) hasta [until] ("2026-12-31"; vacío =
     * sin fecha). Los que tienen oferta la pierden; los que quedarían debajo del costo no se tocan (salen en el resultado).
     */
    suspend fun setProductsDiscount(ids: List<Long>, pct: Int, until: String = ""): DiscountBatch {
        if (ids.isEmpty()) return DiscountBatch(0, 0, emptyList())
        val res = run(Op.SetProductsDiscount(ids.distinct(), pct, until.trim(), userName))
        (res as? JsonObject)?.let { o ->
            return DiscountBatch(o["done"]?.jsonPrimitive?.intOrNull ?: 0, o["replaced"]?.jsonPrimitive?.intOrNull ?: 0,
                (o["skipped"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList())
        }
        // Guardado en la cola (sin internet): lo que va a pasar según los productos de este equipo.
        val plan = Offers.plan(products.value.filter { it.id in ids.toSet() }, pct)
        return DiscountBatch(plan.apply.size, plan.withOffer.size, plan.belowCost.map { it.fullName })
    }

    /**
     * Poner precio por mayor a varios (85): el % general, un precio fijo a todos o que no se vendan por mayor; [min] cambia
     * también "desde N unidades" (null = no se toca). Con precio fijo, los que quedarían debajo del costo no se tocan.
     */
    suspend fun setProductsWholesale(ids: List<Long>, mode: Int, price: Long = 0, min: Double? = null): WholesaleBatch {
        if (ids.isEmpty()) return WholesaleBatch(0, emptyList())
        val res = run(Op.SetProductsWholesale(ids.distinct(), mode, price, min, userName))
        (res as? JsonObject)?.let { o ->
            return WholesaleBatch(o["done"]?.jsonPrimitive?.intOrNull ?: 0, (o["skipped"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList())
        }
        // Guardado en la cola (sin internet): lo que va a pasar según los productos de este equipo.
        val plan = Wholesale.plan(products.value.filter { it.id in ids.toSet() }, mode, price, Wholesale.of(settings.value))
        return WholesaleBatch(plan.apply.size, if (mode == Wholesale.FIXED) plan.belowCost.map { it.fullName } else emptyList())
    }

    private fun productsWholesaleLocal(op: Op.SetProductsWholesale): JsonElement {
        if (op.mode !in Wholesale.GENERAL..Wholesale.NONE) throw RuleException("Elige cómo se venden por mayor")
        if (op.mode == Wholesale.FIXED && op.price <= 0) throw RuleException("Escribe el precio fijo por mayor")
        if ((op.min ?: 0.0) < 0) throw RuleException("La cantidad \"desde\" no puede ser negativa")
        val list = op.ids.distinct().mapNotNull { db.productQueries.selectById(it).executeAsOneOrNull()?.takeIf { p -> p.active == 1L } }
        val plan = Wholesale.plan(list, op.mode, op.price, Wholesale.of(currentSettings()))
        for (p in plan.apply) db.productQueries.setWholesale(op.mode.toLong(), if (op.mode == Wholesale.FIXED) op.price else 0, op.min ?: p.wholesaleMin, p.id)
        val skipped = if (op.mode == Wholesale.FIXED) plan.belowCost else emptyList()
        return JsonObject(mapOf("done" to JsonPrimitive(plan.apply.size), "skipped" to JsonArray(skipped.map { JsonPrimitive(it.fullName) })))
    }

    /** Poner descuento a varios (dentro de la transacción). Devuelve cuántos cambió, a cuántos se les quitó la oferta y los que no (debajo del costo). */
    private fun productsDiscountLocal(op: Op.SetProductsDiscount): JsonElement {
        if (op.pct < 0 || op.pct > Offers.MAX_PCT) throw RuleException("El descuento va de 1 a ${Offers.MAX_PCT} %")
        if (op.pct > 0 && op.until.isNotBlank() && Offers.day(op.until) == null) throw RuleException("La fecha del descuento no es válida")
        val list = op.ids.distinct().mapNotNull { db.productQueries.selectById(it).executeAsOneOrNull()?.takeIf { p -> p.active == 1L } }
        val plan = Offers.plan(list, op.pct)
        for (p in plan.apply) {
            db.productQueries.setDiscount(op.pct.toLong(), if (op.pct > 0) op.until.trim() else "", p.id)
            if (op.pct > 0 && (p.offerPrice > 0 || p.offerUntil.isNotEmpty())) db.productQueries.setOffer(0, "", p.id)
        }
        return JsonObject(mapOf("done" to JsonPrimitive(plan.apply.size), "replaced" to JsonPrimitive(plan.withOffer.size),
            "skipped" to JsonArray(plan.belowCost.map { JsonPrimitive(it.fullName) })))
    }

    /** "No volver a pedir" (o volver a pedir) varios productos (Reportes → No se mueven). Devuelve cuántos cambió. */
    suspend fun setProductsNoReorder(ids: List<Long>, noReorder: Boolean): Int {
        if (ids.isEmpty()) return 0
        return (run(Op.SetProductsNoReorder(ids.distinct(), noReorder, userName)) as? JsonPrimitive)?.intOrNull ?: ids.distinct().size
    }

    /** Cambia el ITBIS de varios productos (exento, 18 % o 16 %). Devuelve cuántos cambió. */
    suspend fun setProductsTax(ids: List<Long>, choice: Itbis.Choice): Int {
        if (ids.isEmpty()) return 0
        val (taxable, rate) = Itbis.draftOf(choice)
        return (run(Op.SetProductsTax(ids, taxable, if (taxable) rate else null, userName)) as? JsonPrimitive)?.intOrNull ?: ids.size
    }

    /**
     * Editar en hoja: guarda todos los cambios juntos (una sola operación: todo o nada; sin internet, espera en la cola).
     * [reason]: el motivo del ajuste de las existencias. Devuelve cuántos productos cambió.
     */
    suspend fun editProductsBatch(items: List<SheetChange>, reason: String): Int {
        if (items.isEmpty()) return 0
        return (run(Op.EditProductsBatch(items, reason.trim(), userName)) as? JsonPrimitive)?.intOrNull ?: items.size
    }

    /** Asegura que los productos tengan código (para su QR). Devuelve id → código. */
    /**
     * "No conozco este código": guarda [code] en el producto (o en su presentación [pack]). Devuelve "main", "extra", "pack"
     * o "same" ("" si esperó en la cola).
     */
    suspend fun addProductCode(productId: Long, code: String, pack: Pack? = null): String =
        (run(Op.AddProductCode(productId, code, userName, pack?.name?.trim().orEmpty(), pack?.qty ?: 0.0)) as? JsonPrimitive)?.contentOrNull.orEmpty()

    suspend fun ensureCodes(ids: List<Long>): Map<Long, String> {
        if (ids.isEmpty()) return emptyMap()
        val r = run(Op.EnsureCodes(ids))
        return (r as? JsonObject)?.mapNotNull { (k, v) -> k.toLongOrNull()?.let { it to v.jsonPrimitive.content } }?.toMap() ?: emptyMap()
    }

    /** [seen]: la existencia que se mostraba al escribir el ajuste (sin ella, la que hay ahora en este equipo). */
    suspend fun adjustStock(productId: Long, newStock: Double, note: String, seen: Double? = null) {
        require(note.isNotBlank()) { "Escribe el motivo del ajuste" }
        val expected = seen ?: withContext(io) { stockAt(productId, branchId) }
        run(Op.AdjustStock(productId, newStock, note.trim(), userName, expected))
    }

    suspend fun registerEntry(lines: List<EntryLine>, supplierName: String?, note: String) { run(Op.RegisterEntry(lines, supplierName, note, userName)) }

    // ---------- Inventario (1.9) ----------

    /** IMEI en existencia en la sucursal de este equipo. */
    val availableUnits: StateFlow<List<com.vitrinapos.db.ProductUnit>> = screenList {
        combine(db.inventoryQueries.availableUnits().asFlow().mapToList(io), meta.map { branchOf(it) }.distinctUntilChanged()) { us, b ->
        us.filter { it.branchId == b }
    }.stateIn(scope, SharingStarted.Eagerly, db.inventoryQueries.availableUnits().executeAsList().filter { it.branchId == branchId })
    }

    val purchases: StateFlow<List<com.vitrinapos.db.Purchase>> = screenList {
        db.inventoryQueries.purchases(300).asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    suspend fun savePurchase(
        supplier: Supplier?, supplierName: String, supplierRnc: String, ncf: String, docDate: Long,
        lines: List<PurchaseLine>, tax: Long, paymentMethod: String, note: String, dueAt: Long? = null, branchId: Long? = null, orderId: Long? = null,
    ): Long = run(Op.SavePurchase(supplier?.id, supplierName, supplierRnc, ncf, docDate, lines, tax, paymentMethod, note, userName, dueAt, branchId, orderId)).asId()

    // ================= Pedidos por recibir (63) =================

    /** Lo que se le pidió a los proveedores y todavía no ha llegado (el más nuevo primero). */
    val purchaseOrders: StateFlow<List<com.vitrinapos.db.PurchaseOrder>> = screenList {
        db.purchaseOrderQueries.all().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, db.purchaseOrderQueries.all().executeAsList())
    }

    suspend fun purchaseOrderById(id: Long) = withContext(io) { db.purchaseOrderQueries.byId(id).executeAsOneOrNull() }

    /** "Convertir en compra": guarda el pedido para recibirlo después. Devuelve su id. */
    suspend fun savePurchaseOrder(id: Long?, supplierId: Long?, supplierName: String, lines: List<OrderLine>, note: String = ""): Long =
        run(Op.SavePurchaseOrder(id, supplierId, supplierName, lines, note, userName)).asId()

    suspend fun deletePurchaseOrder(id: Long) { run(Op.DeletePurchaseOrder(id, userName)) }

    /** El último costo de compra de cada producto (sin las compras anuladas). */
    suspend fun lastCosts(): Map<Long, Long> = withContext(io) {
        val out = HashMap<Long, Long>()
        db.inventoryQueries.lastCosts().executeAsList().forEach { out[it.productId] = it.unitCost }
        out
    }

    /**
     * El pedido sugerido separado por proveedor, con lo sugerido en presentaciones enteras (la que manda cada suplidor, si
     * Vitrina la recuerda de sus facturas) y el último costo.
     */
    suspend fun supplierOrders(days: Int): List<SupplierOrders.Group> {
        val list = reorderSuggestions(days)
        val last = lastCosts()
        return withContext(io) {
            val suppliers = db.supplierQueries.selectAll().executeAsList()
            val byRnc = suppliers.mapNotNull { sp -> sp.docId.filter(Char::isDigit).takeIf { it.isNotEmpty() }?.let { it to sp.id } }.toMap()
            val packs = db.supplierItemQueries.all().executeAsList().filter { it.packQty > 1 }
                .mapNotNull { si -> byRnc[si.supplierRnc.filter(Char::isDigit)]?.let { (it to si.productId) to si.packQty } }.toMap()
            SupplierOrders.build(list, suppliers, last, packs)
        }
    }

    // ================= Almacenes =================

    suspend fun moveStock(from: Long, to: Long, lines: List<TransferLine>, note: String = ""): Long = run(Op.MoveStock(from, to, lines, note, userName)).asId()

    /** Existencias de cada producto en cada almacén o sucursal activa: producto → (lugar → cantidad). */
    suspend fun stockByPlace(): Map<Long, Map<Long, Double>> = withContext(io) {
        val rows = db.branchQueries.stockAll().executeAsList()
        val out = HashMap<Long, HashMap<Long, Double>>()
        for (r in rows) out.getOrPut(r.productId) { HashMap() }[r.branchId] = r.qty
        // Productos sin filas por sucursal: lo suyo está en la Principal.
        for (p in db.productQueries.selectActive().executeAsList()) if (p.trackStock == 1L && p.id !in out) out[p.id] = hashMapOf(MAIN_BRANCH to p.stock)
        out
    }

    // ================= Cuentas por pagar =================

    val openPayables: StateFlow<List<com.vitrinapos.db.Payable>> = screenList {
        db.payableQueries.open().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    fun payablesSummary(list: List<com.vitrinapos.db.Payable>, now: Long = Time.now()): PayablesSummary {
        val overdue = list.filter { (it.dueAt ?: Long.MAX_VALUE) < now }
        val week = list.filter { (it.dueAt ?: Long.MAX_VALUE) in now..(Time.addDays(Time.startOfDay(now), 7)) }
        return PayablesSummary(overdue.sumOf { it.balance }, week.sumOf { it.balance }, list.sumOf { it.balance }, overdue.size, list.size)
    }

    suspend fun paidPayables(since: Long): List<com.vitrinapos.db.Payable> = withContext(io) { db.payableQueries.paidSince(since).executeAsList() }

    suspend fun payable(id: Long): com.vitrinapos.db.Payable? = withContext(io) { db.payableQueries.byId(id).executeAsOneOrNull() }

    suspend fun payablePayments(id: Long): List<com.vitrinapos.db.PayablePayment> = withContext(io) { db.payableQueries.paymentsOf(id).executeAsList() }

    suspend fun savePayable(id: Long?, kind: String, supplier: Supplier?, supplierName: String, concept: String, docNumber: String, amount: Long, dueAt: Long?, recurring: String, note: String,
                            areaId: Long? = null): Long =
        run(Op.SavePayable(id, kind, supplier?.id, supplier?.name ?: supplierName, concept, docNumber, amount, dueAt, recurring, note, userName, areaId)).asId()

    suspend fun payPayable(id: Long, amount: Long, method: String, note: String = "", bank: PayFrom? = null): Long =
        run(Op.PayPayable(id, amount, method, note, deviceId, userName, bank = bank)).asId()

    suspend fun voidPayablePayment(id: Long, reason: String) { run(Op.VoidPayablePayment(id, reason, deviceId, userName)) }

    suspend fun voidPayable(id: Long, reason: String) { run(Op.VoidPayable(id, reason, userName)) }

    suspend fun voidPurchase(id: Long, reason: String) { run(Op.VoidPurchase(id, reason, userName)) }

    suspend fun purchaseById(id: Long) = withContext(io) { db.inventoryQueries.purchaseById(id).executeAsOneOrNull() }

    suspend fun purchaseItems(id: Long) = withContext(io) { db.inventoryQueries.purchaseItems(id).executeAsList() }

    suspend fun purchasesBetween(from: Long, to: Long) = withContext(io) { db.inventoryQueries.purchasesBetween(from, to).executeAsList() }

    suspend fun stockLoss(productId: Long, qty: Double, reason: String, note: String, serials: List<String> = emptyList(), authorizedBy: String = "") {
        run(Op.StockLoss(productId, qty, reason, note, serials, userName, authorizedBy))
    }

    suspend fun lossesBetween(from: Long, to: Long) = withContext(io) { db.stockMoveQueries.lossesBetween(from, to).executeAsList() }

    // ================= Carnicería (66) =================

    /** Despieza [weight] (kilos de la pieza) en sus cortes. Devuelve el id del despiece. */
    suspend fun breakDown(pieceId: Long, weight: Double, cuts: List<CutLine>): Long = run(Op.BreakDown(pieceId, weight, cuts, userName)).asId()

    /** Los despieces de una pieza (el más nuevo primero): para "Como la última vez". */
    suspend fun breakdownsOf(pieceId: Long, limit: Long = 6): List<com.vitrinapos.db.Breakdown> = withContext(io) { db.breakdownQueries.byPiece(pieceId, limit).executeAsList() }

    /** Los últimos despieces de todas las piezas. */
    suspend fun recentBreakdowns(limit: Long = 20): List<com.vitrinapos.db.Breakdown> = withContext(io) { db.breakdownQueries.recent(limit).executeAsList() }

    suspend fun breakdownById(id: Long): com.vitrinapos.db.Breakdown? = withContext(io) { db.breakdownQueries.byId(id).executeAsOneOrNull() }

    /**
     * Lo que costó la última entrada de [p], por su unidad de compra (centavos por kilo): de cómo se compró (10 kg a RD$420)
     * o, en una compra de antes, del costo por libra pasado a kilos. null si nunca se ha comprado.
     */
    suspend fun lastBuyCost(p: Product): Long? = withContext(io) {
        val buy = Butcher.buyUnitOf(p)
        val i = db.inventoryQueries.lastBuys(p.id, 1).executeAsList().firstOrNull() ?: return@withContext null
        if (i.buyQty > 0 && i.buyCost > 0 && Scale.norm(i.buyUnit) == buy) i.buyCost
        else if (i.unitCost > 0) Butcher.buyCost(i.unitCost, buy, p.unit) else null
    }

    /** La última línea de compra de [p] (cuántos kilos entraron la última vez). */
    suspend fun lastBuy(p: Product): com.vitrinapos.db.PurchaseItem? = withContext(io) { db.inventoryQueries.lastBuys(p.id, 1).executeAsList().firstOrNull() }

    suspend fun applyCount(lines: List<CountLine>, note: String): Long = run(Op.ApplyCount(lines, note, userName)).asId()

    suspend fun counts() = withContext(io) { db.inventoryQueries.counts().executeAsList() }

    suspend fun countItems(id: Long) = withContext(io) { db.inventoryQueries.countItems(id).executeAsList() }

    /** Conteo en curso de este equipo (se guarda para no perderlo si se cierra la app). */
    fun countDraft(): Map<Long, Pair<Double, Double>> = metaGet("count.draft")?.split(';')?.mapNotNull { e ->
        val (id, c, x) = e.split(':').takeIf { it.size == 3 } ?: return@mapNotNull null
        id.toLongOrNull()?.let { pid -> pid to ((c.toDoubleOrNull() ?: 0.0) to (x.toDoubleOrNull() ?: 0.0)) }
    }?.toMap() ?: emptyMap()

    fun saveCountDraft(d: Map<Long, Pair<Double, Double>>) = metaPut("count.draft", d.entries.joinToString(";") { "${it.key}:${it.value.first}:${it.value.second}" })

    suspend fun returnSale(saleId: Long, lines: List<ReturnLine>, reason: String, refundMethod: String, authorizedBy: String = "", refunds: List<PayPart> = emptyList()): Long {
        if (saleId < 0) throw OfflineException("Esta venta todavía no llega al equipo principal.")
        return run(Op.ReturnSale(saleId, lines, reason, if (refunds.size > 1) Banks.methodOf(refunds) else refunds.singleOrNull()?.method ?: refundMethod, deviceId, userName, authorizedBy,
            refunds = if (refunds.size > 1) refunds else emptyList())).asId()
    }

    suspend fun returnsBySale(saleId: Long) = withContext(io) { db.inventoryQueries.returnsBySale(saleId).executeAsList() }

    suspend fun returnItemsBySale(saleId: Long) = withContext(io) { db.inventoryQueries.returnItemsBySale(saleId).executeAsList() }

    suspend fun returnsBetween(from: Long, to: Long) = withContext(io) { db.inventoryQueries.returnsBetween(from, to).executeAsList() }

    suspend fun addUnits(productId: Long, serials: List<String>) { run(Op.AddUnits(productId, serials, userName)) }

    suspend fun mergeProducts(keepId: Long, mergeIds: List<Long>, name: String) { run(Op.MergeProducts(keepId, mergeIds, name)) }

    /** Resultado de importar: cuántos productos nuevos, cuántos cambiaron y cuántos no se tocaron. */
    data class ImportResult(val batch: String, val created: Int, val updated: Int, val skipped: Int,
        /** Los que quedaron vendiéndose por peso (vacío con un principal de antes). */
        val weighed: List<Long> = emptyList())

    /** Importa las filas en partes de [ProductImport.CHUNK]; [progress] recibe cuántas van. */
    suspend fun importProducts(fileName: String, policy: String, items: List<ImportItem>, progress: (Int) -> Unit = {}): ImportResult {
        val batch = UUID.randomUUID().toString()
        var c = 0; var u = 0; var s = 0; var done = 0
        val weighed = mutableListOf<Long>()
        for (part in items.chunked(ProductImport.CHUNK)) {
            val r = run(Op.ImportProducts(batch, fileName, policy, part, userName)) as? JsonObject
            (r?.get("weighed") as? kotlinx.serialization.json.JsonArray)?.forEach { e -> e.jsonPrimitive.longOrNull?.let { weighed += it } }
            c += r?.get("created")?.jsonPrimitive?.intOrNull ?: 0
            u += r?.get("updated")?.jsonPrimitive?.intOrNull ?: 0
            s += r?.get("skipped")?.jsonPrimitive?.intOrNull ?: 0
            done += part.size
            progress(done)
        }
        return ImportResult(batch, c, u, s, weighed.distinct())
    }

    /** "Ponerles número": el número de báscula de cada producto (id → número), todo junto. */
    suspend fun setScaleCodes(codes: Map<Long, String>) { if (codes.isNotEmpty()) run(Op.SetScaleCodes(codes.map { (id, c) -> ScaleCodeItem(id, c) }, userName)) }

    suspend fun undoImport(batch: String) { run(Op.UndoImport(batch, userName)) }

    /** Importaciones de las últimas 24 horas (para deshacer). */
    fun recentImports() = db.importLogQueries.recent(Time.now() - ProductImport.UNDO_MS).asFlow().mapToList(io)

    /** Anota algo en la actividad (si falla, no detiene lo que se estaba haciendo). */
    suspend fun logEvent(action: String, detail: String) { runCatching { run(Op.LogEvent(action, detail)) } }

    suspend fun activity(from: Long, to: Long) = withContext(io) { db.auditQueries.between(from, to).executeAsList() }

    fun activityFlow(from: Long) = db.auditQueries.between(from, Long.MAX_VALUE).asFlow().mapToList(io)

    /** Producto por su código o por uno de sus códigos alternos (productos unidos). */
    fun productForCode(code: String, list: List<Product> = products.value): Product? {
        val c = code.trim()
        if (c.isEmpty()) return null
        fun exact(x: String) = list.firstOrNull { it.code.equals(x, true) } ?: list.firstOrNull { p -> p.altCodes.split(',').any { it.trim().equals(x, true) } }
        // El lector con otro idioma de teclado ("'" en vez de "-"): solo si no está tal cual.
        return exact(c) ?: ScanCodes.layoutVariants(c).firstNotNullOfOrNull { exact(it) }
    }

    /**
     * Lo que dice un código, como en Vender: la presentación (la funda de 100, con su producto) o el producto (la unidad,
     * presentación null). El conteo físico suma lo que trae la presentación (+100) o 1.
     */
    fun unitsForCode(code: String, list: List<Product> = products.value): Pair<Product, Pack?>? =
        packForCode(code, list) ?: productForCode(code, list)?.let { it to null }

    /** Presentación con ese código de barras (la funda de mentas), con su producto. */
    fun packForCode(code: String, list: List<Product> = products.value): Pair<Product, Pack>? {
        val c = code.trim()
        if (c.isEmpty()) return null
        for (p in list) if (p.packs.isNotEmpty()) Packs.presentations(p).firstOrNull { it.code.equals(c, true) }?.let { return p to it }
        return null
    }

    suspend fun unitsOf(productId: Long) = withContext(io) { db.inventoryQueries.unitsByProduct(productId).executeAsList() }

    /** De estos IMEI, los que ya están en existencia (en cualquier producto): IMEI → (producto, nombre). Así la ficha avisa antes de guardar. */
    suspend fun unitOwners(serials: List<String>): Map<String, Pair<Long, String>> = withContext(io) {
        cleanSerials(serials).distinct().mapNotNull { sn ->
            db.inventoryQueries.availableUnit(sn).executeAsOneOrNull()?.let { u ->
                sn to (u.productId to (db.productQueries.selectById(u.productId).executeAsOneOrNull()?.fullName ?: "otro producto"))
            }
        }.toMap()
    }

    suspend fun searchUnits(q: String) = withContext(io) { db.inventoryQueries.searchUnits(q.trim().uppercase()).executeAsList() }

    /** Kardex de un producto: saldo anterior y movimientos del periodo. */
    /** Kardex de un producto en una sucursal (por defecto, la de este equipo): saldo inicial y movimientos. */
    suspend fun kardex(productId: Long, from: Long, to: Long, branch: Long = branchId): Pair<Double, List<StockMove>> = withContext(io) {
        val all = db.stockMoveQueries.kardex(productId, 0, to).executeAsList().filter { it.branchId == branch }
        all.filter { it.createdAt < from }.sumOf { it.qty } to all.filter { it.createdAt >= from }
    }

    suspend fun movesByProduct(productId: Long): List<StockMove> = withContext(io) { db.stockMoveQueries.selectByProduct(productId).executeAsList().filter { it.branchId == branchId } }

    suspend fun recentMoves(limit: Long = 100) = withContext(io) { db.stockMoveQueries.selectRecent(limit).executeAsList() }

    // ================= Clientes y proveedores =================

    /** [was]: el cliente como se veía al abrir la ficha (al cambiar uno): solo se guarda lo que se cambió ([EditMerge]). */
    suspend fun saveClient(id: Long?, name: String, phone: String, email: String, docId: String, address: String, notes: String, healthNotes: String? = null, birthday: String? = null,
        wholesale: Boolean? = null, waOptIn: Boolean? = null, was: ClientWas? = null): Long =
        run(Op.SaveClient(id, name, phone, email, docId, address, notes, healthNotes = healthNotes, birthday = birthday, wholesale = wholesale, waOptIn = waOptIn,
            was = was?.takeIf { id != null })).asId()

    /** WhatsApp automático (89): el permiso del cliente (la fecha cambia solo si cambia el permiso). */
    internal fun setClientWaOpt(id: Long, on: Boolean, now: Long) {
        val c = db.clientQueries.selectById(id).executeAsOneOrNull() ?: return
        if ((c.waOptIn == 1L) != on) db.clientQueries.setWaOpt(if (on) 1 else 0, now, id)
    }

    suspend fun deleteClient(id: Long) { run(Op.DeleteClient(id)) }

    suspend fun clientById(id: Long): Client? = withContext(io) { db.clientQueries.selectById(id).executeAsOneOrNull() }

    suspend fun salesByClient(id: Long): List<Sale> = withContext(io) { db.saleQueries.selectByClient(id).executeAsList() }

    suspend fun saveSupplier(id: Long?, name: String, contact: String, phone: String, email: String, docId: String, address: String, notes: String): Long =
        run(Op.SaveSupplier(id, name, contact, phone, email, docId, address, notes)).asId()

    suspend fun deleteSupplier(id: Long) { run(Op.DeleteSupplier(id)) }

    // ================= Ventas =================

    fun totalsFor(lines: List<CartLine>, discount: Long, s: AppSettings = settings.value): Totals =
        Totals.compute(lines.map { it.input }, discount, s.taxRate, s.pricesIncludeTax)

    /**
     * Registra la venta, descuenta el inventario y devuelve el id de la venta.
     * Si este equipo está conectado y se perdió la red, la venta queda guardada para enviarse después.
     */
    suspend fun recordSale(
        lines: List<CartLine>,
        client: Client?,
        discount: Long,
        paymentMethod: String,
        received: Long,
        quoteId: Long?,
        fiscal: FiscalChoice? = null,
        allowNoStock: Boolean = false,
        dueAt: Long? = null,
        downMethod: String = "",
        giftClientId: Long? = null,
        giftFrom: String = "",
        giftPays: List<GiftPay> = emptyList(),
        washTicketId: Long? = null,
        washPlan: WashPlanSale? = null,
        prepaid: List<Long> = emptyList(),
        insurance: SaleInsurance? = null,
        rx: ControlledRx? = null,
        pays: List<PayPart> = emptyList(),
        orderId: Long? = null,
        priceAuthBy: String = "",
        creditPay: Long = 0,
        keepChange: Boolean = false,
        envases: List<EnvaseQty> = emptyList(),
        pointsUsed: Long = 0,
        pointsPay: Long = 0,
        wholesale: Boolean = false,
        wholesaleBy: String = "",
    ): Long {
        val user = currentUser.value
        val op = Op.RecordSale(
            lines, client?.id, client?.name ?: "Consumidor final", discount, if (pays.size > 1) Banks.methodOf(pays) else paymentMethod, received, quoteId,
            deviceId, user?.id, user?.name ?: "", Time.now(), fiscal = fiscal, allowNoStock = allowNoStock, dueAt = dueAt, downMethod = downMethod,
            giftClientId = giftClientId, giftFrom = giftFrom, giftPays = giftPays, washTicketId = washTicketId, washPlan = washPlan, prepaid = prepaid,
            insurance = insurance, rx = rx, pays = pays, orderId = orderId, priceAuthBy = priceAuthBy, creditPay = creditPay, keepChange = keepChange,
            envases = envases,
            pointsUsed = pointsUsed, pointsPay = pointsPay, wholesale = wholesale, wholesaleBy = wholesaleBy,
        )
        pays.firstOrNull { it.method == PaymentMethods.TRANSFER }?.accountId?.let(::rememberTransferAccount)
        // La misma venta tocada dos veces mientras se guarda no se cobra dos veces.
        return once(op.copy(createdAt = 0), keepMs = 0) { recordSaleOp(op) }
    }

    // ---------- Controlados y pedido sugerido (1.74) ----------

    /** Una línea del libro de controlados: un movimiento con su saldo y, si es venta, los datos de la receta. */
    data class BookRow(val move: com.vitrinapos.db.StockMove, val product: Product?, val saleNumber: Long?, val rx: com.vitrinapos.db.ControlledRx?)

    /** Movimientos de los medicamentos controlados de esta sucursal entre dos fechas. */
    suspend fun controlledBook(from: Long, to: Long): List<BookRow> = withContext(io) {
        val products = db.productQueries.selectActive().executeAsList().associateBy { it.id }
        db.controlledQueries.movesOfControlled(branchId, from, to).executeAsList().map { m ->
            val n = Regex("#(\\d+)").find(m.note)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { m.type == MoveType.SALE || m.type == MoveType.VOID || m.type == MoveType.RETURN }
            val sale = n?.let { db.saleQueries.selectByNumber(it).executeAsList().firstOrNull() }
            BookRow(m, products[m.productId] ?: db.productQueries.selectById(m.productId).executeAsOneOrNull(), n, sale?.let { db.controlledQueries.rxBySale(it.id).executeAsOneOrNull() })
        }
    }

    /** Lo que conviene pedir: lo vendido por día (últimos [window] días) para que alcance [days] días, sin contar lo que vence antes y sin bajar del mínimo. */
    data class Reorder(val product: Product, val perDay: Double, val stock: Double, val expiring: Double, val coverDays: Double?, val suggested: Double)

    suspend fun reorderSuggestions(days: Int, window: Int = 60): List<Reorder> = withContext(io) {
        val now = Time.now()
        val sold = db.controlledQueries.soldSince(branchId, now - window * 86_400_000L).executeAsList().associate { it.productId to (it.sold ?: 0.0) }
        val lots = db.lotQueries.lotsAll().executeAsList().filter { it.branchId == branchId }
        // "No volver a pedir" (Reportes → No se mueven): no salen en el pedido sugerido.
        db.productQueries.selectActive().executeAsList().filter { it.trackStock == 1L && it.isService == 0L && it.noReorder == 0L }.mapNotNull { p ->
            val perDay = (sold[p.id] ?: 0.0).coerceAtLeast(0.0) / window
            val stock = stockAt(p.id).coerceAtLeast(0.0)
            val expiring = lots.filter { it.productId == p.id && Lots.daysLeft(it.expiresAt, now) <= days }.sumOf { it.qty }.coerceAtMost(stock)
            val usable = stock - expiring
            val target = maxOf(perDay * days, p.minStock)
            val need = kotlin.math.ceil(target - usable)
            if (need <= 0 || (perDay == 0.0 && p.minStock <= 0)) null
            else Reorder(p, perDay, stock, expiring, if (perDay > 0) usable / perDay else null, need)
        }.sortedBy { it.coverDays ?: 0.0 }
    }

    // ---------- Lotes y vencimientos: pantallas ----------

    /** Todos los lotes con existencia (de todas las sucursales), del que vence antes al que vence después. */
    fun lotsFlow() = db.lotQueries.lotsAll().asFlow().mapToList(io)
    suspend fun saveLot(id: Long?, productId: Long, lot: String, expiresAt: Long, qty: Double): Long = run(Op.SaveLot(id, productId, lot, expiresAt, qty)).asId()
    suspend fun removeLot(lotId: Long, qty: Double, toSupplier: Boolean, note: String) { run(Op.RemoveLot(lotId, qty, toSupplier, note, userName)) }

    // ---------- Seguros (ARS): pantallas ----------

    val insurers: StateFlow<List<com.vitrinapos.db.Insurer>> = db.insuranceQueries.insurers().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.insuranceQueries.insurers().executeAsList())

    /** Ventas con seguro (sin las anuladas), de la más nueva a la más vieja. */
    fun insuranceAuthsFlow() = db.insuranceQueries.authsAll().asFlow().mapToList(io)
    fun insuranceClaimsFlow() = db.insuranceQueries.claims().asFlow().mapToList(io)
    suspend fun insuranceForSale(saleId: Long) = withContext(io) { db.insuranceQueries.authBySale(saleId).executeAsOneOrNull() }
    suspend fun claimById(id: Long) = withContext(io) { db.insuranceQueries.claimById(id).executeAsOneOrNull() }
    suspend fun authsOfClaim(id: Long) = withContext(io) { db.insuranceQueries.authsOfClaim(id).executeAsList() }

    suspend fun saveInsurer(id: Long?, name: String, rnc: String, pct: Int, payDays: Int, code: String, portal: String, requireRx: Boolean, active: Boolean): Long =
        run(Op.SaveInsurer(id, name, rnc, pct, payDays, code, portal, requireRx, active)).asId()
    suspend fun setInsuranceRx(authId: Long, rx: Boolean, doctor: String) { run(Op.SetInsuranceRx(authId, rx, doctor)) }
    suspend fun createInsuranceClaim(insurerId: Long, from: Long, to: Long): Long = run(Op.CreateInsuranceClaim(insurerId, from, to, userName)).asId()
    suspend fun payInsuranceClaim(claimId: Long, paid: Long, method: String, glosses: List<InsuranceGloss>) { run(Op.PayInsuranceClaim(claimId, paid, method, glosses, userName)) }
    suspend fun voidInsuranceClaim(claimId: Long) { run(Op.VoidInsuranceClaim(claimId)) }

    private suspend fun recordSaleOp(op: Op.RecordSale): Long {
        checkVersion(op)
        val lines = op.lines; val giftPays = op.giftPays
        val r = remote ?: return withContext(io) { applyLocal(op) }.asId()
        val opId = UUID.randomUUID().toString()
        // Las tarjetas de regalo se revisan en la nube (o en el principal): sin conexión no se pueden vender ni usar.
        // Pagar con saldo a favor o con puntos sí se puede sin internet, hasta lo que el equipo sabe que tiene el cliente
        // (lo que ya gastó sin internet aquí cuenta): si al llegar tenía menos, la venta queda y lo de más queda "por revisar".
        // Dejar el cambio como saldo a favor también (nivel 45): entra al saldo y a la caja aquí y se confirma al llegar.
        val gifts = giftPays.isNotEmpty() || lines.any { it.giftCode.isNotBlank() }
        val noGiftOffline = "Sin conexión no se pueden vender ni usar tarjetas de regalo. Quítalas de la venta o espera a que vuelva el internet."
        if (r.knownOffline && gifts) throw RuleException(noGiftOffline)
        if (r.knownOffline) return withContext(io) { recordSaleOffline(op, opId, false) }
        // Con cambios esperando en la cola (hechos sin internet), la venta va detrás de ellos para llegar en orden
        // (la caja que se abrió, el cliente o la ARS que se creó, el conteo que se hizo antes).
        if (!gifts && withContext(io) { db.syncQueries.outboxCount().executeAsOne() } > 0) {
            val id = withContext(io) { recordSaleOffline(op, opId, false) }
            r.sendPending()
            return id
        }
        return try {
            remoteWork { r.execute(op, opId) }.asId()
        } catch (e: IOException) {
            if (e is com.vitrinapos.net.HttpStatusException) throw e
            // Se cortó la respuesta: la venta pudo haber llegado. Se reintenta la misma (con el mismo identificador
            // no se duplica: si ya estaba, devuelve la que ya existe) antes de guardarla sin conexión (2.7b).
            val uncertain = (e as? OfflineException)?.maybeApplied == true
            // Si ya se sabe que no hay red, no se reintenta: se guarda aquí con el mismo identificador y al enviarse no se duplica.
            if (uncertain && !r.knownOffline) {
                kotlinx.coroutines.delay(1_000)
                try { return r.execute(op, opId).asId() } catch (e2: IOException) { if (e2 is com.vitrinapos.net.HttpStatusException) throw e2 }
            }
            if (gifts) throw RuleException(if (uncertain) "Se cortó la conexión: revisa en Ventas si la venta entró antes de cobrarla otra vez." else noGiftOffline)
            withContext(io) { recordSaleOffline(op, opId, uncertain) }
        }
    }

    // ================= Lavadero =================

    /** Los turnos de hoy y los que quedaron abiertos (el tablero). Se vuelve a pedir al cambiar el día. */
    fun washBoard(day: String = Washes.day(Time.now())) = db.washQueries.board(day, branchId).asFlow().mapToList(io)

    /** Servicios del lavadero: los servicios con precios por tamaño de vehículo. */
    fun washServices(list: List<Product> = products.value): List<Product> =
        list.filter { it.active == 1L && it.isService == 1L && it.washPrices.isNotBlank() }.sortedBy { it.name.lowercase() }

    suspend fun washById(id: Long) = withContext(io) { db.washQueries.byId(id).executeAsOneOrNull() }

    /** El turno de un código escaneado ("L034-7K3P"). */
    suspend fun washByCode(code: String) = withContext(io) { db.washQueries.byCode(code.trim().uppercase()).executeAsOneOrNull() }

    /** Lo que se sabe de una placa: sus últimas visitas (para reconocer al cliente al escribirla). */
    suspend fun plateHistory(plate: String, limit: Long = 20) = withContext(io) {
        val p = Washes.plate(plate)
        if (p.length < 3) emptyList() else db.washQueries.byPlate(p, limit).executeAsList()
    }

    suspend fun washesBetween(from: Long, to: Long) = withContext(io) { db.washQueries.between(from, to).executeAsList() }

    suspend fun saveWashTicket(
        id: Long?, plate: String, type: VehicleType, color: String, model: String, client: Client?, clientName: String, phone: String,
        items: List<WashItem>, note: String = "", bay: Int = 0, washer: String = "", reservation: String = "", reward: Boolean = false, memberId: Long? = null,
    ): Long = run(Op.SaveWashTicket(id, plate, type.name, color, model, client?.id, client?.name ?: clientName, client?.phone?.ifBlank { null } ?: phone,
        items, note, bay, washer, reservation, userName, reward, memberId)).asId()

    /** Los vehículos que han venido: placa, visitas, gasto y la última vez. */
    suspend fun washVehicles(limit: Long = 500) = withContext(io) { db.washQueries.vehicles(limit).executeAsList() }

    suspend fun setWashStatus(id: Long, status: String, bay: Int = 0, washer: String = "") { run(Op.SetWashStatus(id, status, bay, washer, userName)) }
    suspend fun setWashTip(id: Long, tip: Long) { run(Op.SetWashTip(id, tip, userName)) }
    /** Socios del lavadero (al día primero), al día. */
    fun washMembers() = db.washMemberQueries.all().asFlow().mapToList(io)
    suspend fun washMemberById(id: Long) = withContext(io) { db.washMemberQueries.byId(id).executeAsOneOrNull() }
    /** El socio activo con esa placa (o null). */
    suspend fun washMemberForPlate(plate: String) = withContext(io) {
        val p = Washes.plate(plate)
        if (p.length < 3) null else db.washMemberQueries.active().executeAsList().firstOrNull { p in WashMembers.platesOf(it) }
    }
    /** Planes del lavadero que se venden (membresías y paquetes). */
    fun washPlans(list: List<Product> = products.value): List<Product> = list.filter { it.active == 1L && it.washPlan.isNotBlank() }.sortedBy { it.price }
    suspend fun cancelWashMember(id: Long) { run(Op.CancelWashMember(id, userName)) }
    suspend fun setWashMemberPlates(id: Long, plates: List<String>) { run(Op.SetWashMemberPlates(id, plates, userName)) }

    suspend fun setWashPhotos(id: Long, photos: List<String>) { run(Op.SetWashPhotos(id, photos.joinToString(","), userName)) }

    /** Insumos del lavadero que se están acabando (los que gastan los servicios y ya llegaron a su mínimo). */
    fun lowWashSupplies(list: List<Product> = products.value): List<Product> {
        val ids = washServices(list).flatMap { WashPrices.parse(it.washPrices)?.supplies.orEmpty() }.map { it.productId }.toSet()
        return list.filter { it.id in ids && it.trackStock == 1L && it.stock <= it.minStock }.sortedBy { it.name.lowercase() }
    }

    /**
     * Lo de cada lavador en un período (para pagarle): lavados, lo cobrado en servicios, su comisión (con el porcentaje
     * que tenía al lavar), propinas y tiempo promedio de lavado. Cuenta lo que quedó listo o se entregó en el período.
     */
    suspend fun washerReport(from: Long, to: Long): List<WasherPay> = withContext(io) {
        val s = currentSettings()
        val products = HashMap<Long, Product?>()
        fun product(id: Long) = products.getOrPut(id) { db.productQueries.selectById(id).executeAsOneOrNull() }
        val tickets = db.washQueries.washed(from, to).executeAsList().filter { it.washer.isNotBlank() }
        val names = (Therapists.parse(s.washers).map { it.name } + tickets.map { it.washer }).distinct()
        names.map { name ->
            val mine = tickets.filter { it.washer == name }
            // La comisión va sobre los servicios de lavado (no sobre productos como un ambientador).
            fun services(t: WashTicket) = WashItems.parse(t.items).filter { i -> i.productId == null || product(i.productId!!)?.isService == 1L }
                .sumOf { Math.round((it.listPrice ?: it.price) * it.qty) }
            val commission = mine.sumOf { t -> Math.round(services(t) * (t.washerPct.coerceAtLeast(0)) / 100.0) }
            val times = mine.mapNotNull { t -> val a = t.startedAt; val b = t.readyAt; if (a != null && b != null && b > a) (b - a) / 60_000 else null }
            WasherPay(name, Therapists.parse(s.washers).firstOrNull { it.name == name }?.pct ?: mine.lastOrNull()?.washerPct?.toInt() ?: 0,
                mine.size, mine.sumOf { services(it) }, commission, mine.sumOf { it.tip }, if (times.isEmpty()) 0 else times.average().toInt(), mine)
        }.filter { it.washes > 0 || Therapists.parse(s.washers).any { t -> t.name == it.name } }
    }

    /** Las líneas para cobrar un turno en Vender (sin tocar existencias: son servicios). */
    fun washCartLines(t: WashTicket): List<CartLine> = WashItems.parse(t.items).map { i ->
        val p = i.productId?.let { id -> products.value.firstOrNull { it.id == id } }
        // Un producto que se vende con el lavado (ambientador) sí rebaja su existencia; los servicios no.
        if (p != null && p.washPrices.isBlank() && p.isService == 0L) CartLine.of(p).copy(qty = i.qty, price = i.price)
        else (p?.let { CartLine.of(it) } ?: CartLine(null, i.name, "", 1.0, i.price, 0, true, null, false, service = true))
            .copy(name = i.name, qty = i.qty, price = i.price, trackStock = false, service = true)
    }

    /** "Prepara tu lavadero": los servicios de siempre con precios por tamaño (se pueden cambiar después). */
    suspend fun seedWashServices() {
        if (washServices(withContext(io) { db.productQueries.selectActive().executeAsList() }).isNotEmpty()) return
        fun w(moto: Long, carro: Long, yipeta: Long, camioneta: Long, camion: Long, min: Int) = WashPrices(mapOf(
            VehicleType.MOTO.name to moto, VehicleType.CARRO.name to carro, VehicleType.YIPETA.name to yipeta,
            VehicleType.CAMIONETA.name to camioneta, VehicleType.CAMION.name to camion), min)
        listOf(
            "Lavado básico" to w(20_000, 35_000, 45_000, 50_000, 90_000, 20),
            "Lavado completo" to w(30_000, 50_000, 60_000, 70_000, 120_000, 40),
            "Encerado" to w(25_000, 40_000, 45_000, 50_000, 90_000, 20),
            "Lavado de motor" to w(20_000, 30_000, 35_000, 40_000, 60_000, 15),
            "Aspirado profundo" to w(0, 25_000, 30_000, 30_000, 50_000, 15),
        ).forEach { (name, prices) ->
            saveProduct(ProductDraft(null, name, "", null, null, 0, prices.priceFor(VehicleType.CARRO, 1), 0.0, 0.0, "servicio", true, false, null, "",
                isService = true, washPrices = prices))
        }
    }

    // ================= Reservas en línea (API) =================

    /** Las reservas de ayer en adelante (y las que llegaron hace poco), al día. */
    fun bookings(): kotlinx.coroutines.flow.Flow<List<com.vitrinapos.db.Booking>> {
        val from = Time.addDays(Time.startOfDay(), -1)
        return db.bookingQueries.recent(from, Time.now() - 2 * 86_400_000L).asFlow().mapToList(io)
    }

    suspend fun bookingById(id: Long) = withContext(io) { db.bookingQueries.byId(id).executeAsOneOrNull() }
    suspend fun bookingByCode(code: String) = withContext(io) { db.bookingQueries.byCode(Bookings.normalize(code)).executeAsOneOrNull() }

    /** Servicios que salen en la página de reservas. */
    suspend fun bookableServices(kind: String, web: Boolean = true): List<Product> = withContext(io) {
        bookable(kind, db.productQueries.selectActive().executeAsList(), currentSettings(), web)
    }

    /** Las horas de un día para reservar ([productIds] da la duración en masajes; [therapist] = "" cualquiera). */
    suspend fun bookingSlots(kind: String, date: kotlinx.datetime.LocalDate, productIds: List<Long> = emptyList(), therapist: String = "", now: Long = Time.now(), extras: List<Long> = emptyList()): List<BookingSlot> =
        withContext(io) {
            val s = currentSettings()
            val c = Bookings.conf(s, kind)
            if (!Bookings.dayOpen(c, date, now)) return@withContext emptyList()
            val start = Time.startOfDay(date)
            if (kind == BookingKind.WASH) {
                val taken = db.bookingQueries.active(BookingKind.WASH, start, Time.addDays(start, 1)).executeAsList()
                    .groupingBy { Time.local(it.startAt).hour }.eachCount()
                return@withContext Bookings.washSlots(s, date, now, taken)
            }
            val minutes = (runCatching { bookingItems(kind, productIds, VehicleType.CARRO, true) }.getOrNull()?.sumOf { it.minutes } ?: 60) +
                SpaExtras.minutesFor(this@Repository, productIds.firstOrNull(), extras)
            val (open, close) = Bookings.hours(c)
            val step = c.step.coerceIn(15, 120)
            val earliest = now + c.minHours.coerceIn(0, 72) * 3_600_000L
            generateSequence(open) { it + step }.takeWhile { it + minutes <= close }.map { m ->
                val at = start + m * 60_000L
                BookingSlot(at, Clock.label(m), at >= earliest && spaAssign(at, minutes, therapist) != null)
            }.toList()
        }

    suspend fun createBooking(op: Op.CreateBooking): Long = run(op.copy(user = userName)).asId()
    suspend fun setBookingStatus(id: Long, status: String) { run(Op.SetBookingStatus(id, status, userName, userName)) }
    suspend fun moveBooking(id: Long, startAt: Long) { run(Op.MoveBooking(id, startAt, false, userName)) }
    /** El cliente llegó: devuelve el turno del lavadero (o la cita de masajes). */
    suspend fun arriveBooking(id: Long): Long = run(Op.ArriveBooking(id, userName)).asId()

    // ================= Cobros en línea =================

    /** Cobros con tarjeta desde [since] (los pendientes viejos no salen). */
    fun paymentsFlow(since: Long, limit: Long = 500): Flow<List<com.vitrinapos.db.Payment>> =
        db.paymentQueries.recent(since, limit).asFlow().mapToList(io)

    /** Depósitos pagados que todavía no se usaron en una venta (para descontarlos al cobrar). */
    fun unappliedPaymentsFlow(): Flow<List<com.vitrinapos.db.Payment>> = db.paymentQueries.unapplied().asFlow().mapToList(io)

    suspend fun refundPayment(id: Long, note: String) { run(Op.RefundPayment(id, note, userName)) }

    /** Enlaces de pago desde [since]. */
    fun payLinksFlow(since: Long, limit: Long = 300): Flow<List<com.vitrinapos.db.PayLink>> =
        db.payLinkQueries.recent(since, limit).asFlow().mapToList(io)

    suspend fun cancelPayLink(id: Long) { run(Op.CancelPayLink(id, userName)) }

    /** Membresías que se cobran solas: marca, últimos 4 y cómo va cada una (sin la clave de la tarjeta, que no sale de la nube). */
    fun autoPaysFlow(): Flow<List<com.vitrinapos.db.AutoPay>> = db.autoPayQueries.all().asFlow().mapToList(io)

    /** Encender o apagar el cobro automático de una membresía (necesita internet). */
    suspend fun setAutoPay(id: Long, on: Boolean) { run(Op.SetAutoPay(id, on, userName)) }

    // ================= Membresías =================

    /** Cambia cuando cambia una membresía o se usa una sesión (las pantallas se actualizan). */
    val membershipTick: StateFlow<Long> = db.membershipQueries.all().asFlow().map { System.nanoTime() }.stateIn(scope, SharingStarted.Eagerly, 0L)

    /** Cada membresía con su cliente, su plan y el paquete del mes. */
    suspend fun memberships(): List<MemberRow> = withContext(io) {
        val clients = db.clientQueries.selectAll().executeAsList().associateBy { it.id }
        db.membershipQueries.all().executeAsList().mapNotNull { m ->
            val c = clients[m.clientId] ?: return@mapNotNull null
            val plan = db.productQueries.selectById(m.productId).executeAsOneOrNull()
            val pk = db.spaQueries.membershipPackages(m.clientId, m.productId).executeAsList().firstOrNull()
            MemberRow(m, c, plan, pk)
        }
    }

    suspend fun setMembership(id: Long, status: String, note: String = "") { run(Op.SetMembership(id, status, note, userName)) }

    // ================= Tarjetas de regalo =================

    val giftBatches: StateFlow<List<com.vitrinapos.db.GiftBatch>> = screenList {
        db.giftQueries.batches().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }
    /** Cambia cuando cambia cualquier tarjeta (las pantallas se actualizan sin leerlas todas). */
    val giftTick: StateFlow<Long> = db.giftQueries.allCards().asFlow().map { System.nanoTime() }.stateIn(scope, SharingStarted.Eagerly, 0L)

    suspend fun giftCard(code: String): GiftCardInfo? = withContext(io) { giftInfo(code) }

    suspend fun giftCardsOfBatch(batchId: Long): List<com.vitrinapos.db.GiftCard> = withContext(io) { db.giftQueries.cardsOfBatch(batchId).executeAsList() }

    suspend fun giftBatch(id: Long): com.vitrinapos.db.GiftBatch? = withContext(io) { db.giftQueries.batchById(id).executeAsOneOrNull() }

    /** Lotes con lo hecho, vendido, usado y lo que falta por dar (en dinero). */
    suspend fun giftStats(): List<GiftBatchStats> = withContext(io) {
        val cards = db.giftQueries.allCards().executeAsList().groupBy { it.batchId }
        db.giftQueries.batches().executeAsList().map { b ->
            val list = cards[b.id].orEmpty()
            val sold = list.count { it.saleId != null }
            val used = list.count { it.status == GiftCards.USED }
            val active = list.filter { it.status == GiftCards.ACTIVE }
            val pending = if (b.kind == GiftCards.AMOUNT) active.sumOf { it.balance } else active.size * b.price
            GiftBatchStats(b, list.size, sold, used, active.size, if (b.sold == 1L || b.kind == GiftCards.AMOUNT) pending else 0)
        }
    }

    /** Crea un lote con [qty] tarjetas de código único. Devuelve su id. */
    suspend fun createGiftBatch(
        name: String, kind: String, amount: Long, productId: Long?, price: Long, sold: Boolean, qty: Int, expiresAt: Long?,
        template: String, title: String, message: String, background: String?, items: List<GiftItem> = emptyList(),
    ): Long {
        if (qty !in 1..GiftCards.MAX_BATCH) throw RuleException("Se pueden hacer de 1 a ${GiftCards.MAX_BATCH} tarjetas por lote")
        val taken = withContext(io) { db.giftQueries.allCards().executeAsList().map { it.code }.toSet() }
        val codes = GiftCards.newCodes(name, qty, taken)
        val op = Op.CreateGiftBatch(name, kind, amount, productId, price, sold, expiresAt, template, title, message, background, codes, userName, items)
        return run(op, op.copy(codes = emptyList())).asId()
    }

    suspend fun updateGiftBatch(id: Long, name: String, template: String, title: String, message: String, background: String?) {
        run(Op.UpdateGiftBatch(id, name, template, title, message, background))
    }

    /** Canjea una tarjeta de servicio o paquete. Devuelve el id del paquete que queda en la ficha (0 si no hay). */
    suspend fun redeemGift(code: String, clientId: Long?): Long = run(Op.RedeemGiftCard(GiftCards.normalize(code), clientId, userName)).asId()

    suspend fun voidGift(code: String, reason: String) { run(Op.VoidGiftCard(GiftCards.normalize(code), reason, userName)) }

    /** Línea del carrito para vender una tarjeta: la de monto no lleva ITBIS (se cobra al usarla) ni ganancia. */
    fun giftCartLine(g: GiftCardInfo): CartLine {
        val product = g.batch.productId?.let { id -> products.value.firstOrNull { it.id == id } }
        val amount = g.batch.kind == GiftCards.AMOUNT
        return CartLine(
            productId = null, name = "Tarjeta de regalo · ${g.what(settings.value.currencySymbol)}", code = g.card.code, qty = 1.0, price = g.batch.price,
            cost = if (amount) g.batch.price else if (product != null && product.isService != 1L)
                GiftItems.of(g.batch).sumOf { i -> ((products.value.firstOrNull { it.id == i.productId }?.cost ?: 0) * i.qty).toLong() } else 0, taxable = if (amount) false else product?.taxable != 0L, imagePath = null, trackStock = false,
            service = true, giftCode = g.card.code, taxRate = if (amount) null else product?.taxRate,
        )
    }

    // ================= Centro de masajes =================

    /** Cambia cuando se vende un paquete o se usa una sesión (las pantallas se actualizan). */
    val recentSessionUses: StateFlow<List<com.vitrinapos.db.SessionUse>> = screenList {
        db.spaQueries.recentUses(30).asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }
    val activePackages: StateFlow<List<com.vitrinapos.db.ClientPackage>> = screenList {
        db.spaQueries.activePackages().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    suspend fun packagesOfClient(clientId: Long): List<com.vitrinapos.db.ClientPackage> = withContext(io) { db.spaQueries.packagesOfClient(clientId).executeAsList() }
    suspend fun packageById(id: Long): com.vitrinapos.db.ClientPackage? = withContext(io) { db.spaQueries.packageById(id).executeAsOneOrNull() }
    suspend fun sessionsOfClient(clientId: Long, limit: Long = 50): List<com.vitrinapos.db.SessionUse> = withContext(io) { db.spaQueries.usesOfClient(clientId, limit).executeAsList() }
    suspend fun sessionUse(id: Long): com.vitrinapos.db.SessionUse? = withContext(io) { db.spaQueries.useById(id).executeAsOneOrNull() }

    /** Usa una sesión del paquete. Devuelve el id del uso (para imprimir el ticket). */
    suspend fun useSession(packageId: Long, therapist: String, room: String, note: String = "", tip: Long = 0): Long =
        run(Op.UseSession(packageId, therapist, room, note, deviceId, userName, tip = tip.coerceAtLeast(0))).asId()

    suspend fun voidSessionUse(id: Long, reason: String) { run(Op.VoidSessionUse(id, reason, userName)) }

    // ---------- Agenda y terapeutas (fase B) ----------

    val agendaVersion: StateFlow<List<com.vitrinapos.db.Appointment>> = screenList {
        db.agendaQueries.between(Time.startOfDay(), Long.MAX_VALUE).asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    suspend fun appointmentsBetween(from: Long, to: Long): List<com.vitrinapos.db.Appointment> = withContext(io) { db.agendaQueries.between(from, to).executeAsList() }
    suspend fun appointment(id: Long): com.vitrinapos.db.Appointment? = withContext(io) { db.agendaQueries.byId(id).executeAsOneOrNull() }
    suspend fun appointmentsOfClient(clientId: Long, limit: Long = 20): List<com.vitrinapos.db.Appointment> = withContext(io) { db.agendaQueries.ofClient(clientId, limit).executeAsList() }

    suspend fun saveAppointment(op: Op.SaveAppointment): Long = run(op.copy(user = userName)).asId()

    /** Recordatorio por WhatsApp (93): las citas de hoy en adelante cuyo cliente pidió cambiarlas (el aviso amarillo de la agenda). */
    suspend fun appointmentsWantingChange(now: Long = Time.now()): List<com.vitrinapos.db.Appointment> =
        withContext(io) { db.agendaQueries.wantsChange(Time.startOfDay(now)).executeAsList() }

    /** Quita el aviso de "quiere cambiarla" de una cita (✕ en la agenda). */
    suspend fun clearAppointmentWa(id: Long) { run(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CLEAR)) }

    /** Los recordatorios de las citas por WhatsApp automático (93): lo que eligió el negocio. */
    val apptRemindConf: StateFlow<ApptReminders.Config> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> ApptReminders.parse(rows.firstOrNull { it.key == ApptReminders.SETTING }?.content) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, apptRemindConfNow())

    fun apptRemindConfNow(): ApptReminders.Config = ApptReminders.parse(db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == ApptReminders.SETTING }?.content)

    suspend fun saveApptRemindConf(c: ApptReminders.Config) { run(Op.SaveSettings(mapOf(ApptReminders.SETTING to ApptReminders.encode(c)))) }

    /** Tasa del dólar de PayPal: "Sola cada día" con su margen, o "La escribo yo" (lo que eligió el negocio; ver [TasaDolar]). */
    val payRateAuto: StateFlow<TasaDolar.Auto> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> TasaDolar.parseAuto(rows.firstOrNull { it.key == TasaDolar.AUTO_KEY }?.content) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, TasaDolar.parseAuto(settingNow(TasaDolar.AUTO_KEY)))

    /** Tasa del dólar de PayPal: lo que calculó la nube (la tasa leída que se aplicó y la que espera respuesta). */
    val payRateCloud: StateFlow<TasaDolar.Cloud> = db.settingQueries.selectAll().asFlow().mapToList(io)
        .map { rows -> TasaDolar.parseCloud(rows.firstOrNull { it.key == TasaDolar.CLOUD_KEY }?.content) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, TasaDolar.parseCloud(settingNow(TasaDolar.CLOUD_KEY)))

    private fun settingNow(key: String): String? = db.settingQueries.selectAll().executeAsList().firstOrNull { it.key == key }?.content

    /**
     * Guarda cómo se pone la tasa del dólar de PayPal en una sola operación: lo que eligió el negocio ([auto]), lo de la
     * nube ([cloud], si cambia) y la tasa ([rate], si cambia). Sin internet queda en la cola, como todo.
     */
    suspend fun savePayRate(auto: TasaDolar.Auto? = null, cloud: TasaDolar.Cloud? = null, rate: Long? = null) {
        val values = buildMap {
            auto?.let { put(TasaDolar.AUTO_KEY, TasaDolar.encodeAuto(it)) }
            cloud?.let { put(TasaDolar.CLOUD_KEY, TasaDolar.encodeCloud(it)) }
            rate?.let { put("payPaypalRate", it.coerceAtLeast(0).toString()) }
        }
        if (values.isNotEmpty()) run(Op.SaveSettings(values))
    }

    /** Cambia el estado de una cita. Devuelve el id de la sesión usada (0 si no se usó ninguna). */
    suspend fun setAppointmentStatus(id: Long, status: String, tip: Long = 0): Long =
        run(Op.SetAppointmentStatus(id, status, deviceId, userName, tip.coerceAtLeast(0))).asId()

    // ---------- Masajes (92): horas bloqueadas, vacaciones, la próxima cita y las repetidas ----------

    /** Cambia cuando se bloquean o se quitan horas (la agenda se pone al día). */
    val spaBlockTick: StateFlow<Long> = db.spaBlockQueries.between(Long.MAX_VALUE, Long.MIN_VALUE).asFlow().map { System.nanoTime() }.stateIn(scope, SharingStarted.Eagerly, 0L)

    /** Horas bloqueadas y vacaciones o permisos aprobados de los terapeutas entre [from] y [to]. */
    suspend fun spaOff(from: Long, to: Long): List<SpaOff> = withContext(io) { SpaAgenda.offBetween(this@Repository, from, to) }

    /** Lo que la agenda pone en cada cita (📦 🎁 ⚠ y "No vino (2.ª vez)"). */
    suspend fun agendaInfo(list: List<com.vitrinapos.db.Appointment>): AgendaInfo = withContext(io) { SpaAgenda.info(this@Repository, list) }

    suspend fun saveSpaBlock(therapist: String, startAt: Long, endAt: Long, reason: String): Long = run(Op.SaveSpaBlock(therapist, startAt, endAt, reason, userName)).asId()

    suspend fun removeSpaBlock(id: Long) { run(Op.RemoveSpaBlock(id, userName)) }

    /** Por qué no se puede una cita nueva a esa hora (null = se puede), para apagar en Nueva cita al terapeuta que no puede. */
    suspend fun spaSlotCheck(startAt: Long, minutes: Int, therapist: String, room: String): String? = withContext(io) { spaSlotProblem(startAt, minutes, therapist, room) }

    /** "¿Agendamos la próxima?": la cita [id] dentro de [weeks] semanas (la misma hora o la primera libre de ese día). */
    suspend fun proposeNext(id: Long, weeks: Int, now: Long = Time.now()): NextSlot? = withContext(io) {
        val a = db.agendaQueries.byId(id).executeAsOneOrNull() ?: return@withContext null
        SpaAgenda.nextSlot(this@Repository, a.startAt, a.minutes.toInt(), a.therapist, a.room, Time.addDays(Time.startOfDay(a.startAt), 7 * weeks), true, now)
    }

    /**
     * Citas repetidas como [base] (una operación por cita, así se guardan sin internet y por la red del local): [count] citas,
     * la primera [firstWeeks] semanas después del día de [base] y luego cada [everyWeeks]. Con [fallback], si a esa hora no se
     * puede, la primera hora libre de ese día con esa terapeuta. Las que no caben se dicen y se agendan las demás.
     */
    suspend fun scheduleRepeats(base: Op.SaveAppointment, firstWeeks: Int, everyWeeks: Int, count: Int, fallback: Boolean, now: Long = Time.now()): RepeatResult {
        val created = mutableListOf<Long>()
        val failed = mutableListOf<Pair<Long, String>>()
        val day0 = Time.startOfDay(base.startAt)
        for (i in 0 until count.coerceIn(0, 52)) {
            val day = Time.addDays(day0, 7 * (firstWeeks + i * everyWeeks.coerceAtLeast(1)))
            val slot = withContext(io) { SpaAgenda.nextSlot(this@Repository, base.startAt, base.minutes, base.therapist.trim(), base.room.trim(), day, fallback, now) }
            val at = slot.startAt
            if (at == null) { failed += day to slot.why; continue }
            runCatching { saveAppointment(base.copy(id = null, startAt = at, room = slot.room)) }
                .onSuccess { created += it }.onFailure { failed += day to (it.message ?: "No se pudo") }
        }
        return RepeatResult(created, failed)
    }

    /** Cumpleaños, consentimiento y notas de salud del cliente (centro de masajes). */
    suspend fun saveSpaFile(c: Client, birthday: String, healthNotes: String, consentNotes: String?) {
        run(Op.SaveClient(c.id, c.name, c.phone, c.email, c.docId, c.address, c.notes, healthNotes = healthNotes, birthday = birthday, consentNotes = consentNotes, was = ClientWas.of(c)))
    }

    /** Resumen del día para la agenda: citas, cabinas libres ahora, por confirmar mañana, cumpleaños y paquetes por renovar. */
    suspend fun spaToday(now: Long = Time.now()): SpaToday = withContext(io) {
        val day = Time.startOfDay(now)
        val tomorrow = Time.addDays(day, 1)
        val gone = setOf(AppointmentStatus.CANCELLED, AppointmentStatus.NO_SHOW)
        val today = db.agendaQueries.between(day, tomorrow).executeAsList().filter { it.status !in gone }
        val rooms = currentSettings().spaRooms.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val busy = today.filter { it.status != AppointmentStatus.DONE && it.startAt <= now && it.startAt + it.minutes * 60_000L > now }.map { it.room }.toSet()
        val confirm = db.agendaQueries.between(tomorrow, Time.addDays(tomorrow, 1)).executeAsList().count { it.status == AppointmentStatus.PENDING && it.remindedAt == null }
        val birthdays = db.clientQueries.withBirthday().executeAsList()
            .mapNotNull { c -> Birthday.daysUntil(c.birthday, now)?.takeIf { it <= 7 }?.let { c to Time.addDays(day, it) } }.sortedBy { it.second }
        // Paquetes por renovar: clientes cuyos paquetes vigentes suman 1 sesión o menos.
        val clients = db.clientQueries.selectAll().executeAsList().associateBy { it.id }
        val renew = db.spaQueries.allPackages().executeAsList().groupBy { it.clientId }.mapNotNull { (cid, packs) ->
            val left = packs.filter { (it.expiresAt ?: 0) == 0L || it.expiresAt!! > now }.sumOf { it.sessions - it.used }
            if (left <= 1) clients[cid]?.let { it to left } else null
        }.sortedBy { it.second }
        SpaToday(today.size, rooms.count { it !in busy }, rooms.size, confirm, birthdays, renew)
    }

    /**
     * "Prepara tu centro": crea los servicios elegidos (con sus paquetes y membresías), las cabinas, los terapeutas y el
     * horario, todo de una vez.
     */
    suspend fun setupSpa(services: List<SpaPreset>, rooms: List<String>, therapists: List<Therapist>, open: String, close: String, buffer: Int) {
        val existing = products.value.map { it.name.lowercase() }.toSet()
        for (p in services) {
            if (p.name.lowercase() in existing) continue
            saveProduct(ProductDraft(null, p.name, "", null, null, 0, p.price, 0.0, 0.0, "servicio", true, false, null, p.detail,
                isService = true, sessions = p.sessions, sessionDays = p.days, membership = p.membership))
        }
        updateSettings {
            it.copy(
                spaRooms = rooms.map { r -> r.replace(",", " ").trim() }.filter { r -> r.isNotEmpty() }.joinToString(",").ifBlank { it.spaRooms },
                spaTherapists = if (therapists.any { t -> t.name.isNotBlank() }) Therapists.format(therapists) else it.spaTherapists,
                spaOpen = open, spaClose = close, spaBuffer = buffer.coerceIn(0, 60), spaSetupDone = true,
            )
        }
    }

    suspend fun markReminded(id: Long) { run(Op.MarkReminded(id)) }

    suspend fun packagesOfSale(saleId: Long): List<com.vitrinapos.db.ClientPackage> = withContext(io) { db.spaQueries.packagesOfSale(saleId).executeAsList() }

    /** Resumen del centro de masajes entre [from] y [to] y lo que hay por dar hoy. */
    suspend fun spaReport(from: Long, to: Long): SpaReport = withContext(io) {
        val now = Time.now()
        val products = HashMap<Long, Product?>()
        fun perSession(p: com.vitrinapos.db.ClientPackage): Long {
            val pr = p.productId?.let { id -> products.getOrPut(id) { db.productQueries.selectById(id).executeAsOneOrNull() } } ?: return 0
            return if (pr.sessions > 0) pr.price / pr.sessions else 0
        }
        val uses = db.spaQueries.usesBetween(from, to).executeAsList().filter { it.status == SpaStatus.OK }
        val sold = db.spaQueries.packagesBetween(from, to).executeAsList().filter { it.status == SpaStatus.OK }
        val appts = db.agendaQueries.between(from, to).executeAsList()
        val active = db.spaQueries.allPackages().executeAsList().filter { it.used < it.sessions && ((it.expiresAt ?: 0) == 0L || it.expiresAt!! > now) }
        val clients = db.clientQueries.selectAll().executeAsList().associateBy { it.id }
        // Para renovar: clientes cuyos paquetes vigentes suman 1 sesión o menos (y que tuvieron alguno).
        val byClient = db.spaQueries.allPackages().executeAsList().groupBy { it.clientId }
        val renew = byClient.mapNotNull { (cid, packs) ->
            val left = packs.filter { (it.expiresAt ?: 0) == 0L || it.expiresAt!! > now }.sumOf { it.sessions - it.used }
            if (left <= 1) clients[cid]?.let { it to left } else null
        }.sortedBy { it.second }
        SpaReport(
            sessions = uses.size, sessionsValue = uses.sumOf { u -> db.spaQueries.packageById(u.packageId).executeAsOneOrNull()?.let(::perSession) ?: 0 },
            packagesSold = sold.size, packagesValue = sold.sumOf { perSession(it) * it.sessions },
            gifts = sold.count { it.giftFrom.isNotBlank() },
            appointmentsDone = appts.count { it.status == AppointmentStatus.DONE }, noShows = appts.count { it.status == AppointmentStatus.NO_SHOW },
            prepaidSessions = active.sumOf { it.sessions - it.used }, prepaidValue = active.sumOf { (it.sessions - it.used) * perSession(it) },
            expiring = active.filter { (it.expiresAt ?: 0) in now..(now + 30 * 86_400_000L) }.map { it to clients[it.clientId] },
            toRenew = renew,
        )
    }

    /** Terapeutas: los de Configuración, o los usuarios activos (sin comisión) si no se han configurado. */
    fun therapists(): List<Therapist> {
        val listed = Therapists.parse(settings.value.spaTherapists)
        // Un terapeuta que es un usuario desactivado no sale para elegir (Bajas, 67).
        return Bajas.withoutInactive(listed, users.value) { it.name }.ifEmpty { users.value.filter { it.active == 1L }.map { Therapist(it.name, 0) } }
    }

    /** Sesiones y comisiones de cada terapeuta entre [from] y [to]. */
    suspend fun therapistReport(from: Long, to: Long): List<TherapistReport> = withContext(io) {
        val rates = Therapists.parse(currentSettings().spaTherapists).associate { it.name to it.pct }
        val packs = HashMap<Long, com.vitrinapos.db.ClientPackage?>()
        val products = HashMap<Long, Product?>()
        fun perSession(packageId: Long): Long {
            val p = packs.getOrPut(packageId) { db.spaQueries.packageById(packageId).executeAsOneOrNull() } ?: return 0
            val pr = p.productId?.let { id -> products.getOrPut(id) { db.productQueries.selectById(id).executeAsOneOrNull() } } ?: return 0
            return if (pr.sessions > 0) pr.price / pr.sessions else 0
        }
        data class Row(val name: String, val value: Long, val tip: Long, val session: Boolean = true)
        val rows = mutableListOf<Row>()
        db.spaQueries.usesBetween(from, to).executeAsList().filter { it.status == SpaStatus.OK && it.therapist.isNotBlank() }
            .forEach { rows += Row(it.therapist, perSession(it.packageId), it.tip) }
        // Citas terminadas sin paquete (servicio suelto): su precio.
        db.agendaQueries.between(from, to).executeAsList().filter { it.status == AppointmentStatus.DONE && it.packageId == null && it.therapist.isNotBlank() }
            .forEach { rows += Row(it.therapist, it.price + SpaExtras.price(it), it.tip) }
        // Extras (95): con paquete, la sesión cubre el servicio y los extras se cobran: también cuentan para la comisión.
        db.agendaQueries.between(from, to).executeAsList().filter { it.status == AppointmentStatus.DONE && it.packageId != null && it.therapist.isNotBlank() && it.extras.isNotBlank() }
            .forEach { rows += Row(it.therapist, SpaExtras.price(it), 0, session = false) }
        rows.groupBy { it.name }.map { (name, list) ->
            val value = list.sumOf { it.value }
            val pct = rates[name] ?: 0
            TherapistReport(name, list.count { it.session }, value, pct, value * pct / 100, list.sumOf { it.tip })
        }.sortedByDescending { it.sessions }
    }

    suspend fun setHealthNotes(c: Client, notes: String) {
        run(Op.SaveClient(c.id, c.name, c.phone, c.email, c.docId, c.address, c.notes, healthNotes = notes, was = ClientWas.of(c)))
    }

    // ================= Ventas a crédito =================

    /** Últimos abonos (las pantallas de crédito se actualizan cuando cambian). */
    val recentCreditPayments: StateFlow<List<com.vitrinapos.db.CreditPayment>> = screenList {
        db.creditQueries.recent(30).asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Ventas a crédito con saldo pendiente (la más vencida primero). */
    suspend fun receivables(): List<Sale> = withContext(io) { db.saleQueries.receivables().executeAsList() }

    suspend fun clientBalance(clientId: Long): Long = withContext(io) { db.saleQueries.balanceOfClient(clientId).executeAsOne() }

    suspend fun salesOfClient(clientId: Long): List<Sale> = withContext(io) { db.saleQueries.selectByClient(clientId).executeAsList() }

    suspend fun paymentsOfSale(saleId: Long): List<com.vitrinapos.db.CreditPayment> = withContext(io) { db.creditQueries.bySale(saleId).executeAsList() }

    suspend fun paymentsOfClient(clientId: Long): List<com.vitrinapos.db.CreditPayment> = withContext(io) { db.creditQueries.byClient(clientId).executeAsList() }
    /** Abonos a ventas a crédito entre dos fechas (Por cobrar: lo cobrado este mes). */
    suspend fun creditPaymentsBetween(from: Long, to: Long): List<com.vitrinapos.db.CreditPayment> = withContext(io) { db.creditQueries.between(from, to).executeAsList() }

    suspend fun creditReceipt(number: Long): List<com.vitrinapos.db.CreditPayment> = withContext(io) { db.creditQueries.byNumber(number).executeAsList() }

    /** Recibe un abono. Devuelve el número del recibo. */
    suspend fun receiveCreditPayment(clientId: Long?, saleId: Long?, amount: Long, method: String, note: String = "", accountId: Long? = null): Long =
        run(Op.ReceiveCreditPayment(clientId, saleId, amount, method, note, deviceId, userName,
            accountId = accountId ?: if (method == PaymentMethods.TRANSFER) transferAccountFor()?.id else null)).asId()

    suspend fun voidCreditPayment(number: Long, reason: String) { run(Op.VoidCreditPayment(number, reason, deviceId, userName)) }

    /** Cambia el límite de crédito de un cliente (0 = sin crédito). */
    suspend fun setCreditLimit(c: Client, limit: Long) {
        run(Op.SaveClient(c.id, c.name, c.phone, c.email, c.docId, c.address, c.notes, creditLimit = limit, was = ClientWas.of(c)))
    }

    suspend fun voidSale(saleId: Long, reason: String = "") {
        if (saleId < 0) throw OfflineException("Esta venta todavía no llega al equipo principal. Podrás anularla cuando se envíe.")
        run(Op.VoidSale(saleId, userName, reason, deviceId))
    }

    // ================= Facturación electrónica =================

    val ecfDocs: StateFlow<List<com.vitrinapos.db.EcfDoc>> = screenList {
        db.fiscalQueries.recentDocs(500).asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }
    val fiscalRanges: StateFlow<List<com.vitrinapos.db.FiscalSequence>> = db.fiscalQueries.ranges().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    val fiscalBlocks: StateFlow<List<com.vitrinapos.db.FiscalSequence>> = db.fiscalQueries.allBlocks().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Facturas recibidas de los suplidores (2.4b). */
    val ecfReceived: StateFlow<List<com.vitrinapos.db.EcfReceived>> = screenList {
        db.ecfReceivedQueries.recent(500).asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    suspend fun answerReceivedEcf(id: Long, approve: Boolean, reason: String) { run(Op.AnswerReceivedEcf(id, approve, reason.trim(), userName)) }
    /** "Aceptar de todos modos" una factura recibida que no se pudo confirmar con la DGII: pasa a cuentas por pagar y al 606. */
    suspend fun acceptReceivedEcfAnyway(id: Long) { run(Op.AnswerReceivedEcf(id, true, "", userName, acceptUnverified = true)) }

    // ---------- Enviar productos a la báscula de etiquetas (62) ----------

    /** Lo último que se mandó a la báscula de cada producto. */
    val scaleSent: StateFlow<List<com.vitrinapos.db.ScaleSent>> = screenList {
        db.scaleSentQueries.all().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, db.scaleSentQueries.all().executeAsList())
    }

    /**
     * Anota lo que se mandó a la báscula (y el número de báscula de los que no tenían). [replace]: fue "Reemplazar todo":
     * lo anotado de los demás se quita.
     */
    suspend fun markScaleSent(items: List<ScaleSentItem>, replace: Boolean = false) { run(Op.MarkScaleSent(items, userName, replace)) }

    /** "Traer de la báscula": crea los que faltan (sin contar existencia) y toma de la báscula lo confirmado (nombre, precio, días). */
    suspend fun importScaleItems(items: List<ScaleImportItem>): ScaleSend.ImportResult {
        val r = run(Op.ImportScaleItems(items, userName)) as? JsonObject
        fun n(k: String) = r?.get(k)?.jsonPrimitive?.intOrNull ?: 0
        return ScaleSend.ImportResult(n("created"), n("updated"), n("prices"), n("names"), n("unblocked"))
    }

    private fun markScaleSentLocal(op: Op.MarkScaleSent, now: Long): Int {
        // Vacío solo al reemplazar todo (devolver una copia sin productos de Vitrina: ya no queda ninguno en la báscula).
        if (op.items.isEmpty() && !op.replace) throw RuleException("Marca por lo menos un producto")
        val active = db.productQueries.selectActive().executeAsList()
        var n = 0
        for (i in op.items.distinctBy { it.productId }) {
            val p = db.productQueries.selectById(i.productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: continue
            val code = i.code.trim()
            val num = code.toIntOrNull()?.takeIf { it in 1..Txp.MAX_CODE && code.length <= 6 } ?: throw RuleException("${p.name}: el número de báscula no es válido")
            if (p.scaleCode.isBlank()) {
                // Sin número: se le pone el del archivo, si ningún otro lo tiene (otro equipo pudo usarlo mientras tanto).
                active.firstOrNull { it.id != p.id && it.scaleCode.toIntOrNull() == num }
                    ?.let { throw RuleException("El número de báscula $code ya lo tiene \"${it.name}\". Vuelve a preparar el archivo.") }
                db.productQueries.setScale(code, p.shelfDays, p.id)
            } else if (p.scaleCode.toIntOrNull() != num) throw RuleException("${p.name} cambió de número de báscula. Vuelve a preparar el archivo.")
            db.scaleSentQueries.upsert(p.id, code, i.name.take(60), i.price.coerceAtLeast(0), i.shelfDays.coerceIn(0, 999).toLong(), now, op.user.take(60))
            n++
        }
        if (op.replace) {
            // La báscula quedó solo con lo enviado: los demás ya no están en ella (salen "Nuevo" si se vuelven a mandar).
            val keep = op.items.map { it.productId }.toSet()
            db.scaleSentQueries.all().executeAsList().filter { it.productId !in keep }.forEach { db.scaleSentQueries.remove(it.productId) }
        }
        return n
    }

    private fun importScaleLocal(op: Op.ImportScaleItems, now: Long): JsonElement {
        if (op.items.isEmpty()) throw RuleException("El archivo no trae productos")
        val len = currentSettings().scaleCodeLen.coerceIn(4, 6)
        var created = 0
        var updated = 0
        var prices = 0
        var names = 0
        var unblocked = 0
        for (i in op.items.distinctBy { it.code.toIntOrNull() }) {
            val num = i.code.trim().toIntOrNull()?.takeIf { it in 1..Txp.MAX_CODE } ?: continue
            val active = db.productQueries.selectActive().executeAsList()
            val p = i.productId?.let { id -> db.productQueries.selectById(id).executeAsOneOrNull()?.takeIf { it.active == 1L } }
                ?: active.firstOrNull { it.scaleCode.toIntOrNull() == num }
            val id = if (p != null) {
                // Unido ("Sí, unir"): toma el número de la báscula, si ningún otro producto lo tiene.
                val scaleCode = if (i.setCode && p.scaleCode.toIntOrNull() != num) {
                    active.firstOrNull { it.id != p.id && it.scaleCode.toIntOrNull() == num }
                        ?.let { throw RuleException("El número de báscula ${i.code.trim()} ya lo tiene \"${it.name}\". Vuelve a traer de la báscula.") }
                    num.toString().padStart(len, '0').also { db.productQueries.setScale(it, p.shelfDays, p.id) }
                } else p.scaleCode
                // Lo confirmado: el nombre, el precio y los días de la báscula. Y, si no tenía existencia, se vende sin contarla.
                val name = Txp.cleanName(i.name).takeIf { i.setName && it.isNotBlank() && !ScaleSend.sameName(p, it) }
                val price = ScaleSend.fromLb(i.price, p.unit).takeIf { i.setPrice && i.price > 0 && it != p.price }
                val days = i.shelfDays.coerceIn(0, 365).toLong().takeIf { i.setDays && it != p.shelfDays }
                val free = i.noStock && p.trackStock == 1L && p.stock <= 1e-9
                if (days != null) db.productQueries.setScale(scaleCode, days, p.id)
                if (name != null || price != null || free || days != null) {
                    db.productQueries.update(name ?: p.name, p.code, p.categoryId, p.supplierId, p.cost, price ?: p.price, p.minStock, p.unit, p.taxable,
                        if (free) 0L else p.trackStock, p.imagePath, p.description, maxOf(now, p.createdAt + 1), p.id)
                }
                if (name != null) names++
                if (price != null) prices++
                if (free) unblocked++
                if (name != null || price != null || days != null || scaleCode != p.scaleCode) updated++
                p.id
            } else {
                if (i.price <= 0) continue
                val name = Txp.cleanName(i.name).ifBlank { "Producto ${i.code.trim()}" }
                created++
                // Sin contar existencia: se vende enseguida al escanear su etiqueta (la existencia se enciende en su ficha).
                saveProductLocal(Op.SaveProduct(ProductDraft(
                    id = null, name = name, code = "", categoryId = null, supplierId = null, cost = 0, price = i.price, initialStock = 0.0, minStock = 0.0,
                    unit = "lb", taxable = true, trackStock = false, imagePath = null, description = "",
                    scale = ScaleInfo(num.toString().padStart(len, '0'), i.shelfDays.coerceIn(0, 365)), weigh = WeighInfo(quick = true),
                ), op.user), now)
            }
            // Lo que tiene la báscula ahora: así se ve qué cambia después.
            val code = db.productQueries.selectById(id).executeAsOne().scaleCode
            db.scaleSentQueries.upsert(id, code, Txp.cleanName(i.name), i.price.coerceAtLeast(0), i.shelfDays.coerceIn(0, 999).toLong(), now, op.user.take(60))
        }
        return JsonObject(mapOf("created" to JsonPrimitive(created), "updated" to JsonPrimitive(updated), "prices" to JsonPrimitive(prices),
            "names" to JsonPrimitive(names), "unblocked" to JsonPrimitive(unblocked)))
    }

    // ---------- Entrar mercancía desde la factura del suplidor (61) ----------

    /** Lo que Vitrina recuerda de los artículos de los suplidores. */
    val supplierItems: StateFlow<List<com.vitrinapos.db.SupplierItem>> = screenList {
        db.supplierItemQueries.all().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Lo recordado de un suplidor (por su RNC): clave del artículo a producto y unidades por empaque. */
    suspend fun ecfMemory(rnc: String): Map<String, EcfEntry.Memory> = withContext(io) {
        db.supplierItemQueries.bySupplier(com.vitrinapos.fiscal.TaxId.digits(rnc)).executeAsList()
            .associate { it.itemKey to EcfEntry.Memory(it.productId, it.packQty, it.packName) }
    }

    /** La compra con la que entró una factura recibida (o null si todavía no entra). */
    suspend fun ecfPurchase(id: Long): com.vitrinapos.db.Purchase? = withContext(io) {
        db.ecfReceivedQueries.byId(id).executeAsOneOrNull()?.let { ecfPurchaseOf(it) }
    }

    /** Las facturas recibidas que ya entraron al inventario: id de la factura a su compra (también las de antes, por su e-NCF). */
    fun ecfPurchases(received: List<com.vitrinapos.db.EcfReceived>, purchases: List<com.vitrinapos.db.Purchase>): Map<Long, com.vitrinapos.db.Purchase> {
        val ok = purchases.filter { it.status == SaleStatus.OK }
        val byId = ok.associateBy { it.id }
        val byNcf = ok.filter { it.ncf.isNotBlank() }.associateBy { it.ncf.uppercase() + "|" + com.vitrinapos.fiscal.TaxId.digits(it.supplierRnc) }
        return received.mapNotNull { r -> (r.purchaseId?.let { byId[it] } ?: byNcf[r.encf.uppercase() + "|" + r.issuerRnc])?.let { r.id to it } }.toMap()
    }

    /** Entra la mercancía de la factura. Devuelve el id de la compra. */
    suspend fun enterEcfGoods(ecfId: Long, lines: List<EcfGoodsLine>, paymentMethod: String, dueAt: Long?, branchId: Long? = null): Long =
        run(Op.EnterEcfGoods(ecfId, lines, paymentMethod, dueAt, userName, branchId)).asId()

    /** "Deshacer" (el mismo día) la mercancía que entró desde la factura. */
    suspend fun undoEcfGoods(ecfId: Long) { run(Op.UndoEcfGoods(ecfId, userName)) }

    /** "Es un gasto, no mercancía" (o quitar la marca con [undo]). */
    suspend fun markEcfExpense(ecfId: Long, category: String, undo: Boolean = false) { run(Op.MarkEcfExpense(ecfId, category, undo, userName)) }

    suspend fun ecfForSale(saleId: Long): List<com.vitrinapos.db.EcfDoc> = withContext(io) { db.fiscalQueries.docBySale(saleId).executeAsList() }

    suspend fun saveFiscalRange(type: Int, fromNo: Long, toNo: Long, expiresAt: Long?) { run(Op.SaveFiscalRange(type, fromNo, toNo, expiresAt)) }

    suspend fun deleteFiscalRange(id: Long) { run(Op.DeleteFiscalRange(id)) }

    /** Guarda los permisos de un usuario ("" vuelve a los de su rol). */
    // ---------- Sucursales (2.2) ----------

    suspend fun saveBranch(id: Long?, name: String, address: String, phone: String, active: Boolean = true, warehouse: Boolean? = null): Long =
        run(Op.SaveBranch(id, name, address, phone, active, warehouse)).asId()

    /** Sucursales donde trabaja un usuario (vacío = todas). */
    suspend fun setUserBranches(userId: Long, branchIds: List<Long>) { run(Op.SetUserBranches(userId, branchIds.distinct().joinToString(","))) }

    // ---------- Áreas del negocio ----------

    /** Crea o cambia un área. Devuelve su id. */
    suspend fun saveArea(id: Long?, name: String, color: Long, icon: String = "", active: Boolean = true): Long =
        run(Op.SaveArea(id, name, color, icon.ifBlank { Areas.iconFor(name) }, active)).asId()

    /** Pone productos en un área (null = sin área). Devuelve cuántos cambiaron. */
    suspend fun setProductsArea(ids: List<Long>, areaId: Long?): Int =
        run(Op.SetProductsArea(ids.distinct(), areaId ?: 0, userName)).jsonPrimitive.intOrNull ?: 0

    /** Toda una categoría a un área: la categoría y sus productos. Devuelve cuántos productos tiene. */
    suspend fun setCategoryArea(categoryId: Long, areaId: Long?): Int =
        run(Op.SetCategoryArea(categoryId, areaId ?: 0, userName)).jsonPrimitive.intOrNull ?: 0

    /** Las áreas que usa un equipo (vacío = todas). */
    suspend fun setDeviceAreas(device: AreaDevice) { run(Op.SetDeviceAreas(device)) }

    /** Este equipo se anota en la lista de equipos de las áreas (si no está). */
    suspend fun registerAreaDevice(name: String, kind: String): Boolean =
        run(Op.RegisterAreaDevice(AreaDevice(deviceId, name, kind))).jsonPrimitive.booleanOrNull ?: false

    /** Las áreas que ve un empleado (vacío = todas). */
    suspend fun setUserAreas(userId: Long, areaIds: List<Long>) { run(Op.SetUserAreas(userId, Areas.encodeUser(areaIds))) }

    /** Las áreas que se ven en este equipo con el usuario de ahora (null = todas). */
    fun visibleAreas(s: AppSettings = settings.value, user: AppUser? = currentUser.value): List<Long>? = Areas.visible(s, deviceId, user)

    /** El área de un producto (la suya, la de su categoría o la de "Productos sin área van a"). null con las áreas apagadas. */
    fun areaOf(p: Product?, s: AppSettings = settings.value): Long? =
        if (!s.areasOn) null else Areas.of(p, categories.value, s, areas.value)

    /** Cuántos productos activos hay en cada área (los sin área, en la de "Productos sin área van a"). */
    suspend fun productsPerArea(): Map<Long, Int> = withContext(io) {
        val s = currentSettings()
        val areas = db.areaQueries.selectAll().executeAsList()
        val cats = db.categoryQueries.selectAll().executeAsList()
        db.productQueries.selectActive().executeAsList().groupingBy { Areas.of(it, cats, s, areas) ?: -1L }.eachCount()
    }

    /**
     * La parte de cada venta del periodo que es de cada área (ver [Areas.split]): saleId → (área → parte). Las líneas sin
     * área (ventas de antes de las áreas) van al área de "Productos sin área van a".
     */
    private fun areaParts(sales: List<Sale>, from: Long, to: Long): Map<Long, Map<Long?, Areas.Part>> {
        val s = currentSettings()
        val areas = db.areaQueries.selectAll().executeAsList()
        val rows = db.areaQueries.itemsByAreaBetween(from, to).executeAsList().groupBy { it.saleId }
        return sales.associate { sale ->
            val whole = sale.areaId?.takeIf { it != Areas.MIXED && areas.any { a -> a.id == it } } ?: Areas.fallback(s, areas)
            val gross = rows[sale.id].orEmpty().groupBy { Areas.ofLine(it.areaId, s, areas) }
                .mapValues { (_, l) -> l.sumOf { it.gross ?: 0.0 } to l.sumOf { it.cost ?: 0.0 } }
            sale.id to Areas.split(gross, whole)
        }
    }

    /**
     * Las ventas de un área: cada venta con solo la parte de esa área (lo vendido, el ITBIS y el costo de sus líneas). Una
     * venta de dos áreas sale en las dos, cada una con lo suyo. [from] y [to] tienen que cubrir las ventas.
     */
    suspend fun salesOfArea(sales: List<Sale>, area: Long, from: Long, to: Long): List<Sale> = withContext(io) {
        val parts = areaParts(sales, from, to)
        sales.mapNotNull { sale -> parts[sale.id]?.get(area)?.takeIf { it.share > 0 }?.let { Areas.scaled(sale, it) } }
    }

    /** La parte de cada venta que es del área (para repartir lo cobrado con cada forma de pago). */
    suspend fun areaShares(sales: List<Sale>, area: Long, from: Long, to: Long): Map<Long, Double> = withContext(io) {
        areaParts(sales, from, to).mapValues { it.value[area]?.share ?: 0.0 }.filterValues { it > 0 }
    }

    /** Las devoluciones de un área: cada una con la parte de lo devuelto que es de esa área. */
    suspend fun returnsOfArea(area: Long, from: Long, to: Long): List<com.vitrinapos.db.SaleReturn> = withContext(io) {
        val s = currentSettings()
        val areas = db.areaQueries.selectAll().executeAsList()
        val rows = db.areaQueries.returnsByAreaBetween(from, to).executeAsList().groupBy { it.returnId }
        db.inventoryQueries.returnsBetween(from, to).executeAsList().mapNotNull { r ->
            val l = rows[r.id].orEmpty()
            val all = l.sumOf { it.amount ?: 0L }
            val mine = l.filter { Areas.ofLine(it.areaId, s, areas) == area }.sumOf { it.amount ?: 0L }
            val share = if (all > 0) mine.toDouble() / all else if (Areas.fallback(s, areas) == area) 1.0 else 0.0
            if (share <= 0) null else if (share >= 1.0) r else r.copy(total = Math.round(r.total * share), tax = Math.round(r.tax * share), cost = Math.round(r.cost * share))
        }
    }

    /** Los productos de un área (la suya, la de su categoría o la de "Productos sin área van a"). */
    fun inArea(products: List<Product>, area: Long?, s: AppSettings = settings.value): List<Product> {
        if (area == null || !s.areasOn) return products
        val cats = categories.value; val areas = this.areas.value
        return products.filter { Areas.of(it, cats, s, areas) == area }
    }

    /** Las áreas de los gastos de caja: la caja de un área hace los gastos de esa área. */
    private fun cashSessionAreas(): Map<Long, Long> =
        db.areaQueries.sessionAreas().executeAsList().associate { it.id to it.areaId!! }

    /** Los gastos de caja y las cuentas por pagar de gastos del periodo, cada uno con su área (null = de todo el negocio). */
    private fun expensesByArea(from: Long, to: Long): List<Pair<Long?, Long>> {
        val sessions = cashSessionAreas()
        val payments = db.payableQueries.paymentsBetween(from - 120_000L, to + 120_000L).executeAsList().map { it.amount to it.createdAt }
        val cash = db.cashSessionQueries.movesBetween(from, to).executeAsList()
            .filter { it.type == CashMoveType.EXPENSE && !Accounting.isPayablePayment(it.ref, it.note, it.amount, it.createdAt, payments) }
            .map { sessions[it.sessionId] to it.amount }
        val payables = db.payableQueries.createdBetween(from, to).executeAsList()
            .filter { it.status != Payables.VOID && Accounting.isExpensePayable(it.kind, it.supplierName, it.concept, it.purchaseId) }
            .map { it.areaId?.takeIf { a -> a > 0 } to it.amount }
        return cash + payables
    }

    /** Los gastos del periodo de un área (null = todos). */
    suspend fun expensesOfArea(from: Long, to: Long, area: Long?): Long = withContext(io) {
        expensesByArea(from, to).filter { area == null || it.first == area }.sumOf { it.second }
    }

    /**
     * El resumen por área de Inicio y Reportes: ventas, lo vendido, la ganancia, los gastos, el inventario a costo y la caja de
     * cada área activa, y al final la fila de todo el negocio (areaId null). Lo vendido y la ganancia son como en "Ventas de
     * hoy" (sin las devoluciones). [branch]: solo esa sucursal (null = todas).
     */
    suspend fun areaSummary(from: Long, to: Long, branch: Long? = null): List<Areas.Row> = withContext(io) {
        val s = currentSettings()
        val areas = db.areaQueries.selectAll().executeAsList().filter { it.active == 1L }
        val sales = db.saleQueries.selectBetween(from, to).executeAsList().filter { it.status == SaleStatus.OK && (branch == null || it.branchId == branch) }
        val parts = areaParts(sales, from, to)
        val expenses = expensesByArea(from, to)
        val cats = db.categoryQueries.selectAll().executeAsList()
        val allAreas = db.areaQueries.selectAll().executeAsList()
        val stock = if (branch == null) null else stockAllBranchesSync()[branch] ?: emptyMap()
        val value = HashMap<Long?, Long>()
        db.productQueries.selectActive().executeAsList().filter { it.trackStock == 1L }.forEach { p ->
            val q = stock?.get(p.id) ?: if (stock == null) p.stock else 0.0
            if (q > 0) value.merge(Areas.of(p, cats, s, allAreas), Math.round(q * p.cost), Long::plus)
        }
        val open = db.cashSessionQueries.allOpen().executeAsList()
        val recent = db.areaQueries.recentSessions(200).executeAsList()
        fun cashText(a: Long): String {
            val o = open.filter { it.areaId == a }
            val names = (o.ifEmpty { recent.filter { it.areaId == a }.take(1) }).map { Areas.deviceName(s, it.deviceId).ifBlank { "Caja" } }.distinct()
            if (names.isEmpty()) return ""
            return names.joinToString(", ") + if (o.isNotEmpty()) " · abierta" else " · cerrada"
        }
        val rows = areas.map { a ->
            val mine = sales.mapNotNull { sale -> parts[sale.id]?.get(a.id)?.takeIf { it.share > 0 }?.let { Areas.scaled(sale, it) } }
            Areas.Row(a.id, mine.size, mine.sumOf { it.total - it.giftPaid }, mine.sumOf { it.total - it.tax - it.costTotal },
                expenses.filter { it.first == a.id }.sumOf { it.second }, value[a.id] ?: 0, cashText(a.id))
        }
        rows + Areas.Row(null, sales.size, sales.sumOf { it.total - it.giftPaid }, sales.sumOf { it.total - it.tax - it.costTotal },
            expenses.sumOf { it.second }, value.values.sum())
    }

    private fun stockAllBranchesSync(): Map<Long, Map<Long, Double>> {
        val rows = db.branchQueries.stockAll().executeAsList()
        val withRows = rows.mapTo(HashSet()) { it.productId }
        val out = rows.groupBy { it.branchId }.mapValues { (_, l) -> l.associate { it.productId to it.qty } }.toMutableMap()
        val legacy = db.productQueries.selectActive().executeAsList().filter { it.id !in withRows }.associate { it.id to it.stock }
        if (legacy.isNotEmpty()) out[MAIN_BRANCH] = (out[MAIN_BRANCH] ?: emptyMap()) + legacy
        return out
    }

    /** Los cierres de caja de todos los equipos (los más recientes primero); con [area], solo los de esa área. */
    suspend fun cashClosings(area: Long?, limit: Long = 60): List<CashSession> = withContext(io) {
        db.areaQueries.recentSessions(if (area == null) limit else limit * 4).executeAsList().filter { area == null || it.areaId == area }.take(limit.toInt())
    }

    /** El nombre del área para el ticket ("Ferretería" o "Colmado y Ferretería"); vacío si no va. */
    fun ticketArea(sale: Sale, items: List<SaleItem>, s: AppSettings = currentSettings()): String {
        if (!s.areasOn || !s.areaTicket) return ""
        val list = areas.value
        val ids = items.map { it.areaId }.ifEmpty { listOf(sale.areaId?.takeIf { it != Areas.MIXED }) }
        return Areas.ticketLabel(list, ids.map { Areas.ofLine(it, s, list) })
    }

    /** Para el pie del ticket: el equipo que cobró ("Caja 2"), si se anotó en las áreas. */
    fun ticketStation(sale: Sale, s: AppSettings = currentSettings()): String =
        if (!s.areasOn || !s.areaTicket) "" else Areas.deviceName(s, sale.deviceId)

    /** Transferencias (las más recientes primero). */
    val transfers: StateFlow<List<com.vitrinapos.db.Transfer>> = screenList {
        db.transferQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.transferQueries.selectAll().executeAsList())
    }

    suspend fun transferItems(id: Long) = withContext(io) { db.transferQueries.items(id).executeAsList() }

    /** Envía mercancía de la sucursal de este equipo a otra. Devuelve el id de la transferencia. */
    suspend fun sendTransfer(toBranch: Long, lines: List<TransferLine>, note: String): Long = run(Op.SendTransfer(toBranch, lines, note.trim(), userName)).asId()

    /** Recibe una transferencia. [received]: artículo → cantidad que llegó (vacío = llegó todo). */
    suspend fun receiveTransfer(id: Long, received: Map<Long, Double> = emptyMap(), note: String = "") { run(Op.ReceiveTransfer(id, received, note.trim(), userName)) }

    suspend fun cancelTransfer(id: Long, reason: String) { run(Op.CancelTransfer(id, reason.trim(), userName)) }

    /** Existencia de todos los productos por sucursal (sucursal → producto → cantidad), para los reportes. */
    suspend fun stockAllBranches(): Map<Long, Map<Long, Double>> = withContext(io) {
        val rows = db.branchQueries.stockAll().executeAsList()
        val withRows = rows.mapTo(HashSet()) { it.productId }
        val out = rows.groupBy { it.branchId }.mapValues { (_, l) -> l.associate { it.productId to it.qty } }.toMutableMap()
        val legacy = db.productQueries.selectActive().executeAsList().filter { it.id !in withRows }.associate { it.id to it.stock }
        if (legacy.isNotEmpty()) out[MAIN_BRANCH] = (out[MAIN_BRANCH] ?: emptyMap()) + legacy
        out
    }

    fun branchById(id: Long): Branch? = branches.value.firstOrNull { it.id == id }

    /** Sucursales asignadas a un usuario (vacío = todas). */
    fun branchesOf(user: AppUser): List<Long> = user.branches.split(',').mapNotNull { it.trim().toLongOrNull() }

    /** ¿El usuario trabaja en esta sucursal? Los administradores y los que no tienen sucursales asignadas, en todas. */
    fun worksAt(user: AppUser, branch: Long = branchId): Boolean =
        user.role == Roles.ADMIN || branchesOf(user).let { it.isEmpty() || branch in it }

    /** En qué sucursal está este equipo (en la nube lo decide el dueño en Equipos). */
    fun setThisDeviceBranch(id: Long) = metaPut("branchId", id.toString())

    /** Sucursal de este equipo (null si todavía no llegó la lista de sucursales). */
    val thisBranch: Branch? get() = branches.value.firstOrNull { it.id == branchId }

    /** Ventas de un periodo por sucursal: sucursal → (cantidad, total). */
    suspend fun salesByBranch(from: Long, to: Long): Map<Long, Pair<Long, Long>> = withContext(io) {
        db.branchQueries.salesByBranch(from, to).executeAsList().associate { it.branchId to (it.sales to it.total) }
    }

    /** Productos con poca existencia en una sucursal. */
    suspend fun lowStockAt(branch: Long) = withContext(io) { db.branchQueries.lowStockByBranch(branch).executeAsList() }

    /** Productos con existencia y unidades por sucursal. */
    suspend fun stockSummaryByBranch(): Map<Long, Pair<Long, Double>> = withContext(io) {
        db.branchQueries.stockByBranch().executeAsList().associate { it.branchId to (it.products to (it.units ?: 0.0)) }
    }

    suspend fun setUserPermissions(id: Long, permissions: Set<Permission>?) {
        run(Op.SetUserPermissions(id, permissions?.let { Permissions.encode(it).ifEmpty { "NONE" } } ?: ""))
    }

    /** Vuelve a emitir el comprobante rechazado de una venta con un e-NCF nuevo (2.7c). Devuelve el e-NCF nuevo. */
    suspend fun reissueEcf(docId: Long, type: Int, rnc: String, name: String): String =
        run(Op.ReissueEcf(docId, type, com.vitrinapos.fiscal.TaxId.digits(rnc), name.trim(), deviceId, currentUser.value?.name ?: "")).jsonPrimitive.content

    /** Vuelve a mandar una anulación de e-NCF que dio error (2.7c). */
    suspend fun retryEcfVoid(id: Long) { run(Op.RetryEcfVoid(id)) }

    /** Anulaciones de e-NCF recientes (2.7c). */
    suspend fun recentEcfVoids(limit: Long = 50): List<com.vitrinapos.db.EcfVoid> = withContext(io) { db.fiscalQueries.recentVoids(limit).executeAsList() }

    /** Una caja pide números al principal para poder facturar sin conexión. */
    suspend fun reserveFiscalBlock(type: Int) { run(Op.ReserveFiscalBlock(type, deviceId, settings.value.fiscalBlockSize)) }

    /** La venta; en un equipo con historial reciente, si no está aquí se trae de la nube con lo suyo (2.7f). */
    suspend fun saleById(id: Long): Sale? = withContext(io) { db.saleQueries.selectById(id).executeAsOneOrNull() }
        ?: if (id > 0 && remote != null && runCatching { fetchHistory(com.vitrinapos.net.HistoryQuery(saleId = id)) }.getOrDefault(0) > 0)
            withContext(io) { db.saleQueries.selectById(id).executeAsOneOrNull() } else null

    /** Venta por su número (el del ticket y su código de barras, V0123). */
    /** La venta por su número; en un equipo con historial reciente, si no está aquí se trae de la nube (2.7f). */
    suspend fun saleByNumber(n: Long): Sale? = withContext(io) { db.saleQueries.selectByNumber(n).executeAsOneOrNull() }
        ?: if (remote != null && runCatching { fetchHistory(com.vitrinapos.net.HistoryQuery(number = n)) }.getOrDefault(0) > 0)
            withContext(io) { db.saleQueries.selectByNumber(n).executeAsOneOrNull() } else null

    suspend fun saleItems(id: Long): List<SaleItem> = withContext(io) { db.saleQueries.itemsBySale(id).executeAsList() }

    /**
     * Venta al por mayor (85): "Por detalle" y "Por mayor" de un periodo (de una sucursal, o de todas con null). Con un
     * [area], solo las líneas de esa área (la del producto al venderlo, como en los demás reportes por área).
     */
    suspend fun wholesaleSplit(from: Long, to: Long, branch: Long? = null, area: Long? = null): Pair<Wholesale.Part, Wholesale.Part> = withContext(io) {
        val s = currentSettings()
        val areas = if (area != null) db.areaQueries.selectAll().executeAsList() else emptyList()
        Wholesale.split(db.saleQueries.wholesaleLines(from, to).executeAsList().filter { (branch == null || it.branchId == branch) &&
            (area == null || Areas.ofLine(it.areaId, s, areas) == area) }.map {
            Wholesale.SoldLine(it.saleId, it.saleWholesale == 1L, it.total, it.tax, it.gross, it.giftPaid, it.qty, it.price, it.cost, it.lineWholesale > 0)
        })
    }

    suspend fun salesBetween(from: Long, to: Long): List<Sale> = withContext(io) { db.saleQueries.selectBetween(from, to).executeAsList() }

    suspend fun itemsBetween(from: Long, to: Long): List<SaleItem> = withContext(io) { db.saleQueries.itemsBetween(from, to).executeAsList() }

    /** Las ventas más recientes desde una fecha, hasta [limit] (el historial carga de a poco). */
    suspend fun salesPage(from: Long, limit: Int): List<Sale> = withContext(io) { db.saleQueries.selectPage(from, limit.toLong()).executeAsList() }

    /** Cantidad de ventas válidas y total vendido desde una fecha. */
    suspend fun salesSummary(from: Long): Pair<Long, Long> = withContext(io) { db.saleQueries.summarySince(from).executeAsOne().let { it.n to it.amount } }

    /** Cantidad de ventas válidas y total vendido entre dos fechas. */
    suspend fun salesSummary(from: Long, to: Long): Pair<Long, Long> = withContext(io) { db.saleQueries.summaryBetween(from, to).executeAsOne().let { it.n to it.amount } }

    /** Más vendidos: nombre, cantidad y monto, sumados por la base. */
    suspend fun topProducts(from: Long, to: Long, branch: Long?, limit: Int = 10, area: Long? = null): List<Triple<String, Double, Long>> = withContext(io) {
        if (area != null) {
            val fb = Areas.fallback(currentSettings(), db.areaQueries.selectAll().executeAsList()) ?: area
            return@withContext db.areaQueries.topProducts(from, to, branch, fb, area, limit.toLong()).executeAsList().map { Triple(it.name.orEmpty(), it.qty ?: 0.0, it.amount ?: 0L) }
        }
        db.saleQueries.topProducts(from, to, branch, limit.toLong()).executeAsList().map { Triple(it.name.orEmpty(), it.qty ?: 0.0, it.amount ?: 0L) }
    }

    // ================= Cotizaciones =================

    suspend fun saveQuote(
        id: Long?, client: Client?, clientName: String, lines: List<CartLine>, discount: Long, validDays: Int, notes: String, status: String,
        wholesale: Boolean = false, wholesaleBy: String = "",
    ): Long = run(Op.SaveQuote(id, client?.id, clientName, lines, discount, validDays, notes, status, userName, wholesale, wholesaleBy)).asId()

    suspend fun setQuoteStatus(id: Long, status: String) { run(Op.SetQuoteStatus(id, status)) }

    suspend fun deleteQuote(id: Long) { run(Op.DeleteQuote(id)) }

    suspend fun quoteById(id: Long): Quote? = withContext(io) { db.quoteQueries.selectById(id).executeAsOneOrNull() }

    suspend fun quoteItems(id: Long): List<QuoteItem> = withContext(io) { db.quoteQueries.itemsByQuote(id).executeAsList() }

    /** Convierte las líneas de una cotización en líneas de carrito usando los datos actuales del producto. */
    suspend fun quoteToCart(id: Long): List<CartLine> = withContext(io) {
        db.quoteQueries.itemsByQuote(id).executeAsList().map { qi ->
            val p = qi.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
            // La funda o la oferta ("Menta Halls · Funda (100)") saca sus unidades del inventario, no una.
            val k = p?.let { Packs.forLine(it, qi.name) }
            CartLine(
                productId = p?.id, name = qi.name, code = qi.code, qty = qi.qty, price = qi.price,
                cost = Math.round((p?.cost ?: 0) * (k?.qty ?: 1.0)), taxable = qi.taxable == 1L, imagePath = p?.imagePath ?: qi.imagePath,
                trackStock = p?.trackStock == 1L, taxRate = qi.taxRate, packQty = k?.qty ?: 1.0,
                // Venta al por mayor (86): la línea sigue por mayor (con su precio de detalle para volver si se quita).
                wholesale = qi.wholesale.toInt(), retailPrice = qi.retailPrice,
            )
        }
    }

    // ================= Caja (una por equipo) =================

    suspend fun openCashSession(amount: Long) { run(Op.OpenCash(amount, deviceId, userName, at = Time.now())) }

    internal fun expectedCashSync(session: CashSession): Long {
        val to = session.closedAt ?: Long.MAX_VALUE
        val sales = db.saleQueries.selectBetween(session.openedAt, to).executeAsList()
            .filter { it.status == SaleStatus.OK && (session.deviceId.isBlank() || it.deviceId == session.deviceId) }
        val moves = db.cashSessionQueries.movesBySession(session.id).executeAsList()
        // Pago combinado: solo la parte en efectivo entra a la caja.
        val pays = paysOf(session.openedAt, to)
        // Deudas sin venta: los abonos en efectivo de las del negocio y lo personal cobrado en la caja (apartado hasta que se saque).
        return session.openingAmount + sales.sumOf { cashPart(it, pays[it.id]) } + moves.sumOf { CashMoveType.sign(it.type) * it.amount } + cashCollected(session) +
            debtCashIn(session, personal = true)
    }

    /** Las formas de pago de las ventas de un periodo, por venta. */
    private fun paysOf(from: Long, to: Long): Map<Long, List<com.vitrinapos.db.SalePay>> =
        db.bankQueries.paysBetween(from, to).executeAsList().groupBy { it.saleId }

    /** Lo que entró en efectivo con una venta: su parte en efectivo; una venta de antes (sin filas), su total si fue en efectivo. */
    private fun cashPart(sale: Sale, pays: List<com.vitrinapos.db.SalePay>?): Long = when {
        !pays.isNullOrEmpty() -> pays.filter { it.method == PaymentMethods.CASH }.sumOf { it.amount }
        sale.paymentMethod == PaymentMethods.CASH -> sale.total - sale.giftPaid - sale.creditPaid - sale.insured
        else -> 0
    }

    /**
     * Lo cobrado con cada forma de pago: cada parte de un pago combinado en su forma; una venta de antes (sin filas), todo
     * en su forma. Devuelve (forma → (monto, ventas)).
     */
    fun byMethod(sales: List<Sale>, pays: Map<Long, List<com.vitrinapos.db.SalePay>>, shares: Map<Long, Double> = emptyMap()): Map<String, Pair<Long, Int>> {
        val out = LinkedHashMap<String, Pair<Long, Int>>()
        fun add(m: String, a: Long) { val (x, n) = out[m] ?: (0L to 0); out[m] = (x + a) to (n + 1) }
        for (s in sales) {
            val rows = pays[s.id]
            // Áreas: de una venta de dos áreas, a cada una le toca su parte de lo cobrado.
            val k = shares[s.id] ?: 1.0
            if (rows.isNullOrEmpty()) { if (s.paymentMethod != PaymentMethods.SALDO) add(s.paymentMethod, s.total - s.giftPaid - s.creditPaid - s.insured) }
            else rows.groupBy { it.method }.forEach { (m, l) -> add(m, Math.round(l.sumOf { it.amount } * k)) }
            // Lo pagado con el saldo a favor del cliente, aparte (no entró dinero).
            if (s.creditPaid > 0) add(PaymentMethods.SALDO, Math.round(s.creditPaid * k))
        }
        return out
    }

    /**
     * Lo cobrado con cada forma de pago en las ventas válidas de un periodo (reportes del día y de ventas). [shares]: la
     * parte de cada venta que es del área elegida (vacío = todo).
     */
    suspend fun methodTotals(from: Long, to: Long, sales: List<Sale>, shares: Map<Long, Double> = emptyMap()): Map<String, Pair<Long, Int>> = withContext(io) {
        val ok = sales.filter { it.status == SaleStatus.OK }
        // Puntos para clientes: lo pagado con puntos, aparte (no entró dinero).
        val points = db.pointMoveQueries.paidBetween(from, to).executeAsList().mapNotNull { r -> r.saleId?.let { it to (r.paid ?: 0L) } }.toMap()
        val byPoints = ok.mapNotNull { s -> points[s.id]?.takeIf { it > 0 }?.let { Math.round(it * (shares[s.id] ?: 1.0)) } }
        byMethod(ok, paysOf(from, to), shares).let { m ->
            if (byPoints.isEmpty()) m else LinkedHashMap(m).also { it[Loyalty.METHOD] = byPoints.sum() to byPoints.size }
        }
    }

    /** Abonos a crédito cobrados en efectivo en esta caja. */
    private fun cashCollected(session: CashSession): Long =
        db.creditQueries.between(session.openedAt, session.closedAt ?: Long.MAX_VALUE).executeAsList()
            .filter { it.status == CreditStatus.OK && it.method == PaymentMethods.CASH && (session.deviceId.isBlank() || it.deviceId == session.deviceId) }
            .sumOf { it.amount } + debtCashIn(session, personal = false)

    /** Resumen de una caja: ventas por forma de pago y movimientos. */
    data class CashSummary(
        val opening: Long, val cashSales: Long, val cardSales: Long, val transferSales: Long,
        val ins: Long, val outs: Long, val refunds: Long, val expected: Long, val moves: List<com.vitrinapos.db.CashMove>,
        /** Ventas a crédito (lo que se fió) y abonos cobrados en efectivo en esta caja. */
        val creditSales: Long = 0, val collected: Long = 0,
        /** Efectivo depositado en el banco (Caja y bancos). */
        val deposits: Long = 0,
        /** Saldo a favor: el cambio que los clientes dejaron como saldo (entró a la caja) y lo devuelto en efectivo (salió). */
        val creditIn: Long = 0, val creditOut: Long = 0,
        /** Taller: abonos registrados con "Ya está en la caja" en este turno (ya estaban en el efectivo inicial: no se suman). */
        val inDrawer: Long = 0,
        /**
         * Deudas personales: lo cobrado en esta caja de una deuda personal (entró: es del dueño), lo que se sacó con "Ya lo saqué"
         * y lo que sigue apartado en la gaveta (de este turno o de antes). No son ventas, ni entradas, ni retiros del negocio.
         */
        val ownerIn: Long = 0, val ownerOut: Long = 0, val ownerPending: Long = 0,
        /** Conteos de prueba ("Anotar conteo (sin cerrar)"): solo informan; no cuentan en ningún total. */
        val counts: List<com.vitrinapos.db.CashCount> = emptyList(),
    )

    suspend fun cashSummary(session: CashSession): CashSummary = withContext(io) {
        val sales = db.saleQueries.selectBetween(session.openedAt, session.closedAt ?: Long.MAX_VALUE).executeAsList()
            .filter { it.status == SaleStatus.OK && (session.deviceId.isBlank() || it.deviceId == session.deviceId) }
        val moves = db.cashSessionQueries.movesBySession(session.id).executeAsList()
        val methods = byMethod(sales, paysOf(session.openedAt, session.closedAt ?: Long.MAX_VALUE))
        fun by(m: String) = methods[m]?.first ?: 0L
        CashSummary(
            session.openingAmount, by(PaymentMethods.CASH), by(PaymentMethods.CARD), by(PaymentMethods.TRANSFER),
            moves.filter { it.type == CashMoveType.IN && !ClientCredits.isCashMove(it.ref) && it.ref != Debts.OWNER_CASH }.sumOf { it.amount },
            moves.filter { (it.type == CashMoveType.OUT && !ClientCredits.isCashMove(it.ref) && it.ref != Debts.OWNER_CASH) || it.type == CashMoveType.EXPENSE }.sumOf { it.amount },
            moves.filter { it.type == CashMoveType.REFUND }.sumOf { it.amount },
            expectedCashSync(session), moves, by(PaymentMethods.CREDIT), cashCollected(session),
            moves.filter { it.type == CashMoveType.DEPOSIT }.sumOf { it.amount },
            creditIn = moves.filter { it.type == CashMoveType.IN && ClientCredits.isCashMove(it.ref) }.sumOf { it.amount },
            creditOut = moves.filter { it.type == CashMoveType.OUT && ClientCredits.isCashMove(it.ref) }.sumOf { it.amount },
            inDrawer = by(PaymentMethods.IN_DRAWER),
            ownerIn = debtCashIn(session, personal = true),
            ownerOut = moves.filter { it.ref == Debts.OWNER_CASH }.sumOf { -CashMoveType.sign(it.type) * it.amount },
            ownerPending = if (session.closedAt == null) ownerPendingSync(session.deviceId).sumOf { it.amount } else 0L,
            counts = db.cashSessionQueries.countsBySession(session.id).executeAsList(),
        )
    }

    /** "Anotar conteo (sin cerrar)": guarda cuánto se contó ahora en la caja abierta de este equipo (no la cierra). */
    suspend fun cashCount(counted: Long, note: String = ""): Long =
        run(Op.CashCount(deviceId, counted, note, userName, at = Time.now())).asId()

    /** Devuelve el e-NCF del comprobante de gasto menor, si se emitió. */
    suspend fun cashMove(kind: String, amount: Long, note: String, ecf43: Boolean = false, category: String = ""): String? =
        (run(Op.CashMove(deviceId, kind, amount, note, userName, ecf43, category, at = Time.now())) as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Carnet del socio: (código, clave). */
    suspend fun washMemberCard(id: Long): Pair<String, String> =
        (run(Op.WashMemberCard(id, userName)) as JsonPrimitive).content.split('|').let { it[0] to it.getOrElse(1) { "" } }

    suspend fun markWashReminded(id: Long) { run(Op.MarkWashReminded(id, userName)) }

    /** Reporte de membresías entre [from] y [to]. */
    suspend fun washMembersReport(from: Long, to: Long, now: Long = Time.now()): WashMembersReport = withContext(platform.io) {
        val sales = db.washMemberQueries.planSales(from, to).executeAsList()
        val members = db.washMemberQueries.all().executeAsList()
        val tickets = db.washMemberQueries.memberTickets(from, to).executeAsList()
        val byPlan = sales.groupBy { it.productId ?: 0L }.map { (_, l) ->
            WashMembersReport.Plan(l.first().name, l.sumOf { Math.round(it.qty).toInt() }, l.sumOf { Math.round(it.qty * it.price) })
        }.sortedByDescending { it.amount }
        val newOnes = members.count { it.createdAt in from until to }
        val sold = sales.sumOf { Math.round(it.qty).toInt() }
        // Vencieron en el período y siguen sin renovar.
        val lost = members.filter { it.status == WashMembers.ACTIVE && it.monthly == 1L && it.paidUntil in from until minOf(to, now) }
        val covered = tickets.sumOf { t -> WashItems.parse(t.items).filter { it.price == 0L }.sumOf { it.listPrice ?: 0L } }
        WashMembersReport(
            income = byPlan.sumOf { it.amount }, plans = byPlan, active = members.count { it.status == WashMembers.ACTIVE && it.paidUntil >= now },
            newMembers = newOnes, renewed = (sold - newOnes).coerceAtLeast(0), notRenewed = lost, washesUsed = tickets.size, coveredValue = covered,
            pending = members.filter { it.status == WashMembers.ACTIVE && it.paidUntil >= now && it.washes > 0 }.sumOf { (it.washes - it.used).coerceAtLeast(0) }.toInt(),
        )
    }

    // ================= Reportes para la DGII =================

    /** El 606 del mes (compras, e-CF recibidos, E41, E43 y gastos con comprobante) y la ayuda para el IT-1 y el IR-17. */
    suspend fun dgiiMonth(year: Int, month: Int): DgiiMonth = withContext(platform.io) {
        val zone = com.vitrinapos.fiscal.Ecf.zone
        val from = java.time.LocalDate.of(year, month, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = java.time.LocalDate.of(year, month, 1).plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val s = currentSettings()
        val prefs = Dgii606.parsePrefs(s.dgii606)
        val own = com.vitrinapos.fiscal.TaxId.digits(s.fiscalRnc)
        fun type(key: String, rnc: String, default: String) = prefs["k:$key"] ?: prefs["s:$rnc"] ?: default
        fun xmlDoc(xml: String) = runCatching { com.vitrinapos.fiscal.XmlSigner.parse(xml) }.getOrNull()
        fun cents(v: String?) = v?.trim()?.takeIf { it.isNotEmpty() }?.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: 0L
        fun text(d: org.w3c.dom.Document?, tag: String) = d?.getElementsByTagName(tag)?.item(0)?.textContent
        /** Bienes y servicios del XML (por el indicador de cada línea), repartidos sobre [base]. */
        fun split(d: org.w3c.dom.Document?, base: Long): Pair<Long, Long> {
            val items = d?.getElementsByTagName("Item") ?: return 0L to base
            var svc = 0L; var all = 0L
            for (i in 0 until items.length) {
                val e = items.item(i) as org.w3c.dom.Element
                val amount = cents(e.getElementsByTagName("MontoItem").item(0)?.textContent)
                all += amount
                if (e.getElementsByTagName("IndicadorBienoServicio").item(0)?.textContent?.trim() == "2") svc += amount
            }
            if (all <= 0) return 0L to base
            val services = Math.round(base * svc.toDouble() / all)
            return services to (base - services)
        }
        fun forms(d: org.w3c.dom.Document?): List<Int> {
            val l = d?.getElementsByTagName("FormaPago") ?: return emptyList()
            return (0 until l.length).mapNotNull { l.item(it).textContent.trim().toIntOrNull() }
        }
        val rows = ArrayList<Dgii606.Row>()
        // Compras de inventario con su comprobante.
        // Una compra que entró desde una factura recibida que todavía no se confirma con la DGII (o que la DGII no confirma)
        // espera, como la factura: entra al 606 cuando se confirme o se acepte de todos modos.
        val unverified = db.ecfReceivedQueries.receivedSince(from - 62L * 86_400_000L).executeAsList()
            .filter { it.purchaseId != null && (it.dgiiCheck == "PENDING" || it.dgiiCheck == "FAILED") }.mapNotNull { it.purchaseId }.toSet()
        val purchases = db.inventoryQueries.purchasesBetween(from, to).executeAsList().filter { it.ncf.isNotBlank() && it.id !in unverified }
        purchases.forEach { p ->
            val rnc = com.vitrinapos.fiscal.TaxId.digits(p.supplierRnc)
            val key = "p:${p.id}"
            rows += Dgii606.Row(key, Dgii606.PURCHASE, p.docDate, p.supplierName, rnc, p.ncf.trim().uppercase(), services = 0, goods = p.subtotal, itbis = p.tax,
                payForm = Dgii606.payForm(p.paymentMethod), type = type(key, rnc, "09"))
        }
        val seen = rows.map { it.ncf }.toMutableSet()
        // Facturas electrónicas que te enviaron tus suplidores.
        val dayFmt = java.time.format.DateTimeFormatter.ofPattern("d-M-yyyy")
        db.ecfReceivedQueries.receivedSince(from - 62L * 86_400_000L).executeAsList().forEach { r ->
            // Las que todavía no se confirmaron con la DGII (o que la DGII no confirma) no cuentan hasta que se acepten.
            if (r.status == "REJECTED" || r.dgiiCheck == "PENDING" || r.dgiiCheck == "FAILED" || r.encf in seen) return@forEach
            val date = runCatching { java.time.LocalDate.parse(r.issuedOn.trim(), dayFmt).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull() ?: r.receivedAt
            if (date !in from until to) return@forEach
            val d = xmlDoc(r.xml)
            val (svc, goods) = split(d, r.subtotal)
            val rnc = com.vitrinapos.fiscal.TaxId.digits(r.issuerRnc)
            val key = "r:${r.id}"
            rows += Dgii606.Row(key, Dgii606.RECEIVED, date, r.issuerName.ifBlank { rnc }, rnc, r.encf, text(d, "NCFModificado")?.trim().orEmpty(),
                services = svc, goods = goods, itbis = r.tax, payForm = Dgii606.payFormFromEcf(forms(d)), type = type(key, rnc, if (svc > goods) "02" else "09"))
            seen += r.encf
        }
        // Tus E41 (compras sin comprobante) y E43 (gastos menores).
        db.fiscalQueries.docsBetween(from, to).executeAsList().filter { (it.type == 41L || it.type == 43L) && it.status != EcfStatus.REJECTED && it.replacedBy.isBlank() }.forEach { e ->
            val d = xmlDoc(e.xml)
            val key = "e:${e.id}"
            if (e.type == 41L) {
                val itbis = cents(text(d, "TotalITBIS"))
                val (svc, goods) = split(d, e.total - itbis)
                val itbisRet = cents(text(d, "TotalITBISRetenido"))
                val isrRet = cents(text(d, "TotalISRRetencion"))
                rows += Dgii606.Row(key, Dgii606.E41, e.signedAt, e.buyerName, e.buyerRnc, e.encf, services = svc, goods = goods, itbis = itbis,
                    itbisRet = itbisRet, isrRet = isrRet, isrType = if (isrRet > 0) "02" else "", payDate = if (itbisRet + isrRet > 0) e.signedAt else null,
                    payForm = Dgii606.payFormFromEcf(forms(d)), type = type(key, e.buyerRnc, if (svc > 0) "02" else "09"))
            } else {
                rows += Dgii606.Row(key, Dgii606.E43, e.signedAt, e.buyerName.ifBlank { "Gasto menor" }, own, e.encf, services = e.total, goods = 0, itbis = 0,
                    payForm = "01", type = type(key, "", "02"))
            }
            seen += e.encf
        }
        // Gastos fijos y otras cuentas con número de comprobante (luz, alquiler…): el ITBIS lo escribe el negocio.
        db.payableQueries.withDocBetween(from, to).executeAsList().filter {
            it.kind != Payables.PURCHASE && it.kind != Payables.ECF && it.supplierName != "DGII" && it.docNumber.trim().uppercase() !in seen && ncfProblem(it.docNumber) == null
        }.forEach { a ->
            val rnc = a.supplierId?.let { db.supplierQueries.selectById(it).executeAsOneOrNull()?.docId }?.let { com.vitrinapos.fiscal.TaxId.digits(it) }?.takeIf { it.isNotEmpty() }
                ?: prefs["n:${a.supplierName.trim().lowercase()}"] ?: ""
            val key = "a:${a.id}"
            val itbis = prefs["i:$key"]?.toLongOrNull()
            val pays = db.payableQueries.paymentsOf(a.id).executeAsList().filter { it.status == "OK" }.map { it.method }.distinct()
            rows += Dgii606.Row(key, Dgii606.PAYABLE, a.createdAt, a.supplierName.ifBlank { a.concept }, rnc, a.docNumber.trim().uppercase(),
                services = a.amount - (itbis ?: 0), goods = 0, itbis = itbis ?: 0, itbisUnknown = itbis == null,
                payForm = when { a.balance > 0 && pays.isEmpty() -> "04"; pays.size == 1 -> Dgii606.payForm(pays.first()); else -> "07" },
                type = type(key, rnc, ""))
        }
        val salesItbis = db.saleQueries.taxBetween(from, to).executeAsOne()
        DgiiMonth(rows.sortedBy { it.date }, salesItbis, 0)
    }

    /** Tipo de gasto de una línea del 606 (y, para ese suplidor, desde ahora). */
    suspend fun setDgii606Type(row: Dgii606.Row, code: String) = updateSettings { st ->
        val m = Dgii606.parsePrefs(st.dgii606).toMutableMap()
        m["k:${row.key}"] = code
        if (row.rnc.isNotBlank()) m["s:${row.rnc}"] = code
        st.copy(dgii606 = Dgii606.encodePrefs(m))
    }

    /** RNC de un gasto con comprobante cuyo suplidor no lo tiene anotado (se recuerda por su nombre). */
    suspend fun setDgii606Rnc(row: Dgii606.Row, rnc: String) = updateSettings { st ->
        val m = Dgii606.parsePrefs(st.dgii606).toMutableMap()
        m["n:${row.name.trim().lowercase()}"] = com.vitrinapos.fiscal.TaxId.digits(rnc)
        st.copy(dgii606 = Dgii606.encodePrefs(m))
    }

    /** ITBIS de un gasto con comprobante (para el 606). */
    suspend fun setDgii606Itbis(row: Dgii606.Row, cents: Long) = updateSettings { st ->
        val m = Dgii606.parsePrefs(st.dgii606).toMutableMap()
        m["i:${row.key}"] = cents.toString()
        st.copy(dgii606 = Dgii606.encodePrefs(m))
    }

    /** Socio por el código de su carnet (lo que se escanea). */
    fun washMemberByCode(code: String): com.vitrinapos.db.WashMember? = db.washMemberQueries.byCode(code.trim().uppercase()).executeAsOneOrNull()

    suspend fun issuePurchaseEcf(supplierId: Long?, name: String, idNumber: String, lines: List<PurchaseEcfLine>, itbisPct: Int, isrPct: Int, payMethod: String): String =
        (run(Op.IssuePurchaseEcf(supplierId, name, idNumber, lines, itbisPct, isrPct, payMethod, deviceId, userName)) as JsonPrimitive).content

    suspend fun issueDebitNote(saleId: Long, concept: String, amount: Long, taxable: Boolean, method: String): String =
        (run(Op.IssueDebitNote(saleId, concept, amount, taxable, method, deviceId, userName)) as JsonPrimitive).content

    /** Efectivo esperado en la caja de este equipo: monto inicial + ventas en efectivo desde la apertura. */
    suspend fun expectedCash(session: CashSession): Long = withContext(io) { expectedCashSync(session) }

    suspend fun closeCashSession(session: CashSession, counted: Long, notes: String, authorizedBy: String = "") {
        run(Op.CloseCash(session.id, counted, notes, authorizedBy, userName, at = Time.now()))
    }

    suspend fun cashHistory(): List<CashSession> = withContext(io) { db.cashSessionQueries.selectRecent(deviceId).executeAsList() }

    // ================= Caja y bancos (Fase 1) =================

    /** Las cuentas del negocio (bancos y tarjetas por depositar), activas primero. */
    val bankAccounts: StateFlow<List<com.vitrinapos.db.BankAccount>> = screenList {
        db.bankQueries.accounts().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, db.bankQueries.accounts().executeAsList())
    }

    /** Cuántas transferencias esperan que alguien confirme que llegaron (el número del menú). */
    val pendingTransfers: StateFlow<Long> = db.bankQueries.pendingCount().asFlow().mapToOne(io)
        .stateIn(scope, SharingStarted.Eagerly, db.bankQueries.pendingCount().executeAsOne())

    /** Ventas con una transferencia que no llegó (se ven en rojo). */
    val missingTransferSales: StateFlow<Set<Long>> = screenList {
        db.bankQueries.salesWithMissing().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }.let { f -> f.map { it.toSet() }.stateIn(scope, SharingStarted.Eagerly, emptySet()) }

    /** El banco que sale primero al cobrar una transferencia: el último que se eligió en este equipo, o el predeterminado. */
    fun transferAccountFor(list: List<com.vitrinapos.db.BankAccount> = bankAccounts.value): com.vitrinapos.db.BankAccount? {
        val banks = list.filter { it.kind == Banks.BANK && it.active == 1L }
        val last = metaGet("lastTransferAccount")?.toLongOrNull()
        return banks.firstOrNull { it.id == last } ?: banks.firstOrNull { it.isDefault == 1L } ?: banks.firstOrNull()
    }

    /** Recuerda en este equipo el banco que se eligió para la próxima transferencia. */
    fun rememberTransferAccount(id: Long?) { if (id != null) metaPut("lastTransferAccount", id.toString()) }

    /** Las formas de pago de una venta (vacío en las ventas de antes: se leen con su forma de pago). */
    suspend fun salePays(saleId: Long): List<com.vitrinapos.db.SalePay> = withContext(io) { db.bankQueries.paysBySale(saleId).executeAsList() }

    /** Lo que muestra "Caja y bancos": la caja de cada equipo, los bancos y las tarjetas por depositar. */
    suspend fun moneyOverview(): MoneyOverview = withContext(io) {
        val out = ArrayList<MoneyAccount>()
        // Las cajas abiertas de esta sucursal; la de este equipo, aunque esté cerrada (con lo que se contó al cerrar).
        val open = db.cashSessionQueries.allOpen().executeAsList().filter { it.branchId == branchId }
        val mine = open.firstOrNull { it.deviceId == deviceId } ?: db.cashSessionQueries.selectRecent(deviceId).executeAsList().firstOrNull()
        (listOfNotNull(mine) + open.filter { it.deviceId != deviceId }).forEach { cs ->
            val here = cs.deviceId == deviceId
            val name = if (here) "Caja · $localDeviceName" else "Caja · ${cs.userName.ifBlank { "otro equipo" }}"
            val detail = if (cs.closedAt == null) "Turno abierto desde ${Time.time(cs.openedAt)}" + (if (Time.startOfDay(cs.openedAt) != Time.startOfDay()) " del ${Time.shortDate(cs.openedAt)}" else "")
                else "Cerrada ${Time.shortDate(cs.closedAt)} ${Time.time(cs.closedAt)}"
            val lastSale = if (cs.closedAt == null) db.saleQueries.selectBetween(cs.openedAt, Long.MAX_VALUE).executeAsList()
                .filter { it.status == SaleStatus.OK && it.deviceId == cs.deviceId }.maxOfOrNull { it.createdAt } else null
            out += MoneyAccount(Banks.CASH, null, name, detail, if (cs.closedAt == null) expectedCashSync(cs) else cs.countedAmount ?: 0, deviceId = cs.deviceId, session = cs,
                deviceName = cashDeviceNameSync(cs), lastSaleAt = lastSale,
                ownerApartado = if (cs.closedAt == null) ownerPendingSync(cs.deviceId).sumOf { it.amount } else 0L)
        }
        val sums = db.bankQueries.balances().executeAsList().associateBy { it.accountId }
        db.bankQueries.accounts().executeAsList().filter { it.active == 1L }.forEach { a ->
            val sm = sums[a.id]
            out += MoneyAccount(
                a.kind, a.id, a.name,
                if (a.kind == Banks.CARDS) "Azul y tarjetas · llegan en 1 a 2 días" else listOf(a.accountType, if (a.last4.isNotBlank()) "••${a.last4}" else "").filter { it.isNotBlank() }.joinToString(" "),
                a.opening + (sm?.amount ?: 0L), sm?.pending ?: 0L, (sm?.pendingCount ?: 0L).toInt(), a,
            )
        }
        val pending = db.bankQueries.byStatus(Banks.PENDING).executeAsList()
        MoneyOverview(out, pending.size, pending.sumOf { it.amount }, db.bankQueries.byStatus(Banks.MISSING).executeAsList().size)
    }

    /**
     * El nombre del equipo de una caja: el de este equipo; el anotado en las áreas o en la lista de equipos que venden y
     * cobran; o el equipo desde el que se abrió (la actividad lo guarda). Vacío si no se sabe.
     */
    internal fun cashDeviceNameSync(cs: CashSession): String {
        if (cs.deviceId == deviceId) return localDeviceName
        val s = currentSettings()
        Areas.deviceName(s, cs.deviceId).takeIf { it.isNotBlank() }?.let { return it }
        Orders.stations(s).firstOrNull { it.id == cs.deviceId }?.name?.takeIf { it.isNotBlank() }?.let { return it }
        // "Abrió la caja" de quien la abrió, con el mismo efectivo inicial y lo más cerca de la hora de apertura (sin internet
        // se anota al llegar a la nube, hasta 3 días después).
        val amount = Money.format(cs.openingAmount, s.currencySymbol)
        return db.auditQueries.between(cs.openedAt - 120_000L, cs.openedAt + 3 * 86_400_000L + 120_000L).executeAsList()
            .filter { it.action == "Abrió la caja" && it.userName == cs.userName && it.detail == amount && it.device.isNotBlank() && it.device != "Nube" && it.device != localDeviceName }
            .minByOrNull { kotlin.math.abs(it.createdAt - cs.openedAt) }?.device.orEmpty()
    }

    /** Los movimientos de una cuenta, los más nuevos primero. */
    suspend fun bankMoves(accountId: Long, limit: Long = 300): List<TransferCheck> = withContext(io) {
        val acc = db.bankQueries.accountById(accountId).executeAsOneOrNull()
        db.bankQueries.movesOfAccount(accountId, limit).executeAsList().map { checkOf(it, acc) }
    }

    /** Transferencias por confirmar (o que no llegaron, con [status] NO_LLEGO), con su venta o su abono. */
    suspend fun transferChecks(status: String = Banks.PENDING): List<TransferCheck> = withContext(io) {
        val accs = db.bankQueries.accounts().executeAsList().associateBy { it.id }
        db.bankQueries.byStatus(status).executeAsList().map { checkOf(it, accs[it.accountId]) }
    }

    private fun checkOf(m: com.vitrinapos.db.BankMove, acc: com.vitrinapos.db.BankAccount?): TransferCheck {
        val pay = m.payId?.let { db.bankQueries.payById(it).executeAsOneOrNull() }
        val sale = (m.saleId ?: pay?.saleId)?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }
        val client = sale?.clientName ?: m.creditNumber?.let { n -> db.creditQueries.byNumber(n).executeAsList().firstOrNull()?.clientId }
            ?.let { db.clientQueries.selectById(it).executeAsOneOrNull()?.name } ?: ""
        return TransferCheck(m, acc, sale?.number, client, pay?.ref?.ifBlank { null } ?: m.doc)
    }

    suspend fun saveBankAccount(id: Long?, kind: String, name: String, accountType: String, last4: String, opening: Long, active: Boolean, isDefault: Boolean): Long =
        run(Op.SaveBankAccount(id, kind, name, accountType, last4, opening, active, isDefault, user = userName)).asId()

    /** Deposita efectivo de la caja abierta de este equipo en un banco. */
    suspend fun depositCash(accountId: Long, amount: Long, doc: String, note: String = ""): Long =
        run(Op.DepositCash(deviceId, accountId, amount, doc, note, userName, at = Time.now())).asId()

    suspend fun moveMoney(fromId: Long, toId: Long, amount: Long, note: String = ""): Long =
        run(Op.MoveMoney(fromId, toId, amount, note, userName, at = Time.now())).asId()

    /** Llegó ([Banks.CONFIRMED]), no llegó ([Banks.MISSING]) o se resolvió a mano ([Banks.RESOLVED]). */
    suspend fun checkTransfer(moveId: Long, status: String, note: String = "") {
        run(Op.CheckTransfer(moveId, status, note, deviceId, userName, at = Time.now()))
    }

    // ================= Taller =================

    val repairs: StateFlow<List<com.vitrinapos.db.RepairOrder>> = screenList {
        db.repairQueries.selectAll().asFlow().mapToList(io)
        .stateIn(scope, SharingStarted.Eagerly, db.repairQueries.selectAll().executeAsList())
    }

    suspend fun saveRepair(d: RepairDraft, depositMethod: String = PaymentMethods.CASH, depositLeftOn: LocalDate? = null): Long {
        val u = currentUser.value
        return run(Op.SaveRepair(d, depositMethod, deviceId, u?.id, u?.name ?: "", depositLeftOn?.takeIf { depositMethod == PaymentMethods.IN_DRAWER }?.toString())).asId()
    }

    /** Entrega el equipo y cobra. Devuelve el id de la venta. */
    suspend fun deliverRepair(id: Long, lines: List<CartLine>, repaired: Boolean, paymentMethod: String, received: Long, note: String = ""): Long =
        run(Op.DeliverRepair(id, lines, repaired, paymentMethod, received, note, deviceId, currentUser.value?.id, userName)).asId()

    suspend fun repairsWithStatus(status: String): Long = withContext(io) { db.repairQueries.countByStatus(status).executeAsOne() }

    suspend fun setRepairStatus(id: Long, status: String, note: String = "") { run(Op.SetRepairStatus(id, status, note, userName)) }

    /** La nota de la orden (vacía la quita). Cada cambio queda en el historial. */
    suspend fun setRepairNote(id: Long, note: String) { run(Op.SetRepairNote(id, note, userName)) }

    /** Las fotos de la orden (73), en cualquier momento. No mueven la fecha de la orden. */
    suspend fun setRepairPhotos(id: Long, photos: List<String>) { run(Op.SetRepairPhotos(id, photos.joinToString(","), userName)) }

    /** Diagnóstico del técnico (73): solo lo ve el taller. Vacío lo quita. */
    suspend fun setRepairDiagnosis(id: Long, text: String) { run(Op.SetRepairDiagnosis(id, text, userName)) }

    /** Presupuesto aprobado (73): [via] WhatsApp, En persona o Llamada; vacío quita la aprobación. */
    suspend fun setRepairApproval(id: Long, via: String) { run(Op.SetRepairApproval(id, via, Time.now(), userName)) }

    /** Novedad al cliente (sale en la página de su orden). [estimatedAt]: la entrega estimada nueva (null = igual). */
    suspend fun sendRepairNews(id: Long, text: String, estimatedAt: Long? = null) { run(Op.SendRepairNews(id, text, estimatedAt, userName)) }

    /** El historial de las órdenes que siguen en el taller, en vivo (la lista del taller: "listo hace N días", "avisado ayer"). */
    val repairOpenEvents: StateFlow<List<com.vitrinapos.db.RepairEvent>> = screenList {
        db.repairQueries.openEvents().asFlow().mapToList(io)
            .stateIn(scope, SharingStarted.Eagerly, db.repairQueries.openEvents().executeAsList())
    }

    /** Un abono más a una orden que sigue en el taller. [leftOn]: con "Ya está en la caja", el día en que lo dejó. Devuelve el id de la venta. */
    suspend fun addRepairDeposit(id: Long, amount: Long, method: String, leftOn: LocalDate? = null): Long =
        run(Op.AddRepairDeposit(id, amount, method, leftOn?.toString(), deviceId, currentUser.value?.id, userName)).asId()

    /** Los abonos de una orden (cada uno es una venta), del primero al último. */
    suspend fun repairDeposits(r: com.vitrinapos.db.RepairOrder): List<RepairDeposit> = withContext(io) { repairDepositsSync(r.code) }

    internal fun repairDepositsSync(code: String): List<RepairDeposit> =
        db.saleQueries.repairDepositItems(code, RepairDeposits.LINE_PREFIX + code).executeAsList().map {
            RepairDeposit(it.id, it.number, it.price, it.paymentMethod, it.createdAt, RepairDeposits.leftOn(it.detail), it.userName)
        }

    suspend fun repairById(id: Long) = withContext(io) { db.repairQueries.selectById(id).executeAsOneOrNull() }

    suspend fun repairByNumber(n: Long) = withContext(io) { db.repairQueries.selectByNumber(n).executeAsOneOrNull() }

    suspend fun repairEvents(id: Long) = withContext(io) { db.repairQueries.eventsByRepair(id).executeAsList() }

    /** Piezas y servicios de todas las órdenes (65), en vivo: la ficha de la orden y la entrega los leen de aquí. */
    val repairLines: StateFlow<List<com.vitrinapos.db.RepairLine>> = screenList {
        db.repairQueries.allLines().asFlow().mapToList(io)
            .stateIn(scope, SharingStarted.Eagerly, db.repairQueries.allLines().executeAsList())
    }

    suspend fun repairLinesOf(id: Long) = withContext(io) { db.repairQueries.linesOf(id).executeAsList() }

    /** "+ Pieza del inventario" o "+ Servicio" en la orden. La pieza sale del inventario al momento. Devuelve el id de la línea. */
    suspend fun addRepairLine(repairId: Long, productId: Long, qty: Double, price: Long, cost: Long? = null, free: Boolean = false, detail: String = ""): Long =
        run(Op.AddRepairLine(repairId, productId, qty, price, cost, free, detail, userName)).asId()

    /** Quita una línea de la orden: la pieza vuelve al inventario ([back]) o se dañó y va a mermas. */
    suspend fun removeRepairLine(id: Long, back: Boolean) { run(Op.RemoveRepairLine(id, back, userName)) }

    /** Mano de obra de la orden (null = lo que queda del presupuesto). */
    suspend fun setRepairLabor(repairId: Long, amount: Long?) { run(Op.SetRepairLabor(repairId, amount, userName)) }

    /** Entrega el equipo "Sin reparar" diciendo qué pasó con cada pieza de la orden. */
    suspend fun deliverRepair(id: Long, lines: List<CartLine>, repaired: Boolean, paymentMethod: String, received: Long, note: String, fates: List<PartFate>): Long =
        run(Op.DeliverRepair(id, lines, repaired, paymentMethod, received, note, deviceId, currentUser.value?.id, userName, fates)).asId()

    /**
     * Cobrar juntos varios equipos del mismo cliente (85): una sola venta con lo de cada orden; todas quedan entregadas
     * con esa venta. Devuelve el id de la venta (0 si los abonos pagaron todo).
     */
    suspend fun deliverRepairs(orders: List<RepairHandoff>, paymentMethod: String, received: Long, note: String = ""): Long =
        run(Op.DeliverRepairs(orders, paymentMethod, received, note, deviceId, currentUser.value?.id, userName)).asId()

    /** Las órdenes que se entregaron con una venta (una sola, o varias si se cobraron juntas), en el orden de la venta. */
    suspend fun repairsOfSale(saleId: Long): List<com.vitrinapos.db.RepairOrder> = withContext(io) {
        val list = db.repairQueries.selectAll().executeAsList().filter { it.saleId == saleId && RepairStatus.isClosed(it.status) }
        if (list.size < 2) list else {
            val items = db.saleQueries.itemsBySale(saleId).executeAsList()
            RepairsTogether.groups(items.map { RepairsTogether.Item(it, it.name, it.code) }, list).map { it.first }
        }
    }

    /** La última vez que se vendió un producto (para "Último: …" en los servicios con precio al vender). */
    suspend fun lastSoldOf(productId: Long) = withContext(io) { db.saleQueries.lastItemOfProduct(productId).executeAsOneOrNull() }

    /** Reporte del taller del mes de [ms]: piezas usadas y la ganancia de lo entregado. */
    suspend fun workshopReport(ms: Long): WorkshopReport = withContext(io) {
        val (from, to) = WorkshopReport.month(ms)
        val orders = db.repairQueries.deliveredBetween(from, to).executeAsList().filter { RepairStatus.isClosed(it.status) }.map { r ->
            val ls = db.repairQueries.linesOf(r.id).executeAsList()
            // El ITBIS de lo cobrado: el de la venta de entrega, en proporción al total de la orden (el abono va aparte).
            val sale = r.saleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }
            val tax = if (sale != null && sale.total > 0) (r.total.toDouble() * sale.tax / sale.total).roundToLong() else 0L
            Triple(r, ls, tax)
        }
        WorkshopReport.of(db.repairQueries.linesBetween(from, to).executeAsList(), orders)
    }

    // ================= Usuarios =================

    suspend fun setUserProfile(p: Op.SetUserProfile) { run(p) }

    /** Contabilidad: la categoría de un gasto de la caja o de una cuenta por pagar. */
    suspend fun setExpenseCategory(source: String, id: Long, category: String) { run(Op.SetExpenseCategory(source, id, category)) }
    /** Efectivo esperado de una caja (sin cambiar de hilo: para cálculos que ya van en segundo plano). */
    fun expectedCashNow(session: CashSession): Long = expectedCashSync(session)

    // ---------- Empleados: ponchado y comisiones ----------

    /** Ponchar. Con [pin], a nombre de esa persona aunque no haya entrado a la app (desde la pantalla de entrada). */
    suspend fun clock(userId: Long, kind: String, pin: String? = null) {
        val op = Op.ClockPunch(userId, kind, Time.now(), localDeviceName)
        val r = remote
        if (pin == null || r == null) run(op)
        else once(op) { remoteWork { r.executeAs(userId, pin, op, UUID.randomUUID().toString()) } }
    }
    suspend fun clockFix(userId: Long, day: String, inAt: Long?, outAt: Long?, lunchMin: Int, reason: String) {
        run(Op.ClockFix(userId, day, inAt, outAt, lunchMin, reason, userName))
    }
    suspend fun setUserWork(id: Long, schedule: WorkSchedule, clockRequired: Boolean, salesPct: Double, salary: Long? = null, payFreq: String? = null) {
        run(Op.SetUserWork(id, schedule.format(), clockRequired, salesPct, salary, payFreq))
    }

    // ---------- Nómina ----------

    fun payrollRates() = PayrollRates.parse(settings.value.payrollRates)

    /** La nómina pagada de un período (o null si todavía es borrador). */
    suspend fun paidPayroll(from: Long, to: Long) = withContext(io) { db.payrollQueries.payrollOf(from, to).executeAsOneOrNull() }

    /** El borrador de la nómina de [from, to): salario, comisiones sin pagar, horas extra, bonos, descuentos y cuotas de avances. */
    // ---------- TSS, INFOTEP e IR-3 ----------

    suspend fun govDues(): List<GovDue> = withContext(io) { govDuesSync() }
    suspend fun payGovernment(d: GovDue, amount: Long, surcharge: Long, ref: String, source: String, paidAt: Long, bank: PayFrom? = null) {
        run(Op.PayGovernment(d.period, d.kind, amount, surcharge, ref, source, paidAt, deviceId, userName, bank))
    }
    suspend fun voidGovPayment(id: Long) { run(Op.VoidGovPayment(id, deviceId, userName)) }

    // ---------- Liquidación ----------

    /** La liquidación de su empleo actual (si lo volvieron a contratar con otra fecha de entrada, la vieja no cuenta). */
    suspend fun severanceOf(userId: Long) = withContext(io) { severanceNow(userId) }
    private fun severanceNow(userId: Long): com.vitrinapos.db.Severance? {
        val sv = db.payrollQueries.severanceOf(userId).executeAsOneOrNull() ?: return null
        val hired = db.appUserQueries.selectById(userId).executeAsOneOrNull()?.hiredAt ?: 0L
        return sv.takeIf { hired <= 0 || hired <= Time.startOfDay(kotlinx.datetime.LocalDate.parse(sv.lastDay)) }
    }

    /** Calcula la liquidación de [userId] con lo que hay en Vitrina: nóminas del último año, vacaciones, regalía, avances y comisiones. */
    suspend fun severanceDraft(userId: Long, reason: String, lastDay: kotlinx.datetime.LocalDate, noticeWorked: Boolean): Severance {
        val s = currentSettings()
        val r = PayrollRates.parse(s.payrollRates)
        val u = withContext(io) { db.appUserQueries.selectById(userId).executeAsOneOrNull() } ?: throw RuleException("Ese empleado no existe")
        if (u.hiredAt <= 0) throw RuleException("Ponle a ${u.name} la fecha de entrada en su ficha")
        val hired = Time.local(u.hiredAt).date
        if (lastDay < hired) throw RuleException("El último día es antes de la fecha de entrada")
        val endMs = Time.startOfDay(lastDay.plus(kotlinx.datetime.DatePeriod(days = 1)))
        val payrolls = withContext(io) { db.payrollQueries.payrollsAll().executeAsList() }
        val mine = payrolls.mapNotNull { p -> Payroll.decodeLines(p.lines).firstOrNull { it.userId == u.id }?.let { p to it } }
        // Salario promedio del último año: salario + comisiones (en la nómina y pagadas aparte).
        val yearAgo = endMs - 365L * 86_400_000L
        val lastYear = mine.filter { it.first.fromAt >= yearAgo && it.first.fromAt < endMs }
        val apart = withContext(io) { db.timeClockQueries.paysBetween(yearAgo, endMs).executeAsList() }.filter { it.userId == u.id && !it.note.startsWith(Bonus.NOTE) }
        // Meses que cubre cada línea: su salario ÷ su salario mensual (quincena = ½, mes completo = 1, días sueltos = la parte);
        // una línea solo de comisiones de quien tiene salario no suma meses (su salario va en la otra quincena).
        val months = lastYear.sumOf { (p, l) ->
            when {
                l.monthlySalary > 0 && l.salary > 0 -> (l.salary.toDouble() / l.monthlySalary).coerceIn(0.0, 1.0)
                l.monthlySalary > 0 -> 0.0
                else -> if (p.toAt - p.fromAt > 20L * 86_400_000L) 1.0 else 0.5
            }
        }
        val earned = lastYear.sumOf { it.second.salary + it.second.commissions } + apart.sumOf { it.amount }
        // Si Vitrina no tiene todo el historial, por lo menos su salario actual.
        val avg = maxOf(u.salary, if (months > 0) Math.round(earned / months) else 0L)
        if (avg <= 0) throw RuleException("${u.name} no tiene salario: ponlo en su ficha (Datos de trabajo)")
        // Lo trabajado que no se le ha pagado: desde la última nómina (hasta dos meses atrás).
        val paidUntil = mine.filter { it.second.salary > 0 }.maxOfOrNull { it.first.toAt }?.let { Time.local(it).date }
        // Sin nóminas en Vitrina (se le paga por fuera): solo desde el inicio de esta quincena (o de este mes si cobra mensual).
        val periodStart = if (u.payFreq == Bonus.MONTHLY) kotlinx.datetime.LocalDate(lastDay.year, lastDay.monthNumber, 1) else Attendance.fortnight(Time.startOfDay(lastDay)).first
        val from = listOfNotNull(paidUntil ?: periodStart, hired, lastDay.plus(kotlinx.datetime.DatePeriod(days = -60))).max()
        val fromMs = Time.startOfDay(from)
        val commRow = commissions(fromMs, endMs).firstOrNull { it.userId == u.id && it.paidAt == null }
        // Lo que ya se le pagó aparte (Empleados → Comisiones) de esos días no se repite.
        val paidApart = withContext(io) { db.timeClockQueries.paysBetween(fromMs - 62L * 86_400_000L, Long.MAX_VALUE).executeAsList() }
            .filter { it.userId == u.id && !it.note.startsWith(Bonus.NOTE) && it.toAt > fromMs && it.fromAt < endMs }.sumOf { it.amount }
        val commOnly = commRow?.let { it.salesCommission + it.serviceCommission } ?: 0L
        val totalPending = ((commRow?.total ?: 0L) - paidApart).coerceAtLeast(0)
        val commPending = minOf(totalPending, (commOnly - paidApart).coerceAtLeast(0))
        val tipsPending = totalPending - commPending
        // Vacaciones tomadas desde su último aniversario.
        val since = Time.startOfDay(Payroll.lastAnniversary(u.hiredAt, Time.startOfDay(lastDay)))
        val taken = withContext(io) { db.payrollQueries.vacations().executeAsList() }
            .filter { it.userId == u.id && Time.startOfDay(kotlinx.datetime.LocalDate.parse(it.fromDay)) >= since }.sumOf { it.days }.toInt()
        // Regalía: lo ganado de salario en el año (más comisiones si así se configuró), si no se le ha pagado.
        val year = lastDay.year
        val bonusPaid = withContext(io) { db.timeClockQueries.paysOfNote(Bonus.note(year)).executeAsList() }.any { it.userId == u.id }
        val yearStart = Time.startOfDay(kotlinx.datetime.LocalDate(year, 1, 1))
        val inYear = mine.filter { it.first.fromAt >= yearStart && it.first.fromAt < endMs }
        val salaryDays = if (from <= lastDay) (from.daysUntil(lastDay) + 1).coerceIn(0, 62) else 0
        val pendingSalary = Math.round(u.salary / 30.0 * salaryDays)
        // Lo pagado en las nóminas del año; si Vitrina no las tiene todas, lo que corresponde por su salario y los días trabajados.
        val byDays = Math.round(u.salary / 30.0 * (maxOf(hired, kotlinx.datetime.LocalDate(year, 1, 1)).daysUntil(lastDay) + 1).coerceAtMost(360))
        val salaryYear = maxOf(inYear.sumOf { it.second.salary } + pendingSalary, byDays)
        val commYear = if (!s.bonusCommissions) 0L else inYear.sumOf { it.second.commissions } +
            apart.filter { it.paidAt >= yearStart }.sumOf { it.amount } + commPending
        val advances = withContext(io) { db.payrollQueries.advances().executeAsList() }
            .filter { it.userId == u.id && it.amount > it.paidBack }.sortedBy { it.createdAt }.map { it.id to (it.amount - it.paidBack) }
        return Severances.compute(
            u.id, u.name, u.cedula, u.jobTitle.ifBlank { Roles.label(u.role) }, reason, u.hiredAt, lastDay, noticeWorked,
            avg, u.salary.takeIf { it > 0 } ?: avg, taken,
            if (bonusPaid) null else salaryYear + commYear,
            if (bonusPaid) "Ya se le pagó la de $year" else "Ganado en $year ${Money.format(salaryYear + commYear, s.currencySymbol)} ÷ 12",
            from.takeIf { salaryDays > 0 }, commPending, advances, r, tips = tipsPending, pendingFrom = from,
        )
    }

    suspend fun signSeverance(id: Long, who: String, strokes: String, signer: String) { run(Op.SignSeverance(id, who, strokes, signer, userName)) }

    suspend fun paySeverance(sv: Severance, source: String, bank: PayFrom? = null) { run(Op.PaySeverance(sv.userId, sv.encode(), source, deviceId, userName, bank)) }

    suspend fun payrollDraft(from: Long, to: Long): List<PayLine> {
        val s = currentSettings()
        val r = PayrollRates.parse(s.payrollRates)
        val a = Time.local(from).date
        val z = Time.local(to - 1).date
        // Recursos Humanos (59): la nómina semanal es solo de quien cobra semanal; la de la quincena o el mes, de los demás.
        val weekly = Hr.isWeekly(from, to)
        val fortnights = if (a.dayOfMonth == 1 && z.dayOfMonth > 20) 2 else 1
        val secondHalf = a.dayOfMonth >= 16 || fortnights == 2
        val comm = commissions(from, to).filter { it.paidAt == null }.associateBy { it.userId }
        val entries = clockEntries(from, to)
        val adjust = withContext(io) { db.payrollQueries.adjustOf(from).executeAsList() }
        val advances = withContext(io) { db.payrollQueries.advances().executeAsList() }.filter { it.amount > it.paidBack && it.createdAt < to }
        val vac = vacationDays()
        val now = Time.now()
        // También quien se desactivó en el período pero trabajó en él (se le paga lo trabajado).
        val all = withContext(io) { db.appUserQueries.selectAll().executeAsList() }
        // A quien se liquidó, lo que se le debía se le pagó en la liquidación.
        // (Si lo volvieron a contratar, cobra de nuevo en las quincenas después de su último día.)
        val severed = withContext(io) { db.payrollQueries.severances().executeAsList() }
            .filter { kotlinx.datetime.LocalDate.parse(it.lastDay) >= a }.map { it.userId }.toSet()
        // Horas extras anotadas a mano (Recursos Humanos), además de las que salen del ponchado.
        val manualOvertime = withContext(io) { db.hrQueries.overtimeBetween(a.toString(), z.toString()).executeAsList() }.groupBy { it.userId }.mapValues { (_, l) -> l.sumOf { it.minutes }.toInt() }
        return all.filter { u -> u.id !in severed && (u.active == 1L || entries.any { it.userId == u.id } || comm[u.id] != null) && (u.payFreq == Hr.WEEKLY) == weekly }.mapNotNull { u ->
            if (u.hiredAt > 0 && u.hiredAt >= to) return@mapNotNull null
            val monthly = u.payFreq == Bonus.MONTHLY
            // Quien cobra mensual cobra el mes completo en la segunda quincena (y su ISR y topes son de un mes).
            val lineFortnights = if (monthly && secondHalf) 2 else fortnights
            var part = when {
                u.salary <= 0 -> 0L
                weekly -> Math.round(u.salary * 12 / 52.0)
                monthly -> if (secondHalf) u.salary else 0L
                else -> Math.round(u.salary * fortnights / 2.0)
            }
            // Entró a mitad del período: solo los días desde que entró.
            val start = if (monthly && secondHalf) Time.startOfDay(kotlinx.datetime.LocalDate(z.year, z.monthNumber, 1)) else from
            if (part > 0 && u.hiredAt > start) {
                val total = (to - start).toDouble()
                part = Math.round(part * (to - Time.startOfDay(Time.local(u.hiredAt).date)) / total)
            }
            val c = comm[u.id]
            val commissions = (c?.salesCommission ?: 0) + (c?.serviceCommission ?: 0)
            val days = Attendance.days(entries.filter { it.userId == u.id }, WorkSchedule.parse(u.schedule), a, minOf(z, Time.local(now).date), now, vac[u.id].orEmpty())
            val sum = Attendance.summary(days)
            val bonus = adjust.firstOrNull { it.userId == u.id && it.kind == Payroll.BONUS }
            val ded = adjust.firstOrNull { it.userId == u.id && it.kind == Payroll.DEDUCT }
            val extraMin = if (u.salary > 0) sum.extra + (manualOvertime[u.id] ?: 0) else 0
            fun make(parts: Map<Long, Long>) = Payroll.line(u.id, u.name, u.jobTitle.ifBlank { Roles.label(u.role) }, part, commissions, extraMin, u.salary,
                bonus?.amount ?: 0, bonus?.note.orEmpty(), ded?.amount ?: 0, ded?.note.orEmpty(), parts, r, sum.absences, u.salesPct, c?.sold ?: 0, lineFortnights, c?.tips ?: 0,
                weekly = weekly, partLabels = advances.filter { it.id in parts.keys }.associate { it.id to Hr.partLabel(it) })
            val base = make(emptyMap())
            if (base.gross <= 0) return@mapNotNull null
            // Las cuotas de los avances no dejan el neto en negativo: lo que no alcanza se descuenta en la próxima quincena.
            var room = base.net.coerceAtLeast(0)
            val parts = advances.filter { it.userId == u.id }.sortedBy { it.createdAt }.mapNotNull { a ->
                val due = minOf(Payroll.installment(a.amount, a.installments, a.paidBack), room)
                room -= due
                if (due > 0) a.id to due else null
            }.toMap()
            make(parts)
        }
    }

    suspend fun payPayroll(from: Long, to: Long, lines: List<PayLine>, fromCash: Boolean, bank: PayFrom? = null) {
        run(Op.PayPayroll(from, to, Payroll.encodeLines(lines), fromCash, deviceId, userName, bank))
    }
    suspend fun setPayrollAdjust(userId: Long, from: Long, kind: String, amount: Long, note: String, to: Long? = null) { run(Op.SetPayrollAdjust(userId, from, kind, amount, note, to)) }
    suspend fun giveAdvance(userId: Long, amount: Long, installments: Int, note: String, fromCash: Boolean, bank: PayFrom? = null) {
        run(Op.GiveAdvance(userId, amount, installments, note, fromCash, deviceId, userName, bank))
    }
    suspend fun saveVacation(userId: Long, from: kotlinx.datetime.LocalDate, to: kotlinx.datetime.LocalDate, days: Int, note: String) {
        run(Op.SaveVacation(userId, from.toString(), to.toString(), days, note))
    }
    suspend fun voidVacation(id: Long) { run(Op.SaveVacation(0, "", "", 0, "", voidId = id)) }
    val advancesFlow get() = db.payrollQueries.advances().asFlow().mapToList(io)
    val vacationsFlow get() = db.payrollQueries.vacations().asFlow().mapToList(io)

    /** Días de vacaciones (y permisos y licencias aprobados) de cada empleado (aaaa-mm-dd), para la asistencia: no son faltas. */
    suspend fun vacationDays(): Map<Long, Set<String>> = withContext(io) {
        db.payrollQueries.leaves().executeAsList().filter { it.status == Hr.APPROVED }.groupBy { it.userId }.mapValues { (_, l) ->
            l.flatMap { v ->
                val a = kotlinx.datetime.LocalDate.parse(v.fromDay); val b = kotlinx.datetime.LocalDate.parse(v.toDay)
                generateSequence(a) { d -> d.plus(kotlinx.datetime.DatePeriod(days = 1)).takeIf { it <= b } }.map { it.toString() }.toList()
            }.toSet()
        }
    }

    /** Regalía pascual de [year] de cada empleado activo (con lo ya pagado). */
    suspend fun bonuses(year: Int): List<Bonus.Row> {
        val s = currentSettings()
        val (from, to) = Bonus.yearRange(year)
        val pays = withContext(io) { db.timeClockQueries.paysOfNote(Bonus.note(year)).executeAsList() }
        val commissions = if (s.bonusCommissions) withContext(io) { db.timeClockQueries.paysBetween(from, to).executeAsList().filter { !it.note.startsWith(Bonus.NOTE) } } else emptyList()
        // Las comisiones que se pagaron dentro de la nómina también cuentan.
        val inPayroll: Map<Long, Long> = if (!s.bonusCommissions) emptyMap() else withContext(io) {
            db.payrollQueries.payrollsPaidBetween(from, to).executeAsList().flatMap { Payroll.decodeLines(it.lines) }
                .groupBy { it.userId }.mapValues { (_, l) -> l.sumOf { it.commissions } }
        }
        return users.value.filter { it.active == 1L && (it.salary > 0 || it.role != Roles.ADMIN || pays.any { p -> p.userId == it.id }) }.map { u ->
            Bonus.row(u, year, s.minWage, commissions.filter { it.userId == u.id }.sumOf { it.amount } + (inPayroll[u.id] ?: 0L), pays.lastOrNull { it.userId == u.id })
        }
    }

    suspend fun payBonus(r: Bonus.Row, year: Int, amount: Long, fromCash: Boolean = false, bank: PayFrom? = null) {
        val (from, to) = Bonus.yearRange(year)
        run(Op.MarkCommissionPaid(r.userId, r.name, from, to, amount, Bonus.note(year), userName, fromCash, deviceId, bank))
    }
    suspend fun markCommissionPaid(r: CommissionRow, from: Long, to: Long, note: String = "", fromCash: Boolean = false, bank: PayFrom? = null) {
        run(Op.MarkCommissionPaid(r.userId, r.name, from, to, r.total, note, userName, fromCash, deviceId, bank))
    }
    fun lastClock(userId: Long) = db.timeClockQueries.lastOf(userId).executeAsOneOrNull()
    /** Marcas entre [from] y [to] (se actualiza al ponchar en cualquier equipo). */
    fun clockFlow(from: Long, to: Long) = db.timeClockQueries.between(from, to).asFlow().mapToList(io)
    suspend fun clockEntries(from: Long, to: Long) = withContext(io) { db.timeClockQueries.between(from, to).executeAsList() }

    /** El lavador o terapeuta de Configuración que es este usuario (por el nombre completo o el primer nombre). */
    fun crewName(u: AppUser, names: List<String>): String? {
        fun norm(x: String) = x.trim().lowercase()
        names.firstOrNull { norm(it) == norm(u.name) }?.let { return it }
        val first = norm(u.name).substringBefore(' ')
        val others = users.value.filter { it.active == 1L && it.id != u.id }
        return names.firstOrNull { n -> norm(n) == first && others.none { o -> norm(o.name).substringBefore(' ') == first || norm(o.name) == norm(n) } }
    }

    /** Comisiones de [from, to): ventas de cada usuario, lavados, sesiones y propinas, con lo ya pagado. */
    suspend fun commissions(from: Long, to: Long): List<CommissionRow> {
        val s = currentSettings()
        val periodSales = salesBetween(from, to).filter { it.status != SaleStatus.VOID }
        // También quien se desactivó en el período pero vendió en él.
        val all = withContext(io) { db.appUserQueries.selectAll().executeAsList() }
        val people = all.filter { u -> u.active == 1L || periodSales.any { (it.sellerId ?: it.userId) == u.id } }
        // La comisión va sobre lo vendido sin ITBIS y menos lo devuelto en el período (de cada usuario, por su id).
        val returned = withContext(io) { db.inventoryQueries.returnsBetween(from, to).executeAsList() }.groupBy { it.saleId }
        // Vender y cobrar en caja: la venta de un pedido es de quien lo preparó, aunque la haya cobrado otro.
        val sales = periodSales.groupBy { it.sellerId ?: it.userId }
        val washers = if (s.modCarwash) washerReport(from, to) else emptyList()
        val therapists = if (s.modSpa) therapistReport(from, to) else emptyList()
        val paid = withContext(io) { db.timeClockQueries.paysFor(from, to).executeAsList() }
        // Lo que ya se pagó en la nómina de ese período tampoco se vuelve a pagar aquí.
        val inPayroll = withContext(io) { db.payrollQueries.payrollOf(from, to).executeAsOneOrNull() }
        val payrollPaid = inPayroll?.let { p -> Payroll.decodeLines(p.lines).filter { it.commissions + it.tips > 0 }.associate { it.userId to p.paidAt } }.orEmpty()
        // A quien se liquidó, lo de ese período se le pagó en la liquidación.
        val severed = withContext(io) { db.payrollQueries.severances().executeAsList() }.filter {
            val d = Severance.decode(it.detail)
            val start = d?.pendingFrom?.takeIf { p -> p.isNotBlank() }?.let { p -> Time.startOfDay(kotlinx.datetime.LocalDate.parse(p)) } ?: Long.MAX_VALUE
            from >= start && from <= Time.startOfDay(kotlinx.datetime.LocalDate.parse(it.lastDay))
        }.associate { it.userId to it.paidAt }
        val usedCrew = mutableSetOf<String>()
        val rows = people.map { u ->
            val mine = sales[u.id].orEmpty() + sales[null].orEmpty().filter { it.sellerName.ifBlank { it.userName } == u.name }
            val sold = (mine.sumOf { (it.total - it.tax) - returned[it.id].orEmpty().sumOf { r -> r.total - r.tax } }).coerceAtLeast(0)
            val w = crewName(u, washers.map { it.name })?.let { n -> washers.first { it.name == n } }
            val t = crewName(u, therapists.map { it.name })?.let { n -> therapists.first { it.name == n } }
            w?.let { usedCrew += "w:" + it.name }; t?.let { usedCrew += "t:" + it.name }
            CommissionRow(
                u.id, u.name, u.jobTitle.ifBlank { Roles.label(u.role) }, u.salesPct, sold, Math.round(sold * u.salesPct / 100.0),
                (w?.washes ?: 0) + (t?.sessions ?: 0),
                listOfNotNull(w?.let { "${it.washes} lavados" }, t?.let { "${it.sessions} sesiones" }).joinToString(" · "),
                (w?.services ?: 0) + (t?.value ?: 0), w?.pct ?: t?.pct ?: 0, (w?.commission ?: 0) + (t?.commission ?: 0), (w?.tips ?: 0) + (t?.tips ?: 0),
                paid.lastOrNull { it.userId == u.id }?.paidAt ?: payrollPaid[u.id] ?: severed[u.id],
            )
        }
        // Lavadores y terapeutas que no tienen usuario: también se les paga.
        val crew = washers.filter { "w:" + it.name !in usedCrew && it.washes > 0 }.map {
            CommissionRow(null, it.name, "Lavador", 0.0, 0, 0, it.washes, "${it.washes} lavados", it.services, it.pct, it.commission, it.tips,
                paid.lastOrNull { p -> p.userId == null && p.name == it.name }?.paidAt)
        } + therapists.filter { "t:" + it.name !in usedCrew && it.sessions > 0 }.map {
            CommissionRow(null, it.name, "Terapeuta", 0.0, 0, 0, it.sessions, "${it.sessions} sesiones", it.value, it.pct, it.commission, it.tips,
                paid.lastOrNull { p -> p.userId == null && p.name == it.name }?.paidAt)
        }
        return (rows.filter { it.total > 0 || it.salesPct > 0 || it.services > 0 } + crew)
    }

    suspend fun saveUser(id: Long?, name: String, pin: String?, role: String, active: Boolean): Long {
        // El PIN se guarda con sal (cada vez distinto): el toque repetido se reconoce por lo que escribió la persona.
        val key = listOf("usuario", id, name.trim(), pin, role, active)
        val hash = pin?.takeIf { it.isNotBlank() }?.let { withContext(io) { Crypto.pinHash(it) } }
        return run(Op.SaveUser(id, name, hash, role, active), key).asId()
    }

    fun checkPin(user: AppUser, pin: String): Boolean = Crypto.verifyPin(user.pinHash, pin)

    /** Resultado de un intento de PIN. */
    sealed interface PinResult {
        data object Ok : PinResult
        data class Wrong(val attemptsLeft: Int) : PinResult
        data class Locked(val until: Long) : PinResult
    }

    private fun failKey(key: String) = "pin.fail.$key"

    /** Bloqueo tras fallar: cada 5 intentos, 1, 5 y luego 15 minutos (se guarda en este equipo). */
    fun pinLockedUntil(key: String): Long =
        metaGet(failKey(key))?.split(':')?.getOrNull(1)?.toLongOrNull()?.takeIf { it > Time.now() } ?: 0

    internal fun registerPinFailure(key: String): PinResult {
        val count = (metaGet(failKey(key))?.split(':')?.getOrNull(0)?.toIntOrNull() ?: 0) + 1
        val lockMinutes = if (count % 5 == 0) when (count / 5) { 1 -> 1; 2 -> 5; else -> 15 } else 0
        val until = if (lockMinutes > 0) Time.now() + lockMinutes * 60_000L else 0
        metaPut(failKey(key), "$count:$until")
        return if (until > 0) PinResult.Locked(until) else PinResult.Wrong(5 - count % 5)
    }

    /**
     * Comprueba el PIN de un usuario. [final] = la persona terminó de escribir: si no coincide, cuenta como intento fallido.
     * Al entrar con una huella de la versión anterior, se cambia por la nueva con sal.
     */
    fun pinAttempt(user: AppUser, pin: String, final: Boolean): PinResult {
        val key = "u" + user.id
        // Recursos Humanos: un empleado sin entrada al programa nunca entra (no tiene PIN).
        if (user.usesApp == 0L) return if (final) registerPinFailure(key) else PinResult.Wrong(5)
        // Desactivado (Bajas, 67): con su PIN correcto tampoco entra (se mira la copia más nueva del usuario).
        val fresh = db.appUserQueries.selectById(user.id).executeAsOneOrNull() ?: user
        if (fresh.active != 1L) return PinResult.Wrong(5)
        pinLockedUntil(key).takeIf { it > 0 }?.let { return PinResult.Locked(it) }
        if (checkPin(user, pin)) {
            metaPut(failKey(key), "0:0")
            if (Crypto.isLegacyPin(user.pinHash)) scope.launch {
                runCatching { run(Op.SaveUser(user.id, user.name, Crypto.pinHash(pin), user.role, user.active == 1L)) }
            }
            return PinResult.Ok
        }
        return if (final) registerPinFailure(key) else PinResult.Wrong(5)
    }

    /** Autorización de un administrador (descuentos grandes, precios bajo costo, anulaciones viejas). Devuelve su nombre. */
    fun authorizeAdmin(pin: String): Pair<PinResult, String?> {
        pinLockedUntil("admin").takeIf { it > 0 }?.let { return PinResult.Locked(it) to null }
        val admin = users.value.firstOrNull { Hr.canEnter(it) && it.role == Roles.ADMIN && checkPin(it, pin) }
        if (admin != null) { metaPut(failKey("admin"), "0:0"); return PinResult.Ok to admin.name }
        return registerPinFailure("admin") to null
    }

    /**
     * Igual que [authorizeAdmin], pero si este equipo no tiene el PIN de los administradores (celular personal de un
     * empleado) se revisa en la nube.
     */
    suspend fun authorizeAdminAnywhere(pin: String): Pair<PinResult, String?> {
        val local = authorizeAdmin(pin)
        if (local.first is PinResult.Ok || local.first is PinResult.Locked) return local
        val cloud = remote as? com.vitrinapos.net.CloudClient ?: return local
        val admins = users.value.filter { Hr.canEnter(it) && it.role == Roles.ADMIN && it.pinHash.isBlank() }
        for (a in admins) if (cloud.checkPinOnline(a.id, pin)) { metaPut(failKey("admin"), "0:0"); return PinResult.Ok to a.name }
        return local
    }

    /**
     * El PIN de alguien que tiene el permiso [p] (un encargado; los administradores lo tienen todo). Si en este equipo no
     * está, se revisa el de los administradores como en [authorizeAdminAnywhere] (también en la nube).
     */
    suspend fun authorizeFor(pin: String, p: Permission): Pair<PinResult, String?> {
        pinLockedUntil("admin").takeIf { it > 0 }?.let { return PinResult.Locked(it) to null }
        val who = users.value.firstOrNull { Hr.canEnter(it) && can(it.role, p, it.permissions) && checkPin(it, pin) }
        if (who != null) { metaPut(failKey("admin"), "0:0"); return PinResult.Ok to who.name }
        return authorizeAdminAnywhere(pin)
    }

    // ================= Vender y cobrar en caja =================

    /** Lo apartado de un producto en la sucursal: los pedidos abiertos que no han vencido (menos el pedido [except]). */
    fun reservedAt(productId: Long, branch: Long, except: Long? = null, now: Long = Time.now()): Double =
        db.saleOrderQueries.open().executeAsList()
            .filter { it.reserve == 1L && it.branchId == branch && it.id != except && (it.expiresAt ?: Long.MAX_VALUE) > now }
            .sumOf { o -> Orders.items(o).filter { it.productId == productId && it.trackStock }.sumOf { it.units } }

    /** Lo apartado de cada producto en una sucursal (para mostrar "disponible" al vender). */
    fun reservedMap(list: List<SaleOrder>, branch: Long, except: Long? = null, now: Long = Time.now()): Map<Long, Double> {
        val out = HashMap<Long, Double>()
        list.filter { it.status == OrderStatus.OPEN && it.reserve == 1L && it.branchId == branch && it.id != except && (it.expiresAt ?: Long.MAX_VALUE) > now }
            .forEach { o -> Orders.items(o).filter { it.productId != null && it.trackStock }.forEach { l -> out[l.productId!!] = (out[l.productId] ?: 0.0) + l.units } }
        return out
    }

    /** Número del próximo pedido hecho sin conexión en este equipo ("P-K7-03"). Cuenta por día y no se repite. */
    private fun nextOfflineOrderNumber(at: Long): String {
        val day = Orders.day(at)
        val (d, n) = (metaGet("orderSeq")?.split(':')?.takeIf { it.size == 2 } ?: listOf("", "0"))
        val next = (if (d == day) n.toLongOrNull() ?: 0 else 0) + 1
        db.syncQueries.metaPut("orderSeq", "$day:$next")
        return Orders.offline(deviceId, next)
    }

    private fun createOrderLocal(op: Op.CreateOrder, now: Long): Long {
        if (op.uid.isBlank()) throw RuleException("El pedido no tiene identificador")
        // Ya llegó (la caja lo creó desde el QR, o es un reenvío): es el mismo pedido.
        db.saleOrderQueries.byUid(op.uid).executeAsOneOrNull()?.let { return it.id }
        if (op.lines.isEmpty()) throw RuleException("El pedido no tiene artículos")
        op.lines.forEach { l ->
            if (l.qty <= 0) throw RuleException("${l.name}: la cantidad debe ser mayor que cero")
            if (l.price < 0) throw RuleException("${l.name}: el precio no puede ser negativo")
        }
        if (db.branchQueries.selectById(opBranch).executeAsOneOrNull()?.warehouse == 1L)
            throw RuleException("Este equipo está en un almacén: los almacenes no venden. Cámbialo a una sucursal en Trabajo en red.")
        val s = currentSettings()
        // Hecho sin conexión o leído del QR: la hora del equipo (no del futuro ni de hace días).
        val created = if (op.createdAt > 0) deviceTime(op.createdAt, now) else now
        val day = Orders.day(created)
        val authority = role != NetRole.CLIENT && role != NetRole.CLOUD
        var seq = 0L
        var number = op.number.trim().take(12)
        if (number.isBlank()) {
            if (authority) { seq = db.saleOrderQueries.maxSeq(day).executeAsOne() + 1; number = Orders.online(seq) }
            else number = nextOfflineOrderNumber(created)
        } else if (db.saleOrderQueries.numberTaken(day, number).executeAsOne() > 0) {
            // Dos equipos sin conexión con el mismo código (muy raro): el segundo lleva una letra más para no confundirlos.
            number = ('B'..'Z').map { "$number$it" }.first { db.saleOrderQueries.numberTaken(day, it).executeAsOne() == 0L }
        }
        // Apartar: no se aparta lo que ya está apartado en otro pedido. Lo hecho sin conexión (con su número ya impreso) no se rechaza.
        if (s.orderReserve && !op.allowNoStock && op.number.isBlank()) {
            op.lines.filter { it.productId != null && it.trackStock }.groupBy { it.productId!! }.forEach { (pid, ls) ->
                val p = db.productQueries.selectById(pid).executeAsOneOrNull() ?: return@forEach
                if (p.trackStock != 1L) return@forEach
                val want = ls.sumOf { it.units }
                val held = reservedAt(pid, opBranch, now = now)
                val free = stockAt(pid) - held
                if (want > free + 1e-9) throw RuleException(
                    if (held > 0) "${p.name}: solo hay ${free.coerceAtLeast(0.0).fmtQty()} disponibles (${held.fmtQty()} apartados en otros pedidos)"
                    else if (free <= 0) "${p.name}: no hay existencias en esta sucursal" else "${p.name}: solo quedan ${free.fmtQty()}",
                )
            }
        }
        val discount = op.discount.coerceAtLeast(0)
        val total = totalsFor(op.lines, discount, s).total
        val clientName = op.clientName.trim().ifBlank { Orders.WALK_IN }.take(80)
        // El nombre para llamarlo: el que escribió el vendedor o, si no vino (equipo viejo), el del cliente.
        val callName = op.callName.replace('\n', ' ').trim().take(Orders.CALL_NAME_MAX).ifBlank { Orders.defaultCallName(clientName) }
        // Áreas: el pedido toma el área de sus productos (cada línea con la suya: la caja de un área ve sus pedidos).
        val oa = lineAreas(op.lines, op.deviceId, s)
        val items = op.lines.mapIndexed { i, l -> if (l.areaId == null && oa[i] != null) l.copy(areaId = oa[i]) else l }
        db.saleOrderQueries.insert(
            op.uid.take(40), number, day, seq, op.clientId, clientName, op.clientDoc.trim().take(20),
            op.note.trim().take(200), op.ecfType.toLong(), Orders.encodeItems(items), total, discount, if (s.orderReserve) 1 else 0,
            Orders.expiresAt(created, s.orderExpiry), op.sellerId, op.sellerName.trim().take(60), op.deviceId, op.quoteId, op.source, opBranch, created, now, callName,
        )
        val id = db.saleOrderQueries.lastId().executeAsOne()
        Areas.saleArea(oa)?.let { db.areaQueries.setOrderArea(it, id) }
        // Llamar el pedido en la TV apenas se envía (si así se configuró). El principal de la red del local no tiene TV
        // (la pantalla es de la nube): ahí no se llama.
        if (s.orderTvCall && authority && role != NetRole.SERVER) db.saleOrderQueries.setCalled(now, "", now, id)
        return id
    }

    private fun voidOrderLocal(op: Op.VoidOrder, now: Long) {
        val o = db.saleOrderQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese pedido no existe")
        when (o.status) {
            OrderStatus.VOID -> return
            OrderStatus.PAID, OrderStatus.DELIVERED -> throw RuleException("El pedido ${o.number} ya se cobró: anula la venta en Ventas")
        }
        db.saleOrderQueries.setVoided(op.reason.trim().take(120), now, op.user.take(60), now, o.id)
    }

    /**
     * Se anuló la venta de un pedido cobrado: el pedido queda "Anulado (se anuló su venta)" con la fecha y quién, y sale de
     * "Por entregar" (lo de despacho ya no se entrega). Una devolución (aunque sea de todo) no lo cambia.
     */
    private fun orderSaleVoided(sale: Sale, user: String, now: Long) {
        val o = (sale.orderId?.let { db.saleOrderQueries.byId(it).executeAsOneOrNull() } ?: db.saleOrderQueries.bySale(sale.id).executeAsOneOrNull()) ?: return
        // Un pedido que se cobró con otra venta (no debería pasar) no se toca.
        if (o.saleId != null && o.saleId != sale.id) return
        if (o.status != OrderStatus.PAID && o.status != OrderStatus.DELIVERED) return
        db.saleOrderQueries.setVoided(Orders.SALE_VOIDED, now, user.take(60), now, o.id)
        // La venta pudo llegar sin el pedido puesto (cobrada sin conexión): que quede para el reporte.
        if (o.saleId == null) db.saleOrderQueries.setPaid(OrderStatus.VOID, sale.id, sale.number, o.cashierName, o.paidAt ?: sale.createdAt, now, o.id)
    }

    /** Anota este equipo en "¿Qué hace cada equipo?" si no está (nunca cambia el papel de uno que ya está). */
    private fun registerStationLocal(st: OrderStation): Boolean {
        val id = st.id.trim()
        if (id.isEmpty()) throw RuleException("El equipo no tiene identificador")
        val list = Orders.stations(currentSettings())
        if (list.any { it.id == id }) return false
        val clean = st.copy(id = id.take(80), name = st.name.trim().ifBlank { "Equipo" }.take(40), kind = st.kind.trim().take(20))
        db.settingQueries.upsert("orderStations", Orders.encodeStations(list + clean))
        return true
    }

    private fun deliverOrderLocal(op: Op.DeliverOrder, now: Long) {
        val o = db.saleOrderQueries.byId(op.id).executeAsOneOrNull() ?: throw RuleException("Ese pedido no existe")
        when (o.status) {
            OrderStatus.DELIVERED -> return
            OrderStatus.PAID -> db.saleOrderQueries.setDelivered(now, op.user.take(60), now, o.id)
            OrderStatus.VOID -> throw RuleException("El pedido ${o.number} está ${OrderStatus.label(o).lowercase()}: no se entrega")
            else -> throw RuleException("El pedido ${o.number} no se ha cobrado: el cliente tiene que pasar por la caja")
        }
    }

    /** Vencen los pedidos abiertos que pasaron su hora: se liberan y queda en la actividad. Devuelve cuántos. */
    private fun expireOrdersLocal(before: Long, now: Long, actor: String, device: String): Int {
        val due = db.saleOrderQueries.due(before).executeAsList()
        val sym = currentSettings().currencySymbol
        for (o in due) {
            db.saleOrderQueries.setStatus(OrderStatus.EXPIRED, "Venció sin cobrarse", now, o.id)
            db.auditQueries.insert("Venció el pedido ${o.number}", listOf(Orders.callName(o.callName, o.clientName).ifBlank { o.clientName }, Money.format(o.total, sym), "vendedor ${o.sellerName}".takeIf { o.sellerName.isNotBlank() })
                .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ").take(400), actor, device, now)
        }
        return due.size
    }

    /** Revisa la regla "La caja puede cambiar precios" al cobrar un pedido. */
    private fun checkOrderPrices(op: Op.RecordSale, o: SaleOrder) {
        val rule = currentSettings().orderPrices
        if (rule == Orders.PRICES_YES) return
        val asked = Orders.items(o)
        val changed = op.lines.any { l ->
            val same = asked.filter { it.productId == l.productId && it.packQty == l.packQty && it.name == l.name }
            same.isNotEmpty() && same.none { it.price == l.price }
        }
        if (!changed) return
        if (rule == Orders.PRICES_NO) throw RuleException("La caja no puede cambiar los precios del pedido ${o.number} (Configuración → Cobrar en caja)")
        if (op.priceAuthBy.isBlank()) throw RuleException("Para cambiar precios del pedido ${o.number} hace falta el PIN de un administrador")
    }

    /** Antes de guardar la venta de un pedido: que se pueda cobrar. Devuelve el pedido (null si no es de un pedido). */
    private fun orderForSale(op: Op.RecordSale): SaleOrder? {
        val id = op.orderId ?: return null
        val o = db.saleOrderQueries.byId(id).executeAsOneOrNull()
        if (op.offline) return o
        if (o == null) throw RuleException("Ese pedido no existe")
        when (o.status) {
            OrderStatus.PAID, OrderStatus.DELIVERED -> throw RuleException("El pedido ${o.number} ya se cobró")
            OrderStatus.VOID -> throw RuleException("El pedido ${o.number} está anulado")
        }
        checkOrderPrices(op, o)
        return o
    }

    /** Después de guardar la venta del pedido: la venta queda a nombre del vendedor y el pedido, cobrado. */
    private fun orderPaid(op: Op.RecordSale, o: SaleOrder, saleId: Long, number: Long) {
        db.saleQueries.setSeller(o.sellerId, o.sellerName, o.id, saleId)
        if (o.status != OrderStatus.OPEN && o.status != OrderStatus.EXPIRED) return
        val dispatch = currentSettings().orderDispatch
        db.saleOrderQueries.setPaid(if (dispatch) OrderStatus.PAID else OrderStatus.DELIVERED, saleId, number, op.userName.take(60), op.createdAt, op.createdAt, o.id)
        if (!dispatch) db.saleOrderQueries.setDelivered(op.createdAt, "", op.createdAt, o.id)
    }

    /** Pedidos por cobrar (en vivo: llegan solos de los otros equipos). */
    val openOrders: StateFlow<List<SaleOrder>> = screenList {
        db.saleOrderQueries.open().asFlow().mapToList(io).stateIn(scope, SharingStarted.Eagerly, db.saleOrderQueries.open().executeAsList())
    }

    /** Pagados que faltan por entregar (despacho). */
    fun toDeliverFlow() = db.saleOrderQueries.toDeliver().asFlow().mapToList(io)

    suspend fun orderById(id: Long): SaleOrder? = withContext(io) { db.saleOrderQueries.byId(id).executeAsOneOrNull() }
    suspend fun orderByUid(uid: String): SaleOrder? = withContext(io) { db.saleOrderQueries.byUid(uid).executeAsOneOrNull() }
    fun orderFlow(id: Long) = db.saleOrderQueries.byId(id).asFlow().mapToOneOrNull(io)

    /** El pedido de un número escrito o escaneado ("P-0157", "P0157", "157"). */
    suspend fun orderByCode(text: String): SaleOrder? = withContext(io) {
        Orders.normalize(text)?.let { db.saleOrderQueries.byNumber(it).executeAsOneOrNull() }
    }

    /**
     * Envía el carrito a la caja. Devuelve el id del pedido (provisional si se hizo sin conexión). [callName]: "¿A nombre
     * de quién?" (vacío = el nombre del cliente); es obligatorio: sin cliente, el vendedor tiene que escribirlo.
     */
    suspend fun createOrder(
        uid: String, lines: List<CartLine>, client: Client?, note: String, ecfType: Int = 0, quoteId: Long? = null, allowNoStock: Boolean = false, discount: Long = 0,
        callName: String = "",
    ): Long {
        val name = callName.trim().ifBlank { Orders.defaultCallName(client?.name) }
        if (name.isBlank()) throw RuleException(Orders.CALL_NAME_MISSING)
        val u = currentUser.value
        return run(Op.CreateOrder(uid, lines, client?.id, client?.name ?: Orders.WALK_IN, client?.docId.orEmpty(), note, ecfType, quoteId,
            u?.id, u?.name ?: "", deviceId, Time.now(), allowNoStock = allowNoStock, discount = discount, callName = name.take(Orders.CALL_NAME_MAX))).asId()
    }

    /**
     * La caja leyó el QR del papelito: crea el pedido aquí (o abre el que ya está, si ya llegó). Los productos se toman del
     * catálogo de este equipo con el precio del papelito.
     */
    suspend fun orderFromQr(q: Orders.QrOrder): Long {
        db.saleOrderQueries.byUid(q.uid).executeAsOneOrNull()?.let { return it.id }
        val lines = withContext(io) {
            q.lines.map { l ->
                val p = (l.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
                    ?: l.code.takeIf { it.isNotBlank() }?.let { db.productQueries.selectByCode(it).executeAsOneOrNull() })
                    ?: throw RuleException("El papelito tiene un producto que este equipo no conoce. Búscalo por su número cuando vuelva la conexión.")
                val pack = if (l.packQty != 1.0) Packs.presentations(p).firstOrNull { it.qty == l.packQty } else null
                (if (pack != null) CartLine.ofPack(p, pack, l.qty, currentSettings().currencySymbol) else CartLine.of(p, l.qty)).copy(price = l.price)
            }
        }
        val client = q.clientId?.let { clientById(it) }
        return run(Op.CreateOrder(q.uid, lines, client?.id ?: q.clientId, client?.name ?: q.clientName, client?.docId.orEmpty(), q.note, q.ecfType, null,
            q.sellerId, q.sellerName, deviceId, q.createdAt, number = q.number, source = Orders.SOURCE_QR, callName = q.callName)).asId()
    }

    suspend fun voidOrder(id: Long, reason: String) { run(Op.VoidOrder(id, reason, userName)) }

    /** Anota este equipo en "¿Qué hace cada equipo?" (solo si no está). Devuelve true si lo agregó. */
    suspend fun registerStation(st: OrderStation): Boolean = run(Op.RegisterStation(st)).jsonPrimitive.booleanOrNull ?: false
    suspend fun deliverOrder(id: Long) { run(Op.DeliverOrder(id, userName)) }
    suspend fun callOrder(id: Long, station: String) { run(Op.CallOrder(id, station, userName)) }

    /** En la nube o en el principal (o un equipo solo): vence los pedidos que ya pasaron su hora. Devuelve cuántos. */
    fun expireOrdersDue(now: Long = Time.now()): Int {
        if (role == NetRole.CLIENT || role == NetRole.CLOUD) return 0
        if (db.saleOrderQueries.due(now).executeAsList().isEmpty()) return 0
        return applyLocal(Op.ExpireOrders(now), "Sistema", "Sistema").jsonPrimitive.content.toIntOrNull() ?: 0
    }

    /** Reporte de los pedidos de un período: cobrados, vencidos, anulados, espera promedio y ventas por vendedor. */
    data class OrderReport(
        val made: Int, val paid: Int, val expired: Int, val voided: Int, val open: Int, val avgWaitMin: Int,
        /** Vendedor → (pedidos cobrados, monto). */
        val bySeller: List<Triple<String, Int, Long>>,
        /** Cobrados cuya venta se anuló después (cuentan en [voided], no en [paid]): para verlos con su fecha y quién. */
        val saleVoided: List<SaleOrder> = emptyList(),
    )

    suspend fun orderReport(from: Long, to: Long, branch: Long? = null): OrderReport = withContext(io) {
        val all = db.saleOrderQueries.between(from, to).executeAsList().filter { branch == null || it.branchId == branch }
        val paid = all.filter { it.status == OrderStatus.PAID || it.status == OrderStatus.DELIVERED }
        val waits = paid.mapNotNull { o -> o.paidAt?.let { (it - o.createdAt).coerceAtLeast(0) } }
        OrderReport(
            all.size, paid.size, all.count { it.status == OrderStatus.EXPIRED }, all.count { it.status == OrderStatus.VOID }, all.count { it.status == OrderStatus.OPEN },
            if (waits.isEmpty()) 0 else (waits.average() / 60_000).roundToLong().toInt(),
            paid.groupBy { it.sellerName.ifBlank { "Sin vendedor" } }.map { (n, l) -> Triple(n, l.size, l.sumOf { it.total }) }.sortedByDescending { it.third },
            all.filter { OrderStatus.saleVoided(it) }.sortedByDescending { it.voidedAt ?: it.updatedAt },
        )
    }

    // ================= Respaldo =================

    /** Pasa los cambios pendientes al archivo principal antes de copiarlo. */
    fun checkpoint() {
        runCatching {
            driver.executeQuery(null, "PRAGMA wal_checkpoint(TRUNCATE)", { QueryResult.Value(Unit) }, 0)
        }
    }
}
