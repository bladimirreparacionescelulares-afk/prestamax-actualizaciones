package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Una línea de una venta en espera: la del carrito tal cual y el precio que tenía en el catálogo al ponerla en espera.
 * Si [line] tiene otro precio, lo cambiaron a mano y al retomarla no se toca.
 */
@Serializable
data class HeldLine(val line: CartLine, val catalogPrice: Long? = null)

/**
 * Ventas en espera: un carrito guardado en este equipo para atender al siguiente cliente (el que no se decide, el que
 * fue a buscar dinero, la mesa 2). Guarda todo lo que la venta necesita; no aparta mercancía y no se envía a la nube.
 * No se guardan los pagos ya aplicados (tarjetas de regalo, depósitos): se vuelven a poner al cobrar.
 */
@Serializable
data class HeldSale(
    val id: String,
    val name: String,
    val heldAt: Long,
    /** Quién la puso en espera (las ventas en espera son del equipo, no del usuario). */
    val userId: Long? = null,
    val userName: String = "",
    val lines: List<HeldLine> = emptyList(),
    val clientId: Long? = null,
    val clientName: String = "",
    val discount: Long = 0,
    val quoteId: Long? = null,
    /** El pedido de "Cobrar en caja" que se estaba cobrando. */
    val orderId: Long? = null,
    /** El comprobante elegido (31, 32…). */
    val ecfType: Int? = null,
    val note: String = "",
    /** "¿A nombre de quién?" si lo escribieron (null = el del cliente). */
    val callName: String? = null,
    val priceAuth: String = "",
    val payMethod: String? = null,
    val pays: List<PayPart> = emptyList(),
    val washId: Long? = null,
    val washPlan: WashPlanSale? = null,
    val insurance: SaleInsurance? = null,
    val rx: ControlledRx? = null,
    /** Venta al por mayor (85): toda la venta por mayor y quién lo dejó (el cliente, el encargado o su permiso). */
    val wholesale: Boolean = false,
    val wholesaleBy: String = "",
) {
    val cart: List<CartLine> get() = lines.map { it.line }
    /** Cuántos productos lleva (líneas: 2 leches y 1 pan son 2 productos). */
    val count: Int get() = lines.size
}

/** Un precio que cambió mientras la venta esperaba: la línea [index] del carrito retomado. */
data class HeldPriceChange(val index: Int, val productId: Long, val name: String, val old: Long, val new: Long)

/** Lo que queda al retomar: las líneas (con el precio nuevo), lo que cambió y lo que ya no se vende. */
data class Resumed(val lines: List<CartLine>, val changes: List<HeldPriceChange>, val missing: List<String>)

object HeldSales {
    /** Donde se guardan en este equipo (la tabla meta de la base local, que no se sincroniza). */
    const val KEY = "held.sales"
    /** Desde cuánto tiempo sale en amarillo. */
    const val STALE_MS = 30 * 60_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(HeldSale.serializer())

    fun encode(sales: List<HeldSale>): String = if (sales.isEmpty()) "" else json.encodeToString(list, sales)

    fun decode(raw: String?): List<HeldSale> =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(list, it) }.getOrNull() } ?: emptyList()

    /** Artículos de unas líneas: lo pesado (o con decimales) cuenta como uno, no por sus libras. */
    fun itemCount(lines: List<CartLine>): Double = lines.sumOf { if (it.scale.isNotBlank() || it.qty % 1.0 != 0.0) 1.0 else it.qty }

    /** El nombre cuando no se escribe ninguno: "Venta N", con N = las que hay + 1 (sin repetir uno que ya está). */
    fun nextName(held: List<HeldSale>): String {
        val used = held.map { it.name.trim().lowercase() }.toSet()
        var n = held.size + 1
        while ("venta $n" in used) n++
        return "Venta $n"
    }

    /**
     * El precio de catálogo de una línea: el del producto, o el de su presentación u oferta. Null si no se puede comparar
     * (etiqueta de báscula, tarjeta de regalo, sin producto o la presentación ya no existe).
     */
    fun catalogPrice(line: CartLine, p: Product?): Long? {
        if (p == null || line.productId != p.id || line.giftCode.isNotEmpty() || line.scale.isNotEmpty()) return null
        // Servicio con precio y costo al vender: el precio se escribió al venderlo (no se compara con la ficha).
        if (p.asksPrice || line.detail.isNotEmpty()) return null
        if (line.packQty == 1.0 && !line.deal) return p.sellPrice
        val k = Packs.forLine(p, line.name) ?: Packs.of(p).filter { it.qty == line.packQty }.let { same -> same.singleOrNull() ?: same.firstOrNull { it.deal == line.deal } }
        return k?.price
    }

    fun lineOf(line: CartLine, p: Product?) = HeldLine(line, catalogPrice(line, p))

    /**
     * Lo que pasa al retomar con el catálogo de ahora: se quitan las líneas de productos borrados o desactivados y, si un
     * precio cambió (y no lo habían cambiado a mano), la línea toma el nuevo. [changes] dice cuáles para poder volver al
     * de antes.
     */
    fun resume(sale: HeldSale, products: List<Product>): Resumed {
        val byId = products.associateBy { it.id }
        val lines = ArrayList<CartLine>()
        val changes = ArrayList<HeldPriceChange>()
        val missing = ArrayList<String>()
        for (h in sale.lines) {
            val pid = h.line.productId
            val p = pid?.let { byId[it] }
            if (pid != null && (p == null || p.active != 1L)) { missing += h.line.name; continue }
            val now = catalogPrice(h.line, p)
            val edited = h.catalogPrice == null || h.line.price != h.catalogPrice
            if (p != null && !edited && now != null && now != h.line.price) {
                changes += HeldPriceChange(lines.size, p.id, h.line.name, h.line.price, now)
                lines += h.line.copy(price = now)
            } else lines += h.line
        }
        return Resumed(lines, changes, missing)
    }

    /** Minutos que lleva en espera. */
    fun minutes(sale: HeldSale, now: Long): Long = ((now - sale.heldAt) / 60_000L).coerceAtLeast(0)

    fun stale(sale: HeldSale, now: Long): Boolean = now - sale.heldAt >= STALE_MS

    /** "4 min", "1 h 5 min". */
    fun ageText(sale: HeldSale, now: Long): String {
        val m = minutes(sale, now)
        return if (m < 60) "$m min" else "${m / 60} h" + if (m % 60 > 0) " ${m % 60} min" else ""
    }

    /** "3 productos", "1 producto". */
    fun countText(n: Int): String = "$n " + if (n == 1) "producto" else "productos"

    /** "Se quitó Arroz: ya no está a la venta" (los productos borrados o desactivados mientras esperaba). */
    fun missingText(names: List<String>): String =
        if (names.size == 1) "Se quitó ${names[0]}: ya no está a la venta" else "Se quitaron ${names.joinToString(", ")}: ya no están a la venta"

    /** "1 precio cambió mientras esperaba:" / "2 precios cambiaron mientras esperaba:". */
    fun changesTitle(n: Int): String = if (n == 1) "1 precio cambió mientras esperaba:" else "$n precios cambiaron mientras esperaba:"
}
