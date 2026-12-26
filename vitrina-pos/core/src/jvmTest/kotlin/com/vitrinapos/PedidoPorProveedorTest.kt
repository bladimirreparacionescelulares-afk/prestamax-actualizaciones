package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.OrderLine
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SupplierOrders
import com.vitrinapos.data.Time
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pedido sugerido por proveedor (1.97): uno por proveedor (y "Sin proveedor" al final), lo sugerido en presentaciones
 * enteras ("2 fundas (200)"), el último costo, el texto de WhatsApp y el pedido por recibir que se quita al registrar la compra.
 */
class PedidoPorProveedorTest {
    private fun repo() = Repository(ServerLikePlatform(Files.createTempDirectory("pedido-proveedor").toFile()))

    private fun draft(name: String, supplier: Long?, cost: Long, stock: Double, min: Double = 0.0, unit: String = "und", packs: List<Pack>? = null) =
        ProductDraft(null, name, "", null, supplier, cost, cost * 2, stock, min, unit, true, true, null, "", packs = packs)

    @Test
    fun separaPorProveedorYRedondeaAPresentaciones(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(100_000)
        val rica = r.saveSupplier(null, "Distribuidora Rica", "", "809-555-0101", "", "101-55555-1", "", "")
        val abc = r.saveSupplier(null, "Almacenes ABC", "", "", "", "", "", "")
        val leche = r.saveProduct(draft("Leche Rica 1 L", rica, 5_500, 100.0))
        val jugo = r.saveProduct(draft("Jugo Rica naranja", rica, 4_000, 30.0, min = 30.0))
        // Menta: se compra por funda de 100 o por caja de 1000; se pide en la funda (la más pequeña).
        val menta = r.saveProduct(draft("Menta Halls", abc, 100, 250.0, packs = listOf(Pack("Funda", 100.0, 14_500), Pack("Caja", 1000.0, 130_000), Pack(qty = 3.0, price = 500, deal = true))))
        val pan = r.saveProduct(draft("Pan de agua", null, 500, 50.0, min = 60.0))
        // 360 leches y 30 jugos vendidos en 60 días: 6 y 0.5 por día. El jugo queda agotado.
        r.recordSale(listOf(CartLine.of(r.productById(leche)!!, 88.0)), null, 0, PaymentMethods.CASH, 10_000_000, null)
        r.recordSale(listOf(CartLine.of(r.productById(leche)!!, 272.0), CartLine.of(r.productById(jugo)!!, 30.0)), null, 0, PaymentMethods.CASH, 50_000_000, null, allowNoStock = true)
        r.recordSale(listOf(CartLine.of(r.productById(menta)!!, 240.0)), null, 0, PaymentMethods.CASH, 10_000_000, null, allowNoStock = true)
        // Último costo: la compra más nueva de la leche (no el costo promedio).
        r.savePurchase(null, "Distribuidora Rica", "", "", Time.now(), listOf(PurchaseLine(leche, 12.0, 5_800)), 0, "Contado", "")
        r.recordSale(listOf(CartLine.of(r.productById(leche)!!, 12.0)), null, 0, PaymentMethods.CASH, 10_000_000, null, allowNoStock = true)

        val groups = r.supplierOrders(15)
        assertEquals(listOf("Almacenes ABC", "Distribuidora Rica", SupplierOrders.NO_SUPPLIER), groups.map { it.name }, "por nombre y sin proveedor al final")
        val g = groups[1]
        assertEquals(rica, g.supplierId)
        assertEquals("809-555-0101", g.phone)
        assertEquals(listOf("Jugo Rica naranja", "Leche Rica 1 L"), g.items.map { it.product.name }, "lo más urgente primero")
        val l = g.items.single { it.product.id == leche }
        // 6 por día por 15 días = 90; no queda nada → 90 und, a 58.00 (la última compra).
        assertEquals(6.2, l.reorder.perDay, 1e-9)
        assertEquals(93.0, l.qty)
        assertEquals(5_800, l.unitCost)
        assertNull(l.pack)
        assertEquals("93 und", SupplierOrders.qtyText(l.qty, l.pack, l.product.unit))
        assertEquals("agotado · se venden 6.2/día", SupplierOrders.detail(l.reorder))
        val j = g.items.single { it.product.id == jugo }
        assertEquals("agotado · se venden 0.5/día", SupplierOrders.detail(j.reorder))
        assertEquals(30.0, j.qty, "el mínimo pesa más que lo vendido")
        assertEquals(4_000, j.unitCost, "sin compras, el costo del producto")
        // Menta: 4 por día por 15 días = 60, hay 10 → faltan 50 → 1 funda (100).
        val m = groups[0].items.single()
        assertEquals("Funda", m.pack?.name)
        assertEquals(1.0, m.qty)
        assertEquals(100.0, m.units)
        assertEquals("1 funda (100)", SupplierOrders.qtyText(m.qty, m.pack, m.product.unit))
        assertEquals(10_000, m.amount)
        val p = groups[2].items.single()
        assertNull(groups[2].supplierId)
        assertEquals(pan, p.product.id)
        assertEquals("hay 50 · mínimo 60", SupplierOrders.detail(p.reorder))
    }

    @Test
    fun presentacionQueMandaElSuplidorYRedondeo() {
        val funda = Pack("Funda", 100.0, 14_500)
        val caja = Pack("Caja", 12.0, 9_000)
        assertEquals(2.0, SupplierOrders.rounded(150.0, funda))
        assertEquals(1.0, SupplierOrders.rounded(100.0, funda), "justo una funda no redondea de más")
        assertEquals(1.0, SupplierOrders.rounded(0.5, funda))
        assertEquals(3.0, SupplierOrders.rounded(25.0, caja))
        assertEquals(78.0, SupplierOrders.rounded(77.2, null))
        assertEquals(3.25, SupplierOrders.rounded(3.241, null, "lb"), "lo pesado no se redondea a libras enteras")
        assertEquals(0.0, SupplierOrders.rounded(0.0, funda))
        assertEquals("2 fundas (200)", SupplierOrders.qtyText(2.0, funda, "und"))
        assertEquals("3 cajas (36)", SupplierOrders.qtyText(3.0, caja, "und"))
        assertEquals("3.25 lb", SupplierOrders.qtyText(3.25, null, "Libras"))
        assertEquals("2 galones", SupplierOrders.qtyText(2.0, null, "galón"))
        assertEquals("1 und", SupplierOrders.qtyText(1.0, null, "Unidad"))

        val r = repo()
        val p = runBlocking {
            val sp = r.saveSupplier(null, "Distribuidora del Caribe", "", "", "", "130-12345-6", "", "")
            val id = r.saveProduct(draft("Galletas Club", sp, 1_000, 0.0, min = 30.0, packs = listOf(Pack("Paquete", 6.0, 6_500), Pack("Caja", 24.0, 24_000))))
            // Lo que Vitrina recuerda de las facturas del suplidor: la manda en cajas de 24.
            r.db.supplierItemQueries.upsert("130123456|GC", "130123456", "GC", "GALLETAS CLUB", id, 24.0, "Caja", 1, "", Time.now())
            r.productById(id)!!
        }
        assertEquals(6.0, SupplierOrders.packFor(p)?.qty, "sin saber, la más pequeña")
        assertEquals(24.0, SupplierOrders.packFor(p, 24.0)?.qty)
        assertEquals(6.0, SupplierOrders.packFor(p, 10.0)?.qty, "un empaque que el producto no tiene no cuenta")
        val g = runBlocking { r.supplierOrders(30) }.single()
        assertEquals("2 cajas (48)", g.items.single().let { SupplierOrders.qtyText(it.qty, it.pack, it.product.unit) })
        // Lo pesado y lo que lleva IMEI se piden sueltos.
        assertNull(SupplierOrders.packFor(p.copy(unit = "lb")))
        assertNull(SupplierOrders.packFor(p.copy(serialized = 1L)))
        assertNull(SupplierOrders.packFor(p.copy(packs = "")))
    }

    @Test
    fun textoParaWhatsApp() {
        val date = Time.startOfDay() + 10 * 3_600_000L
        val text = SupplierOrders.whatsappText("Colmado La Esquina", date, "Distribuidora Rica",
            listOf("78 und" to "Leche Rica 1 L", "2 fundas (200)" to " Menta Halls ", "" to "Quitado"))
        assertEquals(
            "Pedido de Colmado La Esquina\nFecha: ${Time.date(date)}\nPara: Distribuidora Rica\n\n" +
                "• 78 und · Leche Rica 1 L\n• 2 fundas (200) · Menta Halls\n\nGracias.",
            text,
        )
        // Sin proveedor no lleva "Para:".
        val none = SupplierOrders.whatsappText("Colmado La Esquina", date, SupplierOrders.NO_SUPPLIER, listOf("5 und" to "Pan de agua"))
        assertTrue("Para:" !in none)
        assertTrue(none.endsWith("• 5 und · Pan de agua\n\nGracias."))
    }

    @Test
    fun pedidoPorRecibirSeQuitaAlRegistrarLaCompra(): Unit = runBlocking {
        val r = repo()
        val sp = r.saveSupplier(null, "Distribuidora Rica", "", "", "", "", "", "")
        val leche = r.saveProduct(draft("Leche Rica 1 L", sp, 5_500, 4.0))
        val menta = r.saveProduct(draft("Menta Halls", sp, 100, 0.0, packs = listOf(Pack("Funda", 100.0, 14_500))))
        val funda = r.productById(menta)!!.let { SupplierOrders.packFor(it) }
        val lines = listOf(SupplierOrders.orderLine(leche, 78.0, null, 5_800), SupplierOrders.orderLine(menta, 2.0, funda, 100), OrderLine(leche, 0.0))
        assertEquals(10_000, lines[1].cost, "el costo de la funda")
        assertEquals(200.0, lines[1].units)
        val id = r.savePurchaseOrder(null, sp, "", lines)
        val o = assertNotNull(r.purchaseOrderById(id))
        assertEquals("Distribuidora Rica", o.supplierName, "el nombre del proveedor guardado")
        assertEquals(2, SupplierOrders.parse(o.lines).size, "sin las que no tienen cantidad")
        assertEquals(listOf(78.0, 2.0), SupplierOrders.parse(o.lines).map { it.qty })
        // No toca la existencia.
        assertEquals(4.0, r.productById(leche)!!.stock)
        assertEquals(0.0, r.productById(menta)!!.stock)
        // Se cambia.
        r.savePurchaseOrder(id, sp, "", listOf(OrderLine(leche, 80.0, 5_800)), "Llega el lunes")
        assertEquals(listOf(80.0), SupplierOrders.parse(r.purchaseOrderById(id)!!.lines).map { it.qty })
        assertEquals("Llega el lunes", r.purchaseOrderById(id)!!.note)
        assertFailsWith<RuleException> { r.savePurchaseOrder(null, sp, "", listOf(OrderLine(leche, 0.0))) }
        // Llega: se registra la compra y el pedido se quita.
        r.savePurchase(null, "Distribuidora Rica", "", "", Time.now(), listOf(PurchaseLine(leche, 80.0, 5_800)), 0, "Contado", "", orderId = id)
        assertNull(r.purchaseOrderById(id))
        assertEquals(84.0, r.productById(leche)!!.stock)
        // Otro que no llegó se quita a mano.
        val other = r.savePurchaseOrder(null, null, "", listOf(OrderLine(menta, 1.0, 10_000, "Funda", 100.0)))
        assertEquals(1, r.db.purchaseOrderQueries.all().executeAsList().size)
        r.deletePurchaseOrder(other)
        assertTrue(r.db.purchaseOrderQueries.all().executeAsList().isEmpty())
        assertFailsWith<RuleException> { r.savePurchaseOrder(other, null, "", listOf(OrderLine(menta, 1.0))) }
    }

    @Test
    fun permisosYSincronizacion() {
        val op = Op.SavePurchaseOrder(null, 1, "Distribuidora Rica", listOf(OrderLine(1, 2.0)))
        assertEquals(listOf(Permission.PURCHASES), OpRules.permissionFor(op))
        assertEquals(listOf(Permission.PURCHASES), OpRules.permissionFor(Op.DeletePurchaseOrder(1)))
        assertNotNull(RowCodec.tables["purchaseOrder"])
        assertTrue(SupplierOrders.needsNewPrincipal(op))
        assertTrue(com.vitrinapos.net.NET_LEVEL >= com.vitrinapos.net.NET_LEVEL_PURCHASE_ORDERS)
        // La operación va y vuelve igual (la red del local y la nube).
        val back = Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op))
        assertEquals(op, back)
        val buy = Op.SavePurchase(1, "", "", "", 0, emptyList(), 0, "Contado", "", "", orderId = 7)
        assertEquals(7L, (Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), buy)) as Op.SavePurchase).orderId)
    }
}
