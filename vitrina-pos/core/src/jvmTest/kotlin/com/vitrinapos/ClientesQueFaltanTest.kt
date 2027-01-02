package com.vitrinapos

import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingSource
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SpaNoShows
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.forgiveNoShows
import com.vitrinapos.data.noShowsOf
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SPA_NOSHOW
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Masajes (94): clientes que faltan. Se cuentan las citas "No vino" de los últimos 6 meses (por la ficha o por el teléfono),
 * menos las perdonadas; la regla de la página de masajes viene apagada y, encendida, pide depósito, no deja reservar en línea
 * o solo avisa.
 */
class ClientesQueFaltanTest {
    private val hour = 3_600_000L
    private val today = Time.startOfDay()

    private class Spa(val r: Repository, val carmen: Long, val masaje: Long)

    private suspend fun spa(name: String): Spa {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory(name).toFile()))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        r.saveSettings(r.currentSettings().copy(businessName = "Spa Armonía", modSpa = true).copy(
            spaOpen = "09:00", spaClose = "19:00", spaBuffer = 0, spaRooms = "Cabina 1,Cabina 2",
            spaTherapists = Therapists.format(listOf(Therapist("Ana", 30), Therapist("Rosa", 25))),
        ))
        r.saveSettings(r.currentSettings().let { s ->
            s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(on = true, slug = "spa-armonia", days = "1,2,3,4,5,6,7",
                open = "09:00", close = "19:00", minHours = 0, maxDays = 30, step = 60, deposit = false, depositPct = 20)))
        })
        val masaje = r.saveProduct(ProductDraft(null, "Masaje relajante 60 min", "", null, null, 0, 180_000, 0.0, 0.0, "servicio", true, false, null, "",
            isService = true, bookSpa = true))
        val carmen = r.saveClient(null, "Carmen Díaz", "809-555-0142", "", "", "", "")
        return Spa(r, carmen, masaje)
    }

    /** Una cita de un día (a las 10) con su estado. */
    private fun Spa.cita(day: Long, status: String, clientId: Long? = carmen, name: String = "Carmen Díaz", phone: String = "809-555-0142", who: String = "Ana"): Long {
        val id = r.applyLocal(Op.SaveAppointment(null, clientId, name, phone, null, "Facial 60 min", null, who, "", day + 10 * hour, 60)).toString().toLong()
        if (status != AppointmentStatus.PENDING) r.applyLocal(Op.SetAppointmentStatus(id, status))
        return id
    }

    private fun Spa.rule(on: Boolean = true, min: Int = 2, action: String = SpaNoShows.DEPOSIT) {
        val s = r.currentSettings()
        r.applyLocal(Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(noShowOn = on, noShowMin = min, noShowDo = action)))))
    }

    private val sevenMonthsAgo = Time.startOfDay(Time.local(today).date.minus(7, DateTimeUnit.MONTH))

    /** Carmen: una falta de hace 7 meses (no cuenta), dos de este mes (una por la página, sin ficha y con su teléfono), una que vino y una cancelada. */
    private fun Spa.historia(): List<Long> {
        cita(sevenMonthsAgo, AppointmentStatus.NO_SHOW)
        val a = cita(Time.addDays(today, -20), AppointmentStatus.NO_SHOW)
        val b = cita(Time.addDays(today, -10), AppointmentStatus.NO_SHOW, clientId = null, phone = "8095550142")
        cita(Time.addDays(today, -5), AppointmentStatus.DONE)
        cita(Time.addDays(today, -3), AppointmentStatus.CANCELLED)
        // Otra clienta que también faltó: no es de Carmen.
        cita(Time.addDays(today, -4), AppointmentStatus.NO_SHOW, clientId = null, name = "Luisa", phone = "8295550199", who = "Rosa")
        return listOf(a, b)
    }

    @Test
    fun cuentaLasFaltasDeLosUltimosSeisMeses() = runBlocking<Unit> {
        val s = spa("faltas-cuenta")
        val ids = s.historia()
        val rec = s.r.noShowsOf(s.carmen, "809-555-0142")
        assertEquals(ids, rec.misses.map { it.id })
        assertEquals(3, rec.total, "las dos faltas y la que vino (la cancelada no cuenta)")
        assertEquals("Faltó 2 de 3 citas", SpaNoShows.ofText(rec.count, rec.total))
        // En la página no hay ficha: se reconoce por el teléfono, escrito como sea.
        assertEquals(2, SpaNoShows.count(s.r, null, "+1 (809) 555-0142"))
        assertEquals(1, SpaNoShows.count(s.r, null, "829-555-0199"))
        assertEquals(0, SpaNoShows.count(s.r, null, "809-555-9999"))
        assertEquals(0, SpaNoShows.count(s.r, null, "12"), "un teléfono muy corto no reconoce a nadie")
        assertEquals("Faltó 1 vez", SpaNoShows.label(1)); assertEquals("Faltó 2 veces", SpaNoShows.label(2))
        // El límite es de 6 meses: la de hace 7 meses no cuenta hoy; contada desde ese día (o dos meses después), sí.
        assertEquals(1, SpaNoShows.count(s.r, s.carmen, "", sevenMonthsAgo + 12 * hour))
        assertEquals(1, SpaNoShows.count(s.r, s.carmen, "", Time.addDays(sevenMonthsAgo, 60)))
    }

    @Test
    fun apagadaNoCambiaNada() = runBlocking<Unit> {
        val s = spa("faltas-apagada")
        s.historia()
        // De entrada la regla está apagada.
        assertFalse(Bookings.conf(s.r.currentSettings(), BookingKind.SPA).noShowOn)
        val next = s.cita(Time.addDays(today, 1), AppointmentStatus.PENDING)
        val list = listOf(s.r.db.agendaQueries.byId(next).executeAsOne())
        assertTrue(SpaNoShows.agendaCounts(s.r, list).isEmpty())
        assertNull(SpaNoShows.warning(s.r, s.carmen, ""))
        assertNull(SpaNoShows.webAction(s.r, BookingKind.SPA, "8095550142"))
        // La reserva por la página entra como siempre (sin depósito).
        val id = s.r.applyLocal(Op.CreateBooking(BookingKind.SPA, Time.addDays(today, 2) + 11 * hour, listOf(s.masaje), "Carmen", "8095550142", withDeposit = false))
            .toString().toLong()
        assertEquals(0, s.r.bookingById(id)!!.deposit)
    }

    @Test
    fun encendidaAvisaEnLaAgendaYEnNuevaCita() = runBlocking<Unit> {
        val s = spa("faltas-agenda")
        s.historia()
        s.rule(min = 2, action = SpaNoShows.WARN)
        val mine = s.cita(Time.addDays(today, 1), AppointmentStatus.PENDING)
        val other = s.cita(Time.addDays(today, 1) + 2 * hour, AppointmentStatus.PENDING, clientId = null, name = "Luisa", phone = "8295550199", who = "Rosa")
        val list = s.r.db.agendaQueries.between(Time.addDays(today, -30), Time.addDays(today, 2)).executeAsList()
        val counts = SpaNoShows.agendaCounts(s.r, list)
        assertEquals(mapOf(mine to 2), counts, "solo la cita por venir de quien llegó al número (no las que ya dicen No vino)")
        assertFalse(other in counts)
        assertEquals(2, SpaNoShows.warning(s.r, s.carmen, ""))
        assertEquals(2, SpaNoShows.warning(s.r, null, "809 555 0142"))
        assertNull(SpaNoShows.warning(s.r, null, "8295550199"), "Luisa faltó una vez: no llega a 2")
        // Con el número en 3, Carmen ya no llega.
        s.rule(min = 3, action = SpaNoShows.WARN)
        assertTrue(SpaNoShows.agendaCounts(s.r, list).isEmpty())
        // "Solo avisarme": la reserva por la página entra normal.
        s.rule(min = 2, action = SpaNoShows.WARN)
        assertEquals(SpaNoShows.WARN, SpaNoShows.webAction(s.r, BookingKind.SPA, "8095550142"))
        val id = s.r.applyLocal(Op.CreateBooking(BookingKind.SPA, Time.addDays(today, 2) + 11 * hour, listOf(s.masaje), "Carmen", "8095550142")).toString().toLong()
        assertEquals(0, s.r.bookingById(id)!!.deposit)
    }

    @Test
    fun laPaginaPideDepositoONoDejaReservar() = runBlocking<Unit> {
        val s = spa("faltas-pagina")
        s.historia()
        val at = Time.addDays(today, 2) + 11 * hour
        fun book(phone: String, withDeposit: Boolean, h: Int = 0) =
            s.r.applyLocal(Op.CreateBooking(BookingKind.SPA, at + h * hour, listOf(s.masaje), "Carmen", phone, withDeposit = withDeposit)).toString().toLong()
        // Pedirle depósito siempre: aunque la página no pide depósito, se le pide el de la página (20 %).
        s.rule(action = SpaNoShows.DEPOSIT)
        val b = s.r.bookingById(book("8095550142", withDeposit = true))!!
        assertEquals(36_000, b.deposit); assertEquals(BookingStatus.HOLD, b.status)
        // Sin poder cobrar en línea, no se reserva (que llame o escriba).
        assertEquals(SpaNoShows.BLOCK_TEXT, assertFailsWith<RuleException> { book("8095550142", withDeposit = false, h = 2) }.message)
        // Otro teléfono: normal, sin depósito.
        assertEquals(0, s.r.bookingById(book("8095550177", withDeposit = true, h = 3))!!.deposit)
        // No dejarlo reservar en línea.
        s.rule(action = SpaNoShows.BLOCK)
        assertEquals(SpaNoShows.BLOCK_TEXT, assertFailsWith<RuleException> { book("809-555-0142", withDeposit = true, h = 4) }.message)
        // En el mostrador sí se le puede reservar.
        s.r.applyLocal(Op.CreateBooking(BookingKind.SPA, at + 5 * hour, listOf(s.masaje), "Carmen", "8095550142", source = BookingSource.COUNTER))
        // La página del lavadero no tiene la regla.
        assertNull(SpaNoShows.webAction(s.r, BookingKind.WASH, "8095550142"))
    }

    @Test
    fun perdonarLasFaltas() = runBlocking<Unit> {
        val s = spa("faltas-perdon")
        val ids = s.historia()
        s.rule(action = SpaNoShows.BLOCK)
        assertEquals(SpaNoShows.BLOCK, SpaNoShows.webAction(s.r, BookingKind.SPA, "8095550142"))
        s.r.forgiveNoShows(s.carmen, ids)
        assertEquals(0, s.r.noShowsOf(s.carmen, "809-555-0142").count)
        assertNull(SpaNoShows.webAction(s.r, BookingKind.SPA, "8095550142"))
        // Las citas siguen diciendo "No vino".
        ids.forEach { assertEquals(AppointmentStatus.NO_SHOW, s.r.db.agendaQueries.byId(it).executeAsOne().status) }
        // Otra vez (otro equipo ya las perdonó): no pasa nada ni se repiten.
        s.r.applyLocal(Op.ForgiveNoShows(s.carmen, ids))
        assertEquals(1L, s.r.db.noShowQueries.pardoned(ids[0]).executeAsOne())
        // Una falta nueva vuelve a contar.
        s.cita(Time.addDays(today, -1), AppointmentStatus.NO_SHOW)
        assertEquals(1, SpaNoShows.count(s.r, s.carmen, ""))
        assertFailsWith<RuleException> { s.r.applyLocal(Op.ForgiveNoShows(s.carmen, emptyList())) }
        // La actividad.
        assertEquals("Perdonó las faltas" to "Carmen Díaz · 2 faltas", SpaNoShows.describe(s.r, Op.ForgiveNoShows(s.carmen, ids)))
    }

    @Test
    fun laOperacionViajaPorLaRedYLaCola() {
        val op = Op.ForgiveNoShows(4, listOf(1, 2))
        assertEquals(listOf(Permission.CLIENTS, Permission.SELL), OpRules.permissionFor(op))
        assertTrue(OfflineQueue.allowed(op))
        assertTrue(SpaNoShows.needsNewPrincipal(op))
        assertFalse(SpaNoShows.needsNewPrincipal(Op.SetAppointmentStatus(1, AppointmentStatus.NO_SHOW)))
        assertEquals(48, NET_LEVEL_SPA_NOSHOW); assertTrue(NET_LEVEL >= NET_LEVEL_SPA_NOSHOW)
        assertTrue("noShowPardon" in RowCodec.tables)
        assertEquals(op, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op)))
    }

    @Test
    fun unEquipoDeAntesNoBorraLaRegla() = runBlocking<Unit> {
        val s = spa("faltas-viejo")
        s.rule(min = 3, action = SpaNoShows.BLOCK)
        // Un equipo de antes cambia el nombre de la página: manda su JSON sin lo de las faltas.
        val viejo = Bookings.encode(Bookings.conf(s.r.currentSettings(), BookingKind.SPA).copy(name = "Spa Nuevo"))
            .replace(Regex(",\"noShowOn\":(true|false)"), "").replace(Regex(",\"noShowMin\":\\d+"), "").replace(Regex(",\"noShowDo\":\"[A-Z]+\""), "")
        assertFalse("noShow" in viejo, viejo)
        s.r.applyLocal(Op.SaveSettings(mapOf("bookingSpa" to viejo)))
        val c = Bookings.conf(s.r.currentSettings(), BookingKind.SPA)
        assertEquals("Spa Nuevo", c.name); assertTrue(c.noShowOn); assertEquals(3, c.noShowMin); assertEquals(SpaNoShows.BLOCK, c.noShowDo)
        // Uno nuevo sí la apaga.
        s.rule(on = false, min = 3, action = SpaNoShows.BLOCK)
        assertFalse(Bookings.conf(s.r.currentSettings(), BookingKind.SPA).noShowOn)
        // Lo que no se entiende se arregla al guardar.
        Bookings.clean(c.copy(noShowMin = 40, noShowDo = "OTRA")).let { assertEquals(10, it.noShowMin); assertEquals(SpaNoShows.DEPOSIT, it.noShowDo) }
    }
}
