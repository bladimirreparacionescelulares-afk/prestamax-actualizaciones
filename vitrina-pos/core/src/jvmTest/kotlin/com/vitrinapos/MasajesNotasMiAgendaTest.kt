package com.vitrinapos

import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SpaMine
import com.vitrinapos.data.SpaNotes
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.lastSpaNote
import com.vitrinapos.data.myDay
import com.vitrinapos.data.saveSpaNote
import com.vitrinapos.data.saveSpaNoteOptions
import com.vitrinapos.data.spaNoteOptionsNow
import com.vitrinapos.data.spaNotesOfClient
import com.vitrinapos.net.Change
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SPA_NOTES
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Masajes (96): la nota de cada sesión ("Última vez" en la cita siguiente y la línea de tiempo de la ficha) y "Solo mi agenda"
 * para la terapeuta (solo sus citas, solo Llegó / En cabina / Terminar y la nota; su celular no recibe la caja ni las ventas).
 */
class MasajesNotasMiAgendaTest {
    private val hour = 3_600_000L
    private val day = Time.addDays(Time.startOfDay(), 2)

    private class Spa(val r: Repository, val rosa: Long, val laura: Long)

    private suspend fun spa(name: String): Spa {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory(name).toFile()))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val rosa = r.saveUser(null, "Rosa Díaz", "5678", Roles.SELLER, true)
        r.saveSettings(r.currentSettings().copy(businessName = "Spa Armonía", modSpa = true).copy(
            spaOpen = "08:00", spaClose = "20:00", spaBuffer = 0, spaRooms = "Cabina 1,Cabina 2",
            spaTherapists = Therapists.format(listOf(Therapist("Carlos", 25), Therapist("Rosa", 20, userId = rosa))),
        ))
        val laura = r.saveClient(null, "Laura Méndez", "8095550101", "", "", "", "")
        return Spa(r, rosa, laura)
    }

    private fun cita(who: String, at: Long, clientId: Long?, client: String = "Laura Méndez") =
        Op.SaveAppointment(null, clientId, client, "", null, "Relajante 60 min", null, who, "Cabina 1", at, 60)

    @Test
    fun laNotaSeGuardaYSaleLaUltimaVez() = runBlocking<Unit> {
        val s = spa("notas")
        val r = s.r
        val first = r.saveAppointment(cita("Rosa", day + 10 * hour, s.laura))
        val next = r.saveAppointment(cita("Carlos", Time.addDays(day, 7) + 10 * hour, s.laura))
        r.setAppointmentStatus(first, AppointmentStatus.DONE)
        // Vacía no se guarda (para eso está Saltar); la presión tiene que ser una de las tres.
        assertFailsWith<RuleException> { r.saveSpaNote(first, emptyList(), "", "", "  ") }
        assertFailsWith<RuleException> { r.saveSpaNote(first, emptyList(), "DURA", "", "") }
        val id = r.saveSpaNote(first, listOf("Espalda", "Cuello"), SpaNotes.MEDIUM, "Lavanda", "Tensión fuerte en el hombro derecho.")
        // En la cita siguiente del mismo cliente: "Última vez".
        val last = assertNotNull(r.lastSpaNote(r.appointment(next)!!))
        assertEquals(id, last.id)
        assertEquals("espalda y cuello, presión media, lavanda", SpaNotes.summary(last))
        assertEquals("Espalda, cuello · Media · Lavanda", SpaNotes.detail(last))
        assertEquals("Rosa", last.therapist)
        // En la misma cita no sale como "Última vez" (es la de hoy).
        assertNull(r.lastSpaNote(r.appointment(first)!!))
        // Una por cita: guardarla otra vez la cambia.
        assertEquals(id, r.saveSpaNote(first, listOf("Espalda"), SpaNotes.STRONG, "", "Repetir en 2 semanas."))
        val list = r.spaNotesOfClient(s.laura)
        assertEquals(1, list.size)
        assertEquals("espalda, presión fuerte", SpaNotes.summary(list.single()))
        assertEquals("Repetir en 2 semanas.", list.single().note)
        assertTrue(r.activity(0, Long.MAX_VALUE).any { it.action == "Anotó la nota de la sesión" })
    }

    @Test
    fun lasOpcionesTraenUnasDeEntradaYSeCambian() = runBlocking<Unit> {
        val s = spa("opciones")
        assertEquals(SpaNotes.DEFAULT_ZONES, s.r.spaNoteOptionsNow().zones)
        assertEquals(listOf("Almendras", "Lavanda", "Eucalipto", "Sin aceite"), s.r.spaNoteOptionsNow().oils)
        s.r.saveSpaNoteOptions(listOf("Espalda", "Brazos", "espalda", " "), listOf("Coco, virgen"))
        assertEquals(listOf("Espalda", "Brazos"), s.r.spaNoteOptionsNow().zones)
        assertEquals(listOf("Coco virgen"), s.r.spaNoteOptionsNow().oils)
        // Vacía: vuelven las de entrada.
        s.r.saveSpaNoteOptions(emptyList(), emptyList())
        assertEquals(SpaNotes.DEFAULT_ZONES, s.r.spaNoteOptionsNow().zones)
    }

    @Test
    fun viajaPorLaRedYEsperaEnLaCola() {
        assertTrue("spaNote" in RowCodec.tables)
        assertTrue(OfflineQueue.allowed(Op.SaveSpaNote(1, listOf("Espalda"))))
        assertTrue(SpaNotes.needsNewPrincipal(Op.SaveSpaNote(1)))
        assertFalse(SpaNotes.needsNewPrincipal(Op.SetAppointmentStatus(1, AppointmentStatus.DONE)))
        assertEquals(50, NET_LEVEL_SPA_NOTES); assertTrue(NET_LEVEL >= NET_LEVEL_SPA_NOTES)
        // Quien da las citas puede anotar; también la terapeuta con "Solo mi agenda".
        assertEquals(listOf(Permission.SELL, Permission.SPA_OWN), OpRules.permissionFor(Op.SaveSpaNote(1)))
    }

    @Test
    fun soloMiAgendaSoloLasSuyas() = runBlocking<Unit> {
        val s = spa("mia")
        val r = s.r
        val mine = r.saveAppointment(cita("Rosa", day + 10 * hour, s.laura))
        val other = r.saveAppointment(cita("Carlos", day + 10 * hour, null, "María Gómez").copy(room = "Cabina 2"))
        r.setUserPermissions(s.rosa, setOf(Permission.SPA_OWN))
        val rosa = r.db.appUserQueries.selectById(s.rosa).executeAsOne()
        val admin = r.currentUser.value!!
        assertTrue(SpaMine.only(rosa))
        assertFalse(SpaMine.only(admin))
        assertFalse(SpaMine.only(null))
        // Un vendedor con sus permisos de siempre no es "Solo mi agenda".
        assertFalse(SpaMine.only(rosa.copy(permissions = "")))
        // Se la reconoce por su ficha (":u<id>") o por el nombre.
        assertEquals("Rosa", SpaMine.therapistOf(r.currentSettings(), rosa))
        assertEquals("Carlos", SpaMine.therapistOf(Therapists.parse("Carlos:25"), rosa.copy(id = 999, name = "carlos")))
        assertNull(SpaMine.therapistOf(Therapists.parse("Carlos:25"), rosa.copy(id = 999)))
        // Las reglas: Llegó, En cabina y Terminar; la nota; nada más (ni agendar, ni vender, ni cancelar, ni la propina).
        assertNull(OpRules.deny(Op.SetAppointmentStatus(mine, AppointmentStatus.ARRIVED), rosa))
        assertNull(OpRules.deny(Op.SetAppointmentStatus(mine, AppointmentStatus.DONE), rosa))
        assertNull(OpRules.deny(Op.SaveSpaNote(mine, listOf("Espalda")), rosa))
        assertNotNull(OpRules.deny(Op.SetAppointmentStatus(mine, AppointmentStatus.CANCELLED), rosa))
        assertNotNull(OpRules.deny(Op.SetAppointmentStatus(mine, AppointmentStatus.DONE, tip = 50_000), rosa))
        assertEquals(SpaMine.ONLY_TEXT, OpRules.deny(cita("Rosa", day + 12 * hour, null), rosa))
        // Aunque tenga otros permisos, con "Solo mi agenda" no agenda ni vende.
        val both = rosa.copy(permissions = Permissions.encode(setOf(Permission.SPA_OWN, Permission.SELL, Permission.CASH)))
        assertEquals(SpaMine.ONLY_TEXT, OpRules.deny(cita("Rosa", day + 12 * hour, null), both))
        // Solo sus citas (lo revisan la nube y el principal, que tienen la cita).
        assertNull(SpaMine.denyOwn(r, Op.SetAppointmentStatus(mine, AppointmentStatus.ARRIVED), rosa))
        assertEquals(SpaMine.OTHER_TEXT, SpaMine.denyOwn(r, Op.SetAppointmentStatus(other, AppointmentStatus.ARRIVED), rosa))
        assertEquals(SpaMine.OTHER_TEXT, SpaMine.denyOwn(r, Op.SaveSpaNote(other, listOf("Pies")), rosa))
        assertNull(SpaMine.denyOwn(r, Op.SetAppointmentStatus(other, AppointmentStatus.ARRIVED), admin))
        // El administrador tiene todos los permisos, pero nunca "Solo mi agenda".
        assertTrue(Permission.SPA_OWN in Permissions.defaults(Roles.ADMIN) && !SpaMine.only(admin))
        assertFalse(Permission.SPA_OWN in Permissions.defaults(Roles.SELLER))
    }

    @Test
    fun miAgendaConSaludUltimaVezPaqueteYLoGanado() = runBlocking<Unit> {
        val s = spa("midia")
        val r = s.r
        r.saveSpaFile(r.clientById(s.laura)!!, "", "Lesión en el hombro derecho", null)
        val today = Time.startOfDay()
        val before = r.saveAppointment(cita("Rosa", Time.addDays(today, -7) + 10 * hour, s.laura))
        r.setAppointmentStatus(before, AppointmentStatus.DONE)
        r.saveSpaNote(before, listOf("Espalda", "Cuello"), SpaNotes.MEDIUM, "Lavanda", "Tensión fuerte en el hombro derecho.")
        // Hoy: una suya (con precio, para la comisión) y una de Carlos (no sale).
        val mine = r.saveAppointment(cita("Rosa", today + 19 * hour, s.laura))
        // Una de esta mañana con su servicio (RD$2,500), terminada: 20 % de comisión.
        val masaje = r.saveProduct(com.vitrinapos.data.ProductDraft(null, "Relajante 60 min", "", null, null, 0, 250_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true))
        val morning = r.saveAppointment(cita("Rosa", today + 9 * hour, null, "Ana Ruiz").copy(productId = masaje, room = "Cabina 2"))
        r.setAppointmentStatus(morning, AppointmentStatus.DONE, tip = 60_000)
        r.saveAppointment(cita("Carlos", today + 19 * hour, null, "María Gómez").copy(room = "Cabina 2"))
        r.setUserPermissions(s.rosa, setOf(Permission.SPA_OWN))
        r.currentUser.value = r.db.appUserQueries.selectById(s.rosa).executeAsOne()
        val d = r.myDay(today)
        assertEquals("Rosa", d.therapist)
        assertEquals(listOf(morning, mine), d.list.map { it.a.id })
        assertEquals(50_000, d.commission)
        assertEquals(60_000, d.tips)
        val m = d.list.last()
        assertEquals("Lesión en el hombro derecho", m.health)
        assertEquals("espalda y cuello, presión media, lavanda", SpaNotes.summary(m.last!!))
        assertNull(m.note)
        // Un usuario que no está en la lista de terapeutas: sin citas (y la pantalla lo dice).
        r.currentUser.value = r.db.appUserQueries.selectById(r.saveUser(null, "Pedro", "4321", Roles.SELLER, true)).executeAsOne()
        assertNull(r.myDay(today).therapist)
    }

    @Test
    fun suCelularNoRecibeLaCajaNiLasVentas() {
        fun row(vararg p: Pair<String, Any>) = JsonObject(p.associate { (k, v) -> k to (if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())) })
        val changes = listOf(
            Change("sale", "1", row("id" to 1, "total" to 250_000)),
            Change("cashMove", "2", row("id" to 2, "amount" to 100_000)),
            Change("sale", "3", null),
            Change("appointment", "4", row("id" to 4, "therapist" to "Rosa", "price" to 250_000, "tip" to 5_000, "phone" to "809", "note" to "x")),
            Change("appointment", "5", row("id" to 5, "therapist" to "Carlos", "price" to 250_000, "tip" to 5_000, "phone" to "809", "note" to "x", "clientName" to "María")),
            Change("product", "6", row("id" to 6, "cost" to 90_000, "price" to 250_000)),
            Change("client", "7", row("id" to 7, "name" to "Laura")),
        )
        val out = SpaMine.filter(changes, "Rosa")
        assertEquals(listOf("4", "5", "6", "7"), out.map { it.k })
        assertEquals(250_000, out[0].row!!["price"]!!.jsonPrimitive.long)
        val carlos = out[1].row!!
        assertEquals(0, carlos["price"]!!.jsonPrimitive.long); assertEquals(0, carlos["tip"]!!.jsonPrimitive.long)
        assertEquals("", carlos["phone"]!!.jsonPrimitive.content); assertEquals("María", carlos["clientName"]!!.jsonPrimitive.content)
        assertEquals(0, out[2].row!!["cost"]!!.jsonPrimitive.long)
    }
}
