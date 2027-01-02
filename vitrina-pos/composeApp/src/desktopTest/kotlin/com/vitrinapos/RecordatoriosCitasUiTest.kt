package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ApptReminders
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.net.WaApptSend
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.BookingPreview
import com.vitrinapos.ui.screens.CitasPreview
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Masajes: el recordatorio de la cita por WhatsApp en la pantalla (maqueta aprobada): "Recordatorios de citas" con WhatsApp
 * automático (los ajustes, las plantillas y la lista "Mañana" con enviado / leído / confirmó / sin permiso) y sin él (a mano,
 * con cómo conectarlo), en el celular y en la computadora; la entrada desde Masajes → Reservas en línea; y en la agenda el
 * aviso amarillo de quien pidió cambiar su cita (✕ lo quita) con su estado "Quiere cambiarla".
 */
@OptIn(ExperimentalTestApi::class)
class RecordatoriosCitasUiTest {
    @AfterTest fun off() { CitasPreview.reset(); BookingPreview.base = null; BookingPreview.tab = null }

    private class Spa(val g: AppGraph, val laura: Long, val pedro: Long, val carmen: Long, val jose: Long)

    private fun spa(name: String, connected: Boolean): Spa {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        return runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.SPA.apply(r.settings.value).copy(businessName = "Spa Armonía", onboarded = true, currencySymbol = "RD$", requireCash = false,
                themeMode = "LIGHT", printerId = "").copy(spaTherapists = "Ana:30;Carlos:25", spaRooms = "Cabina 1,Cabina 2", spaOpen = "07:00", spaClose = "21:00",
                bookingOn = true, bookingSlug = "spa-armonia"))
            val admin = r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
            fun client(n: String, phone: String, ok: Boolean) = r.applyLocal(Op.SaveClient(null, n, phone, "", "", "", "", waOptIn = ok)).toString().toLong()
            val cl = client("Laura Méndez", "829-555-0172", true)
            val cp = client("Pedro Rosario", "809-555-0133", true)
            val cc = client("Carmen Díaz", "849-555-0190", false)
            val cj = client("José Martínez", "829-555-0144", true)
            val tomorrow = Time.addDays(Time.startOfDay(), 1)
            suspend fun appt(c: Long, n: String, phone: String, service: String, who: String, at: Long) =
                r.saveAppointment(Op.SaveAppointment(null, c, n, phone, null, service, null, who, "", at, 60))
            val laura = appt(cl, "Laura Méndez", "829-555-0172", "Relajante 60 min", "Ana", tomorrow + 9 * 3_600_000L)
            val pedro = appt(cp, "Pedro Rosario", "809-555-0133", "Piedras calientes 90 min", "Carlos", tomorrow + 11 * 3_600_000L)
            val carmen = appt(cc, "Carmen Díaz", "849-555-0190", "Facial 60 min", "Ana", tomorrow + 15 * 3_600_000L)
            val jose = appt(cj, "José Martínez", "829-555-0144", "Relajante 60 min", "Carlos", Time.startOfDay() + 16 * 3_600_000L + 30 * 60_000L)
            if (connected) {
                r.applyLocal(Op.SaveSettings(mapOf(WhatsAppAuto.SETTING to WhatsAppAuto.encode(WhatsAppAuto.Public(on = true, number = "+1 809-555-0100", name = "Spa Armonía",
                    templates = WhatsAppAuto.Tpl.entries.associate { it.key to WhatsAppAuto.TplState(true, WhatsAppAuto.APPROVED) })))))
                // Los recordatorios vienen apagados: el negocio los encendió.
                r.saveApptRemindConf(ApptReminders.Config(on = true))
                // Lo que anotó la nube: los recordatorios de las 6:00 p. m., Laura confirmó a las 6:12 y José pidió cambiar la suya.
                r.applyLocal(Op.MarkReminded(laura)); r.applyLocal(Op.MarkReminded(pedro))
                r.applyLocal(Op.SetAppointmentWa(laura, Op.SetAppointmentWa.CONFIRM, Time.startOfDay() + 18 * 3_600_000L + 12 * 60_000L))
                r.applyLocal(Op.SetAppointmentWa(jose, Op.SetAppointmentWa.CHANGE, Time.startOfDay() + 9 * 3_600_000L))
            }
            Spa(g, laura, pedro, carmen, jose)
        }
    }

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.count(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2600 else 1440 to 1400
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; setup(app); state = app }
            }
            settle()
            block(state!!)
        }
    }

    @Test
    fun conWhatsAppAutomatico() {
        val s = spa("rc-ui-conectado", connected = true)
        val sixPm = Time.startOfDay() + 18 * 3_600_000L
        CitasPreview.sends = listOf(WaApptSend(s.laura, ApptReminders.BEFORE, "read", sixPm), WaApptSend(s.pedro, ApptReminders.BEFORE, "read", sixPm))
        for (phone in listOf(false, true)) app(s.g, phone, { it.selectTab(Screen.More); it.open(Screen.AgendaReminders) }) {
            waitFor { has("Recordatorios de citas") && has("Pedro Rosario") }
            onNode(hasTestTag("recordatorios-ajustes")).assertExists()
            assertTrue(has("Recordar las citas por WhatsApp solo") && has("a los clientes que aceptaron mensajes"))
            assertTrue(has("A las 6:00 p. m.") && has("2 horas antes de la cita") && has("Tu cita quedó agendada"))
            assertTrue(has("Plantillas en Meta")); assertEquals(2, count("Aprobada"))
            // "Mañana": cada cita con lo suyo (como la maqueta).
            assertTrue(has("Mañana · "))
            assertTrue(has("💬 Recordatorio enviado 6:00 p. m.") && has("✓ Confirmó a las 6:12 p. m."))
            assertTrue(has("💬 Enviado · leído · todavía no responde") && has("Llamar"))
            assertTrue(has("Sin permiso de WhatsApp automático: se manda a mano"))
            assertTrue(has("Lo que le llega al cliente") && has("¿Nos confirmas?") && has("Necesito cambiarla"))
            assertFalse(has("Conectar WhatsApp automático"))
        }
        // "Al agendar" se enciende al tocarlo (desde ahí, no para las citas de antes).
        app(s.g, false, { it.selectTab(Screen.More); it.open(Screen.AgendaReminders) }) {
            waitFor { has("Al agendar") }
            onNode(hasTestTag("al-agendar")).tap(); settle()
            waitFor { s.g.repo.apptRemindConfNow().onBooking }
            assertTrue(s.g.repo.apptRemindConfNow().bookingSince > 0)
        }
        s.g.repo.close()
    }

    @Test
    fun sinWhatsAppAutomaticoSigueAMano() {
        val s = spa("rc-ui-sin", connected = false)
        for (phone in listOf(false, true)) app(s.g, phone, { it.selectTab(Screen.More); it.open(Screen.AgendaReminders) }) {
            waitFor { has("Recordatorios de citas") && has("Carmen Díaz") }
            onNode(hasTestTag("recordatorios-conectar")).assertExists()
            assertTrue(has("Configuración → Mensajes → WhatsApp automático") && has("Conectar WhatsApp automático"))
            assertEquals(3, count("Se manda a mano"))
            assertTrue(count("WhatsApp") >= 3)
            assertFalse(has("Plantillas en Meta"))
        }
        // Masajes → Reservas en línea: su entrada a "Recordatorios de citas".
        BookingPreview.base = "https://reservas.facturaprord.online"
        BookingPreview.tab = 1
        app(s.g, true, { it.selectTab(Screen.More); it.open(Screen.Bookings(BookingKind.SPA)) }) {
            waitFor { has("Recordatorios de citas") }
            assertTrue(has("conecta el WhatsApp automático"))
            onNode(hasTestTag("recordatorios-citas")).tap(); settle()
            waitFor { has("Recordar las citas por WhatsApp solo") }
        }
        s.g.repo.close()
    }

    @Test
    fun elAvisoDeLaAgendaDeQuienPidioCambiar() {
        val s = spa("rc-ui-aviso", connected = true)
        // Computadora: el aviso de arriba con Abrir WhatsApp · Mover cita y la cita en amarillo "Quiere cambiarla" (💬↺).
        app(s.g, false, { it.selectTab(Screen.More); it.open(Screen.Agenda) }) {
            waitFor { has("pidió cambiar su cita de las 4:30 p. m.") }
            assertTrue(has("José Martínez") && has("Abrir WhatsApp") && has("Mover cita"))
            assertTrue(has("Quiere cambiarla")); assertTrue(has("💬↺"))
            // ✕: se quita el aviso (y la cita vuelve a su estado).
            onNode(hasTestTag("quitar-aviso-${s.jose}")).tap(); settle()
            waitFor { runBlocking { s.g.repo.appointment(s.jose)!!.waChangeAt } == null }
            waitFor { !has("pidió cambiar su cita") }
        }
        // Celular: "quiere cambiar su cita … Ver" abre la cita; el detalle dice cuándo pidió cambiarla.
        runBlocking { s.g.repo.applyLocal(Op.SetAppointmentWa(s.jose, Op.SetAppointmentWa.CHANGE, Time.startOfDay() + 9 * 3_600_000L)) }
        app(s.g, true, { it.selectTab(Screen.More); it.open(Screen.Agenda) }) {
            waitFor { has("quiere cambiar su cita de las 4:30 p. m.") }
            onNode(hasTestTag("aviso-cambiar-${s.jose}")).tap(); settle()
            waitFor { has("Pidió cambiarla por WhatsApp a las 9:00 a. m.") }
            assertTrue(has("Quitar aviso"))
        }
        // El detalle de la que confirmó.
        app(s.g, true, { it.selectTab(Screen.More); it.open(Screen.AppointmentDetail(s.laura)) }) {
            waitFor { has("Confirmó por WhatsApp a las 6:12 p. m.") }
        }
        assertNull(runBlocking { s.g.repo.appointment(s.carmen)!!.waConfirmedAt })
        s.g.repo.close()
    }
}
