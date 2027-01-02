package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SpaNoShows
import com.vitrinapos.data.Time
import com.vitrinapos.ui.screens.BookingPreview
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Masajes (94): clientes que faltan en la pantalla (maqueta aprobada, E): la regla en Masajes → Reservas en línea, "Faltó 2
 * veces" en la agenda y en Nueva cita (solo con la regla encendida) y en la ficha "Faltó 2 de N citas", las faltas y
 * "Perdonar las faltas", en el celular y en la computadora. Las capturas para revisar contra la maqueta:
 *   ./gradlew :composeApp:desktopTest --tests '*ClientesQueFaltanUiTest*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class ClientesQueFaltanUiTest {
    @AfterTest fun off() { BookingPreview.base = null; BookingPreview.tab = null }

    private class Spa(val g: AppGraph, val carmen: Long, val misses: List<Long>)

    /** El Spa Armonía de la agenda, con Carmen Díaz (hoy a las 3:00, por confirmar), que no vino dos veces este mes. */
    private fun spa(tag: String, on: Boolean): Spa {
        val s = MasajesAgendaTest.sample(tag)
        val r = s.g.repo
        val carmen = r.db.clientQueries.selectAll().executeAsList().first { it.name == "Carmen Díaz" }
        val misses = listOf(-20, -9).map { d ->
            val id = r.applyLocal(Op.SaveAppointment(null, carmen.id, carmen.name, carmen.phone, null, "Relajante 60 min", null, if (d == -20) "Ana" else "Rosa", "",
                Time.addDays(Time.startOfDay(), d) + 10 * 3_600_000L, 60)).toString().toLong()
            r.applyLocal(Op.SetAppointmentStatus(id, AppointmentStatus.NO_SHOW)); id
        }
        if (on) rule(s.g, true)
        return Spa(s.g, carmen.id, misses)
    }

    private fun rule(g: AppGraph, on: Boolean) {
        val st = g.repo.currentSettings()
        g.repo.applyLocal(Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(Bookings.conf(st, BookingKind.SPA).copy(on = true, slug = "spa-armonia", noShowOn = on)))))
    }

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2000 else 1440 to 1100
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
    fun laAgendaYNuevaCitaAvisanSoloConLaReglaEncendida() {
        val s = spa("cqf-agenda", on = false)
        // Apagada: nada.
        app(s.g, false, { it.selectTab(Screen.Agenda) }) {
            waitFor { has("Carmen Díaz") }
            assertFalse(has("Faltó"))
        }
        rule(s.g, true)
        for (phone in listOf(false, true)) app(s.g, phone, { it.selectTab(Screen.Agenda) }) {
            waitFor { has("Faltó 2 veces") }
            assertEquals(1, onAllNodesWithText("Faltó 2 veces").fetchSemanticsNodes().size, "solo en la cita de Carmen")
        }
        app(s.g, true, { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(clientId = s.carmen, packageId = null, day = Time.addDays(Time.startOfDay(), 1))) }) {
            waitFor { has("Faltó 2 veces") }
        }
        // Nueva cita sin ficha: con el teléfono escrito.
        app(s.g, true, { it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(day = Time.addDays(Time.startOfDay(), 1))) }) {
            settle()
            assertFalse(has("Faltó"))
        }
        s.g.repo.close()
    }

    @Test
    fun laFichaDiceLasFaltasYSePerdonan() {
        val s = spa("cqf-ficha", on = true)
        app(s.g, true, { it.selectTab(Screen.More); it.open(Screen.ClientDetail(s.carmen)) }) {
            waitFor { has("Faltó 2 de") }
            assertTrue(has("Relajante 60 min") && has("No vino · Ana") && has("No vino · Rosa"))
            onNode(hasTestTag("perdonar-faltas")).tap(); settle()
            waitFor { has("ya no cuentan para la regla") }
            onNode(hasText("Perdonar")).tap(); settle()
            waitFor { SpaNoShows.count(s.g.repo, s.carmen, "") == 0 }
            waitFor { !has("Faltó 2 de") }
        }
        // Apagada, la ficha no dice nada.
        rule(s.g, false)
        app(s.g, false, { it.selectTab(Screen.More); it.open(Screen.ClientDetail(s.carmen)) }) {
            waitFor { has("Carmen Díaz") }
            assertFalse(has("Perdonar las faltas"))
        }
        s.g.repo.close()
    }

    @Test
    fun laReglaEnReservasEnLinea() {
        val s = spa("cqf-regla", on = false)
        BookingPreview.base = "https://reservas.facturaprord.online"
        BookingPreview.tab = 1
        app(s.g, false, { it.selectTab(Screen.More); it.open(Screen.Bookings(BookingKind.SPA)) }) {
            waitFor { has("Clientes que faltan") }
            // Apagada de entrada: solo el interruptor.
            assertFalse(has("Qué pasa en la página de reservas"))
            onNode(hasTestTag("faltas-regla")).tap(); settle()
            waitFor { has("Qué pasa en la página de reservas") }
            assertTrue(has("Pedirle depósito siempre") && has("No dejarlo reservar en línea") && has("Solo avisarme"))
            assertTrue(has("Reserva normal; en la agenda sale \"Faltó 2 veces\""))
            // Sin depósitos en Cobros en línea, lo dice.
            assertTrue(has("enciende los depósitos en Cobros en línea"))
            onNode(hasTestTag("faltas-no-dejar")).tap(); settle()
            onNode(hasText("Guardar")).tap(); settle()
            waitFor { Bookings.conf(s.g.repo.currentSettings(), BookingKind.SPA).noShowOn }
            val c = Bookings.conf(s.g.repo.currentSettings(), BookingKind.SPA)
            assertEquals(SpaNoShows.BLOCK, c.noShowDo); assertEquals(2, c.noShowMin)
        }
        app(s.g, true, { it.selectTab(Screen.More); it.open(Screen.Bookings(BookingKind.SPA)) }) {
            waitFor { has("Clientes que faltan") && has("No dejarlo reservar en línea") }
        }
        s.g.repo.close()
    }

    // ---------- Capturas para revisar contra la maqueta ----------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shoot(dir: File, g: AppGraph, name: String, w: Int, h: Int, setup: (AppState) -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; setup(app) }
        }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = spa("cqf-capturas", on = true)
        val g = s.g
        BookingPreview.base = "https://reservas.facturaprord.online"
        shoot(dir, g, "faltas-reservas-pc", 1400, 1500) { it.selectTab(Screen.More); it.open(Screen.Bookings(BookingKind.SPA)) }
        BookingPreview.tab = 1
        shoot(dir, g, "faltas-reservas-celular", 412, 2600) { it.selectTab(Screen.More); it.open(Screen.Bookings(BookingKind.SPA)) }
        shoot(dir, g, "faltas-agenda-pc", 1400, 860) { it.selectTab(Screen.Agenda) }
        shoot(dir, g, "faltas-agenda-celular", 412, 1000) { it.selectTab(Screen.Agenda) }
        shoot(dir, g, "faltas-nueva-cita-celular", 412, 700) {
            it.selectTab(Screen.Agenda); it.open(Screen.AppointmentForm(clientId = s.carmen, packageId = null, day = Time.addDays(Time.startOfDay(), 1)))
        }
        shoot(dir, g, "faltas-ficha-pc", 1400, 1100) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(s.carmen)) }
        shoot(dir, g, "faltas-ficha-celular", 412, 1800) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(s.carmen)) }
        g.repo.close()
    }
}
