package com.vitrinapos

import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Hr
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SpaAgenda
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.decideLeave
import com.vitrinapos.data.saveLeave
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SPA_AGENDA
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

/**
 * Masajes: agenda más clara, la próxima cita y vacaciones. Las horas bloqueadas y las vacaciones o permisos aprobados de un
 * terapeuta no dejan darle citas ni se ofrecen en la página de reservas (la misma cuenta en el equipo y en la nube); las
 * citas repetidas se agendan una por una y dicen cuál no cupo.
 */
class MasajesAgendaTest {
    private val hour = 3_600_000L
    /** Pasado mañana (las pruebas no dependen de la hora en que corren: "ahora" es hoy a las 12 de la noche). */
    private val day = Time.addDays(Time.startOfDay(), 2)
    private val now = Time.startOfDay()

    private class Spa(val r: Repository, val rosa: Long, val masaje: Long)

    private suspend fun spa(name: String): Spa {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory(name).toFile()))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val rosa = r.saveUser(null, "Rosa Díaz", "5678", Roles.CASHIER, true)
        r.saveSettings(r.currentSettings().copy(businessName = "Spa Armonía", modSpa = true).copy(
            spaOpen = "09:00", spaClose = "19:00", spaBuffer = 0, spaRooms = "Cabina 1,Cabina 2",
            spaTherapists = Therapists.format(listOf(Therapist("Ana", 30), Therapist("Carlos", 25), Therapist("Rosa", 25, userId = rosa))),
        ))
        r.saveSettings(r.currentSettings().let { s ->
            s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(on = true, slug = "spa-armonia", days = "1,2,3,4,5,6,7",
                open = "09:00", close = "19:00", minHours = 0, maxDays = 30, step = 60)))
        })
        val masaje = r.saveProduct(ProductDraft(null, "Masaje relajante 60 min", "", null, null, 0, 180_000, 0.0, 0.0, "servicio", true, false, null, "",
            isService = true, bookSpa = true))
        return Spa(r, rosa, masaje)
    }

    private fun cita(who: String, at: Long, room: String = "", client: String = "Laura Méndez", clientId: Long? = null) =
        Op.SaveAppointment(null, clientId, client, "", null, "Masaje relajante 60 min", null, who, room, at, 60)

    private suspend fun Spa.slots(therapist: String) =
        r.bookingSlots(BookingKind.SPA, Time.local(day).date, listOf(masaje), therapist, now).associate { Time.local(it.startAt).hour to it.free }

    @Test
    fun laFichaDelTerapeutaSeGuardaSinCambiarLoDeAntes() {
        // Lo de antes queda igual (un equipo de antes lo lee como siempre).
        assertEquals("Ana:30;Carlos:25:09.00-17.00:13.00", Therapists.format(Therapists.parse("Ana:30;Carlos:25:09.00-17.00:13.00")))
        val list = listOf(Therapist("Rosa", 25, userId = 7), Therapist("Ana", 30, 9 * 60, 17 * 60, 13 * 60, userId = 12), Therapist("Luis", 20, 9 * 60, 17 * 60, userId = 3))
        val text = Therapists.format(list)
        assertEquals("Rosa:25:::u7;Ana:30:09.00-17.00:13.00:u12;Luis:20:09.00-17.00::u3", text)
        assertEquals(list, Therapists.parse(text))
    }

    @Test
    fun unEquipoDeAntesNoQuitaLaFichaDelTerapeuta() = runBlocking<Unit> {
        val s = spa("ma-ficha")
        val r = s.r
        fun rosa() = Therapists.parse(r.currentSettings().spaTherapists).first { it.name == "Rosa" }
        // Un equipo de la 1.111.1 le cambia la comisión a Rosa y agrega a Luis: manda la lista sin ":u" (no la conoce).
        r.applyLocal(Op.SaveSettings(mapOf("spaTherapists" to "Ana:30;Carlos:25;Rosa:40:09.00-17.00;Luis:20")))
        assertEquals(Therapist("Rosa", 40, 9 * 60, 17 * 60, userId = s.rosa), rosa())
        assertEquals(listOf("Ana", "Carlos", "Rosa", "Luis"), Therapists.parse(r.currentSettings().spaTherapists).map { it.name })
        // Lo mismo si llega por la cola sin internet o por la red del local (la operación es la misma).
        r.applyLocal(Op.SaveSettings(mapOf("spaTherapists" to "Rosa:35;Ana:30")), device = "Caja vieja")
        assertEquals(s.rosa, rosa().userId); assertEquals(35, rosa().pct)
        // Uno nuevo que le quita la ficha a propósito, sí se la quita (y se guarda sin la marca).
        r.updateSettings { st -> st.copy(spaTherapists = Therapists.format(Therapists.parse(st.spaTherapists).map { it.copy(userId = null) })) }
        assertNull(rosa().userId)
        assertEquals("Rosa:35;Ana:30", r.currentSettings().spaTherapists)
        // Y después uno de antes no la devuelve (ya no la tenía).
        r.applyLocal(Op.SaveSettings(mapOf("spaTherapists" to "Rosa:30;Ana:30")))
        assertNull(rosa().userId)
        // Uno nuevo que se la pone a otro y deja a los demás como estaban.
        r.updateSettings { st -> st.copy(spaTherapists = Therapists.format(Therapists.parse(st.spaTherapists).map { if (it.name == "Ana") it.copy(userId = s.rosa) else it })) }
        assertEquals("Rosa:30;Ana:30:::u${s.rosa}", r.currentSettings().spaTherapists)
        // Lo que manda un equipo nuevo: la marca solo en el que la perdió; uno de antes lo lee igual.
        val marked = Therapists.markUnlinked("Ana:30:09.00-17.00:13.00:u4;Rosa:25:::u7;Luis:20:09.00-17.00::u3;Carla:20",
            "Ana:30:09.00-17.00:13.00;Rosa:25:::u7;Luis:20:09.00-17.00;Carla:20")
        assertEquals("Ana:30:09.00-17.00:13.00:u;Rosa:25:::u7;Luis:20:09.00-17.00::u;Carla:20", marked)
        assertEquals(listOf(null, 7L, null, null), Therapists.parse(marked).map { it.userId })
        assertEquals("Ana:30:09.00-17.00:13.00;Rosa:25:::u7;Luis:20:09.00-17.00;Carla:20",
            Therapists.keepFichas("Ana:30:09.00-17.00:13.00:u4;Rosa:25:::u7;Luis:20:09.00-17.00::u3", marked))
        // Sin nada que conservar, llega igual.
        assertEquals("Ana:30;Carlos:25", Therapists.keepFichas("", "Ana:30;Carlos:25"))
        assertEquals("Ana:30;Carlos:25", Therapists.markUnlinked("Ana:30", "Ana:30;Carlos:25"))
    }

    @Test
    fun horasBloqueadasNoDanCitasNiSeOfrecenEnLaPagina() = runBlocking<Unit> {
        val s = spa("ma-bloqueo")
        val r = s.r
        val id = r.saveSpaBlock("Carlos", day + 14 * hour, day + 16 * hour, "Cita médica")
        val e = assertFailsWith<RuleException> { r.saveAppointment(cita("Carlos", day + 15 * hour)) }
        assertTrue("Carlos tiene bloqueado" in e.message!! && "Cita médica" in e.message!!, e.message)
        // Con otra terapeuta sí, y con Carlos fuera de esas horas también.
        r.saveAppointment(cita("Ana", day + 15 * hour))
        r.saveAppointment(cita("Carlos", day + 16 * hour))
        // La página no ofrece a Carlos de 1 a 4 (una cita de 60 min a la 1 se cruzaría con las 2).
        val slots = s.slots("Carlos")
        assertTrue(slots[12]!!); assertFalse(slots[14]!!); assertFalse(slots[15]!!)
        assertFalse(slots[16]!!) // ya tiene cita
        assertTrue(slots[17]!!)
        // Sin elegir terapeuta, a las 2 todavía hay (Rosa).
        assertTrue(s.slots("")[14]!!)
        // Se ve en la agenda y se quita tocándolo.
        val off = r.spaOff(day, Time.addDays(day, 1)).single()
        assertEquals(id, off.blockId); assertEquals("Carlos tiene bloqueado de 2:00 p. m. a 4:00 p. m. (Cita médica)", SpaAgenda.text(off, true))
        r.removeSpaBlock(id)
        assertTrue(r.spaOff(day, Time.addDays(day, 1)).isEmpty())
        r.saveAppointment(cita("Carlos", day + 14 * hour))
        // Todo el día.
        r.saveSpaBlock("Ana", Time.addDays(day, 1), Time.addDays(day, 2), "")
        assertEquals("bloqueado todo el día", SpaAgenda.short(r.spaOff(Time.addDays(day, 1), Time.addDays(day, 2)).single(), true))
        assertFailsWith<RuleException> { r.saveSpaBlock("", day, day + hour, "") }
        assertFailsWith<RuleException> { r.saveSpaBlock("Ana", day + hour, day, "") }
        // Viaja por la red y espera en la cola sin internet; un principal de antes no lo entiende (nivel 46).
        assertTrue("spaBlock" in RowCodec.tables)
        assertTrue(OfflineQueue.allowed(Op.SaveSpaBlock("Ana", day, day + hour)) && OfflineQueue.allowed(Op.RemoveSpaBlock(1)))
        assertEquals(46, NET_LEVEL_SPA_AGENDA); assertTrue(NET_LEVEL >= NET_LEVEL_SPA_AGENDA)
        assertTrue(SpaAgenda.needsNewPrincipal(Op.SaveSpaBlock("Ana", day, day + hour)))
        assertFalse(SpaAgenda.needsNewPrincipal(cita("Ana", day)))
    }

    @Test
    fun lasVacacionesAprobadasTapanLaAgendaSinDecirLoPrivado() = runBlocking<Unit> {
        val s = spa("ma-vacaciones")
        val r = s.r
        val d = Time.local(day).date
        val to = Time.local(Time.addDays(day, 2)).date
        // Un pedido (sin aprobar) no tapa nada.
        r.saveLeave(s.rosa, Hr.PERSONAL, d, to, 3, false, "Asunto de familia", request = true)
        assertTrue(r.spaOff(day, Time.addDays(day, 1)).isEmpty())
        r.saveAppointment(cita("Rosa", day + 10 * hour, client = "María Gómez"))
        // Aprobado: ya no se le dan citas esos días (la que tenía sigue ahí para moverla).
        val leave = r.db.payrollQueries.leaves().executeAsList().single()
        r.decideLeave(leave.id, true)
        val e = assertFailsWith<RuleException> { r.saveAppointment(cita("Rosa", day + 12 * hour)) }
        assertTrue("Rosa no está disponible hasta el" in e.message!!, e.message)
        // Lo privado (el tipo y la nota) no sale en lo que dicen las reglas.
        assertFalse("permiso" in e.message!!.lowercase() || "familia" in e.message!!.lowercase())
        val off = r.spaOff(day, Time.addDays(day, 1)).single()
        assertTrue(off.isLeave)
        assertTrue(SpaAgenda.text(off, showKind = false, now = now).startsWith("Rosa no está disponible hasta el"))
        assertTrue(SpaAgenda.text(off, showKind = true, now = now).startsWith("Rosa está de permiso hasta el"))
        assertEquals("🚫 no disponible", SpaAgenda.short(off, false))
        // La página no ofrece a Rosa esos días; a los demás sí.
        assertTrue(s.slots("Rosa").values.none { it })
        assertTrue(s.slots("Ana").values.any { it })
        // El día después de sus vacaciones vuelve a tener horas.
        r.saveAppointment(cita("Rosa", Time.addDays(day, 3) + 10 * hour))
        // Un terapeuta sin ficha no se ve afectado.
        r.saveAppointment(cita("Carlos", day + 12 * hour))
    }

    @Test
    fun laProximaYLasRepetidas() = runBlocking<Unit> {
        val s = spa("ma-repetidas")
        val r = s.r
        val first = r.saveAppointment(cita("Ana", day + 10 * hour, "Cabina 2"))
        // Dentro de 1 semana a la misma hora: libre.
        val one = r.proposeNext(first, 1, now)!!
        assertTrue(one.exact); assertEquals(Time.addDays(day, 7) + 10 * hour, one.startAt); assertEquals("Cabina 2", one.room)
        // Dentro de 2 semanas Ana ya tiene cita a las 10: la primera libre ese día con Ana (y lo dice).
        r.saveAppointment(cita("Ana", Time.addDays(day, 14) + 10 * hour, "Cabina 1", client = "José Martínez"))
        val two = r.proposeNext(first, 2, now)!!
        assertFalse(two.exact)
        assertEquals(Time.addDays(day, 14) + 9 * hour, two.startAt)
        assertTrue("Ana ya tiene cita" in two.why, two.why)
        // Repetir cada semana 4 citas; la 3.ª semana Ana está bloqueada todo el día: se dice cuál y se agendan las demás.
        r.saveSpaBlock("Ana", Time.addDays(day, 21), Time.addDays(day, 22), "Diligencia")
        val base = cita("Ana", day + 10 * hour, "Cabina 2")
        val res = r.scheduleRepeats(base, firstWeeks = 1, everyWeeks = 1, count = 4, fallback = false, now = now)
        // Sin buscar otra hora (Nueva cita → Repetir), la 2.ª semana (Ana ocupada a las 10) tampoco cabe.
        assertEquals(2, res.created.size)
        assertEquals(listOf(Time.addDays(day, 14), Time.addDays(day, 21)), res.failed.map { it.first })
        assertTrue("Ana ya tiene una cita" in res.failed[0].second, res.failed[0].second)
        assertTrue("Ana tiene bloqueado" in res.failed[1].second, res.failed[1].second)
        assertEquals(listOf(Time.addDays(day, 7), Time.addDays(day, 28)).map { it + 10 * hour }, res.created.map { r.appointment(it)!!.startAt })
        assertTrue(r.appointmentsBetween(Time.addDays(day, 14), Time.addDays(day, 15)).none { it.clientName == "Laura Méndez" })
        // Con [fallback] (¿Agendamos la próxima?), la 5.ª semana ocupada a las 10 pasa a la primera libre.
        r.saveAppointment(cita("Ana", Time.addDays(day, 35) + 10 * hour, "Cabina 1", client = "Pedro Rosario"))
        val more = r.scheduleRepeats(base, firstWeeks = 5, everyWeeks = 1, count = 1, fallback = true, now = now)
        assertEquals(1, more.created.size)
        assertEquals(Time.addDays(day, 35) + 9 * hour, r.appointment(more.created.single())!!.startAt)
        // Si ese día no hay ninguna hora, no se agenda.
        r.saveSpaBlock("Ana", Time.addDays(day, 42), Time.addDays(day, 43), "")
        val none = r.scheduleRepeats(base, firstWeeks = 6, everyWeeks = 1, count = 1, fallback = true, now = now)
        assertTrue(none.created.isEmpty()); assertEquals("Ana no tiene hora libre ese día", none.failed.single().second)
    }

    @Test
    fun lasVecesQueNoVinoYLosIconos() = runBlocking<Unit> {
        val s = spa("ma-novino")
        val r = s.r
        val luis = r.saveClient(null, "Luis Mota", "809-555-0111", "", "", "", "", healthNotes = "Hipertensión")
        val past = Time.addDays(Time.startOfDay(), -14)
        val a1 = r.saveAppointment(cita("Carlos", past + 11 * hour, client = "Luis Mota", clientId = luis))
        r.setAppointmentStatus(a1, AppointmentStatus.NO_SHOW)
        val a2 = r.saveAppointment(cita("Carlos", day + 11 * hour, client = "Luis Mota", clientId = luis))
        r.setAppointmentStatus(a2, AppointmentStatus.NO_SHOW)
        val list = r.appointmentsBetween(past, Time.addDays(day, 1))
        val info = r.agendaInfo(list)
        assertEquals(1, info.noShowNth[a1]); assertEquals(2, info.noShowNth[a2])
        assertTrue(luis in info.healthClients)
        assertEquals("Por confirmar", AppointmentStatus.label(AppointmentStatus.PENDING))
    }
}
