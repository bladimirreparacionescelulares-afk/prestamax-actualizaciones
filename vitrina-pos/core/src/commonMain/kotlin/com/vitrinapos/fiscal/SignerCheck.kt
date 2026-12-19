package com.vitrinapos.fiscal

import java.io.File
import java.security.cert.CertPathBuilder
import java.security.cert.CertStore
import java.security.cert.CertificateFactory
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * Quién firmó un documento que llega de otro contribuyente (receptor electrónico, 2.4b).
 *
 * [XmlSigner.verify] solo comprueba que la firma cuadre con el certificado que trae el mismo XML: cualquiera puede
 * hacerse un certificado. Aquí, además:
 *  - el certificado tiene que estar vigente cuando se firmó;
 *  - no puede ser auto-firmado (uno que no emitió ninguna entidad certificadora);
 *  - tiene que decir el mismo RNC o cédula del documento (en el SERIALNUMBER, el CN, la OU…);
 *  - y, si el servidor tiene la lista de entidades certificadoras autorizadas por la DGII ([Trust]), venir de una de ellas.
 */
object SignerCheck {
    enum class Problem(val text: String) {
        SIGNATURE("la firma no cuadra con el documento"),
        EXPIRED("el certificado estaba vencido (o todavía no era válido) al firmar"),
        SELF_SIGNED("el certificado es auto-firmado: no lo emitió una entidad certificadora"),
        UNTRUSTED("el certificado no viene de una entidad certificadora autorizada"),
        NO_ID("el certificado no dice a qué RNC o cédula pertenece"),
        WRONG_ID("el certificado no es del RNC del documento"),
    }

    /** Resultado: [problem] null = se puede confiar. [ids]: los RNC o cédulas que dice el certificado. */
    data class Result(val problem: Problem?, val ids: Set<String> = emptySet(), val mismatch: Problem? = null) {
        val ok: Boolean get() = problem == null
    }

    private val ZONE: ZoneId = ZoneId.of("America/Santo_Domingo")
    private val DATE_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss")
    private const val DAY_MS = 86_400_000L

    /**
     * Revisa la firma de [signedXml] y a quién pertenece. [expectedId]: el RNC o la cédula que tiene que decir el certificado
     * (el emisor de una e-CF, el comprador de una aprobación comercial); null = basta con que diga alguno (semilla).
     */
    fun check(signedXml: String, expectedId: String?, now: Long, trust: Trust? = null, strictId: Boolean = false): Result {
        if (!XmlSigner.verify(signedXml)) return Result(Problem.SIGNATURE)
        val certs = XmlSigner.certificates(signedXml)
        val cert = certs.firstOrNull() ?: return Result(Problem.SIGNATURE)
        val at = signedAt(signedXml, now)
        if (runCatching { cert.checkValidity(Date(at)) }.isFailure) return Result(Problem.EXPIRED)
        if (selfSigned(cert)) return Result(Problem.SELF_SIGNED)
        if (trust != null && !trust.validates(cert, certs.drop(1), at)) return Result(Problem.UNTRUSTED)
        val ids = ids(cert)
        // Muchos certificados de firma de RD son de la persona que firma (traen su cédula, no el RNC de la empresa):
        // exigir el RNC rechazaría facturas buenas. Sin [strictId] solo se avisa ([mismatch]); la factura recibida igual
        // se confirma con la DGII antes de pasar a cuentas por pagar.
        val problem = when {
            ids.isEmpty() -> Problem.NO_ID
            expectedId != null && TaxId.digits(expectedId) !in ids -> Problem.WRONG_ID
            else -> null
        }
        if (problem != null && strictId) return Result(problem, ids)
        return Result(null, ids, mismatch = problem)
    }

    /** Auto-firmado: el emisor es el mismo titular, o el certificado se valida con su propia llave. */
    fun selfSigned(cert: X509Certificate): Boolean =
        cert.issuerX500Principal == cert.subjectX500Principal || runCatching { cert.verify(cert.publicKey); true }.getOrDefault(false)

    /**
     * Fecha de la firma: la que dice el documento (FechaHoraFirma o FechaHoraAprobacionComercial), si es razonable
     * (de los últimos 30 días y no del futuro); si no, ahora.
     */
    private fun signedAt(xml: String, now: Long): Long {
        val text = Regex("<(FechaHoraFirma|FechaHoraAprobacionComercial)>\\s*([^<]+?)\\s*</").find(xml)?.groupValues?.get(2) ?: return now
        val t = runCatching { LocalDateTime.parse(text, DATE_TIME).atZone(ZONE).toInstant().toEpochMilli() }.getOrNull() ?: return now
        return if (t in now - 30 * DAY_MS..now + 3_600_000L) t else now
    }

    /** RNC (9 dígitos) o cédulas (11) que aparecen en el titular del certificado, sin guiones. */
    fun ids(cert: X509Certificate): Set<String> {
        val dn = cert.subjectX500Principal.getName(
            X500Principal.RFC2253,
            mapOf("2.5.4.5" to "SERIALNUMBER", "2.5.4.97" to "ORGANIZATIONIDENTIFIER", "2.5.4.4" to "SURNAME", "2.5.4.42" to "GIVENNAME"),
        )
        return rdns(dn).filterNot { (k, _) -> k == "C" }.flatMap { (_, v) -> idsIn(decode(v)) }.toSet()
    }

    /** Números de 9 u 11 dígitos de un texto, también escritos con guiones, puntos o espacios (1-01-01063-2, 001-1391820-5). */
    fun idsIn(text: String): Set<String> {
        val out = LinkedHashSet<String>()
        Regex("\\d+").findAll(text).forEach { if (it.value.length == 9 || it.value.length == 11) out += it.value }
        Regex("\\d[\\d\\s.\\-]*\\d").findAll(text).forEach { m ->
            val d = m.value.filter(Char::isDigit)
            if (d.length == 9 || d.length == 11) out += d
        }
        return out
    }

    /** Partes "TIPO=valor" de un nombre RFC 2253 (respeta las comas y signos escapados). */
    private fun rdns(dn: String): List<Pair<String, String>> {
        val parts = mutableListOf<String>()
        val sb = StringBuilder()
        var esc = false
        var quoted = false
        for (ch in dn) {
            when {
                esc -> { sb.append(ch); esc = false }
                ch == '\\' -> esc = true
                ch == '"' -> quoted = !quoted
                !quoted && (ch == ',' || ch == '+') -> { parts += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) parts += sb.toString()
        return parts.mapNotNull { p ->
            val i = p.indexOf('=')
            if (i <= 0) null else p.substring(0, i).trim().uppercase() to p.substring(i + 1).trim()
        }
    }

    /** Un valor en hexadecimal ("#0c09…", tipos que el sistema no conoce) se lee como texto. */
    private fun decode(v: String): String {
        if (!v.startsWith("#")) return v
        return runCatching {
            val b = v.substring(1).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            var i = 1
            var len = b[i++].toInt() and 0xff
            if (len and 0x80 != 0) { val n = len and 0x7f; len = 0; repeat(n) { len = (len shl 8) or (b[i++].toInt() and 0xff) } }
            val body = b.copyOfRange(i, i + len)
            if ((b[0].toInt() and 0xff) == 0x1e) String(body, Charsets.UTF_16BE) else String(body, Charsets.UTF_8)
        }.getOrDefault("")
    }

    /**
     * Entidades certificadoras autorizadas por la DGII (raíces y, si hacen falta, intermedias). Opcional: si el servidor
     * tiene la carpeta configurada, la cadena del certificado se valida contra ellas (sin consultar revocación).
     */
    class Trust(val anchors: Set<TrustAnchor>, val intermediates: List<X509Certificate> = emptyList()) {
        fun validates(cert: X509Certificate, chain: List<X509Certificate>, at: Long): Boolean = runCatching {
            val params = PKIXBuilderParameters(anchors, X509CertSelector().apply { certificate = cert }).apply {
                isRevocationEnabled = false
                date = Date(at)
                addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(listOf(cert) + chain + intermediates)))
            }
            CertPathBuilder.getInstance("PKIX").build(params)
            true
        }.getOrDefault(false)

        companion object {
            /**
             * Lee los certificados (.pem, .crt, .cer o .der) de una carpeta: los auto-firmados son raíces y los demás, intermedios.
             * Devuelve null si no hay ninguna raíz.
             */
            fun fromDir(dir: File): Trust? {
                val cf = CertificateFactory.getInstance("X.509")
                val all = dir.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in setOf("pem", "crt", "cer", "der") }.sortedBy { it.name }
                    .flatMap { f -> runCatching { f.inputStream().use { cf.generateCertificates(it).filterIsInstance<X509Certificate>() } }.getOrDefault(emptyList()) }
                val (roots, others) = all.partition { selfSigned(it) }
                if (roots.isEmpty()) return null
                return Trust(roots.map { TrustAnchor(it, null) }.toSet(), others)
            }
        }
    }
}
