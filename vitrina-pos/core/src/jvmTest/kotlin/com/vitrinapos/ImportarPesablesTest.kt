package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportPrep
import com.vitrinapos.data.ImportReview
import com.vitrinapos.data.ImportReview.Cell
import com.vitrinapos.data.ImportReview.Field
import com.vitrinapos.data.ImportReview.Kind
import com.vitrinapos.data.ImportWeighed
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Scale
import com.vitrinapos.data.ScaleCodeItem
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.data.Units
import com.vitrinapos.data.WeighInfo
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Importar productos que se venden por peso (de otro programa o de un Excel): la columna "Pesable" y el número de
 * báscula (PLU), las unidades normalizadas, los nombres que parecen por peso, los números que chocan, los códigos que
 * parecen etiquetas de la báscula y "Ponerles número" al terminar.
 */
class ImportarPesablesTest {
    private suspend fun repo(name: String): Repository =
        Repository(ServerLikePlatform(Files.createTempDirectory(name).toFile())).also { r ->
            r.saveSettings(r.currentSettings().copy(requireCash = false, currencySymbol = "RD$").copy(scaleCodeLen = 5, scalePrefixes = "20,21"))
            r.saveUser(null, "Ana Martínez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }

    private fun ps(r: Repository) = r.db.productQueries.selectActive().executeAsList()

    /** El Excel del programa viejo: "Pesable" S/N, "PLU" y "U/M" en mayúsculas. */
    private val file = listOf(
        listOf("Código", "Descripción", "P.Venta", "Pesable", "PLU", "U/M"),
        listOf("1001", "QUESO DE FREIR", "260.00", "S", "4", "LIBRA"),
        listOf("1002", "SALAMI INDUVECA", "180.00", "Sí", "2", ""),
        listOf("1003", "JAMON PICADO X LB", "123.45", "N", "", "UND"),
        listOf("1004", "ARROZ GRANEL", "45.00", "", "", "UNIDAD"),
        listOf("1005", "LECHE RICA 1 L", "110.00", "", "", "UND"),
        listOf("1006", "POLLO ENTERO", "67.00", "X", "", "Kg"),
        listOf("2001234567890", "GALLETAS CLUB SOCIAL", "35.00", "N", "", "CAJA"),
    )

    // ---------- Las columnas y los valores ----------

    @Test
    fun columnasPesableYPlu() {
        val g = ProductImport.guess(file[0])
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.WEIGHED, ImportField.SCALE_CODE, ImportField.UNIT), g)
        for (t in listOf("Pesable", "Granel", "Balanza", "Por peso", "Peso", "Pesado", "Vende por peso", "Es pesable", "PESABLE S/N"))
            assertEquals(ImportField.WEIGHED, ProductImport.guess(listOf(t)).single(), t)
        for (t in listOf("PLU", "Cod. Balanza", "Código Balanza", "Codigo de balanza", "Tecla", "N° Balanza", "Num Bascula", "Código Báscula", "PLU Balanza"))
            assertEquals(ImportField.SCALE_CODE, ProductImport.guess(listOf(t)).single(), t)
        // Las dos en el mismo archivo, aunque una diga "balanza" y la otra "Cod. Balanza".
        assertEquals(listOf(ImportField.SCALE_CODE, ImportField.WEIGHED), ProductImport.guess(listOf("Cod. Balanza", "Balanza")))
    }

    @Test
    fun valoresDePesableYNumero() {
        for (v in listOf("S", "s", "Sí", "SI", "Si", "X", "1", "true", "TRUE", "PESABLE", "Pesable", "lb")) assertEquals(true, ImportWeighed.parseYes(v), v)
        for (v in listOf("N", "No", "NO", "0", "false", "FALSE")) assertEquals(false, ImportWeighed.parseYes(v), v)
        for (v in listOf("", "  ", "quizás", "500")) assertNull(ImportWeighed.parseYes(v), v)
        assertEquals(4, ImportWeighed.scaleNumber("4"))
        assertEquals(4, ImportWeighed.scaleNumber("0004"))
        assertEquals(4, ImportWeighed.scaleNumber("4.0"))
        assertEquals(9999, ImportWeighed.scaleNumber("9999"))
        for (v in listOf("", "0", "10000", "7460170303012", "A4", "4.5", "-3")) assertNull(ImportWeighed.scaleNumber(v), v)
    }

    @Test
    fun unidadesNormalizadas() {
        for ((raw, code) in listOf("LIBRA" to "lb", "Lbs" to "lb", "lb." to "lb", "Libras" to "lb", "KILOS" to "kg", "Kg" to "kg", "kilo" to "kg", "Onza(s)" to "oz",
            "oz" to "oz", "ONZAS" to "oz", "UND" to "und", "UNIDAD" to "und", "UN" to "und", "Unid" to "und", "FUNDA" to "funda", "CAJA" to "caja", "PAQUETE" to "paquete",
            "Paq" to "paquete", "Docena" to "docena", "Galón" to "galón", "BULTO" to "bulto"))
            assertEquals(code, Units.code(raw), raw)
        assertEquals("lb", ImportWeighed.unitFor("LIBRA", null, "", "kg"))
        assertEquals("", ImportWeighed.unitFor("", null, "", "lb"))
        // Marcado por peso sin unidad de peso: la elegida (o la que dice la columna pesable).
        assertEquals("kg", ImportWeighed.unitFor("", true, "S", "kg"))
        assertEquals("lb", ImportWeighed.unitFor("UND", true, "S", "lb"))
        assertEquals("oz", ImportWeighed.unitFor("", true, "OZ", "lb"))
        // Con unidad de peso ya es por peso, aunque diga "N".
        assertEquals("kg", ImportWeighed.unitFor("Kg", false, "N", "lb"))
    }

    @Test
    fun filasPorPeso() {
        val map = ProductImport.guess(file[0])
        val items = ProductImport.items(file, map, true, "lb").map { it.first!! }
        val byCode = items.associateBy { it.code }
        assertEquals("lb", byCode.getValue("1001").unit); assertEquals("4", byCode.getValue("1001").scaleCode)
        // "Sí" sin unidad: la elegida.
        assertEquals("lb", byCode.getValue("1002").unit); assertEquals("2", byCode.getValue("1002").scaleCode)
        assertEquals("und", byCode.getValue("1003").unit)
        assertEquals("und", byCode.getValue("1004").unit)
        assertEquals("kg", byCode.getValue("1006").unit)
        assertEquals("caja", byCode.getValue("2001234567890").unit)
        // Elegido "Kilo": el que no dice la unidad se vende por kilo.
        assertEquals("kg", ProductImport.items(file, map, true, "kg").map { it.first!! }.first { it.code == "1002" }.unit)
        // ¿Se pregunta "Libra / Kilo"? Con la columna pesable, o con nombres que parecen por peso.
        assertTrue(ImportPrep.needsWeightUnit(file, map, true))
        val noWeighed = map.map { if (it == ImportField.WEIGHED) null else it }
        assertTrue(ImportPrep.needsWeightUnit(file, noWeighed, true))
        assertFalse(ImportPrep.needsWeightUnit(listOf(listOf("Nombre", "Precio"), listOf("Leche Rica 1 L", "110")), listOf(ImportField.NAME, ImportField.PRICE), true))
        // Lo elegido se recuerda con las columnas.
        val enc = ImportPrep.encode(map, ImportPrep.Options(true, true, "kg"))
        assertEquals("kg", ImportPrep.decode(enc, map.size)!!.second.weightUnit)
        assertEquals("lb", ImportPrep.decode(enc.replace(";peso=kg", ""), map.size)!!.second.weightUnit)
    }

    @Test
    fun nombresQueParecenPorPeso() {
        for (n in listOf("Queso de freír (libra)", "Jamón picado x lb", "Salami lb", "SALAMI INDUVECA LB", "Ajo por libra", "Carne molida /lb", "Arroz granel",
            "ARROZ A GRANEL", "Pollo (kg)", "Res por kilo", "Pechuga x kilo", "Queso Libra", "Azúcar parda por Lb.", "Habichuela roja la libra"))
            assertTrue(ImportWeighed.nameHint(n), n)
        for (n in listOf("Libro de cuentos", "Albóndigas", "Albondiga", "Kilómetro", "Leche Rica 1 L", "Azúcar crema 2 LB", "Café Santo Domingo 1 lb", "Arroz Selecto 5LB",
            "Aceite Crisol 16 oz", "Harina 1/2 lb", "Pollo 2.5 kg", "Libreta", "Olbas", "Galletas Club Social", ""))
            assertFalse(ImportWeighed.nameHint(n), n)
    }

    // ---------- Revisar y corregir ----------

    private class Review(val lines: List<ImportReview.Line>, val ctx: ImportReview.Ctx) {
        var edits = emptyMap<Cell, String>()
        val byRow = lines.associateBy { it.row }
        fun evals() = ImportReview.evaluate(lines, edits, emptySet(), ctx)
        fun eval(row: Int) = evals()[lines.indexOfFirst { it.row == row }]!!
    }

    private fun review(r: Repository, rows: List<List<String>>, policy: String = ImportPolicy.PRICES, unit: String = "lb"): Review {
        val products = ps(r)
        val view = ProductImport.preview(rows, ProductImport.guess(rows[0]), true, products, policy, "RD$", weightUnit = unit)
        return Review(ImportReview.lines(view), ImportReview.Ctx(products, policy))
    }

    @Test
    fun revisarMarcarPorPesoYNumerosQueChocan(): Unit = runBlocking {
        val r = repo("pesables-revisar")
        // Ya hay un producto con el número 4 en la báscula.
        r.saveProduct(ProductDraft(null, "Queso de hoja", "QH-1", null, null, 0, 30_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00004", 15)))
        val rv = review(r, file)
        val weighed = rv.evals().filterNotNull().filter { ImportReview.weighed(it) }.map { it.item!!.code }
        assertEquals(listOf("1001", "1002", "1006"), weighed)
        val hinted = rv.evals().filterNotNull().filter { ImportReview.hinted(it, rv.ctx) }.map { it.item!!.code }
        assertEquals(listOf("1003", "1004"), hinted)
        // El número 4 ya es de otro producto: la fila entra igual, sin número.
        assertEquals("El número 4 ya es de Queso de hoja · entra sin número", rv.eval(2).scaleNote)
        assertEquals(Kind.NEW, rv.eval(2).kind)
        assertEquals("", ImportReview.scaleNumberOf(rv.eval(2)))
        assertEquals("2", ImportReview.scaleNumberOf(rv.eval(3)))
        assertNull(rv.eval(3).scaleNote)
        // "Marcarlos por peso": los dos pasan a libra.
        rv.edits = ImportReview.markWeighed(rv.edits, rv.byRow, rv.evals().filterNotNull().filter { ImportReview.hinted(it, rv.ctx) }, "lb")
        assertEquals(setOf(Cell(4, Field.UNIT), Cell(5, Field.UNIT)), rv.edits.keys)
        assertTrue(rv.evals().filterNotNull().none { ImportReview.hinted(it, rv.ctx) })
        assertEquals(5, rv.evals().filterNotNull().count { ImportReview.weighed(it) })
        assertEquals("lb", ImportReview.toImport(rv.evals()).first { it.code == "1003" }.unit)
        // Un número repetido en el mismo archivo.
        val dup = listOf(file[0], listOf("A1", "Queso A", "100", "S", "7", ""), listOf("A2", "Queso B", "100", "S", "7", ""))
        val rd = review(r, dup)
        assertNull(rd.eval(2).scaleNote)
        assertEquals("El número 7 se repite (fila 2) · entra sin número", rd.eval(3).scaleNote)
    }

    @Test
    fun codigosQueParecenEtiquetas(): Unit = runBlocking {
        val r = repo("pesables-codigos")
        val rv = review(r, file)
        val prefixes = Scale.prefixes(r.currentSettings())
        assertEquals(listOf("20", "21"), prefixes)
        assertTrue(ImportWeighed.scaleLike("2001234567890", prefixes))
        assertTrue(ImportWeighed.scaleLike("2101234567890", prefixes))
        assertFalse(ImportWeighed.scaleLike("2201234567890", prefixes))
        assertFalse(ImportWeighed.scaleLike("200123456789", prefixes))
        assertFalse(ImportWeighed.scaleLike("7460170303012", prefixes))
        val like = ImportReview.scaleLikeCodes(rv.evals(), prefixes)
        assertEquals(listOf("2001234567890"), like.map { it.item!!.code })
        // Solo con el prefijo configurado: con 22 ya no.
        assertTrue(ImportReview.scaleLikeCodes(rv.evals(), listOf("22")).isEmpty())
        // "Darles un código nuevo de Vitrina": un código interno nuevo (sigue siendo nuevo, con su nombre).
        rv.edits = ImportReview.newCodes(rv.edits, rv.byRow, like, rv.ctx)
        val e = rv.eval(8)
        assertEquals(Kind.NEW, e.kind)
        assertTrue(e.item!!.code != "2001234567890" && e.item!!.code.length == 13 && e.item!!.code.startsWith("200"))
        assertEquals(com.vitrinapos.labels.Codes.checkDigit(e.item!!.code.take(12)), e.item!!.code[12] - '0')
        val res = r.importProducts("pesables.xlsx", ImportPolicy.PRICES, ImportReview.toImport(rv.evals()))
        assertEquals(7, res.created)
        assertNull(ps(r).firstOrNull { it.code == "2001234567890" })
        assertEquals("Galletas Club Social".uppercase(), ps(r).first { it.code == e.item!!.code }.name)
    }

    /** En Vender: si un producto tiene ese código exacto, se vende ese producto (aunque parezca una etiqueta de la báscula). */
    @Test
    fun elCodigoExactoGanaALaEtiqueta(): Unit = runBlocking {
        val r = repo("pesables-vender")
        val s = r.currentSettings().copy(scaleOn = true, scalePrefixes = "20", scaleCodeLen = 5, scaleDecimals = 2)
        r.saveSettings(s)
        // El queso tiene el número 4; las galletas traen del otro programa un código que se lee como su etiqueta (12.34 lb).
        r.saveProduct(ProductDraft(null, "Queso de freír", "Q-1", null, null, 0, 26_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00004", 15)))
        val body = "200000401234"
        val code = body + Scale.checkDigit(body)
        r.importProducts("viejo.xlsx", ImportPolicy.PRICES, listOf(com.vitrinapos.data.ImportItem(2, code, "Galletas Club Social", price = 3_500, unit = "caja")))
        val galletas = ps(r).first { it.code == code }
        // Con el producto exacto: se venden las galletas.
        assertEquals(Scale.Read.NotScale, Scale.readScan(code, r.currentSettings(), ps(r), galletas))
        // Sin producto con ese código: es la etiqueta del queso.
        val ok = assertIs<Scale.Read.Ok>(Scale.readScan(code, r.currentSettings(), ps(r), null))
        assertEquals("Queso de freír", ok.product.name)
        assertEquals(12.34, ok.weight)
        // Y lo que hace la caja: busca primero el código exacto.
        assertEquals(galletas.id, r.productForCode(code, ps(r))?.id)
    }

    // ---------- Importar y "Ponerles número" ----------

    @Test
    fun importarQuedaComoUnPesableHechoAMano(): Unit = runBlocking {
        val r = repo("pesables-importar")
        r.saveProduct(ProductDraft(null, "Queso de hoja", "QH-1", null, null, 0, 30_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00004", 15)))
        // Uno que ya existía por unidad y el archivo lo marca pesable.
        r.saveProduct(ProductDraft(null, "Pollo entero", "1006", null, null, 0, 6_000, 10.0, 0.0, "und", true, true, null, ""))
        val rv = review(r, file)
        val items = ImportReview.toImport(rv.evals())
        val res = r.importProducts("pesables.xlsx", ImportPolicy.PRICES, items)
        assertEquals(6, res.created); assertEquals(1, res.updated)
        val by = ps(r).associateBy { it.code }
        val queso = by.getValue("1001")
        assertEquals("lb", queso.unit)
        // El número 4 era de otro: entra sin número. El salami trae el 2 (con los ceros del largo de la etiqueta).
        assertEquals("", queso.scaleCode)
        assertEquals("00002", by.getValue("1002").scaleCode)
        // Igual que uno creado a mano con "Se vende por peso": sale en "Pesables".
        assertEquals(1L, queso.weighQuick)
        assertEquals(1L, by.getValue("1002").weighQuick)
        assertEquals(0L, by.getValue("1005").weighQuick)
        val pollo = by.getValue("1006")
        assertEquals("kg", pollo.unit); assertEquals(1L, pollo.weighQuick)
        assertEquals(setOf(queso.id, by.getValue("1002").id, pollo.id), res.weighed.toSet())
        // La existencia con decimales y en la lista de la báscula (como uno hecho a mano).
        assertTrue(com.vitrinapos.data.SheetEdit.decimalUnit(queso.unit))
        val rows = ScaleSend.rows(ps(r), emptyMap())
        assertTrue(rows.any { it.product.id == queso.id && it.weighed })
        // "Ponerles número": los siguientes libres (el 1, el 3…), sin el 2 ni el 4, por categoría y nombre.
        val targets = ps(r).filter { it.id in res.weighed && it.scaleCode.isBlank() }
        val plan = ImportWeighed.assignNumbers(targets, ps(r), r.currentSettings().scaleCodeLen)
        assertEquals(mapOf(pollo.id to "00001", queso.id to "00003"), plan)
        r.setScaleCodes(plan)
        assertEquals("00001", r.productById(pollo.id)!!.scaleCode)
        assertEquals("00003", r.productById(queso.id)!!.scaleCode)
        assertEquals("1 y 3", ImportWeighed.numbersText(plan.values))
        // Deshacer: el pollo vuelve a ser por unidad, sin "Pesables".
        r.undoImport(res.batch)
        val p2 = r.productById(pollo.id)!!
        assertEquals("und", p2.unit); assertEquals(0L, p2.weighQuick)
        assertNull(ps(r).firstOrNull { it.code == "1001" })
    }

    @Test
    fun siguientesNumerosLibres(): Unit = runBlocking {
        val r = repo("pesables-libres")
        val base = r.productById(r.saveProduct(ProductDraft(null, "Base", "B-1", null, null, 0, 100, 0.0, 0.0, "lb", true, true, null, "")))!!
        fun p(id: Long, name: String, code: String = "", cat: Long? = null) = base.copy(id = id, name = name, code = "C$id", scaleCode = code, categoryId = cat)
        val all = listOf(p(1, "Queso", "00001"), p(2, "Salami", "3"), p(3, "Jamón"), p(4, "Arroz", cat = 9), p(5, "Ajo", cat = 9), p(6, "Viejo", "00002").copy(active = 0))
        val cats = mapOf(9L to "Víveres")
        val plan = ImportWeighed.assignNumbers(all.filter { it.scaleCode.isBlank() }, all, 5) { x -> x.categoryId?.let { cats[it] }.orEmpty() }
        // Sin categoría primero, luego "Víveres" por nombre: Jamón 4, Ajo 5, Arroz 6 (el 1, 2 y 3 ya los tiene otro, aunque esté borrado).
        assertEquals(listOf(3L to "00004", 5L to "00005", 4L to "00006"), plan.toList())
        // Siempre igual.
        assertEquals(plan, ImportWeighed.assignNumbers(all.reversed().filter { it.scaleCode.isBlank() }, all, 5) { x -> x.categoryId?.let { cats[it] }.orEmpty() })
        assertEquals("4, 5, 6…", ImportWeighed.numbersText(listOf("00004", "00005", "00006", "00007")))
    }

    @Test
    fun ponerNumeroConLasReglasDeLaFicha(): Unit = runBlocking {
        val r = repo("pesables-reglas")
        val queso = r.saveProduct(ProductDraft(null, "Queso de freír", "Q-1", null, null, 0, 26_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00004", 15)))
        val salami = r.saveProduct(ProductDraft(null, "Salami", "S-1", null, null, 0, 18_000, 0.0, 0.0, "lb", true, true, null, "", weigh = WeighInfo(quick = true)))
        val leche = r.saveProduct(ProductDraft(null, "Leche", "L-1", null, null, 0, 11_000, 0.0, 0.0, "und", true, true, null, ""))
        assertEquals("El número de báscula 4 ya lo tiene \"Queso de freír\"", assertFailsWith<RuleException> { r.setScaleCodes(mapOf(salami to "4")) }.message)
        assertTrue(assertFailsWith<RuleException> { r.setScaleCodes(mapOf(leche to "9")) }.message!!.contains("se vende por libra, kilo u onza"))
        assertTrue(assertFailsWith<RuleException> { r.setScaleCodes(mapOf(salami to "10000")) }.message!!.contains("1 a 9999"))
        assertTrue(assertFailsWith<RuleException> { r.setScaleCodes(mapOf(salami to "0")) }.message!!.contains("1 a 9999"))
        // Todo o nada: con uno malo no se guarda ninguno.
        assertFailsWith<RuleException> { r.setScaleCodes(mapOf(salami to "8", leche to "9")) }
        assertEquals("", r.productById(salami)!!.scaleCode)
        // Dos se cambian los números en el mismo envío.
        r.setScaleCodes(mapOf(salami to "4", queso to "5"))
        assertEquals("00004", r.productById(salami)!!.scaleCode); assertEquals("00005", r.productById(queso)!!.scaleCode)
        // Lo puede quien edita el catálogo; un principal viejo no lo conoce.
        val op = Op.SetScaleCodes(listOf(ScaleCodeItem(salami, "4")))
        assertEquals(listOf(Permission.CATALOG_EDIT), OpRules.permissionFor(op))
        assertTrue(ScaleSend.needsNewPrincipal(op))
        assertEquals(com.vitrinapos.net.NET_LEVEL_SCALE_CODES, ScaleSend.levelFor(op))
        assertTrue(com.vitrinapos.net.NET_LEVEL >= com.vitrinapos.net.NET_LEVEL_SCALE_CODES)
        assertFalse(ScaleSend.needsNewPrincipal(Op.ImportProducts("b", "f", ImportPolicy.PRICES, listOf(com.vitrinapos.data.ImportItem(2, "X", "Leche", price = 100)))))
        assertTrue(ScaleSend.needsNewPrincipal(Op.ImportProducts("b", "f", ImportPolicy.PRICES, listOf(com.vitrinapos.data.ImportItem(2, "X", "Queso", price = 100, unit = "lb", scaleCode = "4")))))
    }

    @Test
    fun yaExisteCambiaUnidadYNumero(): Unit = runBlocking {
        val r = repo("pesables-existe")
        r.saveProduct(ProductDraft(null, "Queso de freír", "1001", null, null, 0, 26_000, 0.0, 0.0, "Libras", true, true, null, "", scale = ScaleInfo("00009", 15)))
        // "LIBRA" y "Libras" son lo mismo: no cambia nada. Con PLU 4 (libre) se le cambia el número.
        val same = listOf(file[0], listOf("1001", "Queso de freír", "260.00", "S", "", "LIBRA"))
        assertEquals(Kind.SAME, review(r, same).eval(2).kind)
        val plu = listOf(file[0], listOf("1001", "Queso de freír", "260.00", "S", "4", "LIBRA"))
        val e = review(r, plu).eval(2)
        assertEquals(Kind.UPDATE, e.kind)
        assertEquals("Ya existe · número de báscula", e.note)
        val res = r.importProducts("plu.xlsx", ImportPolicy.PRICES, ImportReview.toImport(review(r, plu).evals()))
        assertEquals(1, res.updated)
        assertEquals("00004", ps(r).first { it.code == "1001" }.scaleCode)
        r.undoImport(res.batch)
        assertEquals("00009", ps(r).first { it.code == "1001" }.scaleCode)
    }

    @Test
    fun ajustesPorDefecto() {
        // Las etiquetas de la báscula empiezan con 20 si no se configuró otra cosa.
        assertEquals(listOf("20"), Scale.prefixes(AppSettings()))
    }
}
