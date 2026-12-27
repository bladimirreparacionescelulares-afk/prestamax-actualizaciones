package com.vitrinapos

import com.vitrinapos.data.ApptExtra
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingSource
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SpaExtra
import com.vitrinapos.data.SpaExtras
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.saveSpaExtra
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SPA_EXTRAS
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Masajes: extras dentro de la cita (95). Los extras de cada servicio suman precio y, si llevan tiempo, alargan la cita: los
 * choques, el almuerzo y las horas bloqueadas usan esa duración; al cobrar sale cada extra como su línea (con el ITBIS del
 * servicio) y la comisión los incluye. Un equipo de antes no le quita los extras a una cita al guardarla.
 */
class MasajesExtrasTest {
    private val hour = 3_600_000L
    private val min = 60_000L
    /** Pasado mañana (las pruebas no dependen de la hora en que corren: "ahora" es hoy a las 12 de la noche). */
    private val day = Time.addDays(Time.startOfDay(), 2)
    private val now = Time.startOfDay()

    private class Spa(val r: Repository, val masaje: Long, val facial: Long, val piedras: SpaExtra, val aroma: SpaExtra, val quince: SpaExtra)

    private suspend fun spa(name: String): Spa {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory(name).toFile()))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        r.saveSettings(r.currentSettings().copy(businessName = "Spa Armonía", modSpa = true).copy(
            spaOpen = "09:00", spaClose = "19:00", spaBuffer = 0, spaRooms = "Cabina 1,Cabina 2",
            spaTherapists = Therapists.format(listOf(Therapist("Ana", 30), Therapist("Carlos", 25, 9 * 60, 19 * 60, 13 * 60))),
        ))
        r.saveSettings(r.currentSettings().let { s ->
            s.copy(bookingSpa = Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(on = true, slug = "spa-armonia", days = "1,2,3,4,5,6,7",
                open = "09:00", close = "19:00", minHours = 0, maxDays = 30, step = 60, confirm = false)))
        })
        fun svc(n: String, price: Long, taxable: Boolean = true, rate: Double? = null) = ProductDraft(null, n, "", null, null, 0, price, 0.0, 0.0, "servicio",
            taxable, false, null, "", isService = true, bookSpa = true, taxRate = rate)
        val masaje = r.saveProduct(svc("Relajante 60 min", 250_000, rate = 16.0))
        val facial = r.saveProduct(svc("Facial 60 min", 200_000, taxable = false))
        // Un mismo número de base: con newId() en cada uno (hora + número al azar), dos podían salir iguales y uno pisaba al otro.
        val id = SpaExtras.newId()
        val piedras = SpaExtra(id, "Piedras calientes", 40_000, 0, listOf(masaje, facial))
        val aroma = SpaExtra(id + 1, "Aromaterapia", 25_000, 0, listOf(masaje))
        val quince = SpaExtra(id + 2, "15 minutos más", 60_000, 15, listOf(masaje))
        listOf(piedras, aroma, quince).forEach { r.saveSpaExtra(it) }
        return Spa(r, masaje, facial, piedras, aroma, quince)
    }

    private fun Spa.cita(who: String, at: Long, extras: List<ApptExtra>? = emptyList(), minutes: Int = 60 + SpaExtras.minutes(extras.orEmpty()), room: String = "",
                         id: Long? = null, packageId: Long? = null, clientId: Long? = null) =
        Op.SaveAppointment(id, clientId, "Laura Méndez", "", masaje, "Relajante 60 min", packageId, who, room, at, minutes, extras = extras)

    @Test
    fun losExtrasDeLosServicios() = runBlocking<Unit> {
        val s = spa("ex-servicios")
        val r = s.r
        // Un extra puede estar en varios servicios; cada servicio ve los suyos en el orden en que se crearon.
        assertEquals(listOf("Piedras calientes", "Aromaterapia", "15 minutos más"), SpaExtras.forService(SpaExtras.all(r), s.masaje).map { it.name })
        assertEquals(listOf("Piedras calientes"), SpaExtras.forService(SpaExtras.all(r), s.facial).map { it.name })
        assertEquals("+RD$400 · sin tiempo extra", SpaExtras.detail(s.piedras, "RD$"))
        assertEquals("+RD$600 · +15 min", SpaExtras.detail(s.quince, "RD$"))
        // Cambiar: el precio y en qué servicios va.
        r.saveSpaExtra(s.aroma.copy(price = 30_000, services = listOf(s.masaje, s.facial)))
        assertEquals(30_000, SpaExtras.all(r).single { it.id == s.aroma.id }.price)
        assertEquals(2, SpaExtras.forService(SpaExtras.all(r), s.facial).size)
        // Reglas.
        assertFailsWith<RuleException> { r.saveSpaExtra(SpaExtra(SpaExtras.newId(), " ", 100, 0, listOf(s.masaje))) }
        assertFailsWith<RuleException> { r.saveSpaExtra(SpaExtra(SpaExtras.newId(), "Exfoliación", 100, 0, emptyList())) }
        assertFailsWith<RuleException> { r.saveSpaExtra(SpaExtra(SpaExtras.newId(), "Exfoliación", -1, 0, listOf(s.masaje))) }
        assertFailsWith<RuleException> { r.saveSpaExtra(SpaExtra(SpaExtras.newId(), "Exfoliación", 100, 500, listOf(s.masaje))) }
        val dup = assertFailsWith<RuleException> { r.saveSpaExtra(SpaExtra(SpaExtras.newId(), "piedras calientes", 100, 0, listOf(s.masaje))) }
        assertEquals("Ya hay un extra que se llama piedras calientes en ese servicio", dup.message)
        // Quitar (y quitarlo otra vez desde otro equipo no da error).
        r.saveSpaExtra(s.aroma, remove = true)
        r.saveSpaExtra(s.aroma, remove = true)
        assertEquals(listOf("Piedras calientes", "15 minutos más"), SpaExtras.all(r).map { it.name })
        // Viaja por la red y espera en la cola sin internet; un principal de antes no lo entiende (nivel 49).
        val op = Op.SaveSpaExtra(1, "X", 1, 0, listOf(s.masaje))
        assertTrue(OfflineQueue.allowed(op))
        assertEquals(listOf(Permission.CATALOG_EDIT), OpRules.permissionFor(op))
        assertEquals(49, NET_LEVEL_SPA_EXTRAS); assertTrue(NET_LEVEL >= NET_LEVEL_SPA_EXTRAS)
        assertTrue(SpaExtras.needsNewPrincipal(op))
        // Los números de los extras caben en la página web (JavaScript) y no se repiten entre dos equipos.
        assertTrue(SpaExtras.newId() < (1L shl 53))
    }

    @Test
    fun laCitaDuraLoQueDaConLosExtras() = runBlocking<Unit> {
        val s = spa("ex-duracion")
        val r = s.r
        val extras = listOf(SpaExtras.snapshot(s.piedras), SpaExtras.snapshot(s.quince))
        val id = r.saveAppointment(s.cita("Ana", day + 10 * hour, extras, room = "Cabina 1"))
        val a = r.appointment(id)!!
        assertEquals(75, a.minutes.toInt())
        assertEquals(extras, SpaExtras.of(a))
        assertEquals("+ Piedras calientes, 15 min más", SpaExtras.agendaText(a))
        assertEquals(100_000, SpaExtras.price(a)); assertEquals(15, SpaExtras.minutes(a))
        // Ana está ocupada hasta las 11:15: a las 11:00 choca; a las 11:15, no. La cabina también.
        val e = assertFailsWith<RuleException> { r.saveAppointment(s.cita("Ana", day + 11 * hour)) }
        assertTrue("10:00 a. m. a 11:15 a. m." in e.message!!, e.message)
        assertFailsWith<RuleException> { r.saveAppointment(s.cita("Carlos", day + 11 * hour, room = "Cabina 1")) }
        r.saveAppointment(s.cita("Ana", day + 11 * hour + 15 * min))
        // El almuerzo de Carlos (1:00 p. m.): con 15 min más ya no cabe a las 12:00; sin extras, sí.
        assertFailsWith<RuleException> { r.saveAppointment(s.cita("Carlos", day + 12 * hour, listOf(SpaExtras.snapshot(s.quince)))) }
        r.saveAppointment(s.cita("Carlos", day + 12 * hour))
        // Las horas bloqueadas también: Ana bloqueada de 4:00 a 5:00, a las 3:00 con 15 min más ya no cabe.
        r.saveSpaBlock("Ana", day + 16 * hour, day + 17 * hour, "Diligencia")
        assertFailsWith<RuleException> { r.saveAppointment(s.cita("Ana", day + 15 * hour, listOf(SpaExtras.snapshot(s.quince)))) }
        // Una duración que no alcanza para los extras no se guarda.
        assertFailsWith<RuleException> { r.saveAppointment(s.cita("Ana", day + 17 * hour, extras, minutes = 10)) }
        // Las repetidas y "¿Agendamos la próxima?" usan la duración con extras y llevan los mismos extras.
        val rep = r.scheduleRepeats(s.cita("Ana", day + 10 * hour, extras, room = "Cabina 1"), 1, 1, 1, fallback = false, now = now)
        assertEquals(extras, SpaExtras.of(r.appointment(rep.created.single())!!))
        assertEquals(75L, r.appointment(rep.created.single())!!.minutes)
    }

    @Test
    fun unEquipoDeAntesNoLeQuitaLosExtras() = runBlocking<Unit> {
        val s = spa("ex-antes")
        val r = s.r
        val extras = listOf(SpaExtras.snapshot(s.piedras), SpaExtras.snapshot(s.quince))
        val id = r.saveAppointment(s.cita("Ana", day + 10 * hour, extras))
        // Un equipo de antes cambia la hora (por la cola o la red del local): manda la cita sin extras (no los conoce).
        r.applyLocal(s.cita("Ana", day + 14 * hour, extras = null, minutes = 75, id = id), device = "Caja vieja")
        val a = r.appointment(id)!!
        assertEquals(day + 14 * hour, a.startAt)
        assertEquals(extras, SpaExtras.of(a))
        // Lo que manda un equipo de antes no lleva la lista (null); el principal de antes no recibe una cita con extras (49).
        val json = Op.json.encodeToString(Op.serializer(), s.cita("Ana", day, extras = null))
        assertNull(Op.json.decodeFromString(Op.serializer(), json).let { (it as Op.SaveAppointment).extras })
        assertTrue(SpaExtras.needsNewPrincipal(s.cita("Ana", day, extras)))
        assertFalse(SpaExtras.needsNewPrincipal(s.cita("Ana", day, emptyList())))
        assertFalse(SpaExtras.needsNewPrincipal(s.cita("Ana", day, null)))
        // Uno nuevo que se los quita a propósito, sí se los quita.
        r.saveAppointment(s.cita("Ana", day + 14 * hour, emptyList(), id = id))
        assertTrue(SpaExtras.of(r.appointment(id)!!).isEmpty())
        // El precio de un extra que cambia después no cambia la cita.
        r.saveAppointment(s.cita("Ana", day + 14 * hour, extras, id = id))
        r.saveSpaExtra(s.piedras.copy(price = 50_000))
        assertEquals(40_000, SpaExtras.of(r.appointment(id)!!).first().price)
        assertEquals(listOf(40_000L, 60_000L), SpaExtras.pick(SpaExtras.all(r), SpaExtras.of(r.appointment(id)!!), setOf(s.quince.id, s.piedras.id)).map { it.price })
        assertEquals(50_000L, SpaExtras.pick(SpaExtras.all(r), emptyList(), setOf(s.piedras.id)).single().price)
        // La columna viaja por la red (un equipo que se actualiza vuelve a pedir las citas).
        assertTrue(RowCodec.tables["appointment"]!!.cols.any { it.first == "extras" })
    }

    @Test
    fun alCobrarCadaExtraEsUnaLineaYLaComisionLosIncluye() = runBlocking<Unit> {
        val s = spa("ex-cobro")
        val r = s.r
        val extras = listOf(SpaExtras.snapshot(s.piedras), SpaExtras.snapshot(s.quince))
        val id = r.saveAppointment(s.cita("Ana", day + 10 * hour, extras))
        r.setAppointmentStatus(id, AppointmentStatus.DONE)
        val a = r.appointment(id)!!
        val product = r.db.productQueries.selectById(s.masaje).executeAsOne()
        // El servicio y cada extra en su línea, con el ITBIS del servicio (16 %).
        val lines = SpaExtras.cartLines(a, product)
        assertEquals(listOf("Relajante 60 min", "Piedras calientes", "15 minutos más"), lines.map { it.name })
        assertEquals(listOf(250_000L, 40_000L, 60_000L), lines.map { it.price })
        assertTrue(lines.all { it.taxable && it.taxRate == 16.0 && it.service })
        r.openCashSession(0)
        val sale = r.recordSale(lines, null, 0, PaymentMethods.CASH, 350_000, null)
        val items = r.db.saleQueries.itemsBySale(sale).executeAsList()
        assertEquals(3, items.size)
        assertEquals(350_000L, items.sumOf { Math.round(it.price * it.qty) })
        assertTrue(items.all { it.taxRate == 16.0 && it.taxable == 1L })
        // Un servicio exento: sus extras también.
        val facial = r.db.productQueries.selectById(s.facial).executeAsOne()
        assertTrue(SpaExtras.cartLines(a.copy(productId = s.facial), facial).none { it.taxable })
        // Comisión de Ana (30 %): el servicio con los extras (RD$3,500).
        val rep = r.therapistReport(day, Time.addDays(day, 1)).single { it.name == "Ana" }
        assertEquals(1, rep.sessions); assertEquals(350_000, rep.value); assertEquals(105_000, rep.commission)
    }

    @Test
    fun conPaqueteLaSesionCubreElServicioYLosExtrasSeCobran() = runBlocking<Unit> {
        val s = spa("ex-paquete")
        val r = s.r
        val pack = r.saveProduct(ProductDraft(null, "Paquete 4 relajantes", "", null, null, 0, 800_000, 0.0, 0.0, "servicio", true, false, null, "",
            isService = true, sessions = 4, taxRate = 16.0))
        val luis = r.saveClient(null, "Luis Mota", "809-555-0111", "", "", "", "")
        r.db.spaQueries.insertPackage(luis, pack, null, "Paquete 4 relajantes", 4, null, now)
        // (Por su cliente: last_insert_rowid() puede venir de otra conexión de la base.)
        val pkg = r.packagesOfClient(luis).single().id
        val id = r.saveAppointment(s.cita("Carlos", day + 10 * hour, listOf(SpaExtras.snapshot(s.piedras)), packageId = pkg, clientId = luis))
        assertTrue(r.setAppointmentStatus(id, AppointmentStatus.DONE) > 0)
        val a = r.appointment(id)!!
        // Se usa la sesión del paquete y se cobra solo el extra.
        assertEquals(1L, r.packageById(pkg)!!.used)
        val lines = SpaExtras.cartLines(a, r.db.productQueries.selectById(s.masaje).executeAsOne())
        assertEquals(listOf("Piedras calientes" to 40_000L), lines.map { it.name to it.price })
        // Comisión de Carlos (25 %): la sesión del paquete (RD$2,000) más el extra (RD$400); una sola sesión.
        val rep = r.therapistReport(Time.startOfDay(), Time.addDays(day, 1)).single { it.name == "Carlos" }
        assertEquals(1, rep.sessions); assertEquals(240_000, rep.value); assertEquals(60_000, rep.commission)
    }

    @Test
    fun laReservaConExtras() = runBlocking<Unit> {
        val s = spa("ex-reserva")
        val r = s.r
        val date = Time.local(day).date
        suspend fun free(extras: List<Long>) = r.bookingSlots(BookingKind.SPA, date, listOf(s.masaje), "Ana", now, extras).associate { Time.local(it.startAt).hour to it.free }
        // Ana tiene cita a las 11: con 60 min a las 10 cabe; con 15 min más, no (las horas se buscan con los extras).
        r.saveAppointment(s.cita("Ana", day + 11 * hour))
        assertTrue(free(emptyList())[10]!!)
        assertFalse(free(listOf(s.quince.id))[10]!!)
        assertTrue(free(listOf(s.piedras.id))[10]!!)
        // Hacerla: el total y los minutos con extras; la cita lleva sus extras.
        val id = r.createBooking(Op.CreateBooking(BookingKind.SPA, day + 14 * hour, listOf(s.masaje), "Laura Méndez", "8095550142",
            therapist = "Ana", source = BookingSource.COUNTER, extras = listOf(s.piedras.id, s.quince.id)))
        val b = r.bookingById(id)!!
        assertEquals(350_000, b.total); assertEquals(75, b.minutes)
        assertEquals(listOf("Relajante 60 min", "Piedras calientes", "15 minutos más"), WashItems.parse(b.items).map { it.name })
        val a = r.appointment(b.appointmentId!!)!!
        assertEquals(75L, a.minutes); assertEquals(listOf(s.piedras.id, s.quince.id), SpaExtras.of(a).map { it.id })
        // Un extra de otro servicio (o que ya no existe) no se acepta.
        assertFailsWith<RuleException> {
            r.createBooking(Op.CreateBooking(BookingKind.SPA, day + 16 * hour, listOf(s.facial), "Ana Rosa", "8095550143", source = BookingSource.COUNTER, extras = listOf(s.quince.id)))
        }
        assertTrue(SpaExtras.needsNewPrincipal(Op.CreateBooking(BookingKind.SPA, day, listOf(s.masaje), "X", "1", extras = listOf(1))))
    }
}
