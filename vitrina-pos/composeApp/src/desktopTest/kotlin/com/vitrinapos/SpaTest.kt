package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.SpaStatus
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Centro de masajes: paquete que se vende una vez y se va usando con ticket de usadas y disponibles. */
class SpaTest {
    private suspend fun graph(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        g.repo.saveSettings(g.repo.settings.value.copy(modSpa = true, businessName = "Spa Armonía"))
        g.repo.openCashSession(0)
        return g
    }

    private suspend fun AppGraph.pack(sessions: Int, days: Int = 0): com.vitrinapos.db.Product {
        val id = repo.saveProduct(ProductDraft(null, "Relajante 60 min", "", null, null, 0, 1_500_000, 0.0, 0.0, "servicio", true, false, null, "",
            isService = true, sessions = sessions, sessionDays = days))
        return repo.productById(id)!!
    }

    private suspend fun AppGraph.client(): com.vitrinapos.db.Client {
        val id = repo.saveClient(null, "Laura Méndez", "829-555-0172", "", "", "", "", healthNotes = "Alergia al aceite de almendra")
        return repo.clientById(id)!!
    }

    private suspend fun AppGraph.sell(p: com.vitrinapos.db.Product, c: com.vitrinapos.db.Client?, qty: Double = 1.0) =
        repo.recordSale(listOf(CartLine.of(p, qty)), c, 0, PaymentMethods.CASH, 10_000_000, null)

    @Test
    fun paqueteYSesiones(): Unit = runBlocking {
        val g = graph("spa")
        val repo = g.repo
        val p = g.pack(10, 180)
        assertEquals(0.0, p.stock); assertEquals(1L, p.isService)
        val c = g.client()
        assertEquals("Alergia al aceite de almendra", c.healthNotes)
        // Sin cliente no se vende un paquete.
        assertFailsWith<IllegalStateException> { g.sell(p, null) }
        val sale = g.sell(p, c)
        val pack = repo.packagesOfClient(c.id).single()
        assertEquals(10L, pack.sessions); assertEquals(0L, pack.used)
        assertTrue(pack.expiresAt!! > Time.now() + 170 * 86_400_000L)

        // Usa 3 sesiones; el ticket dice usadas y disponibles.
        val ids = (1..3).map { repo.useSession(pack.id, "Ana", "Cabina 2", "Presión media") }
        val now = repo.packageById(pack.id)!!
        assertEquals(3L, now.used)
        val t = Ticket.forSession(repo.settings.value, repo.sessionUse(ids.last())!!, now, c.name).preview()
        assertTrue(t.contains("COMPROBANTE DE SESIÓN"), t)
        assertTrue(Regex("SESIONES USADAS\\s+3").containsMatchIn(t), t)
        assertTrue(Regex("SESIONES DISPONIBLES\\s+7").containsMatchIn(t), t)
        assertTrue(t.contains("3 de 10"))

        // Anular un uso: la sesión vuelve.
        repo.voidSessionUse(ids.last(), "Se marcó por error")
        assertEquals(2L, repo.packageById(pack.id)!!.used)
        assertEquals(SpaStatus.VOID, repo.sessionUse(ids.last())!!.status)

        // Con sesiones usadas, la venta no se anula ni se devuelve el paquete.
        assertFailsWith<IllegalStateException> { repo.voidSale(sale, "Error") }
        val item = repo.saleItems(sale).single()
        assertFailsWith<IllegalStateException> { repo.returnSale(sale, listOf(ReturnLine(item.id, 1.0)), "No le gustó", PaymentMethods.CASH) }

        // Se agota: ya no se puede usar.
        repeat(8) { repo.useSession(pack.id, "Ana", "Cabina 1") }
        assertEquals(0L, repo.packageById(pack.id)!!.let { it.sessions - it.used })
        assertFailsWith<IllegalStateException> { repo.useSession(pack.id, "Ana", "Cabina 1") }
        val last = repo.sessionsOfClient(c.id).first()
        assertTrue(Ticket.forSession(repo.settings.value, last, repo.packageById(pack.id)!!, c.name).preview().contains("Terminó su paquete"))
        repo.close()
    }

    @Test
    fun anularDevolverYVencer(): Unit = runBlocking {
        val g = graph("spa2")
        val repo = g.repo
        val p = g.pack(5)
        val c = g.client()
        // Dos paquetes en una venta: 10 sesiones.
        val sale = g.sell(p, c, 2.0)
        val pack = repo.packagesOfClient(c.id).single()
        assertEquals(10L, pack.sessions)
        // Devuelve uno sin usar: quedan 5.
        val item = repo.saleItems(sale).single()
        repo.returnSale(sale, listOf(ReturnLine(item.id, 1.0)), "Compró de más", PaymentMethods.CASH, authorizedBy = "Admin")
        assertEquals(5L, repo.packageById(pack.id)!!.sessions)

        // Otro paquete sin usar: al anular la venta queda anulado.
        val sale2 = g.sell(p, c)
        val pack2 = repo.packagesOfClient(c.id).first { it.saleId == sale2 }
        repo.voidSale(sale2, "Error")
        assertEquals(SpaStatus.VOID, repo.packageById(pack2.id)!!.status)
        assertFailsWith<IllegalStateException> { repo.useSession(pack2.id, "Ana", "") }

        // Paquete vencido: no se usa.
        repo.driver.execute(null, "UPDATE clientPackage SET expiresAt = ? WHERE id = ?", 2) { bindLong(0, Time.now() - 1000); bindLong(1, pack.id) }
        val e = assertFailsWith<IllegalStateException> { repo.useSession(pack.id, "Ana", "") }
        assertTrue(e.message!!.contains("venció"), e.message)
        repo.close()
    }

    @Test
    fun agendaYComisiones(): Unit = runBlocking {
        val g = graph("agenda")
        val repo = g.repo
        repo.saveSettings(repo.settings.value.copy(spaTherapists = "Ana:30;Carlos:25"))
        val p = g.pack(10)
        val c = g.client()
        g.sell(p, c)
        val pack = repo.packagesOfClient(c.id).single()
        val day = Time.addDays(Time.startOfDay(), 1)
        val at10 = day + 10 * 3_600_000L
        fun cita(start: Long, therapist: String, room: String, packageId: Long? = pack.id, id: Long? = null) =
            com.vitrinapos.data.Op.SaveAppointment(id, c.id, c.name, c.phone, p.id, p.name, packageId, therapist, room, start, 60)
        val a = repo.saveAppointment(cita(at10, "Ana", "Cabina 1"))
        // Ana no puede tener dos citas a la vez, ni la cabina 1 dos clientes.
        assertFailsWith<IllegalStateException> { repo.saveAppointment(cita(at10 + 30 * 60_000L, "Ana", "Cabina 2")) }
        assertFailsWith<IllegalStateException> { repo.saveAppointment(cita(at10 + 30 * 60_000L, "Carlos", "Cabina 1")) }
        // A otra hora o con otra terapeuta y otra cabina, sí.
        val b = repo.saveAppointment(cita(at10 + 30 * 60_000L, "Carlos", "Cabina 2"))
        repo.saveAppointment(cita(at10 + 60 * 60_000L, "Ana", "Cabina 1"))
        // Terminar la cita con paquete usa la sesión.
        repo.setAppointmentStatus(a, com.vitrinapos.data.AppointmentStatus.ARRIVED)
        val useId = repo.setAppointmentStatus(a, com.vitrinapos.data.AppointmentStatus.DONE)
        assertTrue(useId > 0)
        assertEquals(1L, repo.packageById(pack.id)!!.used)
        assertEquals("Ana", repo.sessionUse(useId)!!.therapist)
        assertFailsWith<IllegalStateException> { repo.setAppointmentStatus(a, com.vitrinapos.data.AppointmentStatus.CANCELLED) }
        // Cancelada, ya no ocupa el horario.
        repo.setAppointmentStatus(b, com.vitrinapos.data.AppointmentStatus.CANCELLED)
        repo.saveAppointment(cita(at10 + 30 * 60_000L, "Carlos", "Cabina 2"))
        // Comisión: 1 sesión de Ana a 1,500.00 (15,000 / 10) al 30 %.
        repo.useSession(pack.id, "Carlos", "Cabina 2")
        val report = repo.therapistReport(Time.startOfMonth(), Long.MAX_VALUE).associateBy { it.name }
        assertEquals(1, report["Ana"]!!.sessions)
        assertEquals(150_000L, report["Ana"]!!.value)
        assertEquals(45_000L, report["Ana"]!!.commission)
        assertEquals(37_500L, report["Carlos"]!!.commission)
        // La hora se escribe como en la calle.
        assertEquals(14 * 60 + 30, com.vitrinapos.ui.screens.parseTime("2:30 pm")!! / 60_000)
        assertEquals(14 * 60 + 30, com.vitrinapos.ui.screens.parseTime("2:30")!! / 60_000)
        assertEquals(10 * 60, com.vitrinapos.ui.screens.parseTime("10")!! / 60_000)
        repo.close()
    }

    @Test
    fun regaloRecordatorioYReporte(): Unit = runBlocking {
        val g = graph("spa-c")
        val repo = g.repo
        val p = g.pack(4, 90)
        val laura = g.client()
        // Un consumidor final le regala un paquete a Laura.
        repo.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 10_000_000, null, giftClientId = laura.id, giftFrom = "Su esposo")
        val pack = repo.packagesOfClient(laura.id).single()
        assertEquals("Su esposo", pack.giftFrom)
        val t = Ticket.forGift(repo.settings.value, pack, laura.name).preview()
        assertTrue(t.contains("TARJETA DE REGALO") && t.contains("Para: Laura Méndez") && t.contains("De parte de: Su esposo") && t.contains("4 sesiones"), t)
        // Recordatorio enviado.
        val start = Time.addDays(Time.startOfDay(), 1) + 11 * 3_600_000L
        val a = repo.saveAppointment(com.vitrinapos.data.Op.SaveAppointment(null, laura.id, laura.name, laura.phone, p.id, p.name, pack.id, "Ana", "Cabina 1", start, 60))
        repo.markReminded(a)
        assertTrue(repo.appointment(a)!!.remindedAt != null)
        // Reporte: 3 sesiones usadas, 1 prepagada por dar (valor 15,000 / 4 = 3,750), 1 regalo vendido; Laura queda "para renovar".
        repeat(3) { repo.useSession(pack.id, "Ana", "Cabina 1") }
        val r = repo.spaReport(Time.startOfMonth(), Long.MAX_VALUE)
        assertEquals(3, r.sessions)
        assertEquals(1, r.packagesSold); assertEquals(1, r.gifts)
        assertEquals(1L, r.prepaidSessions); assertEquals(375_000L, r.prepaidValue)
        assertEquals(listOf(laura.id), r.toRenew.map { it.first.id })
        assertTrue(r.expiring.isEmpty(), "vence en 90 días: todavía no sale en «vencen pronto»")
        repo.close()
    }
}
