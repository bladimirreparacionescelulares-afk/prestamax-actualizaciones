package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CourierRules
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.saveCourier
import com.vitrinapos.data.saveDelivery
import com.vitrinapos.data.sendDeliveryLocation
import com.vitrinapos.ui.screens.DeliveryPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Pedidos a domicilio (la maqueta aprobada), en la computadora (1440×900) y el celular (412×892): el tablero con el cuadre
 * del mensajero, el pedido que llegó por WhatsApp, el pedido nuevo, "Ver dónde va" (Google Maps) y la app del mensajero
 * (Mis entregas, Cobrar, Mi cuadre) y su ficha de usuario.
 *   ./gradlew :composeApp:desktopTest --tests '*DeliveryShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class DeliveryShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, userId: Long, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectById(userId).executeAsOne()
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
        val sh = DeliveryUiTest.shop("delivery-shots")
        val g = sh.g
        val r = g.repo
        val ids = HashMap<String, Long>()
        runBlocking {
            val carmen = r.saveUser(null, "Carmen", "8642", Roles.SELLER, true)
            val bread = r.saveProduct(ProductDraft(null, "Pan sobao (funda)", "PAN", null, null, 5_000, 8_000, 100.0, 0.0, "und", true, true, null, ""))
            val leche = r.saveProduct(ProductDraft(null, "Leche Rica 1 L", "LEC", null, null, 6_000, 9_000, 100.0, 0.0, "und", true, true, null, ""))
            r.saveCourier(sh.junior, CourierRules(fee = 10_000, canCard = true, canCredit = true, shareLocation = true))
            fun l(id: Long, q: Double) = CartLine.of(r.db.productQueries.selectById(id).executeAsOne(), q)
            suspend fun mk(key: String, name: String, address: String, ref: String, lines: List<CartLine>, pay: String, changeFor: Long = 0, phone: String = "",
                           courier: Long? = sh.junior, weigh: List<Int> = emptyList(), origin: String = DeliveryOrigin.WHATSAPP, zone: String = "Los Mina", map: String = "") {
                val client = r.saveClient(null, name, phone, "", "", "", "")
                if (pay == DeliveryPay.CREDIT) r.db.clientQueries.setCreditLimit(500_000, client)
                ids[key] = r.saveDelivery(Op.SaveDelivery(null, "s-$key", client, name, phone, address, ref, map, zone, lines, weigh, if (zone == "Villa Duarte") 15_000 else 10_000,
                    pay, changeFor, origin = origin, courierId = courier))
            }
            mk("49", "Rosa Díaz", "Calle 2, Los Mina", "", listOf(l(sh.arroz, 3.0), l(leche, 2.0)), DeliveryPay.PAID)
            mk("50", "Carlos Mena", "Av. Sabana Larga #30", "", listOf(l(sh.aceite, 1.0), l(sh.arroz, 1.0)), DeliveryPay.CARD)
            mk("51", "Mercedes Cruz", "Calle 8, Los Mina", "", listOf(l(sh.arroz, 2.0), l(sh.aceite, 1.0), l(bread, 3.0)), DeliveryPay.CASH)
            mk("52", "Ramón Ortiz", "Calle 10, Los Mina", "", listOf(l(sh.aceite, 2.0), l(sh.arroz, 2.0)), DeliveryPay.CASH)
            mk("53", "Luisa Féliz", "Calle 3, Villa Duarte", "", listOf(l(sh.arroz, 1.0), l(bread, 1.0)), DeliveryPay.CASH, zone = "Villa Duarte")
            mk("54", "Pedro Gómez", "Calle Duarte #8", "portón negro", listOf(l(sh.arroz, 2.0), l(sh.aceite, 1.0), l(leche, 6.0), l(bread, 2.0)), DeliveryPay.CASH, changeFor = 300_000,
                phone = "8095550188", map = "18.4861,-69.9255")
            mk("55", "Ana Reyes", "Ensanche Ozama, C/ 7 #20", "", listOf(l(sh.arroz, 1.0), l(leche, 4.0)), DeliveryPay.PAID, phone = "8095550177")
            mk("56", "Rosa Martínez", "Av. Venezuela #45", "", listOf(l(sh.aceite, 1.0), l(bread, 2.0)), DeliveryPay.CARD, origin = DeliveryOrigin.CALL)
            mk("57", "Luis Peña", "Villa Duarte, C/ 3", "", listOf(l(leche, 4.0), l(bread, 2.0)), DeliveryPay.CREDIT, zone = "Villa Duarte", phone = "8095550166")
            mk("58", "María Pérez", "Calle 5 #12, Los Mina", "casa verde, frente al colmado", listOf(l(sh.arroz, 2.0), l(sh.aceite, 1.0), l(sh.pollo, 4.0)), DeliveryPay.CASH,
                changeFor = 300_000, phone = "8095550142", weigh = listOf(2))
            mk("59", "José Díaz", "Res. Las Palmas, Apto 3B", "", listOf(l(sh.arroz, 3.0), l(sh.aceite, 2.0), l(leche, 4.0), l(bread, 4.0)), DeliveryPay.PAID, courier = null)
            // Los números de la maqueta (#49 … #59).
            r.driver.execute(null, "UPDATE delivery SET number = number + 48", 0)
            // Entregados hoy (los cobró Junior).
            for ((k, m) in listOf("49" to PaymentMethods.TRANSFER, "50" to PaymentMethods.CARD, "51" to PaymentMethods.CASH, "52" to PaymentMethods.CASH, "53" to PaymentMethods.CASH)) {
                r.moveDelivery(ids[k]!!, DeliveryStatus.OUT)
                r.currentUser.value = r.db.appUserQueries.selectById(sh.junior).executeAsOne()
                r.chargeDelivery(ids[k]!!, m)
                r.currentUser.value = r.db.appUserQueries.selectById(sh.admin).executeAsOne()
            }
            // En camino: Pedro (efectivo, con su ubicación) y Ana (ya pagó).
            r.moveDelivery(ids["54"]!!, DeliveryStatus.OUT); r.moveDelivery(ids["55"]!!, DeliveryStatus.OUT)
            r.currentUser.value = r.db.appUserQueries.selectById(sh.junior).executeAsOne()
            r.sendDeliveryLocation(ids["54"]!!, 18.4861, -69.9312)
            // Preparando: Rosa (la prepara Carmen) y Luis (fiao).
            r.currentUser.value = r.db.appUserQueries.selectById(carmen).executeAsOne()
            r.moveDelivery(ids["56"]!!, DeliveryStatus.PREP); r.moveDelivery(ids["57"]!!, DeliveryStatus.PREP)
            r.currentUser.value = r.db.appUserQueries.selectById(sh.admin).executeAsOne()
        }
        val store = sh.admin
        data class S(val name: String, val user: Long, val sizes: List<String>, val setup: (AppState) -> Unit, val pre: () -> Unit = {}, val tall: Int? = null)
        val shots = listOf(
            S("6a-pedidos-a-domicilio", store, listOf("pc", "cel"), { a -> a.selectTab(Screen.Deliveries) }, tall = 1300),
            S("6b-pedido-nuevo-whatsapp", store, listOf("pc"), { a -> a.selectTab(Screen.Deliveries) }, { DeliveryPreview.detailId = ids["58"] }),
            S("6b-pedido-nuevo-whatsapp", store, listOf("cel"), { a -> a.selectTab(Screen.More); a.open(Screen.Deliveries); a.open(Screen.DeliveryDetail(ids["58"]!!)) }, tall = 1500),
            S("6c-pedido-nuevo-formulario", store, listOf("pc", "cel"), { a -> a.selectTab(Screen.More); a.open(Screen.Deliveries); a.open(Screen.DeliveryForm(ids["58"]!!)) }, tall = 1700),
            S("8a-mensajero-mis-entregas", sh.junior, listOf("cel"), {}, tall = 1500),
            S("8b-mensajero-cobrar", sh.junior, listOf("cel"), {}, { DeliveryPreview.chargeId = ids["54"] }, tall = 1250),
            S("8c-mensajero-cuadre", sh.junior, listOf("cel"), {}, { DeliveryPreview.courierTab = 1 }, tall = 1100),
            S("8d-usuario-mensajero", store, listOf("pc"), { a -> a.selectTab(Screen.More); a.open(Screen.Users); a.open(Screen.UserDetail(sh.junior)) }, tall = 1100),
            S("9a-ver-donde-va-google-maps", store, listOf("cel"), { a -> a.selectTab(Screen.More); a.open(Screen.Deliveries); a.open(Screen.DeliveryDetail(ids["54"]!!)) }, tall = 1500),
        )
        val guideNames = mapOf(
            "6a-pedidos-a-domicilio-pc" to "domicilio-tablero-pc", "6a-pedidos-a-domicilio-cel" to "domicilio-tablero-celular",
            "6b-pedido-nuevo-whatsapp-pc" to "domicilio-pedido-pc", "6c-pedido-nuevo-formulario-pc" to "domicilio-nuevo-pc",
            "8a-mensajero-mis-entregas-cel" to "mensajero-entregas-celular", "8b-mensajero-cobrar-cel" to "mensajero-cobrar-celular",
            "8c-mensajero-cuadre-cel" to "mensajero-cuadre-celular", "8d-usuario-mensajero-pc" to "mensajero-usuario-pc",
            "9a-ver-donde-va-google-maps-cel" to "domicilio-donde-va-celular",
        )
        try {
            for (s in shots) for (suffix in s.sizes) {
                val (w, h0) = if (suffix == "pc") 1440 to 900 else 412 to 892
                val h = if (suffix == "cel") (s.tall ?: h0) else maxOf(h0, if (s.name.startsWith("6c")) 1300 else h0)
                DeliveryPreview.reset(); s.pre()
                if (dir != null) shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.user, s.setup) { img ->
                    File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gn = guideNames["${s.name}-$suffix"]
                if (guia != null && gn != null) { DeliveryPreview.reset(); s.pre(); shot(g, w, h, 1f, s.user, s.setup) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                } }
            }
            if (dir != null) {
                // El papel para preparar (80 mm).
                val d = r.db.deliveryQueries.byId(ids["58"]!!).executeAsOne()
                File(dir, "6d-papel-para-preparar-80mm.txt").writeText(com.vitrinapos.print.deliveryPrepTicket(r.settings.value.copy(paperWidthMm = 80), d).preview())
                runBlocking { r.updateSettings { it.copy(themeMode = "DARK") } }
                DeliveryPreview.reset()
                shot(g, 412, 1500, 2f, sh.junior, {}) { img -> File(dir, "8a-mensajero-mis-entregas-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                shot(g, 1440, 1300, 1.4f, store, { a -> a.selectTab(Screen.Deliveries) }) { img -> File(dir, "6a-pedidos-a-domicilio-pc-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            DeliveryPreview.reset()
            g.repo.close()
        }
    }
}
