package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EcfStatus
import com.vitrinapos.data.EcfVoidReason
import com.vitrinapos.data.EcfVoidStatus
import com.vitrinapos.data.FiscalChoice
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.SampleData
import com.vitrinapos.data.Time
import com.vitrinapos.data.mainEcf
import com.vitrinapos.fiscal.DgiiClient
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfLine
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.fiscal.XmlSigner
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** 2.7c: volver a emitir, anulación de números sin usar (ANECF), decimales por peso y avisos de vencimiento. */
class FiscalCasesTest {
    private val pw = "clave-de-prueba".toCharArray()
    private fun p12(days: Int): ByteArray {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", days.toString(), "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        return f.readBytes()
    }

    /** DGII simulada: recibe e-CF y anulaciones; guarda los ANECF y responde según [voidAnswer]. */
    class Dgii : DgiiClient.Http {
        val anecf = mutableListOf<String>()
        @Volatile var voidAnswer = "ok"
        override fun get(url: String, headers: Map<String, String>): Pair<Int, String> = when {
            url.endsWith("/semilla") -> 200 to """<?xml version="1.0" encoding="utf-8"?><SemillaModel><valor>abc</valor><fecha>2026-11-26T10:00:00-04:00</fecha></SemillaModel>"""
            url.contains("consultaresultado") -> 200 to """{"codigo":1,"estado":"Aceptado","mensajes":[]}"""
            url.contains("consultatrackids") -> 200 to "[]"
            else -> 404 to ""
        }
        override fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String> {
            if (url.endsWith("validarsemilla")) return 200 to """{"token":"tok","expira":"2099-01-01T00:00:00Z"}"""
            check(XmlSigner.verify(xml))
            if (url.contains("anularrango")) {
                anecf += xml
                return when (voidAnswer) {
                    "html" -> 200 to "<html><body>Mantenimiento</body></html>"
                    "used" -> 200 to """{"rnc":"101010632","codigo":"2","nombre":"Error","mensajes":["Las secuencias que está intentando anular han sido utilizadas"]}"""
                    else -> 200 to """{"rnc":"101010632","codigo":"1","nombre":"Anulación exitosa","mensajes":["Las secuencias fueron anuladas correctamente."]}"""
                }
            }
            return if (url.contains("recepcionfc")) 200 to """{"codigo":1,"estado":"Aceptado","mensajes":[]}"""
            else 200 to """{"trackId":"track-${fileName.takeLast(17).removeSuffix(".xml")}","mensaje":""}"""
        }
    }

    private suspend fun graph(name: String, certDays: Int = 365): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        SampleData.load(g.repo)
        g.repo.saveSettings(g.repo.settings.value.copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        g.repo.fiscal.installCertificate(p12(certDays), pw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        g.repo.saveFiscalRange(32, 1, 1000, exp)
        g.repo.saveFiscalRange(31, 1, 1000, exp)
        g.repo.openCashSession(0)
        return g
    }

    private suspend fun AppGraph.sell(rnc: String? = null, qty: Double = 1.0): Long {
        val p = repo.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-001" }
        return repo.recordSale(listOf(CartLine.of(p, qty)), null, 0, PaymentMethods.CASH, 10_000_000, null,
            rnc?.let { FiscalChoice(31, it, "CLIENTE SRL") })
    }

    private fun AppGraph.voids() = repo.db.fiscalQueries.recentVoids(100).executeAsList().sortedBy { it.id }

    @Test
    fun volverAEmitirUnRechazado(): Unit = runBlocking {
        val g = graph("reemitir")
        val repo = g.repo
        val s = g.sell("101010632")
        val old = repo.ecfForSale(s).single()
        // La DGII lo rechazó (RNC del comprador mal escrito).
        repo.db.fiscalQueries.setDocStatus(EcfStatus.REJECTED, "track-1", "El RNC del comprador no es válido", 1, Time.now(), Time.now(), old.id)
        val newEncf = repo.reissueEcf(old.id, 31, "131-88060-0", "TECNOIMPORT SRL")
        assertNotEquals(old.encf, newEncf)
        val docs = repo.ecfForSale(s)
        assertEquals(2, docs.size)
        assertEquals(newEncf, docs.first { it.id == old.id }.replacedBy, "el rechazado queda como reemplazado")
        val now = docs.mainEcf()!!
        assertEquals(newEncf, now.encf, "la venta usa el comprobante nuevo")
        assertEquals("131880600", now.buyerRnc)
        assertEquals(EcfStatus.SIGNED, now.status)
        EcfTest.validate("ecf31.xsd", now.xml)
        // No se vuelve a emitir dos veces, ni uno aceptado.
        assertFailsWith<IllegalStateException> { repo.reissueEcf(old.id, 31, "131880600", "TECNOIMPORT SRL") }
        assertFailsWith<IllegalStateException> { repo.reissueEcf(now.id, 31, "131880600", "TECNOIMPORT SRL") }
        // Crédito fiscal sin RNC: no.
        repo.db.fiscalQueries.setDocStatus(EcfStatus.ERROR, "", "XML no válido", 1, null, Time.now(), now.id)
        assertFailsWith<IllegalStateException> { repo.reissueEcf(now.id, 31, "", "") }
        // Con error y sin TrackId (la DGII nunca lo recibió): pasa a consumo y su número se anula.
        val third = repo.reissueEcf(now.id, 32, "", "")
        assertTrue(third.startsWith("E32"))
        val v = g.voids().single()
        assertEquals(EcfVoidReason.REPLACED, v.reason)
        assertEquals(now.encf.takeLast(10).toLong(), v.fromNo)
        assertEquals(31L, v.type)
        repo.close()
    }

    @Test
    fun anulacionesAnteLaDgii(): Unit = runBlocking {
        val g = graph("anular")
        val repo = g.repo
        val dgii = Dgii()
        repo.fiscal.http = dgii

        // 1) Un equipo se lleva un bloque de 20, usa 2 y sale del negocio: los otros 18 se anulan y el bloque queda libre.
        repo.applyLocal(Op.ReserveFiscalBlock(32, "eq-2", 20))
        val b = repo.db.fiscalQueries.blocksFor("eq-2", 32).executeAsList().single()
        listOf(b.fromNo, b.fromNo + 1).forEach { n ->
            repo.db.fiscalQueries.insertDoc(null, 32, Ecf.encf(EcfType.CONSUMO, n), EcfStatus.ACCEPTED, "<ECF/>", "", "abc", 1, 100, "", "", "", "eq-2", "TEST", 1, 1)
        }
        repo.applyLocal(Op.ReleaseFiscalBlocks("eq-2"))
        assertTrue(repo.db.fiscalQueries.blocksFor("eq-2", 32).executeAsList().isEmpty(), "el bloque ya no es del equipo")
        val r = g.voids().single()
        assertEquals(EcfVoidReason.RELEASE, r.reason)
        assertEquals(b.fromNo + 2 to b.toNo, r.fromNo to r.toNo)
        // Un bloque nuevo no reusa esos números.
        repo.applyLocal(Op.ReserveFiscalBlock(32, "eq-3", 20))
        assertTrue(repo.db.fiscalQueries.blocksFor("eq-3", 32).executeAsList().single().fromNo > b.toNo)

        // 2) Venta repetida con otro comprobante: el e-NCF firmado sin conexión se anula (una sola vez).
        val p = repo.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-001" }
        val op = Op.RecordSale(listOf(CartLine.of(p)), null, "Consumidor final", 0, PaymentMethods.CASH, 100000, null, repo.deviceId, null, "", Time.now())
        repo.applyLocalOnce(op, opId = "venta-x")
        val offline = op.copy(offline = true, ecf = com.vitrinapos.fiscal.EcfIssued(32, Ecf.encf(EcfType.CONSUMO, b.toNo + 1), "<ECF/>", "abc", Time.now(), 100))
        assertTrue(repo.applyLocalOnce(offline, opId = "venta-x").second)
        repo.voidOrphan(offline); repo.voidOrphan(offline)
        assertEquals(listOf(b.toNo + 1), g.voids().filter { it.reason == EcfVoidReason.ORPHAN }.map { it.fromNo })

        // 3) Secuencia vencida hace más de 72 h: lo que no se usó se anula (el número usado se salta).
        repo.saveFiscalRange(33, 1, 50, Time.now() - 5 * 86_400_000L)
        repo.db.fiscalQueries.insertDoc(null, 33, "E330000000003", EcfStatus.ACCEPTED, "<ECF/>", "", "abc", 1, 100, "", "", "", "eq", "TEST", 1, 1)

        // Todo sale en un solo ANECF, válido con el XSD oficial y firmado.
        repo.fiscal.sendPending()
        val expired = g.voids().filter { it.reason == EcfVoidReason.EXPIRED }.map { it.fromNo to it.toNo }
        assertEquals(listOf(1L to 2L, 4L to 50L), expired)
        assertEquals(1, dgii.anecf.size)
        EcfTest.validate("anecf.xsd", dgii.anecf.single())
        assertTrue(dgii.anecf.single().contains("<SecuenciaeNCFDesde>E330000000004</SecuenciaeNCFDesde>"))
        assertTrue(g.voids().all { it.status == EcfVoidStatus.DONE }, g.voids().toString())
        // La revisión de vencidas es una vez al día: no se anota dos veces.
        repo.fiscal.sendPending()
        assertEquals(2, g.voids().count { it.reason == EcfVoidReason.EXPIRED })

        // 4) Respuestas de la DGII: página rara → se reintenta; "ya utilizadas" → con error y "Reintentar".
        repo.db.transaction { repo.fiscal.queueVoid(31, 900, 910, EcfVoidReason.RELEASE, Time.now()) }
        dgii.voidAnswer = "html"
        repo.fiscal.sendPending()
        val pend = g.voids().last()
        assertEquals(EcfVoidStatus.PENDING, pend.status)
        assertEquals(1L, pend.attempts)
        dgii.voidAnswer = "used"
        repo.fiscal.sendPending(Time.now() + 120_000)
        assertEquals(EcfVoidStatus.ERROR, g.voids().last().status, g.voids().last().toString() + " / " + repo.fiscal.sendingNote.value)
        assertTrue(g.voids().last().message.contains("utilizadas"))
        dgii.voidAnswer = "ok"
        repo.retryEcfVoid(pend.id)
        repo.fiscal.sendPending()
        assertEquals(EcfVoidStatus.DONE, g.voids().last().status)
        repo.close()
    }

    @Test
    fun ventaPorPesoCuadraConLaDgii(): Unit = runBlocking {
        // 0.375 lb a RD$100.00: la DGII solo admite 2 decimales en la cantidad; el precio se ajusta para que el monto sea el cobrado.
        val (q, p) = Ecf.qtyPrice(EcfLine("Queso", qty = 0.375, price = 10_000, taxable = true))
        assertEquals("0.38", q)
        assertEquals("98.6842", p)
        assertEquals(3750, Math.round(0.38 * 98.6842 * 100))
        assertEquals("2.00" to "150.00", Ecf.qtyPrice(EcfLine("Cable", qty = 2.0, price = 15_000, taxable = true)))
        assertEquals("0.01", Ecf.qtyPrice(EcfLine("Pizca", qty = 0.004, price = 10_000, taxable = true)).first)

        val g = graph("peso")
        val s = g.sell(qty = 0.375)
        val d = g.repo.ecfForSale(s).single()
        EcfTest.validate("ecf32.xsd", d.xml)
        fun tag(t: String) = Regex("<$t>([^<]+)</$t>").find(d.xml)!!.groupValues[1]
        val monto = java.math.BigDecimal(tag("MontoItem"))
        val calc = java.math.BigDecimal(tag("CantidadItem")).multiply(java.math.BigDecimal(tag("PrecioUnitarioItem"))).setScale(2, java.math.RoundingMode.HALF_UP)
        assertEquals(monto, calc, "cantidad × precio da el monto del ítem")
        g.repo.close()
    }

    @Test
    fun avisosDeVencimiento(): Unit = runBlocking {
        val g = graph("avisos")
        assertTrue(g.repo.fiscal.alerts().isEmpty(), g.repo.fiscal.alerts().toString())
        // Secuencia de 10 números que vence en 10 días y ya usó 9.
        g.repo.saveFiscalRange(45, 1, 10, Time.now() + 10 * 86_400_000L + 3_600_000L)
        (1L..9L).forEach { n -> g.repo.db.fiscalQueries.insertDoc(null, 45, Ecf.encf(EcfType.GUBERNAMENTAL, n), EcfStatus.ACCEPTED, "<ECF/>", "", "a", 1, 1, "", "", "", "eq", "TEST", 1, 1) }
        val titles = g.repo.fiscal.alerts().map { it.title }
        assertTrue(titles.any { it.startsWith("Quedan pocos números de gubernamental") }, titles.toString())
        assertTrue(titles.any { it.contains("vencen en 10 días") }, titles.toString())
        g.repo.close()

        // Certificado que vence en 20 días.
        val g2 = graph("avisos-cert", certDays = 20)
        val a = g2.repo.fiscal.alerts().single()
        assertTrue(a.title.startsWith("El certificado digital vence en"), a.title)
        assertTrue(!a.danger)
        g2.repo.close()
    }
}
