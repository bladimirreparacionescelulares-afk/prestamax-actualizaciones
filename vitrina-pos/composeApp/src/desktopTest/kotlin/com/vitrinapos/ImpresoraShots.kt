package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.PrinterLink
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.Platform
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.print.NetPrinterFound
import com.vitrinapos.print.NetScan
import com.vitrinapos.print.PrinterException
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
 * Configuración → Impresora: elegir cómo está conectada (USB o de la computadora, red, Bluetooth), buscar en la red,
 * elegir la encontrada, escribir la IP y la prueba con un error claro. En el celular (como Android: Bluetooth, USB y
 * Red) y en una Mac. Con -Dscreenshots=carpeta guarda las capturas; con -Dguia=carpeta, las de la guía (1.7):
 * config-impresora-celular e impresora-red-celular.
 */
@OptIn(ExperimentalTestApi::class)
class ImpresoraShots {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }

    /** Un equipo con una red 192.168.1.x donde hay dos impresoras y una impresora USB conectada. */
    private class EquipoDePrueba(base: Platform, val android: Boolean) : Platform by base {
        override val isDesktop: Boolean get() = !android
        override val platformName: String get() = if (android) "Android" else "Mac OS X"
        override val printerLinks: List<String> get() = PrinterLink.choices(!android)
        override suspend fun localAddresses() = listOf("192.168.1.23")
        override suspend fun scanNetworkPrinters() = NetScan(
            listOf("192.168.1.x"),
            listOf(NetPrinterFound("192.168.1.87", 9100, "EPSON TM-T20II", true), NetPrinterFound("192.168.1.120", 9100, null, false)),
        )
        override suspend fun listPrinters(link: String): List<PrinterDevice> = when (link) {
            PrinterLink.USB -> if (android) listOf(PrinterDevice("usb:0416:5011", "Printer POS-80 · USB", "USB · 0416:5011"))
            else listOf(
                PrinterDevice("usb:0416:5011", "Printer POS-80 · USB directo", "USB directo · 0416:5011"),
                PrinterDevice("HP_LaserJet", "HP_LaserJet", "Impresora de la computadora · por red"),
            )
            PrinterLink.BT -> listOf(PrinterDevice("66:22:AA:01:02:03", "PT-210", "Bluetooth · 66:22:AA:01:02:03"))
            else -> emptyList()
        }
        override suspend fun printRaw(printer: PrinterDevice, bytes: ByteArray) {
            throw PrinterException("La Mac no deja usar esta impresora por USB directo (la está usando el sistema). Agrégala en Ajustes del Sistema → " +
                "Impresoras y escáneres, toca Buscar impresoras en Vitrina y elígela en la lista (sale como Impresora de la computadora).")
        }
    }

    private fun graph(android: Boolean): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("impresora").toString())
        val g = AppGraph(EquipoDePrueba(DesktopPlatform(), android))
        runBlocking {
            val r = g.repo
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", paperWidthMm = 80))
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    private fun run(g: AppGraph, phone: Boolean, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1500 else 1280 to 1000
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

    private fun SkikoComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    /** Espera a que salga [text] (lo que corre aparte, como la búsqueda, termina en otro hilo). */
    private fun SkikoComposeUiTest.waitText(text: String, substring: Boolean = false) {
        repeat(80) {
            mainClock.advanceTimeBy(100); Thread.sleep(25)
            if (onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()) return
        }
        onNodeWithText(text, substring = substring).assertExists()
    }

    private fun SkikoComposeUiTest.shot(name: String) {
        val d = dir ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** Captura para la guía, como las de GuiaShots: celular a 1.5x, de [fromDp] a [toDp] de alto, en WebP. */
    private fun SkikoComposeUiTest.guia(name: String, fromDp: Int, toDp: Int) {
        val d = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() } ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        val w = (img.width * 0.75f).toInt(); val h = ((toDp - fromDp) * 1.5f).toInt()
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(img, org.jetbrains.skia.Rect.makeXYWH(0f, fromDp * 2f, img.width.toFloat(), (toDp - fromDp) * 2f),
            org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
        listOf("webp", "png", "jpg").forEach { File(d, "$name.$it").delete() }
        File(d, "$name.webp").writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.WEBP, 80)!!.bytes)
    }

    @Test
    fun enElCelularPorLaRed() {
        val g = graph(android = true)
        run(g, phone = true) { app ->
            // Android: Bluetooth, USB y Red. Sin impresora, empieza en Bluetooth.
            onNodeWithText("Bluetooth").assertExists(); onNodeWithText("USB").assertExists(); onNodeWithText("Red").assertExists()
            onNodeWithText("Ninguna impresora elegida").assertExists()
            shot("impresora-cel-1-bluetooth")
            guia("config-impresora-celular", 0, 880)

            onNodeWithText("Red").performClick(); settle()
            waitText("Este equipo: 192.168.1.23 (red 192.168.1.x)")
            onNodeWithText("¿Cómo sé la IP de la impresora?").assertExists()
            shot("impresora-cel-2-red")

            onNodeWithText("Buscar en la red").performClick()
            waitText("EPSON TM-T20II (192.168.1.87)")
            onNodeWithText("Impresora en 192.168.1.120").assertExists()
            onNodeWithText("EPSON TM-T20II (192.168.1.87)").performClick(); settle()
            shot("impresora-cel-3-encontradas")
            guia("impresora-red-celular", 172, 830)

            // La elegida queda arriba, con la prueba; al guardar queda en este equipo como impresora de red.
            onNodeWithText("Por la red · IP 192.168.1.87, puerto 9100").assertExists()
            onNodeWithText("Imprimir prueba").assertExists()

            // Escribir la IP a mano: una mal escrita dice cómo va.
            onNodeWithText("IP de la impresora").performTextReplacement("192.168.1")
            onNodeWithText("Usar esta IP").performClick(); settle()
            onNodeWithText("Escribe la IP como sale en la hoja de la impresora", substring = true).assertExists()
            onNodeWithText("IP de la impresora").performTextReplacement("192.168.123.100")
            onNodeWithText("Usar esta IP").performClick(); settle()
            onNodeWithText("Red · 192.168.123.100").assertExists()
            // La de fábrica de Xprinter es de otra red: se avisa.
            onNodeWithText("Ojo: 192.168.123.100 es de la red 192.168.123.x", substring = true).assertExists()
            shot("impresora-cel-4-ip-a-mano")

            onAllNodesWithText("Guardar")[0].performClick()
            repeat(80) { if (app.repo.settings.value.printerId.isEmpty()) { mainClock.advanceTimeBy(100); Thread.sleep(25) } }
            val s = app.repo.settings.value
            assertEquals("net:192.168.123.100:9100", s.printerId)
            assertEquals(PrinterLink.NET, s.printerLink)

            // USB en Android (tableta de caja o cable OTG).
            onNodeWithText("USB").performClick(); settle()
            onNodeWithText("Buscar impresoras").performClick()
            waitText("Printer POS-80 · USB")
            shot("impresora-cel-5-usb")
        }
        g.repo.close()
    }

    @Test
    fun enLaMacUsbDirectoYRed() {
        val g = graph(android = false)
        run(g, phone = false) { app ->
            // En la computadora: USB o de la computadora, y Red (sin Bluetooth).
            onNodeWithText("USB o de la computadora").assertExists()
            onNodeWithText("Red (cable o Wi-Fi)").assertExists()
            assertTrue(onAllNodesWithText("Bluetooth").fetchSemanticsNodes().isEmpty())
            onNodeWithText("Buscar impresoras").performClick()
            waitText("Printer POS-80 · USB directo")
            onNodeWithText("Impresora de la computadora · por red").assertExists()
            onNodeWithText("Printer POS-80 · USB directo").performClick(); settle()
            onNodeWithText("Por cable USB, sin instalarla en el sistema").assertExists()
            // La Mac no la suelta: el error dice qué hacer, en la misma tarjeta.
            onNodeWithText("Imprimir prueba").performClick()
            waitText("Ajustes del Sistema → Impresoras y escáneres", substring = true)
            shot("impresora-pc-1-usb-mac")

            onNodeWithText("Red (cable o Wi-Fi)").performClick(); settle()
            waitText("Este equipo: 192.168.1.23 (red 192.168.1.x)")
            onNodeWithText("Buscar en la red").performClick()
            waitText("EPSON TM-T20II (192.168.1.87)")
            onNodeWithText("EPSON TM-T20II (192.168.1.87)").performClick(); settle()
            shot("impresora-pc-2-red")
            assertEquals("", app.repo.settings.value.printerId, "no se guarda hasta tocar Guardar")
        }
        g.repo.close()
    }
}
