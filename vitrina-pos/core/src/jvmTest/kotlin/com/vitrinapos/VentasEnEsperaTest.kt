package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ControlledRx
import com.vitrinapos.data.HeldLine
import com.vitrinapos.data.HeldSale
import com.vitrinapos.data.HeldSales
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.SaleInsurance
import com.vitrinapos.data.WashPlanSale
import com.vitrinapos.db.Product
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ventas en espera: lo que se guarda en el equipo vuelve igual (fundas, ofertas, descuentos y todo lo del carrito), el
 * precio que cambió mientras esperaba se encuentra (y no el que se cambió a mano), lo que ya no se vende se quita y el
 * nombre "Venta N" no se repite.
 */
class VentasEnEsperaTest {
    private val funda = Pack("Funda", 100.0, 14_500, "7622210100665")
    private val tres = Pack(qty = 3.0, price = 500, deal = true)

    private class Shop(val r: Repository, val menta: Product, val aceite: Product, val arroz: Product, val salami: Product)

    private fun shop(tag: String): Shop = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory(tag).toFile()))
        val menta = r.saveProduct(ProductDraft(null, "Menta Halls", "7622210100658", null, null, 100, 250, 1000.0, 0.0, "und", true, true, null, "", packs = listOf(funda, tres)))
        val aceite = r.saveProduct(ProductDraft(null, "Aceite Crisol", "7461234500017", null, null, 14_000, 16_000, 30.0, 0.0, "und", true, true, null, ""))
        val arroz = r.saveProduct(ProductDraft(null, "Arroz Selecto", "7460001", null, null, 3_800, 4_500, 50.0, 0.0, "und", true, true, null, ""))
        val salami = r.saveProduct(ProductDraft(null, "Salami", "SAL-1", null, null, 12_000, 18_000, 20.0, 0.0, "lb", true, true, null, ""))
        Shop(r, r.productById(menta)!!, r.productById(aceite)!!, r.productById(arroz)!!, r.productById(salami)!!)
    }

    /** Un carrito con de todo: suelto, la funda elegida, la oferta que puso el carrito, peso de báscula y un precio cambiado a mano. */
    private fun heldOf(s: Shop): HeldSale {
        val lines = listOf(
            CartLine.of(s.aceite, 2.0),
            CartLine.ofPack(s.menta, funda, 1.0, "RD$"),
            CartLine.ofPack(s.menta, tres, 2.0, "RD$", auto = true),
            CartLine.of(s.salami, 1.25).copy(scale = "2200001001275"),
            CartLine.of(s.arroz, 3.0).copy(price = 4_000),
        )
        val products = listOf(s.menta, s.aceite, s.arroz, s.salami).associateBy { it.id }
        return HeldSale(
            id = "a1", name = "Juan", heldAt = 1_000_000, userId = 3, userName = "Ana",
            lines = lines.map { HeldSales.lineOf(it, products[it.productId]) },
            clientId = 7, clientName = "Juan Pérez", discount = 1_500, quoteId = 9, orderId = 11, ecfType = 31, note = "Sin hielo",
            callName = "Juancito", priceAuth = "Ana", payMethod = PaymentMethods.CREDIT, pays = listOf(PayPart(PaymentMethods.CASH, 5_000, received = 10_000)),
            washId = 4, washPlan = WashPlanSale(2, listOf("A123456")), insurance = SaleInsurance(1, "ARS Uno", "123", "AUT-1", 20_000, rx = true),
            rx = ControlledRx("Ana", "001", "Dr. Pérez", "EX-1", "R-5"),
        )
    }

    @Test
    fun seGuardaYSeLeeIgual() {
        val s = shop("espera-ida-vuelta")
        val held = heldOf(s)
        val other = held.copy(id = "b2", name = "Mesa 1", lines = held.lines.take(1), clientId = null, clientName = "")
        val back = HeldSales.decode(HeldSales.encode(listOf(held, other)))
        assertEquals(listOf(held, other), back)
        // La funda, la oferta y el peso siguen siendo lo que eran.
        val lines = back[0].cart
        assertEquals(100.0, lines[1].packQty); assertFalse(lines[1].deal); assertEquals(14_500, lines[1].price)
        assertEquals(3.0, lines[2].packQty); assertTrue(lines[2].deal); assertEquals(500, lines[2].price)
        assertEquals("2200001001275", lines[3].scale)
        assertEquals(1_500, back[0].discount); assertEquals(31, back[0].ecfType); assertEquals("Juancito", back[0].callName)
        // 5 productos (líneas), no las unidades.
        assertEquals(5, back[0].count)
        // El precio de catálogo de cada línea: el de la funda y la oferta, ninguno para la báscula, y el arroz se cambió a mano.
        assertEquals(listOf(16_000L, 14_500L, 500L, null, 4_500L), held.lines.map { it.catalogPrice })
        assertTrue(HeldSales.decode("").isEmpty())
        assertTrue(HeldSales.decode("{dañado").isEmpty())
        assertEquals("", HeldSales.encode(emptyList()))
    }

    @Test
    fun elPrecioQueCambioMientrasEsperaba() {
        val s = shop("espera-precios")
        val held = heldOf(s)
        // Nada cambió: entra igual.
        val same = HeldSales.resume(held, listOf(s.menta, s.aceite, s.arroz, s.salami))
        assertTrue(same.changes.isEmpty()); assertTrue(same.missing.isEmpty()); assertEquals(held.cart, same.lines)
        // El aceite sube a RD$165 y la funda a RD$150; el arroz (cambiado a mano) también subió, pero no se toca.
        val newFunda = funda.copy(price = 15_000)
        val menta2 = s.menta.copy(packs = com.vitrinapos.data.Packs.encode(listOf(newFunda, tres)))
        val r = HeldSales.resume(held, listOf(menta2, s.aceite.copy(price = 16_500), s.arroz.copy(price = 5_000), s.salami.copy(price = 20_000)))
        assertEquals(listOf("Aceite Crisol" to (16_000L to 16_500L), "Menta Halls · Funda (100)" to (14_500L to 15_000L)), r.changes.map { it.name to (it.old to it.new) })
        assertEquals(listOf(0, 1), r.changes.map { it.index })
        assertEquals(16_500, r.lines[0].price); assertEquals(15_000, r.lines[1].price)
        assertEquals(4_000, r.lines[4].price, "el precio cambiado a mano se queda")
        assertEquals(held.cart[3], r.lines[3], "la etiqueta de la báscula no se compara")
        assertEquals("1 precio cambió mientras esperaba:", HeldSales.changesTitle(1))
        assertEquals("2 precios cambiaron mientras esperaba:", HeldSales.changesTitle(2))
    }

    @Test
    fun loQueYaNoSeVendeSeQuita() {
        val s = shop("espera-borrados")
        val held = heldOf(s)
        // El arroz se desactivó y el salami se borró.
        val r = HeldSales.resume(held, listOf(s.menta, s.aceite, s.arroz.copy(active = 0)))
        assertEquals(listOf("Salami", "Arroz Selecto"), r.missing)
        assertEquals(3, r.lines.size)
        assertTrue(r.lines.none { it.productId == s.arroz.id || it.productId == s.salami.id })
        assertEquals("Se quitó Arroz Selecto: ya no está a la venta", HeldSales.missingText(listOf("Arroz Selecto")))
        assertEquals("Se quitaron Salami, Arroz Selecto: ya no están a la venta", HeldSales.missingText(r.missing))
        // Una línea sin producto (una tarjeta de regalo) no se quita.
        val gift = held.copy(lines = listOf(HeldLine(CartLine(null, "Tarjeta de regalo", "", 1.0, 100_000, 0, false, null, false, giftCode = "REG-1"))))
        assertEquals(1, HeldSales.resume(gift, emptyList()).lines.size)
    }

    @Test
    fun ventaNSinRepetir() {
        fun h(name: String) = HeldSale(id = name, name = name, heldAt = 0)
        assertEquals("Venta 1", HeldSales.nextName(emptyList()))
        assertEquals("Venta 4", HeldSales.nextName(listOf(h("Juan"), h("Señora de rojo"), h("Venta 3"))))
        // Si "Venta 3" ya está con dos en espera, sigue con la 4.
        assertEquals("Venta 4", HeldSales.nextName(listOf(h("Venta 3"), h("Mesa 1"))))
        assertEquals("Venta 2", HeldSales.nextName(listOf(h("venta 3"))))
    }

    @Test
    fun cuantoLlevaEsperando() {
        val sale = HeldSale(id = "x", name = "Juan", heldAt = 0)
        assertEquals("4 min", HeldSales.ageText(sale, 4 * 60_000L + 30_000))
        assertEquals("1 h 5 min", HeldSales.ageText(sale, 65 * 60_000L))
        assertEquals("2 h", HeldSales.ageText(sale, 120 * 60_000L))
        assertFalse(HeldSales.stale(sale, 29 * 60_000L))
        assertTrue(HeldSales.stale(sale, 30 * 60_000L))
        assertEquals("1 producto", HeldSales.countText(1))
        assertEquals("3 productos", HeldSales.countText(3))
        assertNull(HeldSales.catalogPrice(CartLine(null, "x", "", 1.0, 1, 0, false, null, false), null))
    }
}
