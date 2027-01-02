package com.vitrinapos

import com.vitrinapos.fiscal.FiscalCertificate
import com.vitrinapos.fiscal.XmlSigner
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * El lector de certificados de respaldo que lleva la app de Android (Bouncy Castle, para Android 8–11) sigue abriendo
 * los .p12 modernos (AES-256 / PBES2, como los de hoy) y la llave que saca firma facturas que se validan. Si se
 * actualiza Bouncy Castle, esta prueba avisa si algo cambió.
 */
class CertificadoBouncyCastleTest {
    private val pw = "clave-de-prueba"

    private fun p12Moderno(): ByteArray {
        val dir = Files.createTempDirectory("bc").toFile()
        val ks = File(dir, "c.p12")
        val p = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "f", "-keyalg", "RSA",
            "-keysize", "2048", "-dname", "CN=Tienda de Prueba, SERIALNUMBER=00112345678, O=Pruebas, C=DO", "-validity", "365",
            "-storetype", "PKCS12", "-keystore", ks.path, "-storepass", pw, "-keypass", pw,
        ).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { out }
        return ks.readBytes().also { dir.deleteRecursively() }
    }

    @Test fun abreElCertificadoYFirma() {
        val bytes = p12Moderno()
        val bc = BouncyCastleProvider()
        // Directo con Bouncy Castle (el camino de Android viejo, donde el lector del sistema no puede).
        val ks = KeyStore.getInstance("PKCS12", bc).apply { load(ByteArrayInputStream(bytes), pw.toCharArray()) }
        val alias = ks.aliases().toList().first { ks.isKeyEntry(it) }
        val cert = FiscalCertificate(ks.getKey(alias, pw.toCharArray()) as PrivateKey, ks.getCertificate(alias) as X509Certificate)
        assertEquals("Tienda de Prueba", cert.holder)
        assertEquals("00112345678", cert.holderId)
        val firmado = cert.sign("<ECF><Encabezado><Version>1.0</Version></Encabezado></ECF>")
        assertTrue(XmlSigner.verify(firmado.xml), "la factura firmada con la llave de Bouncy Castle no se valida")
        // Por la entrada normal de la app, con Bouncy Castle de respaldo: la misma huella.
        val normal = FiscalCertificate.load(ByteArrayInputStream(bytes), pw.toCharArray(), bc)
        assertEquals(cert.fingerprint, normal.fingerprint)
    }

    @Test fun contrasenaMalaDaElErrorClaro() {
        val bytes = p12Moderno()
        val e = assertFailsWith<IllegalArgumentException> {
            FiscalCertificate.load(ByteArrayInputStream(bytes), "otra".toCharArray(), BouncyCastleProvider())
        }
        assertTrue(e.message!!.contains("contraseña"))
    }
}
