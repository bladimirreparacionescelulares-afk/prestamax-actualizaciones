package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.FiscalChoice
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.lines
import com.vitrinapos.data.placeShopOrder
import com.vitrinapos.data.saveDelivery
import com.vitrinapos.data.shopQuote
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_LINE_NOTES
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Vitrina Pedidos: la nota de cada producto ("Picado en presas, sin pellejo") que el cliente escribe en la página llega con
 * la línea del pedido, se limpia, se conserva al editar el pedido y pasa al detalle de la línea de la venta al cobrarlo; y la
 * factura con RNC del pedido sale sola como crédito fiscal (E31) al cobrar, o consumo si no hay números E31.
 */
class PedidosNotaYRncTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private val allDay = ShopConfig(on = true, hours = List(7) { "00:00-24:00" }, eta = "40-60")
    /** El RNC de la maqueta (131-45678-2): válido. */
    private val rnc = "131456782"

    private class Super(val r: Repository, val arroz: Long, val pollo: Long, val res: Long)

    private suspend fun shop(name: String, d: File = dir(name), fiscal: Boolean = false): Super {
        val r = Repository(ServerLikePlatform(d))
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = true, currencySymbol = "RD$", requireCash = false, businessName = "Súper La Esquina",
            modDelivery = true).copy(deliveryFee = 10_000, deliveryZones = Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000))), shopConfig = Shop.encode(allDay))
            .copy(bookingSlug = "super-la-esquina"))
        if (fiscal) {
            r.saveSettings(r.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "SUPER LA ESQUINA SRL", fiscalAddress = "Calle 5 #12"))
            r.fiscal.installCertificate(p12(), pw)
        }
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        fun p(n: String, code: String, price: Long, unit: String = "und") = ProductDraft(null, n, code, null, null, price / 2, price, 50.0, 0.0, unit, true, true, null, "")
        return Super(r, r.saveProduct(p("Arroz Selecto 10 lb", "ARZ", 59_000)), r.saveProduct(p("Pollo entero", "POL", 9_500, "lb")),
            r.saveProduct(p("Res para guisar", "RES", 26_000)))
    }

    private val pw = "clave-de-prueba".toCharArray()
    private fun p12(): ByteArray {
        val f = File(dir("cert"), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO",
            "-validity", "365", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { out }
        return f.readBytes()
    }

    private fun order(s: Super, items: List<ShopItemReq>, rnc: String = "", rncName: String = "") = Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() }, items,
        "Laura Méndez", "809-555-0142", "Calle 5 #12, Los Mina", zone = "Los Mina", rnc = rnc, rncName = rncName)

    @Test
    fun laNotaSeLimpia() {
        assertEquals("Picado en presas, sin pellejo", Shop.cleanNote("  Picado en presas,\n\tsin   pellejo  "))
        assertEquals("Bien limpio", Shop.cleanNote("Bien\u0000\u200B limpio\u2028"))
        assertEquals(Shop.NOTE_MAX, Shop.cleanNote("a".repeat(500)).length)
        assertEquals("", Shop.cleanNote(" \n "))
        // Un emoji partido al cortar no deja medio carácter.
        val cut = Shop.cleanNote("x".repeat(Shop.NOTE_MAX - 1) + "🍗")
        assertFalse(cut.last().isHighSurrogate())
    }

    @Test
    fun laNotaLlegaConCadaProducto(): Unit = runBlocking {
        val s = shop("nota-pedido")
        val items = listOf(ShopItemReq(s.pollo, 4.0, "Picado en presas,\nsin pellejo"), ShopItemReq(s.res, 2.0, "En cuadritos"), ShopItemReq(s.arroz, 1.0),
            // Repetido: se suma y las notas se juntan (sin repetir).
            ShopItemReq(s.res, 1.0, "En cuadritos"), ShopItemReq(s.res, 0.0, "no cuenta"))
        val q = s.r.shopQuote(items, "Los Mina")
        assertEquals(listOf("Picado en presas, sin pellejo", "En cuadritos", ""), q.lines.map { it.note })
        assertEquals(3.0, q.lines[1].qty)
        val id = s.r.placeShopOrder(order(s, items))
        val lines = s.r.deliveryById(id)!!.lines()
        assertEquals("Picado en presas, sin pellejo", lines.single { it.productId == s.pollo }.note)
        assertEquals("En cuadritos", lines.single { it.productId == s.res }.note)
        assertEquals("", lines.single { it.productId == s.arroz }.note)
        // Lo que pasa de 120 letras se corta.
        val long = s.r.placeShopOrder(order(s, listOf(ShopItemReq(s.arroz, 1.0, "b".repeat(300)))).copy(phone = "829-555-0177"))
        assertEquals(Shop.NOTE_MAX, s.r.deliveryById(long)!!.lines().single().note.length)
    }

    @Test
    fun laNotaSeGuardaEnLaLineaYSeConservaAlEditar(): Unit = runBlocking {
        val s = shop("nota-editar")
        val id = s.r.placeShopOrder(order(s, listOf(ShopItemReq(s.res, 2.0, "En cuadritos"), ShopItemReq(s.arroz, 1.0))))
        val d = s.r.deliveryById(id)!!
        // Las líneas del pedido van en JSON (delivery.items): la nota va dentro, sin migración; una línea de antes (sin nota) se lee igual.
        assertTrue(d.items.contains("\"note\":\"En cuadritos\""))
        assertEquals("", Delivery.items("""[{"productId":1,"name":"Arroz","code":"","qty":1.0,"price":100,"cost":50,"taxable":true,"imagePath":null,"trackStock":true}]""").single().note)
        assertEquals(d.lines(), Delivery.items(Delivery.encodeItems(d.lines())))
        // Editar el pedido en la tienda (otra cantidad) no pierde la nota; una nota escrita a mano se limpia.
        val edited = d.lines().map { if (it.productId == s.arroz) it.copy(qty = 2.0, note = "  Del\nbueno ") else it }
        s.r.saveDelivery(Op.SaveDelivery(id = id, uid = "", clientId = null, clientName = d.clientName, phone = d.phone, address = d.address, zone = d.zone, lines = edited, fee = d.fee, origin = d.origin))
        val after = s.r.deliveryById(id)!!.lines()
        assertEquals(listOf("En cuadritos", "Del bueno"), after.map { it.note })
        assertEquals(2.0, after[1].qty)
    }

    @Test
    fun alCobrarLaNotaPasaAlDetalleDeLaVenta(): Unit = runBlocking {
        val s = shop("nota-venta")
        val id = s.r.placeShopOrder(order(s, listOf(ShopItemReq(s.res, 2.0, "En cuadritos"), ShopItemReq(s.arroz, 1.0))))
        val sale = s.r.chargeDelivery(id, PaymentMethods.CASH)
        val items = s.r.db.saleQueries.itemsBySale(sale).executeAsList()
        assertEquals("En cuadritos", items.single { it.productId == s.res }.detail)
        assertEquals("", items.single { it.productId == s.arroz }.detail)
        // Sin la facturación electrónica no hay comprobante.
        assertTrue(s.r.db.fiscalQueries.docBySale(sale).executeAsList().isEmpty())
        // Una línea que ya traía detalle (servicio con precio al vender) lo conserva y le suma la nota.
        val l = CartLine(null, "Servicio", "", 1.0, 100, 0, true, null, false, detail = "Samsung A15", note = "Con cuidado")
        assertEquals("Samsung A15 · Con cuidado", Delivery.withNotes(listOf(l)).single().detail)
        assertEquals("", Delivery.withNotes(listOf(l)).single().note)
    }

    @Test
    fun elRncDelPedidoAlCobrar() {
        // Listo: crédito fiscal ya elegido.
        val ok = Delivery.rncPlan("131-45678-2", " Colmado Méndez SRL ", fiscalEnabled = true, hasCreditNumbers = true)
        assertTrue(ok.credit); assertEquals(rnc, ok.rnc); assertEquals("Colmado Méndez SRL · RNC 1-31-45678-2", ok.who)
        assertEquals("Comprobante: Crédito fiscal (E31) — ya elegido. Puedes cambiarlo.", Delivery.rncText(ok.state))
        // Sin números E31: consumo, con el aviso.
        val none = Delivery.rncPlan(rnc, "Colmado Méndez SRL", fiscalEnabled = true, hasCreditNumbers = false)
        assertFalse(none.credit)
        assertEquals("No tienes comprobantes de crédito fiscal disponibles: se cobra con consumo", Delivery.rncText(none.state))
        // El RNC se revisa como en Cobrar; sin la facturación electrónica no se elige nada.
        assertEquals(Delivery.RncState.BAD_RNC, Delivery.rncPlan("131456789", "X", true, true).state)
        assertEquals(Delivery.RncState.NO_FISCAL, Delivery.rncPlan(rnc, "X", false, true).state)
        // Lo que llega con "Entregado y cobrado".
        assertEquals(FiscalChoice(31, rnc, "Colmado Méndez SRL"), Delivery.fiscalFor(FiscalChoice(31, "131-45678-2", " Colmado Méndez SRL "), true))
        assertNull(Delivery.fiscalFor(FiscalChoice(31, rnc, "X"), false))
        assertNull(Delivery.fiscalFor(FiscalChoice(32), true))
        assertFailsWith<RuleException> { Delivery.fiscalFor(FiscalChoice(31, "131456789", "X"), true) }
        assertFailsWith<RuleException> { Delivery.fiscalFor(FiscalChoice(31, rnc, " "), true) }
        assertFailsWith<RuleException> { Delivery.fiscalFor(FiscalChoice(45, rnc, "X"), true) }
    }

    @Test
    fun cobrarConCreditoFiscalOConsumo(): Unit = runBlocking {
        val s = shop("rnc-cobrar", fiscal = true)
        s.r.saveFiscalRange(32, 1, 100, null)
        // Sin rango E31 no hay crédito fiscal disponible.
        assertFalse(s.r.fiscal.hasNumbers(EcfType.CREDITO_FISCAL))
        assertTrue(s.r.fiscal.hasNumbers(EcfType.CONSUMO))
        // Un rango E31 sin vencimiento no sirve (la DGII lo pide en el e-CF).
        s.r.saveFiscalRange(31, 1, 100, null)
        assertFalse(s.r.fiscal.hasNumbers(EcfType.CREDITO_FISCAL))
        s.r.db.fiscalQueries.ranges().executeAsList().filter { it.type == 31L }.forEach { s.r.db.fiscalQueries.deleteSequence(it.id) }
        s.r.saveFiscalRange(31, 1, 100, System.currentTimeMillis() + 365L * 86_400_000)
        assertTrue(s.r.fiscal.hasNumbers(EcfType.CREDITO_FISCAL))
        val id = s.r.placeShopOrder(order(s, listOf(ShopItemReq(s.res, 2.0, "En cuadritos")), rnc = "131-45678-2", rncName = "Colmado Méndez SRL"))
        val sale = s.r.chargeDelivery(id, PaymentMethods.CASH, fiscal = FiscalChoice(31, "131456782", "Colmado Méndez SRL"))
        val doc = s.r.db.fiscalQueries.docBySale(sale).executeAsList().single()
        assertEquals(31L, doc.type); assertTrue(doc.encf.startsWith("E31")); assertEquals(rnc, doc.buyerRnc); assertEquals("Colmado Méndez SRL", doc.buyerName)
        // El e-CF lleva solo el nombre del producto (la nota no va a la DGII).
        assertFalse(doc.xml.contains("cuadritos"))
        // Lo cambió a consumo (o no había E31): factura de consumo.
        val id2 = s.r.placeShopOrder(order(s, listOf(ShopItemReq(s.arroz, 1.0)), rnc = rnc, rncName = "Colmado Méndez SRL").copy(phone = "829-555-0177"))
        val sale2 = s.r.chargeDelivery(id2, PaymentMethods.CASH)
        assertEquals(32L, s.r.db.fiscalQueries.docBySale(sale2).executeAsList().single().type)
        s.r.close()
    }

    @Test
    fun elPrincipalDebeEntenderLasNotas() {
        assertEquals(42, NET_LEVEL_LINE_NOTES); assertTrue(NET_LEVEL >= NET_LEVEL_LINE_NOTES)
        val l = CartLine(1, "Res", "", 1.0, 100, 50, true, null, true)
        assertFalse(Delivery.needsNotesPrincipal(Op.SaveDelivery(id = null, uid = "", clientId = null, clientName = "A", address = "B", lines = listOf(l))))
        assertTrue(Delivery.needsNotesPrincipal(Op.SaveDelivery(id = null, uid = "", clientId = null, clientName = "A", address = "B", lines = listOf(l.copy(note = "En cuadritos")))))
        assertFalse(Delivery.needsNotesPrincipal(Op.ChargeDelivery(1, PaymentMethods.CASH)))
        assertTrue(Delivery.needsNotesPrincipal(Op.ChargeDelivery(1, PaymentMethods.CASH, fiscal = FiscalChoice(31, rnc, "X"))))
    }
}
