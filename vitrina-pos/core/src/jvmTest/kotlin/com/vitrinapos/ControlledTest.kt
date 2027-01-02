package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Controlled
import com.vitrinapos.data.ControlledRx
import com.vitrinapos.data.DrugInfo
import com.vitrinapos.data.LotIn
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Farmacia (1.74): un controlado no se vende sin receta y queda en el libro; el pedido sugerido. */
class ControlledTest {
    private fun repo() = Repository(ServerLikePlatform(Files.createTempDirectory("controlados").toFile()))

    @Test
    fun controladoPideRecetaYQuedaEnElLibro(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(100000)
        val clo = r.saveProduct(ProductDraft(null, "Clonazepam 2 mg", "CLO-2", null, null, 24000, 48000, 0.0, 2.0, "und", false, true, null, "",
            drug = DrugInfo("Clonazepam", "2 mg", "Tabletas", "Roche", controlled = Controlled.PSICO)))
        val p = r.productById(clo)!!
        assertEquals(Controlled.PSICO, p.controlled)
        assertEquals(1L, p.rxRequired, "un controlado siempre lleva receta")
        r.savePurchase(null, "Farmacéutica del Este", "", "", Time.now(), listOf(PurchaseLine(clo, 12.0, 24000, lots = listOf(LotIn("K1102", Time.now() + 90 * 86_400_000L, 12.0)))), 0, "Contado", "")

        val cart = listOf(CartLine.of(r.productById(clo)!!, 1.0))
        assertFailsWith<RuleException> { r.recordSale(cart, null, 0, PaymentMethods.CASH, 48000, null) }
        assertFailsWith<RuleException> { r.recordSale(cart, null, 0, PaymentMethods.CASH, 48000, null, rx = ControlledRx("Carmen Gil", "", "Dr. Luis Pérez", "", "RC-1")) }
        val rx = ControlledRx("Carmen Gil", "001-1234567-8", "Dr. Luis Pérez", "12345-05", "RC-0045871", Time.now())
        val sale = r.recordSale(cart, null, 0, PaymentMethods.CASH, 48000, null, rx = rx)
        assertEquals("RC-0045871", r.db.controlledQueries.rxBySale(sale).executeAsOne().rxNumber)

        val book = r.controlledBook(Time.startOfMonth(), Time.now() + 1)
        assertEquals(2, book.size)
        assertEquals(12.0, book[0].move.qty)
        val out = book[1]
        assertEquals(-1.0, out.move.qty)
        assertEquals(11.0, out.move.balance)
        assertEquals("Carmen Gil", out.rx?.patient)
        assertEquals(r.saleById(sale)!!.number, out.saleNumber)
    }

    @Test
    fun pedidoSugerido(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(100000)
        val ibu = r.saveProduct(ProductDraft(null, "Ibuprofeno 400 mg", "IBU", null, null, 4500, 12000, 20.0, 30.0, "und", false, true, null, ""))
        val los = r.saveProduct(ProductDraft(null, "Losartán 50 mg", "LOS", null, null, 31000, 65000, 0.0, 0.0, "und", false, true, null, ""))
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(los, 40.0, 31000)), 0, "Contado", "")
        r.saveProduct(ProductDraft(null, "Sin ventas", "SV", null, null, 100, 200, 5.0, 0.0, "und", true, true, null, ""))
        // 30 vendidos de losartán en 60 días: medio por día. De los 10 que quedan, 6 vencen en 10 días.
        r.recordSale(listOf(CartLine.of(r.productById(los)!!, 30.0)), null, 0, PaymentMethods.CASH, 2_000_000, null)
        r.saveLot(null, los, "L1", Time.now() + 10 * 86_400_000L, 6.0)
        val list = r.reorderSuggestions(30)
        val l = list.single { it.product.id == los }
        assertEquals(0.5, l.perDay, 1e-9)
        assertEquals(6.0, l.expiring, "lo que vence antes no cuenta")
        // Necesita 15 para 30 días; quedan 10 y 6 vencen antes → 4 utilizables → pedir 11.
        assertEquals(11.0, l.suggested)
        val i = list.single { it.product.id == ibu }
        assertEquals(10.0, i.suggested, "sin ventas, se completa el mínimo de 30")
        assertTrue(list.none { it.product.name == "Sin ventas" })
    }
}
