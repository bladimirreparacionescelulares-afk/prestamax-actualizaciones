package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleKeyboard
import com.vitrinapos.data.ScaleKeyboard.Paper
import com.vitrinapos.pdf.ScaleKeyboardPdf
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.ScaleSendPreview
import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * La hoja del teclado de la báscula en PDF (tamaño real, con y sin números y letras, con productos o vacía, carta o A4),
 * la lista en hoja y en ticket (32 y 48 letras), y el menú ⋮ de "Enviar a la báscula" hasta el visor de PDF.
 * Con -Dscreenshots=<carpeta> deja los PDF en hoja-teclado/ (para verlos o pasarlos a imagen).
 */
@OptIn(ExperimentalTestApi::class)
class HojaTecladoPdfTest {
    @AfterTest
    fun clean() = ScaleSendPreview.reset()

    private val platform = DesktopPlatform()
    private val out: File = System.getProperty("screenshots")?.let { File(it, "hoja-teclado") }?.also { it.mkdirs() }
        ?: Files.createTempDirectory("hoja-teclado").toFile()

    /** Los productos de la maqueta y algunos difíciles: nombres largos, la tecla 61 (flecha), la 112 y uno sin tecla. */
    private val items = listOf(
        1 to "Queso de freír" to 26_000, 2 to "Salami Induveca" to 18_000, 3 to "Jamón picado" to 12_345, 4 to "Queso de Freír" to 15_000,
        5 to "Mortadela" to 9_500, 6 to "Queso blanco" to 21_000, 7 to "Chuleta" to 23_500, 8 to "Pechuga" to 16_500,
        14 to "Chuletas ahumadas de cerdo sin hueso" to 1_234_500, 15 to "Longaniza" to 19_000, 16 to "Queso amarillo" to 34_000,
        40 to "Jamón de pavo bajo en grasa" to 42_000, 59 to "Pavo" to 15_000, 61 to "Supercalifragilísticoespialidoso" to 9_900,
        112 to "Tocineta" to 29_000, 150 to "Costilla" to 18_500,
    ).map { (a, price) -> val (n, name) = a; ScaleKeyboard.Item(n, ScaleKeyboard.keyOf(n), n.toString().padStart(5, '0'), name, price.toLong()) }

    private fun sheet(name: String, o: ScaleKeyboardPdf.Options): File {
        val f = File(out, "$name.pdf")
        platform.writePdf(f, o.paper.wPt, o.paper.hPt) { c ->
            ScaleKeyboardPdf.drawSheet(c, o, ScaleKeyboard.byKey(items), "RD$", "Colmado La Esquina", "16/12/2026")
        }
        return f
    }

    private fun text(f: File): String = Loader.loadPDF(f).use { PDFTextStripper().getText(it) }

    @Test
    fun laHojaSaleATamanoRealEnCartaYEnA4() {
        for (p in Paper.entries) {
            val f = sheet("hoja-${p.name.lowercase()}", ScaleKeyboardPdf.Options(true, false, p))
            Loader.loadPDF(f).use { d ->
                assertEquals(1, d.numberOfPages)
                val box = d.getPage(0).mediaBox
                assertEquals(p.wPt, box.width, 0.01f, "ancho de la hoja en puntos (${p.label} acostada)")
                assertEquals(p.hPt, box.height, 0.01f)
                assertEquals(p.wMm, box.width / 72.0 * 25.4, 0.05, "sin escalar: los milímetros del papel")
            }
        }
    }

    @Test
    fun conNumerosYLetrasOSinEllos() {
        val on = text(sheet("con-productos-y-numeros", ScaleKeyboardPdf.Options(true, true, Paper.CARTA)))
        val off = text(sheet("con-productos", ScaleKeyboardPdf.Options(true, false, Paper.CARTA)))
        for (t in listOf(on, off)) {
            assertTrue("Pechuga" in t && "Longaniza" in t && "Tocineta" in t, t)
            assertTrue("RD$165.00" in t && "RD$190.00" in t, "el precio con el símbolo:\n$t")
            assertTrue("Recorta por la línea de puntos · Colmado La Esquina · 16/12/2026" in t)
            assertTrue("5 cm" in t)
            assertFalse("Costilla" in t, "el 150 no tiene tecla")
        }
        val words = on.split(Regex("\\s+")).toSet()
        assertTrue(listOf("Esc", "Enter", "Shift", "Espacio", "112", "99", "57").all { it in words }, on)
        val offWords = off.split(Regex("\\s+")).toSet()
        assertFalse(listOf("Esc", "Enter", "Shift", "Espacio", "112", "99", "57").any { it in offWords }, "sin números ni letras:\n$off")
    }

    @Test
    fun vaciaConYSinNumeros() {
        val withKeys = text(sheet("vacia-con-numeros", ScaleKeyboardPdf.Options(false, true, Paper.A4)))
        val bare = text(sheet("vacia", ScaleKeyboardPdf.Options(false, false, Paper.CARTA)))
        assertFalse("Pechuga" in withKeys || "Pechuga" in bare, "vacía: sin productos")
        assertTrue("Esc" in withKeys && "112" in withKeys.split(Regex("\\s+")))
        // Vacía sin números: solo el cuadro, el marco y el pie.
        val left = bare.replace("Hoja del teclado · báscula Merkato MK-LPS1 (Rongta RLS1000)", "").replace("Imprime a tamaño real (100 %)", "")
            .replace("Recorta por la línea de puntos · Colmado La Esquina · 16/12/2026", "").replace("5 cm", "").trim()
        assertEquals("", left)
    }

    /** Con la letra de verdad del PDF: ningún nombre ni precio se sale de su tecla, con o sin números y letras. */
    @Test
    fun ningunNombreSeSaleDeSuTecla() {
        val f = File(out, "medidas.pdf")
        platform.writePdf(f, Paper.CARTA.wPt, Paper.CARTA.hPt) { c ->
            val m = ScaleKeyboard.Measure { t, s, b -> c.textWidth(t, s, b) }
            for (showKeys in listOf(false, true)) {
                for (it in items.filter { i -> i.key != null }) {
                    val cell = ScaleKeyboard.cell(it.key!!)
                    val box = ScaleKeyboardPdf.labelBox(cell, showKeys)
                    val w = ScaleKeyboard.mmToPt(box[2]); val h = ScaleKeyboard.mmToPt(box[3])
                    val l = ScaleKeyboardPdf.labelFor(cell, it, "RD$", showKeys, m)
                    assertTrue(l.lines.size in 1..3, "${it.name}: ${l.lines}")
                    l.lines.forEach { line -> assertTrue(c.textWidth(line, l.size, true) <= w + 0.01f, "'$line' (${it.name}) se sale: ${c.textWidth(line, l.size, true)} de $w") }
                    l.price?.let { p -> assertTrue(c.textWidth(p, l.priceSize) <= w + 0.01f, "precio $p se sale") }
                    assertTrue(l.height <= h + 0.01f, "${it.name} se sale a lo alto: ${l.height} de $h")
                    assertTrue(box[0] >= cell.x && box[0] + box[2] <= cell.x + cell.w && box[1] >= cell.y && box[1] + box[3] <= cell.y + cell.h)
                    if (it.name == "Pechuga") assertEquals(listOf("Pechuga"), l.lines, "un nombre corto en una línea")
                }
                // Los nombres cortos quedan en letra grande y legible.
                val pechuga = ScaleKeyboardPdf.labelFor(ScaleKeyboard.cell(8), items.first { it.number == 8 }, "RD$", showKeys, m)
                assertTrue(pechuga.size >= 8f, "Pechuga en ${pechuga.size} pt")
            }
        }
    }

    @Test
    fun laListaEnHoja() {
        for (p in Paper.entries) {
            val f = File(out, "lista-${p.name.lowercase()}.pdf")
            val (w, h) = ScaleKeyboardPdf.listSize(p)
            platform.writePdf(f, w, h) { c -> ScaleKeyboardPdf.drawList(c, p, items, "RD$", "Colmado La Esquina", "16/12/2026 5:15 p. m.") }
            Loader.loadPDF(f).use { d ->
                assertEquals(1, d.numberOfPages)
                assertEquals(w, d.getPage(0).mediaBox.width, 0.01f)
                assertTrue(d.getPage(0).mediaBox.height > d.getPage(0).mediaBox.width, "de pie")
            }
            val t = text(f)
            assertTrue("Productos de la báscula" in t && "actualizada 16/12/2026 5:15 p. m." in t, t)
            assertTrue("Tecla" in t && "Código" in t && "Producto" in t && "Precio/lb" in t)
            assertTrue("00015" in t && "Longaniza" in t && "RD$190.00" in t)
            assertTrue(t.indexOf("Queso de freír") < t.indexOf("Longaniza") && t.indexOf("Longaniza") < t.indexOf("Tocineta"), "por tecla")
            assertTrue("16 productos" in t)
            assertTrue("sin tecla" in t, "el 150 sale con — y la nota")
        }
        // Muchos productos: sigue en otra hoja con "Página 2 de 2".
        val many = (1..50).map { ScaleKeyboard.Item(it, ScaleKeyboard.keyOf(it), it.toString().padStart(5, '0'), "Producto $it", 10_000L) }
        val f = File(out, "lista-larga.pdf")
        val (w, h) = ScaleKeyboardPdf.listSize(Paper.CARTA)
        platform.writePdf(f, w, h) { c -> ScaleKeyboardPdf.drawList(c, Paper.CARTA, many, "RD$", "Colmado", "hoy") }
        Loader.loadPDF(f).use { assertEquals(2, it.numberOfPages) }
        assertTrue("Página 2 de 2" in text(f) && "Producto 50" in text(f))
        assertEquals((0 until 50).toList(), ScaleKeyboardPdf.listPages(Paper.CARTA, 50).flatten())
    }

    /** El ticket en 58 mm (32 letras) y 80 mm (48): ninguna línea se pasa, ningún nombre se pierde, las columnas alineadas. */
    @Test
    fun laListaEnTicketCabeEn32Y48() {
        for (paper in listOf(58, 80)) {
            for (design in Ticket.Design.entries) {
                val s = AppSettings().copy(businessName = "Colmado La Esquina de Doña Altagracia y sus Hijos", currencySymbol = "RD$", paperWidthMm = paper, ticketDesign = design.name)
                val t = Ticket.forScaleList(s, items, now = 1_797_000_000_000L)
                assertEquals(if (paper == 58) 32 else 48, t.width)
                val text = t.preview()
                t.lines.forEach { l -> assertTrue(t.aligned(l).length <= t.cols(l.style), "No cabe ($paper mm): '${t.aligned(l)}'") }
                assertTrue("PRODUCTOS DE LA BÁSCULA" in text, text)
                assertTrue(t.lines.any { it.text.startsWith("Tec Código") && it.text.trimEnd().endsWith("RD$/lb") }, text)
                val flat = text.replace(Regex("\\s+"), " ")
                items.forEach { i -> i.name.split(' ').forEach { w -> assertTrue(w in flat || w.length > 10, "Se perdió \"$w\" ($paper mm):\n$text") } }
                assertTrue(t.lines.any { it.text.startsWith("15  00015  Longaniza") && it.text.endsWith("190.00") }, text)
                assertTrue(t.lines.any { it.text.startsWith("-   00150  Costilla") }, "sin tecla:\n$text")
                assertTrue("16 productos" in text)
                // Todas las filas de productos: el precio pegado a la derecha.
                t.lines.filter { Regex("^\\d+ +\\d{5} ").containsMatchIn(it.text) }.forEach { assertEquals(t.width, it.text.length, "'${it.text}'") }
                if (System.getProperty("screenshots") != null) File(out, "lista-ticket-$paper-${design.name.lowercase()}.txt").writeText(text)
            }
        }
    }

    /** ⋮ → "Hoja del teclado": la ventana de la maqueta y, al tocar "Imprimir o guardar PDF", el visor con la hoja. */
    @Test
    fun delMenuAlVisor() = runDesktopComposeUiTest(width = 412, height = 900) {
        val s = BasculaEnvioShots.sample("hoja-teclado-menu")
        mainClock.autoAdvance = false
        setContent {
            App(s.g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend)
            }
        }
        fun settle() = repeat(8) { mainClock.advanceTimeBy(250) }
        settle()
        onNodeWithContentDescription("Más").performClick(); settle()
        onNodeWithText("Hoja del teclado").performClick(); settle()
        onNodeWithText("Hoja del teclado de la báscula").assertExists()
        onNodeWithText("Cada producto en su tecla (18 de 112)").assertExists()
        onNodeWithText("Imprimir números y letras").assertExists()
        onNodeWithText("Carta").assertExists()
        onNodeWithText("Imprimir o guardar PDF").performClick()
        var tries = 0
        while (tries++ < 80 && runCatching { onNodeWithText("Hoja del teclado de la báscula.pdf").assertExists() }.isFailure) { mainClock.advanceTimeBy(250); Thread.sleep(25) }
        onNodeWithText("Hoja del teclado de la báscula.pdf").assertExists()
        s.g.repo.close()
    }

    @Test
    fun laListaDesdeElMenu() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("hoja-teclado-lista")
        mainClock.autoAdvance = false
        setContent {
            App(s.g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend)
            }
        }
        fun settle() = repeat(8) { mainClock.advanceTimeBy(250) }
        settle()
        onNodeWithContentDescription("Más").performClick(); settle()
        onNodeWithText("Imprimir lista").performClick(); settle()
        onNodeWithText("18 productos con su tecla y su código, para que el vendedor sepa dónde está cada uno.").assertExists()
        onNodeWithText("En la impresora de tickets").assertExists()
        onNodeWithText("Elige una impresora en Configuración").assertExists()
        onNodeWithText("En hoja (PDF)").performClick()
        var tries = 0
        while (tries++ < 80 && runCatching { onNodeWithText("Productos de la báscula.pdf").assertExists() }.isFailure) { mainClock.advanceTimeBy(250); Thread.sleep(25) }
        onNodeWithText("Productos de la báscula.pdf").assertExists()
        s.g.repo.close()
    }
}
