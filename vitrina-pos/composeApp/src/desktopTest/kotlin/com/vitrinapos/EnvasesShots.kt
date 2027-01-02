package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.EnvasesUiTest.Companion.fillCart
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EnvaseQty
import com.vitrinapos.data.Envases
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.adjustEnvases
import com.vitrinapos.data.envaseTicketForSale
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.EnvasePreview
import com.vitrinapos.ui.screens.TicketPreview
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Envases retornables (la maqueta aprobada), en la computadora (1440×900) y el celular (412×892): Cobrar con el depósito de
 * cada producto y "¿Trajo envases?", la pantalla Envases con el camión, "Devolver envases", "Lleva envase" y el ticket.
 *   ./gradlew :composeApp:desktopTest --tests '*EnvasesShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class EnvasesShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                setup(app)
            }
        }.use { sc ->
            var t = 0L
            repeat(140) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val sh = EnvasesUiTest.shop("envases-shots")
        val g = sh.g
        val r = g.repo
        // La pantalla Envases como en la maqueta: lo que está en la calle, los vacíos, 9 rotos este mes y el camión escrito.
        runBlocking {
            r.openCashSession(500_000)
            val one = r.db.envaseQueries.types().executeAsList().first { it.name.startsWith("Casco One") }.id
            r.adjustEnvases(sh.casco, Envases.STREET, 180, Envases.COUNT)
            r.adjustEnvases(one, Envases.STREET, 64, Envases.COUNT)
            r.adjustEnvases(sh.botella, Envases.STREET, 52, Envases.COUNT)
            r.adjustEnvases(sh.huacal, Envases.STREET, 16, Envases.COUNT)
            r.adjustEnvases(sh.casco, Envases.EMPTY, 201, Envases.COUNT)
            r.adjustEnvases(sh.casco, Envases.EMPTY, 192, Envases.BROKEN)
            r.adjustEnvases(one, Envases.EMPTY, 48, Envases.COUNT)
            r.adjustEnvases(sh.botella, Envases.EMPTY, 24, Envases.COUNT)
            r.adjustEnvases(sh.huacal, Envases.EMPTY, 11, Envases.COUNT)
        }
        val shots = listOf<Triple<String, (AppState) -> Unit, () -> Unit>>(
            Triple("3a-envases-en-la-caja", { a -> a.fillCart(sh, brought = 12); a.selectTab(Screen.Pos); a.open(Screen.Checkout) }, {}),
            Triple("3b-control-de-envases", { a -> a.selectTab(Screen.More); a.open(Screen.Suppliers); a.open(Screen.Envases) }, { EnvasePreview.given = "240"; EnvasePreview.received = "288" }),
            Triple("3c-devolver-envases", { a -> a.selectTab(Screen.Pos) }, { EnvasePreview.returnOpen = true }),
            Triple("3d-vender-con-envases", { a -> a.fillCart(sh, brought = 12); a.selectTab(Screen.Pos) }, {}),
            Triple("3e-lleva-envase", { a -> a.selectTab(Screen.Catalog); a.open(Screen.ProductForm(sh.presidente)) }, {}),
        )
        val guideNames = mapOf(
            "3a-envases-en-la-caja-pc" to "envases-caja-pc", "3a-envases-en-la-caja-cel" to "envases-caja-celular", "3b-control-de-envases-pc" to "envases-control-pc",
            "3b-control-de-envases-cel" to "envases-control-celular", "3c-devolver-envases-cel" to "envases-devolver-celular", "3e-lleva-envase-pc" to "envases-producto-pc",
        )
        try {
            for ((name, setup, pre) in shots) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
                if (name == "3e-lleva-envase" && suffix == "cel") continue
                EnvasePreview.reset(); pre()
                val h = if (name.startsWith("3e")) 1500 else if (suffix == "cel" && name.startsWith("3a")) 1700 else if (suffix == "cel" && name.startsWith("3b")) 1300 else size.second
                if (dir != null) shot(g, size.first, h, if (suffix == "pc") 1.4f else 2f, setup) { img ->
                    File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gn = guideNames["$name-$suffix"]
                if (guia != null && gn != null) { EnvasePreview.reset(); pre(); shot(g, size.first, h, 1f, setup) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                } }
            }
            // El ticket de la venta de la maqueta (80 mm).
            val saleId = runBlocking {
                val pres = r.productById(sh.presidente)!!
                val ref = r.productById(sh.refresco)!!
                r.recordSale(listOf(CartLine.of(pres, 12.0), CartLine.of(ref, 6.0)), r.db.clientQueries.selectById(sh.juan).executeAsOne(), 0, PaymentMethods.CASH, 310_000, null,
                    envases = listOf(EnvaseQty(sh.casco, 12, 12, 2_500), EnvaseQty(sh.botella, 6, 0, 2_000)))
            }
            val sale = runBlocking { r.saleById(saleId)!! }
            val items = runBlocking { r.saleItems(saleId) }
            val env = r.envaseTicketForSale(saleId, sale.clientId)
            for (mm in listOf(80, 58)) {
                val ticket = Ticket.forSale(r.settings.value.copy(paperWidthMm = mm), sale, items, envases = env)
                dir?.let { File(it, "3f-ticket-${mm}mm.txt").writeText(ticket.preview()) }
                @OptIn(ExperimentalComposeUiApi::class)
                ImageComposeScene(if (mm == 80) 760 else 600, 1500, Density(2f)) {
                    VitrinaTheme(dark = false) {
                        Box(Modifier.fillMaxSize().background(Color(0xFFE9ECEB)), contentAlignment = Alignment.TopCenter) {
                            androidx.compose.material3.Surface(color = Color.White, modifier = Modifier.padding(12.dp)) { TicketPreview(ticket, Modifier.padding(12.dp)) }
                        }
                    }
                }.use { sc ->
                    sc.render(0).close()
                    sc.render(100_000_000).use { img ->
                        dir?.let { File(it, "3f-ticket-${mm}mm.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                        if (mm == 80) guia?.let { gd -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(gd, "envases-ticket.webp").writeBytes(it.bytes) } }
                    }
                }
            }
            if (dir != null) {
                runBlocking { r.updateSettings { it.copy(themeMode = "DARK") } }
                EnvasePreview.reset(); EnvasePreview.given = "240"; EnvasePreview.received = "288"
                shot(g, 412, 1300, 2f, { a -> a.selectTab(Screen.More); a.open(Screen.Envases) }) { img -> File(dir, "3b-control-de-envases-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            EnvasePreview.reset()
            g.repo.close()
        }
    }
}
