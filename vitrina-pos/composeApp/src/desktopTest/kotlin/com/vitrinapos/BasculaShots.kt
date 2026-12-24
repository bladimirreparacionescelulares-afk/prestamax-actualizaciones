package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.WeighInfo
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.Platform
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.ui.FunctionKeys
import com.vitrinapos.ui.ScanWedge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Una báscula de mentira por USB-serie (COM4) para las pruebas y las capturas (también la usa GuiaShots). Contesta como
 * Torrey (a "P", con lo que diga [frame]: "ST" quieto, "US" moviéndose) y como Toledo (a "W", con ese mismo peso).
 * Sin [frame] no contesta nada (la báscula "no responde").
 */
internal class BasculaDePrueba(base: Platform, private val frame: () -> String?) : Platform by base {
    override suspend fun serialPorts() = listOf(PrinterDevice("COM4", "COM4 · USB-SERIAL CH340", "USB"))
    override suspend fun scalePorts(link: String) = serialPorts()
    override suspend fun openSerial(id: String, baud: Int, format: String): LiveScale.Link = object : LiveScale.Link {
        private val out = java.io.ByteArrayOutputStream()
        override fun write(bytes: ByteArray) {
            val f = frame() ?: return
            val answer = when {
                bytes.contentEquals(byteArrayOf('P'.code.toByte())) -> f
                // Toledo: <STX>peso<CR>; moviéndose, con la línea de estado NCI "S10" (así se ve el peso que se mueve).
                bytes.contentEquals(byteArrayOf('W'.code.toByte())) ->
                    "\u0002" + Regex("""\d+\.\d+""").find(f)!!.value + " lb" + (if (f.startsWith("US")) "\nS10" else "") + "\r"
                else -> return
            }
            synchronized(out) { out.write(answer.toByteArray(Charsets.ISO_8859_1)) }
        }
        override fun read(maxMs: Int): ByteArray { Thread.sleep(5); return synchronized(out) { val b = out.toByteArray(); out.reset(); b } }
        override fun close() {}
    }
}

/**
 * Báscula conectada a la caja: venta por peso rápida. Una báscula Torrey de mentira por USB-serie (COM4) que contesta a
 * "P" con lo que diga [frame] ("ST" quieto, "US" moviéndose): la franja muestra el peso, tocar un pesable agrega la línea
 * correcta y la ventana de pesar se agrega sola al quedar quieto.
 */
class BasculaShots {
    @Volatile var frame: String? = "ST,GS,  1.270lb\r\n"

    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(BasculaDePrueba(DesktopPlatform()) { frame })
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false).copy(
                liveScaleOn = true, liveScaleLink = LiveScale.LINK_USB, liveScalePort = "COM4", liveScalePortName = "COM4 · USB-SERIAL CH340",
                liveScaleProto = LiveScale.TORREY, liveScaleFormat = "8N1", liveScaleTare = 0.02))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            fun d(n: String, price: Long, unit: String, tare: Double = 0.0, min: Double = 0.0, quick: Boolean = true, sc: String? = null) =
                ProductDraft(null, n, "", null, null, price * 3 / 4, price, 80.0, 5.0, unit, true, true, null, "",
                    scale = sc?.let { ScaleInfo(it, 0) }, weigh = WeighInfo(tare, min, quick))
            r.saveProduct(d("Salami Induveca", 32000, "lb", tare = 0.02, min = 0.1, sc = "01001").copy(code = "7460001000017"))
            r.saveProduct(d("Queso de freír", 26000, "lb"))
            r.saveProduct(d("Jamón", 28000, "lb"))
            r.saveProduct(d("Pechuga", 18500, "lb"))
            r.saveProduct(d("Arroz suelto", 3500, "lb"))
            r.saveProduct(d("Habichuelas", 9000, "lb"))
            r.saveProduct(d("Carne de res", 70000, "kg", quick = false))
            r.saveProduct(d("Refresco 2 L", 11000, "und", quick = false))
        }
        return g
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        repeat(200) { if (ok()) return; Thread.sleep(25) }
        error("No pasó: $what")
    }

    @Test
    fun pesarPrimeroYTocar() = runBlocking {
        frame = "ST,GS,  1.270lb\r\n"
        val g = setup("bascula-rapida")
        val app = AppState(g, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
        val ps = app.repo.db.productQueries.selectActive().executeAsList()
        fun p(n: String) = ps.first { it.name.startsWith(n) }
        // Lo guardado en la ficha: tara, mínimo y "Pesables".
        assertEquals(0.02, p("Salami").weighTare); assertEquals(0.1, p("Salami").weighMin); assertEquals(1L, p("Salami").weighQuick)
        assertEquals(6, com.vitrinapos.ui.screens.pesables(ps).size)
        // La franja: la báscula Torrey por USB dice 1.270 lb quieto.
        app.liveScale.acquire(app.settingsNow)
        waitFor("peso quieto") { app.liveScale.state.value.shown?.state == LiveScale.State.STABLE }
        assertEquals(1.27, app.liveScale.state.value.shown!!.weight)
        assertEquals("Torrey por USB", app.liveScale.describe(app.settingsNow))
        // Tocar el pesable: entra con el peso menos la funda (0.020): 1.250 lb × RD$ 320.00 = RD$ 400.00.
        app.tapProduct(p("Salami"))
        assertNull(app.weighing)
        val salami = app.cart.single()
        assertEquals(1.25, salami.qty); assertEquals(40_000L, salami.amount); assertTrue(salami.scale.startsWith("peso:"))
        // El mismo peso no entra dos veces: se abre la ventana para confirmarlo.
        app.tapProduct(p("Salami"))
        assertEquals(1, app.cart.size); assertEquals(p("Salami").id, app.weighing)
        app.weighing = null
        // Otro peso: queso de 0.875 lb (sin tara propia, se le quita la de la caja: 0.020).
        frame = "ST,GS,  0.895lb\r\n"
        waitFor("peso nuevo") { app.liveScale.state.value.shown?.weight == 0.895 && app.liveScale.state.value.settle != app.usedSettle }
        app.tapProduct(p("Queso"))
        assertEquals(0.875, app.cart.last().qty); assertEquals(22_750L, app.cart.last().amount)
        // Moviéndose: no se agrega, se abre la ventana.
        frame = "US,GS,  0.402lb\r\n"
        waitFor("moviéndose") { app.liveScale.state.value.reading?.state == LiveScale.State.MOTION }
        app.tapProduct(p("Jamón"))
        assertEquals(2, app.cart.size); assertEquals(p("Jamón").id, app.weighing)
        app.weighing = null
        // Menos del mínimo del salami (0.100 lb): tampoco.
        frame = "ST,GS,  0.090lb\r\n"
        waitFor("peso chico") { app.liveScale.state.value.shown?.weight == 0.09 && app.liveScale.state.value.shown?.state == LiveScale.State.STABLE }
        app.tapProduct(p("Salami"))
        assertEquals(2, app.cart.size); assertEquals(p("Salami").id, app.weighing)
        app.weighing = null
        // Tara con el botón (F9): la bandeja de 0.090 queda restada; luego el producto.
        assertTrue(app.scaleKey(9))
        assertEquals(0.09, app.liveScale.state.value.tare)
        frame = "ST,GS,  1.090lb\r\n"
        waitFor("con tara") { app.liveScale.state.value.shown?.weight == 1.0 && app.liveScale.state.value.settle != app.usedSettle }
        // Con la tara de la mano no se resta la del producto: 1.000 lb de pechuga a RD$ 185.00.
        app.tapProduct(p("Pechuga"))
        assertEquals(1.0, app.cart.last().qty); assertEquals(18_500L, app.cart.last().amount)
        // Cero (F10): lo que hay queda como cero.
        assertTrue(app.scaleKey(10))
        assertEquals(0.0, app.liveScale.state.value.shown!!.weight)
        // Sin nada encima, Tara no hace nada raro (avisa que falta el envase).
        assertEquals("Pon el envase en la báscula y toca Tara.", app.liveScale.tareNow())
        // F7: escribir el peso a mano y tocar el producto (F8 es "En espera").
        assertTrue(app.scaleKey(7)); assertTrue(app.typingWeight); app.typingWeight = false
        app.typedWeight = 0.5
        app.tapProduct(p("Habichuelas"))
        assertEquals(0.5, app.cart.last().qty); assertEquals(4_500L, app.cart.last().amount); assertNull(app.typedWeight)
        // Inventario en la unidad del producto: se vende y se descuenta 1.250 lb del salami.
        val before = p("Salami").stock
        app.repo.recordSale(app.cart.toList(), null, 0, com.vitrinapos.data.PaymentMethods.CASH, 1_000_000, null)
        assertEquals(before - 1.25, app.repo.productById(p("Salami").id)!!.stock, 1e-9)
        app.liveScale.release()
    }

    @Test
    fun basculaDeTeclado() = runBlocking {
        val g = setup("bascula-teclado")
        runBlocking { g.repo.updateSettings { it.copy(liveScaleLink = LiveScale.LINK_KEYB) } }
        // La conexión de la báscula es de este equipo (se guarda en "meta") y la configuración que leen la caja y la báscula
        // (app.settingsNow = repo.settings) se pone al día un instante después, en segundo plano. Antes se seguía sin esperar:
        // a veces la báscula arrancaba con la conexión vieja (USB, la Torrey de mentira que dice 1.270 lb y pisaba el peso
        // escrito) y typed() no tomaba lo escrito. Se espera a que la configuración diga "teclado" (con la báscula encendida).
        kotlinx.coroutines.withTimeout(10_000) {
            g.repo.settings.first { it.liveScaleLink == LiveScale.LINK_KEYB && it.liveScaleOn && it.liveScalePort == "COM4" }
        }
        val app = AppState(g, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        assertEquals(LiveScale.LINK_KEYB, app.settingsNow.liveScaleLink)
        app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
        val queso = app.repo.db.productQueries.selectActive().executeAsList().first { it.name.startsWith("Queso") }
        ScanWedge.reset()
        ScanWedge.weight = { text -> app.liveScale.typed(text, app.settingsNow) }
        app.liveScale.acquire(app.settingsNow)
        // La báscula "escribe" 0.895 rápido y con Enter: es el peso (no un código).
        var t = 1_000L
        "0.895".forEach { ScanWedge.char(it, t); t += 6 }
        assertTrue(ScanWedge.enter(t))
        assertEquals(0.895, app.liveScale.state.value.reading!!.weight)
        app.tapProduct(queso)
        assertEquals(0.875, app.cart.single().qty)
        // Una persona escribiendo despacio no cuenta como báscula.
        "1.500".forEach { ScanWedge.char(it, t); t += 200 }
        assertTrue(!ScanWedge.enter(t))
        ScanWedge.reset()
        app.liveScale.release()
    }

    /** La ventana de pesar se agrega sola cuando el peso nuevo se queda quieto. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun ventanaSeAgregaSola() {
        frame = "US,GS,  0.700lb\r\n"
        val g = setup("bascula-ventana")
        var app: AppState? = null
        val salami = g.repo.db.productQueries.selectActive().executeAsList().first { it.name.startsWith("Salami") }
        ImageComposeScene(412 * 2, 880 * 2, Density(2f)) {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first(); a.weighAutoMs = 200; a.weighing = salami.id; app = a }
        }.use { sc ->
            var t = 0L
            fun spin(n: Int) = repeat(n) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            spin(30)
            val a = assertNotNull(app)
            // Moviéndose: no se agrega.
            assertEquals(0, a.cart.size); assertEquals(salami.id, a.weighing)
            // Se queda quieto: se agrega solo y la ventana se cierra.
            frame = "ST,GS,  1.270lb\r\n"
            var n = 0
            while (a.cart.isEmpty() && n++ < 200) spin(1)
            assertEquals(1.25, a.cart.single().qty); assertNull(a.weighing)
        }
    }

    @Test
    fun teclasDeFuncion() {
        val stop = FunctionKeys.listen { it == 9 }
        assertTrue(FunctionKeys.press(9)); assertTrue(!FunctionKeys.press(11))
        stop()
        assertTrue(!FunctionKeys.press(9))
        // Android (tabletas con teclado): KEYCODE_F7 = 137 … KEYCODE_F12 = 142; las demás no se toman.
        assertEquals(listOf(7, 8, 9, 10, 12), listOf(137, 138, 139, 140, 142).map { FunctionKeys.fromAndroid(it) })
        assertEquals(listOf(0, 0, 0, 0), listOf(131, 141, 66, 7).map { FunctionKeys.fromAndroid(it) })
        // El lector de códigos sigue igual: una F en medio de la ráfaga no escribe nada (en Android no tiene letra).
        ScanWedge.reset()
        var read = ""
        val stopScan = ScanWedge.listen { read = it; true }
        var t = 5_000L
        "7460001000017".forEachIndexed { i, ch -> ScanWedge.char(ch, t); t += 5; if (i == 4) assertTrue(!FunctionKeys.press(FunctionKeys.fromAndroid(139))) }
        assertTrue(ScanWedge.enter(t))
        assertEquals("7460001000017", read)
        stopScan(); ScanWedge.reset()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("bascula-shots")
        val ps = g.repo.db.productQueries.selectActive().executeAsList()
        fun prod(n: String) = ps.first { it.name.startsWith(n) }
        // Directo en el carrito (como lo deja la báscula), sin el aviso de "agregado" que tapa la barra de cobrar.
        fun cart(app: AppState) {
            app.cart += com.vitrinapos.data.CartLine.of(prod("Salami"), 1.25).copy(scale = "peso:1:0")
            app.cart += com.vitrinapos.data.CartLine.of(prod("Queso"), 0.875).copy(scale = "peso:2:1")
            app.cart += com.vitrinapos.data.CartLine.of(prod("Refresco"), 1.0)
            // Lo pesado cuenta como un artículo: 3, no 3.125.
            assertEquals(3.0, app.cartCount)
        }
        data class Shot(val name: String, val w: Int, val h: Int, val frame: String?, val act: (AppState) -> Unit)
        val shots = listOf(
            Shot("1-ajustes-cel", 412, 900, "ST,GS,  1.250lb\r\n") { it.open(Screen.ScaleDevice) },
            Shot("1-ajustes-pc", 1440, 900, "ST,GS,  1.250lb\r\n") { it.open(Screen.ScaleDevice) },
            Shot("2-vender-cel", 412, 880, "ST,GS,  1.250lb\r\n") { cart(it); it.selectTab(Screen.Pos) },
            Shot("2-vender-pc", 1440, 900, "ST,GS,  1.250lb\r\n") { cart(it); it.selectTab(Screen.Pos) },
            Shot("3-ventana-cel", 412, 880, "ST,GS,  1.270lb\r\n") { it.weighAutoMs = 600_000; it.selectTab(Screen.Pos); it.weighing = prod("Salami").id },
            Shot("3-ventana-pc", 1440, 900, "ST,GS,  1.270lb\r\n") { it.weighAutoMs = 600_000; it.selectTab(Screen.Pos); it.weighing = prod("Salami").id },
            Shot("3-ventana-moviendose-cel", 412, 880, "US,GS,  0.640lb\r\n") { it.selectTab(Screen.Pos); it.weighing = prod("Queso").id },
            Shot("4-computadora-pc", 1440, 900, "ST,GS,  1.250lb\r\n") { cart(it); it.selectTab(Screen.Pos) },
            Shot("4-computadora-sinrespuesta-pc", 1440, 900, null) { cart(it); it.selectTab(Screen.Pos) },
            Shot("5-ficha-cel", 412, 1900, "ST,GS,  1.250lb\r\n") { it.open(Screen.ProductForm(prod("Salami").id)) },
            Shot("5-ficha-pc", 1440, 900, "ST,GS,  1.250lb\r\n") { it.open(Screen.ProductForm(prod("Salami").id)) },
        )
        for (s in shots) {
            frame = s.frame
            ImageComposeScene(s.w * 2, s.h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.cart.clear(); s.act(app) }
            }.use { sc ->
                var t = 0L
                repeat(if (s.frame == null) 220 else 70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "bascula-${s.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
