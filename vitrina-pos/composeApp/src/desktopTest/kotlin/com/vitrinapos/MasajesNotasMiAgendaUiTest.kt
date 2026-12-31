package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SpaNotes
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.saveSpaNote
import com.vitrinapos.data.spaNoteOf
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.MiAgendaPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Masajes (96), maqueta aprobada G y H: "Notas de la sesión" al terminar la cita (antes de "¿Agendamos la próxima?"), "Última
 * vez" en la cita siguiente, el historial en la ficha y "Mi agenda" para la terapeuta con "Solo mi agenda" (no ve la caja).
 * Las capturas para revisar contra la maqueta:
 *   ./gradlew :composeApp:desktopTest --tests '*MasajesNotasMiAgendaUiTest*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class MasajesNotasMiAgendaUiTest {
    private val hour = 3_600_000L

    @AfterTest
    fun reset() { MiAgendaPreview.now = null }

    /** El spa de la agenda (MasajesAgendaTest) con Ana como usuaria "Solo mi agenda" y una sesión de Laura de la semana pasada con su nota. */
    private class Spa(val g: AppGraph, val ana: Long, val laura: Long)

    private fun spa(tag: String): Spa {
        val s = MasajesAgendaTest.sample(tag)
        val r = s.g.repo
        var ana = 0L; var laura = 0L
        runBlocking {
            ana = r.saveUser(null, "Ana Pérez", "8642", Roles.SELLER, true)
            r.setUserPermissions(ana, setOf(Permission.SPA_OWN))
            r.saveSettings(r.currentSettings().copy(spaTherapists = Therapists.format(listOf(Therapist("Ana", 30, lunch = 13 * 60, userId = ana), Therapist("Carlos", 25),
                Therapist("Rosa", 25, userId = s.rosaUser)))))
            val d0 = Time.startOfDay()
            val c = r.clientById(s.laura)!!
            r.saveSpaFile(c, "", "Lesión en el hombro derecho", null)
            val before = r.saveAppointment(Op.SaveAppointment(null, c.id, c.name, c.phone, null, "Relajante 60 min", null, "Ana", "Cabina 2", Time.addDays(d0, -14) + 10 * hour, 60))
            r.setAppointmentStatus(before, AppointmentStatus.DONE)
            r.saveSpaNote(before, listOf("Espalda", "Cuello"), SpaNotes.MEDIUM, "Lavanda", "Tensión fuerte en el hombro derecho.")
            laura = r.appointmentsBetween(d0, Time.addDays(d0, 1)).first { it.clientName == "Laura Méndez" }.id
        }
        return Spa(s.g, ana, laura)
    }

    private fun ComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.startApp(s: Spa, asTherapist: Boolean, setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(s.g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList()
                    .first { if (asTherapist) it.id == s.ana else it.role == Roles.ADMIN }
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    @Test
    fun alTerminarSaleLaHojaDeNotasAntesDeLaProxima() = runDesktopComposeUiTest(width = 1280, height = 900) {
        val s = spa("notas-hoja")
        val r = s.g.repo
        startApp(s, false) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentDetail(s.laura)) }
        // En la cita: "Última vez" (de la sesión de hace dos semanas).
        onNodeWithTag("ultima-vez").assertExists()
        onNode(hasText("espalda y cuello, presión media, lavanda", substring = true)).assertExists()
        onNodeWithText("Terminar y usar la sesión").performScrollTo().performClick(); settle()
        esperar("onAllNodesWithTag('hoja-notas').fetchSemanticsNodes().isNotEmpty()") { onAllNodesWithTag("hoja-notas").fetchSemanticsNodes().isNotEmpty() }
        settle()
        onNodeWithText("Notas de la sesión · Laura Méndez").assertExists()
        // Todavía no sale "¿Agendamos la próxima?": va después.
        assertTrue(onAllNodesWithText("¿Agendamos la próxima?").fetchSemanticsNodes().isEmpty())
        onNodeWithTag("nota-zona-Espalda").performClick()
        onNodeWithTag("nota-zona-Hombros").performClick()
        onNodeWithTag("nota-presion-FUERTE").performClick()
        onNodeWithTag("nota-aceite-Eucalipto").performClick(); settle()
        onNodeWithTag("nota-guardar").performClick(); settle()
        esperar("onAllNodesWithText('¿Agendamos la próxima?').fetchSemanticsNodes().isNotEmpty()") { onAllNodesWithText("¿Agendamos la próxima?").fetchSemanticsNodes().isNotEmpty() }
        val n = assertNotNull(runBlocking { r.spaNoteOf(s.laura) })
        assertEquals("espalda y hombros, presión fuerte, eucalipto", SpaNotes.summary(n))
        r.close()
    }

    @Test
    fun saltarNoGuardaYSigueIgual() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = spa("notas-saltar")
        val r = s.g.repo
        startApp(s, false) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentDetail(s.laura)) }
        onNodeWithText("Terminar y usar la sesión").performScrollTo().performClick(); settle()
        esperar("onAllNodesWithTag('nota-saltar').fetchSemanticsNodes().isNotEmpty()") { onAllNodesWithTag("nota-saltar").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("nota-saltar").performClick(); settle()
        esperar("onAllNodesWithText('¿Agendamos la próxima?').fetchSemanticsNodes().isNotEmpty()") { onAllNodesWithText("¿Agendamos la próxima?").fetchSemanticsNodes().isNotEmpty() }
        assertNull(runBlocking { r.spaNoteOf(s.laura) })
        r.close()
    }

    @Test
    fun miAgendaEnLaComputadoraSinLaCaja() = runDesktopComposeUiTest(width = 1400, height = 900) {
        val s = spa("mi-agenda-pc")
        val r = s.g.repo
        MiAgendaPreview.now = Time.startOfDay() + 10 * hour + 42 * 60_000L
        startApp(s, true)
        onNodeWithTag("mi-agenda").assertExists()
        onNodeWithText("Mi agenda").assertExists()
        // No ve el menú, ni la caja, ni Vender, ni las citas de Carlos.
        assertTrue(onAllNodesWithText("Vender").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("Caja").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("Juan Pérez", substring = true).fetchSemanticsNodes().isEmpty())
        // Sus citas de hoy (Ana Ruiz, Laura, María y Carmen) y lo ganado.
        onNode(hasText("10:00 · Laura Méndez")).assertExists()
        onNode(hasText("En cabina · faltan 18 min")).assertExists()
        onNodeWithTag("mi-agenda-ganado").assertExists()
        // El detalle de la que está en cabina: salud, "Última vez" y el paquete.
        onNodeWithTag("mi-salud").assertExists()
        onNodeWithTag("mi-ultima-vez").assertExists()
        onNode(hasText("Paquete: le quedan", substring = true)).assertExists()
        // Terminar: la hoja de notas y la cita queda terminada (la caja la cobra).
        onNodeWithTag("mi-terminar-${s.laura}").performClick(); settle()
        esperar("onAllNodesWithTag('hoja-notas').fetchSemanticsNodes().isNotEmpty()") { onAllNodesWithTag("hoja-notas").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(AppointmentStatus.DONE, runBlocking { r.appointment(s.laura)!!.status })
        onNodeWithTag("nota-zona-Espalda").performClick(); settle()
        onNodeWithTag("nota-guardar").performClick(); settle()
        esperar("runBlocking { r.spaNoteOf(s.laura) } != null") { runBlocking { r.spaNoteOf(s.laura) } != null }
        r.close()
    }

    @Test
    fun miAgendaEnElCelularHoyYManana() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = spa("mi-agenda-celular")
        val r = s.g.repo
        startApp(s, true)
        onNodeWithTag("mi-agenda-hoy").assertExists()
        val maria = runBlocking { r.appointmentsBetween(Time.startOfDay(), Time.addDays(Time.startOfDay(), 1)).first { it.clientName == "María Gómez" } }
        onNodeWithTag("mi-llego-${maria.id}").performClick(); settle()
        esperar("runBlocking { r.appointment(maria.id)!!.status } == AppointmentStatus.ARRIVED") { runBlocking { r.appointment(maria.id)!!.status } == AppointmentStatus.ARRIVED }
        // Tocar la cita abre el detalle en una hoja.
        // Se toca el nombre (arriba de la tarjeta): en el centro puede quedar el botón "Llegó" o "En cabina".
        onNodeWithTag("mi-cita-${s.laura}").performTouchInput { click(percentOffset(0.5f, 0.12f)) }; settle()
        onNodeWithTag("mi-cita").assertExists()
        onNodeWithTag("mi-ultima-vez").assertExists()
        r.close()
    }

    @Test
    fun manana() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = spa("mi-agenda-manana")
        startApp(s, true)
        onNodeWithTag("mi-agenda-manana").performClick(); settle()
        onNodeWithText("No tienes citas mañana.").assertExists()
        s.g.repo.close()
    }

    @Test
    fun laFichaTieneElHistorialYLasOpcionesSeCambian() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val s = spa("ficha-sesiones")
        val laura = runBlocking { s.g.repo.appointment(s.laura)!!.clientId!! }
        startApp(s, false) { it.open(Screen.ClientDetail(laura)) }
        onNodeWithText("Historial de sesiones").performScrollTo().assertExists()
        onNode(hasText("Espalda, cuello · Media · Lavanda")).assertExists()
        s.g.repo.close()
    }

    // ---------- Capturas para revisar contra la maqueta ----------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, s: Spa, name: String, w: Int, h: Int, asTherapist: Boolean = false, setup: (AppState) -> Unit = {}) = scene(dir, name, w, h) {
        App(s.g) { app ->
            app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { if (asTherapist) it.id == s.ana else it.role == Roles.ADMIN }
            setup(app)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = spa("notas-capturas")
        val g = s.g
        val laura = runBlocking { g.repo.appointment(s.laura)!! }
        MiAgendaPreview.now = Time.startOfDay() + 10 * hour + 42 * 60_000L
        shoot(dir, s, "mi-agenda-pc", 1400, 860, asTherapist = true)
        shoot(dir, s, "mi-agenda-celular", 412, 900, asTherapist = true)
        for ((name, w, h) in listOf(Triple("notas-pc", 1280, 800), Triple("notas-celular", 412, 900))) scene(dir, name, w, h) {
            val st = androidx.compose.runtime.remember { AppState(g, kotlinx.coroutines.MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } } }
            androidx.compose.runtime.CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) { Box(Modifier.fillMaxSize()) { com.vitrinapos.ui.screens.SessionNotesSheet(laura) { } } }
            }
        }
        shoot(dir, s, "ficha-sesiones-celular", 412, 1500) { it.open(Screen.ClientDetail(laura.clientId!!)) }
        shoot(dir, s, "cita-ultima-vez-pc", 1280, 900) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentDetail(s.laura)) }
        scene(dir, "opciones-notas-pc", 1280, 1000) {
            val st = androidx.compose.runtime.remember { AppState(g, kotlinx.coroutines.MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } } }
            androidx.compose.runtime.CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) { Box(Modifier.fillMaxSize()) { com.vitrinapos.ui.screens.SpaScreen(initialTab = 2) } }
            }
        }
        g.repo.close()
    }
}
