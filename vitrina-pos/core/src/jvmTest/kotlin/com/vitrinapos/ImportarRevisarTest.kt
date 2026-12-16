package com.vitrinapos

import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportReview
import com.vitrinapos.data.ImportReview.Cell
import com.vitrinapos.data.ImportReview.Field
import com.vitrinapos.data.ImportReview.Kind
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.Repository
import com.vitrinapos.data.SheetEdit
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Importar productos, paso 3 "Revisar y corregir": lo corregido es lo que se importa, lo quitado no entra, lo que no
 * tiene precio no se crea, "Cambiar varios" con ganancia, deshacer toda la importación y 5,000 filas sin trabarse.
 */
class ImportarRevisarTest {
    private fun repo() = Repository(ServerLikePlatform(Files.createTempDirectory("importar-revisar").toFile()))

    private val head = listOf("Código", "Descripción", "Categoría", "Costo", "Precio", "Cant.")
    private val file = listOf(
        head,
        listOf("8806094936", "Cargador Samsung 25 W", "Cargadores", "450", "850", "10"),
        listOf("CBL-020", "Cable USB-C 2 m trenzado", "Cables", "120", "", "25"),
        listOf("FND-054", "Funda silicona A54", "Fundas", "110", "325", "12"),
        listOf("MIC-150", "Mica cristal iPhone 15", "Micas", "35", "", "40"),
        listOf("6925281969", "Audífonos JBL Tune 520", "Audio", "2100", "1900", "3"),
    )

    private class Review(val lines: List<ImportReview.Line>, val ctx: ImportReview.Ctx) {
        var edits = emptyMap<Cell, String>()
        val removed = HashSet<Int>()
        val byRow = lines.associateBy { it.row }
        fun evals() = ImportReview.evaluate(lines, edits, removed, ctx)
        fun put(row: Int, f: Field, v: String) { edits = ImportReview.put(edits, byRow.getValue(row), f, v) }
        fun eval(row: Int) = evals()[lines.indexOfFirst { it.row == row }]
    }

    private fun review(r: Repository, rows: List<List<String>>, policy: String): Review {
        val products = r.db.productQueries.selectActive().executeAsList()
        val view = ProductImport.preview(rows, ProductImport.guess(rows[0]), true, products, policy, "RD$")
        return Review(ImportReview.lines(view), ImportReview.Ctx(products, policy, categoryNames = r.db.categoryQueries.selectAll().executeAsList().associate { it.id to it.name }))
    }

    @Test
    fun corregirQuitarYTerminar(): Unit = runBlocking {
        val r = repo()
        val funda = r.saveProduct(ProductDraft(null, "Funda silicona A54", "FND-054", null, null, 10_000, 30_000, 5.0, 0.0, "und", true, true, null, ""))
        val rv = review(r, file, ImportPolicy.ADD_STOCK)
        // Lo que viene: 3 nuevos (uno con el precio por debajo del costo), 1 que ya existe y 2 sin precio.
        var c = ImportReview.counts(rv.evals())
        assertEquals(5, c.rows); assertEquals(2, c.new); assertEquals(1, c.update); assertEquals(2, c.noPrice); assertEquals(0, c.error); assertEquals(1, c.below)
        assertEquals("Ya existe · cambia precio, cambia costo, suma 12, cambia categoría", rv.eval(4)!!.note)
        val fe = rv.eval(4)!!
        assertEquals("+12", ImportReview.text(fe, Field.STOCK, rv.ctx))
        assertEquals("antes 300.00", ImportReview.before(fe, Field.PRICE, rv.ctx))
        assertTrue(rv.eval(6)!!.belowCost)

        // Se corrige: el precio del cable, el nombre y la categoría del cargador; el audífono queda bien.
        rv.put(3, Field.PRICE, "250")
        rv.put(2, Field.NAME, "Cargador Samsung 25 W tipo C")
        rv.put(2, Field.CATEGORY, "Cargadores rápidos")
        rv.put(6, Field.PRICE, "2,450.00")
        rv.put(4, Field.STOCK, "+20")
        // Lo mismo que trae el archivo no queda como corrección; lo que no es número no entra.
        rv.put(2, Field.COST, "450.00")
        rv.put(2, Field.COST, "abc")
        assertNull(rv.edits[Cell(2, Field.COST)])
        assertEquals(Kind.NEW, rv.eval(3)!!.kind)
        assertTrue(!rv.eval(6)!!.belowCost)
        assertEquals("+20", ImportReview.text(rv.eval(4)!!, Field.STOCK, rv.ctx))
        // Se quita la mica (sigue sin precio): no se importa.
        rv.removed += 5
        c = ImportReview.counts(rv.evals())
        assertEquals(3, c.new); assertEquals(1, c.update); assertEquals(0, c.noPrice); assertEquals(1, c.removed)

        val items = ImportReview.toImport(rv.evals())
        assertEquals(listOf("8806094936", "CBL-020", "FND-054", "6925281969"), items.map { it.code })
        val res = r.importProducts("mercancia.xlsx", ImportPolicy.ADD_STOCK, items)
        assertEquals(3, res.created); assertEquals(1, res.updated)
        val cargador = r.db.productQueries.selectActive().executeAsList().first { it.code == "8806094936" }
        assertEquals("Cargador Samsung 25 W tipo C", cargador.name)
        assertEquals("Cargadores rápidos", r.db.categoryQueries.selectAll().executeAsList().first { it.id == cargador.categoryId }.name)
        assertEquals(25_000, r.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-020" }.price)
        assertEquals(245_000, r.db.productQueries.selectActive().executeAsList().first { it.code == "6925281969" }.price)
        assertNull(r.db.productQueries.selectActive().executeAsList().firstOrNull { it.code == "MIC-150" })
        val f = r.productById(funda)!!
        assertEquals(32_500, f.price); assertEquals(25.0, f.stock)

        // Deshacer toda la importación: lo nuevo se quita y la funda vuelve a como estaba.
        r.undoImport(res.batch)
        assertNull(r.db.productQueries.selectActive().executeAsList().firstOrNull { it.code == "8806094936" })
        val back = r.productById(funda)!!
        assertEquals(30_000, back.price); assertEquals(10_000, back.cost); assertEquals(5.0, back.stock)
        r.close()
    }

    @Test
    fun sinPrecioNoSeCreanYCambiarVariosConGanancia(): Unit = runBlocking {
        val r = repo()
        val rv = review(r, file, ImportPolicy.PRICES)
        // Sin precio no se crean: no van en lo que se importa (y no son errores: se corrigen aquí).
        assertEquals(listOf(3, 5), rv.evals().filter { it?.kind == Kind.NO_PRICE }.map { it!!.line.row })
        assertEquals(3, ImportReview.toImport(rv.evals()).size)
        // "Cambiar varios" sobre las que se ven con el filtro Falta precio: ganancia 35 % sobre el costo (sin ITBIS
        // incluido), redondeado hacia arriba como en Editar en hoja (de 5 en 5 desde 100: 162 → 165).
        val shown = rv.evals().filterNotNull().filter { it.kind == Kind.NO_PRICE }
        val ch = ImportReview.bulk(shown, Field.PRICE, SheetEdit.Mode.MARGIN, 35.0, true, rv.ctx, included = false)
        assertEquals(mapOf(Cell(3, Field.PRICE) to "165.00", Cell(5, Field.PRICE) to "48.00"), ch)
        rv.edits = ImportReview.apply(rv.edits, rv.byRow, ch)
        assertEquals(0, ImportReview.counts(rv.evals()).noPrice)
        assertEquals(5, ImportReview.toImport(rv.evals()).size)
        // Con el ITBIS incluido en el precio: 120 × 1.35 × 1.18 = 191.16 → 195.
        val incl = ImportReview.bulk(shown, Field.PRICE, SheetEdit.Mode.MARGIN, 35.0, true, rv.ctx, included = true)
        assertEquals("195.00", incl[Cell(3, Field.PRICE)])
        // Subir un porcentaje no aplica a lo que no tiene precio; "Tengo" se cambia por cantidad.
        assertTrue(ImportReview.bulk(shown, Field.PRICE, SheetEdit.Mode.PERCENT, 10.0, true, rv.ctx, false).isEmpty())
        val stock = ImportReview.bulk(rv.evals().filterNotNull(), Field.STOCK, SheetEdit.Mode.SET, 6.0, false, rv.ctx, false)
        assertEquals(5, stock.size)
        // Con el producto que ya existe y "Actualizar precio y costo", su existencia no se toca: no se cambia aquí.
        r.saveProduct(ProductDraft(null, "Funda silicona A54", "FND-054", null, null, 10_000, 30_000, 5.0, 0.0, "und", true, true, null, ""))
        val rv2 = review(r, file, ImportPolicy.PRICES)
        val fe = rv2.eval(4)!!
        assertTrue(!ImportReview.editable(fe, Field.STOCK, rv2.ctx))
        assertTrue(ImportReview.editable(fe, Field.PRICE, rv2.ctx))
        // Sin permiso para cambiar costos, el costo no se corrige aquí.
        val noCost = ImportReview.Ctx(rv2.ctx.products, ImportPolicy.PRICES, costEdit = false, seeCost = false)
        assertTrue(!ImportReview.editable(fe, Field.COST, noCost))
        assertNull(ImportReview.before(fe, Field.COST, noCost))
        r.close()
    }

    @Test
    fun cincoMilFilasSinTrabarse(): Unit = runBlocking {
        val r = repo()
        val rows = listOf(head) + (1..5_000).map { i -> listOf("P$i", "Producto $i", "Cat ${i % 40}", "${10 + i % 50}", if (i % 7 == 0) "" else "${30 + i % 50}", "${i % 30}") }
        val t0 = System.nanoTime()
        val rv = review(r, rows, ImportPolicy.ADD_STOCK)
        var evals = rv.evals()
        // Corregir una celda vuelve a calcular toda la lista: tiene que ser rápido (se hace al escribir).
        repeat(20) { k -> rv.put(2 + k * 7, Field.PRICE, "99"); evals = rv.evals() }
        val shown = evals.filterNotNull().filter { it.kind == Kind.NO_PRICE }
        rv.edits = ImportReview.apply(rv.edits, rv.byRow, ImportReview.bulk(shown, Field.PRICE, SheetEdit.Mode.MARGIN, 30.0, true, rv.ctx, false))
        val items = ImportReview.toImport(rv.evals())
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(5_000, items.size)
        // Una vuelta sola (lo que pasa al escribir en una celda), ya con todo cargado.
        val t1 = System.nanoTime()
        repeat(10) { rv.evals() }
        val one = (System.nanoTime() - t1) / 10_000_000
        println("Revisar 5,000 filas: $ms ms en total; volver a calcular: $one ms")
        assertTrue(ms < 8_000, "La revisión de 5,000 filas tardó $ms ms")
        assertTrue(one < 250, "Volver a calcular 5,000 filas tardó $one ms")
        val res = r.importProducts("grande.xlsx", ImportPolicy.ADD_STOCK, items)
        assertEquals(5_000, res.created)
        r.close()
    }
}
