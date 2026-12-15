package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CatalogApi
import com.vitrinapos.data.CatalogItem
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.ScanCodes
import com.vitrinapos.data.ScanCreate
import com.vitrinapos.data.ScanRemoval
import com.vitrinapos.data.ScanResult
import com.vitrinapos.data.asDraft
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Escanear y crear → quitar de la lista (el zafacón): deshace lo que hizo la sesión. Lo creado y sin usar se borra (y su
 * existencia sale con un ajuste); lo que ya se vendió se queda en el catálogo; a lo que ya tenías le vuelve el precio y la
 * existencia (con un ajuste en el kardex). Con "Deshacer" vuelve todo. Sin permiso no cambia nada.
 */
class EscanearQuitarTest {
    private fun ean(base12: String): String {
        val sum = base12.reversed().mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 3 else 1 }.sum()
        return base12 + ((10 - sum % 10) % 10)
    }

    private object SinCatalogo : CatalogApi {
        override suspend fun catalogLookup(codes: List<String>): List<CatalogItem> = emptyList()
        override suspend fun catalogSearch(text: String): List<CatalogItem> = emptyList()
        override suspend fun catalogPhoto(name: String): ByteArray? = null
    }

    private fun repo(tag: String) = Repository(ServerLikePlatform(Files.createTempDirectory(tag).toFile())).also {
        runBlocking { it.updateSettings { s -> s.copy(businessName = "Colmado La Esquina", taxRate = 18.0, requireCash = false) } }
    }

    private fun moves(r: Repository, id: Long) = r.db.stockMoveQueries.selectByProduct(id).executeAsList()
    private fun product(r: Repository, id: Long) = r.db.productQueries.selectById(id).executeAsOne()

    /** Escanea un código nuevo y lo guarda con nombre, precio y "Tengo": queda creado en el catálogo. */
    private suspend fun ScanCreate.create(code: String, name: String, price: Long, stock: Double) =
        save(assertIs<ScanResult.NotFound>(scan(code)).entry.copy(name = name, price = price, cost = price / 2, stock = stock))

    @Test
    fun recienCreadoSeBorraYSeDeshace(): Unit = runBlocking {
        val r = repo("quitar-nuevo")
        val scan = ScanCreate(r) { SinCatalogo }
        val salami = ean("746000122334")
        val queso = ean("746000122335")
        val q = scan.create(queso, "Queso de freír Geo", 25_000, 4.0)
        val s = scan.create(salami, "Salami Induveca", 16_500, 12.0)
        assertIs<ScanResult.Again>(scan.scan(salami))
        val id = s.productId!!
        assertEquals(13.0, product(r, id).stock)
        assertEquals(2, ScanCreate.counts(scan.entries.value).fresh)

        val rm = scan.removeEntry(salami)
        assertEquals(ScanRemoval.Kind.DELETED, rm.kind)
        assertEquals("Se quitó «Salami Induveca»", rm.message)
        assertEquals(0L, product(r, id).active, "se borró del catálogo")
        assertEquals(0.0, product(r, id).stock)
        // El kardex cuadra: lo que entró (inicial + el segundo escaneo) sale con un ajuste.
        val m = moves(r, id)
        assertEquals(MoveType.ADJUST to -13.0, m.first().let { it.type to it.qty })
        assertEquals(ScanCreate.REMOVED, m.first().note)
        assertEquals(0.0, m.sumOf { it.qty })
        assertEquals(listOf(queso), scan.entries.value.map { it.code })
        ScanCreate.counts(scan.entries.value).let { assertEquals(1, it.scanned); assertEquals(1, it.fresh) }
        assertNull(r.productForCode(salami, r.db.productQueries.selectActive().executeAsList()))

        // Deshacer: vuelve a la lista donde estaba y el producto se crea otra vez, con su existencia.
        val back = scan.undo(rm)
        assertEquals(listOf(salami, queso), scan.entries.value.map { it.code })
        val again = r.db.productQueries.selectActive().executeAsList().single { it.code == salami }
        assertEquals(back.productId, again.id)
        assertNotEquals(id, again.id)
        assertEquals("Salami Induveca", again.name); assertEquals(16_500, again.price); assertEquals(13.0, again.stock)
        assertFailsWith<RuleException> { scan.undo(rm) }
        assertNotNull(q.productId)
        r.close()
    }

    @Test
    fun conVentasSeQuedaEnElCatalogo(): Unit = runBlocking {
        val r = repo("quitar-vendido")
        val scan = ScanCreate(r) { SinCatalogo }
        val code = ean("746000155512")
        val id = scan.create(code, "Galleta de soda", 5_000, 10.0).productId!!
        r.recordSale(listOf(CartLine.of(product(r, id), 1.0)), null, 0, PaymentMethods.CASH, 10_000, null)
        assertEquals("Ya tiene ventas", r.productUse(id))

        val rm = scan.removeEntry(code) { false }
        assertEquals(ScanRemoval.Kind.KEPT, rm.kind, "ni hace falta el permiso de borrar")
        assertEquals("Ya tiene ventas: se quitó de la lista pero sigue en el catálogo", rm.message)
        assertTrue(scan.entries.value.isEmpty())
        assertEquals(1L, product(r, id).active)
        assertEquals(9.0, product(r, id).stock, "la existencia no se toca")
        // La operación misma tampoco lo borra (por si la venta se hizo en otra caja y no había llegado aquí).
        val e = assertFailsWith<RuleException> { r.deleteProduct(id, unusedOnly = true) }
        assertTrue(e.message!!.endsWith(ScanCreate.IN_USE))
        assertEquals(1L, product(r, id).active)
        scan.undo(rm)
        assertEquals(listOf(code), scan.entries.value.map { it.code })
        r.close()
    }

    @Test
    fun yaLoTeniasVuelveComoEstaba(): Unit = runBlocking {
        val r = repo("quitar-mio")
        val code = ean("746123456789")
        val id = r.saveProduct(ProductDraft(null, "Refresco Country Club 2 L", code, null, null, 9_500, 12_000, 36.0, 6.0, "und", true, true, null, ""))
        val scan = ScanCreate(r) { SinCatalogo }
        assertIs<ScanResult.Mine>(scan.scan(code))
        scan.scan(code); scan.scan(code)
        scan.save(scan.entry(code)!!.copy(price = 12_500, cost = 9_800, stock = 40.0))
        assertEquals(40.0, product(r, id).stock)
        assertEquals(4.0, scan.entry(code)!!.added, "la sesión le sumó 4")
        // Mientras tanto se vendió 1 en caja: eso no se devuelve.
        r.recordSale(listOf(CartLine.of(product(r, id), 1.0)), null, 0, PaymentMethods.CASH, 20_000, null)

        val rm = scan.removeEntry(code)
        assertEquals(ScanRemoval.Kind.REVERTED, rm.kind)
        assertEquals("Se quitó «Refresco Country Club 2 L» y quedó como estaba", rm.message)
        val p = product(r, id)
        assertEquals(1L, p.active)
        assertEquals(12_000, p.price); assertEquals(9_500, p.cost)
        assertEquals(35.0, p.stock, "36 + 4 de la sesión − 1 vendido − 4 que se devuelven")
        val last = moves(r, id).first()
        assertEquals(MoveType.ADJUST to -4.0, last.type to last.qty, "con un ajuste en el kardex, no pisando la existencia")
        assertEquals(ScanCreate.REMOVED, last.note)
        assertTrue(scan.entries.value.isEmpty())

        // Deshacer: vuelve el precio de la sesión y lo que se le quitó de la existencia.
        val back = scan.undo(rm)
        assertEquals(12_500, product(r, id).price); assertEquals(9_800, product(r, id).cost)
        assertEquals(39.0, product(r, id).stock)
        assertEquals(MoveType.ENTRY to 4.0, moves(r, id).first().let { it.type to it.qty })
        assertEquals(4.0, back.added)
        // Y se puede quitar otra vez.
        scan.removeEntry(code)
        assertEquals(12_000, product(r, id).price); assertEquals(35.0, product(r, id).stock)
        r.close()
    }

    @Test
    fun loQueOtroCambioDespuesSeRespeta(): Unit = runBlocking {
        val r = repo("quitar-otro")
        val code = ean("746123456790")
        val id = r.saveProduct(ProductDraft(null, "Aceite Crisol 32 oz", code, null, null, 26_200, 31_000, 18.0, 0.0, "und", true, true, null, ""))
        val scan = ScanCreate(r) { SinCatalogo }
        scan.scan(code)
        scan.save(scan.entry(code)!!.copy(price = 32_000))
        // Otra caja le cambió el precio después.
        r.saveProduct(product(r, id).asDraft().copy(price = 33_000))
        val rm = scan.removeEntry(code)
        assertEquals(ScanRemoval.Kind.LIST, rm.kind, "no había nada de la sesión que devolver")
        assertEquals(33_000, product(r, id).price)
        r.close()
    }

    @Test
    fun sinPermisoNoCambiaNada(): Unit = runBlocking {
        val r = repo("quitar-permiso")
        val scan = ScanCreate(r) { SinCatalogo }
        val nuevo = ean("746000099011")
        val id = scan.create(nuevo, "Habichuelas rojas", 6_500, 5.0).productId!!
        val e = assertFailsWith<RuleException> { scan.removeEntry(nuevo) { it != Permission.DELETE_RECORDS } }
        assertTrue(e.message!!.contains(Permission.DELETE_RECORDS.title))
        assertEquals(1L, product(r, id).active); assertEquals(5.0, product(r, id).stock)
        assertNotNull(scan.entry(nuevo), "sigue en la lista")

        val mio = ean("746000099012")
        val mid = r.saveProduct(ProductDraft(null, "Leche Rica 1 L", mio, null, null, 6_000, 7_500, 10.0, 0.0, "und", true, true, null, ""))
        scan.scan(mio); scan.scan(mio)
        assertFailsWith<RuleException> { scan.removeEntry(mio) { it != Permission.ADJUST_STOCK } }
        assertEquals(11.0, product(r, mid).stock)
        assertNotNull(scan.entry(mio))
        // Con el permiso, sí.
        assertEquals(ScanRemoval.Kind.REVERTED, scan.removeEntry(mio) { it == Permission.ADJUST_STOCK }.kind)
        assertEquals(10.0, product(r, mid).stock)

        // Lo que todavía no era producto (sin precio) solo sale de la lista: no pide permisos.
        val sinPrecio = ean("746000099013")
        scan.scan(sinPrecio)
        assertEquals(ScanRemoval.Kind.LIST, scan.removeEntry(sinPrecio) { false }.kind)
        assertNull(scan.entry(sinPrecio))
        r.close()
    }

    @Test
    fun lectorConOtroIdiomaDeTeclado(): Unit = runBlocking {
        assertEquals(listOf("JACL-P210"), ScanCodes.layoutVariants("JACL'P210"))
        assertEquals(listOf("JACL'P210"), ScanCodes.layoutVariants("JACL-P210"))
        assertTrue(ScanCodes.layoutVariants("7460001223345").isEmpty())
        val r = repo("quitar-teclado")
        val id = r.saveProduct(ProductDraft(null, "Bujía", "JACL-P210", null, null, 15_000, 25_000, 8.0, 0.0, "und", true, true, null, ""))
        val all = r.db.productQueries.selectActive().executeAsList()
        assertEquals(id, r.productForCode("JACL'P210", all)?.id, "Vender lo encuentra igual")
        val scan = ScanCreate(r) { SinCatalogo }
        assertEquals(id, assertIs<ScanResult.Mine>(scan.scan("JACL'P210")).entry.productId)
        assertIs<ScanResult.Again>(scan.scan("JACL-P210"), "es el mismo de la lista")
        // Si uno tiene el código tal cual, gana ese.
        val other = r.saveProduct(ProductDraft(null, "Otro", "JACL'P210", null, null, 1_000, 2_000, 0.0, 0.0, "und", true, true, null, ""))
        assertEquals(other, r.productForCode("JACL'P210", r.db.productQueries.selectActive().executeAsList())?.id)
        r.close()
    }
}
