package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.ScaleLink
import com.vitrinapos.data.ScaleMode
import com.vitrinapos.data.ScaleOutput
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.ui.screens.ScaleJob
import com.vitrinapos.ui.screens.ScaleSendPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Lo último de "Enviar a la báscula": "+ Nuevo producto para la báscula" (la ficha ya viene por peso con el siguiente
 * número), tocar una fila abre el producto y la casilla lo marca, "¿Enviarlo a la báscula ahora?" al guardar (solo ese
 * producto), "Actualizar en la báscula" (solo lo marcado, que abre con lo que cambió), "Reemplazar todo en la báscula" con
 * su aviso y, sin IP, el aviso de los desmarcados. Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class BasculaFinalTest {
    /** Una báscula de mentira: guarda lo que le llega, cómo ([ScaleMode]) y las teclas. */
    class FakeLink : ScaleLink {
        val got = mutableListOf<List<ScaleItem>>()
        val modes = mutableListOf<ScaleMode>()
        val keys = mutableListOf<List<Int>?>()
        override val title = "Prueba"
        override suspend fun send(items: List<ScaleItem>, prefix: String, mode: ScaleMode, hotkeys: List<ScaleItem>?, progress: (Int, Int) -> Unit): ScaleOutput {
            got += items; modes += mode; keys += hotkeys?.map { it.code }; progress(items.size, items.size); return ScaleOutput.Sent(items.size)
        }
    }

    @AfterTest
    fun clean() = ScaleSendPreview.reset()

    private fun ComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    /** Guardar escribe en la base (en otro hilo): espera de verdad hasta que se cumpla. */
    private fun ComposeUiTest.until(what: () -> Boolean) {
        repeat(80) { if (what()) return; mainClock.advanceTimeBy(250); Thread.sleep(25) }
    }

    private fun ComposeUiTest.openScaleSend(g: AppGraph): () -> AppState {
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend); app = a
            }
        }
        settle()
        return { app!! }
    }

    private fun id(g: AppGraph, name: String) = g.repo.db.productQueries.selectActive().executeAsList().first { it.name == name }.id

    /**
     * "+ Nuevo producto": por peso, con el número 19; al guardar vuelve a la lista (Nuevo y marcado) y pregunta; "Enviar
     * ahora" manda solo ese, con "Actualizar" (no borra nada) y con las teclas (es nuevo para la báscula).
     */
    @Test
    fun nuevoProductoParaLaBasculaYEnviarAhora() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-final-nuevo")
        BasculaEnvioShots.withIp(s.g)
        val fake = FakeLink()
        val app = openScaleSend(s.g)
        // Con la IP se marcan solos los que cambiaron: 4 con otro precio y 2 nuevos.
        onNodeWithText("Actualizar en la báscula (6)").assertExists()
        onNodeWithText("Nuevo producto para la báscula").performClick()
        settle()
        assertEquals(Screen.ProductForm(weighed = true), app().current)
        // Ya viene por peso, con el siguiente número libre y lo que dice ahora la ficha.
        onNodeWithText("00019").assertExists()
        onNodeWithText("Número en la báscula (PLU y tecla)").assertExists()
        onNodeWithText("Al guardar, envíalo a la báscula desde Inventario → Báscula.").assertExists()
        onNodeWithText("Nombre del producto *").performTextInput("Chicharrón")
        onNodeWithText("Precio de venta por libra *").performTextInput("320")
        settle()
        onNodeWithText("Guardar").performClick()
        until { app().scaleAsk != null }
        settle()
        // De vuelta en la báscula: el nuevo está en la lista, marcado, y sale la pregunta.
        assertEquals(Screen.ScaleSend, app().current)
        val nuevo = id(s.g, "Chicharrón")
        val p = s.g.repo.db.productQueries.selectActive().executeAsList().first { it.id == nuevo }
        assertEquals("lb", p.unit); assertEquals("00019", p.scaleCode)
        assertEquals(nuevo, app().scaleAsk?.productId)
        onNodeWithText("¿Enviarlo a la báscula ahora?").assertExists()
        onNodeWithText("Se envía solo este producto. Lo demás de la báscula se queda igual.").assertExists()
        onNodeWithText("Actualizar en la báscula (7)").assertExists()
        val rows = ScaleSend.rows(app().repo.products.value, app().repo.scaleSent.value.associateBy { it.productId })
        assertEquals(ScaleSend.Status.NEW, rows.first { it.product.id == nuevo }.status)
        // "Enviar ahora": solo ese, sin borrar nada, con las teclas de los 16 que ya están en la báscula más la suya.
        ScaleSendPreview.link = fake
        val before = s.g.repo.db.scaleSentQueries.all().executeAsList().size
        onNodeWithText("Enviar ahora").performClick()
        settle()
        assertEquals(1, fake.got.size)
        assertEquals(listOf(19), fake.got[0].map { it.code })
        assertEquals("Chicharrón", fake.got[0][0].name)
        assertEquals(ScaleMode.UPDATE, fake.modes[0])
        assertEquals(17, fake.keys[0]!!.size); assertTrue(19 in fake.keys[0]!!)
        onNodeWithText("Listo: ya está en la báscula", substring = true).assertExists()
        assertEquals(before + 1, s.g.repo.db.scaleSentQueries.all().executeAsList().size)
        onNodeWithText("Entendido").performClick()
        settle()
        assertNull(app().scaleAsk)
        // Producto nuevo: después de enviar, la pregunta de siempre de las etiquetas.
        assertEquals(nuevo, app().labelPrompt)
        app().labelPrompt = null
        settle()
        // Guardar sin cambiar nada de lo que imprime la báscula: no pregunta.
        app().open(Screen.ProductForm(id(s.g, "Salami Induveca")))
        settle()
        until { onAllNodesWithText("Nombre del producto *").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Guardar").performClick()
        until { app().current == Screen.ScaleSend }
        settle()
        assertEquals(Screen.ScaleSend, app().current)
        assertNull(app().scaleAsk)
        assertEquals(1, fake.got.size)
    }

    /**
     * "Actualizar en la báscula": la casilla marca o desmarca y se manda solo lo marcado, sin aviso (no borra nada); el
     * resto de la fila abre el producto; "Marcar todos" y "Desmarcar todos".
     */
    @Test
    fun actualizarSoloLoMarcadoYFilaAbreElProducto() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-final-fila")
        BasculaEnvioShots.withIp(s.g)
        val fake = FakeLink()
        val app = openScaleSend(s.g)
        onNodeWithText("Actualiza solo lo marcado; lo demás de la báscula se queda igual.").assertExists()
        // La primera fila es el queso (Precio cambió): la casilla lo desmarca y no abre el producto.
        onAllNodes(isToggleable())[0].performClick()
        settle()
        assertEquals(Screen.ScaleSend, app().current, "la casilla no abre el producto")
        onNodeWithText("Actualizar en la báscula (5)").assertExists()
        ScaleSendPreview.link = fake
        onNodeWithText("Actualizar en la báscula (5)").performClick()
        settle()
        onNodeWithText("Se borrarán de la báscula").assertDoesNotExist()
        assertEquals(1, fake.got.size)
        assertEquals(ScaleMode.UPDATE, fake.modes[0])
        assertEquals(setOf("Jamón picado", "Pechuga de pollo", "Queso crema", "Chuleta ahumada", "Longaniza"), fake.got[0].map { it.name }.toSet())
        assertEquals(18, fake.keys[0]!!.size, "van 2 nuevos: las teclas de los 18")
        onNodeWithText("Listo: la báscula ya tiene los cambios. Lo demás se quedó igual", substring = true).assertExists()
        onNodeWithText("Entendido").performClick()
        settle()
        // Queda marcado solo el queso, que no se mandó.
        onNodeWithText("Actualizar en la báscula (1)").assertExists()
        onNodeWithText("Marcar todos").performClick()
        settle()
        onNodeWithText("Actualizar en la báscula (18)").assertExists()
        onNodeWithText("Desmarcar todos").performClick()
        settle()
        onNodeWithText("Actualizar en la báscula (0)").assertExists()
        onNodeWithText("Salami Induveca").performClick()
        settle()
        assertEquals(Screen.ProductForm(id(s.g, "Salami Induveca")), app().current)
        app().back()
        settle()
        // Vuelve con lo que cambió marcado.
        onNodeWithText("Actualizar en la báscula (1)").assertExists()
        assertTrue(onAllNodesWithText("tecla 2", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** "Reemplazar todo en la báscula": antes dice qué se borra (lo que Vitrina sabe que tiene y ya no va) y manda todo. */
    @Test
    fun reemplazarTodoAvisaYMandaTodo() = runDesktopComposeUiTest(width = 1440, height = 1400) {
        val s = BasculaEnvioShots.sample("bascula-final-reemplazar")
        BasculaEnvioShots.withIp(s.g)
        runBlocking { s.g.repo.deleteProduct(id(s.g, "Tomate")) }
        val fake = FakeLink()
        openScaleSend(s.g)
        onNodeWithText(com.vitrinapos.ui.screens.REPLACE_HINT, substring = true).assertExists()
        onNodeWithText("Reemplazar todo en la báscula").performClick()
        settle()
        onNodeWithText("Se envían los 17 productos por peso de Vitrina y se borra de la báscula todo lo demás. Se borrará de la báscula: Tomate.").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        assertTrue(fake.got.isEmpty())
        onNodeWithText("Reemplazar todo en la báscula").performClick()
        settle()
        ScaleSendPreview.link = fake
        onNodeWithText("Sí, reemplazar todo").performClick()
        settle()
        assertEquals(ScaleMode.REPLACE, fake.modes.single())
        assertEquals(17, fake.got[0].size)
        assertNull(fake.keys[0])
        onNodeWithText("Listo: la báscula quedó igual a Vitrina", substring = true).assertExists()
        val sent = s.g.repo.db.scaleSentQueries.all().executeAsList()
        assertEquals(17, sent.size, "el tomate ya no está anotado como enviado")
        assertTrue(sent.none { it.name == "Tomate" })
        onNodeWithText("Entendido").performClick()
        settle()
        onNodeWithText("Actualizar en la báscula (0)").assertExists()
        onNodeWithText("Nada cambió desde el último envío. Marca los que quieras mandar otra vez.").assertExists()
    }

    /** En el celular: la fila abre el producto, la casilla marca y "Reemplazar todo" está en el menú ⋮. */
    @Test
    fun filaEnElCelular() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val s = BasculaEnvioShots.sample("bascula-final-celular")
        BasculaEnvioShots.withIp(s.g)
        val app = openScaleSend(s.g)
        onNodeWithText("Actualizar en la báscula (6)").assertExists()
        onAllNodes(isToggleable())[0].performClick()
        settle()
        assertEquals(Screen.ScaleSend, app().current)
        onNodeWithText("Actualizar en la báscula (5)").assertExists()
        onNodeWithContentDescription("Más").performClick()
        settle()
        onNodeWithText(com.vitrinapos.ui.screens.REPLACE_HINT).assertExists()
        onNodeWithText("Reemplazar todo en la báscula").performClick()
        settle()
        onNodeWithText("Sí, reemplazar todo").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        onNodeWithText("Salami Induveca").performClick()
        settle()
        assertEquals(Screen.ProductForm(id(s.g, "Salami Induveca")), app().current)
    }

    /** Sin IP, el archivo es para "Descargar PLU": abre con todo marcado y, con desmarcados, se avisa cuáles se borran. */
    @Test
    fun sinIpElArchivoAvisaLosDesmarcados() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-final-sin-ip")
        openScaleSend(s.g)
        onNodeWithText("archivo (18)", substring = true).assertExists()
        onAllNodes(isToggleable())[0].performClick()
        settle()
        onNodeWithText("archivo (17)", substring = true).performClick()
        settle()
        onNodeWithText("Se borrarán de la báscula").assertExists()
        onNodeWithText("Vas a enviar 17 de 18. El que no está marcado se borrará de la báscula: Queso de freir.").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        onNodeWithText("Reemplazar todo en la báscula").assertDoesNotExist()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = BasculaEnvioShots.sample("bascula-final-capturas")
        val g = s.g
        BasculaEnvioShots.withIp(g)
        BasculaEnvioShots.priceUp(g)
        val ids = g.repo.db.productQueries.selectActive().executeAsList().associate { it.name to it.id }
        data class Shot(val name: String, val w: Int, val h: Int, val prep: () -> Unit = {}, val act: (AppState) -> Unit)
        fun send(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }
        val offTwo = { ScaleSendPreview.toggled = setOf(ids.getValue("Cebolla"), ids.getValue("Ají morrón")); ScaleSendPreview.confirm = true }
        val dropTomate = { runBlocking { g.repo.deleteProduct(ids.getValue("Tomate")) }; ScaleSendPreview.replace = true }
        val noIp = { runBlocking { g.repo.updateSettings { it.copy(scaleIp = "") } }; Unit }
        // El orden importa: los últimos borran el tomate y quitan la IP.
        val shots = listOf(
            Shot("1-actualizar-pc", 1440, 1000, act = ::send),
            Shot("1-actualizar-pc-1024", 1024, 760, act = ::send),
            Shot("1-actualizar-celular", 412, 1500, act = ::send),
            Shot("2-menu-reemplazar-celular", 412, 900, prep = { ScaleSendPreview.menu = true }, act = ::send),
            Shot("3-ficha-nuevo-por-peso-pc", 1440, 2300, act = { a -> send(a); a.open(Screen.ProductForm(weighed = true)) }),
            Shot("4-enviarlo-ahora-pc", 1440, 1000, act = { a -> send(a); a.scaleAsk = AppState.ScaleAsk(ids.getValue("Queso de freir")) }),
            Shot("4-enviarlo-ahora-celular", 412, 900, act = { a -> send(a); a.scaleAsk = AppState.ScaleAsk(ids.getValue("Queso de freir")) }),
            Shot("5-enviando-celular", 412, 900, prep = { ScaleSendPreview.askJob = ScaleJob("Enviando Queso de freir…", 0, 1) }, act = { a -> a.selectTab(Screen.Catalog) }),
            Shot("6-reemplazar-pc", 1440, 1000, prep = dropTomate, act = ::send),
            Shot("6-reemplazar-celular", 412, 900, prep = { ScaleSendPreview.replace = true }, act = ::send),
            Shot("7-sin-ip-pc", 1440, 1000, prep = noIp, act = ::send),
            Shot("7-sin-ip-desmarcados-celular", 412, 900, prep = offTwo, act = ::send),
        )
        val only = System.getProperty("basculaenvio.solo")?.split(',')?.filter { it.isNotBlank() }
        for (sh in shots.filter { sh -> only == null || only.any { sh.name.startsWith(it) } }) {
            ScaleSendPreview.reset()
            sh.prep()
            val dens = if (sh.w < 600) 2f else 1.25f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    sh.act(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t); t += 50_000_000L; Thread.sleep(35) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        ScaleSendPreview.reset()
        g.repo.close()
    }

    /** Una báscula de mentira que no guarda [lost] (los devuelve como no guardados al comprobar). */
    class LosingLink(val lost: Set<Int>) : ScaleLink {
        override val title = "Prueba"
        override suspend fun send(items: List<ScaleItem>, prefix: String, mode: ScaleMode, hotkeys: List<ScaleItem>?, progress: (Int, Int) -> Unit): ScaleOutput =
            ScaleOutput.Sent(items.size, failed = items.filter { it.code in lost })
    }

    /**
     * Si al comprobar la báscula no tiene uno, no dice "Listo": "La báscula no guardó: …", ofrece "Reemplazar todo…" y no
     * lo anota (sigue marcado para enviar).
     */
    @Test
    fun siNoGuardoNoDiceListo() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-final-no-guardo")
        BasculaEnvioShots.withIp(s.g)
        openScaleSend(s.g)
        val queso = id(s.g, "Queso de freir")
        val before = s.g.repo.db.scaleSentQueries.byProduct(queso).executeAsOne().price
        ScaleSendPreview.link = LosingLink(setOf(1))
        onNodeWithText("Actualizar en la báscula (6)").performClick()
        settle()
        onNodeWithText("La báscula no guardó todo").assertExists()
        onNodeWithText("La báscula no guardó: Queso de freir (1). Los otros 5 sí quedaron. Usa \"Reemplazar todo en la báscula\".").assertExists()
        onNodeWithText("Listo", substring = false).assertDoesNotExist()
        assertEquals(before, s.g.repo.db.scaleSentQueries.byProduct(queso).executeAsOne().price, "el queso no se anota")
        onNodeWithText("Reemplazar todo…").performClick()
        settle()
        onNodeWithText("Sí, reemplazar todo").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        onNodeWithText("Actualizar en la báscula (1)").assertExists()
    }

    /**
     * "Traer de la báscula" con uno del mismo nombre que otro de Vitrina con otro número: "¿Es el mismo producto?". Hasta
     * contestar no se puede traer; "Sí, unir" toma el número de la báscula en vez de crear otro.
     */
    @Test
    fun traerPreguntaSiEsElMismo() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-final-mismo")
        ScaleSendPreview.importFile = BasculaEnvioShots.twinFile()
        openScaleSend(s.g)
        onNodeWithText("¿Es el mismo producto?").assertExists()
        onNodeWithText("Contesta la pregunta").assertExists()
        onNodeWithText("Sí, unir").performClick()
        settle()
        onNodeWithText("¿Es el mismo producto?").assertDoesNotExist()
        onNodeWithText("Se une con \"Queso amarillo\" de Vitrina (número 4 → 21)").assertExists()
        onNodeWithText("Actualizar 1").performClick()
        until { s.g.repo.db.productQueries.selectActive().executeAsList().first { it.name == "Queso amarillo" }.scaleCode == "00021" }
        val ps = s.g.repo.db.productQueries.selectActive().executeAsList()
        assertEquals("00021", ps.first { it.name == "Queso amarillo" }.scaleCode)
        assertEquals(1, ps.count { it.name.equals("Queso amarillo", ignoreCase = true) }, "no se duplicó")
    }
}
