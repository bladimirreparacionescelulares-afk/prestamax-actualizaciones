package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Capturas del logo en el panel lateral (maqueta maq-cuenta, A1: masajes y una tienda) y de la barra de abajo con 5 (B).
 *   ./gradlew :composeApp:desktopTest --tests '*LogoPanelShots*' -Dscreenshots=CARPETA
 */
class LogoPanelShots {
    private fun logoFile(text: String, color: Color): File {
        val img = BufferedImage(400, 240, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = color; g.font = Font(Font.SANS_SERIF, Font.BOLD, 72)
        val w = g.fontMetrics.stringWidth(text); g.drawString(text, (400 - w) / 2, 150); g.dispose()
        return File.createTempFile("logo", ".png").also { ImageIO.write(img, "png", it) }
    }

    private fun graph(tag: String, type: String, name: String, logo: File?, taller: Boolean? = null): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        val p = DesktopPlatform()
        Repository(p).apply {
            runBlocking {
                val t = com.vitrinapos.data.BusinessType.valueOf(type)
                val img = logo?.let { importImage(it, "logo") }
                saveSettings(t.apply(settings.value).copy(businessName = name, onboarded = true, currencySymbol = "RD$", logoPath = img).let { s -> taller?.let { s.copy(modTaller = it) } ?: s })
                saveUser(null, "Daniela Moronta", "2468", Roles.ADMIN, true)
            }
            close()
        }
        return AppGraph(p)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, name: String, w: Int, h: Int, d: Float, setup: (AppState) -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) {
            App(g) { a -> a.repo.currentUser.value = g.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(a) }
        }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        if (System.getProperty("screenshots") == null) return
        val spa = graph("logo-spa", "SPA", "Spa Armonía", logoFile("SPA", Color(0x7a2a5a)))
        shot(spa, "logo-panel-masajes-pc", 1280, 720, 1.4f) { it.selectTab(Screen.Home) }
        shot(spa, "logo-panel-masajes-celular", 412, 860, 2f) { it.selectTab(Screen.Home); it.moduleMenuOpen = true }
        spa.repo.close()
        val shop = graph("logo-tienda", "PHONES", "Bladi Tech Celular", logoFile("BT", Color(0x0E7C66)))
        shot(shop, "logo-panel-tienda-pc", 1280, 720, 1.4f) { it.selectTab(Screen.Home) }
        shop.repo.close()
        val colmado = graph("barra-colmado", "COLMADO", "Colmado La Esquina", null)
        shot(colmado, "barra-abajo-sin-taller", 412, 860, 2f) { it.selectTab(Screen.Home) }
        colmado.repo.close()
        // Atrás en el celular: Membresías (masajes) y Ventas (tienda) con su flecha arriba y la barra de abajo.
        val spa2 = graph("atras-spa", "SPA", "Spa Armonía", null)
        shot(spa2, "atras-membresias-celular", 412, 860, 2f) { it.selectTab(Screen.Home); it.selectTab(Screen.Memberships) }
        spa2.repo.close()
        val shop2 = graph("atras-tienda", "PHONES", "Bladi Tech Celular", null)
        shot(shop2, "atras-ventas-celular", 412, 860, 2f) { it.selectTab(Screen.Pos); it.selectTab(Screen.SalesHistory) }
        shop2.repo.close()
        val nologo = graph("sin-logo", "SPA", "Spa Sin Logo", null)
        shot(nologo, "panel-sin-logo-masajes-pc", 1280, 720, 1.4f) { it.selectTab(Screen.Home) }
        nologo.repo.close()
    }
}
