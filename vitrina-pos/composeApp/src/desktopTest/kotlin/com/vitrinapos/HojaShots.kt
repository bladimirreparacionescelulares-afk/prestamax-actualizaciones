package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SheetEdit
import com.vitrinapos.data.SheetEdit.Col
import com.vitrinapos.data.SheetEdit.Key
import com.vitrinapos.data.SheetEdit.Mode
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ProductSheetPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "Editar en hoja" (18-B) con el Colmado La Esquina de la maqueta: 486 productos, 9 cambios en 6 productos (5 precios,
 * 1 costo, 3 existencias), Leche Rica por debajo del costo y tres marcados. Las cuatro vistas de la maqueta: la hoja en la
 * computadora, "Cambiar varios", "¿Guardar 9 cambios?" y el celular. Las capturas, con -Dscreenshots=<carpeta>.
 */
class HojaShots {
    companion object {
        class Sample(val g: AppGraph, val ids: Map<String, Long>)

        /** Nombre, código, categoría, costo, precio, existencia, mínimo, ITBIS (0 = exento). */
        private val items = listOf(
            listOf("Arroz La Garza 5 lb", "7460001200017", "Granos", 16_500, 19_500, 42.0, 10.0, 18.0),
            listOf("Aceite Crisol 32 oz", "7460001200024", "Aceites", 21_000, 26_000, 18.0, 6.0, 18.0),
            listOf("Habichuela roja Goya 15 oz", "7460001200031", "Granos", 5_800, 7_500, 15.0, 12.0, 18.0),
            listOf("Salami Induveca super", "7460001200048", "Embutidos", 14_500, 18_500, 9.0, 5.0, 18.0),
            listOf("Leche Rica entera 1 L", "7460001200055", "Lácteos", 7_200, 7_500, 30.0, 12.0, 0.0),
            listOf("Café Santo Domingo 1 lb", "7460001200062", "Café", 31_000, 39_500, 15.0, 8.0, 18.0),
            listOf("Azúcar crema 5 lb", "7460001200079", "Granos", 15_000, 18_000, 25.0, 10.0, 18.0),
            listOf("Sardina Ligo 15 oz", "7460001200086", "Enlatados", 8_800, 11_500, 36.0, 12.0, 18.0),
            listOf("Pasta Milano spaghetti", "7460001200093", "Pastas", 3_800, 5_000, 60.0, 20.0, 18.0),
            listOf("Jabón Lavador Max", "7460001200109", "Limpieza", 3_200, 4_500, 48.0, 15.0, 18.0),
        )

        /** Lo de relleno, para llegar a 486 (después de los de la maqueta en orden alfabético). */
        private val filler = listOf("Salsa de tomate Linda", "Té Supremo", "Tomate en pasta Victorina", "Toallas Nube", "Vinagre Baldom", "Velas Luz", "Yogurt Rica", "Zumo Kool")

        fun sample(tag: String = "hoja"): Sample {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            val ids = HashMap<String, Long>()
            runBlocking {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                    modTaller = false, modImei = false, modVariants = false,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                val cats = (items.map { it[2] as String } + listOf("Bebidas", "Higiene")).distinct().associateWith { r.saveCategory(null, it, 0xFF607D8B) }
                r.saveSupplier(null, "Distribuidora Caribe", "", "", "", "", "", "")
                r.saveSupplier(null, "Induveca", "", "", "", "", "", "")
                for (it in items) {
                    val id = r.saveProduct(ProductDraft(null, it[0] as String, it[1] as String, cats[it[2]], null, (it[3] as Int).toLong(), (it[4] as Int).toLong(),
                        it[5] as Double, it[6] as Double, "und", (it[7] as Double) > 0, true, null, ""))
                    ids[it[0] as String] = id
                }
                // 476 más (un solo envío, como al importar).
                val more = (0 until 476).map { i ->
                    com.vitrinapos.data.ImportItem(row = i + 2, code = "7460002${(i + 1).toString().padStart(6, '0')}", name = "${filler[i % filler.size]} ${listOf("8 oz", "16 oz", "1 L", "500 g", "1 lb", "2 lb")[i / filler.size % 6]} #${i / 48 + 1}",
                        cost = 2_000L + (i * 37 % 300) * 100, price = 3_000L + (i * 37 % 300) * 130, stock = (i % 40 + 5).toDouble(), category = if (i % 2 == 0) "Bebidas" else "Higiene", minStock = 5.0, taxable = true)
                }
                r.applyLocal(Op.ImportProducts("hoja-relleno", "relleno.xlsx", com.vitrinapos.data.ImportPolicy.PRICES, more, "Juan Pérez"))
            }
            return Sample(g, ids)
        }

        /** Los 9 cambios de la maqueta. */
        fun mockupEdits(s: Sample): Map<Key, String> {
            fun id(n: String) = s.ids.getValue(n)
            return mapOf(
                Key(id("Arroz La Garza 5 lb"), Col.PRICE) to "205",
                Key(id("Aceite Crisol 32 oz"), Col.COST) to "225",
                Key(id("Aceite Crisol 32 oz"), Col.PRICE) to "275",
                Key(id("Habichuela roja Goya 15 oz"), Col.PRICE) to "80",
                Key(id("Habichuela roja Goya 15 oz"), Col.STOCK) to "24",
                Key(id("Salami Induveca super"), Col.PRICE) to "190",
                Key(id("Salami Induveca super"), Col.STOCK) to "12",
                Key(id("Leche Rica entera 1 L"), Col.PRICE) to "65",
                Key(id("Café Santo Domingo 1 lb"), Col.STOCK) to "20",
            )
        }

        fun marked(s: Sample) = setOf("Aceite Crisol 32 oz", "Habichuela roja Goya 15 oz", "Salami Induveca super").map { s.ids.getValue(it) }.toSet()

        fun open(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ProductSheet) }
    }

    /** Lo que dice la maqueta, con los datos de verdad: 9 cambios en 6 productos, 1 por revisar, y lo que queda con +5 %. */
    @Test
    fun losNumerosDeLaMaqueta() {
        val s = sample("hoja-prueba")
        val r = s.g.repo
        val products = r.db.productQueries.selectActive().executeAsList().associateBy { it.id }
        assertEquals(486, products.size)
        val ctx = SheetEdit.Ctx(r.categories.value.ifEmpty { r.db.categoryQueries.selectAll().executeAsList() }, r.settings.value.taxRate)
        val pend = mockupEdits(s)
        val sum = SheetEdit.summary(pend)
        assertEquals(listOf(9, 6, 5, 1, 3), listOf(sum.total, sum.products, sum.prices, sum.costs, sum.stocks))
        val issues = SheetEdit.issues(products, pend, ctx, SheetEdit.codeOwners(products.values))
        assertEquals(1, issues.size)
        assertEquals(s.ids.getValue("Leche Rica entera 1 L"), issues.keys.single().id)
        // Ganancia de la hoja (sobre el costo, como en la ficha y en Catálogo listo): Arroz 24.2 %, Leche −9.7 %.
        assertEquals("24.2 %", SheetEdit.gainText(20_500, 16_500))
        assertEquals("−9.7 %", SheetEdit.gainText(6_500, 7_200))
        // "Cambiar los 3 marcados": +5 % redondeado → 290, 84, 200.
        val q = marked(s).map { products.getValue(it) }.sortedBy { it.name }
        assertEquals(listOf(29_000L, 8_400L, 20_000L), q.map { (SheetEdit.bulkValue(it, Col.PRICE, Mode.PERCENT, 5.0, true, pend, ctx, true) as SheetEdit.V.Money).cents })
        r.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample()
        val g = s.g
        data class Shot(val name: String, val w: Int, val h: Int, val prep: () -> Unit = {})
        val leche = s.ids.getValue("Leche Rica entera 1 L")
        val habichuela = s.ids.getValue("Habichuela roja Goya 15 oz")
        val shots = listOf(
            Shot("1-hoja-computadora", 1440, 980) { ProductSheetPreview.select = habichuela to Col.STOCK; ProductSheetPreview.editText = "24" },
            Shot("2-cambiar-varios", 1440, 980) { ProductSheetPreview.bulk = true; ProductSheetPreview.bulkMode = Mode.PERCENT; ProductSheetPreview.bulkAmount = "5" },
            Shot("3-guardar", 1440, 980) { ProductSheetPreview.save = true },
            Shot("4-celular", 412, 900) { ProductSheetPreview.phoneCol = Col.PRICE; ProductSheetPreview.marked = emptySet() },
            Shot("5-celular-guardar", 412, 900) { ProductSheetPreview.save = true; ProductSheetPreview.marked = emptySet() },
            Shot("6-celular-cambiar-varios", 412, 900) { ProductSheetPreview.bulk = true; ProductSheetPreview.bulkAmount = "5" },
            Shot("7-hoja-celda-roja", 1440, 760) { ProductSheetPreview.select = leche to Col.PRICE },
        )
        val only = System.getProperty("hoja.solo")?.split(',')?.filter { it.isNotBlank() }
        for (sh in shots.filter { sh -> only == null || only.any { sh.name.startsWith(it) } }) {
            ProductSheetPreview.reset()
            ProductSheetPreview.pending = mockupEdits(s)
            ProductSheetPreview.marked = marked(s)
            sh.prep()
            val dens = if (sh.w < 600) 2f else 1.25f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    open(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        ProductSheetPreview.reset()
        assertTrue(File(dir, "1-hoja-computadora.png").exists() || only != null)
        g.repo.close()
    }
}
