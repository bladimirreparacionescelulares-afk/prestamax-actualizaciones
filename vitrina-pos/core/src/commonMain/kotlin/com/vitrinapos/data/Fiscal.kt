package com.vitrinapos.data

import com.vitrinapos.db.EcfDoc
import com.vitrinapos.db.FiscalSequence
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import com.vitrinapos.fiscal.DgiiClient
import com.vitrinapos.fiscal.DgiiEnv
import com.vitrinapos.fiscal.DgiiException
import com.vitrinapos.fiscal.DgiiStatus
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfBuyer
import com.vitrinapos.fiscal.EcfDraft
import com.vitrinapos.fiscal.EcfEmitter
import com.vitrinapos.fiscal.EcfIssued
import com.vitrinapos.fiscal.EcfLine
import com.vitrinapos.fiscal.EcfPay
import com.vitrinapos.fiscal.EcfPayment
import com.vitrinapos.fiscal.EcfReference
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.fiscal.FiscalCertificate
import com.vitrinapos.fiscal.TaxId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.util.Base64

/** Comprobante que pide el cliente al cobrar. */
@Serializable
data class FiscalChoice(val type: Int = 32, val rnc: String = "", val name: String = "")

/** Estados de un e-CF dentro de la app. */
object EcfStatus {
    const val SIGNED = "SIGNED"          // firmado, falta enviarlo a la DGII
    const val SENT = "SENT"              // enviado, esperando resultado
    const val ACCEPTED = "ACCEPTED"
    const val CONDITIONAL = "CONDITIONAL"
    const val REJECTED = "REJECTED"
    const val ERROR = "ERROR"            // la DGII no lo recibió y hay que revisarlo
    /** La DGII no dio un estado definitivo en 72 horas: se dejó de consultar y hay que revisarlo (2.7b). */
    const val REVIEW = "REVIEW"

    fun label(s: String) = when (s) {
        SIGNED -> "Por enviar"; SENT -> "En proceso"; ACCEPTED -> "Aceptado"; CONDITIONAL -> "Aceptado condicional"
        REJECTED -> "Rechazado"; ERROR -> "Con error"; REVIEW -> "Por revisar"; else -> s
    }
    fun isFinal(s: String) = s == ACCEPTED || s == CONDITIONAL || s == REJECTED
}

class FiscalException(message: String) : IllegalStateException(message)

/** Resumen del certificado guardado en la nube (2.4), como lo ven los equipos. Va en la configuración compartida. */
data class CloudCert(
    val holder: String, val holderId: String, val issuer: String, val notBefore: Long, val notAfter: Long,
    val fingerprint: String, val by: String, val at: Long,
) {
    fun format() = listOf(holder, holderId, issuer, notBefore, notAfter, fingerprint, by, at).joinToString("|") { it.toString().replace("|", "/") }

    companion object {
        fun of(c: FiscalCertificate, by: String, at: Long) = CloudCert(c.holder, c.holderId, c.issuer, c.notBefore, c.notAfter, c.fingerprint, by, at)
        fun parse(s: String): CloudCert? {
            val p = s.split('|')
            if (p.size < 8) return null
            return runCatching { CloudCert(p[0], p[1], p[2], p[3].toLong(), p[4].toLong(), p[5], p[6], p[7].toLong()) }.getOrNull()
        }
    }
}

/** Equipo que guarda una copia del certificado de la nube para firmar sin internet. */
data class CertCopy(val deviceId: String, val name: String, val at: Long) {
    companion object {
        private fun clean(v: String) = v.replace("|", "/").replace(";", ",")
        fun parse(s: String): List<CertCopy> = s.split(';').mapNotNull { e ->
            val p = e.split('|')
            if (p.size < 3) null else p[2].toLongOrNull()?.let { CertCopy(p[0], p[1], it) }
        }
        fun format(list: List<CertCopy>) = list.joinToString(";") { "${clean(it.deviceId)}|${clean(it.name)}|${it.at}" }
    }
}

/** Pasos del trámite que el negocio va marcando como hechos. */
object FiscalSteps {
    const val CERT_BOUGHT = "cert"
    const val OFV_ACCESS = "ofv"
    const val SIGNER_ROLE = "firmante"
    const val REQUEST_SENT = "solicitud"
    const val TESTS_DONE = "pruebas"
    const val SWORN = "declaracion"
    const val AUTHORIZED = "autorizado"
    fun parse(s: String) = s.split(',').filter { it.isNotBlank() }.toSet()
    fun format(set: Set<String>) = set.sorted().joinToString(",")
}

/**
 * Facturación electrónica: certificado de este equipo, números e-NCF, emisión y firma de e-CF,
 * y envío a la DGII (solo en el equipo principal o en un equipo que trabaja solo).
 */
class Fiscal(private val repo: Repository) {
    private val db get() = repo.db
    // Se lee de la base (no del flujo de la pantalla): tras recibir cambios de la nube, el flujo se pone al día un instante después.
    private val settings get() = repo.currentSettings()

    // ---------------- Certificado ----------------

    private var cached: FiscalCertificate? = null
    private val _certInfo = MutableStateFlow<FiscalCertificate?>(null)
    /** Certificado cargado en este equipo (o null). */
    val certificate: StateFlow<FiscalCertificate?> = _certInfo

    init { runCatching { loadStored() } }

    private fun loadStored() {
        val enc = repo.metaGet(CERT_KEY)?.takeIf { it.isNotBlank() } ?: return
        val raw = repo.platform.unprotect(Base64.getDecoder().decode(enc))
        val split = raw.indexOf(0)
        val pw = String(raw, 0, split, Charsets.UTF_8).toCharArray()
        val p12 = raw.copyOfRange(split + 1, raw.size)
        cached = FiscalCertificate.load(ByteArrayInputStream(p12), pw, repo.platform.extraKeyStoreProvider)
        _certInfo.value = cached
    }

    /** Abre el .p12, lo prueba firmando y lo guarda cifrado en este equipo. */
    fun installCertificate(p12: ByteArray, password: CharArray): FiscalCertificate {
        val cert = FiscalCertificate.load(ByteArrayInputStream(p12), password, repo.platform.extraKeyStoreProvider)
        val test = cert.sign("<?xml version=\"1.0\" encoding=\"utf-8\"?><Prueba><Valor>Vitrina POS</Valor></Prueba>")
        if (!com.vitrinapos.fiscal.XmlSigner.verify(test.xml)) throw FiscalException("El certificado no pudo firmar un documento de prueba.")
        val raw = String(password).toByteArray(Charsets.UTF_8) + byteArrayOf(0) + p12
        repo.metaPut(CERT_KEY, Base64.getEncoder().encodeToString(repo.platform.protect(raw)))
        cached = cert
        _certInfo.value = cert
        return cert
    }

    /** Certificado en claro para mandarlo por el canal cifrado de la red a una caja autorizada. */
    fun certificateForDevices(): ByteArray? = repo.metaGet(CERT_KEY)?.takeIf { it.isNotBlank() }?.let {
        runCatching { repo.platform.unprotect(Base64.getDecoder().decode(it)) }.getOrNull()
    }

    fun installShared(raw: ByteArray) {
        val split = raw.indexOf(0)
        installCertificate(raw.copyOfRange(split + 1, raw.size), String(raw, 0, split, Charsets.UTF_8).toCharArray())
    }

    fun removeCertificate() {
        repo.metaPut(CERT_KEY, "")
        cached = null
        _certInfo.value = null
    }

    private fun cert(): FiscalCertificate = cached ?: throw FiscalException(
        if (cloudMode) NO_COPY else "Este equipo no tiene el certificado digital. Agrégalo en Configuración → Facturación electrónica.",
    )

    // ---------------- En la nube (2.4) ----------------

    /** El negocio trabaja con la nube: la nube firma y envía; este equipo solo firma sin internet si tiene copia. */
    val cloudMode: Boolean get() = repo.role == NetRole.CLOUD
    /** Certificado guardado en la nube (o null). */
    val cloudCert: CloudCert? get() = CloudCert.parse(settings.fiscalCloudCert)
    /** Equipos con copia del certificado de la nube. */
    val certCopies: List<CertCopy> get() = CertCopy.parse(settings.fiscalCertCopies)
    /** Pide a la nube la copia del certificado (la pone la app al conectarse a la nube). */
    var copyFetcher: (suspend () -> ByteArray)? = null

    /**
     * Mantiene la copia de este equipo igual que en la nube: la trae si el administrador permite firmar sin internet
     * (o si cambió el certificado) y la borra si ya no lo permite o si quitaron el certificado de la nube.
     */
    suspend fun syncCloudCopy() {
        val cc = cloudCert
        if (cc == null || !settings.fiscalCertOnClients) {
            if (cached != null) removeCertificate()
            return
        }
        val listed = certCopies.any { it.deviceId == repo.deviceId }
        if (cached?.fingerprint == cc.fingerprint && listed) return
        val fetch = copyFetcher ?: return
        installShared(fetch())
    }

    fun sign(xml: String) = cert().sign(xml)

    // ---------------- Datos del emisor ----------------

    fun emitter(s: AppSettings = settings) = EcfEmitter(
        rnc = TaxId.digits(s.fiscalRnc), name = s.fiscalName.ifBlank { s.businessName },
        tradeName = s.fiscalTradeName.ifBlank { s.businessName.takeIf { it != s.fiscalName } ?: "" },
        address = s.fiscalAddress.ifBlank { s.address }, phone = s.fiscalPhone.ifBlank { s.phone }, email = s.fiscalEmail,
    )

    /** Lo que falta para poder facturar (vacío = listo). */
    fun missing(s: AppSettings = settings): List<String> = buildList {
        val e = emitter(s)
        if (!TaxId.check(e.rnc).valid && !(s.fiscalKind == "FISICA" && e.rnc.length == 11)) add("RNC o cédula del negocio")
        if (e.name.isBlank()) add("Razón social o nombre")
        if (e.address.isBlank()) add("Dirección")
        if (cloudMode) { if (cloudCert == null) add("Certificado digital en la nube") }
        else if (cached == null) add("Certificado digital en este equipo")
        if (s.taxRate != 18.0 && s.taxRate != 16.0 && s.taxRate != 0.0) add("La tasa de ITBIS debe ser 18 %, 16 % o 0 %")
    }

    val active: Boolean get() = settings.fiscalEnabled
    val env: DgiiEnv get() = DgiiEnv.of(settings.fiscalEnv)

    // ---------------- Números e-NCF ----------------

    private fun usedKey(blockId: Long) = "ecf.used.$blockId"

    /** Siguiente número del bloque de este equipo (dentro de una transacción). Pide bloque nuevo si este equipo es el principal. */
    fun takeNumber(type: EcfType, now: Long): Pair<String, Long?> {
        val dev = repo.deviceId
        repeat(2) {
            for (b in db.fiscalQueries.blocksFor(dev, type.code.toLong()).executeAsList()) {
                if (b.expiresAt != null && b.expiresAt < now) continue
                val local = repo.metaGet(usedKey(b.id))?.toLongOrNull() ?: (b.fromNo - 1)
                val used = maxOf(local, usedInDocs(type, b))
                if (used < b.toNo) {
                    repo.metaPut(usedKey(b.id), (used + 1).toString())
                    return Ecf.encf(type, used + 1) to b.expiresAt
                }
            }
            if (cloudMode) throw FiscalException("Este equipo no tiene números e-NCF ${type.prefix} libres para facturar sin internet. Conéctalo a internet para recibir más.")
            if (repo.remote != null) throw FiscalException("Esta caja no tiene números e-NCF ${type.prefix} libres. Conéctala al equipo principal para recibir más.")
            reserveLocal(type.code, dev, settings.fiscalBlockSize.coerceIn(10, 1000), now)
                ?: throw FiscalException("No quedan números e-NCF ${type.prefix} autorizados. Registra un rango nuevo de la DGII en Facturación electrónica → Secuencias.")
        }
        throw FiscalException("No se pudo tomar un número e-NCF")
    }

    private fun usedInDocs(type: EcfType, b: FiscalSequence): Long {
        // Los e-CF que ya están en la base cuentan como usados aunque el contador local se haya perdido.
        // Por rango de e-NCF (usa el índice: no recorre todos los comprobantes en cada venta).
        val max = db.fiscalQueries.maxUsedBetween(Ecf.encf(type, b.fromNo), Ecf.encf(type, b.toNo)).executeAsOneOrNull()?.max
        return max?.drop(type.prefix.length)?.toLongOrNull() ?: (b.fromNo - 1)
    }

    /** Reserva un bloque del rango autorizado (solo en el principal). Devuelve el id del bloque. */
    fun reserveLocal(type: Int, deviceId: String, size: Int, now: Long): Long? {
        for (range in db.fiscalQueries.ranges().executeAsList().filter { it.type == type.toLong() }) {
            if (range.expiresAt != null && range.expiresAt < now) continue
            val next = (db.fiscalQueries.blocksOfRange(range.id).executeAsList().maxOfOrNull { it.toNo } ?: (range.fromNo - 1)) + 1
            if (next > range.toNo) continue
            val to = minOf(range.toNo, next + size - 1)
            db.fiscalQueries.insertSequence(type.toLong(), next, to, range.expiresAt, deviceId, range.id, now)
            return db.fiscalQueries.lastSequenceId().executeAsOne()
        }
        return null
    }

    /** Números libres de este equipo para un tipo. */
    fun freeNumbers(type: EcfType, now: Long = Time.now()): Long =
        db.fiscalQueries.blocksFor(repo.deviceId, type.code.toLong()).executeAsList()
            .filter { it.expiresAt == null || it.expiresAt >= now }
            .sumOf { b -> b.toNo - maxOf(repo.metaGet(usedKey(b.id))?.toLongOrNull() ?: (b.fromNo - 1), usedInDocs(type, b)) }

    // ---------------- Emisión ----------------

    private fun lineOf(l: CartLine) = EcfLine(l.name, l.code, l.qty, l.price, l.taxable, service = l.service || l.productId == null)

    private fun buyerFor(choice: FiscalChoice?, clientId: Long?): EcfBuyer {
        val c = clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull() }
        val rnc = TaxId.digits(choice?.rnc?.ifBlank { null } ?: c?.docId ?: "")
        val name = choice?.name?.ifBlank { null } ?: c?.name ?: ""
        return if (rnc.length == 9 || rnc.length == 11) EcfBuyer(rnc, name) else EcfBuyer()
    }

    /** Arma y firma el e-CF de una venta (dentro de la transacción de la venta). */
    fun issueForSale(op: Op.RecordSale, total: Long, now: Long): EcfIssued {
        // En la nube, este equipo solo firma (sin internet) si guarda una copia del certificado.
        if (cloudMode && cached == null) throw FiscalException(NO_COPY)
        val s = settings
        val type = EcfType.of(op.fiscal?.type ?: 32)
        val buyer = buyerFor(op.fiscal, op.clientId)
        if ((type == EcfType.CREDITO_FISCAL || type == EcfType.GUBERNAMENTAL) && buyer.rnc.isEmpty())
            throw FiscalException("Para ${type.short.lowercase()} hace falta el RNC del cliente.")
        val (encf, expires) = takeNumber(type, now)
        val draft = EcfDraft(
            type = type, encf = encf, emitter = emitter(s), buyer = buyer,
            lines = Ecf.spreadDiscount(op.lines.map(::lineOf), op.discount), pricesIncludeTax = s.pricesIncludeTax, taxRate = s.taxRate,
            issuedAt = now, sequenceExpires = expires, payments = listOf(EcfPayment(EcfPay.fromMethod(op.paymentMethod), total)),
        )
        return issue(draft, now)
    }

    /** Nota de crédito E34 que anula una venta ya facturada. */
    /** Nota de crédito E34. [code] 1 = anula la venta completa; 3 = corrige montos (devolución parcial). */
    fun issueCreditNote(sale: Sale, items: List<SaleItem>, original: EcfDoc, reason: String, now: Long, discount: Long = sale.discount, code: Int = 1): EcfIssued {
        val s = settings
        val (encf, _) = takeNumber(EcfType.NOTA_CREDITO, now)
        val lines = items.map { item ->
            val isService = item.productId == null || item.productId.let { db.productQueries.selectById(it).executeAsOneOrNull()?.isService == 1L }
            EcfLine(item.name, item.code, item.qty, item.price, item.taxable == 1L, service = isService)
        }
        val draft = EcfDraft(
            type = EcfType.NOTA_CREDITO, encf = encf, emitter = emitter(s), buyer = EcfBuyer(original.buyerRnc, original.buyerName),
            lines = Ecf.spreadDiscount(lines, discount), pricesIncludeTax = sale.taxIncluded == 1L, taxRate = s.taxRate,
            issuedAt = now, reference = EcfReference(original.encf, original.signedAt, code, reason.ifBlank { if (code == 1) "Anulación de la venta" else "Devolución" }),
        )
        return issue(draft, now)
    }

    private fun issue(draft: EcfDraft, now: Long): EcfIssued {
        val signed = sign(Ecf.xml(draft, now))
        val t = Ecf.totals(draft)
        return EcfIssued(
            type = draft.type.code, encf = draft.encf, xml = signed.xml, securityCode = signed.securityCode, signedAt = now,
            total = t.total, buyerRnc = draft.buyer.rnc, buyerName = draft.buyer.name, reference = draft.reference?.encf ?: "",
        ).also { lastDraft = draft }
    }

    /** Último borrador emitido (para armar el resumen RFCE al guardar). */
    private var lastDraft: EcfDraft? = null

    /** Guarda el e-CF emitido (dentro de la transacción). */
    fun store(e: EcfIssued, saleId: Long?, deviceId: String, now: Long) {
        val summary = if (e.type == 32 && e.total < Ecf.RFCE_LIMIT) {
            lastDraft?.takeIf { it.encf == e.encf }?.let { Ecf.rfce(it, e.securityCode) } ?: rfceFromXml(e)
        } else ""
        db.fiscalQueries.insertDoc(
            saleId, e.type.toLong(), e.encf, EcfStatus.SIGNED, e.xml, summary, e.securityCode, e.signedAt, e.total,
            e.buyerRnc, e.buyerName, e.reference, deviceId, settings.fiscalEnv, now, now,
        )
    }

    /** Resumen RFCE a partir del e-CF firmado (cuando lo firmó otra caja). */
    fun rfceFromXml(e: EcfIssued): String {
        val doc = com.vitrinapos.fiscal.XmlSigner.parse(e.xml)
        fun v(tag: String) = doc.getElementsByTagName(tag).item(0)?.textContent ?: ""
        fun cents(tag: String) = v(tag).takeIf { it.isNotBlank() }?.let { java.math.BigDecimal(it).movePointRight(2).toLong() } ?: 0L
        val pays = (0 until doc.getElementsByTagName("FormaDePago").length).map { i ->
            val n = doc.getElementsByTagName("FormaDePago").item(i) as org.w3c.dom.Element
            EcfPayment(n.getElementsByTagName("FormaPago").item(0).textContent.toInt(), java.math.BigDecimal(n.getElementsByTagName("MontoPago").item(0).textContent).movePointRight(2).toLong())
        }
        val taxedBase = cents("MontoGravadoTotal")
        val itbis = cents("TotalITBIS")
        val exempt = cents("MontoExento")
        // Se reconstruyen líneas equivalentes para obtener los mismos totales.
        val lines = buildList {
            if (taxedBase > 0) add(EcfLine("Gravado", "", 1.0, taxedBase + itbis, true))
            if (exempt > 0) add(EcfLine("Exento", "", 1.0, exempt, false))
        }
        val draft = EcfDraft(
            EcfType.CONSUMO, e.encf, EcfEmitter(v("RNCEmisor"), v("RazonSocialEmisor"), address = "-"), EcfBuyer(e.buyerRnc, e.buyerName),
            lines, pricesIncludeTax = true, taxRate = settings.taxRate, issuedAt = e.signedAt, payments = pays,
        )
        return Ecf.rfce(draft, e.securityCode)
    }

    // ---------------- Envío a la DGII ----------------

    private val _sending = MutableStateFlow("")
    /** Último aviso del envío (para la pantalla de comprobantes). */
    val sendingNote: StateFlow<String> = _sending
    private var worker: Job? = null
    /** Transporte hacia la DGII (las pruebas lo reemplazan). */
    var http: DgiiClient.Http = DgiiClient.Http.Default
    private var client: DgiiClient? = null
    private var clientEnv: DgiiEnv? = null

    private fun dgii(): DgiiClient {
        val e = env
        val c = client
        if (c != null && clientEnv == e) return c
        return DgiiClient(e, { xml -> sign(xml).xml }, http).also { client = it; clientEnv = e }
    }

    /** Prueba de conexión: pide un token a la DGII con el certificado de este equipo. */
    fun testConnection(): String { client = null; dgii().token(); return "La DGII (${env.title}) aceptó el certificado." }

    /** Un solo envío a la vez: el automático y el botón "Enviar ahora" nunca mandan el mismo comprobante dos veces (2.7b). */
    private val sendLock = java.util.concurrent.locks.ReentrantLock()
    /** Vueltas seguidas sin conexión con la DGII: el envío automático espera cada vez más (no insiste a ráfagas). */
    @Volatile private var failStreak = 0

    /**
     * Envía lo pendiente una vez. Devuelve cuántos documentos cambiaron.
     * Sigue los "Estándares de comportamiento esperado" de la DGII: nunca reenviar tras un corte sin verificar,
     * consultas de "En proceso" cada vez más espaciadas y con límite, y un error en un comprobante no detiene a los demás.
     */
    fun sendPending(now: Long = Time.now()): Int {
        // En la nube envía solo la nube; la copia de un equipo es para firmar sin internet, no para enviar.
        if (cached == null || cloudMode) return 0
        if (!sendLock.tryLock(2, java.util.concurrent.TimeUnit.MINUTES)) return 0
        try {
            var changed = 0
            var offline = false
            for (d in db.fiscalQueries.pendingDocs().executeAsList()) {
                if (!due(d, now)) continue
                try {
                    changed += if (d.status == EcfStatus.SIGNED) sendOne(d, now) else checkOne(d, now)
                } catch (e: DgiiException) {
                    _sending.value = e.message ?: "Sin conexión con la DGII"
                    if (!e.retry && d.status == EcfStatus.SIGNED) { update(d, EcfStatus.ERROR, d.trackId, e.message ?: "Error", now, tries = 1); changed++ }
                    else update(d, d.status, d.trackId, e.message ?: "", now, tries = 1)
                    // Sin conexión o la DGII caída: se deja para la próxima vuelta (con más espera). Si la DGII sí respondió
                    // (pero algo raro de este comprobante), se sigue con los demás.
                    if (e.retry && e.http !in 200..299) { offline = true; break }
                } catch (e: Exception) {
                    // Algo inesperado con este comprobante: se anota y se sigue con los demás.
                    val giveUp = d.status == EcfStatus.SIGNED && d.attempts + 1 >= MAX_UNEXPECTED
                    update(d, if (giveUp) EcfStatus.ERROR else d.status, d.trackId, "Error inesperado: ${e.message ?: e.javaClass.simpleName}", now, tries = 1)
                    changed++
                }
            }
            if (!offline) {
                changed += sendAnswers(now)
                changed += sendDeliveries(now)
            }
            failStreak = if (offline) failStreak + 1 else 0
            if (changed > 0 && !offline) _sending.value = ""
            return changed
        } finally {
            sendLock.unlock()
        }
    }

    /**
     * ¿Le toca a este comprobante? Por enviar: enseguida (o con espera corta si ya falló). En proceso: consultas cada vez
     * más espaciadas (15 s, 30 s, 1, 2, 5, 10, 30 min, 1, 2, 4, 6 h). A las 72 h sin estado definitivo pasa a "Por revisar".
     */
    private fun due(d: EcfDoc, now: Long): Boolean {
        if (d.status == EcfStatus.SIGNED) return d.attempts == 0L || now - d.updatedAt >= minOf(d.attempts * 30_000L, 600_000L)
        val since = d.sentAt ?: d.signedAt
        if (now - since > REVIEW_AFTER_MS) {
            update(d, EcfStatus.REVIEW, d.trackId, "La DGII no dio un estado definitivo en 72 horas. Se dejó de consultar: revísalo y toca Reintentar.", now, tries = 0)
            return false
        }
        val i = d.attempts.toInt().coerceIn(0, CHECK_DELAYS.lastIndex)
        return now - d.updatedAt >= CHECK_DELAYS[i]
    }

    // ---------------- Receptor electrónico (2.4b) ----------------    // ---------------- Receptor electrónico (2.4b) ----------------

    /**
     * Guarda una e-CF que llegó de un suplidor (en la nube, al recibirla). Devuelve null si ya estaba (envío duplicado).
     */
    fun storeReceived(r: com.vitrinapos.fiscal.Receptor.Received, xml: String, now: Long): Long? = synchronized(repo.writeLock) {
        if (db.ecfReceivedQueries.byKey(r.issuerRnc, r.encf).executeAsOneOrNull() != null) return null
        val id = db.transactionWithResult {
            db.ecfReceivedQueries.insert(r.issuerRnc, r.issuerName, r.encf, r.type.toLong(), r.issuedOn, r.subtotal, r.tax, r.total, xml, now)
            db.ecfReceivedQueries.lastId().executeAsOne()
        }
        id.also { repo.driver.notifyListeners("ecfReceived") }
    }

    /** Respuesta comercial de un cliente a una factura que emitió este negocio. Devuelve false si no es una factura de aquí. */
    fun recordBuyerApproval(a: com.vitrinapos.fiscal.Receptor.Approval, now: Long): Boolean = synchronized(repo.writeLock) {
        if (a.issuerRnc != emitter().rnc) return false
        db.fiscalQueries.docByEncf(a.encf).executeAsOneOrNull() ?: return false
        db.fiscalQueries.setBuyerApproval(if (a.approved) "APPROVED" else "REJECTED", a.reason.take(250), now, a.encf)
        repo.driver.notifyListeners("ecfDoc")
        true
    }

    /** Aprueba o rechaza una factura recibida (dentro de la operación): se arma y se firma la aprobación comercial. */
    fun answerReceived(op: Op.AnswerReceivedEcf, now: Long) {
        val r = db.ecfReceivedQueries.byId(op.id).executeAsOneOrNull() ?: throw FiscalException("Esa factura recibida no existe")
        if (r.status != "PENDING") throw FiscalException("Ya respondiste esta factura (${if (r.status == "APPROVED") "aprobada" else "rechazada"}).")
        if (!op.approve && op.reason.isBlank()) throw FiscalException("Escribe el motivo del rechazo")
        val info = com.vitrinapos.fiscal.Receptor.readEcf(r.xml) ?: throw FiscalException("No se pudo leer la factura recibida")
        val xml = com.vitrinapos.fiscal.Receptor.acecf(r.issuerRnc, r.encf, r.issuedOn, info.totalText, emitter().rnc, op.approve, op.reason, now)
        val signed = sign(xml).xml
        db.ecfReceivedQueries.answer(if (op.approve) "APPROVED" else "REJECTED", op.reason.take(250), now, op.user, signed, r.id)
    }

    /** Envía las respuestas comerciales pendientes: copia a la DGII y, si se puede, al suplidor. */
    private fun sendAnswers(now: Long): Int {
        var changed = 0
        val buyer = emitter().rnc
        for (r in db.ecfReceivedQueries.pendingAnswers().executeAsList()) {
            val file = com.vitrinapos.fiscal.Receptor.fileName(buyer, r.encf)
            try {
                dgii().sendApproval(file, r.answerXml)
            } catch (e: DgiiException) {
                setAnswer(r.id, if (e.retry && r.answerAttempts < 20) "PENDING" else "ERROR", "DGII: ${e.message}")
                if (e.retry) break else continue
            }
            // La DGII ya la tiene. Al suplidor se le entrega en su servicio publicado (si está en el directorio).
            val note = runCatching {
                val dir = dgii().directory(r.issuerRnc) ?: return@runCatching "El suplidor no está en el directorio de la DGII"
                dgii().deliverApproval(dir, file, r.answerXml)
                ""
            }.getOrElse { "No se pudo entregar al suplidor: ${it.message}" }
            setAnswer(r.id, "SENT", note)
            changed++
        }
        return changed
    }

    // ---------------- Entrega al cliente (2.4c) ----------------

    /** Directorio de la DGII por RNC (un día en memoria): null = no es emisor electrónico. */
    private val directoryCache = object : LinkedHashMap<String, Pair<DgiiClient.Directory?, Long>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<DgiiClient.Directory?, Long>>?) = size > 500
    }

    private fun directoryOf(rnc: String, now: Long): DgiiClient.Directory? {
        synchronized(directoryCache) { directoryCache[rnc] }?.let { (d, at) -> if (now - at < 86_400_000L) return d }
        return dgii().directory(rnc).also { synchronized(directoryCache) { directoryCache[rnc] = it to now } }
    }

    /**
     * Entrega las e-CF con RNC ya aceptadas por la DGII al receptor electrónico del cliente y guarda su acuse de recibo.
     * Si el cliente no está en el directorio, se anota que no es emisor electrónico (se le entrega el ticket o el PDF).
     */
    private fun sendDeliveries(now: Long): Int {
        var changed = 0
        val rnc = emitter().rnc
        for (d in db.fiscalQueries.toDeliver().executeAsList()) {
            val dir = try { directoryOf(d.buyerRnc, now) } catch (e: DgiiException) { break }
            if (dir == null || dir.reception.isBlank()) {
                setDelivery(d.id, "NOT_ELECTRONIC", "", now, "", 0); changed++; continue
            }
            try {
                val ack = dgii().deliverEcf(dir, Ecf.fileName(rnc, d.encf), d.xml)
                val (estado, motivo) = com.vitrinapos.fiscal.Receptor.readAck(ack) ?: (null to null)
                when {
                    estado == com.vitrinapos.fiscal.Receptor.RECEIVED ->
                        setDelivery(d.id, "DELIVERED", if (com.vitrinapos.fiscal.XmlSigner.verify(ack)) "" else "El acuse no trae una firma válida", now, ack, 1)
                    // Ya la tenía (por ejemplo, un reintento después de que se cortara la respuesta).
                    estado == com.vitrinapos.fiscal.Receptor.NOT_RECEIVED && motivo == com.vitrinapos.fiscal.Receptor.DUPLICATE ->
                        setDelivery(d.id, "DELIVERED", "El cliente ya la tenía", now, ack, 1)
                    estado == com.vitrinapos.fiscal.Receptor.NOT_RECEIVED ->
                        setDelivery(d.id, "NOT_RECEIVED", "El cliente no la recibió: " + com.vitrinapos.fiscal.Receptor.reasonText(motivo), now, ack, 1)
                    else -> setDelivery(d.id, "ERROR", "El cliente respondió algo que no es un acuse de recibo", now, "", 1)
                }
                changed++
            } catch (e: DgiiException) {
                val last = !e.retry || d.deliveryAttempts >= MAX_DELIVERY_ATTEMPTS - 1
                setDelivery(d.id, if (last) "ERROR" else "PENDING", "No se pudo entregar: ${e.message}", now, "", 1)
                changed++
            }
        }
        return changed
    }

    private fun setDelivery(id: Long, state: String, note: String, at: Long, ack: String, attempt: Long) {
        synchronized(repo.writeLock) { db.fiscalQueries.setDelivery(state, note.take(300), at, ack, attempt, id) }
        repo.driver.notifyListeners("ecfDoc")
    }

    /** Vuelve a intentar la entrega al cliente (botón "Reintentar"). */
    fun retryDelivery(id: Long) {
        synchronized(repo.writeLock) { db.fiscalQueries.retryDelivery(id) }
        repo.driver.notifyListeners("ecfDoc")
    }

    private fun setAnswer(id: Long, state: String, note: String) {
        synchronized(repo.writeLock) { db.ecfReceivedQueries.setAnswerState(state, note.take(300), id) }
        repo.driver.notifyListeners("ecfReceived")
    }

    /** Envía un comprobante firmado. Si un envío anterior se cortó, primero pregunta a la DGII si ya lo tiene. Devuelve 1. */
    private fun sendOne(d: EcfDoc, now: Long): Int {
        val rnc = emitter().rnc
        if (d.attempts > 0 && alreadyAtDgii(d, rnc, now)) return 1
        if (d.summaryXml.isNotBlank()) {
            val r = dgii().sendRfce(Ecf.fileName(rnc, d.encf), sign(d.summaryXml).xml)
            update(d, statusOf(r.status), "", rfceNote(r), now, sent = true)
        } else {
            val r = try {
                dgii().sendEcf(Ecf.fileName(rnc, d.encf), d.xml)
            } catch (e: DgiiException) {
                // "Ya existe": lo recibió un envío anterior. Se toma su TrackId en vez de dejarlo con error.
                if (!e.retry && looksDuplicate(e.message) && alreadyAtDgii(d, rnc, now)) return 1
                throw e
            }
            update(d, EcfStatus.SENT, r.trackId, r.message, now, sent = true)
        }
        return 1
    }

    /** ¿La DGII ya tiene este comprobante? Si lo tiene, se adopta su estado (y su TrackId) y devuelve true. */
    private fun alreadyAtDgii(d: EcfDoc, rnc: String, now: Long): Boolean {
        if (d.summaryXml.isNotBlank()) {
            val r = dgii().rfceStatus(rnc, d.encf, d.securityCode)
            if (r.status == DgiiStatus.NOT_FOUND) return false
            update(d, statusOf(r.status), "", "Ya estaba en la DGII. " + rfceNote(r), now, sent = true)
            return true
        }
        val found = dgii().trackIds(rnc, d.encf)
        if (found.isEmpty()) return false
        val best = found.firstOrNull { it.status == DgiiStatus.ACCEPTED || it.status == DgiiStatus.CONDITIONAL } ?: found.last()
        update(d, statusOf(best.status), best.trackId, "Ya estaba en la DGII (${best.message.ifBlank { "en proceso" }})", now, sent = true)
        return true
    }

    private fun looksDuplicate(msg: String?): Boolean {
        val m = (msg ?: "").lowercase()
        return listOf("existe", "duplicad", "utilizad", "ya fue", "ya se", "repetid").any { it in m }
    }

    /** Si la DGII rechazó un resumen pero dice que el número no se consumió, se anota (se podrá volver a usar). */
    private fun rfceNote(r: com.vitrinapos.fiscal.DgiiResult) =
        r.message + if (r.status == DgiiStatus.REJECTED && !r.sequenceUsed) " · La DGII indica que el número no se consumió." else ""

    private fun checkOne(d: EcfDoc, now: Long): Int {
        if (d.trackId.isBlank()) return 0
        val r = dgii().status(d.trackId)
        update(d, statusOf(r.status), d.trackId, r.message, now, tries = 1)
        return if (r.status == DgiiStatus.IN_PROCESS) 0 else 1
    }

    private fun statusOf(s: DgiiStatus) = when (s) {
        DgiiStatus.ACCEPTED -> EcfStatus.ACCEPTED
        DgiiStatus.CONDITIONAL -> EcfStatus.CONDITIONAL
        DgiiStatus.REJECTED -> EcfStatus.REJECTED
        else -> EcfStatus.SENT
    }

    /** Anota el estado. [tries] suma intentos (para espaciar las consultas); [sent] marca la hora del envío. */
    private fun update(d: EcfDoc, status: String, track: String, msg: String, now: Long, sent: Boolean = false, tries: Int = if (sent) 1 else 0) {
        synchronized(repo.writeLock) {
            db.fiscalQueries.setDocStatus(status, track, msg.take(500), tries.toLong(), if (sent) now else null, now, d.id)
        }
        repo.driver.notifyListeners("ecfDoc")
    }

    /**
     * Reintenta un documento con error o por revisar (botón "Reintentar"). Con TrackId se vuelve a consultar su estado;
     * sin TrackId se vuelve a enviar, pero antes se pregunta a la DGII si ya lo tiene (los intentos anteriores se conservan).
     */
    fun retry(id: Long) {
        val d = db.fiscalQueries.docById(id).executeAsOneOrNull() ?: return
        val back = if (d.trackId.isNotBlank()) EcfStatus.SENT else EcfStatus.SIGNED
        val now = Time.now()
        synchronized(repo.writeLock) {
            // "Ya le toca": la última anotación queda un día atrás; si se consulta de nuevo, las 72 h cuentan desde ahora.
            db.fiscalQueries.setDocStatus(back, d.trackId, "", 0, if (back == EcfStatus.SENT) now else null, now - REVIEW_RESTART_MS, d.id)
        }
        repo.driver.notifyListeners("ecfDoc")
    }


    /** Envío en segundo plano (solo en el equipo principal o en un equipo solo). */
    fun startWorker(scope: CoroutineScope) {
        worker?.cancel()
        worker = scope.launch {
            while (isActive) {
                val wait = runCatching {
                    if (cloudMode) {
                        // En la nube: la nube envía a la DGII; este equipo mantiene su copia y sus números para cuando no haya internet.
                        runCatching { syncCloudCopy() }
                        if (active && cached != null) ensureOfflineNumbers()
                        60_000L
                    } else if (active && repo.remote != null && cached != null) {
                        // Caja conectada: se asegura de tener números para facturar si se cae la red.
                        ensureOfflineNumbers()
                        120_000L
                    } else if (active && repo.remote == null) {
                        val pending = db.fiscalQueries.pendingDocs().executeAsList()
                        val answers = db.ecfReceivedQueries.pendingAnswers().executeAsList()
                        val deliveries = db.fiscalQueries.toDeliver().executeAsList()
                        if (pending.isNotEmpty() || answers.isNotEmpty() || deliveries.isNotEmpty()) {
                            sendPending()
                            // Sin conexión con la DGII: 20 s, 40 s, 80 s… hasta 15 min entre vueltas.
                            if (failStreak > 0) minOf(15_000L shl minOf(failStreak, 6), 900_000L) else 15_000L
                        } else 30_000L
                    } else 60_000L
                }.getOrDefault(60_000L)
                delay(wait)
            }
        }
    }

    fun stopWorker() { worker?.cancel(); worker = null }

    /** Tipos para los que una caja guarda números de reserva. */
    private val offlineTypes = listOf(EcfType.CONSUMO, EcfType.CREDITO_FISCAL)

    suspend fun ensureOfflineNumbers() {
        for (t in offlineTypes) {
            val hasRange = db.fiscalQueries.ranges().executeAsList().any { it.type == t.code.toLong() }
            if (hasRange && freeNumbers(t) < 10) runCatching { repo.reserveFiscalBlock(t.code) }
        }
    }

    companion object {
        private const val CERT_KEY = "fiscal.cert"
        /** Sin copia del certificado, un equipo de la nube no puede facturar sin internet. */
        const val NO_COPY = "Sin internet no se puede facturar: este equipo no tiene copia del certificado (el administrador no activó “Firmar sin internet”). La venta queda en el carrito; cóbrala cuando vuelva la red."
        /** Plazo para enviar un e-CF firmado sin conexión. */
        const val CONTINGENCY_MS = 72L * 3_600_000L
        /** Intentos de entrega al cliente antes de dejarla como "No se pudo entregar" (luego hay "Reintentar"). */
        const val MAX_DELIVERY_ATTEMPTS = 6
        /** Errores inesperados seguidos con un comprobante por enviar antes de dejarlo "Con error" (2.7b). */
        const val MAX_UNEXPECTED = 8
        /** Sin estado definitivo de la DGII en este tiempo, el comprobante pasa a "Por revisar". */
        const val REVIEW_AFTER_MS = 72L * 3_600_000L
        /** Espera entre consultas de un comprobante "En proceso", según cuántas van. */
        val CHECK_DELAYS = longArrayOf(15_000, 30_000, 60_000, 120_000, 300_000, 600_000, 1_800_000, 3_600_000, 7_200_000, 14_400_000, 21_600_000)
        /** Al tocar "Reintentar", el comprobante vuelve a estar a tiempo para la siguiente vuelta. */
        private const val REVIEW_RESTART_MS = 86_400_000L
    }
}
