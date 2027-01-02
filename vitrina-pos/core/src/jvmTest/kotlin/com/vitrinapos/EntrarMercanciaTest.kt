package com.vitrinapos

import com.vitrinapos.data.EcfEntry
import com.vitrinapos.data.EcfGoodsLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.fiscal.Receptor
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Entrar mercancía desde la factura del suplidor (61): leer las líneas de la e-CF, reconocer los productos (mismo código,
 * lo recordado, parecidos que se confirman), empaques, costo por unidad, precios, la compra con su cuenta por pagar una sola
 * vez, deshacer el mismo día, "Es un gasto" y que lo recordado viaje a los otros equipos.
 */
class EntrarMercanciaTest {
    private val rnc = "131234561"

    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "ecf"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = false, requireCash = false, currencySymbol = "RD$"))
    }

    /** Un artículo de la factura. */
    private fun item(
        n: Int, name: String, qty: String, price: String, amount: String, codes: List<Pair<String, String>> = emptyList(), unit: Int? = 43,
        indicator: Int = 1, discount: String? = null, service: Boolean = false,
    ) = buildString {
        append("<Item><NumeroLinea>$n</NumeroLinea>")
        if (codes.isNotEmpty()) {
            append("<TablaCodigosItem>")
            codes.forEach { (t, c) -> append("<CodigosItem><TipoCodigo>$t</TipoCodigo><CodigoItem>$c</CodigoItem></CodigosItem>") }
            append("</TablaCodigosItem>")
        }
        append("<IndicadorFacturacion>$indicator</IndicadorFacturacion><NombreItem>$name</NombreItem>")
        append("<IndicadorBienoServicio>${if (service) 2 else 1}</IndicadorBienoServicio><CantidadItem>$qty</CantidadItem>")
        if (unit != null) append("<UnidadMedida>$unit</UnidadMedida>")
        append("<PrecioUnitarioItem>$price</PrecioUnitarioItem>")
        if (discount != null) append("<DescuentoMonto>$discount</DescuentoMonto><TablaSubDescuento><SubDescuento><TipoSubDescuento>$</TipoSubDescuento><MontoSubDescuento>$discount</MontoSubDescuento></SubDescuento></TablaSubDescuento>")
        append("<MontoItem>$amount</MontoItem></Item>")
    }

    /** La factura es de hoy (el gasto cuenta en el mes actual, sea el día que sea). */
    private val today = java.time.LocalDate.parse(Time.local(Time.now()).date.toString())
    private val issueDay = today.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy"))
    private val dueDay = today.plusDays(30).format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy"))

    private fun ecf(encf: String, items: List<String>, taxed: String, exempt: String, itbis: String, total: String, credit: Boolean = false, included: Boolean = false) =
        "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>$encf</eNCF>" +
            (if (included) "<IndicadorMontoGravado>1</IndicadorMontoGravado>" else "<IndicadorMontoGravado>0</IndicadorMontoGravado>") +
            "<TipoPago>${if (credit) 2 else 1}</TipoPago>" + (if (credit) "<FechaLimitePago>$dueDay</FechaLimitePago>" else "") + "</IdDoc>" +
            "<Emisor><RNCEmisor>$rnc</RNCEmisor><RazonSocialEmisor>DISTRIBUIDORA CARIBE SRL</RazonSocialEmisor><FechaEmision>$issueDay</FechaEmision></Emisor>" +
            "<Comprador><RNCComprador>101010632</RNCComprador></Comprador><Totales><MontoGravadoTotal>$taxed</MontoGravadoTotal><MontoGravadoI1>$taxed</MontoGravadoI1>" +
            "<MontoExento>$exempt</MontoExento><ITBIS1>18</ITBIS1><TotalITBIS>$itbis</TotalITBIS><TotalITBIS1>$itbis</TotalITBIS1><MontoTotal>$total</MontoTotal></Totales></Encabezado>" +
            "<DetallesItems>${items.joinToString("")}</DetallesItems></ECF>"

    private fun cents(s: String) = java.math.BigDecimal(s).movePointRight(2).toLong()

    /** Guarda la factura como si la hubiera recibido la nube (ya confirmada con la DGII). */
    private fun receive(r: Repository, encf: String, xml: String, taxed: String, exempt: String, itbis: String, total: String, check: String = "OK"): Long {
        r.db.ecfReceivedQueries.insert(rnc, "DISTRIBUIDORA CARIBE SRL", encf, 31, issueDay, cents(taxed) + cents(exempt), cents(itbis), cents(total), xml, Time.now())
        val id = r.db.ecfReceivedQueries.byKey(rnc, encf).executeAsOne().id
        if (check.isNotEmpty()) r.db.ecfReceivedQueries.setCheck(check, "", Time.now(), 1, id)
        return id
    }

    private fun Repository.received(id: Long) = db.ecfReceivedQueries.byId(id).executeAsOne()
    private fun Repository.product(id: Long) = db.productQueries.selectById(id).executeAsOne()
    private fun Repository.allProducts() = db.productQueries.selectActive().executeAsList()

    private suspend fun plan(r: Repository, id: Long, keep: Boolean = true, margin: Int = 30): List<EcfEntry.Line> {
        val e = r.received(id)
        val d = Receptor.readDetail(e.xml)!!
        return EcfEntry.plan(d, e.total - e.tax, e.issuerRnc, r.allProducts(), r.ecfMemory(e.issuerRnc), r.currentSettings(), keep, margin)
    }

    private fun draft(name: String, code: String, cost: Long, price: Long, stock: Double = 10.0, taxable: Boolean = true, packs: List<Pack>? = null) =
        ProductDraft(null, name, code, null, null, cost, price, stock, 1.0, "und", taxable, true, null, "", packs = packs)

    @Test
    fun leeLasLineasConVariosCodigosExentosDescuentosYDecimales() {
        val xml = ecf("E310000000101", listOf(
            item(1, "ARROZ SELECTO 5LB", "10.00", "1140.00", "11400.00", listOf("EAN" to "7460123400089", "Interna" to "AR-05"), unit = 14, indicator = 4),
            item(2, "QUESO DE HOJA", "2.75", "300.00", "800.00", unit = 23, discount = "25.00"),
            item(3, "FLETE", "1", "500.00", "500.00", service = true),
        ), "1300.00", "11400.00", "234.00", "12934.00")
        val d = Receptor.readDetail(xml)!!
        assertEquals(3, d.items.size)
        val arroz = d.items[0]
        assertEquals(listOf("EAN" to "7460123400089", "Interna" to "AR-05"), arroz.codes)
        assertTrue(arroz.exempt); assertEquals(0.0, d.rateOf(arroz))
        assertEquals(10.0, arroz.qty); assertEquals(14, arroz.unitCode); assertEquals("Fardo", EcfEntry.packOf(arroz.unitCode))
        assertEquals(1_140_000L, arroz.amount)
        val queso = d.items[1]
        assertEquals(2.75, queso.qty); assertEquals(2_500L, queso.discount); assertEquals(80_000L, queso.amount); assertEquals(18.0, d.rateOf(queso))
        assertNull(EcfEntry.packOf(queso.unitCode), "la libra no es un empaque")
        assertTrue(d.items[2].service)
        assertFalse(d.pricesIncludeTax)
        // Los códigos de barras sí; el interno del suplidor, no (sirve para recordarlo).
        assertEquals(listOf("7460123400089"), EcfEntry.barcodes(arroz))
        assertEquals("c:7460123400089", EcfEntry.itemKey(arroz))
        // Montos con el ITBIS adentro: la base es sin ITBIS.
        val incl = Receptor.readDetail(ecf("E310000000102", listOf(item(1, "ACEITE", "1", "118.00", "118.00")), "100.00", "0.00", "18.00", "118.00", included = true))!!
        assertTrue(incl.pricesIncludeTax); assertEquals(10_000L, incl.baseOf(incl.items[0]))
        // Una factura vieja sin XML: no se puede leer (la pantalla lo dice).
        assertNull(Receptor.readDetail("")); assertNull(Receptor.readDetail("<ECF/>")?.items?.firstOrNull())
    }

    @Test
    fun descripcionesYParecidos() {
        assertEquals(listOf("salsa", "tom", "vict", "8", "oz"), EcfEntry.tokens("SALSA TOM. VICT. 8OZ"))
        assertEquals(listOf("espagueti", "princesa", "1", "lb"), EcfEntry.tokens("Espaguetis Princesa 1 libra"))
        val s8 = EcfEntry.similarity("SALSA TOM. VICT. 8OZ", "Salsa de tomate Victorina 8 oz")
        val s16 = EcfEntry.similarity("SALSA TOM. VICT. 8OZ", "Salsa de tomate Victorina 16 oz")
        assertTrue(s8 > 0.85, "$s8"); assertTrue(s16 < EcfEntry.SIMILAR_MIN, "$s16: otro tamaño no es parecido")
        assertTrue(EcfEntry.similarity("SALSA TOM. VICT. 8OZ", "Jabón Lavador 8 oz") < 0.4)
        assertEquals(12.0, EcfEntry.packFromName("GALLETA CLUB SOCIAL 6U C/12"))
        assertEquals(24.0, EcfEntry.packFromName("REFRESCO ROJO 20OZ X24"))
        assertEquals(12.0, EcfEntry.packFromName("HUEVOS DOCENA"))
        assertNull(EcfEntry.packFromName("ARROZ SELECTO 5LB"))
        assertEquals("Arroz Selecto 5 lb", EcfEntry.prettyName("ARROZ SELECTO 5LB")); assertEquals("Galleta Club Social 6 und", EcfEntry.prettyName("GALLETA CLUB SOCIAL 6U C/12")); assertEquals("Salsa de Tomate 8 oz", EcfEntry.prettyName("SALSA DE TOMATE 8OZ"))
        assertEquals("Fardo de 5", EcfEntry.packText("Fardo", 5.0)); assertEquals("Unidad", EcfEntry.packText("Unidad", 1.0))
    }

    @Test
    fun cuentasDePrecio() {
        // Redondeo a pesos (de 5 en 5 desde RD$100).
        assertEquals(4_200L, EcfEntry.roundPrice(4_120.0)); assertEquals(28_500L, EcfEntry.roundPrice(28_410.0)); assertEquals(6_500L, EcfEntry.roundPrice(6_500.0))
        // Nuevo con 30 %: costo 50 → 65.
        assertEquals(6_500L, EcfEntry.priceForMargin(5_000, 30.0, 0.0, false))
        // Con el ITBIS incluido en el precio: 50 × 1.30 × 1.18 = 76.70 → 77.
        assertEquals(7_700L, EcfEntry.priceForMargin(5_000, 30.0, 18.0, true))
        // Ganar lo mismo: ganaba 25 % (220 → 275); el costo sube a 228: 285.
        assertEquals(28_500L, EcfEntry.keepMargin(27_500, 22_000, 22_800, 0.0, false))
        // Si el costo bajó o es igual, el precio se queda.
        assertEquals(4_500L, EcfEntry.keepMargin(4_500, 4_000, 3_800, 0.0, false))
        assertEquals(25.0, EcfEntry.gainPct(28_500, 22_800, 0.0, false)!!, 0.01)
        assertEquals(1, EcfEntry.costTrend(22_800, 22_000)); assertEquals(-1, EcfEntry.costTrend(3_800, 4_000)); assertEquals(0, EcfEntry.costTrend(100, 0))
    }

    /** La factura de la Distribuidora Caribe del ejemplo (5 líneas). */
    private fun caribe(encf: String = "E310000004512", credit: Boolean = true) = ecf(encf, listOf(
        item(1, "ARROZ SELECTO 5LB", "10", "1140.00", "11400.00", listOf("EAN" to "7460123400089"), unit = 14, indicator = 4),
        item(2, "ACEITE CRISOL 32OZ", "4", "3144.00", "12576.00", unit = 6),
        item(3, "SALSA TOM. VICT. 8OZ", "2", "1152.00", "2304.00", unit = 6),
        item(4, "ESPAGUETI PRINC. 1LB", "3", "912.00", "2736.00", listOf("Interna" to "7460001200345"), unit = 14, indicator = 4),
        item(5, "GALLETA CLUB SOCIAL 6U C/12", "5", "600.00", "3000.00", listOf("EAN" to "7622300850123"), unit = 6),
    ), taxed = "17880.00", exempt = "14136.00", itbis = "3218.40", total = "35234.40", credit = credit)

    private suspend fun catalog(r: Repository): Map<String, Long> = mapOf(
        "arroz" to r.saveProduct(draft("Arroz Selecto 5 lb", "7460123400089", 22_000, 27_500, 20.0, taxable = false)),
        "aceite" to r.saveProduct(draft("Aceite Crisol 32 oz", "7460000000017", 26_000, 31_000, 6.0)),
        "salsa" to r.saveProduct(draft("Salsa de tomate Victorina 8 oz", "7460000000024", 2_300, 4_000, 12.0)),
        "salsa16" to r.saveProduct(draft("Salsa de tomate Victorina 16 oz", "7460000000031", 4_100, 7_000, 6.0)),
        "espagueti" to r.saveProduct(draft("Espaguetis Princesa 1 lb", "7460000000048", 4_000, 4_500, 40.0, taxable = false,
            packs = listOf(Pack("Fardo", 24.0, 100_000, "7460001200345")))),
    )

    @Test
    fun reconoceEnOrdenYNuncaAsignaUnParecidoSolo(): Unit = runBlocking {
        val r = repo()
        val ids = catalog(r)
        // La otra vez se recordó el aceite (sin código en la factura: por su descripción).
        r.db.supplierItemQueries.upsert(EcfEntry.mapKey(rnc, "d:aceite crisol 32 oz"), rnc, "d:aceite crisol 32 oz", "ACEITE CRISOL 32OZ", ids.getValue("aceite"), 12.0, "Caja", 1, "", Time.now())
        val id = receive(r, "E310000004512", caribe(), "17880.00", "14136.00", "3218.40", "35234.40")
        val lines = plan(r, id)
        val (arroz, aceite, salsa, espagueti, galleta) = lines
        // 1) El mismo código (del producto).
        assertEquals(EcfEntry.Kind.SAME, arroz.kind); assertEquals(ids["arroz"], arroz.product!!.id); assertEquals("mismo código", arroz.via)
        // El fardo sin presentación ni nada recordado: no se sabe cuántas trae (hay que escribirlo).
        assertNull(arroz.packQty); assertTrue(arroz.pending)
        // 2) Lo recordado (con sus 12 por caja).
        assertEquals(EcfEntry.Kind.REMEMBERED, aceite.kind); assertEquals(ids["aceite"], aceite.product!!.id); assertEquals(12.0, aceite.packQty)
        assertEquals("lo usaste la otra vez", aceite.via)
        // 3) Parecido: el de 8 oz (no el de 16), sin confirmar.
        assertEquals(EcfEntry.Kind.SIMILAR, salsa.kind); assertEquals(ids["salsa"], salsa.product!!.id); assertFalse(salsa.confirmed); assertTrue(salsa.pending)
        assertTrue(salsa.candidates.none { it.id == ids["salsa16"] })
        // El código de la presentación (el fardo de 24): mismo código y entran 24 por fardo.
        assertEquals(EcfEntry.Kind.SAME, espagueti.kind); assertEquals(ids["espagueti"], espagueti.product!!.id); assertEquals(24.0, espagueti.packQty)
        assertEquals(72.0, espagueti.units); assertEquals(3_800L, espagueti.unitCost); assertEquals(-1, espagueti.trend)
        // 4) Nuevo: se crea con lo que dice la factura (12 por caja por "C/12").
        assertEquals(EcfEntry.Kind.NEW, galleta.kind); assertEquals(12.0, galleta.packQty); assertEquals(60.0, galleta.units)
        assertEquals(5_000L, galleta.unitCost); assertEquals("7622300850123", galleta.newProduct!!.code); assertTrue(galleta.newProduct!!.taxable)
        assertEquals(6_500L, galleta.price, "costo 50 con 30 %")
        // Mientras falte algo no se puede entrar.
        assertNull(EcfEntry.toLines(lines))
        // Fardo de 5 → 50 und a 228 (antes 220: subió) y el precio que gana lo mismo.
        val a2 = EcfEntry.repriceLine(arroz.copy(packQty = 5.0, packName = "Fardo"), r.currentSettings(), true, 30)
        assertEquals(50.0, a2.units); assertEquals(22_800L, a2.unitCost); assertEquals(1, a2.trend); assertEquals(28_500L, a2.price)
        // Sin el interruptor, el precio se queda.
        assertEquals(27_500L, EcfEntry.repriceLine(a2, r.currentSettings(), false, 30).price)
        val ready = listOf(a2, aceite, salsa.copy(confirmed = true, packQty = 48.0), espagueti, galleta)
        val out = EcfEntry.toLines(ready)!!
        assertEquals(5, out.size)
        assertEquals(28_500L, out[0].price); assertNull(out[3].price, "el espagueti bajó de costo: el precio no cambia")
        assertNotNull(out[4].newProduct); assertFalse(out[0].remember, "lo del mismo código no hace falta recordarlo")
        r.close()
    }

    @Test
    fun entraLaCompraConSuCuentaUnaSolaVezYSeRecuerdaParaLaProxima(): Unit = runBlocking {
        val r = repo()
        val ids = catalog(r)
        val id = receive(r, "E310000004512", caribe(credit = true), "17880.00", "14136.00", "3218.40", "35234.40")
        val lines = plan(r, id).let { l ->
            listOf(l[0].copy(packQty = 5.0, packName = "Fardo"), l[1].copy(confirmed = true, packQty = 12.0), l[2].copy(confirmed = true, packQty = 48.0), l[3], l[4])
        }.map { EcfEntry.repriceLine(it, r.currentSettings(), true, 30) }
        val due = Time.startOfDay() + 30 * 86_400_000L
        val pid = r.enterEcfGoods(id, EcfEntry.toLines(lines)!!, PaymentMethods.CREDIT, due)
        val pu = r.db.inventoryQueries.purchaseById(pid).executeAsOne()
        // La compra dice lo mismo que la factura: e-NCF, suplidor (creado con el RNC), subtotal, ITBIS y total.
        assertEquals("E310000004512", pu.ncf); assertEquals(rnc, pu.supplierRnc); assertEquals(3_201_600L, pu.subtotal); assertEquals(321_840L, pu.tax); assertEquals(3_523_440L, pu.total)
        val sup = r.db.supplierQueries.selectAll().executeAsList().single()
        assertEquals("DISTRIBUIDORA CARIBE SRL", sup.name); assertEquals(rnc, com.vitrinapos.fiscal.TaxId.digits(sup.docId))
        // Existencias y costo promedio: arroz 20 a 220 + 50 a 228.
        val arroz = r.product(ids.getValue("arroz"))
        assertEquals(70.0, arroz.stock); assertEquals(((20 * 22_000 + 50 * 22_800) / 70.0).toLong(), arroz.cost / 1); assertEquals(28_500L, arroz.price)
        assertEquals(40.0 + 72.0, r.product(ids.getValue("espagueti")).stock)
        // El nuevo se creó con su código, su precio y su suplidor.
        val galleta = r.allProducts().single { it.code == "7622300850123" }
        assertEquals("Galleta Club Social 6 und", galleta.name); assertEquals(60.0, galleta.stock); assertEquals(6_500L, galleta.price); assertEquals(sup.id, galleta.supplierId)
        // A crédito: una sola cuenta por pagar, con la compra.
        val pay = r.db.payableQueries.byPurchase(pid).executeAsList().single()
        assertEquals(Payables.PURCHASE, pay.kind); assertEquals(3_523_440L, pay.amount); assertEquals(due, pay.dueAt)
        // La factura queda unida a la compra.
        val e = r.received(id)
        assertEquals(pid, e.purchaseId); assertEquals(EcfEntry.PURCHASE, e.inventory)
        assertEquals(pid, r.ecfPurchase(id)!!.id)
        // Una sola vez.
        val again = assertFailsWith<RuleException> { r.enterEcfGoods(id, EcfEntry.toLines(lines)!!, PaymentMethods.CASH, null) }
        assertTrue(again.message!!.contains("compra #${pu.number}"))
        // Lo que se recordó: la salsa (confirmada), el aceite y el nuevo (con su empaque); el arroz y el espagueti no hacen falta.
        val mem = r.ecfMemory(rnc)
        assertEquals(ids["salsa"], mem["d:salsa tom vict 8 oz"]!!.productId); assertEquals(48.0, mem["d:salsa tom vict 8 oz"]!!.packQty)
        assertEquals(galleta.id, mem["c:7622300850123"]!!.productId)
        assertNull(mem["c:7460123400089"])
        // La próxima factura: la salsa ya sale como "lo usaste la otra vez" con sus 48, y la galleta por su código.
        val id2 = receive(r, "E310000004600", caribe("E310000004600"), "17880.00", "14136.00", "3218.40", "35234.40")
        val next = plan(r, id2)
        assertEquals(EcfEntry.Kind.REMEMBERED, next[2].kind); assertEquals(48.0, next[2].packQty); assertEquals("lo usaste la otra vez", next[2].via)
        assertEquals(EcfEntry.Kind.SAME, next[4].kind); assertEquals(galleta.id, next[4].product!!.id); assertEquals(12.0, next[4].packQty)
        // Nunca un producto repetido sin querer: crear otra vez "Galleta…" con el mismo nombre se rechaza.
        val dup = EcfEntry.toLines(next.mapIndexed { i, l -> if (i == 4) l.copy(kind = EcfEntry.Kind.NEW, product = null, newProduct = EcfEntry.newProductFor(l.item, Receptor.readDetail(r.received(id2).xml)!!, r.currentSettings(), null, 6_500).copy(code = "")) else l.copy(packQty = l.packQty ?: 5.0) })!!
        assertTrue(assertFailsWith<RuleException> { r.enterEcfGoods(id2, dup, PaymentMethods.CASH, null) }.message!!.contains("Ya tienes"))
        r.close()
    }

    @Test
    fun aCreditoConSuCuentaDeLaFacturaNoSeRepite(): Unit = runBlocking {
        val r = repo()
        val ids = catalog(r)
        // La factura llegó a crédito y ya se confirmó: está en Por pagar como "e-CF recibido".
        val id = receive(r, "E310000004700", caribe("E310000004700", credit = true), "17880.00", "14136.00", "3218.40", "35234.40", check = "")
        r.db.ecfReceivedQueries.setCheck("PENDING", "", Time.now(), 0, id)
        r.fiscal.acceptUnverified(Op.AnswerReceivedEcf(id, true, "", "Dueño", acceptUnverified = true), Time.now())
        val ecfPay = r.db.payableQueries.byReceived(id).executeAsList().single()
        assertEquals(Payables.ECF, ecfPay.kind)
        val lines = plan(r, id).map { it.copy(confirmed = true, packQty = it.packQty ?: 5.0) }
        val pid = r.enterEcfGoods(id, EcfEntry.toLines(lines)!!, PaymentMethods.CREDIT, null)
        // La cuenta de la factura pasa a ser la de la compra (no se crea otra).
        val open = r.db.payableQueries.openAll().executeAsList()
        assertEquals(1, open.size); assertEquals(ecfPay.id, open.single().id); assertEquals(pid, open.single().purchaseId)
        // Y ya no cuenta como gasto en la contabilidad (es mercancía).
        val t = Time.local(Time.now()).date
        assertTrue(r.accountingMonth(t.year, t.monthNumber).expenses.none { it.source == "payable" && it.id == ecfPay.id })
        // Una factura que entró y después se confirma con la DGII no crea otra cuenta.
        val id3 = receive(r, "E310000004701", caribe("E310000004701", credit = true), "17880.00", "14136.00", "3218.40", "35234.40", check = "")
        r.db.ecfReceivedQueries.setCheck("PENDING", "", Time.now(), 0, id3)
        r.enterEcfGoods(id3, EcfEntry.toLines(plan(r, id3).map { it.copy(confirmed = true, packQty = it.packQty ?: 5.0) })!!, PaymentMethods.CREDIT, null)
        r.fiscal.acceptUnverified(Op.AnswerReceivedEcf(id3, true, "", "Dueño", acceptUnverified = true), Time.now())
        assertTrue(r.db.payableQueries.byReceived(id3).executeAsList().isEmpty())
        assertEquals(2, r.db.payableQueries.openAll().executeAsList().size)
        r.close()
    }

    @Test
    fun deshacerElMismoDia(): Unit = runBlocking {
        val r = repo()
        val ids = catalog(r)
        val id = receive(r, "E310000004512", caribe(), "17880.00", "14136.00", "3218.40", "35234.40")
        val before = r.product(ids.getValue("arroz"))
        val lines = plan(r, id).map { it.copy(confirmed = true, packQty = it.packQty ?: 5.0) }.map { EcfEntry.repriceLine(it, r.currentSettings(), true, 30) }
        val pid = r.enterEcfGoods(id, EcfEntry.toLines(lines)!!, PaymentMethods.CREDIT, null)
        assertEquals(70.0, r.product(ids.getValue("arroz")).stock)
        r.undoEcfGoods(id)
        // Existencias, costo y Por pagar como antes; la factura sin entrar (se puede entrar otra vez).
        val after = r.product(ids.getValue("arroz"))
        assertEquals(before.stock, after.stock); assertTrue(kotlin.math.abs(before.cost - after.cost) <= 1, "el costo vuelve al de antes (al centavo)")
        assertEquals(SaleStatus.VOID, r.db.inventoryQueries.purchaseById(pid).executeAsOne().status)
        assertTrue(r.db.payableQueries.openAll().executeAsList().isEmpty())
        val e = r.received(id)
        assertNull(e.purchaseId); assertEquals("", e.inventory); assertNull(r.ecfPurchase(id))
        // Otro día ya no: se anula desde la compra.
        // Al entrarla otra vez, el producto que se creó la primera vez ya sale por su código (no se repite).
        val again = plan(r, id).map { it.copy(confirmed = true, packQty = it.packQty ?: 5.0) }
        assertEquals(EcfEntry.Kind.SAME, again[4].kind)
        val pid2 = r.enterEcfGoods(id, EcfEntry.toLines(again)!!, PaymentMethods.CASH, null)
        r.db.ecfReceivedQueries.byId(id).executeAsOne()
        r.driver.execute(null, "UPDATE purchase SET createdAt = ? WHERE id = ?", 2) { bindLong(0, Time.now() - 2 * 86_400_000L); bindLong(1, pid2) }
        assertTrue(assertFailsWith<RuleException> { r.undoEcfGoods(id) }.message!!.contains("mismo día"))
        // Anular la compra (desde Inventario → Compras) también deja la factura sin entrar.
        r.voidPurchase(pid2, "Me equivoqué")
        assertNull(r.received(id).purchaseId)
        r.close()
    }

    @Test
    fun esUnGastoYCuentaParaEl606(): Unit = runBlocking {
        val r = repo()
        val xml = ecf("E310000001107", listOf(item(1, "REPARACION DE NEVERA", "1", "2644.07", "2644.07", service = true)), "2644.07", "0.00", "475.93", "3120.00")
        val id = receive(r, "E310000001107", xml, "2644.07", "0.00", "475.93", "3120.00")
        r.markEcfExpense(id, "Mantenimiento")
        val e = r.received(id)
        assertEquals(EcfEntry.EXPENSE, e.inventory); assertEquals("Mantenimiento", e.expenseCategory)
        // Ya no se puede entrar como mercancía.
        assertFailsWith<RuleException> { r.enterEcfGoods(id, listOf(EcfGoodsLine(1, productId = 1, units = 1.0)), PaymentMethods.CASH, null) }
        // Cuenta como gasto (con su categoría) y está en el 606 una sola vez.
        val t = Time.local(Time.now()).date
        val exp = r.accountingMonth(t.year, t.monthNumber).expenses.single { it.source == "ecf" }
        assertEquals(312_000L, exp.amount); assertEquals("Mantenimiento", exp.category)
        val month = r.dgiiMonth(t.year, t.monthNumber)
        assertEquals(1, month.rows.count { it.ncf == "E310000001107" })
        // Se puede cambiar la categoría desde Contabilidad y quitar la marca.
        r.setExpenseCategory("ecf", id, "Otros")
        assertEquals("Otros", r.received(id).expenseCategory)
        r.markEcfExpense(id, "", undo = true)
        assertEquals("", r.received(id).inventory)
        // A crédito: la categoría va a su cuenta por pagar (que ya es el gasto) y no se cuenta dos veces.
        val xml2 = ecf("E310000001108", listOf(item(1, "SERVICIO", "1", "1000.00", "1000.00", service = true)), "1000.00", "0.00", "180.00", "1180.00", credit = true)
        val id2 = receive(r, "E310000001108", xml2, "1000.00", "0.00", "180.00", "1180.00", check = "")
        r.db.ecfReceivedQueries.setCheck("PENDING", "", Time.now(), 0, id2)
        r.fiscal.acceptUnverified(Op.AnswerReceivedEcf(id2, true, "", "Dueño", acceptUnverified = true), Time.now())
        r.markEcfExpense(id2, "Luz, agua e internet")
        assertEquals("Luz, agua e internet", r.db.payableQueries.byReceived(id2).executeAsOne().category)
        val all = r.accountingMonth(t.year, t.monthNumber).expenses
        assertTrue(all.none { it.source == "ecf" && it.id == id2 }); assertEquals(1, all.count { it.source == "payable" && it.amount == 118_000L })
        r.close()
    }

    @Test
    fun permisosYColaSinInternet() {
        val op = Op.EnterEcfGoods(1, listOf(EcfGoodsLine(1, productId = 2, units = 1.0, unitCost = 100)), PaymentMethods.CASH)
        assertTrue(OfflineQueue.allowed(op)); assertTrue(OfflineQueue.allowed(Op.UndoEcfGoods(1))); assertTrue(OfflineQueue.allowed(Op.MarkEcfExpense(1, "Otros")))
        assertEquals(listOf(Permission.PURCHASES), OpRules.permissionFor(op))
        assertFalse(EcfEntry.touchesCatalog(op))
        assertTrue(EcfEntry.touchesCatalog(op.copy(lines = listOf(EcfGoodsLine(1, productId = 2, units = 1.0, price = 5_000)))))
    }

    /** La "nube" y la red hacia ella. */
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "equipo", "equipo", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) { file.copyTo(File(cloud.imagesDir, name), overwrite = true) }
        override suspend fun downloadImage(name: String): ByteArray? = cloud.imageFile(name)?.readBytes()
    }

    private fun pull(cloud: Repository, device: Repository) {
        val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = cloud.changesPage(since, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        device.metaPut("lastSeq", page.last.toString())
    }

    @Test
    fun loRecordadoViajaYSeEntraSinInternet(): Unit = runBlocking {
        assertNotNull(RowCodec.tables["supplierItem"])
        assertTrue(RowCodec.tables["ecfReceived"]!!.cols.any { it.first == "purchaseId" })
        val cloud = repo("nube")
        cloud.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
        cloud.currentUser.value = cloud.db.appUserQueries.selectAll().executeAsList().first()
        val ids = catalog(cloud)
        val id = receive(cloud, "E310000004512", caribe(), "17880.00", "14136.00", "3218.40", "35234.40")
        val d = dir("caja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val caja = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        caja.remote = red
        pull(cloud, caja)
        caja.currentUser.value = caja.db.appUserQueries.selectAll().executeAsList().first()
        // La factura ya está en la caja: se entra sin internet.
        red.down = true
        val lines = plan(caja, id).map { it.copy(confirmed = true, packQty = it.packQty ?: 5.0) }.map { EcfEntry.repriceLine(it, caja.currentSettings(), true, 30) }
        caja.enterEcfGoods(id, EcfEntry.toLines(lines)!!, PaymentMethods.CASH, null)
        assertNotNull(caja.received(id).purchaseId, "en la caja ya se ve que entró")
        assertTrue(caja.db.supplierItemQueries.all().executeAsList().isNotEmpty())
        assertNull(cloud.received(id).purchaseId)
        // Vuelve la red: llega a la nube y la caja recibe las filas de la nube (lo recordado, con la clave del suplidor).
        red.down = false
        caja.sendOutbox { oid, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = oid).first to "" }
        pull(cloud, caja)
        val inCloud = cloud.db.supplierItemQueries.all().executeAsList()
        assertTrue(inCloud.any { it.key == EcfEntry.mapKey(rnc, "d:salsa tom vict 8 oz") && it.productId == ids["salsa"] })
        assertNotNull(cloud.received(id).purchaseId)
        assertEquals(inCloud.map { it.key }.toSet(), caja.db.supplierItemQueries.all().executeAsList().map { it.key }.toSet())
        assertEquals(cloud.received(id).purchaseId, caja.received(id).purchaseId)
        // Otro equipo que se conecta después ya lo sabe: la próxima factura sale "lo usaste la otra vez".
        val d2 = dir("caja2")
        Repository(ServerLikePlatform(d2)).apply { metaPut("role", "cloud"); close() }
        val caja2 = Repository(ServerLikePlatform(d2))
        pull(cloud, caja2)
        val id2 = receive(cloud, "E310000004600", caribe("E310000004600"), "17880.00", "14136.00", "3218.40", "35234.40")
        pull(cloud, caja2)
        assertEquals(EcfEntry.Kind.REMEMBERED, plan(caja2, id2)[2].kind)
        caja.close(); caja2.close(); cloud.close()
    }
}
