package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Areas
import com.vitrinapos.data.Butcher
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.MeatInfo
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.Pack
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * La ficha del producto por pasos (la maqueta aprobada): ① Foto y nombre, ② Precio, ③ ¿Cómo lo vendes? (Por unidad,
 * Por peso, Por funda o caja, Por medida), ④ Dónde va, ⑤ Existencias y ⑥ Más opciones. En la computadora ① y ② van a la
 * izquierda y ③ al ⑥ a la derecha, con Guardar arriba a la derecha; en el celular, una columna y los botones abajo. Lo
 * que no aplica no sale; al editar, lo que ya tiene algo (la oferta, las fundas, la descripción) sale abierto. Las
 * capturas, en el celular y en la computadora (en claro y en oscuro):
 *   ./gradlew :composeApp:desktopTest --tests '*FichaProductoShots*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class FichaProductoShots {
    private class Data(val g: AppGraph, val aceite: Long, val chuleta: Long, val menta: Long, val servicio: Long)

    private fun graph(tag: String): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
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
            val granja = r.saveSupplier(null, "Granja Los Pinos", "Pedro", "809-555-0110", "", "", "", "")
            val caribe = r.saveSupplier(null, "Distribuidora Caribe", "", "", "", "", "", "")
            val cerdo = r.saveCategory(null, "Cerdo", 0xFFC2185B)
            val viveres = r.saveCategory(null, "Víveres", 0xFF2E7D32)
            val dulces = r.saveCategory(null, "Dulces", 0xFF6A1B9A)
            val aceite = r.saveProduct(ProductDraft(null, "Aceite Crisol 1 litro", "7460123456789", viveres, caribe, 16_000, 21_000, 24.0, 6.0, "und", true, true, null, "",
                taxRate = 16.0, areaId = super_))
            // La chuleta de la maqueta: se compra por kilo a RD$330 y se vende por libra a RD$195; báscula 7, dura 3 días.
            val chuleta = r.saveProduct(ProductDraft(null, "Chuleta de cerdo", "", cerdo, granja, Butcher.sellCost(33_000, "kg", "lb"), 19_500, 38.4, 10.0, "lb", false, true, null, "",
                areaId = carn, scale = ScaleInfo("7", 3), meat = MeatInfo(buyUnit = "kg"), taxRate = 0.0))
            // La menta: con su funda de 100, el 3 por 5 y una oferta hasta fin de semana, y una descripción.
            val menta = r.saveProduct(ProductDraft(null, "Menta Halls", "7622210100658", dulces, caribe, 100, 250, 1000.0, 100.0, "und", true, true, null,
                "Menta de eucalipto, sabor fuerte.", taxRate = 18.0, areaId = super_,
                packs = listOf(Pack("Funda", 100.0, 14_500, "7622210100665"), Pack(qty = 3.0, price = 500, deal = true)),
                offer = OfferInfo(200, Time.local(Time.now()).date.toString())))
            val servicio = r.saveProduct(ProductDraft(null, "Instalación de aire acondicionado", "", null, null, 150_000, 350_000, 0.0, 0.0, "servicio", true, false, null, "",
                isService = true, taxRate = 18.0, areaId = super_))
            Data(g, aceite, chuleta, menta, servicio)
        }
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun AppGraph.p(id: Long) = repo.db.productQueries.selectById(id).executeAsOne()

    // ---------------- Pruebas de la ficha ----------------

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
    private fun ComposeUiTest.hasTag(tag: String) = has(hasTestTag(tag))
    private fun ComposeUiTest.waitTag(tag: String) = until(tag) { hasTag(tag) }
    private fun ComposeUiTest.waitText(text: String) = until(text) { has(hasText(text, substring = true)) }
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }
    private fun ComposeUiTest.tap(tag: String) { onNodeWithTag(tag).performClick(); settle() }
    // Sin recortar por lo que se ve (lo de abajo de la ficha también cuenta).
    private fun ComposeUiTest.box(tag: String) = onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun ComposeUiTest.start(g: AppGraph, setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent { App(g) { a -> a.repo.currentUser.value = admin(g); a.selectTab(Screen.Catalog); app = a; setup(a) } }
        settle()
        return app!!
    }

    /** Uno nuevo: Por unidad de entrada; al tocar Por peso sale lo de la báscula y al volver a Por unidad se va. */
    @Test
    fun porUnidadYPorPeso() = runDesktopComposeUiTest(1280, 1400) {
        val d = graph("ficha-modos")
        start(d.g) { it.open(Screen.ProductForm()) }
        waitTag("vende-unidad")
        onNodeWithTag("vende-unidad").assertIsSelected()
        // Los pasos de la maqueta, en orden; lo de peso, funda y existencias no sale hasta que aplica.
        listOf("Foto y nombre", "¿Cómo lo vendes?", "Precio", "Dónde va", "Existencias", "Más opciones").forEach { waitText(it) }
        // En la computadora: ① y ② a la izquierda (uno debajo del otro); ③ al ⑥ a la derecha, en orden, y ⑥ el último.
        (1..6).forEach { waitTag("paso-$it") }
        assertTrue(box("paso-1").bottom < box("paso-2").top, "② debajo de ①")
        assertEquals(box("paso-1").left, box("paso-2").left)
        assertTrue(box("paso-2").left < box("paso-3").left, "③ en la columna derecha")
        (3..5).forEach { n ->
            assertEquals(box("paso-3").left, box("paso-${n + 1}").left)
            assertTrue(box("paso-$n").bottom < box("paso-${n + 1}").top, "${n + 1} debajo de $n")
        }
        // Guardar arriba a la derecha (con "Guardar y otro"); la barra de abajo no sale en la computadora.
        assertTrue(has(hasText("Guardar") and hasClickAction())); assertTrue(has(hasText("Guardar y otro") and hasClickAction()))
        waitText("Obligatorio: nombre y precio")
        assertFalse(has(hasText("Guardar producto")))
        waitText("Por unidad · cambia a \"por libra\" si eliges Por peso")
        assertFalse(hasTag("bloque-peso")); assertFalse(hasTag("bloque-funda"))
        assertTrue(hasTag("bloque-existencias"), "Controlar existencias viene encendido")
        // Controlar existencias: al apagarlo sale el aviso y se esconden las casillas; al encenderlo vuelven.
        onNodeWithTag("controlar-existencias").assertIsOn()
        assertTrue(has(hasText("Encendido"))); assertFalse(hasTag("existencias-apagado"))
        tap("controlar-existencias")
        onNodeWithTag("controlar-existencias").assertIsOff()
        waitTag("existencias-apagado"); waitText("Apagado")
        assertFalse(hasTag("bloque-existencias"))
        tap("controlar-existencias")
        onNodeWithTag("controlar-existencias").assertIsOn()
        waitTag("bloque-existencias"); assertFalse(hasTag("existencias-apagado"))
        // Lo plegado: la oferta y la descripción.
        assertFalse(hasTag("oferta-precio")); waitText("Agregar")
        onAllNodes(hasSetTextAction() and hasText("Nombre del producto", substring = true)).onFirst().performTextInput("Longaniza")
        // Por peso: "Sale solo con "Por peso"", la vendo / la compro por, su número de báscula y lo que cabe en la etiqueta.
        tap("vende-peso")
        waitTag("bloque-peso")
        waitText("Sale solo con \"Por peso\"")
        waitTag("vendo-por"); waitTag("compro-por"); waitTag("numero-bascula")
        waitText("Precio por libra")
        waitText("Por libra · lo cambias en el paso 3")
        waitText("9 de 24 letras caben en la etiqueta")
        // "Mostrar en Pesables" es una fila de encender y apagar, y viene encendida.
        onNodeWithTag("mostrar-pesables").assertIsOn()
        onNodeWithTag("vende-peso").assertIsSelected()
        // Kilo: el costo se escribe por kilo y sale lo que cuesta la libra.
        onNodeWithTag("compro-por").performClick(); settle()
        onAllNodes(hasText("Kilo") and hasClickAction()).onFirst().performClick(); settle()
        waitText("Me cuesta el kilo")
        onNodeWithTag("costo-compra").performTextInput("420")
        settle()
        waitText("RD$190.51 la libra")
        // Volver a Por unidad: se va lo de la báscula y el número.
        tap("vende-unidad")
        assertFalse(hasTag("bloque-peso"))
        waitText("Lo cuentas por")
        // Por funda o caja: las presentaciones. "Por medida" (metro, galón) no es de un súper (tabla de qué ve cada tipo):
        // no sale aquí; sale en una ferretería (ver FichaProductoShots.porMedidaEnFerreteria).
        tap("vende-funda")
        waitTag("bloque-funda")
        waitText("Sale solo con \"Por funda o caja\"")
        assertFalse(hasTag("vende-medida"), "un súper no vende por medida")
        // Servicio: sin tarjetas, sin existencias; sale "Precio y costo al vender".
        onAllNodes(hasText("Servicio") and hasClickAction()).onFirst().performClick(); settle()
        waitTag("precio-al-vender-switch")
        assertFalse(hasTag("vende-unidad")); assertFalse(hasTag("bloque-existencias")); assertFalse(has(hasText("Existencias")))
        d.g.repo.close()
    }

    /** "Por medida" (metro, galón) es de la ferretería (tabla de qué ve cada tipo): ahí sí sale, con "Precio por galón". */
    @Test
    fun porMedidaEnFerreteria() = runDesktopComposeUiTest(1280, 1400) {
        val d = graph("ficha-medida")
        runBlocking { d.g.repo.updateSettings { it.copy(businessType = BusinessType.HARDWARE.name) } }
        start(d.g) { it.open(Screen.ProductForm()) }
        waitTag("vende-medida")
        tap("vende-medida")
        waitText("Precio por galón")
        waitText("Lo mides por")
        d.g.repo.close()
    }

    /** Al editar, lo que ya tiene algo sale abierto: la oferta, las fundas y la descripción. */
    @Test
    fun alEditarLoQueTieneDatosSaleAbierto() = runDesktopComposeUiTest(1280, 1400) {
        val d = graph("ficha-editar")
        start(d.g) { it.open(Screen.ProductForm(d.menta)) }
        waitTag("vende-funda")
        onNodeWithTag("vende-funda").assertIsSelected()
        waitTag("bloque-funda")
        waitTag("oferta-precio")
        waitText("Menta de eucalipto")
        waitText("1000 unidades · Ajustar")
        // La chuleta: Por peso, con "Te sale a" y la báscula.
        d.g.repo.close()
    }

    @Test
    fun laChuletaSaleComoEnLaMaqueta() = runDesktopComposeUiTest(1280, 1400) {
        val d = graph("ficha-chuleta")
        start(d.g) { it.open(Screen.ProductForm(d.chuleta)) }
        waitTag("vende-peso")
        onNodeWithTag("vende-peso").assertIsSelected()
        waitTag("bloque-peso")
        waitText("Me cuesta el kilo")
        waitText("RD$149.69 la libra")
        waitText("Ganas RD$45.31 por libra (30 %)")
        waitText("Precio por libra *")
        d.g.repo.close()
    }

    /** Guardar con una oferta mal puesta (más cara que el precio) y la fila plegada: se abre sola y no guarda. */
    @Test
    fun unErrorEnLaOfertaLaAbre() = runDesktopComposeUiTest(1280, 1400) {
        val d = graph("ficha-error")
        start(d.g) { it.open(Screen.ProductForm(d.aceite)) }
        waitTag("oferta-abrir")
        tap("oferta-abrir")
        waitTag("rebaja-oferta")
        tap("rebaja-oferta")
        waitTag("oferta-precio")
        onNodeWithTag("oferta-precio").performTextInput("300")
        settle()
        tap("oferta-abrir")
        assertFalse(hasTag("oferta-precio"))
        // En la computadora, Guardar está arriba a la derecha.
        onAllNodes(hasText("Guardar") and hasClickAction()).onFirst().performClick()
        settle()
        waitTag("oferta-precio")
        waitText("Debe ser menor que el precio normal")
        assertEquals(0L, d.g.p(d.aceite).offerPrice)
        d.g.repo.close()
    }

    /** En el celular: una sola columna en el orden ① → ⑥ y los botones abajo, como antes. */
    @Test
    fun enElCelularUnaColumnaYLosBotonesAbajo() = runDesktopComposeUiTest(412, 1000) {
        val d = graph("ficha-celular")
        start(d.g) { it.open(Screen.ProductForm()) }
        waitTag("paso-1")
        waitText("Guardar producto"); waitText("Guardar y otro")
        assertFalse(has(hasText("Obligatorio: nombre y precio")))
        // Arriba sigue el "Guardar" de texto.
        assertTrue(has(hasText("Guardar") and hasClickAction()))
        // Todos en la misma columna y uno debajo del otro (sin desplazar: la ficha entera está en el árbol).
        (1..5).forEach { n ->
            assertEquals(box("paso-1").left, box("paso-${n + 1}").left)
            assertTrue(box("paso-$n").bottom < box("paso-${n + 1}").top, "${n + 1} debajo de $n")
        }
        d.g.repo.close()
    }

    /**
     * El ITBIS: en un súper salen las tres tasas y "¿Cuál le toca?"; en una tienda de celulares solo la línea del 18 % con
     * "Cambiar ›" (al tocarla salen las tres). Un producto que ya no va al 18 % las muestra siempre, para verlo y corregirlo.
     */
    @Test
    fun lasTresTasasSoloDondeSeVendenAlimentos() = runDesktopComposeUiTest(412, 2600) {
        val d = graph("ficha-itbis")
        start(d.g) { it.open(Screen.ProductForm()) }
        waitTag("itbis-cual")
        waitText("Tasa reducida")
        assertFalse(hasTag("itbis-cambiar"))
        // Tienda de celulares: nuevo producto.
        runBlocking { d.g.repo.updateSettings { it.copy(businessType = BusinessType.PHONES.name) } }
        settle()
        waitTag("itbis-cambiar")
        assertFalse(has(hasText("Tasa reducida")))
        assertFalse(hasTag("itbis-cual"))
        waitText("Cambiar ›")
        tap("itbis-cambiar")
        waitText("Tasa reducida")
        waitTag("itbis-cual")
        d.g.repo.close()
    }

    @Test
    fun enCelularesUnProductoAl16MuestraLasTasas() = runDesktopComposeUiTest(412, 2600) {
        val d = graph("ficha-itbis-16")
        runBlocking { d.g.repo.updateSettings { it.copy(businessType = BusinessType.PHONES.name) } }
        start(d.g) { it.open(Screen.ProductForm(d.aceite)) }
        waitText("Tasa reducida")
        waitTag("itbis-cual")
        d.g.repo.close()
    }

    // ---------------- Capturas ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            val img = sc.render(t)
            dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        }
    }

    private fun app(g: AppGraph, name: String, w: Int, h: Int, setup: (AppState) -> Unit) = scene(name, w, h) {
        App(g) { a -> a.repo.currentUser.value = admin(g); a.selectTab(Screen.Catalog); setup(a) }
    }

    /** Las capturas (con -Dscreenshots); sin carpeta igual se pinta, para ver que nada se rompe. Altas: se ve toda la ficha. */
    @Test
    fun capturas() {
        val d = graph("ficha-shots")
        val g = d.g
        // Uno con "Controlar existencias" apagado: la fila en naranja y el aviso debajo.
        val funda = runBlocking { g.repo.saveProduct(ProductDraft(null, "Funda plástica", "", null, null, 50, 500, 0.0, 0.0, "und", true, false, null, "", taxRate = 18.0)) }
        try {
            for ((suffix, w) in listOf("celular" to 412, "pc" to 1280)) {
                val pc = suffix == "pc"
                app(g, "ficha-unidad-$suffix", w, if (pc) 1300 else 2900) { it.open(Screen.ProductForm(d.aceite)) }
                app(g, "ficha-peso-$suffix", w, if (pc) 1500 else 3600) { it.open(Screen.ProductForm(d.chuleta)) }
                app(g, "ficha-servicio-$suffix", w, if (pc) 1000 else 1900) { it.open(Screen.ProductForm(d.servicio)) }
                app(g, "ficha-funda-oferta-$suffix", w, if (pc) 2300 else 3900) { it.open(Screen.ProductForm(d.menta)) }
                app(g, "ficha-nueva-$suffix", w, if (pc) 1150 else 2600) { it.open(Screen.ProductForm()) }
            }
            // En una pantalla grande la ficha no se estira: queda al centro, con las dos columnas de unos 540 dp.
            app(g, "ficha-apagado-pc", 1280, 1100) { it.open(Screen.ProductForm(funda)) }
            app(g, "ficha-nueva-pc-ancha", 1600, 1000) { it.open(Screen.ProductForm()) }
            // En oscuro: los campos, las rayas y los encendidos también se ven.
            runBlocking { g.repo.updateSettings { it.copy(themeMode = com.vitrinapos.ui.theme.ThemeModes.DARK) } }
            app(g, "ficha-unidad-pc-oscuro", 1280, 1300) { it.open(Screen.ProductForm(d.aceite)) }
            app(g, "ficha-peso-pc-oscuro", 1280, 1500) { it.open(Screen.ProductForm(d.chuleta)) }
            app(g, "ficha-apagado-pc-oscuro", 1280, 1100) { it.open(Screen.ProductForm(funda)) }
            app(g, "ficha-nueva-pc-oscuro", 1280, 1150) { it.open(Screen.ProductForm()) }
            app(g, "ficha-nueva-celular-oscuro", 412, 2600) { it.open(Screen.ProductForm()) }
            // En una tienda de celulares: sin las tres tasas, solo el 18 % con "Cambiar ›".
            runBlocking { g.repo.updateSettings { it.copy(businessType = BusinessType.PHONES.name) } }
            app(g, "ficha-nueva-celular-oscuro-celulares", 412, 2600) { it.open(Screen.ProductForm()) }
        } finally { g.repo.close() }
    }
}
