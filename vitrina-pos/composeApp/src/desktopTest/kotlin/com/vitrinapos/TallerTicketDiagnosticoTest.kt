package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** El diagnóstico del técnico nunca sale en el comprobante ni en el ticket de la entrega; con el abandono apagado (0), no se dice "0 días". */
class TallerTicketDiagnosticoTest {
    @Test
    fun elDiagnosticoNoSaleEnLosTicketsYSinCeroDias(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-ticket-diag").toString())
        val g = com.vitrinapos.data.AppGraph(DesktopPlatform())
        val r: Repository = g.repo
        r.saveSettings(r.settings.value.copy(businessName = "Bladi Tech", onboarded = true, currencySymbol = "RD$", requireCash = false, taxRate = 0.0))
        r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        val id = r.saveRepair(RepairDraft(clientName = "Ana", brand = "Apple", model = "iPhone 11", problem = "Batería", estimate = 100_000))
        r.setRepairDiagnosis(id, "SECRETO del técnico")
        val o = r.repairById(id)!!
        val s: AppSettings = r.settings.value
        val received = Ticket.forRepair(s.copy(repairAbandonDays = 90), o).preview()
        assertFalse(received.contains("SECRETO"))
        assertTrue(received.contains("abandonados"), received)
        val off = Ticket.forRepair(s.copy(repairAbandonDays = 0), o).preview()
        assertFalse(off.contains("abandonados"), off)
        // El ticket de la entrega tampoco.
        r.setRepairStatus(id, RepairStatus.READY)
        val sale = r.deliverRepair(id, listOf(com.vitrinapos.data.CartLine(null, "Mano de obra", "", 1.0, 100_000, 0, false, null, false, service = true)), true, PaymentMethods.CASH, 100_000)
        val delivered = r.repairById(id)!!
        val t = Ticket.forSale(s, r.saleById(sale)!!, r.saleItems(sale), repair = delivered).preview()
        assertFalse(t.contains("SECRETO"), t)
        assertTrue(Time.now() > 0)
        r.close()
    }
}
