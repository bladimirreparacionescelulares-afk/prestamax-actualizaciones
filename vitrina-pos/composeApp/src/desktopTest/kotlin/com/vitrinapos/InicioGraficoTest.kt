package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Inicio en el celular: tocar Mes y después Semana (o Hoy) cerraba la app. Con el mejor día después del 7, la gráfica
 * del mes se usaba un momento con los nombres de la semana (Lunes…Domingo) y se salía de la lista.
 */
@OptIn(ExperimentalTestApi::class)
class InicioGraficoTest {
    private val day = 86_400_000L

    private val dir = System.getProperty("screenshots")?.let { java.io.File(it) }?.also { it.mkdirs() }

    private fun graph(dark: Boolean = true): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("inicio-grafico").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = if (dark) "DARK" else "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val id = r.saveProduct(ProductDraft(null, "Pantalla iPhone 13", "", null, null, 500_000, 2_200_000, 50.0, 0.0, "und", true, true, null, ""))
            r.recordSale(listOf(CartLine.of(r.productById(id)!!, 1.0)), null, 0, PaymentMethods.CASH, 2_200_000, null)
            // Una venta grande el día 21 del mes: el "mejor día" cae lejos del 1 al 7.
            val at = Time.startOfMonth() + 20 * day + 10 * 3_600_000L
            if (at < Time.now() - 3_600_000L) {
                val sid = r.recordSale(listOf(CartLine.of(r.productById(id)!!, 3.0)), null, 0, PaymentMethods.CASH, 6_600_000, null)
                r.driver.execute(null, "UPDATE sale SET createdAt = ? WHERE id = ?", 2) { bindLong(0, at); bindLong(1, sid) }
            }
        }
        return g
    }

    @Test
    fun mesYDespuesSemanaNoCierraLaApp() {
        val g = graph()
        SkikoComposeUiTest(412 * 2, 1200 * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.selectTab(Screen.Home)
                }
            }
            waitFor { onAllNodesWithTag("inicio-grafico").fetchSemanticsNodes().isNotEmpty() }
            repeat(3) {
                for (tab in listOf("Mes", "Semana", "Mes", "Hoy")) {
                    onNodeWithTag("grafico-$tab").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
                    mainClock.advanceTimeByFrame()
                    repeat(4) { mainClock.advanceTimeBy(100); Thread.sleep(20) }
                }
            }
            onNodeWithTag("grafico-Mes").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitFor { onAllNodesWithText("Cómo va el mes").fetchSemanticsNodes().isNotEmpty() }
        }
        g.repo.close()
    }

    /** La tarjeta de Caja del celular (abierta y cerrada, claro y oscuro): solo saca las capturas si se piden. */
    @Test
    fun cajaEnElCelular() {
        val d = dir ?: return
        for (dark in listOf(true, false)) for (open in listOf(true, false)) {
            val g = graph(dark)
            if (open) runBlocking { g.repo.openCashSession(150_000) }
            SkikoComposeUiTest(412 * 2, 2600 * 2, EmptyCoroutineContext, Density(2f)).runTest {
                mainClock.autoAdvance = false
                setContent {
                    App(g) { app ->
                        app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                        app.selectTab(Screen.Home)
                    }
                }
                waitFor { onAllNodesWithTag(if (open) "inicio-caja-abierta" else "inicio-caja-cerrada").fetchSemanticsNodes().isNotEmpty() }
                repeat(8) { mainClock.advanceTimeBy(200); Thread.sleep(30) }
                val img = org.jetbrains.skia.Image.makeFromBitmap(captureToImage().asSkiaBitmap())
                java.io.File(d, "caja-" + (if (open) "abierta" else "cerrada") + if (dark) "-oscuro.png" else ".png")
                    .writeBytes(img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            }
            g.repo.close()
        }
    }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }
}
