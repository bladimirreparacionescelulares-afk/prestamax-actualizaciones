package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.code
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Cobrar juntos varios equipos (85): el ticket único va por equipo y cabe en 58 y 80 mm (también sin acentos); el ticket de
 * UNA reparación sale exactamente igual que antes (en todos los diseños, en 58 y 80 mm). El texto de antes está guardado
 * en resources/tickets/entrega-una-reparacion.txt.
 */
class TallerJuntosTicketTest {
    /** Mismo día y hora siempre, para que el texto no cambie de una corrida a otra. */
    private val fixed = 1_797_000_000_000L

    private fun graph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-juntos-ticket").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", address = "Calle principal Angelina",
                phone = "849-409-8756", onboarded = true, currencySymbol = "RD$", requireCash = false, taxRate = 18.0, pricesIncludeTax = true, printerId = ""))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    /** Todos los diseños, en 58 y 80 mm, del ticket de una sola reparación (con abono y con una pieza). */
    private fun singleTickets(g: AppGraph): String = runBlocking {
        val r = g.repo
        val id = r.saveRepair(RepairDraft(clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "Lenovo", model = "Tab K10",
            problem = "Cambio de pantalla", estimate = 230_000, deposit = 50_000))
        r.setRepairStatus(id, RepairStatus.READY)
        val service = CartLine(null, "Reparación Lenovo Tab K10 (REP-0001)", "REP-0001", 1.0, 80_000, 0, true, null, false)
        val part = CartLine(null, "Pantalla Lenovo K10", "PK10", 1.0, 150_000, 90_000, true, null, false)
        val saleId = r.deliverRepair(id, listOf(service, part), true, PaymentMethods.CASH, 200_000)
        val sale = r.saleById(saleId)!!.copy(createdAt = fixed, number = 131)
        val items = r.saleItems(saleId)
        val order = r.repairById(id)!!.copy(createdAt = fixed - 4 * 86_400_000L, deliveredAt = fixed, number = 8)
        buildString {
            for (design in Ticket.Design.entries) for (paper in listOf(58, 80)) {
                val s = r.settings.value.copy(ticketDesign = design.name, paperWidthMm = paper)
                append("===== ${design.name} · $paper mm =====\n")
                append(Ticket.forSale(s, sale, items, repair = order).preview())
                append("\n")
            }
        }
    }

    @Test
    fun elTicketDeUnaSolaReparacionNoCambia() {
        val g = graph()
        val text = singleTickets(g)
        System.getenv("TALLER_GOLDEN_WRITE")?.let { File(it).writeText(text) }
        val expected = javaClass.getResource("/tickets/entrega-una-reparacion.txt")!!.readText()
        assertEquals(expected, text)
        g.repo.close()
    }

    @Test
    fun elTicketDeVariosEquiposVaPorEquipoYCabe() {
        val d = juntosSetup("taller-juntos-ticket-varios")
        val r = d.g.repo
        runBlocking {
            val saleId = r.deliverRepairs(juntosHandoffs(d), PaymentMethods.CASH, 350_000)
            val sale = r.saleById(saleId)!!
            val items = r.saleItems(saleId)
            val orders = r.repairsOfSale(saleId)
            assertEquals(listOf(d.oukitel, d.lenovo), orders.map { it.id })
            val deposits = orders.filter { it.deposit > 0 }.associate { it.id to r.repairDeposits(it) }
            val ouk = orders[0]; val len = orders[1]
            for (design in Ticket.Design.entries) for (paper in listOf(58, 80)) {
                val s = r.settings.value.copy(ticketDesign = design.name, paperWidthMm = paper)
                val t = Ticket.forSale(s, sale, items, repair = ouk, repairs = orders, deposits = deposits)
                // El texto con las líneas partidas unidas otra vez (en 58 mm lo largo sigue en la línea de abajo).
                val raw = t.preview()
                val text = raw.replace(Regex("\\s+"), " ")
                t.lines.forEach { assertTrue(t.aligned(it).length <= t.cols(it.style), "No cabe en $paper mm (${design.title}): '${t.aligned(it)}'") }
                assertTrue(text.contains("Entrega de 2 equipos"), text)
                val e1 = text.indexOf("EQUIPO 1 · OUKITEL C61 Pro"); val e2 = text.indexOf("EQUIPO 2 · Lenovo Tab K10")
                assertTrue(e1 >= 0 && e2 > e1, text)
                // Lo de cada equipo va debajo de su encabezado: la pantalla del OUKITEL en el 1 y la del Lenovo (con su abono) en el 2.
                // Supermercado pone los nombres en mayúsculas.
                val up = text.uppercase(); val p1 = up.indexOf("PANTALLA OUKITEL"); val p2 = up.indexOf("PANTALLA LENOVO")
                assertTrue(p1 in e1..e2 && p2 > e2, text)
                assertTrue(text.indexOf("Abono del") > e2, text)
                assertEquals(2, Regex("Garantía: 30 días, hasta").findAll(text).count(), raw)
                // Una sola reparación en grande (REP-…) no sale: son dos.
                assertFalse(t.lines.any { it.style == Ticket.Style.Big && (it.text.contains(ouk.code) || it.text.contains(len.code)) }, raw)
                // Sin acentos: lo mismo, en letras sencillas.
                val plain = String(t.escPos(ascii = true, openDrawer = false), Charsets.US_ASCII)
                assertTrue(plain.contains("EQUIPO 2 ") && plain.contains("Garantia"), plain)
            }
            // Uno de los dos sin reparar: "Sin garantía" en lo suyo.
            val g2 = juntosSetup("taller-juntos-ticket-sin")
            val r2 = g2.g.repo
            val h = juntosHandoffs(g2)
            val id2 = r2.deliverRepairs(listOf(h[0], h[1].copy(repaired = false, lines = listOf(CartLine(null, "Diagnóstico Lenovo", "", 1.0, 60_000, 0, true, null, false)))), PaymentMethods.CASH, 350_000)
            val o2 = r2.repairsOfSale(id2)
            val t2 = Ticket.forSale(r2.settings.value.copy(paperWidthMm = 58), r2.saleById(id2)!!, r2.saleItems(id2), repairs = o2).preview().replace(Regex("\\s+"), " ")
            assertTrue(t2.contains("Sin garantía"), t2)
            assertTrue(t2.contains("Garantía: 30 días"), t2)
            r2.close()
        }
        r.close()
    }
}
