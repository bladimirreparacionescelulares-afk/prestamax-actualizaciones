package com.vitrinapos.data

import com.vitrinapos.db.AppUser
import com.vitrinapos.db.Area
import com.vitrinapos.db.Category
import com.vitrinapos.db.Product
import com.vitrinapos.db.Sale
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** El área que usa cada equipo (Configuración → Áreas del negocio). [areas] vacío = todas las áreas. */
@Serializable
data class AreaDevice(
    val id: String,
    val name: String,
    /** "Computadora", "Celular" o "Tableta" (es solo para reconocerlo). */
    val kind: String = "",
    val areas: List<Long> = emptyList(),
)

/**
 * Áreas dentro de un mismo negocio: una sola cuenta, un solo plan y un solo RNC, dividido en partes (el colmado y la
 * ferretería de un mismo local), cada una con sus productos, cajas, cierres, ganancias y reportes, sin mezclar.
 *
 * - **Producto**: su área ([Product.areaId]); si no tiene, la de su categoría; si tampoco, la de "Productos sin área van a"
 *   ([AppSettings.areaDefault]). Así nada queda fuera de los reportes.
 * - **Venta**: cada línea guarda el área del producto al venderlo (saleItem.areaId): si después mueven el producto, los
 *   reportes de antes no cambian. Una venta puede llevar productos de dos áreas: cada línea cuenta en la suya y la venta
 *   queda como "de varias áreas" ([MIXED]); el descuento y el ITBIS se reparten según lo que vale cada parte.
 * - **Equipo**: la lista de áreas que usa ([AreaDevice]); la caja de un área hace los cierres de esa área.
 * - **Empleado**: las áreas que ve (appUser.areas, vacío = todas). El administrador ve todo.
 * - **Existencias**: son las mismas (es el mismo local): solo se filtra la vista y el valor por área.
 * - **Factura electrónica**: sin cambios (el mismo RNC y la misma numeración para todas las áreas).
 */
object Areas {
    /** La venta (o el pedido) lleva productos de varias áreas. */
    const val MIXED = 0L

    /** Colores para elegir (el primero, naranja del colmado; el segundo, azul de la ferretería…). */
    val palette = listOf(0xFFE0612FL, 0xFF2563C9L, 0xFF0E7C66L, 0xFF7A4FD1L, 0xFFC0336BL, 0xFFB86E00L, 0xFF0B7F95L, 0xFF4F8A2BL)

    /** Íconos para elegir (la app dibuja cada uno). */
    val icons = listOf("cart", "tools", "food", "drink", "clothes", "pharmacy", "phone", "home", "beauty", "pets", "gift", "store")

    /** El ícono que mejor le va a un nombre ("Ferretería" → herramientas). */
    fun iconFor(name: String): String {
        val n = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        return when {
            listOf("ferre", "herramient", "construc", "pintur", "electric", "plomer").any { it in n } -> "tools"
            listOf("colmado", "super", "mercado", "abarrot", "bodega", "minimarket").any { it in n } -> "cart"
            listOf("cafe", "comida", "cocina", "restaur", "panad", "repost", "pica").any { it in n } -> "food"
            listOf("bebida", "licor", "bar", "drink").any { it in n } -> "drink"
            listOf("ropa", "calzado", "zapat", "boutique", "tienda de ropa").any { it in n } -> "clothes"
            listOf("farmac", "botica", "medic").any { it in n } -> "pharmacy"
            listOf("celul", "telefon", "accesor", "tecno", "electron").any { it in n } -> "phone"
            listOf("belleza", "salon", "cosmet", "peluq", "unas").any { it in n } -> "beauty"
            listOf("mascot", "veterin", "pet").any { it in n } -> "pets"
            listOf("regalo", "juguet", "papeler", "libre").any { it in n } -> "gift"
            listOf("hogar", "casa", "mueble").any { it in n } -> "home"
            else -> "store"
        }
    }

    /** Lo que un equipo principal de la red del local con una versión de antes de las áreas no entiende. */
    fun needsNewPrincipal(op: Op) = op is Op.SaveArea || op is Op.SetProductsArea || op is Op.SetCategoryArea || op is Op.SetDeviceAreas ||
        op is Op.RegisterAreaDevice || op is Op.SetUserAreas

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar las áreas del negocio"

    // ---------- Equipos ----------

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val deviceList = ListSerializer(AreaDevice.serializer())

    fun devices(s: AppSettings): List<AreaDevice> = runCatching { json.decodeFromString(deviceList, s.areaDevices) }.getOrDefault(emptyList())
    fun encodeDevices(l: List<AreaDevice>): String = json.encodeToString(deviceList, l)

    /** Las áreas que usa el equipo (vacío = todas). Un equipo que no está en la lista usa todas. */
    fun deviceAreas(s: AppSettings, deviceId: String): List<Long> =
        devices(s).firstOrNull { it.id == deviceId }?.areas.orEmpty().distinct()

    /** El nombre con que se anotó el equipo ("Caja 2"), o vacío. */
    fun deviceName(s: AppSettings, deviceId: String): String = devices(s).firstOrNull { it.id == deviceId }?.name.orEmpty()

    // ---------- Empleados ----------

    /** Las áreas del empleado (vacío = todas). */
    fun userAreas(u: AppUser?): List<Long> = u?.areas.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.distinct()

    fun encodeUser(areas: List<Long>): String = areas.distinct().sorted().joinToString(",")

    /**
     * Las áreas que se ven en este equipo con este usuario. null = todas (áreas apagadas, o el equipo y el empleado usan
     * todas). Con "Cada empleado ve solo su área", un empleado que no es administrador ve las suyas. Si el equipo y el
     * empleado no tienen ninguna en común, la lista queda vacía (no ve productos en este equipo).
     */
    fun visible(s: AppSettings, deviceId: String, user: AppUser?): List<Long>? {
        if (!s.areasOn) return null
        val dev = deviceAreas(s, deviceId)
        val usr = if (s.areaUserOnly && user != null && user.role != Roles.ADMIN) userAreas(user) else emptyList()
        return when {
            dev.isEmpty() && usr.isEmpty() -> null
            dev.isEmpty() -> usr
            usr.isEmpty() -> dev
            else -> dev.filter { it in usr }
        }
    }

    // ---------- Productos ----------

    /** El área de "Productos sin área van a" (o la primera activa). */
    fun fallback(s: AppSettings, areas: List<Area>): Long? {
        val active = areas.filter { it.active == 1L }
        return active.firstOrNull { it.id == s.areaDefault }?.id ?: active.firstOrNull()?.id
    }

    /** El área de un producto: la suya, la de su categoría o la de "Productos sin área van a". */
    fun of(p: Product?, categories: List<Category>, s: AppSettings, areas: List<Area>): Long? =
        p?.areaId?.takeIf { id -> areas.any { it.id == id } }
            ?: p?.categoryId?.let { c -> categories.firstOrNull { it.id == c }?.areaId }?.takeIf { id -> areas.any { it.id == id } }
            ?: fallback(s, areas)

    /** El área de una línea ya guardada (las de antes de las áreas, a la de "Productos sin área van a"). */
    fun ofLine(lineArea: Long?, s: AppSettings, areas: List<Area>): Long? =
        lineArea?.takeIf { id -> areas.any { it.id == id } } ?: fallback(s, areas)

    /** El área de la venta según sus líneas: una sola, [MIXED] si son varias, null si ninguna lleva área. */
    fun saleArea(lineAreas: Collection<Long?>): Long? {
        val d = lineAreas.filterNotNull().distinct()
        return when (d.size) { 0 -> null; 1 -> d.first(); else -> MIXED }
    }

    /** El nombre del área en el ticket: "Ferretería", o "Colmado y Ferretería" si la venta lleva de las dos. */
    fun ticketLabel(areas: List<Area>, lineAreas: Collection<Long?>): String {
        val ids = lineAreas.filterNotNull().distinct()
        val names = areas.filter { it.id in ids }.sortedBy { it.sort }.map { it.name }
        return when (names.size) {
            0 -> ""
            1 -> names.first()
            else -> names.dropLast(1).joinToString(", ") + " y " + names.last()
        }
    }

    /** "Colmado", "Colmado y Ferretería" o "Todas las áreas" (para un equipo o un empleado). */
    fun listLabel(areas: List<Area>, ids: List<Long>, all: String = "Todas"): String {
        if (ids.isEmpty()) return if (all == "Todas" && areas.count { it.active == 1L } == 2) "Las dos" else all
        val names = areas.filter { it.id in ids }.sortedBy { it.sort }.map { it.name }
        if (names.isEmpty()) return all
        if (names.size == areas.count { it.active == 1L } && names.size > 1) return if (names.size == 2) "Las dos" else all
        return if (names.size == 1) names.first() else names.dropLast(1).joinToString(", ") + " y " + names.last()
    }

    /** El aviso cuando una caja de un área escanea un producto de otra: "Este producto es de Ferretería: se cobra en la Caja 2". */
    fun otherAreaText(s: AppSettings, areas: List<Area>, productArea: Long, exceptDevice: String = ""): String {
        val name = areas.firstOrNull { it.id == productArea }?.name ?: "otra área"
        // "la Caja 2"; otros nombres van tal cual ("el Celular de Ana" sonaría raro si el nombre no lo dice).
        fun named(n: String) = if (n.startsWith("caja", ignoreCase = true)) "la $n" else n
        val where = devices(s).filter { it.id != exceptDevice && productArea in it.areas && it.name.isNotBlank() }.map { named(it.name) }
        val place = when (where.size) {
            0 -> ""
            1 -> ": se cobra en ${where.first()}"
            else -> ": se cobra en ${where.dropLast(1).joinToString(", ")} o ${where.last()}"
        }
        return "Este producto es de $name$place"
    }

    // ---------- Cobrar en caja ----------

    /**
     * Los pedidos que ve la caja: con [visible] null (las dos áreas), todos; si es de un área, los que tienen algo de esa
     * área (un pedido de las dos áreas lo ven las dos cajas). Los de antes de las áreas, todas.
     */
    fun ordersFor(orders: List<com.vitrinapos.db.SaleOrder>, visible: List<Long>?): List<com.vitrinapos.db.SaleOrder> {
        if (visible == null) return orders
        return orders.filter { o ->
            when (val a = o.areaId) {
                null -> true
                MIXED -> Orders.items(o).any { it.areaId == null || it.areaId in visible }
                else -> a in visible
            }
        }
    }

    // ---------- Reportes ----------

    /** Lo de una venta que es de un área: la parte de lo vendido ([share], de 0 a 1) y el costo de sus líneas. */
    data class Part(val share: Double, val cost: Long)

    /**
     * Reparte una venta entre sus áreas según lo que vale cada línea ([gross] = cantidad × precio). El costo de cada área
     * es el de sus líneas. Una venta sin líneas (o de valor cero) es toda de [whole].
     */
    fun split(gross: Map<Long?, Pair<Double, Double>>, whole: Long?): Map<Long?, Part> {
        val total = gross.values.sumOf { it.first }
        if (gross.isEmpty() || total <= 0.0) return mapOf(whole to Part(1.0, gross.values.sumOf { it.second }.let { Math.round(it) }))
        return gross.mapValues { (_, v) -> Part(v.first / total, Math.round(v.second)) }
    }

    /** La venta con solo la parte de un área (lo vendido, el ITBIS, el descuento y el costo de esa parte). */
    fun scaled(sale: Sale, p: Part): Sale {
        if (p.share >= 1.0 - 1e-12) return sale.copy(costTotal = p.cost)
        fun f(v: Long) = Math.round(v * p.share)
        return sale.copy(
            gross = f(sale.gross), discount = f(sale.discount), tax = f(sale.tax), total = f(sale.total), costTotal = p.cost,
            received = f(sale.received), changeDue = f(sale.changeDue), balance = f(sale.balance), giftPaid = f(sale.giftPaid), insured = f(sale.insured),
        )
    }

    /** Una fila del resumen por área (Inicio y Reportes). [areaId] null = todo el negocio. */
    data class Row(
        val areaId: Long?, val sales: Int, val sold: Long, val profit: Long, val expenses: Long, val inventory: Long,
        /** "Caja 1 · abierta", "Caja 2 · cerrada" o vacío. */
        val cash: String = "",
    ) {
        /** La ganancia como % de lo vendido. */
        val pct: Int get() = if (sold <= 0) 0 else Math.round(profit * 100.0 / sold).toInt()
    }
}
