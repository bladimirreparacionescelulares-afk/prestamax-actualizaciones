package com.vitrinapos

import com.vitrinapos.data.CatalogApi
import com.vitrinapos.data.CatalogItem
import com.vitrinapos.data.LookupGap
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ScanCreate
import com.vitrinapos.data.ScanResult
import com.vitrinapos.data.ScanStatus
import com.vitrinapos.data.VitrinaCatalog
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Escanear y crear: lo que ya tienes, lo que sale del catálogo Vitrina, lo que se escribe una vez, el mismo código dos
 * veces (suma a "Tengo"), el modo rápido (sin precio no entra al catálogo) y que la sesión sobrevive al cerrar la app.
 * La existencia cambia con entradas y ajustes, así el kardex cuadra.
 */
class EscanearYCrearTest {
    private fun ean(base12: String): String {
        val sum = base12.reversed().mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 3 else 1 }.sum()
        return base12 + ((10 - sum % 10) % 10)
    }

    private class Catalogo(val items: Map<String, CatalogItem>) : CatalogApi {
        var down = false
        var asked = 0
        override suspend fun catalogLookup(codes: List<String>): List<CatalogItem> { asked++; if (down) throw IOException("Sin internet"); return codes.mapNotNull { items[it] } }
        override suspend fun catalogSearch(text: String): List<CatalogItem> { if (down) throw IOException("Sin internet"); return items.values.filter { it.name.contains(text, true) } }
        override suspend fun catalogPhoto(name: String): ByteArray? = null
    }

    private fun moves(r: Repository, id: Long) = r.db.stockMoveQueries.selectByProduct(id).executeAsList()

    @Test
    fun escanearCrearYSumar(): Unit = runBlocking {
        val dir = Files.createTempDirectory("escanear").toFile()
        val r = Repository(ServerLikePlatform(dir))
        r.updateSettings { it.copy(businessName = "Colmado La Esquina", taxRate = 18.0) }
        val refresco = ean("746123456789")
        val arroz = ean("746000120034")
        val salami = ean("746000122334")
        val rid = r.saveProduct(ProductDraft(null, "Refresco Country Club 2 L", refresco, null, null, 9_500, 12_000, 36.0, 6.0, "und", true, true, null, ""))
        val cat = Catalogo(mapOf(arroz to CatalogItem(arroz, "ARROZ SELECTO 5 LB", category = "Víveres", unit = "und", itbis = 0.0, confirmed = 3)))
        val scan = ScanCreate(r) { cat }

        // 1. Ya lo tienes: sale con su precio y lo que hay.
        val mine = scan.scan(refresco)
        assertIs<ScanResult.Mine>(mine)
        assertEquals(36.0, mine.entry.stock); assertEquals(12_000, mine.entry.price)
        assertEquals(0, cat.asked, "lo que ya tienes no se busca afuera")
        // El mismo código otra vez: +1 en "Tengo" con una entrada de mercancía (kardex), sin repetirlo en la lista.
        val again = scan.scan(refresco)
        assertIs<ScanResult.Again>(again)
        assertEquals(37.0, again.entry.stock)
        assertEquals(37.0, r.db.productQueries.selectById(rid).executeAsOne().stock)
        assertEquals(1, scan.entries.value.size)
        assertEquals(MoveType.ENTRY to ScanCreate.NOTE, moves(r, rid).first().let { it.type to it.note })
        // Cambiar el precio y bajar lo que hay: el producto cambia y el ajuste queda en el kardex.
        scan.save(again.entry.copy(price = 12_500, stock = 30.0))
        val p = r.db.productQueries.selectById(rid).executeAsOne()
        assertEquals(12_500, p.price); assertEquals(30.0, p.stock)
        assertEquals(MoveType.ADJUST, moves(r, rid).first().type)
        assertEquals(-7.0, moves(r, rid).first().qty)

        // 2. Del catálogo Vitrina: nombre limpio, categoría, exento. Sin precio todavía: no entra al catálogo.
        val found = scan.scan(arroz)
        assertIs<ScanResult.FromCatalog>(found)
        assertEquals("Arroz Selecto 5 lb", found.entry.name)
        assertEquals(0.0, found.entry.itbis)
        assertEquals(ScanStatus.NO_PRICE, ScanCreate.status(found.entry))
        val created = scan.save(found.entry.copy(price = 28_500, cost = 24_000, stock = 24.0))
        val aid = created.productId!!
        val a = r.db.productQueries.selectById(aid).executeAsOne()
        assertEquals("Arroz Selecto 5 lb", a.name); assertEquals(arroz, a.code); assertEquals(0L, a.taxable)
        assertEquals(24.0, a.stock)
        assertEquals("Víveres", r.db.categoryQueries.selectAll().executeAsList().single { it.id == a.categoryId }.name)
        assertEquals(MoveType.INITIAL to 24.0, moves(r, aid).single().let { it.type to it.qty }, "lo que había entra como existencia inicial")
        assertEquals(ScanStatus.READY, ScanCreate.status(created))

        // 3. No está en ningún catálogo: se escribe. Sin precio queda en la lista; con precio, entra como "Nuevo".
        val nf = scan.scan(salami)
        assertIs<ScanResult.NotFound>(nf)
        assertEquals(LookupGap.NONE, nf.gap)
        val noPrice = scan.save(nf.entry.copy(name = "Salami Induveca Súper Especial", category = "Embutidos", unit = "lb", stock = 12.0))
        assertNull(noPrice.productId)
        assertEquals(ScanStatus.NO_PRICE, ScanCreate.status(noPrice))
        assertNull(r.db.productQueries.selectByCode(salami).executeAsOneOrNull(), "sin precio no se crea (se vendería en 0)")
        val withPrice = scan.save(noPrice.copy(price = 16_500))
        assertEquals(ScanStatus.NEW, ScanCreate.status(withPrice))
        val s = r.db.productQueries.selectByCode(salami).executeAsOne()
        assertEquals("lb", s.unit); assertEquals(12.0, s.stock); assertEquals(1L, s.taxable)

        val c = ScanCreate.counts(scan.entries.value)
        assertEquals(3, c.scanned); assertEquals(1, c.catalog); assertEquals(1, c.fresh); assertEquals(0, c.noPrice); assertEquals(3, c.today)
        assertEquals(listOf(salami, arroz, refresco), scan.entries.value.map { it.code }, "el último escaneado primero")
    }

    @Test
    fun modoRapidoYLaSesionSobrevive(): Unit = runBlocking {
        val dir = Files.createTempDirectory("rapido").toFile()
        var r = Repository(ServerLikePlatform(dir))
        val aceite = ean("746012340001")
        val nuevo = ean("746000055512")
        val cat = Catalogo(mapOf(aceite to CatalogItem(aceite, "Aceite Crisol 32 oz", category = "Aceites", itbis = 18.0, source = VitrinaCatalog.OFF)))
        var scan = ScanCreate(r) { cat }
        scan.setQuick(true)
        // Modo rápido: solo se escanea. Lo del catálogo queda "Falta precio"; lo desconocido, "Falta nombre".
        assertIs<ScanResult.FromCatalog>(scan.scan(aceite))
        assertIs<ScanResult.NotFound>(scan.scan(nuevo))
        // El mismo código dos veces suma, no repite.
        assertIs<ScanResult.Again>(scan.scan(nuevo))
        assertEquals(2.0, scan.entry(nuevo)!!.stock)
        assertEquals(listOf(ScanStatus.NO_NAME, ScanStatus.NO_PRICE), scan.entries.value.map { ScanCreate.status(it) })
        assertEquals(ScanCreate.OFF, scan.entry(aceite)!!.origin)
        assertEquals(0, r.db.productQueries.selectActive().executeAsList().size, "sin precio no se crea nada")
        assertEquals(2, ScanCreate.counts(scan.entries.value).noPrice)

        // Se cierra la app: la sesión y el modo rápido siguen.
        r.close()
        r = Repository(ServerLikePlatform(dir))
        scan = ScanCreate(r) { cat }
        assertTrue(scan.quick.value)
        assertEquals(listOf(nuevo, aceite), scan.entries.value.map { it.code })
        // Los precios se ponen después en la lista.
        scan.save(scan.entry(aceite)!!.copy(price = 31_000, cost = 26_200))
        scan.save(scan.entry(nuevo)!!.copy(name = "Galleta de soda (paquete)", price = 5_000))
        assertEquals(setOf("Aceite Crisol 32 oz", "Galleta de soda (paquete)"), r.db.productQueries.selectActive().executeAsList().map { it.name }.toSet())
        assertEquals(2.0, r.db.productQueries.selectByCode(nuevo).executeAsOne().stock)
        assertEquals(0, ScanCreate.counts(scan.entries.value).noPrice)
        scan.finish()
        assertTrue(ScanCreate(r) { cat }.entries.value.isEmpty())
        r.close()
    }

    @Test
    fun sinInternetOSinCuenta(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("sinred").toFile()))
        val cat = Catalogo(emptyMap()).apply { down = true }
        val off = ScanCreate(r) { cat }.scan(ean("746000099001"))
        assertIs<ScanResult.NotFound>(off)
        assertEquals(LookupGap.OFFLINE, off.gap)
        assertTrue(ScanCreate(r) { cat }.suggestions("salami").isEmpty())
        val none = ScanCreate(r) { null }.scan(ean("746000099002"))
        assertEquals(LookupGap.NO_ACCOUNT, (none as ScanResult.NotFound).gap)
        r.close()
    }

    @Test
    fun codigosYNombres() {
        assertTrue(VitrinaCatalog.validCode("7501031311309"))
        assertTrue(VitrinaCatalog.validCode("036000291452"), "UPC-A")
        assertTrue(VitrinaCatalog.validCode("96385074"), "EAN-8")
        assertFalse(VitrinaCatalog.validCode("7501031311308"), "dígito verificador malo")
        assertFalse(VitrinaCatalog.validCode(ean("200123456789")), "código interno de la tienda")
        assertFalse(VitrinaCatalog.validCode("HUE-01"))
        assertFalse(VitrinaCatalog.validCode("0000000000000"))
        assertFalse(VitrinaCatalog.validCode("12345"))
        assertEquals("Arroz Selecto 5 lb", VitrinaCatalog.cleanName("  ARROZ   SELECTO 5 LB "))
        assertEquals("Leche Entera de Vaca 1 L", VitrinaCatalog.cleanName("LECHE ENTERA DE VACA 1 L"))
        assertEquals("Salami Induveca", VitrinaCatalog.cleanName("\"Salami Induveca\""))
        assertEquals(VitrinaCatalog.nameKey("Café Santo Domingo, 1 LB"), VitrinaCatalog.nameKey("cafe santo domingo 1 lb"))
        assertEquals("lb", VitrinaCatalog.cleanUnit("Libras"))
        assertEquals("und", VitrinaCatalog.cleanUnit("cosa rara"))
        assertNull(VitrinaCatalog.cleanItbis(12.0))
    }
}
