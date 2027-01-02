package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.SampleData
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.LogoRaster
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.TicketPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tickets de la 2.6: los dos diseños en 58 y 80 mm caben en el papel, llevan el logo y el código de barras de la venta,
 * y ese código vuelve a dar el número de la venta.
 * Con -Dscreenshots=/carpeta guarda cómo se ven (y con -Dlogo=/ruta/logo.png, con ese logo).
 */
class TicketDesignTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun disenosDelTicket(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("tickets").toString())
        val graph = AppGraph(DesktopPlatform())
        val repo = graph.repo
        SampleData.load(repo)
        repo.saveSettings(repo.settings.value.copy(businessName = "Repuestos Sánchez", address = "Av. Duarte #45, Santo Domingo", phone = "809-555-0100",
            taxId = "1-01-01063-2", logoPath = "logo.png", currencySymbol = "RD$"))
        repo.openCashSession(0)
        val products = repo.db.productQueries.selectActive().executeAsList()
        val lines = products.take(3).mapIndexed { i, p -> CartLine.of(p, (i % 2 + 1).toDouble()) }
        val saleId = repo.recordSale(lines, null, 0, PaymentMethods.CASH, 1_000_000, null)
        val sale = repo.saleById(saleId)!!
        val items = repo.saleItems(saleId)

        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val logoFile = System.getProperty("logo")?.let(::File)
        for (design in Ticket.Design.entries) for (paper in listOf(58, 80)) {
            val s = repo.settings.value.copy(ticketDesign = design.name, paperWidthMm = paper)
            val t = Ticket.forSale(s, sale, items)
            assertEquals(design, t.design)
            t.lines.forEach { assertTrue(t.aligned(it).length <= t.cols(it.style), "No cabe en $paper mm (${design.title}): '${t.aligned(it)}'") }
            assertTrue(t.lines.first().logo, "El logo va arriba")
            val code = t.lines.first { it.barcode != null }.barcode!!
            assertEquals(sale.number, Ticket.parseSaleCode(code))
            assertTrue(t.preview().contains("TOTAL", ignoreCase = true))
            // Los bytes para la impresora: logo (GS v 0), franja negra (GS B) en el total o en las secciones y Code 128 (GS k).
            val img = logoFile?.let { javax.imageio.ImageIO.read(it) } ?: java.awt.image.BufferedImage(120, 120, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply {
                createGraphics().apply { color = java.awt.Color(0x0E7C66); fillOval(0, 0, 120, 120); dispose() }
            }
            val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
            val logo = LogoRaster.fromArgb(px, img.width, img.height, LogoRaster.logoDots(paper), LogoRaster.logoDots(paper) * 2 / 3)
            val bytes = t.escPos(ascii = false, openDrawer = false, logo = logo)
            fun has(vararg seq: Int) = bytes.toList().windowed(seq.size).any { w -> w.indices.all { w[it] == seq[it].toByte() } }
            assertTrue(has(0x1D, 0x76, 0x30), "logo")
            if (design == Ticket.Design.MODERN || design == Ticket.Design.CLASSIC) assertTrue(has(0x1D, 0x42, 1), "franja negra")
            assertTrue(has(0x1D, 0x6B, 73), "código de barras")
            if (dir != null) {
                ImageComposeScene(if (paper == 80) 760 else 560, 1800, Density(2f)) {
                    Surface(Modifier.fillMaxSize(), color = Color(0xFF3B3F3E)) {
                        Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.wrapContentSize().background(Color.White).padding(horizontal = 6.dp, vertical = 12.dp)) { TicketPreview(t, logo = logo) }
                        }
                    }
                }.use { sc -> File(dir, "ticket-${design.name.lowercase()}-$paper.png").writeBytes(sc.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        }
        // El ticket de prueba también sirve de muestra en Configuración.
        val sample = Ticket.test(repo.settings.value.copy(ticketDesign = "MODERN", paperWidthMm = 58))
        sample.lines.forEach { assertTrue(sample.aligned(it).length <= sample.cols(it.style)) }
        assertEquals(123L, Ticket.parseSaleCode("V0123"))
        assertEquals(null, Ticket.parseSaleCode("CBL-001"))
        repo.close()
    }
}
