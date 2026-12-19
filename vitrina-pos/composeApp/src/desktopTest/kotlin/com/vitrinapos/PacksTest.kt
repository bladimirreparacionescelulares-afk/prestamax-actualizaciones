package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Presentaciones (funda de 300) y ofertas por cantidad (2 por 5, 4 por 10). */
class PacksTest {
    private val deals = listOf(Pack(qty = 2.0, price = 500, deal = true), Pack(qty = 4.0, price = 1000, deal = true))

    @Test
    fun laMejorOfertaParaElCliente() {
        // 7 mentas a RD$3: 4 por 10 + 2 por 5 + 1 = RD$18.
        val (split, loose) = Packs.bestSplit(7.0, 300, deals)
        assertEquals(listOf(4.0 to 1, 2.0 to 1), split.map { it.first.qty to it.second })
        assertEquals(1.0, loose)
        assertEquals(1800, Packs.bestPrice(7.0, 300, deals))
        assertEquals(300, Packs.bestPrice(1.0, 300, deals))
        assertEquals(2000, Packs.bestPrice(8.0, 300, deals))
        // Una oferta que no conviene no se usa.
        assertEquals(600, Packs.bestPrice(2.0, 300, listOf(Pack(qty = 2.0, price = 700, deal = true))))
        // Problemas al guardar.
        assertTrue(Packs.problem(listOf(Pack(qty = 1.0, price = 100, deal = true)), 300)!!.contains("2 o más"))
        assertTrue(Packs.problem(listOf(Pack(name = "", qty = 300.0, price = 25_000)), 300)!!.contains("nombre"))
        assertNull(Packs.problem(deals + Pack(name = "Funda", qty = 300.0, price = 25_000, code = "746"), 300))
    }

    @Test
    fun fundaDeMentas(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("packs").toString())
        val repo = AppGraph(DesktopPlatform()).repo
        repo.openCashSession(0)
        val funda = Pack(name = "Funda", qty = 300.0, price = 25_000, code = "7460170303012")
        val id = repo.saveProduct(ProductDraft(null, "Menta Halls", "MEN-1", null, null, 60, 300, 1245.0, 0.0, "und", true, true, null, "", packs = deals + funda))
        val p = repo.productById(id)!!
        assertEquals("4 fundas y 45 sueltas (1245)", Packs.stockText(p))
        assertEquals(id, repo.packForCode("7460170303012", listOf(p))?.first?.id)
        // Guardar sin tocar las presentaciones (otra pantalla) no las borra.
        repo.saveProduct(ProductDraft(id, "Menta Halls", "MEN-1", null, null, 60, 300, 0.0, 0.0, "und", true, true, null, ""))
        assertEquals(3, Packs.of(repo.productById(id)!!).size)
        // Otro producto no puede usar el código de la funda.
        val dup = runCatching { repo.saveProduct(ProductDraft(null, "Chicle", "7460170303012", null, null, 60, 300, 0.0, 0.0, "und", true, true, null, "")) }.exceptionOrNull()
        assertTrue(dup != null)
        val dup2 = runCatching { repo.saveProduct(ProductDraft(null, "Chicle", "CHI-1", null, null, 60, 300, 0.0, 0.0, "und", true, true, null, "",
            packs = listOf(Pack(name = "Caja", qty = 50.0, price = 1000, code = "7460170303012")))) }.exceptionOrNull()
        assertTrue(dup2?.message?.contains("Menta Halls") == true, "$dup2")
        // Vender una funda y 7 sueltas (con ofertas): salen 307.
        val lines = listOf(CartLine.ofPack(p, funda), CartLine.ofPack(p, deals[1]), CartLine.ofPack(p, deals[0]), CartLine.of(p, 1.0))
        assertEquals(25_000L + 1_800, lines.sumOf { it.amount })
        val sale = repo.recordSale(lines, null, 0, PaymentMethods.CASH, 30_000, null)
        assertEquals(1245.0 - 307, repo.productById(id)!!.stock)
        val items = repo.saleItems(sale)
        assertEquals(listOf(300.0, 4.0, 2.0, 1.0), items.map { it.packQty })
        assertEquals(60L * 300, items[0].cost)
        // No se puede vender más de lo que hay (en unidades).
        val tooMuch = runCatching { repo.recordSale(listOf(CartLine.ofPack(p, funda, 4.0)), null, 0, PaymentMethods.CASH, 100_000, null) }.exceptionOrNull()
        assertTrue(tooMuch?.message?.contains("solo quedan") == true, "$tooMuch")
        // Devolver la funda regresa 300.
        repo.returnSale(sale, listOf(ReturnLine(items[0].id, 1.0)), "Cliente se arrepintió", PaymentMethods.CASH)
        assertEquals(1245.0 - 7, repo.productById(id)!!.stock)
        // Anular otra venta regresa sus unidades.
        val s2 = repo.recordSale(listOf(CartLine.ofPack(p, funda, 2.0)), null, 0, PaymentMethods.CASH, 50_000, null)
        assertEquals(1238.0 - 600, repo.productById(id)!!.stock)
        repo.voidSale(s2, "Error")
        assertEquals(1238.0, repo.productById(id)!!.stock)
        repo.close()
    }
}
