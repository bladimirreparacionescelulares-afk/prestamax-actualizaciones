package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MinVersion
import com.vitrinapos.data.MustUpdateException
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.net.MinVersionInfo
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Versión mínima obligatoria en la app: el aviso antes de la fecha, la pantalla de después, "Solo ver" y el cobro que
 * no se hace (el carrito se queda). Con -Dscreenshots=carpeta guarda las capturas en celular y computadora.
 */
@OptIn(ExperimentalTestApi::class)
class MinVersionShots {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
    private val day = 86_400_000L
    private val newer = AppInfo.VERSION.split('.').let { "${it[0]}.${it[1].toInt() + 1}.0" }

    private fun graph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("minver").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(r.settings.value.copy(businessName = "Colmado Ana", onboarded = true, modTaller = false, currencySymbol = "RD$"))
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.saveProduct(ProductDraft(null, "Refresco 20 oz", "REF-1", null, null, 3000, 5000, 40.0, 1.0, "und", true, true, null, ""))
            r.openCashSession(100000)
        }
        return g
    }

    /** Abre la app del tamaño de un celular o de una computadora (al doble de resolución, como las demás capturas). */
    private fun run(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 860 else 1280 to 800
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }

    private fun SkikoComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun SkikoComposeUiTest.shot(name: String) {
        val d = dir ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private val message = "Arreglo del ITBIS en las notas de crédito."

    @Test
    fun avisoAntesDeLaFecha() {
        val g = graph()
        for (phone in listOf(true, false)) {
            run(g, phone, { a ->
                a.minVersion = MinVersionInfo(newer, Time.addDays(Time.startOfDay(), 9) + 12 * 3_600_000L, message, newer)
                a.minVersionNotice = true
            }) { app ->
                assertEquals(MinVersion.Gate.WARN, app.versionGate)
                onNodeWithText("Actualiza Vitrina POS").assertExists()
                onNodeWithText("Más tarde (quedan 9 días)").assertExists()
                onNodeWithText(message, substring = true).assertExists()
                shot(if (phone) "minver-aviso-cel" else "minver-aviso-pc")
                // Antes de la fecha se sigue cobrando: el aviso se cierra y no bloquea nada.
                onNodeWithText("Más tarde (quedan 9 días)").performClick()
                settle()
                assertTrue(onAllNodesWithText("Actualiza Vitrina POS").fetchSemanticsNodes().isEmpty())
                assertEquals(null, app.repo.mustUpdate)
            }
        }
        // Una vez al día: ya se mostró hoy, al abrir otra vez no sale.
        run(g, true, { a -> a.minVersion = MinVersionInfo(newer, Time.now() + 9 * day, "", newer) }) { app ->
            assertTrue(!app.minVersionNotice)
            assertTrue(onAllNodesWithText("Actualiza Vitrina POS").fetchSemanticsNodes().isEmpty())
        }
        g.repo.close()
    }

    @Test
    fun despuesDeLaFechaSoloVerYNoCobra() {
        val g = graph()
        for (phone in listOf(true, false)) {
            val tag = if (phone) "cel" else "pc"
            run(g, phone, { a ->
                a.minVersion = MinVersionInfo(newer, Time.now() - day, message, newer, "https://wa.me/18095550000")
            }) { app ->
                assertEquals(MinVersion.Gate.BLOCKED, app.versionGate)
                assertNotNull(app.repo.mustUpdate)
                onNodeWithText("Hay que actualizar para seguir").assertExists()
                onNodeWithText("Actualizar ahora · $newer").assertExists()
                onNodeWithText("¿Problemas para actualizar? WhatsApp de soporte").assertExists()
                shot("minver-bloqueo-$tag")
                // Solo ver: se navega con la franja arriba.
                onNodeWithText("Solo ver (sin cobrar)").performClick()
                settle()
                assertTrue(onAllNodesWithText("Hay que actualizar para seguir").fetchSemanticsNodes().isEmpty())
                onNodeWithText("Solo ver: actualiza para cobrar").assertExists()
                shot("minver-solover-$tag")
                // Cobrar: no se cobra y el carrito se queda.
                val p = app.repo.db.productQueries.selectActive().executeAsList().first()
                app.cart.add(CartLine.of(p, 2.0))
                app.selectTab(Screen.Pos); app.open(Screen.Checkout)
                settle()
                onNodeWithText("Cobrar ·", substring = true).performClick()
                settle()
                onNodeWithText("No se cobró: actualiza la app").assertExists()
                onNodeWithText("Actualizar ahora").assertExists()
                assertEquals(1, app.cart.size, "el carrito se queda")
                assertTrue(app.repo.db.saleQueries.selectRecent(10).executeAsList().isEmpty(), "no se cobró")
                shot("minver-nocobro-$tag")
            }
        }
        // Tampoco sin internet: el equipo no guarda nada mientras esta versión no se actualice.
        g.repo.mustUpdate = MinVersion.blockedText()
        val err = runCatching { runBlocking { g.repo.saveClient(null, "Juan", "", "", "", "", "") } }.exceptionOrNull()
        assertTrue(err is MustUpdateException, "$err")
        g.repo.mustUpdate = null
        g.repo.close()
    }
}
