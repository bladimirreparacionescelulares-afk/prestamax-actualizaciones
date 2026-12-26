package com.vitrinapos

import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CatalogApi
import com.vitrinapos.data.CatalogItem
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScanCreate
import com.vitrinapos.data.ScanEntry
import com.vitrinapos.data.Time
import com.vitrinapos.data.VitrinaCatalog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer

/**
 * El colmado de ejemplo de "Escanear y crear" (la maqueta aprobada): una sesión ya empezada con lo que salió del catálogo
 * Vitrina, lo escrito a mano y lo que falta por precio. Lo usan EscanearShots y la Guía de uso (GuiaShots).
 */
class EscanearSample(val repo: Repository) {
    /** El catálogo Vitrina de mentira (no sale a internet): las sugerencias del salami y lo que se escanea en las pruebas. */
    class FakeCatalog : CatalogApi {
        val items = HashMap<String, CatalogItem>()
        override suspend fun catalogLookup(codes: List<String>) = codes.mapNotNull { items[it] }
        override suspend fun catalogSearch(text: String): List<CatalogItem> = listOf(
            CatalogItem("7460170399011", "Salami Induveca Súper Especial", category = "Embutidos", unit = "lb", itbis = 18.0, confirmed = 7),
            CatalogItem("7460170399028", "Salami Induveca Clásico", category = "Embutidos", unit = "lb", itbis = 18.0, confirmed = 1),
        ).filter { VitrinaCatalog.nameKey(it.name).contains(VitrinaCatalog.nameKey(text).take(8)) }
        override suspend fun catalogPhoto(name: String): ByteArray? = null
    }

    val catalog = FakeCatalog()
    val arroz = "7461234567890"
    val aceite = "7460123400012"
    val salami = "7460001223345"

    private val fillers = listOf(
        "Habichuelas rojas La Famosa 15 oz", "Salsa de tomate Victorina 8 oz", "Café Santo Domingo 1 lb", "Leche Rica 1 L", "Azúcar Crema 2 lb",
        "Pasta Princesa coditos 1 lb", "Avena Quaker 400 g", "Sardinas Pica Pica", "Jabón Cuaba", "Detergente Ace 500 g", "Papel higiénico Scott 4 rollos",
        "Galletas Club Social", "Cerveza Presidente 12 oz", "Ron Brugal Añejo 700 ml", "Malta Morena 12 oz", "Agua Planeta Azul 20 oz", "Mantequilla Manicera",
        "Harina de maíz La Blanca", "Sopita Maggi de pollo", "Vinagre Baldom", "Aceite de oliva Goya", "Queso de freír Geo", "Huevos (cartón de 30)",
        "Pan sobao", "Chocolate Embajador", "Yogur Yoplait fresa", "Atún Starkist", "Maíz dulce Goya", "Guandules verdes La Famosa", "Cloro Mistolín",
    )

    private fun e(code: String, name: String, cat: String, cost: Long?, price: Long?, stock: Double, origin: String, id: Long? = null, unit: String = "und", itbis: Double = 18.0, at: Long) =
        ScanEntry(code, id, name, cat, unit, itbis, cost, price, stock, origin, at = at)

    /**
     * La sesión: [desktop] = la de la computadora (128 escaneados: 96 del catálogo, 32 nuevos, 14 sin precio); si no, la del
     * celular (23 hoy). [current] = el código que se ve arriba.
     */
    fun build(desktop: Boolean): EscanearSample = runBlocking {
        val r = repo
        r.saveSettings(BusinessType.COLMADO.apply(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$",
            taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false)))
        r.metaPut("deviceName", "Caja Principal")
        r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        val cats = listOf("Embutidos", "Víveres", "Lácteos", "Bebidas", "Aceites").associateWith { r.saveCategory(null, it, 0xFF2E7D32) }
        suspend fun p(name: String, code: String, cat: String, cost: Long, price: Long, stock: Double, rate: Double = 18.0) =
            r.saveProduct(ProductDraft(null, name, code, cats[cat], null, cost, price, stock, 0.0, "und", rate > 0, true, null, "", taxRate = rate))
        val now = Time.now()
        var t = now
        fun at() = t.also { t -= 47_000 }
        val refresco = p("Refresco Country Club 2 L", "7461234567906", "Bebidas", 9_500, 12_000, 36.0)
        val galleta = p("Galleta de soda (paquete)", "7460000555123", "Víveres", 3_500, 5_000, 60.0)
        val aceiteId = p("Aceite Crisol 32 oz", aceite, "Aceites", 26_200, 31_000, 18.0)
        val list = mutableListOf<ScanEntry>()
        if (desktop) {
            list += e(aceite, "Aceite Crisol 32 oz", "Aceites", 26_200, 31_000, 18.0, ScanCreate.CATALOG, aceiteId, at = at())
            list += e("7460001200345", "Espaguetis Princesa 1 lb", "Víveres", 3_800, null, 40.0, ScanCreate.CATALOG, at = at())
            list += e("7461234567906", "Refresco Country Club 2 L", "Bebidas", 9_500, 12_000, 36.0, ScanCreate.CATALOG, refresco, at = at())
            list += e("7460000555123", "Galleta de soda (paquete)", "Víveres", 3_500, 5_000, 60.0, ScanCreate.NEW, galleta, at = at())
            list += e("7460009900011", "Sal Marina Refisal 1 lb", "Víveres", null, null, 20.0, ScanCreate.CATALOG, itbis = 0.0, at = at())
            // 123 más: 92 del catálogo (12 sin precio) y 31 nuevos.
            for (i in 0 until 123) {
                val name = fillers[i % fillers.size] + if (i >= fillers.size) " (${i / fillers.size + 1})" else ""
                val isNew = (i % 4 == 3 || i == 1) && list.count { it.origin == ScanCreate.NEW } < 32
                val noPrice = !isNew && list.count { it.productId == null } < 14 && i % 7 == 2
                val price = 2_500L + (i * 1_500L) % 30_000
                list += e("7460${(500000000 + i * 7919).toString().padStart(9, '0')}", name, listOf("Víveres", "Bebidas", "Lácteos", "Embutidos")[i % 4],
                    price * 8 / 1_000 * 100, if (noPrice) null else price, (6 + i % 30).toDouble(), if (isNew) ScanCreate.NEW else ScanCreate.CATALOG,
                    if (noPrice) null else 100_000L + i, at = at())
            }
        } else {
            list += e(arroz, "Arroz Selecto 5 lb", "Víveres", 24_000, 28_500, 24.0, ScanCreate.CATALOG, itbis = 0.0, at = at())
            list += e("7461234567906", "Refresco Country Club 2 L", "Bebidas", 9_500, 12_000, 36.0, ScanCreate.CATALOG, refresco, at = at())
            list += e("7460001200345", "Espaguetis Princesa 1 lb", "Víveres", 3_800, null, 40.0, ScanCreate.CATALOG, at = at())
            list += e("7460000555123", "Galleta de soda (paquete)", "Víveres", 3_500, 5_000, 60.0, ScanCreate.NEW, galleta, at = at())
            for (i in 0 until 19) list += e("7460${(600000000 + i * 7919).toString().padStart(9, '0')}", fillers[i], "Víveres", 4_000, 5_500, 12.0,
                ScanCreate.CATALOG, 200_000L + i, at = at())
        }
        r.metaPut("scan.session", "{\"entries\":" + Op.json.encodeToString(ListSerializer(ScanEntry.serializer()), list) + ",\"quick\":$desktop}")
        this@EscanearSample
    }

    /** El salami que no está en el catálogo, a medio escribir (frame 1, derecha). */
    fun withSalami(): EscanearSample {
        val raw = repo.metaGet("scan.session")!!
        val entry = Op.json.encodeToString(ScanEntry.serializer(),
            ScanEntry(salami, null, "Salami Indu", "Embutidos", "lb", 18.0, null, 16_500, 12.0, ScanCreate.NEW, at = Time.now() + 1_000))
        repo.metaPut("scan.session", raw.replaceFirst("{\"entries\":[", "{\"entries\":[$entry,"))
        return this
    }
}
