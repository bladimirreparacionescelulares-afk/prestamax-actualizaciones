package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Un equipo que ya estaba en existencia (1) sin IMEI: al registrarle el IMEI la existencia no cambia, y la pantalla de
 * IMEI seguía diciendo "Faltan 1" y "No hay IMEI registrados" aunque el IMEI sí se había guardado.
 */
@OptIn(ExperimentalTestApi::class)
class ImeiRegistroTest {
    @Test
    fun alRegistrarElImeiLaPantallaSeActualiza() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("imei-registro").toString())
        val g = AppGraph(DesktopPlatform())
        val id = runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$", requireCash = false))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val id = r.saveProduct(ProductDraft(null, "Samsung Galaxy Tab A9+ 64 GB", "", null, null, 900_000, 1_250_000, 1.0, 0.0, "und", true, true, null, ""))
            // Se encendió "Con IMEI" después de tener 1 en existencia.
            r.driver.execute(null, "UPDATE product SET serialized = 1 WHERE id = ?", 1) { bindLong(0, id) }
            id
        }
        SkikoComposeUiTest(412 * 2, 900 * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.open(Screen.ProductUnits(id))
                }
            }
            waitFor { has("Faltan 1 IMEI por registrar") }
            runBlocking { g.repo.addUnits(id, listOf("356789101234567")) }
            waitFor { has("356789101234567") && !has("Faltan 1 IMEI por registrar") }
            assertTrue(!has("No hay IMEI registrados."))
        }
        // Una sola unidad y la existencia sigue en 1: el IMEI se le puso a la que ya estaba.
        assertEquals(1, runBlocking { g.repo.unitsOf(id) }.size)
        assertEquals(1.0, runBlocking { g.repo.productById(id) }!!.stock)
        g.repo.close()
    }

    private fun SkikoComposeUiTest.has(t: String) = onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }
}
