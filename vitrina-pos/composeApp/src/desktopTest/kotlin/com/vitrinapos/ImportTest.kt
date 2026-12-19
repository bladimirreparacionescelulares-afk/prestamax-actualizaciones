package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportStatus
import com.vitrinapos.data.Packs
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.Sheets
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Importar y exportar productos: Excel, CSV y TXT; revisar; importar por partes; deshacer. */
class ImportTest {
    @Test
    fun leerArchivos() {
        // CSV de Excel en español: punto y coma, comillas, acentos en Windows-1252.
        val csv = "Código;Descripción;Costo;Precio;Cant.\r\n7460170303012;\"Menta Halls; funda\";180,00;3,00;1.200\r\n".toByteArray(charset("windows-1252"))
        val rows = Sheets.read("inventario.csv", csv)
        assertEquals(listOf("Código", "Descripción", "Costo", "Precio", "Cant."), rows[0])
        assertEquals("Menta Halls; funda", rows[1][1])
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.COST, ImportField.PRICE, ImportField.STOCK), ProductImport.guess(rows[0]))
        assertTrue(ProductImport.hasHeader(rows))
        // Números escritos como sea.
        assertEquals(1200.5, ProductImport.parseNumber("RD$ 1,200.50"))
        assertEquals(1200.5, ProductImport.parseNumber("1.200,50"))
        assertEquals(1200.0, ProductImport.parseNumber("1.200"))
        assertEquals(3.0, ProductImport.parseNumber("3,00"))
        assertEquals(null, ProductImport.parseNumber("abc"))
        // TXT con tabuladores.
        val txt = Sheets.read("lista.txt", "Codigo\tNombre\tPrecio\nA1\tArroz\t38\n".toByteArray())
        assertEquals(listOf("A1", "Arroz", "38"), txt[1])
        // Excel: lo que se escribe se vuelve a leer igual (códigos largos como texto, sin 7.46E+12).
        val x = Sheets.writeXlsx(listOf("Productos" to listOf(listOf("Código", "Nombre", "Precio"), listOf("7460170303012", "Menta & Co <1>", "3.5"))), numeric = setOf(2))
        assertEquals(listOf(listOf("Código", "Nombre", "Precio"), listOf("7460170303012", "Menta & Co <1>", "3.5")), Sheets.read("p.xlsx", x))
    }

    @Test
    fun importarRevisarYDeshacer(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("importar").toString())
        val repo = AppGraph(DesktopPlatform()).repo
        val coca = repo.saveProduct(ProductDraft(null, "Refresco Coca-Cola 20 oz", "7501031311309", null, null, 2800, 4000, 20.0, 0.0, "und", true, true, null, ""))
        val rows = listOf(
            listOf("Código", "Descripción", "Costo", "Precio", "Cant.", "Pqte", "Categoría"),
            listOf("7460170303012", "Menta Halls", "0.60", "3.00", "1200", "300", "Dulces"),
            listOf("7501031311309", "Refresco Coca-Cola 20 oz", "28.00", "45.00", "96", "24", "Bebidas"),
            listOf("7460115100017", "Arroz Campo 1 lb", "29.50", "38.00", "250", "", "Granos"),
            listOf("", "Salami Induveca", "95.00", "", "40", "", ""),
            listOf("7460170303012", "Menta Halls", "0.60", "3.00", "50", "", ""),
        )
        val map = ProductImport.guess(rows[0])
        assertEquals(ImportField.PACK_QTY, map[5]); assertEquals(ImportField.CATEGORY, map[6])
        val view = ProductImport.preview(rows, map, true, repo.db.productQueries.selectActive().executeAsList(), ImportPolicy.ADD_STOCK, "RD$")
        assertEquals(listOf(ImportStatus.NEW, ImportStatus.UPDATE, ImportStatus.NEW, ImportStatus.ERROR, ImportStatus.ERROR), view.map { it.status })
        assertEquals("Falta el precio", view[3].note)
        assertEquals("Código repetido (fila 2)", view[4].note)
        assertTrue(view[1].note.contains("Precio 40 → 45"), view[1].note)
        // Se importa lo que está bien (por partes: 900 filas más).
        val many = (1..900).map { i -> listOf("X$i", "Producto $i", "1", "2", "3", "", "") }
        val all = ProductImport.preview(rows + many, map, true, repo.db.productQueries.selectActive().executeAsList(), ImportPolicy.ADD_STOCK, "RD$")
        val ok = all.filter { it.status == ImportStatus.NEW || it.status == ImportStatus.UPDATE }.mapNotNull { it.item }
        var progress = 0
        val r = repo.importProducts("inventario.xlsx", ImportPolicy.ADD_STOCK, ok) { progress = it }
        assertEquals(902, r.created); assertEquals(1, r.updated); assertEquals(903, progress)
        val c = repo.productById(coca)!!
        assertEquals(4500, c.price); assertEquals(116.0, c.stock)
        assertEquals(24.0, Packs.presentations(c).single().qty)
        val menta = repo.productForCode("7460170303012")!!
        assertEquals(1200.0, menta.stock)
        assertTrue(repo.categories.value.any { it.name == "Dulces" } || repo.db.categoryQueries.selectAll().executeAsList().any { it.name == "Dulces" })
        // Deshacer: los nuevos se quitan y la Coca-Cola vuelve a como estaba.
        repo.undoImport(r.batch)
        assertEquals(null, repo.db.productQueries.selectActive().executeAsList().firstOrNull { it.code == "7460170303012" })
        val back = repo.productById(coca)!!
        assertEquals(4000, back.price); assertEquals(2800, back.cost); assertEquals(20.0, back.stock); assertEquals("", back.packs)
        val again = runCatching { repo.undoImport(r.batch) }.exceptionOrNull()
        assertTrue(again?.message?.contains("ya se deshizo") == true, "$again")
        // Exportar: el mismo formato se reconoce al importar.
        val exp = ProductImport.exportRow(back, "", true, true, true)
        assertEquals(ProductImport.exportHeader.size, exp.size)
        assertTrue(ProductImport.guess(ProductImport.exportHeader).take(12).none { it == null })
        repo.close()
    }
}
