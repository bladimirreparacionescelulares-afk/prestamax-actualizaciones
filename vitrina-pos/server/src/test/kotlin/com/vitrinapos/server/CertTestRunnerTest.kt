package com.vitrinapos.server

import com.vitrinapos.data.CertTests
import com.vitrinapos.data.CertWizard
import com.vitrinapos.data.CloudCert
import com.vitrinapos.data.Sheets
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfEmitter
import com.vitrinapos.fiscal.FiscalCertificate
import kotlinx.coroutines.runBlocking
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CertTestRunnerTest {
    private val pw = "clave-de-prueba"
    private val emitter = EcfEmitter("130000001", "LAVADERO EL BRILLO SRL", "El Brillo", "Av. Principal 10, Santo Domingo", "809-555-1234", "ventas@elbrillo.do")
    private val now = 1_764_000_000_000L

    private fun p12(): ByteArray {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO",
            "-validity", "365", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", pw, "-keypass", pw).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        return f.readBytes()
    }

    /** Convierte un XML en columnas como las del Excel de la DGII ("NombreItem[2]", "SubDescuento…[1][1]"). */
    private fun flatten(schema: String, xml: String): List<Pair<String, String>> {
        val repeats = XsdLayouts.get(schema).byColumn.values.flatMap { it.segs }.filter { it.repeats }.map { it.key }.toSet()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        val out = ArrayList<Pair<String, String>>()
        fun walk(e: Element, key: String, idx: List<Int>) {
            val kids = generateSequence(e.firstChild) { it.nextSibling }.filterIsInstance<Element>().toList()
            if (kids.isEmpty()) { out += (e.tagName + idx.joinToString("") { "[$it]" }) to e.textContent; return }
            val seen = HashMap<String, Int>()
            for (k in kids) {
                val kk = if (key.isEmpty()) k.tagName else "$key/${k.tagName}"
                val n = seen.merge(k.tagName, 1, Int::plus)!!
                walk(k, kk, if (kk in repeats) idx + n else idx)
            }
        }
        walk(doc.documentElement, "", emptyList())
        return out.filterNot { it.first.startsWith("FechaHoraFirma") }
    }

    private fun sheet(rows: List<List<Pair<String, String>>>): List<List<String>> {
        val cols = LinkedHashSet<String>().apply { add("CasoPrueba"); rows.forEach { r -> r.forEach { add(it.first) } } }.toList()
        return listOf(cols) + rows.mapIndexed { i, r -> val m = r.toMap(); cols.map { c -> if (c == "CasoPrueba") "130000001-$i" else m[c] ?: "#e" } }
    }

    @Test
    fun armaFirmaYEnviaElSet(): Unit = runBlocking {
        val tenants = Tenants(Files.createTempDirectory("set").toFile(), Secure.bytes(32))
        val repo = tenants.repo(1)
        val bytes = p12()
        val cert = repo.fiscal.installCertificate(bytes, pw.toCharArray())
        repo.saveSettings(repo.settings.value.copy(fiscalRnc = emitter.rnc, fiscalName = emitter.name, fiscalAddress = emitter.address,
            fiscalCloudCert = CloudCert.of(cert, "Prueba", now).format()))

        val drafts = CertWizard.samples(emitter, 18.0, now)
        val ecfRows = drafts.map { flatten("ecf${it.type.code}", Ecf.xml(it, now)) }
        // La columna del Excel se llama ENCF (no eNCF) y algunas traen un espacio al final.
        val fixed = ecfRows.map { r -> r.map { (k, v) -> (if (k == "eNCF") "ENCF " else k) to v } }
        val e32 = drafts[1]
        val rfceRow = flatten("rfce", Ecf.rfce(e32, "XXXXXX")).map { (k, v) -> (if (k == "eNCF") "ENCF" else k) to v }
        val xlsx = Sheets.writeXlsx(listOf("ECF" to sheet(fixed), "RFCE" to sheet(listOf(rfceRow))))

        // El armado desde las columnas da exactamente el mismo XML.
        drafts.forEachIndexed { i, d ->
            val rebuilt = XsdLayouts.xml("ecf${d.type.code}", ecfRows[i].map { listOf(it.first, it.second) } + listOf(listOf("FechaHoraFirma", Ecf.stamp(now))))
            assertEquals(Ecf.xml(d, now), rebuilt, "E${d.type.code}")
        }

        val runner = CertTestRunner(tenants)
        val set = runner.load(1, "SetDePruebas.xlsx", xlsx, now)
        assertEquals(CertTests.ECF, set.kind)
        assertEquals(listOf(31, 32, 33, 34, 41, 43, 45), set.cases.map { it.type })
        assertEquals(emptyList(), set.cases.filter { it.status != CertTests.PENDING }.map { "${it.encf}: ${it.message}" })
        assertTrue(set.cases[1].viaRfce && set.cases[1].rfce != null)

        val dgii = CloudEndToEndTest.FakeDgii()
        runner.http = dgii
        runner.pollDelays = listOf(10L)
        runner.start(1, CertTests.ECF, "pendientes")
        var st = runner.state(1, CertTests.ECF)!!
        // En una máquina lenta (la de GitHub) compilar los esquemas y firmar tarda: se espera hasta 2 minutos.
        val end = System.currentTimeMillis() + 120_000
        while ((st.running || st.cases.any { it.status == CertTests.PENDING }) && System.currentTimeMillis() < end) { Thread.sleep(50); st = runner.state(1, CertTests.ECF)!! }
        assertEquals(emptyList(), st.cases.filter { it.status != CertTests.ACCEPTED }.map { "${it.encf}: ${it.status} ${it.message}" })
        // El E32 menor de 250 mil va como resumen; las notas, al final.
        assertEquals(listOf("130000001E310000000001.xml", "130000001E320000000001.xml", "130000001E410000000001.xml", "130000001E430000000001.xml",
            "130000001E450000000001.xml", "130000001E330000000001.xml", "130000001E340000000001.xml"),
            dgii.received.toList())
        assertTrue(st.cases[1].signedE32.contains("<Signature") && st.cases[1].securityCode.length == 6)
        assertNotNull(runner.signedE32Zip(1))
        assertTrue(st.light().cases.all { it.fields.isEmpty() })

        // Un set de otro RNC no se acepta.
        val other = Sheets.writeXlsx(listOf("ECF" to sheet(fixed.map { r -> r.map { (k, v) -> k to (if (k == "RNCEmisor") "131880681" else v) } })))
        assertTrue(runCatching { runner.load(1, "otro.xlsx", other, now) }.exceptionOrNull()?.message.orEmpty().contains("1-31-88068-1"))

        // Aprobaciones comerciales: el negocio es el comprador.
        val ace = listOf(
            listOf("Version" to "1.0", "RNCEmisor" to "131880681", "eNCF" to "E310000000123", "FechaEmision" to "01-12-2026", "MontoTotal" to "1180.00",
                "RNCComprador" to "130000001", "Estado" to "1", "FechaHoraAprobacionComercial" to "02-12-2026 10:00:00"),
            listOf("Version" to "1.0", "RNCEmisor" to "131880681", "eNCF" to "E310000000124", "FechaEmision" to "01-12-2026", "MontoTotal" to "500.00",
                "RNCComprador" to "130000001", "Estado" to "2", "DetalleMotivoRechazo" to "Precio distinto", "FechaHoraAprobacionComercial" to "02-12-2026 10:05:00"),
        )
        val aset = runner.load(1, "Aprobaciones.xlsx", Sheets.writeXlsx(listOf("ACEECF_Generadas" to sheet(ace))), now)
        assertEquals(CertTests.ACECF, aset.kind)
        assertEquals(emptyList(), aset.cases.filter { it.status != CertTests.PENDING }.map { it.message })
        runner.start(1, CertTests.ACECF, "pendientes")
        var a = runner.state(1, CertTests.ACECF)!!
        val end2 = System.currentTimeMillis() + 120_000
        while ((a.running || a.cases.any { it.status == CertTests.PENDING }) && System.currentTimeMillis() < end2) { Thread.sleep(50); a = runner.state(1, CertTests.ACECF)!! }
        assertEquals(2, a.accepted, a.cases.joinToString { "${it.encf}: ${it.status} ${it.message}" })
        assertEquals(2, dgii.approvals.size)
        tenants.close()
    }
}
