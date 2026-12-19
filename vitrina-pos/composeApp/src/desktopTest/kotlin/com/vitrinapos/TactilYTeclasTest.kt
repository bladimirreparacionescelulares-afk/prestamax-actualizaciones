package com.vitrinapos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.SignatureDialog
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.TouchScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pantalla táctil de la computadora (el toque llega como mouse: arrastrar desliza las listas y el menú, un toque corto sigue
 * siendo un toque, la firma sigue dibujando) y las teclas de las ventanas (Enter guarda, Esc cancela, Shift+Enter baja de
 * línea en una nota; Enter no guarda la ficha del producto ni confirma lo que borra).
 */
@OptIn(ExperimentalTestApi::class)
class TactilYTeclasTest {
    @AfterTest fun off() { TouchScroll.enabled = false }

    // ---------------- Pantalla táctil ----------------

    @Test
    fun arrastrarDeslizaYUnToqueCortoSigueSiendoToque() = runDesktopComposeUiTest(400, 400) {
        mainClock.autoAdvance = false
        TouchScroll.enabled = true
        var clicks = 0
        val state = androidx.compose.foundation.ScrollState(0)
        setContent {
            VitrinaTheme(false) {
                Column(Modifier.size(300.dp, 300.dp).touchVerticalScroll(state).testTag("lista")) {
                    repeat(40) { i -> Text("Fila $i", Modifier.fillMaxWidth().height(40.dp).clickable { clicks++ }.testTag("fila-$i")) }
                }
            }
        }
        mainClock.advanceTimeBy(100)
        // Un toque con un temblor pequeño (menos de la tolerancia) sigue tocando y no mueve la lista.
        onNodeWithTag("fila-2").performMouseInput { moveTo(center); press(); moveBy(Offset(0f, 4f)); release() }
        mainClock.advanceTimeBy(100)
        assertEquals(1, clicks)
        assertEquals(0, state.value)
        // Arrastrar mueve la lista (con impulso al soltar) y no toca la fila donde empezó.
        onNodeWithTag("lista").performMouseInput { moveTo(Offset(100f, 250f)); press(); moveBy(Offset(0f, -10f)); moveBy(Offset(0f, -60f)); moveBy(Offset(0f, -60f)); release() }
        repeat(10) { mainClock.advanceTimeBy(300) }
        assertTrue(state.value > 50, "se deslizó: ${state.value}")
        assertEquals(1, clicks, "arrastrar no toca la fila")
        // Y después, un toque sigue tocando.
        repeat(10) { mainClock.advanceTimeBy(300) }
        onNodeWithTag("fila-9").performMouseInput { click() }
        mainClock.advanceTimeBy(100)
        assertEquals(2, clicks)
    }

    @Test
    fun apagadoSoloConLaRueda() = runDesktopComposeUiTest(400, 400) {
        mainClock.autoAdvance = false
        TouchScroll.enabled = false
        val state = androidx.compose.foundation.ScrollState(0)
        setContent {
            VitrinaTheme(false) {
                Column(Modifier.size(300.dp, 300.dp).touchVerticalScroll(state).testTag("lista")) { repeat(40) { i -> Text("Fila $i", Modifier.height(40.dp)) } }
            }
        }
        mainClock.advanceTimeBy(100)
        onNodeWithTag("lista").performMouseInput { moveTo(Offset(100f, 250f)); press(); moveBy(Offset(0f, -130f)); release() }
        mainClock.advanceTimeBy(100)
        assertEquals(0, state.value, "con No, arrastrar con el mouse no mueve la lista")
    }

    @Test
    fun filaDeChipsDentroDeUnaListaYElDedo() = runDesktopComposeUiTest(400, 400) {
        mainClock.autoAdvance = false
        TouchScroll.enabled = true
        val outer = androidx.compose.foundation.ScrollState(0)
        val chips = androidx.compose.foundation.ScrollState(0)
        var lazy: androidx.compose.foundation.lazy.LazyListState? = null
        setContent {
            VitrinaTheme(false) {
                Row {
                    Column(Modifier.size(200.dp, 300.dp).touchVerticalScroll(outer).testTag("lista")) {
                        Row(Modifier.fillMaxWidth().touchHorizontalScroll(chips).testTag("chips")) { repeat(20) { i -> Text("Chip $i", Modifier.width(60.dp).height(40.dp)) } }
                        repeat(40) { i -> Text("Fila $i", Modifier.height(40.dp)) }
                    }
                    val st = rememberLazyListState().also { lazy = it }
                    TouchLazyColumn(Modifier.size(150.dp, 300.dp).testTag("perezosa"), state = st) { items(60) { i -> Text("Item $i", Modifier.height(40.dp)) } }
                }
            }
        }
        mainClock.advanceTimeBy(100)
        // De lado sobre los chips: se mueven los chips, la lista no.
        onNodeWithTag("chips").performMouseInput { moveTo(Offset(180f, 20f)); press(); moveBy(Offset(-10f, 0f)); moveBy(Offset(-80f, 2f)); release() }
        mainClock.advanceTimeBy(100)
        assertTrue(chips.value > 40, "los chips se deslizaron: ${chips.value}")
        assertEquals(0, outer.value)
        // Hacia arriba sobre los chips: se mueve la lista.
        onNodeWithTag("chips").performMouseInput { moveTo(Offset(100f, 20f)); press(); moveBy(Offset(0f, 10f)); moveBy(Offset(0f, 80f)); release() }
        mainClock.advanceTimeBy(100)
        assertEquals(0, outer.value, "abajo del todo arriba: no hay para dónde")
        onNodeWithTag("lista").performMouseInput { moveTo(Offset(100f, 250f)); press(); moveBy(Offset(0f, -10f)); moveBy(Offset(0f, -100f)); release() }
        mainClock.advanceTimeBy(100)
        assertTrue(outer.value > 50, "la lista se deslizó: ${outer.value}")
        // La LazyColumn con el mouse (táctil de la computadora) y con el dedo (toque de verdad).
        onNodeWithTag("perezosa").performMouseInput { moveTo(Offset(50f, 250f)); press(); moveBy(Offset(0f, -10f)); moveBy(Offset(0f, -150f)); release() }
        mainClock.advanceTimeBy(100)
        val afterMouse = lazy!!.firstVisibleItemIndex
        assertTrue(afterMouse >= 2, "la lista perezosa se deslizó con el mouse: $afterMouse")
        onNodeWithTag("perezosa").performTouchInput { swipeUp() }
        mainClock.advanceTimeBy(1_000)
        assertTrue(lazy!!.firstVisibleItemIndex > afterMouse, "y con el dedo: ${lazy!!.firstVisibleItemIndex}")
    }

    @Test
    fun seleccionarTextoYFirmarNoDeslizan() = runDesktopComposeUiTest(800, 700) {
        mainClock.autoAdvance = false
        TouchScroll.enabled = true
        val state = androidx.compose.foundation.ScrollState(0)
        var saved: String? = null
        var sign by mutableStateOf(false)
        setContent {
            VitrinaTheme(false) {
                var t by remember { mutableStateOf("Texto largo para seleccionar con el mouse dentro del campo") }
                Column(Modifier.size(400.dp, 300.dp).touchVerticalScroll(state).testTag("lista")) {
                    TextInput(t, { t = it }, "Nota", Modifier.fillMaxWidth().testTag("campo"))
                    repeat(40) { i -> Text("Fila $i", Modifier.height(40.dp)) }
                }
                if (sign) SignatureDialog("Firma del cliente", "Firme aquí", landscape = false, onSave = { saved = it; sign = false }, onDismiss = { sign = false })
            }
        }
        mainClock.advanceTimeBy(100)
        // Arrastrar dentro del campo selecciona (es del campo): la lista no se mueve.
        onNodeWithTag("campo").performMouseInput { moveTo(Offset(40f, 30f)); press(); moveBy(Offset(10f, -10f)); moveBy(Offset(120f, -60f)); release() }
        mainClock.advanceTimeBy(100)
        assertEquals(0, state.value, "el campo se quedó con el arrastre")
        // La firma: el trazo dibuja (no desliza nada) y se puede guardar.
        sign = true
        mainClock.advanceTimeBy(200)
        val pad = onNode(hasText("Firme sobre la línea"))
        pad.performMouseInput { moveTo(Offset(-200f, -60f)); press(); repeat(10) { moveBy(Offset(30f, if (it % 2 == 0) 12f else -12f)) }; release() }
        mainClock.advanceTimeBy(200)
        onNode(hasText("✓ Listo, guardar la firma") and hasClickAction()).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        mainClock.advanceTimeBy(200)
        assertTrue(!saved.isNullOrBlank(), "la firma se guardó")
    }

    @Test
    fun menuLateralYProductosDeVenderSeDeslizanConElDedo() {
        val g = graph("tactil") { r ->
            repeat(60) { i -> r.saveProduct(ProductDraft(null, "Producto de prueba ${i + 1}", "77${1000 + i}", null, null, 5_000, 10_000, 50.0, 0.0, "und", true, true, null, "")) }
            r.updateSettings { it.copy(touchMode = TouchScroll.MODE_ON) }
        }
        app(g, 1280, 560, { it.selectTab(Screen.Pos) }) { st ->
            assertTrue(TouchScroll.enabled, "Pantalla táctil: Sí")
            // El menú de la izquierda: arrastrar hacia arriba con el dedo lo desliza.
            val menu = onNodeWithTag("menu-lateral")
            assertEquals(0f, menu.scroll())
            menu.performMouseInput { moveTo(Offset(100f, height - 30f)); press(); moveBy(Offset(0f, -12f)); repeat(4) { moveBy(Offset(0f, -50f)) }; release() }
            settle()
            assertTrue(menu.scroll() > 100f, "el menú se deslizó: ${menu.scroll()}")
            // Los productos de Vender también.
            val grid = onNodeWithTag("vender-productos")
            grid.performMouseInput { moveTo(Offset(300f, height - 40f)); press(); moveBy(Offset(0f, -12f)); repeat(5) { moveBy(Offset(0f, -50f)) }; release() }
            settle()
            assertTrue(grid.scroll() > 100f, "los productos se deslizaron: ${grid.scroll()}")
            assertTrue(st.cart.isEmpty(), "deslizar no agrega productos al carrito")
            // De vuelta hacia abajo con el dedo, y un toque corto en "Clientes" sigue abriendo.
            menu.performMouseInput { moveTo(Offset(100f, 40f)); press(); moveBy(Offset(0f, 12f)); repeat(6) { moveBy(Offset(0f, 50f)) }; release() }
            settle()
            assertTrue(menu.scroll() < 50f, "el menú volvió arriba: ${menu.scroll()}")
            val cl = onNode(hasText("Clientes") and hasClickAction())
            cl.performMouseInput { click() }
            settle()
            assertEquals(Screen.Clients, st.current)
        }
        g.repo.close()
    }

    @Test
    fun enMasSeEligePantallaTactil() {
        val g = graph("tactil-mas") { }
        app(g, 1280, 2400, { it.selectTab(Screen.More) }) {
            waitFor { has("Pantalla táctil (deslizar con el dedo)") }
            assertTrue(!TouchScroll.enabled, "Automático en una computadora sin pantalla táctil: apagado")
            onNodeWithText("No se ve pantalla táctil", substring = true).assertExists()
            onNode(hasTestTag("tactil-ON")).tap()
            waitFor { g.repo.settings.value.touchMode == TouchScroll.MODE_ON }
            settle()
            assertTrue(TouchScroll.enabled, "Sí lo enciende")
            onNodeWithText("Arrastra con el dedo", substring = true).assertExists()
            System.getProperty("screenshots")?.let { java.io.File(it).also { d -> d.mkdirs() } }?.let { d ->
                val img = org.jetbrains.skia.Image.makeFromBitmap(captureToImage().asSkiaBitmap())
                java.io.File(d, "tactil-mas-pc.png").writeBytes(img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            }
            onNode(hasTestTag("tactil-OFF")).tap()
            waitFor { g.repo.settings.value.touchMode == TouchScroll.MODE_OFF }
            settle()
            assertTrue(!TouchScroll.enabled)
        }
        g.repo.close()
    }

    // ---------------- Teclas en las ventanas ----------------

    @Test
    fun enterGuardaYShiftEnterBajaDeLinea() = runDesktopComposeUiTest(500, 500) {
        mainClock.autoAdvance = false
        var saved = ""
        setContent {
            VitrinaTheme(false) {
                var open by remember { mutableStateOf(true) }
                var t by remember { mutableStateOf("") }
                if (open) AppAlertDialog(
                    onDismissRequest = { open = false; saved = "esc" },
                    confirmButton = { EnterTextButton(onClick = { saved = t; open = false }, enabled = t.isNotBlank()) { Text("Guardar") } },
                    text = { TextInput(t, { t = it }, "Nota", singleLine = false, minLines = 3) },
                )
            }
        }
        mainClock.advanceTimeBy(200)
        val f = onNode(hasSetTextAction())
        // Vacía: Enter no guarda (el botón está apagado) ni baja de línea.
        f.performKeyInput { pressKey(Key.Enter) }
        mainClock.advanceTimeBy(200)
        assertEquals("", saved)
        f.performTextInput("hola")
        mainClock.advanceTimeBy(200)
        f.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        mainClock.advanceTimeBy(200)
        f.performTextInput("mundo")
        mainClock.advanceTimeBy(200)
        f.performKeyInput { pressKey(Key.Enter) }
        mainClock.advanceTimeBy(200)
        assertEquals("hola\nmundo", saved)
    }

    @Test
    fun entradaDeCajaConEnterYEscCancela() {
        val g = graph("caja-enter") { r -> r.openCashSession(100_000) }
        app(g, 1280, 860, { it.open(Screen.Cash) }) {
            val session = g.repo.db.cashSessionQueries.selectOpen(g.repo.deviceId).executeAsOne()
            fun moves() = g.repo.db.cashSessionQueries.movesBySession(session.id).executeAsList()
            // Esc cierra sin guardar.
            onNode(hasText("Entrada") and hasClickAction()).tap(); settle()
            field("Monto").performTextInput("250"); settle()
            onNodeWithText("Entrada de efectivo").performKeyInput { pressKey(Key.Escape) }; settle()
            assertTrue(!has("Entrada de efectivo"), "Esc cerró la ventana")
            assertEquals(0, moves().size)
            // Enter guarda (con lo mismo que pide el botón: monto y motivo).
            onNode(hasText("Entrada") and hasClickAction()).tap(); settle()
            field("Monto").performTextInput("250"); settle()
            field("Motivo").performKeyInput { pressKey(Key.Enter) }; settle()
            assertTrue(has("Entrada de efectivo"), "sin motivo no guarda")
            field("Motivo").performTextInput("Cambio para la caja"); settle()
            field("Motivo").performKeyInput { pressKey(Key.Enter) }
            waitFor { moves().size == 1 }
            assertEquals(25_000, moves().single().amount)
            waitFor { !has("Entrada de efectivo") }
        }
        g.repo.close()
    }

    @Test
    fun notaYAbonoDelTallerConEnter() {
        val g = graph("taller-enter") { }
        val id = runBlocking { g.repo.saveRepair(RepairDraft(clientName = "Juan Pérez", brand = "Apple", model = "iPhone 12", problem = "Batería", estimate = 230_000)) }
        app(g, 1280, 860, { it.open(Screen.RepairDetail(id)) }) {
            waitFor { has("Agregar nota", substring = true) || runCatching { onNode(hasTestTag("agregar-nota")).fetchSemanticsNode() }.isSuccess }
            onNode(hasTestTag("agregar-nota")).tap(); settle()
            field("Nota de").performTextInput("Dejó el cargador"); settle()
            field("Nota de").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }; settle()
            field("Nota de").performTextInput("y la funda"); settle()
            field("Nota de").performKeyInput { pressKey(Key.Enter) }
            waitFor { runBlocking { g.repo.repairById(id) }!!.notes == "Dejó el cargador\ny la funda" }
            // + Abono: el monto y Enter lo registra (efectivo, sin pedir caja en este negocio).
            onNode(hasTestTag("agregar-abono")).tap(); settle()
            field("Monto del abono").performTextInput("500"); settle()
            field("Monto del abono").performKeyInput { pressKey(Key.Enter) }
            waitFor { runBlocking { g.repo.repairById(id) }!!.deposit == 50_000L }
        }
        g.repo.close()
    }

    @Test
    fun enterNoGuardaLaFichaDelProductoNiConfirmaBorrar() {
        val g = graph("ficha-enter") { r ->
            r.saveProduct(ProductDraft(null, "Arroz La Garza 5 lb", "7460001", null, null, 15_000, 19_500, 10.0, 0.0, "und", true, true, null, ""))
        }
        fun count() = g.repo.db.productQueries.selectActive().executeAsList().size
        app(g, 1280, 860, { it.open(Screen.ProductForm()) }) { st ->
            waitFor { runCatching { field("Nombre").fetchSemanticsNode() }.isSuccess }
            field("Nombre").performTextInput("Habichuelas rojas 1 lb"); settle()
            field("Nombre").performKeyInput { pressKey(Key.Enter) }; settle()
            assertEquals(1, count(), "Enter en la ficha no guarda")
            assertTrue(st.current is Screen.ProductForm, "sigue en la ficha")
        }
        val pid = g.repo.db.productQueries.selectActive().executeAsList().single().id
        app(g, 1280, 860, { it.open(Screen.ProductForm(pid)) }) { st ->
            waitFor { runCatching { onNode(hasText("Eliminar") or androidx.compose.ui.test.hasContentDescription("Eliminar")).fetchSemanticsNode() }.isSuccess }
            onNode(androidx.compose.ui.test.hasContentDescription("Eliminar") and hasClickAction()).tap(); settle()
            assertTrue(has("Eliminar producto"))
            // Enter no borra: hay que tocar "Eliminar".
            onNodeWithText("Eliminar producto").performKeyInput { pressKey(Key.Enter) }; settle()
            assertTrue(has("Eliminar producto"), "la pregunta sigue abierta")
            assertEquals(1, count())
            // Esc cancela.
            onNodeWithText("Eliminar producto").performKeyInput { pressKey(Key.Escape) }; settle()
            assertTrue(!has("Eliminar producto"))
            assertEquals(1, count())
            assertTrue(st.current is Screen.ProductForm)
        }
        g.repo.close()
    }

    /**
     * Toda lista nueva se desliza con el dedo en la computadora y toda ventana nueva tiene Enter/Esc: se usan
     * touchVerticalScroll / touchHorizontalScroll / TouchLazyColumn / TouchLazyRow / TouchLazyVerticalGrid y AppAlertDialog
     * (con EnterButton o EnterTextButton en el botón principal si Enter debe guardar).
     */
    @Test
    fun listasYVentanasUsanLasDeVitrina() {
        val src = java.io.File("src/commonMain/kotlin")
        assertTrue(src.isDirectory, "se corre desde composeApp")
        // Por cobrar la está cambiando otra tarea: se pasa a las de Vitrina al juntar los cambios.
        val pending = setOf("CreditScreens.kt")
        val raw = Regex("""\.verticalScroll\(|\.horizontalScroll\(|(?<![\w.])(LazyColumn|LazyRow|LazyVerticalGrid)\s*[({]|(?<![\w.])AlertDialog\(|material3\.AlertDialog\(""")
        val bad = src.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in setOf("TouchScroll.kt", "DialogKeys.kt") && it.name !in pending }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (!l.trimStart().startsWith("import ") && !l.trimStart().startsWith("//") && !l.trimStart().startsWith("*") && raw.containsMatchIn(l)) "${f.name}:${i + 1}: ${l.trim()}" else null } }
            .toList()
        assertTrue(bad.isEmpty(), "Usa las de Vitrina (deslizar con el dedo / Enter y Esc):\n" + bad.joinToString("\n"))
    }

    // ---------------- Ayudas ----------------

    private fun graph(name: String, seed: suspend (com.vitrinapos.data.Repository) -> Unit): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            seed(r)
        }
        return g
    }

    private fun SemanticsNodeInteraction.scroll(): Float =
        fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(hasSetTextAction() and hasText(label, substring = true))

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa en la computadora ([w] x [h]) con [setup] y luego [block]. */
    private fun app(g: AppGraph, w: Int, h: Int, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        var state: AppState? = null
        SkikoComposeUiTest(w, h, EmptyCoroutineContext, Density(1f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
