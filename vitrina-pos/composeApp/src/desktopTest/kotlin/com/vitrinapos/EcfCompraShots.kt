package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.EcfEntry
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.fiscal.Receptor
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.EcfGoodsPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas de "Entrar mercancía desde la factura del suplidor" con una factura de ejemplo de la Distribuidora Caribe
 * (18 líneas: unas con código de barras, otras sin código, dos nuevas y costos que subieron) en el Colmado La Esquina.
 * Con -Dscreenshots=<carpeta>.
 */
class EcfCompraShots {
    class Sample(val g: AppGraph, val caribe: Long, val mercasid: Long, val ochoa: Long, val old: Long)

    companion object {
        /** RNC con su dígito verificador correcto. */
        fun rnc(base: String) = (0..9).map { "$base$it" }.first { com.vitrinapos.fiscal.TaxId.check(it).valid }

        /** Una línea: nombre, códigos, unidad de medida de la DGII, cantidad, precio, indicador (1 = 18 %, 2 = 16 %, 4 = exento). */
        data class L(val name: String, val codes: List<Pair<String, String>>, val unit: Int, val qty: Int, val price: Long, val ind: Int, val service: Boolean = false)

        private fun m(c: Long) = "%d.%02d".format(c / 100, c % 100)

        fun xml(encf: String, issuer: String, name: String, day: String, lines: List<L>, credit: Boolean, due: String = ""): Triple<String, Long, Long> {
            val amounts = lines.map { it.qty * it.price }
            val ex = lines.indices.filter { lines[it].ind == 4 }.sumOf { amounts[it] }
            val g1 = lines.indices.filter { lines[it].ind == 1 }.sumOf { amounts[it] }
            val g2 = lines.indices.filter { lines[it].ind == 2 }.sumOf { amounts[it] }
            val t1 = Math.round(g1 * 0.18); val t2 = Math.round(g2 * 0.16)
            val total = ex + g1 + g2 + t1 + t2
            val items = lines.mapIndexed { i, l ->
                "<Item><NumeroLinea>${i + 1}</NumeroLinea>" +
                    (if (l.codes.isEmpty()) "" else "<TablaCodigosItem>" + l.codes.joinToString("") { (t, c) -> "<CodigosItem><TipoCodigo>$t</TipoCodigo><CodigoItem>$c</CodigoItem></CodigosItem>" } + "</TablaCodigosItem>") +
                    "<IndicadorFacturacion>${l.ind}</IndicadorFacturacion><NombreItem>${l.name}</NombreItem><IndicadorBienoServicio>${if (l.service) 2 else 1}</IndicadorBienoServicio>" +
                    "<CantidadItem>${l.qty}.00</CantidadItem><UnidadMedida>${l.unit}</UnidadMedida><PrecioUnitarioItem>${m(l.price)}</PrecioUnitarioItem><MontoItem>${m(amounts[i])}</MontoItem></Item>"
            }.joinToString("")
            val x = "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>$encf</eNCF><IndicadorMontoGravado>0</IndicadorMontoGravado>" +
                "<TipoIngresos>01</TipoIngresos><TipoPago>${if (credit) 2 else 1}</TipoPago>" + (if (credit) "<FechaLimitePago>$due</FechaLimitePago>" else "") + "</IdDoc>" +
                "<Emisor><RNCEmisor>$issuer</RNCEmisor><RazonSocialEmisor>$name</RazonSocialEmisor><FechaEmision>$day</FechaEmision></Emisor>" +
                "<Comprador><RNCComprador>101010632</RNCComprador><RazonSocialComprador>COLMADO LA ESQUINA</RazonSocialComprador></Comprador>" +
                "<Totales><MontoGravadoTotal>${m(g1 + g2)}</MontoGravadoTotal><MontoGravadoI1>${m(g1)}</MontoGravadoI1><MontoGravadoI2>${m(g2)}</MontoGravadoI2>" +
                "<MontoExento>${m(ex)}</MontoExento><ITBIS1>18</ITBIS1><ITBIS2>16</ITBIS2><TotalITBIS>${m(t1 + t2)}</TotalITBIS><TotalITBIS1>${m(t1)}</TotalITBIS1>" +
                "<TotalITBIS2>${m(t2)}</TotalITBIS2><MontoTotal>${m(total)}</MontoTotal></Totales></Encabezado><DetallesItems>$items</DetallesItems></ECF>"
            return Triple(x, total, t1 + t2)
        }

        /** La factura de hoy de la Distribuidora Caribe (18 líneas). */
        val caribeLines = listOf(
            L("ARROZ SELECTO 5LB", listOf("EAN" to "7460123400089"), 14, 10, 114_000, 4),
            L("ACEITE CRISOL 32OZ", emptyList(), 6, 4, 314_400, 4),
            L("SALSA TOM. VICT. 8OZ", emptyList(), 6, 2, 115_200, 1),
            L("ESPAGUETI PRINC. 1LB", listOf("Interna" to "7460001200345"), 14, 3, 91_200, 4),
            L("GALLETA CLUB SOCIAL 6U C/12", listOf("EAN" to "7622300850123"), 6, 5, 60_000, 1),
            L("HABICHUELAS ROJAS LA FAVORITA 15OZ", listOf("EAN" to "7460500100012"), 6, 3, 108_000, 4),
            L("LECHE EVAP. CARNATION 315G", listOf("EAN" to "7613035000017"), 6, 2, 220_800, 4),
            L("AZUCAR CREMA 5LB", emptyList(), 14, 6, 105_000, 4),
            L("REFRESCO ROJO 20OZ X24", listOf("EAN" to "7460210000041"), 6, 4, 84_000, 1),
            L("JABON LAVA 250G", listOf("Interna" to "JL-250"), 6, 2, 132_000, 1),
            L("SARDINAS PICA PICA 155G", emptyList(), 6, 1, 240_000, 1),
            L("SALAMI INDUVECA SUPER ESP. 1LB", emptyList(), 43, 10, 14_500, 1),
            L("CAFE SANTO DOMINGO 1LB", listOf("EAN" to "7460110000018"), 43, 12, 29_000, 2),
            L("PAPEL HIG. SCOTT 4 ROLLOS", listOf("EAN" to "7702425000016"), 31, 6, 98_000, 1),
            L("DETERGENTE ACE 500G", emptyList(), 6, 2, 156_000, 1),
            L("VINAGRE BAYA 32OZ", emptyList(), 6, 2, 60_000, 1),
            L("AVENA QUAKER 400G C/24", emptyList(), 6, 1, 168_000, 1),
            L("SAL REFISAL 1LB", listOf("EAN" to "7460000001005"), 14, 1, 45_000, 4),
        )

        fun dmy(ms: Long) = Time.local(ms).date.let { "%02d-%02d-%d".format(it.dayOfMonth, it.monthNumber, it.year) }

        /** El colmado con su catálogo, lo que se recordó de la Distribuidora Caribe y las cuatro facturas de la maqueta. */
        fun sample(tag: String = "ecf-compra"): Sample {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            val caribeRnc = rnc("13112345")
            val now = Time.now()
            val day = 86_400_000L
            lateinit var s: Sample
            runBlocking {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", taxName = "ITBIS",
                    taxRate = 18.0, pricesIncludeTax = true, requireCash = false, modTaller = false, modImei = false, modVariants = false,
                    fiscalRnc = "101010632", taxId = "101010632",
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                val cat = mapOf("Víveres" to 0xFF2E7D32, "Galletas" to 0xFFB86E00, "Bebidas" to 0xFF1E63C6, "Limpieza" to 0xFF7A4FD1, "Embutidos" to 0xFFC2412D, "Cereales" to 0xFF8D6E63)
                    .mapValues { (n, c) -> r.saveCategory(null, n, c) }
                suspend fun p(name: String, code: String, cost: Long, price: Long, stock: Double, c: String, taxable: Boolean = true, packs: List<Pack>? = null, rate: Double? = null) =
                    r.saveProduct(ProductDraft(null, name, code, cat[c], null, cost, price, stock, 4.0, "und", taxable, true, null, "", packs = packs, taxRate = rate))
                p("Arroz Selecto 5 lb", "7460123400089", 22_000, 27_500, 14.0, "Víveres", false, listOf(Pack("Fardo", 5.0, 137_500, "17460123400086")))
                val aceite = p("Aceite Crisol 32 oz", "7460000000101", 26_200, 31_000, 9.0, "Víveres", false)
                p("Salsa de tomate Victorina 8 oz", "7460000000202", 2_400, 4_000, 12.0, "Víveres", packs = listOf(Pack("Caja", 48.0, 180_000, "17460000000209")))
                p("Salsa de tomate Victorina 16 oz", "7460000000219", 4_100, 7_000, 6.0, "Víveres")
                p("Espaguetis Princesa 1 lb", "7460000000303", 4_000, 4_500, 40.0, "Víveres", false, listOf(Pack("Fardo", 24.0, 100_000, "7460001200345")))
                p("Habichuelas Rojas La Favorita 15 oz", "7460500100012", 4_200, 5_500, 20.0, "Víveres", false, listOf(Pack("Caja", 24.0, 125_000, "17460500100019")))
                p("Leche Evaporada Carnation 315 g", "7613035000017", 4_600, 6_000, 18.0, "Víveres", false, listOf(Pack("Caja", 48.0, 270_000, "17613035000014")))
                val azucar = p("Azúcar Crema 5 lb", "7460000000404", 10_500, 13_000, 8.0, "Víveres", false)
                p("Refresco Rojo 20 oz", "7460210000041", 3_200, 5_000, 30.0, "Bebidas")
                val jabon = p("Jabón Lavador Lava 250 g", "7460000000505", 2_750, 4_000, 15.0, "Limpieza")
                p("Sardina Pica Pica 155 g", "7460000000606", 5_000, 7_500, 6.0, "Víveres", packs = listOf(Pack("Caja", 48.0, 330_000, "17460000000603")))
                p("Salami Induveca Súper Especial 1 lb", "7460000000707", 14_500, 19_500, 7.0, "Embutidos")
                p("Café Santo Domingo 1 lb", "7460110000018", 29_000, 37_500, 10.0, "Víveres", rate = 16.0)
                p("Papel Higiénico Scott 4 rollos", "7702425000016", 8_167, 11_000, 12.0, "Limpieza", packs = listOf(Pack("Paquete", 12.0, 125_000, "17702425000013")))
                p("Detergente en polvo Ace 500 g", "7460000000808", 6_500, 9_000, 10.0, "Limpieza", packs = listOf(Pack("Caja", 24.0, 200_000, "17460000000805")))
                val vinagre = p("Vinagre Baya 32 oz", "7460000000909", 5_000, 6_500, 9.0, "Víveres")
                p("Sal Refisal 1 lb", "7460000001005", 1_800, 2_500, 25.0, "Víveres", false, listOf(Pack("Fardo", 25.0, 57_500, "17460000001002")))
                p("Galletas Ritz", "7622300450125", 3_500, 5_000, 20.0, "Galletas")
                // Lo que se recordó de la Distribuidora Caribe en facturas de antes.
                listOf(Triple("d:aceite crisol 32 oz", aceite, 12.0 to "Caja"), Triple("d:azucar crema 5 lb", azucar, 10.0 to "Fardo"),
                    Triple("c:JL-250", jabon, 48.0 to "Caja"), Triple("d:vinagre baya 32 oz", vinagre, 12.0 to "Caja")).forEach { (k, id, pk) ->
                    r.db.supplierItemQueries.upsert(EcfEntry.mapKey(caribeRnc, k), caribeRnc, k, "", id, pk.first, pk.second, 3, "Bladimir Sánchez", now - 20 * day)
                }
                r.saveSupplier(null, "Distribuidora Caribe SRL", "Rafael Núñez", "809-555-0140", "", com.vitrinapos.fiscal.TaxId.format(caribeRnc), "Av. Duarte 120, Santiago", "")
                // Que la próxima compra sea la #143 (como en la maqueta): la #141 fue anulada.
                r.db.inventoryQueries.insertPurchase(141, null, "Mercado Central", "", "", now - 30 * day, 1000, 0, 1000, PaymentMethods.CASH, "", "Bladimir Sánchez", now - 30 * day)
                r.db.inventoryQueries.setPurchaseStatus("VOID", r.db.inventoryQueries.lastId().executeAsOne())

                fun receive(issuer: String, name: String, encf: String, at: Long, lines: List<L>, credit: Boolean, status: String): Long {
                    val (x, total, tax) = xml(encf, issuer, name, dmy(at), lines, credit, dmy(at + 30 * day))
                    r.db.ecfReceivedQueries.insert(issuer, name, encf, 31, dmy(at), total - tax, tax, total, x, at + 3_600_000L)
                    val id = r.db.ecfReceivedQueries.byKey(issuer, encf).executeAsOne().id
                    r.db.ecfReceivedQueries.setCheck("OK", "Confirmada con la DGII", at + 4_000_000L, 1, id)
                    if (status != "PENDING") r.db.ecfReceivedQueries.answer(status, "", at + 5_000_000L, "Bladimir Sánchez", "", id)
                    r.db.ecfReceivedQueries.setAnswerState("SENT", "", id)
                    return id
                }
                // La del 5: ya entró (con los productos de código de barras, a su mismo costo).
                val oldLines = listOf(
                    L("ARROZ SELECTO 5LB", listOf("EAN" to "7460123400089"), 14, 8, 110_000, 4),
                    L("ESPAGUETI PRINC. 1LB", listOf("Interna" to "7460001200345"), 14, 2, 96_000, 4),
                    L("HABICHUELAS ROJAS LA FAVORITA 15OZ", listOf("EAN" to "7460500100012"), 6, 2, 100_800, 4),
                    L("LECHE EVAP. CARNATION 315G", listOf("EAN" to "7613035000017"), 6, 2, 220_800, 4),
                    L("CAFE SANTO DOMINGO 1LB", listOf("EAN" to "7460110000018"), 43, 10, 29_000, 2),
                    L("SAL REFISAL 1LB", listOf("EAN" to "7460000001005"), 14, 2, 45_000, 4),
                )
                val old = receive(caribeRnc, "DISTRIBUIDORA CARIBE SRL", "E310000004390", now - 7 * day, oldLines, true, "APPROVED")
                val e = r.db.ecfReceivedQueries.byId(old).executeAsOne()
                val plan = EcfEntry.plan(Receptor.readDetail(e.xml)!!, e.total - e.tax, e.issuerRnc, r.db.productQueries.selectActive().executeAsList(), r.ecfMemory(caribeRnc), r.currentSettings(), false, 30)
                r.enterEcfGoods(old, EcfEntry.toLines(plan)!!.map { it.copy(price = null) }, PaymentMethods.CREDIT, now + 23 * day)
                val ochoa = receive(rnc("13055555"), "FERRETERIA OCHOA (COMPRA)", "E310000001107", now - 2 * day, listOf(
                    L("REPARACION DE PUERTA DEL ALMACEN", emptyList(), 43, 1, 180_000, 1, service = true),
                    L("MANO DE OBRA CERRAJERO", emptyList(), 43, 1, 64_400, 1, service = true),
                    L("INSTALACION DE CANDADO", emptyList(), 43, 1, 20_000, 1, service = true),
                ), false, "APPROVED")
                val mercasid = receive(rnc("10100000"), "MERCASID (BEBIDAS)", "E310000098211", now - day, listOf(
                    L("JUGO TROPICAL NARANJA 16OZ", listOf("EAN" to "7460300000011"), 6, 4, 72_000, 1),
                    L("AGUA PLANETA AZUL 20OZ", listOf("EAN" to "7460300000028"), 6, 6, 48_000, 1),
                    L("MALTA MORENA 12OZ", listOf("EAN" to "7460300000035"), 6, 5, 96_000, 1),
                    L("REFRESCO COLA 2LT", listOf("EAN" to "7460300000042"), 6, 3, 108_000, 1),
                    L("ACEITE MAZOLA 1L", listOf("EAN" to "7460300000059"), 6, 2, 264_000, 4),
                    L("VINO CRISTAL TINTO 750ML", listOf("EAN" to "7460300000066"), 6, 1, 348_000, 1),
                ), false, "PENDING")
                val caribe = receive(caribeRnc, "DISTRIBUIDORA CARIBE SRL", "E310000004512", now - 2 * 3_600_000L, caribeLines, true, "APPROVED")
                s = Sample(g, caribe, mercasid, ochoa, old)
            }
            return s
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample()
        val g = s.g
        data class Shot(val name: String, val w: Int, val h: Int, val prep: () -> Unit = {}, val act: (AppState) -> Unit)
        fun goods(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived); a.open(Screen.EcfGoods(s.caribe)) }
        val shots = listOf(
            Shot("1-facturas-recibidas-pc", 1440, 820, act = { a -> a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived) }),
            Shot("1-facturas-recibidas-celular", 412, 1240, act = { a -> a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived) }),
            Shot("1b-es-un-gasto-pc", 1440, 820, prep = { EcfGoodsPreview.expenseFor = s.ochoa }, act = { a -> a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived) }),
            Shot("2-entrar-mercancia-pc", 1440, 1040, act = ::goods),
            Shot("2b-entrar-todas-las-lineas-pc", 1440, 1900, prep = { EcfGoodsPreview.showAll = true }, act = ::goods),
            Shot("3-entrar-mercancia-celular", 412, 2600, act = ::goods),
            Shot("4-elegir-producto-celular", 412, 1100, prep = { EcfGoodsPreview.chooserLine = 2; EcfGoodsPreview.chooserQuery = "salsa victo" }, act = ::goods),
            Shot("4-elegir-producto-pc", 1440, 1040, prep = { EcfGoodsPreview.chooserLine = 2; EcfGoodsPreview.chooserQuery = "salsa victo" }, act = ::goods),
            Shot("6-factura-recibida-celular", 412, 1200, act = { a -> a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived); a.open(Screen.FiscalReceivedDetail(s.mercasid)) }),
            // Después de entrar (la factura queda entrada: van al final).
            Shot("5-listo-celular", 412, 1100, prep = { EcfGoodsPreview.autoEnter = true }, act = ::goods),
            Shot("5-listo-pc", 1440, 1000, prep = { runBlocking { g.repo.undoEcfGoods(s.caribe) }; EcfGoodsPreview.autoEnter = true }, act = ::goods),
            Shot("7-compra-desde-la-factura-celular", 412, 1300, act = { a ->
                val pid = g.repo.db.ecfReceivedQueries.byId(s.caribe).executeAsOne().purchaseId!!
                a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.Purchases); a.open(Screen.PurchaseDetail(pid))
            }),
            Shot("8-facturas-despues-pc", 1440, 820, act = { a -> a.selectTab(Screen.More); a.open(Screen.Fiscal); a.open(Screen.FiscalReceived) }),
        )
        val only = System.getProperty("ecfcompra.solo")?.split(',')?.filter { it.isNotBlank() }
        for (sh in shots.filter { sh -> only == null || only.any { sh.name.startsWith(it) } }) {
            EcfGoodsPreview.reset()
            sh.prep()
            val dens = if (sh.w < 600) 2f else 1.25f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    sh.act(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        EcfGoodsPreview.reset()
        g.repo.close()
    }
}
