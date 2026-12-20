package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.DeviceTypes
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.ImeiLookup
import com.vitrinapos.ui.screens.WorkshopPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Taller: copiar el IMEI, el teléfono y el correo de la orden con el icono de copiar, y "Consultar" el IMEI en páginas
 * gratis (se copia y se abre la página; la de Apple solo para equipos de Apple). Con -Dscreenshots=CARPETA guarda las
 * capturas de la orden y del menú abierto, en la computadora y en el celular.
 */
@OptIn(ExperimentalTestApi::class)
class TallerCopiarTest {

    /** Las páginas "se abren" sin abrir el navegador de verdad. */
    private class SinNavegador(base: com.vitrinapos.platform.Platform) : com.vitrinapos.platform.Platform by base {
        val opened = mutableListOf<String>()
        override fun openUrl(url: String): Boolean { opened += url; return true }
    }

    /** Un portapapeles de mentira, para ver qué se copió. */
    private class Portapapeles : ClipboardManager {
        var text: String? = null
        override fun getText(): AnnotatedString? = text?.let(::AnnotatedString)
        override fun setText(annotatedString: AnnotatedString) { text = annotatedString.text }
    }

    private class Data(val g: AppGraph, val iphone: Long, val samsung: Long, val laptop: Long)

    private fun graph(tag: String): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        val g = AppGraph(SinNavegador(DesktopPlatform()))
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$", requireCash = false))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = admin(g)
            val iphone = r.saveRepair(RepairDraft(clientName = "María Pérez", clientPhone = "8095550101", clientEmail = "maria.perez@gmail.com",
                brand = "Apple", model = "iPhone 13 Pro", serial = "356789101234567", color = "Azul", problem = "Pantalla rota", estimate = 650_000, deposit = 150_000))
            r.setRepairStatus(iphone, RepairStatus.REPAIRING)
            val samsung = r.saveRepair(RepairDraft(clientName = "Juan Gómez", clientPhone = "8295550202", brand = "Samsung", model = "Galaxy A54",
                serial = "351234567890123", problem = "No carga"))
            val laptop = r.saveRepair(RepairDraft(clientName = "Pedro Gil", deviceType = DeviceTypes.LAPTOP, brand = "HP", model = "Pavilion",
                serial = "5CD1234XYZ", problem = "No enciende"))
            Data(g, iphone, samsung, laptop)
        }
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }

    @Test
    fun paginasParaConsultar() {
        assertTrue(ImeiLookup.isApple("Apple", ""))
        assertTrue(ImeiLookup.isApple("", "iPhone XS Max"))
        assertTrue(ImeiLookup.isApple("", "IPAD Air"))
        assertFalse(ImeiLookup.isApple("Samsung", "Galaxy A54"))
        assertEquals(listOf("imei.info", "checkcoverage.apple.com", "swappa.com"),
            ImeiLookup.sites("Apple", "iPhone 13").map { it.url.substringAfter("//").removePrefix("www.").substringBefore('/') })
        assertEquals(listOf(ImeiLookup.MODEL, ImeiLookup.BLACKLIST), ImeiLookup.sites("Samsung", "A54"))
        // Celular: siempre; otro equipo: solo con una serie de 15 números (un IMEI).
        assertTrue(ImeiLookup.canLookUp(DeviceTypes.PHONE, "356789101234567"))
        assertFalse(ImeiLookup.canLookUp(DeviceTypes.PHONE, " "))
        assertFalse(ImeiLookup.canLookUp(DeviceTypes.LAPTOP, "5CD1234XYZ"))
        assertTrue(ImeiLookup.canLookUp(DeviceTypes.TABLET, "356789101234567"))
    }

    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) throw AssertionError("No salió: $what")
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }

    private fun ComposeUiTest.start(g: AppGraph, clip: Portapapeles, setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clip) {
                App(g) { a -> a.repo.currentUser.value = admin(g); a.selectTab(Screen.Taller); app = a; setup(a) }
            }
        }
        settle()
        return app!!
    }

    @Test
    // Alta: con la tarjeta de fotos, el cliente queda más abajo y tocarlo fuera de la vista desplazaba la orden a mitad del clic.
    fun copiarYConsultarEnLaOrden() = runDesktopComposeUiTest(1280, 1400) {
        val d = graph("taller-copiar")
        val clip = Portapapeles()
        val app = start(d.g, clip) { it.open(Screen.RepairDetail(d.iphone)) }
        until("la orden") { has(hasText("IMEI\u00A0356789101234567", substring = true)) }

        // El icono al lado del IMEI copia solo el número.
        onAllNodes(hasContentDescription("Copiar") and hasClickAction(), useUnmergedTree = false)[0].performClick(); settle()
        assertEquals("356789101234567", clip.text)
        until("aviso del IMEI") { app.lastToast == "IMEI copiado" }

        // El teléfono y el correo, cada uno en su línea; tocar el texto copia y no abre el cliente.
        onAllNodes(hasText("maria.perez@", substring = true) and hasClickAction()).onFirst().performClick(); settle()
        assertEquals("maria.perez@gmail.com", clip.text)
        until("aviso del correo") { app.lastToast == "Correo copiado" }
        assertEquals(Screen.RepairDetail(d.iphone), app.stack.last())
        onAllNodes(hasContentDescription("Copiar") and hasClickAction(), useUnmergedTree = false)[1].performClick(); settle()
        assertTrue(clip.text!!.filter { it.isDigit() }.endsWith("8095550101"), clip.text)
        until("aviso del teléfono") { app.lastToast == "Teléfono copiado" }
        assertEquals(Screen.RepairDetail(d.iphone), app.stack.last())
        assertTrue(has(hasText("WhatsApp")))

        // "Consultar": copia el IMEI y muestra las páginas; en un iPhone sale la de Apple.
        clip.text = null
        onAllNodes(hasText("Consultar") and hasClickAction()).onFirst().performClick()
        until("el menú") { has(hasText("IMEI copiado ✓ · solo pégalo en la página")) }
        settle()
        assertEquals("356789101234567", clip.text)
        assertTrue(has(hasText("Modelo y datos del equipo")))
        assertTrue(has(hasText("Garantía de Apple")))
        assertTrue(has(hasText("swappa.com · gratis, equipos de EE. UU.")))
        onAllNodes(hasText("Lista negra (reportado robado)")).onFirst().performClick(); settle()
        assertEquals(listOf("https://swappa.com/esn"), (d.g.platform as SinNavegador).opened)

        // Un Samsung: sin la de Apple.
        runOnIdle { app.back(); app.open(Screen.RepairDetail(d.samsung)) }
        until("la orden del Samsung") { has(hasText("IMEI\u00A0351234567890123", substring = true)) }
        onAllNodes(hasText("Consultar") and hasClickAction()).onFirst().performClick()
        until("el menú del Samsung") { has(hasText("Modelo y datos del equipo")) }
        settle()
        assertFalse(has(hasText("Garantía de Apple")))
        onAllNodes(hasText("Modelo y datos del equipo")).onFirst().performClick(); settle()

        // Una laptop con serie: se copia, pero sin "Consultar".
        runOnIdle { app.back(); app.open(Screen.RepairDetail(d.laptop)) }
        until("la orden de la laptop") { has(hasText("Serie\u00A05CD1234XYZ", substring = true)) }
        until("sin Consultar") { !has(hasText("Consultar")) }
        onAllNodes(hasContentDescription("Copiar") and hasClickAction(), useUnmergedTree = false)[0].performClick(); settle()
        assertEquals("5CD1234XYZ", clip.text)
        d.g.repo.close()
    }

    // ---------------- Capturas ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            sc.render(t).use { img -> dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
        }
    }

    /** Las capturas (con -Dscreenshots); sin carpeta igual se pinta, para ver que nada se rompe. */
    @Test
    fun capturas() {
        val d = graph("taller-copiar-shots")
        val g = d.g
        try {
            for ((suffix, size) in listOf("pc" to (1440 to 900), "celular" to (412 to 892))) {
                val (w, h) = size
                for (menu in listOf(false, true)) {
                    WorkshopPreview.lookup = menu
                    scene("taller-orden-${if (menu) "consultar" else "copiar"}-$suffix", w, h) {
                        App(g) { a -> a.repo.currentUser.value = admin(g); a.selectTab(Screen.Taller); a.open(Screen.RepairDetail(d.iphone)) }
                    }
                }
            }
        } finally {
            WorkshopPreview.lookup = false
            g.repo.close()
        }
    }
}
