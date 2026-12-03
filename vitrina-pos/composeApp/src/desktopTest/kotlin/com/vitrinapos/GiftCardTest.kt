package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.GiftPay
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Tarjetas de regalo en lote: venderlas, pagar con ellas, canjearlas y anular. */
class GiftCardTest {
    private suspend fun graph(name: String, spa: Boolean = false): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        g.repo.saveSettings(g.repo.settings.value.copy(modSpa = spa, businessName = "Spa Armonía"))
        g.repo.openCashSession(0)
        return g
    }

    @Test
    fun codigos() {
        val codes = GiftCards.newCodes("Navidad 2026", 300)
        assertEquals(300, codes.toSet().size)
        assertTrue(codes.all { it.startsWith("NAV-") && GiftCards.looksLikeCode(it) })
        assertEquals("ANI", GiftCards.prefix("¡Aniversario!"))
        assertEquals("NAV-7K3P-9QX2", GiftCards.normalize(" nav 7k3p 9qx2 "))
    }

    @Test
    fun montoVenderPagarYAnular(): Unit = runBlocking {
        val g = graph("gift-monto")
        val repo = g.repo
        val id = repo.createGiftBatch("Navidad 2026", GiftCards.AMOUNT, 300_000, null, 300_000, true, 3, null, "nav", "Feliz Navidad", "", null)
        val cards = repo.giftCardsOfBatch(id)
        assertEquals(3, cards.size); assertTrue(cards.all { it.status == GiftCards.NEW })
        val code = cards[0].code
        // Sin venderla no sirve para pagar.
        val pid = repo.saveProduct(ProductDraft(null, "Aceite de lavanda", "", null, null, 100_000, 500_000, 10.0, 0.0, "und", true, true, null, ""))
        val oil = repo.productById(pid)!!
        assertFailsWith<IllegalStateException> {
            repo.recordSale(listOf(CartLine.of(oil)), null, 0, PaymentMethods.CASH, 500_000, null, giftPays = listOf(GiftPay(code, 300_000)))
        }
        // Se vende: sin ITBIS y sin ganancia (la ganancia sale al usarla).
        val info = repo.giftCard(code)!!
        val soldId = repo.recordSale(listOf(repo.giftCartLine(info)), null, 0, PaymentMethods.CASH, 300_000, null)
        val sold = repo.saleById(soldId)!!
        assertEquals(300_000L, sold.total); assertEquals(0L, sold.tax); assertEquals(300_000L, sold.costTotal)
        assertEquals(GiftCards.ACTIVE, repo.giftCard(code)!!.card.status); assertEquals(300_000L, repo.giftCard(code)!!.card.balance)
        // No se vende dos veces.
        assertFailsWith<IllegalStateException> { repo.recordSale(listOf(repo.giftCartLine(info)), null, 0, PaymentMethods.CASH, 300_000, null) }

        // Paga 1,800 de una compra de 5,000; el resto en efectivo.
        val buy = repo.recordSale(listOf(CartLine.of(oil)), null, 0, PaymentMethods.CASH, 400_000, null, giftPays = listOf(GiftPay(code, 180_000)))
        val s = repo.saleById(buy)!!
        assertEquals(180_000L, s.giftPaid); assertEquals(80_000L, s.changeDue)
        assertEquals(120_000L, repo.giftCard(code)!!.card.balance)
        // Más de lo que le queda, no.
        assertFailsWith<IllegalStateException> {
            repo.recordSale(listOf(CartLine.of(oil)), null, 0, PaymentMethods.CASH, 500_000, null, giftPays = listOf(GiftPay(code, 200_000)))
        }
        // La caja solo cuenta el efectivo: 3,000 de la tarjeta + 3,200 de la compra.
        val cash = withTimeout(5_000) { repo.openCash.first { it != null } }!!
        assertEquals(620_000L, repo.cashSummary(cash).expected)
        // Toda una venta con la tarjeta (lo que le queda).
        val all = repo.recordSale(listOf(CartLine.of(oil).copy(price = 120_000)), null, 0, PaymentMethods.GIFT, 0, null, giftPays = listOf(GiftPay(code, 120_000)))
        assertEquals(GiftCards.USED, repo.giftCard(code)!!.card.status)
        // Anular esa venta devuelve el saldo a la tarjeta.
        repo.voidSale(all, "Error")
        assertEquals(GiftCards.ACTIVE, repo.giftCard(code)!!.card.status); assertEquals(120_000L, repo.giftCard(code)!!.card.balance)
        // La venta de la tarjeta no se anula si ya se usó; otra sin usar, sí.
        assertFailsWith<IllegalStateException> { repo.voidSale(soldId, "x") }
        val other = repo.giftCard(cards[1].code)!!
        val sale2 = repo.recordSale(listOf(repo.giftCartLine(other)), null, 0, PaymentMethods.CARD, 0, null)
        repo.voidSale(sale2, "Se equivocó")
        assertEquals(GiftCards.NEW, repo.giftCard(other.card.code)!!.card.status)
        // Anular una tarjeta perdida.
        repo.voidGift(cards[2].code, "Se perdió")
        assertEquals(GiftCards.VOID, repo.giftCard(cards[2].code)!!.card.status)
        val stats = repo.giftStats().single()
        assertEquals(3, stats.made); assertEquals(1, stats.active); assertEquals(120_000L, stats.pendingValue)
        repo.close()
    }

    @Test
    fun promocionYServicioDelSpa(): Unit = runBlocking {
        val g = graph("gift-spa", spa = true)
        val repo = g.repo
        // De regalo (promoción): ya salen activas y no se venden.
        val promo = repo.createGiftBatch("Aniversario", GiftCards.AMOUNT, 50_000, null, 0, false, 2, Time.addDays(Time.startOfDay(), 30), "ani", "5 años contigo", "", null)
        val p = repo.giftCardsOfBatch(promo)
        assertTrue(p.all { it.status == GiftCards.ACTIVE && it.balance == 50_000L })
        assertFailsWith<IllegalStateException> { repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(p[0].code)!!)), null, 0, PaymentMethods.CASH, 0, null) }

        // De un servicio: al canjearla queda como paquete en la ficha del cliente.
        val sid = repo.saveProduct(ProductDraft(null, "Masaje relajante 60 min", "", null, null, 0, 180_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true))
        val batch = repo.createGiftBatch("Navidad", GiftCards.PRODUCT, 0, sid, 180_000, true, 2, null, "nav", "Feliz Navidad", "", null)
        val code = repo.giftCardsOfBatch(batch)[0].code
        val laura = repo.saveClient(null, "Laura Méndez", "829-555-0172", "", "", "", "")
        assertFailsWith<IllegalStateException> { repo.redeemGift(code, laura) }
        val sale = repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(code)!!)), null, 0, PaymentMethods.CASH, 180_000, null)
        assertTrue(repo.saleById(sale)!!.tax > 0, "el servicio lleva ITBIS al venderse la tarjeta")
        // Una de servicio no se usa como pago.
        assertFailsWith<IllegalStateException> { repo.recordSale(emptyList(), null, 0, PaymentMethods.GIFT, 0, null, giftPays = listOf(GiftPay(code, 1))) }
        val pack = repo.redeemGift(code, laura)
        assertTrue(pack > 0)
        val pk = repo.packageById(pack)!!
        assertEquals(1L, pk.sessions); assertEquals(laura, pk.clientId); assertTrue(pk.giftFrom.isNotBlank())
        assertFailsWith<IllegalStateException> { repo.redeemGift(code, laura) }
        assertFailsWith<IllegalStateException> { repo.voidSale(sale, "x") }
        repo.close()
    }

    @Test
    fun variosProductosEnUnaTarjeta(): Unit = runBlocking {
        val g = graph("gift-varios")
        val repo = g.repo
        val cargador = repo.saveProduct(ProductDraft(null, "Cargador USB-C", "CRG-1", null, null, 30_000, 85_000, 5.0, 0.0, "und", true, true, null, ""))
        val funda = repo.saveProduct(ProductDraft(null, "Funda A54", "FUN-1", null, null, 10_000, 30_000, 3.0, 0.0, "und", true, true, null, ""))
        val items = listOf(com.vitrinapos.data.GiftItem(cargador, 1.0), com.vitrinapos.data.GiftItem(funda, 2.0))
        val id = repo.createGiftBatch("Combo", GiftCards.PRODUCT, 0, cargador, 140_000, true, 2, null, "nav", "Feliz Navidad", "", null, items)
        val b = repo.giftBatch(id)!!
        assertEquals("Cargador USB-C + 2 × Funda A54", b.productName)
        assertEquals(items, com.vitrinapos.data.GiftItems.of(b))
        val cards = repo.giftCardsOfBatch(id)
        // Se vende: el costo de la línea es el de todos los productos.
        val line = repo.giftCartLine(repo.giftCard(cards[0].code)!!)
        assertEquals(30_000L + 2 * 10_000L, line.cost)
        repo.recordSale(listOf(line), null, 0, PaymentMethods.CASH, 140_000, null)
        // Al canjearla salen todos del inventario.
        repo.redeemGift(cards[0].code, null)
        assertEquals(4.0, repo.productById(cargador)!!.stock)
        assertEquals(1.0, repo.productById(funda)!!.stock)
        // La segunda ya no tiene fundas suficientes: no se entrega nada a medias.
        repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(cards[1].code)!!)), null, 0, PaymentMethods.CASH, 140_000, null)
        val e = runCatching { repo.redeemGift(cards[1].code, null) }.exceptionOrNull()
        assertTrue(e?.message?.contains("Funda A54") == true, "$e")
        assertEquals(4.0, repo.productById(cargador)!!.stock, "el cargador no salió")
        repo.close()
    }
}
