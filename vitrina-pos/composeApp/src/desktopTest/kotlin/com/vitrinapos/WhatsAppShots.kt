package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.ui.screens.FiadoDraft
import com.vitrinapos.ui.screens.FiadoNewPreview
import com.vitrinapos.ui.screens.FiadoPreview
import com.vitrinapos.ui.screens.WhatsAppPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * WhatsApp automático (la maqueta aprobada), en la computadora (1440) y el celular (412): Configuración conectado y sin
 * conectar, el permiso del cliente en el nuevo fiado y en su ficha, y la fila en Configuración.
 *   ./gradlew :composeApp:desktopTest --tests '*WhatsAppShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class WhatsAppShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                setup(app)
            }
        }.use { sc ->
            var t = 0L
            repeat(120) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            sc.render(t).use(out)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val sh = FiadosUiTest.shop("wa-shots")
        val g = sh.g
        val today = Time.local(Time.now()).date
        val maria = g.repo.db.clientQueries.selectAll().executeAsList().single { it.name == "María Pérez" }
        val draft = FiadoDraft(name = "María Pérez", phone = "809-555-0142", doc = "001-1234567-8", email = "maria@correo.do", refName = "Pedro Pérez", refPhone = "829-555-0199",
            first = DatePick.format(Fiados.firstDue(today, Fiados.WEEKLY, 5)), waOptIn = true)
        data class S(val name: String, val pc: Boolean, val cel: Boolean, val pcH: Int, val celH: Int, val pre: () -> Unit, val setup: (AppState) -> Unit)
        val shots = listOf(
            S("1-conectado", true, true, 1000, 2300, { WhatsAppPreview.cloud = true; WhatsAppPreview.status = WhatsAppUiTest.connected() }, { a -> a.open(Screen.WhatsAppSettings) }),
            S("2-sin-conectar", true, true, 940, 2000, { WhatsAppPreview.cloud = true }, { a -> a.open(Screen.WhatsAppSettings) }),
            S("3-permiso-fiado", true, true, 940, 1100, { FiadoNewPreview.step = 0; FiadoNewPreview.draft = draft }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("4-permiso-cliente", false, true, 940, 1100, {}, { a -> a.open(Screen.ClientForm(maria.id)) }),
            S("5-configuracion", false, true, 940, 1500, {}, { a -> a.open(Screen.Settings) }),
            S("6-sin-nube", false, true, 940, 1200, {}, { a -> a.open(Screen.WhatsAppSettings) }),
        )
        val guideNames = mapOf("1-conectado-pc" to "whatsapp-conectado-pc", "2-sin-conectar-cel" to "whatsapp-sin-conectar-celular", "3-permiso-fiado-cel" to "whatsapp-permiso-celular")
        try {
            for (s in shots) for ((suffix, on) in listOf("pc" to s.pc, "cel" to s.cel)) {
                if (!on) continue
                val (w, h) = if (suffix == "pc") 1440 to s.pcH else 412 to s.celH
                fun reset() { FiadoPreview.reset(); FiadoNewPreview.reset(); WhatsAppPreview.reset(); s.pre() }
                if (dir != null) { reset(); shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.setup) { img -> File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
                val gn = guideNames["${s.name}-$suffix"]
                if (guia != null && gn != null) { reset(); shot(g, w, h, 1f, s.setup) { img -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) } } }
            }
            if (dir != null) {
                runBlocking { g.repo.updateSettings { it.copy(themeMode = "DARK") } }
                WhatsAppPreview.reset(); WhatsAppPreview.cloud = true; WhatsAppPreview.status = WhatsAppUiTest.connected()
                shot(g, 1440, 1000, 1.4f, { a -> a.open(Screen.WhatsAppSettings) }) { img -> File(dir, "1-conectado-pc-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            FiadoPreview.reset(); FiadoNewPreview.reset(); WhatsAppPreview.reset()
            g.repo.close()
        }
    }
}
