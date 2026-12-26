package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.BookingPreview
import com.vitrinapos.ui.screens.washCardLink
import kotlinx.coroutines.cancel
import com.vitrinapos.ui.screens.PayPreview
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Reservas en línea separadas en la app: Lavadero → Reservas en línea y Masajes → Reservas en línea, cada uno con sus
 * reservas y su página; "¿Qué se reserva aquí?" marca lo que sale en masajes, y la ficha del servicio tiene
 * "Se reserva en Masajes" solo con masajes encendido.
 */
@OptIn(ExperimentalTestApi::class)
class ReservasSeparadasUiTest {
    @AfterTest fun off() { BookingPreview.base = null; BookingPreview.tab = null; PayPreview.on = false }

    private class Biz(val g: AppGraph, val camaras: Long, val masaje: Long)

    private fun biz(name: String, spa: Boolean = true): Biz {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        return runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.CARWASH.apply(r.settings.value).copy(businessName = "Bladitech", onboarded = true, currencySymbol = "RD$", requireCash = false,
                themeMode = "LIGHT", printerId = "", modSpa = spa).copy(washSetupDone = true, bookingOn = true, bookingSlug = "bladitech", bookingDays = "1,2,3,4,5,6,7", bookingMinHours = 0))
            val admin = r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
            r.seedWashServices()
            fun svc(n: String, book: Boolean?) = ProductDraft(null, n, "", null, null, 0, 150_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true, bookSpa = book)
            val masaje = r.saveProduct(svc("Masaje relajante", if (spa) true else null))
            r.saveProduct(svc("Lavado de KIA K5", null))
            val camaras = r.saveProduct(svc("Revisión Sistema de Cámaras", null))
            val at = Time.addDays(Time.startOfDay(), 1) + 14 * 3_600_000L
            val lavado = r.bookableServices(BookingKind.WASH).first().id
            r.applyLocal(Op.CreateBooking(BookingKind.WASH, at, listOf(lavado), "Juan Pérez", "8095550110", "CARRO", "A123456"))
            if (spa) r.applyLocal(Op.CreateBooking(BookingKind.SPA, at + 3_600_000L, listOf(masaje), "Laura Méndez", "8295550172"))
            Biz(g, camaras, masaje)
        }
    }

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2600 else 1440 to 1600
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
    fun cadaModuloVeSoloLoSuyo() {
        val b = biz("rs-ui-modulos")
        BookingPreview.base = "https://reservas.facturaprord.online"
        // Lavadero → Reservas en línea (computadora): solo lavados, su página y sus servicios.
        app(b.g, phone = false, { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(BookingKind.WASH)) }) {
            waitFor { has("Reservas del lavadero") && has("Juan Pérez") }
            assertFalse(has("Laura Méndez"), "las de masajes no salen en el lavadero")
            assertTrue(has("Tu página del lavadero") && has("Servicios en la página") && has("Horario del lavadero"))
            assertTrue(has("reservas.facturaprord.online/bladitech"))
            assertFalse(has("Masaje relajante"), "los masajes no salen en los servicios del lavadero")
        }
        // Masajes → Reservas en línea (celular): solo masajes y "¿Qué se reserva aquí?".
        BookingPreview.tab = 1
        app(b.g, phone = true, { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(BookingKind.SPA)) }) {
            waitFor { has("Reservas de masajes") && has("¿Qué se reserva aquí?") }
            assertTrue(has("reservas.facturaprord.online/bladitech-spa"))
            assertTrue(has("Lavado de KIA K5") && has("es del lavadero") && has("es del taller"))
            // Marcar "Revisión Sistema de Cámaras" (se guarda al tocar).
            onNode(hasClickAction() and hasText("Revisión Sistema de Cámaras", substring = true)).tap(); settle()
            waitFor { runBlocking { b.g.repo.productById(b.camaras)!!.bookSpa } == 1L }
            assertEquals(setOf(b.masaje, b.camaras), runBlocking { b.g.repo.bookableServices(BookingKind.SPA) }.map { it.id }.toSet())
        }
        BookingPreview.tab = 0
        app(b.g, phone = true, { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(BookingKind.SPA)) }) {
            waitFor { has("Laura Méndez") }
            assertFalse(has("Juan Pérez"), "las del lavadero no salen en masajes")
        }
        // La página de masajes no cambió la del lavadero.
        val s = b.g.repo.currentSettings()
        assertEquals("bladitech", Bookings.conf(s, BookingKind.WASH).slug)
        b.g.repo.close()
    }

    @Test
    fun laFichaDelServicioDiceSiSeReservaEnMasajes() {
        val b = biz("rs-ui-ficha")
        app(b.g, phone = true, { it.selectTab(Screen.WashHome); it.open(Screen.ProductForm(b.camaras)) }) {
            waitFor { has("Se reserva en Masajes") }
            onNode(hasClickAction() and hasText("Se reserva en Masajes", substring = true)).tap(); settle()
            onNode(hasClickAction() and hasText("Guardar servicio", substring = true)).tap(); settle()
            waitFor { runBlocking { b.g.repo.productById(b.camaras)!!.bookSpa } == 1L }
        }
        b.g.repo.close()
        // Sin masajes, la ficha no lo ofrece.
        val n = biz("rs-ui-ficha-sin-spa", spa = false)
        app(n.g, phone = true, { it.selectTab(Screen.WashHome); it.open(Screen.ProductForm(n.camaras)) }) {
            waitFor { has("Guardar servicio") }
            assertFalse(has("Se reserva en Masajes"))
        }
        n.g.repo.close()
    }

    /**
     * La TV, el QR del ticket y el carnet del socio van con el enlace de la página del lavadero; el cartel con QR de cada
     * página lleva arriba el nombre de esa página (vacío = el del negocio).
     */
    @Test
    fun losEnlacesDelLavaderoYElCartelSonDeSuPagina(): Unit = runBlocking {
        val b = biz("rs-ui-enlaces")
        val r = b.g.repo
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        try {
            val app = AppState(b.g, scope)
            app.bookingBaseUrl = "https://reservas.facturaprord.online"
            r.saveSettings(r.currentSettings().copy(washScreenKey = "clave-tv"))
            // Sin guardar la página del lavadero: el enlace de siempre.
            assertEquals("https://reservas.facturaprord.online/bladitech/t/L001-ABCD", app.washLiveLink("L001-ABCD"))
            // La página del lavadero con su enlace y su nombre: la TV, el ticket y el carnet la siguen.
            val wash = Bookings.conf(r.currentSettings(), BookingKind.WASH)
            r.saveSettings(r.currentSettings().copy(bookingWash = Bookings.encode(wash.copy(slug = "bladi-car-wash", name = "Bladi Car Wash"))))
            // La configuración de la app (el flujo) se pone al día un instante después de guardar.
            kotlinx.coroutines.withTimeout(10_000) {
                while (Bookings.conf(app.settingsNow, BookingKind.WASH).slug != "bladi-car-wash" || app.settingsNow.washScreenKey != "clave-tv") kotlinx.coroutines.delay(20)
            }
            assertEquals("bladitech", app.settingsNow.bookingSlug)
            assertEquals("https://reservas.facturaprord.online/bladi-car-wash/t/L001-ABCD", app.washLiveLink("L001-ABCD"))
            assertEquals("https://reservas.facturaprord.online/bladi-car-wash/pantalla?k=clave-tv", app.washScreenLink())
            assertEquals("https://reservas.facturaprord.online/bladi-car-wash/s/S-7K3P?k=clave", app.washCardLink("S-7K3P", "clave"))

            // El cartel: el del lavadero dice "Bladi Car Wash" arriba; el de masajes (sin nombre propio), el del negocio.
            val s = app.settingsNow
            val washPoster = com.vitrinapos.print.Ticket.forBookingPoster(s, "https://reservas.facturaprord.online/bladi-car-wash", "Lavado de vehículos", BookingKind.WASH).preview()
            val spaPoster = com.vitrinapos.print.Ticket.forBookingPoster(s, "https://reservas.facturaprord.online/bladitech-spa", "Masajes", BookingKind.SPA).preview()
            assertTrue("Bladi Car Wash" in washPoster && "Bladitech" !in washPoster, washPoster)
            assertTrue("Bladitech" in spaPoster && "Bladi Car Wash" !in spaPoster, spaPoster)
        } finally {
            scope.cancel()
            r.close()
        }
    }

    /** Cobros en línea con lavadero y masajes: cada página con su depósito y su "Cambiar" (guarda solo esa página). */
    @Test
    fun elDepositoDeCadaPaginaEnCobros() {
        val b = biz("rs-ui-deposito")
        runBlocking { b.g.repo.updateSettings { it.copy(payPractice = true, payDeposit = true, payDepositProvider = com.vitrinapos.data.Payments.PRACTICE) } }
        PayPreview.on = true
        app(b.g, phone = false, { it.open(Screen.PayOnline) }) {
            waitFor { has("Lavadero y masajes · lo que se pide para apartar la cita") }
            assertFalse(has("Lo que cambies aquí va a tus dos páginas"))
            // Las dos páginas, con lo que sacan de Cobros en línea (nunca se guardaron): 30 %, 2 h.
            assertEquals(2, onAllNodesWithText("30 % del total", substring = true).fetchSemanticsNodes().size)
            onAllNodes(hasClickAction() and hasText("Cambiar")).get(1).tap(); settle()
            waitFor { has("Depósito de la página de masajes") }
            onNode(hasSetTextAction() and hasText("% del total", substring = true)).performTextReplacement("40"); settle()
            onNode(hasClickAction() and hasText("Guardar")).tap(); settle()
            waitFor { Bookings.conf(b.g.repo.currentSettings(), BookingKind.SPA).depositPct == 40 }
            waitFor { has("40 % del total") }
        }
        val s = b.g.repo.currentSettings()
        assertEquals(30, Bookings.conf(s, BookingKind.WASH).depositPct)
        assertEquals(30, s.payDepositPct)
        // En el celular, el texto corto.
        app(b.g, phone = true, { it.open(Screen.PayOnline) }) {
            waitFor { has("40 % · ") && has("30 % · ") }
            assertFalse(has("40 % del total"))
        }
        b.g.repo.close()
        // Con un solo módulo, como antes (sin las filas de cada página).
        val n = biz("rs-ui-deposito-uno", spa = false)
        app(n.g, phone = false, { it.open(Screen.PayOnline) }) {
            waitFor { has("Toca para cambiar el porcentaje, el mínimo y las horas") }
            assertFalse(has("lo que se pide para apartar la cita"))
        }
        n.g.repo.close()
    }

    /** Protección y Google Maps de cada página: al actualizar sale lo del negocio; si se borra el enlace, esa página ya no lo muestra. */
    @Test
    fun proteccionYMapsDeCadaPagina() {
        val b = biz("rs-ui-maps")
        runBlocking { b.g.repo.updateSettings { it.copy(bookingPerPhone = 3, bookingMapsUrl = "https://maps.app.goo.gl/local-1") } }
        BookingPreview.base = "https://reservas.facturaprord.online"
        app(b.g, phone = false, { it.selectTab(Screen.WashHome); it.open(Screen.Bookings(BookingKind.SPA)) }) {
            waitFor { has("Máximo 3 reservas por teléfono al día en esta página · contra robots") }
            assertFalse(has("igual en tus dos páginas"))
            assertTrue(has("Sirve si los masajes están en otro local o en otra entrada"))
            assertTrue(has("https://maps.app.goo.gl/local-1"))
            onNode(hasSetTextAction() and hasText("Cómo llegar", substring = true)).performTextReplacement(""); settle()
            onNode(hasClickAction() and hasText("Guardar")).tap(); settle()
            waitFor { Bookings.conf(b.g.repo.currentSettings(), BookingKind.SPA).mapsUrl == "" }
        }
        val s = b.g.repo.currentSettings()
        // Masajes quedó con lo suyo (sin "Cómo llegar"); el lavadero sigue con el del negocio.
        assertEquals(3, Bookings.conf(s, BookingKind.SPA).perPhone)
        assertEquals("", Bookings.mapsUrl(s, BookingKind.SPA))
        assertEquals("https://maps.app.goo.gl/local-1", Bookings.mapsUrl(s, BookingKind.WASH))
        b.g.repo.close()
    }
}
