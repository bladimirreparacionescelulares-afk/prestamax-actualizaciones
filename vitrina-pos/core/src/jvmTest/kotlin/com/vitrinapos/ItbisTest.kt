package com.vitrinapos

import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.Itbis
import com.vitrinapos.data.LineInput
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Totals
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfDraft
import com.vitrinapos.fiscal.EcfEmitter
import com.vitrinapos.fiscal.EcfLine
import com.vitrinapos.fiscal.EcfPay
import com.vitrinapos.fiscal.EcfPayment
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ITBIS por producto: 18 %, 16 % (tasa reducida) y exento en la misma venta. */
class ItbisTest {
    // La compra de la maqueta, con los precios con ITBIS incluido.
    private val refresco = LineInput(2.0, 11_000, true)          // 18 % (la del negocio)
    private val yogurt = LineInput(1.0, 18_500, true, 16.0)
    private val cafe = LineInput(1.0, 29_000, true, 16.0)
    private val arroz = LineInput(1.0, 21_000, false)

    @Test
    fun lasTresTasasSoloDondeSeVendenAlimentosOMedicinas() {
        val conTasas = listOf(BusinessType.COLMADO, BusinessType.SUPER, BusinessType.PHARMACY, BusinessType.OTHER)
        conTasas.forEach { assertTrue(com.vitrinapos.data.Itbis.mixedRates(it), it.name) }
        (BusinessType.entries - conTasas.toSet()).forEach { assertFalse(com.vitrinapos.data.Itbis.mixedRates(it), it.name) }
        assertTrue(com.vitrinapos.data.Itbis.mixedRates(null), "sin tipo elegido se muestran como antes")
    }

    @Test
    fun totalesConVariasTasas() {
        val t = Totals.compute(listOf(refresco, yogurt, cafe, arroz), 0, 18.0, true)
        assertEquals(90_500, t.total)
        assertEquals(3_356, t.byRate[18.0])
        assertEquals(6_552, t.byRate[16.0])
        assertEquals(t.tax, t.byRate.values.sum())
        assertEquals(9_908, t.tax)
        assertEquals(80_592, t.beforeTax)
        assertEquals(21_000, t.exempt)
        assertTrue(t.mixed)
    }

    @Test
    fun unaSolaTasaQuedaIgualQueAntes() {
        // Sin tasa propia en las líneas: el mismo ITBIS de siempre y una sola línea de ITBIS.
        val t = Totals.compute(listOf(LineInput(2.0, 50_000, true), LineInput(1.0, 10_000, true)), 5_000, 18.0, false)
        assertEquals(Math.round((100_000 + 10_000) * (105_000.0 / 110_000) * 0.18), t.tax)
        assertEquals(mapOf(18.0 to t.tax), t.byRate)
        assertFalse(t.mixed)
        // Un negocio sin ITBIS (tasa 0): nada lleva ITBIS, aunque el producto diga 16.
        assertEquals(0, Totals.compute(listOf(yogurt), 0, 0.0, true).tax)
    }

    @Test
    fun tasaDeCadaLinea() {
        assertEquals(18.0, Itbis.lineRate(true, null, 18.0))
        assertEquals(16.0, Itbis.lineRate(true, 16.0, 18.0))
        assertEquals(0.0, Itbis.lineRate(false, 16.0, 18.0))
        // En el producto solo se guarda lo que no es la tasa del negocio.
        assertNull(Itbis.stored(18.0, 18.0))
        assertEquals(16.0, Itbis.stored(16.0, 18.0))
        assertEquals(Itbis.Choice.REDUCED, Itbis.choiceOf(true, 16.0, 18.0))
        assertEquals(Itbis.Choice.EXEMPT, Itbis.choiceOf(false, null, 18.0))
        assertEquals(listOf("G", "R", "E"), listOf(18.0, 16.0, 0.0).map(Itbis::letter))
    }

    private fun mixedDraft(type: EcfType = EcfType.CONSUMO) = EcfDraft(
        type = type, encf = Ecf.encf(type, 1), emitter = EcfEmitter("131000001", "Colmado La Esquina", address = "Calle 1"),
        lines = listOf(
            EcfLine("Refresco", "REF", 2.0, 11_000, taxable = true),
            EcfLine("Yogurt", "YOG", 1.0, 18_500, taxable = true, rate = 16.0),
            EcfLine("Café", "CAF", 1.0, 29_000, taxable = true, rate = 16.0),
            EcfLine("Arroz", "ARR", 1.0, 21_000, taxable = false),
        ),
        pricesIncludeTax = true, taxRate = 18.0, issuedAt = 1_760_000_000_000, payments = listOf(EcfPayment(EcfPay.CASH, 90_500)),
    )

    private fun leaf(xml: String, tag: String) = Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)

    @Test
    fun ecfConVariasTasas() {
        val d = mixedDraft()
        val t = Ecf.totals(d)
        assertEquals(90_500, t.total)
        assertEquals(9_908, t.itbis)
        val xml = Ecf.xml(d, d.issuedAt)
        assertEquals("595.92", leaf(xml, "MontoGravadoTotal"))
        assertEquals("186.44", leaf(xml, "MontoGravadoI1"))
        assertEquals("409.48", leaf(xml, "MontoGravadoI2"))
        assertNull(leaf(xml, "MontoGravadoI3"))
        assertEquals("210.00", leaf(xml, "MontoExento"))
        assertEquals("18", leaf(xml, "ITBIS1"))
        assertEquals("16", leaf(xml, "ITBIS2"))
        assertEquals("99.08", leaf(xml, "TotalITBIS"))
        assertEquals("33.56", leaf(xml, "TotalITBIS1"))
        assertEquals("65.52", leaf(xml, "TotalITBIS2"))
        assertEquals("905.00", leaf(xml, "MontoTotal"))
        // El orden del XSD dentro de Totales.
        val order = listOf("MontoGravadoTotal", "MontoGravadoI1", "MontoGravadoI2", "MontoExento", "ITBIS1>", "ITBIS2>", "TotalITBIS>",
            "TotalITBIS1", "TotalITBIS2", "MontoTotal")
        val at = order.map { xml.indexOf("<$it".removeSuffix(">")) }
        assertTrue(at.none { it < 0 } && at == at.sorted(), "orden de Totales: $at")
        // Cada línea con su indicador: 1 (18 %), 2 (16 %), 4 (exento).
        assertEquals(listOf("1", "2", "2", "4"), Regex("<IndicadorFacturacion>(\\d)</IndicadorFacturacion>").findAll(xml).map { it.groupValues[1] }.toList())

        // El resumen (RFCE) con los mismos montos y sin las tasas.
        val rfce = Ecf.rfce(d, "ABC123")
        assertEquals("186.44", leaf(rfce, "MontoGravadoI1"))
        assertEquals("409.48", leaf(rfce, "MontoGravadoI2"))
        assertEquals("65.52", leaf(rfce, "TotalITBIS2"))
        assertFalse(rfce.contains("<ITBIS1>"))
    }

    @Test
    fun ecfDeUnaSolaTasaNoCambia() {
        // Con la tasa del negocio puesta en cada línea sale lo mismo que sin ella.
        val plain = mixedDraft().let { d -> d.copy(lines = d.lines.map { it.copy(rate = null) }) }
        val explicit = plain.copy(lines = plain.lines.map { if (it.taxable) it.copy(rate = 18.0) else it })
        assertEquals(Ecf.xml(plain, plain.issuedAt), Ecf.xml(explicit, explicit.issuedAt))
        assertFalse(Ecf.xml(plain, plain.issuedAt).contains("MontoGravadoI2"))
    }

    @Test
    fun importarYExportarElItbis() {
        assertEquals(true to 16.0, ProductImport.parseTax("16%"))
        assertEquals(true to 16.0, ProductImport.parseTax("16 %"))
        assertEquals(true to 18.0, ProductImport.parseTax("18"))
        assertEquals(false to null, ProductImport.parseTax("Exento"))
        assertEquals(false to null, ProductImport.parseTax("no"))
        assertEquals(false to null, ProductImport.parseTax("0"))
        assertEquals(true to null, ProductImport.parseTax("Sí"))
        assertEquals(true to null, ProductImport.parseTax("1"))
        val rows = listOf(listOf("Nombre", "Precio", "ITBIS"), listOf("Yogurt", "185", "16%"), listOf("Arroz", "210", "exento"), listOf("Queso", "300", "talvez"))
        val map = ProductImport.guess(rows.first())
        assertEquals(ImportField.TAXABLE, map[2])
        val items = ProductImport.items(rows, map, true)
        assertEquals(16.0, items[0].first?.taxRate); assertEquals(true, items[0].first?.taxable)
        assertEquals(false, items[1].first?.taxable)
        assertTrue(items[2].second?.contains("ITBIS") == true)
    }

    @Test
    fun venderYCambiarElItbis(): Unit = runBlocking {
        val repo = Repository(ServerLikePlatform(Files.createTempDirectory("itbis").toFile()))
        repo.openCashSession(0)
        fun d(name: String, price: Long, taxable: Boolean, rate: Double?) =
            ProductDraft(null, name, "", null, null, price / 2, price, 10.0, 0.0, "und", taxable, true, null, "", taxRate = rate)
        val ref = repo.saveProduct(d("Refresco", 11_000, true, 18.0))
        val yog = repo.saveProduct(d("Yogurt", 18_500, true, 16.0))
        val caf = repo.saveProduct(d("Café", 29_000, true, 16.0))
        val arr = repo.saveProduct(d("Arroz", 21_000, false, 0.0))
        assertNull(repo.productById(ref)!!.taxRate, "18 % es la tasa del negocio: no se guarda")
        assertEquals(16.0, repo.productById(yog)!!.taxRate)
        // Una pantalla anterior (sin tasa) no la borra.
        repo.saveProduct(d("Yogurt", 18_500, true, null).copy(id = yog))
        assertEquals(16.0, repo.productById(yog)!!.taxRate)

        val lines = listOf(CartLine.of(repo.productById(ref)!!, 2.0), CartLine.of(repo.productById(yog)!!), CartLine.of(repo.productById(caf)!!), CartLine.of(repo.productById(arr)!!))
        val sale = repo.recordSale(lines, null, 0, PaymentMethods.CASH, 100_000, null)
        val s = repo.saleById(sale)!!
        assertEquals(90_500, s.total)
        assertEquals(9_908, s.tax)
        assertEquals(listOf(18.0, 16.0, 16.0, null), repo.saleItems(sale).map { it.taxRate })
        // La tasa viaja en la fila de la venta a los demás equipos.
        val row = RowCodec.read(repo.driver, "saleItem", repo.saleItems(sale).first { it.productId == yog }.id.toString())!!
        assertEquals("16.0", row["taxRate"].toString())

        // Cambiar varios a la vez: la venta de antes no cambia.
        assertEquals(2, repo.setProductsTax(listOf(ref, arr), Itbis.Choice.REDUCED))
        assertEquals(16.0, repo.productById(ref)!!.taxRate)
        assertEquals(1L, repo.productById(arr)!!.taxable)
        repo.setProductsTax(listOf(yog), Itbis.Choice.EXEMPT)
        assertEquals(0L, repo.productById(yog)!!.taxable)
        assertNull(repo.productById(yog)!!.taxRate)
        assertEquals(listOf(18.0, 16.0, 16.0, null), repo.saleItems(sale).map { it.taxRate })
        assertEquals(9_908, repo.saleById(sale)!!.tax)
        // Fila de un equipo anterior (sin la columna): queda sin tasa propia, no en 0.
        val old = RowCodec.read(repo.driver, "product", caf.toString())!!.let { kotlinx.serialization.json.JsonObject(it - "taxRate") }
        RowCodec.upsert(repo.driver, "product", old)
        assertEquals(JsonNull, RowCodec.read(repo.driver, "product", caf.toString())!!["taxRate"])
        repo.close()
    }
}
