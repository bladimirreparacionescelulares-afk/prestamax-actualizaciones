package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.placeShopOrder
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.data.weighDelivery
import com.vitrinapos.data.lines
import com.vitrinapos.data.toWeigh
import com.vitrinapos.ui.screens.DeliveryPreview
import com.vitrinapos.ui.screens.ShopPreview
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Vitrina Pedidos en la tienda (maqueta D): la nota de cada producto debajo del producto (pedido nuevo, detalle y Cobrar), en
 * el papel para preparar ("» Picado en presas", partida al ancho del papel) y, al cobrar un pedido que pidió factura con RNC,
 * el crédito fiscal (E31) ya elegido con el cartel azul; sin números E31, consumo con el aviso.
 */
@OptIn(ExperimentalTestApi::class)
class PedidosNotaUiTest {
    @AfterTest fun off() { DeliveryPreview.reset(); ShopPreview.reset() }

    private val pw = "clave-de-prueba".toCharArray()
    private fun p12(): ByteArray {
        val f = File(Files.createTempDirectory("cert").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO",
            "-validity", "365", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { out }
        return f.readBytes()
    }

    /** El súper con la facturación electrónica encendida (certificado de prueba) y los rangos que se pidan. */
    private fun fiscalShop(name: String, types: List<Int>): DeliveryUiTest.Shop {
        val (sh, _) = VitrinaPedidosUiTest.shop(name)
        val r = sh.g.repo
        runBlocking {
            r.saveSettings(r.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "SUPER LA ESQUINA SRL", fiscalAddress = "Calle 5 #12"))
            r.fiscal.installCertificate(p12(), pw)
            types.forEach { r.saveFiscalRange(it, 1, 100, if (it == 31) System.currentTimeMillis() + 365L * 86_400_000 else null) }
        }
        return sh
    }

    /** El pedido de la maqueta: el pollo con su nota, la res en cuadritos y el arroz sin nota; pidió factura con RNC. */
    private fun noteOrder(sh: DeliveryUiTest.Shop, phone: String = "809-555-0142"): Long = runBlocking {
        sh.g.repo.placeShopOrder(Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() },
            listOf(ShopItemReq(sh.pollo, 4.0, "Picado en presas, sin pellejo"), ShopItemReq(sh.aceite, 1.0, "En cuadritos"), ShopItemReq(sh.arroz, 1.0)),
            "Laura Méndez", phone, "Calle 5 #12, Los Mina", "casa verde", zone = "Los Mina", rnc = "131-45678-2", rncName = "Colmado Méndez SRL"))
    }

    @Test
    fun laNotaEnElPedidoYElPapel() {
        val sh = fiscalShop("nota-papel", listOf(31, 32))
        val r = sh.g.repo
        val id = noteOrder(sh)
        // El pedido nuevo de la app: la nota debajo de cada producto y el RNC que ya sale elegido al cobrar.
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("🔔 Pedido nuevo de la app · #1") }
            waitFor { has("📝 Picado en presas, sin pellejo") }
            assertTrue(has("📝 En cuadritos"))
            assertTrue(has("Al cobrarlo, el crédito fiscal con este RNC ya sale elegido."))
            onNode(hasTestTag("aceptar-app")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.PREP }
        }
        // En el celular, el detalle también.
        app(sh.g, phone = true, { it.selectTab(Screen.More); it.open(Screen.Deliveries); it.open(Screen.DeliveryDetail(id)) }) {
            waitFor { has("📝 Picado en presas, sin pellejo") }
        }
        // El papel para preparar: "» …" debajo del producto, partido al ancho del papel.
        val d = r.deliveryById(id)!!
        val o = r.shopOrderOf(id)
        val wide = com.vitrinapos.ui.screens.shopPrepTicket(r.currentSettings().copy(paperWidthMm = 80), d, o).preview()
        assertTrue(wide.contains("    » Picado en presas, sin pellejo"), wide)
        assertTrue(wide.contains("    » En cuadritos"), wide)
        val lines = wide.lines()
        assertTrue(lines.indexOfFirst { it.contains("» Picado") } == lines.indexOfFirst { it.contains("Pollo entero") } + 1, wide)
        val narrow = com.vitrinapos.ui.screens.shopPrepTicket(r.currentSettings().copy(paperWidthMm = 58), d, o).preview()
        val noteLines = narrow.lines().filter { it.contains("»") }
        assertTrue(noteLines.size >= 3, narrow)
        assertTrue(noteLines.all { it.trimEnd().length <= 32 && it.startsWith("    » ") }, narrow)
        assertTrue(narrow.contains("Factura con RNC: 131456782"), narrow)
    }

    @Test
    fun alCobrarElCreditoFiscalYaSaleElegido() {
        val sh = fiscalShop("rnc-e31", listOf(31, 32))
        val r = sh.g.repo
        val id = noteOrder(sh)
        ready(sh, id)
        DeliveryPreview.detailId = id
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("Llegó · cobrar aquí") }
            assertTrue(has("📝 Picado en presas, sin pellejo"))
            onNode(hasTestTag("cobrar-tienda")).tap(); settle()
            waitFor { has("Pidió factura con RNC") }
            assertTrue(has("Colmado Méndez SRL · RNC 1-31-45678-2"))
            assertTrue(has("Comprobante: Crédito fiscal (E31) — ya elegido. Puedes cambiarlo."))
            // Se puede cambiar a consumo y volver.
            onNode(hasTestTag("rnc-consumo")).tap(); settle()
            waitFor { has("Comprobante: Consumo (E32) — lo cambiaste. Puedes volver al crédito fiscal.") }
            onNode(hasTestTag("rnc-credito")).tap(); settle()
            waitFor { has("Comprobante: Crédito fiscal (E31) — ya elegido. Puedes cambiarlo.") }
            onNode(hasTestTag("entregado-cobrado")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.DONE }
        }
        val sale = r.deliveryById(id)!!.saleId!!
        val doc = r.db.fiscalQueries.docBySale(sale).executeAsList().single()
        assertEquals(31L, doc.type); assertEquals("131456782", doc.buyerRnc); assertEquals("Colmado Méndez SRL", doc.buyerName)
        // La nota quedó como detalle de la línea de la venta.
        assertEquals("Picado en presas, sin pellejo", r.db.saleQueries.itemsBySale(sale).executeAsList().single { it.productId == sh.pollo }.detail)
    }

    @Test
    fun sinNumerosDeCreditoFiscalSeCobraConConsumo() {
        val sh = fiscalShop("rnc-sin-e31", listOf(32))
        val r = sh.g.repo
        val id = noteOrder(sh)
        ready(sh, id)
        DeliveryPreview.detailId = id
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("Llegó · cobrar aquí") }
            onNode(hasTestTag("cobrar-tienda")).tap(); settle()
            waitFor { has("Pidió factura con RNC") }
            assertTrue(has("No tienes comprobantes de crédito fiscal disponibles: se cobra con consumo"))
            assertTrue(!has("Crédito fiscal") && !has("Consumo"))
            onNode(hasTestTag("entregado-cobrado")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.DONE }
        }
        assertEquals(32L, r.db.fiscalQueries.docBySale(r.deliveryById(id)!!.saleId!!).executeAsList().single().type)
    }

    /** Aceptado, pesado y en camino con Junior (para "Llegó · cobrar aquí"). */
    private fun ready(sh: DeliveryUiTest.Shop, id: Long) = runBlocking {
        val r = sh.g.repo
        val d = r.deliveryById(id)!!
        r.moveDelivery(id, DeliveryStatus.PREP)
        r.weighDelivery(id, d.toWeigh().associateWith { d.lines()[it].qty })
        r.moveDelivery(id, DeliveryStatus.OUT, sh.junior)
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        runCatching(ok).exceptionOrNull()?.let { println("DEBUG excepción: $it") }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1900 else 1440 to 1300
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
