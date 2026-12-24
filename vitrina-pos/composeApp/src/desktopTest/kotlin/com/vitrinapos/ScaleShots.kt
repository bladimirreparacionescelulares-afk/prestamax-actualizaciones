package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Scale
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Báscula fase 1: etiquetas EAN-13 de peso variable (cualquier marca), productos por peso y la caja. */
class ScaleShots {
    private fun ean(d12: String) = d12 + Scale.checkDigit(d12)

    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false).copy(
                scaleOn = true, scalePrefixes = "20,21"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            fun d(n: String, price: Long, cost: Long, stock: Double, unit: String, sc: String?, days: Int = 0, code: String = "") =
                ProductDraft(null, n, code, null, null, cost, price, stock, 5.0, unit, true, true, null, "", scale = sc?.let { ScaleInfo(it, days) })
            r.saveProduct(d("Pollo entero", 6700, 5200, 86.5, "lb", "01234", 3))
            r.saveProduct(d("Queso de freír", 21000, 16000, 30.0, "lb", "01235", 10))
            r.saveProduct(d("Salami Induveca", 18500, 14000, 25.0, "lb", "01236", 7))
            r.saveProduct(d("Tomate", 4500, 2500, 60.0, "lb", "01237"))
            r.saveProduct(d("Carne de res", 32000, 25000, 40.0, "kg", "01238", 3))
            r.saveProduct(d("Arroz Selecto 5 lb", 24500, 20000, 50.0, "und", null, code = "7460170303012"))
        }
        return g
    }

    @Test
    fun leeEtiquetas() = runBlocking {
        val g = setup("bascula")
        val r = g.repo
        val ps = r.db.productQueries.selectActive().executeAsList()
        val s = r.settings.value
        // Con el peso: cobra con el precio de Vitrina.
        val a = Scale.read(ean("200123402350"), s, ps)
        assertIs<Scale.Read.Ok>(a)
        assertEquals("Pollo entero", a.product.name); assertEquals(2.35, a.weight); assertEquals(15745, a.amount)
        // El código del producto se compara como número (1234 = 01234) y sirve el otro prefijo marcado.
        assertIs<Scale.Read.Ok>(Scale.read(ean("210123500800"), s, ps)).also { assertEquals(16800, it.amount) }
        // Dígito de control malo, producto que no existe y prefijo no marcado.
        val bad = ean("200123402350").let { it.dropLast(1) + ((it.last() - '0' + 1) % 10) }
        assertIs<Scale.Read.Bad>(Scale.read(bad, s, ps))
        assertEquals("01299", (Scale.read(ean("200129902350"), s, ps) as Scale.Read.Bad).item)
        assertEquals(Scale.Read.NotScale, Scale.read(ean("290123402350"), s, ps))
        assertEquals(Scale.Read.NotScale, Scale.read("7460170303012", s, ps))
        // Báscula en kilos y producto en libras.
        val kg = Scale.read(ean("200123401066"), s.copy(scaleUnit = "kg"), ps) as Scale.Read.Ok
        assertEquals(2.35, kg.weight)
        // Producto en kilos con la báscula en libras: 2.205 lb = 1.000 kg.
        assertEquals(1.0, (Scale.read(ean("200123802205"), s, ps) as Scale.Read.Ok).weight)
        // Con el precio total: se cobra lo de la etiqueta y las libras salen del precio de Vitrina.
        val pr = Scale.read(ean("200123415745"), s.copy(scaleMode = Scale.PRICE, scaleDecimals = 2), ps) as Scale.Read.Ok
        assertEquals(15745, pr.amount); assertEquals(2.35, pr.weight); assertEquals(1.0, pr.line.qty); assertEquals(15745, pr.line.amount)
        // Precio sin centavos (RD$ 158).
        assertEquals(15800, (Scale.read(ean("200123400158"), s.copy(scaleMode = Scale.PRICE, scaleDecimals = 0), ps) as Scale.Read.Ok).amount)
        // La unidad escrita de otra forma ("Libras", "kilos", "Kg.") también sirve.
        assertEquals("lb", Scale.norm("Libras")); assertEquals("kg", Scale.norm("Kg.")); assertEquals("oz", Scale.norm("onzas"))
        assertTrue(Scale.isWeight("kilos")); assertEquals(1.0, Scale.convert(2.2046226218, "libras", "kilo"), 1e-9)
        // Producto sin precio: no se puede cobrar por peso.
        assertIs<Scale.Read.Bad>(Scale.read(ean("200123402350"), s, ps.map { if (it.name == "Pollo entero") it.copy(price = 0) else it }))
        // Código de 4 y de 6 números.
        assertIs<Scale.Read.Ok>(Scale.read(ean("201234002350"), s.copy(scaleCodeLen = 4), ps))
        assertIs<Scale.Read.Ok>(Scale.read(ean("200012340235"), s.copy(scaleCodeLen = 6, scaleDecimals = 2), ps)).also { assertEquals(2.35, it.weight) }

        // Dos productos no pueden tener el mismo código de báscula, y solo los que se venden por peso.
        val pollo = ps.first { it.name == "Pollo entero" }
        assertFailsWith<RuleException> {
            r.saveProduct(ProductDraft(null, "Pechuga", "", null, null, 0, 9000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("1234", 0)))
        }
        assertFailsWith<RuleException> {
            r.saveProduct(ProductDraft(null, "Jugo", "", null, null, 0, 9000, 0.0, 0.0, "und", true, true, null, "", scale = ScaleInfo("01299", 0)))
        }
        assertEquals("01234", r.productById(pollo.id)!!.scaleCode); assertEquals(3L, r.productById(pollo.id)!!.shelfDays)

        // La venta descuenta las libras de la etiqueta (con peso y con precio).
        r.openCashSession(100000)
        val arroz = ps.first { it.name.startsWith("Arroz") }
        val lines = listOf(a.line, pr.line, CartLine.of(arroz))
        r.recordSale(lines, null, 0, PaymentMethods.CASH, lines.sumOf { it.amount }, null)
        assertEquals(86.5 - 4.7, r.productById(pollo.id)!!.stock, 1e-6)
        assertEquals(49.0, r.productById(arroz.id)!!.stock)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("bascula-shots")
        val pollo = g.repo.db.productQueries.selectActive().executeAsList().first { it.name == "Pollo entero" }.id
        fun cart(app: AppState) {
            val ps = app.repo.db.productQueries.selectActive().executeAsList()
            app.addScaleCode(ean("200123402350"), ps)
            app.addScaleCode(ean("210123500800"), ps)
            app.addToCart(ps.first { it.name.startsWith("Arroz") })
        }
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("bascula-ajustes-pc", 1440 to 900) { it.open(Screen.ScaleLabels) },
            Triple("bascula-ajustes-cel", 412 to 1500) { it.open(Screen.ScaleLabels) },
            Triple("bascula-producto-cel", 412 to 1700) { it.open(Screen.ProductForm(pollo)) },
            Triple("bascula-caja-pc", 1440 to 900) { cart(it); it.selectTab(Screen.Pos) },
            Triple("bascula-caja-cel", 412 to 880) { cart(it); it.open(Screen.Checkout) },
            Triple("bascula-repetida-pc", 1440 to 900) { cart(it); it.selectTab(Screen.Pos); it.addScaleCode(ean("200123402350"), it.repo.products.value) },
            Triple("bascula-sinproducto-cel", 412 to 880) { cart(it); it.open(Screen.Checkout); it.addScaleCode(ean("200129902350"), it.repo.products.value) },
        )
        for ((name, size, act) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.cart.clear(); act(app) }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
