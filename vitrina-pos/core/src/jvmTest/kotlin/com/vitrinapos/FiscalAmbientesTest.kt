package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EcfStatus
import com.vitrinapos.data.EcfVoidReason
import com.vitrinapos.data.EcfVoidStatus
import com.vitrinapos.data.Fiscal
import com.vitrinapos.data.FiscalException
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.fiscal.DgiiClient
import com.vitrinapos.fiscal.XmlSigner
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Facturación electrónica: ambientes de la DGII separados (pruebas no se mezcla con producción) y
 * certificado vencido o rechazado por la DGII (nada pasa a "Con error" ni se firma con un certificado vencido).
 */
class FiscalAmbientesTest {
    private val pw = "clave-de-prueba".toCharArray()

    /** Certificado de prueba hecho con keytool. [start] como lo entiende keytool (por ejemplo "-400d"). */
    private fun p12(validityDays: Int = 365, start: String? = null): ByteArray {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val args = mutableListOf(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "$validityDays", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw))
        if (start != null) args += listOf("-startdate", start)
        val p = ProcessBuilder(args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { out }
        return f.readBytes()
    }

    /** DGII simulada: anota lo recibido y puede negar la autenticación o decir que ya tiene un comprobante. */
    class FakeDgii : DgiiClient.Http {
        val received = CopyOnWriteArrayList<String>()
        val voids = CopyOnWriteArrayList<String>()
        @Volatile var rejectAuth = false
        /** e-NCF que la DGII dice tener (consulta de resúmenes y de TrackIds). */
        val known = mutableSetOf<String>()

        override fun get(url: String, headers: Map<String, String>): Pair<Int, String> = when {
            url.endsWith("/semilla") -> 200 to """<?xml version="1.0" encoding="utf-8"?><SemillaModel><valor>abc</valor><fecha>2026-11-26T10:00:00-04:00</fecha></SemillaModel>"""
            url.contains("consultarfce") -> {
                val encf = Regex("ENCF=([A-Z0-9]+)").find(url)!!.groupValues[1]
                if (encf in known) 200 to """{"codigo":1,"estado":"Aceptado","secuenciaUtilizada":true,"mensajes":[]}"""
                else 200 to """{"codigo":0,"estado":"No encontrado","secuenciaUtilizada":false,"mensajes":[]}"""
            }
            url.contains("consultatrackids") -> {
                val encf = Regex("encf=([A-Z0-9]+)").find(url)!!.groupValues[1]
                if (encf in known) 200 to """[{"trackId":"t-$encf","estado":"Aceptado"}]""" else 200 to "[]"
            }
            else -> 404 to ""
        }

        override fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String> {
            if (url.endsWith("validarsemilla")) {
                return if (rejectAuth) 400 to """{"mensaje":"El certificado no es válido"}""" else 200 to """{"token":"tok","expira":"2099-01-01T00:00:00Z"}"""
            }
            check(XmlSigner.verify(xml))
            if (url.contains("anularrango")) { voids += fileName; return 200 to """{"nombre":"Anulados","mensajes":[]}""" }
            received += fileName.removeSuffix(".xml").takeLast(13)
            return if (url.contains("recepcionfc")) 200 to """{"codigo":1,"estado":"Aceptado","mensajes":[],"secuenciaUtilizada":true}"""
            else 200 to """{"trackId":"t-$fileName","mensaje":""}"""
        }
    }

    private suspend fun repo(dir: File = Files.createTempDirectory("ambientes").toFile(), cert: ByteArray? = p12()): Repository {
        val r = Repository(ServerLikePlatform(dir))
        r.saveSettings(r.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        if (cert != null) r.fiscal.installCertificate(cert, pw)
        return r
    }

    private suspend fun Repository.sell(): Long {
        if (openCash.value == null && db.cashSessionQueries.selectOpen(deviceId).executeAsOneOrNull() == null) openCashSession(0)
        val p = db.productQueries.selectActive().executeAsList().firstOrNull { it.code == "CBL" }
            ?: productById(saveProduct(ProductDraft(null, "Cable USB-C", "CBL", null, null, 30000, 85000, 1000.0, 1.0, "und", true, true, null, "")))!!
        return recordSale(listOf(CartLine.of(p, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
    }

    private fun Repository.doc(sale: Long) = db.fiscalQueries.docBySale(sale).executeAsList().single()

    @Test
    fun loPendienteDeOtroAmbienteNoSeEnvia(): Unit = runBlocking {
        val r = repo()
        r.saveFiscalRange(32, 1, 100, null)
        val test = r.sell()
        assertEquals("TEST", r.doc(test).env)
        assertEquals("E320000000001", r.doc(test).encf)
        // Ambiente cambiado por fuera de la regla (como una base de antes de separar ambientes): lo de pruebas sigue pendiente.
        r.db.settingQueries.upsert("fiscalEnv", "PROD")
        val dgii = FakeDgii()
        r.fiscal.http = dgii
        r.fiscal.sendPending()
        assertTrue(dgii.received.isEmpty(), "lo de pruebas no llega a la DGII real: ${dgii.received}")
        assertEquals(EcfStatus.SIGNED, r.doc(test).status)
        assertTrue(r.db.fiscalQueries.pendingDocsOf("PROD").executeAsList().isEmpty())
        // Producción empieza limpia: sin secuencias reales no se factura, y el mismo rango se puede registrar.
        assertFailsWith<FiscalException> { r.sell() }
        r.saveFiscalRange(32, 1, 100, null)
        val prod = r.sell()
        // El número usado en pruebas no se salta en producción (no quedan huecos sin anular).
        assertEquals("E320000000001", r.doc(prod).encf)
        assertEquals("PROD", r.doc(prod).env)
        r.fiscal.sendPending()
        assertEquals(listOf("E320000000001"), dgii.received.toList())
        assertEquals(EcfStatus.ACCEPTED, r.doc(prod).status)
        assertEquals(EcfStatus.SIGNED, r.doc(test).status, "el de pruebas no se toca")
        r.close()
    }

    @Test
    fun noSeCambiaDeAmbienteConComprobantesSinEnviar(): Unit = runBlocking {
        val r = repo()
        r.saveFiscalRange(32, 1, 100, null)
        val sale = r.sell()
        val e = assertFailsWith<FiscalException> { r.updateSettings { it.copy(fiscalEnv = "PROD") } }
        assertTrue(e.message!!.contains("No se puede cambiar de ambiente"), e.message)
        assertEquals("TEST", r.currentSettings().fiscalEnv)
        // Ya enviado: se puede pasar a producción, y lo de pruebas queda en pruebas.
        r.fiscal.http = FakeDgii()
        r.fiscal.sendPending()
        assertEquals(EcfStatus.ACCEPTED, r.doc(sale).status)
        assertEquals(null, r.fiscal.envChangeProblem("PROD"))
        r.updateSettings { it.copy(fiscalEnv = "PROD") }
        assertEquals("PROD", r.fiscal.env.name)
        assertEquals("TEST", r.doc(sale).env)
        assertTrue(r.db.fiscalQueries.ranges().executeAsList().all { it.env == "TEST" })
        assertEquals(0L, r.fiscal.freeNumbers(com.vitrinapos.fiscal.EcfType.CONSUMO), "los bloques de pruebas no cuentan en producción")
        r.close()
    }

    @Test
    fun laDgiiNoAceptaElCertificadoYNadaPasaAConError(): Unit = runBlocking {
        val r = repo()
        r.saveFiscalRange(32, 1, 100, null)
        val s1 = r.sell(); val s2 = r.sell()
        val dgii = FakeDgii().apply { rejectAuth = true }
        r.fiscal.http = dgii
        val now = Time.now()
        repeat(3) { i -> r.fiscal.sendPending(now + i * 60_000L) }
        for (s in listOf(s1, s2)) assertEquals(EcfStatus.SIGNED, r.doc(s).status, "sigue pendiente, no con error")
        assertEquals(Fiscal.AUTH_MSG, r.fiscal.sendingNote.value)
        assertTrue(r.fiscal.alerts().any { it.danger && it.title.contains("no aceptó el certificado") }, "${r.fiscal.alerts()}")
        assertTrue(r.fiscal.nextDelay() > 15_000L, "espera más entre vueltas")
        assertTrue(r.fiscal.hasWork(), "se vuelve a intentar más tarde")
        // Con el certificado aceptado otra vez, se envían solos y se quita el aviso.
        dgii.rejectAuth = false
        r.fiscal.sendPending(now + 3_600_000L)
        for (s in listOf(s1, s2)) assertEquals(EcfStatus.ACCEPTED, r.doc(s).status)
        assertTrue(r.fiscal.alerts().none { it.title.contains("no aceptó el certificado") })
        r.close()
    }

    @Test
    fun noSeAnulaUnNumeroQueLaDgiiTiene(): Unit = runBlocking {
        val r = repo()
        r.saveFiscalRange(32, 1, 100, null)
        val sale = r.sell()
        val d = r.doc(sale)
        // Quedó "Con error" sin TrackId (por ejemplo, con una versión anterior), pero la DGII sí lo recibió.
        r.db.fiscalQueries.setDocStatus(EcfStatus.ERROR, "", "Error", 1, null, Time.now(), d.id)
        r.reissueEcf(d.id, 32, "", "")
        val void = r.db.fiscalQueries.recentVoids(10).executeAsList().single()
        assertEquals(EcfVoidReason.REPLACED, void.reason)
        val dgii = FakeDgii().apply { known += d.encf }
        r.fiscal.http = dgii
        r.fiscal.sendPending()
        assertTrue(dgii.voids.isEmpty(), "no se manda la anulación")
        assertEquals(EcfVoidStatus.ERROR, r.db.fiscalQueries.recentVoids(10).executeAsList().single().status)
        r.close()
    }

    @Test
    fun certificadoVencidoNoSeInstalaNiFirma(): Unit = runBlocking {
        val expired = p12(validityDays = 30, start = "-400d")
        val dir = Files.createTempDirectory("vencido").toFile()
        val r = repo(dir)
        val e = assertFailsWith<FiscalException> { r.fiscal.installCertificate(expired, pw) }
        assertTrue(e.message!!.contains("venció"), e.message)
        assertNotEquals(null, r.fiscal.certificate.value, "se queda el certificado anterior")
        r.saveFiscalRange(32, 1, 100, null)
        val pending = r.sell()
        // El certificado guardado venció después (aquí: se reemplaza por uno vencido y se vuelve a abrir la app).
        r.metaPut("fiscal.cert", Base64.getEncoder().encodeToString(String(pw).toByteArray() + byteArrayOf(0) + expired))
        r.close()
        val again = Repository(ServerLikePlatform(dir))
        assertTrue(again.fiscal.certProblem()!!.contains("venció"))
        val sales = again.db.saleQueries.selectRecent(1000).executeAsList().size
        val sale = assertFailsWith<FiscalException> { again.sell() }
        assertTrue(sale.message!!.contains("venció") && sale.message!!.contains("carrito"), sale.message)
        assertEquals(sales, again.db.saleQueries.selectRecent(1000).executeAsList().size, "la venta no se guarda a medias")
        // Lo que estaba por enviar no se firma ni pasa a "Con error": espera un certificado vigente.
        val dgii = FakeDgii()
        again.fiscal.http = dgii
        assertEquals(0, again.fiscal.sendPending())
        assertTrue(dgii.received.isEmpty())
        assertEquals(EcfStatus.SIGNED, again.doc(pending).status)
        assertTrue(again.fiscal.alerts().any { it.title.contains("venció") })
        again.close()
    }
}
