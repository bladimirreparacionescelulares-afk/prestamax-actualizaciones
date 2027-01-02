package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppUpdate
import com.vitrinapos.data.DataGuard
import com.vitrinapos.data.LocalMinVersion
import com.vitrinapos.data.MinVersion
import com.vitrinapos.data.MustUpdateException
import com.vitrinapos.data.NewerDataException
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.MinVersionInfo
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.NewerDataApp
import com.vitrinapos.ui.screens.NewerDataState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Instalaron una versión vieja encima: la pantalla "ya usaba una versión más nueva" (los datos no se abren). Y la versión
 * mínima en los negocios sin nube, preguntada a la página pública. Con -Dscreenshots=carpeta guarda las capturas.
 */
@OptIn(ExperimentalTestApi::class)
class VersionViejaShots {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
    private val newer = AppInfo.VERSION.split('.').let { "${it[0]}.${it[1].toInt() + 1}.0" }

    private fun SkikoComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun SkikoComposeUiTest.shot(name: String) {
        val d = dir ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun size(phone: Boolean) = if (phone) 412 to 860 else 1280 to 800

    // ---------- La base la abrió una versión más nueva ----------

    @Test
    fun laAppNoAbreDatosDeUnaVersionMasNueva() {
        val data = Files.createTempDirectory("vieja").toString()
        System.setProperty("vitrina.dataDir", data)
        AppGraph(DesktopPlatform()).repo.apply { metaPut(DataGuard.MAX, newer); metaPut("x", "1"); close() }
        // Al abrir otra vez (la versión vieja), no se arma la app: main muestra la pantalla.
        System.setProperty("vitrina.dataDir", data)
        val e = assertFailsWith<NewerDataException> { AppGraph(DesktopPlatform()) }
        assertEquals(newer, e.newer)
        assertEquals(AppInfo.VERSION, e.running)

        for (phone in listOf(false, true)) {
            for (withUpdater in listOf(true, false)) {
                val platform = DesktopPlatform()
                val opened = mutableListOf<String>()
                var exited = 0
                val (w, h) = size(phone)
                SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
                    mainClock.autoAdvance = false
                    val state = NewerDataState(platform, e, CoroutineScope(Dispatchers.Default)).apply {
                        opener = { opened += it; true }
                        desktop = !phone
                        if (withUpdater) update = AppUpdate(newer, "", false, "VitrinaPOS-$newer.msi", "https://ejemplo/vp.msi", 1, "")
                    }
                    setContent { NewerDataApp(platform, e, onExit = { exited++ }, state = state) }
                    settle()
                    onNodeWithText(if (phone) "Este celular ya usaba una versión más nueva" else "Esta computadora ya usaba una versión más nueva").assertExists()
                    onNodeWithText("Los datos de este negocio los abrió Vitrina POS $newer. Esta es la ${AppInfo.VERSION}, más vieja: para no dañar tus datos no se abren. Instala la versión más nueva.").assertExists()
                    onNodeWithText("Tus datos están a salvo", substring = true).assertExists()
                    val updateBtn = onAllNodesWithText("Actualizar ahora · $newer").fetchSemanticsNodes()
                    assertEquals(if (withUpdater) 1 else 0, updateBtn.size)
                    if (withUpdater || !phone) shot("version-vieja-" + (if (phone) "cel" else "pc") + if (withUpdater) "" else "-sin-actualizador")
                    onNodeWithText("Bajar la última versión").performClick()
                    settle()
                    assertEquals(listOf("https://api.facturaprord.online/sitio#descargar"), opened, "en Linux no hay instalador: la página")
                    onNodeWithText("Salir").performClick()
                    settle()
                    assertEquals(1, exited)
                }
            }
        }
        // Una versión de antes de esta protección que ya cambió el esquema: no se sabe cuál, pero tampoco se abre.
        val unknown = NewerDataException(null)
        SkikoComposeUiTest(1280 * 2, 800 * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent { NewerDataApp(DesktopPlatform(), unknown, onExit = {}, state = NewerDataState(DesktopPlatform(), unknown, CoroutineScope(Dispatchers.Default))) }
            settle()
            onNodeWithText("Los datos de este negocio los abrió una versión más nueva de Vitrina POS. Esta es la ${AppInfo.VERSION}", substring = true).assertExists()
        }
        // Los datos siguen como estaban (nadie los abrió para escribir).
        System.setProperty("vitrina.dataDir", data)
        assertEquals(newer, com.vitrinapos.data.peekSqliteFile(File(data, "vitrina.db"))?.appVersionMax)
    }

    @Test
    fun noSeRestauraUnRespaldoDeUnaVersionMasNueva() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("respaldo-nuevo").toString())
        val src = AppGraph(DesktopPlatform())
        src.repo.metaPut(DataGuard.MAX, newer)
        val zip = java.io.ByteArrayOutputStream().also { src.exportBackup(it, "clave123") }.toByteArray()
        src.repo.close()
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("respaldo-dest").toString())
        val dest = AppGraph(DesktopPlatform())
        dest.repo.metaPut("mio", "si")
        val err = assertFailsWith<IllegalStateException> { dest.importBackup(zip.inputStream(), "clave123") }
        assertTrue("Este respaldo se hizo con Vitrina POS $newer" in err.message.orEmpty(), err.message)
        // Lo de este equipo no se tocó.
        assertEquals("si", dest.repo.metaGet("mio"))
        assertEquals(AppInfo.VERSION, dest.repo.metaGet(DataGuard.MAX))
        dest.repo.close()
    }

    // ---------- Versión mínima sin nube ----------

    private fun localGraph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("minver-local").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(r.settings.value.copy(businessName = "Colmado Ana", onboarded = true, modTaller = false, currencySymbol = "RD$"))
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.saveProduct(ProductDraft(null, "Refresco 20 oz", "REF-1", null, null, 3000, 5000, 40.0, 1.0, "und", true, true, null, ""))
            r.openCashSession(100000)
        }
        assertTrue(!g.inCloud)
        return g
    }

    /** La página pública de prueba: responde lo que tenga [answer] (como /v1/version-minima). */
    private class FakeSite {
        @Volatile var answer = MinVersionInfo()
        @Volatile var asked = 0
        private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/version-minima") { ex ->
                asked++
                val body = CloudClient.json.encodeToString(MinVersionInfo.serializer(), answer).toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
            }
            start()
        }
        val base = "http://127.0.0.1:${http.address.port}"
        fun stop() = http.stop(0)
    }

    private fun run(g: AppGraph, phone: Boolean, base: String?, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = size(phone)
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    app.publicMinVersionBase = base
                    state = app
                }
            }
            settle()
            block(state!!)
        }
    }

    /** Espera (con la hora de la prueba avanzando) a que la app reciba la respuesta de la página. */
    private fun SkikoComposeUiTest.waitFor(what: String, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!ok()) {
            check(System.currentTimeMillis() < until) { "No llegó: $what" }
            mainClock.advanceTimeBy(250); Thread.sleep(30)
        }
        settle()
    }

    @Test
    fun avisoYBloqueoSinNube() {
        val site = FakeSite()
        try {
            val message = "Arreglo del ITBIS en las notas de crédito."
            // Antes de la fecha: el aviso, igual que en la nube.
            site.answer = MinVersionInfo(newer, Time.addDays(Time.startOfDay(), 9) + 12 * 3_600_000L, message, newer)
            for (phone in listOf(true, false)) {
                val g = localGraph()
                run(g, phone, site.base) { app ->
                    waitFor("el aviso") { app.minVersion != null }
                    assertEquals(MinVersion.Gate.WARN, app.versionGate)
                    onNodeWithText("Actualiza Vitrina POS").assertExists()
                    onNodeWithText("Más tarde (quedan 9 días)").assertExists()
                    onNodeWithText(message, substring = true).assertExists()
                    shot(if (phone) "minver-local-aviso-cel" else "minver-local-aviso-pc")
                    onNodeWithText("Más tarde (quedan 9 días)").performClick()
                    settle()
                    assertNull(app.repo.mustUpdate, "antes de la fecha se sigue cobrando")
                }
                // Quedó guardado en el equipo.
                assertEquals(newer, LocalMinVersion.cached(g.repo)?.minVersion)
                g.repo.close()
            }

            // Después de la fecha: la misma pantalla de la nube; se puede ver pero no cobrar ni guardar.
            site.answer = MinVersionInfo(newer, Time.now() - 86_400_000L, message, newer)
            val g = localGraph()
            for (phone in listOf(true, false)) {
                run(g, phone, site.base) { app ->
                    waitFor("el bloqueo") { app.versionGate == MinVersion.Gate.BLOCKED }
                    assertNotNull(app.repo.mustUpdate)
                    onNodeWithText("Hay que actualizar para seguir").assertExists()
                    onNodeWithText("Tus ventas y tus datos no se pierden: siguen guardados en este equipo.").assertExists()
                    assertTrue(onAllNodesWithText("se envían igual", substring = true).fetchSemanticsNodes().isEmpty())
                    shot(if (phone) "minver-local-bloqueo-cel" else "minver-local-bloqueo-pc")
                    onNodeWithText("Solo ver (sin cobrar)").performClick()
                    settle()
                    onNodeWithText("Solo ver: actualiza para cobrar").assertExists()
                }
                // Para la segunda vuelta: que vuelva a preguntar.
                g.repo.metaPut(LocalMinVersion.META_AT, "0")
            }
            val err = runCatching { runBlocking { g.repo.saveClient(null, "Juan", "", "", "", "", "") } }.exceptionOrNull()
            assertTrue(err is MustUpdateException, "$err")

            // Sin internet (la página no responde): queda lo guardado y sigue el bloqueo.
            site.stop()
            g.repo.metaPut(LocalMinVersion.META_AT, "0")
            run(g, false, site.base) { app ->
                settle()
                assertEquals(MinVersion.Gate.BLOCKED, app.versionGate)
                onNodeWithText("Hay que actualizar para seguir").assertExists()
            }
            g.repo.close()

            // Un equipo que nunca tuvo internet trabaja normal.
            val never = localGraph()
            run(never, false, site.base) { app ->
                repeat(10) { mainClock.advanceTimeBy(250); Thread.sleep(30) }
                assertEquals(MinVersion.Gate.OK, app.versionGate)
                assertNull(app.repo.mustUpdate)
                assertTrue(onAllNodesWithText("Hay que actualizar para seguir").fetchSemanticsNodes().isEmpty())
            }
            never.repo.close()
        } finally {
            runCatching { site.stop() }
        }
    }

    @Test
    fun losDeLaNubeNoPreguntanDosVeces() {
        val site = FakeSite()
        try {
            site.answer = MinVersionInfo(newer, Time.now() - 86_400_000L, "", newer)
            val g = localGraph()
            // Como si estuviera en la nube (sin poder conectarse ahora): usa su propio camino, no la página pública.
            g.repo.metaPut("role", com.vitrinapos.data.NetRole.CLOUD)
            assertTrue(g.inCloud)
            run(g, false, site.base) { app ->
                repeat(12) { mainClock.advanceTimeBy(250); Thread.sleep(30) }
                assertEquals(0, site.asked)
                assertEquals(MinVersion.Gate.OK, app.versionGate)
            }
            g.repo.metaPut("role", com.vitrinapos.data.NetRole.SOLO)
            g.repo.close()
        } finally {
            site.stop()
        }
    }
}
