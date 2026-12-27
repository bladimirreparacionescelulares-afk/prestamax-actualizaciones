package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SpaExtra
import com.vitrinapos.data.SpaExtras
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.saveSpaExtra
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.SpaServiceExtrasCard
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Masajes: extras dentro de la cita (maqueta aprobada, F): "Extras de este servicio" en la ficha del servicio, las casillas
 * con el total en Nueva cita, "+ Piedras calientes, 15 min más" en la agenda y cobrar cada extra en su línea.
 * Las capturas para revisar contra la maqueta:
 *   ./gradlew :composeApp:desktopTest --tests '*MasajesExtrasUiTest*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class MasajesExtrasUiTest {
    class Sample(val g: AppGraph, val laura: Long, val relajante: Long, val piedras: SpaExtra, val quince: SpaExtra, val cita: Long)

    private fun sample(tag: String): Sample {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        var s: Sample? = null
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Spa Armonía", onboarded = true, modSpa = true, modTaller = false, businessType = "SPA",
                currencySymbol = "RD$", requireCash = false))
            r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.saveSettings(r.currentSettings().copy(spaOpen = "09:00", spaClose = "18:00", spaBuffer = 0, spaRooms = "Cabina 1,Cabina 2", spaSetupDone = true,
                spaTherapists = Therapists.format(listOf(Therapist("Ana", 30), Therapist("Carlos", 25)))))
            fun svc(n: String, price: Long) = ProductDraft(null, n, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false, null, "", isService = true, bookSpa = true)
            val relajante = r.saveProduct(svc("Relajante 60 min", 250_000))
            r.saveProduct(svc("Facial 60 min", 200_000))
            val id = SpaExtras.newId()
            val piedras = SpaExtra(id, "Piedras calientes", 40_000, 0, listOf(relajante))
            val aroma = SpaExtra(id + 1, "Aromaterapia", 25_000, 0, listOf(relajante))
            val quince = SpaExtra(id + 2, "15 minutos más", 60_000, 15, listOf(relajante))
            listOf(piedras, aroma, quince).forEach { r.saveSpaExtra(it) }
            val laura = r.saveClient(null, "Laura Méndez", "829-555-0172", "", "", "", "")
            val cita = r.saveAppointment(Op.SaveAppointment(null, laura, "Laura Méndez", "829-555-0172", relajante, "Relajante 60 min", null, "Ana", "Cabina 2",
                Time.startOfDay() + 10 * 3_600_000L, 75, extras = listOf(SpaExtras.snapshot(piedras), SpaExtras.snapshot(quince))))
            s = Sample(g, laura, relajante, piedras, quince, cita)
        }
        return s!!
    }

    private fun ComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.startApp(s: Sample, setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(s.g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    @Test
    fun nuevaCitaConExtrasEnLaComputadora() = runDesktopComposeUiTest(width = 1280, height = 900) {
        val s = sample("ex-nueva")
        val tomorrow = Time.addDays(Time.startOfDay(), 1)
        startApp(s) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(clientId = s.laura, day = tomorrow)) }
        // Sin servicio no hay extras; al elegir el Relajante salen sus tres casillas con el total.
        onNodeWithTag("extras-cita").assertDoesNotExist()
        onNode(hasText("Relajante 60 min ·", substring = true)).performClick(); settle()
        onNodeWithTag("extras-cita").assertExists()
        onNodeWithText("Total · 60 min").assertExists()
        onNodeWithTag("extra-${s.piedras.id}").performClick(); settle()
        onNodeWithTag("extra-${s.quince.id}").performClick(); settle()
        onNodeWithText("+RD$600 · 15 min").assertExists()
        onNodeWithText("Total · 75 min").assertExists()
        onNodeWithText("RD$3,500").assertExists()
        // Con el reloj detenido performScrollTo no termina: el "Guardar" de arriba.
        onNodeWithText("Guardar").performClick(); settle()
        esperar("la cita de mañana guardada") { runBlocking { s.g.repo.appointmentsBetween(tomorrow, Time.addDays(tomorrow, 1)) }.isNotEmpty() }
        val a = runBlocking { s.g.repo.appointmentsBetween(tomorrow, Time.addDays(tomorrow, 1)) }.single()
        assertEquals(75L, a.minutes)
        assertEquals(listOf("Piedras calientes", "15 minutos más"), SpaExtras.of(a).map { it.name })
        s.g.repo.close()
    }

    @Test
    fun cambiarCitaTraeSusExtrasYLaAgendaLosDice() = runDesktopComposeUiTest(width = 412, height = 1300) {
        val s = sample("ex-cambiar")
        startApp(s) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(s.cita)) }
        // La duración del servicio (60) y los extras marcados: el total da 75 min.
        onNodeWithText("Total · 75 min").assertExists()
        onNodeWithTag("extra-${s.quince.id}").performClick(); settle()
        onNodeWithText("Total · 60 min").assertExists()
        s.g.repo.close()
    }

    @Test
    fun laAgendaYTerminarYCobrar() = runDesktopComposeUiTest(width = 412, height = 1000) {
        val s = sample("ex-cobrar")
        runBlocking { s.g.repo.setAppointmentStatus(s.cita, AppointmentStatus.ARRIVED) }
        val app = startApp(s) { it.selectTab(Screen.Agenda) }
        assertTrue(onAllNodesWithText("+ Piedras calientes, 15 min más").fetchSemanticsNodes().isNotEmpty())
        app.open(Screen.AppointmentDetail(s.cita)); settle()
        onNodeWithText("+ Piedras calientes, 15 min más").assertExists()
        onNodeWithText("Terminar y cobrar RD$3,500.00").performClick(); settle()
        // Primero "Notas de la sesión" (frame G): se salta y sale "¿Agendamos la próxima?".
        onNodeWithTag("hoja-notas").assertExists()
        onNodeWithTag("nota-saltar").performClick(); settle()
        // "¿Agendamos la próxima?": al cerrarla, la caja con el servicio y cada extra en su línea.
        onNodeWithText("¿Agendamos la próxima?").assertExists()
        onNodeWithTag("hoja-proxima").assertExists()
        app.cart.clear()
        onNodeWithText("Ahora no").performClick(); settle()
        esperar("app.cart.size == 3") { app.cart.size == 3 }
        assertEquals(listOf("Relajante 60 min", "Piedras calientes", "15 minutos más"), app.cart.map { it.name })
        assertEquals(350_000L, app.cart.sumOf { it.price })
        assertEquals("Laura Méndez", app.cartClient?.name)
        s.g.repo.close()
    }

    @Test
    fun losExtrasEnLaFichaDelServicio() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = sample("ex-ficha")
        val st = AppState(s.g, kotlinx.coroutines.MainScope())
        st.repo.currentUser.value = s.g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) { Box(Modifier.fillMaxSize()) { SpaServiceExtrasCard(s.relajante) } }
            }
        }
        settle()
        onNodeWithText("Extras de este servicio").assertExists()
        onNodeWithText("+RD$400 · sin tiempo extra").assertExists()
        onNodeWithText("+RD$600 · +15 min").assertExists()
        onNodeWithText("Un extra se puede poner en varios servicios a la vez.").assertExists()
        // Agregar uno: nombre, precio y minutos; queda en el servicio.
        onNodeWithText("＋ Agregar extra").performClick(); settle()
        onNodeWithTag("hoja-extra").assertExists()
        val fields = onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Exfoliación")
        fields[1].performTextInput("300")
        fields[2].performTextReplacement("20")
        settle()
        onNodeWithTag("guardar-extra").performClick(); settle()
        esperar("SpaExtras.all(s.g.repo).any { it.name == 'Exfoliación' }") { SpaExtras.all(s.g.repo).any { it.name == "Exfoliación" } }
        val e = SpaExtras.all(s.g.repo).single { it.name == "Exfoliación" }
        assertEquals(30_000L, e.price); assertEquals(20, e.minutes); assertEquals(listOf(s.relajante), e.services)
        esperar("onAllNodesWithText('+RD\$300 · +20 min').fetchSemanticsNodes().isNotEmpty()") { onAllNodesWithText("+RD$300 · +20 min").fetchSemanticsNodes().isNotEmpty() }
        // Cambiar → Quitar.
        onAllNodesWithText("Cambiar")[3].performClick(); settle()
        onNodeWithText("Quitar").performClick(); settle()
        esperar("SpaExtras.all(s.g.repo).none { it.name == 'Exfoliación' }") { SpaExtras.all(s.g.repo).none { it.name == "Exfoliación" } }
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

    private fun shoot(dir: File, g: AppGraph, name: String, w: Int, h: Int, setup: (AppState) -> Unit) = scene(dir, name, w, h) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; setup(app) }
    }

    /** Reservas en línea encendidas para masajes (todos los días, de 9 a 6, cada hora). */
    private fun bookingsOn(s: Sample) = runBlocking {
        val r = s.g.repo
        r.saveSettings(r.currentSettings().let { st ->
            st.copy(bookingSpa = com.vitrinapos.data.Bookings.encode(com.vitrinapos.data.Bookings.conf(st, com.vitrinapos.data.BookingKind.SPA).copy(on = true,
                slug = "spa-armonia", days = "1,2,3,4,5,6,7", open = "09:00", close = "18:00", minHours = 0, maxDays = 30, step = 60, confirm = false)))
        })
    }

    /** La captura de lo que se ve ahora (solo con -Dscreenshots=CARPETA). */
    private fun ComposeUiTest.shotIf(name: String) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val img = org.jetbrains.skia.Image.makeFromBitmap((this as androidx.compose.ui.test.SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun reservaDelMostradorEnElCelular() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val s = sample("ex-mostrador-cel")
        bookingsOn(s)
        startApp(s) { it.selectTab(Screen.SpaHome); it.open(Screen.BookingForm(com.vitrinapos.data.BookingKind.SPA)) }
        onNodeWithText("Relajante 60 min").performClick(); settle()
        onNodeWithTag("extra-${s.piedras.id}").performClick(); settle()
        onNodeWithText("Total · 60 min").assertExists()
        onNodeWithText("RD$2,900.00").assertExists()
        shotIf("extras-mostrador-celular")
        s.g.repo.close()
    }

    @Test
    fun reservaDelMostradorConExtras() = runDesktopComposeUiTest(width = 1280, height = 1100) {
        val s = sample("ex-mostrador")
        bookingsOn(s)
        startApp(s) { it.selectTab(Screen.SpaHome); it.open(Screen.BookingForm(com.vitrinapos.data.BookingKind.SPA)) }
        // Sin masaje no hay extras; al elegir el Relajante salen sus casillas y el total de abajo suma los extras.
        onNodeWithTag("extras-cita").assertDoesNotExist()
        onNodeWithText("Relajante 60 min").performClick(); settle()
        onNodeWithTag("extras-cita").assertExists()
        onNodeWithTag("extra-${s.piedras.id}").performClick(); settle()
        onNodeWithTag("extra-${s.quince.id}").performClick(); settle()
        onNodeWithText("Total · 75 min").assertExists()
        onNodeWithText("RD$3,500.00").assertExists()
        onNodeWithText("Mañana").performClick(); settle()
        esperar("onAllNodesWithText('10 am').fetchSemanticsNodes().isNotEmpty()") { onAllNodesWithText("10 am").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("10 am").performClick(); settle()
        shotIf("extras-mostrador-pc")
        onNode(hasSetTextAction() and hasText("Nombre")).performTextInput("Rosa Peña")
        onNode(hasSetTextAction() and hasText("Teléfono (WhatsApp)")).performTextInput("8095550199"); settle()
        onNodeWithText("Guardar reserva").performClick(); settle()
        val tomorrow = Time.addDays(Time.startOfDay(), 1)
        esperar("la cita de mañana guardada") { runBlocking { s.g.repo.appointmentsBetween(tomorrow, Time.addDays(tomorrow, 1)) }.isNotEmpty() }
        val a = runBlocking { s.g.repo.appointmentsBetween(tomorrow, Time.addDays(tomorrow, 1)) }.single()
        assertEquals(75L, a.minutes)
        assertEquals(listOf("Piedras calientes", "15 minutos más"), SpaExtras.of(a).map { it.name })
        s.g.repo.close()
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample("ex-capturas")
        val g = s.g
        runBlocking { g.repo.setAppointmentStatus(s.cita, AppointmentStatus.ARRIVED) }
        shoot(dir, g, "extras-cita-pc", 1280, 900) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(s.cita)) }
        shoot(dir, g, "extras-cita-celular", 412, 1500) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(s.cita)) }
        shoot(dir, g, "extras-agenda-pc", 1400, 860) { it.selectTab(Screen.Agenda) }
        shoot(dir, g, "extras-agenda-celular", 412, 900) { it.selectTab(Screen.Agenda) }
        shoot(dir, g, "extras-detalle-celular", 412, 1000) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentDetail(s.cita)) }
        shoot(dir, g, "extras-ficha-celular", 412, 2600) { it.selectTab(Screen.More); it.open(Screen.ProductForm(s.relajante)) }
        for ((name, w) in listOf("extras-servicio-pc" to 560, "extras-servicio-celular" to 412)) scene(dir, name, w, 420) {
            val st = remember { AppState(g, kotlinx.coroutines.MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) { SpaServiceExtrasCard(s.relajante) }
                }
            }
        }
        g.repo.close()
    }
}
