package com.vitrinapos

import com.vitrinapos.data.ApptReminders
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SPA_WA
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Masajes: el recordatorio de la cita por WhatsApp automático, lo del núcleo: cuándo le toca a cada cita (un día antes a su
 * hora, el mismo día unas horas antes, al agendar), lo que va en las plantillas y las respuestas, los datos nuevos de la cita
 * (confirmó y pidió cambiarla) con su operación (solo la nube anota las respuestas; un equipo quita el aviso), cómo se ve cada
 * cita en la lista "Mañana", y que todo viaje a los demás equipos.
 */
class RecordatoriosCitasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private val H = 3_600_000L

    /** Un día relativo a hoy a una hora. */
    private fun at(days: Int, h: Int, min: Int = 0): Long = Time.addDays(Time.startOfDay(), days) + h * H + min * 60_000L

    private suspend fun repo(name: String): Repository {
        val r = Repository(ServerLikePlatform(dir(name)))
        r.saveSettings(r.currentSettings().copy(businessName = "Spa Armonía", modSpa = true).copy(spaOpen = "08:00", spaClose = "20:00"))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        return r
    }

    @Test
    fun cuandoLeTocaACadaCita() {
        // De entrada viene apagado (y así no le toca nada); el resto con lo que trae.
        val off = ApptReminders.Config()
        assertFalse(off.on); assertTrue(off.dayBefore); assertEquals(18, off.hour); assertTrue(off.sameDay); assertEquals(2, off.hoursBefore); assertFalse(off.onBooking)
        assertEquals(emptyList(), ApptReminders.due(off, at(1, 10), AppointmentStatus.PENDING, at(-3, 12), null, at(0, 18, 0)))
        val c = off.copy(on = true)
        val start = at(1, 10)
        val made = at(-3, 12)
        fun due(now: Long, status: String = AppointmentStatus.PENDING, created: Long = made, confirmed: Long? = null, cfg: ApptReminders.Config = c) =
            ApptReminders.due(cfg, start, status, created, confirmed, now)
        // Un día antes: desde las 6:00 p. m. hasta 2 horas después (si el servidor estuvo apagado), nunca a medianoche.
        assertEquals(emptyList(), due(at(0, 17, 59)))
        assertEquals(listOf(ApptReminders.BEFORE), due(at(0, 18, 0)))
        assertEquals(listOf(ApptReminders.BEFORE), due(at(0, 20, 50)))
        assertEquals(emptyList(), due(at(0, 21, 5)))
        // El mismo día: 2 horas antes, hasta 10 minutos antes.
        assertEquals(listOf(ApptReminders.SAME_DAY), due(at(1, 8, 0)))
        assertEquals(emptyList(), due(at(1, 9, 55)))
        assertEquals(emptyList(), due(at(1, 10, 30)), "ya empezó")
        // Si ya confirmó por WhatsApp, el mismo día no se le pregunta otra vez; si la agendaron dentro de esas 2 horas, tampoco.
        assertEquals(emptyList(), due(at(1, 8, 30), confirmed = at(0, 18, 12)))
        assertEquals(emptyList(), due(at(1, 8, 30), created = at(1, 8, 15)))
        // Nunca cancelada, terminada, que no vino o que ya llegó; confirmada sí.
        for (st in listOf(AppointmentStatus.CANCELLED, AppointmentStatus.DONE, AppointmentStatus.NO_SHOW, AppointmentStatus.ARRIVED, AppointmentStatus.IN_ROOM))
            assertEquals(emptyList(), due(at(0, 18, 10), status = st), st)
        assertEquals(listOf(ApptReminders.BEFORE), due(at(0, 18, 10), status = AppointmentStatus.CONFIRMED))
        // Apagado, o con cada uno apagado.
        assertEquals(emptyList(), due(at(0, 18, 10), cfg = c.copy(on = false)))
        assertEquals(emptyList(), due(at(0, 18, 10), cfg = c.copy(dayBefore = false)))
        assertEquals(emptyList(), due(at(1, 8, 10), cfg = c.copy(sameDay = false)))
        // Otra hora y otras horas antes.
        assertEquals(listOf(ApptReminders.BEFORE), due(at(0, 9, 5), cfg = c.copy(hour = 9)))
        assertEquals(listOf(ApptReminders.SAME_DAY), due(at(1, 7, 5), cfg = c.copy(hoursBefore = 3)))
        // Una cita temprano: el mismo día no antes de las 7:00 a. m.
        val early = at(1, 8)
        assertEquals(at(1, 7), ApptReminders.sameDayAt(c, early))
        assertEquals(emptyList(), ApptReminders.due(c, early, AppointmentStatus.PENDING, made, null, at(1, 6, 30)))
        // Al agendar: encendido, una cita hecha después de encenderlo y en las últimas 2 horas.
        val book = c.copy(onBooking = true, bookingSince = at(0, 9))
        val now = at(0, 10)
        assertEquals(listOf(ApptReminders.BOOKED), ApptReminders.due(book, at(5, 10), AppointmentStatus.PENDING, at(0, 9, 30), null, now))
        assertEquals(emptyList(), ApptReminders.due(book, at(5, 10), AppointmentStatus.PENDING, at(0, 8, 30), null, now), "antes de encenderlo")
        assertEquals(emptyList(), ApptReminders.due(book, at(5, 10), AppointmentStatus.PENDING, at(0, 9, 30), null, at(0, 12)), "hace más de 2 horas")
        assertEquals(emptyList(), ApptReminders.due(c, at(5, 10), AppointmentStatus.PENDING, at(0, 9, 30), null, now), "apagado de entrada")
        // Lo que se guarda vuelve igual; lo que no vale se arregla.
        val custom = c.copy(hour = 19, hoursBefore = 3, onBooking = true, bookingSince = 5)
        assertEquals(custom, ApptReminders.parse(ApptReminders.encode(custom)))
        assertEquals(21, ApptReminders.parse("""{"hour":30,"hoursBefore":9}""").hour)
        assertEquals(4, ApptReminders.parse("""{"hour":30,"hoursBefore":9}""").hoursBefore)
        assertEquals(ApptReminders.Config(), ApptReminders.parse("no es json"))
    }

    @Test
    fun loQueVaEnLasPlantillasYLasRespuestas() = runBlocking<Unit> {
        // Las dos plantillas nuevas: UTILIDAD (como las demás), en español; la del recordatorio con sus dos botones.
        val t = WhatsAppAuto.Tpl.APPT_REMINDER
        assertEquals("Recordatorio de cita", t.title); assertEquals(listOf("Sí, confirmo", "Necesito cambiarla"), t.buttons)
        assertEquals(t.example.size, Regex("\\{\\{\\d}}").findAll(t.body).count())
        assertFalse(t.body.startsWith("{{") || t.body.endsWith("}}"), "Meta no deja que empiece o termine con una variable")
        val b = WhatsAppAuto.Tpl.APPT_BOOKED
        assertEquals("Cita agendada", b.title); assertTrue(b.buttons.isEmpty())
        assertEquals(b.example.size, Regex("\\{\\{\\d}}").findAll(b.body).count())
        assertTrue(t.spa && b.spa && !WhatsAppAuto.Tpl.REMINDER.spa)
        // Cada plantilla con su módulo (la regla única): las de citas con masajes; el recibo, con Fiados de equipos.
        val spa = com.vitrinapos.data.BusinessType.SPA.apply(com.vitrinapos.data.AppSettings())
        assertFalse(WhatsAppAuto.applies(t, com.vitrinapos.data.FeatureCtx(spa.copy(modSpa = false)))); assertTrue(WhatsAppAuto.applies(t, com.vitrinapos.data.FeatureCtx(spa)))
        val phones = com.vitrinapos.data.BusinessType.PHONES.apply(com.vitrinapos.data.AppSettings())
        assertTrue(WhatsAppAuto.applies(WhatsAppAuto.Tpl.RECEIPT, com.vitrinapos.data.FeatureCtx(phones, fiadosOn = true)))
        assertFalse(WhatsAppAuto.applies(WhatsAppAuto.Tpl.RECEIPT, com.vitrinapos.data.FeatureCtx(spa, fiadosOn = true)), "un spa no tiene fiados")
        // Lo que va en cada {{n}}: "Hola Laura 👋 … mañana viernes 11 de diciembre, 9:00 a. m. · Relajante 60 min con Ana · Cómo llegar".
        val r = repo("rc-plantillas")
        val id = r.saveAppointment(Op.SaveAppointment(null, null, "Laura Méndez", "809-555-0142", null, "Relajante 60 min", null, "Ana", "Cabina 2", at(1, 9), 60))
        val a = r.appointment(id)!!
        val p = ApptReminders.params(a, "Spa Armonía", "https://maps.app.goo.gl/abc", at(0, 18))
        assertEquals("Laura", p[0]); assertEquals("Spa Armonía", p[1])
        assertEquals("mañana ${Time.dayInWords(at(1, 9))}, 9:00 a. m.", p[2])
        assertEquals("Relajante 60 min con Ana", p[3]); assertEquals("📍 Cómo llegar: https://maps.app.goo.gl/abc", p[4])
        assertEquals("Te esperamos.", ApptReminders.params(a, "Spa Armonía", "", at(0, 18))[4])
        assertEquals("hoy, 9:00 a. m.", ApptReminders.params(a, "Spa Armonía", "", at(1, 7))[2])
        val filled = WhatsAppAuto.fill(t, p)
        assertTrue(filled.startsWith("Hola Laura 👋 Te recordamos tu cita en Spa Armonía:") && filled.endsWith("¿Nos confirmas?"), filled)
        // Los botones: lo que llevan y lo que vuelve (también por el texto, si Meta no lo devuelve).
        assertEquals(listOf("cita-si:$id", "cita-cambiar:$id"), ApptReminders.payloads(id))
        assertEquals(Op.SetAppointmentWa.CONFIRM to id, ApptReminders.parsePayload("cita-si:$id"))
        assertEquals(Op.SetAppointmentWa.CHANGE to id, ApptReminders.parsePayload("cita-cambiar:$id"))
        assertNull(ApptReminders.parsePayload("otra-cosa:1")); assertNull(ApptReminders.parsePayload(null))
        assertEquals(Op.SetAppointmentWa.CONFIRM, ApptReminders.answerOf("si, confirmo")); assertEquals(Op.SetAppointmentWa.CHANGE, ApptReminders.answerOf("Necesito cambiarla"))
        assertNull(ApptReminders.answerOf("hola"))
        // Las respuestas (texto libre dentro de las 24 horas).
        assertEquals("¡Gracias, Laura! Te esperamos mañana a las 9:00 a. m. 💚", ApptReminders.thanksText("Laura Méndez", at(1, 9), at(0, 18, 12)))
        assertEquals("Claro, te escribimos para buscar otra hora", ApptReminders.CHANGE_REPLY)
        r.close()
    }

    @Test
    fun losDatosNuevosDeLaCitaYSuOperacion() = runBlocking<Unit> {
        val r = repo("rc-datos")
        val id = r.saveAppointment(Op.SaveAppointment(null, null, "José Martínez", "809-555-0190", null, "Relajante 60 min", null, "Carlos", "", at(1, 16, 30), 60))
        assertNull(r.appointment(id)!!.waConfirmedAt); assertNull(r.appointment(id)!!.waChangeAt)
        // "Sí, confirmo" (lo anota la nube): Confirmada, con la hora en que respondió.
        r.applyLocal(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CONFIRM, at(0, 18, 12)))
        assertEquals(AppointmentStatus.CONFIRMED, r.appointment(id)!!.status); assertEquals(at(0, 18, 12), r.appointment(id)!!.waConfirmedAt)
        // "Necesito cambiarla": el aviso de la agenda (hoy en adelante).
        r.applyLocal(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CHANGE, at(0, 18, 20)))
        assertEquals(at(0, 18, 20), r.appointment(id)!!.waChangeAt)
        assertEquals(listOf(id), r.appointmentsWantingChange().map { it.id })
        // Quitar el aviso (✕) desde un equipo.
        r.clearAppointmentWa(id)
        assertNull(r.appointment(id)!!.waChangeAt); assertTrue(r.appointmentsWantingChange().isEmpty())
        // Pide cambiarla otra vez y se mueve: el aviso se quita solo. Cambiar solo la nota no lo quita.
        r.applyLocal(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CHANGE, at(0, 19)))
        val a = r.appointment(id)!!
        r.saveAppointment(Op.SaveAppointment(id, a.clientId, a.clientName, a.phone, null, a.service, null, a.therapist, a.room, a.startAt, 60, "trae toalla"))
        assertNotNull(r.appointment(id)!!.waChangeAt)
        r.saveAppointment(Op.SaveAppointment(id, a.clientId, a.clientName, a.phone, null, a.service, null, a.therapist, a.room, at(2, 11), 60))
        assertNull(r.appointment(id)!!.waChangeAt)
        // Una cancelada no sale en el aviso.
        r.applyLocal(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CHANGE, at(0, 19)))
        r.setAppointmentStatus(id, AppointmentStatus.CANCELLED)
        assertTrue(r.appointmentsWantingChange().isEmpty())
        // En el historial.
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Cita: pidió cambiarla por WhatsApp" })

        // Viajan a los demás equipos (columnas nuevas en los cambios).
        val device = Repository(ServerLikePlatform(dir("rc-equipo")))
        device.applyRemoteChanges(r.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(at(0, 18, 12), device.appointment(id)!!.waConfirmedAt)
        assertEquals(at(0, 19), device.appointment(id)!!.waChangeAt)
        assertEquals(at(0, 18, 12).toString(), RowCodec.read(r.driver, "appointment", id.toString())!!["waConfirmedAt"]!!.jsonPrimitive.content)

        // Permisos: quien agenda quita el aviso; lo que respondió el cliente solo lo anota la nube.
        assertEquals(listOf(Permission.SELL), OpRules.permissionFor(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CLEAR)))
        assertTrue(OpRules.cloudOnly(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CONFIRM, 1)))
        assertTrue(OpRules.cloudOnly(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CHANGE, 1)))
        assertFalse(OpRules.cloudOnly(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CLEAR)))
        assertNotNull(OpRules.deny(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CONFIRM, 1), r.currentUser.value))
        assertNull(OpRules.deny(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CLEAR), r.currentUser.value))
        // Sin internet espera en la cola; un principal de antes no la entiende (nivel de red 47).
        assertTrue(OfflineQueue.allowed(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CLEAR)))
        assertEquals(47, NET_LEVEL_SPA_WA); assertTrue(NET_LEVEL >= NET_LEVEL_SPA_WA)
        assertTrue(ApptReminders.needsNewPrincipal(Op.SetAppointmentWa(id, Op.SetAppointmentWa.CLEAR)))
        assertFalse(ApptReminders.needsNewPrincipal(Op.MarkReminded(id)))
        // Lo que eligió el negocio se guarda como una configuración más.
        r.saveApptRemindConf(ApptReminders.Config(hour = 19, onBooking = true, bookingSince = 7))
        assertEquals(19, r.apptRemindConfNow().hour); assertTrue(r.apptRemindConfNow().onBooking)
        r.close(); device.close()
    }

    @Test
    fun comoSeVeCadaCitaEnLaListaManana() = runBlocking<Unit> {
        val r = repo("rc-lista")
        val c = ApptReminders.Config()
        fun appt(name: String, h: Int): com.vitrinapos.db.Appointment = runBlocking {
            r.appointment(r.saveAppointment(Op.SaveAppointment(null, null, name, "809-555-01${10 + h}", null, "Facial 60 min", null, "Ana", "", at(1, h), 60)))!!
        }
        val laura = appt("Laura Méndez", 9)
        r.applyLocal(Op.MarkReminded(laura.id))
        r.applyLocal(Op.SetAppointmentWa(laura.id, Op.SetAppointmentWa.CONFIRM, at(0, 18, 12)))
        val l = ApptReminders.row(c, r.appointment(laura.id)!!, auto = true, optedIn = true, hasPhone = true, sentAt = at(0, 18), sendStatus = "read")
        assertEquals("💬 Recordatorio enviado 6:00 p. m.", l.text); assertEquals("✓ Confirmó a las 6:12 p. m.", l.done); assertEquals(ApptReminders.Action.NONE, l.action)
        val pedro = appt("Pedro Rosario", 11)
        val p = ApptReminders.row(c, pedro, auto = true, optedIn = true, hasPhone = true, sentAt = at(0, 18), sendStatus = "read")
        assertEquals("💬 Enviado · leído · todavía no responde", p.text); assertEquals(ApptReminders.Action.CALL, p.action)
        val carmen = appt("Carmen Díaz", 15)
        val k = ApptReminders.row(c, carmen, auto = true, optedIn = false, hasPhone = true, sentAt = null, sendStatus = null)
        assertEquals("Sin permiso de WhatsApp automático: se manda a mano", k.text); assertEquals(ApptReminders.Action.WHATSAPP, k.action)
        // Todavía no sale: a qué hora sale solo.
        assertEquals("💬 Sale solo a las 6:00 p. m.", ApptReminders.row(c, carmen, true, true, true, null, null).text)
        // No le llegó, pidió cambiarla, sin teléfono y sin WhatsApp automático (como antes, a mano).
        assertEquals(ApptReminders.Action.WHATSAPP, ApptReminders.row(c, carmen, true, true, true, at(0, 18), "failed").action)
        r.applyLocal(Op.SetAppointmentWa(pedro.id, Op.SetAppointmentWa.CHANGE, at(0, 19, 5)))
        assertEquals("↺ Pidió cambiarla a las 7:05 p. m.", ApptReminders.row(c, r.appointment(pedro.id)!!, true, true, true, at(0, 18), "read").text)
        assertEquals("Sin teléfono", ApptReminders.row(c, carmen, true, true, false, null, null).text)
        val manual = ApptReminders.row(c, carmen, auto = false, optedIn = true, hasPhone = true, sentAt = null, sendStatus = null)
        assertEquals("Se manda a mano", manual.text); assertEquals(ApptReminders.Action.WHATSAPP, manual.action)
        // El cliente de una reserva de la página (sin ficha), por su teléfono.
        r.saveClient(null, "Carmen Díaz", "8095550125", "", "", "", "")
        val cl = r.db.clientQueries.selectAll().executeAsList().single { it.name == "Carmen Díaz" }
        assertFalse(ApptReminders.optedIn(carmen, r.db.clientQueries.selectAll().executeAsList(), "1"))
        r.applyLocal(Op.SaveClient(cl.id, cl.name, cl.phone, "", "", "", "", waOptIn = true))
        assertTrue(ApptReminders.optedIn(carmen, r.db.clientQueries.selectAll().executeAsList(), "1"))
        r.close()
    }
}
