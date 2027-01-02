package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleScan
import com.vitrinapos.ui.screens.ScaleIpCard
import com.vitrinapos.ui.screens.ScaleScanState
import com.vitrinapos.ui.screens.ScaleSendPreview
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * "Buscar en la red" en la tarjeta "Báscula en la red": buscando, la encontró ("Usar esta" guarda la IP), no la encontró
 * (los consejos y "Buscar otra vez") y sin red del local. Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class BasculaBuscarShots {
    @AfterTest
    fun clean() = ScaleSendPreview.reset()

    private val net = listOf(ScaleScan.Subnet("192.168.1", "192.168.1.18"))

    private fun ComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.until(what: () -> Boolean) {
        repeat(80) { if (what()) return; mainClock.advanceTimeBy(250); Thread.sleep(25) }
    }

    private fun ComposeUiTest.open(g: AppGraph) {
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend)
            }
        }
        settle()
    }

    /** La encuentra: "✓ Encontré una báscula · Merkato / Rongta · 192.168.1.25"; "Usar esta" guarda la IP para todos. */
    @Test
    fun laEncuentraYUsaEsta() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-buscar-encontro")
        var asked: List<String> = emptyList()
        ScaleSendPreview.scanNets = { net }
        ScaleSendPreview.scanHosts = { hosts, progress -> asked = hosts; progress(127, 253); progress(253, 253); listOf("192.168.1.25", "192.168.1.40") }
        open(s.g)
        onNodeWithText("Buscar en la red").performClick()
        until { asked.isNotEmpty() }
        settle()
        assertEquals(253, asked.size, "del .1 al .254 sin este equipo")
        onNodeWithText("Merkato / Rongta · 192.168.1.25").assertExists()
        onNodeWithText("Merkato / Rongta · 192.168.1.40").assertExists()
        onNodeWithText("Buscar otra vez").assertExists()
        onAllNodesWithText("Usar esta")[0].performClick()
        until { s.g.repo.currentSettings().scaleIp == "192.168.1.25" }
        settle()
        assertEquals("192.168.1.25", s.g.repo.currentSettings().scaleIp)
        onNodeWithText("En uso").assertExists()
        s.g.repo.close()
    }

    /** No la encuentra: los 4 consejos y "Buscar otra vez"; sin red del local: "Este equipo no está en una red Wi-Fi o de cable". */
    @Test
    fun noLaEncuentra() = runDesktopComposeUiTest(width = 1440, height = 1000) {
        val s = BasculaEnvioShots.sample("bascula-buscar-no")
        var searched = 0
        ScaleSendPreview.scanNets = { net }
        ScaleSendPreview.scanHosts = { _, _ -> searched++; emptyList() }
        open(s.g)
        onNodeWithText("Buscar en la red").performClick()
        until { searched == 1 }
        settle()
        onNodeWithText("No encontré ninguna báscula en 192.168.1.x.").assertExists()
        onNodeWithText("· ¿Está encendida y conectada (cable o Wi-Fi)?").assertExists()
        onNodeWithText("aislamiento", substring = true).assertExists()
        onNodeWithText("· Mira la IP en el menú de red de la báscula y escríbela arriba.").assertExists()
        onNodeWithText("Buscar otra vez").performClick()
        until { searched == 2 }
        settle()
        assertEquals(2, searched)
        // Sin Wi-Fi ni cable (solo datos): no hay dónde buscar.
        ScaleSendPreview.scanNets = { emptyList() }
        onNodeWithText("Buscar otra vez").performClick()
        settle()
        onNodeWithText("Este equipo no está en una red Wi-Fi o de cable").assertExists()
        assertEquals(2, searched, "no se busca sin red")
        s.g.repo.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = BasculaEnvioShots.sample("bascula-buscar-capturas").g
        val buscando = ScaleScanState(done = 158, total = 254, nets = listOf("192.168.1.x"))
        val encontro = ScaleScanState(running = false, done = 254, nets = listOf("192.168.1.x"), found = listOf("192.168.1.25"))
        val noEncontro = ScaleScanState(running = false, done = 254, nets = listOf("192.168.1.x"), found = emptyList())
        val sinRed = ScaleScanState(running = false, found = emptyList())
        val shots = listOf("1-buscando" to buscando, "2-la-encontro" to encontro, "3-no-la-encontro" to noEncontro, "4-sin-red" to sinRed)
        for ((name, st) in shots) {
            // En el celular: la tarjeta sola, como en la maqueta.
            ScaleSendPreview.reset(); ScaleSendPreview.scan = st
            ImageComposeScene((412 * 2f).toInt(), (640 * 2f).toInt(), Density(2f)) {
                val scope = rememberCoroutineScope()
                val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } } }
                VitrinaTheme(dark = false) {
                    CompositionLocalProvider(LocalAppState provides app) {
                        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                            Box(Modifier.fillMaxSize().padding(16.dp)) { ScaleIpCard() }
                        }
                    }
                }
            }.use { sc ->
                var t = 0L
                repeat(30) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(20) }
                File(dir, "$name-celular.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
            // En la computadora: la pantalla de la báscula completa.
            ScaleSendPreview.reset(); ScaleSendPreview.scan = st
            ImageComposeScene((1440 * 1.25f).toInt(), (980 * 1.25f).toInt(), Density(1.25f)) {
                App(g) { a ->
                    a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend)
                }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name-pc.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        ScaleSendPreview.reset()
        g.repo.close()
    }
}
