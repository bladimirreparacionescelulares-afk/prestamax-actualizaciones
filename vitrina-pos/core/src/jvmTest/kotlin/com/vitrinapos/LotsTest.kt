package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DrugInfo
import com.vitrinapos.data.LotIn
import com.vitrinapos.data.Lots
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Farmacia (1.73): lotes con vencimiento, se vende primero el que vence antes, anular/devolver y sacar vencidos. */
class LotsTest {
    private fun repo() = Repository(ServerLikePlatform(Files.createTempDirectory("lotes").toFile()))
    private fun lots(r: Repository, pid: Long) = r.db.lotQueries.lotsOf(pid, r.branchId).executeAsList()
    private fun month(daysAhead: Int): Long = Time.startOfDay(Time.now() + daysAhead * 86_400_000L)

    @Test
    fun meses() {
        val m = Lots.parseMonth("03/2028")!!
        assertEquals("03/2028", Lots.monthText(m))
        assertEquals(31, Time.local(m).dayOfMonth)
        assertEquals("02/2028", Lots.monthText(Lots.parseMonth("2/28")!!))
        assertEquals(29, Time.local(Lots.parseMonth("2/28")!!).dayOfMonth, "2028 es bisiesto")
        assertNull(Lots.parseMonth("13/2028"))
        assertNull(Lots.parseMonth("marzo"))
    }

    @Test
    fun loteQueVenceAntesSeVendePrimero(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(100000)
        val pid = r.saveProduct(ProductDraft(null, "Losartán 50 mg", "LOS-50", null, null, 31000, 65000, 0.0, 2.0, "und", false, true, null, "",
            drug = DrugInfo("Losartán potásico", "50 mg", "Tabletas", "Lab. Rowe", rx = true)))
        val p0 = r.productById(pid)!!
        assertEquals("Losartán potásico", p0.activeIngredient)
        assertEquals(1L, p0.rxRequired)

        // Compra con dos lotes (y el resto sin lote).
        val soon = month(25); val later = month(400); val old = month(-5)
        r.savePurchase(null, "Distribuidora Caribe", "", "", Time.now(), listOf(PurchaseLine(pid, 40.0, 31000, lots = listOf(LotIn("l2405", later, 24.0), LotIn("L2311", soon, 6.0)))), 0, "Contado", "")
        assertFailsWith<RuleException> { r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(pid, 5.0, 31000, lots = listOf(LotIn("X", later, 6.0)))), 0, "Contado", "") }
        assertEquals(40.0, r.productById(pid)!!.stock)
        assertEquals(listOf("L2311" to 6.0, "L2405" to 24.0), lots(r, pid).map { it.lot to it.qty })
        assertEquals("Distribuidora Caribe", lots(r, pid).first().supplierName)

        // Lo que ya había sin lote se puede etiquetar (sin cambiar la existencia), pero no más de lo que hay.
        assertFailsWith<RuleException> { r.saveLot(null, pid, "V0001", old, 11.0) }
        val expiredLot = r.saveLot(null, pid, "V0001", old, 4.0)
        assertEquals(40.0, r.productById(pid)!!.stock)

        // Venta de 8: salen 6 del que vence antes y 2 del siguiente (el vencido no se toca).
        val s1 = r.recordSale(listOf(CartLine.of(r.productById(pid)!!, 8.0)), null, 0, PaymentMethods.CASH, 600000, null)
        assertEquals(listOf("V0001" to 4.0, "L2405" to 22.0), lots(r, pid).map { it.lot to it.qty })
        assertEquals(32.0, r.productById(pid)!!.stock)

        // Anularla devuelve cada unidad a su lote.
        r.voidSale(s1, "Error")
        assertEquals(listOf("V0001" to 4.0, "L2311" to 6.0, "L2405" to 24.0), lots(r, pid).map { it.lot to it.qty })

        // Devolución parcial: vuelve al lote que vence más tarde de los que salieron.
        val s2 = r.recordSale(listOf(CartLine.of(r.productById(pid)!!, 8.0)), null, 0, PaymentMethods.CASH, 600000, null)
        val item = r.saleItems(s2).single()
        r.returnSale(s2, listOf(ReturnLine(item.id, 1.0, true)), "No le sirvió", PaymentMethods.CASH)
        assertEquals(listOf("V0001" to 4.0, "L2405" to 23.0), lots(r, pid).map { it.lot to it.qty })

        // Sacar el lote vencido como merma: baja la existencia y el lote.
        r.removeLot(expiredLot, 4.0, toSupplier = false, note = "Retirado del estante")
        assertEquals(29.0, r.productById(pid)!!.stock)
        assertEquals(listOf("L2405" to 23.0), lots(r, pid).map { it.lot to it.qty })
        assertFailsWith<RuleException> { r.removeLot(lots(r, pid).single().id, 99.0, true, "") }

        // Un ajuste hacia abajo: los lotes nunca suman más que la existencia.
        r.adjustStock(pid, 20.0, "Conteo")
        assertEquals(listOf("L2405" to 20.0), lots(r, pid).map { it.lot to it.qty })
        assertTrue(lots(r, pid).sumOf { it.qty } <= r.productById(pid)!!.stock)
    }
}
