package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Shop
import com.vitrinapos.ui.screens.DeliveryPreview
import com.vitrinapos.ui.screens.ShopPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Vitrina Pedidos (las maquetas d1 y d2), en la computadora (1440×900) y el celular (412×…): "Vender en la app" y el pedido
 * nuevo que llega de la app.
 *   ./gradlew :composeApp:desktopTest --tests '*VitrinaPedidosShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class VitrinaPedidosShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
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
        val (sh, malta) = VitrinaPedidosUiTest.shop("pedidos-app-shots")
        val g = sh.g
        val r = g.repo
        runBlocking {
            r.updateSettings {
                it.copy(
                    shopConfig = Shop.encode(VitrinaPedidosUiTest.allDay.copy(autoAccept = false, minimum = 50_000, freeFrom = 300_000,
                        transfer = true, transferInfo = "Banreservas 960-123456-7 · Súper La Esquina SRL",
                        zoneTimes = mapOf("Los Mina" to "40-60", "Villa Duarte" to "40-60", "Ensanche Ozama" to "50-70", "Alma Rosa" to "60-80"))),
                    deliveryZones = Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000), DeliveryZone("Villa Duarte", 10_000), DeliveryZone("Ensanche Ozama", 15_000),
                        DeliveryZone("Alma Rosa", 20_000))),
                )
            }
        }
        val id = VitrinaPedidosUiTest.webOrder(sh, malta)
        // Para la pantalla de la maqueta: el horario de verdad y "Aceptar pedidos solo" encendido (el pedido ya entró como nuevo).
        runBlocking { r.updateSettings { it.copy(shopConfig = Shop.encode(Shop.config(it).copy(hours = List(6) { "07:00-21:00" } + "08:00-13:00", autoAccept = true))) } }
        // El número de la maqueta (#58).
        r.driver.execute(null, "UPDATE delivery SET number = 58 WHERE id = $id", 0)
        ShopPreview.base = "https://vitrinapos.com/reservas"
        data class S(val name: String, val sizes: List<String>, val setup: (AppState) -> Unit, val pre: () -> Unit = {}, val tall: Int? = null)
        val shots = listOf(
            S("d1-vender-en-la-app", listOf("pc", "cel"), { a -> a.selectTab(Screen.More); a.open(Screen.ShopSettings) }, tall = 2300),
            S("d2-pedido-nuevo-de-la-app", listOf("pc"), { a -> a.selectTab(Screen.Deliveries) }, { DeliveryPreview.detailId = id }),
            S("d2-pedido-nuevo-de-la-app", listOf("cel"), { a -> a.selectTab(Screen.More); a.open(Screen.Deliveries); a.open(Screen.DeliveryDetail(id)) }, tall = 1500),
            S("d3-tablero-con-pedido-de-la-app", listOf("cel"), { a -> a.selectTab(Screen.More); a.open(Screen.Deliveries) }, tall = 1000),
        )
        val guideNames = mapOf("d1-vender-en-la-app-pc" to "vender-en-la-app-pc", "d1-vender-en-la-app-cel" to "vender-en-la-app-celular",
            "d2-pedido-nuevo-de-la-app-pc" to "pedido-de-la-app-pc")
        try {
            for (s in shots) for (suffix in s.sizes) {
                val (w, h0) = if (suffix == "pc") 1440 to 900 else 412 to 892
                val h = if (suffix == "cel") (s.tall ?: h0) else h0
                DeliveryPreview.reset(); s.pre()
                if (dir != null) shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.setup) { img ->
                    File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gn = guideNames["${s.name}-$suffix"]
                if (guia != null && gn != null) { DeliveryPreview.reset(); s.pre(); shot(g, w, h, 1f, s.setup) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                } }
            }
            if (dir != null) {
                val d = r.db.deliveryQueries.byId(id).executeAsOne()
                File(dir, "d4-papel-para-preparar-80mm.txt").writeText(com.vitrinapos.ui.screens.shopPrepTicket(r.settings.value.copy(paperWidthMm = 80), d,
                    r.db.shopQueries.orderOf(id).executeAsOneOrNull()).preview())
                File(dir, "d5-cartel-qr-80mm.txt").writeText(com.vitrinapos.ui.screens.shopPoster(r.settings.value.copy(paperWidthMm = 80), "https://vitrinapos.com/t/super-la-esquina").preview())
            }
        } finally {
            DeliveryPreview.reset(); ShopPreview.reset()
            g.repo.close()
        }
    }
}
