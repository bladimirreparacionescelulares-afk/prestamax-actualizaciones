package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.linkShopCustomer
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.shopQuote
import com.vitrinapos.ui.screens.DeliveryPreview
import com.vitrinapos.ui.screens.ShopPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Vitrina Pedidos, fase 3 en la tienda: "Vender en la app" con el directorio y las formas de pago nuevas (d1), el pedido
 * pagado con "Tarjeta ahora" con el vínculo de la cuenta, la ficha del cliente y cobrar sin cobrar nada.
 *   ./gradlew :composeApp:desktopTest --tests '*VitrinaPedidosFase3Shots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class VitrinaPedidosFase3Shots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, user: Long? = null, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { if (user != null) it.id == user else it.role == com.vitrinapos.data.Roles.ADMIN }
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
        val (sh, malta) = VitrinaPedidosUiTest.shop("pedidos-fase3-shots")
        val g = sh.g
        val r = g.repo
        runBlocking {
            r.saveClient(sh.maria, "María Pérez", "809-555-0142", "maria@correo.com", "", "", "")
            r.updateSettings {
                it.copy(
                    payPractice = true, payAccounts = Payments.formatAccounts(listOf(Payments.Account(Payments.AZUL, "REAL", "0035")))).copy(
                    loyalty = Loyalty.encode(Loyalty.Config(on = true)),
                    shopConfig = Shop.encode(VitrinaPedidosUiTest.allDay.copy(autoAccept = false, minimum = 50_000, freeFrom = 300_000, directory = true, sector = "Los Mina",
                        blurb = "Carnes, víveres y bebidas frías", cardNow = true, featuredTitle = "Envío gratis", featuredText = "En pedidos desde RD$1,000", cardProvider = Payments.AZUL, points = true, credit = true,
                        hours = List(6) { "07:00-21:00" } + "08:00-13:00",
                        zoneTimes = mapOf("Los Mina" to "40-60", "Villa Duarte" to "40-60", "Ensanche Ozama" to "50-70", "Alma Rosa" to "60-80"))),
                    deliveryZones = Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000), DeliveryZone("Villa Duarte", 10_000), DeliveryZone("Ensanche Ozama", 15_000),
                        DeliveryZone("Alma Rosa", 20_000))),
                )
            }
        }
        // El pedido pagado con "Tarjeta ahora" (con su cuenta vinculada a María) y otro con la cuenta sin vincular.
        val items = listOf(ShopItemReq(sh.arroz, 2.0), ShopItemReq(malta, 3.0))
        runBlocking { r.updateSettings { it.copy(shopConfig = Shop.encode(Shop.config(it).copy(hours = List(7) { "00:00-24:00" }, cardProvider = Payments.PRACTICE))) } }
        val pid = VitrinaPedidosFase3UiTest.approvedPayment(sh, r.shopQuote(items, "Los Mina").total)
        val paid = VitrinaPedidosFase3UiTest.accountOrder(sh, malta, pay = Shop.PAY_CARD_NOW, paymentId = pid)
        runBlocking { r.linkShopCustomer(12, sh.maria, "María Pérez", "809-555-0142") }
        r.driver.execute(null, "UPDATE shopLink SET email = 'maria@correo.com', verified = 1", 0)
        val other = VitrinaPedidosFase3UiTest.accountOrder(sh, malta, customer = 34)
        r.driver.execute(null, "UPDATE delivery SET number = 58, clientName = 'María Pérez' WHERE id = $paid", 0)
        r.driver.execute(null, "UPDATE delivery SET number = 59, clientName = 'José Díaz', phone = '829-555-0177' WHERE id = $other", 0)
        runBlocking { r.updateSettings { it.copy(shopConfig = Shop.encode(Shop.config(it).copy(hours = List(6) { "07:00-21:00" } + "08:00-13:00", cardProvider = Payments.AZUL))) } }
        ShopPreview.base = "https://vitrinapos.com/reservas"
        data class S(val name: String, val sizes: List<String>, val setup: (AppState) -> Unit, val pre: () -> Unit = {}, val tall: Int? = null, val tallPc: Int? = null)
        val shots = listOf(
            S("f3-d1-vender-en-la-app-directorio", listOf("pc", "cel"), { a -> a.selectTab(Screen.More); a.open(Screen.ShopSettings) }, tall = 2700),
            // La oferta destacada (sale arriba en Inicio de Vitrina Pedidos): la pantalla entera, alta, para verla.
            S("d3-oferta-destacada", listOf("pc"), { a -> a.selectTab(Screen.More); a.open(Screen.ShopSettings) }, tallPc = 1500),
            S("f3-d2-pedido-pagado-con-tarjeta", listOf("pc"), { a -> a.selectTab(Screen.Deliveries) }, { DeliveryPreview.detailId = paid }),
            S("f3-d2-pedido-cuenta-sin-vincular", listOf("pc"), { a -> a.selectTab(Screen.Deliveries) }, { DeliveryPreview.detailId = other }),
            S("f3-d2-pedido-pagado-con-tarjeta", listOf("cel"), { a -> a.selectTab(Screen.More); a.open(Screen.Deliveries); a.open(Screen.DeliveryDetail(paid)) }, tall = 1600),
            S("f3-ficha-cliente-vinculada", listOf("cel"), { a -> a.selectTab(Screen.More); a.open(Screen.Clients); a.open(Screen.ClientDetail(sh.maria)) }, tall = 1400),
        )
        val guideNames = mapOf("f3-d1-vender-en-la-app-directorio-pc" to "vender-en-la-app-directorio-pc", "f3-d2-pedido-pagado-con-tarjeta-pc" to "pedido-pagado-con-tarjeta-pc",
            "d3-oferta-destacada-pc" to "vender-en-la-app-oferta-destacada-pc")
        try {
            for (s in shots) for (suffix in s.sizes) {
                val (w, h0) = if (suffix == "pc") 1440 to 900 else 412 to 892
                val h = if (suffix == "cel") (s.tall ?: h0) else (s.tallPc ?: h0)
                DeliveryPreview.reset(); s.pre()
                if (dir != null) shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.setup) { img ->
                    File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gn = guideNames["${s.name}-$suffix"]
                if (guia != null && gn != null) { DeliveryPreview.reset(); s.pre(); shot(g, w, h, 1f, s.setup) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                } }
            }
            // El mensajero llega con el pedido pagado: no hay nada que cobrar.
            runBlocking { r.moveDelivery(paid, DeliveryStatus.PREP); r.moveDelivery(paid, DeliveryStatus.OUT, sh.junior) }
            DeliveryPreview.reset(); DeliveryPreview.chargeId = paid
            r.currentUser.value = r.db.appUserQueries.selectById(sh.junior).executeAsOne()
            if (dir != null) shot(g, 412, 1100, 2f, {}, user = sh.junior) { img ->
                File(dir, "f3-cobrar-pedido-pagado-cel.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        } finally {
            DeliveryPreview.reset(); ShopPreview.reset()
            g.repo.close()
        }
    }
}
