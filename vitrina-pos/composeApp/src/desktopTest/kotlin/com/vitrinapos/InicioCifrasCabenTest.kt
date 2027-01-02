package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Inicio en el celular: los números de "Ventas de hoy" y de las cifras del día (Ganancia, Ventas, Este mes) y de "Cómo te pagaron hoy" caben enteros
 * aunque lleguen a millones, en un celular angosto (360) y en uno común (412). Ninguno se corta con "…".
 */
@OptIn(ExperimentalTestApi::class)
class InicioCifrasCabenTest {
    private val dir = System.getProperty("screenshots")?.let { java.io.File(it) }?.also { it.mkdirs() }

    private fun graph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("inicio-cifras").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "DARK"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val id = r.saveProduct(ProductDraft(null, "Pantalla iPhone 13", "", null, null, 500_000, 2_200_000, 100_000.0, 0.0, "und", true, true, null, ""))
            // 561 pantallas de RD$22,000: RD$12,342,000 hoy y en el mes.
            r.recordSale(listOf(CartLine.of(r.productById(id)!!, 561.0)), null, 0, PaymentMethods.CASH, 561 * 2_200_000L, null)
        }
        return g
    }

    @Test
    fun losNumerosGrandesCabenEnElCelular() {
        for (w in listOf(360, 412)) {
            val g = graph()
            SkikoComposeUiTest(w * 2, 1400 * 2, EmptyCoroutineContext, Density(2f)).runTest {
                mainClock.autoAdvance = false
                setContent {
                    App(g) { app ->
                        app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                        app.selectTab(Screen.Home)
                    }
                }
                waitFor { onAllNodesWithTag("inicio-cifras").fetchSemanticsNodes().isNotEmpty() }
                repeat(10) { mainClock.advanceTimeBy(200); Thread.sleep(30) }
                val d = dir
                if (d != null) {
                    val img = org.jetbrains.skia.Image.makeFromBitmap(captureToImage().asSkiaBitmap())
                    java.io.File(d, "cifras-grandes-$w.png").writeBytes(img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
                }
                val cortados = ArrayList<String>()
                for (tag in listOf("inicio-ventas-hoy", "inicio-cifras", "inicio-pagos")) {
                    val texts = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { root ->
                        buildList { fun walk(n: androidx.compose.ui.semantics.SemanticsNode) { add(n); n.children.forEach(::walk) }; walk(root) }
                    }.filter { it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null }
                    assertTrue(texts.isNotEmpty(), "sin textos en $tag")
                    for (n in texts) {
                        val results = ArrayList<TextLayoutResult>()
                        n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
                        val t = results.firstOrNull() ?: continue
                        val text = t.layoutInput.text.text
                        val cut = (0 until t.lineCount).any { t.isLineEllipsized(it) } || t.multiParagraph.intrinsics.maxIntrinsicWidth > t.size.width + 1f
                        if (cut) cortados += "\"$text\" ($tag, ${t.size.width}x${t.size.height} de ${t.layoutInput.constraints.maxWidth}x${t.layoutInput.constraints.maxHeight}, ${t.layoutInput.style.fontSize})"
                    }
                }
                if (cortados.isNotEmpty()) fail("En $w de ancho no caben: " + cortados.joinToString("; "))
            }
            g.repo.close()
        }
    }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }
}
