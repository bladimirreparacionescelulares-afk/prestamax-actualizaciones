package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * El tipo de negocio cambiado desde el panel le llega al equipo como un cambio de configuración (igual que lo manda la nube):
 * una farmacia que pasa a supermercado sale del módulo de farmacia aunque estuviera en Vender, y ve la báscula;
 * un supermercado que pasa a farmacia deja de ver la báscula, salvo que ya venda por peso.
 */
class TipoDesdePanelTest {
    private suspend fun waitFor(what: String, ok: () -> Boolean) {
        repeat(100) { if (ok()) return; delay(30) }
        throw AssertionError("No pasó: $what")
    }

    /** Lo que manda el panel: el tipo y los módulos que trae, solo lo que cambió (como Op.SaveSettings de la nube). */
    private fun fromPanel(app: AppState, t: BusinessType) {
        val cur = app.repo.settings.value
        val diff = t.apply(cur).toMap().filter { (k, v) -> k !in AppSettings.LOCAL_KEYS && cur.toMap()[k] != v }
        app.repo.applyLocal(Op.SaveSettings(diff), "Administración", "Nube")
    }

    private fun withApp(name: String, type: BusinessType, block: suspend (AppState) -> Unit) = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val graph = AppGraph(DesktopPlatform())
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            graph.repo.saveSettings(type.apply(graph.repo.settings.value.copy(businessName = name, onboarded = true)))
            val app = AppState(graph, scope)
            waitFor("configuración cargada") { app.settingsNow.businessType == type.name }
            block(app)
        } finally { scope.cancel(); graph.repo.close() }
    }

    @Test
    fun farmaciaASupermercadoSaleDelModuloDeFarmacia() = withApp("farmacia-a-super", BusinessType.PHARMACY) { app ->
        assertEquals(Workspace.PHARMACY, app.closedWorkspace())
        app.enterClosedWorkspace(); app.selectTab(Screen.Pos)
        assertEquals(Workspace.PHARMACY, app.workspace); assertEquals(Screen.Pos, app.tab)
        assertFalse(app.scaleShown(), "una farmacia no ve la báscula")

        fromPanel(app, BusinessType.SUPER)
        waitFor("le llegó el tipo") { app.settingsNow.businessType == "SUPER" }
        assertNull(app.closedWorkspace())
        // Lo que hace App.kt al notar el cambio: venía del módulo de farmacia, así que vuelve al programa completo.
        app.leftClosedWorkspace(Workspace.PHARMACY)
        assertNull(app.workspace); assertEquals(Screen.Home, app.tab); assertEquals(Screen.Home, app.homeTab)
        assertFalse(app.moduleOn(Screen.PharmaHome), "lo de farmacia queda escondido")
        assertTrue(app.scaleShown(), "un supermercado ve la báscula")
    }

    @Test
    fun supermercadoAFarmaciaEscondeLaBasculaSalvoQueVendaPorPeso() = withApp("super-a-farmacia", BusinessType.SUPER) { app ->
        assertTrue(app.scaleShown())
        fromPanel(app, BusinessType.PHARMACY)
        waitFor("le llegó el tipo") { app.settingsNow.businessType == "PHARMACY" }
        assertFalse(app.scaleShown())
        // Ahora es una farmacia: trabaja en su módulo.
        assertEquals(Workspace.PHARMACY, app.closedWorkspace())

        app.repo.saveProduct(ProductDraft(null, "Queso de hoja", "", null, null, 20000, 32000, 10.0, 0.0, "lb", true, true, null, ""))
        waitFor("producto por peso") { app.repo.products.value.any { it.unit == "lb" } }
        assertTrue(app.scaleShown(), "si ya vende por peso, la báscula no se esconde")
    }
}
