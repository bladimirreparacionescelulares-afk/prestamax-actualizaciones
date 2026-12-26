package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.acceptShopOrder
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.lines
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.placeShopOrder
import com.vitrinapos.data.toWeigh
import com.vitrinapos.data.weighDelivery
import com.vitrinapos.ui.screens.DeliveryPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * La nota de cada producto y la factura con RNC en la tienda (maqueta D), en la computadora (1440×900) y el celular: el
 * pedido nuevo de la app con las notas, "Llegó · cobrar aquí" con el crédito fiscal ya elegido (y sin números E31), el
 * mensajero cobrando y el papel para preparar (80 y 58 mm).
 *   ./gradlew :composeApp:desktopTest --tests '*PedidosNotaShots*' -Dscreenshots=CARPETA
 */
class PedidosNotaShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, userId: Long?, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = userId?.let { app.repo.db.appUserQueries.selectById(it).executeAsOne() }
                    ?: app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
                setup(app)
            }
        }.use { sc ->
            var t = 0L
            repeat(140) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    private val pw = "clave-de-prueba".toCharArray()
    private fun p12(): ByteArray {
        val f = File(Files.createTempDirectory("cert").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO",
            "-validity", "365", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText(); check(p.waitFor() == 0)
        return f.readBytes()
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        fun build(name: String, e31: Boolean): Pair<DeliveryUiTest.Shop, Long> {
            val (sh, _) = VitrinaPedidosUiTest.shop(name)
            val r = sh.g.repo
            val id = runBlocking {
                r.saveSettings(r.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "SUPER LA ESQUINA SRL", fiscalAddress = "Calle 5 #12"))
                r.fiscal.installCertificate(p12(), pw)
                r.saveFiscalRange(32, 1, 100, null)
                if (e31) r.saveFiscalRange(31, 1, 100, System.currentTimeMillis() + 365L * 86_400_000)
                val res = r.saveProduct(com.vitrinapos.data.ProductDraft(null, "Res para guisar", "RES", null, null, 13_000, 26_000, 40.0, 0.0, "lb", true, true, null, ""))
                r.placeShopOrder(Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() },
                    listOf(ShopItemReq(sh.pollo, 4.0, "Picado en presas, sin pellejo"), ShopItemReq(res, 2.0, "En cuadritos"), ShopItemReq(sh.arroz, 1.0)),
                    "Laura Méndez", "809-555-0142", "Calle 5 #12, Los Mina", "casa verde", zone = "Los Mina", rnc = "131-45678-2", rncName = "Colmado Méndez SRL"))
            }
            r.driver.execute(null, "UPDATE delivery SET number = 58 WHERE id = $id", 0)
            return sh to id
        }
        fun ready(sh: DeliveryUiTest.Shop, id: Long) = runBlocking {
            val r = sh.g.repo
            r.acceptShopOrder(id, "40-60")
            val d = r.deliveryById(id)!!
            r.weighDelivery(id, d.toWeigh().associateWith { d.lines()[it].qty })
            r.moveDelivery(id, DeliveryStatus.OUT, sh.junior)
        }
        fun png(name: String) = { img: Image -> File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        val (sh, id) = build("nota-shots", e31 = true)
        val g = sh.g
        try {
            DeliveryPreview.reset(); DeliveryPreview.detailId = id
            shot(g, 1440, 900, 1.4f, null, { it.selectTab(Screen.Deliveries) }, png("nota-1-pedido-nuevo-con-notas-pc"))
            DeliveryPreview.reset()
            shot(g, 412, 1500, 2f, null, { a -> a.selectTab(Screen.More); a.open(Screen.Deliveries); a.open(Screen.DeliveryDetail(id)) }, png("nota-2-pedido-nuevo-celular"))
            val d0 = g.repo.deliveryById(id)!!
            val o = g.repo.db.shopQueries.orderOf(id).executeAsOneOrNull()
            File(dir, "nota-5-papel-para-preparar-80mm.txt").writeText(com.vitrinapos.ui.screens.shopPrepTicket(g.repo.settings.value.copy(paperWidthMm = 80), d0, o).preview())
            File(dir, "nota-5-papel-para-preparar-58mm.txt").writeText(com.vitrinapos.ui.screens.shopPrepTicket(g.repo.settings.value.copy(paperWidthMm = 58), d0, o).preview())
            ready(sh, id)
            DeliveryPreview.reset(); DeliveryPreview.detailId = id; DeliveryPreview.chargeHere = id
            shot(g, 1440, 900, 1.4f, null, { it.selectTab(Screen.Deliveries) }, png("nota-3-cobrar-con-rnc-pc"))
            DeliveryPreview.reset(); DeliveryPreview.chargeId = id
            shot(g, 412, 1400, 2f, sh.junior, {}, png("nota-4-mensajero-cobrar-con-rnc-celular"))
        } finally {
            DeliveryPreview.reset(); g.repo.close()
        }
        val (sh2, id2) = build("nota-shots-sin-e31", e31 = false)
        try {
            ready(sh2, id2)
            DeliveryPreview.reset(); DeliveryPreview.detailId = id2; DeliveryPreview.chargeHere = id2
            shot(sh2.g, 1440, 900, 1.4f, null, { it.selectTab(Screen.Deliveries) }, png("nota-6-cobrar-sin-e31-pc"))
        } finally {
            DeliveryPreview.reset(); sh2.g.repo.close()
        }
    }
}
