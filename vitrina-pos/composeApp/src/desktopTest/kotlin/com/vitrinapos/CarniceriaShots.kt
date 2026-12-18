package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Areas
import com.vitrinapos.data.Butcher
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CutLine
import com.vitrinapos.data.MeatInfo
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Carnicería, Fase 1 (la maqueta aprobada): la ficha que compra por kilo y vende por libra con el precio sugerido, "Recibir
 * carne" (con el aviso de que el cerdo subió y "Quedan 2 piezas por despiezar") y "Despiezar · Cerdo entero" con los
 * cortes como la última vez. Y las capturas, en el celular y en la computadora:
 *   ./gradlew :composeApp:desktopTest --tests '*CarniceriaShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class CarniceriaShots {
    private val mockLbs = listOf(40.0, 60.0, 25.0, 20.0, 15.0)

    /**
     * Carnicería y súper en el mismo local (áreas): las carnes de la carnicería, un cerdo despiezado la semana pasada (a
     * RD$195 el kilo) con los cortes de la maqueta y, con [secondPig], otro cerdo de 80 kg a RD$210 que espera.
     */
    private fun graph(tag: String, secondPig: Boolean = false): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(
                businessName = "Súper y Carnicería Los Pinos", businessType = BusinessType.SUPER.name, onboarded = true, currencySymbol = "RD$",
                requireCash = false, modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true,
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Ana Martínez", "2468", Roles.ADMIN, true)
            r.currentUser.value = admin(g)
            val super_ = r.saveArea(null, "Supermercado", Areas.palette[0], "cart")
            val carn = r.saveArea(null, "Carnicería", Areas.palette[1], "store")
            r.updateSettings { it.copy(areasOn = true, areaDefault = super_) }
            r.saveSupplier(null, "Granja Los Pinos", "Pedro", "809-555-0110", "", "", "", "")
            r.saveSupplier(null, "Frigorífico del Cibao", "", "", "", "", "", "")
            fun meat(name: String, price: Long, unit: String = "lb", cost: Long = 0, info: MeatInfo? = null) =
                runBlocking { r.saveProduct(ProductDraft(null, name, "", null, null, cost, price, 0.0, 0.0, unit, false, true, null, "", meat = info, areaId = carn)) }
            val pig = meat("Cerdo entero", 30_000, "kg", info = MeatInfo(carcass = true))
            meat("Cuarto trasero de res", 60_000, "kg", info = MeatInfo(carcass = true))
            meat("Carne molida de res", 24_800, cost = Butcher.sellCost(42_000, "kg", "lb"), info = MeatInfo(buyUnit = "kg"))
            val cuts = listOf("Chuleta" to 20_000L, "Masita / pierna" to 18_000L, "Costilla" to 19_000L, "Tocino y piel" to 12_000L, "Patas y cabeza" to 6_000L)
                .map { (n, p) -> meat(n, p) }
            r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "7460001", null, null, 3_800, 18_500, 50.0, 0.0, "und", true, true, null, "", areaId = super_))
            // La semana pasada: un cerdo de 80 kg a RD$195 el kilo, despiezado con los cortes de la maqueta.
            r.savePurchase(null, "Granja Los Pinos", "", "", Time.now() - 7 * 86_400_000L,
                listOf(PurchaseLine(pig, 80.0, 19_500, buyQty = 80.0, buyUnit = "kg", buyCost = 19_500)), 0, "Contado", "Recibir carne")
            r.breakDown(pig, 80.0, cuts.mapIndexed { i, id -> CutLine(id, mockLbs[i]) })
            if (secondPig) r.savePurchase(null, "Granja Los Pinos", "", "", Time.now(),
                listOf(PurchaseLine(pig, 80.0, 21_000, buyQty = 80.0, buyUnit = "kg", buyCost = 21_000)), 0, "Contado", "Recibir carne")
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun AppGraph.p(name: String) = repo.db.productQueries.selectActive().executeAsList().first { it.name == name }
    private fun AppGraph.area(name: String) = repo.areas.value.first { it.name == name }.id

    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) throw AssertionError("No salió: $what")
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.waitTag(tag: String) = until(tag) { has(hasTestTag(tag)) }
    private fun ComposeUiTest.waitText(text: String) = until(text) { has(hasText(text, substring = true)) }
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }
    private fun ComposeUiTest.click(text: String) = onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()

    private fun ComposeUiTest.start(g: AppGraph, setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = admin(g)
                a.selectTab(Screen.More)
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    /** Guarda lo que se ve en la prueba (con -Dscreenshots y -Dguia), a 1 punto por dp. */
    private fun ComposeUiTest.shot(name: String) {
        settle(); Thread.sleep(300); settle()
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val img = Image.makeFromBitmap((this as SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        guia?.let { d -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(d, "$name.webp").writeBytes(it.bytes) } }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            val img = sc.render(t)
            dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            guia?.let { d -> img.encodeToData(EncodedImageFormat.WEBP, 80)?.let { File(d, "$name.webp").writeBytes(it.bytes) } }
        }
    }

    private fun app(g: AppGraph, name: String, w: Int, h: Int, setup: (AppState) -> Unit) = scene(name, w, h) {
        App(g) { a -> a.repo.currentUser.value = admin(g); a.selectTab(Screen.More); setup(a) }
    }

    // ---------------- 1 · La ficha ----------------

    @Test
    fun laFichaCompraPorKiloYSugiereElPrecio() = runDesktopComposeUiTest(1280, 1400) {
        val g = graph("carne-ficha")
        start(g) { it.open(Screen.ProductForm(weighed = true)) }
        waitTag("compro-por")
        onAllNodes(hasSetTextActionAndLabel("Nombre")).onFirst().performTextInput("Longaniza")
        // "La compro por" Kilo: el costo se escribe por kilo y se ve lo que sale la libra.
        onNodeWithTag("compro-por").performClick(); settle()
        click("Kilo"); settle()
        waitText("Me cuesta el kilo")
        onNodeWithTag("costo-compra").performTextInput("420")
        settle()
        waitText("RD$190.51 la libra")
        waitText("1 kilo = 2.2046 libras")
        // Precio sugerido: 20 % · RD$229, 30 % · RD$248, 40 % · RD$267. El de 30 % llena el precio.
        waitText("40 % · RD$267")
        onNodeWithTag("sugerido-30").performClick(); settle()
        waitText("Ganas RD$57.49 por libra (30 %)")
        // Por debajo del costo: en rojo.
        onNodeWithTag("precio-venta").performTextReplacement("150"); settle()
        waitText("Pierdes RD$40.51 por libra")
        onNodeWithTag("sugerido-30").performClick(); settle()
        // En la computadora, Guardar está arriba a la derecha (sin la barra de abajo).
        onAllNodes(hasText("Guardar") and hasClickAction()).onFirst().performClick()
        until("se guardó") { g.repo.db.productQueries.selectActive().executeAsList().any { it.name == "Longaniza" } }
        val p = g.p("Longaniza")
        assertEquals("kg", p.buyUnit)
        assertEquals(19_051, p.cost)
        assertEquals(24_800, p.price)
        assertEquals("lb", p.unit)
        g.repo.close()
    }

    private fun hasSetTextActionAndLabel(label: String) = androidx.compose.ui.test.hasSetTextAction() and hasText(label, substring = true)

    // ---------------- 2 · Recibir carne ----------------

    /** Agrega una carne con sus kilos y su precio por kilo (escrito o el que trae). */
    private fun ComposeUiTest.addMeat(name: String, kilos: String, price: String?) {
        click("+ Agregar carne"); settle()
        waitText(name)
        onAllNodes(hasText(name) and hasClickAction()).onFirst().performClick(); settle()
        waitTag("kilos")
        onNodeWithTag("kilos").performTextInput(kilos); settle()
        if (price != null) { onNodeWithTag("precio-kilo").performTextReplacement(price); settle() }
        onNodeWithTag("linea-listo").performClick(); settle()
    }

    private fun ComposeUiTest.recibir(suffix: String) {
        val g = graph("carne-recibir-$suffix")
        start(g) { it.areaFilter = g.area("Carnicería"); it.open(Screen.MeatIntake) }
        waitText("Recibir carne")
        click("Sin suplidor"); settle(); click("Granja Los Pinos"); settle()
        addMeat("Cerdo entero", "80", "210")
        addMeat("Cuarto trasero de res", "45", "380")
        addMeat("Carne molida de res", "10", null)
        // Cada línea con su etiqueta, lo que cuesta y lo que entra en libras.
        waitText("80 kg × RD$210")
        waitText("45 kg × RD$380")
        waitText("10 kg × RD$420 · entran 22.05 lb")
        // El cerdo subió: la semana pasada a RD$195 el kilo.
        waitText("Cerdo entero subió: antes RD$195 el kilo. ¿Revisar los precios de sus cortes?")
        waitText("RD$38,100")
        waitText("Quedan 2 piezas por despiezar")
        shot("carne-recibir-$suffix")
        // Revisar los precios de los cortes: con lo que costarán ahora.
        click("Cerdo entero subió"); settle()
        waitText("Precios de los cortes"); waitText("Chuleta")
        shot("carne-revisar-$suffix")
        click("Cerrar"); settle()
        onNodeWithTag("guardar-entrada").performClick()
        until("se guardó la entrada") { g.repo.db.inventoryQueries.purchases(10).executeAsList().size == 2 }
        val purchase = g.repo.db.inventoryQueries.purchases(1).executeAsList().first()
        assertEquals(3_810_000, purchase.total)
        assertEquals("Granja Los Pinos", purchase.supplierName)
        val molida = g.p("Carne molida de res")
        assertTrue(abs(molida.stock - 22.046) < 0.001)
        assertEquals(80.0, g.p("Cerdo entero").stock)
        // Después de guardar: las piezas por despiezar.
        try { waitText("Piezas por despiezar") } catch (e: AssertionError) { shot("debug-$suffix"); throw e }
        waitText("Quedan 2 piezas por despiezar")
        shot("carne-piezas-$suffix")
        g.repo.close()
    }

    @Test fun recibirCarneCelular() = runDesktopComposeUiTest(412, 1150) { recibir("celular") }
    @Test fun recibirCarnePc() = runDesktopComposeUiTest(1280, 1000) { recibir("pc") }

    // ---------------- 3 · Despiezar ----------------

    private fun ComposeUiTest.despiezar(suffix: String) {
        val g = graph("carne-despiezar-$suffix", secondPig = true)
        val pig = g.p("Cerdo entero")
        start(g) { it.open(Screen.MeatBreakdown(pig.id)) }
        // Como la última vez: 80 kg = 176.37 lb · costó RD$16,800, los cortes ya puestos.
        waitText("80 kg = 176.37 lb · costó RD$16,800")
        waitText("Como la última vez")
        waitText("125.14"); waitText("112.63"); waitText("118.88"); waitText("75.08"); waitText("37.54")
        waitText("16.37 lb")
        waitText("Vendible 160 lb (90.7 %)")
        waitText("Merma 9.3 %")
        waitText("Si lo vendes todo: RD$26,850 · ganas RD$10,050")
        shot("carne-despiezar-$suffix")
        onNodeWithTag("guardar-despiece").performClick()
        until("se despiezó") { g.repo.db.breakdownQueries.recent(5).executeAsList().size == 2 }
        val chuleta = g.p("Chuleta")
        assertEquals(80.0, chuleta.stock)
        // El costo de la chuleta se promedia con la de la semana pasada (cerdo a RD$195): (40 × 116.20 + 500,559 centavos) / 80.
        assertEquals(12_067, chuleta.cost)
        val moves = g.repo.db.stockMoveQueries.selectByProduct(chuleta.id).executeAsList()
        assertEquals(MoveType.BREAKDOWN, moves.first().type)
        assertEquals("Despiece: Cerdo entero → Chuleta", moves.first().note)
        assertEquals(0.0, g.p("Cerdo entero").stock, 0.0005)
        g.repo.close()
    }

    @Test fun despiezarCelular() = runDesktopComposeUiTest(412, 1100) { despiezar("celular") }
    @Test fun despiezarPc() = runDesktopComposeUiTest(1280, 1000) { despiezar("pc") }

    /** Las capturas de la ficha, Inventario y Movimientos (con -Dscreenshots y, para la guía, -Dguia). */
    @Test
    fun capturas() {
        val g = graph("carne-shots", secondPig = true)
        val molida = g.p("Carne molida de res")
        app(g, "carne-ficha-pc", 1280, 1500) { it.open(Screen.ProductForm(id = molida.id)) }
        app(g, "carne-ficha-celular", 412, 3100) { it.open(Screen.ProductForm(id = molida.id)) }
        app(g, "carne-inventario-pc", 1280, 900) { it.areaFilter = g.area("Carnicería"); it.open(Screen.Inventory) }
        app(g, "carne-inventario-celular", 412, 1100) { it.areaFilter = g.area("Carnicería"); it.open(Screen.Inventory) }
        app(g, "carne-movimientos-pc", 1280, 800) { it.open(Screen.StockMoves) }
        app(g, "carne-movimientos-celular", 412, 900) { it.open(Screen.StockMoves) }
        g.repo.close()
    }
}
