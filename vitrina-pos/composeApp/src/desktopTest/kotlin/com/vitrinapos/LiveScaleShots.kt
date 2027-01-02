package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.Platform
import com.vitrinapos.platform.PrinterDevice
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Báscula conectada a la caja (1.69): con una báscula Toledo de mentira en el puerto COM3. */
class LiveScaleShots {
    /** Lo que responde la báscula de mentira a "W" (Toledo): el peso, "?a" (moviéndose)… o nada. */
    @Volatile var answer: String? = "\u000200235\r"

    private inner class FakePlatform(base: DesktopPlatform) : Platform by base {
        override suspend fun serialPorts() = listOf(PrinterDevice("COM3", "COM3 · USB-Serial (Prolific)", "Prolific USB-to-Serial"))
        override suspend fun openSerial(id: String, baud: Int, format: String): LiveScale.Link = object : LiveScale.Link {
            private val out = java.io.ByteArrayOutputStream()
            override fun write(bytes: ByteArray) { if (bytes.contentEquals(byteArrayOf('W'.code.toByte()))) answer?.let { out.write(it.toByteArray(Charsets.ISO_8859_1)) } }
            override fun read(maxMs: Int): ByteArray { Thread.sleep(5); val b = out.toByteArray(); out.reset(); return b }
            override fun close() {}
        }
    }

    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(FakePlatform(DesktopPlatform()))
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false).copy(
                scaleOn = true, scalePrefixes = "20,21", liveScaleOn = true, liveScalePort = "COM3", liveScalePortName = "COM3 · USB-Serial (Prolific)"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            fun d(n: String, price: Long, stock: Double, unit: String, sc: String?) =
                ProductDraft(null, n, "", null, null, price * 3 / 4, price, stock, 5.0, unit, true, true, null, "", scale = sc?.let { com.vitrinapos.data.ScaleInfo(it, 0) })
            r.saveProduct(d("Pollo entero", 6700, 86.5, "lb", "01234"))
            r.saveProduct(d("Queso de freír", 21000, 30.0, "lb", "01235"))
            r.saveProduct(d("Tomate", 4500, 60.0, "lb", "01237"))
            r.saveProduct(d("Carne de res", 32000, 40.0, "kg", "01238"))
            r.saveProduct(d("Arroz Selecto 5 lb", 24500, 50.0, "und", null))
        }
        return g
    }

    @Test
    fun pesaYAgrega() = runBlocking {
        val g = setup("bascula-viva")
        val app = AppState(g, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
        val ps = app.repo.db.productQueries.selectActive().executeAsList()
        val pollo = ps.first { it.name == "Pollo entero" }
        // Tocar un producto por libra abre la ventana de pesar; uno por unidad se agrega como siempre.
        app.tapProduct(pollo)
        assertEquals(pollo.id, app.weighing)
        app.tapProduct(ps.first { it.name.startsWith("Arroz") })
        assertEquals(1, app.cart.size)
        // La báscula de mentira responde 2.35 lb y se queda quieta.
        app.liveScale.acquire(app.settingsNow)
        var ui = app.liveScale.state.value
        repeat(60) { if (ui.reading?.state != LiveScale.State.STABLE) { Thread.sleep(50); ui = app.liveScale.state.value } }
        assertEquals(2.35, ui.reading!!.weight); assertEquals(LiveScale.State.STABLE, ui.reading!!.state)
        assertTrue(app.addWeighed(pollo, LiveScale.inUnit(ui.reading!!, pollo.unit), fromScale = true))
        val line = app.cart.last()
        assertEquals(2.35, line.qty); assertEquals(15745, line.amount); assertTrue(line.scale.startsWith("peso:"))
        // El peso que vino de la báscula no se cambia a mano sin permiso de precios… y el admin sí puede.
        // Otra pesada del mismo producto es otra línea.
        assertTrue(app.addWeighed(pollo, 1.0, fromScale = true))
        assertEquals(3, app.cart.size)
        // Carne por kilo con la báscula en libras: 2.35 lb = 1.066 kg.
        assertEquals(1.066, LiveScale.inUnit(ui.reading!!, "kg"))
        app.liveScale.release()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("bascula-viva-shots")
        val ps = g.repo.db.productQueries.selectActive().executeAsList()
        fun prod(n: String) = ps.first { it.name.startsWith(n) }
        fun cart(app: AppState) { app.addToCart(prod("Arroz")); app.addWeighed(prod("Queso"), 0.8, fromScale = true) }
        data class Shot(val name: String, val w: Int, val h: Int, val answer: String?, val act: (AppState) -> Unit)
        val shots = listOf(
            Shot("viva-ajustes-pc", 1440, 900, "\u000200235\r") { it.open(Screen.ScaleLabels) },
            Shot("viva-ajustes-cel", 412, 1600, "\u000200235\r") { it.open(Screen.ScaleLabels) },
            Shot("viva-pesar-pc", 1440, 900, "\u000200235\r") { cart(it); it.selectTab(Screen.Pos); it.weighing = prod("Pollo").id },
            Shot("viva-moviendose-pc", 1440, 900, "\u0002?a\r") { cart(it); it.selectTab(Screen.Pos); it.weighing = prod("Queso").id },
            Shot("viva-cero-pc", 1440, 900, "\u000200000\r") { cart(it); it.selectTab(Screen.Pos); it.weighing = prod("Tomate").id },
            Shot("viva-sinrespuesta-pc", 1440, 900, null) { cart(it); it.selectTab(Screen.Pos); it.weighing = prod("Carne").id },
            Shot("viva-pesar-cel", 412, 880, "\u000200235\r") { cart(it); it.open(Screen.Checkout); it.weighing = prod("Pollo").id },
            Shot("viva-caja-pc", 1440, 900, "\u000200235\r") { cart(it); it.addWeighed(prod("Pollo"), 2.35, fromScale = true); it.selectTab(Screen.Pos) },
        )
        for (s in shots) {
            answer = s.answer
            ImageComposeScene(s.w * 2, s.h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.cart.clear(); s.act(app) }
            }.use { sc ->
                var t = 0L
                // "No responde" tarda unas lecturas en salir.
                repeat(if (s.answer == null) 220 else 70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "${s.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
