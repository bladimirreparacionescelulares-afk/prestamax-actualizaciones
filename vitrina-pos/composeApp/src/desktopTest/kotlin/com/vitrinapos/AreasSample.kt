package com.vitrinapos

import com.vitrinapos.data.AreaDevice
import com.vitrinapos.data.Areas
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import kotlinx.coroutines.runBlocking

/**
 * El negocio de ejemplo de las áreas (el caso del cliente): "Colmado y Ferretería La Esquina", un solo local y un solo RNC
 * con dos áreas. Lo usan las capturas de la maqueta (AreasShots) y las de la Guía de uso (GuiaShots).
 * Este equipo es la Caja 1 (colmado); la Caja 2 es la de la ferretería; el celular del dueño usa las dos.
 */
class AreasSample(val repo: Repository) {
    var colmado = 0L; var ferreteria = 0L
    lateinit var arroz: com.vitrinapos.db.Product
    lateinit var salami: com.vitrinapos.db.Product
    lateinit var leche: com.vitrinapos.db.Product
    lateinit var aceite: com.vitrinapos.db.Product
    lateinit var tubo: com.vitrinapos.db.Product
    lateinit var llave: com.vitrinapos.db.Product
    lateinit var cemento: com.vitrinapos.db.Product
    var mixedSale = 0L; var ferreSale = 0L

    fun build(): AreasSample = runBlocking {
        val r = repo
        r.saveSettings(BusinessType.COLMADO.apply(r.settings.value.copy(businessName = "Colmado y Ferretería La Esquina", businessTagline = "", onboarded = true,
            currencySymbol = "RD$", taxRate = 18.0, pricesIncludeTax = true, requireCash = false, taxId = "131000001", modTaller = false, modQuotes = true)))
        r.metaPut("deviceName", "Caja 1")
        r.saveUser(null, "Bladimir", "1111", Roles.ADMIN, true)
        val mariela = r.saveUser(null, "Mariela", "2222", Roles.SELLER, true)
        val pedro = r.saveUser(null, "Pedro", "3333", Roles.SELLER, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Bladimir" }
        colmado = r.saveArea(null, "Colmado", Areas.palette[0], "cart")
        ferreteria = r.saveArea(null, "Ferretería", Areas.palette[1], "tools")
        r.updateSettings { it.copy(areasOn = true, areaDefault = colmado, areaTicket = true, areaDeviceOnly = true, areaUserOnly = true) }
        r.setUserAreas(mariela, listOf(colmado)); r.setUserAreas(pedro, listOf(ferreteria))
        val viveres = r.saveCategory(null, "Víveres", 0xFFE0612F)
        val plomeria = r.saveCategory(null, "Plomería", 0xFF2563C9)
        r.setCategoryArea(viveres, colmado); r.setCategoryArea(plomeria, ferreteria)
        suspend fun p(name: String, code: String, cost: Long, price: Long, stock: Double, area: Long, cat: Long? = null, unit: String = "und") =
            r.productById(r.saveProduct(ProductDraft(null, name, code, cat, null, cost, price, stock, 5.0, unit, true, true, null, "", areaId = area)))!!
        arroz = p("Arroz Campo 5 lb", "746100100", 12_500, 19_500, 140.0, colmado, viveres)
        salami = p("Salami Induveca", "746100101", 19_000, 32_000, 60.0, colmado, viveres, unit = "lb")
        leche = p("Leche Rica 1 L", "746100102", 5_200, 8_500, 90.0, colmado, viveres)
        aceite = p("Aceite Crisol 32 oz", "746100103", 15_000, 24_500, 45.0, colmado, viveres)
        p("Habichuelas rojas La Famosa", "746100104", 7_200, 9_500, 70.0, colmado, viveres)
        p("Refresco Country Club 2 L", "746100105", 8_500, 11_000, 55.0, colmado)
        tubo = p("Tubo PVC 1/2\"", "746200100", 6_000, 12_000, 120.0, ferreteria, plomeria)
        llave = p("Llave de paso 1/2\"", "746200101", 15_500, 27_500, 35.0, ferreteria, plomeria)
        cemento = p("Cemento gris 94 lb", "746200102", 29_500, 46_500, 40.0, ferreteria)
        p("Clavos 2\" (libra)", "746200103", 4_500, 7_000, 80.0, ferreteria)
        p("Pintura Tropical blanca (galón)", "746200104", 98_000, 145_000, 18.0, ferreteria)
        p("Cinta métrica 5 m", "746200105", 22_000, 38_000, 20.0, ferreteria)
        // Los equipos y su área.
        r.setDeviceAreas(AreaDevice(r.deviceId, "Caja 1", "Computadora · lado del colmado", listOf(colmado)))
        r.setDeviceAreas(AreaDevice("caja-2", "Caja 2", "Computadora · lado de la ferretería", listOf(ferreteria)))
        r.setDeviceAreas(AreaDevice("celular-bladimir", "Celular de Bladimir", "Dueño", emptyList()))
        // Las cajas abiertas: la 1 (colmado) en este equipo y la 2 (ferretería).
        r.openCashSession(500_000)
        r.applyLocal(Op.OpenCash(300_000, "caja-2", "Pedro", at = Time.now() - 4 * 3_600_000L))
        // Ventas de hoy: del colmado, de la ferretería (vendidas en la Caja 2) y una que lleva de las dos.
        suspend fun sell(lines: List<CartLine>, device: String = r.deviceId, user: String = "Mariela"): Long {
            val total = r.totalsFor(lines, 0).total
            val u = r.db.appUserQueries.selectAll().executeAsList().first { it.name == user }
            return r.applyLocal(Op.RecordSale(lines, null, "Consumidor final", 0, PaymentMethods.CASH, total, null, device, u.id, u.name, Time.now() - 30 * 60_000L))
                .toString().toLong()
        }
        repeat(6) { i -> sell(listOf(CartLine.of(arroz, (1 + i % 3).toDouble()), CartLine.of(leche, 2.0), CartLine.of(aceite, 1.0))) }
        sell(listOf(CartLine.of(salami, 1.5), CartLine.of(arroz, 2.0)))
        repeat(3) { i -> sell(listOf(CartLine.of(cemento, (2 + i).toDouble()), CartLine.of(tubo, 4.0)), "caja-2", "Pedro") }
        ferreSale = sell(listOf(CartLine.of(tubo, 3.0), CartLine.of(llave, 1.0)), "caja-2", "Pedro")
        mixedSale = sell(listOf(CartLine.of(arroz, 1.0), CartLine.of(tubo, 3.0)), "celular-bladimir", "Bladimir")
        // Un gasto de la caja del colmado y una cuenta de la ferretería.
        r.cashMove(CashMoveType.EXPENSE, 135_000, "Fundas y hielo")
        r.savePayable(null, com.vitrinapos.data.Payables.EXPENSE, null, "Ferremax", "Estantes para la ferretería", "", 450_000, null, "", "", areaId = ferreteria)
        this@AreasSample
    }

    /** Pone este equipo en un área (o en las dos, con [areas] vacío) y le cambia el nombre. */
    fun device(name: String, kind: String, vararg areas: Long) = runBlocking {
        repo.metaPut("deviceName", name)
        repo.setDeviceAreas(AreaDevice(repo.deviceId, name, kind, areas.toList()))
    }
}
