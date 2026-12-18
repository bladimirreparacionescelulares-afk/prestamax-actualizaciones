package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.LogoRaster
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.TicketPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Capturas de los 10 diseños del ticket (cada uno en 80 y 58 mm, con su texto y lo que se manda a la impresora) y de la
 * galería "Cambiar diseño" en el celular y en la computadora. Con -Dscreenshots=/carpeta las guarda en tickets-shots/;
 * con -Dguia=/carpeta, la de la guía (2.8): ticket-disenos.
 */
@OptIn(ExperimentalTestApi::class)
class TicketDisenosShots {
    private val out = System.getProperty("screenshots")?.let { File(it, "tickets-shots") }?.also { it.mkdirs() }

    private fun graph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("disenos").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            // Un logo de ejemplo (un círculo verde con una letra).
            val logo = File(r.imagesDir, "logo.png").also { it.parentFile.mkdirs() }
            val img = java.awt.image.BufferedImage(160, 160, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            img.createGraphics().apply {
                setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                color = java.awt.Color(0x0E7C66); fillOval(0, 0, 160, 160)
                color = java.awt.Color.WHITE; font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 96); drawString("B", 46, 114); dispose()
            }
            javax.imageio.ImageIO.write(img, "png", logo)
            r.saveSettings(r.settings.value.copy(
                businessName = "Bladi Tech Celular", businessTagline = "Tu solución tecnológica", address = "Calle principal Angelina",
                phone = "849-409-8756", taxId = "1-31-12345-6", currencySymbol = "RD$", sellerName = "Bladimir", onboarded = true, logoPath = "logo.png",
                ticketFooter = "¡Gracias por su compra!\nSíguenos @bladitechcelular", ticketQrLink = "849-409-8756", printerId = "usb:0416:5011",
                printerName = "Printer POS-80 · USB directo", printerLink = "usb", ticketDesign = "CLASSIC",
            ))
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
        }
        return g
    }

    /** Cada diseño en 80 y 58 mm: la imagen, el texto y los bytes de la impresora (legibles: [ESC]…, franjas, letra). */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun cadaDiseno() {
        val g = graph()
        val s0 = g.repo.settings.value
        val logoImg = javax.imageio.ImageIO.read(File(g.repo.imagesDir, "logo.png"))
        for (design in Ticket.Design.entries) for (paper in listOf(80, 58)) {
            val s = s0.copy(ticketDesign = design.name, paperWidthMm = paper)
            val t = Ticket.sample(s)
            t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach { assertTrue(t.aligned(it).length <= t.cols(it.style)) }
            val d = out ?: continue
            val px = logoImg.getRGB(0, 0, logoImg.width, logoImg.height, null, 0, logoImg.width)
            val logo = LogoRaster.fromArgb(px, logoImg.width, logoImg.height, LogoRaster.logoDots(paper), LogoRaster.logoDots(paper) * 2 / 3)
            val name = "%02d-%s-%d".format(design.number, design.name.lowercase(), paper)
            File(d, "$name.txt").writeText(t.preview())
            File(d, "$name.escpos.txt").writeText(dump(t.escPos(ascii = false, openDrawer = false, logo = logo)))
            ImageComposeScene(if (paper == 80) 560 else 420, 1500, Density(2f)) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFFC9CFCD)) {
                    Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.width(if (paper == 80) 520.dp else 380.dp).background(Color.White).padding(horizontal = 10.dp, vertical = 14.dp)) {
                            TicketPreview(t, logo = logo, maxScale = 2f)
                        }
                    }
                }
            }.use { sc ->
                sc.render(0).close()
                sc.render(16_000_000).use { File(d, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        }
        g.repo.close()
    }

    /** Lo que se manda a la impresora, legible: los comandos entre corchetes y el texto tal cual (en PC850). */
    private fun dump(b: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        fun u(k: Int) = b[k].toInt() and 0xFF
        while (i < b.size) {
            val c = u(i)
            when {
                c == 0x1D && i + 1 < b.size && u(i + 1) == 0x76 -> {
                    val w = u(i + 4) + u(i + 5) * 256; val h = u(i + 6) + u(i + 7) * 256
                    val black = (0 until w * h).all { u(i + 8 + it) == 0xFF }
                    sb.append(if (black) "[NEGRO ${w * 8}x$h puntos]\n" else "[IMAGEN ${w * 8}x$h]\n"); i += 8 + w * h
                }
                c == 0x1D && u(i + 1) == 0x28 && u(i + 2) == 0x6B -> {
                    val len = u(i + 3) + u(i + 4) * 256
                    sb.append("[QR fn${u(i + 6)}" + (if (u(i + 6) == 80) " " + String(b, i + 8, len - 3, Charsets.US_ASCII) else "") + "]"); i += 5 + len
                }
                c == 0x1B && u(i + 1) == 0x45 -> { sb.append(if (u(i + 2) == 1) "[B]" else "[b]"); i += 3 }
                c == 0x1D && u(i + 1) == 0x21 -> { sb.append(when (u(i + 2)) { 0x11 -> "[2x]"; 0x01 -> "[ALTO]"; else -> "[1x]" }); i += 3 }
                c == 0x1D && u(i + 1) == 0x42 -> { sb.append(if (u(i + 2) == 1) "[INV]" else "[/INV]"); i += 3 }
                c == 0x1B && u(i + 1) == 0x61 -> { sb.append(listOf("[<]", "[|]", "[>]").getOrElse(u(i + 2)) { "[?]" }); i += 3 }
                c == 0x1B && u(i + 1) == 0x33 -> { sb.append("[LINEA ${u(i + 2)}]"); i += 3 }
                c == 0x1B && u(i + 1) == 0x32 -> { sb.append("[LINEA normal]"); i += 2 }
                c == 0x1B && (u(i + 1) == 0x40) -> { sb.append("[INICIO]"); i += 2 }
                c == 0x1B && (u(i + 1) == 0x74) -> { sb.append("[PC850]"); i += 3 }
                c == 0x1B && (u(i + 1) == 0x64) -> { sb.append("[AVANZA ${u(i + 2)}]"); i += 3 }
                c == 0x1D && u(i + 1) == 0x56 -> { sb.append("[CORTE]"); i += 4 }
                c == 0x1D && (u(i + 1) == 0x68 || u(i + 1) == 0x77 || u(i + 1) == 0x48) -> { i += 3 }
                c == 0x1D && u(i + 1) == 0x6B -> { val n = u(i + 3); sb.append("[BARRAS ${String(b, i + 4, n, Charsets.US_ASCII)}]"); i += 4 + n }
                c == 0x0A -> { sb.append('\n'); i++ }
                else -> { sb.append(String(byteArrayOf(b[i]), charset("IBM850"))); i++ }
            }
        }
        return sb.toString()
    }

    private fun run(g: AppGraph, phone: Boolean, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 900 else 1440 to 960
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    app.open(Screen.SettingsSection("impresora")); state = app
                }
            }
            settle()
            block(state!!)
        }
    }

    private fun SkikoComposeUiTest.settle() { repeat(10) { mainClock.advanceTimeBy(250) } }

    private fun SkikoComposeUiTest.shot(name: String) {
        val d = out ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        img.close()
    }

    /** Captura para la guía, como las de GuiaShots: a 1.5x, en WebP. */
    private fun SkikoComposeUiTest.guia(name: String) {
        val d = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() } ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        val w = (img.width * 0.75f).toInt(); val h = (img.height * 0.75f).toInt()
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(img, org.jetbrains.skia.Rect.makeWH(img.width.toFloat(), img.height.toFloat()), org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
        listOf("webp", "png", "jpg").forEach { File(d, "$name.$it").delete() }
        File(d, "$name.webp").writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.WEBP, 80)!!.bytes)
        img.close(); surface.close()
    }

    @Test
    fun galeriaEnLaComputadora() {
        val g = graph()
        run(g, phone = false) { app ->
            onNodeWithTag("diseno-elegido").assertExists()
            onNodeWithText("2. Ordenado").assertExists()
            shot("galeria-pc-0-configuracion")
            onNodeWithTag("cambiar-diseno").performClick(); settle()
            onNodeWithText("Elige el diseño del ticket").assertExists()
            (1..10).forEach { onNodeWithTag("diseno-$it").assertExists() }
            assertEquals(1, onAllNodesWithText("✓ Elegido").fetchSemanticsNodes().size)
            shot("galeria-pc-1-disenos")
            guia("ticket-disenos")
            onNodeWithTag("diseno-5").performClick(); settle()
            onNodeWithText("5. Total en recuadro").assertExists()
            assertEquals(2, onAllNodesWithText("Imprimir prueba").fetchSemanticsNodes().size, "la de la impresora y la del diseño")
            shot("galeria-pc-2-total-en-recuadro")
            onNodeWithText("Papel 58 mm").performClick(); settle()
            shot("galeria-pc-3-total-en-recuadro-58")
            onNodeWithTag("usar-diseno").performClick(); settle()
            // Queda en el borrador: "5. Total en recuadro" y "Guardar cambios".
            onNodeWithText("5. Total en recuadro").assertExists()
            onAllNodesWithText("Guardar", substring = true)[0].performClick(); settle()
            repeat(40) { if (app.repo.settings.value.ticketDesign != "BOXED") { mainClock.advanceTimeBy(100); Thread.sleep(25) } }
            assertEquals("BOXED", app.repo.settings.value.ticketDesign)
            assertEquals("usb:0416:5011", app.repo.settings.value.printerId, "la impresora sigue guardada")
            shot("galeria-pc-4-guardado")
        }
        g.repo.close()
    }

    @Test
    fun galeriaEnElCelular() {
        val g = graph()
        run(g, phone = true) { _ ->
            onNodeWithTag("cambiar-diseno").performScrollTo().performClick(); settle()
            onNodeWithText("Elige el diseño del ticket").assertExists()
            shot("galeria-cel-1-disenos")
            repeat(3) { onNodeWithTag("galeria-diseno-cuerpo").performTouchInput { swipeUp() }; settle() }
            shot("galeria-cel-2-abajo")
            onNodeWithTag("diseno-10").performClick(); settle()
            onNodeWithText("10. Con redes y QR").assertExists()
            shot("galeria-cel-3-con-redes-y-qr")
            assertTrue(onAllNodesWithTag("usar-diseno").fetchSemanticsNodes().isNotEmpty())
        }
        g.repo.close()
    }
}
