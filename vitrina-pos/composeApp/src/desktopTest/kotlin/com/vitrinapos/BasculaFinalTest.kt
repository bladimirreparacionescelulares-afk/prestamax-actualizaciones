package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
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
 * número), tocar una fila abre el producto y la casilla lo marca, "¿Enviarlo a la báscula ahora?" al guardar, la lista
 * que siempre abre con todo marcado y el aviso de los desmarcados. Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class BasculaFinalTest {
    /** Una báscula de mentira: guarda lo que le llega. */
    class FakeLink : ScaleLink {
        val got = mutableListOf<List<ScaleItem>>()
        override val title = "Prueba"
        override suspend fun send(items: List<ScaleItem>, prefix: String, progress: (Int, Int) -> Unit): ScaleOutput {
            got += items; progress(items.size, items.size); return ScaleOutput.Sent(items.size)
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

    /** "+ Nuevo producto": por peso, con el número 19; al guardar vuelve a la lista (Nuevo y marcado) y pregunta; "Enviar ahora" manda los 19. */
    @Test
    fun nuevoProductoParaLaBasculaYEnviarAhora() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-final-nuevo")
        BasculaEnvioShots.withIp(s.g)
        val fake = FakeLink()
        val app = openScaleSend(s.g)
        onNodeWithText("Enviar a la báscula (18)").assertExists()
        onNodeWithText("Nuevo producto para la báscula").performClick()
        settle()
        assertEquals(Screen.ProductForm(weighed = true), app().current)
        // Ya viene por peso, con el siguiente número libre y lo que dice ahora la ficha.
        onNodeWithText("00019").assertExists()
        onNodeWithText("Número en la báscula (PLU y tecla)").assertExists()
        onNodeWithText("Al guardar, envíalo a la báscula desde Inventario → Báscula.").assertExists()
        onNodeWithText("Nombre del producto *").performTextInput("Chicharrón")
        onNodeWithText("Precio de venta *").performTextInput("320")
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
        onNodeWithText("Enviar a la báscula (19)").assertExists()
        val rows = ScaleSend.rows(app().repo.products.value, app().repo.scaleSent.value.associateBy { it.productId })
        assertEquals(ScaleSend.Status.NEW, rows.first { it.product.id == nuevo }.status)
        // "Enviar ahora": todos los que se pueden enviar (un envío reemplaza todo), y queda anotado.
        ScaleSendPreview.link = fake
        onNodeWithText("Enviar ahora").performClick()
        settle()
        assertEquals(1, fake.got.size)
        assertEquals(19, fake.got[0].size)
        assertTrue(fake.got[0].any { it.code == 19 && it.name == "Chicharrón" })
        onNodeWithText("Listo: la báscula ya tiene los precios", substring = true).assertExists()
        assertEquals(19, s.g.repo.db.scaleSentQueries.all().executeAsList().size)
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

    /** La casilla marca; el resto de la fila abre el producto; con desmarcados se avisa cuáles se borran; al volver, todo marcado. */
    @Test
    fun filaAbreElProductoYCasillaMarca() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-final-fila")
        BasculaEnvioShots.withIp(s.g)
        val app = openScaleSend(s.g)
        onAllNodes(isToggleable())[0].performClick()
        settle()
        assertEquals(Screen.ScaleSend, app().current, "la casilla no abre el producto")
        onNodeWithText("Enviar a la báscula (17)").performClick()
        settle()
        onNodeWithText("Se borrarán de la báscula").assertExists()
        onNodeWithText("Vas a enviar 17 de 18. El que no está marcado se borrará de la báscula: Queso de freir.").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        onNodeWithText("Se borrarán de la báscula").assertDoesNotExist()
        onNodeWithText("Salami Induveca").performClick()
        settle()
        assertEquals(Screen.ProductForm(id(s.g, "Salami Induveca")), app().current)
        app().back()
        settle()
        // Vuelve con todo marcado.
        onNodeWithText("Enviar a la báscula (18)").assertExists()
        assertTrue(onAllNodesWithText("tecla 2", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** En el celular: la fila abre el producto y la casilla marca. */
    @Test
    fun filaEnElCelular() = runDesktopComposeUiTest(width = 412, height = 1400) {
        val s = BasculaEnvioShots.sample("bascula-final-celular")
        BasculaEnvioShots.withIp(s.g)
        val app = openScaleSend(s.g)
        onNodeWithText("Enviar a la báscula (18)").assertExists()
        onAllNodes(isToggleable())[0].performClick()
        settle()
        assertEquals(Screen.ScaleSend, app().current)
        onNodeWithText("Enviar a la báscula (17)").assertExists()
        onNodeWithText("Salami Induveca").performClick()
        settle()
        assertEquals(Screen.ProductForm(id(s.g, "Salami Induveca")), app().current)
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
        val offTwo = { ScaleSendPreview.off = setOf(ids.getValue("Cebolla"), ids.getValue("Tomate")); ScaleSendPreview.confirm = true }
        val manyOff = { ScaleSendPreview.off = ids.filterKeys { it.startsWith("Queso") || it.startsWith("Jamón") || it == "Tomate" || it == "Cebolla" }.values.toSet(); ScaleSendPreview.confirm = true }
        val shots = listOf(
            Shot("1-pantalla-pc", 1440, 1000, act = ::send),
            Shot("1-pantalla-celular", 412, 1500, act = ::send),
            Shot("2-desmarcados-pc", 1440, 1000, prep = manyOff, act = ::send),
            Shot("2-desmarcados-celular", 412, 900, prep = offTwo, act = ::send),
            Shot("3-ficha-nuevo-por-peso-pc", 1440, 2300, act = { a -> send(a); a.open(Screen.ProductForm(weighed = true)) }),
            Shot("3-ficha-nuevo-por-peso-celular", 412, 2700, act = { a -> send(a); a.open(Screen.ProductForm(weighed = true)) }),
            Shot("4-enviarlo-ahora-pc", 1440, 1000, act = { a -> send(a); a.scaleAsk = AppState.ScaleAsk(ids.getValue("Queso de freir")) }),
            Shot("4-enviarlo-ahora-celular", 412, 900, act = { a -> send(a); a.scaleAsk = AppState.ScaleAsk(ids.getValue("Queso de freir")) }),
            Shot("5-enviando-celular", 412, 900, prep = { ScaleSendPreview.askJob = ScaleJob("Enviando 18 productos…", 7, 18) }, act = { a -> a.selectTab(Screen.Catalog) }),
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
}
