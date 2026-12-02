package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.Memberships
import com.vitrinapos.data.Payables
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

/** Membresías: inscribir cobrando, renovar desde donde terminó, pasar sesiones, pausar y anular el pago. Y tarjetas de un producto. */
class MembershipTest {
    private suspend fun graph(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        g.repo.saveSettings(g.repo.settings.value.copy(modSpa = true, businessName = "Spa Armonía"))
        g.repo.openCashSession(0)
        return g
    }

    @Test
    fun membresiaMensual(): Unit = runBlocking {
        val g = graph("membresia")
        val repo = g.repo
        val pid = repo.saveProduct(ProductDraft(null, "Membresía mensual", "", null, null, 0, 600_000, 0.0, 0.0, "servicio", true, false, null, "",
            isService = true, sessions = 4, sessionDays = 30, membership = true, rollover = true))
        val plan = withTimeout(5_000) { repo.products.first { l -> l.any { it.id == pid } } }.first { it.id == pid }
        assertEquals(1L, plan.rollover)
        val c = repo.clientById(repo.saveClient(null, "Yanelis Rodríguez", "849-621-9017", "", "", "", ""))!!
        // Inscribir = cobrar el primer mes.
        val s1 = repo.recordSale(listOf(CartLine.of(plan)), c, 0, PaymentMethods.CASH, 600_000, null)
        val m1 = repo.memberships().single()
        assertEquals(Memberships.ACTIVE, m1.m.status); assertTrue(m1.upToDate)
        assertEquals(Payables.nextMonth(m1.m.startedAt), m1.m.paidUntil)
        assertEquals(4L, m1.pack!!.sessions)
        repo.useSession(m1.pack!!.id, "Ana", "Cabina 1")
        // Renovar antes de que termine: el mes nuevo empieza donde terminó lo pagado y pasan las 3 que sobran.
        val s2 = repo.recordSale(listOf(CartLine.of(plan)), c, 0, PaymentMethods.CASH, 600_000, null)
        val m2 = repo.memberships().single()
        assertEquals(Payables.nextMonth(m1.m.paidUntil), m2.m.paidUntil)
        assertEquals(7L, m2.pack!!.sessions)
        // Pausar y reanudar.
        repo.setMembership(m2.m.id, Memberships.PAUSED, "Viaje")
        assertEquals(Memberships.PAUSED, repo.memberships().single().m.status)
        assertFailsWith<IllegalStateException> { repo.setMembership(m2.m.id, Memberships.PAUSED) }
        repo.setMembership(m2.m.id, Memberships.ACTIVE)
        val m3 = repo.memberships().single()
        assertEquals(Memberships.ACTIVE, m3.m.status); assertTrue(m3.m.paidUntil >= m2.m.paidUntil)
        // El primer cobro tiene una sesión usada: no se anula. El segundo sí, y la membresía sigue con lo del primero.
        assertFailsWith<IllegalStateException> { repo.voidSale(s1, "Error") }
        repo.voidSale(s2, "Error")
        assertEquals(Memberships.ACTIVE, repo.memberships().single().m.status)
        repo.setMembership(m2.m.id, Memberships.CANCELLED, "Se mudó")
        assertEquals(Memberships.CANCELLED, repo.memberships().single().m.status)
        repo.close()
    }

    @Test
    fun tarjetaDeUnProducto(): Unit = runBlocking {
        val g = graph("regalo-producto")
        val repo = g.repo
        val pid = repo.saveProduct(ProductDraft(null, "Aceite de lavanda", "ACE-1", null, null, 100_000, 500_000, 3.0, 0.0, "und", true, true, null, ""))
        val batch = repo.createGiftBatch("Navidad", GiftCards.PRODUCT, 0, pid, 500_000, true, 2, null, "nav", "Feliz Navidad", "", null)
        val code = repo.giftCardsOfBatch(batch)[0].code
        val sale = repo.recordSale(listOf(repo.giftCartLine(repo.giftCard(code)!!)), null, 0, PaymentMethods.CASH, 500_000, null)
        assertEquals(100_000L, repo.saleById(sale)!!.costTotal)
        assertEquals(3.0, repo.stockAt(pid))
        // Al canjearla se entrega: sale del inventario.
        repo.redeemGift(code, null)
        assertEquals(2.0, repo.stockAt(pid))
        assertEquals(GiftCards.USED, repo.giftCard(code)!!.card.status)
        assertTrue(Time.now() > 0)
        repo.close()
    }
}
