package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppUpdate
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.AutoUpdate
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.Platform
import com.vitrinapos.platform.UpdateHandoff
import com.vitrinapos.platform.UpdateOutcome
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Actualizar sin pasos (maqueta maq-actualizar): al bajar, la app avisa "Instalando…", se cierra, se instala y se abre
 * sola; al abrir dice "✅ Vitrina POS se actualizó a la …". Lo que hacen los scripts en Windows y en Mac se prueba en
 * GitHub en esas máquinas (vitrina-pos.yml); aquí, las decisiones y la ventana.
 * Capturas: ./gradlew :composeApp:desktopTest --tests '*ActualizarSolo*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class ActualizarSoloTest {

    // ---------------- Lo que se dice al abrir ----------------

    @Test
    fun loQueSeDiceAlAbrir() {
        assertNull(AutoUpdate.outcome(null, "0", "1.113.0"), "sin actualización en curso no se dice nada")
        assertNull(AutoUpdate.outcome("  ", null, "1.113.0"))
        val ok = AutoUpdate.outcome("1.113.0", "0", "1.113.0")!!
        assertTrue(ok.updated); assertEquals("✅ Vitrina POS se actualizó a la 1.113.0", ok.message)
        // Ya está en la nueva aunque el script no haya anotado nada (o anotó 3010: falta reiniciar Windows).
        assertTrue(AutoUpdate.outcome("1.113.0", null, "1.113.0")!!.updated)
        assertTrue(AutoUpdate.outcome("1.113.0", "3010", "1.113.0")!!.updated)
        // Quedó en una más nueva todavía (la instalaron a mano): también cuenta.
        assertEquals("✅ Vitrina POS se actualizó a la 1.114.0", AutoUpdate.outcome("1.113.0", "0", "1.114.0")!!.message)
        // No se instaló: dice qué pasó y en cuál sigue.
        assertEquals("Se canceló la instalación. Sigues en la 1.112.0.", AutoUpdate.outcome("1.113.0", "1602", "1.112.0")!!.message)
        assertEquals("Windows no dio permiso para instalar. Sigues en la 1.112.0.", AutoUpdate.outcome("1.113.0", "1625\r\n", "1.112.0")!!.message)
        assertTrue(AutoUpdate.outcome("1.113.0", "1618", "1.112.0")!!.message.startsWith("Windows estaba instalando otra cosa."))
        assertEquals("No se pudo instalar la actualización (código 2). Sigues en la 1.112.0.", AutoUpdate.outcome("1.113.0", "2", "1.112.0")!!.message)
        assertEquals("No se instaló la actualización. Sigues en la 1.112.0.", AutoUpdate.outcome("1.113.0", null, "1.112.0")!!.message)
        assertFalse(AutoUpdate.outcome("1.113.0", "1602", "1.112.0")!!.updated)
    }

    @Test
    fun seDiceUnaSolaVez() {
        val dir = Files.createTempDirectory("act-solo").toFile()
        File(dir, AutoUpdate.RESULT).writeText("1602")
        AutoUpdate.mark(dir, "1.113.0")
        assertFalse(File(dir, AutoUpdate.RESULT).exists(), "un resultado viejo se borra al empezar otra")
        File(dir, AutoUpdate.RESULT).writeText("0\r\n")
        assertEquals("✅ Vitrina POS se actualizó a la 1.113.0", AutoUpdate.take(dir, "1.113.0")!!.message)
        assertNull(AutoUpdate.take(dir, "1.113.0"), "la segunda vez ya no")
        assertFalse(File(dir, AutoUpdate.MARK).exists())
    }

    @Test
    fun carpetasYScripts() {
        val inst = Files.createTempDirectory("Vitrina POS").toFile()
        assertEquals(inst.absolutePath.trimEnd('/', '\\'), AutoUpdate.windowsInstallDir(File(inst, "Vitrina POS.exe")), "la carpeta del .exe, sin barra al final")
        assertFalse(AutoUpdate.windowsInstallDir(File(inst, "Vitrina POS.exe")).endsWith("\\"))
        assertEquals("/Applications/Vitrina POS.app", AutoUpdate.macBundle(File("/Applications/Vitrina POS.app/Contents/MacOS/Vitrina POS"))!!.path)
        assertNull(AutoUpdate.macBundle(File("/opt/vitrina/bin/Vitrina POS")), "fuera de una .app no se cambia sola")
        val dir = Files.createTempDirectory("act-scripts").toFile()
        val cmd = AutoUpdate.writeScript(dir, AutoUpdate.WINDOWS_SCRIPT).readText()
        assertTrue(cmd.contains("\r\n") && !cmd.replace("\r\n", "").contains("\n"), "el de Windows va con fin de línea de Windows")
        assertTrue(cmd.all { it.code < 128 }, "el de Windows sin acentos (cmd lee el archivo con otra codificación)")
        assertTrue(cmd.contains("/passive") && cmd.contains("INSTALLDIR=\"%VITRINA_DIR%\""))
        val sh = AutoUpdate.writeScript(dir, AutoUpdate.MAC_SCRIPT)
        assertTrue(sh.canExecute() && !sh.readText().contains("\r"))
        // Sin carpeta de app instalada (como aquí, desde el código) no hay actualización sin pasos: queda la de siempre.
        val p = DesktopPlatform()
        assertNull(p.updateAutoNote)
        assertNull(p.updateHandoff(File(dir, "x.msi"), "9.9.9"))
    }

    @Test
    fun laCarpetaDeMacSePuedeCambiarONo() {
        val apps = Files.createTempDirectory("Aplicaciones").toFile()
        val app = File(apps, "Vitrina POS.app").apply { mkdirs() }
        assertTrue(AutoUpdate.macCanReplace(app))
        // Sin permiso en Aplicaciones: se arrastra (como administrador del sistema todo se puede escribir: no se prueba).
        if (System.getProperty("user.name") != "root") {
            apps.setWritable(false)
            try { assertFalse(AutoUpdate.macCanReplace(app), "sin permiso en Aplicaciones: se arrastra") } finally { apps.setWritable(true) }
        }
        assertFalse(AutoUpdate.macCanReplace(File(apps, "No existe.app")))
    }

    // ---------------- La ventana ----------------

    /** Una computadora de prueba: dice lo que diría Windows o la Mac y anota cuándo la app se cerraría para instalar. */
    private class FakeDesk(val real: DesktopPlatform) : Platform by real {
        var note: String? = "Al terminar de bajar, Vitrina POS se cierra, se instala y se vuelve a abrir sola."
        var handoff: ((File, String) -> UpdateHandoff?)? = null
        var outcome: UpdateOutcome? = null
        override val updateExtension: String get() = "msi"
        override val updateAutoNote: String? get() = note
        override fun updateHandoff(file: File, version: String): UpdateHandoff? = handoff?.invoke(file, version)
        override fun takeUpdateOutcome(): UpdateOutcome? = outcome.also { outcome = null }
        override fun installUpdate(file: File): String? = "como siempre"
    }

    private fun graph(tag: String): Pair<AppGraph, FakeDesk> {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        val p = FakeDesk(DesktopPlatform())
        Repository(p).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Bladi Tech Celular", businessType = BusinessType.PHONES.name, onboarded = true, currencySymbol = "RD$", requireCash = false))
                saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            }
            close()
        }
        return AppGraph(p) to p
    }

    private fun owner(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }

    private val data = ByteArray(150_000) { (it % 241).toByte() }
    private fun server(): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/f") { ex -> ex.sendResponseHeaders(200, data.size.toLong()); ex.responseBody.use { it.write(data) } }
        start()
    }
    private fun upd(url: String) = AppUpdate("1.113.0", "Lo nuevo de esta versión…", false, "Vitrina.POS-1.113.0.msi", url, data.size.toLong(), "")

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    @Test
    fun windowsAvisaInstalandoYSeCierra() = runDesktopComposeUiTest(1280, 900) {
        val (g, p) = graph("act-win")
        val http = server()
        var closedFor: String? = null
        p.handoff = { f, v ->
            assertEquals(data.size.toLong(), f.length(), "se le pasa el archivo ya bajado")
            UpdateHandoff("Instalando… Windows te va a pedir permiso: toca Sí. La app se cierra y se abre sola en un momento.", false) { closedFor = v; null }
        }
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home); a.update = upd("http://127.0.0.1:${http.address.port}/f"); a.showUpdate = true } }
            esperar("la ventana") { has(hasText("Actualización disponible")) }
            // Antes de bajar: qué pasa al terminar.
            assertTrue(has(hasText("Al terminar de bajar, Vitrina POS se cierra, se instala y se vuelve a abrir sola.")))
            onNodeWithText("Actualizar").performClick()
            esperar("instalando") { has(hasText("Instalando…", substring = true)) }
            assertTrue(onAllNodes(hasText("Actualizar") and isNotEnabled()).fetchSemanticsNodes().isNotEmpty(), "mientras se cierra no se toca nada")
            assertTrue(onAllNodes(hasText("Cerrar") and isNotEnabled()).fetchSemanticsNodes().isNotEmpty())
            assertFalse(has(hasText("Descarga de", substring = true)))
            esperar("se cerró para instalar", 10_000) { closedFor != null }
            assertEquals("1.113.0", closedFor)
        } finally { g.repo.close(); http.stop(0) }
    }

    @Test
    fun siNoPuedeEmpezarLaAppSigueYDiceElPorque() = runDesktopComposeUiTest(1280, 900) {
        val (g, p) = graph("act-error")
        val http = server()
        p.handoff = { _, _ -> UpdateHandoff("Instalando…", false) { "No se pudo empezar la instalación (prueba). La app sigue abierta." } }
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home); a.update = upd("http://127.0.0.1:${http.address.port}/f"); a.showUpdate = true } }
            esperar("la ventana") { has(hasText("Actualizar")) }
            onNodeWithText("Actualizar").performClick()
            esperar("el porqué") { has(hasText("No se pudo empezar la instalación (prueba). La app sigue abierta.")) }
            esperar("se puede intentar de nuevo") { onAllNodes(hasText("Intentar de nuevo") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            assertFalse(has(hasText("Instalando…", substring = true)))
        } finally { g.repo.close(); http.stop(0) }
    }

    @Test
    fun macSinPermisoPideSeguir() = runDesktopComposeUiTest(1280, 900) {
        val (g, p) = graph("act-mac")
        val http = server()
        p.note = null
        var followed = false
        p.handoff = { _, _ -> UpdateHandoff(MAC_DRAG, true) { followed = true; null } }
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home); a.update = upd("http://127.0.0.1:${http.address.port}/f"); a.showUpdate = true } }
            esperar("la ventana") { has(hasText("Actualizar")) }
            assertFalse(has(hasTestTag("aviso-actualizar-solo")), "si no se puede cambiar sola, no se promete antes de bajar")
            onNodeWithText("Actualizar").performClick()
            esperar("seguir") { has(hasTestTag("actualizar-seguir")) }
            assertTrue(has(hasText(MAC_DRAG)))
            assertFalse(followed, "espera a que toque Seguir")
            onNodeWithTag("actualizar-seguir").performClick()
            esperar("siguió") { followed }
        } finally { g.repo.close(); http.stop(0) }
    }

    @Test
    fun alAbrirDiceQueSeActualizo() {
        for ((o, text) in listOf(UpdateOutcome(true, "✅ Vitrina POS se actualizó a la 1.113.0") to "✅ Vitrina POS se actualizó a la 1.113.0",
            UpdateOutcome(false, "Se canceló la instalación. Sigues en la 1.112.0.") to "Se canceló la instalación. Sigues en la 1.112.0.")) runDesktopComposeUiTest(1280, 800) {
            val (g, p) = graph("act-abrir")
            p.outcome = o
            var app: AppState? = null
            try {
                mainClock.autoAdvance = false
                setContent { App(g) { a -> app = a; a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home) } }
                esperar("el aviso: $text") { app?.lastToast == text }
                assertNull(p.takeUpdateOutcome(), "se dice una sola vez")
                // Captura con el aviso ya dibujado arriba.
                System.getProperty("screenshots")?.let { dir ->
                    esperar("el aviso en pantalla") { has(hasText(text, substring = true)) }
                    // El aviso va en su propia capa (arriba de todo): se captura esa capa.
                    mainClock.advanceTimeBy(500) // la pastilla entra con una animación corta
                    val img = onRoot().captureToImage().toAwtImage()
                    javax.imageio.ImageIO.write(img, "png", File(dir, if (o.updated) "actualizar-6-se-actualizo.png" else "actualizar-7-cancelada.png"))
                }
            } finally { g.repo.close() }
        }
    }

    // ---------------- Capturas (como la maqueta) ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, d: Float, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        if (System.getProperty("screenshots") == null) return
        val (g, p) = graph("act-shots")
        val u = AppUpdate("1.113.0", "Lo nuevo de esta versión: la app se instala sola y se vuelve a abrir.", false, "Vitrina.POS-1.113.0.msi", "http://127.0.0.1:1/f", 111_000_000, "")
        fun shot(name: String, setup: (AppState) -> Unit) = scene(name, 1280, 820, 1.4f) {
            App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home); a.update = u; a.showUpdate = true; setup(a) }
        }
        try {
            shot("actualizar-1-antes") { }
            shot("actualizar-2-instalando-windows") { it.updateHandoff = UpdateHandoff("Instalando… Windows te va a pedir permiso: toca Sí. La app se cierra y se abre sola en un momento.", false) { null } }
            p.note = "Al terminar de bajar, Vitrina POS se cierra, se reemplaza en Aplicaciones y se vuelve a abrir sola. No hay que arrastrar nada."
            shot("actualizar-3-antes-mac") { }
            shot("actualizar-4-instalando-mac") { it.updateHandoff = UpdateHandoff("Instalando… La app se cierra y se abre sola en un momento.", false) { null } }
            shot("actualizar-5-mac-seguir") { it.updateHandoff = UpdateHandoff(MAC_DRAG, true) { null } }
        } finally { g.repo.close() }
    }

    private companion object {
        const val MAC_DRAG = "Esta Mac no deja reemplazarla sola. Al tocar Seguir, la app se cierra y se abre la ventana: arrastra Vitrina POS a " +
            "Aplicaciones (reemplázala). Cuando termines, se abre sola."
    }
}
