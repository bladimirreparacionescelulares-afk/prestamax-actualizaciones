package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Signature
import com.vitrinapos.data.Time
import com.vitrinapos.data.fiadoRow
import com.vitrinapos.data.signFiado
import com.vitrinapos.data.logFiado
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.ui.screens.FiadoDraft
import com.vitrinapos.ui.screens.FiadoNewPreview
import com.vitrinapos.ui.screens.FiadoPreview
import com.vitrinapos.ui.screens.fiadoContractPdf
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Fiados de equipos (la maqueta aprobada), en la computadora (1440×940) y el celular (412×892): el tablero, los 4 pasos del
 * nuevo fiado, la ficha, cobrar, reportes, la configuración, Por cobrar y el contrato en PDF.
 *   ./gradlew :composeApp:desktopTest --tests '*FiadosShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class FiadosShots {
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

    /** Una firma de mano de mentira (para el contrato de las capturas). */
    private fun sign(word: Int): String = Signature.encode(listOf((0..40).map { i ->
        Signature.Pt(i * 9f, 60f + 28f * kotlin.math.sin(i / (2.5f + word)) + if (i % 7 == 0) -10f else 0f)
    }, (0..12).map { i -> Signature.Pt(120f + i * 14f, 40f + i * 3f) }), 400f)

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val sh = FiadosUiTest.shop("fiados-shots")
        val g = sh.g
        val today = Time.local(Time.now()).date
        runBlocking {
            g.repo.signFiado(sh.maria, sign(0), sign(2))
            g.repo.logFiado(sh.maria, Fiados.EV_WHATSAPP, "\"Mañana vence tu cuota\"")
            g.repo.logFiado(sh.maria, Fiados.EV_EMAIL, "Recibo cuota 6")
        }
        val draft = FiadoDraft(name = "María Pérez", phone = "809-555-0142", doc = "001-1234567-8", email = "maria@correo.do", refName = "Pedro Pérez", refPhone = "829-555-0199",
            productId = sh.a15, device = "Galaxy A15 128 GB", serialized = true, serial = "356789012345679", price = 2_250_000, down = 450_000, freq = Fiados.WEEKLY, day = 5,
            count = 16, rate = "10", lateFee = 5_000, grace = 1, first = DatePick.format(Fiados.firstDue(today, Fiados.WEEKLY, 5)))
        data class S(val name: String, val pc: Boolean, val cel: Boolean, val pcH: Int, val celH: Int, val pre: () -> Unit, val setup: (AppState) -> Unit)
        val shots = listOf(
            S("1-tablero", true, true, 940, 1500, {}, { a -> a.selectTab(Screen.Fiados) }),
            S("2a-paso1-cliente", false, true, 940, 892, { FiadoNewPreview.step = 0; FiadoNewPreview.draft = draft.copy(name = "María Pérez") }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("2b-paso2-equipo", true, false, 940, 892, { FiadoNewPreview.step = 1; FiadoNewPreview.draft = draft }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("2c-paso3-cuotas", true, true, 940, 1500, { FiadoNewPreview.step = 2; FiadoNewPreview.draft = draft }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("2d-paso4-contrato", true, false, 1000, 892, { FiadoNewPreview.step = 3; FiadoNewPreview.draft = draft.copy(signClient = sign(0)) }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("3-ficha", true, true, 940, 1700, {}, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.maria)) }),
            S("3b-ficha-atrasado", true, false, 940, 892, {}, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.ana)) }),
            S("4-cobrar", false, true, 940, 892, { FiadoPreview.collectFor = sh.maria }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.maria)) }),
            S("4b-cobrar-atrasado", true, false, 940, 892, { FiadoPreview.collectFor = sh.ana }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.ana)) }),
            S("5-reportes", true, true, 940, 1300, {}, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoReports) }),
            S("6-configuracion", true, false, 1500, 892, {}, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoSettings) }),
            S("7-por-cobrar", true, false, 940, 892, {}, { a -> a.selectTab(Screen.Receivables) }),
            S("8-recordar-a-todos", true, false, 940, 892, { FiadoPreview.remindQueue = true }, { a -> a.selectTab(Screen.Fiados) }),
            // Saldar antes con descuento (encendido al 50 %) y la hora de los recordatorios.
            S("6b-configuracion-saldar", true, true, 1000, 2100, { runBlocking { g.repo.saveFiadoConf(Fiados.Config(earlyDiscount = true, earlyPct = 50)) } },
                { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoSettings) }),
            S("10-saldar-descuento", true, true, 940, 1000, { FiadoPreview.payoffFor = sh.maria }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.maria)) }),
            S("10b-saldar-atrasado", false, true, 940, 1000, { FiadoPreview.payoffFor = sh.ana }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.ana)) }),
        )
        val guideNames = mapOf("1-tablero-pc" to "fiados-tablero-pc", "1-tablero-cel" to "fiados-tablero-celular", "2a-paso1-cliente-cel" to "fiados-nuevo-cliente-celular",
            "2c-paso3-cuotas-pc" to "fiados-nuevo-cuotas-pc", "2d-paso4-contrato-pc" to "fiados-nuevo-contrato-pc", "3-ficha-pc" to "fiados-ficha-pc",
            "3-ficha-cel" to "fiados-ficha-celular", "4-cobrar-cel" to "fiados-cobrar-celular", "5-reportes-pc" to "fiados-reportes-pc", "6-configuracion-pc" to "fiados-configuracion-pc",
            "6b-configuracion-saldar-pc" to "fiados-saldar-y-hora-pc", "10-saldar-descuento-cel" to "fiados-saldar-descuento-celular")
        try {
            for (s in shots) for ((suffix, on) in listOf("pc" to s.pc, "cel" to s.cel)) {
                if (!on) continue
                val (w, h) = if (suffix == "pc") 1440 to s.pcH else 412 to s.celH
                if (dir != null) { FiadoPreview.reset(); FiadoNewPreview.reset(); s.pre()
                    shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.setup) { img -> File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
                val gn = guideNames["${s.name}-$suffix"]
                if (guia != null && gn != null) { FiadoPreview.reset(); FiadoNewPreview.reset(); s.pre()
                    shot(g, w, h, 1f, s.setup) { img -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) } } }
            }
            // El contrato en PDF (la primera hoja como imagen).
            var pdf: File? = null
            shot(g, 600, 400, 1f, { a -> a.selectTab(Screen.Fiados); pdf = runBlocking { a.fiadoContractPdf(a.repo.fiadoRow(sh.maria)!!) } }) { }
            pdf?.let { f ->
                org.apache.pdfbox.Loader.loadPDF(f).use { doc ->
                    val img = org.apache.pdfbox.rendering.PDFRenderer(doc).renderImageWithDPI(0, 110f)
                    dir?.let { javax.imageio.ImageIO.write(img, "png", File(it, "9-contrato-pdf.png")); f.copyTo(File(it, "9-contrato.pdf"), overwrite = true) }
                    guia?.let { gd ->
                        val bytes = java.io.ByteArrayOutputStream().also { o -> javax.imageio.ImageIO.write(img, "png", o) }.toByteArray()
                        Image.makeFromEncoded(bytes).encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(gd, "fiados-contrato-pdf.webp").writeBytes(it.bytes) }
                    }
                }
            }
            if (dir != null) {
                runBlocking { g.repo.updateSettings { it.copy(themeMode = "DARK") } }
                FiadoPreview.reset()
                shot(g, 412, 1500, 2f, { a -> a.selectTab(Screen.Fiados) }) { img -> File(dir, "1-tablero-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                shot(g, 1440, 940, 1.4f, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.maria)) }) { img -> File(dir, "3-ficha-pc-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            FiadoPreview.reset(); FiadoNewPreview.reset()
            g.repo.close()
        }
    }
}
