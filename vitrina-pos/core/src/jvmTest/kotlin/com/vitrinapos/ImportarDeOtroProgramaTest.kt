package com.vitrinapos

import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPrep
import com.vitrinapos.data.NameCase
import com.vitrinapos.data.PasteTable
import com.vitrinapos.data.PdfTable
import com.vitrinapos.data.PdfText
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Xls
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Traer los productos de otro programa: Excel viejo (.xls), pegar desde Excel, la tabla de un PDF, los precios con o
 * sin ITBIS, los nombres en MAYÚSCULAS y las columnas recordadas.
 */
class ImportarDeOtroProgramaTest {
    private fun res(name: String) = javaClass.getResourceAsStream("/importar/$name")!!.readBytes()

    // ---------- Excel viejo (.xls) ----------

    @Test
    fun excelViejoConAcentosNumerosYFormulas() {
        val bytes = res("inventario-viejo.xls")
        assertTrue(Xls.isOle(bytes))
        assertEquals("Excel viejo (.xls)", Sheets.kind(bytes))
        val rows = Sheets.read("inventario.xls", bytes)
        // La primera hoja ("Portada") está vacía: se lee "Productos".
        assertEquals(listOf("Código", "Descripción", "P.Venta", "Costo", "Exist.", "ITBIS", "Total", "Estado", "Activo"), rows[0])
        assertEquals(6, rows.size)
        // Códigos de barras como número, sin notación científica; decimales tal cual.
        assertEquals(listOf("7460001000017", "ARROZ SELECTO 5LB", "245", "185.5", "120", "N"), rows[1].take(6))
        assertEquals(listOf("7460002000016", "AZÚCAR CREMA 2LB", "95.75", "80", "48", "N"), rows[2].take(6))
        assertEquals(listOf("A-54", "Café Santo Domingo ½ lb", "1250.75", "999.99", "7", "S"), rows[3].take(6))
        assertEquals("Piña en almíbar 16OZ", rows[4][1])
        assertEquals(listOf("Ñame, yuca y más", "0.05", "0.01", "0"), rows[5].subList(1, 5))
        // Fórmulas: el último valor calculado (número y texto) y los SI/NO.
        assertEquals("29400", rows[1][6])
        assertEquals("8755.25", rows[3][6])
        assertEquals("Exento", rows[1][7]); assertEquals("Gravado", rows[3][7])
        assertEquals("SI", rows[1][8]); assertEquals("NO", rows[2][8])
        // Las columnas se reconocen como en cualquier archivo.
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.COST, ImportField.STOCK, ImportField.TAXABLE), ProductImport.guess(rows[0]).take(6))
    }

    @Test
    fun excelViejoConMuchosTextos() {
        // 800 textos distintos: la tabla de textos (SST) sigue en varios registros CONTINUE, algunos en UTF-16 (→).
        val rows = Sheets.read("muchos.xls", res("muchos-textos.xls"))
        assertEquals(801, rows.size)
        for (i in listOf(1, 7, 300, 433, 512, 799, 800)) {
            assertEquals("C%05d".format(i), rows[i][0], "fila $i")
            assertEquals("Producto número $i con descripción larguísima ñandú ${if (i % 7 == 0) '→' else 'á'} ${i * 31}", rows[i][1], "fila $i")
            assertEquals("$i.25", rows[i][2])
        }
        // Todas las filas, sin perder ninguna en los cortes.
        assertTrue(rows.drop(1).withIndex().all { (k, r) -> r[1].startsWith("Producto número ${k + 1} ") && r[1].endsWith(" ${(k + 1) * 31}") })
    }

    @Test
    fun excelViejoConContrasenaOCualquierCosa() {
        // Un registro FILEPASS justo después del BOF del libro: así marca Excel un archivo con contraseña.
        val b = res("inventario-viejo.xls").copyOf()
        val bof = byteArrayOf(0x09, 0x08, 0x10, 0x00, 0x00, 0x06, 0x05, 0x00)
        val at = (0..b.size - bof.size).first { i -> bof.indices.all { b[i + it] == bof[it] } }
        b[at + 20] = 0x2F; b[at + 21] = 0x00
        val e = assertFailsWith<IllegalStateException> { Sheets.read("clave.xls", b) }
        assertEquals(Xls.PASSWORD, e.message)
        // Un .xls que en verdad es una página web (muchos programas "exportan a Excel" así).
        val html = "<html><body><table><tr><th>Código</th><th>Descripción</th><th>Precio</th></tr><tr><td>7460001</td><td>Arroz &amp; Habichuela</td><td>45.00</td></tr></table></body></html>"
        assertEquals(listOf(listOf("Código", "Descripción", "Precio"), listOf("7460001", "Arroz & Habichuela", "45.00")), Sheets.read("lista.xls", html.toByteArray()))
    }

    // ---------- Pegar desde Excel ----------

    @Test
    fun pegarConTabuladoresPuntoYComaOEspacios() {
        val tabs = "Código\tDescripción\tP.Venta\tCosto\tExist.\n7460001\tARROZ SELECTO LB\t45.00\t38.00\t120\n7460002\tHABICHUELA ROJA LATA\t85.00\t70.00\t48\n"
        val p = PasteTable.parse(tabs)
        assertTrue(p.header); assertEquals(2, p.dataRows); assertEquals(5, p.columns)
        assertEquals(listOf("7460002", "HABICHUELA ROJA LATA", "85.00", "70.00", "48"), p.rows[2])
        // Sin títulos: se nota y todo es dato.
        val noHead = PasteTable.parse("7460001\tARROZ SELECTO LB\t45.00\n7460002\tHABICHUELA\t85.00\n")
        assertFalse(noHead.header); assertEquals(2, noHead.dataRows)
        // Punto y coma (CSV de Excel en español) con decimales con coma.
        val semi = PasteTable.parse("Código;Nombre;Precio\n1;Arroz;45,50\n2;\"Leche; entera\";60,00")
        assertTrue(semi.header); assertEquals(listOf("2", "Leche; entera", "60,00"), semi.rows[2])
        // Comas.
        assertEquals(3, PasteTable.parse("A1,Arroz,45\nA2,Leche,60\nA3,Pan,10").columns)
        // Reporte en letra de máquina: columnas por 2 o más espacios (una línea con una celda vacía no se descuadra).
        val spaced = """
            Código     Descripción           P.Venta  Costo   Exist.
            7460001    ARROZ SELECTO LB      45.00    38.00   120
            7460002    HABICHUELA ROJA LATA  85.00    70.00   48
            7460003    ACEITE CRISOL 16 OZ   165.00           30
        """.trimIndent()
        val s = PasteTable.parse(spaced)
        assertTrue(s.header); assertEquals(3, s.dataRows); assertEquals(5, s.columns)
        assertEquals(listOf("7460001", "ARROZ SELECTO LB", "45.00", "38.00", "120"), s.rows[1])
        assertEquals(listOf("7460003", "ACEITE CRISOL 16 OZ", "165.00", "", "30"), s.rows[3])
        // Lo pegado sin nada.
        assertEquals(0, PasteTable.parse("  \n ").dataRows)
    }

    // ---------- PDF ----------

    private fun pdf(pages: Int, perPage: Int, font: PDFont, bold: PDFont, badAt: Set<Int> = emptySet(), mono: Boolean = false): ByteArray {
        PDDocument().use { doc ->
            var n = 0
            for (pg in 1..pages) {
                val page = PDPage(PDRectangle.LETTER); doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    fun text(f: PDFont, size: Float, x: Float, y: Float, t: String) { cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(x, y); cs.showText(t); cs.endText() }
                    text(bold, 14f, 40f, 750f, "Colmado La Esquina - Reporte de inventario")
                    text(font, 9f, 40f, 735f, "Fecha: 01/03/2026")
                    text(font, 9f, 480f, 735f, "Página $pg de $pages")
                    var y = 700f
                    if (mono) {
                        text(font, 9f, 40f, y, "Código      Descripción           P.Venta    Costo   Exist.")
                    } else {
                        text(bold, 9f, 40f, y, "Código"); text(bold, 9f, 120f, y, "Descripción"); text(bold, 9f, 330f, y, "P.Venta"); text(bold, 9f, 400f, y, "Costo"); text(bold, 9f, 460f, y, "Exist.")
                    }
                    for (i in 1..perPage) {
                        n++; y -= 14f
                        val code = "74600%05d".format(n)
                        val name = listOf("ARROZ SELECTO LB", "HABICHUELA ROJA LATA", "ACEITE CRISOL 16 OZ", "AZÚCAR CREMA 2 LB", "CAFÉ SANTO DOMINGO", "PIÑA EN ALMÍBAR")[n % 6]
                        val price = "%.2f".format(java.util.Locale.US, 40.0 + n); val cost = "%.2f".format(java.util.Locale.US, 30.0 + n); val stock = "${n % 50}"
                        if (n in badAt) {
                            // Un nombre largo que se come la columna del precio: no se entiende.
                            text(font, 9f, 40f, y, code); text(font, 9f, 120f, y, "$name EDICIÓN ESPECIAL DE NAVIDAD GRANDE $price"); text(font, 9f, 400f, y, cost)
                            continue
                        }
                        if (mono) text(font, 9f, 40f, y, code.padEnd(12) + name.padEnd(22) + price.padStart(7) + cost.padStart(9) + stock.padStart(9))
                        else {
                            text(font, 9f, 40f, y, code); text(font, 9f, 120f, y, name)
                            // Los números alineados a la derecha, como en los reportes.
                            text(font, 9f, 370f - font.getStringWidth(price) / 1000f * 9f, y, price)
                            text(font, 9f, 435f - font.getStringWidth(cost) / 1000f * 9f, y, cost)
                            text(font, 9f, 490f - font.getStringWidth(stock) / 1000f * 9f, y, stock)
                        }
                    }
                    text(bold, 9f, 40f, y - 20f, "Total de la página: $perPage productos")
                }
            }
            return ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
    }

    @Test
    fun tablaDeUnPdfDeTexto() {
        val helv = PDType1Font(Standard14Fonts.FontName.HELVETICA); val bold = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
        val bytes = pdf(3, 20, helv, bold, badAt = setOf(5, 47))
        assertTrue(Sheets.isPdf(bytes))
        val text = PdfText.read(bytes)
        assertEquals(3, text.pages)
        val t = PdfTable.build(text.runs, text.pages)
        assertTrue(t.header)
        assertEquals(listOf("Código", "Descripción", "P.Venta", "Costo", "Exist."), t.rows[0])
        assertEquals(58, t.dataRows) // 60 menos las 2 que no se entienden; los títulos de cada página no se repiten
        assertEquals(3, t.tablePages)
        assertEquals(listOf(1, 3), t.badPages)
        assertTrue(t.bad.first().text.contains("EDICIÓN ESPECIAL"), t.bad.first().text)
        assertEquals(listOf("7460000001", "HABICHUELA ROJA LATA", "41.00", "31.00", "1"), t.rows[1])
        assertEquals(listOf("7460000004", "CAFÉ SANTO DOMINGO", "44.00", "34.00", "4"), t.rows[4])
        assertTrue(t.rows.none { r -> r.any { it.startsWith("Total") || it.startsWith("Página") } })
        // Las que no se entienden al final o al principio de una página tampoco se pierden.
        val edges = PdfText.read(pdf(3, 20, helv, bold, badAt = setOf(19, 20, 21)))
        val e = PdfTable.build(edges.runs, edges.pages)
        assertEquals(57, e.dataRows); assertEquals(3, e.bad.size); assertEquals(listOf(1, 2), e.badPages)
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.COST, ImportField.STOCK), ProductImport.guess(t.rows[0]))
    }

    @Test
    fun pdfEnLetraDeMaquinaYConLetraIncrustada() {
        // Courier: cada línea es un solo texto con las columnas separadas por espacios.
        val mono = pdf(2, 15, PDType1Font(Standard14Fonts.FontName.COURIER), PDType1Font(Standard14Fonts.FontName.COURIER_BOLD), mono = true)
        val m = PdfTable.build(PdfText.read(mono).runs, 2)
        assertEquals(30, m.dataRows, m.rows.joinToString("\n"))
        assertEquals(listOf("Código", "Descripción", "P.Venta", "Costo", "Exist."), m.rows[0])
        assertEquals(listOf("7460000002", "ACEITE CRISOL 16 OZ", "42.00", "32.00", "2"), m.rows[2])
        // Una letra TrueType incrustada (Identity-H, con su tabla ToUnicode): los acentos salen bien.
        val ttf = listOf("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf").map(::File).firstOrNull { it.exists() } ?: return
        val bytes = PDDocument().use { doc ->
            val f = PDType0Font.load(doc, ttf)
            ByteArrayOutputStream().also { out ->
                val page = PDPage(PDRectangle.LETTER); doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    var y = 700f
                    for (r in listOf(listOf("Código", "Descripción", "Precio"), listOf("A1", "Piña en almíbar", "165.00"), listOf("A2", "Ñame de Baní", "45.50"), listOf("A3", "Azúcar crema", "95.00"))) {
                        listOf(40f, 120f, 330f).forEachIndexed { i, x -> cs.beginText(); cs.setFont(f, 10f); cs.newLineAtOffset(x, y); cs.showText(r[i]); cs.endText() }
                        y -= 14f
                    }
                }
                doc.save(out)
            }.toByteArray()
        }
        val t = PdfTable.build(PdfText.read(bytes).runs, 1)
        assertEquals(listOf(listOf("Código", "Descripción", "Precio"), listOf("A1", "Piña en almíbar", "165.00"), listOf("A2", "Ñame de Baní", "45.50"), listOf("A3", "Azúcar crema", "95.00")), t.rows)
    }

    @Test
    fun pdfQueEsUnaFoto() {
        val bytes = PDDocument().use { doc ->
            val page = PDPage(PDRectangle.LETTER); doc.addPage(page)
            val img = java.awt.image.BufferedImage(200, 100, java.awt.image.BufferedImage.TYPE_INT_RGB)
            PDPageContentStream(doc, page).use { it.drawImage(LosslessFactory.createFromImage(doc, img), 40f, 500f) }
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
        val r = PdfText.read(bytes)
        assertEquals(1, r.pages)
        val t = PdfTable.build(r.runs, r.pages)
        assertEquals(0, t.textChars); assertTrue(t.rows.isEmpty())
        assertFailsWith<IllegalStateException> { PdfText.read("no soy un pdf".toByteArray()) }
    }

    // ---------- Dinero, ITBIS, nombres y columnas ----------

    @Test
    fun dineroItbisYNombres() {
        assertEquals(1250.0, ProductImport.parseNumber("RD$1,250.00"))
        assertEquals(1250.0, ProductImport.parseNumber("1.250,00"))
        assertEquals(125_000L, ProductImport.parseMoney("RD$ 1,250.00"))
        assertEquals(true to null, ProductImport.parseTax("S"))
        assertEquals(false to null, ProductImport.parseTax("N"))
        assertEquals(true to 18.0, ProductImport.parseTax("18%"))
        // Los nombres que usan los programas de aquí.
        val head = listOf("Ref.", "Descripción", "P.Venta", "Costo Prom", "Exist.", "Depto", "ITBIS %")
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.COST, ImportField.STOCK, ImportField.CATEGORY, ImportField.TAXABLE), ProductImport.guess(head))
        assertEquals(listOf(ImportField.CODE, ImportField.PRICE, ImportField.STOCK, ImportField.TAXABLE), ProductImport.guess(listOf("Cod. Barra", "PVenta", "Cant. Disp", "Gravado S/N")))
        assertEquals(listOf(ImportField.CODE, ImportField.PRICE), ProductImport.guess(listOf("Barra", "Precio Detalle")))
        assertEquals(ImportField.PRICE, ProductImport.guess(listOf("Precio1"))[0])
        // MAYÚSCULAS → letra normal.
        assertEquals("Arroz Selecto 5 lb", NameCase.normal("ARROZ SELECTO 5LB"))
        assertEquals("Aceite Crisol 16 oz", NameCase.normal("ACEITE CRISOL 16OZ"))
        assertEquals("Habichuela Roja de Lata", NameCase.normal("HABICHUELA ROJA DE LATA"))
        assertEquals("Refresco Coca-Cola 2 L", NameCase.normal("REFRESCO COCA-COLA 2L"))
        assertEquals("Leche Rica 1 L", NameCase.normal("LECHE RICA 1 L"))
        assertEquals("Audífonos JBL Tune 520", NameCase.normal("AUDÍFONOS JBL TUNE 520"))
        assertEquals("Funda A54 Azul", NameCase.normal("FUNDA A54 AZUL"))
        assertEquals("Piña en Almíbar 500 ml", NameCase.normal("PIÑA EN ALMÍBAR 500ML"))
        assertEquals("Queso 1 lb", NameCase.normal("QUESO 1 LB"))
        // Lo que ya viene en letra normal no se toca.
        assertEquals("Café Santo Domingo 1 LB", NameCase.normal("Café Santo Domingo 1 LB"))
    }

    @Test
    fun columnasPorLoQueTraenYRecordadas() {
        // Como en la maqueta: una columna sin título con S/N es el ITBIS (amarillo) y "Usuario" no se importa.
        val rows = listOf(
            listOf("Código", "Descripción", "P.Venta", "Costo", "Exist.", "", "Usuario"),
            listOf("7460001", "ARROZ SELECTO LB", "45.00", "38.00", "120", "S", "MARIA"),
            listOf("7460002", "HABICHUELA ROJA LATA", "85.00", "70.00", "48", "N", "MARIA"),
            listOf("7460003", "ACEITE CRISOL 16 OZ", "165.00", "140.00", "30", "S", "JUAN"),
            listOf("7460004", "AZUCAR CREMA 2 LB", "95.00", "80.00", "12", "N", "MARIA"),
        )
        assertTrue(ImportPrep.detectHeader(rows))
        val g = ImportPrep.guess(rows, true)
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.COST, ImportField.STOCK, ImportField.TAXABLE, null), g.map { it.field })
        assertEquals(listOf(true, true, true, true, true, false, false), g.map { it.sure })
        assertTrue(ImportPrep.mostlyUpper(rows, g.map { it.field }, true))
        // Sin títulos: todo por lo que trae (el precio es el mayor de los dos montos).
        val bare = rows.drop(1).map { it.take(5) }
        assertFalse(ImportPrep.detectHeader(bare))
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.COST, ImportField.STOCK), ImportPrep.guess(bare, false).map { it.field })
        assertTrue(ImportPrep.guess(bare, false).none { it.sure })
        // Recordar: la misma firma de títulos (sin importar puntos, mayúsculas o acentos) trae lo elegido.
        val map = g.map { it.field }
        val key = ImportPrep.memoryKey(rows[0])!!
        assertEquals(key, ImportPrep.memoryKey(listOf("CODIGO", "Descripcion", "P. Venta", "COSTO", "Exist", "", "usuario")))
        assertTrue(key != ImportPrep.memoryKey(listOf("Código", "Nombre")))
        assertNull(ImportPrep.memoryKey(listOf("", "")))
        val saved = ImportPrep.encode(map, ImportPrep.Options(pricesIncludeTax = false, normalNames = true))
        val (back, opts) = ImportPrep.decode(saved, 7)!!
        assertEquals(map, back); assertEquals(ImportPrep.Options(false, true), opts)
        assertNull(ImportPrep.decode(saved, 5))
    }

    @Test
    fun dejarLasFilasListas() {
        val rows = listOf(
            listOf("Código", "Descripción", "P.Venta", "ITBIS", "Depto"),
            listOf("1", "ARROZ SELECTO 5LB", "118.00", "S", "VIVERES"),
            listOf("2", "HUEVOS", "100.00", "N", "VIVERES"),
            listOf("3", "LECHE", "RD$1,180.00", "", "LACTEOS"),
        )
        val map = listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.TAXABLE, ImportField.CATEGORY)
        // El archivo trae los precios con ITBIS y el negocio los guarda sin ITBIS: se le quita a los que lo llevan.
        val out = ImportPrep.prepare(rows, map, true, ImportPrep.Options(pricesIncludeTax = true, normalNames = true), businessIncludes = false, businessRate = 18.0,
            extra = listOf("ALGO RARO 12.00"))
        assertEquals(rows[0], out[0])
        assertEquals(listOf("1", "Arroz Selecto 5 lb", "100.00", "S", "Viveres"), out[1])
        assertEquals("100.00", out[2][2]) // exento: igual
        assertEquals("1000.00", out[3][2]) // sin columna: la tasa del negocio
        assertEquals(listOf("", "ALGO RARO 12.00", "", "", ""), out[4])
        // Al revés: sin ITBIS en el archivo y el negocio con ITBIS adentro.
        val up = ImportPrep.prepare(rows, map, true, ImportPrep.Options(pricesIncludeTax = false), businessIncludes = true, businessRate = 18.0)
        assertEquals("139.24", up[1][2]); assertEquals("100.00", up[2][2]); assertEquals("ARROZ SELECTO 5LB", up[1][1])
        // Igual que el negocio: nada cambia.
        assertEquals(rows, ImportPrep.prepare(rows, map, true, ImportPrep.Options(pricesIncludeTax = true), businessIncludes = true, businessRate = 18.0))
    }
}
