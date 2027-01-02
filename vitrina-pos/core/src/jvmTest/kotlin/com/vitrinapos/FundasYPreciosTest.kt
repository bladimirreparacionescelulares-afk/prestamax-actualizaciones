package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Costs
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Units
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Lo que se vende suelto y por funda (la menta de la guía 4.2): a RD$2.50, la funda de 100 a RD$145 y "3 por RD$5".
 * El carrito cobra siempre lo más barato (también la funda con 100 sueltas), el código de la funda se guarda en la
 * presentación, el conteo la reconoce, el costo 0 no baja el promedio y los nombres salen en plural bien escritos.
 */
class FundasYPreciosTest {
    private val funda = Pack("Funda", 100.0, 14_500, "7622210100665")
    private val tres = Pack(qty = 3.0, price = 500, deal = true)
    private val packs = listOf(funda, tres)

    private fun split(n: Double) = Packs.bestSplit(n, 250, packs).let { (s, loose) -> s.map { (k, c) -> (if (k.deal) "oferta" else k.name) to c } to loose }

    @Test
    fun laFundaEntraEnLaCuentaMasBarata() {
        // 7: 2 × (3 por 5) + 1 suelta = RD$12.50 (la funda no llega).
        assertEquals(listOf("oferta" to 2) to 1.0, split(7.0)); assertEquals(1_250, Packs.bestPrice(7.0, 250, packs))
        // 20: 6 × (3 por 5) + 2 = RD$35.00.
        assertEquals(listOf("oferta" to 6) to 2.0, split(20.0)); assertEquals(3_500, Packs.bestPrice(20.0, 250, packs))
        // 100: la funda, RD$145 (antes 33 × 5 + 2.50 = RD$167.50).
        assertEquals(listOf("Funda" to 1) to 0.0, split(100.0)); assertEquals(14_500, Packs.bestPrice(100.0, 250, packs))
        // 103: la funda + 1 × (3 por 5) = RD$150.
        assertEquals(listOf("Funda" to 1, "oferta" to 1) to 0.0, split(103.0)); assertEquals(15_000, Packs.bestPrice(103.0, 250, packs))
        // 250: 2 fundas + 16 × (3 por 5) + 2 = 290 + 80 + 5 = RD$375.
        assertEquals(listOf("Funda" to 2, "oferta" to 16) to 2.0, split(250.0)); assertEquals(37_500, Packs.bestPrice(250.0, 250, packs))
        // Una funda más cara que las sueltas nunca se usa; con solo las ofertas, como siempre.
        assertEquals(16_750, Packs.bestPrice(100.0, 250, listOf(funda.copy(price = 30_000), tres)))
        assertEquals(16_750, Packs.bestPrice(100.0, 250, listOf(tres)))
        // A igual precio gana la presentación (una línea en el ticket).
        assertEquals(listOf("Funda" to 1) to 0.0, Packs.bestSplit(100.0, 250, listOf(Pack(qty = 100.0, price = 14_500, deal = true), funda)).let { (s, l) -> s.map { it.first.name to it.second } to l })
    }

    @Test
    fun laCuentaEscrita(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("fundas-cuenta").toFile()))
        val id = r.saveProduct(ProductDraft(null, "Menta Halls", "7622210100658", null, null, 100, 250, 1000.0, 100.0, "und", true, true, null, "", packs = packs))
        val p = r.productById(id)!!
        assertEquals(listOf("1 funda (RD$145.00)"), Packs.splitParts(p, 100.0, "RD$"))
        assertEquals(listOf("1 funda (RD$145.00)", "1 × (3 por RD$5.00)"), Packs.splitParts(p, 103.0, "RD$"))
        assertEquals(listOf("2 fundas (RD$290.00)", "16 × (3 por RD$5.00)", "2 × RD$2.50"), Packs.splitParts(p, 250.0, "RD$"))
        assertNull(Packs.splitParts(p, 20.0, "RD$"), "sin funda: la cuenta de siempre, con las ofertas")
        // El carrito: 103 sueltas = la funda (que puso el carrito) + la oferta; en la línea de la funda, la nota.
        val (s, loose) = Packs.bestSplit(103.0, p.price, Packs.of(p))
        val lines = s.map { (k, c) -> CartLine.ofPack(p, k, c.toDouble(), "RD$", auto = true) } + (if (loose > 0) listOf(CartLine.of(p, loose)) else emptyList())
        assertEquals("100 unidades = 1 funda (RD$145.00)", Packs.autoNote(lines[0], p, "RD$"))
        assertNull(Packs.autoNote(lines[1], p, "RD$"), "la oferta no lleva esa nota")
        assertNull(Packs.autoNote(CartLine.ofPack(p, funda), p, "RD$"), "la funda que se eligió tampoco")
        // Totales e ITBIS (incluido): RD$150, y el ITBIS es el de cada línea.
        val t = r.totalsFor(lines, 0)
        assertEquals(15_000, t.total)
        assertEquals(t.total, lines.sumOf { it.amount })
        // La venta saca 103 del inventario y guarda la funda con sus 100.
        r.openCashSession(0)
        val sale = r.recordSale(lines, null, 0, PaymentMethods.CASH, 15_000, null)
        assertEquals(897.0, r.productById(id)!!.stock)
        assertEquals(listOf(100.0, 3.0), r.saleItems(sale).map { it.packQty })
        assertEquals(listOf(14_500L, 500L), r.saleItems(sale).map { it.price })
        // Una cotización con la funda: al pasarla a la venta, la funda sigue sacando 100 (no 1).
        val q = r.saveQuote(null, null, "Cliente", lines, 0, 15, "", "BORRADOR")
        val back = r.quoteToCart(q)
        assertEquals(listOf(100.0, 3.0), back.map { it.packQty })
        assertEquals(r.totalsFor(lines, 0).total, r.totalsFor(back, 0).total)
        assertEquals(100L * 100, back[0].cost)
        r.close()
    }

    @Test
    fun elCodigoDeLaFundaVaEnLaPresentacion(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("fundas-codigo").toFile()))
        val menta = r.saveProduct(ProductDraft(null, "Menta Halls", "7622210100658", null, null, 100, 250, 1000.0, 100.0, "und", true, true, null, "",
            packs = listOf(funda.copy(code = ""), tres)))
        val leche = r.saveProduct(ProductDraft(null, "Leche Rica 1 L", "7461111111116", null, null, 5_000, 6_500, 10.0, 0.0, "und", true, true, null, ""))
        val f = Packs.presentations(r.productById(menta)!!).first()
        // Se guarda en la funda: la unidad queda como estaba, y el código vende la funda.
        assertEquals("pack", r.addProductCode(menta, "7622210100665", f))
        val p = r.productById(menta)!!
        assertEquals("7622210100658", p.code); assertEquals("", p.altCodes)
        assertEquals("7622210100665", Packs.presentations(p).first().code)
        assertEquals(3.0, Packs.deals(p).first().qty, "la oferta sigue igual")
        val list = r.db.productQueries.selectActive().executeAsList()
        assertEquals(menta to 100.0, r.packForCode("7622210100665", list)?.let { it.first.id to it.second.qty })
        assertEquals("same", r.addProductCode(menta, "7622210100665", Packs.presentations(p).first()))
        // Cambiar el código de la funda por otro.
        assertEquals("pack", r.addProductCode(menta, "7622210100672", Packs.presentations(p).first()))
        assertEquals("7622210100672", Packs.presentations(r.productById(menta)!!).first().code)
        // Los choques: el de otro producto, el de la unidad y una presentación que ya no existe.
        val now = Packs.presentations(r.productById(menta)!!).first()
        assertFailsWith<RuleException> { r.addProductCode(menta, "7461111111116", now) }.let { assertTrue(it.message!!.contains("Leche"), it.message) }
        assertFailsWith<RuleException> { r.addProductCode(menta, "7622210100658", now) }.let { assertTrue(it.message!!.contains("unidad"), it.message) }
        assertFailsWith<RuleException> { r.addProductCode(menta, "7622210100689", Pack("Caja", 50.0, 7_000)) }
        // Y el código de la funda no se le puede poner a otro producto.
        assertFailsWith<RuleException> { r.addProductCode(leche, "7622210100672") }.let { assertTrue(it.message!!.contains("presentación"), it.message) }
        assertTrue(r.activity(0, Long.MAX_VALUE).any { it.action == "Le puso un código" && it.detail.contains("Funda (100)") })
        r.close()
    }

    @Test
    fun elConteoReconoceLaFunda(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("fundas-conteo").toFile()))
        val menta = r.saveProduct(ProductDraft(null, "Menta Halls", "7622210100658", null, null, 100, 250, 1000.0, 100.0, "und", true, true, null, "", packs = packs))
        val list = r.db.productQueries.selectActive().executeAsList()
        // Lo mismo que en Vender: el código de la funda cuenta 100; el de la menta, 1.
        assertEquals(Triple(menta, "Funda", 100.0), r.unitsForCode("7622210100665", list)?.let { (p, k) -> Triple(p.id, k?.name, k?.qty) })
        assertEquals(menta to null, r.unitsForCode("7622210100658", list)?.let { (p, k) -> p.id to k })
        assertNull(r.unitsForCode("0000", list))
        r.close()
    }

    @Test
    fun elCostoCeroNoBajaElPromedio(): Unit = runBlocking {
        // Sin costo escrito (0) y con 50 en existencia: queda el costo de la compra, no la mitad.
        assertEquals(100, Costs.average(50.0, 0, 50.0, 100))
        // Con costo: el promedio de siempre.
        assertEquals(125, Costs.average(50.0, 150, 50.0, 100))
        assertEquals(100, Costs.average(0.0, 150, 10.0, 100))
        // En una compra de verdad.
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("fundas-costo").toFile()))
        r.saveSettings(r.currentSettings().copy(requireCash = false))
        val menta = r.saveProduct(ProductDraft(null, "Menta Halls", "7622210100658", null, null, 0, 250, 500.0, 100.0, "und", true, true, null, "", packs = packs))
        r.savePurchase(null, "Comercial Rodríguez", "", "", System.currentTimeMillis(), listOf(PurchaseLine(menta, 1000.0, 100)), 0, PaymentMethods.CASH, "")
        r.productById(menta)!!.let { assertEquals(100, it.cost, "antes quedaba en RD$0.67"); assertEquals(1500.0, it.stock) }
        r.savePurchase(null, "Comercial Rodríguez", "", "", System.currentTimeMillis(), listOf(PurchaseLine(menta, 500.0, 160)), 0, PaymentMethods.CASH, "")
        assertEquals(115, r.productById(menta)!!.cost, "(1500 × 1.00 + 500 × 1.60) ÷ 2000")
        r.close()
    }

    @Test
    fun losNombresEnPlural() {
        assertEquals("cartones", Units.word("cartón", 2.0))
        assertEquals("fundas", Packs.nameOf(Pack("Funda", 100.0, 1), 2.0))
        assertEquals("cajas", Packs.nameOf(Pack("Caja", 12.0, 1), 3.0))
        assertEquals("pacas", Packs.nameOf(Pack("Paca", 24.0, 1), 2.0))
        assertEquals("blísteres", Packs.nameOf(Pack("Blíster", 10.0, 1), 2.0))
        assertEquals("cartones", Packs.nameOf(Pack("Cartón", 30.0, 1), 2.0))
        assertEquals("cartón", Packs.nameOf(Pack("Cartón", 30.0, 1), 1.0))
        assertEquals("paquetes", Packs.nameOf(Pack("", 6.0, 1), 2.0))
        // La existencia: "7 cartones (210)", ya no "cartónes".
        runBlocking {
            val r = Repository(ServerLikePlatform(Files.createTempDirectory("fundas-plural").toFile()))
            val id = r.saveProduct(ProductDraft(null, "Huevos", "HUE-1", null, null, 650, 900, 210.0, 0.0, "und", false, true, null, "", packs = listOf(Pack("Cartón", 30.0, 24_000))))
            assertEquals("7 cartones (210)", Packs.stockText(r.productById(id)!!))
            r.close()
        }
        assertEquals("1000 unidades", Units.count(1000.0, "und"))
        assertEquals("2.5 libras", Units.count(2.5, "lb"))
        // El aviso de la ficha cuando la funda o la oferta se venden por debajo del costo.
        assertEquals("Por debajo del costo: pierdes RD$5.00 por funda", Packs.lossText(funda, 150, "RD$"))
        assertEquals("Por debajo del costo: pierdes RD$1.00 cada vez que se aplica", Packs.lossText(tres, 200, "RD$"))
        assertNull(Packs.lossText(funda, 100, "RD$")); assertNull(Packs.lossText(funda, 0, "RD$")); assertNull(Packs.lossText(funda, null, "RD$"))
    }
}
