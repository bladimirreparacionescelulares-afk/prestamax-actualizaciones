package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AgendaInfo
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Hr
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.NextAppointmentSheet
import com.vitrinapos.ui.screens.apptBadges
import com.vitrinapos.ui.screens.apptStatusText
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Masajes: agenda más clara (colores con su leyenda, la línea de "ahora", 📦 🎁 ⚠, "faltan N min", "No vino (2.ª vez)", la
 * vista por cabinas), "¿Agendamos la próxima?" al terminar, y vacaciones y horas bloqueadas (maqueta aprobada, A, C y D).
 * Las capturas para revisar contra la maqueta:
 *   ./gradlew :composeApp:desktopTest --tests '*MasajesAgendaTest*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class MasajesAgendaTest {
    private val hour = HOUR

    class Sample(val g: AppGraph, val laura: Long, val juan: Long, val rosaUser: Long)

    companion object {
        private const val HOUR = 3_600_000L
        /** El Spa Armonía de la maqueta: Ana, Carlos y Rosa (unida a su ficha, de vacaciones), tres cabinas y las citas de hoy. */
        fun sample(tag: String): Sample {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            var laura = 0L; var juan = 0L; var rosa = 0L
            runBlocking {
                r.saveSettings(r.settings.value.copy(businessName = "Spa Armonía", onboarded = true, modSpa = true, modTaller = false, businessType = "SPA",
                    currencySymbol = "RD$", requireCash = false))
                r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
                rosa = r.saveUser(null, "Rosa Díaz Pérez", "1357", Roles.SELLER, true)
                r.saveSettings(r.currentSettings().copy(spaOpen = "09:00", spaClose = "18:00", spaBuffer = 0, spaRooms = "Cabina 1,Cabina 2,Cabina 3", spaSetupDone = true,
                    spaTherapists = Therapists.format(listOf(Therapist("Ana", 30, lunch = 13 * 60), Therapist("Carlos", 25), Therapist("Rosa", 25, userId = rosa)))))
                suspend fun product(name: String, sessions: Int, price: Long) = r.productById(r.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio",
                    true, false, null, "", isService = true, sessions = sessions, sessionDays = if (sessions > 0) 180 else 0)))!!
                val relax = product("Relajante 60 min · 10 sesiones", 10, 1_500_000)
                val descon = product("Descontracturante 60 min · 5 sesiones", 5, 900_000)
                val piedras = product("Piedras calientes 90 min", 0, 260_000)
                val facial = product("Facial 60 min", 0, 150_000)
                suspend fun client(name: String, phone: String, health: String = "") = r.clientById(r.saveClient(null, name, phone, "", "", "", "", healthNotes = health))!!
                val cl = client("Laura Méndez", "829-555-0172", "Alergia al aceite de almendra")
                laura = cl.id
                val cj = client("Juan Pérez", "809-555-0101"); juan = cj.id
                val cm = client("María Gómez", "849-555-0190")
                val cp = client("Pedro Rosario", "809-555-0133")
                val cs = client("José Martínez", "829-555-0144")
                val ca = client("Ana Ruiz", "809-555-0120")
                val clm = client("Luis Mota", "809-555-0111")
                val cc = client("Carmen Díaz", "809-555-0155")
                for ((pr, c) in listOf(relax to cl, descon to cj, relax to cm, relax to ca)) r.recordSale(listOf(CartLine.of(pr)), c, 0, PaymentMethods.CASH, 10_000_000, null)
                fun pk(c: com.vitrinapos.db.Client) = runBlocking { r.packagesOfClient(c.id).first() }
                // El paquete de María es un regalo.
                r.driver.execute(null, "UPDATE clientPackage SET giftFrom = 'Su hija' WHERE id = ?", 1) { bindLong(0, pk(cm).id) }
                val d0 = Time.startOfDay()
                suspend fun cita(c: com.vitrinapos.db.Client, pr: com.vitrinapos.db.Product, pack: Long?, h: Double, min: Int, who: String, room: String, status: String, day: Long = d0): Long {
                    val id = r.saveAppointment(Op.SaveAppointment(null, c.id, c.name, c.phone, pr.id, pr.name, pack, who, room, day + (h * HOUR).toLong(), min))
                    if (status != AppointmentStatus.PENDING) r.setAppointmentStatus(id, status)
                    return id
                }
                val A = AppointmentStatus
                cita(ca, relax, pk(ca).id, 9.0, 60, "Ana", "", A.DONE)
                cita(cl, relax, pk(cl).id, 10.0, 60, "Ana", "Cabina 2", A.IN_ROOM)
                cita(cj, descon, pk(cj).id, 10.0, 60, "Carlos", "Cabina 1", A.ARRIVED)
                // Luis ya había faltado hace dos semanas.
                cita(clm, facial, null, 11.0, 60, "Carlos", "", A.NO_SHOW, Time.addDays(d0, -14))
                cita(clm, facial, null, 11.0, 60, "Carlos", "", A.NO_SHOW)
                cita(cm, relax, pk(cm).id, 12.0, 60, "Ana", "Cabina 1", A.CONFIRMED)
                cita(cp, piedras, null, 14.0, 90, "Carlos", "Cabina 3", A.CONFIRMED)
                cita(cc, facial, null, 15.0, 60, "Ana", "", A.PENDING)
                cita(cs, facial, null, 16.5, 60, "Carlos", "", A.PENDING)
                // Rosa: vacaciones aprobadas en Recursos Humanos, de hoy a dentro de 4 días.
                r.db.payrollQueries.leaveInsert(rosa, Time.local(d0).date.toString(), Time.local(Time.addDays(d0, 4)).date.toString(), 5, "", Time.now(), Hr.VACATION, Hr.APPROVED, 0,
                    "Bladimir Sánchez", "Bladimir Sánchez", Time.now())
                // Carlos tiene mañana de 2 a 4 bloqueado (cita médica).
                r.saveSpaBlock("Carlos", Time.addDays(d0, 1) + 14 * HOUR, Time.addDays(d0, 1) + 16 * HOUR, "Cita médica")
            }
            return Sample(g, laura, juan, rosa)
        }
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
    fun loQueDiceCadaCita() {
        val s = sample("ma-textos")
        val r = s.g.repo
        val list = runBlocking { r.appointmentsBetween(Time.addDays(Time.startOfDay(), -14), Time.addDays(Time.startOfDay(), 1)) }
        val info = runBlocking { r.agendaInfo(list) }
        val inRoom = list.first { it.status == AppointmentStatus.IN_ROOM }
        assertEquals("En cabina · faltan 18 min", apptStatusText(inRoom, inRoom.startAt + 42 * 60_000L, info))
        assertEquals("En cabina · ya debía terminar", apptStatusText(inRoom, inRoom.startAt + 61 * 60_000L, info))
        val noShows = list.filter { it.status == AppointmentStatus.NO_SHOW }.sortedBy { it.startAt }
        assertEquals("No vino", apptStatusText(noShows[0], 0, info))
        assertEquals("No vino (2.ª vez)", apptStatusText(noShows[1], 0, info))
        assertEquals(listOf("📦", "⚠"), apptBadges(inRoom, info))
        assertEquals(listOf("📦", "🎁"), apptBadges(list.first { it.clientName == "María Gómez" }, info))
        assertEquals(emptyList(), apptBadges(list.first { it.clientName == "Pedro Rosario" }, AgendaInfo()))
        r.close()
    }

    @Test
    fun agendaEnLaComputadora() = runDesktopComposeUiTest(width = 1400, height = 900) {
        val s = sample("ma-pc")
        startApp(s) { it.selectTab(Screen.Agenda) }
        // Arriba: cuántas citas y cuántas confirmadas (sin la que no vino). Abajo, la leyenda.
        onNode(hasText("· 7 citas · 5 confirmadas", substring = true)).assertExists()
        onAllNodesWithTag("leyenda").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        onAllNodesWithText("Por confirmar").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        onNodeWithText("No vino (2.ª vez)").assertExists()
        // Rosa está de vacaciones: su columna sale rayada con el aviso (quien entró ve Recursos Humanos: dice "vacaciones").
        onNode(hasText("Rosa está de vacaciones hasta el", substring = true)).assertExists()
        // Por cabinas: una columna por cabina y "Sin cabina".
        onNodeWithText("Cabinas").performClick(); settle()
        assertTrue(onAllNodesWithText("Cabina 3").fetchSemanticsNodes().size >= 2)
        onNodeWithText("Sin cabina").assertExists()
        // Bloquear horas: la hoja y lo bloqueado en la agenda.
        onNodeWithTag("bloquear-horas").performClick(); settle()
        onNodeWithTag("hoja-bloquear").assertExists()
        onNodeWithTag("bloquear").performClick(); settle()
        val offs = runBlocking { s.g.repo.spaOff(Time.startOfDay(), Time.addDays(Time.startOfDay(), 1)) }
        assertTrue(offs.any { it.blockId != null && it.therapist == "Ana" }, offs.toString())
        s.g.repo.close()
    }

    @Test
    fun agendaEnElCelularConLaLineaDeAhora() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = sample("ma-celular")
        startApp(s) { it.selectTab(Screen.Agenda) }
        onAllNodesWithTag("ahora").fetchSemanticsNodes().let { assertEquals(1, it.size) }
        onNode(hasText("Rosa está de vacaciones hasta el", substring = true)).assertExists()
        onNodeWithTag("terapeutas-cabinas").assertExists()
        s.g.repo.close()
    }

    @Test
    fun nuevaCitaApagaAQuienNoEsta() = runDesktopComposeUiTest(width = 412, height = 1000) {
        val s = sample("ma-nueva")
        val tomorrow = Time.addDays(Time.startOfDay(), 1)
        val app = startApp(s) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(day = tomorrow)) }
        // A las 10 Rosa está de vacaciones; a las 3 de la tarde Carlos también tiene bloqueado.
        onNode(hasText("Rosa · 🌴 vacaciones")).assertExists()
        onNode(hasText("Rosa está de vacaciones hasta el", substring = true)).assertExists()
        onNodeWithTag("repetir").assertExists()
        assertTrue(app.stack.isNotEmpty())
        s.g.repo.close()
    }

    @Test
    fun agendamosLaProxima() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val s = sample("ma-proxima")
        val r = s.g.repo
        val laura = runBlocking { r.appointmentsBetween(Time.startOfDay(), Time.addDays(Time.startOfDay(), 1)).first { it.clientName == "Laura Méndez" } }
        runBlocking { r.setAppointmentStatus(laura.id, AppointmentStatus.DONE) }
        val done = runBlocking { r.appointment(laura.id)!! }
        val st = AppState(s.g, kotlinx.coroutines.MainScope())
        st.repo.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        var closed = false
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) { Box(Modifier.fillMaxSize()) { NextAppointmentSheet(done) { closed = true } } }
            }
        }
        settle()
        onNodeWithText("¿Agendamos la próxima?").assertExists()
        onNode(hasText("le quedan 9 sesiones del paquete", substring = true)).assertExists()
        onNodeWithText("Otra fecha…").assertExists()
        // "Agendar" se enciende cuando la hoja termina de buscar las horas libres (en una máquina lenta tarda más).
        esperar("Agendar encendido", ms = 45_000) { onAllNodes(hasTestTag("agendar-proxima") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("agendar-proxima").performClick(); settle()
        esperar("se cerró la hoja") { closed }
        val next = runBlocking { r.appointmentsBetween(Time.addDays(Time.startOfDay(), 7), Time.addDays(Time.startOfDay(), 8)) }.single()
        assertEquals(laura.startAt + 7 * 24 * hour, next.startAt)
        assertEquals("Ana", next.therapist); assertEquals("Cabina 2", next.room); assertEquals(laura.packageId, next.packageId)
        r.close()
    }

    /** En el celular la línea de abajo del título ("Laura Méndez · Relajante… · le quedan 9 sesiones del paquete") baja a dos líneas, sin "…". */
    @Test
    fun agendamosLaProximaEnElCelularNoSeCorta() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = sample("ma-proxima-celular")
        val r = s.g.repo
        val laura = runBlocking { r.appointmentsBetween(Time.startOfDay(), Time.addDays(Time.startOfDay(), 1)).first { it.clientName == "Laura Méndez" } }
        runBlocking { r.setAppointmentStatus(laura.id, AppointmentStatus.DONE) }
        val done = runBlocking { r.appointment(laura.id)!! }
        val st = AppState(s.g, kotlinx.coroutines.MainScope())
        st.repo.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalAppState provides st) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) { Box(Modifier.fillMaxSize()) { NextAppointmentSheet(done) {} } }
            }
        }
        settle()
        val line = onNode(hasText("le quedan 9 sesiones del paquete", substring = true))
        line.assertExists()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        line.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(2, layout.lineCount, "baja a dos líneas")
        assertTrue(!layout.hasVisualOverflow, "no se corta con …")
        r.close()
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

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample("ma-capturas")
        val g = s.g
        val tomorrow = Time.addDays(Time.startOfDay(), 1)
        shoot(dir, g, "agenda-pc", 1400, 860) { it.selectTab(Screen.Agenda) }
        shoot(dir, g, "agenda-celular", 412, 1000) { it.selectTab(Screen.Agenda) }
        shoot(dir, g, "nueva-cita-celular", 412, 1300) { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(day = tomorrow)) }
        val laura = runBlocking { g.repo.appointmentsBetween(Time.startOfDay(), tomorrow).first { it.clientName == "Laura Méndez" } }
        scene(dir, "proxima-pc", 1280, 800) {
            val st = remember { AppState(g, kotlinx.coroutines.MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            CompositionLocalProvider(LocalAppState provides st) { com.vitrinapos.ui.theme.VitrinaTheme(dark = false) { Box(Modifier.fillMaxSize()) { NextAppointmentSheet(laura) { } } } }
        }
        scene(dir, "proxima-celular", 412, 900) {
            val st = remember { AppState(g, kotlinx.coroutines.MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            CompositionLocalProvider(LocalAppState provides st) { com.vitrinapos.ui.theme.VitrinaTheme(dark = false) { Box(Modifier.fillMaxSize()) { NextAppointmentSheet(laura) { } } } }
        }
        g.repo.close()
    }
}
