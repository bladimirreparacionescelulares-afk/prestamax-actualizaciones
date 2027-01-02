package com.vitrinapos

import com.vitrinapos.data.Repository
import com.vitrinapos.fiscal.DgiiClient
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfBuyer
import com.vitrinapos.fiscal.EcfDraft
import com.vitrinapos.fiscal.EcfEmitter
import com.vitrinapos.fiscal.EcfLine
import com.vitrinapos.fiscal.EcfPay
import com.vitrinapos.fiscal.EcfPayment
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.fiscal.FiscalCertificate
import com.vitrinapos.fiscal.Receptor
import com.vitrinapos.fiscal.SignerCheck
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Receptor electrónico seguro: una firma que cuadra no basta (certificado vigente, no auto-firmado, del RNC del documento
 * y, si hay lista, de una entidad autorizada), y las facturas recibidas no entran a cuentas por pagar ni al 606 hasta que
 * la DGII confirme que existen (o el dueño las acepte de todos modos).
 */
class ReceptorSeguroTest {
    companion object {
        private const val PW = "clave-de-prueba"

        private fun keytool(vararg args: String) {
            val p = ProcessBuilder(listOf(File(System.getProperty("java.home"), "bin/keytool").path) + args).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { out }
        }

        /** Entidad certificadora de prueba: su llave en ca.p12 y su certificado en ca.pem (la carpeta sirve de lista de autorizadas). */
        fun makeCa(name: String): File {
            val dir = Files.createTempDirectory("ca").toFile()
            keytool("-genkeypair", "-alias", "ca", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=$name, O=Pruebas, C=DO", "-ext", "bc:c",
                "-validity", "3650", "-storetype", "PKCS12", "-keystore", "$dir/ca.p12", "-storepass", PW, "-keypass", PW)
            keytool("-exportcert", "-alias", "ca", "-rfc", "-keystore", "$dir/ca.p12", "-storepass", PW, "-file", "$dir/ca.pem")
            return dir
        }

        /** Certificado emitido por [ca] (o auto-firmado si es null). [start] como lo entiende keytool ("-400d"). */
        fun makeCert(ca: File?, dname: String, validityDays: Int = 365, start: String? = null): FiscalCertificate {
            val d = Files.createTempDirectory("c").toFile()
            val ks = "$d/c.p12"
            val gen = mutableListOf("-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname", dname, "-validity", "$validityDays",
                "-storetype", "PKCS12", "-keystore", ks, "-storepass", PW, "-keypass", PW)
            if (ca == null && start != null) gen += listOf("-startdate", start)
            keytool(*gen.toTypedArray())
            if (ca != null) {
                keytool("-certreq", "-alias", "f", "-keystore", ks, "-storepass", PW, "-file", "$d/c.csr")
                val sign = mutableListOf("-gencert", "-alias", "ca", "-keystore", "$ca/ca.p12", "-storepass", PW, "-infile", "$d/c.csr",
                    "-outfile", "$d/c.cer", "-validity", "$validityDays", "-rfc")
                if (start != null) sign += listOf("-startdate", start)
                keytool(*sign.toTypedArray())
                keytool("-importcert", "-alias", "ca", "-keystore", ks, "-storepass", PW, "-file", "$ca/ca.pem", "-noprompt")
                keytool("-importcert", "-alias", "f", "-keystore", ks, "-storepass", PW, "-file", "$d/c.cer", "-noprompt")
            }
            return FiscalCertificate.load(ByteArrayInputStream(File(ks).readBytes()), PW.toCharArray())
        }

        val ca: File by lazy { makeCa("CA DE PRUEBA") }
        /** El suplidor, con certificado de la entidad de prueba y su RNC en el SERIALNUMBER. */
        val supplier: FiscalCertificate by lazy { makeCert(ca, "CN=JUAN DIAZ, SERIALNUMBER=131880600, O=TECNOIMPORT SRL, C=DO") }
    }

    /** e-CF de crédito fiscal del suplidor (131880600) para este negocio (101010632). */
    private fun ecf(n: Long, cert: FiscalCertificate = supplier, credit: Boolean = true, issuer: String = "131880600"): String {
        val now = System.currentTimeMillis()
        val draft = EcfDraft(
            type = EcfType.CREDITO_FISCAL, encf = Ecf.encf(EcfType.CREDITO_FISCAL, n),
            emitter = EcfEmitter(issuer, "TECNOIMPORT SRL", "TecnoImport", "Calle 1, Santiago", "809-555-0177", ""),
            buyer = EcfBuyer("101010632", "MI TIENDA SRL"),
            lines = listOf(EcfLine("Cargador USB-C 20 W", "CRG-020", 20.0, 45000, taxable = true)),
            pricesIncludeTax = false, issuedAt = now, sequenceExpires = now + 300L * 86_400_000L,
            payments = listOf(EcfPayment(EcfPay.CASH, 1_062_000)), creditTerm = credit, paymentDue = if (credit) now + 30L * 86_400_000L else null,
        )
        return cert.sign(Ecf.xml(draft, now)).xml
    }

    @Test
    fun soloSeConfiaEnCertificadosDelEmisor() {
        val now = System.currentTimeMillis()
        // Bueno: emitido por una entidad, vigente y con el RNC del emisor.
        val good = ecf(1)
        assertTrue(SignerCheck.check(good, "131880600", now).ok)
        assertTrue(SignerCheck.check(good, "1-31-88060-0", now).ok, "el RNC se compara sin guiones")
        assertTrue(SignerCheck.check(good, null, now).ok)
        // RNC de otro: no.
        assertEquals(SignerCheck.Problem.WRONG_ID, SignerCheck.check(good, "101010632", now, strictId = true).problem)
        // Sin el modo estricto se acepta con aviso (muchos certificados traen la cédula de quien firma, no el RNC).
        SignerCheck.check(good, "101010632", now).let { assertEquals(null, it.problem); assertEquals(SignerCheck.Problem.WRONG_ID, it.mismatch) }
        // Auto-firmado (cualquiera puede hacerse uno): no, aunque diga el RNC correcto.
        val self = makeCert(null, "CN=TECNOIMPORT SRL, SERIALNUMBER=131880600, C=DO")
        assertEquals(SignerCheck.Problem.SELF_SIGNED, SignerCheck.check(ecf(2, self), "131880600", now).problem)
        // Alterada después de firmar.
        assertEquals(SignerCheck.Problem.SIGNATURE, SignerCheck.check(good.replace("<MontoTotal>", "<MontoTotal>1"), "131880600", now).problem)
        // Vencido al firmar.
        val old = makeCert(ca, "CN=JUAN DIAZ, SERIALNUMBER=131880600, C=DO", validityDays = 30, start = "-400d")
        assertEquals(SignerCheck.Problem.EXPIRED, SignerCheck.check(ecf(3, old), "131880600", now).problem)
        // Sin RNC ni cédula en el certificado.
        val anon = makeCert(ca, "CN=ALGUIEN, O=Sin datos, C=DO")
        assertEquals(SignerCheck.Problem.NO_ID, SignerCheck.check(ecf(4, anon), null, now, strictId = true).problem)
        // El RNC escrito con guiones en el CN también cuenta.
        val inCn = makeCert(ca, "CN=TECNOIMPORT SRL RNC 1-31-88060-0, C=DO")
        assertEquals(setOf("131880600"), SignerCheck.ids(inCn.cert))
        assertTrue(SignerCheck.check(ecf(5, inCn), "131880600", now).ok)
    }

    @Test
    fun conListaDeAutorizadasSeValidaLaCadena() {
        val now = System.currentTimeMillis()
        val trust = SignerCheck.Trust.fromDir(ca)!!
        assertTrue(SignerCheck.check(ecf(10), "131880600", now, trust).ok)
        // Otra entidad (no autorizada) con el RNC correcto: sin lista pasa; con la lista, no.
        val other = makeCert(makeCa("OTRA CA"), "CN=JUAN DIAZ, SERIALNUMBER=131880600, C=DO")
        assertTrue(SignerCheck.check(ecf(11, other), "131880600", now).ok)
        assertEquals(SignerCheck.Problem.UNTRUSTED, SignerCheck.check(ecf(11, other), "131880600", now, trust).problem)
        assertNull(SignerCheck.Trust.fromDir(Files.createTempDirectory("vacia").toFile()), "una carpeta sin raíces no es una lista")
    }

    /** DGII simulada: responde la Consulta Estado e-CF según [states] (e-NCF -> respuesta JSON). */
    class FakeDgii : DgiiClient.Http {
        val states = java.util.concurrent.ConcurrentHashMap<String, String>()
        val queries = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var down = false
        override fun get(url: String, headers: Map<String, String>): Pair<Int, String> = when {
            url.endsWith("/semilla") -> 200 to """<?xml version="1.0" encoding="utf-8"?><SemillaModel><valor>abc</valor><fecha>2026-11-26T10:00:00-04:00</fecha></SemillaModel>"""
            url.contains("consultaestado") -> {
                if (down) throw java.io.IOException("sin conexión")
                queries += url
                val encf = Regex("ncfelectronico=([A-Z0-9]+)").find(url)!!.groupValues[1]
                200 to (states[encf] ?: """{"codigo":0,"estado":"No encontrado"}""")
            }
            else -> 404 to ""
        }
        override fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String> =
            if (url.endsWith("validarsemilla")) 200 to """{"token":"tok","expira":"2099-01-01T00:00:00Z"}""" else 404 to ""
    }

    private suspend fun repo(): Repository {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("receptor").toFile()))
        r.saveSettings(r.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        r.fiscal.installCertificate(File(Files.createTempDirectory("propio").toFile(), "c.p12").also {
            keytool("-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO",
                "-validity", "365", "-storetype", "PKCS12", "-keystore", it.path, "-storepass", PW, "-keypass", PW)
        }.readBytes(), PW.toCharArray())
        return r
    }

    private fun accepted(total: String) = """{"codigo":1,"estado":"Aceptado","montoTotal":$total}"""

    @Test
    fun lasRecibidasSeConfirmanConLaDgiiAntesDeContar(): Unit = runBlocking {
        val r = repo()
        val dgii = FakeDgii()
        r.fiscal.http = dgii
        val now = System.currentTimeMillis()
        val today = LocalDate.now(Ecf.zone)
        suspend fun in606() = r.dgiiMonth(today.year, today.monthValue).rows.map { it.ncf }.toSet()
        fun row(encf: String) = r.db.ecfReceivedQueries.byKey("131880600", encf).executeAsOne()
        fun payables(id: Long) = r.db.payableQueries.byReceived(id).executeAsList()

        // Llega una factura a crédito: queda por verificar, sin cuenta por pagar y fuera del 606.
        val xml = ecf(4521)
        val info = Receptor.readEcf(xml)!!
        val id = r.fiscal.storeReceived(info, xml, now)!!
        assertEquals("PENDING", row(info.encf).dgiiCheck)
        assertTrue(payables(id).isEmpty())
        assertFalse(info.encf in in606())

        // La DGII todavía no la tiene: sigue por verificar.
        r.fiscal.verifyReceived(now)
        assertEquals("PENDING", row(info.encf).dgiiCheck)
        assertTrue(dgii.queries.single().contains("rnccomprador=101010632"), dgii.queries.single())
        assertTrue(dgii.queries.single().contains("codigoseguridad="), "con el código de seguridad de la firma")
        // Sin conexión: sigue por verificar (no se da por falsa).
        dgii.down = true
        r.fiscal.verifyReceived(now + 3_600_000L)
        assertEquals("PENDING", row(info.encf).dgiiCheck)
        dgii.down = false
        // La DGII la acepta con el mismo monto: confirmada, a cuentas por pagar y al 606.
        dgii.states[info.encf] = accepted(info.totalText)
        r.fiscal.verifyReceived(now + 2 * 3_600_000L)
        assertEquals("OK", row(info.encf).dgiiCheck)
        assertEquals(info.total, payables(id).single().amount)
        assertTrue(info.encf in in606())
        // Otra vuelta no crea otra cuenta.
        r.fiscal.verifyReceived(now + 3 * 3_600_000L)
        assertEquals(1, payables(id).size)

        // Una que la DGII rechazó: "La DGII no la confirma"; el dueño la acepta de todos modos.
        val xml2 = ecf(4522)
        val info2 = Receptor.readEcf(xml2)!!
        val id2 = r.fiscal.storeReceived(info2, xml2, now)!!
        dgii.states[info2.encf] = """{"codigo":2,"estado":"Rechazado"}"""
        r.fiscal.verifyReceived(now)
        assertEquals("FAILED", row(info2.encf).dgiiCheck)
        assertTrue(payables(id2).isEmpty())
        assertFalse(info2.encf in in606())
        r.acceptReceivedEcfAnyway(id2)
        assertEquals("MANUAL", row(info2.encf).dgiiCheck)
        assertEquals(1, payables(id2).size)
        assertTrue(info2.encf in in606())

        // Aceptada por la DGII pero con otro monto: no se le cree.
        val xml3 = ecf(4523)
        val info3 = Receptor.readEcf(xml3)!!
        val id3 = r.fiscal.storeReceived(info3, xml3, now)!!
        dgii.states[info3.encf] = accepted("1.00")
        r.fiscal.verifyReceived(now)
        assertEquals("FAILED", row(info3.encf).dgiiCheck)
        assertTrue(payables(id3).isEmpty())

        // Las que ya estaban guardadas antes de esta versión se dan por buenas.
        r.db.ecfReceivedQueries.insert("101000001", "DISTRIBUIDORA CARIBE SRL", "E310000000877", 31, today.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy")),
            1100000, 198000, 1298000, "<ECF/>", now)
        assertEquals("", r.db.ecfReceivedQueries.byKey("101000001", "E310000000877").executeAsOne().dgiiCheck)
        assertTrue("E310000000877" in in606())
        r.close()
    }
}
