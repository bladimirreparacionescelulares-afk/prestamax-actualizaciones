package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.db.Quote
import com.vitrinapos.db.QuoteItem
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import com.vitrinapos.pdf.QuotePdf
import com.vitrinapos.pdf.SalePdf
import com.vitrinapos.platform.DesktopPlatform
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * PDF A4 compactos (2.6): una cotización de 60 productos cabe en 2 hojas con los importes al final,
 * y la factura de una venta lleva su número y el desglose.
 * Con -Dscreenshots=/carpeta guarda cada hoja como imagen (y con -Dlogo=/ruta/logo.png, con ese logo).
 */
class PdfDocsTest {
    private val s = AppSettings().copy(
        businessName = "Repuestos Sánchez SRL", address = "Av. Duarte #45, Santo Domingo", phone = "809-555-0100", taxId = "1-01-01063-2",
        currencySymbol = "RD$", quoteTerms = "Cotización válida por 15 días o hasta agotar existencia. Forma de pago: contado o transferencia.",
    )

    private fun pages(file: File, name: String): Int = Loader.loadPDF(file).use { doc ->
        System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }?.let { dir ->
            val r = PDFRenderer(doc)
            for (i in 0 until doc.numberOfPages) javax.imageio.ImageIO.write(r.renderImageWithDPI(i, 110f), "png", File(dir, "$name-${i + 1}.png"))
        }
        doc.numberOfPages
    }

    private fun text(file: File) = Loader.loadPDF(file).use { PDFTextStripper().getText(it) }

    @Test
    fun cotizacionCompacta() {
        val dir = Files.createTempDirectory("pdf").toFile()
        val platform = DesktopPlatform()
        val names = listOf("Pantalla iPhone 13 original", "Batería Samsung A32", "Cargador Samsung 45 W carga súper rápida", "Cable USB-C a USB-C 1 m",
            "Mica privacidad iPhone 13", "Servicio de diagnóstico", "Forro MagSafe iPhone 13 transparente", "Memoria microSD 128 GB")
        val items = List(60) { i ->
            QuoteItem(i.toLong(), 1, null, names[i % names.size], "COD-${100 + i}", (1 + i * 7 % 5).toDouble(), listOf(450000L, 95000L, 145000L, 30000L)[i % 4],
                if (i % names.size == 5) 0 else 1, null, null, 0, 0)
        }
        val gross = items.sumOf { Math.round(it.qty * it.price) }
        val discount = 150000L
        val exempt = items.filter { it.taxable == 0L }.sumOf { Math.round(it.qty * it.price) }
        val total = gross - discount
        val tax = Math.round((total - exempt * total.toDouble() / gross) * 18 / 118)
        val q = Quote(1, 42, null, "Comercial Tecnológica del Este SRL", gross, discount, tax, total, 1, 15, "", "BORRADOR", null, 1_795_000_000_000, 1_795_000_000_000, "María Pérez", 0, "")
        val logo = System.getProperty("logo")?.let(::File)
        val file = File(dir, "cot.pdf")
        platform.writePdf(file) { c -> QuotePdf.draw(c, s, q, items, null, logo) }
        assertEquals(2, pages(file, "cotizacion"), "60 productos en 2 hojas")
        val t = text(file)
        assertTrue(t.contains("COT-0042") && t.contains("Página 2 de 2") && t.contains("TOTAL"))
        assertTrue(t.contains("Gravado (sin ITBIS)") && t.contains("Exento") && t.contains("ITBIS 18 %"))
        // El desglose suma el total exacto.
        val d = QuotePdf.doc(s, q, items, null)
        val nums = d.amounts.drop(2).map { it.value.replace(",", "").toDouble() }
        assertEquals(total / 100.0, nums.sum(), 0.001)

        // Factura de una venta (sin e-CF).
        val sale = Sale(7, 123, null, "Ferretería La Esquina SRL", 300000, 0, 45763, 300000, 0, 1, "EFECTIVO", 500000, 200000, "OK", null, 1_795_000_000_000, "", null, "José", 1, 0, null, 0, 0, null, "", null, null, 0, 0)
        val sItems = listOf(SaleItem(1, 7, null, "Cargador USB-C 20 W", "CRG-020", 2.0, 85000, 0, 1, "", 1.0, null, null, 0, "", 0, "", 0, 0), SaleItem(2, 7, null, "Pantalla A54", "PNT-054", 1.0, 130000, 0, 1, "356789012345678", 1.0, null, null, 0, "", 0, "", 0, 0))
        val f2 = File(dir, SalePdf.fileName(sale, null))
        platform.writePdf(f2) { c -> SalePdf.draw(c, s, sale, sItems, null, null, logo) }
        assertEquals(1, pages(f2, "factura"))
        val t2 = text(f2)
        assertTrue(t2.contains("FACTURA") && t2.contains("V0123") && t2.contains("IMEI 356789012345678"), t2)
        dir.deleteRecursively()
    }
}
