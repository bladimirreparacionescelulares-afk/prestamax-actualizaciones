package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairLink
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.code
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Vender: al escanear el recibo del taller (el QR con el enlace completo o REP-0042) sale la tarjeta rápida de la orden y el
 * carrito no se toca. "Entregar y cobrar" usa la misma entrada del taller (pregunta si se cobran juntos) y, al entregar,
 * se vuelve a Vender con el carrito como estaba. En el Taller, el recibo sigue abriendo la orden directamente.
 * Capturas con -Dscreenshots=CARPETA [-Dguia=.../guia/capturas].
 */
@OptIn(ExperimentalTestApi::class)
class VenderReciboTallerTest {
    private val key = "k3y0fthew0rksh0p1234567890abcdef"

    /** Milicen con 2 equipos listos (el Lenovo con abono), Pedro con uno en diagnóstico y Andrés con uno entregado. */
    private class Data(val g: AppGraph, val lenovo: Long, val oukitel: Long, val samsung: Long, val iphone: Long)

    private fun setup(name: String): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, themeMode = "LIGHT", printerId = ""))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            fun product(n: String, price: Long, stock: Double = 10.0) = runBlocking { r.saveProduct(ProductDraft(null, n, "", null, null, price / 2, price, stock, 0.0, "und", true, true, null, "")) }
            product("Funda Samsung A15", 40_000)
            product("Cargador tipo C 25W", 65_000)
            product("Protector de pantalla", 25_000)
            product("Audífonos BT", 90_000)
            val pLen = product("Pantalla Lenovo K10", 150_000, 4.0)
            val pOuk = product("Pantalla OUKITEL C61", 80_000, 4.0)
            val milicen = r.saveClient(null, "Milicen Ramos", "809-555-0142", "", "", "", "")
            val samsung = r.saveRepair(RepairDraft(clientName = "Pedro Almonte", clientPhone = "809-222-3344", brand = "Samsung", model = "A10",
                problem = "No enciende", diagnosisFee = 30_000))
            r.setRepairStatus(samsung, RepairStatus.DIAGNOSIS)
            val iphone = r.saveRepair(RepairDraft(clientName = "Andrés Núñez", clientPhone = "809-333-4455", brand = "iPhone", model = "XS max",
                problem = "Cambio de pantalla", estimate = 160_000))
            r.setRepairStatus(iphone, RepairStatus.READY)
            val o = r.repairById(iphone)!!
            r.deliverRepair(iphone, listOf(CartLine(null, "Reparación iPhone XS max (${o.code})", o.code, 1.0, 160_000, 0, true, null, false)), true, PaymentMethods.CASH, 160_000)
            val lenovo = r.saveRepair(RepairDraft(clientId = milicen, clientName = "Milicen Ramos", clientPhone = "809-555-0142", deviceType = com.vitrinapos.data.DeviceTypes.TABLET,
                brand = "Lenovo", model = "Tab K10", problem = "Cambio de pantalla", estimate = 230_000, deposit = 50_000))
            r.addRepairLine(lenovo, pLen, 1.0, 150_000)
            r.setRepairStatus(lenovo, RepairStatus.READY)
            val oukitel = r.saveRepair(RepairDraft(clientId = milicen, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "OUKITEL", model = "C61 Pro",
                problem = "Cambio de pantalla", estimate = 130_000))
            r.addRepairLine(oukitel, pOuk, 1.0, 80_000)
            r.setRepairStatus(oukitel, RepairStatus.READY)
            Data(g, lenovo, oukitel, samsung, iphone)
        }
    }

    /** El QR del recibo: el enlace completo de la orden (como lo escribe el lector de códigos). */
    private fun link(g: AppGraph, id: Long) = "https://api.facturaprord.online" + RepairLink.path(42, key, runBlocking { g.repo.repairById(id)!!.number })

    private fun code(g: AppGraph, id: Long) = runBlocking { g.repo.repairById(id)!!.code }

    /** Lo que había en el carrito: nombre y cantidad. */
    private fun cartOf(app: AppState) = app.cart.map { it.name to it.qty }

    @Test
    fun escanearElEnlaceMuestraLaTarjetaYEntregarVuelveAVender() {
        val d = setup("vender-recibo-taller")
        val g = d.g
        app(g, false, { a -> a.selectTab(Screen.Pos); a.addToCart(a.repo.products.value.first { it.name == "Funda Samsung A15" }) }) { app ->
            val before = cartOf(app)
            assertEquals(listOf("Funda Samsung A15" to 1.0), before)
            // El lector escribe el enlace completo del QR (unas 75 letras) y Enter: sale la tarjeta, no se abre otra pantalla.
            assertTrue(wedge(link(g, d.lenovo)))
            waitFor { has("Recibo del taller escaneado") }
            assertEquals(Screen.Pos, app.current)
            assertEquals(d.lenovo, app.scannedRepair)
            assertEquals(before, cartOf(app), "el carrito no se toca")
            assertTrue(has("Lenovo Tab K10"))
            assertTrue(has("Milicen Ramos · 809-555-0142"))
            assertTrue(has(code(g, d.lenovo)))
            assertTrue(has("✅ Listo para entregar"))
            // Lo que debe, como en la lista: 2,300 − 500 de abono.
            assertTrue(has("RD$1,800 (abonó 500)"))
            assertTrue(has("Milicen tiene otro equipo listo:", substring = true))
            assertTrue(has("OUKITEL C61 Pro (${code(g, d.oukitel)}) · RD$1,300. Al entregar te pregunta si los cobras juntos.", substring = true))
            assertTrue(has("Lo que tienes en el carrito se queda ahí."))
            onNode(hasTestTag("rep-escaneado-novedad")).assertExists()
            // "Entregar y cobrar": la pregunta de cobrar juntos (Milicen tiene 2 equipos).
            onNode(hasTestTag("rep-escaneado-entregar")).tap(); settle()
            waitFor { has("Milicen Ramos tiene 2 equipos en el taller") }
            assertNull(app.scannedRepair)
            onNode(hasTestTag("juntos-solo")).tap(); settle()
            waitFor { has("Entregar ${code(g, d.lenovo)}") }
            assertEquals(before, cartOf(app))
            // Entregar: se vuelve a Vender con el carrito como estaba.
            onAllNodesWithText("y entregar", substring = true)[0].tap(); settle()
            waitFor { runBlocking { g.repo.repairById(d.lenovo)!!.status } == RepairStatus.DELIVERED }
            waitFor { app.current == Screen.Pos }
            assertEquals(before, cartOf(app))
            assertFalse(has("Recibo del taller escaneado"))
        }
        g.repo.close()
    }

    @Test
    fun verLaOrdenEntregadaYNoLista() {
        val d = setup("vender-recibo-ver")
        val g = d.g
        app(g, false, { a -> a.selectTab(Screen.Pos) }) { app ->
            // REP-0001 (escrito o en el código de barras): la tarjeta; "Ver la orden" abre la orden.
            assertTrue(wedge(code(g, d.samsung)))
            waitFor { has("Recibo del taller escaneado") }
            assertTrue(has("🔍 En diagnóstico"))
            // No está lista: sin "Entregar y cobrar"; sí "Enviar novedad".
            assertTrue(onAllNodes(hasTestTag("rep-escaneado-entregar")).fetchSemanticsNodes().isEmpty())
            onNode(hasTestTag("rep-escaneado-novedad")).tap(); settle()
            waitFor { has("Enviar novedad al cliente") }
            assertNull(app.scannedRepair)
            assertEquals(Screen.Pos, app.current)
        }
        app(g, false, { a -> a.selectTab(Screen.Pos) }) { app ->
            assertTrue(wedge(link(g, d.samsung)))
            waitFor { has("Recibo del taller escaneado") }
            onNode(hasTestTag("rep-escaneado-ver")).tap(); settle()
            waitFor { app.current == Screen.RepairDetail(d.samsung) }
            assertNull(app.scannedRepair)
        }
        app(g, false, { a -> a.selectTab(Screen.Pos) }) { app ->
            // Entregada: el estado con su fecha y solo "Ver la orden".
            assertTrue(wedge(link(g, d.iphone)))
            waitFor { has("Recibo del taller escaneado") }
            assertTrue(has("📦 Entregado el", substring = true))
            assertTrue(has("Cobrado"))
            assertTrue(has("RD$1,600"))
            assertTrue(onAllNodes(hasTestTag("rep-escaneado-entregar")).fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodes(hasTestTag("rep-escaneado-novedad")).fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodes(hasTestTag("rep-escaneado-juntos")).fetchSemanticsNodes().isEmpty())
            onNode(hasTestTag("rep-escaneado-ver")).assertExists()
            // Un número que no existe: el aviso de siempre, sin tarjeta nueva.
            app.scannedRepair = null; settle()
            assertTrue(wedge("REP-0099"))
            settle()
            assertNull(app.scannedRepair)
        }
        g.repo.close()
    }

    @Test
    fun enElCelularYEnElTaller() {
        val d = setup("vender-recibo-cel")
        val g = d.g
        app(g, true, { a -> a.selectTab(Screen.Pos) }) { app ->
            assertTrue(wedge(link(g, d.oukitel)))
            waitFor { has("Recibo del taller escaneado") }
            assertTrue(has("OUKITEL C61 Pro"))
            assertTrue(has("Lenovo Tab K10 (${code(g, d.lenovo)}) · RD$1,800", substring = true))
            assertEquals(Screen.Pos, app.current)
        }
        // En el Taller el recibo sigue abriendo la orden directamente (sin tarjeta).
        app(g, false, { a -> a.selectTab(Screen.Taller) }) { app ->
            assertTrue(wedge(link(g, d.lenovo)))
            waitFor { app.current == Screen.RepairDetail(d.lenovo) }
            assertNull(app.scannedRepair)
            assertFalse(has("Recibo del taller escaneado"))
        }
        g.repo.close()
    }

    /** Las capturas: la tarjeta en la computadora y el celular (con el aviso de cobrar juntos), una en diagnóstico y una entregada. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = setup("vender-recibo-shots")
        val g = d.g
        fun shot(name: String, w: Int, h: Int, density: Float, id: Long, webp: File? = null) {
            ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    app.selectTab(Screen.Pos)
                    app.cart.clear()
                    app.addToCart(app.repo.products.value.first { it.name == "Funda Samsung A15" })
                    app.scannedRepair = id
                }
            }.use { sc ->
                var t = 0L
                repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                sc.render(t).use { img ->
                    if (webp != null) img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { webp.writeBytes(it.bytes) }
                    else File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        }
        try {
            if (dir != null) {
                shot("1-tarjeta-juntos-pc", 1440, 900, 1.4f, d.lenovo)
                shot("2-tarjeta-juntos-cel", 412, 892, 2f, d.lenovo)
                shot("3-tarjeta-diagnostico-pc", 1440, 900, 1.4f, d.samsung)
                shot("4-tarjeta-entregada-pc", 1440, 900, 1.4f, d.iphone)
                shot("5-tarjeta-entregada-cel", 412, 892, 2f, d.iphone)
            }
            if (guia != null) shot("", 1440, 900, 1f, d.lenovo, File(guia, "taller-recibo-escaneado-vender-pc.webp"))
        } finally {
            g.repo.close()
        }
    }

    // ---------------- Ayudas ----------------

    /** El lector de códigos: escribe rápido (5 ms por letra) y Enter. true si alguien lo tomó. */
    private fun wedge(code: String): Boolean {
        var at = System.currentTimeMillis()
        code.forEach { ScanWedge.char(it, at); at += 5 }
        return ScanWedge.enter(at)
    }

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa con [setup] y luego [block], en celular (412 x 1000) o computadora (1280 x 860). */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1000 else 1280 to 860
        var state: AppState? = null
        ScanWedge.reset(); TypingFocus.reset()
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
        ScanWedge.reset(); TypingFocus.reset()
    }
}
