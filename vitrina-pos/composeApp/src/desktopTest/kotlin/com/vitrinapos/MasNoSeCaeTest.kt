package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test

/**
 * "Más" se caía en Windows (ClassCastException: Fiados$Conf no es una lista) cuando, con la pantalla abierta, cambiaba algo
 * que decide si sale "Por cobrar" (Cobrar en caja): una lectura que solo pasaba a veces corría las demás. Ahora se cambia
 * todo eso con "Más" abierto y no se cae.
 */
@OptIn(ExperimentalTestApi::class)
class MasNoSeCaeTest {
    @Test
    fun cambiarCobrarEnCajaYFiadosConMasAbierto() = runDesktopComposeUiTest(1280, 900) {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("mas-no-se-cae").toString())
        val p = DesktopPlatform()
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Spa Armonía", onboarded = true, currencySymbol = "RD$", businessType = "SPA", modSpa = true, modTaller = false))
                saveUser(null, "Daniela Moronta", "2468", Roles.ADMIN, true)
            }
            close()
        }
        val g = AppGraph(p)
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = g.repo.db.appUserQueries.selectAll().executeAsList().first(); a.selectTab(Screen.More) } }
            esperar("Más abierto") { onAllNodes(hasText("Sucursales")).fetchSemanticsNodes().isNotEmpty() }
            repeat(3) {
                runBlocking { g.repo.updateSettings { it.copy(ordersOn = !it.ordersOn) } }
                repeat(10) { mainClock.advanceTimeByFrame() }
                esperar("Más sigue (cobrar en caja)") { onAllNodes(hasText("Sucursales")).fetchSemanticsNodes().isNotEmpty() }
                runBlocking { g.repo.saveFiadoConf(g.repo.fiadoConf.value.cfg, on = !g.repo.fiadoConf.value.on) }
                repeat(10) { mainClock.advanceTimeByFrame() }
                esperar("Más sigue (fiados)") { onAllNodes(hasText("Sucursales")).fetchSemanticsNodes().isNotEmpty() }
            }
        } finally { g.repo.close() }
    }
}
