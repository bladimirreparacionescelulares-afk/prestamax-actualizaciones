package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.fiadoRow
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.ui.screens.FiadoDraft
import com.vitrinapos.ui.screens.FiadoExtraLine
import com.vitrinapos.ui.screens.FiadoMorePreview
import com.vitrinapos.ui.screens.FiadoNewPreview
import com.vitrinapos.ui.screens.FiadoPreview
import com.vitrinapos.ui.screens.FiadoRoutePreview
import com.vitrinapos.ui.screens.fiadoStatementPdf
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Fiados de equipos, mejoras (90), como en la maqueta aprobada, en la computadora (1440) y el celular (412): revisar al cliente,
 * las reglas por tipo de equipo, varios productos y el vendedor, recuperar, anular quedándose una parte, la tarjeta de Inicio,
 * la ruta de cobro, los reportes nuevos, la configuración y el estado de cuenta en PDF.
 *   ./gradlew :composeApp:desktopTest --tests '*FiadosMejorasShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class FiadosMejorasShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, out: (Image) -> Unit) {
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
        val sh = FiadosUiTest.shop("fiados-mejoras-shots")
        val g = sh.g
        val today = Time.local(Time.now()).date
        FiadosMejorasUiTest.accessories(g)
        // Ana con 12 días de atraso ("No fiar"), reglas, comisión 3 %, resumen encendido, Luis cobrador de José.
        FiadosMejorasUiTest.lateBy(g, sh.ana, 12)
        val luisUser = runBlocking { g.repo.saveUser(null, "Luis Pérez", "2468", Roles.CASHIER, true) }
        runBlocking {
            g.repo.saveFiadoConf(g.repo.fiadoConfNow().cfg.copy(commissionPct = 3.0, dailySummary = true, earlyDiscount = true, earlyPct = 50,
                rules = listOf(Fiados.DeviceRule(Fiados.IPHONE, 0, 40, 12), Fiados.DeviceRule(Fiados.SAMSUNG, 3_000_000, 30, 12), Fiados.DeviceRule("", 0, 25, 16))))
            g.repo.db.fiadoQueries.setCollector(luisUser, "Luis Pérez", g.repo.db.fiadoQueries.byId(sh.jose).executeAsOne().events, Time.now(), sh.jose)
            listOf(sh.ana to "Calle 5 #12, Los Mina", sh.jose to "Av. Venezuela 45", sh.maria to "Calle Duarte 8").forEach { (id, addr) ->
                val cl = g.repo.db.clientQueries.selectById(g.repo.db.fiadoQueries.byId(id).executeAsOne().clientId!!).executeAsOne()
                g.repo.db.clientQueries.update(cl.name, cl.phone, cl.email, cl.docId, addr, cl.notes, cl.id)
            }
            val ana = g.repo.db.fiadoQueries.byId(sh.ana).executeAsOne()
            g.repo.applyLocal(Op.SaveClientMsg(ana.clientId, ana.id, "18295550110", "¿Puedo pagar el viernes?"))
            // Un fiado saldado con su comisión (Pedro, del shop, ya estaba saldado sin comisión): se le pone la del vendedor.
            g.repo.db.fiadoQueries.listAll().executeAsList().filter { it.status == Fiados.PAID }.forEach {
                g.repo.db.fiadoQueries.setPeople(luisUser, "Luis Pérez", 3.0, null, "", "", Time.now(), it.id)
                g.repo.db.fiadoQueries.setCommission(Fiados.commissionOf(it.price, 3.0), Time.now(), it.id)
                g.repo.sqlNow("UPDATE fiado SET closedAt = ${Time.now()} WHERE id = ${it.id}")
            }
        }
        val anaF = g.repo.db.fiadoQueries.byId(sh.ana).executeAsOne()
        val mariaF = g.repo.db.fiadoQueries.byId(sh.maria).executeAsOne()
        val ip = g.repo.db.productQueries.selectActive().executeAsList().first { it.name.startsWith("iPhone") }
        val first = DatePick.format(Fiados.firstDue(today, Fiados.WEEKLY, 5))
        data class S(val name: String, val pc: Boolean, val cel: Boolean, val pcH: Int, val celH: Int, val pre: () -> Unit, val setup: (AppState) -> Unit)
        val shots = listOf(
            S("1a-paso1-no-fiar", false, true, 940, 1100, { FiadoNewPreview.step = 0; FiadoNewPreview.draft = FiadoDraft(clientId = anaF.clientId, name = "Ana Gómez", phone = anaF.clientPhone) },
                { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("1b-paso1-buen-pagador", true, true, 940, 1100, { FiadoNewPreview.step = 0; FiadoNewPreview.draft = FiadoDraft(clientId = mariaF.clientId, name = "María Pérez", phone = mariaF.clientPhone) },
                { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("2a-paso3-regla", true, true, 940, 1300, { FiadoNewPreview.step = 2; FiadoNewPreview.draft = FiadoDraft(name = "Carla Núñez", phone = "8095550160", productId = ip.id,
                device = ip.name, serialized = true, serial = "353912110000012", price = 4_500_000, down = 1_000_000, count = 12, first = first) },
                { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("2b-config-reglas", true, true, 2300, 3600, {}, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoSettings) }),
            S("3-paso2-varios-productos", true, true, 940, 1150, { FiadoNewPreview.step = 1; FiadoNewPreview.draft = FiadoDraft(name = "Carla Núñez", phone = "8095550160",
                productId = sh.a15, device = "Galaxy A15 128 GB", serialized = true, serial = "356789012345679", price = 2_250_000, down = 450_000,
                extras = listOf(FiadoExtraLine(0, "Protector 9H", 1.0, 25_000), FiadoExtraLine(0, "Cargador 25W", 1.0, 27_500))) },
                { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoNew()) }),
            S("4-recuperar", true, true, 940, 1100, { FiadoMorePreview.sheet = "recuperar" }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.ana)) }),
            S("5-anular-parte", true, true, 940, 1100, { FiadoMorePreview.sheet = "anular" }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.luis)) }),
            S("6-inicio", true, true, 940, 1100, {}, { a -> a.selectTab(Screen.Home) }),
            S("7-tablero-para-cobrar", true, false, 940, 892, { FiadoPreview.filter = "cobrar" }, { a -> a.selectTab(Screen.Fiados) }),
            S("8a-ruta", true, true, 940, 1000, { FiadoRoutePreview.collector = null }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoRoute) }),
            S("8b-cerrar-ruta", false, true, 940, 1000, { FiadoRoutePreview.closing = true }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoRoute) }),
            S("9-reportes", true, true, 1300, 2200, {}, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoReports) }),
            S("10-ficha-historial", true, true, 940, 2200, {}, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.ana)) }),
            S("11-estado-de-cuenta", false, true, 940, 1000, { FiadoMorePreview.sheet = "estado" }, { a -> a.selectTab(Screen.Fiados); a.open(Screen.FiadoDetail(sh.maria)) }),
        )
        val guideNames = mapOf("1a-paso1-no-fiar-cel" to "fiados-no-fiar-celular", "2a-paso3-regla-cel" to "fiados-regla-equipo-celular",
            "2b-config-reglas-pc" to "fiados-config-mejoras-pc", "3-paso2-varios-productos-cel" to "fiados-varios-productos-celular",
            "4-recuperar-cel" to "fiados-recuperar-celular", "5-anular-parte-cel" to "fiados-anular-parte-celular", "6-inicio-cel" to "fiados-inicio-celular",
            "8a-ruta-cel" to "fiados-ruta-celular", "9-reportes-pc" to "fiados-reportes-mejoras-pc")
        try {
            for (s in shots) for ((suffix, on) in listOf("pc" to s.pc, "cel" to s.cel)) {
                if (!on) continue
                val (w, h) = if (suffix == "pc") 1440 to s.pcH else 412 to s.celH
                fun reset() { FiadoPreview.reset(); FiadoNewPreview.reset(); FiadoMorePreview.reset(); FiadoRoutePreview.reset(); s.pre() }
                if (dir != null) { reset(); shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.setup) { img -> File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
                val gn = guideNames["${s.name}-$suffix"]
                if (guia != null && gn != null) { reset(); shot(g, w, h, 1f, s.setup) { img -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) } } }
            }
            // El estado de cuenta en PDF (la primera hoja como imagen).
            var pdf: File? = null
            shot(g, 600, 400, 1f, { a -> a.selectTab(Screen.Fiados); pdf = runBlocking { a.fiadoStatementPdf(a.repo.fiadoRow(sh.maria)!!) } }) { }
            pdf?.let { f ->
                org.apache.pdfbox.Loader.loadPDF(f).use { doc ->
                    val img = org.apache.pdfbox.rendering.PDFRenderer(doc).renderImageWithDPI(0, 110f)
                    dir?.let { javax.imageio.ImageIO.write(img, "png", File(it, "12-estado-de-cuenta-pdf.png")) }
                    guia?.let { gd ->
                        val bytes = java.io.ByteArrayOutputStream().also { o -> javax.imageio.ImageIO.write(img, "png", o) }.toByteArray()
                        Image.makeFromEncoded(bytes).encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(gd, "fiados-estado-de-cuenta-pdf.webp").writeBytes(it.bytes) }
                    }
                }
            }
        } finally {
            FiadoPreview.reset(); FiadoNewPreview.reset(); FiadoMorePreview.reset(); FiadoRoutePreview.reset()
            g.repo.close()
        }
    }

    private fun com.vitrinapos.data.Repository.sqlNow(q: String) { driver.execute(null, q, 0) }
}
